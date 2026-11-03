# Google Play Beta Pre-release Implementation Plan

**Date:** 2026-11-03

**Branch:** `play-beta-prerelease`, based on `main` at `264f03a`

**Status:** Proposed; unrestricted agents and continuous background operation confirmed
by the owner on 2026-11-03. Other decisions below remain pending. No release clearance.

## Goal and baseline

Close the implementation and acceptance gaps before submitting Seed
(`cz.trety.seed`) for Google Play beta distribution. Public beta is provisionally
assumed to mean **Open testing**; confirm the intended first track with the owner.
Beta status does not waive policy, privacy, licensing or platform requirements.

The core ARM64 app and unsigned release build already exist. The latest recorded
2026-10-12 audit reports 310 Python tests, 382 JVM tests per Android variant,
lint and strict release packaging checks passing. These are historical results,
not a new baseline run or signed/new-package device acceptance.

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

- Planning does not authorize implementation, signing, uploads, account changes,
  paid infrastructure, or phone operations. Obtain approval before those actions.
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
| D2 | **Unresolved:** explain Internal (small invite-only test), Closed (selected testers) and Open (public opt-in). Recommend Internal first, then required Closed testing if applicable, then Open. Confirm account existence/type/date, verification and track access. | Testing schedule and publication |
| D3 | **Confirmed product requirement:** runtime should remain running in the background, not stop merely because the UI is backgrounded. Android may still terminate it; unconditional always-on execution cannot be guaranteed. Supported service type, restart behavior and power constraints require investigation. Explicit user/system Stop must still be respected. | Feasible lifecycle design and service eligibility |
| D4 | **Confirmed constraint:** this is a one-person project. No staffed moderation team or existing reporting service is assumed. Propose a minimal reporting receiver and owner-operated review workflow, including effort/cost, for approval. Provider/safeguard scope, payload and retention remain unresolved. | AI safety and reporting implementation |
| D5 | **Unresolved:** legal identity, support/privacy contacts, public policy URL, intended audience/countries and retention/deletion terms. Android sandboxing does not answer these questions or prevent agents from transmitting accessible data. | Privacy UI, disclosures and Console answers |
| D6 | **Preference:** a current GPL license, but no exact grant approved. Propose GPL-3.0-or-later for explicit confirmation (GPLv3 is the latest published GPL version). Confirm source/notice publication location separately; third-party terms are unchanged. | License declaration and source distribution |
| D7 | **Unresolved:** upload-key custody, Play Console operator and authorization for signed builds/device tests/rollout. Android app sandboxing does not replace release signing or key custody. | Signing, device acceptance and upload |

### Security boundary and background-runtime meaning

Keep the Android app sandbox as the external application boundary. Do not add
agent isolation contrary to D1. Agents and generated code inside Seed can access
files and credentials available to Seed's UID; the sandbox does not isolate them
from each other or prohibit outgoing network access. Describe this honestly in
consent/privacy documentation without claiming broader protection.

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

- [ ] Preserve confirmed D1/D3 requirements; resolve their policy/platform
  feasibility and clarify D2 before architecture-dependent implementation. Identify
  owners for D4–D7; leave dependent tasks blocked until answered.
- [ ] Review current official executable-code, AI, foreground-service, privacy,
  target API, 16 KB and account-testing guidance. Record links/date and distinguish
  interpretation from Google approval.
- [ ] Capture branch/commit and existing dirty files. Run the local verification
  commands below; record actual failures without silently expanding scope.
- [ ] Agree on a supported beta device/provider matrix and what beta limitations
  will be disclosed. Do not promise compatibility from an unsigned build alone.

**Exit:** approved scope, accountable owners, recorded baseline and visible gates.
If D1 selects another distribution route, revise this plan rather than executing
irrelevant Play work or claiming that Play eligibility has been resolved.

### Phase 1 — Resolve executable-code distribution eligibility

**Depends on:** D1.

**Likely files:** runtime builder, pinned Pi sources/patches, worker/tool policy,
release decision and provenance documents; exact edits follow the chosen design.

- [ ] Trace bundled Pi native-helper downloads, shell/package installation,
  self-update and backend mutation paths. Model-catalog JSON refresh is separate
  from the missing rg/fd downloader; do not classify both as native downloads.
- [ ] Document the chosen distribution design and its policy rationale. Seek
  guidance on actual behavior where needed; support guidance is not final approval.
- [ ] If approved, bundle pinned rg/fd and remove the missing-helper native-download
  fallback. Add regressions and rebuild the runtime with refreshed inventories.
  This narrow fix does not resolve unrestricted native installation by itself.
- [ ] Assess the unrestricted design without adding execution restrictions. If
  eligibility cannot be substantiated, report the conflict and ask the owner about
  distribution. A restricted variant is outside the approved scope.
- [ ] Verify the chosen design in the actual packaged runtime and final artifact,
  not only host code. Update listing/privacy claims to match the result.

**Exit:** documented, substantiated release design; approved boundaries implemented
where required; unresolved eligibility remains a publication blocker.

### Phase 2 — Implement safe runtime Stop, timeout and explicit Start

**Depends on:** D3; use the existing shutdown review as the detailed design input.

**Likely files:** `RuntimeService.kt`, `RuntimeBinder.kt`, runtime ownership and
maintenance/Restore classes, startup UI, notification strings and focused tests.

- [ ] Investigate a supported continuous-background lifecycle and suitable service
  type/declaration. Backgrounding the UI must not itself trigger Stop. Document
  unavoidable OS termination and any permitted restart behavior. If Android/Play
  cannot support the requirement, report the conflict before implementation. Do
  not relabel `dataSync` as `specialUse` merely to evade timeout rules.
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

- [ ] Trace final release traffic: inference providers, pi.dev catalog, helper/
  update endpoints, reporting, telemetry and generated-code flows. Do not infer
  collection from dependencies alone or absence of collection from local storage.
- [ ] Confirm local and provider-side retention/deletion behavior. Explain plain
  Pi credential storage, same-UID access, session persistence, no automatic Android
  backup/transfer and Restore limits. Do not promise remote deletion on uninstall.
- [ ] Publish owner-approved public HTML privacy policy and expose its final HTTPS
  link inside the app. Add required prominent disclosure/consent before unexpected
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

- [ ] Add the exact owner-approved project license and consistent SPDX metadata.
  Do not apply it indiscriminately to separately licensed third-party files.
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

**Depends on:** Phases 1–5, D7 and owner-authorized devices/Console operations.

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

- [ ] Complete account verification and any required qualifying closed test/access
  application. Engineering completion does not shorten tester continuity rules.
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

After owner decisions, lifecycle implementation, reporting design and license
source collection can proceed independently. Privacy finalization depends on the
actual product/reporting data flows. Final release packaging and signed acceptance
must follow all changes affecting the candidate. Recruiting testers and account
verification should not wait for the last engineering task.

Durable chat history, full persistent-shell semantics, new device capabilities,
cloud backup/sharing and broader x86_64/provider coverage are not automatic scope
for this ARM64 beta. Document their limitations; promote a finding to a release
blocker if it breaks supported flows, loses data or violates a required policy.
No feature expansion should postpone the identified release gates without approval.
