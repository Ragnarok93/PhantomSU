# FINDINGS — pass 20 (2026-12-23)

Branch `Release-Candidate`, HEAD `4b011e5ad189ea18f6f176f76b710a86f9d4a48b`,
tracking `origin/Release-Candidate` at the same SHA. Pass-20 work is uncommitted
on top of passes 17-19. No commit, push, PR or workflow dispatch was performed.
Candidate remains internal.

## Starting state

- `git status --short --branch --untracked-files=all`: `## Release-Candidate...origin/Release-Candidate`,
  11 tracked edits, 10 untracked files. `git diff --check` and
  `git diff --cached --check` clean.
- Tracked edits: `.github/workflows/manager-checks.yml`, `BUILD-CHECKPOINT.md`,
  `CHANGELOG.md`, `KNOWN_ISSUES.md`, `UI-INTEGRATION-CHECKPOINT.md`,
  `app/build.gradle.kts`, `ManagerShortcuts.kt`, `ShortcutUi.kt`,
  `ManagerShortcutsTest.kt`, `docs/DEVICE_VALIDATION_CHECKLIST.md`,
  `docs/PARITY_MATRIX.md`.
- Untracked: `manager-checks-fixture.yml`, `HostSmokeComposeTest.kt`,
  `ShortcutRetryComposeTest.kt`, `FINDINGS-pass17/18/19.md`, and four files
  under `pass19/` (two test XML, lint XML, merged debug manifest).
- Remote has not advanced; local HEAD equals `origin/Release-Candidate`.

## Clean-copy reproducibility

A disposable copy was created at `C:/temp/phantom-pass20-clean` from the
intended tracked changes and reviewed new files, excluding build outputs,
`.gradle/`, `.kotlin/`, `local.properties` and raw evidence. It was given a
Windows SDK `local.properties` (gitignored). A SHA-256 manifest of 315 files is
saved as `pass20/clean-copy-manifest.sha256`.

| Gate | Expected | Observed | Revision/artifact | Environment | Evidence | Status |
| --- | --- | --- | --- | --- | --- | --- |
| Focused Compose tests | 3 named tests execute once and pass | 3 named tests executed once and passed (`hostRendersContent`, `delayedCallbackArmsSecondRetry`, `timeoutArmsSecondRetry`) | HEAD `4b011e5` + pass-20 edits | Windows, JDK 21, Gradle 9.7.1, SDK platform 37.2 | `pass20/TEST-...HostSmokeComposeTest.xml`, `pass20/TEST-...ShortcutRetryComposeTest.xml` | passed |
| Full unit suite | 355 tests / 57 suites, 0 failures | 356 tests / 57 suites, 0 failures, 0 errors, 0 skips (+1 new regression) | HEAD `4b011e5` + pass-20 edits | same as above | clean-copy test XML | passed |
| Lint | 0 errors, 69 warnings | 0 errors, 69 warnings, 9 hints | same | same | `pass20/lint-results-debug.xml` | passed |
| Release Kotlin compile | success | BUILD SUCCESSFUL | same | same | Gradle output | passed |
| Full assemble | blocked by missing NDK/Rust | not run | n/a | Windows has no NDK/Rust | n/a | blocked |

Note: running from a non-git copy fails the configuration cache because
`gitVersionCode` invokes `git rev-list --count HEAD` (exit 128). Use
`--no-configuration-cache` or a real git checkout. This is a reproducibility
limitation, not a test failure.

## Compose regression added

`ShortcutRetryComposeTest.lateCallbackForDismissedAttemptDoesNotAffectReopenedAttempt`
delivers a late callback for attempt A after dismissal and opening attempt B.
It asserts B keeps its own visible state, stable target and attempt identity;
no extra dispatch, success message or automatic retry occurs. Selection changes
are covered by switching from WebUI to Module action. Time is driven
deterministically with `mainClock.advanceTimeBy(...)`. The test passes in 10.36 s.

English and Simplified Chinese retry labels are present in resources:
`Pin again` / `再次固定`; `Already pinned.` / `快捷方式已固定。`. Host
verification of both locales is limited to resource presence; a locale-qualified
Robolectric run was not added in this pass.

## CI behavior

