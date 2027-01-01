# Pass 40 reliability fix proposal — separate review before implementation

**Status: NOT APPLIED. Production code and behavior are unchanged.** This document and the companion patch are the review submission. The feature freeze stays in place. The two reliability changes below need owner approval before implementation. No phone command, installation, data clear, credential change, signing-key change or device-data edit was made.

- **Companion patch:** [pass40-reliability-fix-proposal.patch](pass40-reliability-fix-proposal.patch)
- **Production files in the patch (not modified in the worktree):** `srm/tools/module_install.sh`, `srm/src/soft_reboot.c`
- **Test-only regression fixtures added (expected to fail on the current code):**
  - `srm/tests/module_install_reliability_test.sh` — 33-check module replacement fixture (retained unchanged)
  - `srm/tests/test_soft_reboot_recovery.c` — 39-check metadata recovery fixture (retained unchanged)
  - `srm/tests/interruption_recovery_test.sh` — 57-check explicit-termination/conflict module fixture
  - `srm/tests/test_soft_reboot_interruption.c` — 26-check explicit-termination metadata fixture
  - SHA-256 repeated-recovery case in `app/src/test/kotlin/com/srm/manager/data/BackupRecoveryTest.kt`
- **Worktree state:** `git diff` for both production files is empty. `git apply --check` accepts the patch cleanly. The patch was tried only in disposable `/tmp` copies in WSL.
- **Final readiness rerun · 2027-01-01:** Current unpatched tree: module reliability 33 checks / 19 failed; module interruption 33 of 54 failed (patched copy: 57 checks / 0 failed); metadata recovery 39 / 17 failed; metadata interruption 26 / 13 failed; existing `module_install_test.sh` PASS (15 cases) and existing `test_soft_reboot` PASS (70/0). Disposable patched copy: 33/0, 57/0, 39/0, 26/0, and both existing suites PASS. Logs: `build/app/reports/final-readiness/b4-fixtures/`. The patch remains unapplied in the production tree; production recovery remains unproven.

## Defects reproduced on the current tree

1. **Failed module replacement loses original data.** `module_install.sh` runs `rm -rf "$DEST"` before `mv "$STAGE" "$DEST"`. If activation fails, the installed module directory, `module.prop`, `module.prop.orig`, user data and `disable` flag are gone. The error log says only `activate failed`.
2. **Failed provider metadata restoration reports success and discards recovery information.** `soft_reboot.c` deletes `.abort_msg` and `.injecting` before copying `module.prop.orig`, ignores a failed copy with `|| true`, and reports `abort_marker=cleared`. A retry cannot recover after the marker is gone. Missing or empty `module.prop.orig` has the same silent-success behavior.

## Acceptance criteria and evidence

| Criterion | Proposed behavior | Regression evidence |
| --- | --- | --- |
| Preserve existing user data | Move the installed module intact before activation; restore it if activation fails. Keep a complete hidden copy if rollback fails. Restore provider metadata through a temporary file and rename, without changing `module.prop.orig` or unrelated files. Keep Manager settings recovery behavior unchanged. | Module fixtures check SHA-256 hashes of `module.prop`, `module.prop.orig`, `user-data.txt` and `disable`, plus the directory tree. Recovery fixtures compare before/after FNV-1a hashes for `module.prop`, `module.prop.orig` and unrelated provider data. Settings test compares SHA-256 journal and snapshot hashes. Current tree fails all four fixtures; disposable patched copy passes all four. |
| Accurate failure reporting | Return non-zero on failed install or failed metadata restore. Report whether the old module was restored or its exact retained path. Report restore failure before clearing recovery markers. Do not report success when data or metadata was not restored. | Module fixture checks exit status and logs for activation failure and restoration or retained-path text on both attempts. Recovery fixture checks non-zero result, error text and marker state for read-only copy failure and missing backup. Current tree reports false success; patched copy passes all checks. |
| Retained recovery information | Keep the old module copy until activation succeeds. On rollback failure, never delete it and report its hidden `.backup-<id>-<pid>` path. Keep `.abort_msg`, `.injecting` and `module.prop.orig` until metadata restoration succeeds. Keep the settings journal and snapshot until verified commit. | Module fixture confirms the recovery copy and all original hashes survive a failed rollback. Recovery fixture confirms both markers stay after failed copy and after missing-backup failure, in a disposable read-only fixture. Settings test confirms the journal bytes and snapshot hash stay after three blocked clear attempts. |
| Idempotent recovery | A repeated failed install restores the same original tree each time. Terminated replacements retain the original tree in the recovery directory across retries and later successful installs. A repeated metadata restore rewrites the same content and then clears markers; a later clean pass changes nothing. Conflicting stale recovery data is never treated as the source of truth. A repeated interrupted settings recovery keeps its snapshot until commit and does not replay after commit. | Module fixtures run two failed replacement attempts and check the same hashes and tree after each. The interruption fixture SIGKILLs the installer after move-aside, after activation and during rollback, then retries and checks retained recovery data. Recovery fixture retries after fixing permissions, compares hashes, then runs a third pass with the same hashes; it also retries after restoring a missing backup. The metadata interruption fixture kills the restore shell after copy and after rename, repeats termination, and retries with a conflicting stale temp file. Settings test commits after blocked clears, then confirms two later restarts see no pending journal. |

