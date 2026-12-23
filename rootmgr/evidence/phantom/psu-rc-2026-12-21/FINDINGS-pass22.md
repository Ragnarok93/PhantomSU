# FINDINGS — pass 22 (2026-12-23)

Branch `Release-Candidate`, HEAD `4b011e5ad189ea18f6f176f76b710a86f9d4a48b`,
tracking `origin/Release-Candidate` at the same SHA. Pass-22 work is uncommitted.
No commit, push, PR, repository creation, workflow dispatch or cancellation was
performed. Candidate remains internal.

## Physical device baseline

- Model: SM-G986U1 (Galaxy S20+), Android 13, API 33, user 0, ABI arm64-v8a.
- ADB serial selected explicitly; serials and wireless endpoints are not recorded.
- Installed Manager: package `com.phantomsu.app`, versionName `0.1`,
  versionCode `45`, targetSdk 37, minSdk 31, ABI arm64-v8a.
- Installed Manager SHA-256: `889dc2b640ccf2ae7318c8cba4e6b568c241cd8c80e7f722441d4ac6fd672477`
  (build 45, debug signer fingerprint `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae`).
- First install 2026-12-19 23:03:41; last update 2026-12-22 07:12:56.
- Baseline settings: locale en-US, font scale 1.3, auto-rotation on,
  dark theme enabled (secure ui_night_mode 2).
- No PhantomSU shortcuts present (dumpsys shortcut: 0 shortcuts, 0 bitmap size).
- No PhantomSU test package installed (`com.phantomsu.app.test` absent).
- Relevant screenshot: `pass22/pass22-home.png` (main screen, build 45).

## Installed Manager and test APK pairing

- Test APK: `build/app/outputs/apk/androidTest/debug/PhantomSU-v0.1(47)-debug-androidTest.apk`,
  SHA-256 `d43a4d7a1802498413a7b95def6d0c46d1af131a3adc41823ec1f28d42b091e7`,
  package `com.phantomsu.app.test`, target package `com.phantomsu.app`,
  runner `androidx.test.runner.AndroidJUnitRunner`.
- Preflight tool: `PhantomSU-Device-Preflight.py` (new), result 1 (mismatch).
  - Target package match: true.
  - Signer match: false. Installed Manager signer
    `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae`
    vs test APK signer
    `37a33801970045a8ca87ef8db58f5c16979ceffcf9a606840a45218697fbec2f`.
- No compatible test package exists for the installed Manager. The Manager was
  left untouched. No install, uninstall or data change was performed.

Verdict: **blocked** (signer mismatch; first failed prerequisite is an
authorized source-matched Manager build signed with the same key as the test
APK, or a test APK signed with the internal debug signer).

## Instrumented cases

- `com.srm.manager.ui.ShortcutDialogInstrumentedTest.freshStateRendersAndSendsNoRequest`
  Expected: dialog renders, "Pin shortcut" enabled, no request sent.
  Result: **not run** (blocked by signer mismatch).
- `com.srm.manager.ui.ShortcutDialogInstrumentedTest.cancelRetryTimeoutIssuesOneAttemptPerTap`
  Expected: one attempt per tap, matching shortcut ID.
  Result: **not run** (blocked by signer mismatch).
- No zero-exit, skipped or aborted runner was counted as a pass.
- Tooling added: `tools/run-instrumented-tests.sh` now has a physical-device
  mode that verifies model, API, user and package pair and refuses destructive
  setup; refusal paths tested locally (bad serial refused, identity verified).

## Samsung launcher interactions

- Installed build is 45, which predates pass-17/18/19/20 shortcut changes.
  Pass-21 code was not present on the phone. No interaction was claimed to run
  pass-21 code.
- No shortcuts existed at baseline; no test shortcut was created or removed.
- No Samsung shortcut interactions were executed. Interaction matrix items
  (fresh request/Cancel, retry/Add, reopen/Already pinned, repeat prompt/Cancel,
  dismiss A/open B, rotate/recreate) remain **not run**.
- Accessibility, large text, landscape, focus order, clipped controls and retry
  labels were not changed. Baseline font scale 1.3 and dark theme recorded.
- Secure lock: phone has no test change; authentication testing left open for an
  authorized device already configured with a secure lock.

Verdict: **not run** (no compatible test package; no authorization to alter
launcher state).

## Recovery

- No recovery, rollback, interrupted restore or corrupt-journal test was run on
  the phone. Provider metadata recovery remains open.

Verdict: **not run**.

## State comparison

- Before: build 45, 0 shortcuts, no test package, font scale 1.3, dark theme,
  en-US, auto-rotation on.
- After: identical. No files, shortcuts, settings or credentials were changed
  on the phone. Local evidence added only.

## Remaining change to the phone

None.

## Checklist/parity/known issues

Updated only where evidence changed: device validation checklist notes build 45
as the last installed build and pass 22 as blocked on signer mismatch. Parity
matrix and known issues unchanged in substance.

## Independent decisions

- Manager parity: **partial / host-verified only**. Report validation and
  instrumentation compilation pass; physical device execution blocked.
- Distribution readiness: **not ready**. Production signing, clean native
  rebuild, directory migration, provider recovery, consent evidence and
  full-device verification remain open. Candidate stays internal.

## External actions

None. No commit, push, PR, dispatch, cancellation, repository creation or
device change occurred.
EOF
echo written