// Spawned only by PinnedExchangeTest. Stdout is exactly one bounded request, stdin is NDJSON.
import assert from 'node:assert/strict';
import { closeSync, writeSync } from 'node:fs';
import { join } from 'node:path';
import { pkg } from './pin.mjs';
import { providerConfig } from '../src/provider.mjs';

const ai = await import(join(pkg, 'node_modules/@earendil-works/pi-ai/dist/index.js'));
async function exchange(raw, emit, signal) {
  const request = Buffer.from(raw);
  assert.ok(request.length <= 4096);
  assert.equal(writeSync(1, request), request.length);
  closeSync(1);
  const decoder = new TextDecoder('utf-8', { fatal: true });
  let pending = '', total = 0;
  for await (const bytes of process.stdin) {
    signal.throwIfAborted();
    total += bytes.length;
    assert.ok(total <= 4096);
    pending += decoder.decode(bytes, { stream: true });
    let end;
    while ((end = pending.indexOf('\n')) >= 0) {
      emit(pending.slice(0, end + 1));
      pending = pending.slice(end + 1);
    }
  }
  assert.equal(pending + decoder.decode(), '');
}
const config = providerConfig(ai.createAssistantMessageEventStream, exchange);
const model = { ...config.models[0], api: config.api, provider: 'seed-broker' };
const stream = config.streamSimple(model, { messages: [{ role: 'user', content: 'hello' }] },
  { maxTokens: 8, timeoutMs: 10000 });
const events = await Array.fromAsync(stream);
assert.deepEqual(events.map(event => event.type), ['start', 'text_start', 'text_delta', 'text_end', 'done']);
const result = await stream.result();
assert.equal(result.stopReason, 'stop');
assert.deepEqual(result.content, [{ type: 'text', text: 'hello' }]);
