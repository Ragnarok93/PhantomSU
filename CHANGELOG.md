# Changelog

## Unreleased

- **Final readiness defensive validation (2027-01-01):** Manager reload and install paths no longer report success for failed status, an unreadable reply, `complete ok=0`, an idle-after-start reply or a polling timeout; an install failure marker overrides exit status 0. Settings backups reject invalid value domains before writing and preserve unspecified settings on partial restore. Diagnostics redacts two-label package names. A pending decision survives a backwards wall-clock correction without replay. Fresh post-lint host gate: 568 tests / 86 suites, 0 failures; lint 54 warnings / 0 hints / 0 errors (16 warnings + 9 hints resolved without suppression; remaining 54 documented in `build/app/reports/final-readiness/lint-audit.md`). Baseline regression against `69f9383` with the same 9 test files: 68 tests / 12 failures before, 68 tests / 0 failures after. Isolated acceptance build 82 passed 13/13 instrumentation, UI checks, unavailable-service profile presentation and interactive SAF export/import. Initial build 82 captures pre-dated the lint edits, so build 82 was rebuilt from the final post-lint tree (SHA-256 `78f1deb0…20e4`, debug certificate, v2 only); on the rebuilt APK instrumentation passed 13/13 after onboarding, and onboarding, unavailable-service profile presentation, template en-dash validation and filtered plural count, SAF export/import with plural differences in EN and ZH at 2.0 font and restore, and the corrupt-journal notice all passed. The final tree has no test compatibility shim; all 12 previously failing regression cases pass in the post-lint gate, and the 54 retained lint warnings are classified without suppression or dependency churn. Credential, biometric, timed relock, live TalkBack, live profile editor/service handoff and live pending-request scanner dialog remain BLOCKED. Installed production-package debug build 81 was observed only; historical build 74 was not on the device; none is production-signed. B4 counts 152 (unpatched) vs 155 (disposable patched) are reconciled with no added assertion (three conditional Case 3 directory checks); production recovery remains open and the patch stays unapplied. The 29-file change is committed as `81682cd` and preserved by local tag `final-readiness-2027-01-01` and outside-tree snapshot `../final-readiness-snapshot-2027-01-01/`. The 23-file lint, regression and evidence follow-up is a separate local commit after `81682cd` on `main` (not pushed); `build/app/reports/final-readiness/evidence-manifest.json` records the exact committed revision and evidence hashes. Closed alpha remains NO-GO.
- Added `ManagerMigrationCompatibilityTest` with synthetic prior-version preferences, lock settings, repository sources, permission templates, backup schema 1, legacy/corrupt decision journals, duplicate operation ids, backward clock corrections and interrupted-restore retry comparisons.
- The Manager relocks when Android credentials become unavailable, including during a relock delay. Settings refreshes when you return from Android screen lock setup.
- If the local decision history is damaged, the Manager preserves it and keeps the review open with an accessible error. Duplicate or late callbacks cannot replace a recorded outcome.
- Scanner feedback appears once per review and explains that only final results are available. A missing result gives no assurance of safety.
- The [release checklist](docs/development/pass39-release-acceptance.md) records the decisions on B3, B5 and B6. Closed alpha remains blocked.
- Home separates session status, app and module counts, and device information. Light and dark themes use a consistent blue palette.
- The translucent navigation pill stays above the system controls. Screen readers announce the selected tab even when labels cannot fit.
- Settings stacks long choices, hides unsupported language controls on Android 12, and refreshes the audit history filter after restore.
- The [Manager preview workflow](.github/workflows/manager-release-previews.yml) tests shared Compose components and renders six example views with sample data.

## Earlier development records

<details>
<summary>Show prior changes and test evidence</summary>

## Unreleased · Pass 49 — core functionality parity and final Manager refinement (closed alpha blocked)

- **Decision:** **BLOCKED; candidate stays internal.** Worktree remains uncommitted on `Release-Candidate` (HEAD `9261009823d5f79ddfe877715ebc650153a78fa3`). Pass 49 finished the core parity pass and final Manager refinement, and ran fresh host and isolated physical checks. Production signing, privileged changes and publication remain separate acceptance. Installed `com.phantomsu.app` build 74 unchanged (versionCode 74, firstInstallTime 2026-12-19 23:03:41, lastUpdateTime 2026-12-23 21:41:36); isolated `com.phantomsu.acceptance` v76 and temporary files removed; font restored to 1.3; rotation/accessibility/lock/fingerprint state unchanged. Evidence: `build/app/reports/pass49-parity/` (`pass49-final-acceptance-summary.json`); matrix in [docs/development/pass39-release-acceptance.md](docs/development/pass39-release-acceptance.md) ([中文](docs/development/pass39-release-acceptance_ZH.md)), [docs/PARITY_MATRIX.md](docs/PARITY_MATRIX.md) and [KNOWN_ISSUES.md](KNOWN_ISSUES.md).
- **P0 reload wording:** Diagnostics, confirmation dialog, operation label and provider strings now say `Reload module services` / `重新加载模块服务`; help says cleanup hooks, pending removals and module stages run and `Android does not restart`, with no `KernelSU-Next` or soft-restart wording in EN/ZH (`LocalizationTest` guard). Internal `srm soft-reboot`, `ManagerOperation.SoftRestart` and `SoftRestartState` are unchanged. Home userspace-reboot removal (Pass 48) and privileged jailbreak activation mechanism are unchanged. Physical reload wording passed for EN at 1.3 font and ZH at 1.3 and 2.0 font; action remains disabled while the service is unavailable.
- **P1/P2 Manager parity and refinement:** Ordinary WebUI downloads accept only `https://phantomsu.local/` and `application/octet-stream`, use explicit confirmation plus Android `CreateDocument`, validate names, show determinate/indeterminate byte progress, cancel safely and delete partial destination/temp files on cancel/failure, report errors, and never open files (`WebUiDownload`, `WebUiDownloadUi`, 13 host tests including Compose dialog; on-device dialog/policy test passed). WebUI history, bridge, external-link isolation, static/dynamic shortcuts and custom icons/fallback preserved. Inactive Superuser rows show label, package icon, package/UID, duration, inactive status and revoke. Module lifecycle filter persists in `module_view/status_filter` with fallback to All states. Backup preview reports excluded incoming sections with a visible notice. Diagnostics adds a Feature availability section and archive `[Feature availability]` lines covering supported root grants, module management, reload module services and WebUI downloads, and unsupported per-app kernel profiles, live SELinux policy editing, kernel feature controls, secondary Android users and removed Android userspace reboot. Kernel profiles remain local-only; live SELinux mode control/jailbreak activation unchanged; secondary users rejected.
- **P3/P4 verification:** Fresh full host gate passed (exit 0, BUILD SUCCESSFUL in 11m 21s): **538 tests / 81 suites** (0 failures/errors/skipped), **111 required methods once**, lint **0/70/9** (79 issues), release + androidTest Kotlin compile, current and pass34 report checks PASS; Python `test_report_check.py` 20, `test_verify_release_apk.py` 9, `test_physical_ui_tests.py` 5 (WSL) PASS; focused host 51 tests / 7 suites PASS. Isolated `com.phantomsu.acceptance` v76 (debug cert `c5228023…70b8ae`, host SHA-256 `4eb77f8d…0658d`, test SHA-256 `b3543442…8bf94`) physical checks PASS: on-device instrumentation **13/13** (persisted filter, WebUI download dialogs, feature availability EN/ZH at 2.0 font, backup preview excluded sections at 2.0 font, WebUI history/external links/download policy, static shortcut contract); manual checks verified reload wording (EN at 1.3 font; ZH at 1.3 and 2.0 font), feature availability rows, templates validation/local-only notices, Chinese switch, Home controls and scrolling; Modules page shows unavailable guidance without service. Cleanup removed isolated packages/temp files and restored font 1.3. Pass 40 patch/fixtures, 5,000 ms baseline, privileged production diff (0 lines), B6 originals, all 13 preserved hashes and Pass 47/48 evidence preserved. B1–B4/B8 BLOCKED, B5/B6/B7 PARTIAL. Closed alpha BLOCKED.

## Unreleased · Pass 48 — core KernelSU-Next functionality parity (closed alpha blocked; superseded by Pass 49)

- **Decision:** **BLOCKED; candidate stays internal.** Worktree remains uncommitted on `Release-Candidate` (HEAD `9261009823d5f79ddfe877715ebc650153a78fa3`). Pass 48 verified software-reboot capability, removed the unsupported Home power-menu UI, fixed remaining independent Manager gaps, and ran fresh host and isolated physical checks. Production signing, privileged changes and publication remain separate acceptance. Installed `com.phantomsu.app` build 74 unchanged (versionCode 74, firstInstallTime 2026-12-19 23:03:41, lastUpdateTime 2026-12-23 21:41:36); isolated `com.phantomsu.acceptance` v75 and temporary files removed; rotation/font/accessibility settings unchanged; lock/fingerprint state unchanged. Evidence: `build/app/reports/pass48-parity/` (`pass48-final-acceptance-summary.json`); matrix in [docs/development/pass39-release-acceptance.md](docs/development/pass39-release-acceptance.md) ([中文](docs/development/pass39-release-acceptance_ZH.md)), [docs/PARITY_MATRIX.md](docs/PARITY_MATRIX.md) and [KNOWN_ISSUES.md](KNOWN_ISSUES.md).
- **P0 software reboot:** AOSP needs `REBOOT` and `init.userspace_reboot.is_supported=1`; S20+ property unset, app not a system package, requests only INTERNET/USE_BIOMETRIC/REQUEST_INSTALL_PACKAGES/QUERY_ALL_PACKAGES, `reboot_permission_lines=0`. Removed Home top-bar power-menu button, `SoftReboot` UI/dialog and 11 power/reboot strings plus unused cancel string in EN/ZH; deleted `SoftRebootReviewTest` (2 tests). Diagnostics keeps scoped `srm soft-reboot` only with explicit non-Android wording. Isolated v75 physical Home/Diagnostics check PASS; no reboot issued.
- **P1 Manager parity fixes:** template validator rejects `deny` with once/timed/permanent allow; backup preview excludes authorization/module sections that never restore; repository and module-update downloads report written/total bytes (determinate when size known, indeterminate otherwise) with cancel/cleanup preserved; module inventory adds persisted lifecycle filters (All states/Enabled/Disabled/Removal pending) combined with search/sort; WebUI Back steps local history and closes only at root (`WebUiHistory`); template preview compares stored template to no effective profile. Existing Superuser/module/repository/package-review/risk/backup/audit/diagnostics/shortcut/WebUI behavior reaudited; kernel-dependent profile enforcement, live SELinux changes, kernel feature controls and secondary users remain unsupported and classified; privileged mechanism unchanged.
- **P4 verification:** Fresh full host gate passed (exit 0, BUILD SUCCESSFUL in 11m 26s): 520 tests / 77 suites (0 failures/errors/skipped), 102 required methods once, lint 0/70/9, release + androidTest Kotlin compile, current and pass34 report checks PASS; Python `test_report_check.py` 20, `test_verify_release_apk.py` 9, `test_physical_ui_tests.py` 5 (WSL) PASS. Focused tests 48/5 plus `ModuleUpdateReviewTest` 11 PASS after setting target viewport `w411dp-h891dp`. Isolated v75 physical checks PASS (Home has no power control; Diagnostics scoped soft-restart card accurate and disabled when unavailable); screenshots retained. Pass 40 patch/fixtures, 5,000 ms baseline, privileged production diff (0 lines), B6 originals and Pass 47 locked-state evidence preserved. B1–B8 in matrix: B1–B4/B8 BLOCKED, B5/B6/B7 PARTIAL. Closed alpha BLOCKED.

