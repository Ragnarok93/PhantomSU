# SM-G986U1 validation — seventh pass, 2026-12-21 (module action su domain)

Device: Samsung SM-G986U1, Android 13 (API 33), build
TP1A.220624.014.G986U1UESCHXL1, kernel `4.19.113-27095354`, serial
R5CN102RCQZ, Android user 0, display override 1080x2400, density 450.

## Request

Extend the permissive `u:r:su:s0` transition to module action shells as well,
so module scripts that check the SELinux context match KernelSU-Next. Verify on
the device without changing grants or policy.

## Final artifact

- Base revision: `4c8d4352d3e314e5689a3ba51e183912a228ac60` plus uncommitted
  working-tree changes (pass 7 on top of pass 6).
- Debug APK: `build/app/outputs/apk/debug/PhantomSU-v0.1(37)-arm64-v8a-debug.apk`
- Size: 26,397,440 bytes
- SHA-256: `915a16b91df26d0be9b9b80d93a19ad21050dac0450a9ca8a62344a87bfbf2d3`
- Installed APK on device has the same SHA-256:
  `/data/app/~~aDY47KXkNiOKOcBRA3fl0g==/com.phantomsu.app-0hJjIPkjOR2QXC4amjjzCw==/base.apk`.
- Packaged and deployed payload hashes:
  - `srmd` `e51bdb8b0538b4693599c6d31fded071d5147ad583b80cc1861dc02cf33ffa3a`
  - `srm` `41a11958eaefe674022a39306a53b985c55fb2f029f8ebaa5f1d3d6875382908`
  - `su` `b1a6aaf04f7c8ec3e830cc8e91af18f344af0b094856bfc7a0b5f51b2db72e9f`
  - `libjailbreak.so` `9d2148e18fa8ce76ead409bba36698dd0b7425109208eafdc0ad4472e13030af`
  - `libexecshim.so` `e4d4e00387174ba4531a72891cb26afaac4a6c2a7ce22abc6e3cb9be908f14c4`
  - `busybox` `09e3d6165953ea8b1dea11df83edb9a7ab1fbf08563df1e9a7a15e482d8d6061`
  - `ksud` `86ca772b97bb7194aaa555e53ad1b402d41e1f6a1f4d1bde5c3aeb088b442d26`
  - `bpf_diag` `22c05759947cc91c20f5bb6dc5b34d55fba63c6d9e8d245ac85fb53947c51e97`

## Change

- `srm/src/srmd.c`: added `spawn_capture_ex(..., int as_su)`. Existing
  `spawn_capture()` calls it with `as_su=0`. `run_boot_action()` now calls it
  with `as_su=1`, so the `boot_hook.sh action` stage and its `action.sh` run
  through `JB_OP=su_exec` in permissive `u:r:su:s0`. The captured child command
  buffer for this path was raised to `SRM_MAX_LINE * 4`.
- The existing `build_child_cmd()` helper wrapper and exec-shim wrapper are
  reused; `libjailbreak.so` and `libexecshim.so` are unchanged.
- Boot stages (`prepare`, `late-load`, `metamount`, `post-mount`, `service`,
  `boot-completed`) and admin `srm` shells still use `spawn_capture()` and stay
  in `u:r:shell:s0`. The host fallback `srm_module_action_run()` is unchanged.
- No grants or policy were changed in code or on the device.

## Device verification

- Created a temporary probe module `/data/adb/modules/zz-su-ctx-probe` with
  `action.sh` through the root executor. Opened an authorized manager session
  using the existing `uid 2000 pkg com.phantomsu.app allow` rule
  (`session=2 uid=2000 pkg=com.phantomsu.app pid=0`), ran
  `srm action zz-su-ctx-probe`, and closed session 2.
- Action output with the packaged `srmd` (`e51bdb8b...`):
  - `STAGE_BEGIN stage=action uid=0 ctx=u:r:su:s0 ...`
  - `ACTION_BEGIN id=zz-su-ctx-probe script=/data/adb/modules/zz-su-ctx-probe/action.sh uid=0`
  - `ACTION_PARENT uid=0 ctx=u:r:su:s0 module=zz-su-ctx-probe late=1 pwd=/data/local/tmp/srm/db/modules/zz-su-ctx-probe`
  - `ACTION_CHILD ctx=u:r:su:s0`
  - root file `/data/local/tmp/psu-action-root-file` created as `0:0`
  - `ACTION_END id=zz-su-ctx-probe rc=0`
  - `action=zz-su-ctx-probe rc=0 log=/data/local/tmp/srm/db/action.log`
- Audit recorded `op=open decision=allow com.phantomsu.app`,
  `op=boot-hook-stage decision=allow action`,
  `op=module-action decision=allow zz-su-ctx-probe rc=0`,
  `op=session-terminate ... tree=none`, and `op=close decision=allow 2`.
  No grant or revoke operation occurred.
- Policy unchanged: `policy.conf` SHA-256
  `56dfe6a89ed426f7c8a3b74d62a7b6939115e4a508908b25f95fb88bf71c235c`
  before and after the action and after cleanup, with the same three rules
  (`in.hridayan.ashell 10019`, `com.phantomsu.app 2000`, `com.termux 10414`).
  `srm jailbreak status` reports `jailbreak=active policy=modified
  policy_saved=yes overlay=on app_su=on`, and
  `policy_sha=saved_sha=adc10cc799a42260e1d01b4be075e49a17cca7fbfca7d41437ba5155f2ff1545`.
- Device state: `srmd` PID 11112, TCP port 59101; SELinux `Enforcing`; boot ID
  unchanged `93199902-7e3e-4331-8179-5204ba413113` (no reboot).
- Cleanup: probe module and test files removed; root listing shows the six
  original modules (`bindhosts`, `privmod`, `rezygisk`, `webprobe`,
  `zygisk-assistant`, `zygisksu`). Full transcript:
  `96-module-action-su-domain-state.txt`.

## Automated verification

- Host C: `make test-c` passed (`test_srm` 165, `test_jailbreak_policy` all
  checks, `test_ksud` 67, `test_selinux_stage` 100, `test_bpf_diag` 29,
  `test_zygisk` 171, integration `integration ok`).
- Android: `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug
  :verifyS20Payload` with temporary SDK paths in `local.properties`, temporary
  `ANDROID_USER_HOME`, native rebuild tasks excluded. Final build
  `BUILD SUCCESSFUL` in 4m19s, exit 0; **283 tests in 47 suites, 0 failures,
  0 errors, 0 skipped**; lint **0 errors, 35 warnings, 8 hints**;
  `:verifyS20Payload` passed; `local.properties` restored.
- `tools/update_prebuilt.sh` rebuilt `srm/prebuilt/android/` and updated
  `SHA256SUMS`.

## Scope and remaining open items

- Module `action.sh` runs in permissive `u:r:su:s0`. App-facing `su` keeps this
  context from pass 6. Boot stages and admin `srm` shells remain in
  `u:r:shell:s0`.
- If `libjailbreak.so` is unreadable, the daemon falls back to the existing
  `u:r:shell:s0` path; this fallback was not device-tested.
- Unchanged open items: SRM module install `module.prop.orig` backup for Zygisk
  Next, Zygisk supervisor reattach device test, historical `03:14:52Z` grant
  attribution, production signing, clean native NDK/Rust rebuild, release R8
  validation, Manager lock runtime, clean-install onboarding and wider
  visual/accessibility workflows.
