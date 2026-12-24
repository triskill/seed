"""Dormant companion-only Pi profile. No ambient selection or native catalog."""
from __future__ import annotations

import asyncio
import re
import socket
import uuid
from collections.abc import Awaitable, Callable
from typing import Any

from seed_backend.pi_control import PiControlError
from seed_backend.pi_runner import PiRunner, PiRunnerNotRunning

_SOCKET = '/run/seed-broker/bridge.sock'
_TIMEOUT = 5
_START_TIMEOUT = 15
_MAX_REPLY = 16384
_PROVIDER = 'seed-broker'
_HOME = '/home/seed-protected'
_AGENT = f'{_HOME}/.pi/agent'
_APP = '/home/seed/app'
_READ_ONLY = ('read', 'grep', 'find', 'ls')
_SEGMENT = rb'[A-Za-z0-9][A-Za-z0-9._-]*'
_ID = re.compile(_SEGMENT + rb'(?:/' + _SEGMENT + rb')*(?::' + _SEGMENT + rb')?')
_ROW = re.compile(rb'([^ ]{1,256}) ([1-9][0-9]{0,6}) ([1-9][0-9]{0,4})')


async def _load_list() -> bytes:
    return await _read_list(_SOCKET)


async def _read_list(path: str) -> bytes:
    """One connection per LIST; keep the write side open until the peer finishes."""
    loop = asyncio.get_running_loop()
    async with asyncio.timeout(_TIMEOUT):
        with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as peer:
            peer.setblocking(False)
            await loop.sock_connect(peer, path)
            await loop.sock_sendall(peer, b'SEED1 LIST\n')
            reply = bytearray()
            while True:
                chunk = await loop.sock_recv(peer, _MAX_REPLY + 1 - len(reply))
                if not chunk:
                    return bytes(reply)
                if len(reply) + len(chunk) > _MAX_REPLY:
                    raise PiControlError('oversized broker catalog')
                reply.extend(chunk)


def parse_catalog(reply: bytes) -> list[dict[str, Any]]:
    """Validate the entire LF-framed LIST response before returning public data."""
    if not isinstance(reply, bytes) or len(reply) > _MAX_REPLY or not reply.endswith(b'\n'):
        raise PiControlError('invalid broker catalog framing')
    header, *rows = reply[:-1].split(b'\n')
    if header != b'SEED1 MODELS' or not 1 <= len(rows) <= 32:
        raise PiControlError('invalid broker catalog')
    models = []
    seen = set()
    for row in rows:
        match = _ROW.fullmatch(row)
        if not match or not _ID.fullmatch(match[1]):
            raise PiControlError('invalid broker model')
        model_id = match[1].decode('ascii')
        context, output = int(match[2]), int(match[3])
        if model_id in seen or context > 8388608 or output > min(context, 32768):
            raise PiControlError('invalid broker model')
        seen.add(model_id)
        models.append({
            'provider': _PROVIDER, 'id': model_id, 'name': model_id,
            'contextWindow': context, 'maxTokens': output, 'input': ['text'],
            'supportsThinking': False, 'thinkingLevels': ['off'],
        })
    return models


class _ProtectedRunner(PiRunner):
    """Keep transport readiness private until this single generation is verified."""

    def __init__(self, cmd, role, *, env, read_only_tools, model):
        super().__init__(cmd, role, env=env, read_only_tools=read_only_tools)
        self._expected = {k: model[k] for k in ('provider', 'id', 'contextWindow', 'maxTokens')}
        self._start_lock = asyncio.Lock()
        self._checking = None
        self._verified = False

    @property
    def ready(self) -> bool:
        return self._verified and super().ready

    async def send(self, message: str) -> None:
        # PiRunner.rpc_request dispatches through self.send in the calling task.
        if not self.ready and asyncio.current_task() is not self._checking:
            raise PiRunnerNotRunning('protected Pi is not verified')
        await super().send(message)

    async def start(self) -> None:
        async with self._start_lock:
            if self.ready:
                return
            self._verified = False
            try:
                async with asyncio.timeout(_START_TIMEOUT):
                    await super().start()
                    self._checking = asyncio.current_task()
                    await self._check_rpc('set_auto_retry', enabled=False)
                    state = await self._check_rpc('get_state')
                    model = state.get('model') if isinstance(state, dict) else None
                    if (not isinstance(model, dict) or state.get('thinkingLevel') != 'off'
                            or not super().ready or any(
                                type(model.get(k)) is not type(v) or model[k] != v
                                for k, v in self._expected.items()
                            )):
                        raise PiControlError('protected Pi selection mismatch')
                    self._verified = True
            except asyncio.CancelledError:
                await self.stop()
                raise
            except Exception:
                await self.stop()
                raise PiControlError('protected Pi startup failed') from None
            finally:
                self._checking = None

    async def _check_rpc(self, command: str, **params: Any) -> Any:
        reply = await self.rpc_request({'type': command, **params}, timeout=_START_TIMEOUT)
        if reply.get('command') != command or reply.get('success') is not True:
            raise PiControlError('protected Pi startup command rejected')
        return reply.get('data')


