"""Private RPC and tool policy must precede public output filtering."""
import asyncio
import json

import pytest

from seed_backend.pi_runner import PiRunner


@pytest.mark.parametrize('tool,display', [('bash', 'bash'), ('secret-value', '[REDACTED]')])
def test_policy_checks_original_event_but_retains_no_arguments(monkeypatch, tool, display):
    monkeypatch.setenv('SEED_RUNTIME_CAPABILITY', 'secret-value')
    runner = PiRunner(['unused'], 'middleman', env={'AWS_PROFILE': 'tool'}, read_only_tools={'read'})

    async def run():
        try:
            event = {'type': 'tool_execution_start', 'toolName': tool, 'args': {'private': 'canary'}}
            assert not await runner._handle_line(json.dumps(event))
            assert runner._lines.empty()
            assert runner._violations.get_nowait() == {
                'tool_name': display,
                'event': {'type': 'tool_execution_start', 'toolName': display},
            }
        finally:
            await runner.stop()
    asyncio.run(run())


def test_response_matching_uses_original_rpc_fields():
    runner = PiRunner(['unused'], 'worker', env={'AWS_PROFILE': 'response'})

    async def run():
        future = asyncio.get_running_loop().create_future()
        runner._rpc_pending['response-1'] = future
        try:
            event = {'type': 'response', 'id': 'response-1', 'data': {'value': 'response'}}
            assert await runner._handle_line(json.dumps(event))
            assert runner._lines.empty()
            assert future.result() == event
        finally:
            future.cancel()
            await runner.stop()
    asyncio.run(run())


def test_public_lines_filter_overlapping_parent_and_child_secrets(monkeypatch):
    monkeypatch.setenv('SEED_RUNTIME_CAPABILITY', 'parent-private')
    monkeypatch.setenv('OPENAI_API_KEY', 'shared-prefix-long')
    runner = PiRunner(['unused'], 'worker', env={'OPENAI_API_KEY': 'shared-prefix'})
    monkeypatch.delenv('SEED_RUNTIME_CAPABILITY')
    monkeypatch.delenv('OPENAI_API_KEY')

    async def run():
        try:
            await runner._handle_line('parent-private shared-prefix-long shared-prefix')
            assert runner._lines.get_nowait() == '[REDACTED] [REDACTED] [REDACTED]'
            assert runner.env == {'OPENAI_API_KEY': 'shared-prefix'}
        finally:
            await runner.stop()
    asyncio.run(run())
