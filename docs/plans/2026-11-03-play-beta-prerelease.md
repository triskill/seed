# Google Play Beta Pre-release Implementation Plan

**Date:** 2026-11-03

**Branch:** `play-beta-prerelease`, based on `main` at `264f03a`

**Status 2026-12-23:** Local [preflight](../reports/2026-12-23-play-preflight.md)
complete at `a3e9a74`; **hold upload**. Internal testing first; no Play account
exists. Keep unrestricted agents, continuous hosting and `GPL-3.0-only`.
Protected credentials are required but not deployed.

**Next (2026-12-26):** Phase 1a [session ownership](../reports/2026-12-25-inference-ownership.md)
and [guest delivery](../reports/2026-12-25-protected-guest-delivery.md) passed host checks.
[Verified binding](../reports/2026-12-26-verified-companion-binding.md) is disposable-only.
Implement [previous-worker retirement](2026-12-26-inference-worker-retirement.md). The
[PRoot handoff](2026-12-25-protected-guest-delivery.md) and other cross-UID device
gates still require separate approval.
Phase 2 shutdown foundations can proceed independently of Play correspondence.
Agree on companion process ownership before wiring Stop. The [managed Pi change](../reports/2026-12-23-pi-rpc-package-resolution.md)
is verified in a rebuilt guest, not on existing devices.
No device, credential migration, signing or upload authorization is implied.

## Goal and baseline

Close the implementation and acceptance gaps before submitting Seed
(`cz.trety.seed`) for Google Play beta distribution. Use **Internal testing** as
the conservative, reversible first-track decision. Public Open testing is a later
goal after any applicable Closed testing and access approval. No Play developer
account exists yet; this blocks upload, not local engineering. Beta status does
not waive policy, privacy, licensing or platform requirements.

The December preflight supersedes the October test counts and missing-helper
finding for its rebuilt ARM64 image only. It is not signed/new-package device
acceptance. Use the linked report for artifact hashes, measurements and checks.

Primary inputs:

- [Public beta audit](../reports/2026-10-12-public-beta-audit.md)
- [Readiness gates](../release/google-play-readiness.md)
- [Owner checklist](../release/google-play-human-tasks.md)
- [Foreground-service design review](../reports/2026-10-12-foreground-service.md)
- [Security review](../reports/2026-10-12-security-review.md)
- [Licensing gaps](../reports/2026-10-12-license-gap.md)
- [Device acceptance sheet](../release/google-play-device-acceptance.md)

This plan continues the earlier preparation plans. Do not redo completed SDK,
JNI alignment or artifact-tool work without evidence of a regression.

## Scope and safety

- Local implementation was authorized by the owner on 2026-11-04. This does not
  authorize signing, uploads, account changes, paid infrastructure, credential
  migration or phone operations. Obtain approval before those actions.
- Preserve the pre-existing local change to
  `android/app/src/main/assets/linux/seed_version.json`; do not stage, overwrite
  or commit it as part of this plan. Do not commit generated binaries or secrets.
- Keep the accepted unrestricted-agent architecture unless the owner explicitly
  approves a different Play variant. PRoot is not a credential/security sandbox.
- Never uninstall or clear `com.seed.app`. It is a separate package; no migration
  to `cz.trety.seed` exists. Use disposable data for destructive acceptance.
- Restore preserves only its documented boundary. It is not backup, secure erase,
  credential revocation or protection against disclosure.
- Rebuilding runtime assets must be an explicit later task with pinned inputs,
  refreshed provenance and approval. Source-only patches do not update every
  packaged guest dependency.
- Do not invent policy approval, URLs, legal terms, retention periods, provider
  guarantees, report infrastructure, service types, timeout constants or account
  eligibility. Recheck official policy and Console requirements before submission.

## Owner decisions and remaining questions

Owner feedback recorded on 2026-11-03. Recommendations are not approvals.

