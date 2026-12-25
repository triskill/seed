# Seed — TODO

A self-improving Android app: the APK is an immutable shell with four screens
(App, Chat, Shell, Settings); an embedded Linux runtime (PRoot + Alpine) hosts
a Python orchestrator that drives two `pi` agent instances (a "middle-man" for
intent and a "worker" for building). The current webapp is still a minimal
Flask mutation seed; SQLite-backed features are planned but not implemented.
FastAPI runs on 7777 and the generated Flask app runs separately on 7778 in
both host and Android runtimes; Flask's development reloader makes worker edits live. The Shell tab now contains a Termux terminal view
backed by a second PRoot process and a no-fork Python command bridge. Embedded
process bring-up and a provider-backed habit-tracker build have manual,
user-reported acceptance on native ARM64. Automated/device coverage and the
release blockers below remain.

**Original design:** [`docs/plans/2026-06-30-seed-app-design.md`](docs/plans/2026-06-30-seed-app-design.md) (vision, architecture, and risks; some runtime details are superseded here).
**Original phased plan:** [`docs/plans/2026-06-30-seed-v0.1-bootstrap.md`](docs/plans/2026-06-30-seed-v0.1-bootstrap.md) (historical task-by-task specification; current status lives in this TODO).
**Pi config:** [shared Pi settings and login](docs/pi-config.md). Provider credentials are currently in plain `auth.json`, accessible to same-UID code. Use disposable test data only.

---

## Google Play beta preparation — 2026-12-26

`play-beta-prerelease` · **Hold upload, including Internal testing.** Internal is
still the first intended track. Use the [phase plan](docs/plans/2026-11-03-play-beta-prerelease.md)
for dependencies, [readiness](docs/release/google-play-readiness.md) for gates and
[owner checklist](docs/release/google-play-human-tasks.md) for decisions.

### Verified locally

- [x] API 36, ARM64 unsigned APK/AAB, aligned Termux JNI, pinned `fd`/`rg` and
  local-only Pi search helpers. Strict payload checks and bundletool validation;
  [preflight evidence](docs/reports/2026-12-23-play-preflight.md) applies to the
  rebuilt image, **not** older generated assets.
- [x] `GPL-3.0-only` confirmed. Five packaged notices, Settings data-use and key
  warnings, Chat first-send agreement, capability disclosures and draft graphics.
- [x] Broker/vault foundations and [factory shutdown prerequisite](docs/reports/2026-11-05-factory-shutdown-prerequisite.md).
  Neither the credential boundary nor whole-runtime Stop is active.
- [x] [Acode comparison](docs/reports/2026-12-23-acode-linux.md): store bootstrap
  is bundled; setup still installs packages. Not a policy ruling for Seed.

### Next engineering work

- [x] [Managed Pi startup and reload](docs/reports/2026-12-23-pi-rpc-package-resolution.md):
  fresh ARM64 guest skips missing configured packages without limiting explicit
  installs. Retained older Pi installations are not patched by the runner alone.
- [x] Phase 1a: [inactive broker transport](docs/reports/2026-12-23-broker-transport.md),
  separate inference limits, host admission/cancellation tests and probe compilation.
- [x] [Disposable Android pair and Pi fixture](docs/reports/2026-12-24-broker-fixtures.md):
  compiled both debug apps and instrumentation; ran pinned Pi catalog, a synthetic
  tool turn and the adapter ↔ Kotlin text exchange on the host. Not device proof.
- [x] [Dormant companion bridge and protected launch](docs/reports/2026-12-24-companion-bridge.md):
  real Pi CLI → host Unix socket → Kotlin broker → synthetic loopback; separate
  protected role checks. Compiled the Android socket/Binder test, did not run it.
- [x] [Inference session ownership](docs/reports/2026-12-25-inference-ownership.md):
  native approval lookup and revocation, explicit stop-before-replacement and
  synthetic registry → grant → Pi host exchange. Android checks compiled only.
- [x] [Dormant guest package and mapping probe](docs/reports/2026-12-25-protected-guest-delivery.md):
  verified the actual unsigned ARM64 payload and exercised extracted code with
  host sockets. Compiled a disposable PRoot handoff test. No Android execution.
- [x] [Verified disposable service binding](docs/reports/2026-12-26-verified-companion-binding.md):
  fixed component and signer checks, process-wide registration, explicit session
  publication and fail-closed retirement. Host tests and Android compilation only.
- [ ] **Next — Phase 1a:** [own inference workers and prove their retirement](docs/plans/2026-12-26-inference-worker-retirement.md)
  before socket reuse. A Boolean or guest marker is not production proof. Keep
  Linux hosting independent of inference. No trusted-UID fallback.
- [ ] Implement production binding, trusted consent and cross-session spending
  limits. Account for all callers in the companion UID, not only known Pi workers.
- [ ] With separate approval, prove the private directory bind through PRoot,
  stale-call rejection and two sessions without restarting the guest. Keep the
  provider dormant until this and the production process boundary are verified.
- [ ] With separate approval, run disposable cross-UID tests: identity, owner
  death, blocked pipes, reply failure and network cancellation. No personal-app
  instrumentation. Finish execution UID separation, durable migration and
  verified two-package delivery before cutover.
- [ ] Phase 2: coordinate notification/binder/timeout Stop with Restore, PTY and
  backend ownership; prove exit and explicit Start. Preserve continuous hosting
  when the UI backgrounds. `dataSync` is time-limited, `specialUse` unapproved.
- [ ] Phases 3–5: AI safeguards and working in-app reporting, verified privacy
  flows and public policy, complete third-party notices and corresponding source.

### Owner and acceptance gates

- [ ] Seek Play guidance on manual vs AI native installs, startup reinstalls,
  backend changes and continuous hosting. Keep unrestricted agents; if incompatible,
  revisit distribution with the owner rather than silently changing the product.
- [ ] Approve provider scope, reporting operations, privacy/contact details and
  account setup. Authorize signing, testing and upload separately.
- [ ] Phases 6–7: remeasure the final candidate and complete [signed ARM64 acceptance](docs/release/google-play-device-acceptance.md)
  on Android 15/16 with 4 KB and 16 KB pages, including the active Pi version and
  patch hashes after upgrade and preserving Restore with synthetic settings.

## Android namespace identity

- [x] User-approved namespace and application ID: `cz.trety.seed`; source trees
  now live under `java/cz/trety/seed` in main/debug/test/androidTest.
- [x] Build-only verification: 368 debug + 368 release JVM tests, both lint
  lanes (no errors), debug/release APKs and debug AndroidTest APK assembled.
- [ ] No device acceptance for the new identity; no installation performed.

**Data safety:** this is a new app, not an upgrade of `com.seed.app`. Preserve
that old installation and all its data. No cross-package migration exists for
WebView state, generated apps, settings, credentials, or Keystore keys. Runtime
Restore is unchanged and does not migrate the old package automatically.
Historical plans and device acceptance records retain their original identity;
source-path links below reflect the current tree.
[Verification and scope](docs/reports/android-namespace-identity.md).

## Status at a glance

_The original phase records below are historical. The Play section above tracks
current release work. Earlier encrypted Android settings and environment-injection
notes are superseded by [shared Pi configuration](docs/pi-config.md); earlier
phone results are not release acceptance for `cz.trety.seed`._

| Phase | What | Status |
|---|---|---|
| 0 | Project skeleton + local backend + web app | ✅ done (8/8) |
| 1 | Shell endpoint | ✅ backend endpoint done (5/5); the Android Shell tab now uses a separate interactive terminal instead |
| 2 | pi runner (pipe wrapper, ANSI strip, tool filter) | ✅ done (6/6); Android-compatible `subprocess.Popen` launcher accepted on x86_64 emulator 2026-08-14 |
| 3 | Middle-man + worker orchestration | ✅ provider-backed native ARM64 build manually accepted with OpenRouter; automated and x86_64 acceptance remain separate |
| 4 | System prompts + first real agent loop | ✅ host demo done (4/4); habit-tracker build manually accepted inside the native ARM64 APK |
| 5 | Android shell (4 screens, nav, WebView) | ✅ original UI phase done (9/9); Shell was subsequently replaced by the terminal implementation |
| 6 | Android ↔ backend wiring | ✅ original wiring done (5/5); `/shell/exec` is no longer the active Android Shell UI path |
| 7 | Native PRoot packaging + rootfs extraction | ✅ direct-native ARM64 phone and x86_64 emulator lanes; QEMU remains removed |
| 8 | Foreground service | ✅ done (4/4); now also owns the lazy terminal session manager |
| 9 | First-run runtime startup gate | ✅ done (4/4); phone build/install/launch targets are available |
| 10 | Embedded agent loop + end-to-end polish | ⬜ partial; Settings persists a selection and replaces only the two Pi agents, while FastAPI, Flask, and PRoot stay running. Manual ARM64 build, cancellation/continued work and temporary internet-loss recovery accepted; remaining: automated coverage, x86_64 acceptance, durable history, release QA, provider-specific OAuth acceptance |

### Native ARM64 manual acceptance — user-reported

On the connected Moto G32, the user reports rebuilding/deploying the runtime
and selecting OpenRouter's free-model router (displayed as "free models
router"; exact model ID and installed Pi version were not independently
captured). Results reported in this acceptance session:

- Settings catalog update/save appeared successful; no error reported.
- Chat built a working habit tracker and transitioned from running to done.
- Adding habits and marking them done worked; data survived refresh and
  closing/reopening Seed.
- Terminal was reported working; focused automated terminal coverage remains.
- Stop ended an active look-and-feel task. A follow-up to continue was accepted,
  completed, and successfully upgraded the app.
- Internet was disabled after task start for about 20 seconds. After restoring
  it, the middle-man automatically started the task again and it completed;
  the user found recovery satisfactory. This demonstrates provider-network
  interruption recovery, not a loopback Chat WebSocket disconnect/replay test.
- An extra prompt to add an index link was acceptable to the user; **no
  index-link follow-up is requested**.

These are manual user observations, not automated instrumentation results,
verified exactly-once execution, openai-codex acceptance, or x86_64 acceptance.

### Agent recovery and responsive sensors

- **Role recovery implemented:** three bounded replacements per role, stop/reap
  before replacement, RPC readiness, preserved tool policy/model/session config,
  no failed-task replay, cancellation/shutdown coordination. 307 backend tests,
  326 JVM tests, lint and APK builds pass. Installed backend patch hashes match
  source; isolated Moto G32 fake-role tool-violation/EOF recovery passes. Settings,
  auth and app-file hashes unchanged. No runtime corruption found in inspected
  files; unrestricted shared-UID execution is now an explicitly accepted risk
  (see the decision below), not a pending isolation task.
- **Sensor streaming implemented:** generic subscribe/stop/closed, 30Hz default /
  60Hz cap / four subscriptions, persistent listeners and end-to-end ACK/latest
  backpressure, lifecycle/document/revocation cleanup and Sensors consent.
  Final 333 JVM / 16 SDK / 308 backend tests, lint and APK builds pass; **44/44
  Moto G32 instrumentation tests pass**, including earlier consent/location/rotation
  regressions. Real SDK accelerometer stream delivered 38 samples in 1500ms at
  requested 30Hz. Settings/auth/generated-app hashes unchanged; installed prompts
  match source and backend healthy. Real camera/live GPS/manual acceptance and
  manual GPS precision acceptance remain pending; Settings Restore is implemented
  and isolated device acceptance is recorded below. Worker isolation is declined
  by explicit decision; see below.

**Accepted execution policy:** keep agents unrestricted for flexibility; accept
that model mistakes/generated Python can damage the same-UID environment. Worker
sandboxing is not planned; **isolating provider credentials in a separate trusted
UID is required**. Prefer native Settings-based known-good runtime
restoration, preserving user data by default; native Restore is now wired with
confirmed stop and transactional replacement, verified on isolated device data. It cannot
undo leaked credentials or recover lost data without backups. Existing
Restart is not full restoration. See
[`docs/decisions/agent-freedom-and-runtime-recovery.md`](docs/decisions/agent-freedom-and-runtime-recovery.md).

See `docs/plans/2026-10-04-agent-recovery-and-sensor-streaming.md` and its report.

**Settings Restore implemented; isolated device acceptance passed:** native Settings and
startup failure expose confirmation/progress/error/retry without backend HTTP.
The foreground service freezes launches/writers, confirms supervisor/factory and
owned terminal exit, then stages packaged assets and transactionally replaces
rootfs. It preserves the complete generated app and regular backend config,
leaves outside-rootfs storage untouched, rolls back before commit, republishes
trusted metadata on committed recovery and removes temporary old trees. Failed
stop remains frozen and retryable; it never authorizes rootfs replacement.
Legacy guest Pi data currently fails closed rather than being silently deleted.
367 debug + 367 release JVM tests, both lint variants and APK builds pass.
Moto G32 full suite **52/52 passed** (304.596s), including real packaged isolated
Restore, native confirmation/progress/retry and paused PTY tracer/guest cleanup
with fresh terminal recreation. Installed with -r; settings/auth (2 files) and app
(30 files) hashes match, backend healthy. The real user workspace was not restored
or deliberately corrupted; browser data was not cleared or inspected. See
[`docs/reports/settings-runtime-restore-final-review.md`](docs/reports/settings-runtime-restore-final-review.md) and
[`docs/plans/2026-10-07-settings-runtime-restore.md`](docs/plans/2026-10-07-settings-runtime-restore.md).
No permanent backup is requested: arbitrary runtime files outside the approved
preservation boundary are discarded and must be explicitly warned about in the UI.
Future optional paid server backups/sharing are only ideas, not commitments or the
current restore mechanism: [`docs/future-product-ideas.md`](docs/future-product-ideas.md).

