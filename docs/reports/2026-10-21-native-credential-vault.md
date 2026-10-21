# Batch 1: additive native credential vault (2026-10-21)

## Scope and non-claim

Added `:credential-core` and a standalone `:credential-probe`. App dependency only: no active vault usage, Settings routing, backend credential removal, broker, service binding, credential migration, or runtime UID migration. Legacy OpenRouter remains unchanged. The legacy 18-provider catalog was not edited. A vault inside a shared UID is **not isolation**; the public native callback is not a security boundary. A later atomic cutover and UID split remain necessary.

No install/update/uninstall/clear/instrumentation of `cz.trety.seed` or `cz.trety.seed.runtime`, original-service bindings, original credential reads, or upstream model requests were performed. Device operations targeted only the synthetic probe. No runtime asset generation was invoked. Existing unstaged `android/app/src/main/assets/linux/seed_version.json` build ID `20261021T075639Z-5a1ce321` remains unstaged and unchanged by this work. Parent-owned plan edits are excluded from this commit.

## API and ownership

- `CredentialSettings`: `save(providerId, ByteArray)`, `delete(providerId)`, `status(providerId)`; no secret getter/readback.
- `TrustedCredentialUse`: synchronous `use(providerId) { borrowedBytes -> ... }`. The callback is trusted native code only, scoped to future broker use. No Binder/admin/export surface.
- Save input remains caller-owned and is not mutated. Vault copies it and clears the owned copy on success/failure. Decrypt output belongs to the vault; it is cleared in `finally`, including callback failure. Callback consumers must not retain the borrowed buffer. Short trusted native callbacks may derive scoped authorization-header copies for the private provider client; they must not perform network/streaming IO while the vault lock is held, or log, persist, expose to workers/UI, or retain copies beyond the request lifecycle. Caller buffers/copies, JVM/client/provider internal allocations and process memory cannot be guaranteed erased.
- Accepted keys: 1–4096 ASCII bytes `0x21..0x7e` (no whitespace, controls, DEL or high bytes). Only exact `openrouter` is registered. URL/path/header-like IDs and unknown providers are rejected. Registry URLs are fixed HTTPS `/api/v1/chat/completions` and `/api/v1/models` at `openrouter.ai`.
- Public operation results/status and diagnostic `toString` values are constant codes; backend/callback exceptions are discarded rather than attached as causes. No secret, request body, or provider error text is returned/logged by vault code. Injected cipher/store/callback `CANARY` exceptions are covered by JVM tests.

## Android policy

Production: `context.applicationContext.noBackupFilesDir/provider-vault-v1/openrouter.record`, alias `cz.trety.seed.provider-vault.v1`. Trusted system parent is canonicalized; vault root is deliberately not canonicalized before symlink validation. Fixed registry-owned filenames only. Reject symlink root, records, `.bak` and `.new` artifacts, including dangling links; reject non-regular children. Directory mode 0700 and record mode 0600. Same-UID hostile filesystem mutation/TOCTOU is not a boundary this establishes.

Synthetic factory requires the probe package and a 32-character lowercase hexadecimal namespace. Probe roots are `provider-vault-probe-<namespace>`, aliases `cz.trety.seed.provider-vault.probe.<namespace>.v1`. These never reference production paths/aliases. Each test uses a fresh namespace, cleans only its own probe files/alias, and never follows root symlinks on cleanup.

AES-256/GCM/NoPadding, AndroidKeyStore-generated key, platform-generated fresh encryption IV, 128-bit tag. AES-256 unsupported/unavailable fails closed; no downgrade or hardware-backing assertion. AAD is ASCII `seed:provider-vault:1:openrouter`. Binary envelope: magic `SCV1`, version byte 1, IV-length byte 12, two reserved zero bytes, big-endian ciphertext+tag length, 12-byte IV, ciphertext+tag. Total bounded to 41–4136 bytes and checked before decrypt; malformed versions/lengths/reserved fields are rejected. Cleartext is never serialized.

Key lookup errors never trigger fallback generation. Only save into a genuinely artifact-free store may generate a missing alias. Any existing file/artifact, including unknown-provider records, blocks missing-alias regeneration. Read/status/decrypt never create a key. Delete removes only the selected provider's AtomicFile artifacts, never the shared key or another provider's record.

A process-wide lock keyed by the canonical-parent/fixed-root path serializes all operations across vault instances. Factory maps each root to exactly one alias. This is **single trusted process**, not multiprocess locking. AtomicFile uses start/finish/fail; explicit descriptor sync propagates failures, and post-commit file comparison catches logged/non-throwing commit failures. Pre-write failures preserve the old record; persistence failures return UNAVAILABLE, never configured success. Tests exercise blocked `.new` and symlink failures. Power-loss/disk-full and every filesystem failure phase are not exhaustively simulated.

## Official guidance reviewed before backend implementation

- https://developer.android.com/privacy-and-security/cryptography — recommended AES-GCM/256; provider selection guidance.
- https://developer.android.com/reference/android/security/keystore/KeyGenParameterSpec — AES/GCM key generation and randomized encryption.
- https://developer.android.com/reference/android/util/AtomicFile — start/finish/fail and explicit requirement for caller synchronization.
- https://developer.android.com/identity/data/autobackup — noBackupFilesDir excluded even from explicit include rules.

Retrieved using official-page fetches; code search was unavailable. Real Android evidence below is separate from JVM software-JCA/fault tests.

## TDD / negative controls / verification

