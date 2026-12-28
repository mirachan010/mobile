// The answers of servers of other versions than the app, made from the API document (ADR-0003 §4): `oldest` has what
// every release sends and no more, and `newer` has every member with one that the app does not know, and a value it does
// not know wherever the document lists the values. The unit tests of both apps read every kind of answer in both.
// `bun scripts/check/api-answers.mjs` writes them to shared/fixtures/server-versions.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { optionalMembers, scopedDocument } from './api-scope.mjs';
import { resolve, schemaOf, servers } from './api-servers.mjs';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const FIXTURES = path.join(ROOT, 'shared/fixtures/server-versions');
const FUTURE = 'from_the_future';
const TEXTS = ['text', '1', '1.50', 'en', 'JPY', '2026-12', '#336699', 'a1'.repeat(32)];
const FORMATS = {
  uuid: '01890a5d-ac96-774b-bcce-b30209990001',
  'date-time': '2026-12-01T03:04:05Z',
  date: '2026-12-01',
  uri: 'https://my.example/page',
  email: 'someone@my.example',
};

function text(schema, where) {
  if (schema.format && FORMATS[schema.format]) return FORMATS[schema.format];
  if (!schema.pattern) return 'text';
  const found = [...TEXTS, ...Object.values(FORMATS)].find((each) => new RegExp(schema.pattern, 'u').test(each));
  if (!found) throw new Error(`No text of scripts/check/api-answers.mjs fits the pattern ${schema.pattern} of ${where}.`);
  return found;
}

/** An answer of the schema `source`. A schema inside itself ends at its second level, where the document allows. */
export function sample(document, source, newer, where = 'answer', within = []) {
  const schema = schemaOf(document, source);
  const name = schema.name ?? where;
  const inside = schema.name ? [...within, schema.name] : within;
  const union = schema.oneOf ?? schema.anyOf;
  if (union && !schema.properties) return sample(document, union[0], newer, where, within);
  if (schema.enum) return newer ? FUTURE : schema.enum[0];
  if (schema.const !== undefined) return schema.const;
  const type = [schema.type ?? (schema.properties ? 'object' : 'string')].flat().find((each) => each !== 'null');
  switch (type) {
    case 'boolean': return newer;
    case 'integer':
    case 'number': return schema.minimum ?? 1;
    case 'array': return [sample(document, schema.items, newer, `${name}[]`, inside)];
    case 'string': return text(schema, name);
    default: break;
  }
  const result = {};
  for (const [member, value] of Object.entries(schema.properties ?? {})) {
    const required = schema.required?.includes(member);
    const target = resolve(document, value.allOf?.length === 1 ? value.allOf[0] : value).name;
    const item = value.type === 'array' ? resolve(document, value.items).name : undefined;
    if (!required && (!newer || [target, item].some((each) => each && inside.filter((one) => one === each).length > 0))) continue;
    result[member] = sample(document, value, newer, `${name}.${member}`, inside);
  }
  if (newer) result[FUTURE] = { unknown: [FUTURE] };
  return result;
}

/** The operations of `document` that answer in JSON, each with its schema, and an answer of each of these schemas. */
export function answers(document, newer) {
  const operations = {};
  const bodies = {};
  for (const [route, item] of Object.entries(document.paths)) {
    for (const [method, operation] of Object.entries(item)) {
      const found = Object.entries(operation.responses ?? {}).find(([status]) => /^2/.test(status));
      const schema = found && resolve(document, found[1]).value.content?.['application/json']?.schema;
      if (!schema) continue;
      const kind = resolve(document, schema).name ?? operation.operationId;
      operations[operation.operationId] = { method: method.toUpperCase(), path: route, status: Number(found[0]), answer: kind };
      bodies[kind] ??= sample(document, schema, newer, kind);
    }
  }
  return { operations, answers: bodies };
}

/** What the files of the fixture hold, by their names. */
export function files(document) {
  const read = optionalMembers(scopedDocument(document), servers().absent);
  const lines = (object) => '{\n' + Object.entries(object).map(([name, each]) => `${JSON.stringify(name)}: ${JSON.stringify(each)}`).join(',\n') + '\n}\n';
  const [oldest, newer] = [false, true].map((each) => answers(read, each));
  return { 'operations.json': lines(oldest.operations), 'oldest.json': lines(oldest.answers), 'newer.json': lines(newer.answers) };
}

if (import.meta.main) {
  const made = files(Bun.YAML.parse(fs.readFileSync(path.join(ROOT, 'shared/api/openapi.yaml'), 'utf8')));
  const check = process.argv.includes('--check');
  fs.mkdirSync(FIXTURES, { recursive: true });
  for (const [name, content] of Object.entries(made)) {
    const file = path.join(FIXTURES, name);
    if (!check) fs.writeFileSync(file, content);
    else if (!fs.existsSync(file) || fs.readFileSync(file, 'utf8') !== content) {
      throw new Error(`shared/fixtures/server-versions/${name} is not what the API document makes: run task api:generate.`);
    }
  }
}
