// What servers of the earlier releases of my do differently from the API document that the clients are generated from
// (ADR-0003 §4): `differences` works it out when the document is imported, shared/api/servers.json keeps it, and the
// generation reads what an earlier release does not send as optional and refuses a difference that `without` does not
// answer.
import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const FILE = path.join(ROOT, 'shared/api/servers.json');

// How the apps go on with a server that does not know what they send: one line for each entry of `since`.
export const without = {
  readNotifications: 'Each notification is read with a request of its own.',
  dismissNotifications: 'Each notification is dismissed with a request of its own.',
  'listEvents ended': 'The answer has the coming events, and the apps leave out those that have not ended.',
  'searchAccounts following': 'The answer has other accounts too, which the picker explains.',
  'listAccountStatuses only_media': 'The server ignores it, and the tab of the media shows all posts.',
  'listAccountStatuses only_links': 'The server ignores it, and the tab of the links shows all posts.',
  'NotificationType event_attendance_ended': 'A refused subscription is made again without the types of `newest`.',
  'NotificationType event_blocked_attendee': 'A refused subscription is made again without the types of `newest`.',
  'PushSubscriptionRequest.alerts maxItems 32': 'A refused subscription is made again without the types of `later`.',
  'PushSubscriptionRequest.alerts_except': 'The apps do not send it.',
  'PushSubscriptionRequest.notifications_read': 'The server ignores it, and alerts read elsewhere stay until the app opens.',
  'EventCreate.attendee_approval': 'The server ignores it, and the event is read back with what the server took.',
  'EventUpdate.attendee_approval': 'The server ignores it, and the event is read back with what the server took.',
  'UpdateCredentialsRequest.attribution_domains': 'The server ignores it, and the profile is read back without it.',
  'VoiceSignal.candidates': 'Refused candidates are sent again one by one.',
};

const METHODS = ['get', 'post', 'put', 'patch', 'delete'];
const LIMITS = ['maxLength', 'maxItems', 'maximum'];

/** What `value` or the reference in it is, and the name of the component. */
export function resolve(document, value) {
  let name;
  while (value?.$ref) {
    const [, , group, key] = value.$ref.split('/');
    name = key;
    value = document.components[group]?.[key];
  }
  return { value, name };
}

/** A schema with the members of its allOf, and its name when it has one. */
export function schemaOf(document, source) {
  let { value, name } = resolve(document, source);
  if (!value) return undefined;
  for (const part of value.allOf ?? []) {
    const other = schemaOf(document, part);
    if (!other) continue;
    value = {
      ...other, ...value,
      properties: { ...other.properties, ...value.properties },
      required: [...(value.required ?? []), ...(other.required ?? [])],
    };
    name ??= other.name;
  }
  return { ...value, name };
}

const typeOf = (schema) => JSON.stringify(
  schema.type ?? (schema.properties ? 'object' : schema.oneOf || schema.anyOf ? 'union' : schema.enum ? 'string' : null));

// Compares the scoped document `now` with that of one release: `absent` is called with each member that an answer has
// now and not then, and `unknown` with each thing that a request can have now and not then.
function compare(now, then, { absent, unknown }) {
  for (const [route, item] of Object.entries(now.paths)) {
    for (const method of METHODS) {
      const operation = item[method];
      if (!operation) continue;
      const id = operation.operationId;
      const old = then.paths[route]?.[method];
      if (!old) {
        unknown(id);
        continue;
      }
      const seen = new Set();
      const walk = (left, right, where, answer) => {
        const current = schemaOf(now, left);
        const earlier = schemaOf(then, right);
        if (!current || !earlier) return;
        const name = current.name ?? where;
        if (current.name) {
          const key = `${current.name} ${earlier.name} ${answer}`;
          if (seen.has(key)) return;
          seen.add(key);
        }
        if (typeOf(current) !== typeOf(earlier)) throw new Error(`${name} has the type ${typeOf(current)}, and ${typeOf(earlier)} in an earlier release: the clients can read only one of them.`);
        if (answer) {
          for (const member of current.required ?? []) if (!(earlier.required ?? []).includes(member)) absent(name, member);
        } else {
          for (const member of Object.keys(current.properties ?? {})) if (!earlier.properties?.[member]) unknown(`${name}.${member}`);
          for (const value of current.enum ?? []) if (earlier.enum && !earlier.enum.includes(value)) unknown(`${name} ${value}`);
          for (const limit of LIMITS) if (earlier[limit] !== undefined && !(current[limit] <= earlier[limit])) unknown(`${name} ${limit} ${earlier[limit]}`);
        }
        for (const [member, schema] of Object.entries(current.properties ?? {})) {
          if (earlier.properties?.[member]) walk(schema, earlier.properties[member], `${name}.${member}`, answer);
        }
        if (current.items && earlier.items) walk(current.items, earlier.items, `${name}[]`, answer);
        for (const kind of ['oneOf', 'anyOf']) {
          for (const part of current[kind] ?? []) {
            const same = (earlier[kind] ?? []).find((each) => resolve(then, each).name === resolve(now, part).name);
            if (same) walk(part, same, name, answer);
            else if (!answer) unknown(`${name} ${resolve(now, part).name}`);
          }
        }
      };
      for (const [status, response] of Object.entries(operation.responses ?? {})) {
        const current = resolve(now, response).value?.content ?? {};
        const earlier = resolve(then, old.responses?.[status]).value?.content ?? {};
        for (const type of Object.keys(current)) if (earlier[type]) walk(current[type].schema, earlier[type].schema, `${id} answer`, true);
      }
      const parameters = (document, ...lists) => lists.flatMap((list) => list ?? []).map((each) => resolve(document, each).value);
      const known = parameters(then, then.paths[route].parameters, old.parameters);
      for (const parameter of parameters(now, item.parameters, operation.parameters)) {
        const same = known.find((each) => each.name === parameter.name && each.in === parameter.in);
        if (same) walk(parameter.schema, same.schema, `${id} ${parameter.name}`, false);
        else unknown(`${id} ${parameter.name}`);
      }
      const body = resolve(now, operation.requestBody).value?.content ?? {};
      const taken = resolve(then, old.requestBody).value?.content ?? {};
      for (const type of Object.keys(body)) if (taken[type]) walk(body[type].schema, taken[type].schema, `${id} body`, false);
    }
  }
}

