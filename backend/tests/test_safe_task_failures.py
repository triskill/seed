"""Synthetic Pi event streams: no provider transcripts or credentials."""
import asyncio
import json

import pytest

from seed_backend.orchestrator import Orchestrator
from tests.test_task_lifecycle import Runner, tick

REASONING = 'Selected model requires reasoning. Choose a compatible thinking level or another model.'
GENERIC = 'The worker model request failed.'
CANARY = 'fakeApiKey-CANARY https://private.invalid BearerToken-CANARY'


async def fail_turn(error, expected):
    mm, worker = Runner(), Runner()
    orch = Orchestrator(mm, worker)
    await orch.start()
    queue = orch.subscribe()
    try:
        await orch._send_dispatch_to_worker({'intent': 'fix_bug', 'feature': 'sample', 'spec': 'fix'})
        # A recoverable tool failure must not mask the later provider rejection.
        await worker.lines.put(json.dumps({'type': 'tool_execution_end', 'toolName': 'edit',
            'isError': True, 'result': {'content': [{'type': 'text', 'text': 'Invalid arguments for tool edit ' + CANARY}]}}))
        await worker.lines.put(json.dumps({'type': 'message_end', 'message': {
            'role': 'assistant', 'stopReason': 'error', 'errorMessage': error}}))
        await worker.lines.put(json.dumps({'type': 'agent_end', 'willRetry': False, 'messages': [
            {'role': 'assistant', 'stopReason': 'error', 'errorMessage': error}]}))
        await tick()
        events = [queue.get_nowait() for _ in range(queue.qsize())]
        assert orch.task_status['status'] == 'failed'
        assert orch.task_status['summary'] == expected
        outcomes = [event for event in events if event['type'] == 'task_outcome']
        assert len(outcomes) == 1 and outcomes[0]['summary'] == expected
        assert expected in str(mm.sent)
        exposed = json.dumps(events) + json.dumps(mm.sent)
        for secret in ('fakeApiKey', 'private.invalid', 'BearerToken', error):
            assert secret not in exposed
    finally:
        await orch.stop()


@pytest.mark.parametrize(('error', 'expected'), [
    ('400 Reasoning is mandatory for this endpoint and cannot be disabled. ' + CANARY, REASONING),
    ('400 Bad request ' + CANARY, GENERIC),
    ('unexpected failure ' + CANARY, GENERIC),
])
def test_worker_failure_reason_survives_status_outcome_and_report(error, expected):
    asyncio.run(fail_turn(error, expected))


@pytest.mark.parametrize(('tool_error', 'expected'), [
    ('sh: curl: not found\n\nCommand exited with code 127', 'A required runtime utility or interpreter is unavailable.'),
    ('Failed to run ripgrep: spawn /home/seed/.pi/agent/bin/rg ENOENT', 'A required runtime utility or interpreter is unavailable.'),
    ('ENOENT: read /workspace/missing.txt', 'A worker tool operation failed.'),
    ('/usr/bin/rg: cannot execute: required file not found', 'A required runtime utility or interpreter is unavailable.'),
    ('Tool bash not found', 'The worker model requested an unavailable tool.'),
    ('Invalid arguments for tool edit', 'The worker model supplied invalid tool arguments.'),
])
def test_incomplete_worker_uses_last_safe_tool_failure(tool_error, expected):
    async def run():
        mm, worker = Runner(), Runner()
        orch = Orchestrator(mm, worker)
        await orch.start()
        try:
            await orch._send_dispatch_to_worker({'intent': 'fix_bug', 'feature': 'sample', 'spec': 'fix'})
            await worker.lines.put(json.dumps({'type': 'tool_execution_end', 'toolName': 'edit',
                'isError': True, 'result': {'content': [{'type': 'text', 'text': tool_error + ' ' + CANARY}]}}))
            await worker.lines.put(json.dumps({'type': 'agent_end', 'messages': [
                {'role': 'assistant', 'stopReason': 'stop', 'content': []}]}))
            await tick()
            assert orch.task_status['summary'] == expected
            assert expected in str(mm.sent)
            assert CANARY not in str(mm.sent)
        finally:
            await orch.stop()
    asyncio.run(run())


