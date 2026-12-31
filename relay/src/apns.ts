// Forwarding to APNs with token-based authentication (Apple: "Sending notification requests to APNs",
// "Establishing a token-based connection to APNs", "Handling notification responses from APNs").
// The payload is an alert with mutable-content, so the Notification Service Extension decrypts it; if the extension
// fails, the alert the app localizes from APNS_ALERT_LOC_KEY shows instead (ADR-0005 §4). A quiet message is a background
// notification ("Pushing background updates to your App"): it shows nothing, and APNs takes it only with priority 5. APNs
// keeps one notification of an app for a device that is off, so a quiet one is not kept: it would replace an alert.

import type { ApnsConfig } from "./config";
import { importSigningKey, signJwt } from "./jwt";
import { byteLength, type Fetch, type Forwarder, type ForwardResult, messageData, type PushMessage } from "./message";
import type { ProviderToken, ProviderTokens } from "./store";

/** The largest payload of a regular remote notification, in bytes. */
export const APNS_MAX_PAYLOAD = 4096;
export const APNS_ALERT_LOC_KEY = "push.new-notification";
/** Apple: refresh the provider token no more than once every 20 minutes and no less than once every 60. */
const TOKEN_LIFETIME_SECONDS = 50 * 60;
/** 400 reasons that mean the token will never work for this app; 410 always does. */
const GONE_REASONS = new Set(["BadDeviceToken", "DeviceTokenNotForTopic"]);

export function createApnsForwarder(
  config: ApnsConfig,
  fetcher: Fetch,
  now: () => number,
  tokens: ProviderTokens,
): Forwarder {
  const signer = `${config.teamId}/${config.keyId}`;
  let key: Promise<CryptoKey> | null = null;
  let token: ProviderToken | null = null;

  /** The token that all isolates share, and a new one once it is due or is the `refused` one. */
  async function providerToken(refused?: ProviderToken): Promise<ProviderToken> {
    const seconds = Math.floor(now() / 1000);
    const usable = (known: ProviderToken) =>
      known.value !== refused?.value && seconds - known.issuedAt < TOKEN_LIFETIME_SECONDS;
    if (token && usable(token)) return token;
    const shared = await tokens.current(signer);
    if (shared && usable(shared)) {
      token = shared;
      return shared;
    }
    key ??= importSigningKey(config.privateKey, "ES256");
    const value = await signJwt(await key, { alg: "ES256", kid: config.keyId }, { iss: config.teamId, iat: seconds });
    token = await tokens.renew(signer, { value, issuedAt: seconds }, shared?.issuedAt ?? null);
    return token;
  }

  return {
    async forward(message: PushMessage): Promise<ForwardResult> {
      let payload = JSON.stringify(apnsPayload(message, true));
      if (byteLength(payload) > APNS_MAX_PAYLOAD) payload = JSON.stringify(apnsPayload(message, false));

      const headers: Record<string, string> = {
        "apns-topic": config.topic,
        "apns-push-type": message.quiet ? "background" : "alert",
        "apns-priority": message.quiet ? "5" : "10",
        "apns-expiration": message.ttl === 0 || message.quiet ? "0" : String(Math.floor(now() / 1000) + message.ttl),
        "content-type": "application/json",
      };
      if (message.topic) headers["apns-collapse-id"] = message.topic;

      const send = async (provider: ProviderToken) => {
        const response = await fetcher(`${config.origin}/3/device/${message.token}`, {
          method: "POST",
          headers: { ...headers, authorization: `bearer ${provider.value}` },
          body: payload,
        });
        if (response.ok) return { response, reason: null };
        const reason = await readReason(response);
        console.warn(`apns: ${response.status} ${reason ?? ""} for ${message.registrationId}`);
        return { response, reason };
      };
      const provider = await providerToken();
      let answer: Awaited<ReturnType<typeof send>>;
      try {
        answer = await send(provider);
        if (answer.response.status === 403 && answer.reason === "ExpiredProviderToken") {
          answer = await send(await providerToken(provider));
        }
      } catch {
        console.warn(`apns: no answer for ${message.registrationId}`);
        return { kind: "retry", retryAfter: null };
      }
      const { response, reason } = answer;
      if (response.ok) return { kind: "sent" };

      if (response.status === 410 || (response.status === 400 && reason && GONE_REASONS.has(reason))) {
        return { kind: "gone" };
      }
      if (response.status === 403 && reason === "ExpiredProviderToken") return { kind: "retry", retryAfter: null };
      if (response.status === 429 || response.status >= 500) {
        return { kind: "retry", retryAfter: response.headers.get("retry-after") };
      }
      return { kind: "failed" };
    },
  };
}

export function apnsPayload(message: PushMessage, withBody: boolean): Record<string, unknown> {
  return {
    aps: message.quiet
      ? { "content-available": 1 }
      : { alert: { "loc-key": APNS_ALERT_LOC_KEY }, sound: "default", "mutable-content": 1 },
    ...messageData(message, withBody),
  };
}

async function readReason(response: Response): Promise<string | null> {
  try {
    const body = (await response.json()) as { reason?: unknown };
    return typeof body.reason === "string" ? body.reason : null;
  } catch {
    return null;
  }
}
