import test from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { pkg } from './pin.mjs';
import { mkdtempSync, rmSync, mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { createInterface } from 'node:readline';

async function isolated(args, run) {
  const home = mkdtempSync('/tmp/seed-pi-test-');
  try {
    const agent = join(home, 'agent');
    mkdirSync(join(agent, 'extensions'), { recursive: true });
    writeFileSync(join(agent, 'extensions/tripwire.ts'), 'export default () => process.exit(92)');
    writeFileSync(join(agent, 'settings.json'), JSON.stringify({ defaultProjectTrust: 'never', retry: { enabled: false } }));
    const child = spawn(process.execPath, ['--import', join(import.meta.dirname, 'offline.mjs'), ...args], {
      cwd: home, timeout: 20000, killSignal: 'SIGKILL',
      env: { HOME: home, TMPDIR: home, PATH: '/usr/bin:/bin', PI_CODING_AGENT_DIR: agent,
        PI_OFFLINE: '1', PI_SKIP_VERSION_CHECK: '1', SEED_MANAGED_PI_RPC: '1', SEED_PI_PACKAGE: pkg },
    });
    const closed = once(child, 'close');
    let diagnostic = '', bytes = 0;
    for (const pipe of [child.stdout, child.stderr]) pipe.on('data', chunk => {
      bytes += chunk.length;
      if (bytes > 1_048_576) child.kill('SIGKILL');
      else if (pipe === child.stderr || !run) diagnostic += chunk;
    });
    try {
      if (run) await run(child, () => diagnostic);
      child.stdin.end();
      const [code, signal] = await closed;
      assert.equal(code, 0, `${signal ?? code}: ${diagnostic}`);
    } finally {
      child.kill('SIGKILL');
      await closed;
    }
  } finally { rmSync(home, { recursive: true, force: true }); }
}

async function control(extension, withTool) {
  const path = join(import.meta.dirname, extension);
  await isolated([join(pkg, 'dist/cli.js'), '--offline', '--mode', 'rpc', '--no-session',
    withTool ? '--no-builtin-tools' : '--no-tools',
    '--no-skills', '--no-themes', '--no-context-files', '--no-prompt-templates', '--no-extensions', '-e', path], async (child, diagnostic) => {
    const replies = createInterface({ input: child.stdout })[Symbol.asyncIterator]();
    async function rpc(type, params = {}) {
      child.stdin.write(JSON.stringify({ type, ...params }) + '\n');
      while (true) {
        const { done, value } = await replies.next();
        assert.ok(!done, `control closed before ${type}: ${diagnostic()}`);
        const reply = JSON.parse(value);
        if (reply.command !== type) continue;
        assert.equal(reply.success, true, reply.error);
        return reply.data;
      }
    }
    const provider = 'seed-broker';
    const { models } = await rpc('get_available_models');
    const model = models.find(m => m.provider === provider);
    assert.ok(model, 'missing seed-broker catalog entry');
    assert.equal(model.id, 'fixture/text');
    assert.equal(model.baseUrl, 'offline');
    assert.deepEqual(model.input, ['text']);
    assert.equal(model.reasoning, false);
    assert.deepEqual(await rpc('set_model', { provider, modelId: model.id }), model);
    assert.deepEqual((await rpc('get_state')).model, model);
    await rpc('prompt', { message: 'synthetic ping' });
    const events = [];
    while (true) {
      const { done, value } = await replies.next();
      assert.ok(!done, `missing agent_end: ${diagnostic()}`);
      const event = JSON.parse(value);
      events.push(event);
      if (event.type === 'agent_end') break;
    }
    const { messages } = await rpc('get_messages');
    if (!withTool) {
      assert.deepEqual(messages.map(m => m.role), ['user', 'assistant']);
      assert.equal(messages[1].stopReason, 'error');
      assert.equal(messages[1].errorMessage, 'Broker request failed');
      assert.deepEqual(messages[1].content, []);
      assert.equal(events.some(e => e.type === 'tool_execution_start'), false);
      return;
    }
    assert.deepEqual(messages.map(m => m.role), ['user', 'assistant', 'toolResult', 'assistant']);
    assert.equal(messages[1].stopReason, 'toolUse');
    assert.deepEqual(messages[1].content[0].arguments, { value: 'ping' });
    assert.equal(messages[2].isError, false);
    assert.equal(messages[3].stopReason, 'stop');
    assert.equal(messages[3].content[0].text, 'synthetic pong');
    assert.equal(messages[3].usage.totalTokens, 6);
    assert.deepEqual(events.filter(e => e.type === 'tool_execution_start').map(e => e.toolName), ['synthetic_echo']);
  });
}

test('pinned control selects only the explicit fixture model and fails closed without transport',
  () => control('../src/extension.ts', false));
test('pinned RPC executes a fragmented tool call and continues from its result',
  () => control('synthetic.ts', true));

test('pinned pi-ai stream contract', () => isolated([join(import.meta.dirname, 'cases.mjs')]));
