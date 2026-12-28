import assert from 'node:assert/strict';
import { test } from 'node:test';
import { sample } from './api-answers.mjs';
import { assertAnswered, differences } from './api-servers.mjs';

const json = (schema) => ({ content: { 'application/json': { schema } } });
const ref = (name) => ({ $ref: '#/components/schemas/' + name });
const document = (post, input, extra = {}) => ({
  paths: { '/posts': { post: { operationId: 'create', requestBody: json(ref('Input')), responses: { 201: json(ref('Post')) } }, ...extra } },
  components: { schemas: { Post: post, Input: input } },
});
const old = document(
  { type: 'object', required: ['id'], properties: { id: { type: 'string' }, kind: { type: 'string' } } },
  { type: 'object', properties: { kind: { type: 'string', enum: ['a'] }, tags: { type: 'array', maxItems: 2, items: { type: 'string' } } } });
const now = document(
  { allOf: [{ type: 'object', required: ['id', 'kind', 'date'], properties: { id: { type: 'string' }, kind: { type: 'string', enum: ['a'] }, date: { type: 'string' } } }] },
  { type: 'object', properties: { kind: { type: 'string', enum: ['a', 'b'] }, tags: { type: 'array', maxItems: 5, items: { type: 'string' } }, note: { type: 'string' } } },
  { get: { operationId: 'list', responses: { 200: json(ref('Post')) } } });

test('what an earlier release leaves out and does not know is found, with the first release that knows it', () => {
  assert.deepEqual(differences(now, [['0.1.0', old], ['0.2.0', old], ['0.3.0', now]]), {
    absent: { Post: ['date', 'kind'] },
    since: { 'Input.kind b': '0.3.0', 'Input.note': '0.3.0', 'Input.tags maxItems 2': '0.3.0', list: '0.3.0' },
  });
});

test('a type that changed cannot be read as both', () => {
  const changed = structuredClone(old);
  changed.components.schemas.Post.properties.id.type = 'integer';
  assert.throws(() => differences(old, [['0.1.0', changed]]), /Post\.id has the type/);
});

test('a difference that nobody answered is refused, and so is an answer to none', () => {
  assert.throws(() => assertAnswered({ list: '0.3.0' }, {}), /list \(since 0\.3\.0\)/);
  assert.throws(() => assertAnswered({}, { list: 'It is left out.' }), /No earlier release lacks: list/);
  assertAnswered({ list: '0.3.0' }, { list: 'It is left out.' });
});

test('the oldest answer has what is required, and the newer one everything with what nobody knows yet', () => {
  assert.deepEqual(sample(now, ref('Post'), false), { id: 'text', kind: 'a', date: 'text' });
  assert.deepEqual(sample(old, ref('Post'), false), { id: 'text' });
  assert.deepEqual(sample(now, ref('Post'), true), {
    id: 'text', kind: 'from_the_future', date: 'text', from_the_future: { unknown: ['from_the_future'] },
  });
});
