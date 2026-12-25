# Provider Key Isolation Implementation Plan

> **REQUIRED SUB-SKILL:** Use the executing-plans skill to implement this plan task-by-task.

**Goal:** Preserve unrestricted shell and generated-code execution in a runtime sandbox while preventing that runtime from reading reusable provider credentials.

**Architecture:** Keep native credential entry, a credential vault, fixed provider clients, and device consent in the original Android application. Move PRoot, Python, Pi, generated apps, extensions, and PTYs into a separately installed companion application with a distinct Android UID; connect them through narrow authenticated Binder contracts. Workers use a broker-backed Pi provider adapter, never upstream credentials.

**Tech Stack:** Kotlin/Android services, Binder/AIDL, Android Keystore, existing PRoot/Node/Pi/Python runtime, TypeScript Pi extension, Gradle multi-application build.

**Current status (2026-12-26):** Work continues on `play-beta-prerelease`. The [inactive server-owned transport](../reports/2026-12-23-broker-transport.md), [synthetic Pi/Android fixtures](../reports/2026-12-24-broker-fixtures.md) and [dormant companion bridge](../reports/2026-12-24-companion-bridge.md) now include [native session ownership](../reports/2026-12-25-inference-ownership.md) for a single approved model. Only the disposable server automatically approves synthetic grants. The [dormant package and private directory](../reports/2026-12-25-protected-guest-delivery.md) passed artifact and host checks. [Verified binding](../reports/2026-12-26-verified-companion-binding.md) is disposable-only. Cross-UID inference, PRoot mapping acceptance, worker ownership and protected cutover are still pending. Historical phone approvals below do not authorize new device work.

**Earlier checkpoint:** Implementation in progress on `plan/provider-key-isolation`. User approved two installed apps and subsequently directed acceptance on the connected physical ARM64 phone, deferring emulator testing. Tasks 1–2 physical feasibility, IPC foundations and independent reviews are complete for API 33; emulator coverage is not claimed and the x86 download failure is not a blocker for this approved scope. See `docs/reports/provider-ipc-verification.md` for the corrected server-owned channel contract and 26 phone tests. An additive native vault/core and isolated synthetic probe are now implemented and independently reviewed (`50ab8ed`, 7 core JVM and 8 phone-probe tests). An additive bounded OpenRouter broker kernel is now host-tested and independently reviewed (`7295532`, follow-up `07f936d`, 30 broker tests); server-owned inference transport and actual Binder/device coupling remain pending, so the production endpoint is still unavailable. Active Settings routing, executed Pi adapter integration, production UID migration and credential cutover remain unimplemented. Continue with `docs/plans/2026-10-21-provider-isolation-remaining.md`, which stages vault development separately from protected Settings activation to preserve the working OpenRouter setup. Play delivery/signing and pinned-Pi integration remain mandatory gates before production migration/release. No production security claim until device adversarial tests pass.

---

## 1. Security contract and non-goals

Threat: malicious generated Python, shell commands, Pi extensions, packages, or prompt-injected workers can exercise all authority of the runtime UID. Treat the entire Python backend as untrusted, not merely individual worker roles.

Trusted UID owns credential encryption/decryption, provider destinations, authorization headers, provider settings mutations, and grant policy. No arbitrary executable, mutable Python backend, user extension, or terminal runs there. A second process under the same UID is NOT isolation. Do not use sharedUserId.

Runtime UID owns rootfs, workspace, Python backend, Pi state, generated-app servers and terminals. Shell remains unrestricted within this Android sandbox: it can damage its own runtime and any deliberately shared files. This is not a per-directory or per-worker Linux sandbox. It cannot access the original application's private credential storage through normal Android filesystem/process access.

Not promised: protection from Android/kernel exploits, rooted devices, a compromised trusted app/provider, or theft of keys previously exposed by old releases. Malicious workers can exfiltrate workspace data through network access and can misuse authorized inference. Bounded grants mitigate spending; they do not prove a request is benign. Runtime capabilities are not reusable upstream credentials, but are still sensitive.

No QEMU restoration. Historical QEMU was user-mode instruction translation, not a VM boundary. Full-system virtualization is out of scope.

## 2. Verified current integration points

