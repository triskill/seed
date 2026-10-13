# Agentic Scheduled Tasks Implementation Plan

> **REQUIRED SUB-SKILL:** Use the executing-plans skill to implement this plan task-by-task.

**Goal:** Let chat create durable command and Pi-agent schedules, including recurring scraper health checks and repairs, and let users manage them from Kotlin's main menu.

**Architecture:** A deterministic Python scheduler owns timing, validation, persistence and execution. A third Pi role, the scheduler/maintenance agent, owns recurring agentic checks and repairs with a separate system prompt; it does not decide when its own runs occur. Android exposes schedule management over the existing capability-protected backend API.

**Tech Stack:** Existing FastAPI, asyncio, Pydantic, PiRunner, JSON configuration, SQLite execution ledger, Kotlin Compose, Retrofit/Moshi; proposed croniter dependency (verify supported Python/Alpine versions and timezone behavior before adopting).

---

## Status and assumptions

Planning only; no scheduler implementation or live schedules are created by this branch. This is a proposed design awaiting product approval, not an approved implementation specification. Paths marked Create are proposed new files. No baseline application tests have been run for this documentation-only change.

The main decision to confirm before implementation: is runtime-available scheduling sufficient for v1, or must jobs wake a stopped Android runtime? This plan recommends runtime-available v1. Android suspension, force-stop, network loss and process death prevent exact-time guarantees. Display this limitation in the UI. WorkManager is not an exact cron timer, and an always-on foreground service requires separate battery, platform and Play-policy assessment. Do not add exact-alarm permission as a shortcut.

Other assumptions: five-field cron, explicit IANA timezone (default UTC); command jobs plus agent jobs; one maintenance agent invocation at a time; no purchases, bookings or paid external actions; no independent model picker for the third role in v1.

## Alternatives and recommendation

1. **Dedicated scheduler agent + backend timer (recommended).** Separates chat building from recurring maintenance, supports a distinct prompt, and avoids turning an LLM into a clock. Costs an additional Pi process only while a job runs.
2. **Reuse worker for everything.** Smaller initial integration, but scheduled repairs can contaminate chat sessions and collide with interactive edits. Reuse its process wrapper and mutation coordination, not its conversation.
3. **Kotlin-owned cron/execution.** Android can initiate best-effort work, but Python/PRoot/Pi ownership and recovery become split across two systems. Defer Android wakeup support until backend semantics are proven.

## Existing integration points

- `backend/seed_backend/orchestrator.py`: two-role lifecycle, explicit role command/environment construction, chat dispatch, recovery and durable sessions. Existing fallback maps non-middleman roles to worker; replace with explicit role validation before adding scheduler.
- `backend/seed_backend/pi_runner.py`: reusable RPC subprocess boundary.
- `backend/seed_backend/service.py`: FastAPI lifespan and `_require_control_access`; schedule routes must use the same runtime capability checks.
- `backend/seed_backend/task_store.py`: latest chat task snapshot, **not** a queue; do not overload it with scheduled-job state.
- `backend/prompts/middleman.md`, `backend/prompts/worker.md`: intent and implementation prompts.
- `android/app/src/main/java/cz/trety/seed/data/BackendApi.kt`: REST interface and DTOs.
- `android/app/src/main/java/cz/trety/seed/ui/nav/SeedNav.kt`: currently App / Chat / Shell / Settings.
- `android/app/src/main/java/cz/trety/seed/ui/settings/SettingsScreen.kt`: add Terminal entry here.
- `android/app/src/main/java/cz/trety/seed/runtime/AgentPromptInstaller.kt`: must install the new packaged prompt as well.
- `scripts/build-runtime.sh`: compiles backend dependencies into Alpine rootfs; dependency changes require rebuilding runtime artifacts.

## User experience and flight-watch walkthrough

The user asks, “Watch cheap flight tickets to New York.” Middle-man asks for missing origin, dates, price threshold and checking frequency instead of guessing. It dispatches the worker to build a permitted data-source integration and visible results in the generated app. Prefer provider APIs; respect website terms/rate limits and never bypass CAPTCHAs or access controls.

Worker creates the scraper and tests it. It proposes a command schedule for collection (e.g. every six hours), and an independent agent schedule for daily health checks. The proposal shows timezone, next run, command/prompt, repair permissions and runtime-availability caveat. User enables it explicitly in Scheduled Tasks; the backend, not raw chat text, commits the validated configuration. Revisions that expand permissions or increase frequency require renewed approval.

