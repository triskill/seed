import net from 'node:net';
import dgram from 'node:dgram';
import dns from 'node:dns';
import { syncBuiltinESMExports } from 'node:module';

// Fail the child even if a startup check catches an exception.
function denied() { process.exit(91); }
const connect = net.Socket.prototype.connect;
const peer = process.env.SEED_TEST_UNIX_SOCKET;
net.Socket.prototype.connect = function (options) {
  if (!peer?.startsWith('/') || peer.includes('\0') || Buffer.byteLength(peer) > 107 ||
      options?.path !== '/run/seed-broker/bridge.sock' || options.port !== undefined) denied();
  return connect.call(this, { path: peer });
};
dgram.createSocket = globalThis.fetch = denied;
for (const api of [dns, dns.promises]) {
  for (const key of Object.keys(api)) if (/^(lookup|resolve|reverse)/.test(key)) api[key] = denied;
}
syncBuiltinESMExports();
