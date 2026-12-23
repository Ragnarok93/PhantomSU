# FINDINGS — pass 21 (2026-12-23)

Branch `Release-Candidate`, HEAD `4b011e5ad189ea18f6f176f76b710a86f9d4a48b`,
tracking `origin/Release-Candidate` at the same SHA. Pass-21 work is uncommitted.
No commit, push, PR, repository creation, workflow dispatch or cancellation was
performed. Candidate remains internal.

## Starting point

- HEAD and `origin/Release-Candidate` both `4b011e5`; working tree contains
  passes 17-20 edits (11 tracked + 10 untracked).
- Four Compose test methods verified present:
  `HostSmokeComposeTest.hostRendersContent`,
  `ShortcutRetryComposeTest.delayedCallbackArmsSecondRetry`,
  `ShortcutRetryComposeTest.timeoutArmsSecondRetry`,
  `ShortcutRetryComposeTest.lateCallbackForDismissedAttemptDoesNotAffectReopenedAttempt`.
- `git diff --check` clean.

## Report validation on real XML

- Tool: `PhantomSU-Report-Check.py` (Python 3.9+), placed at repo root.
- Run against fresh full-suite output (run id `pass21-20261222-191543`):
  57 files, 57 suites, 356 tests, 0 failures/errors/skips; lint 0 errors,
  69 warnings, 9 hints; all four required methods executed once.
- Exit status 0; JSON saved as `pass21/pass21-20261222-191543/manager-report-check.json`.
- Synthetic fixtures: `tools/test_report_check.py` covers passing baseline,
  missing reports, malformed XML, skipped required method, duplicate replacing
  a different method with unchanged total, and lint error. All six pass.
- Lint deltas recorded by issue ID and location via `--baseline-lint`.

Verdict: **passed** (local, real XML).

## GitHub runner execution

- Workflow inspected: `.github/workflows/manager-checks.yml` (push/PR to
  `Release-Candidate`, path-ignore `**.md`, workflow_dispatch; permissions
  `contents: read`). Fixture workflow remains dispatch-only and absent on `main`.
- Workflow updated to retain JUnit XML, lint XML and checker JSON as separate
  required artifacts (`if-no-files-found: error`), plus a report-validation step
  with its own raw outcome in the aggregate.
- No authorization to commit, push, dispatch or cancel was available.
- No remote run was performed.

Verdict: **blocked**. First failed prerequisite: authorization to create a
disposable branch or use an isolated test repository.

## Instrumentation compilation

- Added `app/src/androidTest/.../ShortcutDialogInstrumentedTest.kt` (2 cases),
  `testInstrumentationRunner`, and `androidTestImplementation` deps.
- `:app:assembleDebugAndroidTest` BUILD SUCCESSFUL with native tasks excluded
  (no NDK). APK: `build/app/outputs/apk/androidTest/debug/
  PhantomSU-v0.1(47)-debug-androidTest.apk`, SHA-256
  `d43a4d7a1802498413a7b95def6d0c46d1af131a3adc41823ec1f28d42b091e7`.
- Host debug APK not rebuilt (NDK absent); instrumentation APK is debug-signed
  by the standard Android debug key.

Verdict: **passed** (compilation only).

## Emulator execution

- Host inventory: JDK 21, Gradle 9.7.1, SDK platforms android-34/36/37.2,
  system images only `android-36.1/google_apis_playstore/x86_64`. No NDK, no
  Rust, no `adb` in PATH, no AVD directory, WSL stopped. No API 33 image.
- `tools/run-instrumented-tests.sh` provided for an explicitly named isolated
  target (bounded boot wait, report paths, cleanup, never selects a phone).

Verdict: **blocked**. First failed prerequisite: an API 33 (or compatible)
x86_64 system image or authorized spare device plus `adb`.

## Full Manager installation

- No APK installed or launched this pass. Production signing absent.

Verdict: **not run**.

## Physical Samsung behavior

- No device commands performed. Primary SM-G986U1 unchanged.

Verdict: **not run**.

## Recovery and accessibility

- `BackupRecoveryTest` exists and covers interrupted restore; no new defect
  reproduced this pass. Provider metadata recovery kept separate.
- TalkBack, translated layouts and secure-lock behavior remain unverified and
  recorded individually. Historical 03:14:52Z attribution stays unknown.

## File inventory (pass 21 additions)

- New: `PhantomSU-Report-Check.py`, `tools/test_report_check.py`,
  `tools/run-instrumented-tests.sh`,
  `app/src/androidTest/.../ShortcutDialogInstrumentedTest.kt`.
- Modified: `app/build.gradle.kts`, `.github/workflows/manager-checks.yml`.
- Evidence: `pass21/pass21-20261222-191543/` (JUnit XML, lint XML, checker JSON).
- No commit or push.

## Diff summary

- Test count: 356 (unchanged from pass 20; +0 this pass).
- New synthetic fixtures: 6, all passing.
- Signer category for tested package: Android debug key (instrumentation APK
  only; no production artifact).

## External actions

None. No commit, push, PR, dispatch, cancellation, repository creation or device
change occurred.

## Independent decisions

- Functional parity: **partial / host-verified only**. Report validation and
  instrumentation compilation pass; emulator, installation and Samsung behavior
  remain blocked.
- Distribution readiness: **not ready**. Production signing, clean native
  rebuild, directory migration, provider recovery, consent evidence and
  full-device verification remain open. Candidate stays internal.
EOF
echo written