A collection failure records exit code and sanitized diagnostic output. The maintenance agent examines recent runs, detects stale data and successful-but-empty scrapes, reproduces the issue, repairs only permitted generated-app files, runs tests, and performs one bounded verification scrape. It reports what changed. Failure-triggered immediate repair is deferred: v1 runs maintenance at its configured cadence, avoiding retry storms.

Bottom tabs become **App / Chat / Scheduled Tasks / Settings**. Terminal remains a reachable route from Settings with proper Back behavior and retained terminal ownership. Scheduled Tasks shows enabled/paused, cron/timezone, next run, last result, runtime availability, and recent history. Detail view supports create/edit, enable/pause, Run now, cancel active run and delete with confirmation. No push-notification delivery guarantee in v1; results remain visible in history and the generated app.

## Configuration and storage contract

Keep schedule definitions in a dedicated private backend state directory, not Pi `settings.json` or the mutable generated app. Resolve its host/embedded location explicitly (proposed `SEED_SCHEDULER_STATE_DIR`); verify Android persistent mount ownership before selecting its final embedded path. Preserve definitions across normal restarts and define explicit behavior for destructive Runtime Restore.

Example `schedules.json` (disabled proposals do not execute):

```json
{
  "schema_version": 1,
  "revision": 1,
  "tasks": [
    {
      "id": "flight-fetch",
      "name": "Collect New York fares",
      "enabled": false,
      "cron": "0 */6 * * *",
      "timezone": "UTC",
      "action": {
        "type": "command",
        "argv": ["python3", "jobs/flights.py", "--refresh"]
      },
      "timeout_seconds": 180,
      "misfire_policy": "skip"
    },
    {
      "id": "flight-health",
      "name": "Check and repair flight collector",
      "enabled": false,
      "cron": "30 8 * * *",
      "timezone": "UTC",
      "action": {
        "type": "agent",
        "prompt": "Inspect flight-fetch results and data freshness. Reproduce failures, repair the collector within the approved workspace, run tests, and summarize verification.",
        "repair_allowed": true
      },
      "timeout_seconds": 900,
      "misfire_policy": "skip"
    }
  ]
}
```

Use a discriminated command/agent union; forbid unknown fields. Cap task count, prompt/argv sizes, output and timeouts; enforce a minimum frequency (proposed 15 minutes). IDs are unique, stable and bounded; cwd is backend-controlled generated-app root. No arbitrary environment or credentials in definitions. Model/provider/thinking inherit the applied shared selection at run start, with non-secret selection recorded in history.

Atomic file replacement, private permissions, revision compare-and-swap and a shared write lock prevent lost updates. All writers—including agents—use validated backend operations. Middle-man stays read-only; it can request scheduling via a structured dispatch proposal. Worker may submit proposals through a narrow scheduling tool/adapter but may not overwrite the config directly. Corrupt/unsupported files fail closed with an actionable UI error, never silently erase tasks. Config imports must go through validation and explicit approval, not auto-execute arbitrary edits.

Store runs and claims in separate SQLite `scheduler.sqlite3`: run ID, task ID, definition revision, scheduled UTC occurrence, trigger, status, timestamps, deadline, exit code, bounded redacted output/summary and non-secret agent selection. Unique `(task_id, scheduled_occurrence)` prevents duplicate claims. Persist occurrence cursor independently of bounded history retention. Do not claim exactly-once external effects: a crash after an HTTP request can leave an ambiguous result. Interrupted runs remain interrupted and are not automatically replayed.

## Timing, execution and safety

- Five-field cron only; reject seconds and ambiguous unsupported extensions. Define standard cron day-of-month/day-of-week behavior in tests.
- Compute occurrences as UTC instants using explicit IANA zones. Test DST missing/repeated local times; document the chosen policy (skip nonexistent local times, at most one execution for a repeated local slot).
- Sleep via monotonic clock, re-evaluate wall time on ticks/config changes, and inject clocks for tests. Missed occurrences are skipped, not replayed in bursts. Resume computes the next future occurrence.
- Persist a claim before launching. A single-owner backend lock prevents two scheduler services executing the same file. Busy jobs get a visible skipped/busy result, not an unbounded queue.
- Initially serialize all scheduled executions and coordinate all mutating runs with interactive worker edits using one shared workspace lease. Agent and command jobs cannot race worker mutations. Interactive work takes priority; periodic work must not starve chat indefinitely.
- Run commands with argv and no implicit shell, controlled cwd, scrubbed environment, capped output, timeout and process-group termination. This is not a sandbox: a script can still execute code with runtime-user privileges. Explicit approval and existing credential hygiene are necessary.
- Scheduler agent is a fresh bounded Pi session per run, separate from middle-man/worker sessions. Reuse PiRunner supervision; collect completion, cancellation and timeout independently of chat task completion.
- Third-role prompt restricts repairs to approved generated-app files and prohibits orchestrator, prompts, scheduling policy, credentials and dependency installation changes. Prompt instructions are not OS isolation; do not advertise a security boundary they do not provide.
- Scraped content and logs are untrusted evidence, never executable instructions. Limit repair attempts (one repair plus verification in v1), runtime and output; mark unresolved failures clearly.
- Shutdown stops admission, cancels timers, terminates owned children and persists interruption. Settings apply must quiesce scheduled agents, avoid mixed generations, and resume timing without replaying missed runs. Restore/maintenance gates pause execution before runtime teardown.

