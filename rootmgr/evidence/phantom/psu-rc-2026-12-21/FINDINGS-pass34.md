# Pass 34 · Audit export path verification

**Decision: internal testing only.** No physical gate changed. The last recorded full Manager on the SM-G986U1 was build 45. Host tests, a generated APK and a device result answer different questions.

Source: `047e564830cf445f197edd3472b485c6e8639778`, code commit `98275c31f0014dc8380372193bbcbd56e01d0c8f`.

## Physical gate

The missing prerequisite recorded in [pass 33](FINDINGS-pass33.md) is unchanged: no compatible, owner-approved current-source debug host and matching test APK pair exists. CI build 66 has a different certificate from the installed build 45 and cannot update it in place. This pass ran no phone command, no preflight rerun and no installation, removal, data clear, key, launcher, module or settings change. Further device checks stay unscheduled until that input changes.

## What changed for users

Two defects were reproduced in the Audit screen export path and fixed. Audit filters, copy, share, Diagnostics, settings backup, template export and repository export are unchanged.

1. **Saving ran on the UI thread.** The document picker result opened the output stream and wrote all audit bytes on the main thread. The export now writes on an injectable storage dispatcher, shows a working row while the write runs and keeps the UI responsive.
2. **Recreation during an outstanding export lost the pending copy silently.** The pending audit text stayed in composition state only. After an activity recreation the document result arrived with no pending copy, so the app opened and wrote nothing and showed no message; the provider destination was left empty. The pending copy still stays in memory only, never in saved state or preferences. When a save result arrives without a pending copy, the app now opens no destination and shows a clear message (`mgr_audit_save_interrupted`, English and Chinese) that requires a fresh export. Changing the snapshot or a filter after opening the picker still cannot change the pending copy, because it is an immutable string captured at launch.

## Reproduced before fix

`AuditExportTest` uses synthetic `AuditEntry` data, disposable `Uri` output streams and a capturing intent check in tests only. No real audit data, credentials, personal identifiers, external app or external service is used.

Before the fix, the focused run completed 11 tests with 2 failures and 9 passes (`BUILD FAILED in 2m 56s`):

- `recreationDuringPendingExportShowsInterruptedAndRequiresFreshExport` failed with `ComposeTimeoutException` waiting for the interrupted notice after recreation during the pending picker.
- `saveRunsOffMainThread` failed with `AssertionError: open ran on main thread: [SDK 33 Main Thread @kotlinx.coroutines.test runner#2631]`.

The failing run and its JUnit XML are preserved in [pass34/prefix-focused-failing.log](pass34/prefix-focused-failing.log) and [pass34/prefix-focused-junit/](pass34/prefix-focused-junit/).

## Focused host verification

| Test | Result checked |
| --- | --- |
| `textAndJsonSaveAndShareMatchFilteredEvents` | Saved UTF-8 text bytes equal `auditText(events)`, JSON bytes equal `auditJson(events)`, and the share chooser type, subject and text match the selected format. |
| `filtersOrderDateRangeAndCopyUseSameFilteredEvents` | Query, application, operation, sort order, From/To dates, invalid date format and reversed range select the same events used for copy and export. Copy keeps the sensitive-clip flag. Invalid ranges disable copy, save and share. |
| `paginationKeepsPageSize50AndExportsAllFilteredEvents` | 55 entries show two pages at 50 per page; export contains all 55 filtered events. |
| `timeWindowChipsAndRetentionFilterOnlyTheView` | Last hour, 24 hours, 7, 30 and 90 days and the retention window filter the view counts; Any time restores all and the clear-unavailable text stays present. |
| `laterScreenDataDoesNotChangePendingExport` | Snapshot and filter changes after opening the picker add no event to the pending copy or saved bytes. |
| `cancellationWritesNothingAndShowsCancelledNotice` | Cancellation writes nothing, shows the cancelled notice and never shows saved. |
| `failedWriteReportsErrorAndReviewedRetrySavesOnce` | A failing provider reports the failure without success and a fresh retry saves once. |
| `recreationDuringPendingExportShowsInterruptedAndRequiresFreshExport` | Recreation while the picker is pending opens no destination, shows the interrupted notice, keeps no synthetic audit marker in preferences or files, and a fresh export succeeds. |
| `saveRunsOffMainThread` | With the production default dispatcher, stream open and write run off the main thread. |
| `slowSaveRunsOffMainThreadShowsWorkingRowAndSettlesAfterRelease` | A held storage dispatcher blocks off the main thread, the working row appears, and the saved notice settles after release with one write. |
| `emptyFilteredStateDisablesActionsAndClearingStaysUnavailable` | Empty history shows the empty text; a no-match filter disables copy, save and share; clearing device audit records remains unavailable and labelled. |
| `chineseLargeFontExportStaysLocalizedAndComplete` | Simplified Chinese at font scale 2.0 keeps labels and notices localized, saves the complete long synthetic detail and writes bytes equal to the reviewed full text. |