## Unreleased · Pass 47 — final authentication and acceptance (closed alpha blocked)

- **Decision:** **BLOCKED; candidate stays internal.** Worktree remains uncommitted on `Release-Candidate` (HEAD `9261009823d5f79ddfe877715ebc650153a78fa3`). Pass 47 confirmed read-only that device authentication prerequisites are still absent (`locksettings get-disabled=true`, fingerprint count 0; credentials unchanged), then ran all independently reachable locked-state checks physically on the isolated `com.phantomsu.acceptance` v75 app. No application, Android test or native source changed, so no tests or full host gate were rerun. Installed `com.phantomsu.app` build 74 preserved (versionCode 74, firstInstallTime 2026-12-19 23:03:41, lastUpdateTime 2026-12-23 21:41:36); isolated package/temp files removed; rotation/accessibility/font settings restored; privileged production diffs empty; patch/fixtures, warning baseline, B6 originals and Pass 44 gate baseline preserved. Matrix in [docs/development/pass39-release-acceptance.md](docs/development/pass39-release-acceptance.md) ([中文](docs/development/pass39-release-acceptance_ZH.md)), [KNOWN_ISSUES.md](KNOWN_ISSUES.md); evidence in `build/app/reports/pass47-auth-acceptance/` (`pass47-final-acceptance-summary.json`).
- **P0 physical authentication:** Isolated `com.phantomsu.acceptance` v75 (current-tree debug build, cert `c5228023…70b8ae`, SHA-256 `b5c3e3e2…a009`, lock preference set only in isolated package) passed: no-credential guidance and `Device credential unavailable.` after Unlock tap; content-protection UI dumps with no app content and locked screencap rc=1/0 bytes vs launcher baseline rc=0/1,401,159 bytes; rotation while locked (rotation=1, restored); process recreation while locked via HOME + `am kill` (PID 17828→18105). No Manager-only defect found; no source/test change. **Blocked, not tested:** credential and biometric success, cancelled/failed/interrupted authentication, automatic relocking after backgrounding, and enrolled-biometric-unavailable behavior; owner prerequisites absent.
- **P1 reliability:** Pass 40 patch and six fixtures match Pass 46 SHA-256; patch applies cleanly, remains unapplied; privileged production diff 0 lines. Three residual limitations remain open and are not accepted (non-atomic marker cleanup; silent successful-activation backup cleanup; dangling-symlink backup reporting). 5,000 ms warning baseline retained (`canConfirm=false`; 1,000 ms grace simulation-only; production UI unwired). B6 originals unchanged and incident diff empty; 03:14:52Z grant attribution unresolved; B6 stays open.
- **P2/B1–B8:** No source change, so no test rerun; Pass 44 full gate remains current (515 tests / 77 suites, 96 required methods once, lint 0/70/9, release + androidTest compile, report checks); verifier and nine tests preserved; Pass 42–44 physical evidence preserved. B1 BLOCKED, B2 BLOCKED, B3 BLOCKED, B4 BLOCKED, B5 PARTIAL, B6 PARTIAL, B7 PARTIAL (locked-state physical checks pass; authenticated flows, physical-finger TalkBack, live privileged handoff and production-artifact observations remain unverified), B8 BLOCKED. Exact owner inputs are in `KNOWN_ISSUES.md` and the Pass 47 B1–B8 matrix. Closed alpha remains BLOCKED.

## Unreleased · Pass 46 — final security and reliability acceptance (closed alpha blocked)

- **Decision:** **BLOCKED; candidate stays internal.** Worktree remains uncommitted on `Release-Candidate` (HEAD `9261009823d5f79ddfe877715ebc650153a78fa3`). Pass 46 froze feature work and the release verifier, finalized the Pass 40 reliability patch review, verified Manager recovery/migration and warning semantics with isolated nonprivileged fixtures, confirmed the device credential prerequisite is still absent, and preserved production state. No application, Android test or native source changed. Installed `com.phantomsu.app` build 74 preserved (versionCode 74, firstInstallTime 2026-12-19 23:03:41, lastUpdateTime 2026-12-23 21:41:36); `com.phantomsu.acceptance` absent; `locksettings get-disabled=true`; fingerprint count 0; credentials unchanged; privileged production diffs empty; Pass 40 patch unapplied with `git apply --check` OK. Matrix in [docs/development/pass39-release-acceptance.md](docs/development/pass39-release-acceptance.md) ([中文](docs/development/pass39-release-acceptance_ZH.md)), [KNOWN_ISSUES.md](KNOWN_ISSUES.md); evidence in `build/app/reports/pass46-final-acceptance/` (`pass46-final-acceptance-summary.json`).
- **P0 findings:** B4 final review complete; patch and six fixtures unchanged (SHA-256 recorded). Residual limitations documented: non-atomic `.abort_msg`/`.injecting` marker cleanup; silent successful-activation backup cleanup failure and possible partial backup on cleanup interruption; restore branch tests `-e` without `-L` for dangling-symlink backup. No new data-loss path found in reviewed scenarios. Focused host recovery/migration/warning/lock tests passed **116 tests / 15 suites, 0 failures/errors/skipped** (fixture verification, not production data). 5,000 ms warning baseline retained; provisional model has `canConfirm=false` in all states; unavailable, conflicting and expired status cannot approve; production UI remains unwired. B6 original evidence hashes unchanged (`ba101f8a…`, `22ea0e29…`; incident diff empty), Pass 45 raw audit context retained, attribution unresolved.
- **P1/P2:** device prerequisites absent for real credential/biometric/cancelled authentication and automatic relock; no credentials changed. Host lock-gate tests pass; Pass 42–44 physical evidence preserved (rotation, process recreation, FLAG_SECURE, shortcuts, TalkBack keyboard path, download cancellation fix); no reproducible Manager-only defect found. Verifier and 9 unit tests preserved and pass; existing metadata confirms debug/local certificate continuity only; local release74 remains debug-signed v2-only versionCode 74 and is rejected. Focused tests plus Python 9+20+5 pass; full host gate not rerun because no relevant source changed (Pass 44 gate current: 515 tests / 77 suites, 96 required methods once, lint 0/70/9, release + androidTest compile, report checks).
- **Remaining owner inputs:** B1 production signing material matching installed cert `c5228023…70b8ae` or approved v3 lineage; B2 compatible production APK + approved data-preserving upgrade; B3 five timed-warning decisions/wiring or narrowed scope; B4 approve/reject/adjust patch items and residual limitations, then patch/rebuild/device check; B5 confirm/accept post-state or authorize before/after synthetic check; B6 independent attribution or explicit residual-risk acceptance; B7 secure lock/biometrics or temporary credential, physical-finger TalkBack, authorized live privileged/production observations; B8 final production-signed artifact, final gate and separate publication approval. Closed alpha remains BLOCKED.

## Unreleased · Pass 45 — production blocker milestone (closed alpha blocked)

- **Decision:** **BLOCKED; candidate stays internal.** Worktree remains uncommitted on `Release-Candidate` (HEAD `9261009823d5f79ddfe877715ebc650153a78fa3`). Pass 45 completed only B1–B8 work needing no owner-held signing key, owner policy decision or credential change. No application, Android test or native source changed; installed `com.phantomsu.app` build 74 preserved (versionCode 74, firstInstallTime 2026-12-19 23:03:41, lastUpdateTime 2026-12-23 21:41:36); credentials/lock unchanged (`locksettings get-disabled true`); privileged production files untouched and Pass 40 patch unapplied with `git apply --check` OK. Matrix in [docs/development/pass39-release-acceptance.md](docs/development/pass39-release-acceptance.md) ([中文](docs/development/pass39-release-acceptance_ZH.md)), [KNOWN_ISSUES.md](KNOWN_ISSUES.md); evidence in `build/app/reports/pass45-blocker-milestone/` (`pass45-blocker-summary.json`).
- **B1/B8 release verifier:** added `tools/verify_release_apk.py` and `tools/test_verify_release_apk.py` (9/9 pass). It requires v2 true on the legacy range and v3 true on the current range, one signer, current certificate equal to expected and equal to installed or in a v3/v3.1 proof-of-rotation lineage, package/ABI/SDK identity, not debuggable, versionCode > installed build 74, and 12 packaged `assets/srm` hashes against in-APK manifest and `srm/prebuilt/android/SHA256SUMS`. Wired into production-signed `.github/workflows/build.yml` (installed anchor `c5228023…70b8ae`, override `vars.INSTALLED_CERT_SHA256`) and unit tests into `manager-checks.yml`. Disposable-key integration passed single v2+v3 and rotated lineage containing installed cert, rejected missing lineage, and rejected debug-signed release74. No production key used or created.
- **B5/B6 read-only device evidence:** module root, six module dirs and `module_configs` currently `0770`/GID `2000`; app uid `10130` denied and shell uid `2000` allowed; 279 module file hashes captured (post-state only; no migration run; B5 stays partial). Retained device `audit.log` (`0139046b…fed5`, 11,135 lines) still contains line 8318; lines 8310–8330 and revoke 8348 captured; raw gap closed, human attribution unresolved, original evidence hashes unchanged (`ba101f8a…`, `22ea0e29…`).
- **Verification and remaining owner inputs:** 9 unit tests, verifier integration pass/fail cases, workflow YAML parse and `git diff --check` pass; no Gradle gate rerun because no app/test/native source changed (Pass 44 gate current: 515 tests / 77 suites, 96 required methods once, lint 0/70/9, release + androidTest compile, report checks, Python 20+5). B1 signing material/approved v3 lineage; B2 compatible production APK + approved data-preserving upgrade; B3 five timed-warning decisions/wiring or narrowed scope; B4 approval of the four Pass 40 review items then patch/rebuild/device check; B5 acceptance/confirmation of current post-state or before/after synthetic check; B6 independent attribution or explicit residual-risk acceptance; B7 secure lock/biometrics or temporary credential, physical-finger TalkBack observations and authorized live privileged/production observations; B8 final production-signed artifact, final gate and separate publication approval. Closed alpha remains BLOCKED.

