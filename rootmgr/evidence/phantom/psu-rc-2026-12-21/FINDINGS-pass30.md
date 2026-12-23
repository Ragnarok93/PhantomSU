# Pass 30 · CI diagnosis and Manager lock

## Pass 29 verification

I verified the two GitHub revisions and reviewed their checks separately. The local report in [pass 29](FINDINGS-pass29.md) records the workstation results.

| Commit | Manager checks | APK workflow |
| --- | --- | --- |
| [3d119f1](https://github.com/Ragnarok93/PhantomSU/commit/3d119f1f2fb81acbb3a30a3b93e783fea8283947) | [Passed](https://github.com/Ragnarok93/PhantomSU/actions/runs/51358791400) | [Failed](https://github.com/Ragnarok93/PhantomSU/actions/runs/51358791481/job/158673269652) |
| [9d3f69e](https://github.com/Ragnarok93/PhantomSU/commit/9d3f69ef6e4ad1aa2793d8bca6cbc936496c05d3) | [Passed](https://github.com/Ragnarok93/PhantomSU/actions/runs/51360618934) | [Passed](https://github.com/Ragnarok93/PhantomSU/actions/runs/51360618947) |

The authenticated job log resolves the earlier unknown failure. At 14:42:16 UTC on 2026-12-23, a HEAD request to Maven Central for the Kotlin Compose plugin marker JAR, version 2.4.20, received **HTTP 429 Too Many Requests**. Gradle disabled MavenRepo. JUnit 4.13.2 then failed to resolve for `:app:debugUnitTestCompileClasspath` and configuration cache serialization failed. The job stopped after 22 seconds before its tests could run. The log does not establish why Maven Central rate-limited this runner. No workflow retry, repository substitution or test exclusion was added.

I rechecked both Manager runs from their JUnit and lint XML artifacts. Each contained 388 tests in 60 suites with zero failures, errors or skips, plus 71 lint warnings, 9 hints and no lint errors. The workstation reported 70 warnings. All 41 pass-29 selected methods occurred once in both GitHub reports.

## Changes

- The lock screen invalidates its active prompt before cancellation. Only the current prompt can finish or update feedback. The screen rechecks credential availability when it starts and before opening a prompt.
- The lock layout scrolls in short windows. The title has heading semantics and localized errors have polite live-region and error semantics.
- New host tests cover prompt cancellation and retry, restoration of both initial secure-window states, and constrained English and Chinese layouts at font scale 2.0. The simulated cases do not authenticate a user.
- The current report checker requires 393 tests, 61 suites and 46 named methods. These include the ten backup tests added across passes 28 and 29 and five lock cases. Use `--profile pass29` for the pass-29 archive and `--profile pass27` for passes 27 and 28. The separate pass-21 profile preserves its historical JSON. Current results use the default profile.

## Local verification

All 18 checker tests passed. Both pass-29 XML sets passed their archive profile, as did the pass-27 and pass-28 reference reports. The archived pass-21 JSON matched byte for byte. No Android SDK, native build, clang-tidy or phone command was run locally during this review.

## GitHub checks on [69aba24](https://github.com/Ragnarok93/PhantomSU/commit/69aba24bbd495e4313b588705663fd149e1351c8)

The [Manager workflow](https://github.com/Ragnarok93/PhantomSU/actions/runs/51363827391) passed both jobs, including the optimized debug-signed smoke build. Host integration, JVM, lint, release Kotlin compilation and report validation all returned success. The checker suite passed 18 tests and the physical-runner simulation suite passed five tests separately.

I downloaded JUnit artifact `17674954006` and lint artifact `17677230275` and checked the XML independently. There were **393 tests in 61 suites** with no errors, failures or skips. All 46 required methods were present exactly once. Lint returned 0 errors, 71 warnings and 9 hints. The multiset of severity, rule ID and message matched the GitHub pass-29 report at `9d3f69e`.

| Host method in ManagerLockGateTest | Evidence |
| --- | --- |
| cancellationInvalidatesOwnershipBeforeCallbacksAndRetry | Cancellation clears ownership before listeners run. An earlier signal cannot complete a later attempt. |
| removingGateRestoresWindowWithoutExposingContentWhileLocked | Protected content stays absent while locked and the temporary secure flag is removed on disposal. |
| removingGatePreservesExistingWindowPrivacy | A pre-existing secure flag remains set on disposal. |
| shortWindowKeepsUnlockReachableAndAnnouncesError | The English action and no-credential message scroll into view in a 300 × 160 dp container at 2.0 font scale. |
| shortChineseWindowKeepsUnlockReachableAndAnnouncesError | The same checks passed with Chinese resources. Both layout tests check error and live-region semantics. |

The [APK workflow](https://github.com/Ragnarok93/PhantomSU/actions/runs/51363827430) passed on the same source. The runner reported the following internal artifact.

| Field | Value |
| --- | --- |
| Filename | `PhantomSU-v0.1(61)-arm64-v8a-release.apk` |
| APK SHA-256 | `c27e461e0e77e016d823a5230cea9143a015cb332e89724f0a4d2beafb55f3fc` |
| Certificate SHA-256 | `d0d30e18c98ceecaf8b08403ab34773b2d217c9c8aebcf2de1cc62914c7c017b` |

The signer differs from the last recorded device certificate (`c5228023…b8ae`). This build cannot update that installation in place. The following documentation commit has a different SHA.

## Decision

**Manager acceptance remains partial. Distribution remains internal.** The tests use a disposable host environment. They do not show that a real biometric prompt, credential fallback, Recents preview, TalkBack announcement or physical process restart works. No phone command, installation, credential change or release publication took place. The older device host, production signing, upgrade continuity, directory migration, provider recovery and historical grant attribution remain open.

See the [checklist](../../../../docs/DEVICE_VALIDATION_CHECKLIST.md#pass-30-lock-acceptance) and [pass-31 local handoff](../../../../docs/qa/PhantomSU-Pass-31-Engineering-Prompt.md).
