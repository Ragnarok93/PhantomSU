# Pass 29 · Manager backup and physical UI acceptance

Start from the latest `origin/Release-Candidate` in the actual PhantomSU checkout. Preserve local changes and fast-forward only if safe. Read `AGENTS.md`, the development guidance, [pass 28](../../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass28.md) and [the device checklist](../DEVICE_VALIDATION_CHECKLIST.md). Pass 28 changed the physical runner, report validation and backup UI. GitHub passed 381 tests in 59 suites at `d1b0446` with 71 lint warnings, 9 hints and no errors. CI build 57 has a different certificate from build 45. Do not use it as a replacement. Keep the candidate internal.

## 1. Resolve the device decision first

Use the physical Galaxy S20+ SM-G986U1, API 33, arm64-v8a, user 0. No emulator. Two visible transports do not identify two different phones. Select one known transport explicitly and keep serials and network addresses out of the evidence.

Pass 27 already established that the installed host (build 45, `889dc2b6…2477`) and the local instrumentation APK (source `aa1ea32`, `207256c5…50bd`) have the same certificate. The host is older, is not debuggable and lacks the test activity. Do not run that combination. Do not spend another pass reproducing this mismatch or replaying the pass-25 fixture.

- Check whether an authorized current-source, debuggable Manager host and matching test APK are already available. Record source commit, variant, version, package names, runner, test activity, sizes, full SHA-256 digests, public certificate digests and exact test methods. A version code by itself cannot establish source identity. Do not publish private keys or local paths.
- If a compatible pair is absent, report the first missing input once and continue with sections 2 and 3. No install, upgrade, removal, clearing data, key substitution, launcher changes or settings changes on the phone are authorized by this prompt. Do not treat a matching certificate as permission to replace the Manager. A production signing decision is separate from debug testing.
- If the pair becomes available, present the exact pair and a data-preserving test and cleanup plan for approval **before** phone changes or execution. State explicitly if an upgrade cannot be reversed without data loss. The pass-25 one-run approval is spent. Never run against the primary installation merely because package checks passed.

## 2. Close the remaining backup lifecycle gaps offline

Run `python3 tools/test_report_check.py` and `python3 tools/test_physical_ui_tests.py` from the checkout in WSL. Both suites use disposable files. Run the current Manager host suite and lint. Use the current checker on the fresh XML, with no historical profile. Retain actual totals and compare lint by rule and message against a same-environment baseline.

Work with disposable app data and a fake document provider. Add focused coverage in `BackupScreenTest` or a closely scoped sibling for the following cases.

1. Hold initial recovery, deliver an already-open export picker result after screen recreation, release recovery, and verify the destination is written exactly once with the recovered snapshot. The new export queuing path needs this dedicated test. Check cancellation and provider write failure separately. Confirm the UI never reports success on a failed write.
2. Change repository configuration without changing the number of sources, then confirm the old preview. Verify the newer configuration survives, the error is localized and no success toast or journal is left. Re-import and confirm only the intended section. Verify actual settings before and after. Keep the test offline.
3. Distinguish removing a composable from recreating its host activity. Use an activity recreation test during slow I/O. Check that the UI settles and no extra document request or write occurs. Never label recreation as process death. Check the English and Simplified Chinese empty-backup and stale-review states, including a large font.
4. Fix any reproduced defects with focused regressions. Preserve backup schema, exclusions, selective restore, cancellation and verified cleanup. Keep unrelated changes out of scope. Do not touch real settings, credentials, approvals, modules or the native backend.

## 3. Physical testing only if the exact run is authorized

Consult the [runner contract](../DEVICE_VALIDATION_CHECKLIST.md#pass-28-physical-ui-runner). Use a native SDK toolset available to the selected shell. Confirm device and pair preflight independently. The runner uses a preinstalled pair and cannot build or install either APK. Leave the execution switch unset until this exact run is approved. Never keep it in a persistent shell profile.

- Save only sanitized evidence. Confirm both exact methods have one start and one success each. Treat a timeout, partial result, changed pair or failure as incomplete. Do not issue an automatic retry after a timeout.
- Distinguish in-memory publisher instrumentation from real Samsung launcher interactions. Report TalkBack, secure authentication, rotation, 2.0 font and physical process loss separately. Do not enable a screen credential on the primary phone. No unapproved launcher or authentication actions.
- Verify before and after package identities, shortcut count and approved temporary state. Leave pre-existing packages and user data intact. No broad cleanup.

## 4. Commit evidence and report

Record source SHA, actual coverage, blocked prerequisites, any failed attempts, tests and cleanup in `FINDINGS-pass29.md` and a sanitized `pass29/` under `rootmgr/evidence/phantom/psu-rc-2026-12-21/`. Keep historic reports unchanged. Omit APKs, signing material, private paths, device identifiers, raw network endpoints and data files. Update current summaries and the checklist. Commit and push scoped changes to `origin/Release-Candidate` without force, verify the live ref, check Actions on the code commit and return the commit links. Report full Manager acceptance and distribution readiness separately. Do not publish a release.
