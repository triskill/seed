# Inactive broker transport implementation plan

> **REQUIRED SUB-SKILL:** Use the executing-plans skill to implement this plan task-by-task.

**Status:** Implemented locally; [verification and outstanding device gates](../reports/2026-12-23-broker-transport.md). Production remains unavailable.

**Goal:** Connect authenticated, bounded inference metadata to private Android pipes and the existing broker without activating any production endpoint.

**Architecture:** Keep `ProviderInferenceEndpoint(verify)` unavailable. A separate opt-in factory supplies session liveness to a native handler; verify on the Binder thread and reserve the native grant before pipe creation. The worker alone closes server ends. Cancellation, failed replies and consumer loss invalidate IO and the existing watchdog cancels stalled network work. No callback from the session lock into the broker.

**Tech Stack:** Kotlin, Android AIDL/ParcelFileDescriptor, android.system.Os, JUnit, synthetic credential-probe instrumentation.

---

[Task 6](2026-10-21-provider-isolation-remaining.md#task-6-broker-authorization-and-openrouter-client) local slice only. Do not bind a service, mint a default grant, use a real provider or run device tests.

1. In `android/runtime-contract/src/test/java/cz/trety/seed/ipc/ContractTest.kt`, test inference limits distinct from the 10-second echo and 60-second default session. In `Protocol.kt`, `Messages.kt`, `SessionRegistry.kt`, define a separate inference budget using the existing 180-second kernel ceiling, not a sliding renewal. Test exact expiry, owner death and wrong UID. Require positive input up to 256 KiB and output up to 1 MiB. Keep legacy validation unchanged.
2. In `android/app/src/test/java/cz/trety/seed/broker/ProviderBrokerTest.kt`, test rejected admission before allocation, death/expiry during allocation, allocation failure, stalled IO and disconnect. In `ProviderBroker.kt`, defer allocation until after reservation, recheck authority and deadline before dispatch, and release concurrency only after cleanup. Keep the 30-second progress cap. Use one monotonic elapsed clock for composition.
3. In `android/credential-probe/src/androidTest/java/cz/trety/seed/security/`, specify descriptor ownership, returned EOF, cancellation, reply failure and inactive defaults. In `android/runtime-contract/src/main/java/cz/trety/seed/ipc/`, implement nonblocking private pipes and an explicit authenticated endpoint factory. Compose in `android/app/src/main/java/cz/trety/seed/broker/` using `CallerVerifier` without registering or starting it. No incoming FD, same-UID fallback or network call in the probe.
4. Run `cd android && ./gradlew :runtime-contract:testDebugUnitTest :app:testDebugUnitTest :credential-probe:assembleDebugAndroidTest`, then `make verify` at the root and release JVM/lint checks. Record red/green evidence, remaining device gates and any unverified assumptions in the report, TODO and phase plan. Never treat compilation as device acceptance.
