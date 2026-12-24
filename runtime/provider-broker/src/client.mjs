import { Socket } from 'node:net';
import { isAbsolute } from 'node:path';
import { check } from './request.mjs';
import { catalogProvider } from './provider.mjs';

const modelId = /^[A-Za-z0-9][A-Za-z0-9._-]*(?:\/[A-Za-z0-9][A-Za-z0-9._-]*)*(?::[A-Za-z0-9][A-Za-z0-9._-]*)?$/;
let active = 0;

// A fresh full-duplex connection per operation. Never half-close after writing:
// the peer treats client EOF as cancellation, even after the last request byte.
async function transact(path, payload, limit, emit, signal) {
  signal.throwIfAborted();
  check(active < 2);
  const socket = new Socket();
  active++;
  const cancel = () => socket.destroy(new Error('Bridge interrupted'));
  const timer = setTimeout(cancel, limit === 16384 ? 10000 : 180000);
  try {
    socket.setTimeout(30000, cancel);
    signal.addEventListener('abort', cancel, { once: true });
    socket.connect({ path });
    socket.write(payload);
    const decoder = new TextDecoder('utf-8', { fatal: true, ignoreBOM: true });
    let pending = '';
    for await (const chunk of socket) {
      limit -= chunk.length;
      check(limit >= 0);
      const lines = decoder.decode(chunk, { stream: true }).split('\n');
      lines[0] = pending + lines[0];
      pending = lines.pop();
      for (const line of lines) {
        emit(line + '\n');
        signal.throwIfAborted();
      }
    }
    check(socket.readableEnded && !decoder.decode() && !pending);
  } finally {
    clearTimeout(timer);
    signal.removeEventListener('abort', cancel);
    socket.destroy();
    active--;
  }
}

export async function bridgeConfig(createStream, path) {
  check(isAbsolute(path) && !path.includes('\0') && path.isWellFormed() && Buffer.byteLength(path) <= 107);
  const catalog = new Map();
  let header = false;
  await transact(path, 'SEED1 LIST\n', 16384, line => {
    if (!header) {
      check(line === 'SEED1 MODELS\n');
      header = true;
      return;
    }
    const [id, context, output, ...extra] = line.slice(0, -1).split(' ');
    check(!extra.length && catalog.size < 32 && !catalog.has(id) && id.length <= 256 && modelId.test(id));
    check(/^[1-9][0-9]{0,6}$/.test(context) && /^[1-9][0-9]{0,4}$/.test(output));
    const contextWindow = Number(context), maxTokens = Number(output);
    check(contextWindow <= 8388608 && maxTokens <= 32768 && maxTokens <= contextWindow);
    catalog.set(id, { id, name: id, contextWindow, maxTokens });
  }, new AbortController().signal);
  check(catalog.size);
  return catalogProvider(createStream, [...catalog.values()], id => (body, emit, signal) => {
    const bytes = Buffer.byteLength(body);
    const header = `SEED1 CALL ${id} ${bytes}\n`;
    check(bytes >= 1 && bytes <= 262144 && Buffer.byteLength(header) <= 300);
    return transact(path, header + body, 1048576, emit, signal);
  }, 'Seed broker', 'local-placeholder');
}
