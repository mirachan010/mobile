// The log of the relay: one line for each push, which tells what became of it and nothing of what it says or who sent it.
import { afterEach, beforeEach, expect, spyOn, test } from "bun:test";
import { APNS_TOKEN, FCM_TOKEN, harness, push, subscribed } from "./support/harness";
import { vapidSigner } from "./support/jwt";

let lines: string[] = [];
const spies = (["log", "warn"] as const).map((level) => ({ level, spy: spyOn(console, level) }));

beforeEach(() => {
  lines = [];
  for (const { level, spy } of spies) spy.mockImplementation((line: string) => void lines.push(`${level}: ${line}`));
});
afterEach(() => {
  for (const { spy } of spies) spy.mockReset();
});

test.each(["apns", "fcm"] as const)("%s: a push that is handed on, and a quiet one", async (platform) => {
  const h = await harness();
  const { sender, registration } = await subscribed(h, platform);
  await push(h, registration, { sender });
  await push(h, registration, { sender, headers: { urgency: "low" } });
  expect(lines).toEqual([
    `log: push ${platform} alert sent ${registration.id}`,
    `log: push ${platform} quiet sent ${registration.id}`,
  ]);
});

test("what APNs and FCM refuse, with their reason", async () => {
  const h = await harness();
  const apns = await subscribed(h, "apns");
  const fcm = await subscribed(h, "fcm");
  h.apns = () => Response.json({ reason: "TooManyRequests" }, { status: 429 });
  h.fcm = () => {
    throw new TypeError("fetch failed");
  };
  await push(h, apns.registration, { sender: apns.sender });
  await push(h, fcm.registration, { sender: fcm.sender });
  h.apns = () => Response.json({ reason: "Unregistered" }, { status: 410 });
  await push(h, apns.registration, { sender: apns.sender });
  await push(h, apns.registration, { sender: apns.sender });
  expect(lines).toEqual([
    `warn: push apns alert 503 retry: 429 TooManyRequests ${apns.registration.id}`,
    `warn: push fcm alert 503 retry: no answer ${fcm.registration.id}`,
    `warn: push apns alert 410 gone: 410 Unregistered ${apns.registration.id}`,
    `warn: push apns alert 410 the subscription has ended ${apns.registration.id}`,
  ]);
});

test("what the relay itself refuses, without an ID that it does not know", async () => {
  const h = await harness();
  const { sender, registration } = await subscribed(h, "apns");
  await push(h, registration, { sender: await vapidSigner() });
  await push(h, { ...registration, endpoint: `${registration.endpoint}made-up` }, { sender });
  expect(lines).toEqual([
    `warn: push apns alert 403 invalid VAPID authentication: key mismatch ${registration.id}`,
    "warn: push unknown alert 404 no such subscription",
  ]);
});

test("no line holds the device token or the sender", async () => {
  const h = await harness();
  for (const platform of ["apns", "fcm"] as const) {
    const { sender, registration } = await subscribed(h, platform);
    await push(h, registration, { sender });
    h[platform] = () => new Response("no", { status: 400 });
    await push(h, registration, { sender });
  }
  expect(lines).toHaveLength(4);
  for (const secret of [APNS_TOKEN, FCM_TOKEN, "sender.test"]) expect(lines.join("\n")).not.toContain(secret);
});