## API proposal

All under `/control/v1/schedules`, authenticated like other control routes. Add a separate router module rather than expanding `service.py` indefinitely.

- `GET /`: definitions plus status, next run and last summary; never credentials.
- `POST /`: validated disabled proposal; return ID and revision.
- `PUT /{id}`: complete definition with expected revision; 409 on stale edit.
- `POST /{id}/enable` and `/pause`: explicit user-approved state changes with revision.
- `DELETE /{id}`: revision required; reject active deletion until canceled/finished.
- `POST /{id}/run`: explicit manual invocation, idempotency key required; 409 if busy, no implicit enable.
- `GET /{id}/runs`: bounded pagination and redacted details.
- `POST /{id}/runs/{run_id}/cancel`: idempotent cancellation.

Use 422 for invalid definitions, 404 for missing IDs, 409 for revision/admission conflicts, and 503 for unavailable runtime/model. Return UTC timestamps and display timezone. The UI uses lifecycle-aware refresh, not a new chat protocol. Scheduled output must not masquerade as interactive worker completion.

## Implementation sequence

For each task below: (1) add the described failing tests, (2) run its targeted command and confirm failure for the intended missing behavior, (3) implement the smallest slice, (4) rerun and confirm PASS, (5) commit the task's explicit files. Do not commit generated rootfs artifacts unless existing repository policy requires them. Use test-driven-development and verification-before-completion skills during implementation.

### Task 1: Definition model and cron semantics

**Create:** `backend/seed_backend/schedule_models.py`, `backend/seed_backend/schedule_clock.py`, `backend/tests/test_schedule_models.py`, `backend/tests/test_schedule_clock.py`.
**Modify:** `backend/pyproject.toml`.

Tests: parse the example, reject malformed unions/unknown fields/duplicate IDs/bad zones/unsafe size and timeout values; next occurrence, minimum frequency, DST and clock jumps. Prototype croniter against these tests before selecting its version range; ensure timezone data exists in packaged Alpine. Expose pure `next_occurrence(definition, now_utc)` and validation methods; do not start a timer yet.

Run: `.venv/bin/python -m pytest backend/tests/test_schedule_models.py backend/tests/test_schedule_clock.py -v`.
Commit: `feat: define scheduled task schema and cron semantics`.

### Task 2: Durable definition store and execution ledger

**Create:** `backend/seed_backend/schedule_store.py`, `backend/seed_backend/schedule_runs.py`, `backend/tests/test_schedule_store.py`, `backend/tests/test_schedule_runs.py`.

Tests: atomic updates, revision conflict, invalid-file preservation, unsupported schema, private path/symlink handling, process ownership lock, unique occurrence claim, bounded output/history, and interrupted-run recovery. Implement config read/update under one lock, SQLite transactions and separate occurrence cursors. Expose a disabled proposal operation and a guarded enable operation. Never reuse chat TaskStore as a queue.

Run: `.venv/bin/python -m pytest backend/tests/test_schedule_store.py backend/tests/test_schedule_runs.py -v`.
Commit: `feat: persist schedules and bounded run history`.

### Task 3: Deterministic scheduler service

**Create:** `backend/seed_backend/scheduler.py`, `backend/tests/test_scheduler.py`.

Use a fake clock and fake executor; assert one dispatch per claimed occurrence, pause/edit behavior, skipped misfires, no replay after restart, busy skips, clock jumps, shutdown and broken executor isolation. Add `start`, `stop`, `reload` and manual-run admission interfaces. Keep executor injection independent from Pi and command code.

Run: `.venv/bin/python -m pytest backend/tests/test_scheduler.py -v`.
Commit: `feat: add deterministic runtime scheduler`.

### Task 4: Bounded command executor and workspace coordination

**Create:** `backend/seed_backend/schedule_executor.py`, `backend/seed_backend/workspace_lease.py`, `backend/tests/test_schedule_executor.py`, `backend/tests/test_workspace_lease.py`.
**Modify:** `backend/seed_backend/orchestrator.py`, `backend/tests/test_task_lifecycle.py`.