### Urgent device fixes (user-reported)

Update: the previously unrun instrumentation regressions below now pass in the
44-method streaming suite. Historical implementation counts/blockers are retained;
manual process-restart consent, real Android location dialogs/GPS and rotation in
the user's generated page remain separate acceptance work.

1. **Remembered consent implemented:** buttons **Allow once / Allow / Deny**.
   Allow persists exact-origin Camera/Sensors grants across sub-app pages;
   Settings > Device access revokes them. Native permissions remain independent.
   307 JVM tests, lint and APK builds passed; prompt tests 12/12. New native/UI
   regressions compile but are unrun because ADB reports unauthorized. Review
   found no blocking/important issue. User manual acceptance now confirms
   remembered-consent persistence and Settings revocation; this is separate
   from the historical automated counts above.
2. **Live rotation implemented:** MainActivity handles orientation/screenSize/
   screenLayout without recreation, retaining the SAME WebView, DOM/JS heap,
   unsaved form/scroll and active sensor host while UI resizes. Existing saved
   route/history restoration remains for genuine recreation/process death;
   background sensors still stop. 334 JVM tests pass; lint (0 errors, 36 warnings)
   and debug/app-test APK builds pass. **46/46 Moto G32 tests pass**, including
   live identity/state/resize and sensor continuity/background cleanup across
   actual requestedOrientation changes. Installed with -r; backend healthy.
   User manual rotation acceptance in the generated page is now recorded. Four existing
   explicit recreation/disposal tests retained. No heap persistence across death.
3. **Foreground GPS/location implemented:** `location.current` with Android
   coarse/fine permission, remembered Location grant/revocation, bounded one-shot
   provider read and visible-Activity gating. Coarse requests never expose fine
   coordinates; stale fixes (>10s) rejected, listeners cleaned on every exit.
   Both agent prompts/API docs updated. Final 323 JVM / 12 SDK / 298 backend
   tests, lint and APK builds pass; 35 instrumentation methods compile but are
   unrun. Actual Android permission/GPS/rotation/remembered-consent acceptance
   was historically blocked on USB authorization. User manual location access-control
   acceptance is now recorded; actual coordinate precision remains pending.
   No background tracking or data clear.

See `docs/plans/2026-10-02-device-priority-fixes.md` and its verification report.
No generated-app/provider/browser data is cleared to implement these fixes.

### Android device capabilities — initial slice

First slice implemented: generated apps use
`seed.android.call({method, params})` for `capabilities.list`, `camera.capture`,
`sensor.list`, and one-shot `sensor.read`. Generic JS transport, strict native
schemas/registry, exact origin+port/top-frame checks, consent dialogs, bounded
waits and cancellation cleanup; no arbitrary Android reflection. Camera returns
bounded JPEG previews through the system camera UI. SensorManager covers sensor
types generically, including one-shot trigger types; no per-sensor JS wrappers.

Both agent system prompts document the contract. APK-bundled role instructions
are deployed before backend startup without replacing the rootfs or generated
app; installed prompt hashes match source. See
`docs/android-device-capabilities.md` and the implementation plan/report.

Verification: **303 JVM tests**, **12 browser SDK tests**, **296 backend tests**,
lint and both APK builds passed. On Moto G32, **5 classes / 21 connected methods
passed** (131.238 seconds), including exact-origin/frame denial, bridge replies/
cancellation, fake-camera late-result/bitmap cleanup, and a real accelerometer
host reading after consent. Settings and generated-app file checksums match;
runtime readiness restored after the update. Browser-history restoration bug
found in review was fixed with a red/green SDK regression.

**Camera acceptance:** user manually accepted real capture/return. Cancel flow
is not yet accepted; fake camera tests do not prove that system-camera path.
Full-resolution/video remain follow-ups; sensor streams are implemented above. GPS/location is now
implemented in the urgent fixes above, pending device acceptance; Stop/wipe UI
remains deferred. Never expose unrestricted Android operations or backend
control-plane secrets. The user's generated app was not modified for this work.

### Latest native ARM64 ownership/restart acceptance

On Moto G32 (Android13/API33), both APKs installed with `adb install -r`:

- **293 JVM tests**, debug lint and APK builds passed.
- Isolated app-domain identity/handler/signal smoke: **1/1 passed**.
- Full connected suite: **3 classes / 11 methods, all passed** (130.224 seconds).
- Paused backend PRoot → error → Restart → healthy passed twice, in roughly
  **13.2 / 16.7 seconds**. All six/eight captured old generation processes
  disappeared, including an active terminal in the second attempt. Returning to
  Shell created a fresh session and printed the expected command marker.
- Settings and generated-app file checksums matched; no force-stop or data-clear
  workaround was needed. App tab restored and temporary ADB forward removed.

The user subsequently confirmed browser-local habit data is still present.
See `docs/reports/native-arm64-runtime-restart-acceptance.md`; x86_64 and broader
startup/crash races remain separate acceptance work. Non-atomic PID checks are not a same-UID sandbox.

### Native ARM64 instrumentation — earlier acceptance

On Moto G32 (`ZY22G56BVM`), `:app:assembleDebugAndroidTest` built successfully.
The test APK was installed with `adb install -r`; instrumentation explicitly
selected `StartRuntimeScreenTest` and
`NativeProotSmokeTest#runsGuestPythonPiAndFlaskReloadFromAndroidAppDomain`.

- **5 startup-screen Compose tests passed.**
- **Runtime smoke passed after correcting a stale test API.** The original
  test waited for an RPC response in `read_lines()`, but PiRunner deliberately
  routes responses only to `rpc_request()`. A correlated `get_state` probe
  succeeded; the corrected device test passed Python/environment, real Pi RPC
  and Flask source-edit/reload checks without contacting a provider.
- **Unlocked combined rerun: OK (6 tests), 85.227 seconds.** All five Compose
  tests and the corrected runtime smoke passed together. An intermediate run
  had five `No compose hierarchies found` failures while the phone was dozing
  with a secure keyguard showing; those did not recur after unlocking.
- The stale persisted-selection test is now
  `persistedPreferencesStayOutOfPiEnvironment`: it uses the production settings
  repository with a temporary injected DataStore, cancels the store and removes
  its files in `finally`, and checks that Android does not save the fake key or
  inject selection/credential overrides into Pi. Real settings are never saved
  by the test. Before/after production settings-file checksums matched.
- **Full connected suite: OK (7 tests), 117.023 seconds**, on the unlocked
  native ARM64 Moto G32. Both debug APKs built and installed with `adb install -r`;
  Android JVM tests and debug lint passed in the same verification session.

Latest local runner output: `/tmp/seed-device-acceptance-full.log` (not a
tracked report). Installed package metadata confirms Pi **0.84.2**. This accepts
these seven instrumentation methods, not every deferred UI/terminal/security
scenario or x86_64. **Next backlog task: runtime recovery/hardening.**

**Historical embedded runtime acceptance:**

* On `seed_dev` x86_64 (2026-08-12/14), the APK installs and launches without
  a host backend. `BootController` extracts the Alpine rootfs and version data;
  PackageManager supplies Android-native PRoot and its libraries; uvicorn serves
  loopback port 7777; `/health`, `/api/ping`, the placeholder WebView, Chat WS,
  and the original HTTP-backed Shell flow worked.
* Both real `pi --mode rpc` processes remained live in that x86_64 PRoot. A
  middle-man prompt produced the expected missing-provider-key error through
  Chat. A successful provider-backed turn was not run.
* On an ARM64 Moto G32 (2026-09-09), the new compatibility path was accepted far
  enough to run ARM64 PRoot → `qemu-x86_64` → an x86_64 Alpine backend, report
  `uname -m` as x86_64, and reach health. V8 requires `NODE_OPTIONS=--jitless`
  in this mode and pi is substantially slower. Native ARM64 remains the
  supported default.
* The current Shell implementation is no longer the accepted HTTP form/log UI:
  it is a Termux `TerminalView` backed by a service-owned, lazy secondary PRoot
  session and a Python no-fork command REPL. The implementation builds, but no
  dedicated terminal tests are recorded. Basic native ARM64 terminal behavior
  now has user-reported manual acceptance above.

**Latest recorded local verification:** the Pi catalog update plan records
`make verify` passing with **297 Python tests**, scoped Ruff/mypy, Android JVM
tests and lint; runtime-tool shell tests and `bash -n scripts/build-runtime.sh`
also passed. That verification run did not rebuild/install the Pi **0.84.2**
runtime image/APK. The user subsequently reports rebuilding and deploying to
the phone; installed Pi version has not been independently verified.
Authenticated openai-codex catalog/device acceptance remains pending. See
[`docs/plans/2026-09-30-pi-model-catalog-update.md`](docs/plans/2026-09-30-pi-model-catalog-update.md).

**Historical verification on 2026-09-11:** the combined Python suite passes **134/134**
(**132 backend + 2 webapp**) on rerun, the runtime tooling shell suite passes
**31/31**, and Android JVM tests pass **190/190**. The first combined Python run
had two transient failures (process-group cleanup and Flask readiness); both
passed individually and the full rerun passed, so suite flakiness still needs
investigation. `lintDebug` and `assembleDebug` pass (0 lint errors, 27 warnings).
The instrumentation source still contains **2 classes / 6 test methods** and
now compiles/packages after `NativeProotSmokeTest` switched from the removed
`ProotEnvironment.create` API to `createBackend`. On the attached ARM64 Moto G32
with the x86_64-QEMU asset set, the PRoot smoke extracts its rootfs and passes
guest Python, but its real Pi RPC step does not emit the expected JSONL response
before the 20-second smoke timeout. The subsequent Compose methods can then
report `No compose hierarchies found` in that instrumentation session, so the
connected suite has no current acceptance result. The former
`make run-phone-x86-test` QEMU lane is historical and has been removed; launch
was not acceptance of the Pi/agent path. A clean QEMU-mode
build produces a **410,292,039-byte** debug APK (410.3 MB decimal / 391.3 MiB).
An incremental build first left a stale ~793 MB APK until `gradlew clean`;
investigate that packaging/bloat behavior.

> The phase tables below are an implementation history. Their per-task APK
> sizes, test counts, URLs, and "new/modified" annotations describe the state at
> that milestone; use **Status at a glance**, Phase 10, and **Known v0.1
> limitations** for the current state.

---

## ✅ Phase 0 — Project skeleton + local backend + web app

| # | Task | Files | Notes |
|---|---|---|---|
| 0.1 | Init repo structure | `backend/`, `webapp/` | Both packages use hatchling; minimal `pyproject.toml`. |
| 0.2 | FastAPI service with `/health` | `backend/seed_backend/service.py` | Skeleton FastAPI app. |
| 0.3 | Config loading from `config.json` | `backend/seed_backend/config.py` | Small `Config` dataclass; load/save JSON; default persisted/dev schema `{backend: 7777, flask: 7778}`. The current prototype runs FastAPI on 7777 and Flask separately on 7778; startup does not consume this saved config. |
| 0.4 | Web app `/api/ping` endpoint | `webapp/seed_app/app.py` | Flask app with `/` (placeholder card) and `/api/ping` (readiness signal). |
| 0.5 | Wire Flask into backend | `backend/seed_backend/flask_manager.py` | `FlaskManager` spawns Flask via `asyncio.create_subprocess_exec`, polls `/api/ping` for readiness, terminates cleanly. FastAPI lifespan owns it. `/health` reports `{"status":"ok","flask":"up|down"}`. |
| 0.6 | Dev startup script | `backend/scripts/dev.sh` | One command brings up the host stack. It now exports an absolute `SEED_APP_PATH`, runs uvicorn from `backend/`, and `FlaskManager` resolves the same webapp independently of the caller's CWD. |
| 0.7 | README with quickstart | `README.md` | Project intro + quick start. |
| 0.8 | Phase 0 demo | (verification) | Manual: curl `/health`, `/`, `/api/ping` against running stack — all green. |

---

## ✅ Phase 1 — Shell endpoint (pipe-backed subprocess)

Endpoint: **`POST /shell/exec`** — accepts `{"command": "..."}`, returns
`{"stdout", "stderr", "exit_code", "truncated"}`. The library-level
`ExecResult` also tracks `captured_ansi`, but the HTTP response does not expose
that field.

