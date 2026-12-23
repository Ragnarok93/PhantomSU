# Pass 28 · Physical UI checks and backup review

## Starting evidence

I checked the remote branch at [9191cf2](https://github.com/Ragnarok93/PhantomSU/commit/9191cf27989902f1098ca1e7a0fc491e8035a778) and the pass-27 source at [aa1ea32](https://github.com/Ragnarok93/PhantomSU/commit/aa1ea32fc92d688a541703761400f9f5cd1bfd97). The diff from pass 26 includes 128 files under `pass27/` plus the [findings](FINDINGS-pass27.md).

| Commit | Manager checks | APK workflow | Rechecked XML |
| --- | --- | --- | --- |
| aa1ea32 | [Passed](https://github.com/Ragnarok93/PhantomSU/actions/runs/51254816323) | [Passed](https://github.com/Ragnarok93/PhantomSU/actions/runs/51254816337) | 378 tests, 59 suites, 71 warnings, 9 hints |
| 9191cf2 | [Passed](https://github.com/Ragnarok93/PhantomSU/actions/runs/51256409841) | [Passed](https://github.com/Ragnarok93/PhantomSU/actions/runs/51256409859) | 378 tests, 59 suites, 71 warnings, 9 hints |

Both sets of GitHub XML had zero failures, errors and skips. The stricter report checker found all 31 methods from the [selected pass-27 suites](pass27/final/selected-test-methods.txt) exactly once. The local pass-27 report lists 70 warnings. Keep workstation and GitHub lint totals separate.

The [preflight JSON](pass27/final/preflight.json) confirmed certificate agreement on the physical S20+ between the installed build 45 and the pass-27 local test APK. The version, debuggable and test activity checks failed. Build 45 was the last observed installation. Pass 28 performed no device inventory, test launch or package change.

## Physical runner and reporting

[13fb21c](https://github.com/Ragnarok93/PhantomSU/commit/13fb21c5e3bd5394b29ba85892eabb8f80d6848a) changes QA tools and tests. The old script assigned a target variable but never used it in the connected Gradle invocation. It also discarded Gradle failures. The physical branch now runs only the two named in-memory publisher tests after verification of the explicitly selected target and already installed pair. Packaging, installation, approval and cleanup remain separate.

- A successful identity-only dry run and a successful pair-only check provide no execution evidence.
- Both exact method names, class, single-test counts, start and terminal event order, summary, final runner code and adb exit must agree. A second method requires a fresh pair check. Partial results never qualify as both methods passing.
- The local simulated tools cover refusal, a changed APK between methods, failed certificate verification, conflicting targets, nonzero exits and malformed or missing results. No real SDK tools or phones are used by that suite.
- The current XML validator now requires the pass-27 baseline and all 31 selected methods. Use `--profile pass21` only to reproduce historical pass-21 reports. That mode reproduced the archived JSON byte for byte.

## Backup confirmation

[d1b0446](https://github.com/Ragnarok93/PhantomSU/commit/d1b044658dedacfb46dee538319923bc919a8d6d) checks selected section values against the reviewed snapshot inside the synchronized apply method. A changed selected value requires a fresh import. Unselected changes and regenerated timestamps do not invalidate a review. This check covers differences visible at confirmation. It does not lock independent preference writers throughout the operation.

An empty document no longer selects every section automatically. Users can still choose individual sections. The export callback can queue behind recovery when the screen is recreated. A dedicated test for export result delivery is assigned to pass 29. No schema, signing, native implementation or backup data exclusions changed.

## Reproduce the offline checks

```sh
python3 tools/test_report_check.py
python3 tools/test_physical_ui_tests.py
bash -n tools/run-instrumented-tests.sh
```

The 16 checker tests and five physical-runner simulations passed locally. The latter cover the test harness only. The first push's Actions runs were cancelled when the UI commit superseded them.

## Checks on d1b0446

[Manager checks](https://github.com/Ragnarok93/PhantomSU/actions/runs/51344315459) passed, including the aggregate checks and the optimized debug-signed smoke job. Both Python suites passed on the runner. The JUnit XML (artifact `17667167579`) and lint XML (`17666409148`) were downloaded and checked independently.

| Measure | Result |
| --- | --- |
| JVM and Robolectric | 381 tests across 59 suites, zero failures, errors or skips |
| Required pass-27 methods | 31 distinct methods, each exactly once |
| BackupScreenTest | 16 methods including the three new regressions |
| Android lint | 0 errors, 71 warnings, 9 hints. No additional rule and message combinations relative to GitHub pass 27. |

The three new methods each appear exactly once with a successful result.

- `staleAppearancePreviewPreservesNewerValueUntilReviewedAgain`
- `emptyDocumentDoesNotSelectAllSections`
- `unrelatedChangeDoesNotInvalidateSelectedSection`

The [separate APK workflow](https://github.com/Ragnarok93/PhantomSU/actions/runs/51344315471) also passed. The runner reported the following for the internal APK at `d1b0446`.

| Item | Value |
| --- | --- |
| Output | `PhantomSU-v0.1(57)-arm64-v8a-release.apk` |
| APK SHA-256 | `f2475d220cbb81f406f36e8457bb5e22f90dee36411da176a338aa18b232a736` |
| Certificate SHA-256 | `a90cd5c811c6e8c55d84687259a98b2ca89f75099c6ea991abca208c489357ad` |

This certificate differs from the device's recorded `c5228023…b8ae`. Build 57 cannot update that installation in place. The following documentation commit has a different source SHA and may produce a different build number.

## Limits and next steps

**Manager acceptance remains partial. Distribution remains internal.** No production signature, physical instrumentation, real launcher, TalkBack, secure authentication or physical process-loss evidence was added. The real runner's interaction with Android SDK tools and device output still needs a verified physical check. The NDK and clang-tidy commands were not run locally. CI and local offline results are recorded separately. The prior directory migration, provider recovery and grant attribution issues remain open.

See the [physical runner contract](../../../../docs/DEVICE_VALIDATION_CHECKLIST.md#pass-28-physical-ui-runner) and [pass-29 assignment](../../../../docs/qa/PhantomSU-Pass-29-Engineering-Prompt.md).
