# SM-G986U1 device validation checklist

## Pass 34 audit export decision

- No compatible, owner-approved current-source debug host and matching test APK pair exists. The installed Manager remains build 45. The missing prerequisite is recorded once in [pass 33](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass33.md); no phone command, preflight rerun, install, removal, data clear, key, launcher, module or settings change was made. No further device checks are scheduled until that input changes.
- Host verification on code `98275c3`: 427 tests in 65 suites (0 failures/errors/skips), lint 0 errors / 70 warnings / 9 hints, release Kotlin compile, current report checker PASS and both Python suites pass. New `AuditExportTest` cases verify Audit export text and JSON bytes and share text against filtered events, filters, pagination, time windows, copy, cancellation, write failure, recreation during an outstanding export, off-UI-thread storage, empty/disabled states, English and Simplified Chinese and long text. These are Robolectric host results, not physical document-provider, share, rotation, process-death or screen-reader acceptance.
- The open physical Audit history and diagnostics items below and the remaining lock, signing, upgrade, provider and attribution gates are unchanged.

## Pass 33 diagnostics export decision

- No compatible, owner-approved current-source debug host and matching test APK pair exists. The installed Manager remains build 45. The missing prerequisite is recorded once in [pass 33](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass33.md); no phone command, preflight rerun, install, removal, data clear, key, launcher, module or settings change was made. No further device checks are scheduled until that input changes.
- Host verification on code `0057972`: 415 tests in 64 suites (0 failures/errors/skips), lint 0 errors / 70 warnings / 9 hints, release Kotlin compile, current report checker PASS and both Python suites pass. Host cases compare Diagnostics preview, saved bytes and share text; cover cancellation, write failure, recreation during an outstanding save, off-UI-thread storage, 0/1/60 entries, English and Simplified Chinese and long text. These are Robolectric host results, not physical document-provider, share, interruption or screen-reader acceptance.
- The open physical diagnostics items below and the remaining lock, signing, upgrade, provider and attribution gates are unchanged.

## Pass 32 diagnostics privacy

The [host checks](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass32.md) are separate from these open physical observations. Use only synthetic content on an approved target. Do not export actual device history.

- [ ] With no audit entries, confirm the preview is available without the optional switch.
- [ ] With disposable entries, confirm the default preview has counts but no recent log text. Toggle once, preview, close and preview again. Only the middle preview should include entries.
- [ ] Check the single switch label, focus order and announcements in English and Simplified Chinese, at 2.0 font scale in both orientations.
- [ ] Confirm that a saved copy matches the reviewed text and that cancelling does not send anything. Use a controlled test destination. Do not send a message or share externally.

## Pass 31 lock acceptance note

- No phone command, preflight rerun, install, removal, data clear, key, launcher or settings change. The installed Manager remains build 45. The first missing input is reported once in [pass 31](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass31.md): an authorized current-source debuggable Manager host APK and matching test APK for the SM-G986U1 pair. `RUN_APPROVED_UI_TESTS` stays unset.
- Host verification on source `14a6f23`: 403 tests in 62 suites (0 failures/errors/skips), lint 0 errors / 70 warnings / 9 hints, `compileReleaseKotlin` and current report checker pass with all 56 required methods once. New host cases cover real `ManagerLockGate` prompt cancellation, late callbacks, retries, repeated stops, deterministic timeout boundaries, activity recreation, rotation and 2.0 font English and Chinese layouts with long errors. These are Robolectric host results, not physical authentication or TalkBack.
- Still open, with the first prerequisite or gate: real biometric/credential unlock, physical rotation and 2.0 font, TalkBack announcements, Recent Apps privacy, physical process loss, production signing/upgrade continuity, provider recovery, directory migration and historical grant attribution.

## Pass 30 lock acceptance

The automated cases run on a host. Keep the physical checklist below open until actual observations are available. Use only an approved physical target that already has a secure credential. Preserve the primary phone's lock settings.

- [ ] Confirm the lock heading and instructions are readable with English and Chinese at 2.0 font scale. Reach the unlock control in landscape and verify spoken errors with TalkBack.
- [ ] Cancel a prompt, leave the screen and return. A retry must accept feedback only from the current prompt. Confirm that protected content stays hidden on cancellation.
- [ ] Verify the original window privacy setting when leaving the gate. Record actual Recent Apps behavior separately from host window-flag assertions.

See [pass 30](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass30.md) and [the pass-31 handoff](qa/PhantomSU-Pass-31-Engineering-Prompt.md).

## Pass 28 physical UI runner

The last recorded phone has build 45. It cannot host these tests. No run or installation is authorized by this checklist. Use an explicitly selected, approved physical SM-G986U1 (API 33, arm64-v8a, user 0). The test publisher is in memory.

Run `bash tools/run-instrumented-tests.sh` from the repository root in a shell with Python 3, `ANDROID_SDK_ROOT` or `ANDROID_HOME`, and SDK tools including adb, aapt2 and apksigner. Set `DEVICE_SERIAL` privately for one transport. Do not set `TARGET_AVD`. Use one of these modes.

