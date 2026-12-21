# SM-G986U1 validation — third pass, 2026-12-21 (Termux P0 and consent)

Device: Samsung SM-G986U1, Android 13 (API 33), build
TP1A.220624.014.G986U1UESCHXL1, kernel `4.19.113-27095354`, serial
R5CN102RCQZ, Android user 0, display override 1080x2400, density 450.

## Final artifact

- Base revision: `4c8d4352d3e314e5689a3ba51e183912a228ac60` plus uncommitted
  working-tree changes (87 `git status --short` entries at the end of this pass;
  the 82 previously reported entries are preserved, plus new pass-3 files).
- Debug APK: `build/app/outputs/apk/debug/PhantomSU-v0.1(37)-arm64-v8a-debug.apk`
- Size: 25,981,838 bytes
- SHA-256: `c1730d287002978bb8a1c5f0b85adf5307da24f4501ddb55637e88ee9e781efc`
- Installed APK on device has the same SHA-256
  (`/data/app/~~amfK3aFetVgtZwxbUgj_tQ==/com.phantomsu.app-oL0NZPeHtR2EiGjF4PgIGA==/base.apk`).
- Package `com.phantomsu.app`, versionCode 37, versionName 0.1, targetSdk 37.
- Debug signer SHA-256:
  `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae`
  (same certificate as previous installs; `adb install -r -t` kept app data).
- Built with Windows Gradle 9.7.1 / JDK 21 and the existing `jniLibs`; native
  rebuild tasks excluded (no Windows NDK), temporary `ANDROID_USER_HOME` with
  the WSL debug keystore, `:verifyS20Payload` passed, `local.properties`
  restored after the build.

## P0 — Termux “No su program found on this device” (open, compatibility unverified)

### Established facts

- Installed Termux package: `com.termux` version `0.118.3`, uid `10414`.
  `com.termux.gui` version `0.1.6` shares uid `10414` (`sharedUser`).
- The reported message is the `termux-tools` wrapper text
  (`No su program found on this device. Termux`). Version `0.118.3` searches
  these paths: `/debug_ramdisk/su /sbin/su /system/sbin/su /system/bin/su
  /system/xbin/su /su/bin/su /magisk/.core/bin/su`.
- On the device, none of those candidate paths is an executable `su`.
  `/system/xbin` does not exist. `/data/local/tmp/srm/su` exists (19,512 bytes).
  The SRM source mounts it as `/system/bin/su` only when the jailbreak overlay
  is on (`srm/src/su.c`, `srm/src/srmd.c`).
- `jailbreak status` on the device reports `overlay=off overlay_modules=2
  app_su=off`. The Manager now shows the app-facing `su` warning from this
  trusted status.
- Policy file has only two rules:
  `uid 10019 pkg in.hridayan.ashell allow` and
  `uid 2000 pkg com.phantomsu.app allow`. No Termux rule is present. The
  earlier reported intentional Termux authorization is not present in the
  policy/audit after the 03:20:03Z revoke; it was not silently reapplied.
- Audit log has no matching Termux (`uid=10414` / `com.termux`) `auth`,
  `request`, `deny`, or `grant` event. Termux exits in its wrapper before
  contacting `srmd`; therefore this is a missing client `su` entry path, not
  evidence of a policy rejection or a shared-UID failure.
- `jailbreak overlay=off` is the immediate device condition consistent with
  the missing `/system/bin/su`. This pass did not turn on the jailbreak overlay
  and did not change any grant or authorization decision.
- Status separation: saved decisions show `Allowed by policy · always` and
  `Access unverified` for the two existing rules; Termux has no saved rule and
  no observed app result. The user report is recorded here, not shown as live
  Manager telemetry.
- **Termux compatibility remains open.** Required missing evidence: a real
  Termux successful root result on the target build under the supported
  PhantomSU configuration (for example `su -c id` from Termux itself),
  distinguishable from another provider. A Manager screenshot, a saved rule, a
  successful result in another app, a mock, or suppressing the message cannot
  close this issue.

## P0 — Unexpected 03:14:52Z grant (unattributed; open release blocker)

- Audit line 8318: `2026-12-21T03:14:52Z ... uid=2000 pid=18265 op=grant
  decision=allow com.termux via=root-delegation`; line 8348 records the
  `03:20:03Z` revoke (`gateway.sh revoke 10414`, rules=1, sessions_closed=0).
