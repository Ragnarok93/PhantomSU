# PhantomSU pass-11 device smoke tests — build 38 candidate on SM-G986U1

Date: 2026-12-21. Branch: `Release-Candidate`, commit
`fc03cc9c17a9e0275754d65b30ecb4d56315923d` (pushed before testing). Working
tree was clean before these uncommitted device notes.

## Device and artifact

- Device: Samsung Galaxy S20+ `SM-G986U1`, Android 13 (API 33), kernel
  `4.19.113-27095354`, serial `R5CN102RCQZ`, user 0.
- Installed artifact:
  `PhantomSU-v0.1(38)-arm64-v8a-release.apk`, 4,223,595 bytes, SHA-256
  `394d49388c1cddb9bac0433bf77785add9c6e978ab97cb3f19d79575ebc0d098`.
  Debug-signed optimized R8 release build (nonproduction).
- Install command: `adb -s R5CN102RCQZ install -r -t <apk>` over installed
  build 37 (debug signer `c5228023...`). Result: `Success`.
- Package state after install: versionCode 38, versionName 0.1, minSdk 31,
  targetSdk 37, apkSigningVersion 2; `firstInstallTime` stayed
  `2026-12-19 23:03:41`; `lastUpdateTime` became `2026-12-21 05:03:37`.
  App data, onboarding-seen state and appearance settings survived the upgrade.
- Shizuku was not running at first app launch. It was started with its shell
  UID server during testing; no root grant or policy change was made.

## Observed results

| Test | Observation | Result |
| --- | --- | --- |
| Upgrade install | `install -r -t` over build 37 succeeded with same debug signer. Data and settings survived; no onboarding. | pass |
| Cold launch and stability | First launch after install 298 ms; later force-stop launches 188-214 ms. Crash buffer empty; no FATAL or ANR lines seen. | pass |
| Home | Before Shizuku start, explicit "Shizuku unavailable" banner; after Shizuku start: Root session active, 0 pending requests, Manager sessions 1, Superusers 3, Modules 6, kernel, Zygisk Injected, Provider `zygisksu · 1.5.3`. | pass |
| Superuser | 3 active rules. Termux shows `com.termux · uid 10414`, shared-UID disclosure for `com.termux, com.termux.gui`, `Allowed by policy · always`, and `Access unverified`. No pending requests. | pass |
| Consent review cancel | Opened Revoke access for Termux. Dialog showed shared-UID scope, actor UID 2000, session #1 and operation `a28876c3-75da-4055-b158-d87c3cc808f6`. Cancel closed it. Termux rule stayed allowed. No policy changed. | pass |
| Shortcut create dialog | Module bindhosts shows Add launcher shortcut with WebUI / Module action, name, optional PhantomSU icon, warning that launch only opens review. Requesting a pin opened Samsung launcher "Add to Home screen?". | pass |
| Shortcut pin cancel | Cancelled the launcher prompt. Manager dialog stayed at "Confirm the shortcut with your launcher." with "Requesting…" disabled after more than 8 s. User must press Close. No shortcut was pinned. | **DEFECT D1** |
| Shortcut launch review | Direct `ACTION_OPEN_SHORTCUT` intent for bindhosts ACTION opened "Action review shortcut". No action ran on launch. Cancel returned to Modules. Wrong actor UID 99999 showed "The Manager identity changed. Create the shortcut again. The shortcut did not run anything." with only Close. | pass |
| Local package review, valid | Pushed inert ZIP (root `module.prop` only, 232 B). Review showed name, module id, version, Source/Archive, change, SHA-256, risk reasons and unknown digest evidence. Cancel showed "Package install cancelled before changes were made." Module count stayed 6. | pass |
| Local package review, invalid | 26 B non-ZIP showed "Package cannot be installed", "Installation blocked · Invalid ZIP archive." Install button parent was disabled. Cancel path clean. | pass |
| Package review file name | One picker selection of the valid file used SAF document id `msf:1000636821` as Source and Archive name instead of the display name. | **DEFECT D2 (minor)** |
| Backup export | Backup screen shows current contents and exclusion text. Export to Downloads created 965 B JSON. `authorizations` and `modules` were empty; no token/password/grant/session text; schema 1 and integrity value present. | pass |
| Backup import preview | Import preview showed "Schema 1 · integrity verified", "No differences from current settings were found", and the section list. Cancelled without restore. | pass |
| Manager lock | Settings → Security shows "Require unlock to open PhantomSU" with "Set an Android screen lock to enable the Manager lock." Device has no secure screen lock; lock control is disabled with guidance. | pass (limited) |
| Language switch | Set 中文 and relaunched: language persisted, but only some strings changed (e.g., "0 个待处理请求"); Home, navigation and most Manager text stayed English. Restored English and verified persistence after relaunch. | **DEFECT D3 (partial)** |
| Large text | Set device font scale to 1.5; Home and Modules loaded 6/6 with no crash. Did not complete dialog or full label checks. Restored device baseline 1.3. | partial |
| Cleanup | Removed pushed test ZIPs and test export from Downloads; restored `font_scale=1.3`, `adb_wifi_enabled=1`, `lockscreen.disabled=0`. Build 38 remains installed. | done |

## Defects found

1. **D1 — Shortcut pin cancel never settles.** After the Samsung launcher's
   "Add to Home screen?" prompt is cancelled, no callback reaches
   `ShortcutPinReceiver`; `CreateShortcutDialog` stays in `pinning=true`
   ("Requesting…"; Pin disabled, Close enabled). The app
   must not rely only on the launcher callback. Next-phase fix: on resume (with
   a short delay) or timeout, check `ShortcutManager.getPinnedShortcuts()` and
   settle the pin request as cancelled when the id is absent. Add a test.
2. **D2 — SAF display name fallback.** `uri.lastPathSegment` can return an
   opaque document id (`msf:...`) for MediaStore-backed DocumentsProvider URIs.
   Use `OpenableColumns.DISPLAY_NAME` with a safe fallback.
3. **D3 — Partial Chinese localization (existing gap, now observed).**
   `values-zh/strings.xml` covers some strings, but most Manager Compose
   strings are hardcoded English. Language switch persists and partly applies.

## Not run / limits

- Manager lock biometric, credential fallback, timeout and recents-preview
  checks: device has no secure screen lock; none was set.
- TalkBack, touch-target audit, reduced motion, full 24-case font/dark/AMOLED
  matrix: not run in this smoke pass.
- Catalog download review, live update check/install handoff, module action or
  WebUI execution, provider recovery: not run.
- Production signing and distribution remain blocked. Build 38 is a
  debug-signed test artifact.

## Evidence files

Screenshots and export are in `pass11-device/` under this directory. Lint and
host logs remain in the pass-11 files. Device tests did not change authorization
rules or modules.
