# PhantomSU Manager parity matrix

Reference: KernelSU-Next v3.4.2 Manager and supported Jailbreak Mode behavior.
Target: Galaxy S20+ `SM-G986U1`, Snapdragon 865, ARM64, Android 13,
kernel `4.19.113-27095354`, locked bootloader, temporary sessions.

## Current scope · 2027-01-01

| Area | Coverage |
| --- | --- |
| Final acceptance follow-up (2027-01-01) | **BLOCKED** — partial checks PASS; closed alpha remains NO-GO. Starting revision `cc6cbd3247affcb66cc66ac57c71ab18b1c36e4d` unchanged at HEAD with uncommitted acceptance work tree; old commits, tag, snapshot and evidence preserved. B4 Manager-side guard blocks installed-module replacement, persists/verifies fresh-install intent, preserves unresolved records and distinguishes five diagnostics; production B4 patch remains unapplied and BLOCKED. Isolated onboarding tests separate first launch/returning users, refuse non-acceptance packages and pass **34/34** on three fresh-install build 83 runs (screen sleeping, no manual onboarding) and **34/34** individually. Final-source host gate **589 tests / 89 suites**, 0 failures; lint **53 warnings / 0 hints / 0 errors**; Python **20 + 5 + 9 = 34** PASS; report check PASS; prior 12 failure-before cases plus new B4 probe (FAIL before, PASS after). Build 83 debug v2 SHA-256 host `272fb296…fbe1`, test `2e295a4c…3ba6c`; 8 B4 screenshots (EN light/dark, ZH, large text). Production B1 signing, B2 install/upgrade, B7 real credential/biometric/TalkBack/live service checks and B8 artifact remain BLOCKED/NOT TESTED; B3 CLOSED, B5 CLOSED WITH LIMITED ACCEPTANCE and B6 CLOSED BY OWNER ATTESTATION preserved. Evidence: `build/app/reports/final-acceptance/` and `evidence-manifest.json`; record: [pass39-release-acceptance.md](development/pass39-release-acceptance.md) ([中文](development/pass39-release-acceptance_ZH.md)). |
| Final readiness pass (2027-01-01) | **BLOCKED** — partial checks PASS; closed alpha remains NO-GO. Based on `69f9383`; final 29-file defensive change committed as `81682cd` on `main` (preserved by tag `final-readiness-2027-01-01` and outside-tree snapshot `../final-readiness-snapshot-2027-01-01/`); no release. The defensive follow-up is consolidated in a separate local commit on top of `81682cd`. Post-lint host gate on the exact final source: 568 tests / 86 suites (0 failures/errors/skipped), lint 54 warnings / 0 hints / 0 errors (16 warnings + 9 hints resolved without suppression; 54 classified without suppression or dependency changes), release and androidTest compile PASS; Python 20 + 5 + 9 PASS. Baseline regression on previous implementation `69f9383`: 68 tests / 12 failures with the same 9 test files, final tree 68 / 0 with all 12 cases covered and no compatibility shim. Isolated acceptance build 82 (`com.phantomsu.acceptance`) initial checks passed; build 82 was then rebuilt from the final post-lint tree (SHA-256 `78f1deb0…20e4`) because initial captures pre-dated the lint edits: instrumentation 13/13 PASS after onboarding; onboarding, unavailable-service profile presentation, template en-dash validation/filtered plural, interactive SAF export/import with plural differences in EN and ZH at 2.0 font and restore, and corrupt-journal notice PASS (21 new screenshots; 53 total + FLAG_SECURE note; `consolidated/`). B4 count reconciliation: 152 unpatched / 155 disposable patched, no added assertions, production B4 still FAIL/BLOCKED and patch unapplied. Remaining BLOCKED: real credentials, biometrics, timed relock, live TalkBack, live profile editor/service handoff, live pending-request dialog; production B1 signing, B2 upgrade and final artifact remain BLOCKED/NOT TESTED. Evidence: `build/app/reports/final-readiness/` and `evidence-manifest.json`; record: [pass39-release-acceptance.md](development/pass39-release-acceptance.md). |
| Manager UI (historical) | The changes at `35fc661` were reviewed offscreen. Pass 49 recorded 538 host tests across 81 suites and 13 checks on the isolated test app v76. Pass 51 covered focused Manager host tests and separate device checks outside the UI. Build identities: historical baseline build 74 (not on device in the 2027-01-01 pass), installed production-package debug build 81 (`com.phantomsu.app`, observed only), and isolated acceptance debug build 82 (`com.phantomsu.acceptance`, tested and removed). None is production-signed. |
| Risk feedback (B3) | The owner limited this milestone to final outcomes. Live prompts and countdowns are deferred. Physical confirmation and production behavior remain unverified. |
| Storage (B5) | The owner accepted the Pass 45 end state of `0770` with GID `2000`. The earlier `0737` observations are historical. Pass 45 did not observe a migration. The 279 post-state hashes lack a matching baseline. Data preservation remains unproven. |
| Audit attribution (B6) | The owner confirms initiating and approving the 2026-12-21 03:14:52 UTC Termux grant and accepts the limits of the evidence. B6 closed by attestation. The log alone cannot establish who acted, which screen was involved or whether the permission was used. |

The [acceptance record](development/pass39-release-acceptance.md) tracks the decisions
and open checks. The reports below describe the versions available at each pass.

## Pass 51 — userspace `su` options, root profiles and caller namespace (2026-12-30)

**Decision: KernelSU-Next Jailbreak Mode userspace parity added; production candidate remains internal.** Backend adds KernelSU-Next-compatible `su` options, caller environment propagation, caller/global/individual mount namespaces and userspace per-app/default root profiles. Manager adds profile parsing, feature availability and profile editors (host-tested; no APK installed). Kernel-enforced per-app profiles remain unsupported and are listed separately. Production build 74, policy and device settings were not changed.

| Capability | Status | Evidence and remaining limit |
| --- | --- | --- |
| `su` options, identity, context, login and NNP | **Implemented — host and isolated device verified** | Supports user operand, `-g`/`-G`/`-gG` precedence, `-Z`/`--context`, `-M`/`-mm`/`--mount-master`, `-l`/`-`/`--login`, `-p`/`--preserve-environment`, `-s`/`--shell` (daemon wrapper executes chosen shell), `-W`/`--no-wrapper`, long options and `--ksu-no-new-privs`. Isolated device run verified groups 0, caps `0000003fffffffff`, context `u:r:su:s0`, `-Z` shell/su contexts, bad option/context rejection, `-p` env preservation, login `$0=-`, nested `su` refusal under NNP marker, and legacy `su cat ...`. |
| Caller environment, PATH and mount namespace visibility | **Implemented — device verified** | uid-0 helper reads caller `/proc/<pid>/environ` before switches, clears helper env, imports caller env except `JB_*`/`SRM_EXECSHIM*`, applies getpwuid env unless `-p`, appends `/data/adb/ksu/bin` to PATH, sets `ENV` only if `/data/adb/ksu/.ksurc` exists and `ENV` is unset (absent on target), umask 022. Default `su` keeps the caller mount namespace (`mntns == caller_ns`) with module overlay visible; `-M`/`-mm` selects `/proc/1/ns/mnt` with overlay hidden. `JB_EXEC_KEEP_NS=1` stops the shim constructor from unsharing; the shim still privately unshares before ELF trampoline mounts. |
| Per-app and default root profiles | **Implemented — backend and device verified; Manager host-tested only** | `<db>/profiles.conf` (0600) stores default and per-package profiles; RPC `profile-list/get/set/reset` is manager/admin only; su payload `\x1eSRM_SU1` applies profile then explicit options. Isolated device verified per-app global profile (uid/gid 2000, groups 2000/3003, caps `ff`, ctx su, global namespace, NNP), individual namespace (new mntns with overlay), default override/reset, per-app precedence, explicit `-g 0` override and `su 0` profile bypass. Manager adds default/per-app profile editors with validation, reset and localized strings (EN/ZH); no device UI check. |
| Kernel profiles and feature availability | **Kernel profiles unsupported; userspace profiles supported** | `FeatureAvailability.ROOT_PROFILES("root_profiles", true)` added before `KERNEL_PROFILES("kernel_profiles", false)`; Diagnostics EN/ZH explain userspace `su` enforcement while kernel-wide hooks remain unsupported. Kept app-profile/template access, audit, consent, reload module services and WebUI download behavior unchanged. |
| Known limit — reduced capability profiles | **Documented** | Foreign ELF execution uses the DEFEX trampoline bind-mount in `libexecshim`, which needs `CAP_SYS_ADMIN`; a profile with `caps=ff` can be killed when exec'ing a foreign ELF, while full-capability profiles work. This is the mount-based shim limit, not a kernel hook. |
| Verification | **Host C and focused Android host tests passed; NDK build passed** | `make -C srm test-c` passed (`test_srm` 247 checks `0` failures; all other C tests + `module_install_test` + `integration ok`). Focused Gradle tests passed (`SrmFormatTest`, `FeatureAvailabilityTest`, `LocalizationTest`, `ManagerRepositoryTest`, `PermissionTemplateBackupTest`). Full Android NDK `make android` passed; refreshed `srm/prebuilt/android/{srmd,srm,su,libjailbreak.so,libexecshim.so,libexecshim32.so}` and `SHA256SUMS` (`ksud`, `bpf_diag`, `busybox` unchanged). Evidence scripts under `build/app/reports/pass51/`; isolated device tree `/data/local/tmp/psu51` removed and production daemon/build 74/policy/settings unchanged. Manager UI not viewed on device. |

## Pass 49 — core functionality parity and final Manager refinement (superseded by Pass 51 for userspace `su` profiles; evidence retained)

**Decision: CLOSED ALPHA REMAINS BLOCKED — internal candidate only.** Pass 49 completed the core parity pass: Diagnostics now says **Reload module services** (EN/ZH) with no KernelSU-Next reboot wording; ordinary WebUI downloads use explicit confirmation, Android's document picker, byte progress, cancel/failure cleanup and never open files automatically; independent Manager gaps (inactive Superuser presentation, template validation notice, persisted module lifecycle filter, backup preview excluded sections, feature availability in Diagnostics and archive) are complete; kernel profiles, live SELinux policy editing, kernel controls and secondary users are classified unsupported; host and isolated v76 physical checks pass. Release matrix: [pass39-release-acceptance.md](development/pass39-release-acceptance.md) ([中文](development/pass39-release-acceptance_ZH.md)); evidence: `build/app/reports/pass49-parity/` (`pass49-final-acceptance-summary.json`).

### Feature-by-feature comparison (Pass 49)

Reference: KernelSU-Next v3.4.2 Manager and supported Jailbreak Mode behavior. Target: Galaxy S20+ `SM-G986U1`, Android 13/API 33, kernel `4.19.113-27095354`, locked bootloader, temporary sessions, user 0 only.

| Capability | Status | Evidence and remaining limit |
| --- | --- | --- |
| Root session and Manager lifecycle (Jailbreak Mode) | **Implemented — existing privileged mechanism unchanged** | Stock kernel plus the SRM userspace privileged service and existing jailbreak activation/status/late-load mechanism; no kernel module. Privileged production diff is 0 lines; live privileged service and activation not rerun in Pass 49. |
| Superuser grants, review and inactive presentation | **Implemented — host-tested; inactive rows refined** | Active/expired/blocked consent and revoke retained. Rows without an active session now show app label, package icon, package/UID, duration, inactive status (`mgr_superuser_inactive_rule_line`, `mgr_superuser_inactive_status`) and revoke. Live grant/request flows need an active root session and were not rerun. |
| Module inventory and lifecycle | **Implemented — host-tested and on-device instrumented** | Search/sort plus All states / Enabled / Disabled / Removal pending chips; selection persists in `shared_prefs/module_view.xml` (`status_filter`) and `rememberSaveable`; invalid stored values fall back to All states. On-device test reopens the browser at 2.0 font and verifies the persisted selection. The isolated nonprivileged Modules page shows unavailable-service guidance without filter chips. |
| Module repositories and updates | **Implemented — host-tested; Pass 44 physical evidence retained** | Sources, catalog, cache, byte progress, cancellation/cleanup and reviewed install/update retained; Pass 44 physical cancel fix preserved. Live catalog/network install not rerun on device. |
| Package review and risk prompts | **Partial — host-tested; live timed prompt unsupported** | Archive provenance, version-code conflicts, blocked/failed/expired/complete outcomes and 5,000 ms baseline retained. Live streaming warning and Volume Down confirmation remain unwired pending B3; render/expiry/exit 0 never becomes approval. |
| Module services reload | **Implemented — physical EN/ZH and ZH 2.0-font verified** | Diagnostics says `Reload module services` / `重新加载模块服务`; help says cleanup hooks, pending module removals and module stages run and `Android does not restart`. No `KernelSU-Next` or soft-restart wording remains. Internal `srm soft-reboot`, `ManagerOperation.SoftRestart` and `SoftRestartState` are unchanged. Action is disabled while the service is unavailable; live reload not rerun. |
| WebUI navigation, bridge, shortcuts and customization | **Implemented/Partial — navigation and download host/instrumented; live module WebUI not device-verified** | History and top-bar Back step local pages and close only at root; external links stay isolated; static/dynamic shortcuts, custom icons/fallback preserved (Pass 44 physical pin/custom icons retained; static shortcut contract passed on-device). Ordinary WebUI downloads accept only synthetic local origin `https://phantomsu.local/` and `application/octet-stream`, use explicit confirmation plus Android `CreateDocument`, validate names, show determinate/indeterminate byte progress, clean partial destination and temp file on cancel/failure, and never auto-open. End-to-end picker/write with a live module WebUI was not exercised. |
| Backup, selective restore and recovery | **Implemented — host-tested and on-device instrumented** | Preview now reports excluded incoming authorization/module sections (`excludedRestoreSections`, EN/ZH notice); selective non-sensitive restore and journal/recovery notices retained. On-device 2.0-font preview test with a `file://` URI and fake registry passed. Privileged recovery patch remains pending B4. |
| Profile permission templates | **Partial — local validation and compare implemented; kernel enforcement unsupported** | Validator rejects `deny` with once/timed/permanent allow; preview compares the stored template with no effective profile. Physical template page shows the supported-field validation and local-only notices. Per-app kernel profile assignment/enforcement remains unsupported. |
| Audit history, diagnostics and feature availability | **Implemented — host-tested and on-device EN/ZH 2.0 font** | Audit filters/export and redacted archive retained; archive includes `[Feature availability]`. Diagnostics lists supported root grants, module management, reload module services and WebUI file download, and unsupported per-app kernel profiles, live SELinux policy editing, kernel feature controls, secondary Android users and Android userspace reboot. On-device EN/ZH 2.0-font tests passed; live service diagnostics not rerun. |
| Kernel-dependent features | **Unsupported — explicitly classified** | No per-app UID/GID/capability/SELinux-domain enforcement, no independent live SELinux policy editing (mode control and existing jailbreak policy activation unchanged), no kernel feature switches, and secondary Android users/work profiles are rejected by the backend. |
| Android userspace reboot | **Unsupported — removed** | Pass 48 evidence retained; Pass 49 feature availability marks it unsupported and points to Reload module services. Home has no power control; no reboot was issued. |
| Material 3 Expressive / One UI presentation and localization | **Implemented** | Unified theme, EN/ZH resources and large-font layout; physical checks verified reload wording (EN 1.3 font; ZH 1.3/2.0 font), feature availability rows, templates notices, Chinese switch and Home controls; on-device 2.0-font instrumentation verified feature availability EN/ZH, backup preview, download dialogs and filter persistence; baseline font 1.3 restored. |
| Security and reliability gates | **Partial — blocked on owner inputs** | Locked-state evidence and 5,000 ms baseline preserved; device has no secure lock and zero fingerprints, so authenticated flows stay blocked. B6 attribution remains open. All 13 preserved hashes match Pass 48. |

## Pass 48 — core KernelSU-Next functionality parity (superseded by Pass 49; evidence retained)

**Decision: CLOSED ALPHA REMAINS BLOCKED — internal candidate only.** Pass 48 verified software-reboot capability, removed the unsupported Home power-menu UI, implemented the remaining independent Manager fixes, and passed fresh host and isolated physical checks. Release matrix: [pass39-release-acceptance.md](development/pass39-release-acceptance.md) ([中文](development/pass39-release-acceptance_ZH.md)); evidence: `build/app/reports/pass48-parity/` (`pass48-final-acceptance-summary.json`).

