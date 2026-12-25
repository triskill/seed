import assert from 'node:assert/strict';
import { bridgeConfig } from '/opt/seed/provider-broker/src/client.mjs';

const path = '/run/seed-broker/bridge.sock';
function stream() {
  const { promise, resolve } = Promise.withResolvers();
  return { promise, push(event) { if (event.message || event.error) resolve(event.message ?? event.error); }, end() {} };
}
if (process.argv[2] === 'gap') {
  await assert.rejects(bridgeConfig(stream, path), { code: 'ENOENT' });
} else {
  const config = await bridgeConfig(stream, path);
  assert.deepEqual(config.models.map(model => model.id), ['test-model']);
  const answer = await config.streamSimple({ ...config.models[0], provider: 'seed-broker', api: config.api },
    { messages: [{ role: 'user', content: 'hello' }] }).promise;
  assert.equal(answer.stopReason, 'stop');
  assert.deepEqual(answer.content, [{ type: 'text', text: 'hello' }]);
}
