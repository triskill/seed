"""Bounded, lossy classification. Never retain or expose provider diagnostics.

Only the finite messages below may leave this module. Event traversal is limited
in breadth and depth; arbitrary containers are not stringified or walked.
"""
from enum import Enum
import re


class Failure(Enum):
    THINKING_REQUIRED = 'Selected model requires reasoning. Choose a compatible thinking level or another model.'
    CONTEXT_LIMIT = 'The request exceeded the model’s limit. Shorten the request or choose a model with a larger context window.'
    PROVIDER_REJECTION = 'The worker model request failed.'
    MISSING_RUNTIME = 'A required runtime utility or interpreter is unavailable.'
    UNAVAILABLE_TOOL = 'The worker model requested an unavailable tool.'
    INVALID_TOOL_ARGUMENTS = 'The worker model supplied invalid tool arguments.'
    TOOL_FAILURE = 'A worker tool operation failed.'
    INCOMPLETE = 'The worker stopped before confirming task completion.'

    @property
    def message(self) -> str:
        return self.value


SAFE_FAILURE_MESSAGES = frozenset(failure.message for failure in Failure) | {
    'Invalid dispatch', 'Worker unavailable', 'Worker could not start the task', 'Worker exited',
}


def classify_failure(value: object) -> Failure:
    text = value[:4096].lower() if isinstance(value, str) else ''
    if 'reasoning is mandatory' in text or 'reasoning is required' in text:
        return Failure.THINKING_REQUIRED
    if any(term in text for term in ('maximum context', 'context length', 'context window', 'output limit', 'max_tokens', 'max_output_tokens')):
        return Failure.CONTEXT_LIMIT
    if re.search(r'\btool [^\r\n]{1,80} not found\b', text) or 'unknown tool' in text:
        return Failure.UNAVAILABLE_TOOL
    if any(term in text for term in ('invalid arguments', 'invalid tool arguments', 'validation failed for tool')):
        return Failure.INVALID_TOOL_ARGUMENTS
    if (any(term in text for term in ('command not found', 'required file not found', 'bad interpreter', 'error while loading shared libraries'))
            or ('ld-linux' in text and 'no such file' in text)
            or re.search(r'(?:^|\n)(?:sh|bash|/bin/sh): [^\n:]{1,128}: not found\b', text)
            or ('failed to run ripgrep: spawn ' in text and ' enoent' in text)):
        return Failure.MISSING_RUNTIME
    return Failure.PROVIDER_REJECTION


def _assistant_failure(message: object) -> Failure | None:
    if not isinstance(message, dict) or message.get('role') != 'assistant':
        return None
    if message.get('stopReason') in ('error', 'aborted') or message.get('errorMessage'):
        return classify_failure(message.get('errorMessage'))
    return None


def failure_from_event(event: object) -> Failure | None:
    """Inspect only documented Pi message/tool boundaries; no recursive search."""
    if not isinstance(event, dict):
        return None
    kind = event.get('type')
    if kind == 'message_end':
        return _assistant_failure(event.get('message'))
    if kind == 'agent_end':
        messages = event.get('messages')
        if isinstance(messages, list):
            for message in reversed(messages[-64:]):
                failure = _assistant_failure(message)
                if failure is not None:
                    return failure
    if kind == 'tool_execution_end' and event.get('isError') is True:
        result = event.get('result')
        if isinstance(result, dict):
            content = result.get('content')
            if isinstance(content, list):
                for block in content[:8]:
                    if isinstance(block, dict) and block.get('type') == 'text':
                        failure = classify_failure(block.get('text'))
                        if failure is not Failure.PROVIDER_REJECTION:
                            return failure
        return Failure.TOOL_FAILURE
    return None
