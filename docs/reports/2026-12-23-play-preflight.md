# Seed Google Play preflight — 2026-12-23

**Hold upload, including Internal testing.** This is local engineering evidence for
`cz.trety.seed` from `c2de66c` plus the preflight changes. It is not approval by
Google, legal clearance, a signed release, or permission to expose personal data.
Start with [owner actions](../release/google-play-human-tasks.md). Keep the
[existing decisions](../plans/2026-11-03-play-beta-prerelease.md): unrestricted
agents, continuous background use where permitted, protected credentials, GPLv3
only and Internal testing first. No Console, phone, keys, paid inference, live
report service, hosted policy or rollout was used to perform this check.

**Later build:** The [managed Pi RPC follow-up](2026-12-23-pi-rpc-package-resolution.md)
supersedes the artifact measurements for the initial build below. The original
measurements remain in `a3e9a74:docs/release/artifact-measurements.json`. Neither build establishes Play eligibility.

## Decision before more Play investment

**Can Google Play accept the actual execution model?** Send Play support this
specific description, not just “a Python app”:

> Seed bundles a native ARM64 PRoot/Alpine runtime and Python/Node tooling in
> its Android App Bundle. Users converse with an AI agent that writes and runs
> Python and JavaScript for a local web app. Generated pages can request device
> capabilities through a native consent bridge. Users and AI agents also have a
> general-purpose shell with network access. They can install and run native Linux
> packages and edit the backend outside a Play update. The APK is immutable.
> Does this use qualify for distribution under Device and Network Abuse, and what
> restrictions, if any, would be required? Separately, can users keep an ongoing
> local app host active in the background under an eligible service type?

