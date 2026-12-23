# Pass 31 · Manager lock lifecycle and accessibility

## Scope and start state

- Repository: `Ragnarok93/PhantomSU`, branch `Release-Candidate`. The checkout was on `9d3f69e` and was fast-forwarded safely from `origin/Release-Candidate` to the pushed start commit `2d55609337cd3e76d669046003618bbfd7b20546`; local work was preserved, the tree was clean, and there was no reset or force-push.
- Governing documents read before changes: `AGENTS.md`, [pass 30 findings](FINDINGS-pass30.md), [the device validation checklist](../../../../docs/DEVICE_VALIDATION_CHECKLIST.md), and [the pass-31 assignment](../../../../docs/qa/PhantomSU-Pass-31-Engineering-Prompt.md).
- Code commit: [14a6f23](https://github.com/Ragnarok93/PhantomSU/commit/14a6f233f6a98752016456e30e39a5a92fa2c611) (`fix(manager): cover lock lifecycle and relock boundaries`). This findings file, the documentation updates and sanitized `pass31/` evidence are in the following documentation commit; the final branch, tracking and live remote SHAs are reported in the delivery note.
- The installed Manager was preserved. No phone command, preflight rerun, pass-25 fixture replay, installation, upgrade, removal, data clear, key, launcher or settings change was made. No real settings, credentials, approvals, modules or native backend were touched. The candidate stays internal and no release was published.

## Device decision

**First missing input, reported once:** an authorized current-source debuggable Manager host APK and matching test APK for the SM-G986U1 (Android 13 / API 33, arm64-v8a, user 0). A local artifact check without phone access found no current host APK and only the pass-27 test artifact from older source `aa1ea32`:

| Local artifact | Identity |
| --- | --- |
| `build/app/outputs/apk/androidTest/debug/PhantomSU-v0.1(54)-debug-androidTest.apk` | 1,128,107 bytes, version code 54, SHA-256 `207256c51893bae98bfcb14f1c736df7d130f9939d367ff2c67f41407e0550bd` |

That test APK and the recorded build 45 host do not form a current compatible pair. The previous device incompatibility checks were not repeated. `RUN_APPROVED_UI_TESTS`, `DEVICE_SERIAL`, `EXPECTED_*`, `TEST_APK` and `TARGET_AVD` remain unset. No physical instrumentation, real biometric or credential fallback, Recent Apps, TalkBack, physical rotation, physical 2.0 font or physical process-loss test ran. A release-variant APK, old host or unrelated certificate was not substituted. Physical TalkBack and physical authentication remain open and are not marked passed from host simulation.

## Host lock lifecycle and accessibility coverage

Ten focused methods were added. All authentication decisions stay in the real `ManagerLockGate` `BiometricPrompt.AuthenticationCallback`; tests use Robolectric 4.17 `ShadowKeyguardManager` and `ShadowBiometricPrompt` to deliver platform callback outcomes. No debug unlock control, test credential or production authentication override was added. The real composable is used with disposable test content.

| Suite | New method | Coverage |
| --- | --- | --- |
| `ManagerLockGateTest` | `relockElapsedBoundariesMatchSupportedChoices` | Pure elapsed-time timing test at just before, exactly at and just after the one-minute and five-minute thresholds, plus immediate (zero-delay) behavior. Separated from the end-to-end prompt tests. |
| `ManagerLockGateTest` | `promptCancellationDoesNotDisturbRetryAndBusyFeedbackSettles` | Real gate with a controlled lifecycle, deterministic clock and queued callback executor. A stop cancels a pending prompt, busy feedback settles, protected content stays absent, a retry starts a new prompt and a delayed cancellation callback from the old prompt cannot clear or complete the retry. Authentication succeeds only through the new callback. |
| `ManagerLockGateTest` | `immediateRelockLocksOnStop` | After platform success, an immediate-relock stop locks at once and restart stays locked with protected content absent. |
| `ManagerLockGateTest` | `stopAtElapsedZeroStillCountsForRelock` | A stop recorded when the deterministic clock reads zero still counts; restart at 60,000 ms locks. |
| `ManagerLockGateTest` | `repeatedStopsKeepEarliestStopAndRelockAtTimeoutBoundary` | Two stops keep the earliest timestamp; restart locks using the first stop rather than the later one. |
| `ManagerLockGateTest` | `fiveMinuteRelockStaysUnlockedJustBeforeBoundaryAndLocksAtBoundary` | Five-minute choice stays unlocked at 299,999 ms and locks at exactly 300,000 ms. |
| `ManagerLockGateTest` | `largeFontLockedScreenInEnglishKeepsHeadingSingleActionAndLongErrorAccessible` | 300 × 160 dp container at 2.0 font scale. Screen-level semantics checks the heading, readable instructions, one reachable clickable action, scrolling, a long localized error with error and polite live-region semantics, and absent protected content. |
| `ManagerLockGateTest` | `largeFontLockedScreenInSimplifiedChineseKeepsHeadingSingleActionAndLongErrorAccessible` | Same screen-level checks in Simplified Chinese, including localized instructions and long error. |
| `ManagerLockGateLifecycleTest` | `activityRecreationDuringPendingPromptCancelsOldPromptAndLocksAgain` | Host activity recreation with `ActivityScenario.recreate()` during a pending prompt. Two distinct activities exist; the recreated activity starts locked, busy feedback settles, protected content stays absent, and retry succeeds. Activity recreation is not process death. |
| `ManagerLockGateLifecycleTest` | `rotationRequiresAuthenticationAgainAndKeepsProtectedContentAbsent` | Rotates the host from portrait to landscape with a qualifier change and a distinct recreated activity. Protected content is absent until authentication; the existing secure-window flag is kept while the gate is enabled. |

Existing lock window-privacy tests still cover restoring both initial secure-window states. Existing backup activity-recreation methods in `BackupScreenLifecycleTest` were also checked once in the fresh JUnit XML through the current report profile.

## Defects fixed

- `ManagerLockGate` used `0L` as both the initial sentinel and a valid `elapsedRealtime()` stop value. A stop at clock zero was therefore ignored on restart. The state now uses a nullable timestamp.
- Repeated `ON_STOP` events overwrote the first background timestamp and could extend the selected timeout. The first stop is now kept until `ON_START`.
- Added the small pure `relockElapsed` helper and an injectable deterministic clock parameter with the production default `SystemClock::elapsedRealtime`, so timeout boundaries and the immediate choice are tested without changing production authentication or UI controls.

No backup code, public signing policy, backup schema, exclusions, selective restore, cleanup or native implementation was changed. No dependency fetch failed during the local run.

## Local verification

Workstation environment: WSL Ubuntu 24.04, JDK 21, Android SDK at the existing WSL location, Robolectric API 33 host tests, no emulator and no adb. Baseline recorded in the assignment at GitHub `69aba24`: 393 tests in 61 suites, 46 required methods, 0 lint errors, 71 warnings and 9 hints.

Final command on code commit `14a6f23`: `sh gradlew.lf :app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin --no-configuration-cache --no-daemon --max-workers=2 --console=plain`.

- Build result: `BUILD SUCCESSFUL in 7m 15s`, exit 0; release Kotlin compilation and lint tasks completed.
- Fresh JUnit XML: **403 tests in 62 suites**, 0 failures, 0 errors, 0 skips. All **56 required methods** were present exactly once, including the lock methods above and the backup activity-recreation methods. The current report checker returned `PASS` both on the fresh reports and on the archived sanitized copy.
- Lint XML: **0 errors, 70 warnings, 9 hints** on this workstation. The workstation count is one warning lower than the recorded GitHub baseline, as in pass 30. No lint rule suppression was added.
- Python suites: `python3 tools/test_report_check.py` passed **18 tests**; `python3 tools/test_physical_ui_tests.py` passed **5 tests**.
- Historical report profiles `pass30` (393 tests, 61 suites, 46 methods), `pass29`, `pass27` and `pass21` remain explicit and their tests pass. The current gate is 403 tests, 62 suites and 56 methods.

## Sanitized evidence

[`pass31/final/`](pass31/final/) contains 68 files: the 62 sanitized JUnit XML reports, sanitized lint XML, sanitized final build log, checker JSON and stdout, both Python test logs combined, and the new-method list. Sanitization replaced the checkout path with `app-root`, the hostname with `workstation` and WSL home paths with a neutral placeholder. A private-path and hostname scan was clean. No APKs, signing material, private keys, device identifiers, raw endpoints, screenshots or app data files are included. Historical findings and earlier evidence were not changed.

## Checks on the code commit

- [Code commit 14a6f23](https://github.com/Ragnarok93/PhantomSU/commit/14a6f233f6a98752016456e30e39a5a92fa2c611).
- Manager checks (non-release): [run 51380273465](https://github.com/Ragnarok93/PhantomSU/actions/runs/51380273465) — **success**. Both jobs passed: `Manager checks (no signing)` and `Optimized nonproduction Manager smoke (debug-signed, not distributable)`. The API listed the JUnit XML, lint XML, report-check JSON, unit-test report and non-release smoke APK artifacts.
- Build PhantomSU APK: [run 51380273553](https://github.com/Ragnarok93/PhantomSU/actions/runs/51380273553) — **success**. The API listed the test APK and `manager-nonrelease-reports` artifact. The build artifact is internal and does not authorize replacing the installed Manager or publishing a release.
- A following documentation/evidence commit can trigger separate checks; it contains the same application code.

## Full Manager acceptance and distribution readiness

- **Manager acceptance remains partial.** The pass-31 lock lifecycle, deterministic timing and large-font English/Chinese host gaps are closed, and the full host suite, lint, release Kotlin compile, current checker and Python suites pass. Real biometric and credential authentication, credential fallback, Recent Apps privacy, TalkBack announcements, physical rotation and 2.0 font rendering and physical process-loss behavior remain unverified because the authorized current-source debuggable host and matching test pair is absent and no exact-pair physical approval exists.
- **Distribution remains internal.** Production signing, upgrade continuity from the installed build 45, provider recovery, directory migration, historical grant attribution and the remaining physical acceptance gates remain open. No production APK was produced or published.
- Cleanup: temporary build logs remain under the ignored `build/` directory only; no phone-side test files were created and no device state changed. The first next step for physical testing is an approved exact-pair reversible plan with a current-source debuggable Manager host and matching test APK; `RUN_APPROVED_UI_TESTS` must stay unset until that exact run is approved.
