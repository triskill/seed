"""Fixed synthetic child, run with python3 -B -c from the packaged backend directory."""
import asyncio
import os
import socket
import struct
import sys

from seed_backend.protected_pi import _SOCKET, _load_list

if not __debug__:
    raise RuntimeError('probe assertions disabled')
if sys.argv[1] == 'gap':
    try:
        asyncio.run(_load_list())
    except FileNotFoundError:
        sys.exit(0)
    raise AssertionError('socket survived retirement')
assert asyncio.run(_load_list()) == b'SEED1 MODELS\ntest-model 32768 8\n'
body = b'{"messages":[{"role":"user","content":"hello"}]}'
with socket.socket(socket.AF_UNIX) as peer:
    peer.settimeout(5)
    peer.connect(_SOCKET)
    credentials = peer.getsockopt(socket.SOL_SOCKET, socket.SO_PEERCRED, 12)
    assert struct.unpack('3i', credentials)[1] == os.getuid()
    peer.sendall(b'SEED1 CALL test-model %d\n' % len(body) + body)
    with peer.makefile('rb') as reply:
        assert reply.read(4096) == (b'{"type":"text","text":"hello"}\n'
                                    b'{"type":"success","finish_reason":"stop"}\n')