| ID | Decision / remaining question | Blocks |
| --- | --- | --- |
| D1 | **Confirmed:** keep unrestricted agent execution. No restricted Play variant is authorized. Establish eligibility for this design; if incompatible, return to the owner about distribution rather than silently limiting freedom. | Play eligibility |
| D2 | **Provisional decision delegated by owner:** Internal testing first; account does not exist yet. Account creation, account type/verification and later Closed/Open access are owner actions before upload, not blockers to local implementation. | Upload and testing schedule |
| D3 | **Confirmed product requirement:** runtime should remain running in the background, not stop merely because the UI is backgrounded. Android may still terminate it; unconditional always-on execution cannot be guaranteed. Supported service type, restart behavior and power constraints require investigation. Explicit user/system Stop must still be respected. | Feasible lifecycle design and service eligibility |
| D4 | **Confirmed constraint:** this is a one-person project. No staffed moderation team or existing reporting service is assumed. Propose a minimal reporting receiver and owner-operated review workflow, including effort/cost, for approval. Provider/safeguard scope, payload and retention remain unresolved. | AI safety and reporting implementation |
| D5 | **Confirmed domain:** `trety.cz` may host future documentation and privacy/support information. No specific path, hosted page, report endpoint or mailbox is assumed live. Legal identity/contact, audience/countries and retention/deletion remain to be finalized before publication. | Live policy/disclosures and Console answers |
| D6 | **Confirmed:** exact GPLv3, recorded as `GPL-3.0-only`, not or-later. Add the verbatim GPLv3 text and project declaration. Source/notice hosting still needs a concrete delivery plan; third-party terms remain unchanged. | Matching-source and third-party notice delivery |
| D7 | **Pending publication setup:** owner-controlled upload-key custody and Play Console access when the account is created; authorize signed builds/device tests/rollout separately. Android sandboxing does not replace release signing. | Signing and upload |
| D8 | **Confirmed requirement:** finish the prior provider-credential protection work without limiting agent shell/tool freedom. Inspect `plan/provider-key-isolation`, reuse reviewed foundations and complete the real UID boundary before claiming protection. Integration approach follows branch review; no blind merge or automatic key migration. | Credential-isolation implementation and release acceptance |

### Security boundary and background-runtime meaning

Keep unrestricted shell/tools and generated-app execution. Credential separation
is not a restriction on that freedom: the previous design puts execution in a
companion Android UID while the original trusted app retains provider credentials
and brokers authorized inference. Same-UID encryption alone does not provide this
boundary. Until protected cutover is complete, current agents/generated code can
access credentials available to Seed's UID. Even after cutover, agents can transmit
their accessible workspace/context and consume granted inference; do not promise
complete data isolation or a guaranteed money cap. Document both states honestly.

For D3, design for sustained background availability where Android permits it,
with a truthful foreground notification when required. Do not promise guaranteed
uptime, bypass force-stop, override explicit Stop or assume automatic restart is
permitted in every state. Evaluate restart semantics against the continuous-run
requirement and Android rules before changing startup behavior. Do not substitute
short-lived scheduled jobs for the requested persistent runtime without approval.

Account-dependent testing can start in parallel with engineering once a suitable
closed-test build is available. For qualifying newer personal accounts, budget
12 continuously opted-in testers for 14 days and a subsequent access application;
this is conditional on the actual account, not a universal or automatic approval.

## Implementation sequence

### Phase 0 — Confirm scope and establish a fresh baseline

**Files:** this plan; existing readiness/decision documents as needed.

- [x] Record D1/D3/D8 requirements, D6 license and provisional track. Branch
  foundations are integrated; policy eligibility and cutover remain separate.
- [x] Review official executable-code, AI, foreground-service, privacy, target API,
  16 KB and testing guidance. See [December readiness](../release/google-play-readiness.md).
  Recheck before submission; this is not Google approval.