## Unreleased · Pass 44 — final physical Manager acceptance and cancellation fix (closed alpha blocked)

- **Decision:** **BLOCKED; candidate stays internal.** Worktree remains uncommitted on `Release-Candidate` (HEAD `9261009823d5f79ddfe877715ebc650153a78fa3`). Pass 44 fixed one reproducible Manager-only cancellation defect in production code and added host regression tests; installed `com.phantomsu.app` build 74 was preserved unchanged (versionCode 74, firstInstallTime 2026-12-19 23:03:41, lastUpdateTime 2026-12-23 21:41:36). Isolated pair: pre-fix host APK `f4a6fb73…3734`, fixed host APK `89e06f4de1f4c7a810ca1352baa35a31508f98ad587ae138b6d50add68e28e6c`, test APK `86768b19…8d58`, debug cert `c5228023…70b8ae`. Both isolated packages and device-external files removed; TalkBack uninstalled for user 0 and accessibility restored; no credential, lock setting, privileged file or production data changed; recovery proposal/fixtures preserved unapplied; B6 incident unresolved. Matrix updated in [docs/development/pass39-release-acceptance.md](docs/development/pass39-release-acceptance.md) ([中文](docs/development/pass39-release-acceptance_ZH.md)), [KNOWN_ISSUES.md](KNOWN_ISSUES.md) and [docs/DEVICE_VALIDATION_CHECKLIST.md](docs/DEVICE_VALIDATION_CHECKLIST.md); evidence in `build/app/reports/pass44-device-acceptance/` (`pass44-device-evidence.json`) and `build/app/reports/pass44-final-acceptance-summary.json`.
- **P0 physical Manager checks:** One UI Home long-press popup showed static Superuser/Modules (fallback) + dynamic alpha red and beta blue custom icons; both pinned to home screen with pixel-confirmed red/blue rendering; pinned alpha opened MainActivity shortcut review with no privileged action (limit: popup showed 4 rows only; gamma/delta launcher rendering not observed). Real Samsung TalkBack 13.5.02.8 was installed for user 0, bound, and verified through keyboard navigation: visible accessibility focus highlight moved across Settings controls with SamsungTTS announcements, ENTER toggled/restored a switch, labels/states exposed (limit: ADB-injected taps/swipes bypassed touch exploration; physical finger gestures not verified); TalkBack and accessibility settings restored. Credential/biometric unlock/cancel/relock not tested (secure lock disabled, credentials unchanged); FLAG_SECURE lock gate passed with host screencap 0 bytes. Module failure/retry and self-update loopback progress/failure/cleanup passed.
- **Manager-only defect fixed:** pre-fix stalled cancel waited for read timeout (module cancel failed at 3044 ms with zips=1 and dialog open; self-update cancel failed at 1504 ms with filesLeft=1). Root cause: blocking socket read on `Dispatchers.IO` was not interrupted by coroutine cancellation; response closed only after read returned. Added `PublicHttp.withCancellableResponse` and body-closing `DownloadResponse.close()`, applied to `RepositoryDownloader.fetchText`/`downloadUrl`, `UpdateDownloader.download` and `UpdateChecker.fetch`; added host regression tests in `ModuleUpdateTest` and `ManagerUpdateTest`. Post-fix device: module cancel 112 ms (zips=0), self-update cancel 2 ms (filesLeft=0); failure/retry and progress/failure regressions re-passed.
- **Host gate and limits:** Fresh Pass 44 gate on a clean unpatched tree passed (exit 0, 6m59s, `--no-daemon --max-workers=1 --no-configuration-cache`): 515 tests / 77 suites (0 failures/errors/skipped; +3 regression tests), 96 required methods once, lint 0/70/9 (79 issues), release + androidTest Kotlin compile, current and pass34 report checks PASS, Python 20 + 5 (WSL) PASS. Failed attempts retained: acceptance-copy targetPackage test failure and clean-copy configuration-cache git failure.. B1–B5, B7, B8 remain PARTIALLY RESOLVED; B6 OUTSTANDING; closed alpha BLOCKED. Remaining owner decisions: B1/B2 production signing and compatible release APK, B3 timed-warning decisions/wiring, B4 privileged patch approval/native rebuild, B5 device GID migration, B6 independent attribution or residual-risk acceptance, and secure-lock/biometric setup for real authentication checks.

## Unreleased · Pass 43 — remaining physical Manager acceptance (closed alpha blocked)

- **Decision:** **BLOCKED; candidate stays internal.** Worktree remains uncommitted on `Release-Candidate` (HEAD `9261009823d5f79ddfe877715ebc650153a78fa3`); Pass 43 changed no production or repository test code. The installed `com.phantomsu.app` build 74 was preserved unchanged (versionCode 74, firstInstallTime 2026-12-19 23:03:41, lastUpdateTime 2026-12-23 21:41:36). Physical checks used the isolated nonprivileged `com.phantomsu.acceptance` v75 + `.test` pair (host APK SHA-256 `fe03c6fb…38fc4`, test APK `37f42a1f…2c3b`, debug cert `c5228023…70b8ae`). Both isolated packages, device external files, Windows/WSL temp copies and scan helpers were removed; device settings unchanged; no credential, privileged file or production data changed. Matrix updated in [docs/development/pass39-release-acceptance.md](docs/development/pass39-release-acceptance.md) ([中文](docs/development/pass39-release-acceptance_ZH.md)), [KNOWN_ISSUES.md](KNOWN_ISSUES.md) and [docs/DEVICE_VALIDATION_CHECKLIST.md](docs/DEVICE_VALIDATION_CHECKLIST.md); evidence in `build/app/reports/pass43-device-acceptance/` (`pass43-device-evidence.json`) and `build/app/reports/pass43-final-acceptance-summary.json`.
- **Dynamic launcher shortcuts (synthetic inventory, production `refreshDynamicShortcuts`): 1/1 method pass.** `maxShortcutCountPerActivity=15`, capacity 12; 4 eligible entries of 7 published, disabled/pending-removal/no-webui excluded, stale entry retired; labels and launch intent extras verified; custom PNG and fallback inputs; unavailable inventory no-op; overflow capped at 12. `dumpsys shortcut` showed 4 dynamic + 3 static (7 total) while published, 3 static after the update tests. Launcher-side icon rendering and One UI Home pinning not observed.
- **Update download/cancel/conflict/cleanup (harmless in-memory ZIPs, fake gateway/downloader): 6/6 methods pass.** Review+cancel never handed off and cleaned the archive; double-tap confirm handed off once and cleaned; cancel during gated download removed the partial archive; versionCode conflict at font_scale 2.0 blocked with heading/error semantics and disabled Install, Cancel cleaned; module-id conflict blocked and cleaned; stale selection at Confirm discarded the archive with zero handoffs. Screenshots 1080x2400 captured.
- **Accessibility/authentication and limits:** 2.0 font blocked review heading/error semantics passed on device; TalkBack unavailable (`com.samsung.android.accessibility.talkback` not listed for user 0, `accessibility_enabled=0`); secure lock disabled, real credential/biometric cancellation not tested. No Manager production defect; harness-only pre-run compile fix removed non-public `ShortcutInfo` icon retrieval assertions. Pass 42 fresh host gate remains current (512 tests/77 suites, 96 required methods once, lint 0/70/9, report checks, Python 20+5). B1–B5, B7, B8 remain PARTIALLY RESOLVED; B6 OUTSTANDING; closed alpha BLOCKED.

## Unreleased · Pass 42 — final on-device acceptance pass (closed alpha blocked)

