# Offline Pi broker fixture

From the checkout root, with Node 22.19.0 and the patched Pi **0.84.2** package extracted from the AAB (including its nested `node_modules`):

```sh
export SEED_PI_PACKAGE=/absolute/path/to/extracted/pi-coding-agent
node --test runtime/provider-broker/test/*.test.mjs
# With the Android build toolchain and ANDROID_HOME set, also run the Kotlin exchange:
make verify-pi-broker
```

No install or keys. The harness checks both package versions and the three reviewed managed-RPC module hashes, launches children with an allowlisted environment and disposable homes/workspaces, disables startup networking, blocks Node network entry points and limits time and captured output. This is a test guard, not an OS sandbox. Only use a trusted extraction.

- The real Pi RPC CLI loads `--no-extensions -e /absolute/path/to/src/extension.ts` with discovery disabled. A global extension tripwire must not load. The catalog, `set_model` and `get_state` use the distinct `seed-broker` provider. Its `offline` marker is not a URL; `fixture-only` satisfies Pi availability checks. The CLI extension rejects every inference.
- The separate test-only `synthetic.ts` runs a real CLI prompt with built-in tools disabled. The scripted exchange calls one harmless echo tool with fragmented JSON arguments and completes a second turn from its result.
- The stream-contract child injects a synthetic exchange into the same provider factory and consumes real pi-ai assistant event streams. `exchange(requestJson, emit, signal)` emits one complete newline-terminated Android event string at a time and returns (or resolves) at EOF. It must honor cancellation. Invalid frames abort the exchange; subsequent emissions are ignored. Tool arguments that would lose numeric precision or contain duplicate keys are rejected. No model, endpoint, auth or headers are sent in the request JSON. The fixture accepts text followed by contiguous, possibly interleaved tool indexes, with strict object arguments. Unsupported reasoning, images, schemas, content filtering and malformed or incomplete exchanges fail closed. Usage is reported without pricing.

- `make verify-pi-broker` runs those tests and an opt-in JVM round trip. `PinnedExchangeTest` runs `test/exchange.mjs` as a child: actual adapter request → anonymous host pipe → Kotlin grant/schema checks → loopback SSE → NDJSON host pipe → pinned pi-ai text result. The host chooses the synthetic grant/model. This is not a companion protocol.

Not packaged or enabled in Seed. No Android Binder execution, real inference, paid access or deployed protection is implied.
