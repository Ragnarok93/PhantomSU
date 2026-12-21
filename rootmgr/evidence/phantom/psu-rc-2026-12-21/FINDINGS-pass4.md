# SM-G986U1 validation — fourth pass, 2026-12-21 (Termux app-facing su)

Device: Samsung SM-G986U1, Android 13 (API 33), build
TP1A.220624.014.G986U1UESCHXL1, kernel `4.19.113-27095354`, serial
R5CN102RCQZ, Android user 0, display override 1080x2400, density 450.

## Final artifact

- Base revision: `4c8d4352d3e314e5689a3ba51e183912a228ac60` plus uncommitted
  working-tree changes (third-pass changes preserved, plus pass-4 changes).
- Debug APK: `build/app/outputs/apk/debug/PhantomSU-v0.1(37)-arm64-v8a-debug.apk`
- Size: 26,205,432 bytes
- SHA-256: `4a765a48aab7595a1bfa385474a7bfb672e7ae1e5e3c1a5c4779658fc7aa367f`
- Installed APK on device has the same SHA-256:
  `/data/app/~~5djIWH_uBc46KTnP58t5uA==/com.phantomsu.app-P_BYovGV_qeRLWI72ek0oA==/base.apk`.
- Packaged `assets/srm/srmd` SHA-256:
  `21679988ac162aa057d18937670d1620885504be4c70508cf19b9d61fb95af1b`
  (the rebuilt daemon deployed in `/data/local/tmp/srm/srmd`).
- Package `com.phantomsu.app`, versionCode 37, versionName 0.1, targetSdk 37.
- Built with Windows Gradle 9.7.1 / JDK 21 and the existing `jniLibs`; native
  rebuild tasks excluded (Windows SDK has no NDK), temporary
  `ANDROID_USER_HOME` with the WSL debug keystore, `:verifyS20Payload` passed,
  `local.properties` restored after the build.

## Root cause 1 — app-facing `su` missing after Zygisk Next start

- Previous evidence: Zygisk Next start was allowed at `2026-12-20T09:23:17Z`;
  `zygote64` PID `22466` elapsed time matched that restart; Zygisk state was
  active/provider `zygisksu`/zygote64 PID 22466; jailbreak status reported
  `overlay=off app_su=off`; `/system/bin/su` was absent.
- Cause: the Zygisk Next start mounted the overlay before restarting Zygote.
  The new Zygote mount namespace lost `/system/bin/su`.
- Fix in `srm/src/srmd.c`: `zygisk_remount_overlay()` now remounts the overlay
  after confirmed Zygisk Next restart and requires `overlay=on` and
  `app_su=on`; the supervisor also remounts when the `zygote64` PID changes.
  `srm/tests/device_integration.sh` asserts `overlay=on` and `app_su=on` after
  start. The arm64 `srmd` was rebuilt with WSL NDK 27.2.12479018, installed in
  `srm/prebuilt/android/srmd`, and its checksum updated.
- **Fresh-start device verification (same pass, 05:20-05:29Z):** the first fresh
  start failed before the overlay remount. `zygisk stop` moved the provider to
  `ready` (`overlay=off app_su=off`), then `zygisk start` returned
  `zygisknext daemon did not start: ❌ Could not connect to service!;
  rollback=overlay-off,provider-stop`. Logcat showed `fopen ./module.prop.orig
  failed`. Zygisk Next `customize.sh` creates `module.prop.orig`, but SRM's
  manual module install did not; `zygisk stop` overwrote `module.prop` with an
  exit message, and the next start could not restore the original prop.