- [x] Capture branch/commit and existing dirty files. Initial `make verify` passed
  before integration (310 Python). Post-integration broker checkpoint passed
  `make verify` (320 Python; 438 app, 9 contract, 7 core JVM; debug lint), JS and
  release-tool fixtures. See [checkpoint](../reports/2026-11-04-prerelease-broker-checkpoint.md)
  for exact results/failures; release/signed/device gates are not implied complete.
- [ ] Agree on a supported beta device/provider matrix and what beta limitations
  will be disclosed. Do not promise compatibility from an unsigned build alone.

**Exit:** confirmed local implementation scope, accountable owners, recorded
baseline and visible gates. Missing publication contacts/account do not prevent
independent local work. If distribution must change after eligibility review,
return to the owner and revise the Play-specific work rather than claim clearance.

### Phase 1 — Resolve executable-code distribution eligibility

**Depends on:** D1.

**Likely files:** runtime builder, pinned Pi sources/patches, worker/tool policy,
release decision and provenance documents; exact edits follow the chosen design.

- [x] Trace the original Pi helper downloader, shell/package installation,
  self-update and backend mutation paths. Model-catalog JSON is distinct.
- [x] Bundle pinned `rg`/`fd`, remove the missing-helper fallback, add regressions
  and rebuild/inspect the isolated ARM64 guest and unsigned artifacts (`a3e9a74`).
- [x] Compare Acode's bundled store bootstrap and post-install `apk` setup. Reproduce
  Pi's separate missing-package resolver calls with synthetic npm/Git settings.
- [x] Implement the [RPC plan](2026-12-23-pi-rpc-package-resolution.md) for missing
  configured packages during startup/reload. Test synthetic retained settings,
  explicit install controls and actual rebuilt modules in unsigned artifacts.
- [ ] Verify which Pi files are active on device after upgrade and preserving
  Restore. The Android runner patch alone cannot update an older guest CLI.
- [ ] Document the final distribution design. Ask about manual and AI-driven native
  installs, automatic reinstalls, backend changes and idle hosting separately.
  Another app's listing and support guidance are not final approval.
- [ ] Assess the unrestricted design without adding execution restrictions. If
  eligibility cannot be substantiated, report the conflict and ask the owner about
  distribution. A restricted variant is outside the approved scope.
- [ ] Verify the chosen design in the actual packaged runtime and final artifact,
  not only host code. Update listing/privacy claims to match the result.

**Exit:** documented, substantiated release design; approved boundaries implemented
where required; unresolved eligibility remains a publication blocker.

### Phase 1a — Finish provider-credential isolation without limiting agents

**Depends on:** D8 and review of `plan/provider-key-isolation`; integrate before
final lifecycle, privacy and signed acceptance. This is an added release workstream,
not proof that the historical seven gates already included completed protection.

**Integrated foundations:** `plan/provider-key-isolation` at `e8bf481` was reviewed
and merged without conflicts as `4fd0a3d`. Its [master plan](2026-10-20-provider-key-isolation.md),
[remaining work](2026-10-21-provider-isolation-remaining.md), native vault and broker
IPC/kernel reports are now in this checkout. Production endpoints remain
unavailable; no Settings/credential migration or protected runtime was activated.

- [x] Reconcile the older agent-freedom decision: companion UID separation for
  credentials is required; unrestricted shell/tools remain accepted. No current
  protection claim is made. See the [updated decision](../decisions/agent-freedom-and-runtime-recovery.md).
- [x] Review/divergence-check and integrate the feature branch foundations. No
  changed-file overlap with the pre-release documents or user runtime metadata;
  independent review found no integration blocker. Host-tested foundations do
  not establish deployed key isolation.
- [x] Fix preactivation broker number precision and SSE completion against
  host regressions; independent review and full local verification passed. Exact
  numeric values are preserved, first fully framed DONE is terminal without HTTP
  EOF, and existing timeout constants are unchanged. This does not activate IPC.
- [x] Add an inactive server-owned inference transport, opt-in authenticated Binder
  dispatch and separate inference limits. No production service or grant is active.
