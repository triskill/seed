# Companion-local bridge and protected catalog implementation plan

> **REQUIRED SUB-SKILL:** Use the executing-plans skill to implement this plan task-by-task.

**Goal:** Connect the pinned Pi provider to a bounded, credential-free companion transport that can forward to the existing native Binder interface without activating it in Seed.

**Architecture:** Prefer a private filesystem Unix socket to a TCP listener (ports offer no app identity) or inherited FDs (Pi is spawned under Python/PRoot). The companion verifies peer UID and owns an immutable, session-scoped set of approved public models and opaque grant mappings. The trusted broker still authorizes each request. No session creation, grant issuance, endpoint discovery or credential API for Pi. Use disposable fixtures, not the personal packages.

**Tech Stack:** Android Kotlin library, LocalSocket, AIDL and server-owned pipes, host JDK Unix sockets, Python 3 and patched Pi 0.84.2 on Node 22.

---

## Wire contract

- One connection per operation. Guest socket `/run/seed-broker/bridge.sock`; bind its parent from a private companion directory in a future launcher. Only tests inject another absolute path. No abstract socket, TCP fallback, bearer, headers, user URL, request ID, session ID or grant ID on this local wire.
- ASCII `SEED1 LIST\n` returns `SEED1 MODELS\n` then 1–32 lines `<id> <contextWindow> <maxTokens>\n` and EOF (≤16 KiB). Unique model IDs up to 256 ASCII characters matching `[A-Za-z0-9][A-Za-z0-9._-]*(/[A-Za-z0-9][A-Za-z0-9._-]*)*(:[A-Za-z0-9][A-Za-z0-9._-]*)?`. Context 1–8388608, output 1–32768, output ≤ context. Canonical decimal integers only. Pi provider is `seed-broker`, model name equals ID, text only and thinking off.
- ASCII `SEED1 CALL <id> <bytes>\n` followed by exactly 1–262144 bytes of UTF-8 request JSON. Maximum header 300 bytes including LF. Keep the write side open; closure, extra bytes or timeout cancel. The response is the existing native NDJSON, ≤1048576 bytes through EOF. Missing success, invalid catalog, bad framing or disconnection fails closed, no retry. Use at most two workers, no queue, bounded read/progress and total waits. An expired session must be replaced by its owner, never implicitly renewed.

## Status — 2026-12-24

All four local tasks completed; see [verification and remaining gates](../reports/2026-12-24-companion-bridge.md). Two independent IPC slots bound the wait for synchronous Binder submissions to at most two seconds without pretending to interrupt remote work. Terminal records are held until native EOF and pipe closure. Explicit replacement must wait for actual shutdown. The Android path is compiled only. Neither Pi launch nor broker activation has changed in the app.

## Work

1. In `runtime/provider-broker/` test a Unix-only client and catalog-backed explicit extension with the pinned CLI. Exercise non-ASCII split frames, errors, aborts, bad catalogs and unknown model IDs. Preserve the existing synthetic tests. Keep all real providers unavailable to the harness.
2. In `backend/seed_backend/` add an additive protected Pi launch profile using only the fixed packaged path, broker model and dedicated directories. Project only validated public catalog fields. Test no raw credential inheritance, no catalog-update subprocess, no legacy fallback and unchanged unrestricted worker tools. Do not select this profile in the current app.
3. In `android/companion-bridge/` test framing, model/grant binding, liveness, deadlines, cancellation and cleanup with fake IO. Implement the native client of `IProviderInference` and private same-UID socket listener. Compile a disposable pair test; no install or device commands. Do not expose the library from the trusted app.
4. Exercise pinned CLI and native kernel over real host Unix sockets with synthetic grants and loopback upstream. Run `make verify-pi-broker`, `make verify`, fixture assemblies, release JVM/lint and update TODO, plan and evidence. Device/PRoot path mapping, real grant provisioning and cutover stay gated.