> The Home power-menu button and Android userspace reboot UI were removed in Pass 48. Historical pass-37/38 wording below is retained as evidence only.

### Feature-by-feature comparison (Pass 48)

| Capability | Status | Evidence and remaining limit |
| --- | --- | --- |
| Android userspace reboot / software reboot | **Unsupported — removed** | AOSP requires `REBOOT` and `init.userspace_reboot.is_supported=1`; the S20+ property is unset, the app is not a system package and requests no `REBOOT`. Home button, dialog and 11 power strings (EN/ZH) plus unused cancel string removed. Isolated physical Home shows no control; no reboot issued. |
| PhantomSU scoped soft restart | **Implemented — physical section verified** | Diagnostics restart runs `srm soft-reboot` for cleanup hooks, pending removals and module services only; text says Android, zygote, system_server and the root session stay running. Isolated physical Diagnostics shows heading, help and disabled action while unavailable; live restart not rerun. |
| Superuser presentation, review and authorization status | **Implemented — host-tested; partial device verification** | Existing consent/status/detail presentation retained; no new gap found. Live user/request flows need a matching kernel session; isolated device shows unavailable service without false authorization. |
| Module inventory, metadata, search, sorting and lifecycle | **Implemented — host-tested; new lifecycle filter** | Added All states / Enabled / Disabled / Removal pending chips combined with search and sort (`lifecycleFilterSeparatesStatesAndCombinesWithSearch`); metadata/search/sort retained. Live inventory needs active service. |
| Repository and module update download progress, cancel and cleanup | **Implemented — host-tested; partial device verification** | Downloads now report written/total bytes with determinate or indeterminate progress (`DownloadProgress`); cancellation closes stalled reads (Pass 44 physical: module cancel 112 ms, zips=0) and removes partial files. Live catalog/network install not rerun on device. |
| Package review and protective risk feedback | **Implemented — host-tested; physical review evidence preserved; live timed prompt unsupported** | Archive provenance, version-code conflicts, blocked/failed/expired/complete outcomes and 5,000 ms baseline retained. Live streaming warning and Volume Down confirmation remain unwired pending B3; expiry or exit 0 never becomes approval. |
| Backup, selective restore and recovery | **Implemented — host-tested; Pass 42–44 physical evidence preserved** | Selective non-sensitive restore, journal/recovery notices and provider status retained. Preview no longer lists non-restorable authorization/module sections as differences. Production privileged recovery patch remains pending B4. |
| Profile templates, configuration review and field validation | **Partial — local templates implemented; kernel enforcement unsupported** | Validator now rejects `deny` with timed or permanent allow; preview compares the stored template with no effective profile. Local validation is host-tested; per-app profile enforcement and automatic template application remain unsupported without kernel hooks. |
| Audit history, diagnostics, errors and dependency status | **Implemented — host-tested; diagnostics physical section verified** | Audit filters/export and diagnostics archive retained; isolated device shows accurate disconnected service/audit messages and scoped restart wording. Physical document-provider export/live service diagnostics not rerun. |
| WebUI navigation, shortcuts and customization | **Partial — navigation fix host-tested; prior shortcut/customization evidence preserved** | Top-bar Back now steps WebUI history and closes only at root (`WebUiHistoryTest`). Static/dynamic shortcuts, custom icons/fallback and WebUI bridge retained from Pass 44 fixture checks. WebUI file download remains unsupported and live module WebUI is not device-verified. |
| Kernel-dependent profiles, live SELinux, kernel feature controls, secondary users | **Unsupported — explicitly classified** | Standard root grant and module unmount remain; no kernel enforcement for app profiles, no independent live SELinux policy editing or kernel feature switches, user 0 only. Existing privileged jailbreak activation/status mechanism is unchanged. |
| Material 3 Expressive / One UI presentation | **Implemented** | Unified theme, large-font and EN/ZH resources preserved. Removed the unsupported Home power control; filter chips and progress text use existing Material 3 components. |
| Security and reliability gates | **Partial — blocked on owner inputs** | Locked-state evidence and 5,000 ms baseline preserved; device still has no secure lock and zero fingerprints, so authenticated flows remain blocked. B6 incident remains open. |

## Historical status after pass 38 (superseded by Pass 48; evidence retained)

**Partial Manager acceptance. Internal builds only; release candidate with host checks.**
**Closed-alpha readiness: BLOCKED — internal candidate only.** See the [Pass 39 release-readiness matrix](development/pass39-release-acceptance.md) ([中文](development/pass39-release-acceptance_ZH.md)) for genuine blockers, signing/upgrade requirements, physical acceptance and optional parity enhancements. [Open gates](../KNOWN_ISSUES.md) · [Device checklist](DEVICE_VALIDATION_CHECKLIST.md)

| Capability | Best direct evidence | Remaining limit |
| --- | --- | --- |
| Manager and device | The last recorded S20+ build is 74 (`com.phantomsu.app`, versionCode 74); its debug signer begins `77de8d0` and differs from the local debug keystore. CI build 75 has debug signer `63a805c9…`. | The pass-38 working tree was not installed, built into an APK or accepted on the phone. Build 75 was not verified on the S20+; data-preserving upgrade, production signing and physical acceptance remain unproven. Do not uninstall the app or clear its data. |
| Risk warnings and protection status (P0) | Pass-37 host coverage still shows the actual scanner switch and classifies final outcomes without turning expiry or exit 0 into approval. Pass 38 adds a **Manager-only** fake-clock `RiskPromptTracker`, localized `RiskStatusPromptDialog`, open-window-vs-final-outcome/queue/unavailable model and Robolectric Compose/lifecycle tests (`RiskPromptTrackerTest`, `RiskStatusPromptComposeTest`, `RiskPromptLifecycleTest`). Host timing covers first frame at 1,200 ms with 3,800 ms remaining and 1,200 ms lost, window closure at 5,000 ms when no frame is shown, a separately simulated 1,000 ms render grace (6,000 ms maximum, zero without a frame), first events at/after the deadline, on-time confirmation at 4,900 ms delivered at 5,400 ms, the half-open boundary at 4,999/5,000/5,001 ms, blocked items with no confirm control, stale scan/prior-session/missing-field/invalid-deadline/malformed records to unavailable, and background/rotation/process refresh without extension or replay. A render acknowledgement is never consent. Prompt UI is **not wired** to the repository, controller or production screens; the production status contract, privileged execution, access policy, kernel and injection code are unchanged. | **Open pending design approval** in [pass37-risk-status-design.md](development/pass37-risk-status-design.md); no approval is recorded and the live prompt/remaining-time gap stays open. Four separate evidence rows: simulated rendering (host-tested here), live delivery (**unwired/unsupported; concurrent live reads unverified**), CLI timing (not rerun; unchanged) and physical confirmation (**not done**). Scanner limits unchanged: ASCII-only matching, bundled catalog `2606fd6d…` (6 rules, 11 patterns), ZIP64/encrypted/unsupported compression/>4096 entries/>8 MiB per file/>256 MiB total fail closed, directory installs unscanned, 5 s gate runs inside `srmd`. |
| Downloaded module updates (P0) | Pass-37 provenance, numeric-code, conflict, retry/cancel and single-handoff rules remain. Pass 38 shared-dialog review tests (`ModuleUpdateReviewTest`, 9 cases including direct double-tap handoff) drive fake downloads through the real dialog: remote origin, unknown vs numeric versions, ID/code mismatch, equal/older archives, transport retry, cancellation, recreation, stale selection and double taps. Pending archives are tracked with `transferred` and deleted on disposal/recreation; stale confirm rechecks module version; zero handoffs after cancel/conflict, at most one on confirm, and no abandoned archive after cleanup. | Host-tested only; no real module update, device download, rotation/background dismissal or physical acceptance. |
| Launcher and navigation (P1) | Pass-37 static action mapping and dynamic planner remain. Pass 38 `MainActivityLauncherTest` exercises the merged manifest and all three static destinations by cold launch and `onNewIntent`, lock, cancelled unlock, rotation, Back and duplicate delivery: zero protected content before unlock, one intended page after, zero automatic actions. `DynamicShortcutServiceTest` covers launcher capacity below/at/above three slots, stale/oversized icons, unavailable launcher service, managed retirement and user-pin preservation; `SoftRebootReviewTest` covers power-menu review only and unavailable state. | Host-simulated Robolectric results only; One UI Home, real credentials, process loss, TalkBack, custom icon rendering and physical rotation remain unverified. `MainActivity.onNewIntent` is public only so tests can deliver intents. |
| Recovery, provider status and accessibility (P2) | Pass 38 `ManagerRecoveryProviderUiTest` (7 cases) covers interrupted settings restore once with retained settings, corrupt journal English/Chinese at 2.0 font scale with accurate failure text and no automatic retry, disconnected/stale/unavailable provider snapshots, Diagnostics fake state and long provider text in both languages. `PackageReviewDialog` has heading and error semantics for scanner/blocked/status; `RiskStatusPromptDialog` has heading/liveRegion/error semantics and no confirm control. | Host-only with fake data; real document provider, TalkBack, physical 2.0 font and device recovery remain open. |
| Report gate and Python tests (P2) | Baseline before additions: one local run discovered 453 tests in 69 suites and `tools/test_report_check.py` passed 19 checks (a concurrent baseline run had one transient `LocalizationTest` failure while English strings were written before the Chinese companion; it is not used as PASS evidence). Final: 506 tests in 77 suites, 0 failures/errors/skips, 96 named required methods (56 pass-34 + 40 pass-38) exactly once; `--profile pass34` passes the current report as a subset, and the historical 403/62/56 fixture passes `--profile pass34` while the current profile rejects it. Python tests: 20 pass. Local lint 0 errors / 70 warnings / 9 hints; CI historical 0 / 71 / 9 is recorded separately, not rerun locally. | Host-only gate; CI job comparison is historical from the owner report, not rerun locally. |
| Upstream v3.4.2 evidence correction | `SuperUser.kt` lines 177–184 route an app row to `AppProfileScreenDestination(app)`; `AppProfile.kt` lines 199–235 are **general Manager UI** with the app root switch and embedded Default/Template/Custom choices (`TemplateConfig`/`RootProfileConfig`), not a separate kernel feature screen. Effective profile enforcement (`ksud profile`/per-root policy) is recorded separately and remains unsupported. Local has permission-template storage/export/import and app consent management, not per-app profile assignment. | Compare tasks and outcomes before counting consolidated screens as gaps; the consolidated layout alone is not a gap. Per-app profile assignment and enforcement remain unsupported/open. |
| Release build and signing | Native sources were not changed in pass 38; the pass-36 C suite remains the last C result (`test_srm` 194, `test_ksud` 95, `test_risk` 88, `test_selinux_stage` 100, `test_bpf_diag` 29, `test_zygisk` 171, `test_soft_reboot` 65, `module_install_test ok`, `integration ok`). Pass-38 local Manager checks: 506 JVM/Robolectric tests in 77 suites, lint 0/70/9, `:app:compileReleaseKotlin` passes. | No pass-38 APK was assembled. Production signing keys remain absent; only debug-signed internal artifacts exist. The installed build 74 signer differs from local debug builds, so a data-preserving upgrade is unproven. |

### Remaining KernelSU-Next parity gaps after pass 38

| Gap | Closable in userspace? | Status after pass 38 |
| --- | --- | --- |
| Timed live module-install risk prompt, scan progress and authoritative countdown | Yes, but needs an approved cross-layer status contract | Open pending design approval ([proposal](development/pass37-risk-status-design.md)); fake-clock model/dialog are host-tested and unwired. Simulated rendering, live delivery, CLI timing and physical confirmation are four distinct evidence rows. |
| Update review cleanup and launcher device behavior | Yes | Host-tested in pass 38; physical update, One UI Home, TalkBack, rotation/process-loss and custom-icon acceptance remain open. |
| Dedicated MetaModule screen | Yes | Reproducible layout difference from upstream; local Modules shows metamodule state/conflict and enforces the single-metamodule and `metauninstall` rules. Compare tasks/outcomes before counting the consolidated screen as a gap; remains a follow-up. |
| Dedicated Customization screen and separate Install/Flash routes | Yes | Reproducible layout difference from upstream: local Settings/Backup provides theme mode, dynamic colors and black background, and installs use review dialogs/sheets. Same tasks/outcomes are covered for reviewed flows; no new route was added because public-route design approval is required. |
| `ksud profile` enforcement, per-app AppProfile/Template/Custom assignment, live `ksud sepolicy`, `ksud feature` | No for enforcement/features; template/config storage only is userspace | Open and explicitly unsupported on this target; needs kernel UAPI or hooks. Upstream `AppProfile` lines 199–235 are general Manager UI with embedded Default/Template/Custom choices; local template storage is not per-app assignment or enforcement. |
| Android users 1+ / work profiles | No | Explicitly unsupported on this target; backend rejects `userId != 0`. |
| Provider recovery/rollback, directory migration, historical `03:14:52Z` audit attribution | Partly | Open; preserved from earlier passes. |
| Production signing and data-preserving upgrade | Owner action required | Open; debug signer `77de8d0…` on build 74 differs from local debug keystore, CI build 75 signer `63a805c9…`; no uninstall/clear allowed. |

### Reproducible differences from KernelSU-Next v3.4.2 tagged Manager screens (pass 38 review)

Reviewed upstream commit `4c706b59…` screens (`Home`, `SuperUser`, `Module`, `Settings`, `Install`, `Flash`, `MetaModule`, `ModuleRepo`, `SuLog`, `Developer`, `Customization`, `BackupRestore`, `Template`, `TemplateEditor`, `AppProfile`, `ExecuteModuleAction`) against local `PhantomPage` entries and Manager UI.

- **General Manager UI:** `SuperUser.kt` 177–184 opens `AppProfileScreenDestination(app)` for an app row; `AppProfile.kt` 199–235 is the general app-profile screen with a root grant switch plus embedded Default/Template/Custom choices and config controls. Template/custom controls are embedded selections, not standalone kernel interfaces. Local consolidates template/config management into Settings/Templates and app grants into the existing app/consent screens; compare tasks and outcomes (inspect app, grant/revoke, choose default/template/custom, edit policy) before counting consolidated screens as gaps. Per-app profile assignment is still absent.
- **Other layout differences:** upstream has dedicated `MetaModule`, `Customization` and separate `Install`/`Flash` screens; local consolidates metamodule state in Modules, appearance in Settings/Backup, and install/update flows in review dialogs. Upstream `SuLog` maps to local `Audit`; upstream `ModuleRepo` maps to local `Repositories`. These are reproducible layout differences, not claims of feature parity.
- **Effective enforcement is separate:** `ksud profile`/per-root-profile policy enforcement, live `ksud sepolicy` and `ksud feature` need kernel UAPI or hooks and remain unsupported; local permission-template storage/export/import is not kernel profile enforcement.
- **Included in passes 37–38:** static Superuser/Modules/Settings shortcuts and the Home power-menu link to the Diagnostics soft-restart review match upstream entry points while keeping existing Material 3, English/Chinese, consent and lock screens; pass 38 verifies them further on host only.

## Historical status after pass 37

**Partial Manager acceptance. Internal builds only; release candidate with host checks.** [Open gates](../KNOWN_ISSUES.md) · [Device checklist](DEVICE_VALIDATION_CHECKLIST.md)

