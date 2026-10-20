# Provider/runtime IPC foundations — Task 2

## Scope / security status

Task 2 defines reusable authenticated endpoints, session ownership and bounded pipe transport. **Production runtime still executes under the original UID; no credential isolation or production security claim.** No key, provider, settings, launcher or terminal routing changed. No activity was launched, no real keys were used, and no user data was deliberately uninstalled. Emulator acceptance was explicitly deferred; all device evidence below is Moto G32 `ZY22G56BVM`, ARM64, Android 13/API 33 only.

`runtime-contract` is now an Android/AIDL library. Existing Task 1 `ProbeProtocol` and debug probes are retained. The app has a main implementation dependency; companion fixtures remain debug-only. Release manifests export no new IPC services/permissions, and release companion remains without runtime payload. Independent review and later production gates remain required.

## V1 contract

- `IRuntimeControl`: versioned `openSession(version, deathToken)`, `execute(RuntimeRequest)`, `closeSession(version, sessionId)`. Actions: STATUS, START, STOP, RESTORE, TERMINAL. Every action currently returns UNAVAILABLE after validation/authentication/session checks.
- `IProviderInference`: versioned `openSession`, **`submit(InferenceRequest): InferenceChannel`**, `cancel`, `closeSession`. V1 was corrected before freeze: submit accepts metadata only, **never caller-created FDs**. The response has numeric status and nullable client input-write/output-read pipe ends; only OK permits/requires both ends. Envelope contains only session/request/grant/provider/model identifiers, input byte ceiling, output byte ceiling and deadline. No worker-minted or default grants exist. The production endpoint returns UNAVAILABLE with **no descriptors** for valid submissions/cancellations, without allocating channels, reading/writing payloads or contacting any provider.
- Handshake OK acknowledges only allocation of an expiring session and reports actual Binder calling UID. It does **not** acknowledge provider/runtime work or issue a grant.
- No credential administration, key read/export, URL, headers, generic HTTP proxy, arbitrary command/environment or file-open operation. Unknown transactions have no handler. An authenticated companion's attempted administration transaction is rejected.
- Fixed transaction IDs (0-based in AIDL), fixed framed Parcelable fields, no Bundle/map/extensions. Session/request/grant/provider IDs use ASCII `[A-Za-z0-9._-]`, 1–64 characters. Model IDs separately allow `[A-Za-z0-9._:/-]`, 1–256 characters, including namespaced/revision names; whitespace/control characters and oversize reject. This is syntax only: future trusted registry exact lookup supplies authorization; model text is never interpreted as a destination URL/header. No claimed package identity exists. Unknown versions fail closed. Unknown/trailing fields, invalid presence markers and malformed frames reject rather than forward.
- Valid decoded requests receive numeric `Status` errors: OK, VERSION_MISMATCH, MALFORMED, DENIED, LIMIT_EXCEEDED, SESSION_EXPIRED, UNAVAILABLE, CANCELLED, TIMEOUT, IO_ERROR. Enum wire ordinals are V1 append-only. Wire framing errors throw sanitized BadParcelableException; authentication results contain no exception details. DTO `toString` never includes identifiers/payloads; no provider body or secret is available to error handling.
- Custom strict transaction decoding is necessary: SDK-generated AIDL for this configuration does not enforce trailing-data rejection. It decodes once and rejects appended unknown payloads, including the old incoming-descriptor layout, without unmarshalling/using those FDs. Binder owns/releases transaction Parcel references. Channel response decoding closes any already-decoded FD copies on bad/missing metadata, invalid status/presence combinations, or trailing fields within its bounded frame. Do not replace strict dispatch with unchecked generated dispatch. Keep the decoder and explicit AIDL transaction IDs aligned.

## Authentication

`CallerVerifier` fixes the approved inference identity to `cz.trety.seed.runtime` and the inference signature permission. Shared `AndroidCallerIdentity` supports the opposite direction with server-configured trusted package/permission. No package is taken from a request.

