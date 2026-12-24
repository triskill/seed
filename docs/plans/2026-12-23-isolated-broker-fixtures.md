# Isolated Android and pinned Pi broker fixtures implementation plan

> **REQUIRED SUB-SKILL:** Use the executing-plans skill to implement this plan task-by-task.

**Status:** [Built and exercised locally](../reports/2026-12-24-broker-fixtures.md), including a host adapter ↔ Kotlin text exchange. No Android execution or activation.

**Goal:** Test both sides of the proposed inference boundary without activating it or using personal packages, secrets, devices or upstream services.

**Architecture:** Two disposable debug-only Android targets reuse the actual IPC and broker sources, with a synthetic credential and loopback upstream. Independently exercise a distinct Pi provider with synthetic broker IO in the distribution extracted from the measured AAB. Prefer this over installing a debug variant over Seed or connecting Pi to a real provider. These are separate gates, not an end-to-end Android bridge.

**Tech Stack:** Kotlin/Android AIDL, OkHttp, AndroidJUnitRunner, Node 22, Pi 0.84.2.

---

1. Add `android/broker-fixture-client/src/androidTest` tests for distinct UIDs, signer/permission identity, successful private pipe streaming, denied and replayed requests, cancellation and remote owner death. Compile with `:broker-fixture-client:compileDebugAndroidTestKotlin`. Keep bounded waits and no personal package dependencies.
2. In `android/settings.gradle.kts` and `android/broker-fixture-{server,client}` define disposable application IDs with no release variants. Reuse trusted broker code, isolated fixture permission and fixed synthetic metadata only. In `android/app/src/main/java/cz/trety/seed/broker` share the real inference handler, not a byte echo. Build both debug targets and the client test APK, inspect merged manifests, run lint and JVM tests. No installation or connected tests.
3. Read the packaged extension and provider docs. Under `runtime/provider-broker/` test a distinct Pi provider against the extracted patched 0.84.2 package via an explicit absolute path, in synthetic homes. Confirm missing behavior before implementation. Exercise control loading, catalog, selection, text, tool fragments, usage, errors, aborts and unsupported reasoning without credentials. Use the actual Android request and event vocabulary; no URL, raw key or fallback. Do not enable in the live Python launch paths or guest build.
4. Review the boundaries independently. Repeat the pinned integration and Android checks; update `TODO.md`, Phase 1a and evidence. Record any missing device and bridge gates, not an isolation or Play-readiness claim.