| Capability | Best direct evidence | Remaining limit |
| --- | --- | --- |
| Manager and device | The last recorded S20+ build is 74 (`com.phantomsu.app`, versionCode 74); its debug signer begins `77de8d0` and differs from the local debug keystore. CI build 75 has debug signer `63a805c9…`. | The pass-37 working tree was not installed, built into an APK or accepted on the phone. Build 75 was not verified on the S20+; data-preserving upgrade, production signing and physical acceptance remain unproven. Do not uninstall the app or clear its data. |
| Risk warnings and protection status (P0) | Manager reads `ksud module risk status` after each snapshot (`RiskProtectionState` ENABLED/DISABLED/UNKNOWN), shows the actual protection state in Settings and in local, catalog and remote-update review, never labels an unscanned package safe, and classifies final backend outcomes as complete, confirmed complete, blocked, expired or failed with risk markers taking precedence over exit 0. Host tests: `RiskFeedbackTest`, `PackageReviewTest` remote/conflict cases, `UiMessageText` risk messages. | Live scan-in-progress, waiting-for-confirmation, prompt visibility, affected-item reason and remaining time still need a streaming/cross-layer contract with an authoritative deadline; **open pending design approval** in [pass37-risk-status-design.md](development/pass37-risk-status-design.md). Host-tested only; no physical Volume Down, CLI timing or prompt-visibility result. Scanner limits unchanged: ASCII-only matching, bundled catalog `2606fd6d…` (6 rules, 11 patterns), ZIP64/encrypted/unsupported compression/>4096 entries/>8 MiB per file/>256 MiB total fail closed, directory installs unscanned, 5 s gate runs inside `srmd`. |
| Downloaded module updates (P0) | Remote updates use their own localized provenance label and source host; review compares installed, advertised and archive `versionCode` numerically, keeps missing codes unknown, blocks module-ID mismatch and advertised/archive code conflict, and never calls equal or older archives an upgrade. Update checks distinguish available, up to date, metadata unavailable, malformed and transport failure; retry is offered for recoverable failures; download can be cancelled and temp files are removed on failure/cancellation; stale checks discard downloads; `SingleUpdateHandoff` allows one review and at most one confirmed handoff. Host tests: `PackageReviewTest` (3 new cases), `ModuleUpdateTest` (2 new cases), `RiskFeedbackTest` handoff. | Host-tested only; no real module update on the device. No APK built for pass 37 and no physical update/rotation/dismissal acceptance. |
| Launcher and navigation parity (P1) | Static shortcuts match upstream actions `ACTION_SUPERUSER`, `ACTION_MODULES`, `ACTION_SETTINGS` to `com.ghostlock.app.ui.MainActivity`; they route only to `PhantomPage.Apps`, `Modules`, `Settings` after `ManagerLockGate`, with cold/warm intent handling, saved pending state for rotation, Back/consume handling and duplicate-intent suppression. Dynamic module WebUI shortcuts use the existing `ShortcutContract` review screen, reserve the three static slots, retire stale managed entries and leave user pins and pinned Action/WebUI shortcuts intact; a generation gate rejects stale icon callbacks and custom icons fall back safely. Home power-menu soft restart links to the Diagnostics review only when the scoped restart state allows it; Android userspace reboot stays separate and kernel installation is not added. Host tests: `LauncherNavigationTest`, `DynamicShortcutPlanTest`, existing shortcut retry tests. | Mapping/planner tests are host-only. One UI Home rendering, long-press shortcuts, cold/warm launch, rotation, cancelled unlock, duplicate intents, launcher limits, custom icon decode/fallback, TalkBack labels, and actual power-menu navigation were not checked on the S20+. Shortcut icons use `@mipmap/ic_launcher` because upstream `ic_superuser`/`ic_modules`/`ic_settings` resources are absent locally; labels use existing Manager page labels. |
| Repository, cache, accessibility and backup checks (P2) | Existing host coverage rechecked: `ModuleCatalogTest` keeps the last good index on offline/invalid responses, rejects stale cache reuse after a source edit and keeps live data on cache-write failure; repository config/source-order tests cover add, edit, removal, ordering and stale-preview protection; `ManagerPresentationTest` covers ordering and unknown-size sorting; `BackupScreenTest`/backup codec tests cover large-font English/Chinese layouts, stale previews, interrupted recovery rollback/resume and recovery notices; `ManagerSessionRecoveryTest` rejects stale/expired WebUI sessions; backup validation rejects credentials, tampered/secrets fields and privileged records. | The Manager screen is titled **Settings backup** and explicitly excludes credentials, tokens, live sessions, authorization grants and installed module inventory; it is not upstream module or allowlist backup (those stay upstream/CLI operations). Host-only; document-provider, TalkBack, real font scale, stale real WebUI tabs and physical recovery remain unverified. |
| Report gate and Python tests (P2) | `PhantomSU-Report-Check.py` keeps the pass-34 403-test/62-suite profile for archives (`--profile pass34`) and sets current minimums to 453 tests in 69 suites with 68 named methods: the existing 56 plus representative audit export, module update, package review, risk feedback, static launcher navigation and dynamic shortcut tests required exactly once. Missing, duplicated, skipped or failed required tests fail even with passing totals. `tools/test_report_check.py`: 19 tests pass. | Host-only gate; CI job comparison is historical from the owner report (tests 427→438, both 0 lint errors / 71 warnings / 9 hints), not rerun locally. |
| Release build and signing | Native sources were not changed in pass 37; the pass-36 C suite remains the last C result (`test_srm` 194, `test_ksud` 95, `test_risk` 88, `test_selinux_stage` 100, `test_bpf_diag` 29, `test_zygisk` 171, `test_soft_reboot` 65, `module_install_test ok`, `integration ok`). Pass-37 local Manager checks: 453 JVM/Robolectric tests in 69 suites (0 failures/errors/skips), lint 0 errors / 70 warnings / 9 hints, `:app:compileReleaseKotlin` passes. | No pass-37 APK was assembled. Production signing keys remain absent; only debug-signed internal artifacts exist. The installed build 74 signer differs from local debug builds, so a data-preserving upgrade is unproven. |

### Remaining KernelSU-Next parity gaps after pass 37

| Gap | Closable in userspace? | Status after pass 37 |
| --- | --- | --- |
| Timed live module-install risk prompt, scan progress and authoritative countdown | Yes, but needs an approved cross-layer status contract | Open pending design approval ([proposal](development/pass37-risk-status-design.md)); only final-outcome classification and actual scanner switch are shown now. |
| Static and dynamic shortcut device behavior | Yes | Implemented and host-tested; One UI Home, TalkBack, rotation/process-loss and custom-icon physical acceptance remain open. |
| Dedicated MetaModule screen | Yes | Reproducible difference from upstream tagged screens: local Modules shows metamodule badges/conflict and enforces the single-metamodule and `metauninstall` rules, but has no separate MetaModule management screen. Remains a follow-up. |
| Dedicated Customization screen and separate Install/Flash routes | Yes | Reproducible layout difference from upstream: local Settings/Backup provides theme mode, dynamic colors and black background, and installs use review dialogs/sheets instead of separate screens. Functional coverage overlaps; no new route was added because public-route design approval is required. Remains a follow-up. |
| `ksud profile` enforcement, AppProfile/Template profile assignment, live `ksud sepolicy`, `ksud feature` | No for enforcement/features; template/config storage only is userspace | Open and explicitly unsupported on this target; needs kernel UAPI or hooks. Upstream `AppProfile.kt` 199–235 is general Manager UI with embedded Default/Template/Custom choices; effective profile enforcement is separate and unsupported here. |
| Android users 1+ / work profiles | No | Explicitly unsupported on this target; backend rejects `userId != 0`. |
| Provider recovery/rollback, directory migration, historical `03:14:52Z` audit attribution | Partly | Open; preserved from earlier passes. |
| Production signing and data-preserving upgrade | Owner action required | Open; debug signer `77de8d0…` on build 74 differs from local debug keystore, CI build 75 signer `63a805c9…`; no uninstall/clear allowed. |

### Reproducible differences from KernelSU-Next v3.4.2 tagged Manager screens (pass 37 review)

Reviewed upstream commit `4c706b59…` screens (`Home`, `SuperUser`, `Module`, `Settings`, `Install`, `Flash`, `MetaModule`, `ModuleRepo`, `SuLog`, `Developer`, `Customization`, `BackupRestore`, `Template`, `TemplateEditor`, `AppProfile`, `ExecuteModuleAction`) against local `PhantomPage` entries and Manager UI.

- **General Manager differences:** upstream has dedicated `MetaModule`, `Customization` and separate `Install`/`Flash` screens; local consolidates metamodule state in Modules, appearance in Settings/Backup, and install/update flows in review dialogs. Upstream `SuLog` maps to local `Audit`; upstream `ModuleRepo` maps to local `Repositories`. These are reproducible layout differences, not claims of feature parity.
- **App profile and template evidence (corrected in pass 38):** upstream `SuperUser.kt` 177–184 opens `AppProfileScreenDestination(app)`; `AppProfile.kt` 199–235 is general Manager UI with the app root switch and embedded Default/Template/Custom choices (`RootProfileConfig`/`TemplateConfig`). Effective profile enforcement is recorded separately and remains unsupported. Local permission-template storage/export/import is not per-app assignment or kernel profile enforcement.
- **Included in pass 37:** static Superuser/Modules/Settings shortcuts and the Home power-menu link to the Diagnostics soft-restart review now match the upstream entry points while keeping the existing Material 3, English/Chinese, consent and lock screens.

## Historical status after pass 36

**Partial Manager acceptance. Internal builds only; release candidate with host checks.** [Open gates](../KNOWN_ISSUES.md) · [Device checklist](DEVICE_VALIDATION_CHECKLIST.md)

| Capability | Best direct evidence | Remaining limit |
| --- | --- | --- |
| Manager and device | The S20+ runs build 74 (`com.phantomsu.app`, versionCode 74, lastUpdateTime 2026-12-23 21:41:36); its signer differs from the local debug keystore. | The current uncommitted Manager has no physical acceptance result and was not installed; pass-36 prebuilts were not deployed. |
| Module install risk gate (pass 36) | `srmd` scans ZIP installs for the Manager and `ksud module install` with the KernelSU-Next bundled catalog (`2606fd6d…`, 6 rules, 11 patterns): High/Extreme blocked, Low/Medium paused for Volume Down within 5 s, scan errors fail closed, denials audited. `ksud module risk enable|disable|status` in compiled `ksud` and `/data/adb/ksud` wrapper; default enabled. Host: `test_risk` 88 checks, `test_ksud` 95, `module_install_test` case 11b, integration risk-gate section (block, timeout, confirm, disable switch, corrupt ZIP fail-closed, audit). | Host-tested only; physical Volume Down and Manager display not checked. ASCII-only matching (no Unicode NFKC); bundled catalog only (no remote refresh); ZIP64/encrypted/unsupported compression/>4096 entries/>8 MiB per file/>256 MiB total fail closed; directory installs not scanned; output is not streamed, so the pause prompt and timeout text appear only after the install call returns; root-copy fallback not exercised on device. |
| Release build and signing | Host checks: C suite passes (`test_srm` 194, `test_ksud` 95, `test_risk` 88, `test_selinux_stage` 100, `test_bpf_diag` 29, `test_zygisk` 171, `test_soft_reboot` 65, `module_install_test ok`, `integration ok`). No Kotlin changed; last local reports remain 438 tests in 66 suites (0 failures/errors/skipped) and lint 0 errors / 70 warnings / 9 hints. Prebuilts rebuilt; `:app:assembleRelease -PallowDebugSignedRelease=true` passed in 7m 21s and built `build/app/outputs/apk/release/PhantomSU-v0.1(74)-arm64-v8a-release.apk` (4,484,140 bytes, SHA-256 `d463e0e5…e5ea557`, v2-signed, one signer `CN=Android Debug`, cert `c5228023…70b8ae`); packaged `srmd` (`c60e4956…`), `srm` (`4e276f10…`), `ksud` (`a7b87e94…`), `busybox` (`f60f64bc…`) and unchanged libraries match `srm/prebuilt/android/SHA256SUMS`. | Production signing credentials are absent; only a debug-signed optimized test APK is possible, and it cannot update installed build 74. Full Manager physical acceptance, provider recovery/rollback, directory migration, historical 03:14:52Z grant attribution and the risk-gate device checks remain open. |

### Remaining KernelSU-Next parity gaps after pass 36

| Gap | Closable in userspace? | Status after pass 36 |
| --- | --- | --- |
| `ksud module risk` rule engine | Yes | Closed in pass 36 with the limits in the row above. |
| Manager screen shortcuts (Superuser/Modules/Settings static shortcuts and dynamic module WebUI shortcuts) | Yes | Not implemented in pass 36; remains a userspace follow-up. |
| `ksud profile` | No for enforcement; config/template storage only is userspace | Open; per-profile enforcement needs kernel UAPI or exec hooks. |
| `ksud sepolicy` | No for live policy changes; rule check/storage only is userspace | Open; live patching needs a kernel interface and the policy path. |
| `ksud feature` | No | Open; kernel feature flags and UAPI are absent. |
| Android users 1+ / work profiles | No | Open; needs multi-user backend and app support, and the backend rejects `userId != 0`. |

The pass-36 local report set keeps 438 JVM/Robolectric tests in 66 suites because no Kotlin changed. The historical pass-34 report gate stays at 403 tests in 62 suites and 56 named methods; pass 34 added 12 `AuditExportTest` methods counted separately (427 tests in 65 suites, lint 0/70/9).

## Historical status after pass 35

**Partial Manager acceptance. Internal builds only; release candidate with host checks.** [Open gates](../KNOWN_ISSUES.md) · [Device checklist](DEVICE_VALIDATION_CHECKLIST.md)

| Capability | Best direct evidence | Remaining limit |
| --- | --- | --- |
| Manager and device | The S20+ runs build 74 (`com.phantomsu.app`, versionCode 74, lastUpdateTime 2026-12-23 21:41:36); its signer differs from the local debug keystore. | The current uncommitted Manager has no physical acceptance result and was not installed. |
| KernelSU-Next module parity (pass 35) | `module.prop` `webuiIcon`/`actionIcon` resolve inside the module dir and reach `srm moduleinfo`, Manager cards, shortcut pinning and WebUI `moduleInfo()`; `updateJson` is parsed and exposed, checked with public-HTTPS redirect/size checks, release notes are shown, and updates install only through package review/confirmation. Single-metamodule rule, `metauninstall.sh` removal hook, `module.prop.orig` preservation after Zygisk installs, and `ksud module config` (persist/temp/stdin/internal/limits). C suite: `test_srm` 194 checks, `test_ksud` 86 checks, integration `moduleinfo`/`module config` sections. Kotlin: `ModuleUpdateTest` (6 methods), `ManagerRepositoryTest`, `SrmFormatTest`. | Host-tested only; no real module with `updateJson` was updated on the device. `ksud module risk` rule engine, `ksud profile`/`sepolicy`/`feature` kernel commands, Manager screen shortcuts and Android users 1+ remain open. |
| Soft restart, WebUI and 32-bit Zygisk | Scoped PhantomSU soft restart (host tests and isolated two-cycle fake-tree probe; production UI not device-clicked); WebUI `createShortcut()`/`fileOutputStream()` with host tests; armv7 `libexecshim32.so` verified with a live 32-bit app and a controlled Zygisk stop/start on the S20+ (build 74 harness). | Real module restart through the production Manager UI, WebUI stale-tab/rotation/disabled-module checks, and the newly rebuilt shim on the device remain open. |
| Release build and signing | Host checks: 438 tests in 66 suites (0 failures/errors/skipped), lint 0 errors / 70 warnings / 9 hints, `:app:compileReleaseKotlin` passed, `make -C srm test-c` passed. `:app:assembleRelease -PallowDebugSignedRelease=true` passed and built `build/app/outputs/apk/release/PhantomSU-v0.1(74)-arm64-v8a-release.apk` (4,473,472 bytes, SHA-256 `9f7568a7…971eb8`, v2-signed, one signer `CN=Android Debug`, cert `c5228023…70b8ae`); packaged harness hashes match `srm/prebuilt/android/SHA256SUMS`. | Production signing credentials are absent; only a debug-signed optimized test APK is possible, and it cannot update installed build 74. Full Manager physical acceptance, provider recovery/rollback, directory migration and the 03:14:52Z grant attribution remain open. |

The pass-35 local report set is 438 tests in 66 suites. The historical pass-34 report gate stays at 403 tests in 62 suites and 56 named methods; pass 34 added 12 `AuditExportTest` methods counted separately (427 tests in 65 suites, lint 0/70/9).

## Historical status after pass 34

**Partial Manager acceptance. Internal builds only.** [Release evidence](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass34.md) · [Open gates](../KNOWN_ISSUES.md) · [Device checklist](DEVICE_VALIDATION_CHECKLIST.md)

