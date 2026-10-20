# Separate-UID runtime feasibility — Task 1

## Scope and decision

The user approved the two-installed-app requirement ("ok"). This is a debug-only feasibility spike, not production credential isolation or a migration. No credentials are used; no existing runtime launcher, settings, credential handling or application startup behavior was changed. Task 2's production IPC remains unimplemented.

Recommended distribution: two separately built applications and two Play listings. Installation is user initiated by navigating to the companion's Store listing. There is no silent installation, `REQUEST_INSTALL_PACKAGES`, or assumption that one AAB installs another independent application identity.

## Probe implementation

- Trusted identity: `cz.trety.seed`; companion: `cz.trety.seed.runtime`; unrelated fixture: `cz.trety.seed.probe.outsider` (instrumentation adds `.test`). No shared UID.
- `runtime-contract` is a Java constants library, not a speculative production AIDL API. One versioned Binder transaction has no caller-provided paths, commands, environment or payload. Unknown transactions use Binder's normal handling.
- Companion service, signature permission, Internet permission, assets, executable libraries and narrowly allowlisted existing runtime sources are debug-only. The release companion manifest has no service/activity or permissions; release APK contains no runtime assets/native libraries. It is not a distributable product yet.
- Android enforces signature permission at binding. The transaction additionally checks actual Binder calling UID, exact installed trusted package UID/package set, permission and signature, synchronously before doing work. It does not accept a claimed package name or clear calling identity.
- Instrumentation creates `files/provider-isolation-canary` in the trusted application's private directory. Companion derives that exact path from PackageManager; the test verifies path equality and that the trusted app can still read its synthetic contents after the remote probe. Companion service performs a real `Os.open`; a host shell descendant separately attempts `cat` and must fail. No canary contents are returned.
- Private storage is hidden by Android app-data mount isolation on this phone: the observed service errno is **ENOENT (2)**, not EACCES. Tests accept explicit EACCES/EPERM/ENOENT and require the owner-side positive read, exact path and failed child read. This proves access is unavailable, not that this device specifically returns a DAC permission error. PRoot also translates inaccessible paths to ENOENT; guest denial must not be presented as an independent EACCES result.
- Host descendant and PRoot Python/fork descendant inspect `/proc/self/status` kernel UID, not PRoot's virtualized root `getuid()`. Guest checks actual fork/wait, canary unavailability, real `pty.openpty()`/isatty/write/read with select timeout, and real loopback TCP connect/send/receive. Successful PRoot execution establishes its required tracing path works, not unrestricted ptrace access to other apps.
- Each invocation exclusively allocates a distinct companion-cache directory. Deletion is checked and occurs only after process cleanup is confirmed. See the review-fix evidence below for timeout/reaping/drain verification and residual limitations. Neither instrumentation suite launches Seed activity or starts its existing runtime service.
- The outsider uses a real APK with an independently generated key under its ignored `build/fixture-signing/` directory. Tests assert actual signature mismatch and denied permission, then require Android to reject explicit service binding with SecurityException. This is not shell-only evidence. No signing key is committed; public fixture password `android` is not a credential.

## Test-first evidence and results

Baseline supplied by coordinating agent: `make verify` exit 0 (310 Python tests; Android unit/lint successful), JS 16 passed, runtime fixtures passed; original checkout clean. Not rerun here.

Physical device: Moto G32, serial `ZY22G56BVM`, Android 13/API 33, ARM64. Initial explicit `adb -s ZY22G56BVM shell pm path cz.trety.seed` returned absent. No user app was uninstalled and no activity was launched.

**Meaningful red before companion implementation:** only the new device test existed when the focused Gradle command ran. It compiled and executed one test on the phone, failing `AssertionError: separate UID companion must be installed` (exit 1). Log: `/tmp/provider-isolation-red.log`.

Intermediate diagnostics are retained in `/tmp/provider-isolation-green*.log`: initial guest check incorrectly required EACCES although Android/PRoot hid the path with ENOENT. This was corrected to assert unavailability with exact-path and owner-read controls, not silently described as EACCES. One combined Gradle invocation exposed parallel scheduling of install/test; all subsequent installation and test commands use separate sequential invocations.

Final focused physical suites: **1 boundary test passed, 1 real wrong-signer APK test passed**. Final boundary observations (including exact path-equality assertion): caller UID 10444, service UID 10425, errno 2, child true, guest true. Trusted UID changes when Android test tooling reinstalls its initially absent target; tests compare installed UIDs dynamically.

