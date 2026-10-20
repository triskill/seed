# Provider/runtime IPC foundations — Task 2

## Scope / security status

Task 2 defines reusable authenticated endpoints, session ownership and bounded pipe transport. **Production runtime still executes under the original UID; no credential isolation or production security claim.** No key, provider, settings, launcher or terminal routing changed. No activity was launched, no real keys were used, and no user data was deliberately uninstalled. Emulator acceptance was explicitly deferred; all device evidence below is Moto G32 `ZY22G56BVM`, ARM64, Android 13/API 33 only.

`runtime-contract` is now an Android/AIDL library. Existing Task 1 `ProbeProtocol` and debug probes are retained. The app has a main implementation dependency; companion fixtures remain debug-only. Release manifests export no new IPC services/permissions, and release companion remains without runtime payload. Independent review and later production gates remain required.

## V1 contract

- `IRuntimeControl`: versioned `openSession(version, deathToken)`, `execute(RuntimeRequest)`, `closeSession(version, sessionId)`. Actions: STATUS, START, STOP, RESTORE, TERMINAL. Every action currently returns UNAVAILABLE after validation/authentication/session checks.
- `IProviderInference`: versioned `openSession`, `submit(InferenceRequest, inputPfd, outputPfd)`, `cancel`, `closeSession`. Envelope contains only session/request/grant/provider/model identifiers, input byte ceiling, output byte ceiling and deadline. No worker-minted or default grants exist. All valid submissions/cancellations currently return UNAVAILABLE, without reading/writing payloads or contacting any provider.
- Handshake OK acknowledges only allocation of an expiring session and reports actual Binder calling UID. It does **not** acknowledge provider/runtime work or issue a grant.
- No credential administration, key read/export, URL, headers, generic HTTP proxy, arbitrary command/environment or file-open operation. Unknown transactions have no handler. An authenticated companion's attempted administration transaction is rejected.
- Fixed transaction IDs (0-based in AIDL), fixed framed Parcelable fields, no Bundle/map/extensions. Scalars use ASCII identifiers `[A-Za-z0-9._-]`, 1–64 characters; no claimed package identity exists. Unknown versions fail closed. Unknown/trailing fields, invalid presence markers and malformed frames reject rather than forward.
- Valid decoded requests receive numeric `Status` errors: OK, VERSION_MISMATCH, MALFORMED, DENIED, LIMIT_EXCEEDED, SESSION_EXPIRED, UNAVAILABLE, CANCELLED, TIMEOUT, IO_ERROR. Enum wire ordinals are V1 append-only. Wire framing errors throw sanitized BadParcelableException; authentication results contain no exception details. DTO `toString` never includes identifiers/payloads; no provider body or secret is available to error handling.
- Custom strict transaction decoding is necessary: SDK-generated AIDL for this configuration does not enforce trailing-data rejection. It decodes once and owns/closes descriptors even if a later field is malformed. Do not replace it with unchecked generated dispatch. Keep the decoder and explicit AIDL transaction IDs aligned in any future version.

## Authentication

`CallerVerifier` fixes the approved inference identity to `cz.trety.seed.runtime` and the inference signature permission. Shared `AndroidCallerIdentity` supports the opposite direction with server-configured trusted package/permission. No package is taken from a request.

Every exposed method synchronously checks the **current Binder UID and PID**, installed exact approved package UID, exact singleton `getPackagesForUid` set (reject sharedUID peers), permission and installed signer compatibility. Checks precede any dispatch/identity clearing; no identity clearing is used. Bind permission is additional protection, not a replacement for per-operation checks. Tests also call the verifier through a deliberately public debug fixture.

API 28+: installed `SigningInfo` plus `hasSigningCertificate` validates platform-verified rotation history. Single-signer policy requires one current signer in the other's history, not merely a common old ancestor; multi-signer packages require exact current signer sets. API 26–27 uses PackageManager signature equality (no rotation support). No debug certificate is hardcoded. Real unrelated signer rejection and same-signer/wrong-package rejection pass on device; rotated Play APK delivery is **not** tested here and remains a release gate.

## Bounds and ownership

| Resource | Implemented bound |
| --- | --- |
| Identifier | 64 ASCII characters |
| Parcelable frame / whole known transaction | 4 KiB / 8 KiB |
| Input / output ceiling | 1 MiB each |
| Requested work deadline | 1–10,000 ms |
| Active sessions | 8 per endpoint instance, 60-second absolute lifetime |
| Sessions on expiry | Logical expiry checked on every access; scheduled physical retirement every second |
| Transport workers / queue | 2 / zero queued work (reject excess immediately) |
| Transport IO buffer / poll slice | 4 KiB / at most 50 ms |