| Capability | Best direct evidence | Remaining limit |
| --- | --- | --- |
| Manager and device | [Pass 27](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass27.md) identified build 45 on the S20+. | The full current Manager has no physical acceptance result. |
| Modules | [Pass 12](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass12.md) covered review and cancellation. [Pass 14](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass14.md) covered inventory, measured sizes and WebUI reopening. | Reviewing an archive is distinct from applying or recovering an update. Broad module compatibility remains unproven. |
| Lock and settings | Host tests cover lock lifecycle, short layouts, recovery journals and activity recreation. | Real authentication, physical interruption, TalkBack and Recents privacy are outstanding. |
| Diagnostics | Host tests cover preview, saved bytes and share text agreement, later screen data, cancellation, write failure, recreation interruption, off-UI-thread storage, 0/1/60 entries, both languages and long text. | Physical document provider and accessibility checks remain open. |
| Audit export | [Pass 34](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass34.md) host tests cover filtered text and JSON bytes and share text, filters, pagination, time windows, copy with sensitive flag, later screen data, cancellation, write failure, recreation interruption, off-UI-thread storage, both languages and long text. | Physical document provider, share chooser, rotation/process death and screen-reader checks remain open. |
| Other parity gaps | Earlier comparisons identified limited audit history, partial profile verification, no emulated soft restart and user 0 only. The uncommitted tree now adds scoped PhantomSU soft restart (host tests and isolated probe; production UI not device-clicked). | No closure claimed in this pass; user 0 and remaining gaps stay open. |

The current report gate remains 403 tests in 62 suites and 56 named methods. Pass 34 adds 12 `AuditExportTest` methods counted separately; local reports contain 427 tests in 65 suites and lint 0 errors / 70 warnings / 9 hints.

## Historical status after pass 33

**Partial Manager acceptance. Internal builds only.** [Release evidence](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass33.md) · [Open gates](../KNOWN_ISSUES.md) · [Device checklist](DEVICE_VALIDATION_CHECKLIST.md)

| Capability | Best direct evidence | Remaining limit |
| --- | --- | --- |
| Manager and device | [Pass 27](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass27.md) identified build 45 on the S20+. | The full current Manager has no physical acceptance result. |
| Modules | [Pass 12](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass12.md) covered review and cancellation. [Pass 14](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass14.md) covered inventory, measured sizes and WebUI reopening. | Reviewing an archive is distinct from applying or recovering an update. Broad module compatibility remains unproven. |
| Lock and settings | Host tests cover lock lifecycle, short layouts, recovery journals and activity recreation. | Real authentication, physical interruption, TalkBack and Recents privacy are outstanding. |
| Diagnostics | Host tests cover preview, saved bytes and share text agreement, later screen data, cancellation, write failure, recreation interruption, off-UI-thread storage, 0/1/60 entries, both languages and long text. | Physical document provider and accessibility checks remain open. |
| Other parity gaps | Earlier comparisons identified limited audit history, partial profile verification, no emulated soft restart and user 0 only. | No closure claimed in this pass. |

## Historical status after pass 31

**Manager acceptance remains partial. Distribution remains internal.** [Pass 31 findings](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass31.md) · [Pass 31 assignment](qa/PhantomSU-Pass-31-Engineering-Prompt.md)

- The lock timeout handling now keeps the earliest background stop and accepts an elapsed clock of zero. Host cases cover prompt cancellation, late callbacks, retries, repeated stops, deterministic timeout boundaries, activity recreation, rotation and large-font English and Chinese lock layouts with long errors.
- The current report gate requires 403 tests in 62 suites and 56 named methods. The pass-30 and earlier archive profiles remain explicit.
- Physical authentication, TalkBack, Recent Apps privacy and process-loss behavior remain unverified. The phone and installed build 45 were not changed.

## Historical status after pass 30

**Manager acceptance remained partial. Distribution remained internal.** [Pass 30 findings](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass30.md) · [Pass 30 handoff](qa/PhantomSU-Pass-31-Engineering-Prompt.md)

- Lock feedback, prompt cancellation, window privacy and large-font reachability now have dedicated host coverage. Physical authentication, Recent Apps, TalkBack, process loss and launcher behavior remain unverified.
- The old host and test APK combination remains unsuitable. The lock checks do not need that pair on the workstation.
- The earlier APK job failure on `3d119f1` came from an HTTP 429 dependency fetch. The separate Manager checks passed on that commit. Current report validation covers all 41 selected pass-29 methods and the five lock cases.

## Historical status after pass 29

**Partial Manager acceptance. Internal distribution only.** [Pass 29 findings](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass29.md) · [Pass 29 assignment](qa/PhantomSU-Pass-29-Engineering-Prompt.md)

| Area | What changed | Evidence still needed |
| --- | --- | --- |
| Settings | Added offline coverage for a pending export picker result delivered after activity recreation; recovery is released first and the recovered snapshot is written once. Cancellation and provider write failure never report success. Same-count repository config changes invalidate preview with localized error, preserve newer config, and source-only re-import restores only sources. Large-font English and Simplified Chinese empty and stale-review states stay usable. | Physical interruption/recovery, physical process loss and real device UI. |
| UI verification | `BackupScreenLifecycleTest` uses `ActivityScenario` activity recreation during slow write and pending result, distinct from composable removal; UI settles with one document request/write. | Approved current-source debuggable host+test pair; real Samsung launcher, TalkBack, secure-lock authentication, rotation and physical 2.0 font. |
| Report coverage | Current local reports: 388 tests in 60 suites, 0 failures/errors/skips; all 31 required pass-27 methods once; lint 0 errors/70 warnings/9 hints with no rule/message delta from same-environment baseline. Checker gate remains 378/59/31; seven new methods listed separately. | Full end-to-end acceptance, production upgrade and unresolved issues below. |

## Historical status after pass 28

**Partial Manager acceptance. Internal distribution only.** [Pass 28 findings](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass28.md) · [Pass 29 handoff](qa/PhantomSU-Pass-29-Engineering-Prompt.md)

| Area | What changed | Evidence still needed |
| --- | --- | --- |
| Settings | Confirmation rechecks selected values. Empty backups no longer preselect every section. A returned export destination can queue during recovery. | Activity recreation with a pending document result, physical interruption and recovery. |
| UI verification | The physical runner verifies both installed APK digests, addresses one transport and checks both named UI methods. Offline tests exercise failure handling. | An approved debuggable pair and physical execution. Neither real launcher nor accessibility acceptance follows from a simulated runner. |
| Report coverage | Current reports require 378 tests in 59 suites and 31 exact pass-27 methods. Additional pass-28 cases are counted separately in the findings. | Full end-to-end acceptance, production upgrade and the unresolved issues below. |

## Historical status after pass 27

**Internal use only.** See the [pass-27 findings](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass27.md), the [pass-26 evidence review](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass26.md) and the [pass-27 engineering assignment](qa/PhantomSU-Pass-27-Engineering-Prompt.md). Source commit `aa1ea32` builds and passes host checks; the dated entries below describe earlier snapshots.

| Area | Strongest relevant evidence | Still open |
| --- | --- | --- |
| Shortcut dialog | [Pass 25](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass25.md) passed two retry methods on the S20+ in a separate app with an in-memory publisher. Pass 26 added host coverage for the accessible Chinese switch and dismissal. Pass 27 compiled `PhantomSU-v0.1(54)-debug-androidTest.apk` from `aa1ea32`, confirmed both `ShortcutDialogInstrumentedTest` methods in DEX, and extended preflight checks. | Installed build 45 is version 45, not debuggable and lacks `androidx.activity.ComponentActivity`; preflight result 1. Full Manager instrumentation, Samsung launcher interaction and TalkBack remain independent checks blocked on an authorized compatible host+test pair. |
| Settings recovery | Pass 27 serializes background recovery/import/export/restore work, gates competing actions, removes stale previews, keeps cancellation before commit, aligns Manager/Backup recovery notices and error semantics, refreshes host appearance after restore, and adds 13 Robolectric API 33 screen tests (English and Simplified Chinese) for unreadable-journal errors, no success toast, snapshot survival, cancellation, selective appearance restore, restart replay and slow storage. Host suite 378/59 passes; backup schema unchanged. | Real process interruption, physical-device recovery UI, TalkBack and translated/scale checks remain open; Robolectric restart simulation is not process death. |
| Device capabilities | Earlier module inventory and fixture lifecycle observations apply to those artifacts. The owner observed UID 0 in Termux. | No new full Manager or module acceptance in passes 24–26. Provider recovery and directory migration are unverified on the current phone. |
| Checks and release | Pass 27 local host build on `aa1ea32`: 378 tests/59 suites, lint 0 errors/70 warnings/9 hints, release Kotlin compile and androidTest assembly pass. Source commit pushed; CI links/results are recorded in pass-27 findings. Build 52 still has signer `4434511a…8b62` and cannot update build 45; local test APK signer matches build 45 but version/debug/activity mismatch blocks use. | No manual fixture dispatch, production signer verification, production upgrade test or authorized phone installation. The historical grant remains unattributed. |

## Historical baseline

Starting reviewed head: `62fd14fa73d61765e71a918d0c2e715407f67bb4`.
Implementation commits on `Release-Candidate`:
- `35311ec` — P0-A visual recovery: inset floating navigation, compact Home,
  internal device controls moved to Diagnostics.
- `7dfb03c` — P0-B reliability/claims and P1 bounded module upload: checked-in
  SRM `SHA256SUMS` verification, serialized harness deploy with `pfd/` rollback,
  distinct transport/service states, queued refresh error preservation,
  module disable/remove lifecycle test, 128 MiB streaming upload.
- `3d29933` — P1–P4: catalog metadata, ZIP validation and sequential queue,
  WebUI file chooser/insets/opt-in debug logging, compact app details, templates
  and backup core, diagnostics archive, audit filters/export, Manager lock,
  theme/language/banner settings, update checker, CI workflow.
- `63deaa5` — CI: install `libsepol-dev`, `pkg-config` and `zlib1g-dev` on the
  non-release Manager checks runner before host C tests.
- `ed6a627` — fix: include `<grp.h>` in `srm/src/srmd.c` so a clean Linux host
  build declares `setgroups`; the previous local binary had hidden the omission.
- Device verification and screenshot evidence were added after `ed6a627`; the
  ending commit is the documentation commit that updates this matrix (see
  `git log`; reported in the delivery note).

Status meanings: **source** = code exists; **tested** = automated JVM/host test
passed; **device verified** = observed on the target device; **partial** = some
required behavior is still missing; **missing** = not implemented;
**unsupported** = accurately reported as unavailable; **excluded** = out of scope.

> **Reassessment note (2026-12-21, fifth pass, after `4c8d435`).** The P0–P4
> tables below describe the audited historical head `4c8d435` and its build-36
> device evidence. The uncommitted working tree on top of that commit contains
> the Manager completion work listed below. The fifth-pass debug artifact
> (sha256 `35ba8858739e491e9eb81cfbcca2549fe192e9d5e04328d38adb24b4f91c7690`,
> 26,397,441 bytes, signer `c5228023...`) was installed on the SM-G986U1 and
> checked for the fifth-pass table immediately below: effective-permissive now
> covers all concrete `untrusted_app` targetSdk domains, the Termux allow rule
> was written at `05:51:31Z`, and real Termux `su -c id` returns uid 0. The
> 03:14:52Z historical grant and the Zygisk Next module-install backup remain
> open. See `FINDINGS-pass5.md`, `FINDINGS-pass4.md`, `FINDINGS-pass3.md` and
> `FINDINGS-pass2.md` for evidence.

## Historical summary — pass 14 (uncommitted on `248e25b`, 2026-12-22)

Branch `Release-Candidate`, HEAD `248e25b` (stop-hang fix committed/pushed); all
pass-14 work is uncommitted. Pre-fix candidate build 45 (4,406,951 bytes,
SHA-256 `4edd46fe0da8534be28827e80682206a7329be8be6d465d33b2980a3fc1a6be3`,
debug-signed; 348 tests/55 suites, lint 0/61/9) is historical and was not
transferred to the patched artifact. The historical 6-of-6 module inventory and
12.1 MiB total measurement are preserved. The accompanying
`PhantomSU-Shortcut-Pin-Callback.patch` was absent locally; the three edits were
reconciled manually on the existing working tree. Patched build 45:
`PhantomSU-v0.1(45)-arm64-v8a-release.apk`, 4,406,991 bytes, SHA-256
`889dc2b640ccf2ae7318c8cba4e6b568c241cd8c80e7f722441d4ac6fd672477`,
debug signer `c5228023...`; host checks from an incremental WSL build passed
(`BUILD SUCCESSFUL in 20m 30s`, exit 0; **349 tests in 55 suites**, 0
failures/errors/skipped; lint **0 errors, 61 warnings, 9 hints**;
`:verifyS20Payload` passed). Evidence: `FINDINGS-pass14.md`, `pass14-build/`,
`pass14-resume.txt`.

| Capability | Upstream source | PhantomSU implementation | Artifact | Test | Result | Remaining limitation |
| --- | --- | --- | --- | --- | --- | --- |
| Manager shortcuts callback (pass 14/15) | KernelSU-Next Manager shortcut patterns | Pass 15 checks the exact stable shortcut ID before submission; known pinned state shows "Already pinned" and avoids an automatic second request; explicit retry remains available; unknown state uses neutral wording; prior state is retained with the attempt; receiver and one-time callback rules unchanged | Patched build 45 + `ManagerShortcutsTest` | Host tests; device behavior from pass 14 remains recorded | **partial** | Existing device dirs and live Samsung repeat-prompt behavior remain recorded; production signing and fresh-install checks still open |
| Module storage metadata (pass 14 historical) | KernelSU-Next module list | `srmd` module-info size/updatedAt and Manager parsing | Build 45 working tree | Host C tests from earlier pass; device showed 6/6 measured, 12.1 MiB, bindhosts 870.0 KiB | **device verified (historical)** | Pass 16: source uses mode `0770` with GID 2000; CI workflow allows independent Manager evidence; existing device dirs remain `0737` and migration is unverified |
| WebUI session recovery and service recovery (pass 14) | Manager WebUI/session limits | `ManagerController` renews expired session for WebUI exec/assets, returns stable `session required` marker mapped to localized message; session/service recovery paths | Patched build 45 | Host tests; device: closed session 3 then reopened WebUI (new sessions loaded); stopped/restarted Shizuku and app recovered; theme persisted across process recreation | **device verified (partial)** | Unrecoverable session error message not induced on device; provider failures not run |

## Historical summary — pass 13 (commit `cd89efc8`, 2026-12-21)

Start revision `fc03cc9c17a9e0275754d65b30ecb4d56315923d`; code commit
`cd89efc8a755d3d452d37ade1c34a654daf80e73` on `Release-Candidate` (pushed).
Clean-build host checks: **339 tests in 54 suites**, 0 failures/errors/skipped;
lint **0 errors, 61 warnings, 9 hints** (25 new warnings vs pass 11: 19
`PluralsCandidate`, 6 `TypographyDashes`; 9 hints); release Kotlin compile and
`:verifyS20Payload` passed. Both CI workflows on `cd89efc8` succeeded (runs
`50848162862` and `50848162866`) and the non-release report upload produced
`manager-nonrelease-reports-50848162862-1` (120,249 B). Installed device
artifact: debug-signed optimized build 39
(`PhantomSU-v0.1(39)-arm64-v8a-release.apk`, 4,399,563 bytes, SHA-256
`6103d72a9a625b9f3065530057f23a3cae1a33deb919bbca9de7b8f1f9f27883`, debug signer
`c5228023...`), installed over build 38 with data kept. Production signing and
the remaining isolated-target checks are still open; see
`rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass13.md`.

