# Verified companion binding — 2026-12-26

**Scope: disposable fixtures only.** Binding a service does not open a session,
listen on the guest socket, authorize spending or start Linux. No Android tests
ran, no live credentials were read and no production service was enabled. The
app still uses the legacy same-UID runtime and plaintext Pi credentials. Hold
publication, including Internal testing.

[Implementation plan](../plans/2026-12-25-verified-companion-binding.md) ·
[Measured ARM64 guest](2026-12-25-protected-guest-delivery.md) ·
[Next: worker retirement](../plans/2026-12-26-inference-worker-retirement.md)

## Identity and trust boundary

- `7050fc4` and `87f921c`: `ServicePolicy` checks an explicit component, distinct
  UID, package membership, fixed version, install/update timestamps, enabled and
  exported service, no isolated/external process, signature permission declaration,
  permission owner and client grant. The snapshots before registration, at the
  callback and after installing the death watch must agree. Missing or changed
  evidence prevents publication.
- Both disposable apps pin `versionCode = 1`. `AndroidCallerIdentity` still checks
  the incoming UID and permission synchronously on **every** endpoint operation.
  It also rejects a declared shared UID even if Android package visibility hides
  its other members. Only the disposable service specifies the new client version
  constraint. Multi-signer sets must match exactly; for single signers the platform
  must verify one current certificate in the other's lineage. A shared old ancestor
  alone is insufficient.
- The service is `cz.trety.seed.fixture.server.BrokerService` and requires
  `cz.trety.seed.fixture.server.INFER`. It is trusted to return **its own** endpoint.
  An interface descriptor, remote Binder and death watch do not establish the
  originating UID of a deliberately delegated Binder. There is no independent
  reverse identity handshake, continuous package attestation or production Play
  signer acceptance. Same-UID guest code is not trusted to enforce spending policy.

## Lifecycle and review

`84738f8` adds a one-shot `InferenceBinding` and a debug-only `FixtureBinding`
composition. The disposable client may acquire one managed binding per process.
A worker handles package queries, registration, interface/death checks and cleanup.
Callbacks only record the first candidate or signal loss. Duplicate, null, wrong
component, disconnect, binding death, endpoint death and caller timeout revoke
admission. There is no implicit rebind or reopening on service recovery.

The caller's deadline bounds its wait; Binder and package-manager work cannot be
forcibly interrupted. Stop signals loss first. The worker detaches the session
owner, waits for session retirement and listener/IPC cleanup, then unlinks the
death recipient and unbinds. A disconnect alone does not count as broker death.
Unconfirmed cleanup prevents another managed binding. A clean stop retains the
runtime directory; only explicit final destruction after runtime cleanup releases
the process slot. The fixture does not reconnect to a replacement service inside
that stopped runtime. Its guest may continue hosting without inference.

Independent review exposed two important distinctions:

1. A listener created during `bind` could briefly serve a request even when its
   caller later timed out. Two regressions failed with the earlier binding-only
   predicate. Admission, relay and submission now require the **published, live
   session generation**. Cancellation closes admission independently of eventual
   descriptor cleanup. Timeout, stalled bind and cancellation tests passed.
2. A raw AIDL proxy can outlive an unbind. The managed fixture no longer exposes
   such a proxy. Deliberate malformed-transaction, forwarding and protocol tests
   use a separate instrumentation-only binding with explicit session cleanup.
   Those tests are not evidence that the process slot enforces access control.

Review also prompted explicit shared-UID rejection and two-way version checks.
Both reviewers found no remaining substantial defects within the reviewed scope
on follow-up. Reviews were static, not Android execution.

## Verification

- Focused red/green tests covered signer compatibility, declared shared UID,
  version changes, install snapshots, callbacks before registration returns,
  callback timeout, duplicate or invalid peer, blocked registration and unbind,
  disconnect versus known peer death, terminal detach and generation publication.
- `make verify`: 382 Python tests passed with one Starlette warning. Scoped Ruff
  and five-file mypy passed. `make verify-play-tools`: 55 Python and four Node
  tests. All 16 device SDK tests and both shell suites passed on the host.
- `make verify-pi-broker` with the trusted extraction from the earlier unsigned
  ARM64 AAB: seven Node tests, Python role and mapping harnesses and two pinned
  Kotlin exchanges passed. Synthetic Unix sockets and controlled loopback only.
- Fresh XML showed **990 JVM executions**, no failures, errors or skips: app
  debug/release 456/453, companion bridge 45, debug runtime companion 5,
  runtime contract 17, credential core 7, ordinary fixture server 5 and two
  separately saved opt-in exchanges. Five additional runs of the 26 binding and
  session-owner tests passed in the isolated build checkout (not added to 990).
- Lint: zero errors. Warnings: app debug/release 43/44, fixture server/client
  3/4, runtime companion and credential probe 4 each. No findings for the
  runtime contract or bridge debug/release, or credential-core debug. Debug
  companion, app instrumentation and credential-probe instrumentation assembled.
- Built the normal and `-PfixtureGuest=true` client and its instrumentation, plus
  the disposable server. In the isolated ARM64 build the opt-in client contained
  the earlier measured TAR (SHA-256 `584af3f9d42771f87b9de39e23eb67492578f829a1fe31e5efe6b20f8ed905de`),
  the managed binding and the fixed mapping scripts in the test APK. Verified
  both version codes, signature permission, Internet only on the server and test
  target `cz.trety.seed.fixture.client`. No personal-package instrumentation.
- The existing unsigned app APK/AAB measurements **predate** these IPC changes.
  They were not replaced by a release build in this checkpoint. No signing of
  release artifacts, Play account work, upload or remote CI result is implied.

## Remaining gates

1. Under separate authorization only, execute the disposable tests on Android.
   Check signer/version and permission negatives, hidden shared-UID siblings,
   package replacement and service death, blocked calls, descriptor recovery,
   clean stop during a live session, the retained directory and final destruction.
   Verify the PRoot mapping and two sessions without restarting the shell.
2. Replace the fixture's `previousWorkersStopped` assertion with observed worker
   retirement. Neither a guest marker nor a Binder death proves arbitrary workers
   exited. A surviving same-UID process can connect to a future socket. Treat
   real authorization as exposure to that UID and enforce limits in the trusted app.
3. Keep production inactive until authenticated service delivery, native consent,
   durable cumulative budgets, whole-runtime ownership and Stop/Start, companion
   UID migration, credential migration and [release acceptance](../release/google-play-device-acceptance.md).