| Mode | Inputs | What success means |
| --- | --- | --- |
| Identity only | `DRY_RUN=1` | The model, API, ABI, user and Manager presence were checked. No pair or test result. |
| Pair check | Unset `DRY_RUN`. Supply `TEST_APK`, `EXPECTED_HOST_SHA256`, `EXPECTED_TEST_SHA256` and positive `EXPECTED_VERSION_CODE` for a reviewed pair. Leave `RUN_APPROVED_UI_TESTS` unset. | Both single APKs are already installed and their bytes match the provided digests. Debug metadata, host activity, package, target, certificate agreement and runner checks passed. No test ran. |
| Two UI methods | Only after express approval for those exact inputs, set `RUN_APPROVED_UI_TESTS=1` for that invocation only. | Both exact methods must finish successfully. The runner rechecks the pair before each method and stops on failure. Inspect the exit status and both entries in the new run directory. |

The physical path does not call Gradle or install, uninstall or clear packages. It creates a unique directory in `REPORT_DIR` (default `build/physical-ui`) and records sanitized method results in `results.json` as they complete. A partial file is incomplete. A host timeout does not prove the device stopped. Do not retry automatically. Verify the source and approvals separately from preflight.

The standalone `PhantomSU-Device-Preflight.py` remains a comparison tool. Without `--require-installed-tests`, it can compare a local test APK with an installed host even when the test package is absent. A comparison alone is insufficient for execution.

See [findings](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass28.md) and [local handoff](qa/PhantomSU-Pass-29-Engineering-Prompt.md).

## Pass 29 note (2026-12-23, source `3d119f1`)

- No phone command, preflight rerun, install, removal, data clear, key, launcher or settings change. Installed Manager remains build 45. First missing prerequisite reported once: authorized current-source debuggable Manager host APK and matching test APK for the SM-G986U1 pair; `RUN_APPROVED_UI_TESTS`, `DEVICE_SERIAL`, expected digests/version, `TEST_APK` and `TARGET_AVD` remain unset.
- Host verification: baseline 381 tests/59 suites, lint 0 errors/70 warnings/9 hints; final source `3d119f1` `:app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin` successful, 388 tests in 60 suites (0 failures/errors/skips), lint 0 errors/70 warnings/9 hints and no rule/message delta; current checker PASS; WSL Python suites 16 and 5 tests pass. New tests cover queued export after activity recreation, cancellation/write failure, same-count repository stale preview and source-only re-import, large-font English/Simplified Chinese states. Activity recreation is not process death.
- Still open with the first prerequisite: approved exact-pair instrumentation, real Samsung launcher, TalkBack, secure-lock authentication, rotation, physical 2.0 font, physical process loss, production signing/upgrade continuity, provider recovery, directory migration and historical grant attribution.

## Pass 27 note (2026-12-23, source `aa1ea32`)

- Read-only phone inventory only: SM-G986U1, Android 13 (API 33), user 0,
  arm64-v8a; installed Manager remains build 45 (SHA-256 `889dc2b6…2477`,
  signer `c5228023…b8ae`, release-or-internal, not debuggable, no
  `androidx.activity.ComponentActivity`). No installation, removal, data
  clear, grant, module, launcher or reboot change; no new device run.
- Host verification on source `aa1ea32`: 378 tests in 59 suites (0
  failures/errors/skips), lint 0 errors / 70 warnings / 9 hints,
  `compileReleaseKotlin` and `assembleDebugAndroidTest` pass. New 13-test
  `BackupScreenTest` covers English/Simplified Chinese recovery errors, no
  success toast, snapshot survival, import cancellation, selective appearance
  restore, recovery restart replay, slow-storage progress/gating off the main
  thread and host appearance refresh. These are Robolectric API 33 tests, not
  device or process-death results.
- Current test APK: `PhantomSU-v0.1(54)-debug-androidTest.apk`, SHA-256
  `207256c51893bae98bfcb14f1c736df7d130f9939d367ff2c67f41407e0550bd`,
  1,128,107 bytes, target `com.phantomsu.app`, runner
  `AndroidJUnitRunner`, debug variant; both `ShortcutDialogInstrumentedTest`
  methods present in DEX. Preflight result 1: installed host is version 45
  (expected 54), not debuggable and lacks the debug test activity, despite the
  matching signer. First missing prerequisite for instrumentation: authorized
  current-source debuggable host+test pair with the debug test activity and an
  exact-pair reversible test/cleanup approval.
- Still open, with first prerequisite or gate: real Samsung launcher,
  TalkBack, English/Chinese at 2.0 in both orientations, secure-lock
  authentication (blocked unless an authorized target has a secure lock),
  process-loss on disposable data (approved target/plan), production
  signing/upgrade continuity, provider recovery, directory migration and
  historical grant attribution. Primary phone credentials unchanged; candidate
  remains internal.

## Pass 20 note (2026-12-23)

- No new device or emulator run was performed. Host-only verification: clean copy
  reproduces 356 tests/57 suites, lint 0 errors/69 warnings, compileReleaseKotlin.