- **Decision:** **BLOCKED; candidate stays internal.** Worktree remains uncommitted on `Release-Candidate` (HEAD `9261009823d5f79ddfe877715ebc650153a78fa3`) with all prior work preserved. The installed `com.phantomsu.app` build 74 was preserved unchanged (base APK SHA-256 `cb8d5023…93bd`, firstInstallTime 2026-12-19 23:03:41, lastUpdateTime 2026-12-23 21:41:36). Physical checks used an isolated nonprivileged `com.phantomsu.acceptance` v75 + `.test` pair built from a disposable copy because installed build 74 lacks shortcut metadata required by the prepared test host. All isolated packages, device temp files, test backups and injected journals were removed; device settings restored exactly; no production data, credential or privileged production file changed. Matrix updated in [docs/development/pass39-release-acceptance.md](docs/development/pass39-release-acceptance.md) ([中文](docs/development/pass39-release-acceptance_ZH.md)), [KNOWN_ISSUES.md](KNOWN_ISSUES.md) and [docs/DEVICE_VALIDATION_CHECKLIST.md](docs/DEVICE_VALIDATION_CHECKLIST.md); evidence in `build/app/reports/pass42-device-acceptance/` (`pass42-device-evidence.json`, `pass42-certificate-facts.json`) and `build/app/reports/pass42-final-acceptance-summary.json`.
- **Signing facts corrected (read-only pull):** installed `com.phantomsu.app` base APK is byte-identical to local debug74 and carries certificate SHA-256 `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae`, `CN=Android Debug`, RSA 2048, v2 true / v1 and v3 false; local release74 (debug-signed), androidTest75 and isolated APKs share this certificate. Pass 41's `77de8d0`/`63a805c9` values were dumpsys strings, not certificate prefixes. Continuity is established for the installed debug build and local debug/test artifacts; production release signing credentials/keystore remain absent and no production v2/v3 release artifact exists.
- **P1 physical Manager acceptance (isolated app):** prepared instrumentation initially 6/7; `ManagerAcceptanceInstrumentedTest.blockedUpdateReviewCannotConfirmAndAnnouncesError` failed because two nodes carry `Installation blocked` (heading label plus error-annotated status line). Fixed the test-only selector to require `SemanticsProperties.Error` in `app/src/androidTest/kotlin/com/srm/manager/ui/ManagerAcceptanceInstrumentedTest.kt`; final 7/7 methods pass. No Manager production defect found; no Manager production code changed. Manual checks passed: cold launch 1206 ms, warm/HOT launch 58 ms, tabs, Back from Settings and Home, rotation, process kill/recreation restoring Settings page, three static shortcuts registered/launched to exact pages, font_scale 2.0 and EN/ZH rendering, real DocumentsUI export/import with appearance-only and manager-only selective restores verified in preferences, and injected interrupted-journal recovery notice/restoration/cleanup. Device limits: real credential/biometric unlock and cancelled authentication not tested (no secure lock; credentials not changed; lock gate no-credential path and content hiding passed via inert instrumentation); TalkBack not tested (`com.samsung.android.accessibility.talkback` installed=false for user 0; secure-setting attempt reverted; accessibility settings restored); live update download/cancel/conflict/temp cleanup and dynamic launcher shortcuts with synthetic module inventory not exercised (inert review dialogs passed physically; stale/duplicate/temp cleanup covered by host tests).
- **P2 warning and recovery:** disposable inert physical timed-warning harness (`PhysicalRiskPromptTest.kt` under reports, not repo/production code) passed 3/3 methods after harness-only rotation fixes (attempts 1–4 logs retained): 0:05→0:03 after simulated 1200 ms delay, expiry, no confirmation control, conflicting deadline late confirmation closed, delayed final result, backgrounding, rotation 2400x1080 and unavailable status. Production warning UI remains unwired. Recovery fixtures fresh: current tree fails module reliability 33/19, interruption 54/33, metadata 39/17, interruption C 26/13; existing module_install 15 cases and soft_reboot 70 checks pass; disposable patched copy only passes 33/0, 57/0, 39/0, 26/0 (155 recovery checks) plus existing 15 cases/70 checks. Privileged patch remains unapplied (`git diff` empty) and applies cleanly.
- **P3 data preservation and audit:** isolated `com.phantomsu.acceptance` v74→v75 in-place upgrade passed: versionCode 74→75, firstInstallTime preserved, lastUpdateTime updated, synthetic file/prefs snapshots identical (`IDENTICAL_DATA_SNAPSHOT`), onboarding not replayed; production `com.phantomsu.app` untouched. Existing audit evidence preserved and hashes unchanged (`71-termux-revoke.txt` `ba101f8a…`, incident record `22ea0e29…`; evidence diff empty); attribution remains unresolved (B6).
- **P4 host gate and B1–B8:** host gate attempt 1 failed with `Gradle build daemon disappeared unexpectedly` during `:app:testDebugUnitTest` (likely memory pressure in 8 GB WSL; orphan worker killed; log `host-gate-attempt1-daemon-crash.log`). Attempt 2 (`:app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin :app:compileDebugAndroidTestKotlin --rerun-tasks --console=plain --no-daemon --max-workers=1`) exited 0 with **BUILD SUCCESSFUL in 19m41s**: 512 JVM/Robolectric tests / 77 suites (0 failures/errors/skipped), 96 required methods once, lint 0 errors / 70 warnings / 9 hints (79 issues); current and `--profile pass34` report checks pass; Python report tests 20 and physical-runner tests 5 (WSL; Windows Python failed only on fake `adb` exec bits). B1 PARTIALLY RESOLVED (debug cert continuity proven; production v2/v3 signing absent); B2 PARTIALLY RESOLVED (isolated synthetic upgrade passed; production upgrade outstanding); B3 PARTIALLY RESOLVED (physical provisional warning passed; owner decisions/wiring outstanding); B4 PARTIALLY RESOLVED (unapplied patch; disposable fixtures pass); B5 PARTIALLY RESOLVED (fixture only; device GID/migration outstanding); B6 OUTSTANDING; B7 PARTIALLY RESOLVED (7/7 prepared methods, manual checks, physical warning and isolated upgrade pass; real credential/TalkBack/live update/dynamic launcher/privileged checks/production artifact remain); B8 PARTIALLY RESOLVED (fresh host gate/report passed; production release build absent). Closed alpha BLOCKED.

## Unreleased · Pass 41 — final release-acceptance engineering pass (closed alpha blocked)

- **Decision:** **BLOCKED; candidate stays internal.** Worktree remains uncommitted on `Release-Candidate` (HEAD `9261009823d5f79ddfe877715ebc650153a78fa3`) with all Pass 37–40 changes preserved. No commit, push, publication, install, device command, credential/signing change or data clear. Release matrix updated in [docs/development/pass39-release-acceptance.md](docs/development/pass39-release-acceptance.md) ([中文](docs/development/pass39-release-acceptance_ZH.md)); fresh summary in `build/app/reports/pass41-final-acceptance-summary.json`.
- **P0 interruption recovery:** new isolated fixtures `srm/tests/interruption_recovery_test.sh` (57 checks: SIGKILL after move-aside/activation/rollback, repeated retries, conflicting recovery directories, content/tree hashes, retained staging) and `srm/tests/test_soft_reboot_interruption.c` (26 checks: PATH-wrapper SIGKILL during metadata restore, repeated termination, conflicting stale temp, retries/hashes). Retained 33-check module and 39-check metadata fixtures unchanged. Current tree: retained 33/19 and 39/17 fail, interruption 54/33 and 26/13 fail; existing `module_install_test.sh` 15 cases and `test_soft_reboot` 70 checks pass. Disposable patched copy only: 33/0, 39/0, 57/0, 26/0, existing 15 cases and 70 checks pass. `docs/development/pass40-reliability-fix-proposal.md` finalized for review; `.patch` still applies cleanly but is NOT applied; `git diff` for `srm/tools/module_install.sh` and `srm/src/soft_reboot.c` is empty pending separate approval.
- **P1 Manager fixes:** `RiskStatusPrompt.kt` keeps late confirmation closed/unconfirmed when conflicting waiting deadlines merge to an earlier deadline; `ModuleUpdate.kt` removes downloaded archives on cancellation at dispatcher/boundary as well as failure; `ManagerApp.kt` verifies fresh installed-enabled detail/versionCode before review and before the single confirm handoff and discards archives on stale/cancel/fail/existing review. Added 3 tests (`RiskPromptTrackerTest` 12, `ModuleUpdateReviewTest` 11, `ModuleUpdateTest` 8 pass). 5,000 ms warning baseline and conservative unavailable/expired/conflicting handling preserved; prepared instrumentation suite unchanged and compile-checked.
- **P2 facts (corrected by Pass 42):** fresh read-only signing check confirms no signing values/keystores, local release/debug/androidTest APKs all debug-signed `c5228023…70b8ae` v2-only. The recorded installed build 74 value `77de8d0…` and CI build 75 value `63a805c9…` were dumpsys strings, not certificate prefixes; Pass 42 read the installed certificate as `c5228023…70b8ae` and established debug continuity. Production continuity remains outstanding. Incident evidence hashes unchanged (`ba101f8a…`, `22ea0e29…`; empty diff). Upgrade requires compatible production signer and data-preserving `adb install -r`; no such artifact exists.
- **P3 host gate / classification:** fresh `:app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin :app:compileDebugAndroidTestKotlin` passed in 8m35s — 512 tests / 77 suites (0 failures/errors/skipped), 96 required methods once, lint 0 errors / 70 warnings / 9 hints (79 issues; prior 62/9; +8 `GradleDependency` advisories on unchanged dependencies), current/pass-34 report checks PASS, `tools/test_report_check.py` 20 and `tools/test_physical_ui_tests.py` 5 pass. B1–B8 classification: B1/B2/B3/B6/B7 outstanding; B4/B5/B8 partially resolved; none fully resolved.

## Unreleased · Pass 39 — release acceptance gate (closed alpha blocked)

- **Closed-alpha decision:** **BLOCKED; candidate stays internal.** The definitive [release-readiness matrix](docs/development/pass39-release-acceptance.md) ([中文](docs/development/pass39-release-acceptance_ZH.md)) separates eight genuine blockers from optional KernelSU-Next parity enhancements. Pass 38's 43-path working tree and all 506 passing tests are preserved; Pass 39 re-ran the tests and release Kotlin compile, then resolved the lint timeout with a fresh `:app:lintDebug` rerun (exit 0, 6m29s, 0 errors / 62 warnings / 9 hints, 71 issues) and refreshed current/pass-34 report checks. It adds release-acceptance docs, certificate metadata, audit investigation and review artifacts only, with no app/test/native change, commit, push, publication, installation, credential replacement or data clear.
- **Review package:** complete pending design documents (EN/ZH, five quoted decisions with alternatives, recommendation, consequence and exact approval), Manager and working-tree diffs, read-only certificate metadata, audit attribution investigation and redacted verification reports are indexed in `build/app/reports/pass39-review/REVIEW_PACKAGE.md`; summary evidence remains in `build/app/reports/pass38-summary.json`, `pass38-archive-summary.json`, `pass39-release-acceptance-summary.json`, `pass39-certificate-metadata.json` and `pass39-audit-attribution.json`.
- **Signing and upgrade requirements:** versionCode at HEAD is 75; phone build 74 signer prefix recorded in Pass 39 as `77de8d0…` and CI build 75 as `63a805c9…` (Pass 42 corrected these were dumpsys strings, not certificate prefixes; installed cert is `c5228023…70b8ae`). Read-only `apksigner` metadata for the last local build 74 APK (`d463e0e5…e5ea557`, 4,484,140 bytes): single `CN=Android Debug` signer (RSA 2048), certificate SHA-256 `c5228023…70b8ae`, v1 false / v2 true / v3 false; it verifies but is debug-signed with versionCode 74 and cannot update the phone. Production release signing config enables v2 and v3; local full metadata and continuity gaps are in `pass39-certificate-metadata.json`. Requirements R1–R8 cover unchanged application identity, versionCode > installed, certificate continuity or approved v3 rotation lineage, v2/v3 verification, canonical asset name, data-preserving `adb install -r` with no uninstall/clear, in-app update gating and credential hygiene. No signing values were present or changed.
- **Host fixtures and blockers:** navigation (9), shortcuts (9), accessibility/large text (53, including 10 large-font cases), update review (26), settings recovery (43) and the timed-warning prototype (25) were verified with isolated, nonprivileged API 33 Robolectric fixtures (fake lock/launcher, fake downloader/local ZIP, sandbox journal/fake snapshots, 2.0 font/semantics); no real device, credentials, TalkBack, document provider or process loss. Genuine blockers B1–B8: signing continuity, data-preserving upgrade, timed-warning decision/scope (5,000 ms baseline retained; 1,000 ms grace provisional only; production unchanged), provider rollback, directory migration, historical audit attribution (line 8318 uses a kernel peer client PID on the Unix socket; the Manager gateway produces the same `via=root-delegation` line; raw local capture lacks line 8318; original evidence unmodified), physical acceptance and final release-candidate build/gate. Optional parity items are excluded from the alpha gate.