## Proposed production changes (for approval)

### 1. `srm/tools/module_install.sh` — preserve the installed module

- Move an existing module to a same-parent hidden recovery path (`$MODULES_ROOT/.backup-$MODID-$$`) before activating the staging directory. Both paths are on the same filesystem, so the move is a rename and keeps the tree and file contents.
- If that recovery path already exists, fail closed before moving the current module. Do not overwrite an earlier recovery copy. Report `activate failed: recovery path already exists: <path>`.
- Activate the staging directory with `mv "$STAGE" "$DEST"`.
- If activation succeeds, remove the recovery copy after activation, as part of the normal successful install. Keep the existing ownership, mode, disable-flag and metamodule behavior unchanged.
- If activation fails, move the recovery copy back only when `$DEST` is absent. Report `! activate failed: previous module restored`, then abort with `activate failed`.
- If that restoration cannot run or fails, keep the recovery copy and report `! activate failed: previous module remains at <path>`, then abort with `activate failed`. The abort path cleans only staging and temporary files; it does not delete the recovery copy.
- A retained hidden backup is not listed as a module. `srm_module_list` skips directory names that start with a dot, the same rule used for `.staging-*` directories.
- Unexpected termination can leave an orphan hidden recovery directory (for example after move-aside or after activation before cleanup). Later installs do not search for, overwrite, move or delete such orphan directories; they remain intact until an operator explicitly resolves them. The fixture verifies multiple conflicting recovery directories survive failed and successful later attempts unchanged.
- Keep all unrelated installer behavior, ownership/mode handling and feature scope unchanged.

### 2. `srm/src/soft_reboot.c` — verify restoration before clearing recovery information

- If `.abort_msg` exists, require a non-empty `module.prop.orig`. Missing or empty metadata fails closed with `abort_marker=restore-failed` and exit code 4.
- Copy `module.prop.orig` to a temporary file in the same module directory, then rename it over `module.prop`. Remove the temporary file on a handled failure.
- Remove `.abort_msg` and `.injecting` only after the copy and rename succeed.
- Return a distinct error for restore failure: `zygisknext module.prop restore failed; abort marker retained`.
- Keep `abort_marker=absent` when no marker exists. Keep `abort_marker=cleared` only after verified restoration. Keep the existing `abort_marker=clear-failed` and `zygisknext abort marker cleanup failed` path when marker removal fails.
- The soft restart stops at the marker step on failure. On the first marker check this is before process cleanup and boot-stage reload. On the final marker check it is before finalization.
- **Implementation note:** approving this change requires rebuilding the `srm` native binary for the device with the existing NDK build path and verifying its payload before any approved device test. That rebuild and any device change are not part of this proposal step.

## Failure-handling behavior

