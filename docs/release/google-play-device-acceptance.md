# Signed-release device acceptance sheet (owner/operator)

**Not yet executed.** Use only after all policy, lifecycle, privacy, licensing and
signing gates close. Test the **Play-delivered** `cz.trety.seed` build on a
consenting device with disposable credentials and data. Do not uninstall or clear
`com.seed.app`; it is a different package. Never commit screenshots showing keys,
chat content, photos, coordinates or tester identities.

## Record before testing (private release record)

- Date, operator, Android build/API, device model, ABI and serial kept privately.
- Play track, uploaded signed AAB SHA-256, `versionCode`, installed package version,
  Play App Signing certificate fingerprint and any available Play delivery size.
- `adb -s DEVICE_ID shell getconf PAGE_SIZE`: write down **4096** or **16384**.
  A 4096-byte result does **not** prove 16 KB support. Confirm the device uses
  `arm64-v8a`. Keep evidence without device serial or personal data in public docs.
- Baseline hashes of *disposable* generated-app and settings files, if you have a
  safe way to capture them. Do not export live keys or old-package data.

## Test matrix — mark pass/fail/not run and attach a short symptom

| Check | 4 KB Android 15/16 | 16 KB Android 15/16 | Notes/evidence |
| --- | --- | --- | --- |
| Play installs signed `cz.trety.seed` on an empty test profile; old app untouched |  |  |  |
| Extraction starts bundled PRoot, Python backend, Flask and Pi; verify active guest build ID and bundled `fd`/`rg` offline |  |  |  |
| Managed Pi startup/reload with synthetic missing npm/Git packages: no implicit installs on fresh, updated or restored guest; no settings loss |  |  | Record active guest ID and Pi hashes; retained old guests may be unpatched |
| Trusted and execution packages have distinct UIDs and expected signers; missing/incompatible companion fails closed; synthetic credentials stay outside guest |  |  | **Pending protected cutover** |
| Broker rejects wrong caller/expired authority; cancellation, consumer loss and owner death stop blocked IO without leaking descriptors or secrets |  |  | Requires prior [isolated cross-UID tests](../reports/2026-12-24-broker-fixtures.md) |
| [Verified binding](../reports/2026-12-26-verified-companion-binding.md): deny wrong signer, permission, version, shared UID or changed install; test disconnect/death, blocked cleanup, socket closure and no silent reauthorization |  |  | Disposable pair first; binding alone must not open a session |
| [Approval lookup](../reports/2026-12-25-inference-ownership.md) rejects malformed calls and forwarded isolated UID even with a valid session ID; repeated reads do not renew; no reuse of prior grant after death, Stop or restart |  |  | Verify disposable pair first; automatic synthetic approvals must not ship |
| [Disposable PRoot mapping](../reports/2026-12-25-protected-guest-delivery.md): same shell, first session → no socket → second session, Python/Node LIST and CALL, expected peer UID, no orphan or descriptor growth |  |  | Compiled only; separate authorization required |
| [Companion socket](../reports/2026-12-24-companion-bridge.md): wrong UID, changed catalog, stalled Binder, expired grants and stale sockets fail closed; replacement waits for old workers to exit |  |  | Verify the packaged adapter and all roles; guest markers do not prove retirement |
| Provider setup with **test key**; chat produces a response and generates/edits local app |  |  |  |
| App WebView shows generated app; terminal opens/executes; rotation and process recreation |  |  |  |
| Camera/location/sensors: deny, allow once, remembered allow/revoke; no unexpected data upload |  |  |  |
| Offline/provider errors/retry show honest state; no secret in logcat or shared report |  |  |  |
| Background hosting with UI closed; notification Stop ends backend and PTY without sticky relaunch; explicit Start recovers |  |  | **Pending lifecycle work** |
| Test timeout for the actual declared service type where applicable; separately test Android Task Manager Stop and process death |  |  | Record OS, type and applicability |
| Restart and Restore preserve documented generated app/settings/browser boundaries |  |  | Use disposable data only |
| Play update from earlier signed test code to higher `versionCode` preserves expected data |  |  | Never use debug install as upgrade proof |
| Play pre-launch report/device coverage/reviewer access and report-delivery flow checked |  |  | **BLOCKED until owner setup** |

On a 16 KB system, observe actual guest process startup, tool use, terminal PTY
and lifecycle; ELF/ZIP alignment checks alone do not establish runtime support.
Stop on a data-loss, credential-exposure, native crash or orphaned-runtime result.
Record which test failed, exact build fingerprint, OS/page-size and redacted logs;
do not mark a failed or skipped test as passed. Rebuild, re-sign, re-upload and
repeat the affected checks after any code, runtime, manifest or build change.

**No device tests, signed artifact, key, Console access or Play upload were used
to create this template.** The previous local unsigned AAB and debug tests are
not substitutes for this matrix.
