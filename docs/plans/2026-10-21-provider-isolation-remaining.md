# Provider Isolation Remaining Work Implementation Plan

> **REQUIRED SUB-SKILL:** Use the executing-plans skill to implement this plan task-by-task.

**Goal:** Finish provider-key isolation without disrupting the user's now-working OpenRouter setup or mistaking foundations for a deployed security boundary.

**Architecture:** Continue the accepted original-APK trusted component / companion-APK execution-UID split. Stage a native credential core, bounded OpenRouter broker and pinned-Pi adapter before atomically switching Settings and execution; never copy vaulted keys back into legacy Pi to bridge an incomplete rollout. The protected runtime receives bounded inference authority, not upstream credentials.

**Tech Stack:** Kotlin/Android Keystore AES-GCM, AtomicFile, Gradle Android libraries and a dedicated probe APK, existing AIDL/server-owned pipe channels, OkHttp, Pi 0.84.2 custom-provider extension, Python orchestration.

---

## Current handoff — 2026-12-26

Use [prerelease Phase 1a](2026-11-03-play-beta-prerelease.md#phase-1a--finish-provider-credential-isolation-without-limiting-agents)
for the current release gates. The [broker checkpoint](../reports/2026-11-04-prerelease-broker-checkpoint.md)
addresses number precision and terminal SSE completion after the original Task 6
review. Task 6 now has an [inactive transport implementation](../reports/2026-12-23-broker-transport.md).
The [disposable Android pair and pinned Pi fixtures](../reports/2026-12-24-broker-fixtures.md)
now include the [companion bridge and protected launch](../reports/2026-12-24-companion-bridge.md).
[Session ownership and read-only approvals](../reports/2026-12-25-inference-ownership.md)
are implemented for synthetic tests. The [packaged provider and disposable probe](../reports/2026-12-25-protected-guest-delivery.md)
are verified on host or compiled only. Prove the private guest bind and replacement
on Android separately. Same-UID callers can reconnect; reaping old Pi workers is mandatory.
[Verified service binding](../reports/2026-12-26-verified-companion-binding.md) now
covers disposable fixtures only. Keep the production endpoint unavailable.
[Worker retirement](2026-12-26-inference-worker-retirement.md) and actual runtime
process ownership must coordinate with Phase 2. Cross-UID tests need separate approval.
Earlier device commands and approvals below are historical, not permission to
use devices, personal credentials or paid inference now.

## Starting state and constraints

- Existing master plan: `docs/plans/2026-10-20-provider-key-isolation.md`. Tasks 1–2 are reviewed IPC/UID foundations; no production credential isolation is deployed.
- The user reports a successful phone startup and real task after adding an OpenRouter key. Record this as user-observed functional acceptance, not independent adversarial isolation evidence.
- Existing personal-phone credential/workspace state must be preserved. **Do not run `:app:connectedDebugAndroidTest` or companion target-removing suites against this configured installation.** They may uninstall test targets.
- Create `:credential-probe`, application ID `cz.trety.seed.credentialprobe`, for synthetic credential/Keystore tests. Its UID/private files/aliases must be separate from `cz.trety.seed`; no original-app service binding, key reads, restore or data clearing.
- Preserve the user's modified `android/app/src/main/assets/linux/seed_version.json` in both checkouts. Do not stage/revert generated runtime metadata or rebuild assets incidentally.
- Continue in `.worktrees/provider-key-isolation`, branch `plan/provider-key-isolation`; root checkout remains main.
- Physical ARM64 phone is the approved matrix for now. Emulator and API 26–29 transport acceptance remain deferred, not passing. Play installation/signing/policy verification remains a public-release gate; locally signed development can proceed.
- First protected provider is **OpenRouter** to match the user's validated workflow. Other existing providers remain legacy until explicitly implemented/tested; do not advertise protected parity.

## Rollout rule

Task 3 from the original plan is split into **3a additive vault/core** and **3b active Settings routing at cutover**. Immediately removing the backend's key path would break working chat before the broker/adapter exists; copying the key back into Pi would defeat isolation. Therefore normal Settings stays unchanged during additive work. The switch is fail-closed and coordinated with companion execution, migration and broker readiness. Encryption in the current shared UID is not a security boundary.

For every code task: write regression tests, observe meaningful red, implement minimal behavior, rerun focused tests, review, commit scoped files. Run verification-before-completion; retain exact logs. Never use a real key in tests, scan/export personal credential files, or initiate paid requests without explicit user intent.

## Batch 1 — native credential core and safe test target

### Task 1: Baseline and functional checkpoint

**Files:** modify `docs/reports/2026-10-20-phone-startup-and-chat-diagnosis.md`; create this plan.

1. Record the user's report that phone startup and a real OpenRouter task now work; keep the previous investigation chronology intact.
2. Run `ANDROID_HOME=/home/borbot/android-sdk make verify`, `node --test android/app/src/test/js/device-sdk.test.cjs`, and `bash scripts/tests/runtime-tools-test.sh` from the feature worktree. Expected exit 0; investigate failures before executable edits.
3. Verify git status; explicitly exclude the user-modified rootfs version file from every commit.
4. Commit only plan/checkpoint documentation.

### Task 2: Provider registry and testable vault orchestration

**Execution status:** additive Batch 1 implemented in `50ab8ed`, reviewed, and verified. See `docs/reports/2026-10-21-native-credential-vault.md` for exact evidence; active Settings is intentionally deferred.

**Files:** create `android/credential-core/build.gradle.kts`, `android/credential-core/src/main/AndroidManifest.xml`, `android/credential-core/src/main/java/cz/trety/seed/security/{ProviderRegistry,CredentialVault,CredentialContracts}.kt`; create tests under `android/credential-core/src/test/java/cz/trety/seed/security/`; modify `android/settings.gradle.kts`, `Makefile` and app dependency only after tests are green.

1. Test registry rejection of unknown provider IDs, URLs, traversal/control characters and unsupported protected providers. Initially only `openrouter` is a protected provider with fixed HTTPS destinations `https://openrouter.ai/api/v1/chat/completions` and `https://openrouter.ai/api/v1/models`. Worker metadata never changes destinations/headers.
2. Define separate Settings-facing save/delete/status interfaces and trusted native credential-use callback. There is no key-returning Settings API or exported IPC administrative operation. Kotlin interfaces are not the security boundary; only the future Android UID split supplies that boundary.
3. Write tests for save/replace/delete/status, exact synthetic round-trip through trusted callback, provider-bound associated data, clear secret-buffer ownership, empty/header-unsafe/oversized key rejection, missing/invalid records, and all crypto/storage failures.
4. Use injectable record-store and cipher interfaces for deterministic JVM fault tests. All outward failure/status messages are constant codes; exceptions must not retain/echo a fake secret embedded in an underlying exception message/cause.
5. Persist only opaque encrypted records. Cipher failure never overwrites the previous record. Persistence failure must not report successful configuration. Decrypting/status must never create a replacement key for orphaned records.
6. Focused command: `cd android && ./gradlew :credential-core:testDebugUnitTest`. Record an intended functional failure before implementation and final zero failures.
7. Add core JVM/lint tasks to ordinary no-device `make verify`. Commit `feat: add native provider credential contracts and vault core`.

### Task 3: Android-backed encryption and durable storage

**Files:** create `android/credential-core/src/main/java/cz/trety/seed/security/{AndroidCredentialVault,AndroidKeystoreCipher,AtomicCredentialRecords}.kt`; extend core tests.

1. Android Keystore key: AES/GCM/NoPadding, authenticated 128-bit tag, fresh platform-generated IV per encryption, stable version/provider associated data. No biometric prompt is required for unattended approved inference. Do not promise hardware backing or complete memory erasure.
2. Store bounded versioned records beneath `context.noBackupFilesDir`, private directory/files, fixed registry-derived filenames. No key material in preferences, argv, environment, logs or saved UI state. Reject symlinked paths/artifacts rather than following caller-controlled paths; do not expose arbitrary storage roots in production composition.
3. Use AtomicFile startWrite/finishWrite/failWrite and a process-local serialization lock. Validate all record sizes/versions/IV/tag shape before decryption. Fail closed on corrupt/truncated/tampered/swapped records.
4. Generate the Keystore key only on a genuinely new empty store. Missing/unavailable alias with existing records must fail closed, not silently replace the alias or destroy other providers' recovery state. Deleting one provider does not invalidate other records.
5. JVM tests exercise orchestration/fault boundaries; real Keystore/AtomicFile behavior requires the separate APK task below. Additive app dependency may be wired, but **do not change SettingsViewModel.login, backend auth.json, or worker launch behavior yet**.
6. Run core JVM/lint tests, app regressions, review source and commit `feat: encrypt native provider records with Android Keystore`.

### Task 4: Dedicated phone probe and Batch 1 acceptance

**Files:** create `android/credential-probe/build.gradle.kts`, `android/credential-probe/src/main/AndroidManifest.xml`, `android/credential-probe/src/androidTest/java/cz/trety/seed/security/CredentialVaultDeviceTest.kt`; modify settings/verification wiring; create `docs/reports/2026-10-21-native-credential-vault.md`.

1. The probe depends on the credential-core library, not the app APK. No runtime/rootfs/assets/Python, original app lifecycle, Internet permission or real credential migration. Use its own private storage and unique test aliases; cleanup only probe-owned synthetic test files/aliases.
2. Device tests assert distinct installed UID, synthetic save/status/replace/delete, fresh ciphertext after re-encryption, persistence across vault instances, actual encrypted-at-rest bytes, tag/AAD corruption rejection, missing alias with existing record rejection and private/no-backup storage. No original-app key/file content reads are needed.
3. Run `ANDROID_SERIAL=ZY22G56BVM ./gradlew :credential-probe:connectedDebugAndroidTest` with explicit class. Test tooling may remove only the probe target. Confirm original package remains installed; never uninstall/clear it to make a test pass.
4. Run `make verify`, core/probe lint and build checks. Independently review spec and code quality, fix Important issues, and verify actual diffs/results.
5. Report exactly what is additive and unconnected: existing OpenRouter Settings/legacy key storage unchanged; no UID-bound key-protection claim yet. Commit the probe/report and checkpoint for review.

## Batch 2 — bounded native OpenRouter broker

**Execution boundary:** keep the production endpoint unavailable and the existing Settings/runtime untouched. Implement a native broker kernel with injected, trusted session-liveness checks, private server-side channel IO, bounded zero-queue workers, and cancellation hooks; never accept caller-selected descriptors or a caller-supplied UID in the request schema. A new server-owned inference transport may coexist with the existing 10-second byte-copy probe. Its actual Android pipe/Binder coupling requires dedicated-device acceptance before activation; host fake-channel tests are not a substitute.

**Native client policy:** build a private OkHttp client (no shared logging interceptors), disable redirects/retries, and derive the authorization header in a short vault callback before network IO. Only an internal test seam can target MockWebServer; production always resolves the fixed registry URL. Strict bounded JSON messages/tools are translated to an upstream body with native model/max-token/stream fields, not blindly forwarded. Gate unsupported images/thinking/provider extensions. Use bounded SSE framing, explicit terminal events, and sanitized constant errors. OpenRouter currently documents a final usage chunk that repeats `finish_reason`; support this and OpenAI-style empty-choices accounting without double completion. Socket cancellation is not a guaranteed provider billing stop.

**Budget policy:** native grants have no implicit defaults or worker minting API; bind them to observed UID/session/provider/model. Reserve request/output capacity before dispatch, retain replay protection, release concurrency only when work actually exits, and conservatively charge interrupted work. Bound total input/output/upstream bytes, schema depth, request time and parallelism. Token/request/byte limits are not a hard USD spending guarantee. Cancellation/deadline/session loss must interrupt stalled network IO and pipe backpressure. Choose a distinct, explicit inference deadline rather than relabeling the probe's 10-second cap; check session/grant lifetime compatibility before actual composition.

### Task 5: Harden session retirement and response decoding before work coupling

**Execution status:** source/host hardening complete and independently approved in `64ceae8`; 9 contract and 400 app JVM tests passed at this checkpoint. Two new real-Parcel tests compile in the separate probe but remain unexecuted while the phone is disconnected. See `docs/reports/2026-10-21-broker-ipc-hardening.md`.

**Files:** modify `android/runtime-contract/src/main/java/cz/trety/seed/ipc/{SessionRegistry,Endpoints,Messages}.kt`, existing tests and debug fixture generation handling.

1. Regression: one retirement/unlink hook throws; all other sessions must still retire and scheduled reaping must continue. No lost cancellation authority during shutdown.
2. Reject unknown `IpcResult` status values consistently with channel decoding.
3. Prevent cancelled old debug transfer completions from overwriting a newer generation's result.
4. Run contract/app JVM and dedicated non-personal IPC tests; do not run target-removing suites against configured personal packages. Commit reviewed fixes.

### Task 6: Broker authorization and OpenRouter client

**Execution status: PARTIAL.** Host kernel implemented in `7295532`, write-failure framing bug fixed with test-first regressions in `07f936d`, and independent specification/security reviews approved this scope. Parent final verification: 320 Python, 430 app JVM (30 broker), 9 contract and 7 core tests; APK and synthetic probe instrumentation APK builds pass. No endpoint activation or personal-app operations occurred. See `docs/reports/2026-10-21-native-broker-kernel.md` for evidence, the initial transient Flask-reload test failure and remaining gates.

**Next gate:** [Transport plan](2026-12-23-broker-transport.md) implemented locally, pending real Binder/pipe acceptance. The opt-in inference path has a separate 180-second ceiling, not the 10-second copy/60-second default-session profile. Verify with a dedicated synthetic cross-UID harness on an approved device, never personal-app instrumentation. Check session renewal strategy, keepalive policy, network cancellation and owner death before activation. Task 7 requires a packaged local adapter; update the CLI-extension regression to permit only that reviewed fixed path when ready.

**Files:** create `android/app/src/main/java/cz/trety/seed/broker/{InferenceGrantStore,OpenRouterClient,ProviderBroker,ProviderErrorSanitizer}.kt` and tests under `android/app/src/test/java/cz/trety/seed/broker/`; extend credential-core trusted access integration and the strict inference schema.

1. Native-issued expiring/revocable grants bound to caller UID/session, approved model, request/output/concurrency/elapsed budgets. Runtime cannot mint grants or mutate vault/settings. Reserve capacity before dispatch and account conservatively for interrupted requests; distinguish token/request limits from guaranteed money caps. Before coupling real work, keep credential-use callbacks short/bounded and release the record lock before network/streaming IO; explicitly permit necessary scoped native authorization-header derivation while forbidding logging, persistence or worker/UI exposure. Update the borrowed-buffer contract to reflect unavoidable short-lived client copies without promising memory erasure.
2. Strict bounded messages/tools schema with unknown fields rejected; no arbitrary URL, headers, method or destinations. Use server-owned IPC channels; do not reintroduce caller-FD copying/proc-fd reopen.
3. Fixed OpenRouter TLS endpoint, injected key only inside native client, redirects disabled, no header/error-body leakage. Test fake upstream receives the synthetic key but runtime events/files/environment never do.
4. Implement OpenAI-compatible OpenRouter streaming with text/tool-call deltas, usage/error/finish events, disconnect/abort and backpressure. Handle SSE comments/keepalives, terminal `[DONE]`, fragmented tool-call identifiers/arguments and usage-only chunks; an HTTP 200 stream can still contain an `error` event. Thinking support must be explicitly tested or gated; do not claim semantics from provider marketing. API evidence: `https://openrouter.ai/docs/api_reference/streaming`, `https://openrouter.ai/docs/api_reference/errors-and-debugging`, `https://openrouter.ai/docs/api/reference/authentication`.
5. MockWebServer tests on host: malformed frames, max input/output, redirects, unknown model/provider, invalid/replayed/revoked grants, slow/stalled socket, cancellation, partial SSE, transport death, sanitized errors and no credential logging.
6. Existing foundation's 10-second byte-copy cap is not a validated model inference SLA. Choose and test explicit bounded production deadlines appropriate for OpenRouter reasoning; no unlimited timeout fallback.
7. Keep provider service unexported/unavailable until final composition is ready. Review and commit, then checkpoint.

## Batch 3 — executed pinned-Pi adapter gate

### Task 7: Broker-backed Pi provider

**Partial — 2026-12-25:** The additive adapter has executed against the patched
0.84.2 CLI and pi-ai. `make verify-pi-broker` tests host pipe and Unix socket
exchanges with the Kotlin broker and all three dormant Python roles against a
synthetic peer. The minimal package passed checks in the unsigned APK and AAB;
its entry point is `src/bridge.ts`, not the rejecting `src/extension.ts` fixture.
The Android listener, Binder client and private bind test compile. Real PRoot
mapping, device execution and production control/selection remain outstanding.

**Files:** create `runtime/provider-broker/{package.json,src/extension.ts,test/}`; modify `scripts/build-runtime.sh` and `backend/seed_backend/{orchestrator,pi_control,model_catalog,process_env}.py` with focused tests.

1. Follow `docs/reports/pinned-pi-broker-source-feasibility.md`, but recheck the newly generated bundled version before implementing. Read pinned extension/custom-provider docs completely, not only host docs.
2. Register a distinct provider and use `streamSimple` for broker events. Only harmless non-secret placeholder auth if Pi requires one; no real key or credential fallback.
3. Run exact Pi 0.84.2 through fake-broker tests for streaming, tool calls, usage, cancellation, thinking where supported, provider/model selection, catalog and control startup. Keep `--no-extensions -e /fixed/packaged/broker.ts` for control; do not load arbitrary workspace plugins in the trusted UID.
4. Replace catalog commands that restore raw key environment variables. All Pi/extensions run in companion UID.
5. Source feasibility is not acceptance. Stop migration if executed broker/Pi integration fails. Commit reviewed evidence.

## Batch 4 — production UID split, active Settings and migration

### Task 8: Move every execution path and compose protected mode

**Files:** runtime launcher/extraction/restore/PTY implementations and assets move to `android/runtime-companion`; trusted app retains native UI, consent, vault and broker. Replace local object-sharing Binder integration with authenticated IPC; update both manifests/builds/scripts, SettingsViewModel and BackendApi with tests.

1. All Python/backend/Pi/generated Flask/terminal descendants must execute under companion UID. No legacy execution fallback under original UID on missing companion/version/error.
2. Native key entry writes only the vault; protected model catalog/selection come from broker metadata, never backend key-taking APIs. UI gets status only and clears transient key state; no raw key in data-class toString/saved state/logs.
3. Keep device consent and generated WebView capabilities in original app with document/session ownership. An allowed WebView origin does not grant broker administration.
4. Missing/incompatible companion blocks protected startup with actionable install/update guidance. Two packages install/update/uninstall separately; actual installed Play signer matching/rotation remains a release verification item, not upload-key equality.
5. Re-run functional OpenRouter task only with user intent after protected mode is ready; never silently use a real key in automated tests.

### Task 9: Crash-safe credential/workspace migration and release gate

**Files:** create native credential migration coordinator; change RuntimeExtractor/RuntimeRestoreTransaction and legacy backend credential plumbing; update backup rules, release docs and adversarial tests.

1. Stop and confirm exit of legacy backend/terminals before import/cutover. Freeze launch admission for the transaction. Import recognized credentials privately without printing/exporting them; preserve user workspace/database/browser data.
2. Transfer only explicitly allowed non-secret runtime state to companion. Exclude auth, executable provider configuration and trusted settings. Journal migration and inject crashes at each boundary; validate paths/symlinks/conflicts.
3. Remove known legacy raw key copies only after verified durable vault import. The additive AtomicFile implementation currently syncs file data and checks readback; establish and test directory/parent-directory metadata durability and relevant crash phases before relying on it to delete the legacy source. Fail closed after cutover; no rollback to raw-key/shared-UID operation. Explain that flash secure erasure and undoing previous exposure are not guaranteed; recommend provider-key rotation.
4. Restore targets companion runtime only and never resurrects auth. Test missing companion, independent updates, reinstallation, downgrade/version/signing mismatch and interrupted restore/migration.
5. Adversarial real separate-UID probe cannot read vault files, inspect trusted process secrets, administer credentials, redirect injected authorization or bypass grants; authorized shell/tools/PTY/generated app remain functional. Verify spending/data-exfiltration residual risks honestly.
6. Review the whole boundary independently and confirm release manifests, delivery/signing flow, package contents, device evidence and public claims. Do not call the security project complete before this gate.

## Execution checkpoint policy

Execute Batch 1 now with TDD and independent reviews. Continue subsequent batches only after their prerequisites and review checkpoints pass. Do not hide an incomplete backend/adapter by breaking current Settings, copying keys back to Pi, or enabling a same-UID fallback. Preserve the working user's installation throughout additive development.
