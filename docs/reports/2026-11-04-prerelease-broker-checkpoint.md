# Pre-release implementation checkpoint — 2026-11-04

## Scope and status

Integrated reviewed credential-isolation foundations from `plan/provider-key-isolation`
(`e8bf481`) into `play-beta-prerelease` as `4fd0a3d`. Integration review found no
changed-file overlap with the pre-release documents/license or the pre-existing
runtime metadata modification. This adds the native credential core, synthetic
probe, strict IPC/UID foundations and host-tested inference kernel, plus the
branch's previously reviewed startup/chat fixes.

**No production credential protection is activated.** Runtime/provider endpoint
operations remain unavailable; active Settings/backend/Pi credential handling,
execution UID and migration are unchanged. No phone tests, key reads/migration,
signed release, uploads, account changes, paid inference or rootfs regeneration
were performed in this checkpoint. `seed_version.json` remains user-modified and
was excluded from commits.

## Implemented broker corrections

### Exact numeric values

`BoundedJson` now parses JSON numbers as `BigDecimal` and serializes through Moshi
`JsonWriter.jsonValue`, retaining exact numeric values without binary floating-
point rounding. Integer controls use exact conversion before existing bounds;
decimal options compare against the same exact bounds and retain their values.
Large integer and precise decimal tool-schema enums no longer change silently.
Original number spelling is not guaranteed. Representable exponents stay compact;
unrepresentable scales fail closed. Existing wire/tree/UTF-8/duplicate limits are
unchanged. No authorization or numeric policy bounds changed.

### SSE terminal completion

A fully framed `[DONE]` after a recognized finish reason is now terminal. Success
is emitted without waiting for HTTP EOF. Later bytes are not interpreted; this
intentionally replaces the former duplicate-DONE rejection after the terminal
boundary. Malformed/error/truncated/no-finish streams before DONE remain failures.
Existing framing/line/event/frame-count/upstream-byte caps, cancellation and
constant sanitized errors remain. No timeout constants changed. Keepalive-only
streams still do not reset the kernel's semantic-progress cap; changing that
policy requires separate acceptance.

## Tests and review

Workers observed meaningful pre-fix failures:

- Numeric regressions: 8 schema tests, 4 failures for enum/control precision and
  rounding acceptance. Final focused schema/client run: 10 + 12 tests, no failures.
- SSE regressions: 12 client tests, 2 failures for waiting on an unfinished body
  and interpreting bytes beyond DONE. Final client run: 12 tests, no failures.
  The open-body fixture advertises one more Content-Length byte than it sends;
  KEEP_OPEN alone with a complete body would not prove the behavior.
- One added exponent test initially chose a value BigDecimal can represent; the
  test was corrected to an actually unrepresentable exponent, not production
  behavior changed to satisfy a bad expectation.
- Concurrent Gradle runs initially collided on shared test-result output. Subsequent
  focused and final checks were serialized. No passing result is inferred from
  the collided run. An interrupted first post-merge run also reported a chat
  WebSocket failure; later complete Python runs passed without a related code edit.

Independent static review approved both scoped fixes, including Moshi writer
behavior and all exact-integer callers. It found no Important issue. This is not
an independent device/security-boundary acceptance.

Parent verification after both fixes:

| Command / evidence | Result |
| --- | --- |
| `make verify` | Exit 0: 320 Python tests; scoped Ruff/mypy; app/contract/core JVM and debug lint |
| App debug JVM XML | 438 tests, 0 failures/errors/skips |
| Contract debug JVM XML | 9 tests, 0 failures/errors/skips |
| Credential-core debug JVM XML | 7 tests, 0 failures/errors/skips |
| `node --test android/app/src/test/js/device-sdk.test.cjs` | 16 passed |
| `make verify-play-tools` | 48 fixture tests passed |
| APK inventory and runtime-tools shell suites | Both passed |

Existing Starlette/httpx deprecation warning remains. These local checks do not
cover release-variant packaging, signed delivery, probe execution or Play policy.

## Next gates

1. The factory launch-admission/confirmation prerequisite is a separate local batch;
   safe service Stop/timeout is still not implemented by these broker fixes.
2. Real inference pipe/Binder/death composition, consistent session/request/grant
   lifetimes and real Android networking need isolated synthetic-device acceptance.
   Keep endpoints unavailable until that and final composition pass.
3. Execute exact bundled-Pi broker adapter, move all execution paths to companion
   UID, complete coordinated Settings cutover and crash-safe migration, then verify
   adversarial production UID and installed-signing/delivery boundaries.
4. Final provider scope must be explicit: the protected branch starts with OpenRouter;
   it is not equivalent to the full legacy provider catalog. No raw-key fallback
   may mask incomplete protected support.
5. [Continuous-background policy review](2026-11-04-continuous-runtime-policy.md)
   confirms the current dataSync type conflicts with indefinite hosting. No silent
   specialUse switch or uptime guarantee is made.
6. Reporting/safeguards, final privacy contacts/hosting, matching-source/notices,
   signed 16 KB/device acceptance and owner Play account/publication remain open.