| # | Task | Files | Notes |
|---|---|---|---|
| 1.1 | Basic `/shell/exec` (subprocess) | `backend/seed_backend/shell.py`, `service.py` | Initial `asyncio.create_subprocess_exec` version (later rewritten by 1.2). Pydantic request/response models in `service.py`. Server-side 60s timeout (`SHELL_EXEC_DEFAULT_TIMEOUT_SECONDS`). `min_length=1` on the command field. |
| 1.2 | Process execution | `backend/seed_backend/shell.py` | Originally PTY + `fork`; the current implementation uses `subprocess.Popen(["sh", "-c", cmd])`, merged stdout/stderr pipes, and a new process session. This loses automatic TTY colour but works inside Android proot, where `fork(2)` returns ENOSYS. `capture_ansi` remains on the library result for compatibility. |
| 1.3 | Output truncation | `backend/seed_backend/shell.py` | `MAX_LINES = 5000`, `MAX_BYTES = 1 MiB`. The pipe is drained after either cap is exceeded so the child cannot block. `truncated: bool` is exposed by `ExecResult` and `ShellExecResponse`. |
| 1.4 | Cancellation | `backend/seed_backend/shell.py` | `ExecCancelled` and `exec_command(..., cancel: asyncio.Event)` provide library-level cancellation. The watcher sends SIGTERM to the subprocess process group and escalates to SIGKILL after a 1s grace period. The HTTP endpoint and Android client do not yet expose real cancellation. |
| 1.5 | Working directory persistence | `backend/seed_backend/shell.py` | `ShellSession` class with `cwd: Path` attribute. Heuristic `^\s*cd\s+(\S+)(?:\s+(.*))?$` resolves, validates, and updates `cwd`; the rest of the command runs in the new cwd. Lifespan creates a single `app.state.shell_session`; the route uses it. Module-level `exec_command` kept as a stateless shortcut. |

**Module shape after Phase 1:**
- `shell.py` — `ExecResult`, `ExecCancelled`, `MAX_LINES`, `MAX_BYTES`, `_exec_command_impl`, `exec_command`, `ShellSession`.
- `service.py` — `app`, lifespan, `/health`, `POST /shell/exec` (with `ShellExecRequest`/`ShellExecResponse`).

---

## ✅ Phase 2 — pi runner (pipe wrapper, ANSI strip, tool filter)

| # | Task | Files | Notes |
|---|---|---|---|
| 2.1 | Fake pi for testing | `backend/tests/fixtures/fake_pi.py` | Python script that reads stdin, writes 3 JSONL progress events + "done", exits 0. |
| 2.2 | Pipe spawn + read loop | `backend/seed_backend/pi_runner.py` | `PiRunner.__init__(cmd, role, ...)`, `start()`, `send()`, `read_lines()` async generator. Phase 10 replaced `pty.openpty()` + Python `os.fork()` with the Android-compatible `subprocess.Popen`/pipe pattern already proven by Shell. `pi --mode rpc` does not require a TTY. The runner keeps merged output, serialized full writes, incremental UTF-8 decoding, bounded line backpressure, new-session process-group TERM/KILL, Popen-owned reaping, and cleanup across restart/failure. Accepted with two live real pi processes on the x86_64 emulator 2026-08-14. |
| 2.3 | Output ANSI strip | `backend/seed_backend/pi_runner.py`, `backend/tests/test_ansi_strip.py` | `PiRunner(strip_ansi=True)` (default on). Two module-level regexes — CSI (`ESC [`) and OSC (`ESC ]`) — applied on every line in the read loop. |
| 2.4 | Tool-call filter capability | `backend/seed_backend/pi_runner.py`, `backend/tests/test_tool_filter.py` | `PiRunner(read_only_tools={read,grep,find,ls})` can block disallowed `tool_execution_start` events, abort the child, and raise `ToolCallBlocked`. Pipe EOF, including an unterminated final JSON event, passes through the same filter. A Phase 10 follow-up now enables both pi's `--tools read,grep,find,ls` allowlist and the matching `PiRunner.read_only_tools` filter for the middle-man; the worker remains unrestricted. |
| 2.5 | System prompt preload | `backend/seed_backend/pi_runner.py`, `backend/tests/test_system_prompt.py` | `PiRunner(system_prompt=...)` writes the prompt + blank line to stdin. The stdout drainer starts first so large startup output and large preloads cannot deadlock; every auto-restarted generation is preloaded before accepting sends. |
| 2.6 | Auto-restart on crash | `backend/seed_backend/pi_runner.py`, `backend/tests/test_auto_restart.py` | `PiRunner(auto_restart=False, max_restarts=5)` can restart from the reader's EOF path up to the configured limit. The default is off, and current production wiring also leaves it off; crash supervision remains Phase 10 work. |

**Module shape after Phase 2:**
- `pi_runner.py` — `PiRunner`, `PiRunnerNotRunning`, `ToolCallBlocked`, `_strip_ansi`, `_check_tool_call`, `_ANSI_CSI_RE`, `_ANSI_OSC_RE`.
- `tests/fixtures/fake_pi*.py` — 4 siblings: basic progress emitter, ANSI-coloured progress emitter, tool-event emitter, crash-on-exit emitter.

**Current process-model notes** (the older PTY/`fork`/identity-pipe design is
superseded): `subprocess.Popen` owns spawn and reaping; stdin/stdout are pipes,
stderr is merged into stdout, an incremental UTF-8 decoder preserves split
characters, writes are serialized, and `start_new_session=True` provides the
process group used for TERM/KILL cleanup. Each runner still owns its executor
and bounded line queue.

## ✅ Phase 3 — Middle-man + worker orchestration (7/7)

