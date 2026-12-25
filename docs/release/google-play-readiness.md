# Google Play beta readiness — not cleared for publication

Local preflight updated: **2026-12-26**. Package: **cz.trety.seed**. Intended first artifact:
one direct-native **arm64-v8a** runtime. This is a preparation assessment, not
Google approval, legal advice, or a declaration that the app meets every policy.

Start with the [short owner checklist](google-play-human-tasks.md),
[earlier policy evidence](2026-10-12-policy-review.md),
[preflight audit](../reports/2026-12-23-play-preflight.md) and
[latest ARM64 build](../reports/2026-12-25-protected-guest-delivery.md). The measured
artifacts contain the dormant provider, not a protected production runtime. They
predate the latest IPC identity changes. Rebuild before acceptance.
A successful `make release-check` checks packaging, not these publication gates.

## Current release gates

| Gate | Finding / next action | Ownership |
| --- | --- | --- |
| Target SDK | API 36 with compatible pinned tooling builds and passes local checks. Android 15/16 functional acceptance remains outstanding. | Device acceptance outstanding |
| Downloaded/executed code | Generated Python/JS may fall within the interpreter exception; unrestricted shell can fetch/execute native code. The rebuilt guest bundles `rg`/`fd` and skips missing settings packages during managed RPC. Old images are not fixed. Model-only refresh is JSON. General native downloads remain possible. Resolve eligibility without silently reversing the accepted agent-freedom decision. | Owner / policy review, then engineering |
| Provider credential protection | Active credentials remain in Pi’s plain JSON in the same Android UID as agents and generated code. The broker is inactive. The [session owner and native approvals](../reports/2026-12-25-inference-ownership.md) passed synthetic host checks only. [Verified binding](../reports/2026-12-26-verified-companion-binding.md) is disposable only. Verify Android IPC, worker exit and guest mapping, then finish trusted consent/budgets, companion execution, safe migration and Play delivery acceptance in [Phase 1a](../plans/2026-11-03-play-beta-prerelease.md). | Engineering / device acceptance |
| AI-generated content | Central conversational generation likely falls within the AI policy. In-app reporting/flagging and harmful-content prevention need design/implementation; no coding-assistant exemption was established. | Product/policy decision and implementation |
| Foreground service | `RuntimeService` uses time-limited `dataSync` without `onTimeout`. It cannot support indefinite hosting. Implement coordinated Stop/Start and assess `specialUse` with an accurate subtype, idle-hosting justification and Play review. | Engineering / owner declaration |
| Native 16 KB support | Pinned Termux JNI and packaged native ELF pass scoped checks; the refreshed ARM64 scan found 158 aligned guest ELFs plus two foreign clipboard modules. True PRoot/guest/PTY behavior on 16 KB remains unverified. | Device/emulator acceptance |
| Bundle delivery | Unsigned preflight AAB validated; bundletool estimated 150,231,015 bytes for one synthetic ARM64/API 36 device. Repeat on the final candidate and verify Play delivery, including the proposed companion. | Engineering / Console acceptance |
| Licensing | Owner confirmed GPLv3-only (`GPL-3.0-only`); project LICENSE/README and Python package metadata record it. Selected licenses ship in Settings. Remaining notices and exact corresponding-source obligations are unresolved. | Third-party/source delivery review |
| Privacy / Data Safety | Automatic Android backup/transfer now disabled with explicit exclusions; OEM/device verification remains. Settings disclosures, first-send agreement and capability warnings are not a complete policy. Drafts still need developer identity, contacts, provider terms, verified flows and retention. Publish the final policy and expose it inside the app; do not use placeholder URLs. | Owner plus implementation |
| Signing / account / testing | Upload-key custody, Play App Signing, account verification and track access require owner participation. | Owner |
| Release acceptance | Test the signed `cz.trety.seed` artifact, first install, provider flow, permissions, background service, generated app, update preservation and Restore. The old package's 52 debug tests are historical evidence, not new-package release acceptance. | Device acceptance |

## Official policy evidence

### Target SDK

