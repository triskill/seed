// Build-only adaptation of Pi 0.84.2. Never apply this to user-managed packages.
import { createHash } from 'node:crypto';
import { readFileSync, rmSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import pins from './pi-rpc-hashes.json' with { type: 'json' };

const hash = text => createHash('sha256').update(text).digest('hex');

function replace(text, match, replacement, count = 1) {
    const parts = text.split(match);
    if (parts.length !== count + 1) throw new Error(`expected ${count} occurrences of ${match}`);
    return parts.join(replacement);
}

export function patchModule(name, text, { before, after }) {
    if (hash(text) !== before) throw new Error(`${name}: unexpected upstream hash`);
    if (name === 'main.js') {
        // Consume the marker before Pi can pass its environment on to tools.
        const entry = 'export async function main(args, options) {';
        text = replace(text, entry, `${entry}
    const seedManaged = process.env.SEED_MANAGED_PI_RPC === "1";
    delete process.env.SEED_MANAGED_PI_RPC;`);
        text = replace(text, 'resourceLoaderOptions: {', `resourceLoaderOptions: {
                onMissingPackage: seedManaged && appMode === "rpc" ? async () => "skip" : undefined,`);
    } else if (name === 'core/resource-loader.js') {
        const init = 'this.packageManager = new DefaultPackageManager({';
        text = replace(text, init, `this.onMissingPackage = options.onMissingPackage;
        ${init}`);
        // Both normal reload and the pre-trust extension pass resolve packages.
        text = replace(text, 'this.packageManager.resolve()',
            'this.packageManager.resolve(this.onMissingPackage)', 2);
    } else {
        throw new Error(`unsupported Pi module: ${name}`);
    }
    if (hash(text) !== after) throw new Error(`${name}: unexpected output hash ${hash(text)}`);
    return text;
}

if (import.meta.main) {
    const dist = process.argv[2];
    const files = ['main.js', 'core/resource-loader.js'].map(name => {
        const path = join(dist, name);
        return [path, patchModule(name, readFileSync(path, 'utf8'), pins[name])];
    });
    // Validate both files before changing either. The resolver stays unmodified.
    const resolver = 'core/package-manager.js';
    if (hash(readFileSync(join(dist, resolver))) !== pins[resolver].after) {
        throw new Error(`${resolver}: unexpected upstream hash`);
    }
    for (const [path, text] of files) {
        writeFileSync(path, text);
        rmSync(`${path}.map`, { force: true });
    }
}