- Android journey remains blocked on this host: no API 33/arm64 system image,
  no adb, no AVD, no device authorization. Robolectric API 33 only.
- Directory migration, secure-lock/TalkBack, translated layouts, interrupted
  restore and Samsung-launcher repeat-prompt behavior remain open.


Target: Samsung Galaxy S20+ `SM-G986U1`, Snapdragon 865, ARM64, Android 13
(API 33), stock kernel `4.19.113-27095354`, locked bootloader.

Status for the current `Release-Candidate` working tree: **device retests on
patched build 45 on 2026-12-22; host checks pass from pass 14** (uncommitted
on HEAD `248e25b`). See
`rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass14.md` and
`pass14-resume.txt` for host checks, artifact and device results. Patched build
45 (`889dc2b640ccf2ae7318c8cba4e6b568c241cd8c80e7f722441d4ac6fd672477`, 4,406,991
bytes, debug signer `c5228023...`) is installed over pre-fix build 45; data
survived. Fresh Samsung Cancel → Retry → Pin showed neutral after Cancel and
"Shortcut pinned." once after Add; WebUI session renewal, Shizuku unavailable/
recovery, theme persistence and process recreation passed; test shortcut was
removed through launcher UI only. Mode `0737` module directories remain an
independent permission release blocker (not changed on phone). Production
signing, secure-lock, TalkBack, provider-failure and isolated-device tests and
the remaining checklist items are still open. Use the
Pass 16 update: base `457b3a5`; build 46 `2c0e6111cd9a54fc5f618c0e1fed6b9fe504266bdfe6b76d78205ebd2be6f4ce` passed host checks (350 tests, lint 0 errors/61 warnings, optimized build). CI SRM teardown precondition failed on one authorized job; local run passed. Mode `0737` source is now `0770`, but phone directories are unchanged. checklist below on an isolated test phone with a secure screen lock before any
support claim. See `FINDINGS-pass9.md` for the prior full device verification.
See
`FINDINGS-pass8.md` for the artifact, device state and remaining gaps; the
seventh pass is in
`FINDINGS-pass7.md`; the sixth pass is in
`FINDINGS-pass6.md`; the fifth pass is in
`FINDINGS-pass5.md`; the fourth pass is in
`FINDINGS-pass4.md`, the third pass in `FINDINGS-pass3.md`, the second pass in
`FINDINGS-pass2.md` and the first pass in `FINDINGS.md`.
Automated unit tests and lint do not replace these checks. Mark an item passed
only after observing it on the device. Use inert fixtures for privileged paths
and never change screen lock, grants, modules, or reboot state unless the test
plan allows it.

Fourteenth-pass build 45 patched device result (2026-12-22, optimized
R8-debug-signed APK, upgrade over pre-fix build 45): install succeeded and app
data survived (`firstInstallTime` unchanged). Fresh Pin → Samsung Cancel
settled neutral; Retry → Add showed "Shortcut pinned." with one delivered
`PIN_RESULT` broadcast (`resultCode=0`, receiver `exported=false`). Repeat
Cancel/Back on an already-pinned shortcut delivered code 0 and showed pinned
(recorded launcher behavior). External session close then WebUI reopen renewed
sessions and loaded; Shizuku stop showed unavailable banner and card, restart
recovered; Dark theme survived force-stop/relaunch and System was restored.
Test shortcut removed via launcher only; no package-wide reset; temporary files
removed; no grants/policy/modules/reboot changed. Mode `0737` permission
blocker reviewed with isolated host fixture only. Host: 349 tests/55 suites,
0 failures; lint 0/61/9; build `BUILD SUCCESSFUL in 20m 30s`.

Thirteenth-pass build 39 candidate device result (2026-12-21, optimized
R8-debug-signed APK, upgrade over build 38): `adb install -r -t` succeeded and
app data survived; crash log empty. Host clean build passed with 339 tests in
54 suites, 0 failures; lint 0 errors/61 warnings/9 hints (25 new warnings: 19
`PluralsCandidate`, 6 `TypographyDashes`; 9 hints); `:verifyS20Payload` and
release Kotlin compile passed. Both CI workflows on `cd89efc8` succeeded;
`manager-nonrelease-reports-50848162862-1` (120,249 B) exists as an archive,
but its contents were not downloaded without GitHub auth. D1: three Samsung
launcher pin cancels settled to "Pinning wasn't confirmed." with Pin enabled;
an authorized pin added `phantomsu-webui-bindhosts` (launcher sent no success
callback, so the neutral state stayed); the shortcut opened WebUI review only;
wrong actor UID was refused; the test shortcut was removed. D2: the valid and
invalid package reviews showed `pass13-inert-valid.zip` /
`pass13-not-a-zip.zip` as Source and Archive (no `msf:` id); the invalid ZIP
was blocked with Install disabled; cancels left 6 modules. D3: Chinese applied
immediately and persisted after relaunch across Home, Superuser, Modules,
Settings, backup, shortcut, consent and package dialogs; portrait/landscape
rotation and process death with dialogs open caused no crash; 1.3 and 2.0
portrait/landscape screenshots passed visual clipping check (module action row
scrolls horizontally at 2.0; landscape dialog body scrolls); English restored
with 0 CJK leftovers. TalkBack spoken output was not tested (not installed);
content descriptions are localized. Home, consent cancel (Termux rule
unchanged), backup export/import preview (965 B JSON), service-unavailable and
recovery after Shizuku restart passed. Test files removed from Downloads;
baseline restored (English, font 1.3, rotation baseline); no grants, policy or
modules changed. Manager lock (no secure screen lock), provider failures,
interrupted restore and isolated-target tests remain open.

