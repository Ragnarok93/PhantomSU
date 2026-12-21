# SM-G986U1 validation — eighth pass, 2026-12-21 (boot-stage su domain)

Device: Samsung SM-G986U1, Android 13 (API 33), build
TP1A.220624.014.G986U1UESCHXL1, kernel `4.19.113-27095354`, serial
R5CN102RCQZ, Android user 0, display override 1080x2400, density 450.

## Decision

Yes. KernelSU-Next injects boot-stage commands as `exec u:r:su:s0 root --
/data/adb/ksud <stage>` (post-fs-data, services, boot-completed), and its
late-load path gives the running `ksud` the KSU SELinux domain before policy
enforcement. Module boot scripts inherit the permissive `su` domain there.
PhantomSU should match that behavior for stages that run module or common
scripts: `late-load`, `metamount`, `post-mount`, `service`, `boot-completed`.
The setup-only `prepare` stage has no module scripts and stays in
`u:r:shell:s0` so it can work before policy activation.

## Final artifact

- Base revision: `4c8d4352d3e314e5689a3ba51e183912a228ac60` plus uncommitted
  working-tree changes (pass 8 on top of pass 7).
- Debug APK: `build/app/outputs/apk/debug/PhantomSU-v0.1(37)-arm64-v8a-debug.apk`
- Size: 26,397,442 bytes
- SHA-256: `0078f14c2677e9108e66ff3c970663ae1880b4cfcb8815c84b504b5e88d80c7e`
- Installed APK on device has the same SHA-256:
  `/data/app/~~m-uppiSTnMFqbZX2plTMgw==/com.phantomsu.app-iX_BkoW_CtRkQ0wk7oJwJw==/base.apk`.
- Packaged and deployed payload hashes:
  - `srmd` `14e2cf7a74c7c84c7f5c63ea6c875d7685d48d2d80f8a6d31423b7ff44125991`
  - `srm` `41a11958eaefe674022a39306a53b985c55fb2f029f8ebaa5f1d3d6875382908`
  - `su` `b1a6aaf04f7c8ec3e830cc8e91af18f344af0b094856bfc7a0b5f51b2db72e9f`
  - `libjailbreak.so` `9d2148e18fa8ce76ead409bba36698dd0b7425109208eafdc0ad4472e13030af`
  - `libexecshim.so` `e4d4e00387174ba4531a72891cb26afaac4a6c2a7ce22abc6e3cb9be908f14c4`
  - `busybox` `c8526f5809ec504e84ae617b8aa7a11c90156a2b533a90601b09852357337b9c`
  - `ksud` `86ca772b97bb7194aaa555e53ad1b402d41e1f6a1f4d1bde5c3aeb088b442d26`
  - `bpf_diag` `22c05759947cc91c20f5bb6dc5b34d55fba63c6d9e8d245ac85fb53947c51e97`

## Change

- `srm/src/srmd.c`: `run_boot_stage()` calls
  `spawn_capture_ex(cmd, out, outcap, as_su)` with `as_su=1` for every stage
  except `prepare`. The helper and exec-shim wrappers are the same ones used by
  module actions and app-facing `su`.
- This covers module scripts (`late-load.sh`, `metamount.sh`, `post-mount.sh`,
  `service.sh`, `boot-completed.sh`), metamodule stage scripts and common
  `.d` scripts in those stages. Background scripts launched by `service` and
  `boot-completed` inherit `u:r:su:s0`.
- `prepare` stays in `u:r:shell:s0`. Admin `srm` shells also stay in
  `u:r:shell:s0`. No helper, library, policy or grant code changed.

## Device verification

- Restarted `srmd` with the new binary (`14e2cf7a...`). Its startup prepare
  stage ran as uid 0 in `u:r:shell:s0` and exited 0:
  `STAGE_BEGIN stage=prepare uid=0 ctx=u:r:shell:s0 ...`, `BOOT_HOOK rc=0`.
- Ran the production `/data/local/tmp/srm/boot_hook.sh` stages through the
  root executor with the same `su_exec` + exec-shim wrapper that `srmd`
  `run_boot_stage()` uses. The probe module and fake ADB tree were isolated
  under `/data/local/tmp/psu-stage-adb`, so real modules were not rerun.
- Results for all four stages (`late-load`, `post-mount`, `service`,
  `boot-completed`):
  - `STAGE_BEGIN stage=<stage> uid=0 ctx=u:r:su:s0 ...`
  - `BOOT_SCRIPT stage=<stage> uid=0 ctx=u:r:su:s0 child=u:r:su:s0 ...`
  - each script exited `rc=0`; root marker recorded all four
    `ctx=u:r:su:s0` lines and was owned by `0:0`.
- Full `srm jailbreak activate` was not run, because it would rerun the real
  modules' boot scripts and could restart Zygisk or change device state.
- No grants or policy changed: `policy.conf` SHA-256
  `56dfe6a89ed426f7c8a3b74d62a7b6939115e4a508908b25f95fb88bf71c235c`
  before, after and after cleanup, with the same three rules;
  `srm jailbreak status` kept `jailbreak=active policy=modified
  policy_saved=yes overlay=on app_su=on` and
  `policy_sha=saved_sha=adc10cc799a42260e1d01b4be075e49a17cca7fbfca7d41437ba5155f2ff1545`.
- Device state: `srmd` PID 18574, TCP port 40821; SELinux `Enforcing`; boot ID
  unchanged `93199902-7e3e-4331-8179-5204ba413113` (no reboot).
- Cleanup: probe tree, marker and helper command files removed; root listing
  shows the six original modules. Transcript:
  `97-boot-stage-su-domain-state.txt`.

## Automated verification

- Host C: `make test-c` passed (`test_srm` 165, `test_jailbreak_policy` all
  checks, `test_ksud` 67, `test_selinux_stage` 100, `test_bpf_diag` 29,
  `test_zygisk` 171, integration `integration ok`).
- Android: `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug
  :verifyS20Payload` with temporary SDK paths in `local.properties`, temporary
  `ANDROID_USER_HOME`, native rebuild tasks excluded. Final build
  `BUILD SUCCESSFUL` in 4m26s, exit 0; **283 tests in 47 suites, 0 failures,
  0 errors, 0 skipped**; lint **0 errors, 35 warnings, 8 hints**;
  `:verifyS20Payload` passed; `local.properties` restored.
- `tools/update_prebuilt.sh` rebuilt `srm/prebuilt/android/` and updated
  `SHA256SUMS`.

## Scope and remaining open items

- Module boot-stage scripts and module actions run in permissive
  `u:r:su:s0`. App-facing `su` keeps this context from pass 6. `prepare` and
  admin `srm` shells remain `u:r:shell:s0`.
- If `libjailbreak.so` is unreadable, the daemon falls back to the existing
  `u:r:shell:s0` path; this fallback was not device-tested.
- Metamodule `metamount` uses the same `run_boot_stage()` path; it was not
  exercised in this pass because no metamodule is installed. Pass 9 verified
  it with an isolated probe metamodule in both zygote mount namespaces
  (`FINDINGS-pass9.md`, transcript `98`).
- Unchanged open items: SRM module install `module.prop.orig` backup for Zygisk
  Next, Zygisk supervisor reattach device test, historical `03:14:52Z` grant
  attribution, production signing, clean native NDK/Rust rebuild, release R8
  validation, Manager lock runtime, clean-install onboarding and wider
  visual/accessibility workflows.
