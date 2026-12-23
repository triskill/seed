# What Acode's Android terminal tells us about Seed on Google Play

**2026-12-23 · Recommendation: keep the bundled Linux runtime and unrestricted
shell. Keep the upload hold.** Acode is evidence that a Play listing can openly
advertise Alpine, PRoot and native package installation. It is not evidence that
Google has approved arbitrary native downloads by an integrated AI worker or
continuous idle hosting. Ask about those behaviors separately.

## What the evidence establishes

Both the [free](https://play.google.com/store/apps/details?id=com.foxdebug.acodefree&hl=en)
and [paid](https://play.google.com/store/apps/details?id=com.foxdebug.acode&hl=en)
listings say “Use apk to install supported command-line packages” and describe
AI coding through the terminal and plugin ecosystem. Here `apk` is Alpine's
package manager, not an Android application installer. The [terminal guide](https://docs.acode.app/user-guide/terminal)
describes user-initiated installation, background operation and `apk add`.

An [Acode project member reported](https://github.com/Acode-Foundation/Acode/issues/2395#issuecomment-4808576469)
that Google rejected update v1.12.4 over runtime JDK use and linked that rejection
to bundling Alpine/PRoot and removing an API. The [bundling change](https://github.com/Acode-Foundation/Acode/pull/2197)
and [background loader change](https://github.com/Acode-Foundation/Acode/commit/3fc82a69fa853ab8a23ac01a66dedcb07391982a)
corroborate the engineering response. We do not have Google's rejection letter,
a ruling on `apk`, or the exact signed build delivered by Play.

Inspected [Acode v1.13.11](https://github.com/Acode-Foundation/Acode/tree/v1.13.11)
(`1a80ef0b`) and [main](https://github.com/Acode-Foundation/Acode/tree/f855d45c0966e1eac16559358c701bb0f60829ba)
(`f855d45c`). Store payloads, terminal installation code, initialization scripts
and terminal service match between these revisions. PRoot itself changed after
that tag. Paths below refer to Acode, not Seed.

| Question | Source finding |
| --- | --- |
| What ships? | `platforms/android/app/build.gradle.kts` separates edition from channel. Both editions use `:proot`, built from source with native loaders. `src/store` under that app contains three Alpine rootfs archives and ABI-specific `libaxs.so` terminal server executables. |
| Does Play download the bootstrap? | `ProcessManager.java` exports `BuildConfig.FDROID`. [Terminal.ts](https://github.com/Acode-Foundation/Acode/blob/v1.13.11/src/native/terminal/Terminal.ts#L137-L272) downloads Alpine and AXS **only** on that branch. Store extracts the matching asset, symlinks AXS from the Android native library directory, then runs the shared initialization scripts. |
| Is first terminal setup offline? | **No, not as checked in.** Each ARM32, ARM64 and x64 Alpine 3.21.0 archive has 15 installed package records. None lists `bash`, `command-not-found`, `tzdata`, `wget`, `curl` or `libstdc++` as installed packages. [init-alpine.sh](https://github.com/Acode-Foundation/Acode/blob/v1.13.11/platforms/android/app/src/main/assets/init-alpine.sh#L42-L88) checks the package database, runs `apk update && apk upgrade`, then `apk add` for missing dependencies. Installation fails if required packages are unavailable. This is automatic after opening the terminal, not just commands a user types. |
| What else can install code? | [serverLauncher.ts](https://github.com/Acode-Foundation/Acode/blob/v1.13.11/src/cm/lsp/serverLauncher.ts#L491-L542) builds language-server installation commands for apk, npm, pip, Cargo and binary downloads. This establishes code paths, not which ones ran on a Play device. |
| What stays out of the host? | Android `Executor.java` and `BackgroundExecutor.java` reject JS `loadLibrary` calls; the old `System.load` bodies are commented out. [Play installs skip GitHub app-update checks](https://github.com/Acode-Foundation/Acode/pull/2385). Only the F-Droid manifest adds `MANAGE_EXTERNAL_STORAGE`. PRoot's broad bind list does not confer Android permissions. |
| How does it run in the background? | The main manifest declares `specialUse` for [TerminalService](https://github.com/Acode-Foundation/Acode/blob/v1.13.11/platforms/android/app/src/main/java/com/foxdebug/acode/terminal/TerminalService.java). It normally returns `START_STICKY`, offers Exit and wake-lock controls, and attempts tracked process-tree cleanup on destruction. No subtype property was found in the checked-in XML manifests. Neither that omission nor the notification proves Play approval or reliable shutdown. |

## Seed differs in two material ways

1. **More of the default runtime ships in the bundle.** Inspected the unsigned
   [preflight](2026-12-23-play-preflight.md) AAB, SHA-256
   `960522d1e6b6144e2388fdd17bc522c7a6666a5029e6c6000a31785743784d45`,
   not the older generated image in the original checkout. It contains five
   ARM64 JNI libraries and Alpine 3.22.5 with Python, Node, Pi, Git, `fd`, `rg`,
   npm, pip and `apk` with Alpine main/community repositories. No Acode-style
   package bootstrap is needed for those tools. Keep this advantage. Do not copy
   Acode's repository upgrade, broad host binds or wake-lock behavior.
2. **The worker can act without the user typing a command.** The listings describe
   Acode's terminal and plugin tools, not an equivalent built-in agent workflow.
   Seed's [orchestrator](../../backend/seed_backend/orchestrator.py) sets read-only
   tools for the middleman, not the worker. The [worker prompt](../../backend/prompts/worker.md)
   forbids installing packages and arbitrary outbound calls; it does not enforce
   either. Generated Python can also run processes and modify mutable runtime
   files. A narrower WebView bridge and a future separate credential UID do not
   change the native code's source or make PRoot a security boundary.

**Additional automatic path found in the AAB:** Pi 0.84.2 RPC startup calls
`createAgentSessionServices` → `resourceLoader.reload()` → `packageManager.resolve()`.
`dist/core/package-manager.js:685–699,968–1022` resolves configured user and
eligible project packages. With no missing-package callback it attempts to
install missing npm/Git sources unless offline. This differs from both the
patched `fd`/`rg` downloader and JSON model refresh. No preconfigured Pi package
list was found in the fresh payload. Retained user settings matter after an update
or Restore; do not assume project settings bypass Pi's trust checks.

Tested the byte-identical package-manager module (SHA-256
`643d15e9dc277bea7a0daeadde94207b25143cf23556b2e30af4dbc3fcfb7974`)
with synthetic missing paths and a recording `installParsedSource` replacement.
`resolvePackageSources` made zero calls for an empty list, one npm and one Git
call for two configured user sources, and zero calls offline. This tests the
resolver, not full RPC startup, a network transfer or execution of a native binary.

**Follow-up:** [Managed RPC now skips missing configured packages](2026-12-23-pi-rpc-package-resolution.md)
in a newer rebuilt guest. The experiment above describes the initial preflight
artifact. Explicit commands and retained older guests still need separate review.

## What to do next

- **Keep Play responsible for delivering and updating Seed's own runtime.** Keep
  shell tools available. Test fresh and retained settings with mocked package
  installers. For Seed-managed RPC startup, prefer reporting missing extensions
  over silently reinstalling them; keep explicit terminal installs distinct.
  Don't apply `PI_OFFLINE` globally: it also alters model catalog refresh.
- **Ask Play three separate questions** using the [actual product description](2026-12-23-play-preflight.md#decision-before-more-play-investment):
  (1) May a user install and execute native Linux ELF packages in a bundled PRoot
  terminal? (2) Does the answer change for AI-issued shell commands, configured
  extension reinstalls or edits to the running backend? (3) Can explicitly started
  local hosting remain active while idle until the user stops it? Include the
  controls and actual limitations. [Advance notice](https://support.google.com/googleplay/android-developer/answer/6320428?hl=en)
  is not general preapproval. Do not treat silence or Internal testing as clearance.
- **Use Acode's visible Exit pattern, not a manifest-only change.** Provide a
  whole-runtime Stop and explicit Start, verify descendants exit and sticky restart
  honors Stop, then demonstrate the need for uninterrupted hosting, including idle
  time. `dataSync` is time-limited. [Android's specialUse guidance](https://developer.android.com/develop/background-work/services/fgs/service-types#special-use)
  calls for a subtype explanation and Play review. See the [lifecycle assessment](2026-11-04-continuous-runtime-policy.md).

[Google's rule](https://support.google.com/googleplay/android-developer/answer/16559646?hl=en)
prohibits external executable downloads and self-updates. It names a VM/interpreter
exception with indirect Android API access, not an explicit user-command or terminal
exception. [PRoot](https://proot-me.github.io/) translates system calls; Seed runs
ARM64 guest binaries natively, without CPU emulation. Do not assume the exception
covers them. If Play cannot accept the [agreed capabilities](../decisions/agent-freedom-and-runtime-recovery.md),
revisit distribution with the owner rather than quietly limiting agents or uptime.