Eleventh-pass build 38 candidate device result (2026-12-21, optimized
R8-debug-signed APK, upgrade over build 37): `adb install -r -t` succeeded and
app data survived. Cold launch 298 ms first, 188-214 ms later; crash log empty.
Shizuku unavailable banner appeared before Shizuku start; after start Home
showed Root session active, 3 superusers, 6 modules, Zygisk Injected and
provider `zygisksu`. Superuser showed shared-UID disclosure for Termux and
consent-revoke Cancel left the rule unchanged. Bindhosts shortcut dialog
opened and the Samsung launcher pin prompt appeared; **cancelling the launcher
prompt left the dialog stuck at Requesting… (D1, open)**. Shortcut review intent
opened safely; wrong actor UID was refused; Cancel ran nothing. Local packs
review worked for a 232 B inert valid ZIP and a 26 B invalid ZIP (blocked,
Install disabled); cancel left module count at 6. One picker selection showed
opaque `msf:1000636821` as the file name (D2, open). Settings backup exported
965 B JSON with empty `authorizations`/`modules`; import preview verified schema
1 and integrity and showed no differences; both cancelled/cleaned. Manager lock
shows disabled guidance because the device has no secure screen lock. Chinese
language switch persisted but most labels stayed English (D3, open). Font scale
1.5 loaded Home and Modules 6/6 without crash; device baseline 1.3 restored.
Device test files were removed from Downloads; no grants, policy or modules were
changed. Full checklist items not covered here remain open.

Scoped soft-restart result (uncommitted tree, host tests plus isolated device probe):
`make -C srm test-c` passed (`test_soft_reboot` 39 checks, `test_ksud` 86 checks,
`integration.sh` soft-reboot status/dry-run/refusal section). On `SM-G986U1` a
candidate `srmd` ran with an isolated fake ADB/modules tree and fake cgroup
`/sys/fs/cgroup/srm-soft-probe`; two soft-restart cycles ran cleanup hooks,
refused `stop`/`reboot`/`setprop` through guard stubs, stopped old probe
daemons, applied a pending removal in the first cycle, reloaded all module
stages and replaced the probe daemon. Protected PIDs (`1`, `784`, real `srmd`
`3630`, zygotes `27516`/`27517`, `system_server` `27858`, `zn-nsdaemon-zygote`
`27851`), boot ID `12de1927-70bf-4ac7-9369-fd68154417ac` and SHA-256 hashes of
the six real `module.prop` files were unchanged. The probe tree, cgroup and
candidate daemon were removed. Manager button/confirmation/status was host
tested only and was not installed or clicked on the device; real modules were
not restarted.

Tenth-pass result (host only, no device install): `make -C srm test-c` passed;
302 unit tests in 49 suites passed with 0 failures; lint 0 errors/41 warnings/
8 hints; `:app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin
:verifyS20Payload` passed with native tasks excluded on Windows and a
placeholder NDK configuration path. A debug-signed optimized smoke APK
(`PhantomSU-v0.1(38)-arm64-v8a-release.apk`, 4,204,259 bytes, SHA-256
`b691d333...`, debug signer `37a33801...`, v2 verified) built with native tasks
excluded; it was not installed and is not production-signed. Consent review,
decision journal, update contract, backup recovery journal, template refresh,
module size ordering and soft-restart reasons are unit-tested only; provider
metadata recovery and autonomous provider recovery are not implemented/tested.
No new screenshots or device state checks were run.