class ProtectedPi:
    """Read fresh LIST data from the private guest socket or an injected reader."""

    def __init__(self, load_list: Callable[[], Awaitable[bytes]] = _load_list) -> None:
        self._load_list = load_list

    async def get_available_models(self, *, refresh: bool = False) -> dict[str, Any]:
        # Every operation refreshes: an earlier session's grants may have expired.
        try:
            reply = await self._load_list()
        except Exception:
            raise PiControlError('broker catalog unavailable') from None
        return {'models': parse_catalog(reply)}

    async def update_models(self) -> None:
        raise PiControlError('broker catalog updates are not supported')

    async def validate_selection(
        self, provider: str, model_id: str, thinking_level: str | None = None,
    ) -> dict[str, Any]:
        if provider != _PROVIDER or thinking_level not in (None, 'off'):
            raise PiControlError('unsupported broker selection')
        catalog = await self.get_available_models()
        for model in catalog['models']:
            if model['id'] == model_id:
                return {'valid': True, 'model': model, 'thinkingLevel': 'off'}
        raise PiControlError('model is not in the broker catalog')

    async def get_available_thinking_levels(self, provider: str, model_id: str) -> dict[str, Any]:
        await self.validate_selection(provider, model_id)
        return {'provider': _PROVIDER, 'modelId': model_id, 'levels': ['off']}

    async def runner_for_role(
        self, role: str, provider: str, model_id: str, thinking_level: str | None = None,
    ) -> PiRunner:
        """Build but do not start a runner. Revalidate before each replacement."""
        if role not in ('control', 'middleman', 'worker'):
            raise ValueError('unknown protected Pi role')
        selected = await self.validate_selection(provider, model_id, thinking_level)
        env = {
            'HOME': _HOME, 'PI_CODING_AGENT_DIR': _AGENT,
            'PATH': '/usr/local/bin:/usr/bin:/bin',
            'PI_OFFLINE': '1', 'PI_SKIP_VERSION_CHECK': '1',
            'SEED_APP_PATH': _APP, 'SEED_APP_URL': 'http://127.0.0.1:7778',
        }
        cmd = [
            '/usr/local/bin/pi', '--mode', 'rpc', '--offline',
            '--no-skills', '--no-themes', '--no-context-files', '--no-prompt-templates',
            '--no-extensions', '-e', '/opt/seed/provider-broker/src/bridge.ts',
            '--provider', _PROVIDER, '--model', selected['model']['id'], '--thinking', 'off',
        ]
        tools = None
        if role == 'control':
            cmd.extend(['--no-session', '--no-tools'])
            tools = set()
        else:
            cmd.extend([
                '--session-dir', f'{_AGENT}/role-sessions/{role}',
                '--session-id', str(uuid.uuid5(uuid.NAMESPACE_URL, f'seed-protected:{role}')),
                '--append-system-prompt', f'/home/seed/backend/prompts/{role}.md',
            ])
            if role == 'middleman':
                cmd.extend(['--append-system-prompt', f'Use the literal workspace path {_APP}.',
                            '--tools', ','.join(_READ_ONLY)])
                tools = set(_READ_ONLY)
        return _ProtectedRunner(cmd, role, env=env, read_only_tools=tools, model=selected['model'])
