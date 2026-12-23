# FINDINGS — pass 25 (2026-12-23)

One approved physical-device run of the pass-24 isolated shortcut fixture on
the Samsung SM-G986U1 (Android 13, API 33, user 0). No commit, push, Gradle
build, NDK, re-sign, Manager update, launcher pin operation or external
publication was performed. Candidate remains internal.

## Locked inputs verified

- Project root: `C:\Users\Admin\PhantomSU-QA\pass24-20261222202107`
- `FINDINGS-pass24.md` present.
- Host APK: `app/build/outputs/apk/debug/app-debug.apk`
  - 28,346,910 bytes, SHA-256
    `76aa315e38bc37081320c9403c5c4f2999f7ad11e740c63d3658f1276f5d6a9f`
- Test APK: `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`
  - 2,514,537 bytes, SHA-256
    `af86d2e5990fc0f13256f26bf777c03a003a33f1be2df36ef55dc00db22b9c28`

The companion `PhantomSU-Pass-25.py` was not present on the workstation. An
equivalent reviewed local procedure was written at
`C:\Users\Admin\PhantomSU-QA\pass25-procedure.py`. It enforces the same input
hashes, package collision refusal, exact method selection, execution receipt,
installed-digest checks and conditional cleanup. One procedure was used and
the run was not repeated.

## Preflight (read-only, passed)

- Device: SM-G986U1, API 33, user 0, ADB state `device`.
- Fixture host and test packages absent before installation.
- `pm list instrumentation` had no `shortcutfixture` entry.
- Manager `com.phantomsu.app` present, digest
  `889dc2b640ccf2ae7318c8cba4e6b568c241cd8c80e7f722441d4ac6fd672477`.
- Observed shortcuts: 0 entries for `com.phantomsu.app`.
- No earlier `receipt.json` or `result.json` in `pass25-one-run`.
- Output: `mode: read_only`, `preflight: passed`, both methods `not_run`.

## Installation and verification

- Host installed fresh with replacement disabled: Success.
- Test APK installed fresh with replacement disabled (`-t` for test-only): Success.
- Installed host digest matched `76aa315e...`.
- Installed test digest matched `af86d2e5...`.
- Instrumentation registration verified:
  `com.phantomsu.shortcutfixture.test/androidx.test.runner.AndroidJUnitRunner (target=com.phantomsu.shortcutfixture)`.

## Method outcomes (separate)

| Method | Result | Starts | Terminal success | Summary | Wall duration | Instrumentation time |
| --- | --- | --- | --- | --- | --- | --- |
| `FixtureRetryTest.callbackAllowsAnotherRetry` | passed | 1 | 1 | `OK (1 test)` | 2.287 s | 1.540 s |
| `FixtureRetryTest.timeoutAllowsAnotherRetry` | passed | 1 | 1 | `OK (1 test)` | 2.076 s | 1.468 s |

Each invocation also ended with `INSTRUMENTATION_CODE: -1`. Outputs are in
`callbackAllowsAnotherRetry.txt` and `timeoutAllowsAnotherRetry.txt`.
No failure, skip, crash or zero-test run occurred.

## Cleanup

- Test package digest re-checked before removal; matched. Uninstalled: Success.
- Host package digest re-checked before removal; matched. Uninstalled: Success.
- Both temporary packages absent afterward.
- Manager present and unchanged:
  `889dc2b640ccf2ae7318c8cba4e6b568c241cd8c80e7f722441d4ac6fd672477`.
- Observed shortcuts after: 0 entries for `com.phantomsu.app`.
- No remaining temporary packages or device files from this run.

## Unexpected UI and unobserved state

- No real Samsung launcher prompt was expected or requested; the fixture used
  an inert in-memory publisher. No launcher pin operation was observed.
- Screenshots were not captured. Test output only shows the runner result.
- Manager UI, phone settings, credentials, permissions and existing shortcuts
  were not modified.
- Device serials and wireless endpoints are not stored in the evidence files.

## Evidence files (new directory)

`pass25-one-run/`: `operations.txt`, `receipt.json`, `result.json`,
`callbackAllowsAnotherRetry.txt`, `timeoutAllowsAnotherRetry.txt`,
`FINDINGS-pass25.md`.

## Judgments

- Isolated Compose behavior on the physical S20+: **passed** for these two
  methods. The in-memory publisher confirmed the existing-pin, explicit retry,
  delayed-callback and timeout retry paths with stable shortcut ID and fresh
  attempt IDs.
- Current full Manager acceptance: **blocked**. This pair uses a fake
  publisher and the separate `com.phantomsu.shortcutfixture` application ID;
  it cannot establish real Samsung launcher integration or in-place Manager
  upgrade behavior for build 45.
- Distribution readiness: **blocked / not ready**. Real launcher integration,
  production signing, directory migration, provider recovery and full-device
  verification remain open. Release stays internal.
