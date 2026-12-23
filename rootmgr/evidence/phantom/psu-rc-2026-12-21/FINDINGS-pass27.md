# Pass 27 · Manager backup recovery, accessible UI and current Android test pair

## Scope and start state

- Repository: `Ragnarok93/PhantomSU`, branch `Release-Candidate`. The local
  checkout was on `7aa4c86` and was fast-forwarded safely to the pushed
  `9a31ed7` before pass-27 edits; local and remote matched and the tree was
  clean. Local work was preserved; there was no reset or force-push.
- Governing documents read before changes: `AGENTS.md`, pass 26 findings, the
  device validation checklist, the parity matrix and the pass-27 engineering
  prompt. No newer commits were present.
- Source commit: [aa1ea32](https://github.com/Ragnarok93/PhantomSU/commit/aa1ea32fc92d688a541703761400f9f5cd1bfd97)
  (`fix(manager): serialize settings backup I/O and align recovery notices`).
  This findings file and its sanitized evidence are in the following
  documentation commit; the final branch, tracking and live remote SHAs are
  reported in the delivery note.
- The Android test APK was built from source commit `aa1ea32` (version code 54).
  The installed Manager and the owner's preferences/journal were not changed.
  Phone access was read-only (inventory and temporary APK pull only; the
  temporary copy was removed). No installation, package removal, data clear,
  credential change, grant, module change, launcher mutation or reboot was
  performed.

## Host baseline on 9a31ed7

Fresh XML and lint were produced on WSL Ubuntu 24.04 with JDK 21, Gradle 9.7.1,
SDK platform 37.2 and build-tools 36.0.0. Evidence is under
[`pass27/baseline/`](pass27/baseline/).

| Check | Baseline 9a31ed7 | GitHub baseline e3e74fb |
| --- | --- | --- |
| JUnit | 365 tests in 58 suites, 0 failures, 0 errors, 0 skipped | 365 tests in 58 suites, 0 failures, 0 errors, 0 skipped |
| Repository report checker | PASS | PASS |
| Python report regression suite | 13 tests OK | — |
| Lint | 0 errors, 71 warnings, 9 hints | 0 errors, 72 warnings, 9 hints |

- All eight pass-26 backup cases ran: six in `BackupRecoveryTest` and two in
  `BackupStorageTest`, each exactly once. The Chinese shortcut switch test
  `ShortcutRetryComposeTest.iconRowExposesSwitchStateAndAnnouncesPinFeedback`
  and all four previously required Compose methods ran exactly once.
- Lint count difference from the GitHub baseline: local baseline has 71 warnings
  vs 72 on GitHub. Against pass-21 lint, local baseline adds two version notices
  (`GradleDependency` 6→8, `NewerVersionAvailable` stays 2); the GitHub baseline
  documented three additional version notices. No suppression or version bump
  was used. This one-notice local difference is pre-existing and is not a code
  regression.
- `python3 tools/test_report_check.py` passed separately (13 tests). The
  relevant baseline logs, JUnit XML, lint XML, checker JSON and Python test log
  are saved; absolute workstation paths in lint/build logs were replaced with
  `app-root/`.

## Manager code review and changes

Reviewed `BackupRestore`, `SettingsBackup`, `BackupSettingsScreen`,
`BackupRecoveryTest` and `BackupStorageTest`. The previous screen performed
blocking storage work on the UI thread, held a snapshot outside the import task
(a stale-preview race), had no busy gate against competing actions, did not carry
recovery `PENDING` into the Manager notice/error mapping, and left host
appearance state stale after a restored appearance preference. The preflight
tool ignored version mismatches (`or True`) and did not check variant, debug test
activity, sizes or APK hashes.

Changes in `aa1ea32`:

- `BackupSettingsScreen` now takes an injectable `CoroutineDispatcher`
  (default `Dispatchers.IO`). Initial recovery plus snapshot load, export
  read/encode/write, import read/decode/preview and restore apply all run off the
  UI thread under a `Mutex`. A shared `running` counter drives visible progress
  and disabled export/import/restore actions; initial recovery and restore block
  competing actions, while an explicit import callback can queue only behind the
  lock. Import computes the snapshot and diff inside the locked task, preventing
  stale previews while recovery is running. Restore recomputes the current
  snapshot after apply.
- Cancellation before commit remains possible: cancelling the document picker,
  dismissing the restore dialog or choosing Cancel writes nothing. A partial or
  failed restore never shows the success toast; only a null restore result shows
  `mgr_bak_restored_toast`. Appearance restore no longer calls
  `Activity.recreate()`; the screen refreshes its own snapshot and shared
  appearance revision drives host theme/navigation/language refresh.
- Added shared `backupRecoveryOutcome()` classification, mapped
  `BackupRecoveryOutcome.PENDING` to the existing
  `mgr_bak_recovery_pending` message, and made `ManagerApp` and
  `BackupSettingsScreen` use the same classification/string resources. The
  Manager feedback card now colors and marks error messages with error semantics.
  Chinese `mgr_msg_recovery_recovered` and `mgr_msg_recovery_corrupt` wording is
  aligned with the Backup screen strings while conserving placeholders.
- `AppearancePreferences.restoreBackup` increments a shared `revision` StateFlow
  after a successful non-empty commit; `PhantomSuTheme` and `PhantomSuApp` observe
  it so theme, navigation, language and other appearance state refresh without
  restarting the activity. `SettingsBackup.current` is synchronized alongside
  restore/recovery.
- The backup schema and exported data were not changed.
- `PhantomSU-Device-Preflight.py` now checks and reports package, target package,
  test runner, variant/debuggable, `androidx.activity.ComponentActivity` test
  activity, version, APK sizes, SHA-256 values and full certificate SHA-256
  digests. It requires target package, test package, runner, signer, version,
  host debuggability and host debug test activity (plus optional current-source
  manifest/APK checks) for result 0. Output omits serials and local paths.

## Screen-level regressions

Added `BackupScreenTest` (13 tests, Robolectric API 33) using an injected
dispatcher, a fake `ActivityResultRegistry`, `ShadowContentResolver` input
streams and `ShadowToast`:

- Unreadable journal in disposable app data, English and Simplified Chinese:
  recovery failure is shown with Compose error semantics, no successful-restore
  toast appears, the journal bytes and previous preferences survive.
- Valid interrupted journal recovers once, sets preferences from the previous
  snapshot, removes the journal and shows the recovered notice; disposing and
  recreating the screen shows no notice replay and no toast.
- Import cancellation leaves preferences unchanged and shows the cancellation
  notice. A restore attempted with an unreadable journal fails with the error
  notice, no success notice/toast, and preserves the journal and preferences.
- Selective appearance restore changes only appearance, leaves settings
  untouched, bumps the appearance revision and shows exactly one success toast.
- Recreating the screen while a preview dialog is open does not launch the
  import a second time (one registry launch only; rotation/remount safety).
- Slow recovery shows progress, keeps export/import disabled, exposes no stale
  contents before completion, and runs storage work on a non-main thread. Slow
  import shows progress, disables competing export/import actions and keeps the
  preview/restore dialog closed until the import task completes.
- Manager/Backup notice and error mappings agree for `RECOVERED`,
  `CORRUPT_JOURNAL`, `PENDING` and `FAILED` in English; Chinese recovered and
  unreadable strings match the Manager core strings. Appearance restore bumps
  the revision and refreshes the host `PhantomSuTheme` color scheme.
- These tests simulate restart and interrupted storage with disposable
  application data. They do not kill a process or prove physical process-death
  behavior; no real journal or owner preference was touched.
- Because the screen does not expose a preference-commit fault injector for real
  stores, direct screen recovery failure covers the unreadable-journal branch;
  `PENDING` rollback/cleanup failures are covered by the transaction tests and
  the classification/notice agreement tests.

## Final host verification on aa1ea32

Command (WSL Ubuntu 24.04, no configuration cache, no daemon, two workers):

```sh
sh gradlew.lf :app:testDebugUnitTest :app:lintDebug \
  :app:compileReleaseKotlin :app:assembleDebugAndroidTest \
  --console=plain --no-configuration-cache --no-daemon --max-workers=2
```

Result: `BUILD SUCCESSFUL in 8m 42s`, 91 actionable tasks. Evidence is under
[`pass27/final/`](pass27/final/).

| Check | Final result on aa1ea32 | Delta vs local baseline |
| --- | --- | --- |
| Gradle JUnit XML | 378 tests in 59 suites, 0 failures, 0 errors, 0 skipped | +13 tests, +1 suite |
| Repository report checker | PASS (required methods once each) | PASS |
| Python report regression suite | 13 tests OK | unchanged |
| Android lint | 0 errors, 70 warnings, 9 hints | warnings 71→70, hints unchanged |
| `:app:compileReleaseKotlin` | passed | — |
| `:app:assembleDebugAndroidTest` | passed | — |

The lint delta is one pre-existing `UseKtx` warning removed in
`AppearancePreferences.kt` after the restore refactor; no new issue ID or hint
was introduced. Against the GitHub baseline's 72 warnings, the final local count
is 70 (72 − 1 pre-existing local version-notice difference − 1 removed
`UseKtx`). Selected method counts and names are recorded in
[`selected-test-methods.txt`](pass27/final/selected-test-methods.txt).

## Current Android test pair

The test APK was built from `aa1ea32` (`git rev-list --count HEAD` = 54). The
debug host merged manifest (`package=com.phantomsu.app`, `versionCode=54`,
`debuggable=true`) contains `androidx.activity.ComponentActivity`; a full
debug host APK was not assembled in this pass because the local WSL toolchain
still lacks the NDK/Rust pieces for a clean native APK build.

| Item | Test APK value |
| --- | --- |
| File | `PhantomSU-v0.1(54)-debug-androidTest.apk` |
| Size | 1,128,107 bytes |
| SHA-256 | `207256c51893bae98bfcb14f1c736df7d130f9939d367ff2c67f41407e0550bd` |
| Package | `com.phantomsu.app.test` |
| Target package | `com.phantomsu.app` |
| Instrumentation runner | `androidx.test.runner.AndroidJUnitRunner` |
| Variant / debuggable | debug / true |
| minSdk / targetSdk | 31 / 37 |
| versionCode / versionName | empty / empty (instrumentation APK declares none; output metadata reports 0) |
| Signer certificate SHA-256 | `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae` |

Both required methods in `com.srm.manager.ui.ShortcutDialogInstrumentedTest`
are present in the APK DEX: `freshStateRendersAndSendsNoRequest` and
`cancelRetryTimeoutIssuesOneAttemptPerTap` (see
[`androidtest-methods.txt`](pass27/final/androidtest-methods.txt)).

Preflight was run read-only with the extended tool against the approved phone.
The sanitized result is [`preflight.json`](pass27/final/preflight.json);
result is **1** because the installed host is not a compatible test host:

| Check | Installed Manager on SM-G986U1 |
| --- | --- |
| Package / target | `com.phantomsu.app` / matches test target |
| Version | 45 (expected current-source 54) |
| Size | 4,406,991 bytes |
| SHA-256 | `889dc2b640ccf2ae7318c8cba4e6b568c241cd8c80e7f722441d4ac6fd672477` |
| Signer certificate SHA-256 | `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae` |
| Variant / debuggable | release-or-internal / false |
| Debug test activity | false (`androidx.activity.ComponentActivity` absent) |

The installed build-45 signer matches the new local test APK signer, but that
matching signature alone is insufficient: the host version is 45 instead of 54,
it is not debuggable and it has no debug test activity. The CI build 52 from
`e3e74fb` has signer `4434511a62b153126047864ee7d7c5ba8fd5cced39c3b93249cf2d2f3cf88b62`
and cannot update build 45. Full keys remain private; no keystore, package
removal or data clear was performed.

First missing prerequisite for full Manager instrumentation: an authorized,
current-source debuggable host APK and matching test APK whose host manifest
contains `androidx.activity.ComponentActivity`, plus approval for the exact
package pair and a reversible test/cleanup plan. No phone installation or
instrumentation run was authorized; the runner was not invoked. The tests use
an in-memory publisher and do not establish real Samsung launcher behavior.

## Device, TalkBack, process-death and launcher status

Read-only inventory confirmed the approved device is `SM-G986U1`, Android 13
(API 33), user 0, `arm64-v8a`; installed Manager facts above; the test package
`com.phantomsu.app.test` is absent. USB and wireless ADB entries refer to the
same physical device; identifiers are omitted. No phone mutation was made, so
the previous baseline and the primary phone screen credentials remain unchanged.

Not performed, and reported independently:

- **Full Manager instrumentation / per-method transcripts:** blocked by the
  first missing prerequisite above plus exact-pair approval. No start, terminal
  or cleanup transcript exists for pass 27.
- **Real Samsung launcher behavior:** not exercised; would require separate
  authorization and a compatible installed host. No icon toggle, focus,
  checked-state, spoken-feedback, retry/cancel or baseline restore was observed.
- **TalkBack, visual inspection, English/Chinese at scale 2.0 in both
  orientations:** not inspected on device. Would require the compatible host
  and authorized device procedure. No visual or accessibility claim is made
  from Robolectric.
- **Real authentication / secure lock:** not attempted. Primary phone screen
  credentials are unchanged; actual authentication remains blocked unless an
  authorized physical target already has a secure lock.
- **Process loss:** only disposable-data restart simulation and transaction
  tests were run. Killing a process with a real journal or overwriting the
  owner's preferences is not authorized and was not done. First prerequisite:
  an approved target with disposable test data and an explicit reversible plan.
- **Production signing, upgrade continuity, provider metadata recovery,
  directory migration and historical grant attribution:** unchanged and open.
  No release was published and signing policy was not changed.

## GitHub Actions

The source commit `aa1ea32` triggered:

- [Manager checks (non-release), run 51254816323](https://github.com/Ragnarok93/PhantomSU/actions/runs/51254816323)
- [Build PhantomSU APK, run 51254816337](https://github.com/Ragnarok93/PhantomSU/actions/runs/51254816337)

Both workflows completed successfully on `aa1ea32`:

- **Manager checks (non-release), run 51254816323: success.** Jobs: Manager checks
  (no signing) and Optimized nonproduction Manager smoke (debug-signed, not
  distributable). The report gate requires the JUnit, lint, release Kotlin
  compile, host C/integration and Python report checks to pass. This confirms
  the GitHub runner result for the same source commit; it is not a device run.
- **Build PhantomSU APK, run 51254816337: success.** This built the internal
  nonproduction CI APK for `aa1ea32`; it is not the local test APK and was not
  installed or used on the phone. Its signer differs from the installed build 45
  (as did CI build 52 from `e3e74fb`, signer `4434511a…8b62`).

GitHub run/job URLs and artifact lists are in
[`pass27/final/ci-results.txt`](pass27/final/ci-results.txt). The successful
`Manager checks` run applies to source commit `aa1ea32`; the later
documentation/evidence commit is docs-only and does not change the verified
Manager source or the local APK identity.

## Verdicts

- **Full Manager acceptance:** **not verified.** The host suite, lint, release
  Kotlin compilation and androidTest assembly pass on `aa1ea32`, but the approved
  phone still has build 45 (not debuggable, no debug test activity, older
  version). Instrumentation, real Samsung launcher behavior, TalkBack, visual
  and translated layout checks, secure-lock authentication, process-death
  behavior, production signing/upgrade continuity, provider recovery, directory
  migration and historical grant attribution remain open.
- **Public distribution:** **not approved.** Keep the candidate internal.
  Production signing/upgrade continuity and the open device/security gates
  above block public distribution. No release or signing-policy change was made.
