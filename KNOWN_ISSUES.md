# Known issues and release blockers

**Internal testing only. Closed alpha remains blocked.** The [release checklist](docs/development/pass39-release-acceptance.md)
records the evidence and remaining decisions for each item.

## Final acceptance follow-up · 2027-01-01

**Assessment: NO-GO for closed alpha.** Starting revision: `cc6cbd3247affcb66cc66ac57c71ab18b1c36e4d` on `main` (parent `81682cd…`). HEAD is unchanged; the acceptance work tree is uncommitted and no commit, push, publication, privileged change or production install was made. Existing commits, `final-readiness-2027-01-01` tag, snapshot and `build/app/reports/final-readiness/` evidence/manifest are preserved. New evidence and redacted manifest: `build/app/reports/final-acceptance/` (`evidence-manifest.json`, `.sha256`). Bilingual acceptance record: [release checklist](docs/development/pass39-release-acceptance.md) ([中文](docs/development/pass39-release-acceptance_ZH.md)).

| Item | Status | Verified result and remaining prerequisite |
| --- | --- | --- |
| B1 · Signing | **BLOCKED** | Builds 74, 81, 82 and new isolated acceptance build 83 share only the Android debug certificate `c5228023…70b8ae`, v2 only. Production signing continuity and production-signed artifacts are absent; no private material was requested or exposed. |
| B2 · Installation | **BLOCKED (production); PASS (synthetic compatibility)** | `ManagerMigrationCompatibilityTest` 5/5 PASS, including new onboarding-preference preservation and non-restore. Production fresh install and upgrade remain **NOT TESTED**. |
| B3 · Risk feedback | **CLOSED** | Final scanner outcomes only; live countdowns deferred (decision preserved). |
| B4 · Recovery | **BLOCKED (production); FAIL (unpatched fixtures, preserved); PASS (disposable patched copy, preserved); PASS (Manager-side safeguards)** | Manager blocks all installed-module replacement before the backend, writes a durable intent record for fresh installs, reports success only after independent refreshed inventory verification, preserves corrupt/unresolved records, and distinguishes `OPERATION_FAILED`, `RECOVERY_INCOMPLETE`, `RECOVERY_FAILED`, `PRESERVATION_UNKNOWN`, `RECOVERY_VERIFIED`. Privileged patch remains unapplied; production preservation is unproven. |
| B5 · Directory permission end state | **CLOSED WITH LIMITED ACCEPTANCE** | Owner accepted the recorded 0770/GID 2000 end state; data preservation remains unproven (decision preserved). |
| B6 · Audit attribution | **CLOSED BY OWNER ATTESTATION** | Owner confirmed the 2026-12-21 03:14:52 UTC Termux grant; original evidence is unchanged (decision preserved). |
| B7 · Device acceptance | **BLOCKED — partial PASS** | Isolated build 83 (host SHA-256 `272fb296…fbe1`, test `2e295a4c…3ba6c`, debug v2): instrumentation **34/34 PASS** on three consecutive fresh installs (screen sleeping before each, no manual onboarding) and **34/34 individually**; 13 onboarding tests, 13 original tests and 8 visual B4 screenshots PASS. Automated accessibility/EN/ZH/2.0-font/portrait-landscape/large-text checks PASS. Real credentials/biometrics/relock, live TalkBack (absent), live profile/service handoff and live pending-request scanner remain **BLOCKED / NOT TESTED**. |
| B8 · Final verification | **BLOCKED — partial PASS** | Final source host gate **589 tests / 89 suites**, 0 failures/errors/skipped; lint **53 warnings / 0 hints / 0 errors** (no suppressions or dependency changes; baseline 54 warnings); release/androidTest compile PASS; Python **20 + 5 + 9 = 34 PASS**; Manager report check PASS. Prior 12 failure-before cases preserved; new B4 probe fails before (replacement reaches backend) and passes after (blocked). Production-signed artifact, production gate and publication approval remain **NOT TESTED / BLOCKED**. |

Defensive changes: new `ReplacementSafety.kt` guard/codec/file store; `ManagerController` install verification/reconciliation with `UiMessage.Safety` and `PackageInstallFailure.Safety`; `PackageReview` replacement warning; defensive onboarding preference reads and `.commit()` acknowledgement; isolated, package-checked onboarding instrumentation and `DeviceReadyRule`; no production onboarding bypass or test flag. No exploit, privileged runtime, signing, release workflow or production data was changed. Device cleanup restored settings (font 1.3, rotation 0, accelerometer 1, stay-on 0), removed both `com.phantomsu.acceptance` packages/test data, kept production `com.phantomsu.app` build 81 unchanged (inventory diff empty, 47 files) and left credentials/biometrics unchanged (`locksettings get-disabled=true`, credential none, fingerprint count 0).

Remaining owner prerequisites: approve/apply/rebuild the B4 privileged patch and authorize synthetic-module preservation checks; provide production signing continuity evidence (B1); provide a production-signed APK above the installed baseline (B2); configure a device credential/enroll biometrics or approve a test credential, install TalkBack and authorize a disposable live service for profile handoff and pending-request scanner checks (B7); build and verify the production-signed artifact and separately approve publication (B8).

## Open checks · 2027-01-01 (final readiness pass)

**Assessment: NO-GO for closed alpha.** Final defensive validation started at
`69f9383b9e9980e96ba9fcb0ef32b127cfbb42d0` on `main`; the final readiness changes
are committed on `main` as `81682cd4f740e1d1d519807fd0f41240798f47f2` and preserved
by local tag `final-readiness-2027-01-01` and the outside-tree snapshot
`../final-readiness-snapshot-2027-01-01/` (all 29 files, manifest, patch,
full-history bundle and redacted evidence). The 23-file lint, regression and
evidence follow-up is a separate local commit after `81682cd` on `main` (not
pushed); its pre-commit copy is preserved in the snapshot `followup/` directory,
and `build/app/reports/final-readiness/evidence-manifest.json` records the exact
follow-up commit and evidence hashes. No publication or production change was made.
Evidence: `build/app/reports/final-readiness/`; full matrix:
[release checklist](docs/development/pass39-release-acceptance.md)
([中文](docs/development/pass39-release-acceptance_ZH.md)).

| Item | Current status | Verified result and remaining prerequisite |
| --- | --- | --- |
| B4 · Recovery | **BLOCKED (production); FAIL (unpatched fixtures); PASS (disposable patched copy); PASS (Manager false-success fixes)** | Disposable fixtures on the unpatched tree fail: module reliability 19/33 failed, module interruption 33/54 failed, metadata recovery 17/39 failed, metadata interruption 13/26 failed; existing `module_install_test.sh` (15 cases) and `test_soft_reboot` (70 checks) pass. A disposable patched copy passes 33/0, 57/0, 39/0, 26/0 and both existing suites. The 152 unpatched vs 155 patched total is reconciled: the scripts are identical and no assertion was added; the three extra checks come from three Case 3 `check_dir_matches_before` calls emitting one `directory missing` check instead of two hash/tree checks when the unpatched installer deleted the module directory (`b4-fixtures/RECONCILIATION.md`). The production patch remains unapplied; production recovery is unproven. |
| B1 · Signing | **BLOCKED** | Recorded historical build 74, the installed production-package debug build 81 and the isolated acceptance debug build 82 all carry the same debug certificate (`c5228023…70b8ae`, v2 only, no v3/v3.1 rotation). No production-signed artifact, production signing material or continuity evidence exists. None is a production-signed build. |
| B2 · Installation | **BLOCKED (production); PASS (isolated synthetic compatibility)** | `ManagerMigrationCompatibilityTest` (4 tests) and existing backup/journal tests pass with synthetic prior-version preferences, lock settings, catalog sources, templates, backup schema 1, legacy journals, corrupt/truncated records, backward-clock settlement, duplicate IDs and interrupted-restore retry. Measured production fresh install and upgrade remain NOT TESTED. |
| B7 · Device | **BLOCKED** — partial checks PASS | Initial isolated acceptance build 82 checks passed: on-device instrumentation **13/13 PASS**, UI checks for EN/ZH, 1.3/2.0 font, navigation, rotation, backgrounding/process recreation, backup preview/corrupt journal, lock gate, onboarding, unavailable-service profile presentation and interactive SAF export/import. Because initial captures pre-dated the lint edits, build 82 was rebuilt from the final post-lint tree (SHA-256 `78f1deb0…20e4`, debug, v2) and the affected checks passed again: instrumentation 13/13 after onboarding, onboarding, unavailable-service profile (`No live service — nothing to show.`, edit hidden), template en-dash validation (`1–64`, `1–80`) and `1 of 2 templates`, SAF export/import with plural differences in EN and ZH at 2.0 font and restore, corrupt-journal notice with bytes preserved (`consolidated/`, 21 new screenshots; 53 total plus `FLAG_SECURE` note). BLOCKED: real credential authentication, biometric success/failure/cancel/interruption, 1/5-minute relocking, credential changes during grace, live TalkBack (package absent), live profile editor/save/reset and service handoff, and live pending-request scanner dialog. |
| B8 · Final verification | **BLOCKED** — partial checks PASS | Post-lint host gate on the exact final source: **568 tests / 86 suites**, 0 failures/errors/skipped; lint **54 warnings / 0 hints / 0 errors** (16 warnings and 9 hints resolved without suppression; remaining 54 classified in `lint-audit.md`; no dependency change); release and androidTest Kotlin compile PASS; Python report checks 20 + 5 + 9 PASS. Baseline regression: previous implementation `69f9383` with the same 9 test files = **68 tests / 12 failures / 0 errors**; final tree = **68 tests / 0 failures** with all 12 cases covered and no compatibility shim (single production `installResultSucceeded` in `RiskFeedback.kt:55`; `regression-before/`, `regression-after/`, `consolidated/regression-evidence.txt`). Final post-lint build 82 checks and host simulation/accessibility/localization/recovery suites pass (`consolidated/`). Final production-signed artifact, production signature verification and publication approval remain NOT TESTED. |

Defensive Manager fixes in this change: unconfirmed reload, failed status/reply and `complete ok=0` no longer report success; install results use the failure marker even when exit status is 0; backup restore rejects out-of-domain setting/appearance values before any write and partial settings restores preserve unspecified keys; diagnostics redacts two-label package names; a backward wall-clock correction still settles a pending decision with a nondecreasing timestamp. The production reliability patch for B4 is unchanged and unapplied.

## Decisions for this milestone

- **B3** covers final scan outcomes only. Live warnings and countdowns are deferred.
- **B5** accepts the observed directory permissions only. Without a matching baseline for the 279 hashes, data preservation remains unproven.
- **B6** closed on the owner's attestation for the earlier Termux grant. The log does not independently establish who approved it, which screen was used or whether the permission was exercised.

If the local decision history is unreadable, the Manager blocks new decisions
that need to be recorded. It leaves the damaged record in place. A failed
save does not repair the history or establish what happened in an earlier session.
The same rule applies to a truncated, duplicate-id or partially migrated record;
valid pending outcomes survive a backwards clock correction without replay.

Read the [recovery guide](RECOVERY.md) before testing. Report sensitive findings through the [security policy](SECURITY.md).

## Acceptance history

The following records describe the working trees at the time of each test. Earlier results may have been superseded.

<details>
<summary>Show prior decisions, device observations and limitations</summary>

## Pass 49 core functionality parity and final Manager refinement decision