Ninth-pass result (same pass-8 artifact, no code change): the `metamount` boot
stage was tested with an isolated probe metamodule in a fake ADB tree. The
stage, probe script and child reported `uid=0 ctx=u:r:su:s0` in both zygote
mount namespaces (`pid=15748`, `pid=15749`), `ok=2 failed=0`, root marker
`0:0`. Grants and policy were unchanged; probe files were removed.
Eighth-pass result: debug APK `PhantomSU-v0.1(37)-arm64-v8a-debug.apk`
(26,397,442 bytes, SHA-256
`0078f14c2677e9108e66ff3c970663ae1880b4cfcb8815c84b504b5e88d80c7e`, debug signer
`c5228023...`) installed over the previous build with the same certificate.
Module boot-stage scripts in `late-load`, `metamount`, `post-mount`, `service`
and `boot-completed` now enter permissive `u:r:su:s0`; setup-only `prepare` and
admin `srm` shells stay in `u:r:shell:s0`. A probe module through production
`boot_hook.sh` stages reported `ctx=u:r:su:s0` for the stage, parent and child,
and created a `0:0` marker. `srmd` startup prepare reported
`ctx=u:r:shell:s0` and exit 0. Grants and policy are unchanged (`policy.conf`
SHA-256 `56dfe6a8...` before/after, same three rules; loaded/saved policy
`adc10cc7...`); SELinux is `Enforcing` and boot ID is unchanged. Probe files
were removed. Full `jailbreak activate` was not run to avoid rerunning real
module scripts. Unit verification: 283 tests in 47 suites, 0 failures; lint
0 errors, 35 warnings, 8 hints; `:verifyS20Payload` passed. The module-install
`module.prop.orig` gap and historical 03:14:52Z grant attribution remain open.
Seventh-pass result (historical): artifact `915a16b9...`; module action
`action.sh` entered `u:r:su:s0`.
Sixth-pass result (historical): artifact `847b24b2...`; app-facing `su`
entered `u:r:su:s0` and real Termux reported `u:r:su:s0`.
Fifth-pass result (historical): artifact `35ba8858...`; effective-permissive
covered all 10 required domains including `untrusted_app_27`, Termux allow
rule `uid 10414 pkg com.termux allow` was written at `05:51:31Z`, and real
Termux root commands worked in `u:r:shell:s0`.
Fourth-pass result (historical): artifact `4a765a48...`; loopback TCP start and
Zygisk fresh start verified, but Termux root stayed blocked by the missing allow
rule. Third-pass status/consent, shared-UID and navigation/font checks remain
in `FINDINGS-pass3.md`.

Second-pass result (historical): artifact `87cbf923...`; 268 tests in 44 suites;
picker discovery/shared-UID, update check and onboarding legacy upgrade verified.

First-pass result (historical): build `9553bb79dda173bc2addca969c9ae2d09ad98d173a5e4f082c0b5ae5248f020e`;
the `runProcess` wait fix was made during that run. The font scale 2.0 and
update-check failures recorded there were fixed in the second pass.

## Install and lifecycle

- [ ] Fresh install of the debug APK on a clean app-data state.
      (Third/second pass: onboarding fresh-install behavior is unit-tested only;
      app data was not cleared; no emulator/AVD available.)
- [x] Upgrade install over the previous build with the same signing key; app data
      and settings survive. (Second pass: `install -r -t` preserved policy,
      authorized count, modules and preferences; onboarding legacy `seen=true`
      did not re-prompt.)
- [x] Reject install/update when the signing certificate differs. (Observed
      `INSTALL_FAILED_UPDATE_INCOMPATIBLE` with a different debug certificate.)
- [x] Cold startup reaches Home without crash or ANR. (1080 ms after the fix.)
- [ ] Process death and recreation restores the current page and filter state.
      (Page and scroll restored for About; filter state not tested.)
- [ ] Rotation and background/foreground restore the current page, dialogs and
      pending form input without losing state.
- [ ] Baseline startup time and scrolling smoothness recorded. (Cold start
      recorded; smoothness not measured.)

## Appearance, navigation and accessibility

- [x] Floating navigation at 90% opacity renders correctly above the gesture bar.
- [x] Floating and Standard navigation styles switch and persist after restart.
- [x] Labels are not clipped at font scales 1.0, 1.15, 1.3, 1.5 and 2.0.
      (Third pass: both styles × portrait/landscape × 1.0/1.15/1.3/1.5/1.75/2.0
      checked, 24/24 label checks passed; picker at 2.0 with keyboard open;
      representative screenshots visually checked. See `matrix-*` capture 74-81.)
- [ ] Portrait and landscape layouts have no overlap, cutout or inset problems.
      (Third pass: 24-combination matrix captured; content scrolls behind nav bars
      as designed. Left cutout margin remains visible in landscape; TalkBack,
      dynamic colors, reduced motion and translated layouts not run.)
- [ ] System, light, dark and AMOLED themes render correctly; dynamic wallpaper
      colors apply when enabled. (System/Light/Dark/AMOLED rendered; dynamic
      wallpaper colors not tested.)
- [x] Status and navigation bar colors and icon contrast follow the theme.
- [ ] TalkBack reads buttons, switches, labels and dialogs sensibly.
- [ ] Touch targets meet Android accessibility guidance.
- [ ] Reduced-motion and large-font settings do not hide actions.

## Manager lock (needs a secure screen lock on a test device)

- [ ] Biometric unlock succeeds; device credential fallback succeeds.
- [ ] Failed or cancelled authentication does not grant access or lock out the app.
- [ ] Relock after immediately, 1 minute and 5 minutes behaves as selected.
- [ ] Background timeout locks on return; process recreation locks again.
- [ ] Recent Apps preview is protected while the lock is enabled.
- [ ] Rotation/config change does not bypass the lock.
- [x] Device without a screen lock shows the lock control disabled with guidance.

## Home, Superuser and diagnostics

- [x] Home shows accurate service, session, kernel, Android, model and provider
      states; no contradictory Start button while a session is active.
