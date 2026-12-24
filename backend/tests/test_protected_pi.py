"""Synthetic LIST replies only; no child processes or real broker."""
import asyncio
import json
import socket
import subprocess
import tempfile
from unittest.mock import AsyncMock

import pytest

from seed_backend import protected_pi

from seed_backend.pi_control import PiControlError
from seed_backend.pi_runner import PiRunner, PiRunnerNotRunning
from seed_backend.protected_pi import ProtectedPi, parse_catalog

HEADER = b'SEED1 MODELS\n'
MODEL = 'org/a.b-2_x:free'
REPLY = HEADER + MODEL.encode() + b' 8388608 32768\nx 1 1\n'
PUBLIC = {
    'provider': 'seed-broker', 'id': MODEL, 'name': MODEL,
    'contextWindow': 8388608, 'maxTokens': 32768, 'input': ['text'],
    'supportsThinking': False, 'thinkingLevels': ['off'],
}


@pytest.fixture
def anyio_backend():
    return 'asyncio'


@pytest.fixture
def socket_path():
    with tempfile.TemporaryDirectory(dir='/tmp') as directory:
        yield f'{directory}/bridge.sock'


@pytest.mark.anyio
async def test_default_list_missing_socket(monkeypatch, socket_path):
    assert protected_pi._SOCKET == '/run/seed-broker/bridge.sock'
    assert protected_pi._TIMEOUT == 5
    monkeypatch.setattr(protected_pi, '_SOCKET', socket_path)
    with pytest.raises(PiControlError, match='catalog unavailable'):
        await ProtectedPi().get_available_models()


@pytest.mark.anyio
@pytest.mark.parametrize('case', ['split', 'malformed', 'oversize', 'cancel', 'timeout'])
async def test_unix_list(monkeypatch, socket_path, case):
    loop = asyncio.get_running_loop()
    if case == 'timeout':
        monkeypatch.setattr(protected_pi, '_TIMEOUT', 0.15)
    profile = ProtectedPi(lambda: protected_pi._read_list(socket_path))
    with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as server:
        server.setblocking(False)
        server.bind(socket_path)
        server.listen(1)
        async with asyncio.timeout(1), asyncio.TaskGroup() as group:
            # Capture expected errors inside the task so TaskGroup doesn't cancel the peer.
            async def fetch():
                if case in ('malformed', 'oversize', 'timeout'):
                    with pytest.raises(PiControlError):
                        await profile.get_available_models()
                else:
                    return await profile.get_available_models()

            task = group.create_task(fetch())
            peer, _ = await loop.sock_accept(server)
            with peer:
                request = b''
                while not request.endswith(b'\n'):
                    chunk = await loop.sock_recv(peer, 64)
                    assert chunk
                    request += chunk
                assert request == b'SEED1 LIST\n'
                with pytest.raises(BlockingIOError):
                    peer.recv(1)  # No extra request or client half-close.
                if case == 'oversize':
                    await loop.sock_sendall(peer, b'x' * 16384)
                    await asyncio.sleep(0.01)
                    assert not task.done()
                    await loop.sock_sendall(peer, b'x')
                else:
                    await loop.sock_sendall(peer, REPLY[:5])
                    await asyncio.sleep(0.01)
                    await loop.sock_sendall(peer, REPLY[5:] if case != 'malformed' else b'bad\n')
                    await asyncio.sleep(0.01)
                    assert not task.done()  # Even a complete catalog requires EOF.
                    if case in ('split', 'malformed'):
                        peer.shutdown(socket.SHUT_WR)
                    elif case == 'cancel':
                        task.cancel()
                assert await loop.sock_recv(peer, 1) == b''
        if case == 'cancel':
            assert task.cancelled()
        elif case == 'split':
            assert task.result()['models'][0] == PUBLIC