| Case | Result and report | Data and recovery state | Repeat / retry behavior |
| --- | --- | --- | --- |
| Installer: update activates | Exit 0 and the usual `- Done` output. | New module is active. Old module recovery copy is removed after activation. Existing disable flag is recreated if it was set. | Existing successful-install behavior is unchanged. |
| Installer: activation fails, rollback succeeds | Exit non-zero. Log contains `activate failed` and `! activate failed: previous module restored`. | Old module is back at `$DEST` with the same file hashes and directory tree. Staging and temporary files are removed. | A repeated failed attempt restores the same tree again. Fixture checks two attempts with identical hashes and tree. |
| Installer: activation fails, rollback cannot run or fails | Exit non-zero. Log contains `activate failed` and `! activate failed: previous module remains at <path>`. | The complete old module tree stays in the hidden recovery directory with all original hashes. The installer does not report that restoration succeeded. Staging and temporary files are removed. | The recovery copy stays until an operator moves it back. A later install does not remove that retained copy. |
| Installer: recovery path already exists | Exit non-zero. Log contains `activate failed: recovery path already exists: <path>`. | Current module stays at `$DEST`; the existing recovery copy is not overwritten. Staging and temporary files are removed. | Operator must resolve the path before another install. No recovery data is deleted. |
| Installer: move-aside fails | Exit non-zero. Log contains `activate failed: could not preserve previous module`. | Current module stays at `$DEST`. Staging and temporary files are removed. | Retry after fixing the cause. |
| Recovery: no `.abort_msg` | Soft restart continues and reports `abort_marker=absent`. | No metadata or marker change. | Same as before. |
| Recovery: marker exists, restore and rename succeed, marker removal succeeds | Soft restart continues and reports `abort_marker=cleared`. | `module.prop` matches `module.prop.orig`. Markers are gone. `module.prop.orig` and unrelated data are unchanged. | A later pass sees no marker and reports `abort_marker=absent`. |
| Recovery: marker exists, `module.prop.orig` missing or empty | Soft restart fails with `zygisknext module.prop restore failed; abort marker retained`. Shell output is `abort_marker=restore-failed` (exit 4). | `module.prop` is unchanged. `.abort_msg` stays. `.injecting` stays if it was present. `module.prop.orig` is absent or remains empty. | Retry fails closed until valid metadata backup exists. After it is restored, retry copies it, clears markers and preserves hashes. |
| Recovery: marker exists, copy or rename fails | Soft restart fails with the same restore error and `abort_marker=restore-failed` output. | `module.prop` is untouched. Markers and `module.prop.orig` stay. Unrelated data is unchanged. Temporary restore file is removed on the handled failure. | After fixing permissions, retry restores `module.prop` to the `module.prop.orig` hash and clears markers. A third pass is idempotent with unchanged hashes. |
| Recovery: restore succeeds, marker removal fails | Soft restart fails with `abort_marker=clear-failed` and the existing error `zygisknext abort marker cleanup failed`. | `module.prop` is already restored; any marker that remains stays. | A later pass writes the same restored content again and retries marker removal. |
| Installer: unexpected termination before activation | No installer report is possible after SIGKILL; the next invocation sees the retained state. | The original module is intact in the hidden `.backup-<id>-<pid>` directory with all hashes and tree, and staging remains disposable. | A repeated failed attempt keeps that recovery copy unchanged; a later successful install does not delete it. |
| Installer: unexpected termination after activation, before backup cleanup | No installer report is possible after SIGKILL. | The new module is active at `$DEST`; the complete old module remains in the hidden recovery directory with all hashes and tree. | A repeated failed attempt rolls back the active module and keeps the earlier recovery copy unchanged; no extra copy is left after rollback. |
| Installer: unexpected termination during rollback | No installer report is possible after SIGKILL. | The original module is already back at `$DEST` with all hashes and tree; staging remains disposable. | Two later failed attempts each restore the same original tree and report restoration; staging clears on the next attempt. |
| Installer: conflicting recovery directories | Existing orphan recovery directory content is retained; a new interrupted replacement adds its own hidden directory. | Both recovery directories keep their distinct content and trees; neither is overwritten or deleted. | Later failed and successful attempts leave both recovery directories unchanged. |
| Recovery: unexpected termination after temp copy or after rename | The command shell dies before it can print `abort_marker`; the C caller fails the soft restart because the marker output is absent. | After copy termination, `module.prop` is untouched, markers remain and the temp file remains. After rename termination, `module.prop` has verified restored content, markers remain and the temp file is gone. | Repeated termination preserves the same state. A retry with a conflicting stale temp file ignores temp content, restores from `module.prop.orig`, removes temp and clears markers only on success. |

## Changes to existing recovery semantics (review required)