- [ ] Verify actual cross-UID caller/signing identity, owner death, failed replies,
  deadline and network cancellation on isolated devices. Decide session reopening,
  supported Android versions and remaining schema/keepalive limitations before
  activation. Continuous hosting does not imply unbounded individual requests.
- [x] Build the two disposable debug targets, compile instrumentation and test
  pinned Pi 0.84.2 control, synthetic tools, usage, errors, aborts and a native
  broker text round trip on the host. No provider or device acceptance implied.
- [x] Implement the dormant socket bridge, bounded relay, synthetic catalog and
  protected Pi role launch. Test the real CLI through Kotlin on the host and
  compile the disposable client socket/Binder test. No production activation.
- [x] Add a read-only approval transaction and native one-model session owner;
  verify ledger revocation and explicit replacement on host. Only disposable
  fixtures auto-approve, and only for a synthetic loopback upstream.
- [x] Package only the dormant provider modules and verify the actual guest,
  test stable directory lifetime and compile the disposable PRoot handoff probe.
- [x] Verify installed identities, callback races and session publication on the
  host and compile the managed disposable binding. No production service activation.
- [ ] Verify PRoot directory mapping and previous-worker exit, compose the real
  service binding and trusted user approval with cumulative budgets, and prove
  replacement, cancellation and no upstream credentials on device. Prior plan starts protected
  support with OpenRouter; do not silently remove other providers or claim their
  keys are protected. Confirm final provider scope before product cutover.
- [ ] Move **all** backend/Python/Pi/terminal/generated-app execution to the companion
  UID. Keep vault, native consent, Settings and inference authorization in the
  trusted original app. Never put upstream keys in guest auth.json, environment,
  argv, response events, logs or a same-UID fallback after protected activation.
- [ ] Coordinate Settings, broker readiness, companion launch, Restore and migration
  as one fail-closed cutover. Preserve workspace and existing configured installs;
  freeze legacy execution and confirm process exit before importing keys. Establish
  durable import/crash recovery before removing old copies. Recommend key rotation;
  neither removal nor migration undoes past exposure or guarantees flash erasure.
- [ ] Test with synthetic secrets and separate test packages. Do not run destructive
  instrumentation, uninstall/clear configured personal packages, inspect live keys
  or initiate paid inference without explicit approval. Complete physical-device
  adversarial separate-UID and transport tests; host tests are insufficient.
- [ ] Verify execution UID cannot read/administer the vault, redirect authorization
  or bypass inference grants, while ordinary tools/shell/PTY/generated apps work.
  Independently review the complete boundary, not encryption alone.
- [ ] Verify companion distribution, package version compatibility, actual installed
  signing identity/rotation and installation/update failure handling through Play.
  Two APKs are not automatically delivered together by one AAB. Resolve the install
  path before release; never silently fall back to trusted-UID execution.

**Exit:** integrated protected execution with functional and adversarial device
acceptance, safe migration and a verified distribution path. Update the historical
security conclusions and data-flow drafts only after this evidence exists. If
Android/Play delivery conflicts with the design, return to the owner rather than
claim protection or remove required freedom.

### Phase 2 — Implement safe runtime Stop, timeout and explicit Start

**Depends on:** D3 and the Phase 1a execution-UID/lifecycle contract; use the
existing shutdown review as the detailed design input. Foundations may proceed
in parallel, but final ownership must cover trusted and companion processes.

**Likely files:** `RuntimeService.kt`, `RuntimeBinder.kt`, runtime ownership and
maintenance/Restore classes, startup UI, notification strings and focused tests.

- [ ] Choose a supported continuous-background lifecycle and suitable service
  type/declaration. [Official-source review](../reports/2026-11-04-continuous-runtime-policy.md)
  confirms `dataSync` cannot support indefinite background hosting; `specialUse`
  needs a genuine ongoing-task justification and Play review. Manifest unchanged.
  Backgrounding the UI must not itself trigger Stop. Document unavoidable OS
  termination and permitted restart behavior. If Android/Play cannot support the
  requirement, report the conflict before implementation; no relabeling workaround.