- `android/app/src/main/java/cz/trety/seed/ui/settings/{SettingsScreen,SettingsForm,SettingsViewModel}.kt`: currently sends keys to backend.
- `android/app/src/main/java/cz/trety/seed/data/{BackendApi,AndroidSettingsRepo}.kt`: backend configuration contract and legacy encrypted settings migration.
- `backend/seed_backend/{service,pi_settings}.py`: key-taking control endpoint and Pi `auth.json` writes.
- Host `filesDir/linux/pi-agent/auth.json` is shared into PRoot; mode 0600 does not isolate same-UID code.
- `backend/seed_backend/{orchestrator,pi_runner,pi_control,model_catalog}.py`: Pi invocation, discovery and selection. Control starts with `--no-extensions`; broker integration must explicitly address that without trusting arbitrary extensions.
- `android/app/src/main/java/cz/trety/seed/runtime/{RuntimeService,RuntimeBinder,ProotRunner,ProotCommand,SeedTerminalManager}.kt`: existing same-UID execution and local Binder object sharing.
- `android/app/src/main/java/cz/trety/seed/runtime/{RuntimeExtractor,RuntimeRestoreCoordinator,RuntimeRestoreTransaction}.kt`: migration/restore currently preserves credential-bearing Pi state.
- `android/app/src/main/java/cz/trety/seed/device/{DeviceWebBridge,AndroidDeviceCapabilities}.kt`: privileged device bridge stays in original app.
- `scripts/build-runtime.sh`: pinned Pi 0.84.2. Host-installed Pi API compatibility is not evidence for the bundled version.

## 3. Proposed contracts

Create `android/runtime-contract/` as an Android library shared by the two APKs. Use explicit component binding, signature-level permissions, and calling UID/package/signature checks at each privileged Binder entry. Never trust a supplied package name. Independently version contracts and fail closed on incompatible versions. Same certificate must not grant credential administration to the companion.

Separate interfaces:

1. Runtime lifecycle/terminal transport: original app controls companion start/stop/restore and receives status and bounded streams. No arbitrary original-UID command execution.
2. Provider inference: companion can request approved model operations using short-lived grants. It cannot read/write credentials, destinations, headers, or native settings.
3. Credential administration: native settings calls trusted in-process code only; do not export an administrative Binder or HTTP endpoint to the runtime.

Inference request shape: protocol version, grant ID, request ID, approved provider/model ID, messages/tools and supported generation options. Reject arbitrary URL/header/HTTP method fields. Apply payload, output, concurrency, elapsed-time and per-grant usage limits; support cancellation and backpressure. Transport streams over bounded file descriptors rather than large Binder parcels. Broker owns TLS, endpoint selection and redirects (disable initially); never forward provider response headers or raw error bodies without sanitization.

Grant limits must be visible and revocable from trusted UI. A request/token budget is not a guaranteed currency budget unless provider accounting supports it. Reserve capacity before dispatch, reconcile usage, and conservatively account for interrupted requests. No automatic unrestricted fallback on errors.

The companion adapter uses a private filesystem Unix socket with same-UID admission, not a localhost port. Any companion process can request bounded inference within the native session's grants. The trusted broker must enforce authorization, expiry, cancellation and budgets regardless of the guest implementation. No management or credential API is available to the guest.

## 4. Execution discipline

For each implementation task below: write the listed failing tests first, run the focused suite and observe the intended failure, implement the minimum change, rerun the suite, then commit only that task's files. New hardware-dependent behavior requires instrumented tests; mocked UID checks are not security evidence. Record exact device/API/build results. Use requesting-code-review and verification-before-completion before declaring the boundary complete.

Planning-only branch does not establish a fresh executable baseline. Before implementation run from a configured checkout:

```sh
make verify
node --test android/app/src/test/js/device-sdk.test.cjs
bash scripts/tests/runtime-tools-test.sh
```

Record failures before modifying executable code. Runtime and device validation also require separately built assets, SDK, dependencies and device access; do not infer those from a documentation check.

### Task 1: Prove and approve the Android identity/distribution architecture

**Files:** create `docs/reports/provider-isolation-feasibility.md`; modify `android/settings.gradle.kts`; create `android/runtime-contract/build.gradle.kts`, `android/runtime-companion/build.gradle.kts`, `android/runtime-companion/src/main/AndroidManifest.xml`; create `android/app/src/androidTest/java/cz/trety/seed/security/RuntimeUidIsolationTest.kt` and companion probe service/tests.