- **Closed alpha: BLOCKED — internal candidate only.** Pass 49 completed the core parity pass and final Manager refinement, and ran fresh host and isolated physical checks. Worktree remains uncommitted on `Release-Candidate` (HEAD `9261009823d5f79ddfe877715ebc650153a78fa3`), production signing and privileged code are unchanged, and publication is not approved. Installed `com.phantomsu.app` build 74 is unchanged (versionCode 74, firstInstallTime 2026-12-19 23:03:41, lastUpdateTime 2026-12-23 21:41:36); isolated `com.phantomsu.acceptance` v76 test pair and temporary files were removed; lock/fingerprint/settings values are unchanged (font_scale restored to 1.3). Evidence: `build/app/reports/pass49-parity/` (`pass49-final-acceptance-summary.json`); matrix in [docs/development/pass39-release-acceptance.md](docs/development/pass39-release-acceptance.md) ([中文](docs/development/pass39-release-acceptance_ZH.md)) and [docs/PARITY_MATRIX.md](docs/PARITY_MATRIX.md).
- **P0 reload wording:** Diagnostics, confirmation dialog, operation label and provider strings now say `Reload module services` / `重新加载模块服务`; help says cleanup hooks, pending removals and module stages run and `Android does not restart`, with no `KernelSU-Next` or soft-restart wording in EN/ZH. Internal `srm soft-reboot`, `ManagerOperation.SoftRestart` and `SoftRestartState` are unchanged. Home userspace-reboot removal and the privileged jailbreak activation mechanism are unchanged. Physical reload wording passed for EN at 1.3 font and ZH at 1.3 and 2.0 font; action remains disabled while the service is unavailable; live reload not rerun.
- **P1 WebUI downloads and history:** Ordinary WebUI downloads accept only synthetic local origin `https://phantomsu.local/` and `application/octet-stream`, use an explicit confirmation dialog and Android `CreateDocument` picker, validate names (non-empty, 1–128 characters, no forbidden/control characters, no `.`/`..`/trailing dot or space), show determinate or indeterminate byte progress, cancel safely and delete partial destination/temp files on cancel/failure, report errors, and never open or execute results. WebUI isolation, bridge, navigation/history, external-link blocking, static/dynamic shortcuts and custom icons/fallback are preserved. Host tests and on-device instrumentation (download dialogs at 2.0 font, history/external links/download policy, static shortcut contract) passed; end-to-end SAF picker/write with a live module WebUI was not exercised.
- **P2 independent Manager gaps:** Inactive/expired Superuser rows now include app label, package icon, package/UID, duration, inactive status and revoke. Module lifecycle filter persists in `module_view/status_filter` with fallback to All states. Repository/update progress and Pass 44 cancellation fix are retained. Backup preview reports excluded incoming authorization/module sections with a visible notice. Diagnostics adds a Feature availability section (before the archive) and archive `[Feature availability]` lines covering supported root grants, module management, reload module services and WebUI downloads, plus unsupported per-app kernel profiles, live SELinux policy editing, kernel feature controls, secondary Android users and removed Android userspace reboot. Kernel profiles stay local-only (no effective-profile enforcement); live SELinux mode control and jailbreak policy activation are unchanged; secondary users are rejected.
- **P3 physical acceptance and unfixed prerequisites:** Isolated `com.phantomsu.acceptance` v76 (debug signer, v2) passed on-device instrumentation **13/13** (including 2.0-font feature availability EN/ZH, backup preview, WebUI download dialogs and filter persistence) and manual checks (EN at 1.3 font; ZH at 1.3 and 2.0 font) on SM-G986U1 (Android 13/API 33, kernel `4.19.113-27095354`): Home has no power/userspace control; Diagnostics reload wording/help; feature availability rows; templates validation/local-only notice; Chinese switch; small-screen scrolling. The isolated Modules page shows unavailable-service guidance while Shizuku/root service is unavailable; persisted filter selection is covered by the on-device instrumented test. Screenshots and UI dumps retained. Device still has `locksettings get-disabled=true` and fingerprint count 0, so authenticated success/cancel/relock flows remain BLOCKED; physical-finger TalkBack and live privileged service/install handoff remain unverified.
- **P4 verification:** Fresh full gate passed (exit 0, BUILD SUCCESSFUL in 11m 21s): **538 tests / 81 suites** (0 failures/errors/skipped), **111 required methods once**, lint **0/70/9** (79 issues), release + androidTest Kotlin compile, current + pass34 report checks PASS; Python 20 + 9 + 5 (WSL) PASS. Focused host 51 tests / 7 suites passed; final androidTest-only package-contract fix compiled (rc 0) and rebuilt test APK (1m 12s); isolation artifact 13/13 passed. Pass 40 patch/fixtures (unapplied, `git apply --check` PASS), privileged production diff (0 lines), incident diff (0 lines), 5,000 ms baseline (`canConfirm=false`), B6 originals and all 13 preserved hashes match Pass 48. B1 BLOCKED, B2 BLOCKED, B3 BLOCKED, B4 BLOCKED, B5 PARTIAL, B6 PARTIAL, B7 PARTIAL, B8 BLOCKED.
- **Exact owner inputs:** B1 production signing material matching installed cert `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae` or approved v3 lineage containing it (private secret path); B2 compatible production-signed APK versionCode >74 and authorization for data-preserving `adb install -r` over build 74 plus fresh-install check; B3 five decisions in `pass37-risk-status-design.md` plus wiring approval or narrowed final-outcome-only scope (keep 5,000 ms baseline, leave 1,000 ms grace out unless approved); B4 approve/reject/adjust four review items and three residual limitations, then authorize patch application, native `srm` rebuild and synthetic-module device check; B5 confirm/accept current 0770/GID 2000 post-state or authorize synthetic-module before/after migration check; B6 independent trusted attribution evidence for 03:14:52Z grant or explicit written residual-risk acceptance preserving originals; B7 configure secure lock and enroll biometrics or authorize temporary test credential, then verify blocked authentication flows, provide manual physical-finger TalkBack observations, and after B1 authorize live privileged service/install handoff and production-artifact observations; B8 after B1–B7 provide/authorize production-signed artifact, final release-tree Gradle gate + report checks, verifier run and separate publication approval.

## Pass 48 core functionality parity decision (superseded by Pass 49; evidence retained)

- **Closed alpha: BLOCKED — internal candidate only.** Pass 48 removed the unsupported Home power-menu/software-reboot UI, fixed remaining independent Manager gaps, and ran fresh host and isolated physical checks. Worktree remains uncommitted, production signing and privileged code are unchanged, and publication is not approved. Installed `com.phantomsu.app` build 74 is unchanged (versionCode 74, firstInstallTime 2026-12-19 23:03:41, lastUpdateTime 2026-12-23 21:41:36); isolated `com.phantomsu.acceptance` v75 and temporary files were removed; lock/fingerprint/settings values are unchanged. Evidence: `build/app/reports/pass48-parity/` (`pass48-final-acceptance-summary.json`); matrix in [docs/development/pass39-release-acceptance.md](docs/development/pass39-release-acceptance.md) ([中文](docs/development/pass39-release-acceptance_ZH.md)).
- **P0 software reboot (removed; unsupported):** AOSP userspace reboot needs `REBOOT` and `init.userspace_reboot.is_supported=1`; the S20+ property is unset, `com.phantomsu.app` is not a system package, requests no `REBOOT`, and `reboot_permission_lines=0`. Removed Home top-bar power button, `SoftReboot` UI and 11 power/reboot strings plus unused cancel string in EN/ZH; deleted `SoftRebootReviewTest` (2 tests). No reboot or privileged workaround. Diagnostics keeps scoped `srm soft-reboot` only; wording excludes Android/zygote/system_server/root session restart. Isolated physical Home/Diagnostics check PASS with screenshots/UI dumps.
- **P1 parity fixes:** template conflict rejects `deny` with any allow mode; backup preview excludes non-restorable authorization/module sections; repository/module downloads show determinate or indeterminate byte progress with cancel/cleanup preserved; module inventory has persisted lifecycle filter chips (All states/Enabled/Disabled/Removal pending) combined with search/sort; WebUI Back steps local history and closes only at root; template preview no longer treats the draft as effective. Kernel-dependent profile enforcement, live SELinux changes, kernel feature controls and secondary users remain unsupported and classified; privileged mechanism unchanged.
- **P2/P3:** Material 3 Expressive/One UI preserved; unsupported Home power control removed. Device prerequisites unchanged (`locksettings get-disabled=true`, fingerprint count 0), so authenticated flows stay BLOCKED; no credential/lock/grant changed. Pass 47 locked-state evidence, 5,000 ms warning baseline (`canConfirm=false`), Pass 40 patch/fixtures (unapplied, `git apply --check` PASS), privileged production diff (0 lines), B6 originals and incident state are preserved. The three residuals remain OPEN.
- **P4 verification:** Fresh full gate passed (exit 0, 11m 26s): 520 tests / 77 suites (0 failures/errors/skipped), 102 required methods once, lint 0/70/9, release + androidTest Kotlin compile, current + pass34 report checks PASS; Python 20 + 9 + 5 (WSL) PASS. Isolated v75 physical checks PASS; cleanup verified. B1 BLOCKED, B2 BLOCKED, B3 BLOCKED, B4 BLOCKED, B5 PARTIAL, B6 PARTIAL, B7 PARTIAL (locked-state and Pass 48 Home/Diagnostics physical checks pass; authenticated flows, physical-finger TalkBack, live privileged handoff and production-artifact observations remain unverified), B8 BLOCKED.
- **Exact owner inputs:** B1 production signing material matching installed cert `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae` or approved v3 lineage containing it; B2 compatible production-signed APK versionCode >74 and authorization for data-preserving `adb install -r` over build 74 plus fresh-install check; B3 five decisions in `pass37-risk-status-design.md` plus wiring approval or narrowed final-outcome-only scope (keep 5,000 ms baseline, leave 1,000 ms grace out unless approved); B4 approve/reject/adjust four review items and three residual limitations, then authorize patch application, native `srm` rebuild and synthetic-module device check; B5 confirm/accept current 0770/GID 2000 post-state or authorize synthetic-module before/after migration check; B6 independent trusted attribution evidence for 03:14:52Z grant or explicit written residual-risk acceptance preserving originals; B7 configure secure lock and enroll biometrics or authorize temporary test credential, then verify blocked authentication flows, provide manual physical-finger TalkBack observations, and after B1 authorize live privileged service/install handoff and production-artifact observations; B8 after B1–B7 provide/authorize production-signed artifact, final release-tree Gradle gate + report checks, verifier run and separate publication approval.

## Pass 47 final authentication and acceptance decision (superseded by Pass 48; evidence retained)

- **Closed alpha: BLOCKED — internal candidate only.** Pass 47 confirmed read-only that the authentication prerequisites are still absent (`locksettings get-disabled=true`, fingerprint count 0; credentials unchanged). The isolated `com.phantomsu.acceptance` v75 app (built from the current tree in a disposable WSL copy; debug cert `c5228023…70b8ae`, SHA-256 `b5c3e3e2…a009`) passed all independently reachable physical locked-state checks. No application, Android test or native source changed; no tests or full host gate were rerun. Installed `com.phantomsu.app` build 74 is unchanged (versionCode 74, firstInstallTime 2026-12-19 23:03:41, lastUpdateTime 2026-12-23 21:41:36); isolated package and temporary files were removed; privileged production diffs are empty; Pass 40 patch/fixtures, 5,000 ms warning baseline, B6 originals and Pass 44 full host gate baseline are preserved. Evidence: `build/app/reports/pass47-auth-acceptance/` (`pass47-final-acceptance-summary.json`); matrix in [docs/development/pass39-release-acceptance.md](docs/development/pass39-release-acceptance.md) ([中文](docs/development/pass39-release-acceptance_ZH.md)).
- **P0 physical locked-state checks (PASS, isolated app):** `MainActivity` with isolated lock preference showed the lock heading, no-credential guidance and Unlock; tapping Unlock showed `Device credential unavailable.` and stayed locked. UI dumps contained no Superuser/Modules/Advanced content; device-side screencap returned rc=1/0 bytes in each locked state (launcher baseline after cleanup rc=0/1,401,159 bytes). Landscape rotation (`rotation=1`) kept the lock screen and blocked screencap; portrait and rotation settings restored. Process recreation via HOME + `am kill` ended PID 17828 and relaunch PID 18105 stayed locked with content hidden. No Manager-only defect found; no regression tests added.
- **P0 genuine blockers (NOT TESTED, credentials unchanged):** successful Android credential authentication, successful biometric authentication, cancelled/failed/interrupted authentication, automatic relocking after backgrounding, and biometric-unavailable behavior after enrollment. Device still has no secure lock or enrolled biometrics; owner must configure them or authorize a temporary test credential.
- **P1 reliability preserved:** B4 patch and six fixtures match Pass 46 SHA-256; patch applies cleanly but remains unapplied/not approved; privileged production diff empty. All three residual limitations remain OPEN and are not accepted: non-atomic `.abort_msg`/`.injecting` marker cleanup; silent successful-activation backup cleanup failure/partial backup; dangling-symlink backup path reporting (`-e` without `-L`). 5,000 ms provisional warning baseline retained (`canConfirm=false`; 1,000 ms grace simulation-only; production UI unwired). B6 original hashes unchanged (`ba101f8a…c90`, `22ea0e29…7cd`; incident diff empty; Pass 45 raw capture `f6cf140e…468d`); 03:14:52Z grant attribution remains unresolved and B6 stays open.
- **P2 final acceptance:** verifier and nine tests unchanged; Pass 42–44 physical evidence preserved; Pass 44 full gate remains current (515 tests / 77 suites, 96 required methods once, lint 0/70/9, release + androidTest compile, report checks). No production artifact, signing change or publication ran. B1 BLOCKED, B2 BLOCKED, B3 BLOCKED, B4 BLOCKED, B5 PARTIAL, B6 PARTIAL, B7 PARTIAL (locked-state physical checks pass; authenticated flows, physical-finger TalkBack, live privileged handoff and production-artifact observations remain unverified), B8 BLOCKED.
- **Exact owner inputs:** B1 production signing material matching installed cert `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae` or approved v3 lineage containing it (private secret path); B2 compatible production-signed APK versionCode >74 and authorization for data-preserving `adb install -r` over build 74 plus fresh-install check; B3 five decisions in `pass37-risk-status-design.md` plus wiring approval or narrowed final-outcome-only scope (keep 5,000 ms baseline, leave 1,000 ms grace out unless approved); B4 approve/reject/adjust four review items and three residual limitations, then authorize patch application, native `srm` rebuild and synthetic-module device check preserving grants/policy; B5 confirm/accept current 0770/GID 2000 post-state or authorize synthetic-module before/after migration check; B6 independent trusted attribution evidence for 03:14:52Z grant or explicit written residual-risk acceptance preserving originals; B7 configure secure lock and enroll biometrics or authorize temporary test credential, then verify blocked authentication flows, provide manual physical-finger TalkBack observations, and after B1 authorize live privileged service/install handoff and production-artifact observations; B8 after B1–B7 provide/authorize production-signed artifact, final release-tree Gradle gate + report checks, verifier run and separate publication approval.

## Pass 46 final security and reliability acceptance decision (superseded by Pass 47; evidence retained)

