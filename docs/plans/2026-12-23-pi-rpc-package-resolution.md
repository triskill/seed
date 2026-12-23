# Pi RPC package resolution implementation plan

> **REQUIRED SUB-SKILL:** Use the executing-plans skill to implement this plan task-by-task.

**Goal:** Start and reload Seed-managed Pi agents without automatically fetching missing packages named in saved Pi settings.

**Architecture:** Use Pi 0.84.2's existing `resolve(onMissing)` callback for managed RPC only. Keep installed resources, project trust, explicit shell installs, catalog refresh and inference intact. Pin the guest patch at build time and verify it in the final payload.

**Tech Stack:** Python/pytest, Node 22 ESM, Alpine, Docker buildx, Gradle and the Python APK/AAB checker.

---

**Status: implemented locally; device acceptance open.** See the [verification report](../reports/2026-12-23-pi-rpc-package-resolution.md).
This [Phase 1](2026-11-03-play-beta-prerelease.md) change follows the [resolver experiment](../reports/2026-12-23-acode-linux.md).
The `fd`/`rg` fix in `a3e9a74` is separate. This removes an implicit action,
not the ability to install packages. It is not a security or Play policy boundary.

Use a clean worktree for generated assets. Use synthetic settings in temporary
homes, no real `auth.json`, no provider requests and no package downloads in tests.
Never alter the original checkout's `seed_version.json` or runtime. Do not upgrade
Pi, set `PI_OFFLINE` globally, rewrite saved settings, or weaken project trust.

### 1. Reproduce the behavior against the actual pinned Pi distribution

- [x] Create `scripts/tests/pi-rpc-packages.test.mjs` using Node's test runner.
  Point `PI_TEST_DIST` at a disposable copy of Pi's `dist/` with its dependencies
  from the preflight guest. Never import a developer's personal Pi configuration.
- [x] Mock `installParsedSource`, temporary Git refresh, legacy npm search and
  provider setup; disable network access in the build test. Record only operation kind and scope.
  Exercise ordinary reload and the pre-trust extension pass. Use the real resolver,
  not a stub that assumes what `resolve()` does.
- [x] Run `node --test scripts/tests/pi-rpc-packages.test.mjs` with `PI_TEST_DIST`
  set. Expect **red** for managed missing packages (the original resolver attempts
  npm and Git installs), not missing imports. Keep these cases through the fix:

| Fixture | Expected managed behavior |
| --- | --- |
| Empty user/project settings | No install, normal startup |
| Missing npm, wrong npm version, missing Git | Skip unavailable resource, no installer or refresh, keep settings unchanged |
| Installed matching npm/Git and local resources | Still discovered where Pi permits; no new install |
| Untrusted project vs trusted project | No elevation; trusted settings use the same no-install callback |
| Restart, settings reapply or Restore retaining settings but losing packages | Repeated reload remains local; existing roles still start |
| Explicit terminal install, unmanaged Pi, `pi update --models` | No managed override; verify with fakes, not real requests |

### 2. Scope the change to Seed-managed startup and reload

- [x] In `backend/tests/test_pi_runner.py` and `backend/tests/test_model_catalog.py`,
  capture child environments. Assert a dedicated `SEED_MANAGED_PI_RPC=1` marker on
  middleman, worker and control RPC launches including replacement, but not on
  the parent or model-only update. Flask and the terminal do not use this runner.
  Confirm red with
  `.venv/bin/python -m pytest -q backend/tests/test_pi_runner.py backend/tests/test_model_catalog.py`.
- [x] In `backend/seed_backend/pi_runner.py` pass a **copy** of the RPC launch
  environment to `Popen`. Do not add the marker to the shared `pi_env_for_role`
  because `model_catalog.py` uses it too. Preserve existing inheritance semantics.
- [x] Add `scripts/patch-pi-rpc.mjs` to apply checked, single-purpose edits in
  `scripts/build-runtime.sh` immediately after pinned Pi installation. Verify the
  original files below before writing; reject unexpected match counts, remove
  stale maps and assert reviewed output hashes. Do not edit installed host Pi.

| Pi path relative to `dist/` | Preflight SHA-256 |
| --- | --- |
| `main.js` | `5b340ce4b2030da40421d8a7940337f0568a927b0c2c981156733b4e067b9486` |
| `core/resource-loader.js` | `dfd66250341b8cfb1a9c90ffcd73434806fb14476c824d34d94b4bed40a90ee1` |
| `core/package-manager.js` (inspect, leave unchanged) | `643d15e9dc277bea7a0daeadde94207b25143cf23556b2e30af4dbc3fcfb7974` |

- [x] Consume and delete the marker before starting child tools. In `main.js`
  select the callback only when marked **and** `appMode === 'rpc'`. Pass it via
  `resourceLoaderOptions` to `DefaultResourceLoader` and use it in **both**
  `this.packageManager.resolve(...)` calls in `core/resource-loader.js`.
  The existing missing-source protocol accepts `async () => 'skip'`. Leave
  ordinary CLI behavior and explicit `resolveExtensionSources` unchanged. Seed
  currently passes no remote CLI extension arguments; add a regression for that
  assumption in `backend/tests/test_pi_config.py`.
- [x] Document skipped packages and explicit recovery in `docs/pi-config.md`.
  Don't echo sources, URLs, credentials or arbitrary text to the RPC stream:
  `PiRunner` merges stderr into stdout. Treat any future required broker adapter
  as a bundled dependency: if it is absent, fail protected startup closed.
- [x] Run the Node suite against the patched copy and the focused Python tests
  including `backend/tests/test_pi_config.py`. Expect green with zero managed
  installer calls. Verify unmanaged controls still reach the fake installers.
  Commit the behavior, patch and tests together.

### 3. Prove packaging and upgrade behavior

- [x] In `scripts/tests/test_play_payload.py` add red APK and AAB fixtures for
  missing, stale, altered and duplicate patched modules, and a passing fixture.
  Pin the reviewed outputs in `scripts/check-play-artifact.py`'s `verify_guest`
  alongside the existing helper checks. Reject upstream drift, not just missing
  filenames. Test the patcher offline with small synthetic inputs in `make
  verify-play-tools`; run the real-module tests in the isolated runtime build
  with dependencies present. Do not silently skip the real-module gate.
- [x] Run `make verify verify-play-tools` and `bash scripts/tests/runtime-tools-test.sh`.
  After approval for isolated regeneration, run `make runtime RUNTIME_ARCH=arm64`,
  `make release-check`, `(cd android && ./gradlew :app:assembleRelease)` and
  `make check-play-artifact PLAY_ARTIFACT=android/app/build/outputs/apk/release/app-release-unsigned.apk`.
  Require both new artifacts to pass and the old unpatched payload to fail.
- [x] Record build ID, input/output hashes, test counts and limitations in a new
  `docs/reports/` entry. Refresh inventories, privacy drafts, readiness, the
  [phase plan](2026-11-03-play-beta-prerelease.md) and [TODO](../../TODO.md).
  Commit the release checks and evidence; exclude generated assets and metadata.
- [ ] Separately authorize [device acceptance](../release/google-play-device-acceptance.md).
  Check which guest is active on upgrade **before** claiming the fix is deployed.
  Verify fresh install, retained user settings and preserving Restore separately.
  No upload, automatic destructive re-extraction or live credential use.