Every exposed method synchronously checks the **current Binder UID and PID**, installed exact approved package UID, exact singleton `getPackagesForUid` set (reject sharedUID peers), permission and installed signer compatibility. Checks precede any dispatch/identity clearing; no identity clearing is used. Bind permission is additional protection, not a replacement for per-operation checks. Tests also call the verifier through a deliberately public debug fixture.

API 28+: installed `SigningInfo` plus `hasSigningCertificate` validates platform-verified rotation history. Single-signer policy requires one current signer in the other's history, not merely a common old ancestor; multi-signer packages require exact current signer sets. API 26–27 uses PackageManager signature equality (no rotation support). No debug certificate is hardcoded. Real unrelated signer rejection and same-signer/wrong-package rejection pass on device; rotated Play APK delivery is **not** tested here and remains a release gate.

## Bounds and ownership

| Resource | Implemented bound |
| --- | --- |
| Opaque identifier / model identifier | 64 / 256 ASCII characters |
| Parcelable frame / whole known transaction | 4 KiB / 8 KiB |
| Input / output ceiling | 1 MiB each |
| Requested work deadline | 1–10,000 ms |
| Active sessions | 8 per endpoint instance, 60-second absolute lifetime |
| Sessions on expiry | Logical expiry checked on every access; scheduled physical retirement every second |
| Transport workers / queue | 2 / zero queued work (reject excess immediately) |
| Transport IO buffer / poll slice | 4 KiB / at most 50 ms |

Session IDs are fresh opaque random UUIDs, bound to actual UID and a per-client death Binder. Death, expiry, explicit close and endpoint shutdown retire the session; close by another UID fails. Reconnection allocates a new ID, never restores an old session. Registry retirement hooks support cancelling session-owned future work. There are **no grants to restore**; grant approval, replay accounting and budgets belong to Task 4 and must not gain an allow-any default.

Incoming inference FDs are not an API. Appended descriptor payloads reject as unknown trailing fields. Tests recycle sender Parcels and close sender originals, then require actual peer EOF/POLLERR within a deadline to establish that framework-owned transaction references were released, not merely that a mock close occurred.

`BoundedPipeTransport` is a standalone **byte-copy foundation, not wired to a production inference/lifecycle handler**. Its only entry is `open(limits, deadline, localCompletion)`: no raw incoming-FD copy entrypoint/fallback remains. The library allocates two pipes, validates and sets NONBLOCK on **only its new private server input-read/output-write ends**, and never exposes those server ends. Opposite client input-write/output-read ends have independent open-file descriptions, so a hostile client can change its own flags without changing the server's. No proc-fd reopen, chmod, world permission, or SELinux bypass is used.

Ownership is explicit:
1. Before return, a transfer record owns all four newly allocated ends. Partial allocation, invalid limits, closed transport, or exhausted admission fails closed; rejected responses have no FDs. At most two workers, zero queued work.
2. `InferenceChannel.writeToParcel(..., PARCELABLE_WRITE_RETURN_VALUE)` marshals **both client ends with per-PFD flags 0**, then closes both sender-local copies in a finally block. It does not close the first before the second is marshalled. Strict dispatch explicitly closes returned local copies too. Failed marshalling cancels associated work, closes local copies, and the failed reply Parcel releases any partially written FD references.
3. The receiving client owns its decoded input-write/output-read copies and closes them. Workers retain only private server input-read/output-write ends. Success, byte-cap failure, IO error, deadline, cancellation, disconnect (`transport.close`), or abandoned reply closes all remaining owned ends, including any still-unmarshalled client copies. Peer/client death closes its received ends through Binder/process cleanup; workers finish on EOF/error or their bounded deadline, never a blocking fallback.
4. Cancellation/deadline are checked before **and after** poll and before reporting EOF success. A failed-return regression caught a poll-wakeup race that otherwise reported OK after cancellation/peer closure; this is corrected.

The byte-copy fixture does not parse messages/tools, authorize grants or acknowledge inference. Callbacks are local and must be nonblocking; no remote callbacks are dispatched. Poll slices are at most 50 ms; deadlines are not hard real-time guarantees against OS scheduling/kernel failure. Public `fcntlInt` requires API 30; API 26–29 returns UNAVAILABLE before allocating pipes and never falls back to blocking IO. **Only physical API 33 is accepted; no emulator or API 26–29 acceptance is claimed.**