| Capability | Upstream source | PhantomSU implementation | Artifact | Test | Result | Remaining limitation |
| --- | --- | --- | --- | --- | --- | --- |
| Manager shortcuts (D1) | KernelSU-Next Manager shortcut patterns | Single `ShortcutPinSession` owner; stable shortcut id + unique attempt id and PendingIntent request code; state published before dispatch; matching `RESULT_OK` callback only confirms; leaving the launcher settles after 600 ms grace and a 10 s bounded fallback settles the neutral "Pinning wasn't confirmed." state; Close/Back stay usable; no auto retry; late/duplicate callbacks ignored; dismissal disposes callbacks; launch always stops at review; identity/module checks re-run | Build 39 + `ManagerShortcutsTest` (12) | Host unit tests; device: three Cancel→Retry→Cancel cycles settled, authorized pin created home shortcut, WebUI review/cancel, wrong actor refused, shortcut removed | **device verified (partial)** | Samsung launcher pinned without delivering a success callback, so the "Shortcut pinned." state and launcher-return confirmation were not observed on device; Manager lock gating not exercised (no secure screen lock) |
| Shared package review and SAF names (D2) | KernelSU-Next module install review | `LocalPackageName` resolves `OpenableColumns.DISPLAY_NAME` via `ContentResolver` on IO with cursor/stream closed, cancellation kept, localized neutral fallback, queue ordinal fallback; no raw document ids; review unchanged for URI/validation/queue/source/cache | Build 39 + `LocalPackageNameTest` (7) | Host tests; device: valid 219 B ZIP showed `pass13-inert-valid.zip` as Source and Archive; invalid 27 B file showed display name and was blocked with Install disabled; cancel left 6 modules | **device verified** | App-private review cache cleanup not directly observable (release build not debuggable) |
| Full Manager localization (D3) | KernelSU-Next English/Chinese Manager resources | All Manager and host UI text moved to English and Simplified Chinese resources (1,379 keys each), structured `UiMessage`/presentation models, plural/format parity; `LocalResources` used for configuration-aware reads | Build 39 + `LocalizationTest` (3) | Host parity/literal/reference tests; device: Chinese persists across relaunch, covers Home/Superuser/Modules/Settings/backup/shortcut/consent/package dialogs, survives rotation and process death, 1.3/2.0 portrait/landscape screenshots checked, English restores cleanly | **device verified (partial)** | TalkBack spoken output not tested (not installed; content descriptions localized); 2.0 module action row scrolls horizontally; landscape dialog body scrolls; product/technical tokens and third-party module metadata remain Latin |
| Consent journal integrity | KernelSU-Next SuperUser consent | Sync commit before dispatch; record failure blocks call; first callback settles; duplicate guard; journal update failure report; localized consent review | Build 39 | Host tests; device: Chinese revoke review showed shared-UID disclosure, actor UID 2000, session #2 and operation id; Cancel left Termux rule unchanged | **device verified (review/cancel)** | Provider failure/refresh unverified on device; 03:14:52Z historical grant remains unattributed |
| CI report upload | Workflow checks and report retention | Removed `archive: false` from "Upload non-release Manager reports" in `build.yml`; kept `if: always()`, HTML report paths, single-APK `archive: false`, signing restrictions; no `continue-on-error` | Commit `cd89efc8` | YAML validation + WSL PyYAML; both workflows on `cd89efc8` succeeded; report artifact created (120,249 B) | **CI verified (artifact contents not downloaded)** | Artifact zip needs GitHub auth to download here; HTML contents not inspected locally |
| Build candidate and checks | Release build and checks | Clean WSL build with R8; `:verifyS20Payload`; full debug tests/lint/compile | Build 39 APK, 4,399,563 B, SHA-256 `6103d72a...`, debug signer `c5228023...`; CI test APK 4,064,619 B and smoke APK 4,064,615 B | 339 tests/54 suites; lint 0 errors/61 warnings/9 hints | pass build/host/CI | Debug-signed internal test artifact only; production signing absent |
| Device regression checks | Prior pass-12 findings | Home, service-unavailable/recovery, backup export/import preview, cleanup and baseline restore unchanged in behavior | Build 39 | Device: Home 3 superusers/6 modules; stopped/restarted Shizuku showed unavailable then recovered; 965 B backup export and import preview; Downloads cleaned; baseline restored | **device verified** | Isolated targets (secure-lock device, interrupted restore, catalog review, provider failures, test-signed update handoff) not run; no spare device/AVD |

### Prior summary — eleventh pass (historical, uncommitted working tree on `b844628`, 2026-12-21)

Start revision `b844628741f381ed2271c0e4ac21cd0eda824eb7`; end is the
uncommitted tree on that HEAD (git rev-list count 38). Device-verified artifact
remains the pass-8/9 build 37 debug APK `0078f14c...` (26,397,442 bytes). No
new APK was installed this pass. All eleventh-pass rows are host-tested only
unless stated. The clean candidate is `394d4938...` (4,223,595 bytes, debug
signer `c5228023...`); production signing/build-readiness is still incomplete
(`docs/DEVICE_VALIDATION_CHECKLIST.md`, `KNOWN_ISSUES.md`).

| Capability | Upstream source | PhantomSU implementation | Artifact | Test | Result | Remaining limitation |
| --- | --- | --- | --- | --- | --- | --- |
| Manager shortcuts | KernelSU-Next Manager shortcut patterns | Contract, availability recheck (service, module, session, actor, feature), review dialog, pinned-shortcut receiver `exported=false`, optional icon; launch effect `NONE` | Current tree + candidate APK | `ManagerShortcutsTest` (6) | partial/host pass | Pin/launcher runtime not exercised on device/emulator |
| Shared package review | KernelSU-Next module install review | Shared local/catalog review: ZIP structure, `module.prop`, SHA-256, version/catalog/digest/provenance, blocking/unknown reasons, explicit confirm, cancel cleanup | Current tree + candidate APK | `PackageReviewTest` (6), catalog tests | partial/host pass | Optimized APK ZIP/UI runtime untested; no Compose tests |
| Consent journal integrity | KernelSU-Next SuperUser consent | Sync commit before dispatch; record failure blocks call; first callback settles; duplicate guard; journal update failure report | Current tree | `ConsentObservabilityTest` (4) | partial/host pass | No Compose UI test; provider refresh/failure unverified on device |
| Build candidate and checks | Release build and checks | Clean WSL build with NDK 27.2, R8, `verifyS20Payload`; full debug tests/lint/compile | `PhantomSU-v0.1(38)-arm64-v8a-release.apk`, 4,223,595 B, SHA-256 `394d49388...`, debug cert `c5228023...` | 323 tests/52 suites; lint 0 errors/36 warnings/8 hints | pass build/host | Debug-signed only; not installed; no isolated upgrade; production signing absent |

### Prior summary — tenth pass (historical, uncommitted working tree on `b844628`, 2026-12-21)

Start revision `b844628741f381ed2271c0e4ac21cd0eda824eb7`; end is the
uncommitted tree on that HEAD (git rev-list count 38). Device-verified artifact
remains the pass-8/9 build 37 debug APK `0078f14c...` (26,397,442 bytes); no new
APK was installed this pass. All tenth-pass Manager rows are host-tested only.

| Capability | Upstream source | PhantomSU implementation | Artifact | Test | Result | Remaining limitation |
| --- | --- | --- | --- | --- | --- | --- |
| Consent integrity and shared-UID decisions | KernelSU-Next v3.4.2 SuperUser/request review | Unified review dialog; identity/user 0/actor/session/request revalidation; 120 s expiry; double-tap lock; non-sensitive operation-ID decision journal; audit separates policy changes vs system bookkeeping and labels unknown correlation; shared-UID disclosure | Current uncommitted tree; build 37 device artifact for prior shared-UID baseline | `AuthorizationConsentTest`, `AuthorizationStatusTest`, audit tests; host checks 302 tests/49 suites | partial | Fake-backend and host tests pass; no Compose UI tests; provider-failure/refresh unverified on device; backend lacks operation-ID field so 03:14:52Z incident attribution remains impossible/open |
| Build and update compatibility | Release/update flow and GitHub release metadata | Canonical `PhantomSU-arm64-v8a-release.apk` shared by `gradle.properties`, CI staging and exact-name selector; digest/package/version/signer gates; tag/versionCode parsing; explicit prerelease channel; opt-in 6 h rate-limited launch check; 404 vs empty releases; cancellation/incomplete download | Host smoke metadata (`PhantomSU-v0.1(38)-arm64-v8a-release.apk`, 4,204,259 bytes, SHA-256 `b691d333...`, debug signer `37a33801...`, v2 verified) | `ManagerUpdateTest`, `ManagerUpdateContractTest`, `UpgradeRejection` tests | partial | Contract fixtures pass and matching fixture reaches installer review; live GitHub download, installer handoff and in-place upgrade blocked/unverified; no published release or production signer |
| Reproducible release and R8 | Release build contract and toolchain | Fixed lint-model task dependency; reproduced missing commons-compress zstd/xz classes; four narrow `-dontwarn` rules; CI non-release checks/reports on `Release-Candidate`; debug-signed optimized smoke job | Debug-signed optimized smoke APK above; logs `/tmp/psu-release-build8.log`, `/tmp/psu-final-gradle3.log` | `:app:assembleRelease` host smoke BUILD SUCCESSFUL (6m4s); `:app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin :verifyS20Payload` BUILD SUCCESSFUL (4m11s); `make -C srm test-c` passed | partial | Native tasks excluded, placeholder NDK path used; clean NDK/Rust rebuild missing; production signing/certificate continuity absent; shrunk APK not installed/device-checked; serialization/WebUI/navigation on shrunk APK not run |
| Backup, restore and recovery | Backup/restore UI (Manager scope) | Durable atomic recovery journal with previous-snapshot restore on restart; journal corruption reported; routine backups exclude credentials/tokens/live authorizations; settings/appearance/sources/templates coverage explicit | Current uncommitted tree | `BackupRecoveryTest`, `PermissionTemplateBackupTest`; interruption-after-each-section restart tests | partial | Settings recovery is tested; provider metadata loss/manual recovery and failed/interrupted provider updates remain open release blocker; disconnected/incompatible/stale provider recovery UI unverified; module/profile restoration unsupported/review-only |
| Profiles and templates | KernelSU-Next AppProfile/Template screens | Source, revision, last refresh, supported-field summary, intended-vs-effective comparison; conflict-retaining read-only remote refresh with public-HTTPS validation and offline cache; no silent apply | Current uncommitted tree | `PermissionTemplateBackupTest` template provenance/comparison/refresh tests | partial | Actual applied-profile equivalence not independently demonstrated; provider/profile state unverified on device |
| Module inventory and ordering | KernelSU-Next Module/ModuleRepo screens | Size ascending/descending with unknown last; measured totals and unknown counts; enabled/action/WebUI ordering preserved; stable identity/search/conflict warnings retained | Current uncommitted tree | `ManagerPresentationTest`, `ManagerBrowser` tests | partial | Current backend has no size field; measured size totals real device pending backend change; user-named WebUI/action shortcuts with stale/disabled checks missing |
| Restart and dependencies | KernelSU-Next soft restart | Scoped PhantomSU soft restart: emulated-soft-reboot hooks, guard stubs refusing `stop`/`reboot`/`setprop`, tracked cgroup stop excluding protected PIDs, pending module removals, reload of `prepare`/`late-load`/`metamount`/`post-mount`/`service`/`boot-completed`; Manager action with confirmation and READY/RUNNING/COMPLETE/FAILED status plus existing dependency reasons; `srm soft-reboot [status|dry-run]` and `ksud soft-reboot [--dry-run|--status]`; never restarts Android/zygote/system_server/root session or substitutes full reboot | Current uncommitted tree | `test_soft_reboot` 39 checks, `test_ksud` 86 checks, `integration.sh` soft-reboot section, `ManagerPresentationTest`, `SrmFormatTest`, `ManagerRepositoryTest`, `LocalizationTest`; isolated `SM-G986U1` fake-tree probe (two cycles, real modules unchanged) | partial | Host tests and isolated two-cycle device probe pass with a fake ADB/modules tree; the production Manager button/dialog/status was not installed or clicked on the device and real modules were not restarted |
| Audit, WebUI, repositories, risk review and P2 UI | KernelSU-Next audit/WebUI/ModuleRepo/security | Bounded 200-line audit with explicit coverage/truncation/completeness-unknown and JSON category; repository/cache/risk tests retained; existing WebUI/backup/update flows | Current uncommitted tree; prior device screenshots | Host unit tests; prior pass screenshots under `rootmgr/evidence/phantom/psu-rc-2026-12-21/` (no new tenth-pass screenshots) | partial | No real history paging/stable cursors/native retention; WebUI stale-tab/rotation/disabled-module and external link checks need device retest; automated screenshot suite, Compose/instrumentation and TalkBack/reduced-motion checks missing |

## History — earlier uncommitted snapshots (dated)


### Ninth-pass verification (uncommitted, 2026-12-21)

| Item | Status | Evidence / gap |
| --- | --- | --- |
| Metamodule `metamount` stage SELinux context | verified, device checked | No code or artifact change (`0078f14c...`, `srmd` `14e2cf7a...`). Production `boot_hook.sh metamount` with an isolated probe metamodule in a fake ADB tree printed `STAGE_BEGIN ... uid=0 ctx=u:r:su:s0`, `META_PROBE uid=0 ctx=u:r:su:s0 child=u:r:su:s0` in both zygote mount namespaces (`pid=15748` mnt `4026535149`, `pid=15749` mnt `4026534236`), `META_RESULT ok=2 failed=0`, root marker `0:0`. Probe tree/marker/command file removed; six original modules remain. Policy `56dfe6a8...` and loaded/saved `adc10cc7...` unchanged; no grants, no reboot. Evidence `FINDINGS-pass9.md`, transcript `98`. |

### Eighth-pass stabilization (uncommitted, 2026-12-21)

| Item | Status | Evidence / gap |
| --- | --- | --- |
| Boot-stage module script SELinux context | fixed, device verified | Decision: yes. KernelSU-Next injects boot stages as `exec u:r:su:s0 root -- /data/adb/ksud <stage>`. `run_boot_stage()` now uses `spawn_capture_ex(..., as_su=1)` for `late-load`, `metamount`, `post-mount`, `service` and `boot-completed`; `prepare` and admin `srm` shells stay `u:r:shell:s0`. Production `boot_hook.sh` stages with an isolated probe module printed `STAGE_BEGIN`, `BOOT_SCRIPT` parent and child as `uid=0 ctx=u:r:su:s0`; root marker `0:0`. `srmd` startup prepare stayed `u:r:shell:s0` with exit 0. Policy `56dfe6a8...` and loaded/saved `adc10cc7...` unchanged; no grants, no reboot. Full `jailbreak activate` was not run to avoid rerunning real module scripts. Evidence `FINDINGS-pass8.md`, transcript `97`. |
| Full automated verification | passed | Host `make test-c` passed (`test_srm` 165, `test_ksud` 67, `test_selinux_stage` 100, `test_bpf_diag` 29, `test_zygisk` 171, policy and integration). Gradle `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug :verifyS20Payload` BUILD SUCCESSFUL (4m26s, exit 0): **283 tests in 47 suites**, 0 failures/errors/skipped; lint **0 errors, 35 warnings, 8 hints**; payload check passed. No CI run for uncommitted tree. |
| Final eighth-pass artifact | installed, device verified | Debug APK sha256 `0078f14c2677e9108e66ff3c970663ae1880b4cfcb8815c84b504b5e88d80c7e` (26,397,442 bytes) installed; packaged/deployed `srmd` `14e2cf7a...`, `libjailbreak.so` `9d2148e1...`, `su` `b1a6aaf0...`, `busybox` `c8526f58...` match; `srmd` PID 18574 TCP 40821. |

### Seventh-pass stabilization (uncommitted, 2026-12-21)

| Item | Status | Evidence / gap |
| --- | --- | --- |
| Module `action.sh` SELinux context | fixed, device verified | `srmd.c` adds `spawn_capture_ex(..., as_su)`; `run_boot_action()` uses `as_su=1`, so the `boot_hook.sh action` stage and `action.sh` run in permissive `u:r:su:s0`. Probe module action printed `STAGE_BEGIN ... ctx=u:r:su:s0`, `ACTION_PARENT ... ctx=u:r:su:s0`, `ACTION_CHILD ctx=u:r:su:s0`, root file `0:0`, exit code 0. Policy file SHA-256 `56dfe6a8...` unchanged before/after; same three grants; loaded/saved policy `adc10cc7...` unchanged; no reboot. Probe module removed. Evidence `FINDINGS-pass7.md`, transcript `96`. |
| App-facing `su` and boot shells | app su kept; boot/admin remained shell in pass 7 | App-facing `su` keeps `u:r:su:s0` from pass 6. Pass 7 left boot stages and admin `srm` shells in `u:r:shell:s0`; pass 8 moves module boot stages to `u:r:su:s0`. |
| Full automated verification | passed | Host `make test-c` passed (`test_srm` 165, `test_ksud` 67, `test_selinux_stage` 100, `test_bpf_diag` 29, `test_zygisk` 171, policy and integration). Gradle `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug :verifyS20Payload` BUILD SUCCESSFUL (4m19s, exit 0): **283 tests in 47 suites**, 0 failures/errors/skipped; lint **0 errors, 35 warnings, 8 hints**; payload check passed. No CI run for uncommitted tree. |
| Final seventh-pass artifact | installed, device verified | Debug APK sha256 `915a16b91df26d0be9b9b80d93a19ad21050dac0450a9ca8a62344a87bfbf2d3` (26,397,440 bytes) installed; packaged/deployed `srmd` `e51bdb8b...`, `libjailbreak.so` `9d2148e1...`, `su` `b1a6aaf0...`, `busybox` `09e3d616...` match; `srmd` PID 11112 TCP 59101. |