- [x] Unavailable services show an explicit state, not a success message. (Seen
      before the `runProcess` fix and in the module storage unavailable text.)
- [ ] Superuser list, search, expires/revoked states, deny/revoke with inert
      fixtures, and confirmation dialogs behave as documented. (Third pass:
      saved rules show `Allowed by policy` separately from `Access unverified`;
      Details dialog shows the same separation; shared-UID review text names
      sibling packages and whole-UID provider scope; confirm button text
      `Allow for UID 10414`; Cancel/close and label/exact-package/GitHub searches
      left policy unchanged. Deny/revoke/expiry UI states not exercised on device;
      stale-confirmation and single-write behavior covered by fake-backend tests.)
- [x] Fresh Zygisk Next start remounts the overlay and keeps app-facing `su`.
      (Fourth pass: `zygisk stop` then start restarted Zygote PID 22466 ->
      15748; start detail `overlay restored app_su=on`; jailbreak status
      `overlay=on app_su=on`; real Termux `su -v` -> `PhantomSU su 1.0
      (SRM1)`. First attempt failed because `module.prop.orig` was missing from
      the SRM manual install; restored original `module.prop` from the bundled
      ZIP and added `module.prop.orig`. Policy stayed at two rules; no grant.
      Evidence `88-zygisk-fresh-start.txt`.)
- [ ] Zygisk supervisor reattaches the overlay when `zygote64` changes without
      `zygisk start`. (Host C tests only; not device-induced.)
- [x] Termux compatibility acceptance. (Sixth pass: overlay on, loopback TCP,
      `untrusted_app_27` present in live permissive map (bit 1447), Termux allow
      rule `uid 10414 pkg com.termux allow` unchanged. Real Termux
      `su -c id` -> `uid=0(root) gid=0(root) groups=0(root),3009(readproc)
      context=u:r:su:s0`; `su cat /proc/self/attr/current` -> `u:r:su:s0`;
      child shell inherited `u:r:su:s0`; root file owned by 0:0; `su ls
      /data/adb/modules` listed modules; `su cat` read `policy.conf`. Evidence
      `FINDINGS-pass6.md`, screenshots `93`-`95`, transcript `95`.)
- [x] App-facing `su` command context. (Sixth pass: `libjailbreak.so` helper
      `su_exec` enters permissive `u:r:su:s0` and execs `/system/bin/sh -c`;
      `srmd` applies it to app-facing `su` session shells. Device verified with
      real Termux and direct helper proof; no policy change or reboot. Boot
      stages and admin `srm` shells stay in `u:r:shell:s0`.)
- [x] Module action `action.sh` context. (Seventh pass: `run_boot_action()`
      uses `spawn_capture_ex(..., as_su=1)` so the `boot_hook.sh action` stage
      and `action.sh` run in `u:r:su:s0`. A temporary probe module action
      printed `ctx=u:r:su:s0` for stage, parent and child, created a `0:0` file,
      and exited 0. Policy and grants were unchanged; probe module and files
      were removed. Evidence `FINDINGS-pass7.md`, transcript `96`.)
- [x] Boot-stage module script context. (Eighth pass: `run_boot_stage()` uses
      `spawn_capture_ex(..., as_su=1)` for `late-load`, `metamount`,
      `post-mount`, `service` and `boot-completed`; `prepare` and admin `srm`
      shells stay in `u:r:shell:s0`. Production `boot_hook.sh` stages with an
      isolated probe module printed `ctx=u:r:su:s0` for stage, parent and child,
      exited 0, and wrote a `0:0` marker. `srmd` startup prepare stayed
      `u:r:shell:s0` with exit 0. Policy and grants were unchanged; probe files
      were removed. Full `jailbreak activate` was not run on real modules.
      Evidence `FINDINGS-pass8.md`, transcript `97`.)
- [x] `metamount` stage context. (Ninth pass: production `boot_hook.sh
      metamount` with an isolated probe metamodule ran in both zygote mount
      namespaces; stage, probe script and child reported `uid=0
      ctx=u:r:su:s0`; `META_RESULT ok=2 failed=0`; root marker `0:0`. Grants and
      policy unchanged; probe tree and files removed. Evidence
      `FINDINGS-pass9.md`, transcript `98`.)
- [ ] Historical 03:14:52Z grant attribution (open release blocker). (Audit line
      8318 `uid=2000 pid=18265 op=grant decision=allow com.termux
      via=root-delegation`; no matching automation tap; cause/actor/confirmation
      not established. This pass produced zero new authorization decision audit
      operations after baseline line 8638.)
- [ ] Diagnostics preview is redacted; SAF save and share work; offline state
      still builds the archive.
- [ ] Audit history filters (search, application, operation, last-hour/day/
      7/30/90-day, retention window, From/To dates), pagination, text and JSON
      export, copy and share work. Clearing device records remains unavailable
      and is labelled so. (Observed: controls present, no-clear statement, 200
      entries over 4 pages, Page 2 loaded, JSON export saved 33,509 bytes; not
      every filter, copy or share tested.)

