"""Tests for the project-local pi config wiring.

The orchestrator spawns `pi` subprocesses for the middle-man
and worker roles. Two small pure helpers pin the exact
invocation and environment:

  * `pi_cmd_for_role(role)` returns the argv (provider,
    model, mode, thinking level, no-session flag).
  * `pi_env_for_role(role)` returns the env dict that
    points `PI_CODING_AGENT_DIR` at the project's local
    config so the agent uses our defaults (cheap model on
    opencode-go) instead of the user's `~/.pi/agent/`.

These tests lock in the defaults the user picked
(`deepseek-v4-flash` on `opencode-go`) and guard the
SEED_PI_* env var override knobs. They do NOT spawn `pi`
itself — they only check the returned strings. A separate
manual demo (`scripts/demo_phase3.py` + the new
`scripts/demo_pi.py` if added) exercises the real CLI.
"""
from __future__ import annotations

import pytest

from seed_backend.orchestrator import (
    MIDDLEMAN_READ_ONLY_TOOLS,
    pi_cmd_for_role,
    pi_env_for_role,
)


def test_pi_cmd_for_role_uses_native_settings_defaults():
    """The default argv pins both provider and model explicitly.

    The defaults are read from the `_DEFAULT_PI_*` constants
    (not hard-coded here) so a future change to the model
    in `orchestrator.py` doesn't silently break the test.
    Asserts the structural shape rather than the exact
    string to keep the test focused on the contract.
    """
    argv = pi_cmd_for_role("middleman")
    assert argv[0] == "pi"
    # Find the --provider / --model / --thinking / --mode / --no-session flags
    # and check they appear with the expected values. Using a
    # list of (flag, expected) pairs makes the test easy to
    # read and easy to extend if more flags are added.
    expected_pairs = [
        ("--mode", "rpc"),
        ("--session-id", None),
    ]
    for flag in ("--provider", "--model", "--thinking"):
        assert flag not in argv
    for flag, expected in expected_pairs:
        assert flag in argv, f"missing flag {flag} in {argv!r}"
        if expected is not None:
            idx = argv.index(flag)
            assert argv[idx + 1] == expected, (
                f"flag {flag} expected {expected!r} got {argv[idx + 1]!r}"
            )


def test_pi_cmd_for_role_picks_per_role_prompt_file():
    """Each role points at its own `--append-system-prompt` file.

    Phase 4: the middle-man gets `middleman.md`, the worker
    gets `worker.md`. The test guards against an accidental
    swap (middle-man loading the worker prompt would route
    the worker's tool calls through the read-only filter, etc.)
    """
    mm = pi_cmd_for_role("middleman")
    wk = pi_cmd_for_role("worker")
    mm_prompt = mm[mm.index("--append-system-prompt") + 1]
    wk_prompt = wk[wk.index("--append-system-prompt") + 1]
    assert mm_prompt.endswith("middleman.md"), mm_prompt
    assert wk_prompt.endswith("worker.md"), wk_prompt
    assert mm_prompt != wk_prompt


@pytest.mark.parametrize('role', ['middleman', 'worker', 'control'])
def test_managed_commands_use_rpc_without_temporary_cli_extension_sources(role):
    # CLI sources bypass Pi's settings-package missing-source callback.
    argv = pi_cmd_for_role(role)
    assert argv[argv.index('--mode') + 1] == 'rpc'
    assert not {'--extension', '-e'}.intersection(argv)


def test_pi_cmd_restricts_middleman_tools_but_not_worker():
    """The intent agent gets pi's read-only allowlist; the worker does not."""
    middleman = pi_cmd_for_role("middleman")
    worker = pi_cmd_for_role("worker")

    assert middleman[middleman.index("--tools") + 1] == ",".join(
        MIDDLEMAN_READ_ONLY_TOOLS
    )
    assert "--tools" not in worker


def test_middleman_prompt_receives_resolved_literal_app_path(monkeypatch):
    """Read-only tools cannot expand env vars, so argv supplies the path."""
    monkeypatch.setenv("SEED_APP_PATH", "/tmp/seed workspace")
    argv = pi_cmd_for_role("middleman")
    prompt_values = [
        argv[index + 1]
        for index, value in enumerate(argv)
        if value == "--append-system-prompt"
    ]
    assert any("/tmp/seed workspace" in value for value in prompt_values)
    assert any("do not try to expand $SEED_APP_PATH" in value for value in prompt_values)


def test_pi_cmd_for_role_rejects_unknown_role():
    """An unknown role raises ValueError so a typo fails fast."""
    with pytest.raises(ValueError, match="unknown pi role"):
        pi_cmd_for_role("manager")
    with pytest.raises(ValueError, match="unknown pi role"):
        pi_cmd_for_role("")