## Unreleased · Pass 38 — independent Manager verification and pending design

- **Pending timed-warning design and model (P0):** Manager-only fake-clock `RiskPromptTracker` and localized `RiskStatusPromptDialog` distinguish the open response window from the final outcome, keep the 5,000 ms baseline deadline, expose "window closed" without claiming a final expiry, and show unavailable for stale scans, prior sessions, missing fields, invalid deadlines and malformed records. A first frame at 1,200 ms leaves 3,800 ms (shown as `0:03`) and records 1,200 ms lost; no frame closes the window at 5,000 ms. A 1,000 ms render-grace model is simulated separately only (6,000 ms maximum total wait, no grace without a frame); render acknowledgement is never consent. The exact half-open boundary `[start, deadline)` accepts 4,999 ms and rejects 5,000/5,001 ms; an on-time confirmation at 4,900 ms delivered at 5,400 ms is preserved, with completion shown only when the result establishes it. The UI is not wired to production repository/controller/screens, keeps no confirm control for blocked/unknown states and leaves the production status contract, privileged execution, access policy, kernel and injection unchanged. Design approval is not recorded. Simulated rendering, live delivery, CLI timing and physical confirmation remain four separate evidence rows; concurrent live reads remain unverified unless separately measured.
- **Independent Manager fixes/tests:** shared update-review dialog tests cover fake download origin, unknown vs numeric versions, ID/code mismatch, equal/older archives, retry, cancellation, recreation, stale selection and double taps, with review/handoff/temp-file counts and archive cleanup; launcher tests cover merged manifest, cold/`onNewIntent` delivery, lock/cancel/rotation/Back/duplicates, dynamic shortcut capacity/retirement/pins/unavailable service and power-menu review; recovery/provider tests cover one recovery, retained settings, accurate EN/ZH corrupt-journal text at 2.0 font without automatic retry, and disconnected/stale provider displays. Dialog accessibility semantics added.
- **Upstream evidence corrected:** v3.4.2 `SuperUser.kt` 177–184 routes to `AppProfileScreenDestination(app)`; `AppProfile.kt` 199–235 is general Manager UI with embedded Default/Template/Custom choices. Effective enforcement is recorded separately (unsupported); consolidated screens are compared by tasks/outcomes before counting gaps.
- **Evidence and gate (P2):** before additions, a local baseline discovered 453 tests in 69 suites and 19 Python checks passed (one concurrent baseline run had a transient `LocalizationTest` failure from editing EN strings before ZH strings; not used as PASS). Final local host checks: 506 JVM/Robolectric tests in 77 suites (0 failures/errors/skips), lint 0 errors / 70 warnings / 9 hints (CI historical 0/71/9 separate), `:app:compileReleaseKotlin` passes; report checker current 506/77/96 methods once, `--profile pass34` passes the current report as a subset, synthetic historical 403/62/56 report accepted by pass34 and rejected by current; Python tests 20 pass. Internal only: no commit, push, APK, publication or phone change.

## Historical pass 37 — Manager parity fixes and report gate

- **Risk warnings (P0):** Manager shows the actual scanner switch (enabled/disabled/unknown) in Settings and in local, catalog and remote-update reviews; structural review never labels an unscanned package safe. Final outcomes distinguish complete, confirmed complete, blocked, expired and failed, with risk markers taking precedence over exit 0. The live timed prompt/remaining-time gap stays open pending design approval for a cross-layer status contract ([proposal](docs/development/pass37-risk-status-design.md)).
- **Downloaded updates (P0):** remote updates get their own localized source label and source host; review compares installed, advertised and archive numeric version codes, keeps missing codes unknown, blocks module-ID mismatch and advertised/archive code conflict, and never calls equal or older archives an upgrade. Update checks distinguish available, up to date, metadata unavailable, malformed and transport failure; recoverable failures offer retry; download cancellation and failure clean up temp files; stale selections discard downloads; one review and at most one confirmed handoff.
- **Launcher and navigation (P1):** static Superuser/Modules/Settings shortcuts use upstream action names through `MainActivity` and `PhantomSuApp` after `ManagerLockGate`; cold/warm launches, Back, rotation, cancelled unlock and duplicate intents only select a page and never run an action. Pinned Action/WebUI shortcuts are preserved; dynamic module WebUI shortcuts reserve three static slots, retire stale managed entries, leave user pins intact and gate stale icon callbacks with custom icon fallback. Home power menu links to the existing Diagnostics soft-restart review with availability; Android userspace reboot remains separate and kernel installation is unchanged.
- **Coverage and docs (P2):** report gate keeps the 403-test/62-suite archive profile (`--profile pass34`), raises current minimums to 453 tests in 69 suites and requires 68 named methods (existing 56 plus representative audit export, module update, package review, risk feedback, launcher navigation and dynamic shortcut tests) exactly once; Python report tests pass 19. Updated parity matrix, device checklist, known issues and changelog with host/device/unsupported/unverified separation.
- **Verification and limits:** local 453 JVM/Robolectric tests in 69 suites (0 failures/errors/skips), lint 0 errors / 70 warnings / 9 hints, `:app:compileReleaseKotlin` passes; native untouched. Internal only: no commit, push, APK, publication or phone change. Production signing, data-preserving upgrade, physical Volume Down/CLI timing, One UI Home, TalkBack and real credential checks remain open.

## Unreleased · Pass 36 — module install risk gate and parity-gap assessment

- **Parity-gap assessment:** of the six remaining KernelSU-Next gaps, the `ksud module risk` rule engine and Manager screen shortcuts are userspace-closable. `ksud profile` enforcement, `ksud sepolicy` live patching and `ksud feature` kernel flags need kernel UAPI or exec hooks; Android users 1+ needs multi-user backend/app support and the backend rejects `userId != 0`. Pass 36 implements the risk engine; screen shortcuts remain a userspace follow-up.
- **Install-time risk detection:** `srmd` scans ZIP installs from the Manager and `ksud module install` with the bundled KernelSU-Next catalog (hash `2606fd6d…`, 6 rules, 11 patterns). High/Extreme rules block; Low/Medium rules pause and require Volume Down within 5 seconds through the root executor, otherwise the install stops. Scan failures fail closed and decisions are audited.
- **Risk setting:** `ksud module risk enable|disable|status` works in the compiled `ksud` and `/data/adb/ksud` wrapper and stores `true`/`false` in `<config_root>/internal.ksud.risk/persist/risk.enabled`; missing or unreadable means enabled.
- **Limits:** ASCII-only matching (no Unicode NFKC), bundled catalog only (no remote `risk.json` refresh), ZIP64/encrypted/unsupported compression/>4096 entries/>8 MiB per file/>256 MiB total fail closed, directory installs are not scanned, and Manager/CLI output is not streamed so the pause prompt appears only after the install call returns. Physical Volume Down confirmation and the root-copy fallback were not device-tested.
- **Verification:** `make -C srm test-c` passes (`test_risk` 88 checks, `test_ksud` 95, `test_srm` 194, `test_selinux_stage` 100, `test_bpf_diag` 29, `test_zygisk` 171, `test_soft_reboot` 65, `module_install_test ok`, `integration ok`). No Kotlin changed; last JVM/Robolectric reports remain 438 tests in 66 suites and lint 0/70/9. Rebuilt prebuilts and `:app:assembleRelease -PallowDebugSignedRelease=true` produced `build/app/outputs/apk/release/PhantomSU-v0.1(74)-arm64-v8a-release.apk` (4,484,140 bytes, SHA-256 `d463e0e5…e5ea557`, v2-signed, `CN=Android Debug`, cert `c5228023…70b8ae`), not installed on the S20+.

## Unreleased · Pass 35 — KernelSU-Next Jailbreak Mode parity batch

- **Module icons and updates:** `module.prop` `actionIcon` and `webuiIcon` resolve to regular files inside the module directory and reach module cards, shortcut pinning and WebUI `moduleInfo()`. `updateJson` is checked with bounded public-HTTPS transfers, shows release notes before review, and installs through the same package review and install path; updates are never applied without confirmation.
- **Metamodules and module config:** one metamodule may be installed at a time; removing a regular module runs the active metamodule's `metauninstall.sh`; Zygisk installs preserve `module.prop.orig`. `ksud module config get|set|list|delete|clear` supports persistent and temporary values, `--stdin`, `--internal` and the 32-entry/key/value limits.
- **Soft restart and WebUI:** scoped PhantomSU soft restart (Manager Diagnostics, `srm soft-reboot`, `ksud soft-reboot`) reloads module stages and replaces module services without restarting Android, Zygote, `system_server` or the root session. Module WebUI JavaScript adds `createShortcut()` and streamed `fileOutputStream()`.
- **32-bit Zygisk:** `libexecshim32.so` (armv7) replaces the 64-bit preload only for 32-bit ELF execs; verified on the S20+ with a live 32-bit app and a controlled Zygisk stop/start.
- **Verification and limits:** `make -C srm test-c` passes; local JVM/Robolectric reports show 438 tests in 66 suites (0 failures/errors/skipped) and lint 0 errors / 70 warnings / 9 hints; `:app:compileReleaseKotlin` passes; `:app:assembleRelease -PallowDebugSignedRelease=true` passes and produces `build/app/outputs/apk/release/PhantomSU-v0.1(74)-arm64-v8a-release.apk` (4,473,472 bytes, SHA-256 `9f7568a7…971eb8`), APK Signature Scheme v2 signed with one `CN=Android Debug` signer (`c5228023…70b8ae`). Production signing keys are absent, the installed build 74 has a different signer, and the new Manager UI was not installed or clicked on the device.

