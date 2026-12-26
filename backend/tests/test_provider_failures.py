import pytest

from seed_backend.provider_failures import Failure, classify_failure, failure_from_event


@pytest.mark.parametrize(('text', 'expected'), [
    ('Reasoning is mandatory for this endpoint and cannot be disabled.', Failure.THINKING_REQUIRED),
    ('maximum context length exceeded', Failure.CONTEXT_LIMIT),
    ('max_tokens exceeds output limit', Failure.CONTEXT_LIMIT),
    ('HTTP 400 Bad request', Failure.PROVIDER_REJECTION),
    ('curl: command not found', Failure.MISSING_RUNTIME),
    ('/usr/bin/rg: cannot execute: required file not found', Failure.MISSING_RUNTIME),
    ('/lib/ld-linux-aarch64.so.1: No such file or directory', Failure.MISSING_RUNTIME),
    ('Tool "bash" not found', Failure.UNAVAILABLE_TOOL),
    ('Tool bash not found', Failure.UNAVAILABLE_TOOL),
    ('sh: curl: not found\n\nCommand exited with code 127', Failure.MISSING_RUNTIME),
    ('Failed to run ripgrep: spawn /home/seed/.pi/agent/bin/rg ENOENT', Failure.MISSING_RUNTIME),
    ('Invalid arguments for tool edit', Failure.INVALID_TOOL_ARGUMENTS),
    ('unknown secret body', Failure.PROVIDER_REJECTION),
])
def test_only_constant_classifications(text, expected):
    result = classify_failure(text + ' fakeApiKey PRIVATE')
    assert result is expected
    assert 'PRIVATE' not in result.message


@pytest.mark.parametrize('value', [None, False, 19, [], {}, {'errorMessage': ['bad']}, 'x' * 100000 + 'Reasoning is mandatory'])
def test_untrusted_input_is_bounded_and_total(value):
    assert classify_failure(value) is Failure.PROVIDER_REJECTION


def test_unknown_tool_operation_failure_is_not_provider_rejection():
    result = failure_from_event({'type': 'tool_execution_end', 'isError': True,
        'result': {'content': [{'type': 'text', 'text': 'ENOENT: read /workspace/missing.txt PRIVATE'}]}})
    assert result.message == 'A worker tool operation failed.'
    assert classify_failure('ENOENT: read /workspace/missing.txt') is Failure.PROVIDER_REJECTION


def test_actionable_role_neutral_reasoning_guidance():
    assert classify_failure('Reasoning is mandatory').message == 'Selected model requires reasoning. Choose a compatible thinking level or another model.'


def test_actual_pi_shapes_and_bounded_unknown_events():
    assert failure_from_event({'type': 'message_end', 'message': {'role': 'assistant', 'stopReason': 'error', 'errorMessage': 'Reasoning is mandatory'}}) is Failure.THINKING_REQUIRED
    assert failure_from_event({'type': 'tool_execution_end', 'isError': True, 'result': {'content': [{'type': 'text', 'text': 'Tool "bash" not found'}]}}) is Failure.UNAVAILABLE_TOOL
    assert failure_from_event({'type': 'agent_end', 'messages': [{'role': 'assistant', 'stopReason': 'error', 'errorMessage': 'maximum context length'}]}) is Failure.CONTEXT_LIMIT
    for value in (None, [], {'type': 'tool_execution_end', 'result': {'content': 'bad'}}, {'type': 'message_end', 'message': []}, {'type': 'agent_end', 'messages': 'bad'}):
        assert failure_from_event(value) is None
    assert failure_from_event({'type': 'tool_execution_end', 'isError': False, 'result': {'content': [{'type': 'text', 'text': 'Invalid arguments'}]}}) is None