Future production integration must couple session-retirement hooks to owned work, add strict messages/tools schema parsing behind descriptor caps, native-only grants/replay/usage limits and concrete provider behavior (Task 4), and actual lifecycle/terminal transport (Task 6). There is no speculative provider or launcher export now.

## Test-first and debugging evidence

1. Before fixture endpoint implementation, `:app:connectedDebugAndroidTest` with class `cz.trety.seed.security.RuntimeIpcTest` compiled and ran, failing **authenticated lifecycle endpoint must exist**. `/tmp/provider-ipc-red.log`, exit 1. Companion had been installed separately; this was a missing endpoint, not syntax failure.
2. Self-review found generated AIDL dispatch accepted appended unknown transaction fields. A new real Binder test failed **unknown trailing transaction field accepted** before strict dispatch was added. `/tmp/provider-ipc-trailing-red.log`, exit 1. Final RuntimeIpcTest passes.
3. Historical same-UID transport review found shared NONBLOCK flags: **expected 0 but was 2048**, `/tmp/provider-ipc-shared-flags-red.log`. Private proc-fd reopen passed the same-UID green test, **but did not establish cross-UID byte transport**. Subsequent review corrected this acceptance gap (items 9–12); the private-reopen implementation has been removed, not permission-weakened.
4. JVM validator/session/policy tests were authored before their classes and run green after implementation. The meaningful initial red was device endpoint absence, not an unresolved-symbol compiler failure. Not every individual validation assertion had a separately recorded red run.
5. Build-script edits exposed existing non-idempotent outsider key generation (`alias outsider already exists`). Added `onlyIf` to preserve its existing ignored key, never replace its signer. `/tmp/provider-ipc-outsider.log` records the failure. Actual unrelated-signer device tests subsequently pass.
6. An outsider test initially observed SIGNATURE_UNKNOWN_PACKAGE because app instrumentation had removed its target. `adb pm path cz.trety.seed` confirmed absence. Reinstall the app after app instrumentation, just as companion must be reinstalled after its instrumentation. No assertion was relaxed.
7. Lint found public fcntlInt's API-30 requirement; older APIs now explicitly fail closed. AGP's foreground-service detector inspects the unmerged debug manifest: adding fixture services caused a false report despite main/merged RuntimeService already declaring dataSync. Repeating the existing main declaration in debug fixes the detector without altering runtime behavior; no lint checks were disabled.
8. One malformed-descriptor test initially polled POLLOUT, which can precede Binder releasing transaction Parcel FD refs. It now waits specifically for POLLERR (events=0), still requiring actual peer closure with a deadline. `/tmp/provider-ipc-final-companion.log` records that intermediate test failure; the acceptance logs below supersede it.

9. New actual companion-created incoming pipes crossed Binder to the app UID and invoked the then-current transport. All three tests returned IO_ERROR before byte/deadline/cancel behavior. A fixed debug-only probe of the received input FD's exact reopen returned **errno 13, EACCES** on Moto G32/API 33 with SELinux Enforcing. FD possession does not authorize reopening its inode across UIDs; DAC versus SELinux attribution was not separately established. Logs retained: `/tmp/provider-crossuid-fixture-red.log` (fixture absent/interface red), `/tmp/provider-crossuid-transport-red.log` (three meaningful transport failures). No production contract or permissions changed before this result was reported and the server-owned design was approved.
10. Model grammar test-first red: `/tmp/provider-owned-channel-model-red.log`, 3 JVM tests run, one assertion failed on `org/model:revision-1.2`. Separate bounded model syntax now accepts namespaces/revisions while keeping opaque IDs capped at 64.
11. Adapted real cross-UID tests now use server-created returned client ends. Five ProviderIpcTest tests passed in `/tmp/provider-owned-channel-companion-first.log`: exact synthetic bytes including zero/high-bit bytes, backpressure deadline, cancellation with actual peer POLLERR/EOF, hostile client NONBLOCK set/clear after an actual echoed byte, and unchanged UNAVAILABLE endpoint/authentication/malformed-transaction behavior. The old EACCES red logs remain unchanged; the new API never reopens incoming FDs.
12. Failure-path testing found a cancellation/EOF race: failed return marshalling closed the client end while the worker was inside poll, yielding OK rather than CANCELLED. `/tmp/provider-owned-channel-acceptance-app.log` records that meaningful red. Checks after poll/before EOF success fix it; `/tmp/provider-owned-channel-marshal-cancel-green.log` is the targeted green. Earlier `/tmp/provider-owned-channel-app-first.log` records test-only nullable-property compile errors and `/tmp/provider-owned-channel-app-second.log` records a test expecting IllegalStateException rather than Android's RuntimeException for a closed FD; neither is claimed as a production red.
13. Parent verification separately observed a transient WebSocket mock-log failure on its first full run; targeted chat and full reruns passed **without Python changes**. Parent logs: `/tmp/provider-ipc-parent-verify.log`, `/tmp/provider-ipc-parent-chat-rerun.log`, `/tmp/provider-ipc-parent-verify-rerun.log`.