- [x] Implement the factory admission/confirmation prerequisite: prompt freeze,
  lock wait included in the confirmation budget, retained pending/failed ownership,
  and nonblocking rejected resume. See [factory report](../reports/2026-11-05-factory-shutdown-prerequisite.md).
  This is not complete safe Stop or a whole-runtime deadline.
- [ ] Add a small testable shutdown controller with process-retained state and
  ownership. Represent stopping, unconfirmed exit and confirmed stop truthfully.
- [ ] Route binder Stop, notification Stop and API timeout into the same path.
  Freeze writer/launch/terminal admission immediately and coordinate with Restore
  so a stale resume cannot reopen admission or launch another generation.
- [ ] Release foreground lifecycle promptly, independently of guest cleanup.
  Cleanup must survive service-scope cancellation and not depend on `onDestroy()`.
  Remove automatic sticky/bind-triggered relaunch after an explicit stop.
- [ ] Confirm owned backend, failed-launch and terminal exit off Main under one
  overall attempt budget, including blocked handshakes and admitted work. Retain
  uncertain owners; do not use guessed PIDs or tracer-only kill as proof of exit.
  Select any new production deadline explicitly and explain its rationale.
- [ ] Expose explicit Start after confirmed stop. While cleanup is unconfirmed,
  Start may retry confirmation but must not start a replacement. Normal Stop
  must not require destructive Restore or force-stop to recover.
- [ ] Write behavioral tests first: idempotence, Stop/Restore races, queued starts,
  bound/unbound lifecycle, blocked launches, partial cleanup, service recreation,
  stale callbacks, retained ownership and explicit recovery. Independently review
  ownership and cancellation before accepting the change.
- [ ] Test actual API 35/36 timeout and user Stop with active backend/terminal,
  no orphan/relaunch and preserved disposable files. Treat system task-manager
  Stop and process death as separate acceptance scenarios.

**Exit:** reviewed implementation, passing focused regressions and real platform
lifecycle evidence; separate service-type eligibility/declaration also resolved.

### Phase 3 — Add AI safeguards and real in-app reporting

**Depends on:** D4 and the supported provider/product scope.

**Likely files:** Chat message UI/view model, Android API DTOs, backend report
handling, approved report service and privacy documents. Service location is TBD.

- [ ] Define harmful-content handling for both conversation and generated apps,
  including unsafe requests, provider errors and unsupported safety guarantees.
  Document supported provider controls and the limits of unrestricted generation.
- [ ] Add in-app flag/report controls with a user-reviewed minimal payload.
  Exclude credentials, full logs, photos and location by default; disclose any
  optional attachments before transmission. Do not alter content silently.
- [ ] Deliver to the approved HTTPS receiver with clear sending/success/failure
  states. A local flag, external email link or mocked endpoint is not delivery.
- [ ] Propose a minimal owner-operated report review workflow, with actual
  workload, retention/deletion and any hosting cost, before building infrastructure.
  One-person operation does not itself waive reporting/safeguard obligations. Avoid
  mandatory new Seed accounts unless explicitly approved as a product requirement.
- [ ] Test redaction, consent, offline/failure/retry behavior and duplicate handling
  where needed. Verify end-to-end receipt and review with synthetic reports.
- [ ] Test representative disallowed requests and safe handling without claiming
  universal model safety. Update the listing and reviewer instructions honestly.

**Exit:** functioning in-app reporting, actual review workflow and evidence of
harmful-content handling for the supported beta configuration.

### Phase 4 — Finalize privacy, disclosure and data-handling UI

**Depends on:** D5 and settled execution/reporting/provider flows.

**Likely files:** Settings UI/resources, privacy/Data Safety drafts and listing.

- [x] Add local data-use and plaintext credential warnings, Chat first-send
  agreement per visit and capability-transfer warnings. Device behavior, final
  policy link and verified release flows remain outstanding.
