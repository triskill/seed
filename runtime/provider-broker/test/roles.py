"""Opt-in host test only. Launch real protected runners with guest paths mapped to temp data."""
import asyncio
import json
import os
import shutil
import tempfile
from pathlib import Path

from seed_backend.pi_control import PiControlError
from seed_backend.protected_pi import ProtectedPi, _read_list

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]


async def exercise(home: Path) -> None:
    sock = str(home / 'bridge.sock')
    agent = home / 'agent'
    agent.mkdir()
    calls = []
    listings = []
    model = 'test-model'

    async def peer(reader, writer):
        try:
            async with asyncio.timeout(5):
                header = await reader.readline()
                if not header:
                    return
                if header == b'SEED1 LIST\n':
                    listings.append(model)
                    writer.write(f'SEED1 MODELS\n{model} 32768 8\n'.encode('ascii'))
                else:
                    command, length = header.rsplit(b' ', 1)
                    assert command == b'SEED1 CALL test-model' and 1 <= int(length) <= 262144
                    body = json.loads(await reader.readexactly(int(length)))
                    assert set(body) <= {'messages', 'tools', 'max_tokens', 'temperature'}
                    assert body['max_tokens'] == 8
                    calls.append({tool['function']['name'] for tool in body.get('tools', [])})
                    writer.write(b'{"type":"text","text":"hello"}\n{"type":"success","finish_reason":"stop"}\n')
                await writer.drain()
        finally:
            writer.close()

    profile = ProtectedPi(lambda: _read_list(sock))
    async with await asyncio.start_unix_server(peer, path=sock):
        for scenario in ('control', 'middleman', 'worker', 'drift'):
            role = 'control' if scenario == 'drift' else scenario
            runner = await profile.runner_for_role(role, 'seed-broker', 'test-model')
            if scenario == 'drift':
                # Swap the catalog between the Python selection and the CLI's LIST.
                model = 'test-model-v2'
            # Keep all arguments except guest-only file locations. Never invoke a host Pi installation.
            args = [arg.replace('/home/seed-protected/.pi/agent', str(agent))
                    .replace('/home/seed/backend/prompts/', str(ROOT / 'backend/prompts') + '/')
                    .replace('/opt/seed/provider-broker/', str(HERE.parent) + '/') for arg in runner.cmd[1:]]
            runner.cmd = [shutil.which('node'), '--import', str(HERE / 'offline.mjs'),
                          str(Path(os.environ['SEED_PI_PACKAGE']) / 'dist/cli.js'), *args]
            runner.env.update(HOME=str(home), TMPDIR=str(home), PI_CODING_AGENT_DIR=str(agent),
                              SEED_TEST_UNIX_SOCKET=sock)
            try:
                async with asyncio.timeout(20):
                    if scenario == 'drift':
                        try:
                            await runner.start()
                        except PiControlError:
                            assert not runner.ready and runner.pid is None
                            assert listings[-2:] == ['test-model', 'test-model-v2']
                            continue
                        raise AssertionError('drifting catalog admitted')
                    await runner.start()
                    assert runner.ready
                    assert (await runner.rpc_request({'type': 'prompt', 'message': 'hello'}))['success']
                    async for line in runner.read_lines():
                        # Pi emits a first-run session warning on the merged stderr stream.
                        if line.startswith('Warning: No project session found with id '):
                            continue
                        event = json.loads(line)
                        assert event['type'] != 'tool_execution_start'
                        if event['type'] == 'agent_end':
                            break
                    answer = (await runner.rpc_request({'type': 'get_messages'}))['data']['messages'][-1]
                    assert answer['stopReason'] == 'stop', f'{role}: unexpected stop reason'
                    assert answer['content'] == [{'type': 'text', 'text': 'hello'}]
            finally:
                await runner.stop()
    assert len(calls) == 3 and not calls[0]
    assert calls[1] == {'read', 'grep', 'find', 'ls'}
    assert {'read', 'write', 'edit', 'bash'} <= calls[2]


if __name__ == '__main__':
    if not __debug__:
        raise RuntimeError('test assertions must be enabled')
    with tempfile.TemporaryDirectory(prefix='seed-role-', dir='/tmp') as tmp:
        os.chdir(tmp)
        asyncio.run(exercise(Path(tmp)))
    print('PASS: protected Pi role startup, catalog drift rejection, prompt and tool sets')
