# Factory shutdown prerequisite — 2026-11-05

## Scope

This implements one prerequisite for safe Restore/Stop: factory admission and
owned-launch confirmation. It is **not** a complete service Stop, API timeout,
retained whole-runtime controller or companion-UID cutover. No service/manifest,
notification, runtime assets, signal policy or production timeout constants changed.
No device operations, live credential access/migration or paid inference occurred.

## Implementation

`OwnedRuntimeProcessFactory` now reserves process creation and the entire ownership
handshake under a `ReentrantLock`. A short separate admission lock serializes
freeze/resume; atomic visibility lets admitted launch code observe freezing without
waiting for the handshake lock. `freezeLaunches()` does not wait for process
creation, receipt inspection, filesystem handshake or exit confirmation.

`freezeAndStopConfirmed()` starts its budget on entry and uses timed lock
acquisition plus only the remaining budget for exit waiting. It returns unconfirmed
on lock contention, incomplete exit, interruption or a late observation. Admission
stays frozen and pending/failed children remain owned for retry. It cannot schedule
raw-child cleanup while an acknowledgment-capable handshake still holds the lock.
After acknowledgment, cleanup retains verified QUIT/CONTINUE ownership, never a
blind Java destroy of an acknowledged guest generation.

`resumeLaunches()` rejects a pending handshake/confirmation without waiting and
requires cleared ownership. Freeze/resume admission writes are serialized, so a
resume already changing admission cannot overwrite a later completed freeze.
Launch code checks freezing during receipt waiting and after ownership handoff;
a freeze racing the ack rename may still allow that already-admitted wrapper to
exec, but it remains tracked and cannot count as stopped until confirmed exit.
This is not a guarantee that no pre-admitted instruction runs after freeze.

## Evidence

The implementing worker reported meaningful RED: two blocked spawn/inspection
regressions timed out against the old synchronized monitor implementation.
Those temporary logs were lost across the session interruption; this report does
not fabricate retained logs or call them independently rerun RED evidence.

Parent ran:

```sh
cd android
./gradlew :app:testDebugUnitTest --tests 'cz.trety.seed.runtime.OwnedRuntimeProcessTest' --tests 'cz.trety.seed.runtime.RuntimeRestore*Test' --console=plain
```

Result: **BUILD SUCCESSFUL**, factory 26 + Restore transaction 13 + Restore
coordinator 5 = **44 tests**, zero failures/errors/skips.

Behavioral coverage includes blocked spawn/inspection, budget spent waiting for
ownership handoff, immediate/idempotent freeze, pending-spawn failure, pre-ack and
post-ack cleanup, no blind acknowledged destroy, retained uncertain exit, rejected
resume and late exit proof requiring another confirmation attempt. Existing real
host handshake/literal argv and identity/readiness cleanup tests remain covered.

Independent final static review approved the scoped prerequisite with no further
material findings. It checked both deadline-success paths, freeze/resume admission
serialization, lock ordering and acknowledged/raw ownership handoff. The reviewer
did not execute tests or devices.

Parent full `ANDROID_HOME=/home/borbot/android-sdk make verify`: **exit 0**,
320 Python tests, scoped Ruff/mypy checks, app/contract/core debug JVM suites and
debug lint. Final JVM XML: **444 app, 9 contract, 7 credential-core**, all with
zero failures/errors/skips. The existing Starlette/httpx warning remains. This
check does not build/test a signed release or execute instrumentation.
`git diff --check` passed. User runtime metadata remained byte-for-byte unchanged
and is excluded from the implementation commit.

## Remaining lifecycle work

This does not make all injected/blocking IO forcibly cancellable. The production
process wait uses its timed interface; unexpected blocking callbacks may overrun,
but cannot yield timely confirmation afterward. It does not create a global
cleanup deadline across supervisor, factory, terminals, admitted writers and
Restore transactions. Those need a retained, generation-aware execution owner,
coordinated Restore resume, prompt foreground release, truthful UI/explicit Start,
common binder/notification/timeout routing and physical platform acceptance.

Keep continuous-background behavior as requested while respecting explicit Stop
and Android limits. `dataSync` suitability and any alternative service declaration
remain separate release gates. Factory success is not proof of remote companion
exit or safe behavior after Android app-process death.
