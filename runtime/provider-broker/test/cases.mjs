import assert from 'node:assert/strict';
import { getEventListeners } from 'node:events';
import { join } from 'node:path';
import { existsSync } from 'node:fs';

const ai = await import(join(process.env.SEED_PI_PACKAGE, 'node_modules/@earendil-works/pi-ai/dist/index.js'));
assert.ok(existsSync(join(import.meta.dirname, '../src/provider.mjs')), 'missing provider');
const { providerConfig } = await import('../src/provider.mjs');
const tool = { name: 'lookup', description: 'test', parameters: { type: 'object' } };
const context = { systemPrompt: 'system', messages: [{ role: 'user', content: 'hello' }], tools: [tool] };
const stop = { type: 'success', finish_reason: 'stop' };
const use = { ...stop, finish_reason: 'tool_calls' };
const text = { type: 'text', text: 'Hi' };
const usage = { type: 'usage', input_tokens: 4, output_tokens: 2, total_tokens: 6 };
const delta = { type: 'tool_delta', index: 0, id: 'a', name: 'lookup', arguments: '{}' };

async function run(events, options = {}, input = context) {
  let body;
  const exchange = typeof events === 'function' ? events : (request, emit) => {
    body = JSON.parse(request);
    for (const event of events) emit(typeof event === 'string' ? event : JSON.stringify(event) + '\n');
  };
  const snapshots = [];
  const config = providerConfig(() => {
    const stream = ai.createAssistantMessageEventStream();
    const push = stream.push.bind(stream);
    stream.push = event => {
      if (event.type.startsWith('toolcall_')) snapshots.push(structuredClone(event.partial.content[event.contentIndex]));
      push(event);
    };
    return stream;
  }, exchange);
  const model = { ...config.models[0], api: config.api, provider: 'seed-broker' };
  const stream = config.streamSimple(model, input, options);
  assert.ok(stream instanceof ai.AssistantMessageEventStream);
  const output = await Array.fromAsync(stream);
  const result = await stream.result();
  const last = output.at(-1);
  assert.equal(last.message ?? last.error, result);
  assert.equal(last.reason, result.stopReason);
  return { body, result, output, snapshots, types: output.map(e => e.type) };
}

const answer = await run([text, text, usage, stop], { maxTokens: 10, temperature: 0, headers: { ignored: 'unused' } });
assert.deepEqual(answer.types, ['start', 'text_start', 'text_delta', 'text_delta', 'text_end', 'done']);
assert.equal(answer.result.content[0].text, 'HiHi');
assert.equal(answer.result.usage.input, 4);
assert.equal(answer.result.usage.output, 2);
assert.equal(answer.result.usage.totalTokens, 6);
assert.deepEqual(answer.body, { messages: [{ role: 'system', content: 'system' }, ...context.messages],
  tools: [{ type: 'function', function: tool }], max_tokens: 10, temperature: 0 });

const calls = await run([text, { ...delta, name: 'look', arguments: '{"n":' },
  { ...delta, index: 1, id: 'b' }, { ...delta, id: '1', name: 'up', arguments: '2}' }, use]);
assert.equal(calls.result.stopReason, 'toolUse');
assert.deepEqual(calls.result.content.slice(1), [
  { type: 'toolCall', id: 'a1', name: 'lookup', arguments: { n: 2 } },
  { type: 'toolCall', id: 'b', name: 'lookup', arguments: {} },
]);
assert.deepEqual(calls.output.filter(e => e.type === 'toolcall_delta').map(e => e.contentIndex), [1, 2, 1]);
assert.equal(calls.types.filter(t => t === 'toolcall_end').length, 2);
const history = [...context.messages, calls.result, ...['a1', 'b'].map(toolCallId => ({ role: 'toolResult',
  toolName: 'lookup', toolCallId, content: [{ type: 'text', text: 'ok' }] }))];
const replay = await run([text, { ...stop, finish_reason: 'length' }], {}, { messages: history });
assert.equal(replay.result.stopReason, 'length');
assert.deepEqual(replay.body.messages[1].tool_calls[0], { type: 'function', id: 'a1', function: { name: 'lookup', arguments: '{"n":2}' } });
assert.deepEqual(replay.body.messages[2], { role: 'tool', name: 'lookup', tool_call_id: 'a1', content: 'ok' });