@pytest.mark.anyio
@pytest.mark.parametrize('case', [
    'success', 'retry rejected', 'state rejected', 'provider', 'id', 'contextWindow',
    'maxTokens', 'thinking', 'malformed', 'timeout', 'cancel',
])
async def test_protected_startup(monkeypatch, case):
    profile = ProtectedPi(AsyncMock(return_value=REPLY))
    runner = await profile.runner_for_role('worker', 'seed-broker', MODEL)
    start, stop = AsyncMock(), AsyncMock()
    monkeypatch.setattr(PiRunner, 'start', start)
    monkeypatch.setattr(PiRunner, 'stop', stop)
    monkeypatch.setattr(PiRunner, 'ready', property(lambda self: True))
    if case == 'timeout':
        monkeypatch.setattr(protected_pi, '_START_TIMEOUT', 0.05)
    commands = []
    checking, release = asyncio.Event(), asyncio.Event()
    state = {'model': dict(PUBLIC), 'thinkingLevel': 'off'}
    if case in ('provider', 'id', 'contextWindow', 'maxTokens'):
        state['model'][case] = {'id': MODEL + '-new', 'provider': 'native'}.get(case, 1)
    if case == 'thinking':
        state['thinkingLevel'] = 'low'

    async def send(self, message):
        request = json.loads(message)
        request_id = request.pop('id', None)
        commands.append(request)
        command = request['type']
        if command == 'prompt':
            return
        if command == 'set_auto_retry':
            checking.set()
            await release.wait()
        rejected = 'retry rejected' if command == 'set_auto_retry' else 'state rejected'
        self._route_rpc_response({
            'type': 'response', 'id': request_id, 'command': command,
            'success': case != rejected, 'data': None if case == 'malformed' else state,
        })

    monkeypatch.setattr(PiRunner, 'send', send)
    prompt = '{"type":"prompt"}'
    async with asyncio.timeout(1):
        startup = asyncio.create_task(runner.start())
        await checking.wait()
        assert not runner.ready
        with pytest.raises(PiRunnerNotRunning):
            await runner.send(prompt)
        if case == 'cancel':
            startup.cancel()
        elif case != 'timeout':
            release.set()
        if case == 'success':
            await startup
            await runner.start()
            assert runner.ready
            await runner.send(prompt)
            start.assert_awaited_once()
            stop.assert_not_awaited()
        else:
            with pytest.raises(asyncio.CancelledError if case == 'cancel' else PiControlError):
                await startup
            stop.assert_awaited_once()
            assert not runner.ready
            with pytest.raises(PiRunnerNotRunning):
                await runner.send(prompt)
    expected = [{'type': 'set_auto_retry', 'enabled': False}]
    if case not in ('retry rejected', 'timeout', 'cancel'):
        expected.append({'type': 'get_state'})
    if case == 'success':
        expected.append({'type': 'prompt'})
    assert commands == expected


def test_boundaries():
    rows = [b'a' * 254 + str(i).encode() + b' 1 1\n' for i in range(32)]
    assert len(parse_catalog(HEADER + b''.join(rows))) == 32
    with pytest.raises(PiControlError):
        parse_catalog(HEADER + b''.join(rows) + b'b 1 1\n')


@pytest.mark.parametrize('reply', [None, '', b'x' * 16385, HEADER, b'x 1 1\n', *(
    HEADER + row for row in [
        b'x 1 1', b'x 1 1\r\n', b'x 1 1\n\n', b'x 1 1\nx 2 1\n',
        b'x 1 1 secret\n', b'x  1 1\n', b'x 0 1\n', b'x 1 0\n', b'x 1 2\n',
        b'x 01 1\n', b'x 1 +1\n', b'x 8388609 1\n', b'x 40000 32769\n',
        b'x ' + b'1' * 5000 + b' 1\n', b'a' * 257 + b' 1 1\n',
        b'--key 1 1\n', b'../x 1 1\n', b'a//b 1 1\n', b'a:b:c 1 1\n',
        b'a:b/c 1 1\n', b'x/-y 1 1\n', b'x:. 1 1\n', b'x\xff 1 1\n',
    ]
)])
def test_invalid_catalog_rejected_wholesale(reply):
    with pytest.raises(PiControlError):
        parse_catalog(reply)


