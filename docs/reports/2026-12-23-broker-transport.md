# Inactive provider broker transport — 2026-12-23

## Scope

`play-beta-prerelease` fast-forwarded from `c5b0fd9` to `3514a84`, including the
[managed Pi package fix](2026-12-23-pi-rpc-package-resolution.md). The following
[Task 6 work](../plans/2026-12-23-broker-transport.md) is additive. The measured
ARM64 APK/AAB predate it. Do not treat them as builds of this source revision.

**No deployed credential isolation.** No production service constructs
`BrokerTransport`. No default grant, manifest exposure, Settings change, credential
migration, guest change, trusted-UID execution fallback or real provider call.
Same-UID processes can still read Pi's plaintext credentials. Play upload stays on hold.

## Transport contract

- `ProviderInferenceEndpoint(verify)` remains unavailable. Only the explicit
  `withTransport` path accepts inference budgets. The native composition uses
  `CallerVerifier` on the Binder thread (expected package, UID, permission and
  signing lineage). AIDL accepts metadata, never a claimed UID or caller IO ends.
- Session ownership is checked before handler dispatch. The broker reserves a
  grant before creating pipes and rechecks authorization after allocation. If
  allocation fails, the request and maximum tokens stay charged; concurrency is
  released. Two workers, no queue. This is not a monetary spending guarantee.
- API 30+ only: two pipes per request. Private input-read and output-write ends
  are nonblocking; only the client input-write and output-read ends go into the
  return parcel. Close input to signal EOF. Malformed or oversized input cannot
  dispatch. Client output loss, failed reply, explicit cancellation, owner death,
  shutdown, expiry and revocation interrupt work. The worker closes admitted
  server descriptors before releasing its lease. Cancellation signals rather
  than closing a file descriptor under a concurrent syscall.
- Inference allows 1–262,144 input bytes and 1–1,048,576 output bytes. A fixed
  180-second session does not renew on activity. The earlier of session expiry,
  grant expiry and request deadline wins; allocation counts against the request.
  The 30-second progress limit is separate. A comment-only SSE keepalive does not
  refresh it. The echo probe retains 10-second work and 60-second default sessions.
- The Android composition uses elapsed realtime. Session retirement removes
  authority without calling back into the broker under the registry lock. Workers
  recheck at IO boundaries and before network execution. A watchdog checks stalled
  work at 10 ms intervals and pipe waits poll for up to 50 ms. These are scheduling
  intervals, not guaranteed cancellation latency or recall of already sent data.

## Evidence

- Before implementation the new contract/probe APIs did not compile. An eager
  allocation baseline failed all three new broker admission/lifecycle tests.
  Focused host tests subsequently passed. Fake channels and loopback MockWebServer
  are not Android descriptor or cross-UID evidence.
- Independent review found two races. With the watchdog excluded, a read at the
  idle deadline and session retirement during synthetic credential lookup each
  produced one unexpected loopback request. `recordProgress` now checks the old
  deadline at the timestamp it records. `OpenRouterClient` requires fresh broker
  authorization after lookup immediately before execution. Both regressions now
  observe zero requests. The reviewer rechecked both fixes.
- `InferenceTransportDeviceTest` is probe-only: client ownership, EOF, failed
  marshalling, blocked reads/writes, reader loss, injected UID/session checks and
  unavailable defaults. Compilation is not execution. No device was operated.

### Local verification (`c2350c5`, CI wiring `b19192c`)

- `make verify`: 329 Python tests (one warning), scoped Ruff/mypy, 452 debug
  app JVM tests, 10 contract and 7 credential-core. Release app JVM: 449.
  Across these four JVM runs: 918 executions, zero failures, errors or skips;
  43 broker tests in each app variant.
- Debug/release app lint: zero errors, 43/44 warnings. Runtime-contract debug
  and release and credential-core debug: no issues. Credential-probe debug:
  zero errors and four warnings. Both app and probe `assembleDebugAndroidTest`
  passed. The updated `make verify-android` also passed separately, including
  probe compilation and lint. Workflow YAML parsed locally; no remote CI claim.
- `make verify-play-tools`: 52 Python and four Node fixtures. Device SDK: 16
  Node tests. Runtime-tooling and APK-inventory shell fixtures passed. No new
  ARM64 release build, signing, upload or account operations.

## Next gates

1. Build a disposable signed-pair test fixture separate from the configured app,
   with synthetic grants and a controlled loopback upstream. Do not give the
   existing credential probe Internet access or install over personal packages.
   With separate device approval, verify real Binder identity, owner death,
   parcel transfer/rejection, backpressure, socket cancellation, descriptor and
   capacity recovery. Include negative signer, permission, UID and stale-session
   cases. Do not substitute local Binder calls for cross-process tests.
2. Decide API 26–29 support, fresh sessions/grants for long-running work, provider
   timeouts, keepalive and schema/reasoning compatibility. No unbounded requests.
3. Execute the [pinned Pi adapter](../plans/2026-10-21-provider-isolation-remaining.md#task-7-broker-backed-pi-provider)
   against synthetic inference. Finish companion execution, fail-closed migration,
   signing/delivery checks and adversarial device acceptance before activation.
   Coordinate companion process ownership with whole-runtime Stop/Start.
