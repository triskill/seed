# Verification policy

The Verify GitHub Actions workflow runs on pull requests targeting `main` and on
manual `workflow_dispatch`. Ordinary pushes, including direct development pushes
to `main`, do not trigger it. PR branch updates still trigger the PR check.

Python tests/static checks, Android JVM/debug lint, and tracked-HEAD secret scanning
remain intact. Run verification before merging a PR; optionally run `make verify`
locally during development. Both CI and `make verify` use `make verify-android`
for the app, runtime-contract, companion-bridge and credential-core JVM tests
and debug lint, debug companion command tests and lint, plus
credential-probe and disposable broker fixture lint, host loopback and
[session/ledger retirement tests](reports/2026-12-25-inference-ownership.md),
[service identity and binding race tests](reports/2026-12-26-verified-companion-binding.md)
and compilation of synthetic Android tests, including the [disposable mapping probe](reports/2026-12-25-protected-guest-delivery.md)
with `-PfixtureGuest=true`. Source-only CI compilation does not need or verify a
generated rootfs. This neither installs a package nor
exercises Binder/pipe behavior on a device. The [pinned Pi exchange](../runtime/provider-broker/README.md)
is opt-in (`make verify-pi-broker`), not part of CI: it requires a trusted
extraction of the patched guest distribution. It exercises protected Python
role launches and the mapping scripts with synthetic peers, and host pipes and a real Unix socket with
the Kotlin broker. See [scope and limits](reports/2026-12-24-companion-bridge.md).

To make successful checks mandatory for merge, configure GitHub branch protection
or a ruleset for `main` requiring these jobs. That repository setting is not changed
by this commit and was not accessible with the available GitHub permissions. A
manually dispatched workflow alone is not a substitute for PR-required checks.

## Observed remote failure

Latest inspected run: https://github.com/triskill/seed/actions/runs/37214876560
(commit ccccb67). Python failed at Test both suites; Android failed at
android-actions/setup-android; the secret scan passed. Detailed log download was
rejected with HTTP 403, so exact root causes are not established here. Moving the
workflow to PR/manual triggers does not fix those failures. Local verification and
phone acceptance recorded in the implementation reports are separate evidence.
