# Pass 32 · Diagnostics privacy and release evidence

**Decision: internal testing only.** No physical gate changed. The last recorded full Manager on the S20+ was build 45. A host test count, a generated APK and a device result answer different questions.

## Independent review of pass 31

The [pass-31 submission](FINDINGS-pass31.md) includes 68 files under [its final evidence directory](pass31/final/). I parsed all 62 committed JUnit XML files and the lint report. I repeated that check on both GitHub Manager runs using the checker from the submitted revision. The three sets have identical test class and method counts, and each regenerated summary matched its own recorded JSON.

| Evidence | Tests | Lint | Workflow outcome |
| --- | --- | --- | --- |
| [Local results](pass31/final/manager-report-check.json) | 403 in 62 suites | 70 warnings and 9 hints | Local report passed |
| [Code 14a6f23](https://github.com/Ragnarok93/PhantomSU/actions/runs/51380273465) | 403 in 62 suites | 71 warnings and 9 hints | Manager checks and [APK workflow](https://github.com/Ragnarok93/PhantomSU/actions/runs/51380273553) passed |
| [Evidence 2930f62](https://github.com/Ragnarok93/PhantomSU/actions/runs/51383311204) | 403 in 62 suites | 71 warnings and 9 hints | Host integration failed. [APK workflow](https://github.com/Ragnarok93/PhantomSU/actions/runs/51383311319) passed |

All three reports contain zero test failures, errors or skips and zero lint errors. All 56 required methods appear once. The only lint delta by severity, ID and message was an extra GitHub Gradle version notice. The Manager report check alone does not include host integration.

On the evidence revision, [the failed job](https://github.com/Ragnarok93/PhantomSU/actions/runs/51383311204/job/158758471840) logged a 454 ms interval against a 500 ms minimum. The second measurement was 6 ms. JVM, lint, compile and report validation succeeded and the aggregate correctly failed. [Pass 26](FINDINGS-pass26.md) documents a similar 498 ms result. These observations do not establish a root cause. The threshold and workflow are unchanged.

## What changed for users

- The standard diagnostics preview keeps inventory counts but omits recent audit entries. If entries are available, a switch includes up to 50 in one preview. It resets after preview or when entries become unavailable. The separate Audit export is unchanged.
- The report limits configuration and dependency fields, drops control characters from those fields by omitting the affected values, and masks more quoted assignments and authorization headers. Each included entry is limited to a single line of up to 500 characters. Error text and device facts can still identify a person or device. Inspect the preview before sharing.
- The English and Chinese READMEs had described pass 11 as current. The support page and both checkpoints now distinguish earlier on-device observations from later host tests. Recovery guidance distinguishes an attempted rollback from a completed rollback.

## Pass 32 source verification

[Initial privacy change df07e62](https://github.com/Ragnarok93/PhantomSU/commit/df07e62f7d88d818143a4ff095a72de73820fcd4) passed both jobs in [Manager checks](https://github.com/Ragnarok93/PhantomSU/actions/runs/51384926750). All 403 prior cases remained present. Five new cases ran once each. The checker JSON matched the fresh XML. The timing precondition passed on this run at 819 ms, which does not explain or erase the earlier failure.

The first lint report had 72 warnings, one more than the GitHub baseline. The added `PluralsCandidate` notice concerned the word following the formatting placeholder for the constant limit. The follow-up puts the limit at the end of the label. No check was suppressed.

| Synthetic test in DiagnosticsPrivacyTest | Result checked |
| --- | --- |
| auditIsOffByDefaultAndOptInCoversOnlyOnePreview | Excluded by default, included once on request, then excluded again |
| chineseConsentClearsWhenAuditBecomesUnavailable | Chinese layout at font scale 2.0 and reset on empty data |
| archiveOmitsUnknownFieldsAndMultilineValues | Allowed fields remain and unlisted or multiline metadata stays out |
| diagnosticTextHidesQuotedValuesAndAuthorizationHeaders | Synthetic header and quoted assignment masking |
| includedLogEntriesAreBoundedAndStayOnOneLine | At most 50 recent entries and 500 characters per entry |

The report gate still requires 56 named methods. The five additional tests were verified directly by class and method in JUnit XML. The local checker and simulated physical runner suites passed 18 and five tests respectively. Both resource sets had 349 matching, distinct string keys in the edited file.

## Final Manager results on [9e4d98b](https://github.com/Ragnarok93/PhantomSU/commit/9e4d98b98d93ab5428f6984e20147e47dafe5cfc)

[Manager checks](https://github.com/Ragnarok93/PhantomSU/actions/runs/51386744300) passed, including host integration, JVM tests, lint, release Kotlin compilation, the report gate and the optimized nonproduction smoke job. The timing interval was 599 ms. This is a new observation, not a resolution of the prior failure.

- **408 tests across 63 suites** with no failures, errors or skips. Test identities and multiplicity matched the initial pass-32 source exactly.
- **0 lint errors, 71 warnings, 9 hints.** The final severity, rule and diagnostic-message counts matched the GitHub pass-31 baseline. The additional label warning disappeared.
- I ran the checker against JUnit artifact `17686286429` and lint artifact `17685459424`. Its parsed result matched the summary artifact `17685459431`. Both Python suites also passed on GitHub.

The [first APK job](https://github.com/Ragnarok93/PhantomSU/actions/runs/51384926662) and the [final APK job](https://github.com/Ragnarok93/PhantomSU/actions/runs/51386744319) passed. GitHub reported this internal artifact for the final source.

| Item | Value |
| --- | --- |
| Output | `PhantomSU-v0.1(66)-arm64-v8a-release.apk` |
| SHA-256 | `8a53a9de95948be0f00a972e095b6f9728631f870ed9b72cfc78d5e914663af4` |
| Certificate SHA-256 | `cdd78a6796e9ae68f9623af94b2f1df49676f8e51b81f71da98df68c1bd2441a` |

The signer differs from the last recorded phone certificate (`c5228023…b8ae`). Build 66 cannot update that installation in place. The release variant label is not a production signing claim.

## Physical evidence boundary

| Scope | Observed | Still open |
| --- | --- | --- |
| Module UI | [Pass 12](FINDINGS-pass12.md) reviewed a small inert package and rejected an invalid one. [Pass 14](FINDINGS-pass14.md) showed 12.1 MiB across six measured modules and recovered a WebUI. | Broad compatibility, current-device validation, interrupted provider updates and migration of existing directory permissions. |
| Manager testing | [Pass 25](FINDINGS-pass25.md) ran two separate fixture cases. [Pass 27](FINDINGS-pass27.md) recorded the installed host and test incompatibility. | The approved current pair, real launcher, credential prompt and fallback, Recents, TalkBack, physical 2.0 font, rotation and process loss. |
| Release | GitHub internal builds exist. | Production signing, upgrade continuity and the [unattributed historical grant](INCIDENT-termux-grant-2026-12-21.md). |

No phone interaction, real audit export, installation, key change or publication occurred during this review. Local checks used XML, source resources and synthetic tools. No Android, NDK or clang-tidy build ran locally. See the [next assignment](../../../../docs/qa/PhantomSU-Pass-33-Engineering-Prompt.md).