- Timeline review: device was on the picker Termux results at 21:08 local;
  automation history shows no `adb` tap between 21:08 and 21:16. The actor,
  source and confirmation for the grant cannot be established from available
  records. Do not assume Cancel caused the grant.
- The historical event remains open and separate from later reported
  user-authorized activity. Keep the internal build classification.

### Corrective changes for reporting, consent and shared UID

- `AuthorizationStatus.kt`: separates policy label (`Allowed by policy` /
  `Denied by policy`) from access label. `Access unverified` is used unless a
  trustworthy app-specific recorded denial exists after the latest decision;
  then it reads `Denied for that recorded request`. Shared-UID notices state
  that provider root checks are per UID and the whole UID is affected; the
  saved rule names only the selected package. Added app-facing `su` status
  from the existing jailbreak status result. No privileged request is sent
  just to view status.
- `AuthorizationConsent.kt`: `PendingConsent`, `evaluateConsent` and
  `confirmConsent` validate identity/scope/session/busy/in-flight state before
  one write. Stale confirmations are rejected when the selected package or
  shared-UID scope changes. A fake backend test asserts zero writes for
  non-confirming actions and exactly one matching decision for deliberate
  confirmation, for both shared-UID and single-package controls.
- `ManagerApp.kt`: Superuser shows the app-facing `su` warning; authorized
  cards show policy and access separately, plus shared-UID scope; Details dialog
  shows the same separate labels (fixed duplicate “Access: Access unverified”
  wording); picker review uses the accurate shared-UID notice and confirm
  button text `Allow for UID 10414`; double-tap `confirmInFlight` and
  revalidation before write. Details/Revoke buttons moved below the card text
  to avoid cramped text.
- `ManagerController.kt`: skip self-grant on provider reconnect when an allow
  rule already exists for the actor/session package.
- `Models.kt` / `SrmFormat.kt`: parse `app_su=on` from jailbreak status.

## Automated verification (final tree)

- Command: `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug
  :verifyS20Payload` with Windows SDK paths (temporary `local.properties`),
  temporary `ANDROID_USER_HOME` and native rebuild tasks excluded (no Windows
  NDK). `BUILD SUCCESSFUL`, exit 0; `:verifyS20Payload` ran.
- Unit tests: **283 tests in 47 suites, 0 failures, 0 errors, 0 skipped.**
  New/changed suites: `AuthorizationStatusTest` (11 tests),
  `AuthorizationConsentTest` (6 tests), `ManagerSelfGrantTest` (Robolectric
  refresh does not write a self-grant). Existing picker/format suites still
  pass after audit matching fix (grant/approve entries carry actor uid 2000,
  not target uid).
- Lint: **35 warnings, 0 errors.**
- Instrumentation/Compose UI tests: not run (none configured).
- CI: no workflow run for this uncommitted tree. Earlier historical CI results
  remain separate; the current Release-Candidate tree is not CI-verified here.

## Device checks (final artifact)

### Superuser status and details

- Superuser top shows `App-facing su unavailable: /system/bin/su is not
  mounted for app processes (jailbreak overlay is off). Apps that call su can
  report that su is missing. A saved policy rule does not install su.`
  (`74-superuser-status.png`).
- Authorized cards show `Allowed by policy · always` and `Access unverified`
  separately; package line is not cramped after the button move
  (`75-superuser-authorized-status.png`).
- Details dialog for aShell You shows `Policy: Allowed by policy · always`,
  expiry, `Access unverified` (one standalone label), explanation that no
  trustworthy app-specific success is recorded, module overlay and permission
  summary (`76-authorized-details.png`). Policy stayed unchanged.

### Picker review, search and keyboard

- Termux review dialog shows `Termux / com.termux / UID 10414`, shared-UID
  notice naming `com.termux, com.termux.gui`, provider per-UID root scope and
  inability to isolate `com.termux`; button `Allow for UID 10414`
  (`77-picker-review-shared-uid.png`). Cancel and close wrote nothing.
- Search `termux` at font scale 1.3: one row, label and package, shared-UID
  text. Search `com.termux` (exact package): one row
  (`81-picker-exact-package.png`). Search `github`: GitHub once among three
  matching apps (`78-picker-github-final.png`).
- Font scale 2.0 with keyboard open: search field, Clear, active filter,
  Reset filters and Termux row render; keyboard `mInputShown=true`
  (`80-picker-2.0-keyboard.png`). Superuser action buttons were checked at 2.0
  after scrolling and were not clipped (`79-superuser-2.0.png`).
