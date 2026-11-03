# Decision: unrestricted agents, recovery rather than isolation

Status: unrestricted agent tools and runtime recovery remain accepted. The
earlier blanket exclusion of companion APKs is superseded by the later provider-
credential isolation design and the 2026-11-03 pre-release requirements. That
security boundary is planned/in progress, not deployed in this checkout.

## Decision

Keep the worker's general-purpose file and shell capabilities. Do not implement
restricted worker tools or pretend that Linux users inside PRoot provide a
security boundary. Per-worker isolation inside the execution environment is not
an outstanding implementation commitment.

Provider-credential separation is a distinct required workstream. The later
`plan/provider-key-isolation` design places unrestricted backend/Pi/generated-app/
terminal execution in a companion Android UID while the trusted original app
retains credentials and brokers inference. This supersedes the earlier prohibition
on companion APKs; it does not authorize restricting ordinary shell/tools.

See the [pre-release plan](../plans/2026-11-03-play-beta-prerelease.md), Phase 1a,
for integration and acceptance gates. Branch-only implementation and reports are
not evidence that the boundary is active in the current app. Do not claim key
protection until complete cutover, migration and adversarial device acceptance.

The benefit is agent flexibility and variability. The accepted cost is that a
mistaken or incapable model can damage the generated app, backend, Python/runtime
or other files accessible under its execution UID. Generated Python has similar
authority. Until protected cutover, that also includes legacy credentials/settings
under Seed's shared UID. After cutover, accessible workspace data and granted
inference authority remain at risk, but reusable provider keys must stay outside
that UID. PRoot and shared-UID mode bits do not isolate these processes. Recovery
is not a substitute for the required credential boundary.

## Recovery direction

Prefer an explicit native Android Settings action to restore the known-good
runtime/backend from the installed APK. It must work without a healthy Python
backend, stop and confirm exit of owned processes before replacing runtime files,
and distinguish full restoration from the existing process Restart action.

Default restoration must preserve credentials/provider settings, generated-app
files/databases, and WebView/browser storage. After protected cutover, Restore
must target companion runtime files without copying vaulted credentials into
execution or reviving legacy raw-key paths. Do not clear app data or use wholesale
re-extraction that silently overwrites these. Inventory storage boundaries and
bundle availability before implementation; no preservation guarantee is established
by this decision alone. Any destructive reset must be separate and confirmed.

The user explicitly declined a permanent backup of the broken runtime. Restoration
preserves the documented generated-app workspace and existing Android/Pi data;
arbitrary files elsewhere inside Linux are not guaranteed and may be discarded,
with an explicit warning before restore. Temporary journal/staging/old-tree storage
is only for interrupted-transaction safety and is cleaned after completion.

A damaged generated app needs a separate explicit rollback/backup path; preserving
its files while restoring Python does not repair bad Python app code. Broader
backups, server-backed recovery, sharing and a possible paid extension are future
ideas only: see [future product ideas](../future-product-ideas.md). Backups under
the same UID are not tamper-proof. Runtime restoration cannot recover missing data
without a backup or undo credential disclosure; exposed secrets require rotation.

## Current implementation versus decision

Bounded role recovery and owned-process Runtime Restart are implemented. APK startup
also deploys selected backend modules and role prompts. Those actions alone are not
full restoration. Native Settings Restore was subsequently implemented separately,
with explicit preservation boundaries, confirmed shutdown and transactional packaged
replacement. See `../reports/settings-runtime-restore-final-review.md` for local and
isolated device verification. No new sandbox guarantees are introduced.

## Revisit

Revisit this choice before offering hostile-code execution, stronger security
claims, sensitive deployments, or when observed failures outweigh agent flexibility.