[Target API requirements](https://support.google.com/googleplay/android-developer/answer/11926878?hl=en)
state that from **August 31, 2026**, new mobile apps and updates must target
**Android 16 / API 36**. Existing-app discoverability thresholds are different.
Do not assume an extension to November 1 applies to a new Seed submission.

[AGP/API compatibility](https://developer.android.com/build/releases/about-agp)
requires at least AGP 8.9.1 for API 36; the preparation chooses a compatible pinned
toolchain and records verification separately. Retain older-device compatibility
where supported rather than making minimum SDK 36.

### App Bundles, architecture and size

[Dedicated maximum-size guidance](https://support.google.com/googleplay/android-developer/answer/9859372?hl=en)
currently lists **500 MB compressed download size for a base module**, 500 MB per
feature, and separate asset-pack/cumulative limits. Downloads above 200 MB can
show a mobile-data warning. [The general setup page](https://support.google.com/googleplay/android-developer/answer/9859152)
still surfaces a 200 MB limit: verify the actual Console decision rather than
promise admission based on inconsistent documentation.

[App Bundle delivery](https://developer.android.com/guide/app-bundle) splits native
libraries by device ABI, but does not automatically select different rootfs TARs
placed in base assets. Seed's generator intentionally produces one matching ABI
and rootfs at a time. Do not combine both guest architectures in ordinary assets
and assume Play will filter them. AAB ZIP bytes, extracted TAR bytes, installed
size, compressed device download and update-patch size are distinct measurements.

### Native page sizes

[16 KB guidance](https://developer.android.com/guide/practices/page-sizes) says apps
targeting API 35+ must support 16 KB memory pages on 64-bit Play devices. The live
page now explicitly states incompatible updates cannot be released starting
**February 1, 2027**; do not substitute an old deadline for the current transition
or assume new apps are exempt until then.

All native dependencies need suitable ELF load segments and runtime behavior.
`useLegacyPackaging = true` compresses/extracts native libraries and avoids the
uncompressed ZIP-alignment issue; it does not repair ELF alignment or hard-coded
page-size assumptions. Audit guest executables and functional runtime startup too.

### Executable code and unrestricted agents

[Device and Network Abuse](https://support.google.com/googleplay/android-developer/answer/9888379)
prohibits downloading executable code such as dex/JAR/.so from outside Play, with
an exception for code running in a VM/interpreter providing indirect Android API
access. Runtime-loaded interpreted code must not allow potential policy violations.

Seed's generated Python/JS and explicit native capability bridge are relevant to
that exception, but do not establish compliance. PRoot is not itself proof of an
eligible VM. Bundled build-time native dependencies delivered through Play differ
from post-install native executable downloads. The worker prompt discourages
package installation/outbound calls, but agents and generated Python retain
same-UID execution authority by explicit accepted decision. Do not advertise
prompt rules as a sandbox or add restrictions without a new owner decision.

The [Acode comparison](../reports/2026-12-23-acode-linux.md) found a Play-listed
PRoot terminal that advertises Alpine package installation. That is a useful
precedent for packaging, not a ruling on AI-issued commands. The [RPC fix](../reports/2026-12-23-pi-rpc-package-resolution.md)
addresses configured package reinstalls in the new guest only. Verify active
Pi bytes after upgrades and Restore; terminal Pi retains upstream behavior.

### AI-generated content

[AI-generated content policy](https://support.google.com/googleplay/android-developer/answer/13985936)
includes text-to-text conversational AI where chatbot interaction is central, and
requires in-app user reporting/flagging without leaving the app. Seed's coding
conversation is central; no official blanket coding-assistant exemption was found.
Assess harmful-content prevention for generated responses and apps. External email
alone is not the stated in-app reporting mechanism. Store-artwork AI declarations,
where applicable, are a separate question.

### Privacy, permissions and foreground services

[User Data](https://support.google.com/googleplay/android-developer/answer/10144311)
requires a privacy policy both in Console and in the app, accurate developer
identification/contact details, and prominent disclosure/consent for unexpected
sensitive-data handling. [Data Safety](https://support.google.com/googleplay/android-developer/answer/10787469?hl=en)
applies to closed/open/production tracks; internal-only tests have a limited
exemption. Collection generally concerns off-device transmission: local-only
processing differs from transmitting chat, photos or coordinates. Service-provider
exceptions may affect sharing, not automatically collection.

The current manifest requests coarse/fine foreground location, not background
location, and uses an external camera capture intent without CAMERA/storage
permission. Camera results are still sensitive data. Native consent is separate
from Android permission and does not prove what arbitrary generated code does
with returned values. [Permission guidance](https://support.google.com/googleplay/android-developer/answer/9888170)
also announces location changes effective **January 27, 2027**; plan for them,
without describing them as already effective today.

The declared `dataSync` foreground service needs an appropriate use case,
user-visible benefit/stop behavior and [Console FGS declaration](https://support.google.com/googleplay/android-developer/answer/9888379#fgs).
[Android foreground-service timeouts](https://developer.android.com/develop/background-work/services/fgs/timeout)
introduce a six-hour background budget for dataSync on Android 15 when targeting
API 35+, with a bounded `onTimeout` shutdown requirement. Current startup/recovery
checks do not constitute this lifecycle acceptance.

### Account-dependent testing

[Personal-account testing](https://support.google.com/googleplay/android-developer/answer/14151465)
requires personal accounts created after November 13, 2023 to complete closed
testing with at least **12 continuously opted-in testers for 14 days**, then apply
for production access. Open testing becomes available after that access is granted.
Account type, creation date, test engagement and approval are unknown. Public beta
availability cannot be inferred from owning trety.cz or building an AAB.

## Autonomous versus owner work

Local preparation can generate artifacts, checks, evidence and drafts. It cannot
select legal terms, promise provider retention/deletion, approve privacy answers,
satisfy real-tester continuity, obtain Google approval, or choose signing-key
custody. No uploads, device changes, production Restore or account actions were performed
in this audit. See the latest local audit and owner checklist linked above for
actual verified results and outstanding work.