@pytest.mark.anyio
async def test_public_catalog_no_updater_or_stale_fallback(monkeypatch):
    monkeypatch.setattr(subprocess, 'Popen', lambda *a, **kw: pytest.fail('unexpected child'))
    loader = AsyncMock(side_effect=[REPLY, REPLY, REPLY, HEADER + b'x 1 1\n', OSError('secret')])
    profile = ProtectedPi(loader)
    assert (await profile.get_available_models(refresh=True))['models'][0] == PUBLIC
    assert await profile.get_available_thinking_levels('seed-broker', MODEL) == {
        'provider': 'seed-broker', 'modelId': MODEL, 'levels': ['off'],
    }
    assert await profile.validate_selection('seed-broker', MODEL) == {
        'valid': True, 'model': PUBLIC, 'thinkingLevel': 'off',
    }
    with pytest.raises(PiControlError):
        await profile.runner_for_role('worker', 'seed-broker', MODEL)
    with pytest.raises(PiControlError) as error:
        await profile.get_available_models()
    assert 'secret' not in str(error.value)
    with pytest.raises(PiControlError):
        await profile.update_models()
    assert loader.await_count == 5


@pytest.mark.anyio
@pytest.mark.parametrize('provider,model,thinking', [
    ('native', MODEL, 'off'), ('seed-broker', '', 'off'), ('seed-broker', '*', 'off'),
    ('seed-broker', MODEL, 'high'), ('seed-broker', MODEL, ''),
])
async def test_no_default_or_foreign_selection(provider, model, thinking):
    with pytest.raises(PiControlError):
        await ProtectedPi(AsyncMock(return_value=REPLY)).runner_for_role(
            'control', provider, model, thinking,
        )


@pytest.mark.anyio
async def test_launch_is_explicit_and_role_scoped(monkeypatch):
    for key in ('PATH', 'HOME', 'PI_CODING_AGENT_DIR', 'NODE_OPTIONS', 'SEED_APP_PATH',
                'SEED_APP_URL', 'OPENAI_API_KEY', 'UNKNOWN_SECRET', 'PI_ARGS', 'PI_OFFLINE'):
        monkeypatch.setenv(key, 'injected')
    profile = ProtectedPi(AsyncMock(return_value=REPLY))
    with pytest.raises(ValueError):
        await profile.runner_for_role('other', 'seed-broker', MODEL)
    for role in ('worker', 'middleman', 'control'):
        runner = await profile.runner_for_role(role, 'seed-broker', MODEL, 'off')
        assert runner.pid is None and not runner.auto_restart
        assert runner.env == {
            'HOME': '/home/seed-protected', 'PATH': '/usr/local/bin:/usr/bin:/bin',
            'PI_CODING_AGENT_DIR': '/home/seed-protected/.pi/agent',
            'PI_OFFLINE': '1', 'PI_SKIP_VERSION_CHECK': '1',
            'SEED_APP_PATH': '/home/seed/app', 'SEED_APP_URL': 'http://127.0.0.1:7778',
        }
        cmd = runner.cmd
        assert cmd[:3] == ['/usr/local/bin/pi', '--mode', 'rpc']
        assert 'injected' not in str(cmd)
        assert {'--offline', '--no-skills', '--no-themes', '--no-context-files',
                '--no-prompt-templates'} <= set(cmd)
        assert not {'--models', '--api-key', 'update'} & set(cmd)
        i = cmd.index('--no-extensions')
        assert cmd[i+1:i+3] == ['-e', '/opt/seed/provider-broker/src/bridge.ts']
        for flag, value in [('--provider', 'seed-broker'), ('--model', MODEL), ('--thinking', 'off')]:
            assert cmd.count(flag) == 1 and cmd[cmd.index(flag)+1] == value
        if role == 'control':
            assert {'--no-session', '--no-tools'} <= set(cmd)
            assert '--append-system-prompt' not in cmd and '--session-dir' not in cmd
            assert runner.read_only_tools == set()
        else:
            assert f'/home/seed-protected/.pi/agent/role-sessions/{role}' in cmd
            assert f'/home/seed/backend/prompts/{role}.md' in cmd
            assert '--no-tools' not in cmd
            if role == 'middleman':
                assert cmd[cmd.index('--tools')+1] == 'read,grep,find,ls'
                assert runner.read_only_tools == {'read', 'grep', 'find', 'ls'}
            else:
                assert '--tools' not in cmd and '--no-builtin-tools' not in cmd
                assert runner.read_only_tools is None