| # | Task | Files | Notes |
|---|---|---|---|
| 3.1 | Service spawns both pi instances on startup | `backend/seed_backend/orchestrator.py`, `backend/seed_backend/service.py`, `backend/tests/test_service_lifecycle.py` | `Orchestrator` lives in its own module (not `service.py`) to avoid the `service.py <-> chat.py` import cycle that would otherwise need a `TYPE_CHECKING` workaround. The class is a thin container for the middle-man + worker `PiRunner`s: `start()` launches both, `stop()` reaps both, plus a per-subscriber pub-sub queue (`subscribe` / `unsubscribe` / `_broadcast`) for the chat route. Lifespan brings the orchestrator up on app start, down on shutdown, and is tolerant of `pi` not being installed (the synchronous spawn failure is logged and `/health` still works). |
| 3.2 | WebSocket `/chat` endpoint | `backend/seed_backend/chat.py`, `backend/seed_backend/service.py`, `backend/tests/fixtures/fake_pi_log.py`, `backend/tests/test_chat_ws.py` | `@app.websocket("/chat")` route delegates to `chat.handle_chat`. The handler accepts the upgrade, loops on `receive_text` for `{"type": "user_message", "text": ...}` frames, and forwards each to `orchestrator.send_to_middleman`. Non-JSON / unknown-type frames are logged + dropped (forward-compat for new message kinds in later phases). A `fake_pi_log.py` fixture writes the received prompt to a log file so the test can verify the round-trip without reaching into the runner's internal queue from a different event loop. |
| 3.3 | Stream middle-man output to chat WS | `backend/seed_backend/orchestrator.py`, `backend/seed_backend/chat.py`, `backend/tests/test_middleman_stream.py` | `Orchestrator.start()` spawns a background read loop that consumes `middleman.read_lines()` and broadcasts each line as `{"type": "middleman_line", "line": <raw>}` to every subscriber queue. `chat.handle_chat` subscribes a private queue on accept, spawns a forwarder task that pumps `queue -> ws.send_text(json)`, and unsubscribes in a `finally` block on disconnect. Per-subscriber queue is capped at 256 — slow clients drop events rather than backpressure the reader. |
| 3.4 | Dispatch JSON detection | `backend/seed_backend/middleman.py`, `backend/seed_backend/orchestrator.py`, `backend/tests/fixtures/fake_pi_dispatch.py`, `backend/tests/test_dispatch.py`, `backend/tests/test_middleman_dispatch.py`, `backend/tests/test_malformed_dispatch_recovery.py` | New module `middleman.py` owns the regex `r'```json\n(.*?)\n```'` (per the plan spec) and the parse step. The middle-man read loop keeps a rolling scan buffer (capped at 64 KiB as a safety net) and forwards a match to the worker as a pi RPC prompt containing the serialized dispatch. The dispatch block is *also* broadcast as `middleman_line` events so the chat UI can render it as a card. Worker send failures are logged + swallowed; malformed dispatch JSON is also logged and discarded so neither failure can kill the chat stream. |
| 3.5 | Worker stream → chat stream | `backend/seed_backend/orchestrator.py`, `backend/tests/fixtures/fake_pi_worker_response.py`, `backend/tests/test_worker_stream.py` | Replaces the no-op worker read loop stub with the real broadcast-each-line loop, tagged `{"type": "worker_line", "line": ...}` so the chat UI can render the two agents' output distinctly (thought vs build progress). |
| 3.6 | Complete signal | `backend/seed_backend/events.py`, `backend/seed_backend/orchestrator.py`, `backend/tests/fixtures/fake_pi_worker_response.py`, `backend/tests/test_complete_signal.py` | New `events.py` module centralises the `<task:done/>` marker string and the WS `type` values (single source of truth for the orchestrator + chat layer + future prompt templates). Worker read loop watches for the marker; on detection, broadcasts `{"type": "complete", "summary": "Task complete"}` to all subscribers. The marker line itself is *not* broadcast as a worker_line (it's a control signal, not user-facing content). The `summary` is a v0.1 placeholder string; Phase 4 will enrich it (the worker prompt will tell the agent to append a human-readable summary after the marker). |
| 3.7 | Phase 3 demo | `backend/scripts/demo_phase3.py`, `backend/pyproject.toml` | `scripts/demo_phase3.py` is a self-contained manual demo: monkey-patches `pi_cmd_for_role` to use the fake fixtures, starts uvicorn on a free port in a daemon thread, opens a real WebSocket connection with `websocket-client`, sends one `user_message`, and prints every event the chat stream emits. Also added `uvicorn[standard]>=0.27` to the backend deps — the production server needs a real ASGI WS library to handle the `/chat` upgrade (the starlette TestClient uses its own transport, so tests don't need it). |

**Module shape after Phase 3:**
- `orchestrator.py` — `Orchestrator`, `pi_cmd_for_role`, pub-sub + per-role read loops. Middle-man loop scans for dispatch JSON and broadcasts `middleman_line` events. Worker loop broadcasts `worker_line` events and detects the `<task:done/>` marker for `complete`.
- `chat.py` — `handle_chat`, `_forward_events`. WS handler + forwarder task.
- `service.py` — lifespan creates the orchestrator + `/chat` route delegates to `handle_chat`.
- `events.py` — `TASK_DONE_MARKER` (`<task:done/>`) + WS `type` constants. New in 3.6.
- `middleman.py` — `DISPATCH_RE` + `extract_dispatch`. New in 3.4.
- `tests/_ws_helpers.py` — `Receiver`, `collect_all`, `drain`, `filter_by_type`. New in 3.6; replaces ad-hoc helpers previously inlined in the WS tests. `Receiver` runs `ws.receive_text()` in a daemon thread with a per-call timeout via a queue, so a missing stream fails fast (`TimeoutError`) instead of hanging the test process.
- `tests/fixtures/fake_pi_dispatch.py` — middle-man that emits a fenced JSON dispatch block. New in 3.4.
- `tests/fixtures/fake_pi_worker_response.py` — worker that emits 3 progress events + `<task:done/>`. New in 3.5, extended in 3.6.
- `tests/test_service_lifecycle.py` — 4 tests (lifespan wiring, roles, shutdown, missing-pi tolerance).
- `tests/test_chat_ws.py` — 3 tests (forward to middleman, not to worker, accepts connection).
- `tests/test_middleman_stream.py` — 3 tests (3-event burst, prompt echo, subscriber cleanup).
- `tests/test_dispatch.py` — 1 end-to-end test (dispatch → worker stdin). New in 3.4.
- `tests/test_middleman_dispatch.py` — 6 unit tests for `extract_dispatch` (no block, single-line, multi-line, multiple blocks, invalid JSON). New in 3.4.
- `tests/test_malformed_dispatch_recovery.py` — regression coverage proving malformed dispatch JSON does not stop later streaming or valid dispatch forwarding.
- `tests/test_worker_stream.py` — 2 tests (3 worker_line frames; worker + middleman distinguishable on the same WS). New in 3.5.
- `tests/test_complete_signal.py` — 2 tests (complete; multi-client fan-out). New in 3.6.

## ✅ Phase 4 — System prompts + first real agent loop (4/4)

| # | Task | Files | Notes |
|---|---|---|---|
| 4.1 | `middleman.md` system prompt | `backend/prompts/middleman.md` (new), `backend/seed_backend/orchestrator.py` (wired via `--append-system-prompt`) | Defines the middle-man's role: read-only access to `/home/seed/app/`, ask 1–2 clarifying questions if ambiguous, emit a fenced JSON dispatch block when ready, answer questions directly (no JSON). Describes the wire format the orchestrator expects (`{"intent","feature","spec"}`). Updated `pi_cmd_for_role` to pass `--append-system-prompt <file>` so the role-specific prompt is injected at spawn time. |
| 4.2 | `worker.md` system prompt | `backend/prompts/worker.md` (new), `backend/seed_backend/orchestrator.py` | Worker prompt: read state, plan, edit, verify (`curl` the new route, check the DB schema), emit `<task:done summary="..."/>` when done. Includes the `<task:done summary="..."/>` marker format the orchestrator's worker read loop watches for (Task 3.6 + Phase 4 enrichment). |
| 4.3 | Orchestrator speaks pi's RPC protocol | `backend/seed_backend/events.py`, `backend/seed_backend/orchestrator.py`, `backend/tests/fixtures/fake_pi*.py`, `backend/tests/test_events.py`, `backend/tests/test_prompts.py` | The orchestrator was built assuming pi outputs plain text. Real `pi --mode rpc` expects JSON commands on stdin (`{"type":"prompt","message":"..."}`) and emits JSONL events on stdout (`message_update`, `tool_execution_start`, `turn_end`, etc.). Added `translate_pi_line` (in `events.py`) that unwraps pi's events back to plain text deltas / tool-call JSON / turn-boundary signals. `send_to_middleman` and the worker send now wrap messages in `{"type":"prompt",...}`. The fake pi fixtures were updated to parse the JSON wrapper and use the `message` field as the prompt, so the existing suite still passes without changes. New `scripts/demo_phase4_smoke.py` exercises the full stack with real `pi` (sends a question, gets a streamed text response). 13 new unit tests for the translator + 6 sanity tests for the prompt files. |
| 4.4 | Real end-to-end build with live iteration | `backend/prompts/middleman.md`, `backend/prompts/worker.md`, `backend/seed_backend/flask_manager.py`, `backend/seed_backend/events.py` | The worker edits the Flask source, verifies through `$SEED_APP_URL`, then emits `<task:done summary="..."/>`; the orchestrator broadcasts the resulting `complete` summary. Flask runs independently on port 7778 with its development reloader, so edits become live without a bespoke WebSocket reload signal. |

> **Embedded follow-up:** host and Android both use the separate Flask process at
> port 7778. `NativeProotSmokeTest` asserts that this exact PRoot path reaches
> `/api/ping` and serves a Python source edit after a Flask development reload
> when run on a device.

**Module shape after Phase 4 (so far):**
- `backend/prompts/middleman.md` (new) — role prompt for the intent agent.
- `backend/prompts/worker.md` (new) — role prompt for the builder agent.
- `events.py` — added `parse_task_done` (summary attribute), `translate_pi_line` (JSONL unwrapper), `PI_EVENT_*` / `PI_CMD_*` constants. The existing `TASK_DONE_MARKER` constant is still defined for back-compat (it's used as a substring anchor in the `parse_task_done` regex).
- `orchestrator.py` — `_read_middleman_loop` and `_read_worker_loop` use `translate_pi_line(line, role=...)`. New `_send_dispatch_to_worker` helper wraps the dispatch in an RPC `prompt` command.
- `pi_runner.py` — already had `env=` kwarg from Phase 3 (for the local `PI_CODING_AGENT_DIR`); no change.
- `fake_pi*.py` fixtures — parse the `{"type":"prompt","message":"..."}` wrapper; use `message` as the prompt.
- `tests/test_events.py` — 21 tests (8 for marker parser, 13 for translator).
- `tests/test_prompts.py` — 6 sanity tests (files exist, non-empty, mention key protocols).
- `scripts/demo_phase4_smoke.py` (new) — manual end-to-end with real `pi`.

## ✅ Phase 5 — Android shell (4 screens, nav, WebView) (9/9)

| # | Task | Files | Notes |
|---|---|---|---|
| 5.1 | Gradle init + blank MainActivity | `android/settings.gradle.kts`, `android/build.gradle.kts`, `android/gradle.properties`, `android/gradlew` + `gradle/wrapper/`, `android/app/build.gradle.kts`, `android/app/proguard-rules.pro`, `android/app/src/main/AndroidManifest.xml`, `android/app/src/main/java/cz/trety/seed/MainActivity.kt`, `android/app/src/main/java/cz/trety/seed/SeedApp.kt`, `android/app/src/main/res/values/{strings,colors,themes}.xml`, `android/app/src/main/res/mipmap-anydpi-v26/ic_launcher{,_round}.xml`, `android/app/src/main/res/drawable/ic_launcher_foreground.xml`, `android/README.md` | Modern AGP 8.5.0 + Kotlin 1.9.24 + Compose BOM 2024.06.00 (Material 3); minSdk 26, targetSdk 34. Pinned versions in the top-level `build.gradle.kts` with `apply false` so a fresh clone is deterministic. No `local.properties` in the repo — `ANDROID_HOME` env var (or auto-generated by Android Studio) is the source of truth, per the project `.gitignore`. At this milestone, `buildConfigField` exposed host-dev URLs `WEBAPP_DEV_URL=http://10.0.2.2:7778/` and `BACKEND_DEV_URL=http://10.0.2.2:7777/`. Phase 9 superseded these defaults: current active WebView/HTTP/WS clients use embedded loopback `http://127.0.0.1:7778/` for Flask, separate from FastAPI on 7777. Verified: `./gradlew assembleDebug` produces a 15 MB `app-debug.apk`; AAPT confirms `package: com.seed.app`, `minSdkVersion: 26`, `targetSdkVersion: 34`, label "Seed". **Buildable without a device** — but 5.2+ need an emulator to verify the UI. |
| 5.2 | 4-section navigation skeleton | `android/app/src/main/java/cz/trety/seed/ui/nav/SeedNav.kt` (new), `android/app/src/main/java/cz/trety/seed/ui/{app,chat,shell,settings}/*Screen.kt` (new), `android/app/src/main/java/cz/trety/seed/MainActivity.kt` (modified), `android/app/src/main/res/values/strings.xml` (modified) | `SeedNav` is a `Scaffold` that owns a Material 3 `NavigationBar` (4 items: App / Chat / Shell / Settings) and a `NavHost` with matching routes. Standard bottom-nav tap idiom: `popUpTo` start + `saveState`/`restoreState` + `launchSingleTop`. The 4 `*Screen.kt` files are placeholders (centered title + subtitle string) — their real composables land in 5.3 (App/WebView), 5.4 (Chat), 5.5 (Shell), 5.6 (Settings). `MainActivity` now calls `SeedNav()`; the `SeedPlaceholderScreen` from 5.1 is gone. `R.string.tab_*` + `R.string.*_screen_title/subtitle` added. Auto-mirrored Chat icon (no deprecation warning; mirrors correctly in RTL). Verified: `assembleDebug` produces 16 MB `app-debug.apk`; lint clean on the new files; the backend suite still passes. **Visual verification was completed later in Phase 5.9.** |
| 5.3 | WebView in App screen | `android/app/src/main/java/cz/trety/seed/ui/app/AppScreen.kt` (modified), `android/app/src/main/java/cz/trety/seed/ui/app/WebViewConfig.kt` (new), `android/app/src/main/res/xml/network_security_config.xml` (new), `android/app/src/test/java/cz/trety/seed/ui/app/WebViewConfigTest.kt` (new), `android/app/src/main/AndroidManifest.xml` (modified), `android/app/build.gradle.kts` (modified) | Replaces the 5.2 placeholder with `AndroidView` wrapping a `SwipeRefreshLayout` → `WebView` that loaded the milestone's host-dev `BuildConfig.WEBAPP_DEV_URL`; Phase 9 later changed it to `http://127.0.0.1:7777/`, where FastAPI mounts the Flask WSGI app. **Security model is two narrow allowlists, defence in depth:** (1) `res/xml/network_security_config.xml` permits cleartext HTTP only to 10.0.2.2 + 127.0.0.1 (everything else stays HTTPS-only at the platform level); (2) `WebViewConfig.isAllowedUrl` (in a new module, pure function over `java.net.URI`) is the second filter — `WebViewClient.shouldOverrideUrlLoading` returns `true` (= block) for any URL whose host isn't in `{10.0.2.2, 127.0.0.1}` or whose scheme isn't http(s). Uses the modern 3-arg `shouldOverrideUrlLoading(view, request)` overload (avoids the deprecation warning on the 2-arg one). Pull-to-refresh: `SwipeRefreshLayout` (from `androidx.swiperefreshlayout:1.1.0`) wraps the WebView and calls `webView.reload()` on swipe. Picked over Compose's `PullToRefreshBox` because that's only in material3 1.3+ and our Compose BOM (2024.06.00) ships material3 1.2.1. Lifecycle: `WebView` is `remember`-ed so it survives recomposition; `DisposableEffect(Unit)` calls `webView.destroy()` on dispose so the renderer thread doesn't leak. **Unit tested (JVM):** `WebViewConfigTest` — 13 tests covering scheme / host / userinfo / host-suffix / case / malformed-URL edge cases. Verified: `./gradlew assembleDebug` → BUILD SUCCESSFUL (16 MB APK); `./gradlew testDebugUnitTest` and the backend suite pass; `./gradlew lintDebug` → clean; `aapt dump` confirms `INTERNET` permission + `networkSecurityConfig` resource ref in the packaged APK. **Visual verification was completed later in Phase 5.9.** |
| 5.4 | Chat screen UI | `android/app/src/main/java/cz/trety/seed/ui/chat/ChatScreen.kt` (modified), `android/app/src/main/java/cz/trety/seed/ui/chat/ChatMessage.kt` (new), `android/app/src/main/java/cz/trety/seed/ui/chat/ChatViewModel.kt` (new), `android/app/src/main/java/cz/trety/seed/ui/chat/MessageBubble.kt` (new), `android/app/src/test/java/cz/trety/seed/ui/chat/ChatViewModelTest.kt` (new) | Replaces the 5.2 chat placeholder with a real chat surface: a `LazyColumn` of `MessageBubble` rows driven by a `ChatViewModel` (`StateFlow<List<ChatMessage>>`), plus a bottom input bar (text field + send button). **Data model** — new `ChatMessage.kt` module: sealed class `ChatMessage` with three subclasses (`User` / `Agent` / `System`) so the Compose `when` in `MessageBubble` is exhaustively checked at compile time; `AgentRole` enum (MIDDLEMAN / WORKER) with `displayName` for card labels; `SystemEventKind` enum (COMPLETE / APP_RELOAD / ERROR) for orchestrator events. The companion-object `newId()` / `now()` helpers exist because Kotlin doesn't resolve private members of the enclosing class in a nested data class's default-parameter expression. **ChatViewModel** — `StateFlow<List<ChatMessage>>` (starts empty), `StateFlow<String> inputText`, `onInputChange(String)` passthrough, `send()` that trims the input, no-ops on blank, appends a User message, clears the input. **No backend wiring** — that's Phase 6.3. The public API (`messages` / `inputText` / `onInputChange` / `send`) is stable; Phase 6.3 only adds work inside `send()` and a flow-collector for the WebSocket events. **MessageBubble** — three private variants: `UserMessageBubble` (right-aligned, primary container fill, asymmetric corner radius so it "points" at the user), `AgentMessageCard` (full-width card, surfaceVariant fill, role label above body), `SystemMessageBanner` (full-width, colour keyed to `SystemEventKind`: tertiary / secondary / error container). **ChatScreen** — `LazyColumn` keyed on `message.id` (preserves row identity across list edits), `LaunchedEffect(messages.size)` auto-scrolls to bottom on new messages, `imePadding()` on the outer Column so the input bar is pushed above the soft keyboard, `KeyboardOptions(imeAction = ImeAction.Send)` + `KeyboardActions(onSend = send)` so the IME Send key submits, `testTag` semantics on list / input / send for future UI tests, `viewModel()` defaults to the NavBackStackEntry so the message list survives tab switches. **Unit tested (JVM):** `ChatViewModelTest` — 8 tests covering initial state, `onInputChange`, `send` (appends / clears / trims / no-op on empty / no-op on whitespace), and multi-message order. Verified: `./gradlew :app:assembleDebug` → BUILD SUCCESSFUL (16 MB APK, no new deps); the Android JVM and backend suites pass; `./gradlew :app:lintDebug` → clean. **Visual verification was completed later in Phase 5.9.** |
| 5.5 | Shell screen UI | `android/app/src/main/java/cz/trety/seed/ui/shell/ShellScreen.kt` (modified), `android/app/src/main/java/cz/trety/seed/ui/shell/OutputLine.kt` (new), `android/app/src/main/java/cz/trety/seed/ui/shell/ShellViewModel.kt` (new), `android/app/src/main/java/cz/trety/seed/ui/shell/OutputLineRow.kt` (new), `android/app/src/test/java/cz/trety/seed/ui/shell/ShellViewModelTest.kt` (new) | Replaces the 5.2 shell placeholder with a real shell surface: a top input row (text field + Run button + Cancel button) and a bottom `LazyColumn` of `OutputLineRow` rows driven by a `ShellViewModel` (`StateFlow<List<OutputLine>>`). **Data model** — new `OutputLine.kt` module: sealed class `OutputLine` with four subclasses (`Command` / `Stdout` / `Stderr` / `Exit`) so the Compose `when` in `OutputLineRow` is exhaustively checked at compile time. **ShellViewModel** — `StateFlow<List<OutputLine>>` (starts empty), `StateFlow<String> input`, `onInputChange(String)` passthrough, `submit()` that trims the input, no-ops on blank, appends a `Command` + a fake `Exit(0)`, clears the input. **No backend wiring** — that's Phase 6.4. The public API (`output` / `input` / `onInputChange` / `submit`) is stable; Phase 6.4 only adds work inside `submit()` and adds an `isExecuting` flow that drives the Cancel button. **OutputLineRow** — four private variants: `CommandLine` (monospaced two-tone `AnnotatedString`: `$` prompt in primary, command in onSurface), `PlainLine` (monospaced, onSurface — for Stdout), `StderrLine` (monospaced, error colour), `ExitLine` (monospaced, muted `onSurfaceVariant`, renders `[exit N]`). All rows are 13 sp monospaced so columns line up the way they would in a real terminal. **ShellScreen** — input at TOP, output at BOTTOM (the plan calls for this layout, vs. the chat screen's input-at-bottom: the shell is a "form + log" pattern, not conversational, so the input is always visible and easy to reach with one hand). `LazyColumn` keyed on `OutputLine.id`, `LaunchedEffect(output.size)` auto-scrolls to the bottom on new lines, `imePadding()` on the outer Column, `KeyboardOptions(imeAction = ImeAction.Send)` + `KeyboardActions(onSend = submit)` so the IME Send key submits. **Cancel button** is rendered (so the layout is stable when Phase 6.4 enables it) but is permanently `enabled = false` in 5.5 — there is no "command running" state. Phase 6.4 will add the `isExecuting` flow and `cancel()` method. `testTag` semantics on list / input / run / cancel for future UI tests. **Unit tested (JVM):** `ShellViewModelTest` — 8 tests covering initial state, `onInputChange`, `submit` (appends Command+Exit / clears input / trims / no-op on empty / no-op on whitespace-only), and multi-submit order. Verified: `./gradlew :app:assembleDebug` → BUILD SUCCESSFUL (16 MB APK, no new deps); the Android JVM and backend suites pass; `./gradlew :app:lintDebug` → clean. **Visual verification was completed later in Phase 5.9.** |
| 5.6 | Settings screen UI | `android/app/src/main/java/cz/trety/seed/ui/settings/SettingsScreen.kt` (modified), `android/app/src/main/java/cz/trety/seed/ui/settings/SettingsForm.kt` (new), `android/app/src/main/java/cz/trety/seed/ui/settings/SettingsViewModel.kt` (new), `android/app/src/main/res/values/strings.xml` (modified), `android/app/src/test/java/cz/trety/seed/ui/settings/SettingsViewModelTest.kt` (new) | Replaces the 5.2 settings placeholder with a real settings form: a scrollable `Column` with a provider dropdown, model text field, secure API key field, two numeric port fields, a log-level dropdown, and a Save button — all bound to a `SettingsViewModel` (`StateFlow<SettingsForm>`). **Data model** — new `SettingsForm.kt` module: `data class SettingsForm` with six fields (provider, model, apiKey, backendPort, webappPort, logLevel) with `DEFAULTS` matching the dev ports (7777/7778) and `KNOWN_PROVIDERS` (openai / anthropic / local) the provider dropdown suggests; `enum class LogLevel` (DEBUG / INFO / WARNING / ERROR) with `displayName` for the dropdown label and `ordinal` for the future in-app logger filter (Phase 7+). **SettingsViewModel** — `StateFlow<SettingsForm>` (starts at DEFAULTS), `StateFlow<SettingsForm?> lastSaved` (null until Save), six typed setters (`onProviderChange(String)` / `onModelChange(String)` / `onApiKeyChange(String)` / `onBackendPortChange(Int)` / `onWebappPortChange(Int)` / `onLogLevelChange(LogLevel)`) that each do a single `copy(...)` so the other fields are preserved, and `save()` that records the current form into `lastSaved` (in-memory). **No persistence yet** — that's Phase 5.7. The public API (`form` / `lastSaved` / six onXChange setters / `save`) is stable; Phase 5.7 only rewires `save()` to call `SettingsRepo` and adds a constructor-injected repo. **SettingsScreen** — `Column` with `verticalScroll` so the form scrolls on small screens; `SettingsHeader` (title + `StatusPill` on the right that flips between "Modified" `errorContainer` and "Saved" `tertiaryContainer` based on `form == lastSaved`); `ProviderDropdown` (M3 `ExposedDropdownMenuBox`, free-form — KNOWN_PROVIDERS is suggestion, not closed set); `OutlinedTextField` for model; `OutlinedTextField` for apiKey with `PasswordVisualTransformation` + `KeyboardType.Password` so the key is hidden on screen; two `PortField`s side by side in a `Row` with `weight(1f)` each, parsing to `Int` on each keystroke (`toIntOrNull() ?: 0` silently drops mid-typed garbage); `LogLevelDropdown` (M3 `ExposedDropdownMenuBox` over the closed `LogLevel` enum, read-only field); Save `Button` at the bottom. `testTag` semantics on every field for future UI tests. `strings.xml` gained 9 new strings (six field labels, save action, modified / saved status labels). **Unit tested (JVM):** `SettingsViewModelTest` — 9 tests covering initial state, each of the six onXChange setters, multi-field changes accumulate, and `save()` records the current form as `lastSaved`. Verified: `./gradlew :app:assembleDebug` → BUILD SUCCESSFUL (16 MB APK, no new deps); the Android JVM and backend suites pass; `./gradlew :app:lintDebug` → clean. **Visual verification was completed later in Phase 5.9.** |
| 5.7 | DataStore settings repo (unit-testable on JVM) | `android/app/src/main/java/cz/trety/seed/data/SettingsRepo.kt` (new), `android/app/src/main/java/cz/trety/seed/data/AndroidSettingsRepo.kt` (new), `android/app/src/main/java/cz/trety/seed/ui/settings/SettingsViewModel.kt` (modified), `android/app/src/test/java/cz/trety/seed/data/SettingsRepoTest.kt` (new), `android/app/src/test/java/cz/trety/seed/ui/settings/SettingsViewModelTest.kt` (modified), `android/app/build.gradle.kts` (modified) | Wires the Phase 5.6 form to a real persistence layer. **Repo abstraction** — new `data/` package: `SettingsRepo` interface with two `suspend` methods (`load(): SettingsForm?` returns null on a fresh install; `save(form: SettingsForm)` persists), plus a stateless `SettingsRepo.InMemory` companion for tests and previews. **Production impl** — `AndroidSettingsRepo` (not unit-testable on plain JVM — it needs a `Context` and the Android Keystore for `EncryptedSharedPreferences`): two-store split. `DataStore-Preferences` holds the non-secret fields (provider, model, backendPort, webappPort, logLevel) in a plain-text `settings.preferences_pb` file under `filesDir/datastore/`. `EncryptedSharedPreferences` (AES-256-SIV keys + AES-256-GCM values, master key in the Android Keystore via `MasterKey.KeyScheme.AES256_GCM`) holds only the API key in a separate `secure_settings.xml` file. The two-store split is the cleanest way to keep the API key encrypted at rest without writing a custom DataStore serializer. "Saved" is signalled by the presence of the `provider` key in DataStore — a fresh install returns null from `load()`, a partial-write (e.g. crash mid-save) is treated as not-saved. **ViewModel wiring** — `SettingsViewModel` constructor now takes a `SettingsRepo` (default `SettingsRepo.InMemory` for the no-arg convenience overload); on `init` a `viewModelScope` coroutine calls `repo.load()` and, if non-null, hydrates both `_form` and `_lastSaved` from the persisted form (so the "Saved" status pill is correct after a restart, but a fresh install keeps `lastSaved` null so the pill correctly shows "Modified"). `save()` calls `repo.save(currentForm)` then updates `_lastSaved` (was just in-memory before). Public API (`form` / `lastSaved` / six onXChange setters / `save`) is the same shape as 5.6 — `SettingsScreen.kt` doesn't need to change. **Deps** — `androidx.datastore:datastore-preferences:1.0.0` (DataStore) + `androidx.security:security-crypto:1.1.0` (EncryptedSharedPreferences; latest stable as of March 2024). **Unit tested (JVM):** `SettingsRepoTest` — 3 tests for the `InMemory` companion (singleton identity, `load` returns null, `save` is a no-op). `SettingsViewModelTest` gained 5 wiring tests using a private `RecordingSettingsRepo` (init hydrates from repo, init leaves `lastSaved` null on fresh install, `save` calls `repo.save`, `save` updates `lastSaved` but not `form`, `InMemory` default still behaves like 5.6). The test class installs an `UnconfinedTestDispatcher` as `Dispatchers.Main` in `@Before` so `viewModelScope` can launch its hydration coroutine on a real dispatcher; the Unconfined dispatcher runs eagerly, so no `advanceUntilIdle()` is needed. **Why a narrow interface (not a `Flow<SettingsForm>`):** the ViewModel only needs a one-shot hydration on init and a write on save. A continuous stream would either re-emit on every save (fighting the in-memory form) or need a `null` sentinel for "never been saved", complicating the type. Suspend functions let the DataStore impl do its async IO cleanly and the `InMemory` impl stay trivially sync. Verified: `./gradlew :app:assembleDebug` → BUILD SUCCESSFUL (17.9 MB APK, +1.8 MB from DataStore + security-crypto + Tink); the Android JVM and backend suites pass; `./gradlew :app:lintDebug` reports no new warnings from this task. **Visual verification was completed later in Phase 5.9.** |
| 5.8 | Theme + system bar styling | `android/app/src/main/java/cz/trety/seed/ui/theme/SeedTheme.kt` (new), `android/app/src/main/java/cz/trety/seed/MainActivity.kt` (modified), `android/app/src/main/res/values/themes.xml` (modified) | Replaces the bare `MaterialTheme {}` from 5.2–5.7 with a real Seed theme. **SeedTheme** — `@Composable fun SeedTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit)` wrapping `MaterialTheme` with the "seed green" primary family (Material Green 800/200/900) for both light and dark schemes, plus a `SideEffect` that flips `WindowInsetsController.isAppearanceLightStatusBars` and `isAppearanceLightNavigationBars` to match the active scheme (so the system-bar icons stay legible on the translucent bars that `enableEdgeToEdge()` gives us). The `SideEffect` is guarded by `!view.isInEditMode` so Compose `@Preview` composables still render. M3 secondary / tertiary / error / surface tokens stay at the framework defaults for v0.1 (we only override the primary family). **MainActivity** — now calls `SeedTheme { SeedNav() }`. **themes.xml** — `Theme.Seed` now sets `android:windowBackground` to `@color/seed_green` so the few-frame gap between Activity start and the first Compose paint flashes green (the brand colour) instead of the framework default white. The platform-level theme still inherits from `android:Theme.DeviceDefault` (no Material Components library required). The colour values in `SeedTheme.kt` mirror the `seed_green` / `seed_green_dark` / `seed_green_container` / `seed_on_green_container` values in `res/values/colors.xml`; the XML is the source of truth for the launcher icon background + the platform window background, the Compose values are the source of truth for the in-app palette. **No unit tests** — theme is visual styling that's hard to assert on JVM (no rendering); the build + lint + existing-test pass is the only automated check we can do. Visual verification (look at the bars in light + dark mode, look at the green primary in the four screens) is Phase 5.9's job. Verified: `./gradlew :app:assembleDebug` → BUILD SUCCESSFUL (17.9 MB APK, no size change — no new deps); the Android JVM and backend suites still pass; lint reports no new warnings from this task; `aapt dump` confirms `Theme.Seed` in the packaged APK has `windowBackground` → `@color/seed_green`. |

**Android SDK setup** (one-time, not in repo):
- Command-line tools installed at `~/android-sdk/cmdline-tools/latest/`
- `sdkmanager` installed: `platform-tools`, `platforms;android-34`, `build-tools;34.0.0`
- KVM is available (`/dev/kvm`) and was used for Phase 5.9 visual verification
- Gradle 8.7 bootstrap'd the wrapper; `gradle-wrapper.jar` + `gradlew` are committed

**Current status:**
- Phase 5.9's original host-backed UI verification is historical and complete.
- The Android Shell tab has since moved from `POST /shell/exec` to a Termux
  terminal session owned by `RuntimeService`; the old ViewModel and backend
  endpoint remain in the tree but are no longer the active UI path.
- Runtime tooling supports native arm64, native x86_64, and an ARM64-host /
  x86_64-guest QEMU compatibility package. The QEMU backend reached health on a
  Moto G32; native ARM64 remains the supported default.

**Current verification:**
- ✅ A clean `assembleDebug` passes and produces a 410.3 MB decimal QEMU-mode
  APK (the native x86_64 milestone build was ~370.6 MB). A stale incremental APK
  reached ~793 MB before `gradlew clean`, which should be investigated.
- ✅ `lintDebug` completes with 0 errors / 27 warnings.
- ✅ Python passes 134/134, runtime tools 31/31, Android JVM 190/190.
- ⚠️ `assembleDebugAndroidTest` now compiles. On the ARM64 Moto G32, the
  QEMU smoke test extracts the rootfs and runs guest Python, but its real Pi
  RPC step does not emit the expected JSONL response before the 20-second
  smoke timeout. Subsequent Compose methods can report `No compose hierarchies
  found` in that instrumentation session; the connected suite is unaccepted.
  `make run-phone-x86-test` successfully installs and launches the APK, but
  this is not agent-path acceptance.
- ⚠️ The new terminal has no dedicated automated tests or recorded device
  acceptance. The previous x86_64 PRoot/pi smoke remains the last accepted
  instrumentation run.

## ✅ Phase 6 — Android ↔ backend wiring (5/5)

| # | Task | Files | Notes |
|---|---|---|---|
| 6.1 | Retrofit + OkHttp + Moshi backend client | `android/app/src/main/java/cz/trety/seed/data/BackendApi.kt`, `android/app/src/main/java/cz/trety/seed/data/ApiModule.kt`, related tests | The current typed HTTP layer exposes `GET /health` and `POST /shell/exec`. The former loopback `PUT /config` API was retired: Android persists credentials locally and injects them when it starts a new runtime generation. |
| 6.2 | WebSocket chat client | `android/app/src/main/java/cz/trety/seed/data/ChatEvent.kt`, `ChatWebSocket.kt`, related tests | OkHttp WebSocket with reconnect backoff, typed `MiddlemanLine` / `WorkerLine` / `Complete` / `Error` events, and a bounded shared event flow. The retired `app_reload` event is not part of the protocol. |
| 6.3 | Wire Chat screen | `ChatTransport.kt`, `ChatWebSocket.kt`, `ChatViewModel.kt`, related tests | `ChatTransport` is the test seam; the ViewModel connects, translates middle-man, worker, complete, and error events to chat messages, forwards user text, and closes the transport on teardown. |
| 6.4 | Wire Shell screen | `ShellViewModel.kt`, `ShellScreen.kt`, related tests | Shell commands call `POST /shell/exec`, render stdout/stderr/exit status, and prevent concurrent submissions. Cancel remains a v0.1 no-op because the backend has no cancel route. |
| 6.5 | Settings persistence (retired loopback config sync) | `android/app/src/main/java/cz/trety/seed/ui/settings/SettingsViewModel.kt`, `AndroidSettingsRepo.kt`, related tests | Settings save locally; provider, model, and API key are loaded by `RuntimeService` when it creates the next PRoot runtime generation. The `/config` route, DTOs, sync helper, and their tests were removed so credentials never traverse the loopback control plane or land in guest `config.json`. Ports and log level remain persisted UI fields for future operational configuration. |

**Module shape after Phase 6:**
- `data/BackendApi.kt` — Retrofit interface (`/health`, `/shell/exec`) + DTOs (HealthResponse, ShellExecRequest, ShellExecResponse).
- `data/ApiModule.kt` — manual-DI factory (`default` lazy-bound to `BuildConfig.BACKEND_DEV_URL`; `forTesting(url)` for tests).
- `data/ChatTransport.kt` — narrow interface (connect/send/events/close) the ChatViewModel needs.
- `data/ChatWebSocket.kt` — OkHttp-based WebSocket client with reconnect + backoff. Implements `ChatTransport`.
- `data/ChatEvent.kt` — sealed class: MiddlemanLine / WorkerLine / Complete / Error.
- `ui/chat/ChatViewModel.kt` — wired to ChatTransport; `init` connects + collects events, `send` forwards the prompt, `onCleared` closes.
- `ui/shell/ShellViewModel.kt` — wired to BackendApi; `submit` calls `shellExec` + appends Stdout/Stderr/Exit, `isExecuting` drives the Cancel button, `cancel` is a v0.1 no-op.
- `ui/shell/ShellScreen.kt` — reads `isExecuting`, passes to input bar; Run button enabled = non-blank AND not executing; Cancel button enabled = executing.
- `ui/settings/SettingsViewModel.kt` — wired to SettingsRepo; `save` persists locally and runtime credentials apply to the next process generation.

**APK size:** 17.9 MB → 18.9 MB (+1 MB for Retrofit/OkHttp/Moshi/kotlin-reflect; this phase added WebSocket + chat-event serialization, no size delta vs. 6.4). All runtime deps in the 4.12.0 / 1.15.1 / 2.11.0 line; kotlin-reflect is the heaviest at ~3 MB and pays for the Moshi KotlinJsonAdapterFactory (the KSP-codegen alternative would be lighter but needs a build plugin and is overkill for ~3 DTOs).

## ✅ Phase 7 — Native proot packaging + rootfs extraction (5/5)

| # | Task | Files | Notes |
|---|---|---|---|
| 7.1 | Architecture-aware builder + generated layout | `scripts/{build-runtime.sh,runtime-target.sh}`, `android/app/src/main/jniLibs/`, `android/app/src/main/assets/linux/`, `docs/build-runtime.md` | The builder supports arm64 and x86_64 Docker targets. It publishes the selected four-file native bundle (`libproot.so`, `libproot-loader.so`, `libtalloc.so`, `libandroid-shmem.so`) under the matching `jniLibs` ABI, removes the opposite generated ABI after successful validation, and publishes the matching source `rootfs.tar.gz` plus tracked `seed_version.json`. Generated native/rootfs files are Git-ignored. |
| 7.2 | Build and validate both target layouts | (verification/tooling) | Architecture mapping and publication checks cover arm64 and x86_64. Every selected native library must be a matching 64-bit ELF; the Alpine archive checksum, Docker image architecture, and required Python, Node, pi, backend, and webapp runtime contents are validated before publication. The x86_64 runtime was accepted on the emulator on 2026-08-12; arm64 still requires a matching generated build and physical-device verification. |
| 7.3 | Rootfs data extraction | `app/src/main/java/cz/trety/seed/runtime/{ExtractionProgress,AssetSource,RuntimeExtractor}.kt` | `RuntimeExtractor` consumes data entries only. It expands the merged `rootfs.tar` directly into `filesDir/linux/rootfs`, copies the marker, preserves symlinks and executable modes, materializes hard links as independent copies because Android SELinux denies filesystem hard links in private app data, rejects traversal, and cleans partial extraction after failure. It never copies or applies `chmod` to proot. JVM tests cover the extraction contract. |
| 7.4 | `RootfsVersion` + data-only `AndroidAssetSource` | `app/src/main/java/cz/trety/seed/runtime/{RootfsVersion,AndroidAssetSource}.kt` | `RootfsVersion(seedVersion, buildId)` parses the marker. `AndroidAssetSource` selects only merged `rootfs.tar` and `seed_version.json`; legacy asset proot entries are ignored because proot is installed through the selected `jniLibs` ABI. JVM tests cover marker parsing and the asset boundary. |
| 7.5 | Boot controller + extraction UI + MainActivity wiring | `app/src/main/java/cz/trety/seed/runtime/{BootState,BootController,ExtractionScreen}.kt`, `app/src/main/java/cz/trety/seed/MainActivity.kt` | `BootController` owns a `StateFlow<BootState>` (`NeedsExtraction` → `Extracting(progress)` → `Ready`), compares `filesDir/linux/.version` to the asset version, drives the extraction flow, writes `.version` on success. Extraction is serialized across activity recreation. JVM tests cover the controller. |

**Post-Phase-7 compatibility addition (2026-09-09):**
`make runtime-qemu-x86` / `make run-phone-x86-test` package ARM64 PRoot plus
`qemu-x86_64` and its Termux dependency closure with an x86_64 Alpine guest.
`seed_version.json` now includes `guest_arch`; `RootfsVersion` selects PRoot's
`-q` path only on an ARM64 host. This optional mode carries more than the normal
four-file native bundle and requires Node `--jitless`; it is a slow compatibility
test path, not the supported default.

**Current module shape (originally Phase 7):** `cz.trety.seed.runtime` owns the data-only asset boundary and rootfs installation. PRoot is resolved separately from `applicationInfo.nativeLibraryDir/libproot.so`; it is never placed under writable app storage. The Android JVM suite passes.

**APK packaging:** the generated source file is gzip-compressed `assets/linux/rootfs.tar.gz`, but AGP expands it during asset merging and packages it as `assets/linux/rootfs.tar`. That merged TAR is listed in `noCompress` so `AssetManager.openFd` can stream it. The APK therefore carries the expanded TAR size, not a compressed runtime rootfs; splitting it into a separate delivery artifact remains a future optimization.

**Build cost:** first `./scripts/build-runtime.sh` takes 5–15 min (Docker image pull + Alpine apk + npm install of pi). Re-runs are fast (~30 s) thanks to Docker layer caching and a deterministic tar pipeline.

## ✅ Phase 8 — Foreground service (run the embedded runtime)

**Full design:** [`docs/plans/2026-07-03-embedded-runtime.md`](docs/plans/2026-07-03-embedded-runtime.md).
Phase 7 built the *extraction* half of the embedded runtime; this phase
builds the *process supervision* half — the foreground service that
spawns `proot` and keeps it alive in a foreground service even when the
activity is backgrounded.

| # | Task | Files | Notes |
|---|---|---|---|
| 8.0 | Native proot + asset rootfs installation (Phase 7 carryover) | `android/app/src/main/jniLibs/{arm64-v8a,x86_64}/` (selected ABI's four native libraries), `android/app/src/main/assets/linux/{rootfs.tar.gz,seed_version.json}`, `runtime/{NativeProot,RuntimeExtractor}.kt`, related tests | ✅ Runtime generation publishes PRoot, its loader, and required shared libraries through the selected native-library ABI and keeps rootfs/version as assets. AGP expands source `rootfs.tar.gz` to merged `rootfs.tar`, stored with `noCompress`; extraction streams it into `filesDir/linux/rootfs/` with Commons Compress. It preserves supported files, symlinks, and executable modes, materializes hard links as independent copies because Android SELinux denies filesystem hard links in private app data, rejects traversal, observes cancellation, and removes partial rootfs trees on failure. JVM and shell suites cover these boundaries. |
| 8.1 | `ProotRunner` | `app/src/main/java/cz/trety/seed/runtime/ProotRunner.kt`, `app/src/test/java/cz/trety/seed/runtime/ProotRunnerTest.kt` | ✅ Spawns `proot -r filesDir/linux/rootfs -b /dev -b /proc --kill-on-exit /bin/sh -c "cd /home/seed/backend && exec uvicorn seed_backend.service:app --host 127.0.0.1 --port 7777"` via an injected `ProcessFactory`; exposes `isAlive`, `destroy()`, and separate stdout/stderr flows. Their 64-capacity channels buffer early output and apply backpressure once full. `destroy()` is idempotent and non-blocking: SIGTERM is followed by a daemon-thread five-second wait and `destroyForcibly()` escalation. **11 JVM tests currently** (9 at the initial Phase 8 task). |
| 8.2 | `HealthMonitor` | `app/src/main/java/cz/trety/seed/runtime/HealthMonitor.kt`, `app/src/test/java/cz/trety/seed/runtime/HealthMonitorTest.kt` | ✅ Cold `Flow<HealthState>` emits `Unknown`, then polls `BackendApi.health()` at a 500 ms minimum cadence for up to 240 attempts (about 120 seconds for fast failures, allowing Flask startup and sequential Pi probes). Each request has a 2-second timeout; failed probes and `flask="down"` responses retry, exhaustion emits `Unhealthy`, and cancellation propagates. Only `flask="up"` is `Healthy`. JVM tests cover late readiness beyond 60 attempts, immediate success, Flask-down retries, retry cadence, exhausted attempts, request timeout, and cancellation during both a probe and retry delay. |
| 8.3 | `RuntimeService` (foreground) | `app/src/main/java/cz/trety/seed/runtime/{RuntimeService,RuntimeBinder}.kt` (new), `data/ApiModule.kt` (modified) | ✅ `RuntimeService` promotes itself immediately, resolves a `NativeProotInstallation` (executable, loader, libtalloc, and libandroid-shmem) from `applicationInfo.nativeLibraryDir`, starts it with `HOME`, `LANG`, `PATH`, `TERM`, `PROOT_TMP_DIR`, `PROOT_LOADER`, and `LD_LIBRARY_PATH`, logs both output streams, and polls the loopback backend through `ApiModule.embedded`. `RuntimeBinder` exposes health, process liveness, and stop. `onDestroy` terminates proot and cancels the service scope. The x86_64 service wiring, embedded uvicorn, and health polling were accepted on the emulator on 2026-08-12. |
| 8.4 | Manifest + permissions + notification channel | `app/src/main/AndroidManifest.xml`, `app/src/main/java/cz/trety/seed/SeedApp.kt`, `app/src/main/res/drawable/ic_stat_seed.xml`, `res/values/strings.xml` | ✅ Declares `FOREGROUND_SERVICE`, Android 14's `FOREGROUND_SERVICE_DATA_SYNC`, `POST_NOTIFICATIONS`, and the non-exported `dataSync` service. `SeedApp` creates the low-importance `seed_runtime` channel on API 26+, and the ongoing service notification uses a monochrome vector icon plus a `MainActivity` content intent. The API 33 notification prompt remains Phase 9 activity wiring. |

**Post-Phase-8 terminal addition (2026-09-10):** `RuntimeService` also owns a
lazy `SeedTerminalManager`, exposed through `RuntimeBinder`. It shares
`ProotCommand`/`ProotEnvironment` setup with the backend but launches a second
PRoot into a Termux `TerminalSession` and runs a Python command REPL because
native guest `fork(2)` is unavailable. The terminal session survives navigation
and activity recreation and ends with the service. This path still needs tests
and connected-device acceptance.

**Module shape after Phase 8:** the runtime package owns installation (`RuntimeExtractor`), installed-native lookup (`NativeProot`), process launch/termination (`ProotRunner`), readiness polling (`HealthMonitor`), Android lifetime (`RuntimeService` + `RuntimeBinder`), and the new terminal session. The accepted x86_64 service/runtime run predates the terminal implementation.

## ✅ Phase 9 — First-run runtime startup gate (4/4)

| # | Task | Files | Notes |
|---|---|---|---|
| 9.1 | Startup state resolver | `runtime/RuntimeStartup.kt`, `RuntimeStartupTest.kt` | ✅ Keeps extraction-owned `BootState` separate from service-owned `HealthState`. A pure resolver maps the pair to extraction UI, runtime UI, or `SeedNav`; a single-fire gate starts the service only after extraction is ready. This supersedes the older duplicate `BootState.Starting` / `RuntimeError` proposal. |
| 9.2 | Runtime startup + retry UI | `runtime/StartRuntimeScreen.kt`, `androidTest/.../StartRuntimeScreenTest.kt`, `res/values/strings.xml` | ✅ Shows polling progress and attempt count, or an error banner and Retry action. At this milestone the instrumentation suite compiled; it was not run on a device during the 2026-08-13 verification. |
| 9.3 | Service lifecycle wiring + retry | `MainActivity.kt`, `runtime/{RuntimeSupervisor,RuntimeService,RuntimeBinder}.kt` | ✅ `MainActivity` starts and binds the foreground service after extraction, mirrors binder health, requests Android 13+ notification permission once, gates navigation until healthy, retains the service in the background, and unbinds on destroy. Retry re-polls a live process or replaces a dead one. Extraction is single-flight across activity recreation. |
| 9.4 | Embedded endpoint defaults + host persistence | `app/build.gradle.kts`, `data/{ApiModule,AndroidSettingsRepo}.kt`, `ui/{app,settings}/*`, related tests | ✅ Active HTTP and WebSocket clients use `127.0.0.1:7777`; the WebView uses the separate Flask app at `127.0.0.1:7778`. Cleartext/navigation allowlists retain loopback plus `10.0.2.2`. `SettingsForm.host` persists `127.0.0.1`; its legacy `webappPort=7778` field and other saved endpoint values do not currently rebuild clients or reconfigure/restart the backend. That operational wiring and host UI remain Phase 10 work. |

**Module shape after Phase 9:** `RuntimeSupervisor` owns retryable process/health startup, `RuntimeStartup` owns pure UI gating, and `MainActivity` is the Android lifecycle adapter. At that milestone the 2-class / 6-method instrumentation suite compiled, and the native PRoot/real-pi RPC smoke method passed on x86_64 on 2026-08-14; the subsequent compile regression is fixed, but current connected-device acceptance remains pending.

## ⬜ Phase 10 — Embedded agent loop + end-to-end readiness

The original backend process-launch blocker is resolved. Work below is ordered
roughly by release risk rather than by the historical phase numbering.

1. **P0 — remove the committed JitPack credential — completed 2026-09-11.**
   The Termux artifacts used by Seed are publicly downloadable from JitPack.
   Anonymous HTTP downloads and a Gradle dependency refresh both succeeded, so
   the token and all JitPack credential-loading code were removed rather than
   replaced with local/CI secret handling. The credential owner reports the exposed token was revoked and is no longer
   valid (2026-09-29). Owner decided to leave the revoked token in Git history;
   pinned HEAD secret scanning is now implemented. Broader/full-history scanning
   remains a privately reviewed follow-up.
2. **Restore a trustworthy verification baseline.** The
   `NativeProotSmokeTest` environment API compile regression is fixed and the
   instrumentation APK compiles. The latest native ARM64 run passed all five
   startup-screen tests initially; the Pi RPC smoke passed after a test API
   correction. The unlocked six-method combined rerun passed.
   The seventh method now uses isolated preference storage; all seven connected
   methods passed together on the native ARM64 phone. Python flake diagnosis
   and broader static coverage remain separate work. Investigate the intermittent
   process-group-cleanup and Flask-readiness failures seen on the first combined
   Python run. `test_service.py`'s machine-specific checkout path, global-default
   monkeypatch and fixed-port coupling have been removed; `make verify`, CI and
   incremental Python lint/type checks were added (see `docs/verification.md`).
   Expand static coverage and run the still-unaccepted connected suite.
3. **Android-compatible `PiRunner` — completed 2026-08-14.** The direct-argv
   `subprocess.Popen`/pipe implementation is accepted on x86_64, including two
   live pi RPC processes and an error round-trip. A provider-backed native ARM64
   build now has manual acceptance above; x86_64 provider-backed acceptance remains.
4. **Keep the prototype simple.** Flask runs as its own reloading process on
   7778; do not add WSGI mounting, transactional reload infrastructure, or an
   app-reload event unless a later accepted requirement needs it.
5. **Secure the control plane and build inputs.** The middleman has a read-only
   tool allowlist. Runtime capability checks protect control HTTP routes, embedded
   `/shell/exec` and Chat WS; Flask remains separate on 7778. Verify transport
   identity and the trusted broker boundary. Keep unrestricted worker tools and
   keep dependency-repository credentials out of source control.
6. **Finish Shell and Chat behavior.** The new Termux terminal replaces the
   Android HTTP command form and persists a lazy secondary-PRoot session across
   navigation. Validate it on direct-native x86_64 and ARM64; add focused
   tests for command construction/environment, lifecycle, IME/resize, clipboard,
   session exit/recreation, and failure UI. ✅ `ShellScreen` now calls
   `detachView` from `AndroidView.onRelease`, releasing the UI connection while
   retaining the service-owned session. Document that the Python bridge preserves
   cwd but runs external commands in fresh shells (it is not yet full
   persistent-shell semantics). Remove or clearly label the now-unused
   `ShellViewModel`/form UI, and decide whether `/shell/exec` remains supported;
   if it does, add job IDs/cancellation and isolation. For Chat, surface
   connection failures and reliable offline delivery. Manual Stop/continued
   work and temporary provider-network loss passed; loopback WS disconnect and
   bounded in-generation replay still need specific acceptance. Add durable
   chat/replay history across runtime restart.
7. **Finish Settings acceptance.** Save now validates and applies the two Pi
   agents before persisting preferences, without restarting FastAPI/Flask/PRoot.
   Explicit Update models is implemented. Rebuild/install the Pi 0.84.2 runtime
   and accept authenticated catalog refresh on device; finish deferred Compose
   interaction tests. Endpoint reconfiguration and host/port controls remain
   deferred.
8. **Harden runtime recovery — process-exit and HTTP readiness monitoring implemented.**
   `RuntimeSupervisor` now polls handle liveness every 500 ms, including after
   initial health succeeds. Immediate/ongoing death publishes Unhealthy and
   cancels startup probing; generation/handle fencing prevents late HTTP success
   from masking death. Existing Retry manually replaces a dead handle; no
   automatic restart policy was added. Six new deterministic tests cover these
   cases, stale watcher/restart and intentional shutdown. Verification: all
   **251 JVM tests**, debug lint and APK builds passed; the updated APK passed
   **7/7 connected methods** on Moto G32 (124.948 seconds), with unchanged
   production settings checksum. The connected suite is regression coverage,
   not an injected on-device crash test.
   `HealthMonitor.continuousStates()` now preserves startup behavior, then
   probes `/health` every 5 seconds with a 2-second timeout. Three consecutive
   HTTP failures/timeouts or Flask-down responses publish Unhealthy; success
   resets the failure count. No post-start Polling/Unknown states disturb the
   running UI; monitoring ends at sustained failure until manual Retry. Five
   deterministic tests cover thresholds, reset, startup failure, timeout/no
   overlap and cancellation. Latest verification: **256 JVM tests**, debug lint
   and APK builds passed; installed APK passed **7/7 connected tests** on Moto
   G32 (121.844 seconds), with unchanged production settings checksum. This is
   regression coverage, not an injected on-device HTTP-outage test.
   Explicit Restart runtime is now offered beside Retry on runtime errors when
   a live service binder is available. It closes/releases the existing terminal
   session before requesting supervisor process replacement; a later Shell visit
   creates a fresh session. No rootfs/preferences/Pi config are deleted. Two
   ordering tests and two Compose action/visibility tests were added; all
   **268 JVM tests**, lint and APK builds passed, followed by **10/10 connected
   tests** (126.186 seconds) with unchanged settings checksum. Real wedged-process
   termination/recovery was subsequently tested and **failed acceptance**:
   pausing the backend PRoot triggered the error screen, but Restart did not
   restore readiness within 140 seconds and the old PRoot remained stopped.
   Seed was restored via SIGCONT, package force-stop and relaunch; `/health`
   returned 200 and settings/generated-app checksums matched. See
   `docs/reports/native-arm64-runtime-restart-acceptance.md`. That failed result
   predates the ownership implementation; the corrected scenario now passes
   as recorded below. First offline increment implements replacement gating:
   Restart queues work off the caller thread, retains the old handle while
   waiting up to 10 seconds for its exit observation, coalesces requests and
   refuses replacement on timeout/error. Four new regression tests passed;
   all **272 JVM tests**, lint and debug/instrumentation APK builds passed.
   The deadline bounds exit waiting, not a potentially blocking synchronous
   `destroy()` call in the earlier implementation; liveness unreliability was
   an unverified hypothesis, corrected by the following source validation.
   Source validation corrected the earlier liveness/process-group hypotheses:
   pinned PRoot ignores TERM, and inspected Android AOSP force-destroy need not
   send KILL; broken Java liveness was not established. Ownership factory and
   PRoot-specific QUIT/CONT cleanup are now implemented. A private bounded
   receipt/ack establishes PID/start-time/UID/parent; expected executable and
   kernel caught-QUIT handler readiness gate signals. Failed/superseded launches
   stay owned until exit; cleanup retries do not bypass the replacement gate.
   Signal delivery precedes pipe closure, with bounded independent workers and
   cancellation-safe channel closing. **293 JVM tests**, lint and both APK builds
   passed. After reconnection, the isolated Android smoke passed **1/1** and the
   full suite passed **11/11** (130.224 seconds). Real paused-PRoot Restart passed
   twice (~13.2/~16.7 seconds); all captured old backend/terminal processes
   disappeared, a fresh terminal ran its marker command, and settings/app-file
   checksums matched. See the ownership design and acceptance report. PID checks
   remain non-atomic and are not a same-UID sandbox. The user confirmed browser-
   local habit data survived; x86_64 was not verified. Stop/wipe UI, broader crash-race coverage and
   bounded automatic supervision remain deferred.
   Binding callback timeout is implemented: accepted connections get a 10-second
   deadline; timeout releases the binding and shows a localized Retry error.
   Connect/release/destruction cancel the deadline; each attempt has its own
   ServiceConnection identity so stale callbacks cannot affect a retry. Four
   deterministic timer tests passed; all **260 JVM tests**, lint and APK builds
   passed, followed by **7/7 device regression tests** (125.158 seconds). Settings
   checksums matched. Activity-level injection of withheld/stale callbacks remains
   a coverage gap; the connected suite does not simulate that failure.
   Retryable extraction is implemented: exceptions and incomplete flows publish
   generic `BootState.Failed` with localized Retry; retries remain single-flight
   and failures do not auto-loop. Cancellation is rethrown without showing an
   error. The version marker and Ready are published only after extraction's
   Finished event and successful flow completion, including upstream cleanup.
   Six new controller tests and startup routing assertions passed; the device
   suite adds a Failed-screen/Retry-callback check. Latest verification:
   **266 JVM tests**, lint and APK builds passed; installed APK passed **8/8
   connected tests** on Moto G32 (122.484 seconds), with unchanged settings
   checksum. Actual broken-archive/storage errors were tested only in temporary
   JVM directories, not by deleting or corrupting the user's phone runtime.
9. **Finish architecture/device acceptance.** `make run-phone-test` builds,
   installs, and launches the direct-native ARM64 package; x86_64 is the native
   emulator lane. QEMU support has been removed and native publication now
   removes its legacy closure. Audit transactional publication, ABI switching,
   full guest/native pairing preflights and failure/switch coverage rather than
   carrying forward the obsolete QEMU implementation tasks. Run the complete
   standalone provider-backed flow on native ARM64 first, then x86_64.
10. **Run release checks.** The “Add a habit tracker” standalone-APK demo
    has user-reported native ARM64 acceptance above. Resolve the historically
    recorded lint warnings (recount on the next lint run), release signing,
    minification, dependency provenance/licensing (including PRoot and Termux),
    notification/icon polish, and App-bar health status. Synchronize `README.md`,
    `android/README.md`, and runtime docs with loopback port 7777 and the two
    supported direct-native runtime modes (x86_64 and ARM64), with Flask on
    7778. Move the very large
    runtime out of the base APK using an appropriate modern delivery mechanism;
    the historical clean QEMU-mode APK was ~410.3 MB and the earlier native x86_64 package was
    ~370.6 MB. Also diagnose the stale incremental package that grew to ~793 MB.

---

## Phase 5.9 — visual verification (carried forward + completed)

**Status: ✅ verified on the emulator against a host-side dev backend
(2026-07-03).** This historical Phase 5/6 UI verification is distinct from the
embedded-runtime bring-up on 2026-08-12. The referenced screenshots were local
scratch artifacts and are not tracked in the repository.

**What was verified:**

| # | Verification | Result |
|---|---|---|
| 5.9.1 | App tab loads the Flask webapp at `10.0.2.2:7778` | ✅ "Hello, what should I become?" + "ready (ping ok)" rendered. Proves the backend is reachable from the emulator and the WebView + network-security-config allowlist is correct. |
| 5.9.2 | Seed green theme + dark-mode bar icons | ✅ Status bar + system bar use the Seed green; icons are light on dark in dark mode (the SideEffect in `SeedTheme` flips the `isAppearanceLight*` flags). |
| 5.9.3 | 4-tab bottom nav | ✅ App / Chat / Shell / Settings; selected tab gets the purple pill indicator. |
| 5.9.4 | Chat send → WS connect → fake-pi response stream | ✅ User message bubble appears; worker emits 3 progress events + `<task:done/>`; chat UI shows Worker cards (purple surfaceVariant) + a "Task complete" banner. |
| 5.9.5 | Shell submit → POST /shell/exec → render | ✅ `$ echo hi from the shell` → `hi from the shell` → `[exit 0]` rendered with monospaced font + green `$` prompt + muted exit. Backend log shows `POST /shell/exec 200 OK`. |
| 5.9.6 | Settings save persistence | ✅ Editing `model`, then tapping Save flips "Modified" → "Saved" and persists the form locally. The next runtime generation receives provider/model/API-key credentials directly from Android storage; no `/config` request is made. |
| 5.9.7 | Settings persistence after kill+relaunch | ✅ Force-stop + relaunch: form re-hydrates to the saved model (not the default), status pill stays "Saved" (form == lastSaved). Proves DataStore round-trip. |

**Bug found + fixed during 5.9:** the SettingsViewModel
production code was defaulting to `SettingsRepo.InMemory`
(a no-op) instead of `AndroidSettingsRepo` (DataStore +
EncryptedSharedPreferences). Phase 5.7 had introduced the
abstraction but never wired it into the ViewModel — the
Compose `viewModel<SettingsViewModel>()` no-arg overload
silently used the in-memory repo, so saves to the local
DataStore were dropped on every relaunch. Fix is a
`SettingsViewModel.Factory` companion that uses the
`APPLICATION_KEY` extra + `AndroidSettingsRepo(context)`,
referenced by `SettingsScreen` via `viewModel(factory = Factory)`.
The unit tests (which pass explicit repos) were unaffected.
Commit: `4f69f74 fix(android): wire SettingsViewModel.Factory to AndroidSettingsRepo`.

**Bug found during 6.x dev stack bring-up:** the project's
`.venv` was missing `uvicorn[standard]` (the ASGI WS lib
that handles the `/chat` upgrade). `pyproject.toml` declares
the dep correctly (`"uvicorn[standard]>=0.27"`), so a fresh
`pip install -e "./backend[dev]"` would have it — the venv
just hadn't been re-installed since the dep was added. Fixed
locally with `pip install 'uvicorn[standard]'`. `make install` installs
Android tooling only; Python dependencies come from
`.venv/bin/pip install -e "./backend[dev]" -e "./webapp[dev]"`.

## Known v0.1 limitations (carry-forward TODOs)

**Current native ARM64 acceptance:** manual provider-backed flow, the expanded
11-method connected suite, and two real paused-runtime restart/recreated-terminal
checks pass. Installed Pi 0.84.2 was confirmed, and the user confirmed browser-
local habit data survived the latest restarts. x86_64 remains a separate check. Remaining:
runtime recovery/hardening, focused UI/terminal coverage, durable chat/replay,
security/release work and provider-backed acceptance on x86_64. Historical results below are recorded evidence, not a
fresh verification.

- **Provider-backed native ARM64 build is manually accepted; broader coverage
  remains.** Pipe-backed `PiRunner` starts both real pi RPC
  processes inside Android PRoot, and Chat surfaces the expected missing-key
  response. The historical environment mapping has been replaced by shared
  Pi settings and `auth.json`. Validated agent-only apply is
  now implemented; native ARM64 manual acceptance is recorded above, while
  automated and x86_64 provider-backed coverage remain pending.
- **Prototype reload behavior is Flask's development reloader.** The generated
  app is separate on port 7778; no bespoke reload or WebSocket reload event is
  part of this prototype.
- **Security hardening is incomplete, but control authentication exists.**
  Capability checks protect control HTTP routes, embedded shell and Chat WS.
  Flask is separate on 7778 from FastAPI on 7777. Server-identity assurance and
  separate-UID credential protection are still required before distribution.
  Retiring the old `/config` route did not isolate the shared Pi auth file.
  The network-security and navigation allowlists restrict cleartext targets and
  top-level navigation; they are not authentication and do not comprehensively
  block HTTPS subresources. The middle-man now has both pi's read-only tool
  allowlist and the matching runtime event filter, but prompt/tool rules are not
  a complete sandbox; unrestricted worker authority is an explicitly accepted
  development risk (see the execution-policy decision above).
- **Settings agent apply exists; endpoint configuration is deferred.** Save
  validates and applies agents without restarting the runtime; Update models
  explicitly refreshes catalogs. Pi 0.84.2 delivery/authenticated device
  acceptance and Compose interaction tests remain pending. Ports remain fixed
  at FastAPI 7777 and Flask 7778.
- **Runtime recovery is partial.** Continuous process-liveness monitoring now
  reports immediate and post-readiness process death through Unhealthy/Retry.
  Continuous HTTP readiness now detects sustained guest-component failures or
  wedged responses after startup (three failed probes, five-second cadence,
  two-second timeout); brief failures do not replace the running UI. Accepted
  service bindings now time out after 10 seconds with a retryable error; stale
  connection callbacks are rejected. Extraction failures now show manual Retry
  without automatic looping; cancellation remains silent and Ready waits for
  completed extraction. Explicit runtime Restart UI is implemented and closes
  the current terminal session. After an earlier failed acceptance, owned
  QUIT/CONT cleanup and serialized replacement now pass two native ARM64
  PRoot-pause recovery tests, including basic fresh-terminal operation. Stop/wipe
  UI, broader startup/crash-race coverage and automatic bounded supervision
  remain unfinished. Retry still re-probes a live handle. Startup readiness requires
  `/health` to report `flask: "up"`.
- **The active Shell path has basic manual ARM64 acceptance, not focused tests.** The Android tab
  now uses Termux `TerminalView` plus a service-owned second PRoot and Python
  no-fork REPL; the former `ShellViewModel`/Cancel UI is unused. The bridge keeps
  cwd and a few built-ins, but each external line runs in a fresh `sh -c`, so it
  is not a fully persistent shell. It has no focused tests; the user reports
  the terminal working on native ARM64. The legacy HTTP endpoint remains available; its library can cancel, but
  the protocol cannot, and merged process pipes leave `stderr` empty.
- **Legacy HTTP `ShellSession` is process-global.** Complete shell expressions
  now run through `sh -c`, preserving final cwd/OLDPWD through private reporting
  files; calls are serialized. Every call still uses a fresh shell, so other
  shell state is not persistent, and callers still share one session.
- **Chat and agent sessions are process-global.** Clients share the two agent
  conversations. Bounded in-generation replay and history-gap reporting exist,
  but full chat replay and prompt deduplication do not survive runtime restart.
  Offline delivery, cancellation and network-loss behavior need device
  acceptance; durable history remains unfinished.
- **Existing native ARM64 connected suite is accepted; broader coverage remains.**
  The latest run above passed all seven current methods. The following
  September verification/QEMU results are historical, not the current suite status.
  GitHub Actions runs Python suites, scoped static checks, Android JVM tests,
  debug lint and a tracked-HEAD secret scan on PRs targeting main or manual dispatch,
  not ordinary pushes. See `docs/verification-policy.md`; remote failures are not
  fixed merely by changing triggers. `make verify` runs the same code
  checks locally. On 2026-09-29, `make verify` passed (276 Python tests plus
  Android JVM/lint); the static checks and pinned HEAD secret scan passed.
  This is not device acceptance.
  The 2-class / 6-method instrumentation APK compiles. On the ARM64 Moto G32,
  the QEMU smoke test confirms extraction and guest Python, then Pi's real RPC
  path does not emit its expected JSONL response before the 20-second smoke
  timeout; subsequent Compose methods can report `No compose hierarchies found`.
  Thus the connected suite has no current acceptance result. The latest Python suite passed
  on rerun after two transient failures, so flake diagnosis is also pending.
  The last accepted PRoot/real-pi RPC instrumentation method predates QEMU and
  the terminal.
- **Runtime publication needs a focused acceptance audit.** Only direct-native
  ARM64 and x86_64 remain supported; the builder removes legacy QEMU libraries.
  Verify atomic publication, ABI switching, rootfs/native pairing preflights and
  failure/switch coverage. Old QEMU publication tasks are superseded.
- **Distribution is unfinished.** Generated rootfs/native artifacts are
  Git-ignored and mode-specific; a fresh checkout must build them. A clean local
  QEMU-mode APK is ~410.3 MB decimal (the earlier native x86_64 package was
  ~370.6 MB); one stale incremental build grew to ~793 MB. Release
  signing/minification are unfinished, the project license
  is TBD, and PRoot/Termux/dependency license and source obligations must be
  resolved (inventory and owner decisions: `docs/release-license-audit.md`).
- **Pi uses `--no-session`.** Per-process pi session files are intentionally
  disabled, but orchestrator-level chat/task history and reconnect replay have
  not been completed across runtime restart; bounded in-generation replay exists.
- **A dependency-repository credential was historically committed.** JitPack
  authentication is unnecessary and has been removed from the current tree,
  and the credential owner reports the exposed token was revoked (2026-09-29).
  Its historical appearance remains; owner decided not to rewrite repository
  history. Pinned HEAD secret scanning is implemented; broader/full-history
  coverage needs privately reviewed handling of the revoked historical token.
- **Audit baseline:** `main` at `222a9f3`, clean before this documentation update.
  This audit did not rerun tests or perform device acceptance.
---

## Settings Compose UI test gaps (deferred from Task 4)

The SettingsScreen Compose tests were intentionally minimal — a single
string-presence assertion that the Login and Save buttons carry their
stable test tags. The following Compose assertions are deferred:

- Login + clear-model assertion (needs a fake `SettingsRepo` in the
  Compose rule; the existing JVM `RecordingSettingsRepo` already covers
  it).
- Save → validate → agent-only apply Compose assertion (needs a
  `FakeBackendApi` test util returning a known catalog; defer until
  that util exists or `SettingsViewModel` accepts an injectable
  catalog seed).
- Retry-button visibility Compose assertion (`catalogError` setter is
  private today; needs a test-only seam or a public-state rewrite).
- Provider-dropdown text input via `performTextInput` does not work
  on `ExposedDropdownMenuBox`; drive `vm.onProviderChange` from the
  test body until the dropdowns are extracted into a stable composable
  signature.

## Runtime generation restart (resolved manually, not the plan)

Two on-device bugs surfaced after the plan work landed:

1. **Crash on Settings tap.** `ProotRunner.drain` did not catch
   `InterruptedIOException` raised when `Process.destroy()` closed the
   pipes from another thread; the exception escaped the coroutine and
   killed the service process. Fixed in `4f3ab99`.
2. **Stuck on splash after Settings tap.** `RuntimeSupervisor.replaceGeneration`
   polled `Process.isAlive()` to wait for the old PRoot to die, but
   Android's `Process` API cannot reach Termux PRoot (PRoot creates its
   own process group inside the app's session). Fixed in `c51979f` by
   queueing the replacement command immediately and closing the
   stdin/stdout/stderr pipes so the drain completes via the existing
   IOException catch.

**Known trade-off:** the old PRoot may linger until its uvicorn child
exits from the closed pipe. A follow-up can walk
`/proc/<ppid>/task/<ppid>/children` to kill the actual PRoot PID
directly if this becomes a problem (memory pressure from repeated
restart cycles).

---

## Quick reference

**Run the dev stack:**
```bash
python3 -m venv .venv
.venv/bin/pip install -e "./backend[dev]" -e "./webapp[dev]"
# See docs/pi-config.md for Pi settings; never commit login files.
./backend/scripts/dev.sh   # exports the repo webapp path and starts uvicorn + Flask
# in another shell:
curl http://127.0.0.1:7777/health    # {"status":"ok","flask":"up"}
curl -X POST http://127.0.0.1:7777/shell/exec -H 'Content-Type: application/json' \
     -d '{"command": "ls --color=auto /tmp"}'
```

**Run local checks (no device):**
```bash
make verify verify-play-tools
bash scripts/tests/runtime-tools-test.sh
bash scripts/tests/apk-inventory-test.sh
(cd android && ./gradlew --no-daemon :app:testReleaseUnitTest :app:lintRelease :app:assembleDebugAndroidTest)
```

For fresh ARM64 assets use a clean, disposable worktree and the
[runtime guide](docs/build-runtime.md). Building an instrumentation APK does
not run it. Device operations require separate authorization.

**Run the Phase 3 manual demo (no real pi / API key needed):**
```bash
.venv/bin/python backend/scripts/demo_phase3.py
# streams middleman_line → worker_line → complete
```

**Worktree workflow for new phases:**
```bash
git worktree add .worktrees/<phase-name> -b feat/<phase-name>
cd .worktrees/<phase-name>
python3 -m venv .venv && .venv/bin/pip install -e "./backend[dev]" -e "./webapp[dev]"
# ... implement, test, commit ...
# when done: merge to main, remove worktree, delete branch
```