Session IDs are fresh opaque random UUIDs, bound to actual UID and a per-client death Binder. Death, expiry, explicit close and endpoint shutdown retire the session; close by another UID fails. Reconnection allocates a new ID, never restores an old session. Registry retirement hooks support cancelling session-owned future work. There are **no grants to restore**; grant approval, replay accounting and budgets belong to Task 4 and must not gain an allow-any default.

Received PFD copies belong to the endpoint, including denied, malformed, unknown-version, expired-session and UNAVAILABLE requests. All are closed synchronously. The caller still owns its originals and must close them. Framework-owned transaction Parcel FD references are separately released by Binder. Strict decoding closes already-unmarshalled PFDs when subsequent fields fail. Tests require actual peer EOF/POLLERR after sender Parcel references/originals are dropped, rather than merely checking a mock close call.

`BoundedPipeTransport` is a standalone **byte-copy foundation, not wired to an inference/lifecycle handler**. It takes ownership of dedicated pipe ends, requires FIFO descriptors with correct read/write modes, uses private nonblocking open-file descriptions, caps bytes/deadline/concurrency and closes both ends on success, malformed IO, caps, rejection, cancellation or disconnect (`close`). It does not parse messages/tools, authorize grants or acknowledge inference. Callbacks are local and must be nonblocking; no remote callbacks are dispatched. Deadline/cancellation are checked between nonblocking IO/poll operations; this is not a hard real-time guarantee against OS scheduling/kernel failure.

Important adversarial detail: Binder/dup descriptors share mutable file-status flags with their sender. Merely setting O_NONBLOCK on the received duplicate would let the sender unset it and defeat bounded IO. Transport instead validates an owned FIFO and reopens **only that owned descriptor** via `/proc/self/fd/<owned-fd>` with NONBLOCK/CLOEXEC to obtain independent flags. No caller-selected path is accepted. The device test establishes independence after an actual byte crosses the transport. Reopen/policy denial fails closed with IO_ERROR. Public `fcntlInt` used for access-mode validation requires API 30; on API 26–29 the byte transport returns UNAVAILABLE and closes its inputs, never falls back to blocking IO. Only API 33 is accepted here; older-device transport implementation/acceptance is deferred, not claimed.

Future production integration must couple session-retirement hooks to owned work, add strict messages/tools schema parsing behind descriptor caps, native-only grants/replay/usage limits and concrete provider behavior (Task 4), and actual lifecycle/terminal transport (Task 6). There is no speculative provider or launcher export now.

## Test-first and debugging evidence

1. Before fixture endpoint implementation, `:app:connectedDebugAndroidTest` with class `cz.trety.seed.security.RuntimeIpcTest` compiled and ran, failing **authenticated lifecycle endpoint must exist**. `/tmp/provider-ipc-red.log`, exit 1. Companion had been installed separately; this was a missing endpoint, not syntax failure.
2. Self-review found generated AIDL dispatch accepted appended unknown transaction fields. A new real Binder test failed **unknown trailing transaction field accepted** before strict dispatch was added. `/tmp/provider-ipc-trailing-red.log`, exit 1. Final RuntimeIpcTest passes.
3. Adversarial transport review found shared NONBLOCK flags. A new real-pipe test failed **expected 0 but was 2048** on sender-owned duplicates after actual byte delivery. `/tmp/provider-ipc-shared-flags-red.log`, exit 1. Private reopen fix passes `/tmp/provider-ipc-shared-flags-green.log` and final acceptance.
4. JVM validator/session/policy tests were authored before their classes and run green after implementation. The meaningful initial red was device endpoint absence, not an unresolved-symbol compiler failure. Not every individual validation assertion had a separately recorded red run.
5. Build-script edits exposed existing non-idempotent outsider key generation (`alias outsider already exists`). Added `onlyIf` to preserve its existing ignored key, never replace its signer. `/tmp/provider-ipc-outsider.log` records the failure. Actual unrelated-signer device tests subsequently pass.
6. An outsider test initially observed SIGNATURE_UNKNOWN_PACKAGE because app instrumentation had removed its target. `adb pm path cz.trety.seed` confirmed absence. Reinstall the app after app instrumentation, just as companion must be reinstalled after its instrumentation. No assertion was relaxed.
7. Lint found public fcntlInt's API-30 requirement; older APIs now explicitly fail closed. AGP's foreground-service detector inspects the unmerged debug manifest: adding fixture services caused a false report despite main/merged RuntimeService already declaring dataSync. Repeating the existing main declaration in debug fixes the detector without altering runtime behavior; no lint checks were disabled.
8. One malformed-descriptor test initially polled POLLOUT, which can precede Binder releasing transaction Parcel FD refs. It now waits specifically for POLLERR (events=0), still requiring actual peer closure with a deadline. `/tmp/provider-ipc-final-companion.log` records that intermediate test failure; the acceptance logs below supersede it.

