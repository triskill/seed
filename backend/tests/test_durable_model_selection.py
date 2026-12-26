"""Credential-free durable selection and native runtime identity regressions."""
import asyncio
import sys

import pytest
from seed_backend import service
from seed_backend.pi_runner import PiRunner
from seed_backend.orchestrator import Orchestrator


@pytest.mark.parametrize('settings', [{}, {'unrelated': True}])
def test_first_boot(monkeypatch, settings):
    monkeypatch.setattr(service.pi_settings, 'read_json', lambda name: settings)
    assert service._saved_agent_selection() is None


def test_saved_native_selection(monkeypatch):
    settings = dict(defaultProvider='openrouter', defaultModel='openrouter/free', defaultThinkingLevel='off', unrelated=True)
    monkeypatch.setattr(service.pi_settings, 'read_json', lambda name: settings)
    selected = service._saved_agent_selection()
    assert (selected.provider, selected.model_id, selected.thinking_level) == ('openrouter', 'openrouter/free', 'off')
    assert settings['unrelated'] is True


@pytest.mark.parametrize('settings', [
    {'defaultProvider': 'openai'}, {'defaultModel': 'test'},
    {'defaultProvider': 123, 'defaultModel': 'test'},
    {'defaultProvider': '   ', 'defaultModel': 'secret'},
    {'defaultProvider': 'x' * 101, 'defaultModel': 'test'},
    {'defaultProvider': 'openai', 'defaultModel': ''},
    {'defaultProvider': 'openai', 'defaultModel': 'x' * 301},
    {'defaultProvider': 'openai', 'defaultModel': 'test', 'defaultThinkingLevel': 'invalid'},
    {'defaultThinkingLevel': 'high'},
])
def test_invalid_saved_selection_fails_closed(monkeypatch, settings):
    monkeypatch.setattr(service.pi_settings, 'read_json', lambda name: settings)
    with pytest.raises(RuntimeError, match='^invalid saved agent selection$'):
        service._saved_agent_selection()


@pytest.mark.parametrize('model', [None, {}, {'provider': 'wrong', 'id': 'openrouter/free'}, {'provider': 'openrouter', 'id': 'free'}, [], {'provider': 'openrouter', 'id': 'openrouter/free'}])
def test_actual_runner_wrong_identity_stops_startup(model):
    async def scenario():
        response = dict(type='response', command='get_state', success=True, data={'model': model})
        code = 'import sys,json\nfor line in sys.stdin:\n r=json.loads(line); o=' + repr(response) + '; o["id"]=r["id"]; print(json.dumps(o),flush=True)\n'
        runners = [PiRunner([sys.executable, '-u', '-c', code], role, env={}, expected_model=('openrouter', 'openrouter/free')) for role in ('middleman', 'worker')]
        orch = Orchestrator(*runners)
        if model == {'provider': 'openrouter', 'id': 'openrouter/free'}:
            await orch.start()
            assert orch.ready
            await orch.stop()
        else:
            with pytest.raises(RuntimeError, match='agent model identity verification failed'):
                await orch.start()
        assert not orch.ready
        assert all(r.pid is None for r in runners)
    asyncio.run(scenario())


@pytest.mark.parametrize('matches', [False, True])
def test_recovery_admits_only_expected_native_identity(matches):
    async def scenario():
        actual = 'openrouter/free' if matches else 'free'
        response = dict(type='response', command='get_state', success=True,
                        data={'model': {'provider': 'openrouter', 'id': actual}})
        code = 'import sys,json\nfor line in sys.stdin:\n r=json.loads(line); o=' + repr(response) + '; o["id"]=r["id"]; print(json.dumps(o),flush=True)\n'
        old = PiRunner([sys.executable, '-u', '-c', code], 'worker', env={}, expected_model=('openrouter', 'openrouter/free'))
        middle = PiRunner(['unused'], 'middleman', env={})
        orch = Orchestrator(middle, old)
        orch._RECOVERY_BACKOFF = (0,)
        orch._worker_blocked = True
        try:
            await orch._recover_role('worker')
            assert orch._worker_blocked is (not matches)
            assert orch.worker.ready is matches
            if not matches:
                assert orch.worker.pid is None
        finally:
            await orch.stop()
    asyncio.run(scenario())


@pytest.mark.parametrize('factory_expectation', [None, ('wrong', 'native')])
def test_custom_real_runner_replacement_keeps_trusted_expectation(factory_expectation):
    async def scenario():
        old = PiRunner(['unused'], 'worker', env={}, expected_model=('openai-codex', 'native'))
        new = PiRunner(['unused'], 'worker', env={}, expected_model=factory_expectation)
        orch = Orchestrator(old, old, runner_factory=lambda role, previous: new)
        try:
            replacement = orch._replacement('worker', old)
            assert replacement.expected_model == old.expected_model
            with pytest.raises(RuntimeError, match='agent model identity verification failed'):
                replacement.verify_model_identity({'data': {'model': {'provider': 'wrong', 'id': 'native'}}})
        finally:
            await new.stop()
            await old.stop()
    asyncio.run(scenario())


def test_replacement_preserves_expected_identity():
    async def scenario():
        old = PiRunner(['unused'], 'worker', env={}, expected_model=('openrouter', 'openrouter/free'))
        orch = Orchestrator(old, old)
        new = orch._replacement('worker', old)
        assert new.expected_model == old.expected_model
        await new.stop()
        await old.stop()
    asyncio.run(scenario())
