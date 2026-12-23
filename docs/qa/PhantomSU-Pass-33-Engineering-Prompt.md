# Pass 33 · Diagnostics export and physical acceptance decision

Use `Ragnarok93/PhantomSU` on `Release-Candidate`. Read `AGENTS.md`, [the pass-32 report](../../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass32.md), [open issues](../../KNOWN_ISSUES.md) and [the device checklist](../DEVICE_VALIDATION_CHECKLIST.md). Preserve local work and fast-forward only when safe. Record the source SHA.

## Decide once whether physical acceptance is possible

The owner wants physical testing on the SM-G986U1, API 33, arm64-v8a, Android user 0. Do not use an emulator. The last observed installation was build 45. The pass-27 test package shares its certificate but requires a different host. Pass 25 consumed its one permitted fixture run. Do not repeat those checks, replay the fixture or use a CI artifact as a substitute.

CI build 66 has a different certificate from the last observed installation. The GitHub baseline on `9e4d98b` is 408 tests in 63 suites, 71 lint warnings and 9 hints. Check only for new information. If no compatible, owner-approved host and test pair already exists, record the missing prerequisite once. Finish the independent work below and stop scheduling additional device checks until that input changes. If a pair exists, present the identities, source, variants, certificate fingerprints, app and test digests, and the data-preservation and cleanup plan to the owner before any installation or execution. If rollback would require losing current data, say so explicitly. This handoff grants no device authorization. Keep the current Manager, credentials, keys, grants, launcher, modules and settings untouched.

## Verify what actually leaves Diagnostics

Use a synthetic Manager snapshot, disposable files and a fake document provider or intent recorder. Never use real audit data, credentials or personal identifiers. Do not send anything to another app or external service.

1. Compare the preview with the bytes written through the save path and the text offered to the share chooser. Confirm that changing screen data after opening the preview cannot add entries to the pending copy. Verify cancellation, failed writes, recreation and one successful write. Capture intents in tests only.
2. Verify default exclusion and one-preview opt-in with 0, 1 and over 50 synthetic entries. Confirm a subsequent preview starts with the optional content off. Check both languages and long text. Keep settings backup and the separate Audit export outside this change.
3. Check whether screen recreation during an outstanding save results in an empty destination or silent loss of the pending operation. Do not persist a raw archive in saved state or preferences. If interrupted, require a clear message and fresh review before a new save. Keep storage work off the UI thread.
4. Fix only reproduced defects in this scope, with focused tests. Avoid another pass devoted to test counts or revalidating historical device limitations. The existing physical runner exercises two shortcut methods only. It cannot prove diagnostics, launcher or authentication acceptance.

## Verify and deliver

- Run the focused tests, full Manager JVM suite, lint, release Kotlin compilation, current report checker and the two Python test suites in the existing local test environment. Compare fresh XML to the same-environment baseline by class and method, and lint by rule and message. Report CI and local results separately.
- Preserve failed runs. If a host timing precondition fails, record the run link and measured result. Do not change thresholds, suppress checks or rerun until green.
- Save a concise `FINDINGS-pass33.md` next to earlier reports and include only relevant sanitized evidence under `pass33/`. Keep prior findings intact. Exclude APKs, private paths, device IDs, raw archives, network endpoints and signing material. Avoid recopying unchanged evidence.
- Commit and push the scoped work and sanitized evidence to `origin/Release-Candidate` without force. Verify the live SHA, monitor checks on the code revision and link the results. State whether an actual physical gate changed and whether release is justified. Do not publish a release.
