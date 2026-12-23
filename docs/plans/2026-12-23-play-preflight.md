# Play preflight implementation plan

> **REQUIRED SUB-SKILL:** Use the executing-plans skill to implement this plan task-by-task.

**Goal:** Remove the default Pi native helper download path and make current data use and available notices visible before a first internal build.

**Architecture:** Keep the existing immutable shell and unrestricted guest. Ship pinned Alpine binaries and replace the pinned Pi helper module at image build time, rather than disabling networked inference or trusting PATH alone. Read notices from packaged Android assets independently of the mutable guest; no invented website, signing or owner declarations.

**Tech Stack:** Alpine 3.22, Node ESM, Python artifact verification, Android Compose / Gradle.

---

**Status:** Completed locally in `a3e9a74`. See [results and scope](../reports/2026-12-23-play-preflight.md).
Instrumentation was compiled, not run; no upload or signed acceptance. The
[follow-up plan](2026-12-23-pi-rpc-package-resolution.md) covers a separate
configured-package installer, not a regression in the bundled search helpers.

### 1. Runtime

- Reproduce missing `/usr/bin/{rg,fd}` and network fallback in the current TAR. Add offline lookup tests and an artifact check for the actual module and executable pair, including negative fixtures.
- In `scripts/build-runtime.sh`, install `ripgrep=14.1.1-r0 fd=10.2.0-r0`, assert upstream module digest, replace `dist/utils/tools-manager.js` with `scripts/pi-tools-manager.mjs` and smoke-test both commands. Do not edit the user's existing generated files.
- Run `make verify-play-tools`, build an isolated ARM64 runtime, then check the actual APK/AAB. Do not infer overall Play eligibility from this fix.

### 2. Android notices

- Add Settings UI/asset tests for an offline data-use explanation, a visible login warning and packaged project/Termux license text. Run red tests before adding behavior.
- Use `android/app/build.gradle.kts` to stage existing license files, `SettingsScreen.kt` and a dedicated composable to display data handling and legal text. No credential migration or misleading privacy-policy claims.
- Compile instrumented tests, run debug/release JVM and lint; verify notice bytes in both artifacts. Device-only results remain pending.

### 3. Verification and handoff

- Run `make verify`, `make release-check`, `make check-play-artifact PLAY_ARTIFACT=android/app/build/outputs/apk/release/app-release-unsigned.apk`, tooling fixtures and `git diff --check`.
- Record evidence in `docs/reports/2026-12-23-play-preflight.md`; update README and `docs/release/google-play-{readiness,human-tasks}.md` to distinguish current results from historical gates. Do not sign/upload. Preserve the existing owner decisions in the [prerelease plan](2026-11-03-play-beta-prerelease.md).
