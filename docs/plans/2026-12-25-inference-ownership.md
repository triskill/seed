# Inference session ownership implementation plan

> **REQUIRED SUB-SKILL:** Use the executing-plans skill to implement this plan task-by-task.

**Goal:** Replace the disposable pair's hardcoded grant alias with a native, session-bound approval and prove retirement before explicit replacement. No active Seed service, provider, device, migration or runtime launch.

**Architecture:** Keep `openSession` free of production spending authority. Prefer an authenticated read-only lookup over guest-selected grant requests or a general management API. The trusted process alone attaches one approved model per session in this slice. An owner in the companion holds the session and bridge; it must not replace a listener on uncertain cleanup. The process owning PRoot must eventually own this coordinator, not an Activity. Inference expiry is not a request to stop continuous runtime hosting.

**Tech Stack:** Kotlin, versioned AIDL, session registry, native grant ledger, JVM JUnit and disposable debug APKs.

---

**Local status:** Implemented and reviewed; see [verification and open gates](../reports/2026-12-25-inference-ownership.md). This is inference session ownership, not ownership of the running Linux process tree. No cross-UID device run or trusted consent flow is claimed.

### 1. Authenticated delivery

- Test `android/runtime-contract/src/test/java/cz/trety/seed/ipc/ContractTest.kt` with deterministic clocks: no approval by default; wrong UID, wrong session, expired, oversized and repeated attachment denied; death, close, expiry and shutdown revoke exactly once. Run `cd android && ./gradlew :runtime-contract:testDebugUnitTest` before and after.
- In `runtime-contract/src/main/java/cz/trety/seed/ipc/{Messages,SessionRegistry,Endpoints,StrictTransactions}.kt` add a bounded, redacted `SessionApproval` reply and one native-only attach operation with a local revocation hook. Do not call Binder, network or the broker under a registry lock. Add `IProviderInference.readApproval(int version, String sessionId) = 4` returning nullable metadata, strictly framed, preserving transactions 0–3. Authenticate on every lookup. Native approval must not outlive the session. A synthetic open hook is opt-in only.

### 2. Companion owner

- Add `android/companion-bridge/src/{main,test}/java/cz/trety/seed/bridge/CompanionSessionOwner{,Test}.kt`. Test first with fake sessions and sockets. Exact UID/session, known version, elapsed expiry and model limits are required. No leaked grant in logs or guest wire.
- Serialize one owner generation at a time; bound caller waits without pretending Binder can be interrupted. On Stop, startup failure, peer death, listener loss or expiry, signal local close, retire remote authority and require actual bridge termination. Late replies cannot publish. No automatic reconnect, queue or renewal. Run `./gradlew :companion-bridge:testDebugUnitTest :companion-bridge:lintDebug`.

### 3. Native issuance and disposable integration

- Add a native helper under `android/app/src/main/java/cz/trety/seed/broker/` and focused tests. Explicitly issue, bind and revoke using the real grant store. On attachment failure revoke immediately. Assert closed sessions invalidate active leases and replacement never reuses prior budgets or identifiers.
- Modify `android/broker-fixture-server/src/main/java/cz/trety/seed/fixture/server/BrokerService.kt` to provision only its fixed synthetic policy at open, not on submit or read. Update `android/broker-fixture-client` instrumentation for actual lookup, malformed transactions, isolated-UID denial, explicit retirement and fresh session delivery. No test target installation. Confirm default endpoints unavailable.

### 4. Review and handoff

- Review independently; rerun focused JVM tests, `make verify`, release JVM/lint, disposable APK and instrumentation builds, `make verify-pi-broker` against trusted extraction and metadata/diff checks. Update TODO, release/phase plans and evidence. Keep real service binding/approval, packaging, guest directory bind, process-tree exit and Android acceptance separate gates.
