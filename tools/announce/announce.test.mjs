// What the stores say, against fakes of App Store Connect and Google Play, and what the account posts about it.
import assert from "node:assert/strict";
import { generateKeyPairSync } from "node:crypto";
import { test } from "node:test";
import { announce, compose, newest, told } from "./posts.mjs";
import { read } from "./stores.mjs";

const KEY = generateKeyPairSync("ec", { namedCurve: "P-256" }).privateKey.export({ type: "pkcs8", format: "pem" });
const ENV = { ASC_PRIVATE_KEY: KEY, ASC_KEY_ID: "K", ASC_ISSUER_ID: "I", PLAY_ACCESS_TOKEN: "P" };

const builds = (...list) => ({
  data: list.map(([build, , , expired = false]) => ({
    attributes: { version: String(build), expired },
    relationships: {
      buildBetaDetail: { data: { type: "buildBetaDetails", id: `d${build}` } },
      preReleaseVersion: { data: { type: "preReleaseVersions", id: "v" } },
    },
  })),
  included: [
    { type: "preReleaseVersions", id: "v", attributes: { version: "1.0.0" } },
    ...list.map(([build, internalBuildState, externalBuildState]) =>
      ({ type: "buildBetaDetails", id: `d${build}`, attributes: { internalBuildState, externalBuildState } })),
  ],
});
const releases = (...list) => ({
  releases: list.map(([build, state, releaseName = `${build} (1.0.0)`]) =>
    ({ releaseName, releaseLifecycleState: `RELEASE_LIFECYCLE_STATE_${state}`, activeArtifacts: [{ versionCode: build }] })),
});

/** Reads stores that answer with `answers`, by the last part of the path. */
function stores(answers) {
  const all = {
    apps: { data: [{ id: "7" }] }, appStoreVersions: { data: [] }, builds: { data: [] }, internal: {}, alpha: {}, production: {}, ...answers,
  };
  const fetch = async (url, { headers }) => {
    const { host, pathname } = new URL(url);
    assert.equal(headers.authorization === "Bearer P", host === "androidpublisher.googleapis.com");
    const answer = all[pathname.replace(/\/releases$/, "").split("/").at(-1)];
    return answer instanceof Response ? answer : Response.json(answer);
  };
  return read(ENV, { fetch, now: 0 });
}

test("each track says what its newest build or version is at", async () => {
  const { states, errors } = await stores({
    builds: builds([25, "PROCESSING", "PROCESSING"], [24, "IN_BETA_TESTING", "WAITING_FOR_BETA_REVIEW"], [23, "IN_BETA_TESTING", "IN_BETA_TESTING"]),
    appStoreVersions: { data: [["1.9.0", "READY_FOR_DISTRIBUTION"], ["1.10.0", "PENDING_DEVELOPER_RELEASE"], ["2.0.0", "PREPARE_FOR_SUBMISSION"]]
      .map(([versionString, appVersionState]) => ({ attributes: { versionString, appVersionState } })) },
    internal: releases([24, "PUBLISHED"]),
    alpha: releases([22, "PUBLISHED"], [23, "IN_REVIEW", "First test"]),
  });
  assert.deepEqual(errors, []);
  assert.deepEqual(states.map(({ track, version, build, event }) => [track, version, build, event]), [
    ["testflight-internal", "1.0.0", 24, "released"],
    ["testflight-external", "1.0.0", 24, "submitted"],
    ["app-store", "1.10.0", undefined, "approved"],
    ["play-internal", "1.0.0", 24, "released"],
    ["play-closed", undefined, 23, "submitted"],
  ]);
});

test("an expired build and a state that is no news say nothing", async () => {
  const { states, errors } = await stores({
    builds: builds([23, "IN_BETA_TESTING", "IN_BETA_TESTING", true], [22, "READY_FOR_BETA_TESTING", "READY_FOR_BETA_SUBMISSION"]),
    internal: new Response(""),
    alpha: releases([24, "DRAFT"]),
    production: releases([24, "NOT_SENT_FOR_REVIEW"]),
  });
  assert.deepEqual(errors, []);
  assert.deepEqual(states, []);
});

test("a store that fails does not hide the other", async () => {
  const { states, errors } = await stores({
    builds: new Response("down", { status: 503 }),
    internal: releases([24, "PUBLISHED"]),
  });
  assert.deepEqual(states.map(({ track }) => track), ["play-internal"]);
  assert.deepEqual(errors, ["App Store Connect 503: down"]);
});

const TRACKS = ["testflight-internal", "testflight-external", "app-store", "play-internal", "play-closed", "play-store", "firebase-external"];
/** The HTML that the server makes of a text, as far as it matters here. */
const html = (text) => `<p>${text.replace(/@rosylilly/, '<span class="h-card"><a href="/@rosylilly">@rosylilly</a></span>').replaceAll("\n\n", "</p><p>").replaceAll("\n", "<br>")}</p>`;