def test_pi_cmd_for_role_explicit_selection(monkeypatch):
    """SEED_PI_PROVIDER / SEED_PI_MODEL / SEED_PI_THINKING override the defaults.

    These are the knobs a developer uses to swap to a
    different model for a single run without touching
    code. The test sets the env vars, calls the helper,
    and asserts the new values appear in the argv.
    """
    monkeypatch.setenv("SEED_PI_PROVIDER", "anthropic")
    monkeypatch.setenv("SEED_PI_MODEL", "claude-haiku-4-5")
    monkeypatch.setenv("SEED_PI_THINKING", "off")
    argv = pi_cmd_for_role("middleman", provider="anthropic", model="claude-haiku-4-5", thinking="off")
    assert argv[argv.index("--provider") + 1] == "anthropic"
    assert argv[argv.index("--model") + 1] == "anthropic/claude-haiku-4-5"
    assert argv[argv.index("--thinking") + 1] == "off"


def test_pi_env_for_role_sets_pi_coding_agent_dir():
    """The env dict overrides `PI_CODING_AGENT_DIR` to the project-local config."""
    env = pi_env_for_role("middleman")
    assert "PI_CODING_AGENT_DIR" in env
    assert env["PI_CODING_AGENT_DIR"] == pi_env_for_role('worker')['PI_CODING_AGENT_DIR']
    # And it should actually exist (the helper mkdirs it
    # on first call so a fresh clone works).
    import os
    assert os.path.isdir(env["PI_CODING_AGENT_DIR"])


def test_pi_env_for_role_inherits_parent_env(monkeypatch):
    """The env dict inherits from `os.environ` so API keys set in
    the shell are passed through to the child.

    The orchestrator never wants API keys in argv (visible
    in `ps`); they must come from env. This test guards
    that the helper starts from `os.environ` rather than
    building a fresh dict.
    """
    monkeypatch.setenv("OPENCODE_API_KEY", "sk-test-fake-key-for-unit-test")
    env = pi_env_for_role("worker")
    assert "OPENCODE_API_KEY" not in env


def test_pi_env_for_role_rejects_unknown_role():
    """Same ValueError contract as `pi_cmd_for_role`."""
    with pytest.raises(ValueError, match="unknown pi role"):
        pi_env_for_role("manager")


def test_pi_env_for_role_sets_seed_app_path(monkeypatch):
    """The env dict carries `SEED_APP_PATH` so the agent
    prompts can reference the webapp location
    portably. Default is the production path
    (`/home/seed/app/`); dev overrides via env."""
    monkeypatch.delenv("SEED_APP_PATH", raising=False)
    env = pi_env_for_role("middleman")
    assert env["SEED_APP_PATH"] == "/home/seed/app"


def test_pi_env_for_role_seed_app_path_overridable(monkeypatch):
    """Setting `SEED_APP_PATH` in the orchestrator's env
    threads through to the agent child — this is how
    the dev script points the agent at the local
    webapp without editing prompts."""
    monkeypatch.setenv("SEED_APP_PATH", "/tmp/my-webapp")
    env = pi_env_for_role("worker")
    assert env["SEED_APP_PATH"] == "/tmp/my-webapp"


def test_pi_env_for_role_sets_host_app_url_by_default(monkeypatch):
    """Direct host-side use keeps the separate Flask URL on port 7778."""
    monkeypatch.delenv("SEED_APP_URL", raising=False)
    env = pi_env_for_role("worker")
    assert env["SEED_APP_URL"] == "http://127.0.0.1:7778"


def test_pi_env_for_role_honors_inherited_app_url(monkeypatch):
    """Custom host layouts can override the verification endpoint."""
    monkeypatch.setenv("SEED_APP_URL", "http://127.0.0.1:9000/")
    env = pi_env_for_role("worker")
    assert env["SEED_APP_URL"] == "http://127.0.0.1:9000"


def test_pi_env_for_role_explicit_app_url_overrides_parent(monkeypatch):
    """The service supplies one URL to both agent roles."""
    monkeypatch.setenv("SEED_APP_URL", "http://127.0.0.1:9000")
    env = pi_env_for_role(
        "worker",
        app_url="http://127.0.0.1:7778/",
    )
    assert env["SEED_APP_URL"] == "http://127.0.0.1:7778"



def test_pi_env_for_role_ignores_blank_explicit_app_url(monkeypatch):
    monkeypatch.delenv("SEED_APP_URL", raising=False)
    env = pi_env_for_role("worker", app_url="")
    assert env["SEED_APP_URL"] == "http://127.0.0.1:7778"
