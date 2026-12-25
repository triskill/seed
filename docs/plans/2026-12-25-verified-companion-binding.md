# Verified companion binding implementation plan

> **REQUIRED SUB-SKILL:** Use the executing-plans skill to implement this plan task-by-task.

**Goal:** Give a single companion process an authenticated, explicitly retired inference-service binding, initially only in disposable fixtures.

**Architecture:** Keep `AndroidCallerIdentity` on every server transaction. Add independent client checks before binding and before accepting callbacks, and serialize a single binding generation without blocking Android callbacks. Loss retires inference, not Linux hosting; no automatic reconnect, authorization or credential fallback.

**Tech Stack:** Android Kotlin, API 30+ fixtures, Binder/AIDL, PackageManager, JVM tests and Gradle.

---

**Status — 2026-12-26:** [Implementation and verification](../reports/2026-12-26-verified-companion-binding.md)
complete for disposable host tests and Android assembly only. Device behavior,
production binding and [actual worker retirement](2026-12-26-inference-worker-retirement.md)
remain open. Identity is verified at the installed service boundary; the service
is trusted to supply its own endpoint.

## Limits and inputs

[Guest delivery](../reports/2026-12-25-protected-guest-delivery.md) does not prove
Android PRoot mapping or process ownership. The original app has **no production
inference service** to activate. Do not bind its debug probe, create real grants,
change existing Settings, launch arbitrary commands or operate a device here.
Only the disposable server is allowed to auto-approve, and only synthetic calls.

### 1. Authenticate a fixed service, not an arbitrary Binder

- Create `android/companion-bridge/src/test/java/cz/trety/seed/bridge/ServicePolicyTest.kt`.
  Start with an accepted synthetic record and mutate one property per rejection:
  wrong explicit component or UID, shared UID, own UID, stale version/install,
  missing visibility, wrong permission owner/protection, disabled/unexported or
  isolated service, incompatible current signers or signing history. No package,
  certificate, component, UID or permission comes from guest input.
- Run `cd android && ./gradlew :companion-bridge:testDebugUnitTest --tests '*ServicePolicyTest'`.
  Require a failing regression before implementation. Define the pure policy in
  `android/companion-bridge/src/main/java/cz/trety/seed/bridge/ServicePolicy.kt`.
  Use exact package membership, distinct installed UID, fixed component, installed
  signature permission and service declaration. Reject incomplete evidence.
- Reuse the installed-signer checks in `android/runtime-contract/src/main/java/cz/trety/seed/ipc/CallerIdentity.kt`
  without weakening per-transaction verification. Multi-signers need exact sets;
  verified lineage is not merely a common historic signer. Verify again when the
  callback arrives; reject changes from the pre-bind snapshot. A descriptor string
  or `isBinderAlive` alone is not proof of identity.
- Rerun the focused test plus `./gradlew :runtime-contract:testDebugUnitTest` from
  `android/`. Commit the policy and tests separately from lifecycle code.

### 2. Bound startup and retirement

- Create `android/companion-bridge/src/test/java/cz/trety/seed/bridge/InferenceBindingTest.kt`.
  Fake clock, registration, callbacks and cleanup. Cover synchronous callback
  before registration returns, blocked bind, timeout, cancellation, callback
  after stop, duplicate/null callback, Binder death, binding death, package
  replacement, invalid interface, unknown unbind status and concurrent starts.
  Assert zero `openSession` before explicit authorization and no automatic restart.
- Run `cd android && ./gradlew :companion-bridge:testDebugUnitTest --tests '*InferenceBindingTest'`
  and confirm failure. Implement `android/companion-bridge/src/main/java/cz/trety/seed/bridge/InferenceBinding.kt`
  with one generation and a bounded caller wait. Keep PackageManager, service
  registration, Binder calls and unbinding outside monitors and off callback/UI
  threads. A timeout does not interrupt Binder; late completions still need cleanup.
- Coordinate `CompanionSessionOwner.kt` in that directory. Stop accepting guest
  traffic on loss, retire the old session and unbind exactly once when required.
  Ambiguous cleanup must forbid replacement. Distinguish an actual dead authority
  from a disconnect notification. Keep the runtime directory pinned across service
  loss until final runtime teardown; no new listener unless authority and previous
  worker retirement are both independently established. Do not turn a Boolean or
  a guest marker into production worker-exit evidence.
- Rerun all bridge tests and lint. Commit after testing both callback orderings and
  any independent-review regressions.

### 3. Prove only the disposable composition

- Exercise the binding in `android/broker-fixture-client/src/androidTest/java/cz/trety/seed/fixture/client/BrokerPairTest.kt`
  and `android/broker-fixture-client/src/guestTest/java/cz/trety/seed/fixture/client/GuestMappingTest.kt`.
  Use only `cz.trety.seed.fixture.server` / `.BrokerService` with its exact `.INFER`
  permission. Keep the existing no-Internet client and verified server-side calls.
  Do not point the fixtures at personal packages or expose an endpoint selector.
- Compile both normal and `-PfixtureGuest=true` client test builds; run `make verify`,
  `make verify-pi-broker` with a trusted extraction, release JVM/lint and tooling.
  Inspect manifests and fresh test XML, request independent review and update TODO,
  release gates and evidence. No connected tests without separate authorization.
- Subsequent gates: real worker/process-tree ownership, trusted native consent and
  durable cross-session budgets, actual Android acceptance, verified two-package
  delivery and safe migration. Do not claim production credential protection here.