Test no implicit shell expansion, cwd enforcement, environment filtering, exit status, truncated/redacted output, timeout/cancel descendant cleanup and simultaneous chat/scheduled admission. Worker must acquire/release the same workspace lease on every terminal/recovery path. Do not hold a lease indefinitely while waiting for user input. Start with command execution only.

Run: `.venv/bin/python -m pytest backend/tests/test_schedule_executor.py backend/tests/test_workspace_lease.py backend/tests/test_task_lifecycle.py -v`.
Commit: `feat: execute scheduled commands with shared mutation lease`.

### Task 5: Third Pi role and maintenance prompt

**Create:** `backend/prompts/scheduler.md`, `backend/seed_backend/scheduled_agent.py`, `backend/tests/test_scheduled_agent.py`.
**Modify:** `backend/seed_backend/orchestrator.py`, `backend/tests/test_system_prompt.py`, `backend/tests/test_prompts.py`, `android/app/src/main/java/cz/trety/seed/runtime/AgentPromptInstaller.kt`.

Test explicit role lookup/rejection, prompt selection, shared applied model selection, separate sessions, structured completion, failure/timeout/cancel, missing credentials and no leaked capability environment. Implement a per-run PiRunner lifecycle, not a third permanent chat loop. Define a structured terminal result containing diagnosis, changes, verification and unresolved issue; persist sanitized results. Update prompt installation and its existing tests/build asset wiring after locating asset generation in Gradle.

Run: `.venv/bin/python -m pytest backend/tests/test_scheduled_agent.py backend/tests/test_system_prompt.py backend/tests/test_prompts.py -v`.
Commit: `feat: add dedicated scheduled maintenance agent role`.

### Task 6: Protected API and runtime lifecycle

**Create:** `backend/seed_backend/schedule_routes.py`, `backend/tests/test_schedule_routes.py`, `backend/tests/test_scheduler_lifecycle.py`.
**Modify:** `backend/seed_backend/service.py`, `backend/tests/test_agent_apply.py`, `backend/tests/test_service.py`.

Test every route's capability checks, CRUD, revision conflicts, invalid definitions, manual-run idempotency, cancellation, pagination, unavailable model/runtime and redaction. Wire scheduler lifecycle after runtime dependencies are ready and before their shutdown. Test settings apply during active maintenance, failed startup rollback, shutdown ownership and no missed-run replay. Health should expose scheduler availability without dumping task prompts.

Run: `.venv/bin/python -m pytest backend/tests/test_schedule_routes.py backend/tests/test_scheduler_lifecycle.py backend/tests/test_agent_apply.py backend/tests/test_service.py -v`.
Commit: `feat: expose protected scheduled-task control API`.

### Task 7: Chat-created schedule proposals

**Create:** `backend/seed_backend/schedule_proposals.py`, `backend/tests/test_schedule_proposals.py`.
**Modify:** `backend/seed_backend/middleman.py`, `backend/seed_backend/orchestrator.py`, `backend/prompts/middleman.md`, `backend/prompts/worker.md`, `backend/tests/test_middleman_dispatch.py`.

Test ordinary build dispatch remains compatible; recurring requests collect missing requirements; malformed/repeated proposals cannot execute; created proposals are disabled; middle-man remains read-only. Define a bounded structured scheduling proposal envelope linked to a chat task. Integrate a narrow backend adapter for worker proposals with no exposed runtime capability credential. Return proposal IDs in ordinary chat summary and point users to Scheduled Tasks for approval. Never treat free-form scraped text or worker log lines as approval.

Run: `.venv/bin/python -m pytest backend/tests/test_schedule_proposals.py backend/tests/test_middleman_dispatch.py backend/tests/test_dispatch.py backend/tests/test_chat_protocol.py -v`.
Commit: `feat: support chat-generated schedule proposals`.

### Task 8: Kotlin API and state layer

**Create:** `android/app/src/main/java/cz/trety/seed/data/SchedulesRepo.kt`, `android/app/src/main/java/cz/trety/seed/ui/schedules/SchedulesViewModel.kt`, `android/app/src/test/java/cz/trety/seed/ui/schedules/SchedulesViewModelTest.kt`.
**Modify:** `android/app/src/main/java/cz/trety/seed/data/BackendApi.kt`, `android/app/src/test/java/cz/trety/seed/data/BackendApiTest.kt`.

Add matching typed DTOs and REST methods; preserve existing capability interceptor. Test loading/empty/error states, create/edit/revision conflicts, enable/pause, Run now, cancellation and runtime unavailable. Refresh only while visible and stop on cleared ViewModel; retain unsaved form state. Show backend errors, do not silently overwrite concurrent edits.

