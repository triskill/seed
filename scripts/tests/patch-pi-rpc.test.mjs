import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { test } from 'node:test';
import { patchModule } from '../patch-pi-rpc.mjs';

const hash = text => createHash('sha256').update(text).digest('hex');
const call = 'this.packageManager.resolve()';
const loader = `this.packageManager = new DefaultPackageManager({\n${call}\n${call}`;

test('loader patch requires both the pre-trust and regular resolution sites', () => {
    for (const text of [loader.replace(call, ''), `${loader}\n${call}`]) {
        assert.throws(() => patchModule('core/resource-loader.js', text, { before: hash(text) }), /expected 2/);
    }
});

test('input drift, stale output pins and unsupported files fail closed', () => {
    const pins = { before: hash(loader), after: hash(loader) };
    assert.throws(() => patchModule('core/resource-loader.js', loader + ' ', pins), /upstream hash/);
    assert.throws(() => patchModule('core/resource-loader.js', loader, pins), /output hash/);
    assert.throws(() => patchModule('other.js', loader, pins), /unsupported/);
});
