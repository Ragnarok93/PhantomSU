# PhantomSU Manager parity matrix

Reference: KernelSU-Next v3.4.2 Manager and supported Jailbreak Mode behavior.
Target: Galaxy S20+ `SM-G986U1`, Snapdragon 865, ARM64, Android 13,
kernel `4.19.113-27095354`, locked bootloader, temporary sessions.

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

## P0-A — Manager UI recovery

| Item | Status | Evidence / gap |
| --- | --- | --- |
| Inset rounded floating navigation, compact selected treatment | source, tested (presentation), device verified | `PhantomSuApp.kt`; earlier `6f81f74` shape restored. Observed on `SM-G986U1` in light, dark, AMOLED, dynamic colors and landscape: rounded floating bar above the gesture pill, compact selected pill. **Finding:** at system font scale 1.3 and in landscape the "Superuser" label truncates to "Superus...". See screenshots 01–06, 43–46, 49. |
| Four top-level destinations, one scaffold/app bar | source, tested (presentation), device verified | Home/Superuser/Modules/Settings visited; one app bar per tab, repositories and detail pages own a single back arrow. |
| Back/origin behavior from repositories, SU log, module detail/actions/WebUI | source, device verified (partial) | Settings → Repositories → Back returned Settings with scroll position; Modules → Repositories → Back returned Modules with scroll position and preserved Sources tab state; WebUI Back returned Modules; SU log Back returned Superuser; Run logs Back returned Settings; module Remove dialog Cancel preserved state. Module detail/action page was not exercised; only Remove and WebUI controls were tested. |
| Home hierarchy: session status, grant/module counts, compact device info | source, tested (presentation), device verified | Active state: banner `started pid=9170 · harness upgraded srm=0.4.0 manager=0.1 (36) · old srmd stopped`, card `Root session active`, counts `2` Superusers and `5` Modules, device `SM-G986U1`, Android `13 (API 33)`, Kernel `4.19.113-27095354`. Permission-required state showed `—` for both counts. **Finding:** the lower Root access card says `Device profile available` and leaves `Start root session` enabled while the top card says `Root session active`; the warning says not to start another session. The button was not tapped. |
| Capability-aware power menu on Home | source, device verified (unsupported) | Screenshot 32. Dialog lists `Android userspace reboot` as unavailable because Android reports no support, and `KernelSU-Next emulated soft restart` as unavailable with no emulated interface; only `Cancel` is offered; no full reboot substitute. Cancel left the active session and pending UI unchanged. No restart was requested. |
| Internal details in Diagnostics | source, device verified | SELinux mode controls, jailbreak controls, ADB root, Zygisk status/controls and BPF diagnostic are on Diagnostics. Live values observed: SELinux effective permissive, jailbreak active, Zygisk `Skipped · legacy provider only`, BPF stopped, `/data/adb` readable, mount probe refused. No privileged control was tapped. |
| Visual comparisons at all viewport/theme/state combinations | partial (device captures; pending baseline/harness) | Device captures recorded in `docs/device-screenshots/sm-g986u1/` using `adb exec-out screencap -p` and `uiautomator dump`: 1080×2400 override, density 450, gesture navigation (`navigation_mode=2`), system font scale 1.3, portrait and landscape, light/dark/AMOLED/dynamic, loading/permission-required/active, empty, error and dialog states. Still missing: before/after images from the earlier `6f81f74` revision, font scale 1.0 comparison, emulator/rendered-preview checks, and automated screenshot tests. |

## P0-B — Reliability and compatibility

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
| Userspace reboot vs emulated soft restart | source, unsupported (emulated), device verified (unsupported) | Screenshot 32: both restart options accurately shown unavailable; no full reboot offered. |

## P1 — Module management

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

## P2 — Application management and Manager access

