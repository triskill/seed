# Companion bridge and protected Pi launch — 2026-12-24

**Host result:** the patched Pi 0.84.2 CLI selected a synthetic model, sent
`hello` over a private Unix socket, and received `hello` with `stop` from the
Kotlin broker's loopback fixture. The test recorded one LIST, one CALL and one
charged request. **Not deployed.** The active app still shares its UID and Pi
`auth.json` with unrestricted code. No personal data, provider traffic, Android
installation, migration, signing or upload was involved.

Implemented on `play-beta-prerelease` in `cf2502a` and `02b9dab` following the
[wire contract](../plans/2026-12-24-companion-bridge.md) and the earlier
[disposable pair](2026-12-24-broker-fixtures.md).

## What ran

- `make verify-pi-broker` used Node 22.19.0 and the trusted Pi extraction from
  the [earlier unsigned AAB](2026-12-23-pi-rpc-package-resolution.md). The
  [harness](../../runtime/provider-broker/README.md) checks both package versions
  and reviewed module hashes. Tests use disposable state and deny ordinary Node
  network access except the synthetic Unix path. This is not an OS sandbox.
- Seven Node tests covered the socket client and prior provider cases. The CLI
  started with retries enabled, acknowledged `set_auto_retry(false)` and issued
  exactly one CALL on failure. Invalid and changed catalogs made no CALL.
- Separately, [protected Python runners](../../backend/seed_backend/protected_pi.py)
  started the real CLI against a synthetic Unix peer. Control advertised no
  tools, middleman only `read,grep,find,ls`, and worker retained its built-ins
  including shell and write access. No built-in was invoked. Guest paths were
  mapped to host test paths; the earlier guest archive contains the Pi entry
  point and both role prompts. Replacing `test-model` with `test-model-v2`
  between Python and CLI LISTs prevented readiness and stopped the child.
  The profile checks provider, ID, both token limits and thinking off, refuses
  catalog updates and does not auto-restart. Replacement requires a new runner.
- Two opt-in JVM tests exercised host pipes and the full CLI socket path. The
  [Unix harness](../../android/broker-fixture-server/src/test/java/cz/trety/seed/fixture/server/HostBridge.kt)
  used `BridgeEngine`, JDK pipes, native grant/schema checks and a synthetic
  SSE upstream, **not** Android Binder. The initial request failed because the
  CLI prepended a system prompt. The loopback peer now admits one optional
  system message before its single user message, within a 256 KiB body limit.

## Android boundary

The new library is linked by the debug companion and disposable client, not the
trusted app. `CompanionBridge` requires API 30+, creates a private directory
under `noBackupFilesDir`, binds a filesystem socket and checks peer UID. Every
process of that UID must be treated as able to spend authorized inference
budget. The local protocol exposes public model limits, not native session or
grant IDs. Only the trusted broker can authorize an upstream request.

Independent review found selection drift and implicit retries, plus two relay
failures. Regression tests reproduced a terminal success escaping before a late
native error and stalled synchronous calls retaining workers. The relay now
holds terminal events until native EOF and pipe closure. Two separate no-queue
IPC slots bound guest waits for submission to at most two seconds. Late replies
close their pipes; cancellation is best effort after local closure. Follow-up
static review confirmed the fixes. **Binder calls themselves cannot be forcibly
interrupted.** A wedged service can prevent `awaitStopped` from succeeding;
replacement must fail closed, not accumulate listeners or IPC pools.

The disposable socket → Binder → pipe test compiled only. `apkanalyzer`
confirmed that only the fixture server requests Internet among the pair, and
client instrumentation targets `cz.trety.seed.fixture.client` only.

## Local verification

- `make verify`: 382 Python tests passed (one Starlette deprecation warning),
  scoped Ruff and five-file mypy checks passed. Additional Ruff checks passed
  for the profile, its tests and the host role harness.
- 934 JVM test executions, zero failures, errors or skips: app 453 debug and
  450 release, 10 runtime-contract, 10 companion-bridge, seven credential-core,
  two loopback and two opt-in exchanges. A combined forced rerun exceeded the
  shell timeout during release; the separate forced release run passed in 91 s.
  Counts use fresh XML, preserving the ordinary fixture result before filtering.
- Lint: no errors. App debug/release 43/44 warnings, fixture server/client 3/4,
  credential probe four; no findings in bridge, runtime-contract or credential-core
  debug checks. Both fixture APKs and app, credential-probe and fixture-client
  instrumentation assembled. Debug companion Kotlin compiled.
- `make verify-play-tools`: 52 Python and four Node fixtures passed. Device SDK:
  16 Node tests passed. Runtime-tool and APK-inventory shell suites passed.
  Remote CI was not run. The pinned extraction remains opt-in.

## Remaining gates

1. Define the companion process owner and authenticated native approvals. Prove
   revocation and cleanup on expiry, death, Stop and Restore before replacing a
   session. Never silently renew grants or fall back to the trusted UID.
2. Package and check the fixed extension, map the private directory at
   `/run/seed-broker` through PRoot, and test fresh, retained and restored
   layouts. The current guest and previous artifact measurements predate this
   work. Dedicated Pi directories are not a security boundary.
3. With separate authorization, exercise the disposable pair on Android: real
   UID and signer negatives, private path/socket ownership, failed transfer,
   backpressure, descriptor counts, death and reconnect. Resolve API 26–29.
4. Move all execution, implement protected selection and credential migration,
   and verify Play delivery before cutover. The [release gates](../release/google-play-readiness.md)
   still apply; this is not clearance for Internal testing.
