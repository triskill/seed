"""Saved selection errors must not block access to the local repair tools."""
import asyncio
import json
from types import SimpleNamespace
from unittest.mock import AsyncMock

import pytest
from fastapi import FastAPI

from seed_backend import service


@pytest.mark.parametrize('saved', ['{', '{"defaultModel":"partial"}',
                                   '{"defaultProvider":"test","defaultModel":"obsolete"}'])
def test_settings_repair_without_fallback(monkeypatch, tmp_path, saved):
    asyncio.run(_check_repair(monkeypatch, tmp_path, saved))


async def _check_repair(monkeypatch, tmp_path, saved):
    monkeypatch.setenv('PI_CODING_AGENT_DIR', str(tmp_path))
    path = tmp_path / 'settings.json'
    path.write_text(saved)
    manager = AsyncMock()
    manager.start.return_value = manager.is_ready.return_value = True
    monkeypatch.setattr(service, 'FlaskManager', lambda **kwargs: manager)
    monkeypatch.setattr(service, 'harden_process_visibility', lambda: None)
    monkeypatch.setattr(service, '_new_control_service', lambda url: AsyncMock())
    app = FastAPI()
    request = SimpleNamespace(app=app)
    calls = []

    def factory(url, selection=None):
        assert selection is not None, 'never silently launch default agents'
        calls.append(selection.model_id)
        agents = AsyncMock()
        agents.ready = True
        if selection.model_id == 'obsolete':
            agents.start.side_effect = service.PiRunnerNotRunning('unknown model')
        return agents

    monkeypatch.setattr(service, '_new_orchestrator', factory)
    async with service.lifespan(app):
        assert path.read_text() == saved
        assert app.state.orchestrator is None
        assert calls == (['obsolete'] if 'obsolete' in saved else [])
        response = await service.health(request)
        assert response.status_code == 200
        assert json.loads(response.body) == {'status': 'settings_required', 'flask': 'up'}
        socket = SimpleNamespace(app=app, close=AsyncMock())
        monkeypatch.setattr(service, '_require_websocket_access', lambda ws: None)
        await service.chat_endpoint(socket)
        socket.close.assert_awaited_once()
        if saved == '{':
            path.write_text('{}')  # Manual repair in the Shell.
        await service._replace_agents(app, service.AgentApplyRequest(provider='test', modelId='valid'))
        assert json.loads((await service.health(request)).body)['status'] == 'ok'
        assert calls[-1] == 'valid'
        app.state.orchestrator.ready = False
        assert (await service.health(request)).status_code == 503
