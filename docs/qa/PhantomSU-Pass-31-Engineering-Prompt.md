# Pass 31 · Manager lock and accessibility acceptance

Work on `Ragnarok93/PhantomSU`, branch `Release-Candidate`. Read `AGENTS.md`, [pass 30](../../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass30.md) and [the physical checklist](../DEVICE_VALIDATION_CHECKLIST.md). Record the starting SHA and preserve local work. Fetch and fast-forward only when safe.

## Decide whether any physical case is possible

The target is the physical Galaxy S20+ SM-G986U1 on API 33, user 0. No emulator. The last recorded build 45 and old pass-27 test APK share a certificate but cannot run the current Manager tests. That question is settled. Do not repeat the old preflight or pass-25 fixture. Do not rebuild an isolated copy of the dialog.

Check local artifact availability without modifying the phone. If the intended, current, compatible pair is unavailable, record the missing input once and move to the offline cases. Never substitute a release-variant APK, an old host or an unrelated certificate. A GitHub APK build alone is insufficient.

For a compatible pair, report the exact source, hashes, versions, variant, signer fingerprints, debuggability, activity and runner. Separate the request for an approved physical test from any proposed installation. Describe whether the original installation can be restored without data loss. Obtain explicit owner approval before any device changes or test execution. This prompt grants no such permission. No primary-phone credential changes, real grants, module operations, launcher mutations, package changes, key changes or reboots.

## Work that can proceed independently

1. Run the current host checks with the existing WSL toolchain. Use the current report profile. The GitHub baseline at `69aba24` is 393 tests across 61 suites, 46 required methods, 0 lint errors, 71 warnings and 9 hints. Verify the named lock methods and backup activity recreation cases against the fresh JUnit XML. Run both Python test suites. Archive only sanitized results.
2. Extend lock lifecycle coverage beyond isolated prompt state. Use the real Manager lock composable with disposable test data and a controlled lifecycle. Test a stop during a pending prompt, repeated stops, a retry, rotation and activity recreation. Validate that cancellation does not disturb a later prompt, busy feedback settles, and protected content stays absent until authentication. Preserve any pre-existing secure window flag. Keep actual authentication decisions in the platform callback. No debug unlock controls, test credentials or production authentication overrides.
3. Verify timeout behavior at the boundaries of the supported immediate, one-minute and five-minute choices using a deterministic clock. If a small pure elapsed-time helper is useful, test it at just before, exactly at and just after each threshold. Record a timing test separately from end-to-end authentication.
4. Check the locked screen in English and Simplified Chinese at font scale 2.0 with limited height. Test a long localized error. Verify the heading, readable instructions, a single reachable action, scrolling and announced error semantics. Use screen-level assertions. Report physical TalkBack separately.
5. Fix reproducible defects in this UI scope. Keep the public signing policy, backup schema and native implementation unchanged. If a dependency fetch fails, capture the first failing request, status, time and task with sensitive data removed. Distinguish a service error from a failed assertion. Do not suppress failures or lower coverage.

## Physical cases when separately approved

Use the approved physical target and installed pair only. The existing two shortcut methods test an in-memory publisher. They provide no proof of lock authentication or launcher behavior. Never mark biometric, credential fallback, Recent Apps, TalkBack or actual process-loss behavior as passed from a simulation. If the phone lacks a secure credential, leave real authentication blocked and preserve its settings. Capture no credentials or private screen contents.

## Delivery

Record the exact source and artifact identities, results by environment, remaining blockers and cleanup in `FINDINGS-pass31.md` and a scoped `pass31/` directory next to prior evidence. Keep the historical findings unchanged. Update current docs. Commit and push scoped work and sanitized evidence to `origin/Release-Candidate` without force. Verify the live remote SHA and check both workflows on the code commit. Return commit links, counts, and independent Manager acceptance and distribution verdicts. No public release.
