# Pass 29 · Manager backup lifecycle and physical UI decision

## Scope and start state

- Repository: `Ragnarok93/PhantomSU`, branch `Release-Candidate`. The checkout was on `9191cf2` and was fast-forwarded safely to the pushed `6369e3c` before pass-29 edits; local work was preserved, the tree was clean, and there was no reset or force-push.
- Governing documents read before changes: `AGENTS.md`, the pass-28 findings, the [device validation checklist](../../../../docs/DEVICE_VALIDATION_CHECKLIST.md), the [parity matrix](../../../../docs/PARITY_MATRIX.md), and the [pass-29 assignment](../../../../docs/qa/PhantomSU-Pass-29-Engineering-Prompt.md).
- Source commit: [3d119f1](https://github.com/Ragnarok93/PhantomSU/commit/3d119f1f2fb81acbb3a30a3b93e783fea8283947) (`test(manager): cover backup export recreation and stale repository previews`). This findings file and the sanitized evidence are in the following documentation commit; the final branch, tracking and live remote SHAs are reported in the delivery note.
- The installed Manager was preserved. No phone command, installation, upgrade, removal, data clear, key, launcher or settings change was made. No real settings, credentials, approvals, modules or native backend were touched. The candidate stays internal and no release was published.

## Device decision

**First missing input, reported once:** an authorized current-source debuggable Manager host APK and matching test APK for the SM-G986U1 (Android 13 / API 33, arm64-v8a, user 0). No such pair is installed or available locally.

- The installed host remains build 45: 4,406,991 bytes, SHA-256 `889dc2b640ccf2ae7318c8cba4e6b568c241cd8c80e7f722441d4ac6fd672477`, signer `c5228023…b8ae`, version 45, not debuggable, no debug test activity.
- The only local test APK found is the pass-27 artifact from older source `aa1ea32` (`PhantomSU-v0.1(54)-debug-androidTest.apk`, SHA-256 `207256c51893bae98bfcb14f1c736df7d130f9939d367ff2c67f41407e0550bd`, version code 54). A version code or matching certificate alone does not establish source identity, so this combination was not used.
- `RUN_APPROVED_UI_TESTS`, `DEVICE_SERIAL`, `EXPECTED_*`, `TEST_APK` and `TARGET_AVD` remain unset. `adb` is not in PATH. Preflight was not rerun against build 45 and the pass-25 fixture was not replayed.
- No physical instrumentation, real Samsung launcher, TalkBack, secure authentication, rotation, physical 2.0 font or physical process-loss test ran. A production signing decision remains separate from debug testing.

## Offline backup lifecycle coverage

Added seven focused methods; backup schema, exclusions, selective restore, cancellation and verified cleanup are unchanged.

| Suite | New method | Coverage |
| --- | --- | --- |
| `BackupScreenTest` | `exportCancellationWritesNothing` | Cancelling the export picker opens no destination, writes nothing, leaves settings/appearance unchanged and shows no success notice or toast. |
| `BackupScreenTest` | `exportWriteFailureNeverReportsSuccess` | A provider write failure shows a localized failed-export error with error semantics, never the exported notice, no toast, keeps actions available and changes no settings. |
| `BackupScreenTest` | `staleRepositoryPreviewKeepsNewerConfigAndReimportRestoresOnlySources` | In Simplified Chinese, a same-count repository configuration change still differs in preview (`Repository sources differ (2 → 2)` localized). Changing the configuration again makes restore fail with the localized stale-preview error, error semantics, no success toast/journal, and the newer configuration survives. Re-importing and restoring only sources updates sources and source config while settings and appearance remain unchanged; the localized restored toast appears once and the journal is removed. Uses the fake local provider only. |
| `BackupScreenTest` | `emptyBackupAndStaleReviewAreUsableAtLargeFontInEnglish` | At font scale 2.0, an empty backup has all sections off, restore disabled and displayed, and cancel clears the review without journal or toast. Stale review shows the error semantics and leaves the newer value, journal and toast state unchanged. |
| `BackupScreenTest` | `emptyBackupAndStaleReviewAreUsableAtLargeFontInSimplifiedChinese` | Same large-font empty and stale-review checks in Simplified Chinese, including a check that the stale-preview message is localized. |
| `BackupScreenLifecycleTest` | `exportResultAfterActivityRecreationQueuesBehindRecoveryAndWritesRecoveredSnapshotOnce` | Launches the export picker, simulates an interrupted restore, recreates the host activity with `ActivityScenario.recreate()` while holding the new initial recovery, then delivers the already-open export result. While recovery is held the UI is busy and no destination is opened or written. After release, the destination is opened, written and closed exactly once with the recovered snapshot, the journal is gone and no toast is shown. Confirms two distinct activity instances; this is activity recreation, not composable removal or process death. |
| `BackupScreenLifecycleTest` | `activityRecreationDuringSlowWriteSettlesWithoutExtraDocumentRequestOrWrite` | Blocks the provider `OutputStream.write` on a single-thread executor, recreates the host activity with `ActivityScenario.recreate()` while the write is blocked, then releases it. The recreated activity settles without busy state, the old success notice is suppressed, the picker is launched once, and the destination is opened, written and closed once. |

The activity tests use a sibling test class with a test-owned activity lifecycle callback injecting Compose content into each created `ComponentActivity` and a fake `ActivityResultRegistry`; this exercises host activity recreation rather than removing and re-adding the screen composable. No test labels recreation as process death.

## Reproduced defect fixed

- Running the required WSL command `python3 tools/test_physical_ui_tests.py` failed on the initial Windows checkout because `tools/run-instrumented-tests.sh` had CRLF line endings: `set: pipefail: invalid option name`. Added `*.sh text eol=lf` to `.gitattributes` and restored the working copy to LF; both Python suites and `bash -n tools/run-instrumented-tests.sh` pass.
- No Manager backup runtime defect was reproduced. The queued-export, cancellation, write-failure, stale-preview, selective-restore and large-font tests pass against the current implementation without changing backup source code.

## Host verification

Environment: WSL Ubuntu 24.04, JDK 21, Gradle 9.7.1, SDK platform 37.2, build-tools 36.0.0. Gradle used `--no-configuration-cache --no-daemon --max-workers=2 --console=plain` with the Robolectric Maven URL set in the environment.

| Measure | Baseline (`6369e3c`) | Final (`3d119f1`) |
| --- | --- | --- |
| Build | `BUILD SUCCESSFUL in 12m 15s` | `BUILD SUCCESSFUL in 7m 36s` (53 actionable tasks: 15 executed, 38 up-to-date) |
| JUnit | 381 tests / 59 suites; 0 failures, errors, skips | 388 tests / 60 suites; 0 failures, errors, skips |
| Required pass-27 methods | 31 distinct methods, once each | 31 distinct methods, once each |
| Lint | 0 errors / 70 warnings / 9 hints | 0 errors / 70 warnings / 9 hints |
| Lint rule/message delta | Local baseline | `0` added, removed or changed rule/message pairs; `0` rule-ID change |
| Report checker | PASS (default profile) | PASS (default profile; no historical profile; 60 files, 60 suites, 388 tests) |
| Python suites | 16 checker tests + 5 physical-runner tests pass | 16 checker tests + 5 physical-runner tests pass |

- `BackupScreenTest` now has 21 methods; the new `BackupScreenLifecycleTest` has 2. The seven new methods are listed in [`pass29/final/new-test-methods.txt`](pass29/final/new-test-methods.txt) and each appears once with a successful result.
- The current checker gate remains the 378-test / 59-suite baseline with all 31 required pass-27 methods; the additional pass-28 and pass-29 cases are retained in actual totals and listed separately. No historical `pass21` profile was used.
- Lint was compared against the local same-environment baseline by rule and message in [`pass29/final/lint-rule-message-comparison.json`](pass29/final/lint-rule-message-comparison.json), in addition to the checker's rule/location delta (`warnings: 0`, `hints: 0`). Local lint has 70 warnings while GitHub pass 28 recorded 71; the totals are kept separate.

### Failed attempts corrected during the pass

- The first focused build failed to compile the new lifecycle test because an `assertFalse` import was missing in the test file; the import was added and the tests compiled.
- Two focused repository-preview assertions initially failed: the preview line includes a bullet prefix, and a touch click on an off-screen section row did not toggle it under Robolectric's default window size. The test now matches the bullet-prefixed localized diff text and uses the semantics click action for section rows; the test passes.
- The first synchronous final build invocation hit the tool's time limit while lint was still analyzing; the same command was restarted as a background process and completed successfully. The final build log and fresh XML were generated by that completed run.

## Evidence and sanitization

- [`pass29/baseline/`](pass29/baseline/) holds the start-state 59 JUnit XML reports, sanitized lint XML, build log, checker JSON/stdout and Python log.
- [`pass29/final/`](pass29/final/) holds the final 60 JUnit XML reports, sanitized lint XML, build log, checker JSON/stdout, lint rule/message comparison, Python log and new-method list.
- Evidence was sanitized by replacing the workstation checkout path with `app-root`, the hostname with `workstation` and home paths with neutral placeholders. No APKs, signing material, private keys, device serials, raw network endpoints, screenshots or app data files are included. Historical pass-27 and pass-28 reports were not modified.

## Checks on the code commit

- [Code commit 3d119f1](https://github.com/Ragnarok93/PhantomSU/commit/3d119f1f2fb81acbb3a30a3b93e783fea8283947).
- Manager checks (non-release): [run 51358791400](https://github.com/Ragnarok93/PhantomSU/actions/runs/51358791400) — **success**. Both jobs passed: `Manager checks (no signing)` (SRM host tests, Manager JVM/Robolectric tests, lint, release Kotlin compile, report validation) and `Optimized nonproduction Manager smoke (debug-signed, not distributable)`. The API listed the nonproduction smoke APK and the unit-test, lint, JUnit XML and report-check artifacts.
- Build PhantomSU APK: [run 51358791481](https://github.com/Ragnarok93/PhantomSU/actions/runs/51358791481) — **failure**. The `Non-release Manager checks` step exited 1 about 23 seconds after it started; no `manager-nonrelease-reports` artifact was created. The public unauthenticated GitHub API does not expose the step log (403), so the step error text was not available. The separate Manager checks run on the same commit passed the JVM/Robolectric tests, lint and release compile, and the local combined suite/lint run passed, so no code or workflow cause was established. No workflow change or automatic retry was made.

The APK workflow result does not authorize replacing the installed Manager. No release was published and signing policy was not changed. A later documentation/evidence commit can trigger separate checks; their results are reported in the delivery note.

## Full Manager acceptance and distribution readiness

- **Manager acceptance remains partial.** The offline backup lifecycle gaps assigned by pass 29 are closed with focused host coverage, and the full host suite, lint, release Kotlin compile, checker and Python suites pass. Physical instrumentation, real Samsung launcher interaction, TalkBack, secure-lock authentication, rotation, physical 2.0 font rendering and physical process-loss recovery remain unverified because the authorized current-source debuggable host+test pair is absent. Robolectric activity recreation is not physical process death.
- **Distribution remains internal.** Production signing, upgrade continuity from the installed build 45, provider recovery, directory migration and historical grant attribution remain open. No production APK was produced or published; CI build artifacts remain internal.
- The first next step for physical testing is an approved exact-pair reversible plan with a current-source debuggable Manager host and matching test APK; `RUN_APPROVED_UI_TESTS` must stay unset until that exact run is approved.