Focused verification: **382 app JVM tests in 46 suites, zero failures**; app debug lint, companion debug/release lint, outsider debug lint and companion release assembly passed. Native symbol-stripping notices and discovery warning `Failed to start Emulator console for 5580` appear in Gradle output; the actual connected tests explicitly report only Moto G32.

Logs: `/tmp/provider-isolation-final-device.log`, `/tmp/provider-isolation-final-outsider.log`, `/tmp/provider-isolation-final-lint.log`. Machine-readable test results and per-test logcat are under each module's ignored `build/outputs/androidTest-results/connected/debug/`.

### Reproduction

From this worktree's `android/` directory, with SDK, copied ignored ARM64 assets/native libraries and dependencies available:

```sh
export ANDROID_HOME=/home/borbot/android-sdk
export ANDROID_SERIAL=ZY22G56BVM
# Companion-owned lifecycle tests may remove their target at completion.
./gradlew :runtime-companion:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=cz.trety.seed.probe.ProbeProcessCleanupTest
# Deliberately separate commands: install must finish before trusted-app testing.
./gradlew :runtime-companion:installDebug
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=cz.trety.seed.security.RuntimeUidIsolationTest
./gradlew :probe-untrusted:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=cz.trety.seed.outsider.OutsiderDenialTest
./gradlew :app:testDebugUnitTest :app:lintDebug \
  :runtime-companion:lintDebug :runtime-companion:lintRelease \
  :probe-untrusted:lintDebug :runtime-companion:assembleRelease
```

Do not uninstall user applications to reproduce red. Red was observed before companion creation/installation. Test tooling may remove/reinstall its test target; use a dedicated acceptance device and never substitute an installation with real credentials. Fixture names above are explicit. No cleanup script uninstalls user data. Deleting outsider build signing output generates a different unrelated signer; an already-installed outsider fixture then needs a deliberate fixture-only cleanup or the original generated key retained.

### Emulator evidence: missing

AVD `seed_provider_isolation`, Android 14/API 34 default x86_64, is booted as `emulator-5580`; launch log `/tmp/provider-isolation-emulator.log`. This spike did **not** run emulator tests or claim emulator acceptance. Current packaged rootfs/native executable assets are ARM64. A separate x86_64 runtime generation/package is required for emulator PRoot/PTY/network evidence; ARM64 success cannot substitute. UID core emulator testing remains outstanding too. Migration remains gated on the agreed supported-device matrix; Task 1 is not a completed emulator feasibility gate.

## Installation/lifecycle UX and publishing gates

- Install: trusted app explains the second app, navigates user to its listing, and remains blocked until an explicit compatible, authenticated companion is installed. This UX is a documented requirement, not implemented here.
- Update: applications update independently. Version/contract mismatch must fail closed with an actionable Store/update link, never invoke legacy trusted-UID execution. Version 1 here is probe-only; production compatibility handshake belongs to Task 2.
- Uninstall: uninstalling companion removes its runtime/workspace state, not trusted settings; uninstalling trusted app removes its private state, not companion state. Product UI must explain independent cleanup and recovery. Missing either identity must not grant authority or trigger fallback.
- Signing: configure matching **installed Play app-signing certificates** across both listings (including supported signing lineage/rotation). Matching upload keys do not establish matching installed certificates. Verify Play-delivered artifacts, not merely locally debug-signed APKs. This remains a mandatory publishing gate.
- The user approved two apps; this does not establish Google Play policy approval. Listing review, delivery/signing configuration, update/uninstall/mismatch UX and emulator evidence remain outstanding. No production migration should start based only on this probe. Pinned Pi integration and production bounded IPC remain additional plan gates.

## Official references

