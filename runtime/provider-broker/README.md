# Offline Pi broker fixture

From the checkout root, with Node 22.19.0 and the patched Pi **0.84.2** package extracted from the AAB (including its nested `node_modules`):

```sh
export SEED_PI_PACKAGE=/absolute/path/to/extracted/pi-coding-agent
node --test runtime/provider-broker/test/*.test.mjs
# With the project's .venv, Android build toolchain and ANDROID_HOME, also run Python and Kotlin:
make verify-pi-broker
```

No install or keys. The harness checks both package versions and the three reviewed managed-RPC module hashes, launches children with an allowlisted environment and disposable homes/workspaces, disables startup networking, blocks Node network entry points and limits time and captured output. This is a test guard, not an OS sandbox. Only use a trusted extraction.

- The real Pi RPC CLI loads `--no-extensions -e /absolute/path/to/src/extension.ts` with discovery disabled. A global extension tripwire must not load. The catalog, `set_model` and `get_state` use the distinct `seed-broker` provider. Its `offline` marker is not a URL; `fixture-only` satisfies Pi availability checks. The CLI extension rejects every inference.
- The separate test-only `synthetic.ts` runs a real CLI prompt with built-in tools disabled. The scripted exchange calls one harmless echo tool with fragmented JSON arguments and completes a second turn from its result.
- The stream-contract child injects a synthetic exchange into the same provider factory and consumes real pi-ai assistant event streams. `exchange(requestJson, emit, signal)` emits one complete newline-terminated Android event string at a time and returns (or resolves) at EOF. It must honor cancellation. Invalid frames abort the exchange; subsequent emissions are ignored. Tool arguments that would lose numeric precision or contain duplicate keys are rejected. No model, endpoint, auth or headers are sent in the request JSON. The fixture accepts text followed by contiguous, possibly interleaved tool indexes, with strict object arguments. Unsupported reasoning, images, schemas, content filtering and malformed or incomplete exchanges fail closed. Usage is reported without pricing.

- `make verify-pi-broker` runs those tests and two opt-in JVM exchanges. The first runs `test/exchange.mjs`: adapter → anonymous pipe → Kotlin grant/schema checks → loopback SSE → NDJSON → pinned pi-ai text result. The second runs `test/bridge-cli.mjs`: actual CLI → Unix socket → `BridgeEngine` → host pipes → same Kotlin broker and synthetic upstream. The Unix test obtains its synthetic approval through the actual Kotlin session registry and grant ledger, checks one charge, then closes the session and checks that the approval disappeared. Neither test uses Android Binder.

## Packaged subset and mapping

The guest ships the package manifest and only `src/{bridge.ts,client.mjs,provider.mjs,request.mjs}`. No rejecting fixture, tests or preload. The host `test/mapping.py` runs the disposable Android fixture's shell, Python and Node scripts with translated paths and two synthetic Unix listeners separated by an absent socket. This tests the scripts, not PRoot translation. `-PfixtureGuest=true` adds the separate instrumentation scenario to the disposable client build. See [measurements and remaining gates](../../docs/reports/2026-12-25-protected-guest-delivery.md).

## Explicit companion bridge

`src/bridge.ts` is separate from the rejecting fixture. It awaits one `SEED1 LIST` from `/run/seed-broker/bridge.sock` before registering `seed-broker`. Only the returned model IDs and limits are used. No default model, credential lookup by the transport, network fallback, retry or session renewal. `local-placeholder` only marks the provider available to Pi. The dormant Python profile uses dedicated Pi state, disables retries by RPC and checks the exact selected model, limits and thinking level before accepting sends. `test/roles.py` exercises these launches against a synthetic Unix peer with temporary guest paths, verifies control/middleman/worker tool sets without invoking a tool and rejects a changing catalog. These directories are not an isolation boundary against other processes of the same UID.

Each `CALL` uses a fresh Unix connection, kept open through response EOF; cancellation destroys it. The client admits two concurrent operations without queuing. Catalog reads are limited to 16 KiB and 10 seconds; inference to 256 KiB request JSON and 1 MiB response, 30 seconds idle and at most 180 seconds total. The existing stream decoder validates the native events and requires a final success.

For synthetic host integration run `node /absolute/path/to/test/bridge-cli.mjs /absolute/path/to/test.sock` with the pinned package above. Only the test preload maps the fixed guest path to the specified Unix socket. It runs the actual extension with tools disabled, selects `test-model` (32768/8), sends `hello` and requires exactly `hello` with `stop`. Exit status 0 indicates success. No TCP or DNS is enabled.

Not packaged or enabled in Seed. No Android Binder execution, real inference, paid access or deployed protection is implied.