/**
 * What the releases differ in from the scoped document `now`. `releases` are [version, document] from the oldest to the
 * newest. `absent` names the members of answers that some release does not send, by their schema; `since` names what
 * requests hold and the release that was the first to know it.
 */
export function differences(now, releases) {
  const absent = {};
  const since = {};
  releases.forEach(([, then], index) => {
    const next = releases[index + 1]?.[0] ?? 'the next release';
    compare(now, then, {
      absent: (schema, member) => { (absent[schema] ??= new Set()).add(member); },
      unknown: (what) => { since[what] = next; },
    });
  });
  const sorted = (object, value = (each) => each) => Object.fromEntries(
    Object.entries(object).sort(([a], [b]) => (a < b ? -1 : 1)).map(([key, each]) => [key, value(each)]));
  return { absent: sorted(absent, (members) => [...members].sort()), since: sorted(since) };
}

/** Refuses a difference that `answers` does not answer, and an answer to none. */
export function assertAnswered(since, answers = without) {
  const missing = Object.keys(since).filter((what) => !answers[what]);
  const gone = Object.keys(answers).filter((what) => !since[what]);
  if (missing.length) {
    throw new Error('Servers of earlier releases do not know: ' + missing.map((what) => `${what} (since ${since[what]})`).join(', ') +
      '. Make both apps go on without each, test that, and say how in `without` of scripts/check/api-servers.mjs (ADR-0003 §4).');
  }
  if (gone.length) throw new Error('No earlier release lacks: ' + gone.join(', ') + '. Remove it from `without` of scripts/check/api-servers.mjs.');
}

/** What shared/api/servers.json says, for the commit that the document is from. */
export function servers() {
  const kept = JSON.parse(fs.readFileSync(FILE, 'utf8'));
  const commit = fs.readFileSync(path.join(ROOT, 'shared/api/my-commit'), 'utf8').trim();
  if (kept.commit !== commit) throw new Error('shared/api/servers.json is of another commit of my than shared/api/openapi.yaml: import the document with scripts/api-import.sh.');
  return kept;
}

const releaseOrder = (a, b) => a.split('.').map(Number).reduce((order, part, index) => order || part - b.split('.').map(Number)[index], 0);

// `bun scripts/check/api-servers.mjs <checkout of my>` writes shared/api/servers.json for the imported document.
if (import.meta.main && process.argv[2]) {
  const { scopedDocument } = await import('./api-scope.mjs');
  const git = (...args) => execFileSync('git', ['-C', process.argv[2], ...args], { encoding: 'utf8', maxBuffer: 1 << 28 });
  const commit = fs.readFileSync(path.join(ROOT, 'shared/api/my-commit'), 'utf8').trim();
  const versions = git('tag', '--merged', commit).split('\n')
    .map((tag) => /^v(\d+\.\d+\.\d+)$/.exec(tag)?.[1]).filter(Boolean).sort(releaseOrder);
  if (!versions.length) throw new Error('The checkout of my has no tags of releases: git fetch --tags origin.');
  const parse = (text) => Bun.YAML.parse(text);
  const now = scopedDocument(parse(fs.readFileSync(path.join(ROOT, 'shared/api/openapi.yaml'), 'utf8')));
  const releases = versions.map((version) => [version, parse(git('show', `v${version}:api/openapi.yaml`))]);
  const found = differences(now, releases);
  fs.writeFileSync(FILE, JSON.stringify({ commit, oldest: versions[0], newest: versions.at(-1), ...found }, null, 2) + '\n');
  assertAnswered(found.since);
}
