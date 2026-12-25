# Protected guest delivery implementation plan

> **REQUIRED SUB-SKILL:** Use the executing-plans skill to implement this plan task-by-task.

**Goal:** Deliver the dormant provider extension as reviewed guest files and prove private socket path mapping without putting any unrestricted execution or real credentials in the trusted process.

**Architecture:** Keep new guest content inert until a companion-specific launcher explicitly chooses the protected profile. Bind a private directory for one runtime lifetime rather than binding a socket inode or restarting all of Linux on every grant change. A session must still stop cleanly before another can listen. Host validation, Android compilation and separately authorized execution are different gates.

**Tech Stack:** Alpine 3.22.5, PRoot, Pi 0.84.2, Node 22, Python 3, Android Kotlin and Gradle.

---

**Status:** [Verification and measurements](../reports/2026-12-25-protected-guest-delivery.md).
Steps 1–2 and 3.1/3.3 completed for the host and compilation scope. Step 3.2
requires separate Android authorization. A fixed socket cannot identify a previous
same-UID caller reconnecting. Never accept guest handoff markers for real grants;
require verified process ownership, earlier worker exit and native spending policy.

## Starting evidence and constraints

- [Session ownership](../reports/2026-12-25-inference-ownership.md) is synthetic only. Each bridge currently creates and deletes a distinct directory. A process started with a bind of the first directory cannot be assumed to see a later one.
- `android/app/src/main/java/cz/trety/seed/runtime/ProotCommand.kt` always creates and binds `pi-agent`; `ProotEnvironment.kt` selects `/home/seed/.pi/agent`. **Do not** append a protected flag to that command or reuse those settings. Keep the existing app and terminal paths working as before until cutover.
- A host-only staged copy of `package.json` and `src/{bridge.ts,client.mjs,provider.mjs,request.mjs}` passed the protected role harness (test preload and role script copied separately). No other extension source was present. This does not prove a built TAR, Android filesystem translation or guest Node startup.

### 1. Pin a minimal package

1. In `scripts/tests/test_play_payload.py`, exercise missing, stale, duplicate, non-regular and unexpected files for each reviewed module under `opt/seed/provider-broker/` and the protected Python profile under `home/seed/backend/seed_backend/`. Cover links replacing ancestor directories. Run `make verify-play-tools` and confirm failures before changing the checker.
2. In `scripts/build-runtime.sh`, explicitly stage the four source modules and package manifest only. No `test/`, rejecting extension, host `node_modules`, auth, workspaces or environment-based activation. Provide a guest `/run/seed-broker` mount point. Do not copy the host fixture or preload into the shipped image.
3. In `scripts/check-play-artifact.py`, verify exact bytes and path shapes in the actual guest with the existing streamed, bounded checks. Keep the managed RPC pins, runner checks and TAR completion gate. Rerun release-tool tests, including wrong-version and previous-payload rejection.
4. Generate assets only in a separate clean build worktree. Verify unsigned APK and AAB with `--verify-payload` and run the pinned harness against the extracted modules, not just checkout sources. Record fresh measurements. Do not overwrite or commit existing runtime metadata.

### 2. Separate runtime lifetime from inference lifetime

1. In `android/companion-bridge`, test directory ownership and two session generations before changing the listener. Prefer one fresh private directory per Linux runtime and a fixed `bridge.sock` child per currently approved generation. Remove only owned entries; reject conflicts, links, overlong paths and uncertain cleanup. Do not follow a guest-selected path or assume a writable directory is a security boundary.
2. Retire the old session and await old descriptors, IPC and listener termination before publishing another socket. Confirm callers cannot spend against the old grant. Socket absence must fail closed, not redirect to TCP, a default provider or credentials. Do not extend an existing grant to preserve runtime availability.
3. Test the separate companion-only command/environment with a synthetic rootfs. Bind only the designated private directory at `/run/seed-broker`, never its parent, and provision protected state outside the legacy Pi directory. Preserve native ABI and owned-process cleanup policy. Do not wire into the current trusted app.

### 3. Prove mapping and handoff

1. Use a disposable debug-only target for any PRoot process proof. Compile only until separately authorized. No personal package instrumentation, local credentials, upstream access or agent-provided commands.
2. With authorization, verify actual filesystem Unix LIST/CALL from guest Python and Node, peer UID, mapping across replacement without stopping the guest, failed stale calls and cleanup. Keep unsupported devices blocked. If PRoot cannot translate the address, revisit the transport rather than falling back to an unauthenticated port.
3. Repeat `make verify`, `make verify-pi-broker`, release JVM/lint and artifact checks. Update TODO, release evidence, inventory and the device matrix, distinguishing executed checks from compiled scenarios. Protected activation still requires verified delivery and consent, whole-process ownership and migration.
