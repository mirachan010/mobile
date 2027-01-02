// Reads which build or version is where in TestFlight, the App Store and Google Play, and what its review says.
//
//   node tools/announce/stores.mjs FILE
//
// It writes the states to FILE as JSON, and prints them without the rejections, since the log of a run is public. It
// reads ASC_PRIVATE_KEY, ASC_KEY_ID, ASC_ISSUER_ID and PLAY_ACCESS_TOKEN from the environment. A store that does not
// answer fails the run after the states of the other one are written.
import { writeFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { sign } from "../../testers/jwt.mjs";
import { newest } from "./posts.mjs";

const APP = "dev.mycroblog.app";
const APPLE = "https://api.appstoreconnect.apple.com/v1";
const PLAY = `https://androidpublisher.googleapis.com/androidpublisher/v3/applications/${APP}/tracks`;

const INTERNAL = { IN_BETA_TESTING: "released" };
const EXTERNAL = {
  WAITING_FOR_BETA_REVIEW: "submitted",
  IN_BETA_REVIEW: "submitted",
  BETA_APPROVED: "approved",
  IN_BETA_TESTING: "released",
  BETA_REJECTED: "rejected",
};
const STORE = {
  WAITING_FOR_REVIEW: "submitted",
  IN_REVIEW: "submitted",
  ACCEPTED: "approved",
  PENDING_APPLE_RELEASE: "approved",
  PENDING_DEVELOPER_RELEASE: "approved",
  READY_FOR_DISTRIBUTION: "released",
  REJECTED: "rejected",
  METADATA_REJECTED: "rejected",
  INVALID_BINARY: "rejected",
};
const LIFECYCLE = {
  RELEASE_LIFECYCLE_STATE_IN_REVIEW: "submitted",
  RELEASE_LIFECYCLE_STATE_APPROVED_NOT_PUBLISHED: "approved",
  RELEASE_LIFECYCLE_STATE_PUBLISHED: "released",
  RELEASE_LIFECYCLE_STATE_NOT_APPROVED: "rejected",
};
/** Google's names of the tracks. Nobody reviews an internal test. */
const TRACKS = {
  internal: ["play-internal", { RELEASE_LIFECYCLE_STATE_PUBLISHED: "released" }],
  alpha: ["play-closed", LIFECYCLE],
  production: ["play-store", LIFECYCLE],
};

async function get(who, url, token, fetch) {
  const response = await fetch(url, { headers: { authorization: `Bearer ${token}` } });
  const text = await response.text();
  if (!response.ok) throw new Error(`${who} ${response.status}: ${text.replace(/\s+/g, " ").slice(0, 300)}`);
  // Google answers with nothing at all for a track that has no release.
  return text ? JSON.parse(text) : {};
}

const known = (states) => states.filter(({ event }) => event);

async function apple(env, { fetch, now }) {
  const iat = Math.floor(now / 1000);
  const token = await sign(env.ASC_PRIVATE_KEY, { alg: "ES256", kid: env.ASC_KEY_ID, typ: "JWT" },
    { iss: env.ASC_ISSUER_ID, iat, exp: iat + 600, aud: "appstoreconnect-v1" });
  const call = (path, query) => get("App Store Connect", `${APPLE}${path}?${new URLSearchParams(query)}`, token, fetch);
  const app = (await call("/apps", { "filter[bundleId]": APP })).data[0]?.id;
  if (!app) throw new Error(`App Store Connect has no app ${APP}`);
  const [versions, builds] = await Promise.all([
    call(`/apps/${app}/appStoreVersions`, { "filter[platform]": "IOS", limit: 20 }),
    call("/builds", { "filter[app]": app, sort: "-uploadedDate", limit: 20, include: "buildBetaDetail,preReleaseVersion" }),
  ]);
  const included = new Map((builds.included ?? []).map((one) => [`${one.type}/${one.id}`, one.attributes]));
  const related = (build, name) => {
    const to = build.relationships?.[name]?.data;
    return to ? included.get(`${to.type}/${to.id}`) : undefined;
  };
  const tests = builds.data.filter((build) => !build.attributes.expired).map((build) => ({
    version: related(build, "preReleaseVersion")?.version,
    build: Number(build.attributes.version),
    detail: related(build, "buildBetaDetail"),
  }));
  const states = (track, field, events) =>
    known(tests.map(({ version, build, detail }) => ({ track, version, build, event: events[detail?.[field]] })));
  return [
    newest(states("testflight-internal", "internalBuildState", INTERNAL)),
    newest(states("testflight-external", "externalBuildState", EXTERNAL)),
    newest(known(versions.data.map(({ attributes }) => ({
      track: "app-store",
      version: attributes.versionString,
      event: STORE[attributes.appVersionState],
      link: `https://apps.apple.com/app/id${app}`,
    })))),
  ];
}

async function google(env, { fetch }) {
  const answers = await Promise.all(Object.keys(TRACKS).map((name) => get("Google Play", `${PLAY}/${name}/releases`, env.PLAY_ACCESS_TOKEN, fetch)));
  return Object.values(TRACKS).map(([track, events], index) =>
    newest(known((answers[index].releases ?? []).map((release) => ({
      track,
      // Google names a release after its build and version, and people may rename it.
      version: release.releaseName?.match(/\d+\.\d+\.\d+/)?.[0],
      build: Math.max(...(release.activeArtifacts ?? []).map(({ versionCode }) => Number(versionCode))),
      event: events[release.releaseLifecycleState],
      ...(track === "play-store" ? { link: `https://play.google.com/store/apps/details?id=${APP}` } : {}),
    })).filter(({ build }) => build > 0))));
}

/** What each track has now, and why a store did not say it. */
export async function read(env, tools) {
  const answers = await Promise.allSettled([apple(env, tools), google(env, tools)]);
  return {
    states: answers.flatMap(({ value }) => value ?? []).filter(Boolean),
    errors: answers.filter(({ reason }) => reason).map(({ reason }) => String(reason?.message ?? reason)),
  };
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const { states, errors } = await read(process.env, { fetch: (...args) => fetch(...args), now: Date.now() });
  writeFileSync(process.argv[2], JSON.stringify(states));
  for (const state of states) if (state.event !== "rejected") console.log(JSON.stringify(state));
  for (const error of errors) console.log(`::error::${error}`);
  if (errors.length > 0) process.exitCode = 1;
}
