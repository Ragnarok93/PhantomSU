# PhantomSU pass 27 engineering prompt

Work in `Ragnarok93/PhantomSU` on `Release-Candidate`. Your goal is to verify the current Manager's settings recovery and accessible UI on the local toolchain and close the gap between the GitHub build and the phone. Keep all evidence tied to the exact source and APK that produced it. The candidate is internal.

## Start from the pushed tree

1. Read `AGENTS.md` and the applicable development guidance. Record the current path, branch, HEAD, remote SHA and short status. Preserve local work. Fetch and fast-forward only if safe. Do not reset or force-push.
2. Read [pass 26](../../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass26.md), [the device checklist](../DEVICE_VALIDATION_CHECKLIST.md) and [the parity matrix](../PARITY_MATRIX.md). Check for newer commits before applying any change.
3. Use the physical Galaxy S20+ SM-G986U1, Android 13, user 0 as the device target. No emulator. Pass 25 used its one authorized run. Do not repeat the old fixture, rebuild another copy of the dialog or rely on the old test APK. The instrumented source changed in pass 26.

## First priority — exercise the actual backup flow

- Reproduce the current host suite, lint and release Kotlin compile. Run the repository report checker on fresh XML and run `python3 tools/test_report_check.py`. The GitHub baseline at `e3e74fb` is 365 tests in 58 suites, 0 failures/errors/skips, 72 lint warnings and 9 hints. Check all eight new backup cases and the Chinese switch test by class and method. Report failures, skips and lint differences. Keep the local evidence outside volatile temporary directories.
- Review `BackupRestore`, `SettingsBackup`, `BackupSettingsScreen`, `BackupRecoveryTest` and `BackupStorageTest`. Verify the two storage tests and the callback-based failure cases executed. The storage tests simulate a restart state using disposable application data. They do not kill a process.
- Add a screen-level regression for a pending or unreadable journal in disposable data. Use English and Simplified Chinese. Verify a recovery failure is presented as an error, no successful-restore toast appears, and the previous snapshot survives. Check import cancellation and selective appearance restore. Include a restart after recovery to catch a stale replay.
- Check for stale previews while recovery is running and slow storage on the UI thread. If reproduced, serialize visible progress and prevent competing imports. Keep blocking storage work off the UI thread. Preserve user cancellation before commit and handle rotation without firing an import twice. Confirm that partial failures never appear as success. Do not change the backup schema or introduce new exported data.
- Both `ManagerApp` and `BackupSettingsScreen` invoke recovery on entry. Confirm that their notices, appearance refresh and error state agree. Distinguish reopening Backup from restarting the entire Manager. Test loss of process only with disposable test data on an approved target. Do not damage a real journal or overwrite the owner's preferences.

## Second priority — verify the current Android test pair

1. Compile `:app:assembleDebugAndroidTest` with the current source. Resolve any test compile or resource failures. Verify both methods in `ShortcutDialogInstrumentedTest` are present. Check the target package, test runner, variant, full certificate digests, version, APK sizes and SHA-256 values with the existing preflight tool. Confirm the tested host has the required debug test activity and matching source. An old matching signature alone is insufficient.
2. If physical access is available, inventory only the approved phone and compare the installed package against the intended pair. The last recorded installed Manager was build 45, digest starting `889dc2b6`, signer starting `c5228023`. Recheck these facts. CI build 52 from `e3e74fb` has a different signer (`4434511a…`) and cannot update that install. Keep full keys private. Do not replace keystores, uninstall the installed Manager or clear data to resolve a mismatch.
3. No new installation, package removal, credential change, grant, module change, launcher mutation or reboot is authorized by this handoff. Before changes on the phone, obtain approval for the exact package pair and reversible test plan, including cleanup. Continue independent build and test work if that approval or a compatible pair is unavailable.
4. With approval and a compatible pair, use the repository runner on the explicitly selected physical device. Record start, terminal result and cleanup for each method. These tests use an in-memory publisher. Record real Samsung launcher behavior separately, only if authorized. Check the icon toggle as one focus target with a label and checked state, spoken feedback, retry and cancellation. Check English and Chinese at the original scale and 2.0 in both orientations. Restore any approved temporary changes and verify the baseline.
5. Keep the primary phone's screen credentials unchanged. Leave real authentication blocked unless a suitable authorized physical target already has a secure lock. Report TalkBack and visual inspection independently.

## Deliver and sync

- Write `FINDINGS-pass27.md` and sanitized evidence under `rootmgr/evidence/phantom/psu-rc-2026-12-21/`. Update the current summary, checklist and known issues. Distinguish host, CI, instrumentation and real launcher results. For each block give the first missing prerequisite and continue unrelated work.
- Exclude private paths, serials, wireless endpoints, keys, credentials, APKs and build directories. Preserve the original evidence. Review staged content, commit the scoped source, tests and sanitized evidence, then push to `origin/Release-Candidate`. Verify HEAD, remote tracking ref and the live remote SHA agree. Report any unrelated local changes left intact.
- Return the commit link, test counts, exact artifact identity, CI links, before/after state and cleanup. Give independent verdicts on full Manager acceptance and public distribution. Do not publish a release or change signing policy.