### Sixth-pass stabilization (uncommitted, 2026-12-21)

| Item | Status | Evidence / gap |
| --- | --- | --- |
| App-facing `su` SELinux context | fixed, device verified | `jailbreak_helper.c` adds quiet `JB_OP=su_exec` (setcon `u:r:su:s0`, `adbd` fallback, verify, exec `/system/bin/sh -c`); `srmd.c` applies it only to app-facing `su` session shells. Real Termux `su cat /proc/self/attr/current` and `su -c id` report `u:r:su:s0`; a child shell inherited `u:r:su:s0`; root writes and module listing still work; output is clean. Live policy already had `su` permissive (bit 1420); no policy change or reboot. Evidence `FINDINGS-pass6.md`, screenshots `93`-`95`, transcript `95`. |
| Termux root access and effective permissive | passes from fifth pass | Termux allow rule unchanged; `untrusted_app_27` permissive. Later passes move module actions and module boot stages to `u:r:su:s0`; the setup-only `prepare` stage and admin `srm` shells remain `u:r:shell:s0`. Fifth-pass results in `FINDINGS-pass5.md`. |
| Full automated verification | passed | Host `make test-c` passed (`test_srm` 165, `test_ksud` 67, `test_selinux_stage` 100, `test_bpf_diag` 29, `test_zygisk` 171, policy and integration). Gradle `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug :verifyS20Payload` BUILD SUCCESSFUL (6m3s, exit 0): **283 tests in 47 suites**, 0 failures/errors/skipped; lint **0 errors, 35 warnings, 8 hints**; payload check passed. No CI run for uncommitted tree. |
| Final sixth-pass artifact | installed, device verified | Debug APK sha256 `847b24b2c8f03afbf90e7aad7503c9a4d9dbeda18f41d5c09d0672aced944ca7` (26,397,440 bytes) installed; packaged/deployed `srmd` `a5ee7139...` and `libjailbreak.so` `9d2148e1...` match; `srmd` PID 5297 TCP 59313. |

### Fifth-pass stabilization (uncommitted, 2026-12-21)

| Item | Status | Evidence / gap |
| --- | --- | --- |
| Termux effective-permissive domain | fixed, device verified | `jailbreak_policy.h/.c` now sets the 10 required domains: `shell`, `untrusted_app`, `untrusted_app_25`, `_27`, `_29`, `_30`, `su`, `adbd`, `zygote`, `system_server`. Host policy hash `82ecf081...`; device saved/live policy hash `adc10cc7...`. Live libsepol check on `/sys/fs/selinux/policy`: `permissive_count=10 ... 1447(untrusted_app_27)` while `getenforce` is `Enforcing`; no reboot. `policy-generate` broadens a live modified policy missing required domains and `activate` regenerates a stale saved policy. |
| Termux TCP app shell identity and output | fixed, device verified | `su.c` appends `P<pid>` to the `shell` request, sends plain TCP, prints `out=` and returns exit code; `proto.c` strips trailing `P<pid>` from `shell`. This removed `op=shell decision=deny missing_pid` and made `su -c id` print real output. Old Termux process mount namespace held old `su`; force-stop/reopen loaded the new `su`. |
| Termux authorization and real root result | fixed, device verified | Supported root-delegated grant at `05:51:31Z`: `uid=10414 pkg com.termux allow`; policy has three rules. Real Termux `su -c id` -> `uid=0(root) gid=0(root) groups=0(root),3009(readproc) context=u:r:shell:s0`; `su whoami` -> `root`; `su touch` created a root-owned file; `su ls /data/adb/modules` listed six modules; `su cat` read `policy.conf`. Root commands use permissive `u:r:shell:s0`, not KernelSU-Next `u:r:su:s0`. Evidence `FINDINGS-pass5.md`, screenshots `89`-`91`, transcript `92`. |
| Full automated verification | passed | Host `make test-c` passed (`test_srm` 165, `test_ksud` 67, `test_selinux_stage` 100, `test_bpf_diag` 29, `test_zygisk` 171, policy and integration). Gradle `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug :verifyS20Payload` BUILD SUCCESSFUL (5m56s, exit 0): **283 tests in 47 suites**, 0 failures/errors/skipped; lint **0 errors, 35 warnings, 8 hints**; payload check passed. No CI run for uncommitted tree. |



### Fourth-pass stabilization (uncommitted, 2026-12-21)

| Item | Status | Evidence / gap |
| --- | --- | --- |
| App-facing `su` absent after Zygisk Next restart | fixed, device verified | `srmd.c` remounts overlay after Zygisk start confirmation and on `zygote64` PID change; `device_integration.sh` asserts `overlay=on app_su=on`. Device fresh stop/start: Zygote restarted PID 22466 -> 15748, `overlay=on app_su=on`, real Termux `su -v` worked (`88-zygisk-fresh-start.txt`). First attempt found missing `module.prop.orig` from SRM manual module install; restored from ZIP and added the file. Supervisor path remains host-tested only. |
| Termux request denied at `srmd` connection | fixed, device verified | Manager starts `srmd` with `--tcp 0`; PID 11070 logged `ready tcp=127.0.0.1:33557`. Termux `su -c id` now creates `op=request decision=pending com.termux id=1 timeout=10s`; previously it failed with `Permission denied` before audit. `86-termux-su-connect-pending.png`. |
| Real Termux root result | superseded by fifth pass | Fourth pass had no Termux allow rule and the pending request timed out. Fifth pass adds the rule and verifies real Termux uid 0; see the fifth-pass table above. |
| Full automated verification | passed | `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug :verifyS20Payload` BUILD SUCCESSFUL, exit 0; **283 tests in 47 suites**, 0 failures/errors/skipped; lint **35 warnings, 0 errors**; payload check passed. No CI run for uncommitted tree. |

### Third-pass stabilization (uncommitted, 2026-12-21)

| Item | Status | Evidence / gap |
| --- | --- | --- |
| Termux reports `No su program found on this device` after authorization | **open (blocked), connection fixed in fourth pass** | Third pass: overlay off, no app-facing `su`, wrapper exited before `srmd`. Fourth pass: overlay on (`app_su=on`) and loopback TCP start; Termux finds `PhantomSU su 1.0 (SRM1)` and creates a pending request (`id=1`), but it times out because policy has no Termux allow rule. No grant/policy change was made. Requires a real Termux uid 0 result on the target build; not closed by Manager or connection checks. |
| Saved policy vs observed app outcome | fixed, device verified | `AuthorizationStatus.kt` separates `Allowed by policy`/`Denied by policy` from `Access unverified` or `Denied for that recorded request` (only matching denial after latest decision); app-facing `su` warning from trusted jailbreak status. Device: Superuser cards and Details dialog show separation (`74`-`76`); no privileged status request added. |
| Consent integrity and stale confirmation | fixed, tested; historical incident open | `AuthorizationConsent.kt` validates one pending selection, rejects busy/service/session/UID/identity/scope changes before one write; `confirmInFlight` prevents double taps. `AuthorizationConsentTest` fake backend proves zero writes for non-confirming actions and exactly one matching decision for deliberate confirmation (shared-UID and single-package controls). Historical 03:14:52Z grant remains **unattributed**; baseline line 8638 to final 8842 had zero new decision ops on device. |
| Shared-UID scope disclosure | fixed, device + tests verified | Review dialog/card state provider root checks are per UID and affect every package sharing the UID; saved rule names selected package; no package-isolation claim. Device review `77-picker-review-shared-uid.png` shows `com.termux, com.termux.gui`, UID 10414 and `Allow for UID 10414`; Cancel/close left policy unchanged. |
| Picker search, discovery and no-side-effect review | pass on final artifact | Label `termux`, exact package `com.termux` and `github` each returned expected rows once; review/Cancel/close unchanged decisions; picker at 2.0 with keyboard open (`78`-`81`). Provider-failure/refresh on real device remains uninduced (unit-tested). |
| Large-font and landscape navigation | pass (label matrix); accessibility partial | Both styles × portrait/landscape × 1.0/1.15/1.3/1.5/1.75/2.0: 24/24 label checks passed, screenshots `matrix-*`; representative images visually checked. TalkBack, dynamic colors, reduced motion, translated layouts remain not run. |
| Full automated verification | passed | `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug :verifyS20Payload` BUILD SUCCESSFUL, exit 0; **283 tests in 47 suites**, 0 failures/errors/skipped; lint **35 warnings, 0 errors**; payload check passed. No CI run for uncommitted tree. |

### Second-pass stabilization (uncommitted, 2026-12-21)

| Item | Status | Evidence / gap |
| --- | --- | --- |
| Installed-app picker showed no Termux | fixed, device verified | Old shared-UID filter dropped any package whose UID had more than one package; `com.termux` shares uid 10414 with `com.termux.gui`. New `AppPickerModel` keeps shared-UID packages, stable `0:<package>` identity, exact package confirmation and warning. Device: Termux once by label and exact package search; `github` found GitHub plus two others; review/Cancel left policy at its two original rules. Evidence `45`, `49`-`59`, `73`. |
| Picker states, refresh and no-side-effect review | implemented, tested, device partially verified | Explicit loading/failure+Retry/no-eligible/no-match, active filters + Reset, shared-UID warning, generic icon/label fallback, resume/package-change refresh. Cancel/close was device-verified with identical policy before and after; provider disconnect/error recovery and process churn were unit-tested only. |
| Picker regression coverage | tested | `AppPickerModelTest` (8 tests) using a fake package source; `268` tests in `44` suites pass on the final tree. Full discovery/error/refresh fixture scenarios are covered at model level; Compose UI instrumentation is not run. |
| Update check failed on a working network | fixed, device verified | `fetch` ran blocking DNS/HTTPS on the main dispatcher; now `Dispatchers.IO`. Device reports `No published release was found for this project.` (HTTP 404) instead of `Could not resolve download host.` Failure states are unit-tested; download/installer handoff unavailable because no release exists. Evidence `47`, `60`. |
| Large fonts clip navigation and wrap Home cards | fixed, device verified (partial matrix) | Adaptive floating/standard bars and full-width Home cards at font scale >= 1.5. Captured floating 1.0/1.15/1.3/1.5/1.75/2.0, standard 2.0, picker 2.0 and landscape 2.0. Not every style/scale/orientation combination captured. Evidence `61`-`70`, `72`, `73`. |
| Onboarding repeated or lost state | fixed, device verified for upgrade; fresh install tested only | Base `4c8d435` had no onboarding pref, so the first dialog was expected. Versioned `ack_version` keeps legacy `seen=true` as version 1. Final upgrade did not re-prompt; fresh-install and revised-version behavior covered by `OnboardingTest`. |
| Unexpected Termux grant during validation | reverted; cause open | Audit showed `op=grant ... com.termux via=root-delegation` at 03:14:52Z with no Allow action issued by validation. Restored with `gateway.sh revoke 10414`; policy file matches the original two rules. See `71-termux-revoke.txt`. |
| Full automated verification | passed | `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug :verifyS20Payload` BUILD SUCCESSFUL, exit 0; 268 tests, 0 failures/errors/skipped; lint 35 warnings, 0 errors; `:verifyS20Payload` passed. Native rebuild tasks excluded (no Windows NDK). |

#### Remaining gaps after the second pass

- Production signing, independent clean native build, and release R8 validation
  (still missing zstd/xz classes) remain blocked.
- Manager lock runtime remains blocked without a secure device screen lock.
- TalkBack, dynamic colors, reduced motion, full style/scale/orientation matrix,
  provider-failure picker states, fresh-install onboarding, and update download/
  installer handoff were not run on device.
- Wider P1/P2 workflow checks (templates, backup UI restore/rollback, repository
  actions, module/ZIP install, audit export/share, authentication) remain
  unimplemented in part or unverified as listed below.
- Cause of the unexpected `com.termux` grant was not identified.

### Final parity pass (uncommitted working tree, after `4c8d435`)

This pass adds the remaining Manager-level items that do not need new privileged
behavior or device access. Nothing in this pass was installed or observed on the
SM-G986U1; verification is limited to JVM unit tests, compilation and lint.

| Requirement | Working-tree state | Verification / gap |
| --- | --- | --- |
| Navigation pill opacity 90% | Changed floating pill and selected highlight overlay from 80% to 90% opacity. | Source change; not visually checked on device. |
| Configurable navigation style | Added Floating (default) and Standard Material bottom bar, stored in appearance preferences, included in settings backup, and reflected in diagnostics. | Compiles; backup acceptance tested; device visual check pending. |
| Floating label clipping at large font scale | Floating items now share available width up to 340 dp instead of fixed 72 dp cells, keeping the 9 sp single-line label. | Source change; needs device check at 1.0/1.15/1.3/1.5/2.0 font scales and landscape. |
| In-app Manager update workflow | Added release asset parsing (size and SHA-256 digest), arm64-v8a APK selection, bounded public-HTTPS download with redirect checks and progress, cancellation and temp-file cleanup, SHA-256 verification, package name/versionCode/signing-certificate verification before handoff, explicit confirmation dialog, Android package installer handoff through FileProvider, unknown-sources guidance and failure reporting. No silent install. | `ManagerUpdateTest` covers asset selection, digest matches, redirects, progress, size mismatch, digest mismatch and cancellation cleanup; install handoff and live GitHub check are not device-verified. |
| Audit history date range and structured export | Added From/To `YYYY-MM-DD` inclusive date fields with validation, retention-window filter chip linked to the Settings retention setting, text and JSON export through SAF, and explicit text that the Manager keeps no local history and cannot clear device audit records. | `AuditViewTest` covers filtering, date parsing, JSON escaping/origin and invalid input; UI not device-verified. |
| Audit retention preference UI | Added 7/30/90-day retention setting to Settings (already included in settings backup). It filters the Manager audit view only; native log rotation is still unavailable. | Compiles; not device-verified. |
| Repository reordering and configuration import/export | Added Up/Down ordering, config export through SAF and validated import with duplicate/URL checks, confirmation and cache cleanup for removed sources. Saved order is now preserved by `decodeSources`. | `AuditViewTest` and `ReleaseReadinessTest` cover import validation and order; UI not device-verified. |
| Permission templates search, sorting and edit differences | Added search by name/id/rule, Name/Version sort, result count, and per-field change summary while editing. | Compiles; existing codec tests pass; UI not device-verified. |
| Module storage size and metadata | `moduleinfo` parser now accepts optional backend `size` and `updatedAt` fields and displays storage size, update time and total storage. The current srmd backend does not report module size, so cards state that size is not reported by this backend and total storage is unavailable. | `SrmFormat` parsing compiles; not device-verified; per-module size requires a backend change and prebuilt verification. |
| Settings organization | Added Navigation, Audit history and Developer options groups; backup, templates, repositories, diagnostics and About entries remain grouped. Strings are still mostly English. | Compiles; not device-verified. |
| Update/install safety boundaries | Update download requires an explicit SHA-256 digest and matching signer; non-matching package, older version or wrong package ID is rejected; the installer is opened only after user confirmation. | Unit-tested pure logic; Android installer path not device-verified. |

#### Remaining gaps after the final parity pass

- No current-build device screenshots, visual confirmation or before/after baseline.
- No Compose UI, Robolectric screenshot or automated visual regression suite.
- Manager lock runtime cannot be verified until the test device has a secure screen lock.
- Clear device audit records and native audit retention remain unavailable; the
  Manager cannot honestly present those as Manager-local deletion.
- Per-module storage size needs backend support in `srmd`; the Manager shows an
  explicit unavailable state until the backend reports it.
- User-created shortcuts to Manager screens are not implemented.
- Templates are local only and not applied to device grants.
- Full localization (all hardcoded Manager strings, plurals, long translated
  labels) remains incomplete.
- Release-variant R8/resource-shrinking output and release APK install/upgrade
  are not verified on device; production signing credentials and external
  ignored native helper libraries are still absent.

### Current working tree reassessment (uncommitted, after `4c8d435`)

