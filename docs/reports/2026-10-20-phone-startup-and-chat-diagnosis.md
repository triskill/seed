# Phone startup and unconfigured-chat diagnosis

## Status

Source fixes and automated verification are complete on `plan/provider-key-isolation`. The phone initially disconnected before final verification. **Subsequent user-reported functional acceptance:** after testing the branch again, startup worked, an OpenRouter key was added, and a simple real task succeeded. This closes the user-visible deployment/chat debugging checkpoint; an independent three-cold-start capture was not performed and this is not adversarial credential-isolation evidence. Preserve this now-configured installation during further development.

The original checkout remains `main` at `264f03a`; running plain `make run-phone-test` there does not build these branch fixes. After reconnecting, build/install the fixed branch with:

```sh
make -C .worktrees/provider-key-isolation run-phone-test DEVICE_ID=ZY22G56BVM
```

## Startup evidence and fixes

1. Original device logs show `A previous runtime launch has not exited; cleanup was requested again`, followed by PRoot QUIT and an identity-inspection failure during teardown. Start and bind both call `startOrRetry`; a request arriving during an outstanding launch invalidated its generation and retired the successful handle. A deterministic suspended-launch regression reproduces that source race. `70a3e30` coalesces ordinary queued/in-flight requests without weakening stop/restart ownership checks.
2. The first physical check after that fix still failed to reach readiness within 120 seconds. A diagnostic build established a separate real cause: `excluded=false, frozen=false, writing=true, owner=ConnectivityThread`. The DNS network callback held the ordinary runtime writer while startup immediately failed its synchronous writer admission. Installed rootfs metadata matched the APK, so extraction/version mismatch was not implicated.
3. `59e6f66` adds a startup-only suspending admission path: wait up to 10 seconds for ordinary writers, but fail closed for freeze/maintenance. Synchronous writer behavior is unchanged. Acquisition is released across timeout/cancellation; only admission, not process creation, is timed.
4. Review caught that a local admission `TimeoutCancellationException` would terminate the supervisor's command consumer. `d030ec3` converts only the local admission timeout into an ordinary startup failure. An integration regression proves Unhealthy publication followed by successful Retry; genuine parent cancellation remains cancellation.

Original capture: `/tmp/seed-startup-investigation-logcat.txt`. Physical gate proof: `/tmp/seed-gate-diagnostic-device.log`. Initial unsuccessful cold-start check: `/tmp/seed-startup-fixed-cold-starts.json`. Regression logs: `/tmp/seed-startup-race-{red,green,full}.log`, `/tmp/seed-startup-behavior-red.log`, `/tmp/seed-admission-timeout-{red,targeted-green,full-green}.log`.

The post-QUIT identity warning is not proof of the initial failure; it can occur when the process exits between liveness and identity checks. No broad process-name killing or weakened identity checks were introduced. Explicit Restart during an outstanding launch with delayed teardown remains a pre-existing separately documented edge case, not a claim of this fix.

## Chat evidence and fix

The currently installed credential-store metadata showed a JSON object with **zero provider entries**. No credential values were printed. The fresh installation timestamp was 15:45:09. Pi was responding to RPC but rejected prompts; the old backend discarded `response.error`, so the exact historical NoModel-versus-NoAPIKey rejection cannot be recovered from its logs.

The bundled Pi 0.84.2 `agent-session.js` preflight checks model and authentication before inference. Its `auth-guidance.js` defines the known NoModel/NoAPIKey messages. `06de70b` classifies only these known configuration rejections into a typed, constant safe message:

> Configure a provider login and select a model in Settings before chatting.

Unknown failures retain the generic unavailable behavior. Raw Pi/provider errors are not relayed or logged, RPC payloads are unchanged, and failed requests acquire no acceptance receipt. Users still need to log in and choose/apply a model in native Settings; this fix does not supply credentials or establish successful authenticated inference.

`chat.py` must accompany `orchestrator.py` on already-extracted installations. APK asset generation and `BackendPatchInstaller` now include that third trusted module. Regression tests require all three modules and validate every asset before writes, including an invalid final chat asset; auth/workspace preservation tests remain passing. No rootfs rebuild/reset is required.

## Verification and remaining device check

Fresh parent verification: `make verify` passed **320 Python, 397 app JVM and 3 contract JVM tests**, static checks and debug lint (one existing Python dependency warning). `:app:assembleDebug` succeeded; the APK includes all three backend patches. Logs: `/tmp/seed-phone-fix-final-verify.log`, `/tmp/seed-phone-fix-final-build.log`. Independent review approved the ordinary-start and chat/packaging fixes. Re-review of `d030ec3` confirmed the DNS admission timeout blocker is resolved, with no new Important findings.

Device operations in this diagnosis were log/metadata reads, non-destructive `am force-stop`, `install -r`, activity starts, and health probes. No `pm clear`, uninstall, restore/reset or instrumented test task was run. Target-removing instrumentation is inappropriate for a configured personal installation. Credential-state comparison after the final update is still pending because the device disconnected.

The original independent verification checklist was: install the final APK as an update; run three cold starts and require `/health` with `flask=up` without manual Retry; inspect fresh per-process logs; verify actionable unconfigured rejection without printing keys; confirm credential/workspace preservation. User follow-up now confirms working startup and authenticated OpenRouter chat. The repeated cold-start capture and independent preservation comparison remain unexecuted; do not reset/reconfigure the working personal installation merely to repeat synthetic tests.
