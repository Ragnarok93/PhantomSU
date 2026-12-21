# SM-G986U1 validation — 2026-12-21

> A fourth pass on the same day (`FINDINGS-pass4.md`) covers the app-facing `su`
> overlay remount and loopback TCP connection fix on artifact `4a765a48…`
> (283 tests in 47 suites). Termux now reaches `srmd`, but its request times out
> because policy has no Termux allow rule; no grant or policy change was made.
> Termux compatibility (real root result) and the 03:14:52Z grant cause remain
> open. A third pass (`FINDINGS-pass3.md`) covered the initial Termux
> investigation, policy/access status separation, consent integrity, shared-UID
> scope and the navigation/font matrix on artifact `c1730d28…`. A second pass
> (`FINDINGS-pass2.md`) covered the Superuser picker, update check, large-font
> navigation, onboarding and `runProcess` tests. The text below is the
> first-pass record.

Device: Samsung SM-G986U1, Android 13 (API 33), build TP1A.220624.014.G986U1UESCHXL1,
kernel `4.19.113-27095354`, serial R5CN102RCQZ.

## Artifact

- Debug APK: `build/app/outputs/apk/debug/PhantomSU-v0.1(37)-arm64-v8a-debug.apk`
- Size: 25,945,370 bytes (previous debug APK: 25,715,204 bytes, +230,166 bytes)
- SHA-256: `9553bb79dda173bc2addca969c9ae2d09ad98d173a5e4f082c0b5ae5248f020e`
- Package: `com.phantomsu.app`, versionCode 37, versionName 0.1, targetSdk 37
- Debug signer SHA-256: `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae`
  (same certificate as the previously installed build, so the update kept app data)
- Built with Windows Gradle 9.7.1 / JDK 21 and packaged the existing `jniLibs`
  native libraries. The native build tasks were skipped because the Windows SDK
  has no NDK and WSL did not respond. `:verifyS20Payload` passed. The libraries
  were packaged without stripping (`Unable to strip ...` warning).

## Device state kept unchanged

- Boot ID before and after: `93199902-7e3e-4331-8179-5204ba413113` (no reboot).
- Screen lock: `cmd lock_settings get-disabled` = `true` before and after.
- Shizuku grant `moe.shizuku.manager.permission.API_V23: granted=true` before and after.
- INTERNET grant remained granted.
- `srmd` (PID 20191) and `shizuku_server` (PID 28896) kept the same PIDs.
- UI showed 2 superusers and 6 modules before and after; no grant, module or
  screen-lock action was pressed. Superuser Deny/Revoke and module action buttons
  were not pressed.
- Font scale was changed temporarily for the accessibility check and restored to
  the original value 1.3.

## Checks observed on the device

### Install and lifecycle

- Different signer rejection passed: the first Windows-debug-signed APK was
  rejected with `INSTALL_FAILED_UPDATE_INCOMPATIBLE: ... signatures do not match`.
- Rebuild with the matching WSL debug keystore installed with `adb install -r -t`;
  app data and the Shizuku permission survived. The Windows debug keystore was
  restored after the build.
- Cold start reached Home without a crash or ANR. `am start -W` reported
  TotalTime 1080 ms after the fix (1309 ms for the first updated launch).
- Process death/recreation: from the scrolled About page, Home key, `am kill`,
  then `am start` restored the About page and its scroll position.
- Background/foreground and filter-state restoration were not fully exercised.
- Fresh install on clean app data was not run because it would remove current
  app data and grants.

### Appearance, navigation and accessibility

- Floating pill renders above the gesture bar. Standard bar switches immediately
  and stayed selected after force-stop and cold start; restored to Floating.
- System, Light, Dark and Dark + black background rendered correctly; restored to
  System with black background off.
- Status and navigation bar icons matched light and dark themes.
- Font scale 1.0 and 1.3 rendered; 2.0 FAILED: floating bottom labels were clipped
  to `Super` and `Modul`, and the Home `Superusers` card wrapped the final `s` onto
  a separate line. 1.15 and 1.5 were not tested.
- Dynamic wallpaper colors, TalkBack, touch-target measurement, reduced motion and
  landscape were not tested.

### Manager lock

- Device has no secure lock. Settings showed `Require unlock to open PhantomSU`
  with guidance `Set an Android screen lock to enable the Manager lock.` and the
  control disabled. No lock state was changed.

### Home, Superuser, diagnostics, audit and updates

- Home showed live service data: Root session active, 0 pending requests,
  Manager sessions 1, Superusers 2, Modules 6, model, Android 13 (API 33), kernel
  `4.19.113-27095354`, Zygisk injected and provider `zygisksu 1.5.3`.
- Superuser showed 2 authorized apps (`aShell You` uid 10019, `PhantomSU` uid
  2000) and empty denied/pending lists. Search and deny/revoke were not used.