Commands ran from this worktree (`android/` for Gradle), SDK `/home/borbot/android-sdk`. Logs retained in `/tmp/native-vault-*.log`.

1. Wrote JVM tests before vault classes. `./gradlew :credential-core:testDebugUnitTest` compilation red: `/tmp/native-vault-jvm-compilation-red.log` (unresolved new API; not claimed as functional red).
2. Added API shells returning UNAVAILABLE/empty AAD. Same command: `/tmp/native-vault-jvm-red.log`, 5 tests / 5 failures. Lifecycle and validation assertions and AAD equality failed; record-dependent tests also hit missing-record NPEs. This establishes missing functionality, not complete crypto-tamper evidence.
3. Implemented vault/envelope; `./gradlew :credential-core:testDebugUnitTest :credential-core:lintDebug`: `/tmp/native-vault-jvm-green.log`, 5 tests passing and lint passing. Later ownership/fault and malformed-record coverage brought JVM total to 7 (additional coverage, not claimed as separate test-first cycles).
4. Wrote probe tests before Android backend, with unavailable-only factory. `ANDROID_SERIAL=ZY22G56BVM ./gradlew :credential-probe:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=cz.trety.seed.security.CredentialVaultDeviceTest`: `/tmp/native-vault-device-red.log`, 5 tests / 4 functional failures (save expected OK, got UNAVAILABLE; status expected EMPTY, got UNAVAILABLE); UID/permissions test passed.
5. Implemented Keystore/AtomicFile backends. `/tmp/native-vault-device-green.log`: 5 device tests passed plus core JVM/lint and probe lint. Added actual wrong-provider-AAD, orphan-artifact and concurrent-instance coverage, reaching 8 device tests.
6. Actual crypto-edge negative control: temporarily changed Android decrypt AAD to `other-provider`, ran only `CredentialVaultDeviceTest#actualKeystoreRejectsWrongProviderAad`. `/tmp/native-vault-device-aad-negative-control.log`: **1 test failed, expected UNAVAILABLE but got CONFIGURED**. This demonstrates the real Keystore test detects accepting another provider's authenticated ciphertext. Restored correct AAD immediately; mutant not committed. This is a post-implementation negative control, not a fabricated pre-implementation red.
7. Final restored-source command:

   `ANDROID_SERIAL=ZY22G56BVM ./gradlew :credential-core:testDebugUnitTest :credential-core:lintDebug :credential-probe:lintDebug :credential-probe:assembleDebug :credential-probe:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=cz.trety.seed.security.CredentialVaultDeviceTest`

   `/tmp/native-vault-final-focused.log`: success, 7 JVM tests, **8 actual device tests, 0 failures/errors/skips**, core/probe lint and probe APK build successful. Earlier extended green: `/tmp/native-vault-focused.log`.
8. `make verify`: `/tmp/native-vault-make-verify.log`, success: **320 Python, 397 app JVM, 3 runtime-contract JVM, 7 core JVM**, Python static checks, app/contract/core lint. Existing Starlette/httpx deprecation warning remains. No original app connected tests ran.
9. `node --test android/app/src/test/js/device-sdk.test.cjs`; `bash scripts/tests/runtime-tools-test.sh`; `bash scripts/tests/apk-inventory-test.sh`; `python3 -m unittest discover -s scripts/tests`: `/tmp/native-vault-fixtures.log`, **16 JS**, both shell fixture suites, **48 Python fixture tests**, all passing. Fixture runtime gates inspect scripts/use synthetic inputs; no runtime asset rebuild.

Device identity: physical moto g32, serial `ZY22G56BVM`, Android 13/API 33, ARM64. Instrumented target `cz.trety.seed.credentialprobe`, test APK `cz.trety.seed.credentialprobe.test`, dependency only `:credential-core`. Manifest has allowBackup=false, no INTERNET, no services/runtime/assets, and only queries `cz.trety.seed` for installed UID comparison. Passing test asserts probe installed UID differs from original app UID; it does not inspect original files. Positive tests verify synthetic save/status/use/replace/delete, fresh ciphertext, instance persistence, plaintext absence, private no-backup placement/modes. Negative tests verify tag, truncation, version, actual provider AAD, cross-namespace replay, missing alias without regeneration, orphan/unknown artifacts, symlinks and pre-write preservation.

## Self-review / handoff

Reviewed fixed registry mapping, bounded decode before crypto, no alias creation on read, shared locking, explicit ownership/finally wiping, constant outward codes, symlink/artifact checks and narrow probe cleanup. `git diff --check` passed. No production key use or security-cutover claim. Independent specification and security/code-quality reviews subsequently approved `50ab8ed` for additive Batch 1, with no Critical/Important blockers. Parent independently ran `make verify` and explicitly reran the 7 core JVM tests using the task's `--rerun` option, plus probe lint/build; all succeeded. Direct current XML totals are 397 app, 3 contract and 7 core JVM tests, zero failures/errors/skips. Parent also checked the actual probe XML/log records 8 phone tests, zero failures/errors/skips. Logs: `/tmp/native-vault-parent-verify.log`, `/tmp/native-vault-parent-focused.log`. The phone disconnected after the earlier probe run, so a second parent device run was not performed or claimed.

Nonblocking integration gates are now recorded in the remaining plan: define bounded credential-use/header-copy policy before network streaming (the current trusted callback holds the store lock), and establish directory/parent metadata crash durability before deleting any legacy source. These do not create active protection for the current legacy key path; Settings, broker and production UID cutover remain pending.
