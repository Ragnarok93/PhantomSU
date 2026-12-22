# PhantomSU pass-15 — Repeat pin feedback and permission source correction

Date: 2026-12-22. Branch: `Release-Candidate`, HEAD `248e25b`. All pass-15
work is uncommitted on top of pass 14. No commit or push was made.

## Baseline preserved

- Pass-14 patched build 45 remains the last reviewed artifact:
  `PhantomSU-v0.1(45)-arm64-v8a-release.apk`, 4,406,991 bytes, SHA-256
  `889dc2b640ccf2ae7318c8cba4e6b568c241cd8c80e7f722441d4ac6fd672477`,
  debug-signed.
- Pass-14 baseline: 349 tests in 55 suites, 0 failures; lint 0 errors / 61
  warnings / 9 hints.
- Pass-14 device observations remain recorded; no new device install was made.

## Source changes

### P0 — Directory access

Source of the setting was changed from mode `0737`/`0777` to mode `0770` with
the daemon's group:

- `srm/src/srmd.c`: `g_paths.modules` is `0770`; new and existing module
  directories are `chown`ed to the daemon group and `chmod 0770`; bpf directory
  is `0770`.
- `srm/tools/module_install.sh`: staging and installed module directories use
  `0770`; installed directory group is set to group ID 2000.
- `srm/tools/boot_hook.sh`: existing module directories are migrated to group
  2000 and mode `0770`.

Effect: the UID 2000 daemon and root keep read/write/search; other local uids
lose list/create/rename/replace/delete access. Storage measurement no longer
depends on broad other access. Existing device directories remain `0737` and
have not been remediated or verified on the phone.

### P1 — Repeat shortcut feedback

- `ManagerShortcuts.kt`: `ShortcutPinPhase` adds `ALREADY_PINNED`.
  `ShortcutPinSession.start(..., force = false)` now checks
  `publisher.hasPinnedShortcut(shortcutId)` before submission. A known pinned
  shortcut publishes `ALREADY_PINNED` and makes no request. An explicit retry
  can pass `force = true`.
- `existedBefore` is now nullable to distinguish known absent from unknown.
  `settleNotConfirmed` confirms only when the shortcut was known absent before
  or carries this attempt id.
- `ShortcutUi.kt`: shows "Already pinned." and lets the Pin button request
  again when the state is `ALREADY_PINNED`.
- Resources: added `mgr_shortcut_status_already_pinned` in English and
  Simplified Chinese.

Existing callback, receiver, action, attempt identity, duplicate rejection and
cleanup behavior remain unchanged.

## Verification

- Host C tests: `make -C srm test-c` passed, including `test_srm`,
  integration tests, policy, ksud, selinux stage, bpf diag and zygisk tests.
- Kotlin unit tests: `:app:testDebugUnitTest` passed, 349 tests in 55 suites,
  0 failures. `ManagerShortcutsTest` passed after adding the known-pinned
  behavior.
- Lint: `:app:lintDebug` passed with 0 errors and 61 warnings.
- No device tests were run in this pass.
- Existing device directories are not remediated.

## Optimized build check

- `:app:assembleRelease -PallowDebugSignedRelease=true` passed.
- Artifact: `PhantomSU-v0.1(45)-arm64-v8a-release.apk`, 4,407,107 bytes,
  SHA-256 `432213fb8a1582e4e32a36d191fe14820ac3493e2277a2a36dc276deb608558d`.
- Signer remains the internal debug certificate from pass 14
  (`c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae`).
- This is an internal debug-signed build, not a production release.

## Remaining gaps

- Existing `0737` device module directories need migration and verification.
- Production signing credentials absent.
- Secure-lock, TalkBack, fresh-install and isolated-device tests remain open.
- Provider metadata recovery and the `03:14:52Z` incident remain unattributed.
- Samsung repeat-prompt Cancel/Back behavior remains recorded launcher
  behavior, not a code regression.
