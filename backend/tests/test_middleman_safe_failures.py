import asyncio
import json

from seed_backend.orchestrator import Orchestrator
from tests.test_task_lifecycle import Runner, tick


def test_middleman_required_reasoning_has_constant_guidance():
    async def run():
        mm, worker = Runner(), Runner()
        orch = Orchestrator(mm, worker)
        await orch.start()
        queue = orch.subscribe()
        try:
            await mm.lines.put(json.dumps({'type': 'agent_end', 'messages': [
                {'role': 'assistant', 'stopReason': 'error', 'errorMessage':
                 'Reasoning is mandatory for this endpoint and cannot be disabled. fakeApiKey CANARY'}]}))
            await tick()
            events = [queue.get_nowait() for _ in range(queue.qsize())]
            errors = [event['message'] for event in events if event['type'] == 'error']
            assert errors == ['Selected model requires reasoning. Choose a compatible thinking level or another model.']
            assert 'CANARY' not in json.dumps(events)
        finally:
            await orch.stop()
    asyncio.run(run())
