# Broker IPC hardening — remaining plan Batch 2 Task 5

## Scope and outcome

Additive prerequisite hardening only; no broker, grants, vault behavior, active Settings routing or provider requests were added. `Endpoints.kt` is unchanged: valid provider work remains `UNAVAILABLE`, with no active work handler or new SessionRegistry API.

- `android/runtime-contract/src/main/java/cz/trety/seed/ipc/SessionRegistry.kt`: retirement removes the entry once under the existing synchronized monitor. Unlink and retired hooks independently contain ordinary `Exception`; cancellation still runs in `finally`. A failed hook no longer aborts shutdown/expiry batches or terminates future scheduled reaps. Fatal errors, including `VirtualMachineError`, still escape.
- `android/runtime-contract/src/main/java/cz/trety/seed/ipc/Messages.kt`: `IpcResult.CREATOR` rejects out-of-range status ordinals with `BadParcelableException`, consistent with channel decoding.
- `android/app/src/debug/java/cz/trety/seed/security/{FixtureGenerationResult,InferenceIpcFixtureService}.kt`: debug-only, synchronized identity-generation completion state. Supersede the old generation **before** cancelling its transfer. A delayed old callback cannot replace either the new pending marker or its completed result. Current-generation cancellation still publishes normally. No request/broker/vault classes were changed.

## Regressions and TDD evidence

`ContractTest.kt` adds six host regressions covering both failing hooks during shutdown, retired-hook-only expiry failure, actual scheduled-executor survival into a later expiry, death/close behavior, fatal errors from either hook, and concurrent/reentrant death/close/shutdown with exactly-once retirement/unlink.

`android/app/src/testDebug/java/cz/trety/seed/security/FixtureGenerationResultTest.kt` adds three host tests: late old completion against pending and finished replacement generations, plus reset/current cancellation. The helper was first extracted with the fixture's unconditional completion behavior; those two stale-generation regressions failed before introducing identity guarding. Debug tests are in `testDebug` so release tests do not depend on debug-only sources.

Functional red, before fixes:

```sh
cd android
ANDROID_HOME=/home/borbot/android-sdk ./gradlew \
  :runtime-contract:testDebugUnitTest :app:testDebugUnitTest \
  --tests '*ContractTest' --tests '*FixtureGenerationResultTest' \
  > /tmp/broker-ipc-red.log 2>&1
```

Exit 1: contract 7 tests / 4 expected failures (throwing hooks and suppressed future reaping); filtered app 9 tests / 2 expected stale-generation assertion failures. The extra two contract race/fatal-retired coverage cases were added afterward.

## No-device verification

```sh
cd android
ANDROID_HOME=/home/borbot/android-sdk ./gradlew \
  :runtime-contract:testDebugUnitTest :app:testDebugUnitTest \
  :runtime-contract:lintDebug :app:lintDebug :credential-probe:lintDebug \
  :credential-probe:assembleDebugAndroidTest :app:assembleDebugAndroidTest \
  > /tmp/broker-ipc-final.log 2>&1
```

Exit 0. Initial full green is also retained at `/tmp/broker-ipc-green.log`; final rerun includes the additional contract cases and debug test source-set placement.

Final XML results:

| Module/check | Result |
| --- | --- |
| runtime-contract JVM | 9 tests, 0 failures/errors/skips |
| app JVM | 400 tests, 0 failures/errors/skips |
| runtime-contract lint | 0 errors, 1 warning |
| app lint | 0 errors, 43 warnings |
| credential-probe lint | 0 errors, 4 warnings |
| app debug instrumentation APK | assembled, not installed/run |
| credential-probe debug instrumentation APK | assembled, not installed/run |

Lint is not warning-free. `git diff --check` passes.

## Independent review and parent verification

Independent specification/code-quality review approved `64ceae8` with no Important bugs found after reading all nine changed files and checking the functional red/green evidence. Parent explicitly reran `:runtime-contract:testDebugUnitTest --rerun`; all 9 tests passed (`/tmp/broker-ipc-parent-verify.log`). Approval covers source/host hardening, not execution of the platform Parcel tests below.

## Deferred platform gate and safety

No Robolectric dependency/platform Parcel runtime is configured for existing JVM tests. Do not interpret Android stub-JVM compilation or unit-test success as platform Parcel acceptance. `android/credential-probe/src/androidTest/java/cz/trety/seed/security/IpcResultParcelDeviceTest.kt` supplies **two compile-checked, unexecuted** real-Parcel tests: negative/minimum/boundary/maximum unknown statuses must throw `BadParcelableException`, and every known status must round-trip. The probe has an androidTest-only runtime-contract dependency; these tests use no service bindings, files, keys, or upstream. Their actual red/green platform execution remains deferred while the phone is disconnected. Do not run the configured personal app's instrumentation suites to close this gate.

No device commands, instrumentation execution, installation, original-app credential reads, real upstream traffic, rootfs rebuild or source asset regeneration occurred. No new on-device acceptance is claimed; API 26–29/device transport acceptance remains deferred. Gradle's existing generated prompt/patch packaging tasks were up-to-date; no runtime generation script was invoked.

The user's `android/app/src/main/assets/linux/seed_version.json` remains modified and unstaged, byte-identical to task entry (SHA-256 `ae91106b3a05ff1e0b9197ec97db28af9d55d0c1dc3faaaf26446e942c154399`). Plan files were not edited or staged by this task; an external unstaged change to the remaining-plan file appeared during execution and was preserved. Only scoped hardening sources/tests, the probe test dependency, and this report are committed.