## Final verification

- `ANDROID_HOME=/home/borbot/android-sdk make verify`: exit 0, **310 Python passed** (one preexisting warning), static checks, **383 app JVM + 3 contract JVM tests**, zero failures, app/contract debug lint. `/tmp/provider-ipc-final-verify.log`. Makefile now includes contract JVM tests/lint in ordinary **no-device** verification. No new companion JVM tests were added.
- `:runtime-companion:lintDebug :runtime-companion:lintRelease :probe-untrusted:lintDebug :app:assembleRelease :runtime-companion:assembleRelease`: exit 0. `/tmp/provider-ipc-final-lint-release.log`.
- Final physical acceptance, separate Gradle invocations, explicit classes: **4 companion tests** (1 new IPC + 3 Task 1 cleanup), **13 app tests** (5 IPC + 5 pipe transport + 3 Task 1 boundary), **2 outsider tests** (1 new IPC + 1 Task 1). **19 passed, zero skipped/failures**. Logs `/tmp/provider-ipc-acceptance-{companion,app,outsider}.log`; install logs use the same prefix. This includes all seven Task 1 physical regressions.

### Reproduce on the approved dedicated phone

From `android/` (configured SDK and ignored ARM64 assets/libraries already present):

```sh
export ANDROID_HOME=/home/borbot/android-sdk
export ANDROID_SERIAL=ZY22G56BVM
./gradlew :app:installDebug
./gradlew :runtime-companion:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=cz.trety.seed.probe.ProviderIpcTest,cz.trety.seed.probe.ProbeProcessCleanupTest
./gradlew :runtime-companion:installDebug
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=cz.trety.seed.security.RuntimeIpcTest,cz.trety.seed.security.BoundedPipeTransportTest,cz.trety.seed.security.RuntimeUidIsolationTest
./gradlew :app:installDebug
./gradlew :probe-untrusted:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=cz.trety.seed.outsider.OutsiderIpcTest,cz.trety.seed.outsider.OutsiderDenialTest
./gradlew :app:testDebugUnitTest :runtime-contract:testDebugUnitTest
```

Do not combine installs and instrumentation into one Gradle invocation. Instrumentation may remove its initially absent target. Do not substitute an app installation with user data/keys, launch MainActivity, delete fixture signing keys, or uninstall user packages to reproduce red.

## Official API evidence read before implementation

- [AIDL guide and Stub/service/client/Parcelable examples](https://developer.android.com/develop/background-work/services/aidl): remote thread-pool dispatch, synchronous calling identity, Parcelable validation, stable transaction IDs.
- [PackageManager installed signing and hasSigningCertificate](https://developer.android.com/reference/android/content/pm/PackageManager#hasSigningCertificate(java.lang.String,%20byte[],%20int)): installed verified signing history, not caller-claimed identity.
- [Os.poll](https://developer.android.com/reference/android/system/Os#poll(android.system.StructPollfd[],%20int)) and [Os.fcntlInt](https://developer.android.com/reference/android/system/Os#fcntlInt(java.io.FileDescriptor,%20int,%20int)): readiness, nonblocking descriptors and API availability.
- [IBinder.linkToDeath](https://developer.android.com/reference/android/os/IBinder#linkToDeath(android.os.IBinder.DeathRecipient,%20int)): per-client death retirement. Real separate-process death is tested, not simulated only with a mock callback.

Self-review checked actual decoder layouts, descriptor error ownership (including partial unmarshalling), signer/package/permission conjunction, no identity clearing, admission/deadline behavior, mutable sender flags, death/reconnect behavior, main/release exports and unchanged runtime/key routing. Parent/independent code review is still required before advancing the implementation checkpoint.