| Item | Status | Evidence / gap |
| --- | --- | --- |
| Picker, durations, deny/revoke, search, system visibility, per-app controls | source, device verified (display only) | Superuser shows 2 authorized apps (aShell You uid 10019, PhantomSU uid 2000), Details/Revoke buttons, Umount modules toggle, search field, pending requests empty state and denied apps empty state. Picker opened full-screen with Refresh/Close, search, `Show system apps` (off) and user-0 note; visible packages were not system packages per `pm list packages -s`. Grant/deny/revoke/umount actions were not changed. Screenshots 04, 33, 34, 36. |
| Compact application detail with grant/expiry/overlay summary and last access | source, device verified | aShell You detail dialog showed Package, UID, `Grant: always`, `Expiry: no expiry (revoke manually)`, `Module overlay: visible`, `Last access in loaded audit view: No loaded audit event`, permission summary, Umount modules, Close/Deny/Revoke. Screenshot 35. |
| Persistent filters/app visibility | partial | Search is saveable; dedicated persistent filter preferences not added. App picker system visibility toggle is present. |
| Permission profiles separate from kernel configuration | source, tested | `PermissionTemplate`/`PermissionTemplateCodec` versioned JSON validation, duplication, differences; `PermissionTemplateBackupTest`. |
| Template creation/edit/delete/import/export UI and reviewed synchronization | missing | Core codec exists; no template screen was present in the visited Manager UI. UI and synchronization flow are not implemented. |
| User 0 vs work profile clarity | source, device verified | Superuser and picker state user 0 only and work profiles unsupported; backend still cannot enforce other users/work profiles. |
| Biometric/device-credential Manager lock; immediate/1/5 min relock | source; device unavailable (blocked) | Device has no secure Android screen lock, so Settings shows the Manager lock toggle disabled with `Set an Android screen lock to enable the Manager lock.` (screenshots 06, 43). The credential prompt, immediate/1/5 minute relock, backgrounding, process recreation and cancellation paths could not be exercised without setting a device screen lock. This is a device prerequisite, not a passing runtime result. |

## P3 — Recovery, audit and diagnostics

| Item | Status | Evidence / gap |
| --- | --- | --- |
| Versioned backups with identity/schema/integrity validation, no credentials/sessions | source, tested | `BackupCodec` + `BackupDocument`; tests cover roundtrip, tamper, wrong identity, secret-key rejection, selective restore, diff. |
| Backup export/import UI, preview, selective restore, interruption recovery | missing | Core only; no backup UI/file picker/write flow was present in the visited Manager screens. |
| Bounded audit history, existing filters/copy, event details | partial; device verified (partial) | Audit log showed 200 loaded entries, explicit `Showing the latest 200 lines...` limitation, application/detail filter (`boot-hook` filtered from 200 to 9, then persisted copy count 3 after refresh), time chips, Copy results, event detail text, and Export. Export opened the Android Sharesheet with the filtered three-line preview. **Finding:** timestamps are raw UTC ISO strings (`2026-12-20T05:05:28Z`), not localized; true pagination, confirmed clearing and native retention remain missing. Screenshots 16, 17, 53. |
| Redacted diagnostics archive and preview offline | source, tested, device verified | Preview dialog showed `PhantomSU diagnostics archive v1 (redacted by default)` with build `0.1`/`36`, model `SM-G986U1`, Android 13 (SDK 33), kernel `4.19.113-27095354`, service `READY`, capabilities, inventory counts and pending/error sections; Close/Share buttons present. No credentials or session tokens were visible in the viewed preview. Screenshot 15. |
| Power menu completion | source, device verified (unsupported) | See P0-A/P0-B; screenshot 32. |

## P4 — Manager experience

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

## Device verification — SM-G986U1 (2026-12-20)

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

### Findings from the device pass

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

## Verification summary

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

## Remaining device checks / missing prerequisites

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

## Out of scope / excluded

- Zygisk implementation and provider behavior (existing controls, per-app
  settings and interfaces preserved; no parser/device compatibility inferred
  from unit tests).
- Exploit, privilege acquisition, injection, concealment, kernel/firmware
  mechanisms and any new privileged command surface.
