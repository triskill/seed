"""Ordinary startup uses settings without consulting authentication."""
import asyncio
import json
import pytest
from fastapi import FastAPI
from seed_backend import service


@pytest.mark.parametrize('provider', ['openrouter', 'openai-codex', 'shell-oauth'])
def test_ordinary_lifespan_passes_persisted_selection(monkeypatch, tmp_path, provider):
    monkeypatch.setenv('PI_CODING_AGENT_DIR', str(tmp_path))
    settings = dict(defaultProvider=provider, defaultModel='openrouter/free', defaultThinkingLevel='off', unrelated={'kept': True})
    path = tmp_path / 'settings.json'
    path.write_text(json.dumps(settings))
    original = path.read_bytes()
    calls = []
    class Manager:
        def __init__(self, **kwargs): pass
        async def start(self): return True
        async def stop(self): pass
    class Agents:
        ready = True
        async def start(self): pass
        async def stop(self): pass
    monkeypatch.setattr(service, 'FlaskManager', Manager)
    monkeypatch.setattr(service, 'harden_process_visibility', lambda: None)
    monkeypatch.setattr(service, '_new_control_service', lambda *args: Agents())
    real_factory = service._new_orchestrator
    def factory(url, selection=None):
        calls.append(selection)
        # Construct both actual roles without starting Pi or consulting auth.
        agents = real_factory(url, selection)
        for runner in (agents.middleman, agents.worker):
            assert runner.expected_model == (provider, 'openrouter/free')
            runner._executor.shutdown(wait=True)
        return Agents()
    monkeypatch.setattr(service, '_new_orchestrator', factory)
    async def scenario():
        async with service.lifespan(FastAPI()): pass
    asyncio.run(scenario())
    assert len(calls) == 1
    assert calls[0].model_id == 'openrouter/free'
    assert calls[0].thinking_level == 'off'
    assert path.read_bytes() == original


def test_factory_sets_both_native_expectations(monkeypatch, tmp_path):
    monkeypatch.setenv('PI_CODING_AGENT_DIR', str(tmp_path))
    async def scenario():
        selection = service.AgentApplyRequest(provider='openrouter', modelId='openrouter/free', thinkingLevel='off')
        orch = service._new_orchestrator('http://localhost:7778', selection)
        try:
            for runner in (orch.middleman, orch.worker):
                assert runner.expected_model == ('openrouter', 'openrouter/free')
                assert runner.cmd[runner.cmd.index('--model') + 1] == 'openrouter/openrouter/free'
        finally:
            await orch.stop()
    asyncio.run(scenario())