- **Recovery and retry:** the original 211-byte `module.prop` was restored from
  `/data/local/tmp/zygisk-next-1.5.3.zip`, and `module.prop.orig` was created
  from it (matching Zygisk Next's installer). The generated `disable` file and
  `.abort_msg`/`.injecting` runtime state were removed. No module binary,
  policy, SELinux or grant data changed. The retry at `05:27:19Z` succeeded:
  `START_RC=0`, `phase=active injected=1 zygote64_pid=15748` (restarted from
  `22466`), detail `started: provider confirmed zygote64 injected; overlay
  restored app_su=on`; jailbreak status `zygote_pid=15748 zygote_pids=15748,15749
  overlay=on app_su=on`; audit `05:27:30Z op=zygisk decision=allow start`.
  Host C tests also pass. Full transcript: `88-zygisk-fresh-start.txt`.
- **Post-start app check:** the Zygote restart killed old `srmd` PID 11070 and
  restarted `adbd`. `srmd` was started again with the Manager cold-start line
  (PID 23224, TCP port 42571). Real Termux PID 23455 then printed `PhantomSU su
  1.0 (SRM1)` for `su -v`; `su -c id` reached `srmd` and created pending
  request `com.termux id=1 timeout=10s`, which timed out at `05:29:44Z`.
  Screenshot: `88-termux-su-after-zygisk-fresh-start.png`. Policy stayed at the
  original two rules; no grant or approval was made.

## Root cause 2 — Termux could not connect to `srmd`

- After the overlay was on, Termux `su -v` printed `PhantomSU su 1.0 (SRM1)`,
  but `su -c id` printed `su: cannot connect to srmd: Permission denied` and
  no request reached `srmd`.
- Evidence: Termux `0.118.3` has targetSdk 28 and runs in SELinux domain
  `u:r:untrusted_app_27:s0:c158,c257,c512,c768`. The jailbreak policy marks only
  `shell,untrusted_app,su,adbd,zygote,system_server` permissive
  (`jailbreak_policy.c`/`.h`). `/data/local/tmp/srm/db/srmd.sock` was mode 0666
  shell shell with db directory 711, but SELinux denied the `untrusted_app_27`
  connect.
- Fix chosen: start `srmd` with the existing loopback TCP transport
  (`--tcp 0`) instead of changing SELinux or authorization policy. Loopback TCP
  is already used by the host integration tests as the device transport, and
  the daemon still authenticates each app peer by TCP owner UID, PID and package
  ancestor. `ManagerRepository.kt` now adds `--tcp 0` to the cold-start line;
  `ManagerRepositoryStartTest.kt` asserts the flag.
- Device evidence before the fix: `srmd` PID 3421 logged
  `ready db=/data/local/tmp/srm/db ...` with `srmd.sock` only and no
  `sock.port`; Termux got `Permission denied` with no audit request.
- Device evidence after the fix: old `srmd` was stopped and Manager cold-started
  it through the new start line. PID `11070` logged
  `srmd: ready tcp=127.0.0.1:33557 db=/data/local/tmp/srm/db uid=2000 policy_rules=2`;
  `sock.port` is mode 0644 with `33557`. Termux `su -v` printed
  `PhantomSU su 1.0 (SRM1)`. Termux `su -c id` reached the daemon:
  - `op=open decision=deny com.termux`
  - `op=request decision=pending com.termux id=1 timeout=10s want=permanent`
  - `op=request-timeout decision=deny com.termux id=1 timeout=10s`
  - repeated `op=auth decision=deny com.termux` polls while pending
  - Termux printed `su: permission request was denied or timed out`

## Authorization blocker — no real Termux root result

- Policy file is unchanged and has only two rules:
  `uid 10019 pkg in.hridayan.ashell allow` and
  `uid 2000 pkg com.phantomsu.app allow`. It has no Termux allow rule.
- The pending request from `com.termux` (uid 10414) expired after 10 seconds.
  No approval, grant, deny, revoke or policy change was made. This matches the
  instruction not to grant Termux access or change policy.
- Therefore a real Termux successful root result (`su -c id` returning uid 0)
  was **not** obtained. The connection path is fixed, but authorization remains
  a separate user action. Termux compatibility acceptance stays open; it is not
  a remaining Manager/backend gap found by this pass.

## Automated verification

- Command: `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug
  :verifyS20Payload` with temporary Windows SDK paths in `local.properties`,
  temporary `ANDROID_USER_HOME`, and native rebuild tasks excluded.
  `BUILD SUCCESSFUL`, exit 0; `:verifyS20Payload` ran.
- Unit tests: **283 tests in 47 suites, 0 failures, 0 errors, 0 skipped.**
- Lint: **35 warnings, 0 errors.**
- Host C tests from the overlay fix: `make test-c` passed (`TEST_C_RC=0`,
  `integration ok`).

## Device state after validation

- Policy file: original two rules only (same before and after).
- Audit after validation: the fresh-start probe added `05:20:33Z op=zygisk
  decision=deny start` (first failed attempt) and `05:27:30Z op=zygisk
  decision=allow start` (successful retry), plus the Termux pending request,
  timeout and auth poll denials above; no new `grant`, `approve`, `revoke`,
  `deny` or `undeny` decision was recorded for Termux. The historical
  `03:14:52Z` grant line is still present and remains unattributed.
- Boot ID unchanged: `93199902-7e3e-4331-8179-5204ba413113`.
- Screen lock remains disabled (`cmd lock_settings get-disabled` = `true`).
- `zygote64` PID 15748 (restarted from 22466 by the fresh start), `srmd` PID
  23224 (restarted with the Manager cold-start line after the Zygote restart),
  `com.termux` PID 23455, overlay on, app-facing `su` present; audit count 9010.
- No grant, lock, policy or reboot state was changed. Module metadata changed
  only to restore the original `module.prop` and add the missing
  `module.prop.orig` from the bundled Zygisk Next ZIP; no module binary changed.

## Evidence additions

- `88-termux-su-after-zygisk-fresh-start.png` — real Termux screen after the
  fresh Zygisk Next start: `su -v` shows `PhantomSU su 1.0 (SRM1)` and
  `su -c id` shows the permission request timeout.
- `88-zygisk-fresh-start.txt` — full baseline, stop, failed first start,
  recovery, successful fresh start and Termux check transcript.
- `86-termux-su-connect-pending.png` — real Termux screen after the TCP fix:
  `su -v` shows `PhantomSU su 1.0 (SRM1)` and `su -c id` shows the permission
  request timeout, not `Permission denied`.
- `87-manager-tcp-start.png` — Manager Home after cold start of the new daemon.
- Earlier pass-4 captures in the same folder: `83-termux-no-su-before.png`,
  `84-termux-su-version.png`, `85-termux-su-id-blocked.png`.

## Remaining open items

- Real Termux root result on the target build under an authorized rule remains
  open. It cannot be obtained without granting Termux access or changing policy,
  which this validation was told not to do.
- Fresh Zygisk Next start now passes on device (`overlay=on app_su=on` after
  Zygote restart). The supervisor path (Zygote PID change without `zygisk
  start`) remains host-tested only.
- **Module install gap found during verification:** SRM's manual module install
  did not copy `module.prop` to `module.prop.orig` as Zygisk Next's
  `customize.sh` does. After `zygisk stop`, the next start failed until the
  original prop was restored from the module ZIP and `module.prop.orig` was
  recreated manually. A backend/installer fix is still needed so fresh
  stop/start works without manual recovery.
- Unexpected 03:14:52Z grant actor/source remains unattributed; keep as release
  blocker.
- Production signing, clean native NDK/Rust rebuild, release R8 validation,
  Manager lock runtime, clean-install onboarding and wider accessibility/workflow
  checks remain open as in pass 3.