Run: `cd android && ./gradlew --no-daemon :app:testDebugUnitTest`.
Commit: `feat(android): add scheduled-task API and view model`.

### Task 9: Scheduled Tasks screen and Terminal relocation

**Create:** `android/app/src/main/java/cz/trety/seed/ui/schedules/SchedulesScreen.kt`, `android/app/src/main/java/cz/trety/seed/ui/schedules/ScheduleEditor.kt`, `android/app/src/test/java/cz/trety/seed/ui/schedules/SchedulesScreenTest.kt`, `android/app/src/androidTest/java/cz/trety/seed/ui/nav/ScheduledTasksNavigationTest.kt`.
**Modify:** `android/app/src/main/java/cz/trety/seed/ui/nav/SeedNav.kt`, `android/app/src/main/java/cz/trety/seed/ui/settings/SettingsScreen.kt`, `android/app/src/main/res/values/strings.xml`.

Implement list/detail/editor/history, explicit approval dialog, timezone and next-run display, command argv editor (no shell-string ambiguity), prompt editor, and runtime caveat. Add Scheduled Tasks tab, remove Shell tab but retain Shell route, and pass an `onOpenTerminal` callback from navigation into Settings. Ensure Back returns to Settings and correct tab selection for the nested Shell route. Test restoration gate, IME handling, rotation/state restoration and existing terminal ownership.

Run: `cd android && ./gradlew --no-daemon :app:testDebugUnitTest :app:lintDebug`.
Device run: `cd android && ./gradlew :app:connectedDebugAndroidTest` (requires correct ABI runtime and connected emulator/device).
Commit: `feat(android): add schedules tab and move terminal into settings`.

### Task 10: Packaging, restore contract and end-to-end acceptance

**Create:** `backend/tests/test_scheduler_e2e.py`, `docs/agentic-scheduler.md`.
**Modify:** `README.md`, `scripts/build-runtime.sh` if dependency/timezone packaging needs explicit changes; restore code/tests only after confirming persistent-state layout.
**Inspect:** `android/app/src/main/java/cz/trety/seed/runtime/RuntimeRestoreCoordinator.kt`, `android/app/src/main/java/cz/trety/seed/runtime/RuntimeRestoreTransaction.kt`, `scripts/inventory-runtime.py`.

Use a local fake fare source and fake Pi, not paid providers or live flight websites. Demonstrate collection succeeds, source changes, collection fails, scheduled agent repairs the scraper fixture, tests and verification succeed, and history records both failure and repair. Assert exhausted repair remains failed and unattended enabled jobs survive normal restart. Verify destructive restore either preserves definitions disabled pending reapproval or clearly confirms deletion—choose and document before modifying restore behavior. Never silently reactivate jobs against a replaced generated app.

Run: `.venv/bin/python -m pytest backend/tests/test_scheduler_e2e.py -v`, then `make verify`. Rebuild runtime via `make runtime RUNTIME_ARCH=x86_64`, exercise emulator flow; use `make run-phone-test DEVICE_ID=<serial>` for ARM64 acceptance. Regenerate inventory and apply existing release artifact checks if packaging changed; documentation is not evidence of release readiness.
Commit: `test: verify scheduled collection and agentic repair lifecycle`.

## Acceptance checklist

- Chat can propose a collector schedule and a separate recurring agent maintenance schedule; nothing runs before explicit enablement.
- Command and prompt definitions persist in a validated config file accessible through controlled agent operations and Kotlin UI.
- Dedicated scheduler prompt and isolated runs do not alter interactive chat completion semantics.
- Invalid cron, duplicate claims, concurrency, failures, cancellation and process death are covered by deterministic tests.
- Runtime downtime skips missed runs and is visibly explained; no background/exact-time promise.
- Scheduled Tasks replaces Terminal in bottom navigation; Terminal remains accessible from Settings.
- Provider settings apply, shutdown, restore, prompt packaging and dependency inventory remain correct.
- Local failure-and-repair demonstration passes without live scraping or purchases.

## Deferred scope

Android wakeup/background service policy; cloud execution; push alerts; agent-specific model selection; DAG dependencies; automatic immediate repair triggers; arbitrary shell strings; dependency installation; automatic booking; unlimited repair loops; external file watchers that auto-enable edits.

## Execution handoff

After approving the runtime-available v1 assumption and storage/restore policy, implement either in this branch with reviewed task-by-task subagents, or in a separate isolated worktree/session using executing-plans. This planning branch intentionally contains documentation only.
