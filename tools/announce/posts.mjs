// Posts what is new in the stores. The posts of the account are the memory: the first line of each says which build or
// version of which track it tells, and a state that the latest post of its track tells is not posted again.

const ACCOUNT = "mobile";
/** Who hears of a rejection, alone. */
const DECIDER = "@rosylilly";
/** The place where people read about the app and ask for an invitation. */
const SITE = "https://mobile.mycroblog.dev/";

const TRACKS = {
  "testflight-internal": { os: "iOS", en: "TestFlight internal testing", ja: "TestFlight の内部テスト", visibility: "unlisted" },
  "testflight-external": { os: "iOS", en: "TestFlight external testing", ja: "TestFlight の外部テスト", visibility: "public", link: SITE },
  "app-store": { os: "iOS", en: "App Store", ja: "App Store ", visibility: "public" },
  "play-internal": { os: "Android", en: "Google Play internal testing", ja: "Google Play の内部テスト", visibility: "unlisted" },
  "play-closed": { os: "Android", en: "Google Play closed testing", ja: "Google Play のクローズドテスト", visibility: "public", link: SITE },
  "play-store": { os: "Android", en: "Google Play", ja: "Google Play ", visibility: "public" },
  "firebase-external": { os: "Android", en: "Firebase external testing", ja: "Firebase の外部テスト", visibility: "public", link: SITE },
};
const EVENTS = {
  submitted: { en: "submitted for review", ja: (what, where) => `${what} を ${where}の審査に提出しました` },
  approved: { en: "approved", ja: (what, where) => `${what} が ${where}の審査を通過しました` },
  released: { en: "released", ja: (what, where) => `${what} を ${where}で公開しました` },
  rejected: { en: "rejected", ja: (what, where) => `${what} が ${where}の審査で却下されました` },
};

const name = ({ version, build }, word) => (build ? (version ? `${version} (${build})` : `${word} ${build}`) : version);
const keyOf = (table, en) => Object.keys(table).find((key) => table[key].en === en);

/** Below zero when `a` is older than `b`: by the build, which only grows, or by the version where no build is told. */
function compare(a, b) {
  if (a.build && b.build) return a.build - b.build;
  const [left, right] = [a, b].map(({ version }) => (version ?? "").split(".").map(Number));
  for (let i = 0; i < Math.max(left.length, right.length); i++) {
    const difference = (left[i] ?? 0) - (right[i] ?? 0);
    if (difference) return difference;
  }
  return 0;
}

export const newest = (states) => states.reduce((best, one) => (best && compare(one, best) <= 0 ? best : one), undefined);

/** The post of a state: the line that `told` reads, the same in Japanese, and where to go. */
export function compose(state) {
  const track = TRACKS[state.track];
  const event = EVENTS[state.event];
  const rejected = state.event === "rejected";
  const lines = [
    `${track.os} ${name(state, "build")} · ${track.en} · ${event.en}`,
    event.ja(`${track.os} 版 ${name(state, "ビルド")}`, track.ja),
  ];
  const link = state.event === "released" ? state.link ?? track.link : undefined;
  if (link) lines.push("", link);
  if (rejected) lines.push("", DECIDER);
  return { text: lines.join("\n"), visibility: rejected ? "direct" : track.visibility };
}

/** The state that a post tells, from its HTML, or nothing for a post about something else. */
export function told(content) {
  const line = content.split(/<br\s*\/?>|<\/p>/)[0].replace(/<[^>]*>/g, "").trim();
  const [, version, build, only, plain, en, event] =
    /^(?:iOS|Android) (?:(\d[\d.]*) \((\d+)\)|build (\d+)|(\d[\d.]*)) · (.+) · (.+)$/.exec(line) ?? [];
  const track = keyOf(TRACKS, en);
  const key = keyOf(EVENTS, event);
  if (!track || !key) return undefined;
  const number = build ?? only;
  return { track, version: version ?? plain, build: number ? Number(number) : undefined, event: key };
}

/** Whether the latest post of the track leaves `state` to tell. An older build that is left after a newer one is not. */
function isNew(state, last) {
  if (!last) return true;
  const order = compare(state, last);
  return order > 0 || (order === 0 && state.event !== last.event);
}

/** Posts the states that the account has not told yet, with a client of the server's API (mycroblog/script-action). */
export async function announce({ my, mykit, states }) {
  if (states.length === 0) return;
  const { id } = (await my.GET("/accounts/lookup", { params: { query: { acct: ACCOUNT } } })).data;
  const latest = new Map();
  const missing = new Set(states.map(({ track }) => track));
  const posts = mykit.all(async (cursor) =>
    (await my.GET("/accounts/{id}/statuses", {
      params: { path: { id }, query: { limit: 40, exclude_boosts: true, exclude_replies: true, cursor } },
    })).data);
  for await (const { content } of posts) {
    const state = told(content);
    if (!state || !missing.delete(state.track)) continue;
    latest.set(state.track, state);
    if (missing.size === 0) break;
  }
  for (const state of states) {
    if (!isNew(state, latest.get(state.track))) continue;
    const body = compose(state);
    await my.POST("/statuses", { body });
    // The log of the run is public.
    console.log(body.visibility === "direct" ? "told the decider about a review" : body.text.split("\n")[0]);
  }
}
