import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';
import { ensureTool, getToolPath } from '../pi-tools-manager.mjs';

test('Pi resolves only the two packaged helpers, not a local cache or PATH', async (t) => {
    t.mock.method(fs, 'accessSync', (path, mode) => {
        assert.ok(['/usr/bin/fd', '/usr/bin/rg'].includes(path));
        assert.equal(mode, fs.constants.X_OK);
    });
    for (const tool of ['fd', 'rg']) {
        assert.equal(getToolPath(tool), `/usr/bin/${tool}`);
        assert.equal(await ensureTool(tool), `/usr/bin/${tool}`);
    }
    assert.equal(getToolPath('../bin/sh'), null);
    assert.equal(await ensureTool('constructor'), undefined);
});

test('missing or non-executable tool warns locally without fetching a replacement', async (t) => {
    t.mock.method(fs, 'accessSync', () => { throw new Error('unavailable'); });
    const fetch = t.mock.method(globalThis, 'fetch', async () => { throw new Error('no network'); });
    const events = [];
    assert.equal(await ensureTool('rg', event => events.push(event)), undefined);
    assert.equal(fetch.mock.callCount(), 0);
    assert.deepEqual(events.map(event => event.type), ['warning']);
    assert.match(events[0].message, /rg/);
});