1. Write device tests expecting distinct UIDs, denied trusted-file access, rejected unsigned callers, and no shared UID. Use a canary file, never a real key.
2. Run the new tests before the companion exists; record failure.
3. Build minimal signature-protected companion probe; install both APKs. Prove descendant execution, PRoot/ptrace, PTY and network feasibility on the connected ARM64 physical phone. Emulator coverage is deferred by explicit user direction; do not claim x86 acceptance.
4. Document two-package installation/update/uninstall/version-mismatch UX and current Play policy/delivery constraints. Do not assume one AAB can install two independent app identities or silently install a companion. Obtain user approval before migrating the product.
5. If companion distribution is unacceptable, STOP and investigate isolatedProcess as a separate spike: prove executable/rootfs access, ptrace, PTY, descendants and networking. Do not silently fall back to same-UID execution.
6. Rerun tests; commit `spike: prove separate-UID runtime and record distribution gate`.

### Task 2: Specify bounded IPC and authorization

**Files:** create `android/runtime-contract/src/main/aidl/cz/trety/seed/ipc/IRuntimeControl.aidl`, `IProviderInference.aidl`; create contract DTOs under `android/runtime-contract/src/main/java/cz/trety/seed/ipc/`; create `android/app/src/main/java/cz/trety/seed/security/CallerVerifier.kt`; create corresponding JVM and instrumentation tests.

1. Test unknown versions, oversized/malformed requests, spoofed package IDs, wrong signature, runtime attempts at administration, Binder death, timeout and descriptor closure.
2. Define minimal lifecycle and inference operations, bounded descriptors and explicit errors. No key read, key export, arbitrary file-open, generic HTTP proxy, or command execution operation.
3. Implement calling identity checks before clearing Binder identity or dispatching work. Validate actual calling UID against the approved companion and supported signer lineage.
4. Test authenticated companion success and a real unrelated test APK denial. Reconnect must not resurrect grants.
5. Run `cd android && ./gradlew :app:testDebugUnitTest :runtime-contract:testDebugUnitTest`; device assertions run through `:app:connectedDebugAndroidTest` after installing test APKs. Commit `feat: define authenticated runtime IPC contracts`.

### Task 3: Add native credential vault and trusted settings path

**Execution update:** additive vault/core/probe (3a) is complete; active native Settings routing (3b) is deferred until the broker/adapter/companion cutover. Follow the remaining-work plan instead of breaking legacy chat or copying vaulted credentials back into Pi.

**Files:** create `android/app/src/main/java/cz/trety/seed/security/{CredentialVault,ProviderRegistry}.kt`; modify settings UI/ViewModel and `data/AndroidSettingsRepo.kt`; create `android/app/src/test/java/cz/trety/seed/security/CredentialVaultTest.kt` and device vault tests; update `SettingsViewModelTest.kt`.

1. Test save/replace/delete/status without secret readback to UI/backend; reject unknown providers and invalid endpoint configuration. Test encryption failure and unavailable Keystore fail closed.
2. Store encrypted records in original private storage using Android Keystore-backed authenticated encryption. Exclude backups/transfer; do not claim Keystore alone protects against same-UID execution.
3. Route native key entry directly into the vault, not `BackendApi`/Python. Clear transient form state on completion/disposal; exclude values from logs, saved state, crash reports and clipboard conveniences.
4. Return only configured status and non-secret provider/model metadata. Persist no worker-supplied provider endpoints or executable configuration in the trusted registry.
5. Run JVM/device tests; commit `feat: keep provider credentials in native vault`.

### Task 4: Build a narrow provider broker with bounded grants

**Execution update:** native host kernel and grant policy are implemented/reviewed; Task 4 remains partial until the separate-UID server-owned transport/Binder/device gates in the remaining-work plan pass. Current user credentials and Settings remain on the legacy path.

**Files:** create `android/app/src/main/java/cz/trety/seed/broker/{ProviderBrokerService,InferenceGrantStore,ProviderClient,ProviderErrorSanitizer}.kt`; modify `android/app/src/main/AndroidManifest.xml`; create broker unit/instrumentation tests and fake upstream fixtures.

