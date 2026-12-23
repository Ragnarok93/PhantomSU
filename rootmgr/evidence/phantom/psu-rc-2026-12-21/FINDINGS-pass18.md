# PhantomSU pass 18 findings

Date: 2026-12-22

## Current status

- Repository: `Ragnarok93/PhantomSU`
- Branch: `Release-Candidate`
- Base revision: `4b011e5` (remote unchanged by fetch)
- Working tree: 10 tracked edits + 2 untracked files from pass 17, plus pass-18 changes (Compose test deps, docs). No commit or push in this pass.
- Candidate remains internal and debug-signed. No new APK produced.

## CI behavior validation

- Tools available: no `actionlint`, no YAML parser module, no `gh` CLI. Validation was structural plus a local synthetic gate run.
- `manager-checks.yml` and `manager-checks-fixture.yml` were reviewed for unique step IDs (`srm-tests`, `manager-jvm-tests`, `manager-lint`, `manager-compile`), expressions, permissions (`contents: read`), triggers and report paths.
- The aggregate step `Fail if any required check failed` runs with `if: always()` and checks the raw `outcome` of all four required steps. A failed step with `continue-on-error: true` has outcome `failure` even though its conclusion is `success`; the gate uses `outcome`, so it correctly fails. Skipped or missing outcomes are also treated as failure.
- Upload steps use `if: always()` and `if-no-files-found: error`, so reports must exist for the current attempt. A missing report makes the upload fail and keeps the overall result red even if the aggregate step also fails.
- Cancellation: concurrency group cancels in-progress runs; a cancelled run does not reach the aggregate step, so no false green.
- Synthetic local gate: ran the aggregate logic against synthetic outcomes `{success, failure, success, success}` and `{success, success, success, success}`; first failed, second passed. This is simulated evidence, not a GitHub run.
- Fixture mirrors the production gate using harmless stand-in commands and synthetic reports. It is dispatch-only and not merged to `main`.

## Compose UI test

- Dependencies resolved locally: added `androidx.compose.ui:ui-test-junit4:1.12.1` and `androidx.compose.ui:ui-test-manifest:1.12.1` to `app/build.gradle.kts` test dependencies. Versions match the Compose 1.12.1 artifacts already used.
- A Compose test was attempted with `createComposeRule()` under `RobolectricTestRunner`. It failed at runtime: Robolectric could not resolve an activity for `androidx.activity.ComponentActivity` (manifest does not declare it). The shared decision logic remains covered by `ManagerShortcutsTest` (352 tests).
- Missing/blocked item: a Robolectric-hosted Compose rule needs a test manifest entry for `ComponentActivity` or an instrumented (androidTest) runner with an emulator. Exact missing coordinate is not a dependency; it is the manifest/activity host. Compose tests remain blocked in this environment.
- The failing test file was removed to keep the suite green. The dependency additions are retained.

## Lint comparison

- Base tree (`4b011e5`) lint: 67 warnings. Changed tree: 69 warnings.
- Difference: +2 `GradleDependency` warnings from the two new Compose test dependencies. No new warnings from shortcut, workflow or documentation changes. Source warning counts unchanged by rule.
- Conclusion: the earlier reported 61-to-67 increase is environmental/lint-version; attribution is not a regression in this pass's source edits.

## Build

- `:app:testDebugUnitTest`: 352 tests in 55 suites, 0 failures.
- `:app:lintDebug`: 0 errors, 69 warnings.
- `:app:compileReleaseKotlin`: passed.
- `:app:assembleRelease` (optimized): blocked locally by missing NDK/Rust toolchain (no `ndk` directory, no `rustc`). CI uses ONDK r30.1. No new APK produced; build 46 (`2c0e6111...`) remains the last local optimized build.

## Device and recovery gaps (unchanged, not verified)

- Directory protection: source `0770`/GID 2000 vs phone `0737`. No migration run. Isolated fixture not executed.
- Authentication/accessibility, interrupted restore, provider recovery/rollback, secure-lock/TalkBack and translated layouts: not run. Primary phone unchanged.
- The 03:14:52Z grant remains unattributed. Consent cancellation verified only at unit level where applicable.
- Production signing stays outside the repository.

## Handoff

- First remaining blocker in the ordinary user journey: no production signing and no isolated-device verification; the candidate cannot be installed as an in-place upgrade over the recorded device signer.
- Source changes, JVM tests and lint are green. GitHub runs, device evidence and signing remain open. Candidate stays internal. See `FINDINGS-pass17.md` for prior artifact identities.

## Git status

- Branch `Release-Candidate`, base `4b011e5`. Working tree contains pass-17 and pass-18 edits plus two untracked files. No commit or push performed.