- [Signature permissions](https://developer.android.com/guide/topics/manifest/permission-element)
- [Cross-process Binder/AIDL](https://developer.android.com/develop/background-work/services/aidl)
- [Android application sandbox](https://developer.android.com/privacy-and-security/app-sandbox)
- [Multiple APK support](https://developer.android.com/google/play/publishing/multiple-apks): not a mechanism for silently installing two application identities.
- [Play App Signing](https://developer.android.com/studio/publish/app-signing#app-signing-google-play): distinguish upload and installed app-signing identity.
- [REQUEST_INSTALL_PACKAGES policy](https://support.google.com/googleplay/android-developer/answer/12085295): do not assume companion installation qualifies for this restricted permission.

## Important quality-review fixes and new physical evidence

The initial physical/spec evidence passed review; this section supersedes the initial test count and cleanup implementation descriptions above. Parent's corrected official signing/policy references were preserved.

### Meaningful red before lifecycle fixes

- `/tmp/provider-isolation-review-red-timeout.log`: a new companion instrumentation test invoked the original private `execute()` via reflection with a deliberately stuck shell and known child. After its original 60-second timeout, unjoined stdout/stderr threads threw uncaught `InterruptedIOException: read interrupted by close() on another thread`, crashing the instrumentation process. This is a runtime cleanup failure, not a missing helper/compiler error.
- `/tmp/provider-isolation-review-red-concurrency.log` and `...-red-concurrency-logcat.log`: two synchronized real Binder transactions used the same canary. The original shared `cache/isolation-probe` raced: logcat records `DirectoryNotEmptyException` while deleting `rootfs/bin` and failed executable-mode application during the other extraction. The focused concurrency test failed.

### Fixes

- Service uses an exclusively created, unique `isolation-probe-*` cache root per call. The response reports its opaque directory name and `runtimeCleaned` only after checked deletion and nonexistence. Concurrent calls do not share a process runner or rootfs. Tests require distinct names and cleanup confirmation for both calls against the same canary.
- Internal **debug-only** `ProbeProcessRunner` replaces the old private executor. A shell receipt/acknowledgement captures actual kernel PID/UID/start ticks before exec can fork. During execution it records observed same-UID descendants by kernel parent relationship. Cleanup signals only these exact revalidated UID/start-time identities, preferring PRoot's installed QUIT cleanup handler; forced cleanup has bounded waits. The direct Java process is waited/reaped on success, nonzero exit and timeout. Known descendants must no longer execute (gone, identity replaced, or zombie), and both named output-drain threads must be joined. Expected teardown IO interruptions are caught, not uncaught thread crashes. Failure to confirm cleanup is reported and the guest root is retained, never deleted as though safe. No process-name kills or external command/path API were added.
- Both service and client ARM64 skip branches were removed. All packaged architectures must actually execute the guest and report `guestOk`; missing/mismatched libraries/rootfs now fail. This is architecture-independent code, **not new emulator evidence**.
- Canary creation uses exclusive `createNewFile()` inside cleanup protection and refuses collisions before writing/binding. Only the creating test deletes it. A dedicated collision test verifies a preexisting synthetic file is neither overwritten nor deleted.
- Extraction uses a cooperative 120-second coroutine timeout. Each subprocess has a 60-second execution timeout (shorter internal test timeouts), plus explicit bounded graceful/forced termination and drain joins.

### Green: Moto G32 / Android 13 / ARM64 only

All device commands set `ANDROID_SERIAL=ZY22G56BVM` and an explicit instrumentation class:

- `:runtime-companion:connectedDebugAndroidTest`, class `cz.trety.seed.probe.ProbeProcessCleanupTest`: **3 passed**, covering normal/nonzero exit, forced host timeout with a TERM/QUIT-ignoring parent and child, and a deliberately stuck PRoot Python plus fork that both ignore TERM/QUIT. Kernel PID/start ticks were captured before timeout; tests require those exact processes to stop and no new drain threads to remain before checked root deletion.
- `:app:connectedDebugAndroidTest`, class `cz.trety.seed.security.RuntimeUidIsolationTest`: **3 passed**, covering separate-UID boundary, two concurrent Binder calls with independent cleaned roots, and preexisting canary preservation. Guest execution is unconditional.
- `:probe-untrusted:connectedDebugAndroidTest`, class `cz.trety.seed.outsider.OutsiderDenialTest`: **1 passed**, real wrong-signer APK rejection.
- **382 app JVM tests passed**, focused app/companion debug/release/outsider lint passed, and companion release assembly passed. Release artifact reinspection confirms no probe service class, assets or native payload.

Representative kernel evidence from the final green lifecycle run: direct PRoot PID 27248/start ticks 414163545/UID 10463 was reaped; stuck guest PIDs 27253/414163551 and 27256/414163573 stopped before root deletion; output drains joined. Host timeout identities 27259/414164104 and 27264/414164108 also stopped. The concurrent calls reported separate roots `isolation-probe-350956340337683234` and `isolation-probe-7614952819678690807`, each `cleaned=true`, with real guest execution. Per-test logcat retains complete observations; Android may change UIDs/PIDs on subsequent reinstallations.

Logs: `/tmp/provider-isolation-review-green-cleanup.log`, `...-green-install.log`, `...-green-boundary.log`, `...-green-outsider.log`, `...-lint.log`. The first green cleanup iteration exposed Android Process.destroy* closing pipes during forced teardown; this expected IO interruption is now classified during cleanup while still requiring joined threads. That intermediate failing run is superseded by the green logs.

### Explicit residual spike limitations

The process helper is a fixed-fixture feasibility harness, not a production malicious-process supervisor. Observed descendants are identity-checked; the tests independently capture and verify the deliberately persistent guest/fork identities. Polling `/proc` is not proof against arbitrary descendants that fork/reparent between snapshots, nor against hidden/uncertain identities. Production process ownership/lifecycle design remains a later gate. Cleanup failures retain the unique root for explicit investigation; no broad cache cleanup is attempted.

The extraction timeout is cooperative: blocking kernel/filesystem IO, `/proc` inspection, stream close, or recursive deletion is not given a hard real-time deadline. There is no hard overall Binder transaction deadline/admission limit in this debug spike. Production cancellation/backpressure and lifecycle bounds remain Task 2/later work. Unsupported/emulator assets must fail, never silently skip. The parent attempted to prepare matching x86_64 assets in a separate detached checkout; **this change did not touch that checkout or run emulator tests**. Emulator UID/guest/PTY/network evidence remains missing here.

Self-review checked fixed protocol and debug-only boundaries, per-call roots and sibling-excluding process ownership, owner-read/path controls, collision preservation, real Binder checks, unrelated signer, unconditional guest execution, timeout/reaping/drain behavior, checked fail-closed cleanup, unchanged production runtime and release payload absence. Independent production security review remains required later.

## Execution checkpoint: emulator dependency blocked

The separate emulator checkout ran `RUNTIME_ARCH=x86_64 bash scripts/build-runtime.sh`. It stopped at the first pinned download: `https://packages.termux.dev/apt/termux-main/pool/main/p/proot/proot_5.1.107.92_x86_64.deb` returns HTTP 404 (curl exit 22). Parent independently reproduced the HTTP 404. Full build log: `/tmp/provider-isolation-emulator-runtime-build.log`.

The existing builder requires package SHA-256 `70236632826c30ec0245082b633bbc7ef1e9fa5531bd51bd4f20231bfcdc999b` plus its pinned extracted executable hashes in `scripts/runtime-target.sh`. No matching x86_64 native bundle was found in the project worktrees. We did not substitute another version, weaken checksums, or change production build scripts. The API 34 x86_64 emulator boots, but that is not guest feasibility evidence.

Independent quality re-review approved commit `4644c4e` for the debug spike with no Important code blockers. Parent independently reran `make verify` (310 Python passed with one existing warning; 382 JVM tests/zero failures in XML; lint/static checks successful), all 16 JS SDK tests, runtime tooling fixtures, and all seven physical tests (3 cleanup, 3 boundary/concurrency/collision, 1 outsider). Logs: `/tmp/provider-isolation-parent-final-{verify,js,runtime-tools,cleanup,boundary-retry,outsider}.log`.

One parent verification attempt initially failed all three app boundary tests because companion instrumentation teardown had uninstalled its target; `adb ... pm path cz.trety.seed.runtime` confirmed it was absent. Reinstalling the companion after its instrumentation suite resolved the setup failure; the subsequent boundary and outsider suites passed. Follow the reproduction sequence above, which requires that reinstall explicitly. No test assertion or runtime code was weakened.

At this checkpoint Task 1 was partially complete and Task 2 had not started. Emulator acceptance was blocked by the missing artifact. No emulator pass is claimed.

## User-approved scope revision

The user subsequently directed: emulator testing is not needed now; continue using the real connected Android device. Physical ARM64 feasibility and its independent review satisfy Task 1 for this implementation scope. The x86 download failure remains recorded for future emulator work but no longer blocks Task 2. Emulator compatibility is unverified, not waived into a passing result. Two-app Play delivery/signing, pinned Pi adapter feasibility, and production adversarial testing remain gates before migration/release.
