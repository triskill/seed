"""Run the disposable mapping scripts against two synthetic host listeners, not PRoot."""
import asyncio
import json
import os
import shutil
import signal
import sys
import tempfile
from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
ASSETS = ROOT / 'android/broker-fixture-client/src/guestTest/assets'


async def exercise(home: Path, backend: Path, provider: Path) -> None:
    sock = home / 'bridge.sock'
    shutil.copyfile(ASSETS / 'mapping.sh', home / 'mapping.sh')
    # Redirect the same fixed guest paths as the role harness, never the active app.
    (home / 'mapping.py').write_text(
        f'import seed_backend.protected_pi as profile\nprofile._SOCKET = {str(sock)!r}\n'
        + (ASSETS / 'mapping.py').read_text())
    (home / 'mapping.mjs').write_text((ASSETS / 'mapping.mjs').read_text().replace(
        '/opt/seed/provider-broker/', provider.as_uri() + '/'))
    operations = []

    async def peer(reader, writer):
        try:
            async with asyncio.timeout(5):
                header = await reader.readline()
                if header == b'SEED1 LIST\n':
                    operations.append('list')
                    writer.write(b'SEED1 MODELS\ntest-model 32768 8\n')
                else:
                    prefix, size = header.rsplit(b' ', 1)
                    assert prefix == b'SEED1 CALL test-model' and 1 <= int(size) <= 262144
                    request = json.loads(await reader.readexactly(int(size)))
                    assert request['messages'] == [{'role': 'user', 'content': 'hello'}]
                    operations.append('call')
                    writer.write(b'{"type":"text","text":"hello"}\n{"type":"success","finish_reason":"stop"}\n')
                await writer.drain()
        finally:
            writer.close()

    env = dict(HOME=str(home), PATH=f'{Path(sys.executable).parent}:{Path(shutil.which("node")).parent}:/usr/bin:/bin',
               PYTHONPATH=str(backend), SEED_TEST_UNIX_SOCKET=str(sock),
               NODE_OPTIONS=f'--import={Path(__file__).resolve().with_name("offline.mjs").as_uri()}')
    child = None
    try:
        async def wait_for(phase):
            while not (home / f'{phase}.done').exists():
                assert child.returncode is None, f'probe exited during {phase}'
                await asyncio.sleep(.02)

        async with asyncio.timeout(25):
            async with await asyncio.start_unix_server(peer, path=sock):
                child = await asyncio.create_subprocess_exec('/bin/sh', str(home / 'mapping.sh'), cwd=home, env=env,
                                                             start_new_session=True, stdout=asyncio.subprocess.PIPE)
                await wait_for('first')
            sock.unlink(missing_ok=True)
            (home / 'first.resume').touch()
            await wait_for('gap')
            assert operations == ['list', 'call'] * 2
            async with await asyncio.start_unix_server(peer, path=sock):
                (home / 'gap.resume').touch()
                await wait_for('second')
                stdout, _ = await child.communicate()
            assert child.returncode == 0 and stdout == b'MAPPING_OK\n'
            assert operations == ['list', 'call'] * 4
    finally:
        if child is not None and child.returncode is None:
            try:
                os.killpg(child.pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
            await child.wait()


if __name__ == '__main__':
    if not __debug__:
        raise RuntimeError('test assertions must be enabled')
    with tempfile.TemporaryDirectory(prefix='seed-map-', dir='/tmp') as tmp:
        asyncio.run(exercise(Path(tmp), ROOT / 'backend', ROOT / 'runtime/provider-broker'))
    print('PASS: host mapping scripts, first session / no socket / second session')
