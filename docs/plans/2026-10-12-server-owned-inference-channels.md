# Server-owned inference channels implementation plan

> **REQUIRED SUB-SKILL:** Use the executing-plans skill to implement this plan task-by-task.

**Goal:** Correct the pre-freeze V1 transport after cross-UID caller-owned FIFO reopen failed with EACCES.

**Architecture:** The library allocates both pipes and keeps only server input-read/output-write ends in its bounded worker. Only opposite client ends are returned in a strict Parcelable; return marshalling closes local client copies. Production submit remains UNAVAILABLE with no descriptors. No caller-created descriptor enters normal inference.

**Tech Stack:** Kotlin Android library/AIDL, strict Binder dispatch, device instrumentation, JUnit.

### Task 1: Preserve red and specify validation
- Existing real-device red: `/tmp/provider-crossuid-transport-red.log` (all three transport tests IO_ERROR, diagnostic errno 13).
- Update `android/runtime-contract/src/test/java/cz/trety/seed/ipc/ContractTest.kt` first: namespace/revision model identifiers accepted, whitespace and >256 rejected; opaque IDs unchanged. Run `:runtime-contract:testDebugUnitTest` for red.

### Task 2: Implement owned channels and V1 response
- Replace raw incoming copy in `BoundedPipeTransport.kt` with bounded allocation/admission returning a handle and `InferenceChannel`; private worker ends are never exposed. Set NONBLOCK only on server ends. Preserve caps, two workers/no queue, poll deadline and cancellation.
- Add `InferenceChannel.kt` and AIDL declaration; strict bounded frame and status/presence metadata, cleanup on decode and marshal failure. Explicit return-value ownership transfer closes both client copies after writing both ends; failed replies cancel owned work.
- Change `IProviderInference.aidl`, `StrictTransactions.kt`, `Endpoints.kt`: submit takes request only; no channel allocated by production endpoint.
- Update `Protocol.kt`/`Messages.kt` model grammar.

### Task 3: Regression fixtures/tests
- Adapt debug authenticated fixed fixture to server allocation and returned channel. Adapt companion tests to exact byte echo, deliberate client O_NONBLOCK toggling after first byte, backpressure deadline, cancellation, and real returned-end EOF/POLLERR; retain different UID assertion.
- Adapt app transport tests for caps, reject/disconnect/admission and malformed response cleanup. Adapt outsider denial and old incoming-FD transaction rejection/Parcel-reference release tests.
- Run explicit `ProviderIpcTest` on Moto G32 first; investigate any failure without weakening invariants.

### Task 4: Full acceptance and scoped commit
- Install app, run explicit companion IPC/Task1 classes; reinstall companion then explicit app IPC/transport/Task1 classes; reinstall app then outsider classes. Separate Gradle invocations.
- Run `ANDROID_HOME=/home/borbot/android-sdk make verify`, companion/untrusted debug+release lint and release builds. Preserve logs under `/tmp/provider-owned-channel-*`.
- Update `docs/reports/provider-ipc-verification.md` with ownership, EACCES correction, precise device-only scope and parent's transient WebSocket mock-log failure/reruns.
- Review actual diff and stage only changed fix files plus this plan/report. Never stage parent's `docs/reports/pinned-pi-broker-source-feasibility.md`.
