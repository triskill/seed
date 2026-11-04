# Continuous Android runtime: foreground-service policy check

Fetched: 2026-11-04 (UTC; direct HTTPS). Assessment only, not Google approval. No code, constants, manifest, accounts or devices changed.

## Result

**`dataSync` is not a suitable basis for the requested indefinitely available local Linux / AI / generated web-app host.** It describes data transfer and local file-processing operations, not a general permanent-server exemption. Some individual user-requested processing tasks could fit it; that does not justify leaving the whole host available indefinitely. On Android 15+ for apps targeting API 35+, its background duration budget directly conflicts with uninterrupted availability.

**`specialUse` is a candidate requiring an honest use-case justification and Play review, not a confirmed solution or unlimited-execution guarantee.** Do not silently rename the existing service to escape dataSync limits. Keep the owner's continuous-background requirement; if no supported Play design can be substantiated, return to the owner about distribution rather than substituting scheduled jobs or short sessions without consent.

## Official evidence

All five fetched URLs returned **HTTP 200** on 2026-11-04; no search snippets were used.

1. Android service types:
   https://developer.android.com/develop/background-work/services/fgs/service-types
   - `dataSync` covers upload/download, backup/restore, import/export, fetching data, local file processing and device/cloud transfer.
   - Apps targeting Android 15+ cannot launch a dataSync FGS from BOOT_COMPLETED.
   - `specialUse` covers valid FGS use cases not covered by other types. Requires `FOREGROUND_SERVICE_SPECIAL_USE`, `foregroundServiceType="specialUse"`, and the service property `android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE` containing a sufficiently detailed free-form explanation. Manifest values and use cases are reviewed in Play Console. Runtime prerequisites are listed as “None”; that is not blanket policy approval.

2. Android timeout guidance:
   https://developer.android.com/develop/background-work/services/fgs/timeout
   - For apps targeting Android 15+, dataSync and mediaProcessing have a **six-hour background budget per 24 hours**, tracked separately per type and shared across the app's services of that type.
   - On timeout, `Service.onTimeout(int, int)` is invoked; the service is no longer foreground and has only a few seconds to call `stopSelf()`. Failure produces an internal exception. Starting another dataSync service after exhausting the budget throws `ForegroundServiceStartNotAllowedException`.
   - Bringing the app foreground resets the budget. This is not a promise of continuous unattended execution or a reason to cycle services.
   - This page does not assign that dataSync/mediaProcessing six-hour timeout to specialUse. Absence of this particular timeout is not absence of every Android restriction.

3. Play foreground-service declaration guidance:
   https://support.google.com/googleplay/android-developer/answer/13392821?hl=en
   - In limited scenarios, an unmatched use case may declare TYPE_SPECIAL_USE **if it meets the other FGS policy characteristics**. All FGS types are subject to review.
   - Declare functionality, user impact if deferred/interrupted, use case, and a demonstration video showing how the user triggers each feature. An accurate notification can help make work user-perceptible; a notification alone does not satisfy all criteria.

4. Play FGS permission policy:
   https://support.google.com/googleplay/android-developer/answer/13315670?hl=en#foreground_service
   - The feature must benefit the user and be relevant to core functionality, be user-initiated or user-perceptible, be stoppable by the user, be harmed by interruption/deferral, and run only as long as necessary to complete the task.
   - specialUse is **not** listed among the criteria exemptions. The policy explicitly says not to declare invalid or inaccurate service types.

5. Android user stopping:
   https://developer.android.com/develop/background-work/services/fgs/handle-user-stopping
   - Android 13+ Task Manager lets the user stop an app running an FGS regardless of target SDK. The entire app is removed from memory and the system sends no app callback. Therefore no FGS type guarantees always-on availability or reliable cleanup callbacks for every stop path.

## Connection to the existing report

Read `docs/reports/2026-10-12-foreground-service.md`. It records deferred implementation, not acceptance: dataSync, START_STICKY, no API 35 onTimeout handling, no notification Stop, and Stop/Restore/retained-process-ownership coordination gaps. Its distinction remains valid: correct timeout shutdown does not establish eligibility for permanent runtime hosting. Its proposed five-second cleanup attempt was discussed but never adopted; this assessment introduces no timeout constant.

## Careful next decision

1. Draft the actual specialUse case for owner review: a user explicitly starts local runtime hosting; Linux/AI/generated web apps remain reachable after the UI leaves foreground; a truthful persistent notification identifies hosting; user Stop ends it; stopping would break identified active/background user workflows. Specify what “necessary” means, including idle hosting, duration and restart behavior. “We want it always on” is not enough by itself.
2. Decide whether this substantiates a core user-facing ongoing task outside existing types. Obtain Play guidance/review for the actual design where possible; do not mark eligibility or acceptance complete from documentation alone. No account currently available means no Console determination was obtained here.
3. Only after the supported design is chosen, implement coordinated Stop/timeout and explicit Start semantics from the existing ownership review. Validate API 35/36 behavior, real background availability and stop/restart/device-power behavior. Honor explicit user/system Stop. Generic Android resource/power/process limits still prevent an unconditional uptime promise; this check is not device acceptance.
4. WorkManager or scheduled jobs may serve finite deferred tasks but are not a like-for-like replacement for the requested continuously reachable runtime. If platform/Play constraints cannot support the agreed product, ask the owner about distribution or a clearly disclosed availability compromise.

Assumptions: this is an ordinary third-party Android app, not a verified device-owner/system-exempt integration; current runtime/type description supplied by the parent and the historical report. No specialUse approval, uptime guarantee, device behavior or changed manifest is claimed.
