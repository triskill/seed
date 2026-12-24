import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { isAbsolute, join } from 'node:path';

export const pkg = process.env.SEED_PI_PACKAGE;
assert.ok(pkg && isAbsolute(pkg), 'Set SEED_PI_PACKAGE to the absolute extracted Pi package');
for (const [dir, name] of [['', 'pi-coding-agent'], ['node_modules/@earendil-works/pi-ai', 'pi-ai']]) {
  const manifest = JSON.parse(readFileSync(join(pkg, dir, 'package.json'), 'utf8'));
  assert.equal(manifest.name, `@earendil-works/${name}`);
  assert.equal(manifest.version, '0.84.2');
}
const hashes = JSON.parse(readFileSync(join(import.meta.dirname, '../../../scripts/pi-rpc-hashes.json'), 'utf8'));
for (const [file, { after }] of Object.entries(hashes)) {
  const actual = createHash('sha256').update(readFileSync(join(pkg, 'dist', file))).digest('hex');
  assert.equal(actual, after, `unreviewed Pi module: ${file}`);
}