1. Write fake-upstream tests asserting authorization is injected only by broker, never echoed into events/errors. Reject unknown models, custom URLs/headers, redirects, oversize input and expired/revoked/replayed grants.
2. Implement one explicitly supported provider first; gate additional providers until their streaming/tool/usage/error contracts pass. Do not claim parity with the current allowlist automatically.
3. Implement native grant approval/revocation, concurrency and request/output limits, deadline/cancellation and conservative interrupted-request accounting. Kill/restart revokes in-flight authority.
4. Keep endpoint/client behavior fixed and dependencies minimal. No extension loading, shell, mutable executable imports or generic proxy in the trusted UID.
5. Test descriptor backpressure, service death, disconnect cancellation, TLS failures and error redaction. Commit `feat: broker bounded provider inference without exposing keys`.

### Task 5: Prove pinned Pi integration before runtime migration

**Files:** create `runtime/provider-broker/package.json`, `runtime/provider-broker/src/extension.ts`, `runtime/provider-broker/test/`; modify `scripts/build-runtime.sh`, `backend/seed_backend/{orchestrator,pi_control,model_catalog}.py`; extend `backend/tests/{test_pi_control,test_model_catalog,test_process_env}.py`.

1. Read the extension/custom-provider documentation and type declarations for bundled Pi 0.84.2; record API evidence in feasibility report. Retrieve API examples before implementation, not from the potentially different host version.
2. Write integration tests with a fake broker for text, tool calls, thinking where supported, usage, streaming errors, abort and model discovery. Requests contain no upstream API key.
3. Implement provider adapter and companion-local transport. Any dummy key required by Pi must be explicitly non-secret and useless upstream; test no credential fallback.
4. Control/catalog must use trusted broker metadata or explicitly loaded packaged adapter; do not enable arbitrary worker extensions in the original UID. Existing `pi update --models` credential assumptions must be removed or replaced.
5. Run focused Python tests with `.venv/bin/python -m pytest backend/tests/test_pi_control.py backend/tests/test_model_catalog.py backend/tests/test_process_env.py -v` and the adapter's documented test command against pinned Pi. STOP if compatibility cannot be demonstrated. Commit `feat: route pinned Pi inference through broker adapter`.

### Task 6: Move ALL arbitrary execution into the companion

**Files:** move runtime launcher/extractor/restore/PTY implementations from `android/app/src/main/java/cz/trety/seed/runtime/` into `android/runtime-companion/src/main/java/cz/trety/seed/runtime/`; retain trusted IPC lifecycle client in original app; modify both manifests, build files, `RuntimeBinder.kt`, native terminal UI integration, `scripts/build-runtime.sh`, `scripts/check-apk-runtime.sh`.

1. Extend UID tests to enumerate backend, worker, Flask, shell and terminal descendants, including after restart, restore and boot recovery. Every such process must use companion UID.
2. Move runtime assets/executable libraries to companion packaging. Remove original app launch paths and assets that permit accidental legacy fallback; treat missing companion as an actionable blocked state.
3. Replace local Binder object sharing with bounded cross-UID lifecycle/status/PTY transport (or companion-owned terminal activity). Never execute commands in the original UID to simplify terminal integration.
4. Keep workspace/rootfs private to companion. Share only deliberate capabilities/data; no broad trusted-private-directory mounts, world-readable keys or generic trusted file provider.
5. Keep native device consent in original APK. Bind existing document-scoped permissions to the new lifecycle/origin; generated HTML is untrusted even at an expected loopback origin. Broker administration is never exposed to WebView JavaScript.
6. Run existing lifecycle/restore/terminal/device suites plus adversarial UID tests. Commit in reviewable moves, ending with `feat: run all generated code under companion UID`.

### Task 7: Remove credential plumbing from runtime and backend

**Files:** modify `backend/seed_backend/{service,pi_settings,orchestrator,pi_control,model_catalog,process_env}.py`; modify `android/app/src/main/java/cz/trety/seed/data/BackendApi.kt`; extend `backend/tests/{test_pi_config,test_shared_pi_config,test_agent_apply,test_service,test_process_env}.py` and Android settings tests.

1. Test runtime API cannot accept/store/export provider secrets and runtime cannot forward credential mutations to trusted settings.
2. Replace secret-taking Python endpoints with non-secret broker-backed configuration/status as needed. Separate lifecycle/control tokens from inference grants; neither grants vault administration.
3. Ensure no keys enter Pi `auth.json`, models config, environment, argv, prompts, session logs, debug output or packaged assets. Do not restore credential environment variables for catalog refresh.
4. Use synthetic canaries and recursive runtime artifact/log scans; never print real keys. Test malformed provider errors cannot leak authorization values.
5. Run focused tests and full `make verify`; commit `refactor: remove reusable credentials from runtime state`.