- [ ] Trace final release traffic: inference providers, pi.dev catalog, helper/
  update endpoints, reporting, telemetry and generated-code flows. Do not infer
  collection from dependencies alone or absence of collection from local storage.
- [ ] Confirm local and provider-side retention/deletion behavior. Reconcile final
  protected credential storage and migration with any legacy raw-key exposure;
  explain supported provider scope, session persistence, no automatic Android
  backup/transfer and Restore limits. Do not promise remote deletion on uninstall.
- [ ] Prepare documentation/privacy hosting under owner-approved `trety.cz`; select
  final paths and publish only after content/contact approval. No URL is considered
  live until verified. Expose the final HTTPS policy link inside the app. Add required
  prominent disclosure/consent before unexpected
  sensitive collection; native capability consent is not blanket upload consent.
- [ ] Implement any agreed local credential/session deletion controls or document
  the actual supported process. Add remote account-deletion requirements only if
  the final product creates accounts and the applicable policy requires them.
- [ ] Verify deny/allow/revoke, approximate location, camera cancellation, report
  payloads and secret-free release diagnostics. Refresh Data Safety answers for
  actual off-device flows; obtain owner approval rather than submitting drafts.

**Exit:** approved live policy, tested in-app access/disclosures, verified data
flows and matching Console answers. Review BYOK/paid-service policy conditionally;
this plan does not introduce billing or assume a billing exemption.

### Phase 5 — Complete license notices and corresponding-source delivery

**Depends on:** D6 and finalized dependency/runtime inputs.

**Likely files:** project `LICENSE`/metadata, `third_party/notices/`, release
inventory/source manifest and an in-app or accompanying readable notice page.

- [x] Record owner-approved `GPL-3.0-only`, add verbatim GPLv3 `LICENSE` and
  update the README project declaration. This does not complete third-party/source
  obligations. Add per-file SPDX metadata only where ownership/scope is verified;
  do not apply project terms indiscriminately to third-party files.
- [x] Ship five selected offline notices with byte checks in unsigned APK/AAB.
  See the [dependency inventory](../release/dependency-inventory.md) for gaps.
- [ ] Obtain exact notices, source, historical recipes and patches for shipped
  PRoot/loader, talloc, android-shmem, rebuilt Termux JNI and covered guest packages.
  Resolve ambiguous terms from the actual package, not current upstream HEAD.
- [ ] Preserve applicable license/NOTICE files and source obligations for resolved
  Android, Python, npm and Alpine payloads, including vendored components.
- [ ] Produce an artifact-specific component/version/hash/ABI/source index and
  corresponding source/build modifications. Publish the approved delivery method
  and test access; generic upstream links alone are not matching-source evidence.
- [ ] Verify final delivered APKs actually include or accompany required notices;
  an intermediary AAR or metadata inventory alone is not proof of notice delivery.

**Exit:** exact project terms, reviewed third-party obligations and accessible
notices/source matching the final release inputs and binaries.

### Phase 6 — Integrate, sign and accept the release candidate

**Depends on:** Phases 1–5 including 1a, D7 and owner-authorized devices/Console
operations. First track is provisionally Internal; no account exists yet.

**Files:** existing build/check scripts only if needed; acceptance and release reports.

- [ ] Run full local verification and inspect actual fresh ARM64 APK/AAB assets,
  native alignment, runtime pairing, notices and privacy resources. Refresh hashes,
  package inventories and delivery-size measurements after the final changes.
- [ ] Confirm permanent `cz.trety.seed` identity and upload version. Use Play App
  Signing and owner-controlled upload-key custody; no keystores/passwords in Git,
  chat or reports. Keep the existing unsigned development lane usable.
- [ ] With explicit approval, upload to the selected test track and use the
  Play-delivered signed artifact for acceptance. Raw AAB size is not delivery size.