test("a post tells the state that it was made of", () => {
  for (const track of TRACKS)
    for (const event of ["submitted", "approved", "released", "rejected"])
      for (const what of [{ version: "1.0.0", build: 24 }, { version: undefined, build: 24 }, { version: "1.10.0", build: undefined }])
        assert.deepEqual(told(html(compose({ track, event, ...what }).text)), { track, event, ...what });
  for (const other of ["<p>Hello</p>", "", "<p>iOS 1.0.0 (24) · Somewhere · released</p>", "<p>iOS 1.0.0 (24) · App Store · sold</p>"])
    assert.equal(told(other), undefined);
});

test("the posts are short, in both languages, and as visible as they should be", () => {
  const state = { track: "play-closed", version: "1.0.0", build: 24 };
  assert.deepEqual(compose({ ...state, event: "released" }), {
    text: "Android 1.0.0 (24) · Google Play closed testing · released\nAndroid 版 1.0.0 (24) を Google Play のクローズドテストで公開しました\n\nhttps://mobile.mycroblog.dev/",
    visibility: "public",
  });
  assert.deepEqual(compose({ ...state, event: "rejected" }), {
    text: "Android 1.0.0 (24) · Google Play closed testing · rejected\nAndroid 版 1.0.0 (24) が Google Play のクローズドテストの審査で却下されました\n\n@rosylilly",
    visibility: "direct",
  });
  assert.equal(compose({ ...state, track: "testflight-internal", event: "released" }).visibility, "unlisted");
  assert.match(compose({ track: "app-store", version: "1.0.0", event: "released", link: "https://apps.apple.com/app/id7" }).text,
    /^iOS 版 1\.0\.0 を App Store で公開しました\n\nhttps:\/\/apps\.apple\.com\/app\/id7$/m);
});

/** An account whose earlier posts, newest first, are `texts`, two to a page. */
function account(texts) {
  const timeline = texts.map(html);
  const posted = [];
  const my = {
    GET: async (path, { params }) => {
      if (path === "/accounts/lookup") return { data: { id: "a" } };
      assert.equal(params.path.id, "a");
      const from = Number(params.query.cursor ?? 0);
      const items = timeline.slice(from, from + 2).map((content) => ({ content }));
      return { data: { items, ...(from + 2 < timeline.length ? { next_cursor: String(from + 2) } : {}) } };
    },
    POST: async (path, { body }) => {
      assert.equal(path, "/statuses");
      posted.push(body);
      timeline.unshift(html(body.text));
    },
  };
  const mykit = {
    async *all(page) {
      for (let cursor; ; ) {
        const { items, next_cursor } = await page(cursor);
        yield* items;
        if (!next_cursor) return;
        cursor = next_cursor;
      }
    },
  };
  return { posted, run: (...states) => announce({ my, mykit, states }) };
}

test("a state is posted once", async () => {
  const state = { track: "play-closed", version: "1.0.0", build: 23, event: "submitted" };
  const other = { track: "app-store", version: "1.0.0", event: "released" };
  const { posted, run } = account(["Hello", "Hi", "Hey"]);
  await run(state, other);
  assert.equal(posted.length, 2);
  await run(state, other);
  assert.equal(posted.length, 2);
  await run({ ...state, event: "released" }, other);
  assert.equal(posted.length, 3);
});

test("a version that goes to review again after a rejection is told again", async () => {
  const state = { track: "app-store", version: "1.0.0" };
  const { posted, run } = account([]);
  for (const event of ["submitted", "rejected", "submitted", "approved"]) await run({ ...state, event });
  assert.deepEqual(posted.map(({ visibility }) => visibility), ["public", "direct", "public", "public"]);
});

test("an older build that is left is no news", async () => {
  const state = { track: "testflight-external", version: "1.0.0", event: "released" };
  const { posted, run } = account([compose({ ...state, build: 24, event: "submitted" }).text]);
  await run({ ...state, build: 23 });
  assert.deepEqual(posted, []);
});

test("the public log does not tell a rejection", async (context) => {
  const log = context.mock.method(console, "log", () => {});
  await account([]).run({ track: "app-store", version: "1.0.0", event: "rejected" });
  assert.equal(log.mock.callCount(), 1);
  assert.doesNotMatch(log.mock.calls[0].arguments[0], /1\.0\.0|reject|App Store/);
});

test("the newest is the highest build, or the highest version", () => {
  assert.equal(newest([]), undefined);
  assert.equal(newest([{ build: 9 }, { build: 10 }, { build: 2 }]).build, 10);
  assert.equal(newest([{ version: "1.9.0" }, { version: "1.10.0" }]).version, "1.10.0");
});
