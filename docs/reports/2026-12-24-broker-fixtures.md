# Synthetic broker pair and pinned Pi exchange — 2026-12-24

**Status: host exchange passed; Android execution pending.** This is the local
[fixture plan](../plans/2026-12-23-isolated-broker-fixtures.md) following the
[inactive transport](2026-12-23-broker-transport.md). Neither the app nor its
companion gained a service, production grant or new credential path. Settings,
backend launch, Pi `auth.json` and the generated guest are unchanged. Same-UID
credential exposure still blocks Play submission.

## What ran

1. A Node 22.19.0 harness used the extracted package from the [measured ARM64
   AAB](2026-12-23-pi-rpc-package-resolution.md). It checked both Pi package
   versions (0.84.2) and the three [reviewed module hashes](../../scripts/pi-rpc-hashes.json).
   This is a compatibility check, not authentication of an arbitrary extraction.
   Use only trusted sources, disposable homes and the offline harness.
2. The real RPC CLI loaded only the explicit `seed-broker` extension, listed its
   synthetic text model and selected it. The catalog extension itself rejects
   inference. A separate scripted test extension, with built-ins disabled, ran a
   prompt, assembled a fragmented echo tool call, executed that tool and completed
   a second turn from its result. No shell tools or real provider were needed.
3. The pi-ai stream suite checked tool history, interleaved calls, usage, errors,
   cancellation, deadline, malformed and incomplete frames, unsupported reasoning
   and images. No reasoning support or arbitrary tool-schema parity is claimed.
4. A separate JVM test launched the adapter with the real pi-ai event stream.
   Its bounded request travelled over an anonymous host pipe to `ProviderBroker`,
   through native grant and schema checks and OkHttp to a synthetic loopback SSE
   peer. The child received NDJSON on a second pipe and checked the exact text
   and terminal events. The server chose the grant and test model. No real key
   or provider URL was passed to Pi. This test covers a text exchange, **not**
   the CLI tool turn over Android and not an implemented companion bridge.

Reproduce via [provider fixture instructions](../../runtime/provider-broker/README.md).
`make verify-pi-broker` requires a trusted absolute `SEED_PI_PACKAGE` and explicitly
opts into running the external package. Ordinary JVM tests exclude that class.
No external Pi package or guest assets are required by `make verify`.

## Disposable APKs

The API 30+ debug targets have no release variants. Locally built APK manifests
were inspected with `apkanalyzer`; no APK was installed or run on a device.

- `cz.trety.seed.fixture.server` owns a fixture-only signature permission, checks
  the expected package/UID/permission/signer on each IPC entry and alone requests
  Internet access. The service uses the same broker handler and private pipes as
  the inactive app composition, **not** the app's production caller or credentials.
  At this checkpoint the server resolved a fixed test alias to a bounded grant.
  [Native approval delivery](2026-12-25-inference-ownership.md) subsequently
  removed the alias. Only this fixture creates synthetic grants automatically.
- `cz.trety.seed.fixture.client` requests the fixture permission, not Internet.
  Private helper services run in `:owner` and an isolated `:untrusted` process.
  `cz.trety.seed.fixture.client.test` targets only that disposable client.
- The peer listens on numeric loopback, uses a fresh synthetic token, bounds
  headers, body and request time, and waits for socket closure in stall mode.
  The loopback client bypasses HTTP and SOCKS proxy selection. The network
  security XML restricts cleartext; it is not a general network sandbox.

## Regression evidence

Before implementation, client compilation lacked its owner/isolated services and
host compilation lacked the peer. Proxy selection still occurred at the socket
layer after disabling HTTP proxies alone. A slow header test timed out before an
absolute read deadline was added. Both host checks now pass. Lint initially saw
unrelated app sources through a broad source root. Narrowing it to the broker
package fixed that without adding permissions or suppressions.

Independent review prompted checks for upstream closure after owner death and
for a forwarded Binder used by an isolated caller. Both are compiled only. On the
host, regressions reproduced late callback exceptions, missing live tool partials,
overlong combined text, number rounding and tool JSON that expanded beyond the
replay limit. The adapter now rejects unsafe values before tool completion and
ignores emissions after cancellation. Explicit `-PpinnedBrokerExchange=false`
was also verified not to enable the external-package test.

## Local verification (`aad65ab`, `724a69b`)

- `make verify`: 329 Python tests (one warning), scoped Ruff/mypy, 453 debug app
  JVM tests, 10 contract, seven credential-core and two loopback tests. Release
  app JVM: 450. `make verify-pi-broker`: three Node suites and one opt-in JVM
  exchange. Across both variants, modules and the opt-in exchange: 923 JVM
  executions, zero failures, errors or skips. The normal Android target was
  rechecked separately after the opt-in change.
- App lint: zero errors, 43 debug / 44 release warnings. Contract debug/release
  and credential-core debug: no issues. Credential probe, fixture server and
  fixture client debug: zero errors with four, three and four warnings respectively.
  Both fixture debug APKs and client, credential-probe and app instrumentation
  APKs assembled. No connected tests, signed release build or upload.
- `make verify-play-tools`: 52 Python and four Node fixtures. Device SDK: 16
  Node tests. Runtime-tooling and APK-inventory shell checks passed. No remote
  CI result is implied.

## Device and integration gates

- With explicit approval on a disposable device/profile, install the fixture
  server first, then its matching client and client instrumentation only. Check
  distinct UIDs and signers before testing. Run `BrokerPairTest` for authenticated
  streaming and replay rejection, isolated caller denial, blocked input and
  timeout, explicit cancellation/reader loss and owner-process death. The death
  test ends **only** the private disposable `:owner` process. Check upstream
  closure and clean service teardown. Never run these as personal-app tests.
- Separately check wrong signatures, malformed and failed reply transfer, full
  output backpressure, descriptor counts under repeated failure, service death
  and reconnect. Do not equate an isolated UID with a different installed signer.
- Implement the companion-local byte bridge and protected launch/catalog path
  against synthetic data before considering cutover. Resolve session/grant
  reopening, model limits, client cancellation, API 26–29, supported tool schemas
  and failure recovery. No fallback to legacy credentials for protected requests.
- Keep [Phase 1a](../plans/2026-11-03-play-beta-prerelease.md#phase-1a--finish-provider-credential-isolation-without-limiting-agents)
  open through full companion execution, safe migration, independent boundary
  review and signed delivery/device checks. Nothing here changes Play eligibility.
