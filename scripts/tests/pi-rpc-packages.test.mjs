// Exercise the installed distribution, not a copy of Pi's resolution logic.
// This is a mandatory offline image-build test; host fixtures need no Pi install.
import assert from 'node:assert/strict';
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { after, test } from 'node:test';
import { pathToFileURL } from 'node:url';

const dist = resolve(process.env.PI_TEST_DIST);
const home = mkdtempSync(join(tmpdir(), 'seed-pi-'));
const cwd = join(home, 'workspace');
const agentDir = join(home, 'agent');
const project = join(cwd, '.pi');
mkdirSync(project, { recursive: true });
mkdirSync(agentDir);
process.chdir(cwd);
after(() => { process.chdir(tmpdir()); rmSync(home, { recursive: true, force: true }); });
// Isolate Pi's config and make external tools unavailable even if a mock regresses.
process.env = { HOME: home, PI_CODING_AGENT_DIR: agentDir, PATH: join(home, 'empty') };
globalThis.fetch = () => assert.fail('unexpected fetch');
const load = path => import(pathToFileURL(join(dist, path)));
const { main } = await load('main.js');
const { ModelRuntime } = await load('core/model-runtime.js');
const { DefaultResourceLoader } = await load('core/resource-loader.js');
const { restoreStdout } = await load('core/output-guard.js');

// Capture the loader wired by real CLI parsing, before any provider or RPC activity.
async function startup(t, { managed = true, mode = 'rpc', control = false } = {}) {
    if (managed) process.env.SEED_MANAGED_PI_RPC = '1';
    else delete process.env.SEED_MANAGED_PI_RPC;
    t.mock.method(ModelRuntime, 'create', async () => ({}));
    const stop = new Error('loader ready');
    let loader;
    const capture = t.mock.method(DefaultResourceLoader.prototype, 'reload', async function () {
        loader = this;
        throw stop;
    });
    try {
        const args = ['--mode', mode, '--no-session'];
        if (control) args.push('--no-extensions', '--no-tools');
        await assert.rejects(main(args), error => error === stop);
    } finally {
        restoreStdout();
        capture.mock.restore();
    }
    const calls = [];
    const pm = loader.packageManager;
    pm.getLegacyGlobalNpmInstallPath = () => undefined;
    pm.installParsedSource = async (source, scope) => calls.push([source.type, scope]);
    pm.refreshTemporaryGitSource = async () => assert.fail('unexpected Git refresh');
    return { loader, pm, calls };
}

function settings(dir, packages) {
    const path = join(dir, 'settings.json');
    const text = JSON.stringify({ packages });
    writeFileSync(path, text);
    return () => assert.equal(readFileSync(path, 'utf8'), text);
}

const missing = ['npm:seed-missing', 'git:github.com/test/seed-missing'];
for (const control of [false, true]) {
    test(`managed ${control ? 'control' : 'chat'}: no implicit installs during trust bootstrap or reload`, async t => {
        settings(agentDir, []);
        settings(project, []);
        const { loader, calls } = await startup(t, { control });
        await loader.reload();
        assert.deepEqual(calls, []);
        const checkUser = settings(agentDir, missing);
        const checkProject = settings(project, ['npm:project-missing']);
        await loader.reload({ resolveProjectTrust: async () => false });
        assert.deepEqual(loader.settingsManager.getProjectSettings(), {});
        await loader.reload({ resolveProjectTrust: async () => true });
        assert.deepEqual(loader.settingsManager.getProjectSettings().packages, ['npm:project-missing']);
        await loader.reload();
        assert.deepEqual(calls, []);
        assert.equal(process.env.SEED_MANAGED_PI_RPC, undefined);
        checkUser();
        checkProject();
    });
}

test('installed packages and local prompts still load; mismatched versions and removed packages are skipped', async t => {
    settings(project, []);
    const check = settings(agentDir, ['npm:present@1.0.0', 'npm:wrong@2.0.0', 'git:github.com/test/present', './local']);
    const { loader, calls } = await startup(t);
    const npm = join(agentDir, 'npm/node_modules');
    for (const [path, name] of [[join(npm, 'present'), 'npm'], [join(npm, 'wrong'), 'wrong'],
        [join(agentDir, 'git/github.com/test/present'), 'git'], [join(agentDir, 'local'), 'local']]) {
        mkdirSync(join(path, 'prompts'), { recursive: true });
        writeFileSync(join(path, 'package.json'), '{"version":"1.0.0"}');
        writeFileSync(join(path, 'prompts', `${name}.md`), 'test prompt');
    }
    await loader.reload();
    assert.deepEqual(calls, []);
    assert.deepEqual(loader.getPrompts().prompts.map(p => p.name).sort(), ['git', 'local', 'npm']);
    rmSync(npm, { recursive: true });
    rmSync(join(agentDir, 'git'), { recursive: true });
    await loader.reload();
    assert.deepEqual(calls, []);
    assert.deepEqual(loader.getPrompts().prompts.map(p => p.name), ['local']);
    check();
});

for (const options of [{ managed: false }, { mode: 'json' }]) {
    test(`unmanaged resolution retains upstream behavior: ${JSON.stringify(options)}`, async t => {
        settings(project, []);
        settings(agentDir, missing);
        const { loader, calls } = await startup(t, options);
        await loader.reload();
        assert.deepEqual(calls, [['npm', 'user'], ['git', 'user']]);
    });
}

test('explicit package installation still reaches the installer', async t => {
    const { pm } = await startup(t);
    const calls = [];
    pm.installNpm = async () => calls.push('npm');
    pm.installGit = async () => calls.push('git');
    for (const source of missing) await pm.install(source);
    assert.deepEqual(calls, ['npm', 'git']);
});
