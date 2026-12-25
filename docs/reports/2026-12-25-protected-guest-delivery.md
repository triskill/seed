# Protected guest delivery — 2026-12-25

**Status: packaged but inactive.** The new unsigned ARM64 artifacts contain the
reviewed extension. The host ran the extracted provider and the two-session test
scripts. The disposable Android PRoot scenario compiled but **has not run**.
The active app still uses legacy Pi settings and plaintext credentials. This is
not a production isolation claim or permission to upload, including Internal testing.

[Plan](../plans/2026-12-25-protected-guest-delivery.md) · [Earlier session ownership](2026-12-25-inference-ownership.md) · [Release gates](../release/google-play-readiness.md)

## Payload and provenance

Built `make runtime RUNTIME_ARCH=arm64` in a separate clean checkout at `b927f36`
with the four existing ARM64 PRoot/loader/dependency libraries. Assembly used
`:app:bundleRelease :app:assembleRelease`. No generated image or changed
`seed_version.json` was committed. Build ID `20261225T174154Z-60ffc531`.
The later checker hardening (`98873d8`) and debug/fixture changes did not change
these measured release files. Rebuild the final candidate.

| Local artifact | Bytes | SHA-256 |
| --- | ---: | --- |
| Guest `rootfs.tar.gz` | 136,782,729 | `564697a5be7d9872ee55c42b835537d9b935d398a5ad05f677e1a2e945231219` |
| Uncompressed guest TAR | 396,939,264 | `584af3f9d42771f87b9de39e23eb67492578f829a1fe31e5efe6b20f8ed905de` |
| Unsigned AAB | 150,444,284 | `82a192017d4c4544ef081babe6c4683cf70b53e3ae962db87fc8461963632ae5` |
| Unsigned APK | 411,012,904 | `057d190c22cf7cef0c66dab4f686ef6d3c29c7d5b98f8a52492f22dd05ca7c84` |

- Both passed `scripts/check-play-artifact.py --expected-abi arm64-v8a --verify-payload`.
  The [prior RPC APK and AAB](2026-12-23-pi-rpc-package-resolution.md) failed the
  new gate. Initial tests exposed 115 accepted mutations; independent review
  prompted 24 more for directory traversal and Python package initialization.
- The image contains only the manifest and four source files in
  `/opt/seed/provider-broker`. Verification compares reviewed bytes, including
  `protected_pi.py` and `seed_backend/__init__.py`, checks ancestors, rejects
  competing import paths and requires empty broker and home mount points.
  Neither the rejecting extension nor any fixture is a startup dependency.
  This is a local release check, not runtime attestation of mutable files.
- [Bundletool 1.18.3 measurements](../release/artifact-measurements.json):
  validation passed; synthetic ARM64 API 36/420 dpi/en download estimate
  **150,231,015 bytes**. The unsigned base-master split stores the TAR and
  160-byte build metadata uncompressed. The APK set was not signed or installed.
- [Inventory](../release/dependency-inventory.md) reproduced byte-for-byte:
  67 Alpine, 49 Python and 311 versioned npm records. FastAPI changed to 0.168.5.
  The guest ELF scan found 158 ARM64 binaries satisfying the local segment checks
  and two foreign clipboard modules (RISC-V and x86-64). Not 16 KB device acceptance.

## What the handoff does and does not prove

`CompanionSessionOwner.directory` now survives inference retirement. A fresh
`0700` directory beneath the companion's no-backup directory is pinned for the
runtime. Only its `0600` `bridge.sock` child changes. The owner checks path length,
directory identity and socket ownership, refuses conflicts and removes no unknown
entry. Uncertain retirement prevents replacement. Permanent failure drops the
directory pin without deleting uncertain paths. Slow operations may still pin the
generation. Call `stop()` after every start attempt, and `destroy()` only at final
runtime teardown. Tests cover three generations, stale entries, replacement by
symlink, and lost cleanup confirmation.

**A fixed socket is not a caller-generation boundary.** Revoking a grant and
closing its old connections does not stop another same-UID process from connecting
to the next socket. `previousWorkersStopped = true` is a precondition supplied by
the caller, not proof. Only this fixed synthetic test treats foreground script
completion as sufficient. Real replacement must verify prior inference-worker
exit and account for every same-UID caller under trusted consent and cumulative
budgets. If that cannot be established, leave inference unavailable. Directory
identity checks do not protect against a concurrent malicious same-UID rename.