- **Closed alpha: BLOCKED — internal candidate only.** Pass 46 froze feature work and the release verifier, finished the Pass 40 data-integrity patch review, verified Manager recovery/migration and warning semantics with isolated nonprivileged fixtures, confirmed the device credential prerequisite is still absent, and preserved production state. No application, Android test or native source changed. Installed `com.phantomsu.app` remains build 74 (versionCode 74, firstInstallTime 2026-12-19 23:03:41, lastUpdateTime 2026-12-23 21:41:36); `com.phantomsu.acceptance` absent; `locksettings get-disabled=true`; fingerprint count 0; privileged production diffs empty; Pass 40 patch still applies cleanly and remains unapplied. Evidence: `build/app/reports/pass46-final-acceptance/` (`pass46-final-acceptance-summary.json`); matrix in [docs/development/pass39-release-acceptance.md](docs/development/pass39-release-acceptance.md) ([中文](docs/development/pass39-release-acceptance_ZH.md)).
- **B4 final review (not approved):** patch and six regression fixtures unchanged (SHA-256 recorded); reviewed move-aside/restore, fail-closed collision, copy-temp-rename, marker retention and failure reporting. Residual limitations documented in `pass40-reliability-fix-proposal.md`: marker removal is not atomic across `.abort_msg` and `.injecting`; successful-activation backup cleanup ignores `rm -rf` failure and can leave a partial hidden backup if interrupted; restore branch tests `-e` without `-L` for a dangling-symlink backup. No new data-loss path found in reviewed scenarios; owner approval still required.
- **Manager recovery/migration and warning fixtures:** focused host run **116 tests / 15 suites, 0 failures/errors/skipped** (backup recovery/storage/screens/provider/session, legacy profile migration, lock gate lifecycle, risk warning tracker/Compose/lifecycle). This is fixture verification, not production device data. 5,000 ms warning baseline retained; provisional model has `canConfirm=false` in all states; unavailable, conflicting and expired status cannot approve; production UI remains unwired (B3).
- **B6 incident:** original evidence hashes unchanged (`71-termux-revoke.txt` `ba101f8a…c90`, incident record `22ea0e29…7cd`; incident diff empty); Pass 45 raw audit context retained (`0139046b…fed5`, 11,135 lines); no new trusted attribution evidence; 03:14:52Z grant attribution remains unresolved.
- **P1 physical authentication:** device prerequisites absent (`locksettings get-disabled=true`, fingerprint count 0); credentials unchanged. Real credential/biometric/cancelled authentication and automatic relock not tested. Pass 46 host lock-gate tests (13 + 2 lifecycle) pass; Pass 42–44 physical evidence preserved (rotation, process kill/recreation, FLAG_SECURE, shortcuts, TalkBack keyboard path, download cancellation fix). No reproducible Manager-only defect found. Physical lock-gate backgrounding/auto-relock after unlock, physical-finger TalkBack, live privileged handoff and production artifact remain unverified.
- **P2 release checks:** verifier and 9 unit tests preserved and pass; existing metadata confirms installed build 74 certificate `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae` continuity for debug/local artifacts only; local release74 remains debug-signed v2-only versionCode 74 and is rejected by the verifier. Pass 42 isolated v74→v75 upgrade evidence preserved (fixture only). Focused tests plus Python 9+20+5 pass; full host gate not rerun because no relevant source changed (Pass 44 gate remains current: 515 tests / 77 suites, 96 required methods once, lint 0/70/9, release + androidTest compile, report checks).
- **Exact owner inputs:** B1 production signing material matching installed cert or approved v3 proof-of-rotation lineage containing it (private secret path); B2 compatible production-signed APK versionCode >74 and authorization for data-preserving `adb install -r` over build 74 plus fresh-install check; B3 five decisions in `pass37-risk-status-design.md` plus wiring approval or narrowed final-outcome-only scope (keep 5,000 ms baseline, leave 1,000 ms grace out unless approved); B4 approve/reject/adjust four review items and decide Pass 46 residual limitations, then authorize patch application, native `srm` rebuild and synthetic-module device check preserving grants/policy; B5 confirm/accept current 0770/GID 2000 post-state or authorize synthetic-module before/after migration check; B6 independent trusted attribution evidence for 03:14:52Z grant or explicit written residual-risk acceptance preserving originals; B7 configure secure lock and enroll biometrics or authorize temporary test credential, provide manual physical-finger TalkBack observations, and after B1 authorize live privileged service/install handoff and production-artifact observations; B8 after B1–B7 provide/authorize production-signed artifact, final release-tree Gradle gate + report checks, verifier run and separate publication approval.

## Pass 45 production blocker milestone decision (superseded by Pass 46; evidence retained)

- **Closed alpha: BLOCKED — internal candidate only.** Pass 45 completed only B1–B8 work that needs no owner-held signing key, owner policy decision or credential change. No application, Android test or native source changed; installed `com.phantomsu.app` build 74 preserved (versionCode 74, firstInstallTime 2026-12-19 23:03:41, lastUpdateTime 2026-12-23 21:41:36); `com.phantomsu.acceptance` absent; `locksettings get-disabled` true; privileged production diffs empty; Pass 40 patch still applies cleanly and remains unapplied. Evidence: `build/app/reports/pass45-blocker-milestone/` (`pass45-blocker-summary.json`); matrix in [docs/development/pass39-release-acceptance.md](docs/development/pass39-release-acceptance.md) ([中文](docs/development/pass39-release-acceptance_ZH.md)).
- **B1/B8 tooling completed:** `tools/verify_release_apk.py` + 9 unit tests require v2 on the legacy range and v3 on the current range, one signer, current certificate equal to expected and equal to installed or in a v3/v3.1 proof-of-rotation lineage, package/ABI/SDK identity, not debuggable, versionCode > installed build 74, and 12 packaged `assets/srm` payload hashes against the in-APK manifest and `srm/prebuilt/android/SHA256SUMS`. Wired into production-signed `.github/workflows/build.yml` (installed-cert anchor `c5228023…70b8ae`, override repository variable `INSTALLED_CERT_SHA256`) and unit tests into `manager-checks.yml`. Disposable-key integration passed v2+v3, passed rotated lineage containing installed cert, rejected missing lineage, and rejected debug-signed release74 (versionCode 74, v3 absent). No production key/artifact exists.
- **B5 read-only post-state:** module root, all six module dirs and `module_configs` are `0770` GID `2000`; app uid `10130` denied `modules/zygisksu`, shell uid `2000` allowed; 279 module file SHA-256 captured. No migration/chmod/chown was run in Pass 45; before-hash baseline and owner approval are not recorded, so B5 stays partial.
- **B6 raw capture gap closed; attribution still unresolved:** retained device `audit.log` (`sha256 0139046b…fed5`, 11,135 lines, 1,202,723 bytes) still contains line 8318; lines 8310–8330 and revoke 8348 captured read-only. Adjacent 03:14:52Z diag/mount-probe and 03:14:53–54Z status probes do not identify the actor. Original incident hashes unchanged (`ba101f8a…`, `22ea0e29…`; diff empty).
- **B1–B8 status and exact owner inputs:** B1 **BLOCKED** — production signing material matching installed cert `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae` or approved v3 lineage containing it, delivered through the private secret path; B2 **BLOCKED** — compatible production-signed APK (versionCode >74) and authorization for data-preserving `adb install -r` over build 74 plus fresh-install check; B3 **BLOCKED** — the five decisions in `pass37-risk-status-design.md` plus wiring approval, or narrowed final-outcome-only scope (keep 5,000 ms baseline, leave 1,000 ms grace out unless separately approved); B4 **BLOCKED** — approve/reject/adjust the four review items in `pass40-reliability-fix-proposal.md`, then authorize patch, native rebuild and synthetic-module device check preserving grants/policy; B5 **PARTIAL** — confirm/accept current post-state migration result and authorize the device verification record, or authorize a synthetic-module before/after check; B6 **PARTIAL** — independent trusted attribution evidence for 03:14:52Z or explicit written residual-risk acceptance with originals preserved; B7 **BLOCKED/PARTIAL** — configure secure lock and enroll biometrics or authorize temporary test credential, provide manual physical-finger TalkBack observations, and after B1 authorize live privileged service/install handoff and production-artifact observations; B8 **BLOCKED** — after B1–B7, provide/authorize production-signed artifact, final release-tree Gradle gate + report checks, verifier run and separate publication approval.
- **Checks:** new Python unit tests 9/9 pass; verifier integration expected pass/fail cases pass; workflow YAML parses; `git diff --check` passes. No Gradle host gate rerun (no app/test/native source changed); Pass 44 fresh gate remains current (515 tests / 77 suites, 96 required methods once, lint 0/70/9, release + androidTest compile, report checks, Python 20+5).

## Pass 44 final physical Manager acceptance and release readiness decision (superseded by Pass 45; evidence retained)