1. **Missing or empty `module.prop.orig` now fails closed.** Previously, an existing `.abort_msg` with missing or empty backup cleared both markers and reported success. Now it fails the soft restart, reports the restore error and keeps the markers. An installation in that state cannot complete soft restart until valid `module.prop.orig` is available. This is the main behavior decision for the owner.
2. **Marker removal now depends on verified restoration.** Previously markers were removed first and a failed copy was ignored. Now `module.prop` must be copied and renamed successfully before either marker is removed.
3. **Direct overwrite is replaced by copy-to-temp plus rename.** A failed restore no longer changes `module.prop`. A handled failure removes the temporary file. A hard interruption during the copy can leave the hidden temporary file `.module.prop.srm-restore`; the next attempt overwrites it, then removes it on a handled failure or renames it into place on success. The retry still produces the same restored content. A hard interruption during copy or after rename leaves both recovery markers in place; the next attempt must still verify restoration before clearing them.
4. **Existing recovery outputs and controls are kept where behavior is unchanged.** `abort_marker=absent` still means no marker. `abort_marker=cleared` now means verified restoration. Marker-removal failure still uses `abort_marker=clear-failed` and fails the restart. Step names and the rest of the soft-restart sequence are unchanged except that a failure stops at the marker step.
5. **Installer failure now preserves the old module.** Successful installs keep their current behavior. On activation failure, the old module is restored instead of deleted. If restoration fails, the old module is kept in a hidden recovery directory and the log gives its exact path. Recovery path collision fails closed without deleting the old module or an earlier recovery copy.
6. **No change to Manager settings recovery or other contracts.** The settings journal, snapshot and commit behavior stay as they are. No production Manager code, warning timing, credentials, signing, feature behavior or device data is changed by this proposal.

## Regression evidence

These fixtures use only disposable trees and nonprivileged host tools. They do not use `/data/adb`, root, a device, a network or real module data. The worktree fixtures fail on the current code as intended. The patch was applied only to a disposable `/tmp` copy of `srm/src`, `srm/tests`, `srm/tools` and `srm/Makefile` in WSL.

| Fixture / check | Current worktree | Disposable patched copy |
| --- | --- | --- |
| `srm/tests/module_install_reliability_test.sh` — 33 checks (retained): two failed replacements, restored hashes/tree, failed rollback keeps recovery copy and reports path, existing recovery path collision, move-aside failure, staging cleanup | **FAIL — 33 checks, 19 failed** (recorded Pass 40; fixture unchanged). | **PASS — 33 checks, 0 failed** (fresh rerun this pass). |
| `srm/tests/test_soft_reboot_recovery.c` — 39 checks (retained): read-only copy failure, marker retention, retry, missing/empty backup, marker cleanup, third idempotent pass, stale temp interruption, post-restore pre-cleanup interruption, read-only interruption retry, content hashes | **FAIL — 39 checks, 17 failed** (recorded Pass 40; fixture unchanged). | **PASS — 39 checks, 0 failed** (fresh rerun this pass). |
| `srm/tests/interruption_recovery_test.sh` — 57 checks: SIGKILL after move-aside, after activation and during rollback; repeated failed retries; 2 conflicting recovery directories; hashes and trees; staging cleanup | **FAIL — 54 checks, 33 failed** (fresh rerun; the three termination checks that are not reached on the unpatched code are omitted). | **PASS — 57 checks, 0 failed** (fresh rerun). |
| `srm/tests/test_soft_reboot_interruption.c` — 26 checks: SIGKILL after copy and after rename, repeated termination, conflicting stale temp, retry, idempotent pass, hashes | **FAIL — 26 checks, 13 failed** (fresh rerun). | **PASS — 26 checks, 0 failures** (fresh rerun). |
| Existing `srm/tests/module_install_test.sh` — 15 cases, including normal install and failed customize | Unchanged from prior PASS. | **PASS — 15 cases** (fresh rerun). |
| Existing `srm/tests/test_soft_reboot.c` — 70 checks, including the real abort-cleanup command on the normal path | Unchanged from prior PASS. | **PASS — 70 checks, 0 failures** (fresh rerun). |

### What the new fixtures cover

