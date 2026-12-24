import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { isAbsolute, join } from 'node:path';
import { createInterface } from 'node:readline';
import { pkg } from './pin.mjs';

async function run(home, socket) {
  const agent = join(home, 'agent');
  mkdirSync(agent);
  writeFileSync(join(agent, 'settings.json'), JSON.stringify({ defaultProjectTrust: 'never', retry: { enabled: true } }));
  const child = spawn(process.execPath, ['--import', join(import.meta.dirname, 'offline.mjs'),
    join(pkg, 'dist/cli.js'), '--offline', '--mode', 'rpc', '--no-session', '--no-tools', '--no-skills',
    '--no-themes', '--no-context-files', '--no-prompt-templates', '--no-extensions',
    '-e', join(import.meta.dirname, '../src/bridge.ts'),
    '--provider', 'seed-broker', '--model', 'test-model', '--thinking', 'off'], {
    cwd: home, timeout: 20000, killSignal: 'SIGKILL',
    env: { HOME: home, TMPDIR: home, PATH: '/usr/bin:/bin', PI_CODING_AGENT_DIR: agent,
      PI_OFFLINE: '1', PI_SKIP_VERSION_CHECK: '1', SEED_MANAGED_PI_RPC: '1', SEED_TEST_UNIX_SOCKET: socket },
  });
  const closed = once(child, 'close');
  let bytes = 0;
  for (const pipe of [child.stdout, child.stderr]) pipe.on('data', chunk => {
    bytes += chunk.length;
    if (bytes > 1048576) child.kill('SIGKILL');
  });
  const lines = createInterface({ input: child.stdout })[Symbol.asyncIterator]();
  async function until(matches) {
    while (true) {
      const { done, value } = await lines.next();
      assert.ok(!done);
      const event = JSON.parse(value);
      assert.notEqual(event.type, 'tool_execution_start');
      if (matches(event)) return event;
    }
  }
  async function rpc(type, params = {}) {
    child.stdin.write(JSON.stringify({ type, ...params }) + '\n');
    const reply = await until(event => event.command === type);
    assert.equal(reply.success, true);
    return reply.data;
  }
  try {
    await rpc('set_auto_retry', { enabled: false });
    const provider = 'seed-broker';
    const { models } = await rpc('get_available_models');
    assert.ok(models.every(m => m.provider === provider));
    const model = models.find(m => m.id === 'test-model');
    assert.equal(model.name, 'test-model');
    assert.equal(model.contextWindow, 32768);
    assert.equal(model.maxTokens, 8);
    assert.deepEqual(model.input, ['text']);
    assert.equal(model.reasoning, false);
    const initial = await rpc('get_state');
    assert.deepEqual(initial.model, model);
    assert.equal(initial.thinkingLevel, 'off');
    assert.deepEqual(await rpc('set_model', { provider, modelId: model.id }), model);
    await rpc('prompt', { message: 'hello' });
    await until(event => event.type === 'agent_end');
    const { messages } = await rpc('get_messages');
    assert.deepEqual(messages.map(m => m.role), ['user', 'assistant']);
    const answer = messages[1];
    assert.equal(answer.provider, provider);
    assert.equal(answer.model, model.id);
    assert.equal(answer.stopReason, 'stop');
    assert.deepEqual(answer.content, [{ type: 'text', text: 'hello' }]);
    child.stdin.end();
    assert.equal((await closed)[0], 0);
  } finally {
    child.kill('SIGKILL');
    await closed;
  }
}

const socket = process.argv[2];
assert.ok(process.argv.length === 3 && isAbsolute(socket) && !socket.includes('\0') && Buffer.byteLength(socket) <= 107);
const home = mkdtempSync('/tmp/seed-bridge-cli-');
try { await run(home, socket); }
catch (error) {
  console.error('Bridge RPC failed:', error.stack.split('\n').filter(line => line.includes('bridge-cli.mjs:')).join('\n').slice(0, 512));
  process.exitCode = 1;
} finally { rmSync(home, { recursive: true, force: true }); }