| Finding / requirement | Working-tree state | Verification |
| --- | --- | --- |
| Release build could silently use debug signing | Fixed: release build requires complete release credentials; temporary CI test builds must pass `-PallowDebugSignedRelease=true`; debug builds always use debug key. The guard now applies to actual APK/AAB packaging tasks so non-packaging release tasks such as `compileReleaseKotlin` are not blocked. | Source review, Gradle configuration and release Kotlin compile check; release assembly intentionally not produced without credentials. |
| Shizuku shell reads stdout/stderr serially with no timeout | Fixed: concurrent stream drain, 180 s bounded wait, process destroy on timeout/cancel, exit 124 timeout result. | Compiled; not exercised on device. |
| Busy Manager actions were silently ignored; no operation cancel | Fixed: busy feedback message; active operation job can be cancelled; cancellation reports a state. | Compiled; unit tests cover controller behavior where existing; device untested. |
| Manager lock lacked Recent Apps protection and prompt cancellation | Fixed in source: `FLAG_SECURE` while enabled with existing flags restored; prompt cancelled on stop/dispose; `USE_BIOMETRIC` added. | Compiles; runtime remains blocked by the device's missing secure screen lock. |
| Ungated WebUI asset/navigation logs while debug is off | Fixed in source: asset, blocked request, external navigation and navigation-block logs are gated by `webUiDebugLogging`. | Compiled; needs logcat retest on device. |
| Floating nav `Superuser` label truncates at font scale 1.3/landscape | Changed item width to 72 dp and label to 9 sp with single line. | Compiled; needs visual device retest at font scale 1.3 and landscape. |
| Home shows contradictory root status and enabled Start | Fixed in source: Manager session state passed to Root access; shows `Root session active` and disables Start while active. | Compiled; needs device retest. |
| System status bar remained blue in dark/AMOLED/dynamic themes | Changed: theme applies status and navigation bar colors and icon appearance; removed post-composition `setupSystemBars` clobber. | Compiled; needs visual device retest. |
| Catalog had no offline/cached marker, last sync, connection test or update badge | Fixed in source: persisted last sync time, offline cache label, Test button with connection result, persistent search/source filter, update-date sort, installed-version comparison badge, built-in/custom source labels, external-link confirmation. | Core parts covered by `ReleaseReadinessTest`, `ModuleCatalogTest` and `CatalogMetadataTest`; UI and network behavior need device retest. |
| Update check failed on working network | Changed to pinned public HTTPS transport with validated address, bounded body, clear rate-limit handling, stable/pre-release channel, last successful timestamp, cancellation. | Unit tests cover parsing/comparison; live network check needs device retest. |
| Settings backup UI was missing | Added Backup and restore screen: SAF export/import, schema/integrity checks, preview, differences, selective settings/appearance/sources/templates, confirmation, cancellation, transactional rollback; authorizations/modules excluded. | Backup codec and new source-config/secret rejection tests pass; SAF UI not device exercised. |
| Template management UI was missing | Added local template screen: create, edit, duplicate, delete, import, export, validation, preview. Templates are not applied to device grants. | Codec tests pass; UI not device exercised. |
| Audit timestamps raw UTC; no pagination; no SAF save | Changed: localized timestamps, 50-entry pages, seven-day window, SAF save plus copy/share; clear-history and native retention remain explicitly unavailable. | Compiled; UI not device exercised. |
| Diagnostics redaction/preview/export | Added broader redaction (bearer, secret assignments, identifiers), Manager configuration/dependencies sections, preview, SAF save and share. | `ReleaseReadinessTest` and `PermissionTemplateBackupTest` pass; export UI not device exercised. |
| First-run onboarding | Added mandatory onboarding dialog covering support, dependencies, temporary sessions, security, data loss, limitations, recovery and diagnostics. | Compiled; UI not device exercised. |
| CI lacked lint and unconditional report retention | Added `:app:lintDebug` and artifact upload on `always()` for test and lint reports. | Workflow edited; verify on next CI run. |
| Docs for release, security, issues, recovery and devices | Added `CHANGELOG.md`, `SECURITY.md`, `KNOWN_ISSUES.md`, `RECOVERY.md`, `SUPPORTED_DEVICES.md`; updated README/README_ZH/checkpoint/matrix. | Reviewed. |
| Historical device findings 1–9 | Addressed in source where listed above; current build has no device retest. | Historical evidence remains build 36 only. |

#### Remaining gaps in the working tree

- No current-build device screenshots or visual confirmation; before/after baseline
  images for the new build are still missing.
- Manager lock runtime cannot be verified until the test device has a secure
  Android screen lock.
- Clear device audit history, native audit retention, per-module size from the
  backend, user-created shortcuts and full localization are not implemented.
- Alternate navigation style and in-app APK download/installer handoff are now
  implemented in source but not device-verified.
- Templates are local only and not synchronized to device grants.
- No Compose screenshot tests or automated visual regression suite.
- Release signing credentials and external ignored native helper libraries are
  still prerequisites for an independent production release.

### Historical P0-A — Manager UI recovery (build 36 at `4c8d435`)

| Item | Status | Evidence / gap |
| --- | --- | --- |
| Inset rounded floating navigation, compact selected treatment | source, tested (presentation), device verified | `PhantomSuApp.kt`; earlier `6f81f74` shape restored. Observed on `SM-G986U1` in light, dark, AMOLED, dynamic colors and landscape: rounded floating bar above the gesture pill, compact selected pill. **Finding:** at system font scale 1.3 and in landscape the "Superuser" label truncates to "Superus...". See screenshots 01–06, 43–46, 49. |
| Four top-level destinations, one scaffold/app bar | source, tested (presentation), device verified | Home/Superuser/Modules/Settings visited; one app bar per tab, repositories and detail pages own a single back arrow. |
| Back/origin behavior from repositories, SU log, module detail/actions/WebUI | source, device verified (partial) | Settings → Repositories → Back returned Settings with scroll position; Modules → Repositories → Back returned Modules with scroll position and preserved Sources tab state; WebUI Back returned Modules; SU log Back returned Superuser; Run logs Back returned Settings; module Remove dialog Cancel preserved state. Module detail/action page was not exercised; only Remove and WebUI controls were tested. |
| Home hierarchy: session status, grant/module counts, compact device info | source, tested (presentation), device verified | Active state: banner `started pid=9170 · harness upgraded srm=0.4.0 manager=0.1 (36) · old srmd stopped`, card `Root session active`, counts `2` Superusers and `5` Modules, device `SM-G986U1`, Android `13 (API 33)`, Kernel `4.19.113-27095354`. Permission-required state showed `—` for both counts. **Finding:** the lower Root access card says `Device profile available` and leaves `Start root session` enabled while the top card says `Root session active`; the warning says not to start another session. The button was not tapped. |
| Capability-aware power menu on Home | historical pass, device verified (unsupported) | Screenshot 32, before scoped soft restart was added: the Home power dialog listed both restart options unavailable and offered no full reboot substitute. The uncommitted tree now exposes soft restart in Manager → Diagnostics; the host Home dialog text points there. |
| Internal details in Diagnostics | source, device verified | SELinux mode controls, jailbreak controls, ADB root, Zygisk status/controls and BPF diagnostic are on Diagnostics. Live values observed: SELinux effective permissive, jailbreak active, Zygisk `Skipped · legacy provider only`, BPF stopped, `/data/adb` readable, mount probe refused. No privileged control was tapped. |
| Visual comparisons at all viewport/theme/state combinations | partial (device captures; pending baseline/harness) | Device captures recorded in `docs/device-screenshots/sm-g986u1/` using `adb exec-out screencap -p` and `uiautomator dump`: 1080×2400 override, density 450, gesture navigation (`navigation_mode=2`), system font scale 1.3, portrait and landscape, light/dark/AMOLED/dynamic, loading/permission-required/active, empty, error and dialog states. Still missing: before/after images from the earlier `6f81f74` revision, font scale 1.0 comparison, emulator/rendered-preview checks, and automated screenshot tests. |

### P0-B — Reliability and compatibility

| Item | Status | Evidence / gap |
| --- | --- | --- |
| Checked-in `srm/prebuilt/android/SHA256SUMS` verified independently | source, tested (Gradle task + host + CI) | `prepareSrmHarnessAssets` verifies each binary against committed checksums before staging; CI runs `sha256sum -c`. Device launch staged and upgraded the harness to `srm=0.4.0` (`started pid=9170 · harness upgraded srm=0.4.0 manager=0.1 (36) · old srmd stopped`). |
| Generated manifest separate from committed checksums; corrupt/missing rejected | tested | `HarnessDeployerTest` (hash mismatch exit 65, incomplete/missing inputs, staging failure cleanup). |
| Interrupted upgrades, preserved runtime data, serialized concurrent retries | tested (host), device partial | `HarnessDeployerTest` asserts `db/` and `pfd/` preservation and rollback; `ReliabilityStateTest` runs concurrent deploys and observes one staging/swap. On device the live Manager upgraded the existing harness and preserved existing modules/grants/session; interrupted-upgrade interruption was not induced. |
| Repeated refresh / failure message preservation | source, device partial | `ManagerController` queues refresh while busy and surfaces service failure detail. Rotation preserved Settings scroll/state; Catalog refresh and About error and success paths were seen. Queued-refresh error retention and process-death recreation were not forced on device. |
| Separate Shizuku unavailable, permission missing, verification failed, service offline, session inactive | source, tested, device verified (partial) | Permission-required state observed twice: initially after reinstall, and after `pm grant` alone (`pm grant` sets the Android permission but Shizuku still denied until the app was enabled in the Shizuku UI). Active state after Shizuku authorization. Unavailable/verification-failed/service-offline/session-inactive states were not separately induced on device. |
| Ordinary navigation does not start new privileged work | source, device verified (navigation only) | Tab switching, Back, scrolling and dialogs kept `Root session active` and `Manager sessions: 1`; only the existing service refresh occurred on launch. No start/stop/reboot action was invoked. |
| Accurate SU compatibility claims (README, Settings, app picker) | source, device verified | Settings Compatibility card shows the single-test-app wording; app picker states Android user 0 only and work profiles unsupported. |
| Disable vs uninstall lifecycle and preserved data | tested (host C); device not exercised | `srm/tests/test_srm.c` lifecycle test: disable/enable/restore keep data and do not run `uninstall.sh`; immediate removal runs it. Device module cards showed enabled/disabled states; enable/disable/remove were deliberately not applied. Shipped ARM64 behavior remains unverified beyond this observation. |
| Userspace reboot vs emulated soft restart | historical pass, device verified (unsupported) | Screenshot 32, before scoped soft restart was added: both options were shown unavailable and no full reboot was offered. Current implementation is tracked in the restart row above. |

### P1 — Module management

| Item | Status | Evidence / gap |
| --- | --- | --- |
| Read-only catalog, standard/non-free sources, custom HTTPS editor, filter, refresh, cache | source, tested, device verified (partial) | Catalog loaded 25 modules from KernelSU Next; Sources showed standard enabled, non-free disabled, restore defaults and Add repository. Add repository dialog shows URL field and guidance. Refresh after 6 s left 25 modules; no visible offline/cached marker or error state was shown. Custom source was not added. Screenshots 38, 40, 41, 51. |
| Release metadata, validated homepage/donation/download links, stars, missing metadata | source, tested, device verified | Bindhosts detail dialog showed `Version: Not provided by this source`, `Stars: Not provided by this source`, `Changelog: not provided by this source`, `Source: KernelSU Next`, `Project page` and the compatibility/update-state disclaimer. No download button is present. Screenshot 39. |
| Sort preferences, changelog, version comparison | source, tested; device partial | Sort control shows `Name A–Z`; sort menu/cycling was not exercised on device. Core tests cover stars/version/name. |
| Update badges and update checks against installed modules | partial (missing) | Device detail dialog explicitly says update state needs an installed-version comparison; standalone catalog has no installed-version badge yet. |
| Cancellable downloads with progress, retry, integrity/origin checks, explicit package review and user-confirmed installer handoff | missing (partial source) | Device catalog detail only offers Project page; no in-app downloader, progress, integrity check, package review or installer handoff exists. |
| Manager 16 MiB limit resolved / bounded memory up to native 128 MiB | source, tested; device end-to-end not verified | `ManagerRepository.installModuleZip` streams 384 KiB base64 chunks with 128 MiB limit matching `srmd.c`/`ksud.c`; `ModuleInstallStreamTest` covers empty, unknown length, exact boundary, one byte over, cancellation cleanup. Device UI states 128 MiB; no package was selected/installed. |
| ZIP preflight: traversal, absolute/backslash paths, symlinks, duplicates, malformed, expansion bounds | source, tested | `ModuleZipValidator` spools at most 128 MiB to a temporary file, inspects central-directory metadata with Commons Compress `ZipFile` and bounds expanded size/ratio; `ModuleZipValidatorTest` covers valid, traversal, absolute, backslash, duplicate, raw Unix symlink, empty and non-ZIP inputs. Device preflight not exercised. |
| Multiple ZIP selection, sequential queue, per-item outcomes | source (partial); device picker verified | `OpenMultipleDocuments` + sequential `installModules` with per-item summary; user-visible queue list/cancel control not yet implemented beyond operation cancellation on dispose. Device `Install session package(s) (.zip)` opened DocumentsUI showing recent files (screenshot 26); no file was selected, so multi-select/queue outcomes were not verified on device. |
| Installed configuration intact after failed update | partial (unverified) | Deferred to native installer behavior; no destructive pre-clean in Manager. Native failure recovery needs device validation. |
| Module size/pending changes/metamodule/conflict warnings | partial; device verified (partial) | Device module cards show title, id, state, version/author, description, Enable switch, WebUI/Remove where present. **Finding:** no per-module size is shown. Remove dialog (`Remove webprobe?`) warns that removal is deferred to the next root service start and can be restored; Cancel closed it without changes. No pending removal/conflict warning state was active. Per-module size reporting and user-created shortcuts remain missing. Screenshots 05, 21, 22, 25. |
| WebUI presentation/insets/navigation/file chooser/downloads | source (partial); device verified (chooser/insets) | Device test used a temporary inert page in the existing Web Probe fixture (restored to `<html>ok</html>` afterwards). File input opened DocumentsUI (`com.google.android.documentsui`); selecting `Connect_debug_log.txt` returned to WebUI and the page displayed the selected filename. `ksu.fullScreen(true)` + `ksu.enableInsets(true)` hid the app bar/status/nav bars and applied safe top padding; OFF restored the app bar/status/nav bars. WebUI Back/Close returned to Modules. Download rejection and external navigation were not exercised. Screenshots 27–30. |
| WebUI debug opt-in, off by default | source; device verified **failed** | Diagnostics shows WebUI debug logging off by default (screenshot 54). **Finding:** with the toggle off, opening Web Probe still emitted logcat lines `I PhantomWebUI: asset webprobe/index.html -> 200 15B text/html` and `W PhantomWebUI: asset webprobe/favicon.ico -> 404 srm: ERR webroot file not found`. The WebViewClient asset/external-navigation logs in `ManagerApp.kt` are not gated by `webUiDebugLogging` (the bridge logs are gated). This does not meet the opt-in requirement. |

### P2 — Application management and Manager access

| Item | Status | Evidence / gap |
| --- | --- | --- |
| Picker, durations, deny/revoke, search, system visibility, per-app controls | source, device verified (display only) | Superuser shows 2 authorized apps (aShell You uid 10019, PhantomSU uid 2000), Details/Revoke buttons, Umount modules toggle, search field, pending requests empty state and denied apps empty state. Picker opened full-screen with Refresh/Close, search, `Show system apps` (off) and user-0 note; visible packages were not system packages per `pm list packages -s`. Grant/deny/revoke/umount actions were not changed. Screenshots 04, 33, 34, 36. |
| Compact application detail with grant/expiry/overlay summary and last access | source, device verified | aShell You detail dialog showed Package, UID, `Grant: always`, `Expiry: no expiry (revoke manually)`, `Module overlay: visible`, `Last access in loaded audit view: No loaded audit event`, permission summary, Umount modules, Close/Deny/Revoke. Screenshot 35. |
| Persistent filters/app visibility | partial | Search is saveable; dedicated persistent filter preferences not added. App picker system visibility toggle is present. |
| Permission profiles separate from kernel configuration | source, tested | `PermissionTemplate`/`PermissionTemplateCodec` versioned JSON validation, duplication, differences; `PermissionTemplateBackupTest`. |
| Template creation/edit/delete/import/export UI and reviewed synchronization | missing | Core codec exists; no template screen was present in the visited Manager UI. UI and synchronization flow are not implemented. |
| User 0 vs work profile clarity | source, device verified | Superuser and picker state user 0 only and work profiles unsupported; backend still cannot enforce other users/work profiles. |
| Biometric/device-credential Manager lock; immediate/1/5 min relock | source; device unavailable (blocked) | Device has no secure Android screen lock, so Settings shows the Manager lock toggle disabled with `Set an Android screen lock to enable the Manager lock.` (screenshots 06, 43). The credential prompt, immediate/1/5 minute relock, backgrounding, process recreation and cancellation paths could not be exercised without setting a device screen lock. This is a device prerequisite, not a passing runtime result. |