Workflows inspected: `.github/workflows/manager-checks.yml` and
`.github/workflows/manager-checks-fixture.yml`.

- Triggers: push/PR to `Release-Candidate` (path-ignore `**.md`) plus
  `workflow_dispatch`. Permissions `contents: read`. Concurrency cancels
  in-progress runs. No write permissions, no signing secrets, no deployment jobs.
- Required steps use `continue-on-error: true` with a final
  `if: always()` aggregate step that fails on any non-success outcome.
- Uploads use `if-no-files-found: error`.

No Actions-aware checker (`actionlint`, `yamllint`, PyYAML) is installed, so
validation was by manual review only.

The fixture is absent on the default branch (`main`): `git show main:...fixture`
fails. A dispatch-only workflow confined to a non-default branch cannot be
started by selecting that ref alone. Runner verification is therefore blocked on
authorization to create a disposable branch or use an isolated test repository.
No commit, push or dispatch was performed.

Local truth table (16 combinations of four binary outcomes plus missing,
skipped, cancelled and empty outcomes) matches the aggregate logic: only
all-success passes.

## Android user journey

Inventory: JDK 21, Gradle 9.7.1, Android SDK at
`C:/Users/Admin/AppData/Local/Android/Sdk` with platforms android-34/36/37.2 and
system images only `android-36.1/google_apis_playstore/x86_64`. No NDK, no
Rust, no `adb` in PATH, no AVD directory, WSL Ubuntu stopped. The app is
arm64-v8a only.

First point where the journey stops: there is no isolated API 33 (or arm64)
emulator image and no device authorization, so no APK can be installed or
launched. Compose interaction behavior is established only under Robolectric
API 33 on the JVM. Secure-lock, TalkBack, translated-layout, process-death,
interrupted-restore and Samsung-launcher behavior remain unverified.

## Unresolved release risks (unchanged)

- Directory permissions: source uses mode `0770` with GID 2000; existing device
  directories remain `0737`; migration unverified.
- Recovery: provider metadata replacement, rollback and interrupted restore
  unverified.
- Consent: 03:14:52Z grant remains unattributed.
- Production signing and clean native rebuild absent.
- Manager features carried forward as unverified: audit history, profile
  comparison, update handoff, soft restart.

## Blockers and smallest missing prerequisites

| Blocker | Owner | Smallest missing prerequisite |
| --- | --- | --- |
| Production signing | release owner | keystore + passwords in `local.properties` or env |
| Clean native rebuild | build owner | NDK (ONDK r30.1) and Rust toolchain |
| Directory migration on device | device owner | reviewed recovery plan, scoped target list, authorization |
| CI runner verification | repo owner | authorization to create disposable branch or isolated test repo |
| Android journey | test owner | arm64/API 33 system image or authorized spare device + adb |
| Provider recovery/rollback | feature owner | inert-file interrupted-replace test |
| Consent attribution | audit owner | contemporaneous evidence for the 03:14:52Z grant |

## File inventory (pass 20 changes)

- Modified: `KNOWN_ISSUES.md`, `BUILD-CHECKPOINT.md`, `UI-INTEGRATION-CHECKPOINT.md`,
  `docs/PARITY_MATRIX.md`, `CHANGELOG.md`,
  `app/src/test/kotlin/com/srm/manager/ui/ShortcutRetryComposeTest.kt`.
- New: `rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass20.md`,
  `pass20/clean-copy-manifest.sha256`, `pass20/TEST-...HostSmokeComposeTest.xml`,
  `pass20/TEST-...ShortcutRetryComposeTest.xml`, `pass20/lint-results-debug.xml`.
- No commit or push performed.

## Independent decisions

- **Manager functional parity:** the Manager shortcut pin flow, retry eligibility
  and Compose host behavior are reproducible and tested on a clean copy. Core
  Manager features (picker, update check, lock, backup, templates, audit) remain
  source-implemented and host-tested but not device-verified on this pass.
  Parity is **partial / host-verified only**.
- **Distribution readiness:** **not ready**. Production signing, clean native
  rebuild, directory migration, provider recovery, consent attribution,
  secure-lock/TalkBack and translated-layout verification remain open. Candidate
  stays internal.
EOF
echo "written"