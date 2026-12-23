# Pass 26 · Manager QA and evidence review

## Scope

[7aa4c86](https://github.com/Ragnarok93/PhantomSU/commit/7aa4c86db583f060808e933386734cbeeaced8a5)
added 117 files and modified 11 relative to 4b011e5. The 128 paths include 109
evidence files. This review used the committed copies. No device run was
repeated and no historical evidence was edited.

## Evidence reconciliation

- Rechecked [the pass-21 XML and JSON](pass21/pass21-20261222-191543/).
  The stricter checker emitted byte-identical JSON. All 356 tests in 57 suites
  passed with no skips. Lint reported 0 errors, 69 warnings and 9 hints.
- The [fixture sources](pass24/fixture/) include the trimmed UI and the
  original retry model. The model matches the Git copy in the application byte
  for byte. Its Git LF digest begins `a737cda4`. Converting only the line
  endings to CRLF reproduces the workstation digest `938521a7`. The trimmed
  fixture UI digest begins `c2938215`.
- Matched [receipt](pass25/receipt.json), [results](pass25/result.json),
  [operations](pass25/operations.txt) and both raw method transcripts. Each
  transcript has exactly one start, one terminal success, one single-test
  success summary and one final runner code. Both fixture digests matched the
  receipt. Both packages were removed.

| Physical fixture method | Wall time | Instrumentation time |
| --- | ---: | ---: |
| [Callback retry](pass25/callbackAllowsAnotherRetry.txt) | 2.287 s | 1.540 s |
| [Timeout retry](pass25/timeoutAllowsAnotherRetry.txt) | 2.076 s | 1.468 s |

The publisher was in memory. The Manager remained at `889dc2b6…2477`
and its observed shortcut count remained zero. The original full Manager
tests and real Samsung launcher interactions were outside pass 25.

## Owner-reported observation

On 2026-12-22 at 21:09:19 (device clock, offset unspecified), the owner
reported that Termux started under UID 10414, found its local wrapper and
observed effective UID 0 with exit code 0. The transcript alone does not
establish provider identity, Manager artifact, policy scope or module
compatibility. This observation is separate from the fixture run.

## GitHub Actions and report validation

The [Manager checks on 7aa4c86](https://github.com/Ragnarok93/PhantomSU/actions/runs/51234400438/job/158255299651)
failed a 500 ms integration timing precondition at 498 ms. The second request
took 6 ms. JVM tests, lint, Kotlin compilation and report validation
completed successfully. The aggregate correctly failed. GitHub retained
both HTML reports, both XML artifacts and the summary JSON. This is real
failure-path evidence. It does not establish cancellation or upload-failure
behavior. The [disposable workflow](https://github.com/Ragnarok93/PhantomSU/actions/runs/51234397805)
had no jobs. Its last step label caused a YAML parse error at line 66.

[30366e0](https://github.com/Ragnarok93/PhantomSU/commit/30366e0183904c652fd5354dac280cd4e4e81202)
quotes the label and validates exact Compose classes, suite uniqueness and lint
severity. The checker writes failure JSON even when validation fails. All 13
local report tests passed. Both workflow files parsed with PyYAML and their
inline shell commands passed syntax checks with expressions substituted. The
fixture was not dispatched. The integration timing threshold is unchanged.

Reproduce the offline evidence check from the repository root.

```sh
python3 tools/test_report_check.py
reports=rootmgr/evidence/phantom/psu-rc-2026-12-21/pass21/pass21-20261222-191543
python3 PhantomSU-Report-Check.py --junit "$reports/testDebugUnitTest" --lint "$reports/lint-results-debug.xml"
```

## New UI verification scope

[f3c1e96](https://github.com/Ragnarok93/PhantomSU/commit/f3c1e96c3fd53191a1a58ea575d84c7fa18272df)
combines the icon label and switch into one toggle and exposes status changes
as polite live regions. The dismissal regression now removes the first dialog,
opens a second one, and delivers the stale callback while the second request
is pending. The Android test now checks timeout, retry identity and cleanup.
The archived pass-24 fixture is intentionally unchanged.

### Subsequent GitHub runs

- [Manager run on f3c1e96](https://github.com/Ragnarok93/PhantomSU/actions/runs/51236289434)
  failed before the Compose methods ran. JUnit XML in artifact `17623205536`
  shows HTTP 429 fetching the Robolectric runtime. The smoke build passed.
- [8f2d8a9](https://github.com/Ragnarok93/PhantomSU/commit/8f2d8a9518e619d1096ddf4fefb9f1a7b17551b5)
  selects the Apache endpoint of Maven Central for Robolectric in the JVM step,
  adds a cache for its Android test dependency and runs the checker regressions.
  [Both Manager jobs passed](https://github.com/Ragnarok93/PhantomSU/actions/runs/51237418858).
  I reran the checker against GitHub's JUnit and lint artifacts and matched
  its JSON. The new switch test ran once. All 357 tests in 57 suites passed.
  The separate APK run was superseded and cancelled after the next push.
- Lint on both `7aa4c86` and `8f2d8a9` showed 0 errors, 72 warnings and
  9 hints. Comparing severity, rule, basename, diagnostic text and multiplicity
  against pass 21 gives three additional version notices for the Gradle
  wrapper, Compose UI JUnit and AndroidX test JUnit. All three were present
  before pass 26. No lint suppression or version bump was added.

## Settings restore and interrupted recovery

[The settings change](https://github.com/Ragnarok93/PhantomSU/commit/e3e74fbc2ac663c32ae25fcd064d925a649a77fe)
addresses three cases visible in the previous source. The file callback
discarded a false delete result, both completion paths ignored cleanup
failure, and a new restore could overwrite an unresolved snapshot. A section
failure also reported that nothing changed without checking rollback.

- Serialize restore and recovery. Read back the synchronized journal before
  the first preference write. Refuse a new import while a valid or unreadable
  journal exists.
- On failure, walk attempted sections in reverse including the section that
  reported failure. If rollback or cleanup is incomplete, tell the user
  recovery is pending. Report completion only after verifying journal absence.
- Show recovery failures as errors in Backup. Provide English and Chinese
  messages. Keep the backup schema, selected sections and data exclusions.
- Six new transaction tests cover missing writes, silent deletion failure,
  each section failing, rollback exceptions, unreadable input and a selective
  success. Two Robolectric storage tests exercise real Manager stores under
  disposable app data. They reconstruct an interrupted state and a malformed
  journal. The tests do not simulate power loss or prove physical process
  death behavior.

## Verification on e3e74fb

[Manager checks](https://github.com/Ragnarok93/PhantomSU/actions/runs/51238515705)
passed. The runner restored its Robolectric cache. The host integration step,
JVM, lint, release Kotlin compilation and report gate all returned success.
The optimized debug-signed smoke job also passed.

| Check | Measured result |
| --- | --- |
| Gradle JUnit XML | 365 tests in 58 suites, 0 failures, 0 errors, 0 skipped |
| New backup cases | 6 in BackupRecoveryTest and 2 in BackupStorageTest, each exactly once |
| Compose | 4 previously required methods and the new Chinese switch test, each exactly once |
| Android lint | 0 errors, 72 warnings, 9 hints, same diagnostic set as 7aa4c86 |
| Python checker regression suite | 13 tests passed separately |

I downloaded the JUnit XML (artifact `17623043275`), lint XML (`17623272884`)
and checker JSON (`17623653131`). Running the checker on the downloaded
reports reproduced the parsed JSON. I also counted the new methods by full
class and name, beyond the checker's historical minimum. The SHA-256 of the
runner's summary JSON is
`a288cef87e0354bfdf3bc589ea8c386f2155605e4c84708ecb64fbd14cb41285`.

The [separate APK workflow](https://github.com/Ragnarok93/PhantomSU/actions/runs/51238515746)
also passed. The runner reported the following for `e3e74fb` before staging.

| Item | Value |
| --- | --- |
| Source output | `PhantomSU-v0.1(52)-arm64-v8a-release.apk` |
| Internal CI artifact | `PhantomSU-test-51238515746-1.apk`, artifact `17624326201` |
| APK SHA-256 | `6d70add2fd3d869ed4f3f3c4ea58e6cdb3d0e595fe5805f84fbde7078f015756` |
| v2 signer SHA-256 | `4434511a62b153126047864ee7d7c5ba8fd5cced39c3b93249cf2d2f3cf88b62` |

The certificate differs from the last recorded device signer (`c5228023…`).
Do not use this build as an in-place replacement. The release variant label
does not indicate a production signature. A later build from the documentation
commit can have a different version code.

## Release decision and handoff

**Functional equivalence remains partial. Distribution remains internal.**
No phone interaction, credential change, physical installation, actual launcher
request or release publication took place in this review. The Android test
source changed after pass 21. Its new APK still needs local compilation and
matched-pair verification. This workspace did not run local Android, native
or clang-tidy builds. GitHub results apply to the listed commits only.

See the [pass-27 engineering prompt](../../../../docs/qa/PhantomSU-Pass-27-Engineering-Prompt.md).
Open gates include authenticated lock behavior, accessible and translated
layouts, full Manager acceptance on the approved phone, clean production
signing and upgrade continuity, provider recovery, the existing directory
migration and the historical consent incident. Its attribution remains unknown.
