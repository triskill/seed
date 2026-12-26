// Seed's replacement for Pi 0.84.2 dist/utils/tools-manager.js in Alpine.
// A missing tool is a local runtime problem. Never fetch a native replacement.
import fs from 'node:fs';

export function getToolPath(tool) {
    if (tool !== 'fd' && tool !== 'rg') return null;
    const path = `/usr/bin/${tool}`;
    try {
        fs.accessSync(path, fs.constants.X_OK);
        return path;
    } catch {
        return null;
    }
}

export async function ensureTool(tool, onStatus) {
    const path = getToolPath(tool);
    if (!path) {
        onStatus?.({ type: 'warning', message: `Bundled ${tool} unavailable. Check the Seed runtime.` });
    }
    return path ?? undefined;
}