@pytest.mark.parametrize('last_error', ['HTTP 400 ' + CANARY, None])
def test_retry_and_new_task_do_not_reuse_old_failure(last_error):
    async def run():
        mm, worker = Runner(), Runner()
        orch = Orchestrator(mm, worker)
        await orch.start()
        try:
            dispatch = {'intent': 'fix_bug', 'feature': 'sample', 'spec': 'fix'}
            await orch._send_dispatch_to_worker(dispatch)
            await worker.lines.put(json.dumps({'type': 'agent_end', 'willRetry': True, 'messages': [
                {'role': 'assistant', 'stopReason': 'error', 'errorMessage': 'Reasoning is mandatory ' + CANARY}]}))
            await tick()
            assert orch.task_status['status'] == 'running'
            messages = [{'role': 'assistant', 'stopReason': 'error', 'errorMessage': last_error}] if last_error else []
            await worker.lines.put(json.dumps({'type': 'agent_end', 'messages': messages}))
            await tick()
            assert orch.task_status['summary'] == (GENERIC if last_error else 'The worker stopped before confirming task completion.')
            await orch._send_dispatch_to_worker(dispatch)
            await worker.lines.put(json.dumps({'type': 'agent_end', 'messages': []}))
            await tick()
            assert orch.task_status['summary'] == 'The worker stopped before confirming task completion.'
        finally:
            await orch.stop()
    asyncio.run(run())


@pytest.mark.parametrize('cancelled', [False, True])
def test_worker_eof_preserves_known_reason_unless_cancelled(cancelled):
    async def run():
        mm, worker = Runner(), Runner()
        orch = Orchestrator(mm, worker)
        await orch.start()
        queue = orch.subscribe()
        try:
            await orch._send_dispatch_to_worker({'intent': 'fix_bug', 'feature': 'sample', 'spec': 'fix'})
            await worker.lines.put(json.dumps({'type': 'message_end', 'message': {
                'role': 'assistant', 'stopReason': 'error',
                'errorMessage': 'Reasoning is mandatory. ' + CANARY}}))
            await tick()
            orch._cancel_requested = cancelled
            await worker.lines.put(None)
            await tick()
            events = [queue.get_nowait() for _ in range(queue.qsize())]
            outcome = next(e for e in events if e['type'] == 'task_outcome')
            if cancelled:
                assert outcome['status'] == 'cancelled'
                assert REASONING not in str(mm.sent)
            else:
                assert orch.task_status['summary'] == REASONING
                assert outcome['summary'] == REASONING
                assert REASONING in str(mm.sent)
            assert CANARY not in json.dumps(events) + str(mm.sent)
        finally:
            await orch.stop()
    asyncio.run(run())


@pytest.mark.parametrize('reason', [REASONING, CANARY])
def test_evicted_outcome_keeps_only_allowlisted_failure_reason(reason):
    async def run():
        orch = Orchestrator(Runner(), Runner())
        try:
            orch.task_status = {'type': 'task_status', 'taskId': 'synthetic', 'status': 'running'}
            await orch._status('failed', reason)
            assert CANARY not in json.dumps(list(orch._journal))
            assert CANARY not in json.dumps(orch._gap())
            for _ in range(512):
                await orch._broadcast({'type': 'role_health', 'role': 'worker', 'status': 'ready'})
            assert not any(e['type'] == 'task_outcome' for e in orch._journal)
            outcome = orch._gap()['outcome']
            if reason == REASONING:
                assert outcome['summary'] == REASONING
            else:
                assert 'summary' not in outcome
        finally:
            await orch.stop()
    asyncio.run(run())


@pytest.mark.parametrize('message', [None, {'untrusted': CANARY}, [CANARY]])
def test_error_filter_handles_untrusted_nonstring_values(message):
    async def run():
        orch = Orchestrator(Runner(), Runner())
        try:
            await orch._broadcast({'type': 'error', 'message': message})
            assert orch._journal[-1]['message'] == 'Assistant request failed.'
        finally:
            await orch.stop()
    asyncio.run(run())


def test_recoverable_tool_error_does_not_override_confirmed_completion():
    async def run():
        mm, worker = Runner(), Runner()
        orch = Orchestrator(mm, worker)
        await orch.start()
        try:
            await orch._send_dispatch_to_worker({'intent': 'fix_bug', 'feature': 'sample', 'spec': 'fix'})
            await worker.lines.put(json.dumps({'type': 'tool_execution_end', 'toolName': 'edit',
                'isError': True, 'result': {'content': [{'type': 'text', 'text': 'Invalid arguments ' + CANARY}]}}))
            await worker.lines.put(json.dumps({'type': 'agent_end', 'messages': [
                {'role': 'assistant', 'stopReason': 'stop', 'content': [{'type': 'text', 'text': '<task:done summary="Fixed"/>'}]}]}))
            await tick()
            assert orch.task_status['status'] == 'completed'
            assert orch.task_status['summary'] == 'Fixed'
        finally:
            await orch.stop()
    asyncio.run(run())