For the earlier uncommitted work and open gates, see [KNOWN_ISSUES.md](KNOWN_ISSUES.md) and [docs/PARITY_MATRIX.md](docs/PARITY_MATRIX.md).

## Unreleased · Passes 21–32

- **Diagnostics** now omits recent audit entries by default. An optional switch includes up to 50 entries for one preview. The report filters configuration and dependency fields and masks additional quoted values and authorization headers.
- **Manager lock** handles cancellation, late callbacks, repeated stops and a stop at clock zero. Short layouts scroll and expose error feedback to accessibility services.
- **Settings restore** checks the recovery journal, protects pending recovery, detects changes after preview and leaves empty imports unselected. Document operations run off the UI thread.
- **Shortcuts and tests** gained accessible controls, stronger retry checks and a physical runner limited to the verified, installed test pair. The isolated fixture passed two methods. Current full Manager acceptance remains open.

For the limits of each result, see [pass 25](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass25.md), [pass 29](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass29.md), [pass 31](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass31.md) and [pass 32](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass32.md). No public release is recorded here.

## Pass 20 — Clean-copy reproducibility and Android journey verification (2026-12-23)

- **Reproducibility:** a disposable source copy without build outputs reproduces 57 suites / 356 tests, 0 failures, lint 0 errors/69 warnings, and `compileReleaseKotlin`. Configuration cache fails on a non-git copy due to `gitVersionCode`; documented.
- **Compose regression:** added `ShortcutRetryComposeTest.lateCallbackForDismissedAttemptDoesNotAffectReopenedAttempt` (late callback after dismissal ignored; reopened attempt keeps its own identity/target; no extra dispatch or success). Three original named tests still pass.
- **CI:** workflows inspected; aggregate logic matches the local truth table. Fixture is absent on `main`; runner verification blocked on authorization. No commit/push/dispatch.
- **Android journey:** blocked on this host (no API 33 image, no adb, no AVD, no device authorization). Compose behavior established only under Robolectric API 33.
- **Evidence:** clean-copy manifest, test XML and lint XML saved under `pass20/`. Candidate stays internal.

## Pass 19 — Restore Compose test and prove CI failure handling (2026-12-23)

- **Compose tests:** fixed `ui-test-manifest` scope to `debugImplementation`; host smoke and two retry tests pass (355 tests/57 suites). Dialog gained `initialSession` injection; pass-17 eligibility helper unchanged.
- **CI matrix:** 16 combinations validated locally; only all-success passes; missing/skipped/cancelled fail. Real runner run unavailable.
- **Lint/build:** 0 errors/69 warnings; `compileReleaseKotlin` passes; assemble blocked by missing NDK/Rust. No new APK.
- **Evidence:** test XML, merged manifest, lint XML saved under `pass19/`.

## Pass 18 — Manager verification and remaining test gaps (2026-12-22)

- **CI:** validated workflow wiring, step IDs, aggregate raw-outcome gate and strict uploads; ran synthetic gate locally. Fixture remains dispatch-only.
- **Compose tests:** added `ui-test-junit4` and `ui-test-manifest` 1.12.1 dependencies. A Robolectric-hosted Compose test is blocked by activity resolution; shared eligibility logic stays unit-tested (352 tests).
- **Lint:** base 67 vs changed 69 warnings; the +2 are `GradleDependency` from the new Compose test dependencies. No source-warning regression.
- **Build:** tests 352/55 pass, lint 0 errors, `compileReleaseKotlin` passes. Full optimized assemble blocked by missing NDK/Rust (CI uses ONDK r30.1). No new APK.
- **Device/recovery/signing:** unchanged and open. Candidate stays internal.

## Pass 17 — CI aggregate failure path and async Pin again fix (2026-12-22)

- **Shortcut feedback:** removed the separate `retryShortcutId` flag. `Pin again` label and forced retry now derive from one function, `shortcutPinRetryEligible`, using the settled phase and the exact current shortcut id. Asynchronous transitions into `ALREADY_PINNED` now arm the next explicit retry. 352 Manager tests in 55 suites pass (was 350).
- **CI:** `manager-checks.yml` now defers the aggregate failure decision until SRM, JVM, lint and release Kotlin compilation all finish. Uploads require files. A disposable fixture workflow exercises the failure path.
- **Evidence:** added `FINDINGS-pass17.md` with the artifact identity table, build-size reconciliation notes and QA gate status. Original pass-16 measurements preserved.
- **Open:** Compose UI tests still blocked by missing dependencies; directory migration, device tests, signing, recovery and consent gates remain open. Build stays internal.

## Pass 16 — CI reconciliation and shortcut lookup state (2026-12-22)

- **CI:** job `157843952030` reported the SRM M5 teardown at 465 ms against a
  500 ms precondition while the second request stayed 5 ms. Local reproduction
  passed at 824 ms. The assertion was not weakened. The Manager workflow now
  lets JVM tests, lint and report uploads continue when the SRM family fails,
  while a final step keeps the SRM result mandatory.
- **Directory access:** source uses mode `0770` with GID 2000. Existing phone
  directories remain `0737`; migration is still open.
- **Shortcut feedback:** publisher lookup now reports present, absent or
  unknown. Forced retry uses one callback and timeout outcome rule. Selection
  changes reset stale feedback. 350 Manager tests in 55 suites pass.
- **Build:** build 46,
  `PhantomSU-v0.1(46)-arm64-v8a-release.apk`, 4,408,911 bytes, SHA-256
  `2c0e6111cd9a54fc5f618c0e1fed6b9fe504266bdfe6b76d78205ebd2be6f4ce`,
  internal debug signer. Lint 0 errors/61 warnings.

## Unreleased (Release-Candidate working tree on `248e25b`; pass 14 uncommitted)

### P1 — Shortcut pin callback result-code fix and pass-14 verification (fourteenth pass, 2026-12-22)

- **Shortcut pin callback:** `ShortcutPinReceiver` passes the raw broadcast
  result code; `acceptPinCallback` accepts standard `RESULT_OK` (-1) and the
  observed Samsung One UI approval code 0 only for the expected action and a
  registered, nonblank attempt. Consumption stays one-time; unknown, blank,
  stale and wrong-action deliveries are ignored; the receiver stays
  `exported=false`. `ManagerShortcutsTest` now has 14 tests.
- **Verification:** patched build 45 (`PhantomSU-v0.1(45)-arm64-v8a-release.apk`,
  4,406,991 bytes, SHA-256
  `889dc2b640ccf2ae7318c8cba4e6b568c241cd8c80e7f722441d4ac6fd672477`,
  debug signer `c5228023...`) built with `BUILD SUCCESSFUL in 20m 30s`, exit 0;
  349 tests in 55 suites, 0 failures/errors/skipped; lint 0 errors/61 warnings/
  9 hints; `:verifyS20Payload` passed. Device: fresh Cancel settled neutral,
  Retry Pin showed "Shortcut pinned." with one code-0 callback; WebUI session
  renewal, Shizuku recovery, theme persistence and cleanup checked. The
  accompanying patch file was absent; edits were reconciled manually.
- **Open:** module directory mode `0737` gives other read/list to all local uids
  (isolated fixture confirmed; independent release blocker, not changed on
  phone); repeat prompt Cancel/Back on an already-pinned shortcut still
  delivers a Samsung code-0 callback and shows pinned; production signing,
  provider metadata recovery/rollback and historical grant attribution remain
  open. Evidence: `FINDINGS-pass14.md`.

## Historical Unreleased (Release-Candidate working tree, based on `b844628`; eleventh pass uncommitted)

### P0/P1 — Manager shortcuts, shared package review, consent journal blocking and clean native candidate (eleventh pass, 2026-12-21)

- **Manager shortcuts:** new shortcut contract and pin coordinator; optional app
  icon; pinned-shortcut receiver `exported=false`; availability rechecks
  service, module error, live session, actor UID, module present/enabled/not
  remove-pending and feature flag; launcher launch has no privileged effect and
  opens an explicit review dialog. Tests: `ManagerShortcutsTest` (6).
- **Shared package review:** common local/catalog `PackageReview` model and
  dialog with structural ZIP validation, root `module.prop` parse, SHA-256,
  version change, catalog ID match, digest/provenance and risk/unknown/blocking
  reasons. Local picker and catalog download both require review and explicit
  confirm; cancel paths clean pending state. Tests: `PackageReviewTest` (6).
- **Consent journal:** record commits synchronously before dispatch; failed
  record blocks the backend call and reports an error; first callback settles
  once; duplicate callbacks are ignored; journal-update failure is reported;
  unknown results never replay. Tests: `ConsentObservabilityTest` (4).
- **Recovery/audit/catalog tests:** added interruption/failed clear/retry and
  duplicate/unknown coverage; total host tests now 323 in 52 suites.
- **Clean candidate:** clean WSL native release build with NDK 27.2 and R8;
  candidate `394d4938...` (4,223,595 bytes, debug signer `c5228023...`, matches
  installed build 37 debug key). Manifest receiver name fixed after lint
  `MissingClass`. Lint offline 0 errors, 36 warnings, 8 hints (6 dependency/version
  warnings not evaluated offline). Not installed, not production-signed.
- **Still open:** production signing, isolated upgrade/device runtime, Compose
  UI tests, TalkBack/accessibility/dark/large-text runtime, provider metadata
  recovery, 03:14:52Z incident attribution, CI run for this tree.

### P0/P1 — Consent, update contract, recovery and parity work (tenth pass, 2026-12-21, historical)

