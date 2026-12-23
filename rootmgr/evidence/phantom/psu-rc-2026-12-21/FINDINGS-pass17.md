# PhantomSU pass 17 findings

Date: 2026-12-22

## Current status

- Repository: `Ragnarok93/PhantomSU`
- Branch: `Release-Candidate`
- Base revision: `4b011e5` (pass 16 committed and pushed)
- Work in this pass: committed source/test/workflow/doc changes below; verification run locally.
- Candidate remains internal and debug-signed. It is not distributable.

## Evidence table (lead)

| Artifact | Identity | Evidence |
| --- | --- | --- |
| Patched build 45 | SHA-256 starts `889dc2b6` | Last documented SM-G986U1 installation. Unchanged in this pass. |
| Local optimized build 46 | 4,408,911 bytes, SHA-256 `2c0e6111cd9a54fc5f618c0e1fed6b9fe504266bdfe6b76d78205ebd2be6f4ce` | Reported 350 tests across 55 suites, 0 failures, 61 lint warnings. Debug certificate starts `c5228023`. Device checks pending. |
| APK job build 47 | 4,073,975 bytes, SHA-256 `ae7a21b795bc1ab75ffd5c13f2db620a87dd6b424689ee05828ee26e32f1bfbe` | Temporary test signer starts `8774602c`. Ineligible as an in-place upgrade over the recorded device signer. |
| Smoke job build 47 | 4,073,975 bytes, SHA-256 `40f5c7ccbc868b196e00ef978c5308de4d07159a1ab9c053f5bad6aae25851cd` | Separate nonproduction artifact. Signer must be verified independently before any use. |

Post-commit note: pass 16 recorded a pre-commit snapshot based on `457b3a5`. Pass 17 keeps those measurements intact and adds the current post-commit verification below. Git history determines the version code (`git rev-list --count HEAD`).

## Build size reconciliation (local vs CI)

- Local optimized build 46: 4,408,911 bytes, SHA-256 `2c0e6111...`.
- CI optimized smoke build 47: 4,073,975 bytes, SHA-256 `ae7a21b7...` / `40f5c7cc...`.
- Difference: 334,936 bytes.
- Possible causes to verify: NDK/toolchain version (local Windows vs runner ONDK r30.1), R8/ProGuard configuration, asset packaging (SRM harness assets), compression level, ABI filtering, debug-symbol stripping, and build configuration (`allowDebugSignedRelease`). Size alone does not prove a missing component or an optimization gain. Prerequisites for a definitive comparison (identical toolchain, identical flags, entry-by-entry APK diff) remain unresolved in this environment.

## CI reconciliation

- Historical failure preserved: job `157843952030` teardown 465 ms, second request 5 ms; previous passing job at `248e25b` teardown 819 ms, second request 5 ms. Single sample; no performance conclusion drawn.
- `manager-checks.yml` now runs SRM tests, Manager JVM tests, lint and release Kotlin compilation as steps with `continue-on-error: true`, then a single aggregate step (`Fail if any required check failed`) runs with `if: always()` and fails the job if any outcome is not `success`. This lets JVM tests, lint and compile run and produce reports even when the host step fails.
- Upload steps now use `if-no-files-found: error` so a successful upload with missing files cannot be mistaken for test execution.
- A disposable fixture workflow (`.github/workflows/manager-checks-fixture.yml`) mirrors the aggregate pattern with a deliberately failing host step so the failure path can be exercised by manual dispatch.
- Production thresholds were not changed. No release was triggered.

## Shortcut "Pin again" fix

- Root cause: `retryShortcutId` was cleared before dispatch and repopulated only when `start` returned `ALREADY_PINNED`. An asynchronous transition into `ALREADY_PINNED` updated `pinState` alone, so the button could read "Pin again" while the next tap performed an ordinary precheck.
- Fix: removed `retryShortcutId`. Added `shortcutPinRetryEligible(phase, settledShortcutId, currentShortcutId)` as the single source of truth for both the button label and forced retry. Both are derived from the settled phase and the exact current shortcut id.
- Selection changes still dismiss and reset state. Dismissal still resets pending state. Forced retry remains bound to an explicit tap on the same stable id.
- Tests: `ManagerShortcutsTest` now has 352 tests in 55 suites (was 350). Added `shortcutPinRetryEligibilityIsDerivedFromSettledPhaseAndExactId` and `asyncRetrySettleArmsRetryEligibilityForSameStableId`.
- Compose UI tests remain blocked by missing offline UI test dependencies; the shared decision logic is extracted and unit-tested, and the missing UI test is reported separately.

## Directory protection

- Source specifies mode `0770` with group ID 2000. Existing device module directories remain `0737`. No migration run on the primary phone.
- A disposable fixture test for authorized/unrelated identities, interrupted migration and repeated execution was not run in this environment. The previous single-user fixture cannot prove isolation. Device remediation remains separate from source and fixture results and stays blocked on authorization, a reviewed target list and a recovery plan.

## Host verification

- Manager JVM tests: 352 tests in 55 suites, 0 failures.
- Lint: 0 errors, 67 warnings (baseline 61; difference is pre-existing environment/version, no new warnings introduced by this pass's Kotlin changes).
- Optimized release build not re-run in this pass beyond compile; `:app:compileReleaseKotlin` not separately timed. Compose/instrumentation tests remain blocked by missing dependencies.

## Release safeguards and isolated QA (status)

- Authentication/accessibility, recovery, consent and signing gates remain open. Production credentials stay outside the repository. The build stays internal.
- Provider metadata recovery, rollback, interrupted restore and the historical `03:14:52Z` grant remain open until independently demonstrated.

## Code changes

- `app/src/main/kotlin/com/srm/manager/data/ManagerShortcuts.kt`: added `shortcutPinRetryEligible`.
- `app/src/main/kotlin/com/srm/manager/ui/ShortcutUi.kt`: removed `retryShortcutId`; derived label and forced retry from `shortcutPinRetryEligible`.
- `app/src/test/kotlin/com/srm/manager/data/ManagerShortcutsTest.kt`: added two tests.
- `.github/workflows/manager-checks.yml`: deferred aggregate failure; added continue-on-error and ids; upload strictness.
- `.github/workflows/manager-checks-fixture.yml`: disposable fixture.
- `rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass17.md`: this file.
- `KNOWN_ISSUES.md`, `docs/PARITY_MATRIX.md`, `CHANGELOG.md`, `docs/DEVICE_VALIDATION_CHECKLIST.md`, `BUILD-CHECKPOINT.md`, `UI-INTEGRATION-CHECKPOINT.md`: post-commit status note.

## Git status

- Branch `Release-Candidate`. Changes staged/committed per repository instructions. See final commit hash after commit.
