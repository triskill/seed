# Native inference approvals and companion session ownership — 2026-12-25

**Scope:** [Phase 1a](../plans/2026-11-03-play-beta-prerelease.md#phase-1a--finish-provider-credential-isolation-without-limiting-agents),
[inference ownership plan](../plans/2026-12-25-inference-ownership.md), following the
[private socket bridge](2026-12-24-companion-bridge.md). Local host execution and
Android compilation only. **No production grant or isolation is active.** The app
still runs the guest under its own UID with access to plaintext Pi credentials.

## Who owns approval

- The trusted process holds the session registry and spending ledger. An open
  session by itself confers no inference budget. An optional native handler can
  attach one previously issued OpenRouter model grant to that exact verified UID
  and session. The default handler does nothing. Only the disposable server
  auto-approves, for `test-model`, 32,768 context, eight output tokens per call,
  12 requests, 96 reserved output tokens, two simultaneous calls and at most
  60 seconds. No production service uses this policy.
- `IProviderInference.readApproval` appends transaction 4 without moving IDs
  0–3. It rechecks caller identity and accepts only version and session ID.
  Unknown, inactive, wrong-owner or expired requests yield no approval. The
  bounded reply contains a session-bound opaque grant ID, model and limits,
  and an absolute elapsed-time deadline. No caller budget, provider URL, key,
  headers, settings mutation, approval issuance or renewal API. The sensitive
  identifiers stay off the guest socket. Any code in the companion UID must
  nevertheless be treated as capable of spending its authorized budget.
- The grant shortens but cannot extend the original session. Attachment failure
  revokes the grant. Unused revoked entries free their slot; charged grants retain
  accounting and replay protection until normal expiry. Close, expiry, process
  death and shutdown remove authority. Registry operations do not hold the
  registry monitor while calling Binder. A link completing after retirement
  unlinks without publishing the session. Batch retirement revokes all removed
  grants before attempting the first unlink.

## Companion owner

[`CompanionSessionOwner`](../../android/companion-bridge/src/main/java/cz/trety/seed/bridge/CompanionSessionOwner.kt)
expects a verified service binding and one long-lived owner per companion process.
It checks the observed UID, session ID, model metadata, grant lifetime and startup
clock before publishing a socket. The caller must use a background thread and
call `stop` even after failed startup. A second start is refused while the old
generation is owned. Listener loss, service death or expiry triggers retirement,
not auto-reconnect. Startup and stop waits are bounded to 30 seconds or less;
synchronous Binder transactions themselves remain uninterruptible.

A successful stop requires local socket and worker cleanup plus remote retirement
or known service death. Lost replies, a stalled transaction or uncertain filesystem
cleanup can prevent replacement. This is intentional: never start a parallel pool
or silently fall back to the trusted UID. A stopped inference bridge does **not**
prove that Linux descendants or upstream network workers have exited.

## Review and regressions

Independent static reviews identified late startup publication, ambiguous bind
cleanup, Binder calls under a registry lock, failed grants filling the ledger,
a potentially vacuous isolated-UID assertion, and delayed batch revocation.
Failing JVM cases reproduced the timing, cleanup, locking, capacity and batch
issues before fixes. In the two-session regression, both active leases now become
invalid while the first unlink remains blocked. The isolated fixture checks the
exact reply size before reading the result; that assertion still needs Android.
Reviewers rechecked the fixes.

The host Unix exchange now goes through the real registry and ledger: no initial
approval, then native attachment, one request charged to the synthetic ledger and no
approval after close. Pi reads only public catalog metadata. The disposable
client uses actual lookup instead of the former `fixture` grant alias. Its tests
cover repeat lookup, unknown versions and trailing fields, a forwarded Binder
plus a real session ID in an isolated UID, owner death, old-grant denial and two
explicit start/stop cycles with different socket paths. These are **compiled
scenarios**, not device results.

## Local verification

Implementation: `a21fc49` (contract and grants), `5b16b43` (companion owner),
`5f75ce9` (disposable fixtures and pinned exchange). Test-only fixes: `e234129`
and `0b83e5b`.

- Final `make verify` passed: 382 Python tests with one Starlette deprecation
  warning, scoped Ruff, five-file mypy and Android debug checks. Release JVM
  and lint checks ran separately. Fresh XML: 958 JVM executions, no skips,
  failures or errors (456 debug app, 453 release app, 21 bridge, 14 contract,
  seven credential-core, five ordinary fixture server and two opt-in exchanges).
- `make verify-pi-broker` passed seven Node tests, the three-role Python harness
  with catalog drift rejection and both JVM exchanges. Node 22.19.0 used a fresh
  extraction of Pi 0.84.2 from the earlier unsigned AAB, SHA-256
  `4290d5861825c59cfd8f4f1e9192e03fdfa83bae696f17df952f70c8c029621f`.
  The AAB predates this work. No release payload was regenerated.
- Lint: zero errors. App debug/release 43/44 warnings, credential probe four,
  fixture server/client 3/4. No issues in contract debug/release, credential-core
  debug or bridge debug. Both disposable APKs, debug companion and app, credential
  probe and disposable client instrumentation assembled without installing them.
  `apkanalyzer` confirmed the fixture signature permission, Internet only on
  the server of the pair and instrumentation targeting the disposable client.
- `make verify-play-tools` passed 52 Python and four Node fixtures. Device SDK:
  16 Node tests passed. Both runtime-tool and APK-inventory shell suites passed.
  No remote CI, physical device, real credential, paid inference, release signing
  or upload was involved.

## Test reliability

The first full runs exposed two independent test races. Starlette's WebSocket
context could cancel the queued prompt before the fake middleman received it.
A 30 ms delay reproduced the cancellation. Both routing tests now wait for the
middleman log inside the context, and all four chat tests passed under the same
delay. Separately, `FakeProcess.destroyForcibly` signalled its latch before
publishing exit state, failing `assertFalse(process.isAlive)`. It now signals
after the state change; all 15 runner tests passed in each variant. Neither fix
changes production chat or runtime shutdown behavior.

## Remaining gates

1. [Package and integrity-check the fixed extension](../plans/2026-12-25-protected-guest-delivery.md) in an isolated guest build.
   Verify the private directory bind through PRoot. A replacement gets a new
   host path: prove how a live guest sees a new session without stale authority,
   unsafe path reuse or a forced stop of continuous hosting.
2. Provide an authenticated, process-scoped service binding and actual trusted
   consent and cumulative spending policy. Never copy the synthetic open hook
   into production. Define supported provider/model scope and API 26–29 behavior.
3. With separate authorization, test the disposable pair on Android: signer and
   permission negatives, malformed parcels, lost replies, backpressure, descriptor
   counts, broker death and replacement. No personal-package instrumentation.
4. Move all execution to the companion UID, coordinate runtime Stop/Restore and
   process-tree exit, migrate credentials safely and verify two-package delivery.
   [Play readiness](../release/google-play-readiness.md) is still on hold.
