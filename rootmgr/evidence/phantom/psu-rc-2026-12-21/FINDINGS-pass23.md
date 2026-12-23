# FINDINGS — pass 23 (2026-12-23)

Branch `Release-Candidate`, HEAD `4b011e5ad189ea18f6f176f76b710a86f9d4a48b`,
tracking `origin/Release-Candidate` at the same SHA. Pass-23 work is
uncommitted. No commit, push, PR, repository creation, workflow dispatch,
cancellation, install, uninstall or device data change was performed.
Candidate remains internal.

## Scope

Determine which Manager UI the two pass-21 instrumented methods can actually
exercise. Obtain physical-device evidence on the SM-G986U1 without replacing
build 45 or changing existing project files. Complete the independent manual
checks even if the instrumented run remains blocked.

## Starting state (rechecked, not reset)

- HEAD `4b011e5`; working tree contains passes 17-22 edits (11 tracked + 10
  untracked). No reset or reapply performed.
- Installed Manager: package `com.phantomsu.app`, versionCode 45, versionName
  0.1, minSdk 31, targetSdk 37, ABI arm64-v8a, SHA-256
  `889dc2b640ccf2ae7318c8cba4e6b568c241cd8c80e7f722441d4ac6fd672477`,
  signer `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae`,
  firstInstall 2026-12-19 23:03:41, lastUpdate 2026-12-22 07:12:56.
- Device: SM-G986U1, API 33, user 0, ABI arm64-v8a, locale en-US, font scale
  1.3, dark theme, auto-rotation on.
- Shortcuts for `com.phantomsu.app`: 0 pinned, 0 bitmap bytes.
- No `com.phantomsu.app.test` package installed.

## 1. Compatibility problem

### Fully qualified test names

1. `com.srm.manager.ui.ShortcutDialogInstrumentedTest.freshStateRendersAndSendsNoRequest`
2. `com.srm.manager.ui.ShortcutDialogInstrumentedTest.cancelRetryTimeoutIssuesOneAttemptPerTap`

### Host / test split

Both methods run in the test APK (`com.phantomsu.app.test`) using
`androidx.test.runner.AndroidJUnitRunner` and `createComposeRule()`. They
exercise the host app's `CreateShortcutDialog` composable and
`ShortcutPinSession`/`ShortcutPublisher` classes, which live in the host APK
(`com.phantomsu.app`). The host activity is `com.ghostlock.app.ui.MainActivity`
(package `com.phantomsu.app`).

Required host capabilities (current source, pass 19+):
- `CreateShortcutDialog(module, actorUid, onDismiss, publisher, initialSession)`
  with `publisher: ShortcutPublisher` and `initialSession: ShortcutPinSession?`.
- `ShortcutPinSession(publisher, callbacks)` with in-memory publisher injection.
- `ShortcutPublisher.hasPinnedShortcut(shortcutId): Boolean?` (nullable, pass 15).
- `ShortcutPinSession.start(..., force)` and `shortcutPinRetryEligible(...)`
  (pass 17).
- `FakePublisher` test double returning `PinRequestStatus.REQUESTED` and
  `hasPinnedShortcut = false`.

Build 45 (pass 14) evidence:
- `CreateShortcutDialog` signature in build 45 has no `publisher` or
  `initialSession` parameter (those arrived in pass 19).
- `ShortcutPinSession` injection and `shortcutPinRetryEligible` arrived in
  passes 17/19 and are absent from build 45.
- Therefore neither method can run against build 45. They exercise only the
  current source UI.

### Manifest comparison

- Host manifest (`app/src/main/AndroidManifest.xml`): declares
  `com.srm.manager.ui.ShortcutPinReceiver` (exported=false), `MainActivity`,
  Shizuku provider, FileProvider, GhostlockUserService. Application ID
  `com.phantomsu.app`, namespace `com.ghostlock.app`.
- Test APK (pass-21): package `com.phantomsu.app.test`, target package
  `com.phantomsu.app`, runner `androidx.test.runner.AndroidJUnitRunner`,
  debug-signed.
- `ui-test-manifest` 1.12.1 is `debugImplementation` (pass 19); merged debug
  manifest contains `androidx.activity.ComponentActivity`.

### Signer determination

- Local Gradle signing report (`:app:signingReport`) shows the debug
  configuration uses `C:\Users\Admin\.android\debug.keystore`, alias
  `AndroidDebugKey`, SHA-256
  `37:a3:38:01:97:00:45:a8:ca:87:ef:8d:b5:8f:5c:16:97:9c:ef:fc:f9:a6:06:84:0a:45:21:86:97:fb:ec:2f`.
- This matches the pass-21 test APK signer `37a33801...`.
- The installed Manager signer `c5228023...` does not match any keystore
  available on this host. Earlier evidence associates it with the WSL debug
  build environment; that remains a lead only. No local WSL keystore was found.

### Compatibility table

| Method | Required host capability | Evidence in build 45 | Evidence in current source | Signer result | Eligibility |
| --- | --- | --- | --- | --- | --- |
| `freshStateRendersAndSendsNoRequest` | `CreateShortcutDialog(..., publisher, initialSession)` + injectable `ShortcutPinSession` | Absent (pass-14 signature has no publisher/initialSession) | Present (pass 19) | Mismatch (host WSL key vs test Windows key) | Not exercisable on build 45; requires current source + matching signer |
| `cancelRetryTimeoutIssuesOneAttemptPerTap` | Above + `shortcutPinRetryEligible` + timeout/retry flow (pass 17) | Absent | Present (pass 17/19) | Mismatch | Not exercisable on build 45; requires current source + matching signer |