- **Consent integrity and audit:** unified explicit review dialog for grant,
  approve/deny, revoke, undeny and timed/once/permanent decisions; revalidates
  package, UID, user 0, actor, session, pending request and existing-rule guards;
  120-second pending expiry; synchronous double-tap lock; non-sensitive
  operation-ID decision journal; audit separates policy changes from system
  bookkeeping and shows coverage/truncation/unknown correlation. Historical
  03:14:52Z Termux grant remains unresolved and is documented in
  `rootmgr/evidence/phantom/psu-rc-2026-12-21/INCIDENT-termux-grant-2026-12-21.md`;
  it is not attributed to Cancel. Backend still lacks operation-ID correlation.
- **Build/update contract:** canonical `PhantomSU-arm64-v8a-release.apk` in
  `gradle.properties`, CI staging and Manager selection; exact-name/digest/ABI/
  package/version/signer gates; GitHub JSON/tag versionCode handling, explicit
  prerelease channel, opt-in rate-limited launch check, 404 vs empty releases.
  Contract tests cover exact CI output, wrong ABI/package/signer/version code,
  ambiguity, missing digest, cancellation/incomplete download and installer
  review handoff.
- **Release/recovery:** added missing lint-report-model/task dependency on
  `prepareSrmHarnessAssets`; reproduced the R8 missing commons-compress optional
  zstd/xz classes and added four narrow `-dontwarn` rules. Host debug-signed
  optimized smoke APK built: `PhantomSU-v0.1(38)-arm64-v8a-release.apk`,
  4,204,259 bytes, sha256 `b691d333511a7903eebbd21757338985e5f0ad78c4902b00bad6d5aba29b1a65`,
  v2 signature verified, debug signer `37a33801...`, native tasks excluded.
  Not production-signed, not installed. Added durable backup recovery journal
  with atomic snapshot and restart rollback tests, plus non-release CI smoke job.
- **P1 differences:** template provenance/version/last-refresh, supported-field
  summary, intended-vs-effective comparison, conflict-retaining read-only remote
  refresh and offline cache; module size ascending/descending and measured vs
  unknown counts; distinct soft-restart unavailable reasons including
  `NOT_IMPLEMENTED`; README/README_ZH/KNOWN_ISSUES/SECURITY/RECOVERY/
  SUPPORTED_DEVICES/checklist/parity matrix updated.
- **Checks:** host `make -C srm test-c` passed (165+67+100+29+171 checks plus
  policy and integration). Final Gradle command
  `:app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin :verifyS20Payload`
  BUILD SUCCESSFUL (4m11s): 302 tests in 49 suites, 0 failures/errors/skipped;
  lint 0 errors/41 warnings/8 hints (+6 warnings vs pass 8, mostly `UseKtx` style
  warnings in new code); payload check passed. Native build tasks were excluded
  on Windows and a placeholder NDK configuration path was supplied; clean
  NDK/Rust rebuild remains blocked. No commit/push and no device install or new
  screenshots this pass; existing screenshots under
  `rootmgr/evidence/phantom/psu-rc-2026-12-21/` remain prior-pass evidence.

### P0 — Metamount stage verified in `u:r:su:s0` (ninth pass, 2026-12-21)

- No code or artifact change. Tested the production `boot_hook.sh metamount`
  stage with an isolated probe metamodule in a fake ADB tree. The stage, the
  probe script and its child all reported `uid=0 ctx=u:r:su:s0` in both zygote
  mount namespaces (`pid=15748` and `pid=15749`), `ok=2 failed=0`, root marker
  `0:0`. `srmd` remains pass-8 artifact `0078f14c...`.
- Grants and policy unchanged (`policy.conf` `56dfe6a8...`, three rules;
  loaded/saved policy `adc10cc7...`); no reboot. Probe tree, marker and helper
  command files were removed; six original modules remain. Evidence
  `FINDINGS-pass9.md`, transcript `98`.

### P0 — Boot-stage module scripts enter permissive `u:r:su:s0` (eighth pass, 2026-12-21)

- Decision: KernelSU-Next runs its boot stages as `u:r:su:s0`, so module boot
  scripts should too. `srmd.c` `run_boot_stage()` now uses
  `spawn_capture_ex(..., as_su=1)` for `late-load`, `metamount`, `post-mount`,
  `service` and `boot-completed`; the setup-only `prepare` stage stays in
  `u:r:shell:s0`. Admin `srm` shells also stay in `u:r:shell:s0`.
- Device: production `boot_hook.sh` stages with an isolated probe module showed
  `STAGE_BEGIN`, `BOOT_SCRIPT` parent and child all `uid=0 ctx=u:r:su:s0`; the
  root marker was `0:0`. `srmd` startup prepare stayed `u:r:shell:s0` and exited
  0. Policy file SHA-256 `56dfe6a8...` and loaded/saved policy `adc10cc7...`
  were unchanged; no grants and no reboot. Probe files removed; six original
  modules remain. Evidence `FINDINGS-pass8.md`, transcript `97`.
- Final artifact `0078f14c2677e9108e66ff3c970663ae1880b4cfcb8815c84b504b5e88d80c7e`
  (26,397,442 bytes) installed. Final Gradle check: BUILD SUCCESSFUL in 4m26s,
  283 tests in 47 suites, lint 0 errors/35 warnings/8 hints,
  `:verifyS20Payload` passed; host `make test-c` passed. Open items are
  unchanged.

### P0 — Module actions enter permissive `u:r:su:s0` (seventh pass, 2026-12-21)

- `srm/src/srmd.c`: added `spawn_capture_ex(..., as_su)`. `run_boot_action()`
  now uses `as_su=1`, so the on-demand `boot_hook.sh action` stage and
  `action.sh` run through `JB_OP=su_exec` in permissive `u:r:su:s0`. Other boot
  stages and admin `srm` shells stay in `u:r:shell:s0`.
- Device: temporary probe module action reported `STAGE_BEGIN`, action parent,
  and action child all `u:r:su:s0`; action exited 0 and created a `0:0` file.
  Grant file and policy were unchanged: `policy.conf` SHA-256 `56dfe6a8...`
  before and after, same three rules; `jailbreak status` kept `policy_sha`
  `adc10cc7...`; no reboot. Probe module and test files were removed. Evidence
  `FINDINGS-pass7.md`, transcript `96`.
- Final artifact `915a16b91df26d0be9b9b80d93a19ad21050dac0450a9ca8a62344a87bfbf2d3`
  (26,397,440 bytes) installed. Final Gradle check: BUILD SUCCESSFUL in 4m19s,
  283 tests in 47 suites, lint 0 errors/35 warnings/8 hints,
  `:verifyS20Payload` passed; host `make test-c` passed. Open items are
  unchanged.

### P0 — App-facing `su` enters permissive `u:r:su:s0` (sixth pass, 2026-12-21)

- `srm/src/jailbreak_helper.c`: added quiet `JB_OP=su_exec`. It enters
  `u:r:su:s0` (direct `setcon`, fallback `adbd` then `su`), verifies
  `/proc/self/attr/current`, unsets `LD_PRELOAD`, and execs `/system/bin/sh -c`
  with `JB_CMD`; `JB_QUIET=1` keeps command output clean.
- `srm/src/srmd.c`: app-facing `su` shell sessions (`app_peer`) run commands
  through `/system/bin/true` with the helper and the existing exec-shim wrapper.
  Boot, module-action and admin `srm` shells stay in `u:r:shell:s0`.
- Device: real Termux `su cat /proc/self/attr/current` and `su -c id` report
  `u:r:su:s0`; a child shell inherited `u:r:su:s0`, root file writes and module
  listing still work, and output has no helper logs. `su` was already
  permissive in the live policy (bit 1420); no policy change or reboot. Evidence
  `FINDINGS-pass6.md`, screenshots `93`-`95`, transcript `95`.
- Final artifact `847b24b2c8f03afbf90e7aad7503c9a4d9dbeda18f41d5c09d0672aced944ca7`
  (26,397,440 bytes) installed. Final Gradle check: BUILD SUCCESSFUL in 6m3s,
  283 tests in 47 suites, lint 0 errors/35 warnings/8 hints,
  `:verifyS20Payload` passed; host `make test-c` passed. Open items are
  unchanged.

### P0 — Termux root and effective permissive SELinux (fifth pass, 2026-12-21)

- `srm/src/jailbreak_policy.h` / `.c`: effective-permissive policy now sets all
  concrete `untrusted_app` targetSdk domains (`untrusted_app_25`, `_27`, `_29`,
  `_30`, plus `untrusted_app`), alongside `shell`, `su`, `adbd`, `zygote` and
  `system_server` (10 required names). `srmd.c` validates all ten;
  `policy-generate` broadens an already-modified live policy when required
  domains are missing, and `activate` revalidates a saved policy and regenerates
  on a required-domain mismatch. Host policy hash is now `82ecf081...`.
- `srm/src/proto.c` / `su.c`: the TCP app-facing `su` shell request now carries
  and strips `P<pid>`, uses a plain TCP send, prints the daemon's escaped `out=`
  result and returns its exit code. This closes the `missing_pid` denial after
  Termux was granted and makes `su -c id` print real output.
- Device: saved policy SHA-256 `adc10cc7...`; live libsepol check reports
  `permissive_count=10` including `untrusted_app_27` (bit 1447) while SELinux
  stays `Enforcing`. Termux allow rule `uid 10414 pkg com.termux allow` was
  written at `05:51:31Z` via root delegation. Real Termux `su -c id` returns
  `uid=0(root) ... context=u:r:shell:s0`; `su whoami`, `su touch` (file owned
  by 0:0), `su ls /data/adb/modules` and `su cat` of `policy.conf` all succeed.
  Evidence `FINDINGS-pass5.md`, screenshots `89`-`91`, transcript `92`.
- Final artifact `35ba8858739e491e9eb81cfbcca2549fe192e9d5e04328d38adb24b4f91c7690`
  (26,397,441 bytes) installed over the previous build. Final Gradle check:
  BUILD SUCCESSFUL, 283 tests in 47 suites, lint 0 errors/35 warnings/8 hints,
  `:verifyS20Payload` passed; host `make test-c` passed. The module-install
  `module.prop.orig` gap, Zygisk supervisor path and historical 03:14:52Z grant
  attribution remain open.

