# Pinned Pi broker adapter: source feasibility

Status: research only. This does **not** complete Task 5 or establish successful streaming/provider integration.

The actual ignored `android/app/src/main/assets/linux/rootfs.tar.gz` was inspected, not the host Pi installation. Its `@earendil-works/pi-coding-agent/package.json` and nested `@earendil-works/pi-ai/package.json` identify **0.84.2**. Selected package files were extracted for inspection under `/tmp/seed-pinned-pi-qfv7gp8e/`; that temporary path is not a committed dependency.

## Verified package API evidence

Paths below are relative to the bundled `@earendil-works/pi-coding-agent` package:

- `dist/core/extensions/types.d.ts:1014–1049`: `registerProvider(provider: Provider)` and `registerProvider(name: string, config: ProviderConfig)`; `ProviderConfig.streamSimple(model, context, options?)` returns `AssistantMessageEventStream`.
- `dist/core/provider-composer.js:309–311`: dispatches directly to a custom stream handler.
- `docs/custom-provider.md` and nested `pi-ai/dist/types.d.ts`: text, thinking, tool-call, usage/cost and terminal/error events; options include cancellation signals. Adapter implementation must preserve the supported event semantics, not just forward text.
- `dist/core/resource-loader.js:315–318`: `--no-extensions` retains explicitly supplied CLI extension paths while excluding discovered paths. A control invocation can therefore use `--no-extensions -e /fixed/packaged/broker.ts`; this needs execution testing with the exact pinned version. Keep project discovery/trust disabled for control rather than generally enabling worker extensions.
- `dist/modes/rpc/rpc-mode.js:344–382`: model/catalog/selection/state operations remain native Pi RPC operations.

## Recommended future spike

Register a distinct broker-backed provider with public model metadata, a custom stream handler, and only a harmless authentication placeholder if required for Pi's model availability checks. The upstream key must never enter Pi. The trusted Android broker independently authorizes the upstream provider/model and owns destinations/headers; extension code and a placeholder convey no credential administration authority.

Control and ordinary workers may load the packaged adapter explicitly; all Pi code still belongs in the runtime UID. A packaged path is not permission to run extensions in the credential UID. Existing `backend/seed_backend/model_catalog.py` credential-environment restoration must be replaced, not carried into protected operation.

Pinned provider metadata includes all 18 current backend allowlisted providers. `opencode-go.json` contains 19 models: Anthropic-style requests use `https://opencode.ai/zen/go`, and completions/responses use `/zen/go/v1`, not Zen's `/zen/v1`. Different model APIs cannot be collapsed into an untested single wire protocol. Registry metadata is evidence for adapter design, not authority for a worker to choose arbitrary destinations.

## Still required

Execute fake-broker tests against bundled Pi for streaming, tool calls, thinking where supported, usage, cancellation/deadlines, errors and catalog/selection/control startup. Validate the non-secret placeholder cannot be used upstream and that no credential fallback remains. Confirm Android transport integration on the approved phone. No keyed network calls, runtime modifications, or production migration were performed during this research.