- [ ] Complete the linked device sheet on ARM64 Android 15/16, including a true
  16 KB-page environment (`PAGE_SIZE=16384`). Test PRoot/guest/Pi/PTY operation,
  providers, generated app, permissions, offline paths, rotation/recreation,
  Stop/timeout/Start, reporting, Restore and signed update preservation.
- [ ] Preserve the old package and use disposable test credentials/data. Historical
  4 KB/debug/old-package tests do not substitute for this acceptance. ELF alignment
  is positive evidence, not proof of functional 16 KB support or a known failure.
- [ ] Review Play pre-launch findings, device compatibility and delivery size.
  Fix failures; rebuild/re-sign/retest affected paths. Never waive unrun tests as pass.

**Exit:** fingerprinted signed candidate, complete acceptance evidence, no unresolved
release-critical findings and owner approval to proceed to publication preparation.

### Phase 7 — Owner publication handoff

- [ ] Owner creates a Play developer account and completes applicable identity/
  contact verification. Use Internal testing first; account absence does not block
  local work. Before later Open testing, complete any required qualifying Closed
  test/access application. Engineering does not shorten tester continuity rules.
- [x] Prepare [draft graphics and regeneration instructions](../release/graphics/README.md).
- [ ] Approve icon, feature graphic, genuine release screenshots, description,
  support details, countries/audience, content rating, Data Safety, App access and
  foreground-service declarations/video as requested by Console.
- [ ] Give reviewers working limited provider test access through private Console
  instructions; do not require personal keys or payment to test the core flow.
- [ ] Confirm final policy/licensing/signing/device evidence against the exact AAB.
  Recheck official requirements and obtain explicit owner authorization for upload
  and rollout. Select the intended test track, not Production by accident.
- [ ] Verify opt-in/install with a separate tester, monitor reports/crashes and
  document a halt/fix/new-build response for serious issues.

**Exit:** owner-authorized beta available on the intended track after applicable
Google review. This is the publication completion point, not a passing local build.

## Verification commands and evidence

Use the project's own environment. Start with focused red/green tests for each
behavioral change, then run the applicable integration checks:

```sh
make verify-python verify-python-static
make verify-play-tools
bash scripts/tests/apk-inventory-test.sh
bash scripts/tests/runtime-tools-test.sh
cd android
./gradlew :app:testDebugUnitTest :app:testReleaseUnitTest :app:lintDebug :app:lintRelease :app:assembleDebug :app:assembleRelease :app:assembleDebugAndroidTest --console=plain
cd ..
make release-check
make check-play-artifact PLAY_ARTIFACT=android/app/build/outputs/apk/release/app-release-unsigned.apk PLAY_ABI=arm64-v8a
git diff --check
```

The commands do not authorize runtime generation or devices. Confirm current
runtime metadata pairs ARM64 inputs before the release checks; inspect Makefile
parameters if interfaces change. Instrumentation compilation is not execution.
Signed build commands depend on the owner-only signing handoff; do not invent
secret-handling commands here. Remote CI must be observed separately from local
passes, following the repository verification policy.

For each phase, record: source commit, exact commands/results, changed constants
and rationale, artifact/runtime hashes where applicable, device/API/page size,
remaining blockers and owner decisions. Reports must contain no secrets or user
content. Use small reviewable commits by phase; do not mix unrelated metadata.

## Parallel work and scope limits

Lifecycle foundations, credential-branch review, reporting design and license
source collection can proceed in parallel. Credential UID cutover and lifecycle
ownership must be integrated and reviewed together. Privacy finalization depends on the
actual product/reporting data flows. Final release packaging and signed acceptance
must follow all changes affecting the candidate. Recruiting testers and account
verification should not wait for the last engineering task.

Durable chat history, full persistent-shell semantics, new device capabilities,
cloud backup/sharing and broader x86_64/provider coverage are not automatic scope
for this ARM64 beta. Document their limitations; promote a finding to a release
blocker if it breaks supported flows, loses data or violates a required policy.
No feature expansion should postpone the identified release gates without approval.