- **Module installer:** Creates a baseline installed `zygisksu` module in a disposable `mktemp` tree, adds `user-data.txt` and `disable`, and records SHA-256 hashes of `module.prop`, `module.prop.orig`, `user-data.txt` and `disable`, plus a sorted directory tree. A fake `mv` fails only `STAGE -> DEST` (Case A, two consecutive failed attempts) or also fails `backup -> DEST` (Case B). Case A checks non-zero exit, failure text, restoration text, preserved hashes/tree and staging cleanup. Case B checks non-zero exit, failure text, retained hidden backup, preserved hashes/tree, exact recovery path in the log and staging cleanup. Case C pre-creates the exact `.backup-zygisksu-$$` path for the installer PID through a disposable `sh` wrapper, then checks non-zero exit, collision message, exact path in the log, preserved current module hashes/tree, retained earlier recovery content, a single recovery directory and staging cleanup. Case D makes only `DEST -> backup` fail, then checks non-zero exit, preserve-failure message, preserved current module hashes/tree, no partial backup and staging cleanup.
- **Metadata recovery:** Runs the real production `SR_ZN_ABORT=1` command through a fake root callback in a disposable `/tmp` tree. The module directory is made read-only so the nonprivileged copy fails. It checks failure result, error text, marker retention, and FNV-1a 64-bit hashes of `module.prop`, `module.prop.orig` and unrelated provider data. It then repairs permissions, retries, checks the restored hash and marker cleanup, and runs a third pass to check idempotence. It also removes `module.prop.orig`, checks fail-closed behavior and marker retention, restores the backup, and checks retry success and hashes. Three interruption states follow: a stale `.module.prop.srm-restore` temp file is overwritten and removed on verified recovery; markers remaining after `module.prop` was already restored are cleared with all hashes unchanged; and a stale temp file with a read-only directory fails closed with markers retained, then a repaired retry restores `module.prop`, removes the temp file and preserves all hashes.
- **Explicit module interruption:** The new 57-check fixture uses a fake `mv` that SIGKILLs the installer after move-aside, after activation before backup cleanup, or after rollback rename during a failed activation. It checks non-zero termination, original hashes/tree in the retained recovery directory, active-module trees, staging cleanup/retention, repeated failed attempts, later success, and two conflicting recovery directories that must both remain unchanged. The three termination checks that cannot run on the current code are skipped there, so the current-tree failure count is 54 checks / 33 failed.
- **Explicit metadata interruption:** The new 26-check fixture uses PATH wrappers for real `cp`/`mv` that SIGKILL the `SR_ZN_ABORT=1` command shell after copy or after rename. It checks failure reporting, marker retention, untouched or restored `module.prop`, temp-file state, repeated termination, conflicting stale temp content, retry cleanup and idempotence with FNV-1a hashes. On the current tree 13 of 26 checks fail because markers are deleted before copy and the unpatched command does not use temp/rename.
- **Settings recovery:** `BackupRecoveryTest.repeatedInterruptedRecoveryKeepsSnapshotHashUntilVerifiedCommit` uses an in-memory journal with SHA-256 hashes. Three blocked clear attempts leave journal bytes and the complete previous snapshot hash unchanged. The next attempt commits the verified restore and removes the recovery record. Two later restarts see no pending journal. Targeted host run: `BackupRecoveryTest` 12 tests and `BackupStorageTest` 4 tests passed with 0 failures, errors or skips. No Kotlin production code changed by this proposal.

Observed metadata hashes (FNV-1a 64-bit):

- Before failure: `module.prop` abort text `89e407da0c5c8d73`; `module.prop.orig` `d5661fa47224b387`; unrelated data `b7d30fcd19f59995`.
- Current code: failed restore leaves `module.prop` at `89e407da0c5c8d73`, removes the markers and reports success. Retry and marker-absent paths keep the wrong prop hash.
- Patched copy: failed restore keeps both markers and all before hashes. Retry changes only `module.prop` to `d5661fa47224b387`; `module.prop.orig` and unrelated data stay `d5661fa47224b387` and `b7d30fcd19f59995`. The third pass leaves all hashes unchanged.

### What was not run

No production file was edited. No native `srm` or `srmd` binary was rebuilt. No fixture ran on a phone, and no root, install, reboot, data clear, credential change or signing change was made. Manager instrumentation was preserved unchanged and is not run on a device. Its earlier compile check (`:app:compileDebugAndroidTestKotlin`) and host runner check (5/5) still stand; they were not repeated because no code in that area changed. The seven physical methods remain prepared only.

## Implementation and verification plan after approval

1. Apply the approved patch to the two production files.
2. Rebuild the native `srm` binary with the existing NDK path and verify its packaged checksum before any device test.
3. Rerun all four regression and interruption fixtures, existing `module_install_test.sh`, existing `test_soft_reboot`, and the B8 host release gate after the production change. Record the results.
4. Run the approved device checks for B4, B5 and B7 on an approved target. Do not change device data, credentials, grants or signing values without a separate approved plan.
5. Keep B4 open until the fix is approved, implemented, rebuilt and verified on an approved device. Keep the authorization incident B6 open until retained supporting evidence exists or the owner records explicit residual-risk acceptance. Closed alpha stays blocked by B1–B8.