Activity recreation is not process death. These are Robolectric API 33 host results.

## Local verification and baseline comparison

Environment: existing WSL JDK 21 and Android SDK setup. Baseline is the same-environment local pass-33 result on `047e564` (`415` tests in `64` suites, lint `0` errors / `70` warnings / `9` hints, `56` required methods). GitHub numbers are reported separately below.

- Pre-fix focused `AuditExportTest`: 11 tests, 2 failed, 9 passed (`BUILD FAILED in 2m 56s`).
- Focused `AuditExportTest` after the fix: 12 tests, 0 failures/errors/skips (`BUILD SUCCESSFUL in 3m 41s`).
- Full command `:app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin`: `BUILD SUCCESSFUL in 7m 52s`. A first attempt was interrupted by the command timeout after the test task completed and before lint finished; its log is preserved as `pass34/full-build-interrupted.log` and the full command was run again to completion.
- JUnit: **427 tests in 65 suites**, 0 failures, 0 errors, 0 skips. Class and method comparison to the local pass-33 baseline: **12 added methods** (all in `AuditExportTest`), **0 removed**, no duplicates, every required method once.
- Lint: **0 errors, 70 warnings, 9 hints**. Rule and message comparison to the local baseline: no difference.
- Current report checker: **PASS**, all 56 required methods once. The checker gate was not changed in this pass.
- Python suites: report checker 18 tests passed; physical runner helper 5 tests passed.
- No threshold or check was changed.

Sanitized evidence is in [pass34](pass34/): focused JUnit XML, full JUnit XML (65 files), lint XML, checker JSON, baseline comparison, pre-fix failing log and JUnit, focused log, interrupted and final full build logs, Python log and the new-method list. No APK, signing material, private path, device identifier, raw audit data or private network endpoint is included.

## CI verification on the code commit

Both workflows on the code commit passed:

- [Manager checks (non-release) run 51433648263](https://github.com/Ragnarok93/PhantomSU/actions/runs/51433648263): jobs `Manager checks (no signing)` and `Optimized nonproduction Manager smoke (debug-signed, not distributable)` succeeded.
- [Build PhantomSU APK run 51433648024](https://github.com/Ragnarok93/PhantomSU/actions/runs/51433648024): job `Build PhantomSU APK` succeeded.

The GitHub baseline is `9e4d98b`: 408 tests in 63 suites, 71 lint warnings and 9 hints. Artifact zips require GitHub authentication, so this pass did not download or re-parse CI XML; the local comparison above is the same-environment baseline check. Local lint is 70 warnings and 9 hints versus 71 on GitHub, a known environment difference kept separate.

## Verdicts

- **Actual physical gate changed:** No. No physical acceptance item moved and no device state changed.
- **Manager acceptance:** Partial. Host behavior for Audit export content, filtering, pagination, time windows, copy, cancellation, failure, interruption and off-main-thread storage is verified; physical document provider, share chooser, rotation/process death and screen-reader checks remain open.
- **Distribution:** Internal only. Production signing and upgrade continuity remain open, and no release was published.