The debug-only `ProtectedGuest` builds its own PRoot argv and environment without
`ProotCommand.base()` or inherited environment variables. It binds the designated
directory at `/run/seed-broker` and a fresh home at `/home/seed-protected`, never
the no-backup parent, a socket inode or legacy `pi-agent`. The existing extractor
may create an empty legacy directory in the temporary runtime; it is not bound.
The fixture uses the existing PID/UID/start-time receipt, bounded drains and
known-descendant cleanup. Confirmed cleanup permits removal of the disposable
runtime without following symlinks, including inaccessible synthetic mounts.
This does not prove full process-tree ownership for arbitrary guest commands.

## Host evidence and Android build

- Extracted the patched Pi package (13,178 regular files), backend, prompts and
  provider directly from `base/assets/linux/rootfs.tar`. Kept harness/preload
  files outside the extracted extension. The real CLI ran control, middleman and
  worker with synthetic messages and rejected catalog drift. All six real Pi
  package-resolution tests passed. No provider or paid inference was used.
- `make verify-pi-broker` passed seven Node tests, the Python role harness, the
  fixed mapping scripts and both pinned Kotlin exchanges. Also ran the mapping
  scripts with the AAB-extracted Python and provider modules: one host shell,
  two synthetic listeners, four LIST/CALL pairs and a gap in which both clients
  observed `ENOENT`. The host translated paths; it did not emulate Android PRoot.
- `make verify` passed 382 Python tests (one Starlette warning), scoped Ruff,
  five-file mypy and Android checks. `make verify-play-tools` passed 55 Python
  and four Node tests; 16 device SDK tests and both shell suites passed.
- Fresh XML: **970 JVM executions**, no failures, errors or skips. App debug/release
  456/453, companion bridge 28, debug companion 5, runtime contract 14, credential
  core 7, ordinary fixture server 5 and two separately recorded pinned exchanges.
  Independent static review covered the payload and directory lifecycle. A follow-up
  review of the fixed handoff and terminal cleanup reported no substantial findings.
- Android lint reported zero errors. Warnings: app debug/release 43/44, debug
  runtime companion and credential probe four each, fixture server/client 3/4.
  No findings for contract or bridge debug/release or credential-core debug.
- Built debug app and credential-probe instrumentation, the debug companion,
  and both disposable packages plus client instrumentation. To **compile only**
  in an isolated checkout with the measured ARM64 assets and native libraries:

```sh
cd android
./gradlew -PfixtureGuest=true :broker-fixture-server:assembleDebug \
  :broker-fixture-client:assembleDebug :broker-fixture-client:assembleDebugAndroidTest
```

The opt-in client contained the same measured TAR, build ID and four native
libraries. The test APK included `mapping.sh`, `mapping.py` and `mapping.mjs`.
Manifest inspection confirmed the server signature permission, Internet only on
the server, and `cz.trety.seed.fixture.client.test` targeting only
`cz.trety.seed.fixture.client`. Source-only CI compilation does not prove that
assets exist. No personal package was instrumented.

## Remaining gates

1. With **separate device authorization**, run only the disposable pair. Check
   `GuestMappingTest.oneGuestSeesBothSessionsAndTheGap`, peer credentials, old
   descriptors/grants, timeouts, worker exit, no leaked files or FDs and failure
   on unsupported devices. If address translation fails, revisit the transport;
   do not open a TCP fallback. API 26–29 support remains undecided.
2. Implement [process-scoped authenticated service binding](../plans/2026-12-25-verified-companion-binding.md) and actual worker
   retirement; cover signer/package changes, stale callbacks, disconnects,
   authority loss and explicit reauthorization. No automatic reconnect spending.
3. Keep production unavailable pending trusted consent and cumulative spending
   controls, all unrestricted execution in the companion UID, protected catalog
   and selection, safe credential migration, whole-runtime Stop/Start and
   [two-package delivery acceptance](../release/google-play-device-acceptance.md).