- Modules showed 6 of 6, search `bind` narrowed to 1 of 6, and storage size is
  explicitly unavailable (`Total module storage unavailable...`). No enable,
  disable, remove, install or restore was run.
- Diagnostics showed live device facts (SELinux Permissive, srmd uid 2000, client
  UID 2000, active GhostLock session PID 23576, session TTL 300). SELinux and
  jailbreak controls were not touched. SAF diagnostics export was not run.
- Audit log showed search, application/detail, From/To dates, time and retention
  chips, the explicit no-clear statement, 200 entries over 4 pages, and Page 2
  loaded. JSON export saved `/sdcard/Download/phantomsu-audit.json` (33,509 bytes).
  All date/time filters, copy and share were not individually tested.
- Repository Catalog synced 25 modules with `Last successful sync: Dec 20, 2026
  8:12 PM`; Sources showed the two built-in sources, Up/Down/Test actions and
  Import/Export/Add controls. Reorder and import were not exercised on device.
- Theme/nav settings persisted after restart. Backup export saved
  `/sdcard/Download/phantomsu-settings-20261220-201441.json` (969 bytes). Import
  preview verified schema 1 and integrity and listed the four section choices
  with no differences. Restore and rollback were not run.
- Permission templates screen showed the empty state and New template dialog
  validation (`Template id must be 1-64 safe characters.`). Full CRUD was not run.
- Update check FAILED with `Could not resolve download host.` even though shell
  `ping api.github.com` succeeded and the device had a validated Wi-Fi network.
  This blocks the update-check checklist item and needs investigation.

## Findings

1. **Fixed runtime blocker:** `runProcess` called `Process.waitFor(timeout, unit)`.
   Shizuku's `ShizukuRemoteProcess` does not override the timed wait; the JDK
   default calls `exitValue()`, and Shizuku throws `IllegalArgumentException:
   process hasn't exited`. Every Manager shell call failed with `Shizuku: process
   hasn't exited` after the first updated launch. `SrmGateway.kt` now uses a
   helper thread with blocking `waitFor()` bounded by `join(timeout)` and reports
   `Command interrupted.` on interruption. New `RunProcessTest` has 2 passing
   tests. The fixed APK was rebuilt, installed and Home recovered.
2. **Font scale 2.0 clipping:** bottom navigation labels clip and the Home card
   label wraps badly at 2.0. The accessibility checklist item fails at the
   largest tested scale.
3. **Update check failure:** `Could not resolve download host.` on a working
   network. Recorded in `35-update-check.png`.
4. **Onboarding after update:** the onboarding dialog appeared after the update
   although the old build was on Home. App data and the Shizuku grant survived,
   so the onboarding dismissal preference either was not set in the old build or
   did not survive; cause not confirmed.
5. **Diagnostics state:** the device session reports SELinux Permissive, active
   jailbreak policy and Zygisk injected. These were existing device states and
   were not changed.

## Not run (unsafe or unavailable)

Fresh install on clean data, Manager lock with real authentication, changing
grants/modules/SELinux/jailbreak, module install/enable/disable/remove/restore,
repository downloads/import/reorder, template CRUD, update download/install
handoff, release variant checks, TalkBack, landscape, dynamic color, recovered
backup rollback, and full unit-test/lint rerun after the `runProcess` fix.

## Screenshots

All in `rootmgr/evidence/phantom/psu-rc-2026-12-21/`:
`00-before.png`, `01-home-after-install.png`, `02-home.png`, `03-home-retry.png`,
`04-home-fixed.png`, `05-settings-top.png`, `06-nav-standard.png`,
`07-nav-standard-persist.png`, `08-settings-security.png`, `09-settings-lower.png`,
`10-settings-bottom.png`, `11-superuser.png`, `12-superuser-lower.png`,
`13-modules.png`, `14-modules-search.png`, `15-repositories.png`,
`16-repo-sources.png`, `17-theme-light.png`, `18-theme-dark.png`,
`19-theme-dark-black.png`, `20-settings-restored.png`, `21-templates.png`,
`22-template-new-dialog.png`, `23-backup.png`, `24-backup-export-saf.png`,
`25-backup-export-saved.png`, `26-backup-import-preview.png`,
`27-diagnostics.png`, `28-diagnostics-lower.png`, `29-audit.png`,
`30-audit-entries.png`, `31-audit-page2.png`, `32-audit-exported.png`,
`33-about.png`, `34-about-update.png`, `35-update-check.png`,
`36-process-recreate.png`, `37-font-1.3.png`, `38-font-2.0.png`,
`39-font-restored.png`, `40-home-font-2.0.png`, `41-home-font-1.0.png`,
`42-home-restored.png`.