for (const events of [[], [text], ['{\n'], [text, JSON.stringify(stop)], [stop, text], [text, stop, stop],
  [text, { ...stop, finish_reason: 'content_filter' }], [{ type: 'thinking' }, stop], [{ ...text, extra: true }, stop],
  [text, { ...usage, input_tokens: -1 }, stop], [delta, stop], [use], [{ ...delta, arguments: '[]' }, use],
  ['{"type":"error","type":"success","finish_reason":"stop"}\n'],
  [{ ...delta, arguments: '{"x":0,"x":1}' }, use],
  [{ ...delta, arguments: '{' }, use], [{ ...delta, index: 1 }, use], [{ ...delta, name: 'other' }, use],
  [{ ...delta, id: 'x'.repeat(129) }, use], [delta, { ...delta, index: 1 }, use],
  Array(18).fill({ ...text, text: 'x'.repeat(65000) }).concat(stop),
  ...['UPSTREAM_FAILURE', 'REJECTED', 'unknown'].map(code => [delta, { type: 'error', code }]),
  (_, emit) => {
    try { emit('invalid\n'); } catch { /* a faulty exchange cannot erase protocol errors */ }
    emit(JSON.stringify(stop) + '\n');
  },
  () => { throw Error('private'); }]) {
  const failed = await run(events);
  assert.equal(failed.result.stopReason, 'error');
  assert.equal(failed.types.at(-1), 'error');
  assert.doesNotMatch(failed.result.errorMessage, /unknown|private/);
  assert.deepEqual(failed.result.content, []);
}
assert.equal((await run([{ type: 'error', code: 'CANCELLED' }])).result.stopReason, 'aborted');
for (const [options, input] of [[{ reasoning: 'high' }], [{ maxTokens: 0 }], [{ timeoutMs: 0 }],
  [{}, { messages: [{ role: 'assistant', content: [{ type: 'thinking' }] }] }],
  [{}, { messages: [{ role: 'user', content: [{ type: 'image' }] }] }],
  [{}, { messages: Array(129).fill(context.messages[0]) }],
  [{}, { ...context, tools: [{ ...tool, parameters: { type: 'object', anyOf: [] } }] }]]) {
  const rejected = await run([text, stop], options, input);
  assert.equal(rejected.body, undefined);
  assert.equal(rejected.result.stopReason, 'error');
}
const regressions = [];
if (calls.snapshots[0].id !== 'a' || calls.snapshots[0].name !== 'look' || calls.snapshots[4].arguments.n !== 2) {
  regressions.push('missing live tool partials');
}
for (const raw of ['9007199254740993', '1.00000000000000001', '1e-500']) {
  const rounded = await run([{ ...delta, arguments: `{"n":${raw}}` }, use]);
  if (rounded.result.stopReason !== 'error') regressions.push(`rounded ${raw}`);
}
const row = `[${Array(240).fill('1e-6').join(',')}]`;
const compact = `{"values":[${Array(16).fill(row).join(',')}]}`;
assert.ok(compact.length < 32768 && JSON.stringify(JSON.parse(compact)).length > 32768);
const expanded = await run([{ ...delta, arguments: compact }, use]);
assert.equal(expanded.types.includes('toolcall_end'), false, 'unreplayable tool must not complete');
assert.equal(expanded.result.stopReason, 'error');
const precise = await run([{ ...delta, arguments: '{"n":1.2500}' }, use]);
assert.equal(precise.result.content[0].arguments.n, 1.25);
const large = { ...text, text: 'a'.repeat(40000) };
if ((await run([large, large, delta, use])).result.stopReason !== 'error') regressions.push('unreplayable text');
const split = { messages: [{ role: 'user', content: [large, large] }] };
if ((await run([text, stop], {}, split)).body) regressions.push('oversized joined input');
let late;
const cancel = new AbortController();
await run((_, emit) => { late = emit; cancel.abort(); }, { signal: cancel.signal });
try { late(JSON.stringify(stop) + '\n'); } catch { regressions.push('late callback threw'); }
assert.deepEqual(regressions, []);

for (const mode of ['before', 'during', 'deadline']) {
  const controller = new AbortController();
  if (mode === 'before') controller.abort();
  let observed;
  const failed = await run((_, emit, signal) => {
    observed = signal;
    if (mode === 'during') controller.abort();
    return new Promise(() => {});
  }, { signal: controller.signal, timeoutMs: 30 });
  assert.equal(failed.result.stopReason, mode === 'deadline' ? 'error' : 'aborted');
  assert.equal(observed?.aborted, mode === 'before' ? undefined : true);
  assert.equal(getEventListeners(controller.signal, 'abort').length, 0);
}