- Policy file before and after all picker/review/Cancel/close checks was the
  same two rules.

### Navigation and large-font matrix

- Both navigation styles × portrait/landscape × font scales
  1.0, 1.15, 1.3, 1.5, 1.75, 2.0: **24/24 combinations** passed label checks
  (`Home`, `Superuser`, `Modules`, `Settings`, `Superusers` present; screenshots
  `matrix-<style>-<orientation>-<scale>.png`). Representative images visually
  checked: standard portrait 1.15, floating landscape 1.75, standard landscape
  2.0. Content scrolls behind navigation bars as designed; landscape cutout
  margin remains visible.

### Device state after validation

- Policy file: original two rules only (same before/after).
- Audit: baseline after pass-2 was line 8638; final is 8,842 lines. New lines
  after 8638 contain only read/refresh operations
  (`bpf-diag`, `diag`, `jailbreak`, `mount-probe`, `open`, `selinux`,
  `session-expired`, `zygisk`). **Zero** new `grant`, `revoke`, `deny`, `auth`,
  `request` or `approve` operations.
- Boot ID unchanged: `93199902-7e3e-4331-8179-5204ba413113`.
- Screen lock remains disabled (`cmd lock_settings get-disabled` = `true`).
- `srmd` PID 20191 and `shizuku_server` PID 28896 unchanged.
- Display restored: font scale 1.3, `accelerometer_rotation=1`,
  `user_rotation=0`; navigation style `floating`; app left on Superuser.

## Status summary for exit criteria

| Check | Result | Evidence |
| --- | --- | --- |
| Termux compatibility | **blocked/open** | Real Termux root result absent; `overlay=off app_su=off`; no Termux audit request; policy has no Termux rule. |
| Consent integrity | partial | Corrective status/consent code, tests and negative checks pass; historical 03:14:52Z grant remains **unattributed** (release blocker). |
| Shared UID | pass on display/tests | Scope shown accurately in card/review/dialog; tests cover shared-UID and single-package control; no isolation claim. |
| Superuser picker | pass | Termux/GitHub visible once, label/exact package search, review/Cancel unchanged decisions (`74`-`81`). |
| Discovery regression coverage | tested | `AppPickerModelTest` and refresh/recovery tests; device provider-failure not induced. |
| Debug verification | pass | 283 tests/47 suites; lint 35 warnings/0 errors; assemble + payload pass; final APK hash above. |
| UI and accessibility | partial | 24-combination style/orientation/font matrix captured; picker keyboard at 2.0; TalkBack, dynamic colors, reduced motion and translated layouts not run. |
| Networking and onboarding | partial | Update check device-verified earlier for HTTP 404; download/installer handoff and clean-install onboarding not device-run (no release; no emulator/AVD). |
| Manager workflows | not run/partial | Templates, backup restore/rollback, repository actions, modules, audit export remain not fully device-exercised. |
| Authentication | blocked | Device screen lock disabled; no secure-lock test device/emulator. |
| Release engineering | blocked | Production signing absent, no clean Windows NDK/Rust rebuild, R8 zstd/xz classes missing, release variant not device-verified. |

## Evidence additions

`74-superuser-status.png`, `75-superuser-authorized-status.png`,
`76-authorized-details.png`, `77-picker-review-shared-uid.png`,
`78-picker-github-final.png`, `79-superuser-2.0.png`,
`80-picker-2.0-keyboard.png`, `81-picker-exact-package.png`, and
`matrix-<floating|standard>-<portrait|landscape>-<1.0|1.15|1.3|1.5|1.75|2.0>.png`
(24 files).

## Remaining open items

- Termux compatibility acceptance remains open pending a real Termux root
  result on the target build under the supported configuration.
- Unexpected 03:14:52Z grant actor/source remains unattributed; keep as release
  blocker.
- Production signing, clean native NDK/Rust rebuild, release R8 validation
  (missing zstd/xz classes), and optimized variant device checks remain blocked.
- Manager lock runtime blocked by disabled device screen lock; no isolated
  emulator/AVD for clean-install onboarding.
- Wider P1/P2 workflows, TalkBack/dynamic colors/reduced motion/translated
  layouts, provider-failure picker states, update download/installer handoff,
  and CI run for the current tree remain not run or partial.