## Settings, backup and templates

- [ ] Settings groups (Appearance, Navigation, Language, Security, Root
      configuration, Modules, Backup, Audit history, Developer options, System,
      Compatibility) open and persist choices.
- [ ] Appearance and settings backup export through SAF; import shows preview,
      differences and section chooser; restore and rollback work. (Export saved
      969 bytes; import preview verified schema 1 and integrity and showed four
      sections; restore and rollback not run.)
- [ ] Invalid, tampered, oversized and secret-containing backup files are rejected.
- [ ] Permission template create/edit/duplicate/delete/import/export/search/sort/
      preview works; templates are not applied to device grants. (Empty state
      and New template validation observed; full CRUD not run.)
- [ ] Repository source reorder, enable/disable, add/edit/remove, connection
      test, config import/export and confirmation work. (Sources screen and
      controls observed; actions not exercised.)

## Repositories and modules

- [ ] Catalog sync shows live time; offline/cached state and last successful sync
      are correct; malformed metadata does not replace last good cache. (25
      modules and live sync time observed; offline/cache paths not tested.)
- [ ] Search, source filter and sort persist across navigation and restart.
- [ ] Installed-version and update badges are accurate against current modules.
- [ ] Repository download validates archive and URLs; cancellation and errors are
      reported.
- [ ] Module search/sort, metadata, storage size unavailable state, enable/disable
      with inert fixture, WEBUI/action/remove/restore dialogs behave as documented.
      (Search narrowed to 1 of 6; storage unavailable text observed; no module
      action was pressed.)
- [ ] Module install of an inert test ZIP succeeds; invalid ZIP is rejected;
      cancellation leaves no partial state.

## Updates and recovery

- [ ] Update check reaches the service on a working network; offline, rate-limit
      and cancellation states are correct. (Second pass: reaches the service and
      shows `No published release was found for this project.` for HTTP 404 on
      the final artifact; earlier `Could not resolve download host.` failure was
      fixed by moving the fetch to `Dispatchers.IO`. Tenth pass adds opt-in,
      rate-limited launch checks, explicit prerelease channel and contract tests
      distinguishing 404 from no eligible release; live checks and device UI
      remain unverified. No published release existed.)
- [ ] Verify the canonical `PhantomSU-arm64-v8a-release.apk` asset selector,
      launch-check cancellation/rate limit and prerelease choice on device UI.
      (Tenth pass: fixture/contract tests only.)
- [ ] Release with a valid arm64-v8a APK and SHA-256 digest offers download;
      progress and cancel work; partial file is removed on cancel/failure.
- [ ] Digest mismatch, wrong package, older version or signer mismatch is rejected
      before installer handoff.
- [ ] Explicit confirmation opens the Android package installer; no silent install
      occurs; unknown-sources guidance appears when needed.
- [ ] Interrupted backup, corrupt preferences, failed import and interrupted
      harness upgrade recovery steps in `RECOVERY.md` behave as written.
      (Tenth pass: durable settings recovery journal is tested for interruption
      after each section and corrupt journal; device UI and real process-kill
      recovery not run. Provider metadata loss/failed provider update rollback
      is a release blocker and remains untested even with inert fixtures.)
- [ ] Verify recovery UI with disconnected, incompatible and stale providers;
      preserve original provider metadata and user settings on failed or
      interrupted updates. (Not run; no autonomous provider recovery exists.)

## Release variant

- [ ] Build the release variant with authorized signing credentials (never commit
      keys) and verify APK signature schemes and certificate identity.
      (Tenth pass: production credentials absent; only a debug-signed optimized
      smoke APK was built. v2 signature verified for the debug signer only.)
- [ ] Install and launch the R8/resource-shrunk release APK on the SM-G986U1.
      (Tenth pass: not installed; host smoke R8/resource shrinking completed
      after four narrow commons-compress `-dontwarn` rules. Serialization,
      WebUI, navigation and update checks on the shrunk APK were not run.)
- [ ] Repeat the core screens, WebUI bridge, Shizuku service binding, backup and
      update flows on the optimized release build.

## Evidence

Record build identity, APK SHA-256, date, device state and screenshots for every
passing item. Do not mark a check passed from a unit test or an older build.

Related documents: [PARITY_MATRIX.md](PARITY_MATRIX.md),
[KNOWN_ISSUES.md](../KNOWN_ISSUES.md), [RECOVERY.md](../RECOVERY.md).

Fifteenth-pass source and host result (2026-12-22): shortcut pinning now checks
the exact stable shortcut ID before submission and shows "Already pinned." for a
known pinned shortcut without an automatic second request. Mode `0737` source
was changed to `0770` with daemon group; existing phone directories remain
`0737` and still need migration verification. No new device install was made.

## Pass 17 note (2026-12-22)

- No new device tests run. Build 45 (`889dc2b6...`) remains the last installed device build. CI workflow aggregate failure path is now deferred and exercisable via the disposable fixture workflow. Compose UI tests still blocked by missing dependencies. See `FINDINGS-pass17.md`.

