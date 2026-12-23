# Pass 33 · Diagnostics export and physical acceptance decision

**Decision: internal testing only.** No physical gate changed. The last recorded full Manager on the SM-G986U1 was build 45. Host tests, a generated APK and a device result answer different questions.

Source: `0357da709c5252dc335f9de973bbef43983a69e0` (fast-forward from `2930f62`), code commit `00579729dc808c5356bf60f209bf2f5ee30fe1f2`.

## Physical acceptance decision

No compatible, owner-approved current-source debug host and matching test APK pair exists. No new information changed that state, so this pass ran no phone command, no preflight rerun and no installation, removal, data clear, key, launcher, module or settings change. The missing prerequisite is recorded once here and further device checks stay unscheduled until the input changes:

| Known input | Observation | Why it cannot host the physical gate |
| --- | --- | --- |
| Installed Manager build 45 (`c5228023…b8ae`) | Last observed phone installation. | It is the release build without the debug test activity. |
| Pass-27 test APK (version 54, same certificate) | Requires a debug host with the test activity. | It is not a host. |
| Pass 25 fixture run | One permitted fixture run already consumed. | The fixture is not replayed and not reused as a substitute. |
| CI build 66 `PhantomSU-v0.1(66)-arm64-v8a-release.apk` | Certificate `cdd78a67…2441a` differs from build 45. | It cannot update the installed Manager in place. A CI artifact is not a reviewed physical pair. |

No pair handoff is presented because no pair exists. Rollback does not apply without an installation. The earlier physical runner still exercises two shortcut methods only and cannot prove diagnostics, launcher or authentication acceptance.

## What changed for users

Two defects were reproduced in the Diagnostics export path and fixed. Settings backup and the separate Audit export are unchanged.

1. **Saving ran on the UI thread.** The save result opened the document output stream and wrote all bytes on the main thread. The archive section now writes on an injectable storage dispatcher, shows a working row while the write runs and keeps the UI responsive.
2. **Recreation during an outstanding save lost the pending copy silently.** The first fragment kept the pending text in composition state only. After an activity recreation the document result arrived with no pending copy, so the app opened and wrote nothing and showed no message; the provider destination was left empty. The preview text and pending copy still stay in memory only, never in saved state or preferences. When a save result arrives without a pending copy, the app now opens no destination and shows a clear message (`mgr_diag_save_interrupted`, English and Chinese) that requires a fresh preview and save. Changing screen data after opening the preview still cannot add entries, because the preview and pending copy are immutable strings captured at preview time.

## Focused host verification

`DiagnosticsExportTest` uses a synthetic `ManagerSnapshot`, disposable `Uri` output streams and a capturing intent check in tests only. No real audit data, credentials, personal identifiers, external app or external service is used.

| Test | Result checked |
| --- | --- |
| `previewMatchesSavedBytesAndShareTextAndRejectsLaterScreenData` | Preview text, saved UTF-8 bytes and `ACTION_SEND` chooser text are equal. A later snapshot change adds no entry to the pending copy. |
| `cancelledSaveWritesNothingAndNextPreviewStartsWithoutOptionalEntries` | Cancellation writes nothing, shows the cancelled message and the next preview starts with the audit opt-in off. |
| `failedWriteReportsErrorAndAReviewedRetrySavesOnce` | A failing provider reports the failure without success and a reviewed retry saves once. |
| `slowSaveRunsOffMainThreadAndSettlesAfterRelease` | Open and write run on a non-main dispatcher, the working row appears, and the saved message settles after release. |
| `recreationDuringPendingSaveRequiresFreshReviewAndDoesNotWrite` | Recreation while the document picker is pending opens no destination, shows the interrupted message, keeps no raw archive in preferences, requires a fresh preview with the opt-in off, and a new save succeeds. |
| `zeroOneAndManyEntriesFollowDefaultExclusionAndSinglePreviewOptIn` | 0, 1 and 60 synthetic entries: default exclusion, one-preview opt-in, last 50 entries only, reset on the next preview. |
| `chineseLargeFontPreviewKeepsLongEntryBoundedAndSavesReviewedText` | Simplified Chinese at font scale 2.0: opt-in off by default, long entry stays on one line of at most 500 characters, saved bytes equal the reviewed text. |

Activity recreation is not process death. These are Robolectric API 33 host results.

## Local verification and baseline comparison

Environment: existing WSL JDK 21 and Android SDK setup. Baseline is the same-environment local pass-31 result on `14a6f23` (`403` tests in `62` suites, lint `0` errors / `70` warnings / `9` hints). GitHub numbers are reported separately below.

- Focused `DiagnosticsExportTest`: 7 tests, 0 failures/errors/skips (`BUILD SUCCESSFUL in 4m 48s`).
- Full command `:app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin`: `BUILD SUCCESSFUL in 8m 26s`.
- JUnit: **415 tests in 64 suites**, 0 failures, 0 errors, 0 skips. Class and method comparison to the local baseline: **12 added methods** (the five pass-32 `DiagnosticsPrivacyTest` methods and the seven new `DiagnosticsExportTest` methods), **0 removed**, no duplicates, every required method once.
- Lint: **0 errors, 70 warnings, 9 hints**. Rule and message comparison to the local baseline: no difference.
- Current report checker: **PASS**, all 56 required methods once. The checker gate was not changed in this pass.
- Python suites: report checker 18 tests passed; physical runner helper 5 tests passed.
- No failed local run occurred; no threshold or check was changed.

Sanitized evidence is in [pass33](pass33/): JUnit XML, lint XML, checker JSON, baseline comparison, build log, Python log and the new-method list. No APK, signing material, private path, device identifier, raw archive or network endpoint is included.

## CI verification on the code commit

Both workflows on the code commit passed:

- [Manager checks (non-release) run 51397193941](https://github.com/Ragnarok93/PhantomSU/actions/runs/51397193941): jobs `Manager checks (no signing)` and `Optimized nonproduction Manager smoke (debug-signed, not distributable)` succeeded.
- [Build PhantomSU APK run 51397194274](https://github.com/Ragnarok93/PhantomSU/actions/runs/51397194274): job `Build PhantomSU APK` succeeded.

The GitHub baseline is `9e4d98b`: 408 tests in 63 suites, 71 lint warnings and 9 hints. The run lists the expected JUnit, lint, report-check and smoke artifacts. Artifact zips require GitHub authentication, so this pass did not download or re-parse CI XML; the local comparison above is the same-environment baseline check. Local lint is 70 warnings and 9 hints versus 71 on GitHub, a known environment difference kept separate.

## Verdicts

- **Actual physical gate changed:** No. No physical acceptance item moved and no device state changed.
- **Manager acceptance:** Partial. Host behavior for diagnostics export content, interruption and off-main-thread storage is verified; physical document provider, screen reader and physical interruption checks remain open.
- **Distribution:** Internal only. Production signing and upgrade continuity remain open, and no release was published.
