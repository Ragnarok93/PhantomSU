# PhantomSU pass 19 findings

Date: 2026-12-23

## Current status

- Repository: `Ragnarok93/PhantomSU`
- Branch: `Release-Candidate`
- Base revision: `4b011e5` (remote unchanged)
- Working tree: pass 17 + 18 + 19 edits. No commit or push.
- Candidate stays internal, debug-signed. No new APK (NDK/Rust missing locally).

## Compose test restoration

- Dependency scope fix: `androidx.compose.ui:ui-test-manifest` moved from `testImplementation` to `debugImplementation`; `ui-test-junit4` stays `testImplementation`. Versions 1.12.1 match installed Compose 1.12.1 artifacts. Android resources remain enabled for JVM tests (`unitTests.isIncludeAndroidResources = true`).
- Debug manifest merger ran; `androidx.activity.ComponentActivity` is now registered in the debug merged manifest. Host smoke test `HostSmokeComposeTest.hostRendersContent` passes on API 33 under Robolectric.
- Dialog extraction: `CreateShortcutDialog` gained an `initialSession: ShortcutPinSession?` parameter (renamed from `session` to avoid shadowing) so tests can inject an in-memory publisher and session. Production still defaults to creating its own session with `AndroidShortcutPublisher`. Pass-17 retry eligibility helper remains the single source for label and forced retry.
- New tests: `ShortcutRetryComposeTest.delayedCallbackArmsSecondRetry` and `timeoutArmsSecondRetry`. Both pass. They assert stable shortcut ID, unique attempt IDs, zero launcher/module side effects and correct dispatch counts (0, 1, 2). Host smoke plus 2 retry tests = +3 tests.
- Evidence saved: test XML and merged debug manifest under `pass19/`.

## CI failure matrix

- Shared aggregate logic run locally as a truth table: all 16 success/failure combinations for host, JVM, lint and compilation. Only all-success passes; 15 fail. Missing, skipped, cancelled and empty outcomes also fail. Cancellation treated as non-success.
- Report uploads require files (`if-no-files-found: error`); a missing report fails the upload even when the aggregate step also fails, preserving the original failure.
- This is simulated evidence; real GitHub runner ordering was not available (no `gh` CLI). Workflow wiring reviewed structurally; no actionlint available.

## Final verification

- `:app:testDebugUnitTest`: 355 tests in 57 suites, 0 failures (was 352/55).
- `:app:lintDebug`: 0 errors, 69 warnings (67 baseline + 2 `GradleDependency` from new Compose test dependencies; no suppression added).
- `:app:compileReleaseKotlin`: passed.
- `:app:assembleRelease` (optimized): still blocked by missing NDK/Rust (CI uses ONDK r30.1). No new APK.
- Evidence saved: lint XML under `pass19/`.

## Device and recovery gaps (unchanged, not verified)

- Directory protection (`0737` phone vs `0770` source), authentication/accessibility, interrupted restore, provider recovery/rollback, secure-lock/TalkBack, translated layouts: not run. Primary phone unchanged.
- 03:14:52Z grant remains unattributed. Production signing stays separate.

## Handoff

- First remaining blocker in the ordinary user journey: no production signing and no isolated-device verification; candidate cannot be installed as an in-place upgrade over the recorded device signer.
- Source changes, JVM tests, Compose tests and lint are green. GitHub runs, device evidence and signing remain open. Candidate stays internal.
- Git state: branch `Release-Candidate`, base `4b011e5`, working tree contains pass-17/18/19 edits plus untracked files. No commit or push performed.