## Pass 18 note (2026-12-22)

- No new device tests. CI wiring validated synthetically. Compose UI test blocked by Robolectric activity resolution. Full assemble blocked by missing NDK/Rust locally (CI uses ONDK r30.1). See FINDINGS-pass18.md.

## Pass 22 note (2026-12-23)

- Physical Samsung SM-G986U1 (API 33, user 0) baseline recorded. Installed
  Manager build 45, SHA-256 `889dc2b6...`, signer `c5228023...`.
- Instrumentation test APK signer `37a33801...` does not match. Both reviewed
  methods not run. No device changes made.
- See `FINDINGS-pass22.md`.

## Pass 19 note (2026-12-23)

- Compose host smoke + retry tests pass under Robolectric API 33. CI matrix validated locally. Full assemble blocked by missing NDK/Rust. See FINDINGS-pass19.md.

## Pass 36 note (2026-12-25)

- No phone command, install, reboot or settings change. The S20+ keeps build 74 (`com.phantomsu.app`, versionCode 74, last update 2026-12-23 21:41:36) with a signer different from the local debug key. Deployed `/data/local/tmp/srm` is unchanged: `srmd` `b17f84fd...`, `srm` `df45ce55...`, `ksud` `cf526e6e...`, `libexecshim32.so` `952ac21c...`. The pass-36 prebuilts (`srmd` `c60e4956...`, `srm` `4e276f10...`, `ksud` `a7b87e94...`, `busybox` `f60f64bc...`) were not deployed.
- Host verification: `make -C srm test-c` passed (`test_srm` 194 checks, `test_ksud` 95, `test_risk` 88, `test_selinux_stage` 100, `test_bpf_diag` 29, `test_zygisk` 171, `test_soft_reboot` 65, `module_install_test ok`, `integration ok` including the risk gate). No Kotlin changed; last local JVM/Robolectric reports remain 438 tests in 66 suites (0 failures/errors/skipped) and lint 0 errors / 70 warnings / 9 hints. `:app:assembleRelease -PallowDebugSignedRelease=true` passed in 7m 21s and built `build/app/outputs/apk/release/PhantomSU-v0.1(74)-arm64-v8a-release.apk` (4,484,140 bytes, SHA-256 `d463e0e5…e5ea557`), v2-signed with one signer, `CN=Android Debug`, cert `c5228023…70b8ae` (not the installed build 74 signer). Packaged hashes match `srm/prebuilt/android/SHA256SUMS`.
- New device checks open: physical Volume Down confirmation for a Low/Medium ZIP (with the 5-second timeout path) from the Manager and `ksud module install`; High/Extreme block display in the Manager; root-copy fallback for a ZIP only root can read; and `ksud module risk` on the deployed harness. Manager screen shortcuts, `ksud profile`, `ksud sepolicy`, `ksud feature` and Android users 1+ stay open (profile/sepolicy/feature need kernel hooks; users 1+ need multi-user backend support).

## Pass 35 note (2026-12-25)

- No phone install or settings change. The S20+ keeps build 74 (`com.phantomsu.app`, versionCode 74, last update 2026-12-23 21:41:36); its signer differs from the local debug keystore, so local test APKs cannot update it in place.
- Deployed harness `/data/local/tmp/srm`: `srmd` `b17f84fd...`, `srm` `df45ce55...`, `ksud` `cf526e6e...`, `libexecshim32.so` `952ac21c...`. The rebuilt prebuilts for this pass (`srmd` `5e56d8a3...`, `srm` `f96033fe...`) were not deployed.
- Host verification: `make -C srm test-c` passed (`test_srm` 194 checks, `test_ksud` 86, `test_selinux_stage` 100, `test_bpf_diag` 29, `test_zygisk` 171, `test_soft_reboot` 65, integration ok). Manager JVM/Robolectric: 438 tests in 66 suites, 0 failures/errors/skipped; lint 0 errors / 70 warnings / 9 hints; `:app:compileReleaseKotlin` passed; `:app:assembleRelease -PallowDebugSignedRelease=true` passed in 8m 6s and built `build/app/outputs/apk/release/PhantomSU-v0.1(74)-arm64-v8a-release.apk` (4,473,472 bytes, SHA-256 `9f7568a7…971eb8`), v2-signed with one signer, `CN=Android Debug`, cert SHA-256 `c5228023…70b8ae` (not the installed build 74 signer `77de8d0…`). Packaged `srmd` (`5e56d8a3…`), `srm` (`f96033fe…`), `ksud` (`cf526e6e…`) and `libexecshim32.so` (`952ac21c…`) match `srm/prebuilt/android/SHA256SUMS`.
- New device checks still open: module card updates from `actionIcon`/`webuiIcon`; shortcut pinning with a module icon; `updateJson` badge, release notes, reviewed update install and failure states on a real module; `ksud module config` from inside a module and `--internal`; single-metamodule refusal and `metauninstall.sh` during a real removal; Manager Diagnostics soft restart on real modules; and a live 32-bit Zygisk app check on the newly built shim (the prior shim was checked on the S20+).