### Preflight

The existing `PhantomSU-Device-Preflight.py` is hardcoded to the Manager
target package and remains unchanged. Its pass-22 result was 1 (signer
mismatch). Device state and subject APKs did not change since pass 22, so the
existing record (`pass22/pass22-device-pair.json`) remains valid and was not
repeated. No checker change was made.

## 2. Testing the current UI without replacing build 45

- Path A: no authorized, matching current UI test app exists on the phone.
- Path B (isolated pair): not built this pass. Reason: creating a faithful
  isolated host requires copying the whole app module (Compose, Miuix,
  profile-core, SRM harness assets) and re-signing both packages with the same
  local debug key; native payload tasks require NDK/Rust which are absent.
  The pass-21 androidTest APK already builds and its signer is known
  (`37a33801...`). The remaining action is: create a disposable copy of the
  project outside the working tree, set a distinct application ID, build debug +
  debugAndroidTest with native tasks excluded, verify both APKs share signer
  `37a33801...`, then install both on the authorized phone (without touching
  build 45) and run only the two reviewed methods. Install was not authorized
  this pass, so local compilation and verification of the existing test APK
  were recorded and the phone was left untouched.
- Path C: not used; the dependency preventing isolation is documented above
  (full app module + native payload tasks).

## 3. Manual checks (build 45, authorized reversible interactions only)

- Home and navigation: captured `pass23-manager-home.png`. Status text
  "6 of 6", module list, navigation labels Home/Modules/Superuser/Settings
  readable at font scale 1.3 and dark theme. No clipping observed in the
  captured frame.
- Shortcut review: opened the dialog from the bindhosts module "Shortcut"
  button. Captured `pass23-shortcut-dialog.png`. Dialog title
  "Add launcher shortcut"; controls: Shortcut type (Module action/WebUI),
  Shortcut name, "Use PhantomSU icon", "Pin shortcut", "Close". Informational
  text about review-only behavior present. Tapped "Pin shortcut"; Samsung
  "Add to Home screen?" prompt appeared (`pass23-samsung-prompt.png`).
  Tapped "Cancel" (no icon added). Dialog returned with
  "Pinning wasn't confirmed. You can try again." and "Pin shortcut" still
  enabled (`pass23-after-cancel.png`). Observed Samsung prompt title and
  buttons. No shortcut was created.
- Existing vs current UI: build 45 dialog shows the pass-14 revision behavior
  (neutral retry text after cancel). Later features (ALREADY_PINNED,
  "Already pinned.", forced retry, initialSession injection) are absent from
  this build and are outside its coverage.
- Accessibility: labels visible in the captured dialog; controls reachable.
  TalkBack was not exercised this pass. Secure authentication kept separate
  from no-lock guidance.
- Recovery: dialog reopened after dismissal without state loss. Rotation was
  not exercised this pass to avoid changing orientation state; activity
  recreation, process death and interrupted settings restore remain separate
  and unverified.

## 4. Evidence and state comparison

Evidence directory: `pass23/` (new). Files: `pass23-home.png` (renamed to
`pass23-manager-home.png`), `pass23-shortcut-dialog.png`,
`pass23-samsung-prompt.png`, `pass23-after-cancel.png`, `ui.xml`,
`dlg.xml`, `prompt.xml`, `after.xml`, `pass23-device-inventory.txt`.

Before: build 45, 0 shortcuts, no test package, font scale 1.3, dark theme,
en-US, auto-rotation on, digest `889dc2b6...`.
After: identical. Manager digest re-verified `889dc2b6...`; versionCode 45;
lastUpdateTime unchanged; shortcuts 0; no test package installed. No files,
shortcuts, settings or credentials changed on the phone. Only temporary
screenshots/UI dumps were pulled and deleted on device.

## Four explicit answers

1. Which development environment, if any, matches the installed public signer?
   None available on this host. The installed signer `c5228023...` does not
   match the local Windows debug keystore (`37a33801...`). Earlier evidence
   associates it with the WSL debug build environment; that is a lead only,
   and no WSL keystore was found locally.

2. Which exact code and variant did each method exercise on the physical phone?
   Neither method ran on the phone. Both require the current source
   (pass 19+ `CreateShortcutDialog` with publisher/initialSession and pass 17
   retry eligibility), which build 45 lacks. The phone only ran the historical
   build-45 dialog, exercised manually (cancel -> neutral retry text).

3. What did Samsung's actual launcher and the historical Manager do
   independently of the test harness?
   Samsung One UI showed "Add to Home screen?" with Add/Cancel and, on
   Cancel, returned control without creating an icon. The historical Manager
   dialog showed "Pinning wasn't confirmed. You can try again." with "Pin
   shortcut" still enabled. No broadcast or shortcut was recorded.

4. What is the smallest remaining prerequisite for testing the current full
   Manager on this phone?
   An authorized Manager build signed with the same key as the test APK (or a
   test APK signed with the installed Manager's key), so the two pass-21
   methods can run against the current source on the physical device.

## Independent decisions

- Manager parity: partial / host-verified only. Compatibility identified;
  manual checks completed; instrumented run still blocked.
- Distribution readiness: not ready. Production signing, directory migration,
  provider recovery, consent evidence and full-device verification remain open.
  Candidate stays internal.
EOF
echo written