### P3 — Recovery, audit and diagnostics

| Item | Status | Evidence / gap |
| --- | --- | --- |
| Versioned backups with identity/schema/integrity validation, no credentials/sessions | source, tested | `BackupCodec` + `BackupDocument`; tests cover roundtrip, tamper, wrong identity, secret-key rejection, selective restore, diff. |
| Backup export/import UI, preview, selective restore, interruption recovery | missing | Core only; no backup UI/file picker/write flow was present in the visited Manager screens. |
| Bounded audit history, existing filters/copy, event details | partial; device verified (partial) | Audit log showed 200 loaded entries, explicit `Showing the latest 200 lines...` limitation, application/detail filter (`boot-hook` filtered from 200 to 9, then persisted copy count 3 after refresh), time chips, Copy results, event detail text, and Export. Export opened the Android Sharesheet with the filtered three-line preview. **Finding:** timestamps are raw UTC ISO strings (`2026-12-20T05:05:28Z`), not localized; true pagination, confirmed clearing and native retention remain missing. Screenshots 16, 17, 53. |
| Redacted diagnostics archive and preview offline | source, tested, device verified | Preview dialog showed `PhantomSU diagnostics archive v1 (redacted by default)` with build `0.1`/`36`, model `SM-G986U1`, Android 13 (SDK 33), kernel `4.19.113-27095354`, service `READY`, capabilities, inventory counts and pending/error sections; Close/Share buttons present. No credentials or session tokens were visible in the viewed preview. Screenshot 15. |
| Power menu completion | source, device verified (unsupported) | See P0-A/P0-B; screenshot 32. |

### P4 — Manager experience

| Item | Status | Evidence / gap |
| --- | --- | --- |
| Settings hierarchy and component styling | source, device verified | Appearance, Language, Security, Root configuration, Modules, System and Compatibility groups observed; screenshots 06–08. |
| Wallpaper colors, AMOLED, system/light/dark choices | source, device verified | Light, Dark and true-black AMOLED backgrounds rendered; dynamic wallpaper colors changed accents (screenshots 43–46) and were restored to System with dynamic/AMOLED toggles off. **Finding:** the system status bar stayed bright blue in dark, AMOLED and dynamic themes while the app surfaces changed. |
| Navigation/banner preferences | partial; device verified (banner) | Service status banner toggle present; banner was dismissed and stayed hidden while navigating tabs. Navigation remains the restored floating style; no alternate style switch exists. |
| Language selection, plurals, localized times | partial; device verified (partial) | 中文 chip was selectable and System restored (screenshot 48). Visible Settings/UI strings remained English; audit timestamps are raw UTC (`...Z`); the `pending_requests` plural was not exercised. Full localization and plurals remain partial. |
| Manager update checks, notes, progress, cancellation, installer handoff | partial; device verified (error path) | About shows `0.1 (36)`, UID 10130, ABI list and SRM backend with `Check for updates` and temporary-build signer warning. **Finding:** tapping Check for updates showed `Could not reach the update service. Try again later.` (screenshot 20) even though the device could ping `api.github.com` and `raw.githubusercontent.com`. No in-app APK download, progress, cancellation of a real update or installer handoff is implemented. |
| Developer diagnostics grouping | source, device verified | Developer diagnostics card with WebUI debug toggle present; device controls separated in Diagnostics; toggle renders off by default (screenshot 54). The debug-log gating failure is recorded under P1. |
| WebUI debug opt-in disabled by default | source; device verified **failed** | Toggle visually off by default, but asset logs still appear in logcat; see P1 and Finding 1 below. |
| Re-run P0 visual comparison | partial (device captures) | Device screenshots captured after screen changes; before/after baseline images from `6f81f74` and automated screenshot diff checks remain missing. |

### Device verification — SM-G986U1 (2026-12-20)

Environment observed:
- Device `R5CN102RCQZ`: `SM-G986U1`, Android 13 (API 33), kernel
  `4.19.113-27095354`, arm64-v8a, 1080×2400 `wm size` override, density 450,
  gesture navigation (`navigation_mode=2`), system font scale 1.3 (original
  device value; left unchanged).
- Installed `PhantomSU-v0.1(36)-arm64-v8a-debug.apk` (versionCode 36). The old
  installed versionCode 28 debug APK had a different debug signing certificate,
  so `adb install -r` failed with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`. Its app
  data was backed up outside the repository (`phantomsu-appdata-backup.tar`),
  then the old package was uninstalled and the new debug build installed.
- Shizuku `13.6.0.r1086` was running. PhantomSU's Shizuku permission was denied
  after reinstall; `pm grant` alone did not satisfy Shizuku, so PhantomSU was
  enabled in the Shizuku application-management UI.
- An existing root session was active. On launch the Manager reported
  `started pid=9170 · harness upgraded srm=0.4.0 manager=0.1 (36) · old srmd
  stopped` and showed `Root session active`.
- No exploit/root-session start, reboot, module install/remove/enable toggle,
  grant/revoke/deny, ZIP install or privileged Diagnostics control was invoked.
  No restart action was confirmed.
- The temporary WebUI probe page was written only to the inert `webprobe`
  fixture webroot and restored to its original `<html>ok</html>` content.
  Theme, language and rotation were returned to their original values.

Screenshots: [`docs/device-screenshots/sm-g986u1/`](device-screenshots/sm-g986u1/)
(51 PNGs captured with `adb exec-out screencap -p`; UI structure was also
checked with `uiautomator dump`). Key references:
- Home permission-required and still-denied: `01-home-permission-required.png`,
  `02-home-shizuku-still-denied.png`; active service: `03-home-service.png`;
  lower Home/device info: `50-home-lower.png`.
- Superuser list/rules/detail/picker/SU log: `04`, `33`, `34`, `35`, `36`, `37`.
- Modules list/lower/remove dialog/install picker: `05`, `21`, `22`, `25`, `26`.
- WebUI probe normal/chooser/selected/full+insets: `24`, `27`, `28`, `29`, `30`.
- Power menu: `32`.
- Repositories/catalog/detail/sources/add/refresh: `38`, `39`, `40`, `41`, `51`.
- Diagnostics/audit/archive/export/developer: `09`–`17`, `53`, `54`.
- Settings groups/themes/language/landscape/restored: `06`–`08`, `42`–`46`,
  `48`, `49` (restored state verified by UI dump after 46/48).
- About/update error/Run logs empty: `18`, `19`, `20`, `52`.

#### Findings from the device pass

1. **WebUI debug logging leaks while off (P4/P1).** With the Diagnostics toggle
   off, logcat recorded `I PhantomWebUI: asset webprobe/index.html -> 200 15B
   text/html` and `W PhantomWebUI: asset webprobe/favicon.ico -> 404 ...`.
   `ManagerApp.kt` WebViewClient asset and external-navigation logs are not
   gated; the bridge logs are gated. The opt-in requirement is not met.
2. **“Superuser” navigation label truncates (P0-A).** At the device's original
   font scale 1.3 (and in landscape) the floating navigation shows `Superus...`.
   The earlier navigation shape is restored, but the long label is clipped.
3. **Home shows contradictory root status (P0-A/P0-B).** While the top card
   reports `Root session active`, the lower Root access card reports
   `Device profile available` with `Shizuku Ready` and leaves `Start root
   session` enabled. Its text says a supported profile or ready Shizuku
   connection alone does not mean root is active, then warns not to start
   another session if a chain is already active. The button was not tapped;
   this risks a duplicate start prompt or action.
4. **Update check fails on a working network (P4).** Check for updates showed
   `Could not reach the update service. Try again later.` while device ping to
   `api.github.com` and `raw.githubusercontent.com` succeeded. The error path
   renders correctly; the cause was not diagnosed and no update handoff exists.
5. **Catalog lacks visible offline/cached state and update/download actions
   (P1).** Refresh left 25 modules without a visible cached/offline marker or
   error; module detail accurately reports missing version/stars/changelog but
   has no download, review or update badge.
6. **Manager lock is blocked by device state (P2).** The device has no secure
   Android screen lock, so the Manager lock control is disabled with guidance.
   Credential prompt, relock timers, backgrounding and process recreation were
   not testable and must not be claimed as device verified.
7. **Theme system bar remains blue (P4).** Dark, AMOLED and dynamic themes
   change app surfaces and accents, but the status bar stays bright blue.
8. **Audit times are raw UTC, and retention/clear/pagination are absent (P3/P4).**
   Rows show `2026-12-20T05:05:28Z`-style timestamps rather than localized
   times; the newest-200-lines warning is accurate.
9. **Missing UI/product pieces confirmed absent (P1–P4).** No catalog
   downloader/review handoff or update badges, no template management UI, no
   backup export/import/selective-restore UI, no per-module size display, and no
   in-app Manager APK download/installer handoff was present.

### Verification summary

- Host C/integration tests: clean rebuild and `make -C srm test-c` passed at
  `ed6a627` (`test_srm`: 161 checks, `test_ksud`: 67, `test_selinux_stage`: 100,
  `test_bpf_diag`: 29, `test_zygisk`: 124, 0 failures, `integration ok`).
- JVM/Robolectric unit tests: `:app:testDebugUnitTest` passed at `3d29933` with
  214 tests, 0 failures, 0 errors, 0 skipped (1m41s). This includes the new
  `CatalogMetadataTest`, `ModuleZipValidatorTest`, `PermissionTemplateBackupTest`,
  `ReliabilityStateTest`, `ModuleInstallStreamTest`, `HarnessDeployerTest`,
  `ServiceStateTest`, `UpdateCheckerTest`, `DiagnosticsArchiveTest` and existing
  suites.
- CI: non-release `.github/workflows/manager-checks.yml` passed for
  `Release-Candidate` at `ed6a627` in run
  [50582904495](https://github.com/Ragnarok93/PhantomSU/actions/runs/50582904495)
  (checksums, `make -C srm test-c`, `:app:testDebugUnitTest`; no signing
  credentials). Two earlier runs of the new workflow failed and were fixed
  without weakening checks: missing host C test dependencies (`libsepol-dev`,
  `pkg-config`, `zlib1g-dev`) and the missing `<grp.h>` include in `srmd.c`.
  Existing release workflow remains restricted to `main`/PRs to `main`.
- Debug APK build/install on `SM-G986U1`: `:app:assembleDebug` succeeded
  (6m14s) and `PhantomSU-v0.1(36)-arm64-v8a-debug.apk` installed and launched.
- Device UI verification: completed for the screens and states listed above,
  with 51 screenshots and findings recorded. No live privileged operation,
  restart, policy change or provider behavior test was run.
- Release-variant assembly/lint and automated Compose screenshot checks were
  not run in this environment; see remaining prerequisites.

### Remaining device checks / missing prerequisites

1. **Visual baseline and automation** — no before/after images from `6f81f74`,
   no font-scale-1.0 capture, and no repeatable automated screenshot/diff
   harness are available; device screenshots are captured manually with adb.
2. **Manager lock** — requires an Android secure screen lock on the test device.
   Credential prompt, immediate/1/5 minute relock, backgrounding, process
   recreation, cancellation and unavailable-credential recovery remain
   unverified.
3. **Privileged action paths not exercised** — grant duration, deny, revoke,
   umount modules, module enable/disable/remove/restore, ZIP multi-install and
   128 MiB boundary, failed-update configuration preservation, and Zygisk
   provider behavior need controlled device validation with inert fixtures.
4. **Shipped SRM replacement** — disable/remove lifecycle is host-tested only;
   device enable/disable/remove were not applied. The live harness upgrade to
   `srm=0.4.0` was observed, but shipped-binary lifecycle equivalence still
   needs verification.
5. **Missing UI/product pieces** — catalog downloader/review handoff and update
   badges, template management UI, backup import/export/selective UI,
   paginated/clearable audit backend, localized times/plurals/full
   localization, per-module size/shortcuts, and Manager APK download/installer
   handoff.
6. **Open findings to fix and retest** — ungated WebUI asset logs while debug is
   off; truncated `Superuser` nav label at font scale 1.3/landscape; contradictory
   Home root-status/Start button state; update-check network failure; blue
   system status bar in dark/AMOLED/dynamic themes; no cached/offline marker in
   Catalog.
7. **Release checks** — release signing, release-variant assembly/signing
   compatibility and lint were not run locally; production signing must stay
   on `main`.
8. **Release CI** — non-release Manager checks pass, but no release build/signing
   run was triggered for this branch (production signing stays restricted to
   `main`).

### Out of scope / excluded

- Zygisk implementation and provider behavior (existing controls, per-app
  settings and interfaces preserved; no parser/device compatibility inferred
  from unit tests).
- Exploit, privilege acquisition, injection, concealment, kernel/firmware
  mechanisms and any new privileged command surface.

## Pass 17 note (2026-12-22)

- Async "Pin again" eligibility now derives from `shortcutPinRetryEligible` (settled phase + exact current shortcut id); 352 Manager tests pass.
- CI aggregate failure is deferred until SRM, JVM, lint and compile all finish; uploads require files.
- At Pass 17 the source used `0770`/GID 2000 and the phone still showed `0737`. See the Pass 45 observation above.
- Build stays internal. See `FINDINGS-pass17.md`.

## Pass 18 note (2026-12-22)

- CI wiring and synthetic aggregate gate validated; fixture dispatch-only. Lint base 67 vs changed 69 (+2 new test deps). Tests 352/55 pass. `compileReleaseKotlin` passes; full assemble blocked by missing NDK/Rust.
- Compose UI test blocked by Robolectric activity resolution. Shared eligibility logic unit-tested.
- Device, recovery, signing and directory migration remain open. Candidate internal.

## Pass 19 note (2026-12-23)

- Compose tests restored and passing (host smoke + 2 retry). 355 tests/57 suites. Lint 69 warnings (67 baseline + 2 deps). `compileReleaseKotlin` passes; assemble blocked by missing NDK/Rust.
- CI failure matrix validated locally (16 combos). Real runner run unavailable.
- Device, recovery, signing, directory migration remain open. Candidate internal.

## Historical summary — pass 20 (uncommitted on `4b011e5`, 2026-12-23)

Branch `Release-Candidate`, HEAD `4b011e5` (remote unchanged); pass-20 work is
uncommitted on top of passes 17-19. Host checks from a disposable clean copy:
**356 tests in 57 suites**, 0 failures/errors/skips; lint **0 errors, 69
warnings, 9 hints**; `:app:compileReleaseKotlin` BUILD SUCCESSFUL. Full
assemble remains blocked by missing NDK/Rust.

| Capability | Upstream source | PhantomSU implementation | Artifact | Test | Result | Remaining limitation |
| --- | --- | --- | --- | --- | --- | --- |
| Manager Compose UI tests | KernelSU-Next Manager UI patterns | `HostSmokeComposeTest` + 3 `ShortcutRetryComposeTest` methods (delayed callback, timeout, late callback after dismissal) under Robolectric API 33; fake publisher/session, deterministic clocks | Source tree + clean-copy reports in `pass20/` | 356 tests/57 suites, 0 failures | **host tested** | No device/emulator run; accessibility/translated layouts pending |
| Shortcut retry eligibility | KernelSU-Next shortcut patterns | `shortcutPinRetryEligible` authoritative for both label and retry; late callback after dismissal ignored; selection changes covered | Source tree | Unit + Compose regression | **host tested** | Samsung repeat-prompt behavior still pending on device |
| CI aggregate failure handling | Workflow checks | Deferred aggregate step, strict uploads (`if-no-files-found: error`); local truth table matches (16 combos) | `.github/workflows/manager-checks.yml` + fixture | Local simulation | **local verified** | Fixture absent on `main`; runner verification blocked on authorization |
| Directory permissions | Module framework | Source uses mode `0770` with GID 2000 | Source tree | Fixture-level | **partial at Pass 20** | The earlier phone observation was `0737`. See B5 above for the later record. |
| Production release | Release process | Debug-signed internal artifacts only | Build 46 `2c0e6111...` | Host checks | **blocked** | Production signing, clean native rebuild, device verification open |

Candidate remains internal.
