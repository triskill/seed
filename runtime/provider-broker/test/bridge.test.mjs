import test from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:net';
import { once } from 'node:events';
import { mkdtempSync, rmSync } from 'node:fs';
import { join } from 'node:path';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { pkg } from './pin.mjs';
import { bridgeConfig } from '../src/client.mjs';

const catalog = 'SEED1 MODELS\ntest-model 32768 8\n';
const stop = '{"type":"success","finish_reason":"stop"}\n';
const text = value => JSON.stringify({ type: 'text', text: value }) + '\n';
async function peer(t, handle) {
  const home = mkdtempSync('/tmp/seed-peer-');
  const path = join(home, 'socket');
  const sockets = new Set();
  const server = createServer(socket => {
    sockets.add(socket);
    socket.on('close', () => sockets.delete(socket));
    socket.on('error', () => {});
    let data = Buffer.alloc(0);
    socket.on('data', chunk => {
      data = Buffer.concat([data, chunk]);
      const end = data.indexOf(10);
      if (end < 0) return;
      const header = data.toString('utf8', 0, end);
      if (header === 'SEED1 LIST') return handle(socket);
      const match = /^SEED1 CALL test-model ([1-9]\d*)$/.exec(header);
      assert.ok(match);
      const body = data.subarray(end + 1);
      if (body.length < Number(match[1])) return;
      assert.equal(body.length, Number(match[1]));
      const request = JSON.parse(body);
      assert.equal(request.max_tokens, 8);
      assert.equal(request.tools, undefined);
      handle(socket, request);
    });
  });
  server.listen(path);
  await once(server, 'listening');
  t.after(() => {
    for (const socket of sockets) socket.destroy();
    server.close();
    rmSync(home, { recursive: true, force: true });
  });
  return { path, home };
}
function stream() {
  const { promise, resolve } = Promise.withResolvers();
  return { promise, push(event) { if (event.message || event.error) resolve(event.message ?? event.error); }, end() {} };
}
function call(config, options, id = 'test-model') {
  return config.streamSimple({ ...config.models[0], id, provider: 'seed-broker', api: config.api },
    { messages: [{ role: 'user', content: 'hé' }] }, options).promise;
}

test('catalog rejects invalid framing, IDs, caps, versions and duplicates', async t => {
  let response;
  const { path } = await peer(t, socket => socket.end(response));
  for (response of ['', 'SEED1 MODELS\n', catalog.replace('1 ', '2 '), catalog.trimEnd(), catalog + 'test-model 1 1\n',
    'SEED1 MODELS\n' + Array.from({ length: 33 }, (_, i) => `${i} 1 1\n`).join(''), 'x'.repeat(16385),
    ...['/x', '-x', 'a//b', 'a:b:c', 'é', 'x'.repeat(257)].map(id => `SEED1 MODELS\n${id} 1 1\n`),
    ...['0 1', '01 1', '1 2', '2 0', '8388609 1', '50000 32769', '1 1\r'].map(caps => `SEED1 MODELS\nx ${caps}\n`)]) {
    await assert.rejects(bridgeConfig(stream, path));
  }
  response = catalog + 'org/m.1:v2 8388608 32768\n';
  assert.deepEqual((await bridgeConfig(stream, path)).models.map(m => m.name), ['test-model', 'org/m.1:v2']);
});

test('approved calls only, split UTF-8, strict EOF and terminal errors', async t => {
  let reply, calls = 0;
  const { path } = await peer(t, (socket, body) => {
    if (!body) return socket.end(catalog);
    calls++;
    assert.equal(body.messages[0].content, 'hé');
    if (reply) return socket.end(reply);
    const bytes = Buffer.from(text('é') + stop);
    const split = bytes.indexOf(0xc3) + 1;
    socket.write(bytes.subarray(0, split));
    setTimeout(() => socket.end(bytes.subarray(split)), 10);
  });
  const config = await bridgeConfig(stream, path);
  assert.equal((await call(config, {}, 'other')).stopReason, 'error');
  assert.equal((await call(config, { maxTokens: 9 })).stopReason, 'error');
  assert.equal(calls, 0);
  assert.equal((await call(config)).content[0].text, 'é');
  for (reply of [text('x'), stop.trimEnd(), stop + 'x', stop + stop, text('x') + '{"type":"error","code":"REJECTED"}\n',
    Buffer.from(text('ÿ') + stop, 'latin1'), ' '.repeat(1048576) + stop]) {
    assert.equal((await call(config)).stopReason, 'error');
  }
});

test('abort and deadline close stalled calls; no queue', { timeout: 5000 }, async t => {
  const started = [], closed = [];
  const ready = Promise.withResolvers();
  const { path } = await peer(t, (socket, body) => {
    if (!body) return socket.end(catalog);
    started.push(socket);
    closed.push(once(socket, 'end'));
    if (started.length === 2) ready.resolve();
  });
  const config = await bridgeConfig(stream, path);
  const control = new AbortController();
  const first = call(config, { signal: control.signal });
  const second = call(config, { timeoutMs: 500 });
  await ready.promise;
  assert.equal((await call(config)).stopReason, 'error');
  control.abort();
  assert.equal((await first).stopReason, 'aborted');
  assert.equal((await second).stopReason, 'error');
  await Promise.all(closed);
  assert.equal(started.length, 2);
});

test('standalone pinned CLI uses explicit guest extension', async t => {
  let calls = 0, listing = catalog, failed = false;
  const { path, home } = await peer(t, (socket, body) => {
    if (!body) return socket.end(listing);
    calls++;
    assert.deepEqual(body.messages.at(-1), { role: 'user', content: 'hello' });
    socket.end(failed ? '{"type":"error","code":"UPSTREAM_FAILURE"}\n' : text('hello') + stop);
  });
  const run = () => promisify(execFile)(process.execPath, [join(import.meta.dirname, 'bridge-cli.mjs'), path], {
    cwd: home, env: { HOME: home, PATH: process.env.PATH, SEED_PI_PACKAGE: pkg }, timeout: 25000,
  });
  await run();
  failed = true;
  await assert.rejects(run(), { code: 1 });
  assert.equal(calls, 2, 'one failed request, no retry');
  for (listing of [catalog.replace('SEED1', 'SEED2'), catalog.replace('test-model', 'test-model-v2')]) {
    await assert.rejects(run(), { code: 1 });
  }
  assert.equal(calls, 2, 'invalid or changed catalog must not dispatch');
});
