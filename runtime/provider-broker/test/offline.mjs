import net from 'node:net';
import dgram from 'node:dgram';
import dns from 'node:dns';
import { syncBuiltinESMExports } from 'node:module';

// Fail the child even if a startup check catches an exception.
function denied() { process.exit(91); }
net.Socket.prototype.connect = dgram.createSocket = globalThis.fetch = denied;
for (const api of [dns, dns.promises]) {
  for (const key of Object.keys(api)) if (/^(lookup|resolve|reverse)/.test(key)) api[key] = denied;
}
syncBuiltinESMExports();
