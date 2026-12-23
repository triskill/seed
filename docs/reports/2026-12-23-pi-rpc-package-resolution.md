# Managed Pi startup and reload — 2026-12-23

**Implemented and verified locally, not on a device. Hold upload.** Runtime
change `9e4ad71` follows the [Acode investigation](2026-12-23-acode-linux.md)
and [implementation plan](../plans/2026-12-23-pi-rpc-package-resolution.md).
The first [preflight](2026-12-23-play-preflight.md) removed the search-helper
downloader. This second change handles a different path in Pi 0.84.2.

## What changed

- `PiRunner` adds `SEED_MANAGED_PI_RPC=1` to a copy of each child's environment,
  including replacement processes. The patched CLI consumes the marker before
  tools run. Only marked RPC sessions opt into Pi's existing `skip` callback for
  missing configured packages, during both pre-trust and ordinary resolution.
- Missing npm/Git packages and incompatible npm versions are skipped without
  changing saved settings. Installed resources remain subject to Pi's trust rules.
  No extra diagnostics enter the RPC stream. See [manual recovery](../pi-config.md).
- The build checks the [original and resulting module hashes](../../scripts/pi-rpc-hashes.json)
  and runs the resolver tests with Docker networking disabled. Release checks
  verify both patched JS files, the unchanged package manager, and `pi_runner.py`
  in **both** the guest and the Android startup patch assets. The packaged runner
  SHA-256 is `b5aaf4dff6a3e8c8cacc464b1f16aab1f10a3e46b28514f82b79b8e53bb868ca`.

This prevents one implicit install path; it is not offline mode or a sandbox.
Explicit shell installs, terminal Pi, installed extensions, arbitrary commands and
networked inference are still possible. The model-only updater does not opt in.
No protected provider boundary or service-type change is included.

## Evidence

| Check | Result |
| --- | --- |
| Real Pi resolver, synthetic homes, mocked installers | Original modules: 3 managed cases failed, 3 controls passed. Patched: 6/6 passed in the isolated ARM64 build and again on host Node 22.19.0 using modules extracted from the new AAB. |
| Spawn/restart environment | 6 expected failures before the marker change. All 49 focused runner, configuration and catalog tests passed afterward. |
| Strict APK/AAB fixtures | All 28 missing, changed or duplicate payload cases passed the old checker incorrectly. Updated gate rejects them and the earlier real APK/AAB. Both new artifacts pass. |
| `make verify` | 329 Python tests, scoped Ruff/mypy, 447 app + 9 contract + 7 credential-core debug JVM tests and debug lint passed. Existing Starlette/httpx warning. |
| `make verify-play-tools`, shell and browser tests | 52 Python and 4 Node host fixtures; `runtime-tools-test.sh`, `apk-inventory-test.sh` and 16 device SDK tests passed. |
| Gradle release tests, lint and instrumentation compilation | 444 release app JVM tests passed. App lint: 0 errors, 43 debug / 44 release warnings. `:app:assembleDebugAndroidTest` compiled only. |

The resolver tests capture the real CLI-wired loader before provider initialization
and exercise it with synthetic trust decisions. They do not prove authenticated
inference, network silence of arbitrary extensions, or an end-to-end Android
session. The direct review checked the two generated module diffs, package
pins, startup runner copies and controls. Independent review was attempted but
returned no verdict due to a usage limit. No remote CI result is claimed.

## Isolated ARM64 build

`make runtime RUNTIME_ARCH=arm64` produced `20261223T131243Z-10f8bb48` in a
separate worktree. `make release-check`, `:app:assembleRelease` and
`make check-play-artifact PLAY_ARTIFACT=android/app/build/outputs/apk/release/app-release-unsigned.apk`
passed. See [measurements and hashes](../release/artifact-measurements.json) and
[package inventory](../release/dependency-inventory.md). Package metadata counts
and records did not change; the compressed guest bytes did.

| Output | Bytes | SHA-256 |
| --- | ---: | --- |
| Rootfs gzip | 136,758,733 | `6c13fda8b3efcd644b8321df0175e11292bb6c82f2e133658a2cc816d10c8fe0` |
| Unsigned AAB | 150,411,507 | `4290d5861825c59cfd8f4f1e9192e03fdfa83bae696f17df952f70c8c029621f` |
| Unsigned APK | 410,943,388 | `11c4818ffe822d1f1b89b9b7111d9d80fb3d65b28ef2e683f5d1d15ad044087d` |

Bundletool 1.18.3 validated the AAB and estimated **150,202,758 bytes** for one
synthetic ARM64/API 36/420 dpi English device. The unsigned base-master split
stored both runtime assets uncompressed. The guest TAR matched the decompressed
source (`3a47a350e6004b7661160ece56dce5b3de8adc08a4e4be7472a163fca69bd6e5`),
and metadata, runner patch and five notices matched source. Both artifacts' ARM64
Termux JNI bytes matched the new local build provenance. The guest scan found
158 aligned ARM64 ELFs plus two foreign clipboard modules; this is not functional
16 KB testing or Play Console acceptance.

## Remaining gates

An Android update can replace the runner without replacing a retained Pi CLI.
Verify actual guest ID and module hashes on fresh install, upgrade and preserving
Restore with disposable data. Never force a destructive refresh. The next local
work is [Phase 1a broker transport](../plans/2026-11-03-play-beta-prerelease.md#phase-1a--finish-provider-credential-isolation-without-limiting-agents).
[Release gates](../release/google-play-readiness.md) remain open. No signing,
upload, live credentials, paid inference, device operation or migration occurred.