## Pass 46 final technical review (patch and fixtures unchanged; not approved)

Technical review of the proposed patch is complete. No production file was edited: `git diff` for `srm/tools/module_install.sh` and `srm/src/soft_reboot.c` is empty, `git apply --check` passes, and the two existing fixtures plus the four recovery/interruption fixtures are unchanged. Their SHA-256 values are recorded in `build/app/reports/pass46-final-acceptance/b4-fixture-sha256.txt`.

Reviewed behavior:

- **Module replacement:** move the installed module to a same-parent hidden `.backup-<id>-<pid>` path before activation; fail closed on an existing recovery path; restore only when `$DEST` is absent; if restoration cannot run or fails, keep the copy and print its exact path; leave hidden copy cleanup to successful activation; keep `srm_module_list` and the metamodule glob from listing hidden directories.
- **Metadata restoration:** require a non-empty `module.prop.orig`; copy to `.module.prop.srm-restore` and rename over `module.prop`; keep `.abort_msg`, `.injecting` and `module.prop.orig` until the verified copy and rename succeed; report `abort_marker=restore-failed` with exit 4 and the distinct C error on failure.
- **Interruption and conflict handling:** retained recovery directories are never searched, overwritten, moved or deleted by later installs; a conflicting stale restore temp file is overwritten from `module.prop.orig`; a repeated restore writes the same content and a later marker-absent pass changes nothing; a repeated failed install restores the same original tree.
- **Failure reporting:** failed activation returns non-zero and reports restoration or the retained recovery path; failed restore returns non-zero and reports the restore failure before clearing markers; no fixture reports success when the old module or metadata was not restored.

Residual limitations found in the review (not fixed by this patch; decide before approval):

1. **Marker cleanup is not atomic across both markers.** `rm -f "$RT/.abort_msg" "$RT/.injecting"` can remove `.abort_msg` and then fail on `.injecting`. The command returns `abort_marker=clear-failed` (C error), but on the next pass `[ -f "$RT/.abort_msg" ]` is false, so it prints `abort_marker=absent` and reports success without retrying removal of `.injecting`. The statement above that a later pass retries marker removal is true only while `.abort_msg` still exists. No fixture covers partial marker deletion.
2. **Successful-activation backup cleanup is silent.** `rm -rf "$BACKUP" 2>/dev/null` ignores failure, so an undeleted old copy stays hidden and the install still reports success. Unexpected termination during this cleanup can leave a partial backup copy; the complete old-copy guarantee ends when cleanup starts.
3. **Symlink destination reporting edge (low impact).** The restore branch tests `[ -e "$BACKUP" ]` without `-L`, while move-aside accepts a symlink `$DEST`. If a dangling symlink was moved to the recovery path and activation fails, the copy remains but the log can report only `activate failed` without the retained path.

No new data-loss path was found in the reviewed fixture scenarios. This review does not approve the patch; B4 remains blocked pending the owner decision below.

### Pass 47 accounting of residual limitations (patch and fixtures unchanged; not approved)

Pass 47 rechecked the patch and six fixtures: their SHA-256 values still match Pass 46, `git apply --check` passes, and privileged production diff is empty. The three Pass 46 residual limitations remain OPEN and are not accepted or fixed by the patch:

1. Non-atomic `.abort_msg` / `.injecting` marker cleanup: after `.abort_msg` is gone, a later pass reports `abort_marker=absent` without retrying `.injecting` removal.
2. Silent successful-activation backup cleanup: `rm -rf` failure is ignored and interruption during cleanup can leave a partial hidden backup.
3. Dangling-symlink backup reporting: the restore branch uses `-e` without `-L`, so the retained path can be missing from the log.

The owner must accept these limitations explicitly or request patch changes before approval. B4 remains blocked and the patch remains unapplied.

## Review decision requested

1. Approve, reject or adjust the module backup/restore change, including the fail-closed recovery-path collision behavior, and state whether to accept or fix the Pass 46 residual cleanup/reporting limitations.
2. Approve, reject or adjust the metadata copy-then-rename change and the fail-closed missing/empty `module.prop.orig` behavior. This is a change to existing recovery semantics. State whether to accept or fix the Pass 46 non-atomic marker-cleanup limitation.
3. Approve rebuilding the native `srm` binary after implementation, then rerunning the targeted fixtures and the B8 host gate before device verification.
4. Confirm that no unrelated feature work, credential change, signing change or device-data change is authorized by this approval.
