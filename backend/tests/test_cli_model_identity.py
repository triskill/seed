"""CLI serialization regression; optional offline probe uses public Pi 0.84.2."""
import asyncio
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

import pytest

from seed_backend.orchestrator import pi_cmd_for_role as pi_argv_for_role

def test_control_rpc_keeps_native_model_id():
    from seed_backend.pi_control import PiControlService

    calls = []
    model = {'provider': 'openrouter', 'id': 'openrouter/free', 'name': 'Free'}

    class Runner:
        async def start(self):
            pass

        async def rpc_request(self, payload, *, timeout):
            calls.append(payload)
            data = {'models': [model]} if payload['type'] == 'get_available_models' else model
            return {'success': True, 'data': data}

    result = asyncio.run(PiControlService(runner=Runner()).validate_selection('openrouter', 'openrouter/free'))
    selection = next(call for call in calls if call['type'] == 'set_model')
    assert selection['provider'] == 'openrouter'
    assert selection['modelId'] == 'openrouter/free'
    assert result['model']['id'] == 'openrouter/free'


ROLES = ['middleman', 'worker', 'control']
SELECTIONS = [('openrouter', 'openrouter/free'), ('openrouter', 'openrouter/auto'),
              ('openrouter', 'anthropic/claude-sonnet-4'),
              ('anthropic', 'claude-opus-4-8'), ('openai', 'gpt-5.5')]


@pytest.mark.parametrize('role', ROLES)
@pytest.mark.parametrize('provider,model', SELECTIONS)
def test_cli_qualifies_native_id(role, provider, model):
    argv = pi_argv_for_role(role, provider=provider, model=model, thinking='high')
    assert argv[argv.index('--provider') + 1] == provider
    assert argv[argv.index('--model') + 1] == f'{provider}/{model}'
    if role != 'control':
        assert argv[argv.index('--thinking') + 1] == 'high'


@pytest.mark.parametrize('role', ROLES)
def test_partial_selections_unchanged(role):
    assert '--model' not in pi_argv_for_role(role, provider='openrouter')
    argv = pi_argv_for_role(role, model='openrouter/free')
    assert argv[argv.index('--model') + 1] == 'openrouter/free'
    assert '--provider' not in argv
    assert '--model' not in pi_argv_for_role(role)
    if role == 'control':
        argv = pi_argv_for_role(role, provider='openrouter')
        assert argv[argv.index('--models') + 1] == 'openrouter/*'


def test_actual_pinned_resolver_preserves_identity():
    source = os.environ.get('SEED_TEST_PI_BUNDLE')
    if not source:
        pytest.skip('Set SEED_TEST_PI_BUNDLE to a trusted local Pi 0.84.2 bundle')
    bundle = Path(source).resolve()
    node = shutil.which('node')
    if not node:
        pytest.skip('Node required for offline resolver probe')
    script = Path(__file__).resolve().parents[2] / 'scripts/tests/pi_model_identity.mjs'
    # Public 0.84.2 exposes native `auto`, not `openrouter/auto`.
    # The latter is covered by serialization tests, not invented in the catalog.
    selections = [(r, p, m) for r in ROLES for p, m in SELECTIONS
                  if m != 'openrouter/auto']
    argv = [pi_argv_for_role(r, provider=p, model=m) for r, p, m in selections]
    # Old spelling must select a DIFFERENT native ID with this multi-free catalog.
    argv.append(['--provider', 'openrouter', '--model', 'openrouter/free'])
    with tempfile.TemporaryDirectory() as home:
        result = subprocess.run([node, '--experimental-vm-modules', str(script), str(bundle)],
                                input=json.dumps(argv), text=True, capture_output=True,
                                env={'HOME': home, 'PI_CODING_AGENT_DIR': home, 'PI_OFFLINE': '1'},
                                cwd=home, check=True)
    resolved = json.loads(result.stdout)
    assert resolved[-1]['id'] != 'openrouter/free'
    for (_, provider, model), actual in zip(selections, resolved):
        assert actual == {'provider': provider, 'id': model}