The [executable-code rule](https://support.google.com/googleplay/android-developer/answer/16559646)
limits outside-Play downloads; interpretation of Python/JS is not a blanket
exception for native ELF or self-updating tools. The refreshed image **removes
one automatic download**, not shell `apk`/npm/pip installation, general Pi
updates, arbitrary network access or mutation of the guest. If the unrestricted
product is incompatible, choose another channel or expressly authorize a restricted
edition. Do not silently limit tools, declare a false service type, or rely on
beta status. Support correspondence is not final review.

## What changed locally

- Reproduced Pi's missing-tool behavior against the old 0.84.2 module with mocked
  network (three fetch attempts for `rg`). A pinned [local-only replacement](../../scripts/pi-tools-manager.mjs)
  resolves Alpine `fd` and `rg`; the same missing-tool test now records zero.
  The build checks the original module hash, both `--version` commands and the
  installed JS interface. `pi update --models` is a separate catalog refresh.
- Rebuilt ARM64 in a separate worktree. The original checkout's existing
  `seed_version.json` and generated rootfs were left intact. They are **not**
  this image. [Build instructions](../build-runtime.md#bundled-search-tools).
  The [inventory](../release/runtime-package-metadata.json) identifies 67 Alpine,
  49 Python and 311 npm records. A read-only ELF scan of the new source archive
  found 158 ARM64 ELFs passing the existing 16 KiB PT_LOAD test and two other
  architectures (Pi's x64 and RISC-V clipboard addons). These are not Android
  runtime acceptance. Confirm all dependencies, including changed Python versions.
- Release checks now require core guest entry points and command links, Pi 0.84.2,
  pinned executable hashes and local-only manager, a complete TAR terminator and
  five byte-matched notices. Test fixtures cover stale/missing/duplicate files,
  truncation, wrong version and altered notices. These checks do not prove all
  guest bytes are safe or the app is eligible.
- Settings shows current data handling, an unencrypted-key warning before key
  entry and offline Seed, Termux, fd and ripgrep license texts. Chat requires
  agreement before the first send per visit. Cancelling leaves the draft unsent;
  leaving the tab resets agreement, **not** an already started task. Device
  consent explains that generated pages can save or transmit results. No general
  privacy-policy, data-isolation, or universal consent claim follows from this.
- [Proposed store graphics](../release/graphics/README.md) are ready for review.
  They do not replace genuine release screenshots or change launcher branding.

## Verified locally

- `make verify-python verify-python-static`: 320 passed, scoped Ruff/mypy passed;
  existing Starlette/httpx warning. `make verify-android`: 447 app + 9 contract
  + 7 credential-core debug JVM tests. `:app:testReleaseUnitTest`: 444 app tests.
  Zero failures/errors/skips in those XML results. Debug/release app lint:
  zero errors, 43/44 warnings. `:app:assembleDebugAndroidTest` **compiled only**.
- `make verify-play-tools`: 51 Python and 2 Node tests. Device SDK: 16 Node
  tests. Both shell inventory/tool suites passed; Node 22.19.0. No remote CI run.
- `make runtime RUNTIME_ARCH=arm64` built `20261223T120815Z-c17b3ea5`.
  `:app:assembleRelease`, `make release-check` and `make check-play-artifact`
  on the unsigned APK passed. `jarsigner -verify` reported an unsigned AAB.
  [Hashes and measurements](../release/artifact-measurements.json) and
  [resolved Android graph](../release/android-release-dependencies.txt) are
  specific to this build, not a future regenerated image.
- Bundletool 1.18.3 `validate` passed. `dump manifest` confirmed package,
  version `1` / `0.1.0`, min 26 / target 36, backup disabled and only the
  non-exported dataSync runtime service. AAB: **150,440,355 bytes**. Unsigned
  `build-apks` / `get-size total` using the recorded synthetic ARM64/API 36,
  420 dpi English device spec estimated **150,233,873 bytes**. In the actual
  generated base-master split, both runtime assets were ZIP-stored, the TAR
  matched the decompressed source (SHA-256 `34bfd2343236fcf2ab2234b0a5ba938d1cb0dbeda35648b94c8e6513b2297950`),
  and the metadata and all five notice assets matched source bytes. This is
  neither an install test nor Play Console’s delivery estimate.

## Outstanding work, in order

1. Confirm the execution and [foreground service](https://support.google.com/googleplay/android-developer/answer/13392821)
   eligibility above. Android's [dataSync budget](https://developer.android.com/develop/background-work/services/fgs/timeout)
   is six background hours per 24 hours on applicable versions, not permanent
   hosting. Implement shared user Stop / timeout cleanup and explicit restart
   across backend, PTY and Restore before service approval. `specialUse` needs
   justification, accurate notification, a real user stop and review.
2. Finish the trusted broker and companion UID migration; prove actual Play
   delivery, signer compatibility and safe upgrade/recovery. The current agent
   can still read `auth.json`. No personal or production keys for testing.
3. Approve provider scope, harmful-content safeguards and an in-app reporting
   service. The [AI content rule](https://support.google.com/googleplay/android-developer/answer/13985936)
   calls for in-app reporting and action on reports, not a local flag or mail link.
   **Proposal for one maintainer:** an HTTPS endpoint under owner-controlled
   hosting with rate limits, no attachments and no account requirement. From chat
   or generated app, let the user review a reason and editable excerpt before
   sending; never attach keys, full history, photos, coordinates or logs by
   default. Return a receipt only on durable acceptance. Use a private queue,
   deduplication on retry, access-controlled review and deletion. Budget a daily
   review slot plus escalation for urgent abuse. Hosting may fit existing capacity
   but cost and availability are unverified. Approve operator, endpoint, payload,
   review schedule and retention/deletion rules **before** collecting anything.
4. Approve controller identity, support/privacy contact, providers, audience,
   countries and retention/deletion. Trace actual traffic, publish a public
   non-geofenced [privacy policy](https://support.google.com/googleplay/android-developer/answer/10144311),
   expose it in the app, complete Data Safety and provide private reviewer access.
   Deliver remaining [third-party notices and corresponding source](../release/dependency-inventory.md).
5. Confirm account verification, package and version; use owner-held upload key
   and Play App Signing. Test delivered ARM64 splits on Android 15/16 including
   a [real 16 KB environment](https://developer.android.com/guide/practices/page-sizes),
   provider use, consent, process death, background limits, updates and preserving
   Restore. Target [API 36](https://support.google.com/googleplay/android-developer/answer/11926878)
   is already configured. Use Internal testing first. For [qualifying newer personal
   accounts](https://support.google.com/googleplay/android-developer/answer/14151465),
   arrange at least 12 continuously opted-in closed testers for 14 days, then
   apply for production access before Open testing. Verify Console requirements
   again at submission; no account eligibility is assumed.
