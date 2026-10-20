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
- Rootfs extraction is into companion cache only and deleted afterward. The fixed probe has bounded subprocess waits and closes process streams. Neither instrumentation class launches Seed activity or starts its existing runtime service.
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
# Deliberately separate commands: install must finish before testing.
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
- [Play signing guidance](https://support.google.com/googleplay/android-developer/answer/12085295): distinguish upload and installed app-signing identity.

Self-review checked the fixed protocol, debug-only manifest/source/assets boundaries, exact canary path and owner-read control, real Binder caller checks, unrelated signer assertion, child/guest kernel identity, resource cleanup, unchanged production runtime, and release artifact absence of probe payload. Independent production security review remains required later.