### Task 8: Crash-safe migration, restore and downgrade behavior

**Files:** create `android/app/src/main/java/cz/trety/seed/security/CredentialMigration.kt`; modify original/companion lifecycle migration and `RuntimeRestoreTransaction.kt`, `RuntimeExtractor.kt`, backup/data-extraction XML; extend `LegacyCredentialTest`, restore suites and new migration instrumentation tests.

1. Test known legacy encrypted settings and `linux/pi-agent/auth.json` sources, conflicts, malformed files, symlinks, partial imports and process death at every checkpoint.
2. Stop and confirm exit of all old same-UID runtime/terminal descendants BEFORE key import or reuse. Block old launch paths for the entire transaction and subsequent launches.
3. Import supported credentials to vault, verify durable write, transfer only explicitly allowed non-secret runtime state over authenticated bounded transfer, sanitize auth/config/log artifacts, and remove known legacy key copies. Never copy auth wholesale into companion.
4. Do not promise secure erasure from flash, arbitrary historical logs or previous compromise. Recommend key rotation for existing installations; never claim migration undoes prior exposure.
5. Restore must preserve vault separately, restore only companion runtime, and never reintroduce auth from packaged/legacy state. Missing/incompatible/uninstalled companion and interrupted upgrades fail closed with recovery UX.
6. Document downgrade limitations; protect against ordinary supported downgrade flows, without claiming protection against privileged restore or rooted installation. Test reinstall and signing/version mismatches.
7. Run migration/restore device suites; commit `feat: migrate credentials without exposing them to runtime`.

### Task 9: Adversarial release gate and documentation

**Files:** create `android/app/src/androidTest/java/cz/trety/seed/security/ProviderBoundaryAttackTest.kt`, companion attack fixtures, `scripts/tests/provider-key-isolation-test.sh`, `docs/reports/provider-key-isolation-verification.md`; update `README.md`, `android/README.md`, `docs/decisions/agent-freedom-and-runtime-recovery.md` and applicable Play release checklist.

1. From actual runtime shell attempt trusted private-file reads, proc/environment inspection, vault mutation, Binder spoofing, arbitrary destination/header injection, redirects, replay, descriptor abuse, malicious extension execution and original-UID command launch. All forbidden operations must fail without leaking canaries.
2. From an unrelated APK probe localhost and exported components. Runtime access must not become general local-app access.
3. Demonstrate intended freedoms: shell/package execution, generated Flask app, tool calls, terminals, restart/restore and user-approved device features still work. Demonstrate inference grant exhaustion/revocation works even with hostile runtime.
4. Run `make verify`, JS SDK tests, runtime packaging fixtures, companion tests, and `cd android && ./gradlew :app:connectedDebugAndroidTest :runtime-companion:connectedDebugAndroidTest` on the approved device/API matrix. Build ARM64 runtime with `make RUNTIME_ARCH=arm64 runtime` before device delivery as required by existing build docs.
5. Independently review broker, IPC and migration. Update the prior accepted-risk decision explicitly: runtime can still damage itself, but cannot intentionally receive reusable provider credentials. Document network/data/spend residual risks and supported providers.
6. Verify Play delivery/install/update flow for both apps and user-approved UX. Release is blocked until gates pass; do not advertise a hardened boundary based only on JVM tests or a separate process name.
7. Commit `test: verify provider credential boundary for public release`.

## Completion criteria

- Real Android UID separation for every arbitrary-execution path, including terminal, restore and failure fallback.
- No reusable upstream credential in companion files, memory inputs, transport, environment, logs or settings API by design and canary tests.
- Broker authorizes only bounded inference to trusted destinations; worker cannot administer credentials.
- Pinned Pi streaming/tools/cancellation/model selection work for explicitly supported providers.
- Migration and restoration do not resurrect shared credentials or same-UID execution.
- Distribution/installation UX approved, device evidence recorded, independent security review complete.

## Execution handoff

Implement with executing-plans in batches, beginning with Tasks 1–2 and a review checkpoint. Do not start mass runtime migration until distribution and Pi adapter feasibility are proven. The plan intentionally does not prescribe unverified Pi API calls, AIDL payload layouts or provider wire implementations: those must be concretized and reviewed during the bounded spikes rather than guessed from another version.
