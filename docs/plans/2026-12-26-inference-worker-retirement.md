# Inference worker retirement implementation plan

> **REQUIRED SUB-SKILL:** Use the executing-plans skill to implement this plan task-by-task.

**Goal:** Replace the unchecked `previousWorkersStopped` assertion with explicit native accounting for a fixed set of disposable inference workers, without restarting continuous hosting.

**Architecture:** Keep the [verified fixture binding](../reports/2026-12-26-verified-companion-binding.md) and its private directory separate from worker lifetimes. Close admission before draining a generation; allow explicit replacement only when both the broker session and every owned worker are confirmed retired. A managed-worker receipt does not identify all callers in an unrestricted Android UID.

**Tech Stack:** Android Kotlin, `ProcessBuilder`, Linux process identity, JVM fixtures, disposable Android instrumentation and host Python/Node.

---

## Boundary and non-goals

- The original app must not launch protected agents or change Settings or existing Pi credentials. Keep this additive, debug-only and synthetic. No real grants or paid requests, no commands supplied by the guest and no device operation without separate authorization.
- `android/runtime-companion/src/debug/java/cz/trety/seed/probe/ProbeProcessRunner.kt` already captures a parent-verified PID, UID and start ticks before allowing a fixed command to execute. It waits for the leader and known descendants and joins bounded drains. `/proc` polling can miss short-lived forks, detached children or inaccessible identities. Do not equate an empty scan, `killpg`, guest messages, an absent socket or a successful Binder close with proof that every possible caller exited.
- `backend/seed_backend/pi_runner.py` creates a process group and attempts escalation and reaping. It runs inside the guest, so a `stop()` result there is not independent native proof. Do not rewrite the active launcher as part of this test.
- Preserve the continuous host, terminal and generated app. Do not broaden termination to the UID or rely on process names. If a credible production boundary cannot be demonstrated, refuse **inference replacement**, not continuous hosting. Document any residual ability of same-UID code to reconnect; real consent and durable budgets must account for the entire UID.

### 1. Test native generation ownership

1. Add `android/companion-bridge/src/test/java/cz/trety/seed/bridge/WorkerGenerationTest.kt`. Use fake time and latches. Reserve a launch before spawning; race reservation with retirement and late process publication. Reject unowned, duplicate and wrong-generation completion, missing launch receipts, unresolved children, failure to join drains, and timeout. Confirm unrelated hosting remains alive.
2. Run `cd android && ./gradlew :companion-bridge:testDebugUnitTest --tests '*WorkerGenerationTest'` and confirm failing assertions before implementation.
3. Create `android/companion-bridge/src/main/java/cz/trety/seed/bridge/WorkerGeneration.kt`. Keep handles native, opaque, scoped to one owner and not serializable over IPC. State transitions: accepting → draining → confirmed or uncertain. Reject starts during drain. Perform blocking process work outside monitors. Preserve ownership after caller timeout until actual cleanup; an unknown outcome is not permission to retry.
4. Rerun focused tests. Commit the pure ownership and failure model independently.

### 2. Require confirmed retirement for reuse

1. Extend `android/companion-bridge/src/test/java/cz/trety/seed/bridge/CompanionSessionOwnerTest.kt` with failed starts, binding death during launch, worker completion before and after broker retirement, and late completion from the previous generation. Verify zero new `openSession` calls until both sides are clean. Run the focused suite and see the regression.
2. Change `android/companion-bridge/src/main/java/cz/trety/seed/bridge/CompanionSessionOwner.kt` and `android/companion-bridge/src/debug/java/cz/trety/seed/bridge/FixtureBinding.kt` so a Boolean alone cannot authorize replacement. Require a sealed worker generation for each attempt, including ones with zero workers. Keep `detach()` terminal. Loss must stop socket admission before waiting for process or authority cleanup. Never renew a grant automatically.
3. Exercise real fixed host child processes with no inherited provider environment, separately from PRoot. Include one blocked child, a timeout and an independently surviving host process. Check canonical reaping and cleanup on test failure. No unrelated process may be signalled.
4. Run `cd android && ./gradlew :companion-bridge:testDebugUnitTest :companion-bridge:testReleaseUnitTest :companion-bridge:lintDebug`. Review cancellation, late publication and owner races before committing.

### 3. Keep the mapping probe honest

1. In `android/broker-fixture-client/src/guestTest/java/cz/trety/seed/fixture/client/GuestMappingTest.kt` and `android/broker-fixture-client/src/androidTest/java/cz/trety/seed/fixture/client/BrokerPairTest.kt`, distinguish a fixed test with no arbitrary workers from managed worker retirement. Keep the same-shell mapping test; its `.done` markers synchronize only the fixed scripts and cannot mint a native receipt. Use separate native-owned fixed calls to demonstrate worker exits if necessary.
2. Verify `make verify`, `make verify-pi-broker` with a trusted package, release JVM/lint and both default and `-PfixtureGuest=true` fixture assembly. Inspect the built manifests and test APK contents. Request independent review of ownership and attribution. Record the exact limits in TODO, release evidence and the device matrix.
3. With separate authorization only, validate against the disposable ARM64 client/server. Check that the host survives, the same directory is retained, old descriptors cannot spend, known worker identities are gone and failed or ambiguous retirement prevents replacement. No personal-package instrumentation or production activation.