- **Closed alpha: BLOCKED — internal candidate only.** Pass 44 finished the independently achievable physical Manager checks on the attached SM-G986U1 (Android 13/API 33, `G986U1UESCHXL1`) with the isolated nonprivileged `com.phantomsu.acceptance` v75 + `com.phantomsu.acceptance.test` pair (pre-fix host APK SHA-256 `f4a6fb73…3734`, fixed host APK SHA-256 `89e06f4de1f4c7a810ca1352baa35a31508f98ad587ae138b6d50add68e28e6c`, test APK `86768b19…8d58`, debug cert `c5228023…70b8ae`). Installed `com.phantomsu.app` build 74 preserved unchanged (versionCode 74, firstInstallTime 2026-12-19 23:03:41, lastUpdateTime 2026-12-23 21:41:36). Both isolated packages removed; TalkBack uninstalled for user 0 and accessibility restored (CircleToSearch only, accessibility off, touch exploration off); no credential, lock setting, privileged file or production data changed. Recovery proposal patch/fixtures preserved unapplied. B6 incident unresolved with original evidence preserved. Matrix updated in [docs/development/pass39-release-acceptance.md](docs/development/pass39-release-acceptance.md) ([中文](docs/development/pass39-release-acceptance_ZH.md)); evidence in `build/app/reports/pass44-device-acceptance/` (`pass44-device-evidence.json`) and `build/app/reports/pass44-final-acceptance-summary.json`.
- **One UI Home pinned shortcuts and custom icons: PASS with limits.** Production `refreshDynamicShortcuts` published alpha (red custom PNG), beta (blue custom), gamma (green custom), delta (fallback); `maxShortcutCountPerActivity=15`. One UI Home long-press popup showed static Superuser/Modules (fallback ghost icon) plus dynamic alpha red and beta blue. Pinned alpha and beta to the home screen; pixel counts confirmed 19,259 red pixels (#ff0000 19,167) on alpha and 19,259 blue pixels (#0000ff 19,167) on beta. Pinned alpha launched MainActivity shortcut review for Module alpha with no privileged action. Limit: popup showed 4 rows only; gamma/delta launcher rendering not observed.
- **Real TalkBack (Samsung built-in 13.5.02.8): PASS with limits.** Installed for user 0 via `cmd package install-existing`, enabled alongside CircleToSearch, confirmed bound default TalkBack; temporary `READ_PHONE_STATE` grant needed to exit first-run training, revoked at cleanup. Keyboard navigation moved accessibility focus with visible highlight and SamsungTTS announcements (Settings title → Use wallpaper colors → Black background in dark mode → Show service status banners → English); ENTER toggled the focused switch and restored it; labels/states exposed. Limit: ADB-injected taps/swipes bypassed TalkBack touch exploration; physical finger gestures not verified. TalkBack restored to `installed=false`; accessibility settings restored.
- **Credential/biometric authentication: NOT TESTED (prerequisite absent).** `locksettings get-disabled=true`, `CredentialType None`, fingerprint count 0; device credentials not changed. `lockGateSecureWindowSetsFlagAndHidesProtectedContent` passed (FLAG_SECURE, protected content hidden, host screencap returned 0-byte file rc 0, shell screencap failed rc 1). Owner must configure a secure lock and enroll biometrics or authorize a temporary credential for real auth checks.
- **Network downloads and cancellation defect: FIXED and verified.** Module failure/retry passed; self-update loopback progress/failure/cleanup passed. Reproducible Manager defect: pre-fix stalled cancel waited for read timeout (module 3044 ms with zips=1 and dialog open; self-update 1504 ms with filesLeft=1). Fixed `PublicHttp.withCancellableResponse` plus `DownloadResponse.close()` body close in `PublicHttp.kt`, `RepositoryInstall.kt`, `ManagerUpdate.kt` and `UpdateChecker.kt`; host regression tests added in `ModuleUpdateTest.kt` and `ManagerUpdateTest.kt`. Post-fix device: module stalled cancel 112 ms with zips=0; self-update cancel 2 ms with filesLeft=0; failure/retry and progress regressions re-passed.
- **Host gate and cleanup:** Fresh Pass 44 gate on a clean unpatched tree passed (exit 0, 6m59s): 515 tests / 77 suites (0 failures/errors/skipped), 96 required methods once, lint 0/70/9 (79 issues), release + androidTest Kotlin compile, current and pass34 report checks PASS, Python 20 + 5 (WSL) PASS. Evidence: `host-gate-pass44.log`, `host-gate-pass44.rc`, `pass44-host-summary.json`, `pass44-host-archive-summary.json`; failed attempts retained as `host-gate-pass44-acceptance-copy-failed.log` and `host-gate-pass44-config-cache-failed.log`.. Cleanup verified: only `com.phantomsu.app` remains with versionCode 74 and install times unchanged; launcher has no acceptance shortcut/app; `/sdcard/Android/data/com.phantomsu.acceptance` absent; Windows and WSL temp copies removed; Pass 42–43 evidence preserved.
- **B1–B8 current status:** B1 **PARTIALLY RESOLVED**; B2 **PARTIALLY RESOLVED**; B3 **PARTIALLY RESOLVED**; B4 **PARTIALLY RESOLVED** (patch/fixtures preserved unapplied); B5 **PARTIALLY RESOLVED**; B6 **OUTSTANDING** (attribution unresolved, originals preserved); B7 **PARTIALLY RESOLVED** (Pass 44 added One UI Home pin/custom icons, real TalkBack keyboard path, FLAG_SECURE and fixed download cancellation; remaining real credential/biometric auth, physical finger TalkBack gestures, live privileged service/install handoff, privileged provider/migration and production artifact); B8 **PARTIALLY RESOLVED** (Pass 44 host gate current; production release artifact, signing and final gate absent). Closed alpha remains BLOCKED.

## Pass 43 remaining physical Manager acceptance decision (superseded by Pass 44; evidence retained)

- **Closed alpha: BLOCKED — internal candidate only.** Pass 43 completed the remaining independent Manager physical checks on the attached SM-G986U1 (Android 13/API 33, `G986U1UESCHXL1`) with the isolated nonprivileged `com.phantomsu.acceptance` v75 + `com.phantomsu.acceptance.test` pair (host SHA-256 `fe03c6fb…38fc4`, test `37f42a1f…2c3b`, debug cert `c5228023…70b8ae`). The installed `com.phantomsu.app` build 74 was preserved unchanged (versionCode 74, firstInstallTime 2026-12-19 23:03:41, lastUpdateTime 2026-12-23 21:41:36). Both isolated packages, device external files, Windows/WSL temp copies and scan helpers were removed; device settings unchanged (font_scale 1.3, auto-rotate 1, rotation 0, CircleToSearch accessibility service with accessibility disabled, `locksettings get-disabled true`); no credential, privileged file or production data changed. Matrix updated in [docs/development/pass39-release-acceptance.md](docs/development/pass39-release-acceptance.md) ([中文](docs/development/pass39-release-acceptance_ZH.md)); evidence in `build/app/reports/pass43-device-acceptance/` (`pass43-device-evidence.json`) and `build/app/reports/pass43-final-acceptance-summary.json`.
- **Dynamic launcher shortcuts (synthetic inventory): PASS with limits.** Production `refreshDynamicShortcuts` passed: `maxShortcutCountPerActivity=15`, capacity 12; exactly 4 eligible entries (`alpha/beta/gamma/delta`) published from 7 modules, disabled/pending-removal/no-webui excluded and stale entry retired; labels and launch intent extras verified; custom PNG input and fallback accepted; unavailable inventory no-op; overflow capped at 12. `dumpsys shortcut` showed 4 dynamic + 3 static (7 total) while published, 3 static after the update tests. Launcher-side icon rendering and One UI Home pinning NOT observed.
- **Update download/cancel/conflict/cleanup: PASS with limits.** 6/6 synthetic methods passed with fake gateway/downloader and harmless in-memory ZIPs (no network/Shizuku/root): review+cancel never handed off and removed the archive; confirm double-tap handed off once and removed the archive; cancel during gated download removed the partial archive; versionCode conflict at font_scale 2.0 blocked with heading/error semantics and disabled Install, Cancel removed the archive; module-id conflict blocked and cleaned; stale selection at Confirm discarded the archive with zero handoffs. Screenshots 1080x2400 captured.
- **Accessibility/authentication:** 2.0 font blocked review heading/error semantics passed on device. TalkBack NOT tested (`com.samsung.android.accessibility.talkback` not listed for user 0, `accessibility_enabled=0`). Real credential/biometric cancellation NOT tested (`locksettings get-disabled=true`; credentials not changed).
- **Defects and host gate:** no Manager production defect found; no production or repository test code changed in Pass 43 (harness only under `build/app/reports/pass43-device-acceptance/`). Pass 42 fresh host gate remains current (512 tests/77 suites, 96 required methods once, lint 0/70/9, report checks, Python 20+5).
- **B1–B8 current status:** B1 **PARTIALLY RESOLVED**; B2 **PARTIALLY RESOLVED**; B3 **PARTIALLY RESOLVED**; B4 **PARTIALLY RESOLVED**; B5 **PARTIALLY RESOLVED**; B6 **OUTSTANDING** (attribution unresolved, originals preserved); B7 **PARTIALLY RESOLVED** (Pass 43 added synthetic dynamic shortcuts and update download/cancel/conflict/cleanup; remaining real credential/biometric cancel, physical TalkBack, One UI Home pin/icon rendering, privileged provider/migration and production artifact); B8 **PARTIALLY RESOLVED** (Pass 42 host gate current; production release artifact and final gate absent). Closed alpha remains BLOCKED.

## Pass 42 final on-device acceptance decision (superseded by Pass 43; evidence retained)

- **Closed alpha: BLOCKED — internal candidate only.** Pass 42 completed the authorized on-device checks on the attached SM-G986U1 (Android 13/API 33, build `G986U1UESCHXL1`) using an isolated nonprivileged `com.phantomsu.acceptance` v75 + `com.phantomsu.acceptance.test` pair built from a disposable copy. The installed `com.phantomsu.app` build 74 (base SHA-256 `cb8d5023…93bd`, versionCode 74, firstInstallTime 2026-12-19 23:03:41, lastUpdateTime 2026-12-23 21:41:36) was preserved unchanged. All isolated packages, device temp files, test backups and injected journals were removed; device settings were restored exactly; no credential, privileged production file or production data changed. Matrix updated in [docs/development/pass39-release-acceptance.md](docs/development/pass39-release-acceptance.md) ([中文](docs/development/pass39-release-acceptance_ZH.md)); evidence in `build/app/reports/pass42-device-acceptance/` (`pass42-device-evidence.json`, `pass42-certificate-facts.json`) and `build/app/reports/pass42-final-acceptance-summary.json`.
- **Signing facts corrected (read-only).** The installed base APK was pulled read-only: certificate SHA-256 `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae`, CN=Android Debug, RSA 2048, v2 true / v1 and v3 false; it is byte-identical to local debug74 and matches release74 (debug-signed), androidTest75 and isolated APKs. Pass 41's `77de8d0`/`63a805c9` values were dumpsys strings, not certificate prefixes. Continuity is established for the installed debug build and local debug/test artifacts; production release signing credentials/keystore remain absent and local release artifacts remain debug-signed v2-only.
- **Host gate (fresh Pass 42): PASS after an infrastructure retry.** Attempt 1 failed with `Gradle build daemon disappeared unexpectedly` during `:app:testDebugUnitTest` (likely memory pressure in 8 GB WSL; orphan worker killed; log `host-gate-attempt1-daemon-crash.log`). Attempt 2 used `--rerun-tasks --console=plain --no-daemon --max-workers=1` and exited 0 with BUILD SUCCESSFUL in 19m41s: 512 JVM/Robolectric tests in 77 suites (0 failures/errors/skipped), 96 required methods once, lint 0 errors / 70 warnings / 9 hints (79 issues), current and `--profile pass34` report checks PASS, `tools/test_report_check.py` 20 PASS, `tools/test_physical_ui_tests.py` 5 PASS in WSL (Windows Python run failed only because the fake `adb` shim lacks POSIX exec bits). Evidence: `pass42-host-summary.json`, `pass42-host-archive-summary.json`, `host-gate.log`.
- **Physical fixture results (isolated app on device): PASS with listed limits.** Prepared instrumentation: initial 6/7; one test-only selector defect fixed (`blockedUpdateReviewCannotConfirmAndAnnouncesError` now selects the node with `SemanticsProperties.Error`, because two nodes contain `Installation blocked`); final 7/7 pass. No Manager production defect found; no Manager production code changed. Manual checks passed: cold launch 1206 ms, warm/HOT launch 58 ms, tabs/Back/rotation, process kill/recreation (Settings page restored), 3 static shortcuts registered and launched to exact pages, 2.0 font and EN/ZH rendering, DocumentsUI export/import (selective appearance-only and manager-only restore verified by preferences), injected interrupted-journal recovery notice and cleanup. Physical timed-warning harness (inert fake clock/events, not production wiring): 3/3 methods pass after harness-only rotation fixes — 0:05→0:03, expiry, no confirmation control, conflicting deadline late confirmation closed, delayed final result, background/rotation, unavailable status. Isolated synthetic upgrade v74→v75 on `com.phantomsu.acceptance` passed: firstInstallTime preserved, lastUpdateTime updated, synthetic file/prefs snapshots identical, onboarding not replayed. Device evidence: `pass42-device-acceptance/` instrumentation, physical-risk-prompt, screens, prefs, upgrade logs.
- **Recovery/security fixtures fresh.** Current tree: module reliability 33/19 fail, interruption 54/33 fail, metadata 39/17 fail, interruption C 26/13 fail; existing module_install 15 cases and soft_reboot 70 checks pass. Disposable patched copy only: 33/0, 57/0, 39/0, 26/0 (155 checks) plus existing 15 cases/70 checks pass. Privileged production files unchanged (`git diff` empty); patch still applies cleanly and is NOT applied. Audit evidence hashes unchanged; attribution unresolved; originals preserved.
- **Physical limits explicitly not passed:** real biometric/credential unlock and cancelled authentication (device has no secure lock; `locksettings get-disabled true`; changing credentials forbidden); physical TalkBack (Samsung TalkBack installed=false for user 0, secure-setting attempt reverted, accessibility settings restored); live update download/cancel/stale/conflict/duplicate/temp cleanup on device (inert review dialogs physically pass; stale/duplicate/temp cleanup covered by host tests); dynamic shortcuts with synthetic module inventory and One UI Home pin/custom icon/capacity; privileged provider rollback and directory migration device checks. No production artifact upgrade of `com.phantomsu.app` was run.
- **B1–B8 current status:** B1 **PARTIALLY RESOLVED** (debug continuity established; production v2/v3 signing material absent); B2 **PARTIALLY RESOLVED** (isolated synthetic upgrade passed; production release upgrade outstanding); B3 **PARTIALLY RESOLVED** (provisional timed warning physically verified; owner decisions/production wiring outstanding); B4 **PARTIALLY RESOLVED** (patch unapplied; disposable fixtures pass); B5 **PARTIALLY RESOLVED** (fixture only; device GID/migration outstanding); B6 **OUTSTANDING** (attribution unresolved, originals preserved); B7 **PARTIALLY RESOLVED** (7 methods + manual/physical checks + isolated upgrade passed; real credential/TalkBack/live update/dynamic launcher/privileged checks/production artifact remain); B8 **PARTIALLY RESOLVED** (fresh host gate/report passed; production release artifact and final gate absent). Closed alpha remains BLOCKED.

## Pass 41 historical acceptance decision (pre-device; superseded by Pass 42 — `77de8d0`/`63a805c9` were dumpsys strings, not certificate prefixes)

- **Closed alpha: BLOCKED — internal candidate only.** The definitive matrix is updated in [docs/development/pass39-release-acceptance.md](docs/development/pass39-release-acceptance.md) ([中文](docs/development/pass39-release-acceptance_ZH.md)); fresh evidence is in `build/app/reports/pass41-final-acceptance-summary.json`, `pass41-host-summary.json` and `pass41-host-archive-summary.json`. The worktree stays uncommitted on `Release-Candidate`, HEAD `9261009823d5f79ddfe877715ebc650153a78fa3`, with all prior local changes preserved. No commit, push, publication, install, device command, credential/signing change or data clear occurred.
- **Fresh host gate: PASS.** `:app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin :app:compileDebugAndroidTestKotlin` passed in 8m35s: 512 JVM/Robolectric tests in 77 suites (0 failures/errors/skipped; Pass 39 recorded 506, then 3 Pass 40 recovery tests and 3 Pass 41 Manager tests were added), 96 required methods once, lint 0 errors / 70 warnings / 9 hints (79 issues; prior 62/9; +8 `GradleDependency` advisories on unchanged dependencies, no new source warnings), current and pass-34 report checks PASS, `tools/test_report_check.py` 20 tests PASS, `tools/test_physical_ui_tests.py` 5 tests PASS (WSL). Prior results remain historical and separate.
- **P0 interruption recovery (fixtures + proposal only).** Added `srm/tests/interruption_recovery_test.sh` (57 checks: SIGKILL after move-aside, after activation and during rollback, repeated failed retries, two conflicting recovery dirs, hashes/trees/staging) and `srm/tests/test_soft_reboot_interruption.c` (26 checks: PATH-wrapper SIGKILL during metadata restore, repeated termination, conflicting stale temp, retries/hashes). Retained 33-check module and 39-check metadata fixtures are unchanged. On the current tree, retained fixtures fail 33/19 and 39/17, new interruption fixtures fail 54/33 and 26/13, while existing `module_install_test.sh` (15 cases) and `test_soft_reboot` (70 checks) pass. In a disposable `/tmp` patched copy only: retained 33/0, 39/0, interruption 57/0, 26/0, existing 15 cases and 70 checks pass. `docs/development/pass40-reliability-fix-proposal.md` is finalized for review; `.patch` still applies cleanly and is **NOT applied**. `git diff -- srm/tools/module_install.sh srm/src/soft_reboot.c` is empty; privileged changes await separate approval, native rebuild and device checks.
- **P1 Manager-only reliability fixes applied and verified.** `RiskStatusPrompt.kt` now requires a confirmation before the merged earliest deadline so conflicting waiting deadlines keep late confirmation closed/unconfirmed; `ModuleUpdate.kt` deletes a downloaded archive when cancellation crosses dispatcher/boundary as well as on failure; `ManagerApp.kt` requires fresh enabled/not-removing detail with matching ID, version and `versionCode` before review and before the single confirm handoff, discarding archives on stale/cancel/fail/existing review and transferring only at handoff. Added 3 tests (`RiskPromptTrackerTest` 12, `ModuleUpdateReviewTest` 11, `ModuleUpdateTest` 8 all pass). The 5,000 ms warning baseline remains; unavailable/expired/conflicting states stay conservative; the prepared instrumentation suite is unchanged and compile-checked (seven methods, not run on device). Navigation (9), shortcuts (9), authentication lock gate (13), accessibility/large-text cases, update review (11+8), backup/settings recovery (7+21+2+12+4) and timed-warning model (12+12+2) all pass fresh host tests with isolated fake/sandbox dependencies.
- **P2 fresh read-only facts.** Signing env vars are unset, no `*.jks`/`*.keystore`/`*.p12` exists in the repo, and `local.properties` has only SDK/NDK paths. Local release/debug/androidTest APKs all use debug certificate `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae` (RSA 2048, v2 only); production signing config enables v2/v3; Pass 41 wrongly treated dumpsys strings `77de8d0…`/`63a805c9…` as certificate prefixes; Pass 42 corrected this: installed build 74 is byte-identical to local debug74 and its certificate is `c5228023…70b8ae`, matching local debug/test artifacts. Incident evidence is unchanged: `71-termux-revoke.txt` SHA-256 `ba101f8a7fad44b815c007e2ce3db0053dec0b05940a5528dfbfc3cc6bd46c90`, incident record `22ea0e2923781f0c6d5e11852fd44e5a6c18e762b75e0d69ac1b9c3fee9bf7cd`, `git diff -- rootmgr/evidence` empty.
- **B1–B8 classification (none fully resolved):** B1 signing continuity/production signing — **OUTSTANDING**; B2 data-preserving upgrade — **OUTSTANDING**; B3 timed-warning decision/scope — **OUTSTANDING**; B4 provider metadata recovery/rollback — **PARTIALLY RESOLVED** (isolated fixtures + finalized unapplied patch; needs approval, native rebuild, device proof); B5 directory permission migration — **PARTIALLY RESOLVED** (boot-hook `prepare` 0737→0770 isolated case 14 passes preserving content/nested mode; GID/device migration unverified); B6 historical audit attribution — **OUTSTANDING** (evidence preserved; actor unknown); B7 physical acceptance — **OUTSTANDING** (seven prepared methods compile-checked only; no device run); B8 final release build/gate — **PARTIALLY RESOLVED** (fresh worktree host gate/report pass; release-signed build and post-B1–B7 final gate remain).
- **Owner decisions still needed:** B1 existing signing material/certificate continuity or v3 lineage (no credential replacement); B2/B7 approved compatible artifact and device/clone for `adb install -r` + physical checks with no data clear; B3 five timed-warning decisions or narrowed final-outcome-only claim; B4 approval/rejection of privileged reliability patch, metadata fail-closed/collision semantics, native rebuild and synthetic-module device check; B5 approved device migration; B6 independent attribution evidence or explicit residual-risk acceptance; B8 final release build/signature/payload verification authorization.

## Pass 39 release acceptance decision

- **Closed alpha: BLOCKED — internal candidate only.** The definitive matrix, requirements and minimum remaining work are in [docs/development/pass39-release-acceptance.md](docs/development/pass39-release-acceptance.md) ([中文](docs/development/pass39-release-acceptance_ZH.md)). The Pass 38 working tree on `9261009` is preserved. Pass 39 adds release-acceptance documentation and review artifacts only: no application, test or native change; no commit, push, publication, installation, device change, credential replacement or data clear.
- **Host evidence:** 506 JVM/Robolectric tests in 77 suites (0 failures/errors/skipped), 96 required methods once and `:app:compileReleaseKotlin` were re-run in Pass 39 and passed; current and pass-34 report checks pass on the refreshed report and `tools/test_report_check.py` passes 20 tests. A fresh `:app:lintDebug` rerun on the unchanged application tree passed in 6m29s (exit 0) with 0 errors / 62 warnings / 9 hints (71 issues), resolving the Pass 39 lint timeout. Host checks are necessary but not sufficient for a closed alpha; the final release-tree gate and lint rerun stay required after B1–B7 changes (B8).
- **Genuine closed-alpha blockers (B1–B8):** B1 signing continuity and production signing; B2 data-preserving upgrade; B3 timed-warning owner decision and scope (keep the 5,000 ms baseline; the 1,000 ms grace model stays provisional and separate; production behavior unchanged; no approval recorded); B4 provider metadata recovery/rollback; B5 directory permission migration (`0770`/GID 2000 source vs `0737` phone directories); B6 historical `03:14:52Z` audit attribution (investigation complete; attribution unresolved; original evidence preserved); B7 physical acceptance on an approved device; B8 final release-candidate build, signature/payload verification and final host gate re-run.
- **Optional KernelSU-Next parity enhancements (not closed-alpha blockers):** dedicated MetaModule and Customization screens, separate Install/Flash routes, per-app AppProfile/Template/Custom assignment, kernel-backed `ksud profile` enforcement, live `ksud sepolicy`, `ksud feature`, Android users 1+ / work profiles, and the optional 1,000 ms render grace. Explicitly unsupported kernel-backed items stay unsupported.
- **Signing and upgrade facts:** at HEAD the versionCode is 75 (`git rev-list --count HEAD`); the phone runs build 74 with signer prefix `77de8d0…`; CI build 75 has debug signer `63a805c9…`. Read-only `apksigner` metadata for the last local build 74 APK (`PhantomSU-v0.1(74)-arm64-v8a-release.apk`, 4,484,140 bytes, SHA-256 `d463e0e5…e5ea557`): one signer `CN=Android Debug` (RSA 2048), certificate SHA-256 `c5228023…70b8ae`, v1 false / v2 true / v3 false; it verifies, but it is debug-signed with versionCode 74 and cannot update the phone build 74. Production release signing config enables v2 and v3. No signing values exist in the inspected `local.properties` or environment; release packaging fails closed in `validateReleaseSigning`. The complete installed certificate SHA-256 must come from owner-controlled evidence. Full local metadata and continuity gaps are in `build/app/reports/pass39-certificate-metadata.json`; requirements R1–R8 and the upgrade steps are in the Pass 39 document. No credential was replaced and no user data was cleared.
- **Pass 40 acceptance fixture update (production code unchanged):** Isolated host fixtures now pass for boot-hook directory repair (`0737`→`0770` mode plus content/nested-mode preservation; GID 2000 unverified nonprivileged), failed provider update before activation (old files/backup/disable flag preserved), the real soft-reboot Zygisk Next abort-cleanup command on the normal path, and all-section/selective settings recovery with unrelated data preserved. Two B4 defects remain open and were not fixed under the freeze: `module_install.sh` deletes the installed module before the final `mv`, so an activation failure loses the module and its data; `soft_reboot.c` removes the abort marker before copying `module.prop.orig` and ignores a failed copy, so cleanup reports success without restoring the prop. Seven inert physical instrumentation methods are prepared and compile-checked (not run on device).
- **Pass 40 reliability regression and review package (production code unchanged):** New test-only fixtures `srm/tests/module_install_reliability_test.sh` (33 checks; 19 fail on the current tree because a failed replacement removes the installed module and data and leaves no recovery copy/report, an existing recovery path is not guarded, and a failed move-aside is not reported or handled) and `srm/tests/test_soft_reboot_recovery.c` (39 checks; 17 fail on the current tree because failed metadata copy reports success, deletes markers and leaves exit text, missing backup silently clears, and interrupted restore states are not verified). `BackupRecoveryTest` adds SHA-256 repeated interrupted-recovery coverage; targeted `BackupRecoveryTest` (12 tests) and `BackupStorageTest` (4 tests) pass. Proposed production patch `docs/development/pass40-reliability-fix-proposal.patch` (review: `docs/development/pass40-reliability-fix-proposal.md`) is NOT applied; in a disposable patched copy only, regressions pass 33/0 and 39/0 (including both guard branches and interrupted restore states), existing installer 15 cases pass and `test_soft_reboot` 70 checks pass. B4 remains open and closed alpha stays BLOCKED. Manager instrumentation is unchanged and compile-checked (`:app:compileDebugAndroidTestKotlin`; runner tests 5/5; seven methods, not run on device). Authorization incident B6 remains open; evidence hashes unchanged.
- **Audit attribution investigation:** read-only review (`build/app/reports/pass39-audit-attribution.json`) confirms line 8318's uid-2000 pid=18265 is a kernel `SO_PEERCRED` client PID on the then-current Unix socket, not srmd. The Manager grant path also runs through the uid-2000 shell gateway and logs the same `via=root-delegation` line without `via=manager-ui`. The local raw capture `71-termux-revoke.txt` lacks line 8318 (it exists only in secondary quotations), and original evidence is unmodified (`71-termux-revoke.txt` SHA-256 `ba101f8a…`, incident record `22ea0e29…`). Path and human actor remain unknown; B6 needs independent retained evidence or explicit owner acceptance of the residual risk.
- **Isolated fixture verification:** Manager functionality and recovery pass on API 33 Robolectric with isolated, nonprivileged fixtures (no root, network or device commands): navigation/launcher 9 tests, shortcuts 9, accessibility/large text 53 (including 10 large-font cases), update review 26, settings recovery 43 (journal/rollback/recreation) and timed-warning prototype 25. Fixtures use fake lock/launcher services, fake downloader and local ZIP bytes, sandbox journal/fake snapshots, host semantics and 2.0 font configuration. No real launcher, document provider, TalkBack, credentials, process loss or device installation is proven. Review package: `build/app/reports/pass39-review/`; new evidence records: `pass39-certificate-metadata.json`, `pass39-audit-attribution.json`; redacted verification: `build/app/reports/pass38-summary.json`, `pass38-archive-summary.json` and `pass39-release-acceptance-summary.json`.
- **Timed warning evidence rows remain separate:** simulated UI timing (host-tested), live delivery (unwired/unverified), CLI timing (unchanged, not rerun) and physical confirmation (not done). Concurrent live reads remain unverified unless measured independently. See [the pending design](docs/development/pass37-risk-status-design.md); its five decisions are complete (quotes, alternatives, recommendation, consequence, exact approval) and no approval is recorded.

## Pass 38 release decision

- **Internal working tree only.** Pass 38 is on uncommitted `Release-Candidate` base `9261009823d5f79ddfe877715ebc650153a78fa3`; no reset, commit, push, publication, APK install or phone change was made. Pass-37 work is preserved. No design approval is granted or recorded.
- **Host evidence (final):** 506 JVM/Robolectric tests in 77 suites (0 failures/errors/skipped), lint 0 errors / 70 warnings / 9 hints, `:app:compileReleaseKotlin` passes, current report checker passes with 506/77 and 96 required methods once, `--profile pass34` passes the current report as a subset, the historical 403/62/56 fixture passes `--profile pass34` and is rejected by the current profile, and `tools/test_report_check.py` passes 20 tests. Before additions, the 453/69 baseline and 68 required methods were reported locally with 19 Python tests; that concurrent baseline run had one transient `LocalizationTest` failure while English strings were written before the Chinese companion, so it is not used as PASS evidence. CI historical lint remains 0/71/9 separately and was not rerun locally. Native code was unchanged, so pass-36 C results remain the latest.
- **Timed warning remains open:** the Manager-only fake-clock `RiskPromptTracker`, localized `RiskStatusPromptDialog` and Compose/lifecycle tests are host-tested but **not wired** to production repository/controller/screens. The baseline keeps the 5,000 ms park-start deadline: a first frame at 1,200 ms leaves 3,800 ms, shown as `0:03`, and records 1,200 ms lost; no frame closes the window at 5,000 ms. The separately simulated 1,000 ms render grace caps total wait at 6,000 ms and gives no grace without a frame. A closed response window keeps the outcome unknown until a valid result; an on-time confirmation at 4,999 ms is distinct from 5,000/5,001 ms, and completion is shown only when a final result establishes it. Render acknowledgement is never consent or proof that a person saw the warning. Simulated rendering, live delivery (unwired), CLI timing (unchanged/not rerun) and physical confirmation (not done) stay four distinct evidence rows; concurrent live reads remain unverified unless measured independently. The production status contract, privileged execution, access policy, kernel and injection are unchanged. Design approval is still required per [docs/development/pass37-risk-status-design.md](docs/development/pass37-risk-status-design.md); no approval is recorded.
- **Independent Manager fixes/tests:** `ModuleUpdateReviewTest` drives fake downloads through the shared dialog (origin, unknown vs numeric versions, ID/code mismatch, equal/older, retry, cancellation, recreation, stale selection, double taps) and verifies review/handoff/temp-file counts, zero handoffs after cancel/conflict, at most one on confirm and archive cleanup on disposal/recreation. `MainActivityLauncherTest` verifies merged manifest and three static destinations via cold launch/`onNewIntent` with lock, cancelled unlock, rotation, Back and duplicates. `DynamicShortcutServiceTest` covers capacity below/at/above three slots, stale icons, unavailable service, managed retirement and user pins; `SoftRebootReviewTest` covers power-menu review only. `ManagerRecoveryProviderUiTest` covers one recovery with retained settings, corrupt-journal text EN/ZH at 2.0 font, no automatic retry, disconnected/stale provider data and long diagnostics text. Dialog semantics added for headings/errors; prompt has no confirmation control.
- **Upstream evidence correction:** `SuperUser.kt` 177–184 navigates an app row to `AppProfileScreenDestination(app)`; `AppProfile.kt` 199–235 is general Manager UI with the app root switch and embedded Default/Template/Custom choices. Effective profile enforcement is recorded separately and remains unsupported. Consolidated screens are compared by tasks/outcomes before counting as gaps; local has template storage but not per-app profile assignment.
- **Explicitly unsupported on this target:** profile enforcement, per-app AppProfile/Template assignment, live policy changes, kernel feature queries and Android users 1+ / work profiles. Templates/permission storage is not profile enforcement.
- **Open gates preserved:** signing continuity, provider rollback, directory migration (`0770`/GID 2000 source vs `0737` phone directories), historical `03:14:52Z` audit attribution, production signing, data-preserving upgrade (build 74 signer begins `77de8d0`; CI build 75 debug signer begins `63a805c9`), and current-build physical acceptance. No uninstall or data clear was performed or authorized.

## Historical pass 37 release decision

- **Internal working tree only.** Pass 37 starts from `9261009`; no commit, push, publication, APK install or phone change was made. Current candidate remains uncommitted on `Release-Candidate`.
- **Host evidence:** 453 JVM/Robolectric tests in 69 suites (0 failures/errors/skipped), lint 0 errors / 70 warnings / 9 hints, `:app:compileReleaseKotlin` passes, current report checker passes with 453 tests / 69 suites / 68 required methods once, archive `--profile pass34` remains 403 / 62 / 56, and `tools/test_report_check.py` passes 19 tests. Native code was unchanged, so pass-36 C results remain the latest.
- **Risk warnings (P0):** Manager now reads the actual scanner switch and shows enabled/disabled/unknown in Settings and all review paths; final results distinguish blocked, expired, failed, complete and confirmed complete without turning expiry or exit 0 into approval. **The timed live prompt remains open**: `srmd` has no streaming status or authoritative deadline handoff, so scan-in-progress, waiting-for-confirmation, remaining time and prompt-visible-before-expiry are not shown. Design approval is required for the cross-layer contract in [docs/development/pass37-risk-status-design.md](docs/development/pass37-risk-status-design.md); design is pending and not implemented. Physical Volume Down and CLI timing remain unverified.
- **Downloaded updates (P0):** remote provenance label and source host; installed/advertised/archive code comparison with missing codes unknown; module-ID mismatch and advertised/archive conflict block; equal/older archives are never upgrades; update-check outcomes distinguish up to date/metadata unavailable/malformed/transport; recoverable failures retry; downloads cancel and clean temp files; stale checks discard downloads; one review and at most one confirmed handoff. Host-tested; physical update and interruption remain unverified.
- **Launcher/navigation (P1):** static Superuser/Modules/Settings shortcuts route after `ManagerLockGate`; cold/warm/rotation/Back/cancelled unlock/duplicate intents use page-only navigation; pinned Action/WebUI shortcuts are preserved; dynamic WebUI shortcuts reserve three static slots, retire stale managed entries, leave user pins intact and gate stale icon callbacks; Home power-menu links to Diagnostics soft-restart review with availability; Android userspace reboot stays separate and kernel installation is unchanged. Host-tested; One UI Home, TalkBack, real credentials, process loss and custom icon/launcher limits remain unverified.
- **Report gate and docs (P2):** old 403/62 profile retained; current minimum raised to verified 453 tests in 69 suites plus 68 named methods; missing/duplicated/skipped/failed required tests fail even with passing totals; report Python tests pass 19. Parity matrix, device checklist, known issues and changelog updated; host proof separated from device proof, unsupported features and unverified behavior.
- **Explicitly unsupported on this target:** profile enforcement, live policy changes, kernel feature queries and Android users 1+ / work profiles. Templates/permission storage is not profile enforcement.
- **Scanner limits preserved:** ASCII-only matching; bundled catalog `2606fd6d…` with 6 rules and 11 patterns; ZIP64, encrypted archives, unsupported compression, >4096 entries, >8 MiB per file or >256 MiB total fail closed; directories are unscanned; the 5 s Volume Down gate runs inside `srmd`.
- **Other open gates preserved:** provider recovery and rollback, directory migration (`0770`/GID 2000 source vs existing `0737` phone directories), historical `03:14:52Z` audit attribution, production signing, data-preserving upgrade (installed build 74 signer begins `77de8d0`; CI build 75 debug signer begins `63a805c9`), and current-build physical acceptance. No uninstall or data clear was performed or authorized.

## Historical pass 36 release decision

**Internal test build only; no public release.** [Parity matrix](docs/PARITY_MATRIX.md) · [Device checklist](docs/DEVICE_VALIDATION_CHECKLIST.md)

- **Parity-gap assessment.** Only two of the six remaining gaps can close in userspace: the `ksud module risk` rule engine and Manager screen shortcuts (static Superuser/Modules/Settings shortcuts and dynamic module WebUI shortcuts). `ksud profile` enforcement, `ksud sepolicy` live patching and `ksud feature` kernel feature queries need kernel UAPI or exec hooks; only their storage/check parts are userspace. Android users 1+ or work profiles need multi-user backend and app support, and the backend rejects `userId != 0`. Pass 36 closes the risk engine; screen shortcuts stay a userspace follow-up.
- **Module install risk gate.** `srmd` scans ZIP installs from the Manager and `ksud module install` with the KernelSU-Next bundled risk catalog (hash `2606fd6d…`, 6 rules, 11 patterns), using the same token boundaries, rule order and first-matching-file behavior. High and Extreme rules block the install. Low and Medium rules pause and require the Volume Down key within 5 seconds through the root executor (`getevent`), otherwise the install stops. `ksud module risk enable|disable|status` is available in the compiled `ksud` and the generated `/data/adb/ksud` wrapper and writes `<config_root>/internal.ksud.risk/persist/risk.enabled` (`true`/`false`), enabled by default. Scan errors fail closed; denials are audited.
- **Risk-gate limits.** Matching is ASCII-only (no Unicode NFKC folding) and uses the bundled catalog only (no remote `risk.json` refresh). ZIP64, encrypted entries, unsupported compression methods, more than 4096 entries, more than 8 MiB per file and more than 256 MiB scanned total fail closed. Directory installs are not scanned. The Manager and `srm`/`ksud` install calls are not streamed, so the pause prompt and timeout text appear only after the install call returns; the 5-second Volume Down poll runs inside `srmd` while the caller waits. The root-copy fallback for ZIPs only root can read and the physical `getevent` Volume Down path were not tried on the device.
- **Host verification.** `make -C srm test-c` passed (`test_srm` 194 checks, `test_ksud` 95, `test_risk` 88, `test_selinux_stage` 100, `test_bpf_diag` 29, `test_zygisk` 171, `test_soft_reboot` 65, `module_install_test ok` with risk wrapper case 11b, `integration ok` with the risk daemon gate). No Kotlin changed; last local JVM/Robolectric reports remain 438 tests in 66 suites, 0 failures/errors/skipped, and lint 0 errors / 70 warnings / 9 hints. Android prebuilts were rebuilt; `:app:assembleRelease -PallowDebugSignedRelease=true` passed in 7m 21s and built `build/app/outputs/apk/release/PhantomSU-v0.1(74)-arm64-v8a-release.apk` (4,484,140 bytes; SHA-256 `d463e0e52d5277d4ba12070b2b18bca119d7c3a6d142a7dc7d96210aae5ea557`; APK Signature Scheme v2 verified, one signer `CN=Android Debug`, certificate SHA-256 `c5228023…70b8ae`, not the installed build 74 signer `77de8d0…`); packaged `srmd` (`c60e4956…`), `srm` (`4e276f10…`), `ksud` (`a7b87e94…`), `busybox` (`f60f64bc…`) and the unchanged libraries match `srm/prebuilt/android/SHA256SUMS`.
- **Release blockers unchanged.** Production signing credentials are absent; only a debug-signed optimized test APK can be built. The S20+ keeps build 74 (`com.phantomsu.app`, versionCode 74, last update 2026-12-23 21:41:36) and its different signer; no phone command, install, reboot or settings change ran. Deployed `/data/local/tmp/srm` remains `srmd` `b17f84fd…`, `srm` `df45ce55…`; the pass-36 prebuilts were not deployed. Full Manager physical acceptance, provider recovery/rollback, directory migration verification, historical 03:14:52Z grant attribution and risk-gate checks on the device remain open. No release was published.

## Pass 35 release decision

**Internal test build only; no public release.** [Parity matrix](docs/PARITY_MATRIX.md) · [Device checklist](docs/DEVICE_VALIDATION_CHECKLIST.md)

- **Parity batch solved on host.** The uncommitted tree adds `actionIcon` and `webuiIcon` support from `module.prop` through `srm moduleinfo`, Manager cards and shortcut creation; `updateJson` update checks with bounded public-HTTPS transfers, release notes and install only after the shared package review; single-metamodule install enforcement, `metauninstall.sh` removal hook and `module.prop.orig` preservation after Zygisk installs; `ksud module config` (persistent/temporary values, `--stdin`, `--internal`, limits); scoped PhantomSU soft restart; module WebUI `createShortcut()` and `fileOutputStream()`; and the armv7 `libexecshim32.so` for 32-bit Zygisk preload. No update is applied without explicit confirmation.
- **Remaining parity limits.** `ksud module risk enable|disable|status` and install-time rule scanning are not implemented; Manager package review gives structural and risk labels only. `ksud profile`, `ksud sepolicy` and `ksud feature` map to kernel-backed KernelSU-Next commands with no direct equivalent in this late-load backend; PhantomSU keeps its own jailbreak policy/SELinux commands and template review. Manager screen shortcuts and Android users 1+ or work profiles remain unsupported.
- **Host verification.** `make -C srm test-c` passed (`test_srm` 194 checks, `test_ksud` 86, `test_selinux_stage` 100, `test_bpf_diag` 29, `test_zygisk` 171, `test_soft_reboot` 65, `integration ok`, including `moduleinfo` icons/`updateJson` and `ksud module config`). Local JVM/Robolectric reports: 438 tests in 66 suites, 0 failures/errors/skipped; lint 0 errors / 70 warnings / 9 hints (same counts as the pass-34 baseline); `:app:compileReleaseKotlin` passed; `:app:assembleRelease -PallowDebugSignedRelease=true` passed in 8m 6s and built `build/app/outputs/apk/release/PhantomSU-v0.1(74)-arm64-v8a-release.apk` (4,473,472 bytes; SHA-256 `9f7568a73b27e4ad168ef57766d3f4636b62a971e86630b215c56007d9971eb8`; APK Signature Scheme v2 verified, one signer `CN=Android Debug`, certificate SHA-256 `c5228023…70b8ae`); packaged `srmd` (`5e56d8a3…`), `srm` (`f96033fe…`), `ksud` (`cf526e6e…`) and `libexecshim32.so` (`952ac21c…`) match `srm/prebuilt/android/SHA256SUMS`.
- **Release blockers unchanged.** Production signing credentials are absent; only a debug-signed optimized test APK can be built. The S20+ runs build 74 (`com.phantomsu.app`, versionCode 74, last update 2026-12-23 21:41:36) with a signer different from the local debug key, so a local test APK cannot update it in place. Full Manager physical acceptance, provider recovery/rollback, directory migration verification, historical 03:14:52Z grant attribution and the new UI/device checks (module icons, `updateJson` updates, module config, soft restart) remain open. No release was published.

## Pass 34 release decision

**Internal only.** [Evidence and checks](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass34.md) · [Device checklist](docs/DEVICE_VALIDATION_CHECKLIST.md)

- **Physical gate unchanged.** No compatible, owner-approved current-source debug host and matching test APK pair exists. CI build 66 has a different certificate from the installed build 45 and cannot update it in place. No phone command ran; the installed Manager, credentials, keys, grants, launcher, modules and settings are untouched.
- The separate Audit screen export now saves off the UI thread. Recreation during an outstanding export opens no destination and shows an interrupted message that requires a fresh export; the pending audit copy is never kept in saved state or preferences. Host tests compare saved text and JSON bytes with filtered events and share text, and cover filters, pagination, time windows, copy, cancellation, write failure, later screen data, both languages and long text.
- Local host checks on code `98275c3`: 427 tests in 65 suites (0 failures/errors/skips), lint 0 errors / 70 warnings / 9 hints with no rule or message change from the local pass-33 baseline, release Kotlin compile, current report checker PASS (56 required methods once) and both Python suites pass. These are host results, not physical document-provider or screen-reader acceptance.
- Production signing, upgrade continuity, provider recovery, directory migration, historical grant attribution and the remaining physical acceptance gates stay open. No release was published.

## Pass 33 release decision

**Internal only.** [Evidence and checks](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass33.md) · [Device checklist](docs/DEVICE_VALIDATION_CHECKLIST.md)

- **Physical gate unchanged.** No compatible, owner-approved current-source debug host and matching test APK pair exists. CI build 66 has a different certificate from the installed build 45 and cannot update it in place. No phone command ran; the installed Manager, credentials, keys, grants, launcher, modules and settings are untouched.
- Diagnostics export now saves off the UI thread. Recreation during an outstanding save opens no destination and shows an interrupted message that requires a fresh preview; the raw archive is never kept in saved state or preferences. Host tests compare preview, saved bytes and share text and cover cancellation, write failure, 0/1/60 entries, both languages and long text.
- Local host checks on code `0057972`: 415 tests in 64 suites (0 failures/errors/skips), lint 0 errors / 70 warnings / 9 hints with no rule or message change from the local baseline, release Kotlin compile, current report checker PASS (56 required methods once) and both Python suites pass. These are host results, not physical document-provider or screen-reader acceptance.
- Production signing, upgrade continuity, provider recovery, directory migration, historical grant attribution and the remaining physical acceptance gates stay open. No release was published.

## Pass 32 release decision

**Internal only.** [Evidence and checks](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass32.md) · [Next local assignment](docs/qa/PhantomSU-Pass-33-Engineering-Prompt.md)

| Release question | Evidence still needed |
| --- | --- |
| Can a user keep their data across the intended upgrade? | Production certificate continuity and a verified upgrade path. The last observed phone installation was build 45. |
| Has the current Manager run on the supported phone? | Full Manager acceptance on an approved physical target. Host tests do not cover the actual Android credential prompt, Recents, TalkBack or physical process death. |
| Are modules fully validated? | Current-device acceptance and recovery evidence. Earlier module inventory, package review and WebUI observations are limited to their specific builds. Provider metadata recovery and migration of existing directory permissions are still open. |
| Can the historical 03:14:52Z grant be attributed? | The [incident evidence](rootmgr/evidence/phantom/psu-rc-2026-12-21/INCIDENT-termux-grant-2026-12-21.md) leaves the actor unknown. The later revocation does not resolve attribution. |
| Are automated checks consistently passing? | The evidence-only commit `2930f62` failed a host timing check even though its JUnit and lint reports passed. Keep the failure visible in release review. |

The privacy change concerns Manager diagnostics. The separate Audit screen retains its own export behavior. Users should review actual text before sharing.

## Historical pass 31 release status

**Internal only.** [Findings](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass31.md) · [Pass 31 assignment](docs/qa/PhantomSU-Pass-31-Engineering-Prompt.md)

- The lock timeout logic now keeps the earliest stop time and treats an elapsed clock of zero as a valid stop. Host tests cover pending-prompt cancellation, retries, repeated stops, timeout boundaries, activity recreation, rotation and large-font English and Chinese lock layouts with long errors.
- Physical authentication, TalkBack, Recent Apps privacy, real rotation and process loss still need an approved current-source debuggable host and matching test APK. The primary phone was not changed.
- Production signing, upgrade continuity, provider recovery, directory migration, historical grant attribution and the other physical acceptance gates remain open.

## Pass 30 release status

**Internal only.** [Findings](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass30.md) · [Next local assignment](docs/qa/PhantomSU-Pass-31-Engineering-Prompt.md)

- Real biometric and credential flows still require a suitable approved physical device. The existing Manager installation is unchanged. The earlier debug host and test-pair block remains.
- GitHub job 158673269652 failed while Maven Central was rate limiting requests. This explains the earlier dependency and configuration cache errors. Future rate limiting is still possible.
- Production signing, upgrade continuity, provider recovery, directory migration, historical grant attribution and the other physical acceptance gates remain open.

## Pass 29 release status

**Internal only.** See the [verification report](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass29.md) and [physical UI checklist](docs/DEVICE_VALIDATION_CHECKLIST.md#pass-28-physical-ui-runner).

- Host checks pass on source `3d119f1`: 388 tests in 60 suites, 0 failures/errors/skips; lint 0 errors / 70 warnings / 9 hints with no rule-and-message change from the local baseline; current checker PASS with all 31 required methods once; both WSL Python suites pass.
- Seven focused backup tests close the pass-29 offline gaps: queued export result after activity recreation writes the recovered snapshot once; export cancellation and provider write failure never report success; same-count repository stale preview stays localized, preserves newer config and permits source-only re-import; large-font English and Simplified Chinese empty/stale states remain usable. Activity recreation uses real host activity recreation in Robolectric, not composable removal or process death.
- First missing input remains an authorized current-source debuggable Manager host APK and matching test APK. Installed build 45 is unchanged (version 45, not debuggable, no debug test activity); the pass-27 test APK is from older source `aa1ea32`. No phone changes or instrumentation ran. Real launcher, TalkBack, secure-lock authentication, rotation, physical 2.0 font, physical process loss, production signing/upgrade continuity, provider recovery, directory migration and historical grant attribution remain open. No release was published.

## Pass 28 release status

**Internal only.** See the [verification report](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass28.md) and [physical UI checklist](docs/DEVICE_VALIDATION_CHECKLIST.md#pass-28-physical-ui-runner).

- The last device preflight matched the public certificate but rejected the host version, debug flag and missing debug test activity. The new runner cannot correct a missing pair. No pass-28 device run took place.
- Restores reject a changed selection snapshot. Re-import to review a new preview. An empty backup now starts with no sections selected. Device process loss and export delivery during recovery still need direct evidence.
- Real launcher, secure lock, TalkBack, translated layouts, production signing and upgrade continuity remain open. Prior provider recovery, directory migration and consent incident findings remain unresolved.

## Pass 27 release status

Keep the candidate internal. [Pass 27 findings](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass27.md) record the local backup-flow and Android test-pair verification on source commit `aa1ea32` (version code 54).

- Local host checks pass: 378 tests in 59 suites, 0 failures/errors/skips, lint 0 errors / 70 warnings / 9 hints, `:app:compileReleaseKotlin` and `:app:assembleDebugAndroidTest` pass. The 13 new `BackupScreenTest` cases cover English/Chinese unreadable-journal recovery errors, no success toast, snapshot survival, import cancellation, selective appearance restore, one-time recovery and restart replay, slow-storage progress/gating off the main thread, manager/backup notice agreement and host appearance refresh. Robolectric restart simulation is not a process kill.
- The current test APK is `PhantomSU-v0.1(54)-debug-androidTest.apk`, 1,128,107 bytes, SHA-256 `207256c51893bae98bfcb14f1c736df7d130f9939d367ff2c67f41407e0550bd`, debug variant, target `com.phantomsu.app`, runner `androidx.test.runner.AndroidJUnitRunner`, signer `c5228023…b8ae`. Both `ShortcutDialogInstrumentedTest` methods are present in DEX.
- Preflight result against the approved SM-G986U1 is 1 because installed Manager build 45 is not a compatible host: it is version 45 instead of 54, `release-or-internal`, not debuggable and has no `androidx.activity.ComponentActivity` test activity. Its signer `c5228023…b8ae` and digest `889dc2b6…2477` match prior records, but the matching signer alone is insufficient. CI build 52 from `e3e74fb` still has signer `4434511a…8b62` and cannot update build 45. No phone changes or instrumentation run were authorized or performed.
- Full Manager instrumentation, real Samsung launcher behavior, TalkBack, English/Chinese scale 2.0/orientation inspection, secure-lock authentication and process-death testing remain open; first prerequisite is an authorized current-source debuggable host+test pair with the debug test activity and an exact-pair reversible plan. Production signing/upgrade continuity, provider recovery, directory migration and the historical grant remain open. No release was published and signing policy was unchanged.

## Pass 26 release status

Keep the candidate internal. [Pass 26 findings](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass26.md) reconcile the committed evidence through pass 25 with GitHub Actions and the latest Manager changes.

- The two pass-25 device tests used a separate application and an in-memory publisher. The installed build 45 did not run the current Manager tests. The one-run approval was used.
- Restore now checks journal persistence and deletion. A failed rollback or cleanup leaves recovery pending. An unreadable journal blocks replacement. Real process interruption and screen-level behavior still need testing with disposable data.
- The historical grant at 03:14:52Z remains unattributed. Provider recovery, existing directory migration, production signing and upgrade continuity remain open. Secure lock, TalkBack and translated layouts still need device evidence.
- Both GitHub workflows passed at `e3e74fb`. CI build 52 has a different signer from the installed Manager and cannot update it in place. The separate workflow fixture has not been dispatched.

See [pass 27](docs/qa/PhantomSU-Pass-27-Engineering-Prompt.md) for the next local verification. The dated notes below retain the original status at each pass.

## Twentieth-pass status update (2026-12-23)

- Branch `Release-Candidate`, HEAD `4b011e5` (unchanged remote). Pass-20 work is uncommitted on top of passes 17-19 (11 tracked edits + 10 untracked files).
- Clean-copy reproducibility verified: a disposable source copy without build outputs reproduces 57 suites, 356 tests, 0 failures/errors/skips after the new regression; lint 0 errors/69 warnings; `compileReleaseKotlin` passes. Configuration cache fails on a non-git copy because `gitVersionCode` runs `git rev-list`; use `--no-configuration-cache` or a git checkout.
- Compose regression added: `ShortcutRetryComposeTest.lateCallbackForDismissedAttemptDoesNotAffectReopenedAttempt` (late callback after dismissal ignored; reopened attempt keeps its own identity/target; no extra dispatch or success).
- CI: workflows inspected; aggregate logic matches the local truth table. Fixture is absent on `main`, so dispatch-only runner verification is blocked on authorization to create a disposable branch or isolated test repo. No commit/push/dispatch performed.
- Android user journey: blocked on this host. No API 33 system image (only android-36.1 x86_64), no adb in PATH, no AVD, no device authorization. Compose behavior is established only under Robolectric API 33.
- Directory migration, provider recovery/rollback, consent attribution, production signing, TalkBack/secure-lock and translated-layout verification remain open. Candidate stays internal.


## Nineteenth-pass status update (2026-12-23)

- Compose UI test restored: dependency scope fixed (manifest → debugImplementation), host smoke passes, two retry tests pass. 355 tests in 57 suites, 0 failures. Lint 0 errors/69 warnings. `compileReleaseKotlin` passes; full assemble still blocked by missing NDK/Rust.
- CI failure matrix validated locally (16 combinations; only all-success passes). Real runner run still unavailable.
- Device, recovery, signing, directory migration remain open. Candidate internal.

## Eighteenth-pass status update (2026-12-22)

- Branch `Release-Candidate`, base `4b011e5`. Pass 18 added Compose test dependencies, validated CI wiring and the synthetic aggregate gate, compared lint (base 67 vs changed 69, +2 from new deps), and ran full tests (352/55, 0 failures). `compileReleaseKotlin` passed; full assemble blocked by missing NDK/Rust.
- Compose UI test is blocked by Robolectric activity resolution (no `ComponentActivity` in manifest). Shared eligibility logic remains unit-tested.
- Open: production signing, isolated-device tests, directory migration, provider recovery/rollback, consent attribution.

## Seventeenth-pass status update (2026-12-22)

- Branch `Release-Candidate`, base `4b011e5` (pass 16 committed and pushed). Pass-17 changes add the async "Pin again" eligibility fix, the deferred CI aggregate failure step, a disposable fixture workflow and documentation.
- Host checks: 352 Manager JVM tests in 55 suites, 0 failures; lint 0 errors/67 warnings; C tests unchanged from pass 16.
- Build artifacts unchanged: build 45 `889dc2b6...` remains the last installed device build; build 46 `2c0e6111...` remains the last local optimized build. No new APK was published.
- Directory source remains `0770` with GID 2000; phone directories remain `0737`. Migration still open.
- Open: production signing, isolated-device tests, secure-lock/TalkBack, provider recovery/rollback, interrupted restore, the 03:14:52Z attribution, Compose UI tests.

## Sixteenth-pass status update (2026-12-22)

- Branch `Release-Candidate`, base `457b3a5`; pass-16 work is uncommitted.
- Build 46: `PhantomSU-v0.1(46)-arm64-v8a-release.apk`, 4,408,911 bytes,
  SHA-256 `2c0e6111cd9a54fc5f618c0e1fed6b9fe504266bdfe6b76d78205ebd2be6f4ce`,
  internal debug signer `c5228023...`.
- Host checks: C tests passed; 350 Manager JVM tests in 55 suites passed;
  lint 0 errors/61 warnings; optimized build passed.
- CI: job `157843952030` reported SRM teardown 465 ms against a 500 ms
  precondition while the second request stayed 5 ms. Local reproduction passed
  with 824 ms. The test assertion was not weakened.
- Directory source now uses `0770` with group ID 2000. Existing phone
  directories remain `0737` and migration is still open.
- Shortcut lookup now distinguishes present, absent and unknown. Forced retry
  uses one callback/timeout outcome rule. 350 tests pass.
- Open: production signing, secure-lock/TalkBack/isolated-device tests,
  provider recovery/rollback, interrupted restore and the 03:14:52Z
  attribution.

This file records limitations of the current `Release-Candidate` working tree.
It is not a release announcement.

## Fourteenth-pass status update (2026-12-22)

- Branch `Release-Candidate`, HEAD `248e25b`; all pass-14 work is uncommitted.
  The accompanying `PhantomSU-Shortcut-Pin-Callback.patch` was absent locally;
  the three shortcut callback edits were reconciled manually.
- Patched build 45 `PhantomSU-v0.1(45)-arm64-v8a-release.apk` (4,406,991 bytes,
  SHA-256 `889dc2b640ccf2ae7318c8cba4e6b568c241cd8c80e7f722441d4ac6fd672477`,
  debug signer `c5228023...`) installed over pre-fix build 45 with data kept.
  Host incremental build passed: 349 tests in 55 suites, 0 failures; lint
  0 errors/61 warnings/9 hints; `:verifyS20Payload` passed. The pre-fix build 45
  (4,406,951 bytes, SHA-256 `4edd46fe...`, 348 tests/55 suites) is historical.
- Device verified: fresh Samsung Cancel → Retry → Pin now settles neutral after
  Cancel and shows "Shortcut pinned." once after Add (one code-0 PIN_RESULT
  broadcast delivered to the non-exported receiver); test shortcut removed
  through launcher UI only; WebUI session renewal after external session close;
  Shizuku unavailable/recovery; Dark theme persistence across force-stop and
  System restore; no crash. Evidence: `FINDINGS-pass14.md`,
  `pass14-resume.txt`, `pass14-build/`, `pass14-device/05`–`17`.
- Open: mode `0737` module directories give other read/list to all local uids
  (isolated fixture confirmed; independent release blocker, not changed on
  phone); repeat prompt Cancel/Back on an already-pinned shortcut still
  produces a Samsung code-0 callback and shows pinned; late callback after
  dismissal is unit-tested only; production signing, provider metadata
  recovery/rollback, historical 03:14:52Z grant attribution, secure-lock/
  TalkBack/Compose instrumentation and isolated-device tests remain open.

## Thirteenth-pass status update (2026-12-21)

- Code commit `cd89efc8a755d3d452d37ade1c34a654daf80e73` is pushed on
  `Release-Candidate`. Installed device artifact is the debug-signed optimized
  build 39 `PhantomSU-v0.1(39)-arm64-v8a-release.apk` (4,399,563 bytes,
  SHA-256 `6103d72a9a625b9f3065530057f23a3cae1a33deb919bbca9de7b8f1f9f27883`,
  debug signer `c5228023...`), installed over build 38 with data kept.
- D1, D2 and D3 passed device retests on `SM-G986U1`; Home, consent cancel,
  backup export/import preview, service-unavailable/recovery, locale
  persistence/restore and cleanup also passed. Evidence:
  `rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass13.md` and
  `pass13-device/`.
- Host checks: clean build passed; 339 tests in 54 suites, 0 failures/errors/
  skipped; lint 0 errors/61 warnings/9 hints (new vs pass 11: 19
  `PluralsCandidate`, 6 `TypographyDashes` warnings, 1 `AutoboxingStateCreation`
  hint); resource parity 1,379 keys in English and Simplified Chinese. Both
  GitHub workflows on `cd89efc8` succeeded (runs `50848162862` and
  `50848162866`); the non-release report upload produced archive
  `manager-nonrelease-reports-50848162862-1` (120,249 B), not downloaded here
  because artifact download requires GitHub auth.
- Open gaps: production signing absent (build 39 is internal-test only);
  TalkBack spoken output untested (TalkBack not installed; content descriptions
  are localized); Manager lock runtime untested (no secure screen lock);
  Samsung launcher pinned without a success callback, so the "Shortcut
  pinned." state was not observed on device; 2.0 module action row scrolls
  horizontally and landscape dialog bodies scroll; isolated-target tests
  (interrupted restore, catalog review, provider failures, test-signed update
  handoff) not run; Compose UI tests blocked by missing offline
  `ui-test-junit4`/`ui-test-manifest`; provider metadata recovery and failed
  provider rollback remain; 03:14:52Z incident attribution remains open.
- CI flakiness observed on the docs/evidence-only commit `71d3e71` (no code or
  `srm` changes after `cd89efc8`): `Manager checks (non-release)` run
  `50853126176` failed attempts 1-2 in the pre-existing timing-sensitive SRM
  integration check `srm/tests/integration.sh:703` (`teardown T=100/288ms`
  below the `>=500ms` assertion; it passed on `cd89efc8` with `823ms`), and
  attempt 3 passed SRM but hit Maven Central HTTP 429 while resolving test
  dependencies. `Build PhantomSU APK` and the optimized smoke job passed.
  Attempt 4 passed both jobs, so run `50853126176` concluded `success` and
  both workflows on `71d3e71` are green. The code commit `cd89efc8` also has
  both workflows green; the SRM integration timing check and external Maven
  availability remain known CI reliability limits.

## Eleventh-pass status update (2026-12-21)

- Current tree HEAD is `b844628` (uncommitted); installed device artifact is
  still build 37 (`0078f14c...`, 26,397,442 bytes). The eleventh-pass candidate
  `PhantomSU-v0.1(38)-arm64-v8a-release.apk` (4,223,595 bytes, SHA-256
  `394d4938...`) is debug-signed (`c5228023...`) and not installed.
- Production signing is still absent; the candidate is not distributable. Keep
  the build internal.
- New eleventh-pass work (shortcuts, shared package review, consent journal
  blocking, recovery/audit tests) is host-tested only: 323 tests/52 suites,
  lint 0 errors/36 warnings/8 hints, clean native release build passed.
- Open gaps: no isolated device/AVD upgrade or runtime test (primary build 37
  must not change; available emulator is x86_64 and APK is arm64-only); Compose
  UI tests blocked by missing offline `ui-test-junit4`/`ui-test-manifest`;
  optimized APK runtime ZIP/shortcut/review/lock checks not run; provider
  metadata recovery gap and failed provider rollback remain; 03:14:52Z incident
  attribution remains open; CI run `50754211957` covers only `b844628`, so
  revised workflows are unrun. The detailed list below retains pass-10 text.

## Release blockers

1. **Production signing is not configured in this checkout.** A production release
   requires a release keystore and the four signing values (`KEYSTORE_PATH`,
   `KEYSTORE_PASS`, `KEY_ALIAS`, `KEY_PASSWORD`) plus signing-certificate
   continuity. Without them, `assembleRelease` fails unless the explicit
   non-production opt-in `-PallowDebugSignedRelease=true` is passed. That opt-in
   produces a test APK, not a distributable release. The canonical publication
   asset name is `PhantomSU-arm64-v8a-release.apk`. The tenth-pass host smoke
   built a debug-signed optimized APK (`PhantomSU-v0.1(38)-arm64-v8a-release.apk`,
   4,204,259 bytes, sha256
   `b691d333511a7903eebbd21757338985e5f0ad78c4902b00bad6d5aba29b1a65`, signer
   `37a33801...`, debug certificate); it is not installed and cannot update the
   device debug artifact (`c5228023...`).
2. **Current tenth-pass working tree is host-tested only; the installed artifact
   remains the pass-8/9 build 37 debug APK.** The installed artifact (sha256
   `0078f14c2677e9108e66ff3c970663ae1880b4cfcb8815c84b504b5e88d80c7e`,
   26,397,442 bytes) was verified for module boot-stage context, including
   `metamount` in both zygote mount namespaces (`ok=2 failed=0`), module action
   `action.sh`, app-facing `su` (real Termux `su -c id` / context
   `u:r:su:s0`), effective-permissive policy, shared-UID review and the
   24-combination navigation/font matrix. The setup-only `prepare` stage and
   admin `srm` shells stay in `u:r:shell:s0`. No new APK was installed in the
   tenth pass. Final tenth-pass host checks passed: `make -C srm test-c` (unit
   and integration), 302 unit tests in 49 suites with 0 failures, lint 0 errors/
   41 warnings/8 hints, `:verifyS20Payload`, and a debug-signed optimized release
   smoke probe (native tasks excluded, not distributable). Manager lock runtime,
   Compose/instrumentation tests, live in-app update handoff, provider-failure
   and recovery UI, applied-profile equivalence and wider visual/accessibility
   checks remain unverified; see `FINDINGS-pass10.md` and `FINDINGS-pass2.md`
   through `FINDINGS-pass9.md`.
3. **Native prerequisites for an independent clean APK build are incomplete.**
   `liba59_server.so`, `liba55_root_client.so`, `libperf_target.so` and
   `libhybrid_exp32.so` are external ignored files, and the GhostLock chain at
   `/data/local/tmp/gl` is not staged by this repository. The pinned
   `libghostlock_s20.so` checksum still gates APK packaging. Release assembly also
   needs the documented NDK and Rust target. The tenth-pass release smoke
   excluded the native tasks, packaged checked-in prebuilt jniLibs and supplied
   a placeholder NDK configuration path; it is not a clean native rebuild.
4. **Manager lock runtime is unverified.** The test device has no secure Android
   screen lock, so biometric/device-credential unlock, immediate/1/5-minute
   relock, background timeout, cancellation, process recreation and Recent Apps
   protection could not be exercised. `FLAG_SECURE` and prompt cancellation are
   source-tested only by compilation/review.
5. **Release-variant R8 now builds on the host smoke path but is not verified on
   device.** Reproduced missing `commons-compress` optional zstd/xz classes; four
   narrowly scoped `-dontwarn` rules let R8 and resource shrinking complete with
   `-PallowDebugSignedRelease=true`. The resulting 4,204,259-byte debug-signed
   APK (v2 signature verified, package `com.phantomsu.app`, versionName 0.1,
   versionCode 38) was not installed or exercised on the SM-G986U1. Production
   signing and device checks of shrunk Manager screens/WebUI remain blockers.
6. **Zygisk Next module install backup is host-fixed but not device-verified.**
   SRM's `tools/module_install.sh` ZIP installer now keeps the ZIP's original
   `module.prop` as `module.prop.orig` for `id=zygisksu` or a module with the
   `machikado` marker when `customize.sh` skips the copy or leaves it empty.
   The inert host test `srm/tests/module_install_test.sh` covers the installer
   path, an existing or empty backup, an upgrade and a non-Zygisk module. No
   fresh install or `zygisk stop`/`zygisk start` sequence was run on the
   SM-G986U1, so the installed build 45 tree still needs manual recovery until
   a device install is authorized. Failed or interrupted provider metadata
   updates and autonomous provider recovery/rollback are not implemented or
   verified with inert fixtures; this remains a release blocker tracked
   separately from Manager settings recovery.
7. **The 03:14:52Z grant is still unattributed.** Audit recorded
   `uid=2000 pid=18265 op=grant decision=allow com.termux via=root-delegation`
   with no matching automation tap; it was reverted at 03:20:03Z. The cause,
   actor and confirmation remain unknown and this stays a release blocker
   separate from the later revocation and user-authorized activity; do not
   attribute it to Cancel. Tenth-pass prevention/detection controls now include
   an explicit review dialog with identity/user/session revalidation, 120-second
   expiry, synchronous double-tap lock, operation-ID decision journal entries
   and audit separation of policy changes vs system bookkeeping. The backend
   still has no Manager operation-ID/confirmation field, so historical
   attribution cannot be established. See
   `rootmgr/evidence/phantom/psu-rc-2026-12-21/INCIDENT-termux-grant-2026-12-21.md`.
8. **Module directory mode migration is still open.** Pass 15 changed the
   source so `srmd`, `boot_hook.sh prepare` and `module_install.sh` use mode
   `0770` with the daemon's group instead of `0737`. This keeps read/write/search
   for the uid-2000 daemon and root, and removes all access for other local
   uids. Existing device module directories are still `0737`; the migration has
   not been run or verified on the phone. Storage measurement no longer depends
   on broad other access. The blocker stays open until source and device state
   are both verified. Tracked separately from the shortcut callback fix.

## Previously recorded limitations

- **Manager update download/installer handoff is contract-tested but device-unverified.**
  Selection now requires exactly one canonical `PhantomSU-arm64-v8a-release.apk`
  with a valid SHA-256 digest; wrong ABI, test/debug assets, missing digests,
  ambiguity, equal/lower version codes and signer mismatches are rejected before
  installer handoff. Launch checks are opt-in and rate-limited; prerelease
  support is an explicit option; HTTP 404 is not reported as conclusive absence
  of releases. Fixture tests reach installer review for matching metadata, but
  live GitHub asset availability, download progress, installer rejection and a
  successful in-place upgrade were not exercised on device.
- **Audit clear and native retention are unavailable.** The Manager can filter
  by date range, operation and retention window, paginate, copy, save as text or
  JSON and share the bounded recent audit view; coverage, truncation and
  completeness unknown are shown explicitly. A local non-sensitive decision
  journal records Manager confirmations and operation IDs, but the Manager keeps
  no complete local native audit history, cannot clear device `audit.log`
  records or configure native log rotation, and never presents a display filter
  as retention or deletion.
- **Permission templates are local plus optional read-only remote refresh.**
  Create/edit/duplicate/delete/import/export/preview/search works, with source,
  revision, last refresh, intended-vs-effective comparison and supported-field
  summary. Remote refresh validates public HTTPS, retains local conflicts, keeps
  provenance and an offline cache, and never applies templates automatically.
  Actual applied-profile equivalence remains partial until independently
  demonstrated.
- **Last-access filtering is inventory-limited.** Application details show the
  last access from the loaded audit view only; there is no complete historical
  per-app access database.
- **Per-module size is not reported by the current backend.** The Manager parses
  an optional `size` field, supports smallest/largest ordering and reports
  measured totals plus unknown counts without treating unknown as zero. The
  current `srmd` `module-info` reply has no size field, so module cards show an
  explicit unavailable state. User-named module WebUI/action review shortcuts
  with stale/disabled/removed checks are not implemented.
- **Localization is partial.** English strings are still hardcoded in many
  Manager screens. Existing Chinese translation is incomplete, and dates now
  use the device locale in the audit log and sync/update labels.
- **Large-font navigation is matrix-verified; other accessibility checks remain partial.** Floating and Standard navigation were checked in portrait and landscape at font scales 1.0/1.15/1.3/1.5/1.75/2.0 (24 combinations, labels present); representative screenshots were visually checked and the picker was checked at 2.0 with the keyboard open. TalkBack, dynamic colors, reduced motion, translated layouts and touch-target measurements were not run.
- **Superuser consent integrity is implemented and unit-tested; provider-failure states are unit-tested only.** Saved rules show `Allowed by policy` separately from `Access unverified` (or `Denied for that recorded request` when a matching denial follows the latest decision); historical green outcomes are shown only when a trustworthy existing event binds app, decision and session, otherwise unknown is shown. Explicit review, expiry, revalidation, double-tap lock, zero writes during browsing/cancel/dismiss/rotation/restoration/reconnect/scope changes and one matching write per confirmation are fake-backend tested. Shared-UID text states provider root checks affect the whole UID and does not claim package isolation. Picker review/Cancel/close on the final artifact left policy unchanged. Real provider-failure/refresh on device remains open.
- **Update check reaches the service, but no release exists to download.** The
  live check returns `No published release was found for this project.`;
  download progress, cancellation and installer handoff remain untested on
  device.
- **Users and work profiles.** Only Android user 0 is supported. Other users and
  work profiles are reported unsupported; backend enforcement is not added.
- **Power menu (Pass 48).** Android userspace reboot is unsupported on this
  target (`init.userspace_reboot.is_supported` unset, normal non-system app
  without `REBOOT` permission), so the Home power-menu button, review UI and
  related EN/ZH strings were removed. No full reboot is substituted. Diagnostics
  keeps only the scoped PhantomSU soft restart for cleanup hooks, pending module
  removals and module services, with explicit text that Android, zygote,
  system_server and the root session stay running. Host tests cover dependency
  states; Pass 48 isolated v75 physical checks confirmed the Home control is
  absent and the Diagnostics card/wording are accurate with the action disabled
  while the service is unavailable. Real modules were not restarted.
- **Zygisk fresh start is device-verified; supervisor remains open.** On the
  fourth-pass artifact, stop then fresh start of Zygisk Next made Zygote
  restart from PID 22466 to 15748 and kept `overlay=on app_su=on`; real Termux
  ran `su -v`. The supervisor path (Zygote PID change without `zygisk start`) is
  host-tested only. Earlier, SRM's manual module install did not copy
  `module.prop` to `module.prop.orig` as Zygisk Next's `customize.sh` does, and
  `zygisk stop` followed by `zygisk start` failed until the file was recreated
  manually. The installer now creates that backup in source and has an inert
  host test; a fresh physical install and stop/start retest have not run.
- **No automated Compose screenshot/diff tests.** Device screenshots are manual
  adb captures; before/after baseline images for confirmed visual defects are
  limited to the pass captures.
- **Repository ZIP install compatibility** is not verified for the S20+.
  Downloads are HTTPS-pinned and validated, but end-to-end install/update on a
  live device is not part of this change.
- **Settings restore uses a durable recovery journal, not a single cross-file
  database transaction.** Before mutation, the complete previous snapshot is
  written atomically; a failed section rolls back applied sections, and a process
  kill is recovered on the next Manager or Backup screen launch to the complete
  previous snapshot. Corrupt journals are reported without changing settings.
  Provider metadata recovery is separate and remains blocked/unverified.

## Device prerequisites not available in this validation environment

- Secure screen lock for Manager authentication tests.
- Controlled, inert fixtures for privileged grant, module, ZIP and Zygisk tests.
- Release signing credentials and an independently verified release artifact.
- A clean checkout with the ignored native helper libraries.

## Pass 22 note
- Instrumentation test APK signer does not match installed Manager signer; physical device execution blocked. No device changes.

</details>