## Final verification — corrected server-owned channels

- `ANDROID_HOME=/home/borbot/android-sdk make verify`: exit 0, **310 Python passed** (one preexisting warning), static checks, **383 app JVM + 3 contract JVM tests**, zero failures, app/contract debug lint. `/tmp/provider-owned-channel-verify.log`. Ordinary verification remains no-device; no Python code or companion JVM tests changed.
- `:runtime-companion:lintDebug :runtime-companion:lintRelease :probe-untrusted:lintDebug :probe-untrusted:lintRelease :app:assembleRelease :runtime-companion:assembleRelease`: exit 0. `/tmp/provider-owned-channel-lint-release.log`.
- Final physical acceptance, separate Gradle invocations, explicit classes: **8 companion tests** (5 IPC/transport + 3 Task 1 cleanup), **16 app tests** (5 IPC + 8 channel transport/ownership/metadata + 3 Task 1 boundary), **2 outsider tests**. **26 passed, zero skipped/failures**. Logs `/tmp/provider-owned-channel-final-{companion,app,outsider}.log`; installation logs use the same prefix. All seven Task 1 physical regressions retained. Exact byte/EOF, returned-copy closure, backpressure deadline, client flag independence, cancellation/POLLERR, two-worker admission/disconnect, caps, partial decode and partial return-marshalling cleanup are covered.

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

Self-review checked AIDL/strict dispatch alignment, response framing/status/presence validation, partial decode/return cleanup, allocation/admission cleanup, private server ends never exported, client-end flag independence, cancellation/EOF race, actual remote byte/EOF/POLLERR evidence, caller verification before allocation, unchanged main/release exports and unchanged runtime/key routing. No settings/migration/credential routing changed. Independent specification and code-quality reviews subsequently approved the corrected foundation through `2709fdb`, with no Critical/Important blockers for Task 3. Parent independently reran `make verify` (310 Python, 383 app JVM, 3 contract JVM; zero final failures), and all 26 physical tests (8 companion, 16 app, 2 outsider). Logs: `/tmp/provider-owned-channel-parent-{verify,companion,app,outsider}.log`.

Nonblocking follow-ups to address before production coupling:
- Isolate retirement/unlink callback failures so one failure cannot abort other session cleanup or scheduled reaping (`SessionRegistry.kt`, `Endpoints.kt`). Current endpoints supply no retirement hook; Task 4 must harden this before coupling sessions to active work.
- Reject unknown status integers in `IpcResult.CREATOR`, consistently with channel decoding (`Messages.kt`). No current work/authority decision relies on such decoded results.
- Use a transfer-generation check in the debug fixture so a previous cancelled completion cannot overwrite the latest result (`InferenceIpcFixtureService.kt`). Existing acceptance calls are sequential; no production state uses this fixture.

This completes the Task 2 review checkpoint only. Native vault, concrete provider broker, executed Pi adapter integration, separate-UID production execution and migration are still required; current production credentials remain exposed to the existing shared-UID runtime.
