# SM-G986U1 validation — sixth pass, 2026-12-21 (app-facing su domain)

Device: Samsung SM-G986U1, Android 13 (API 33), build
TP1A.220624.014.G986U1UESCHXL1, kernel `4.19.113-27095354`, serial
R5CN102RCQZ, Android user 0, display override 1080x2400, density 450.

## Request

Termux root commands ran in permissive `u:r:shell:s0`, not KernelSU-Next's
`u:r:su:s0`. Add a permissive `su`-domain transition for app-facing `su` so root
scripts that check the SELinux context work equivalently.

## Final artifact

- Base revision: `4c8d4352d3e314e5689a3ba51e183912a228ac60` plus uncommitted
  working-tree changes (pass 6 on top of pass 5).
- Debug APK: `build/app/outputs/apk/debug/PhantomSU-v0.1(37)-arm64-v8a-debug.apk`
- Size: 26,397,440 bytes
- SHA-256: `847b24b2c8f03afbf90e7aad7503c9a4d9dbeda18f41d5c09d0672aced944ca7`
- Installed APK on device has the same SHA-256:
  `/data/app/~~NvEalWg0l7lOc0ydH5jAlw==/com.phantomsu.app-pgE36cW0bmOMwZyhZH75ag==/base.apk`.
- Packaged and deployed payload hashes:
  - `srmd` `a5ee7139e0d0b687ab6c2a440d8a21af5ba2a388644d356667452be16a3d3c05`
  - `srm` `41a11958eaefe674022a39306a53b985c55fb2f029f8ebaa5f1d3d6875382908`
  - `su` `b1a6aaf04f7c8ec3e830cc8e91af18f344af0b094856bfc7a0b5f51b2db72e9f`
  - `libjailbreak.so` `9d2148e18fa8ce76ead409bba36698dd0b7425109208eafdc0ad4472e13030af`
  - `libexecshim.so` `e4d4e00387174ba4531a72891cb26afaac4a6c2a7ce22abc6e3cb9be908f14c4`
  - `busybox` `792d0dffe9bbb2922c14e6e3e117aa6a0e1b9aebeded1a973c2a0f7db96f44e7`
  - `ksud` `86ca772b97bb7194aaa555e53ad1b402d41e1f6a1f4d1bde5c3aeb088b442d26`
  - `bpf_diag` `22c05759947cc91c20f5bb6dc5b34d55fba63c6d9e8d245ac85fb53947c51e97`

## Cause and fix

- The live jailbreak policy already marked `su` permissive (bit 1420), and a
  device probe showed `setcon("u:r:su:s0")` works: direct shell -> su and the
  fallback shell -> adbd -> su succeeded; a child shell reported `u:r:su:s0`.
  The missing piece was the app-facing root command path, which always ran the
  root executor shell in `u:r:shell:s0`.
- `srm/src/jailbreak_helper.c`: added `JB_OP=su_exec`. It reads `JB_CMD`, calls
  `setcon("u:r:su:s0")` (fallback: `u:r:adbd:s0` then `u:r:su:s0`), verifies
  `/proc/self/attr/current` starts with `u:r:su:s0`, then execs
  `/system/bin/sh -c "$JB_CMD"` (fallback `/bin/sh`). `JB_QUIET=1` suppresses
  the helper's start log so command output stays clean; failures print
  `JB_SU_EXEC result=failed ...`. The helper constructor still unsets
  `LD_PRELOAD` before dispatch.
- `srm/src/srmd.c`: `build_child_cmd()`, `build_watched_cmd()`,
  `spawn_with_fds()` and `spawn_capture_watch()` now take `as_su`. The shell
  handler passes `app_peer` only for app-facing shell sessions. With `as_su`,
  the command (including the existing exec-shim wrapper) runs through
  `/system/bin/true` with `LD_PRELOAD=libjailbreak.so`, `JB_OP=su_exec`,
  `JB_QUIET=1` and `JB_CMD=<command>`. Boot stages, module actions and admin
  `srm` shells stay in `u:r:shell:s0`.
- `su.c`, `proto.c` and the policy code are unchanged in this pass.

## Real device results

- Real Termux `su cat /proc/self/attr/current` printed `u:r:su:s0`.
- Real Termux `su -c id` printed
  `uid=0(root) gid=0(root) groups=0(root),3009(readproc) context=u:r:su:s0`.
- A Termux `su /data/local/tmp/psu-ctx-test.sh` run printed:
  - `PARENT uid=0 ctx=u:r:su:s0`
  - `CHILD ctx=u:r:su:s0`
  - root file `/data/local/tmp/psu-su-ctx-file` owned by `0:0`
  - `ls /data/adb/modules` listed `bindhosts`, `privmod`, `rezygisk`.
- Direct helper proof through the root executor:
  `uid=0(root) gid=0(root) groups=0(root),3009(readproc) context=u:r:su:s0`
  and `CTX=u:r:su:s0`, with no helper log noise.
- Termux output stayed clean; audit recorded `op=open decision=allow com.termux`,
  `op=shell decision=allow` for each command, and normal
  `op=session-terminate ... tree=gone` / `op=close` for sessions 1-4.
- Evidence: `93-termux-su-domain.png`, `94-termux-su-domain-child-script.png`,
  `95-termux-su-domain-final.png`, `95-termux-su-domain-state.txt`.

## Automated verification

- Host C: `make test-c` passed (`test_srm` 165 checks, `test_jailbreak_policy`
  all checks, `test_ksud` 67, `test_selinux_stage` 100, `test_bpf_diag` 29,
  `test_zygisk` 171, integration `integration ok`).
- Android: `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug
  :verifyS20Payload` with temporary Windows SDK paths in `local.properties`,
  temporary `ANDROID_USER_HOME`, native rebuild tasks excluded. Final build
  `BUILD SUCCESSFUL` in 6m3s, exit 0; **283 tests in 47 suites, 0 failures,
  0 errors, 0 skipped**; lint **0 errors, 35 warnings, 8 hints**;
  `:verifyS20Payload` passed; `local.properties` restored.
- `tools/update_prebuilt.sh` with WSL NDK 27.2.12479018 exited 0; updated
  `srm/prebuilt/android/` and `SHA256SUMS`.

## Device state after validation

- `srmd` PID 5297, TCP loopback port 59313; deployed `srmd`, `libjailbreak.so`,
  `su` and `busybox` hashes match packaged files.
- No policy change in this pass: saved/live policy remains SHA-256
  `adc10cc799a42260e1d01b4be075e49a17cca7fbfca7d41437ba5155f2ff1545`, with
  Termux rule `uid 10414 pkg com.termux allow` unchanged.
- SELinux global mode `Enforcing`; boot ID unchanged from
  `93199902-7e3e-4331-8179-5204ba413113` (no reboot); lock state untouched.
- Temporary test scripts, root test file and device screenshots were removed
  after copying evidence into this folder.

## Scope and remaining open items

- App-facing `su` session shells now use permissive `u:r:su:s0`. Admin `srm`
  shells, boot stages and module action shells still use `u:r:shell:s0`.
- If `libjailbreak.so` is unreadable, the daemon falls back to the existing
  `u:r:shell:s0` path; this fallback was not device-tested.
- Unchanged open items: SRM module install `module.prop.orig` backup for Zygisk
  Next, Zygisk supervisor reattach device test, historical `03:14:52Z` grant
  attribution, production signing, clean native NDK/Rust rebuild, release R8
  validation, Manager lock runtime, clean-install onboarding and wider
  visual/accessibility workflows.