### P0 — Termux app-facing su reachability (fourth pass, 2026-12-21)

- `srm/src/srmd.c`: added `zygisk_remount_overlay()` after confirmed Zygisk
  Next restart and in the supervisor when the `zygote64` PID changes; start now
  requires `overlay=on` and `app_su=on`. `device_integration.sh` asserts both.
  Rebuilt `srmd` (`21679988...`) and updated its checksum.
- `ManagerRepository.kt`: the Manager cold-start line now passes `--tcp 0`, so
  `srmd` uses the existing loopback TCP transport. This removes the SELinux
  unix-socket denial for Termux (`untrusted_app_27`) without changing SELinux
  or authorization policy. `ManagerRepositoryStartTest.kt` asserts the flag.
- Device: on the fourth artifact (`4a765a48...`, 26,205,432 bytes), Manager
  started `srmd` PID 11070 at `tcp=127.0.0.1:33557`. Termux `su -v` prints
  `PhantomSU su 1.0 (SRM1)`; `su -c id` now reaches `srmd` and creates a
  pending request instead of failing with `Permission denied`. No Termux allow
  rule exists, so the request times out; no grant or policy change was made.
  Real Termux root result remains open. 283 tests in 47 suites passed; lint 35
  warnings, 0 errors; assembly and `:verifyS20Payload` passed.
- Fresh Zygisk Next start verified on the same artifact: stop then start
  restarted Zygote from PID 22466 to 15748, remounted the overlay in the new
  namespace (`overlay=on app_su=on`, start detail `overlay restored
  app_su=on`), and real Termux `su -v` succeeded. The first attempt exposed an
  install gap: SRM's manual module install did not create Zygisk Next's
  `module.prop.orig`; after restoring the original prop from the bundled ZIP
  and adding `module.prop.orig`, fresh start worked. Policy stayed at two
  rules; no Termux grant was made. Evidence `88-zygisk-fresh-start.txt`.

### P0 — Termux investigation, status separation and consent (third pass, 2026-12-21)

- Added `AuthorizationStatus.kt`: Superuser cards and the Details dialog now
  show saved policy (`Allowed by policy` / `Denied by policy`) separately from
  observed app outcome (`Access unverified`, or `Denied for that recorded
  request` only when a matching denial follows the latest decision). Added a
  shared-UID scope notice and an app-facing `su` warning from the existing
  `jailbreak status` result (`app_su`).
- Added `AuthorizationConsent.kt`: one reviewed pending selection; confirmation
  validates service, live session, supported UID, package identity, current
  shared-UID scope and existing policy before one write. Stale confirmations are
  rejected. Fake-backend tests prove zero writes for non-confirming actions and
  exactly one matching decision for deliberate confirmation, for shared-UID and
  single-package controls.
- Picker review and card text disclose that provider root checks are per UID and
  affect every package sharing the UID; the saved rule names the selected
  package and no package-isolation claim is made. Manager reconnect skips a
  self-grant when an allow rule already exists.
- Termux P0 findings on SM-G986U1: `com.termux 0.118.3` (uid 10414, shared with
  `com.termux.gui`) reports the wrapper message because `jailbreak overlay=off
  app_su=off` and no candidate app-facing `su` path exists; no Termux rule or
  audit request is present. Termux compatibility remains **open** pending a
  real Termux root result on the target build. The historical 03:14:52Z grant
  remains unattributed and a release blocker.
- Device verification on final artifact
  `c1730d287002978bb8a1c5f0b85adf5307da24f4501ddb55637e88ee9e781efc`
  (25,981,838 bytes): 283 unit tests in 47 suites passed, lint 35 warnings and
  0 errors, assembly and `:verifyS20Payload` passed; 24-combination
  navigation/font matrix passed label checks; picker checked at 2.0 with the
  keyboard open; policy file unchanged and zero new authorization decision
  audit operations.

### P0 — Stabilization pass (2026-12-21)

- Superuser app picker now discovers eligible user-0 packages even when they
  share a UID with another package (this hid Termux). It keeps separate rows
  per package, warns about shared-UID siblings, shows package and UID, searches
  display name, package and UID case-insensitively, exposes active filters with
  one-tap reset, falls back to package name and a generic icon, handles
  loading/failure/no-eligible/no-match states, and refreshes on resume and
  package changes. The picker and review flow do not write policy unless the
  user confirms Allow.
- Update check runs network calls off the main thread and distinguishes DNS,
  timeout, TLS, invalid endpoint, rate limit, missing release, server error,
  malformed metadata and offline states.
- Floating and Standard navigation and Home count cards adapt at large font
  scales so labels are not clipped and `Superusers` does not wrap.
- Onboarding acknowledgment is versioned; legacy `seen=true` counts as version 1
  and is not shown again after upgrade. Acknowledgment is committed synchronously.
- Verification on the final debug artifact: 268 unit tests in 44 suites pass,
  lint reports 35 warnings and 0 errors, assembly and `:verifyS20Payload` pass.

### P0 — Release integrity, stability and protection

- Release builds now fail unless complete release signing credentials are present.
  Temporary CI test releases require the explicit `-PallowDebugSignedRelease=true`
  flag; debug builds always use the debug key. Release workflow passes the opt-in
  only when release secrets are absent.
- Shell execution through Shizuku now drains stdout and stderr concurrently,
  applies a 180-second timeout, destroys timed-out or cancelled processes, and
  returns a clear timeout exit code. Operations can be cancelled from Manager
  feedback.
- Busy operations now report why an action was rejected instead of silently
  dropping it.
- Manager lock adds `FLAG_SECURE` while active, cancels the biometric prompt when
  backgrounded or disposed, and preserves existing window flags on exit.
- Settings backup and restore add schema/integrity validation, SAF export/import,
  preview, differences, selective sections, confirmation, cancellation and
  rollback. Credentials, sessions, tokens, authorizations and module inventory are
  excluded from settings backup.
- Home no longer shows contradictory root status: when a Manager root session is
  active, the Root access card shows `Root session active` and disables Start.
- System status and navigation bar colors follow the selected light, dark, AMOLED
  and dynamic palette.

### P1 — Manager workflows

- Repository catalog adds last-successful-sync times, offline/cached indicators,
  persistent search and source filter, sorting by update date, installed-version
  and update-availability comparison, explicit link confirmation, connection
  testing, and custom/built-in trust labels.
- Update checks use the pinned public HTTPS transport, have bounded response
  sizes, identify stable versus pre-release channels, report rate limits
  separately, keep a last-successful-check timestamp, and support cancellation.
- Diagnostics preview adds Manager configuration, dependency status, broader
  redaction for tokens and secret assignments, and SAF save in addition to share.
- Audit log adds localized timestamps, 50-entry pagination, a seven-day filter,
  and SAF save in addition to copy and share. Clear-history and native retention
  remain unavailable.

### P2 — Manager experience

- Added a local permission-template screen with create, edit, duplicate, delete,
  import, export, validation and preview. Templates are not applied to device
  grants automatically.
- Added a first-run onboarding dialog covering supported configuration,
  dependencies, temporary sessions, security and data-loss risks, recovery,
  diagnostics and unsupported features.
- WebUI asset, navigation and blocked-request logs are gated by the opt-in WebUI
  debug setting.
- Floating navigation item width and label sizing were adjusted for font scale
  1.3 and landscape.

### P3 — Testing and CI

- Added regression tests for settings backup repository state, backup rejection,
  catalog update dates and installed-version comparison, sync timestamps,
  diagnostics redaction, pre-release metadata and template versioning.
- Manager checks workflow now runs `:app:lintDebug` and uploads test and lint
  reports even on failure.

### Final parity pass (same working tree)

- Floating navigation opacity changed from 80% to 90%; floating items now share
  available width up to 340 dp to reduce large-font label clipping.
- Added configurable navigation style: Floating (default) or Standard Material
  bottom bar. The choice is stored with appearance preferences, included in
  settings backup and shown in diagnostics.
- Added in-app Manager update download and installer handoff: release asset
  parsing with size/SHA-256 digest, arm64-v8a APK selection, bounded public-HTTPS
  download with redirect validation, progress, cancellation and temp cleanup,
  digest and signing-certificate verification, explicit confirmation dialog and
  FileProvider handoff to the Android package installer. No silent install or
  downgrade is possible.
- Audit history adds inclusive From/To date fields, 30/90-day and retention-window
  filters, JSON structured export through SAF, and text stating that the Manager
  keeps no local history and cannot clear device audit records. Settings add the
  7/30/90-day retention view preference.
- Repository sources can be reordered, exported to a text configuration and
  imported with URL/duplicate validation, confirmation and cache cleanup.
- Permission templates add search, sorting, result count and edit change
  summaries.
- Module details accept optional backend `size`/`updatedAt` fields and show
  `Storage size not reported by this backend` when absent. Total storage shows
  only when every module reports a size; the current `srmd` backend does not.
- Settings adds Navigation, Audit history and Developer options groups.
- Added `ManagerUpdateTest` and `AuditViewTest`; extended `ReleaseReadinessTest`
  for navigation backup values and source ordering/import.

### P4 — Documentation

- Added `CHANGELOG.md`, `SECURITY.md`, `KNOWN_ISSUES.md`, `RECOVERY.md` and root
  `SUPPORTED_DEVICES.md`.
- Updated `README.md`, `README_ZH.md`, `BUILD-CHECKPOINT.md` and
  `docs/PARITY_MATRIX.md` to separate automated tests, historical device evidence
  and unverified current-build behavior.

### Pass 15 — Repeat pin feedback and permission source correction

- Shortcut pinning now checks the exact stable shortcut ID before submission.
  A shortcut already reported pinned shows "Already pinned." and does not make
  an automatic second request. An explicit retry can still request another
  launcher prompt. Unknown pin state uses neutral wording.
- Added `ShortcutPinPhase.ALREADY_PINNED` and localized "Already pinned." in
  English and Simplified Chinese.
- Source permission setting now uses mode `0770` with the daemon group for
  module directories, modules root and bpf directory instead of `0737`/`0777`.
  Existing device directories remain unchanged and still need migration.
- Updated pass-15 findings, parity matrix, known issues and device checklist.

</details>
