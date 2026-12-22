# PhantomSU pass 16 findings

Date: 2026-12-22

## Current status

- Repository: `Ragnarok93/PhantomSU`
- Branch: `Release-Candidate`
- Base revision: `457b3a5ba2489b23b71e63a88bd1d740ebe8c2b8`
- Work remains uncommitted in this pass.
- Current candidate is an internal, debug-signed build. It is not distributable.

## Artifact identity

- Build 46: `PhantomSU-v0.1(46)-arm64-v8a-release.apk`
- Size: 4,408,911 bytes
- SHA-256: `2c0e6111cd9a54fc5f618c0e1fed6b9fe504266bdfe6b76d78205ebd2be6f4ce`
- Signer: internal debug certificate `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae`
- Version code derives from Git history. Build 45 and build 46 are not interchangeable evidence.
- Historical device evidence remains attached to patched build 45 (`889dc2b6...`).

## Host verification

- C tests: `make -C srm test-c` passed, including integration tests.
- Manager JVM tests: `:app:testDebugUnitTest` passed, 350 tests in 55 suites, 0 failures.
- Lint: `:app:lintDebug` passed, 0 errors and 61 warnings.
- Optimized build: `:app:assembleRelease -PallowDebugSignedRelease=true` passed.
- Compose/instrumentation tests remain blocked by missing offline UI test dependencies.

## CI reconciliation

- Job `157843952030` could not be downloaded with the available token (`403 Must have admin rights to Repository`). Its supplied result is preserved here as reported evidence only.
- Reported failure: `srm/tests/integration.sh` teardown-window assertion.
- Reported values: teardown 465 ms, second request 5 ms.
- Previous passing job at `248e25b`: teardown 819 ms, second request 5 ms.
- The second request time did not change. The failure was caused by the teardown time falling below the 500 ms precondition, not by a slower second request.
- Local reproduction on `457b3a5` passed with teardown 824 ms and second request 7 ms.
- No assertion was weakened, no retry or skip was added, and no production delay was added. The 0.7 s root round trip remains a test fixture.
- The failure is treated as a test-harness timing precondition issue until an authorized runner reproduces it. It is not yet proven flaky from one failure.
- Workflow change: the SRM test step now has `continue-on-error: true` and a later mandatory failure step. Manager JVM tests, lint, release compilation and report uploads can still produce independent evidence if the SRM family fails.
- Required checks remain mandatory for an overall successful result.

## Directory protection

- Source now uses mode `0770` with group ID 2000 for the modules root, module directories and bpf directory.
- `srm/src/srmd.c`, `srm/tools/module_install.sh` and `srm/tools/boot_hook.sh` are updated.
- Existing device module directories remain mode `0737`. No migration was run on the primary phone.
- Group access is justified for the daemon group and root; other local uids have no read, search, create, rename, replace or delete access in the new source behavior.
- Isolated fixture verification was limited to the current host user. Alternate-uid access tests were not run because no suitable privilege tool was available in this environment.
- Migration remains open until a reviewed recovery plan, scoped target list and device authorization are available.

## Shortcut feedback

- `ShortcutPublisher.hasPinnedShortcut` now returns `Boolean?`: present, absent or unknown.
- `AndroidShortcutPublisher` returns null for an unavailable service or lookup failure.
- `existedBefore` is nullable in `ShortcutPinSession`.
- Known pinned shortcuts publish `ALREADY_PINNED` without a request.
- Forced retry uses one outcome rule for callback and timeout paths. An early callback alone does not confirm a new pin for an existing or unknown prior state.
- Failed lookup followed by a visible old shortcut does not become a fresh-pin success.
- Selection changes reset stale feedback and force retry is bound to the same stable ID and explicit user action.
- Retry button label is distinct in English and Simplified Chinese.
- Manager tests: 350 tests in 55 suites, 0 failures.

## Release evidence

- Clean optimized build passed.
- Device tests for clean install, upgrade, secure lock, process death, TalkBack and translated layouts remain open.
- Interrupted metadata restore remains open.
- Provider metadata recovery and rollback remain open.
- The historical 03:14:52Z grant remains unattributed.
- The build remains internal because CI, device protection, signing, consent and recovery gates remain open.
