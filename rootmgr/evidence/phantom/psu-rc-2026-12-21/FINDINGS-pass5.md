# SM-G986U1 validation — fifth pass, 2026-12-21 (Termux root + effective permissive)

Device: Samsung SM-G986U1, Android 13 (API 33), build
TP1A.220624.014.G986U1UESCHXL1, kernel `4.19.113-27095354`, serial
R5CN102RCQZ, Android user 0, display override 1080x2400, density 450.

## Final artifact

- Base revision: `4c8d4352d3e314e5689a3ba51e183912a228ac60` plus uncommitted
  working-tree changes (fourth-pass changes preserved, plus fifth-pass changes).
- Debug APK: `build/app/outputs/apk/debug/PhantomSU-v0.1(37)-arm64-v8a-debug.apk`
- Size: 26,397,441 bytes
- SHA-256: `35ba8858739e491e9eb81cfbcca2549fe192e9d5e04328d38adb24b4f91c7690`
- Installed APK on device has the same SHA-256:
  `/data/app/~~ltNkR5SdY-anrUhvEfgKjA==/com.phantomsu.app-uRyK1BKA6nIawJH8jgM-Rw==/base.apk`.
- Packaged and deployed payload hashes:
  - `srmd` `ac0216a8b3d3023d1c462e04ab5b13a72cf9d6de7f27e4f31adff59fccef97ad`
  - `srm` `41a11958eaefe674022a39306a53b985c55fb2f029f8ebaa5f1d3d6875382908`
  - `su` `b1a6aaf04f7c8ec3e830cc8e91af18f344af0b094856bfc7a0b5f51b2db72e9f`
  - `libjailbreak.so` `bdb2f35499d6805dad2903f0729b1d0c04da4c0fa0078b10dfecc9cf1930487c`
  - `libexecshim.so` `e4d4e00387174ba4531a72891cb26afaac4a6c2a7ce22abc6e3cb9be908f14c4`
  - `busybox` `084db78b9c06963465f5a335407c2a1e868a8dad0deacd2786db322093862693`
  - `ksud` `86ca772b97bb7194aaa555e53ad1b402d41e1f6a1f4d1bde5c3aeb088b442d26`
  - `bpf_diag` `22c05759947cc91c20f5bb6dc5b34d55fba63c6d9e8d245ac85fb53947c51e97`

## Root cause 1 — `untrusted_app_27` was not in the effective-permissive policy

- Fourth-pass audit showed Termux `0.118.3` (targetSdk 28, uid 10414) runs as
  `u:r:untrusted_app_27:s0:c158,c257,c512,c768`. The jailbreak policy made only
  `shell,untrusted_app,su,adbd,zygote,system_server` permissive, so Termux's
  concrete domain `untrusted_app_27` stayed enforcing.
- Fix: `srm/src/jailbreak_policy.h` and `.c` now require and set all concrete
  `untrusted_app` targetSdk domains: `shell`, `untrusted_app`,
  `untrusted_app_25`, `untrusted_app_27`, `untrusted_app_29`,
  `untrusted_app_30`, `su`, `adbd`, `zygote`, `system_server`.
  Values on the device stock policy: `adbd=173`, `shell=1412`, `su=1420`,
  `system_server=1425`, `untrusted_app=1444`, `untrusted_app_30=1445`,
  `untrusted_app_29=1446`, `untrusted_app_27=1447`, `untrusted_app_25=1448`,
  `zygote=1482`.
- `srmd.c` validation now requires all ten names. `policy-generate` broadens an
  already-modified live policy with `policy_prepare` when it lacks newly
  required domains, and `activate` revalidates the saved policy and regenerates
  it on a required-domain mismatch.
- Host policy test updated: `permissive_count=10`, new SHA-256
  `82ecf08107e203cf8125a3767a7929751719753de1531b62e3b475c37e92d61c`.
- Device: old saved policy had SHA-256 `a668c7f4...`; `srm jailbreak generate`
  ran with `origin=live generated=yes` and saved SHA-256 `adc10cc7...`.
  `srm jailbreak activate` returned `jailbreak=active policy=modified loaded=1
  enforce=Enforcing ... overlay=on ... app_su=on`; the boot ID stayed
  `93199902-7e3e-4331-8179-5204ba413113` (no reboot).
- Live policy check through the root executor and rebuilt `libjailbreak.so`:
  `JB_POLICY_CHECK result=ok policyvers=30 types_nprim=4151
  permissive_count=10 permissive_bits=173(adbd),1412(shell),1420(su),1425(system_server),1444(untrusted_app),1445(untrusted_app_30),1446(untrusted_app_29),1447(untrusted_app_27),1448(untrusted_app_25),1482(zygote)`.
  This directly shows `untrusted_app_27` (bit 1447) is permissive while global
  SELinux stays `Enforcing`.

## Root cause 2 — TCP app-facing `su` shell request failed identity and output

- After granting Termux, `su -c id` reached `srmd` `open` (allowed, pid 29768),
  then failed with `su: cannot authenticate caller uid=10414: the request
  carries no pid to verify`; audit recorded `op=shell decision=deny missing_pid`.
- Cause 1: `su.c` appended the caller `P<pid>` token to `open` and other RPCs,
  but not to the TCP `shell` request. `srmd.c` requires a verified pid for every
  TCP app peer. `proto.c` also did not strip a trailing `P<pid>` from `shell`.
- Cause 2: the `su` shell path always used `sendmsg` with `SCM_RIGHTS` and did
  not print the captured output returned by the TCP `shell` reply (`out=`).
- Fix: `proto.c` now strips a valid trailing `P<pid>` from `shell` requests and
  stores it; `su.c` now appends `P<pid>` to the shell request, sends a plain TCP
  line, prints the `out=` payload by decoding `\n`, and returns the command
  exit code. Host tests cover the new TCP shell parsing (165 `test_srm` checks).
- A running Termux process held the old overlay mount namespace and the old
  `su` (`7da16b06...`), while the new zygote namespace had the new `su`
  (`b1a6aaf0...`). Force-stopping and reopening Termux loaded the new `su` and
  the shell succeeded.

## Termux authorization and real device result

- The user asked to make Termux work properly, so the Termux allow rule was
  written through the supported root-delegated gateway path:
  `2026-12-21T05:51:31Z uid=2000 pid=0 op=grant decision=allow com.termux via=root-delegation`.
- `policy.conf` now has three rules:
  `uid 10019 pkg in.hridayan.ashell allow`,
  `uid 2000 pkg com.phantomsu.app allow`,
  `uid 10414 pkg com.termux allow`.
- Real Termux (`com.termux` 0.118.3, uid 10414, PID 32446,
  context `u:r:untrusted_app_27:s0:c158,c257,c512,c768`) results:
  - `su -c id` printed
    `uid=0(root) gid=0(root) groups=0(root),3009(readproc) context=u:r:shell:s0`.
    Screenshot `89-termux-su-id-root.png`.
  - `su whoami` printed `root`; `su touch /data/local/tmp/termux-root-file`
    created a file owned by `uid=0 gid=0` (`-rw-rw-rw- 1 0 0`).
    Screenshot `90-termux-root-touch-and-whoami.png`.
  - `su ls /data/adb/modules` listed `bindhosts`, `privmod`, `rezygisk`,
    `webprobe`, `zygisk-assistant`, `zygisksu`; `su cat` read `policy.conf`.
    Screenshot `91-termux-root-modules-and-policy.png`.
  - Audit recorded `op=open decision=allow com.termux`, `op=shell decision=allow`
    for each command with the Termux pid, and normal session close/termination.
    Full final state transcript: `92-termux-root-final-state.txt`.
- Raw Termux `ls /data/adb/modules` (without `su`) still prints
  `Permission denied`. `/data/adb` is root-only at the DAC level, so that is not
  a permissive failure. Effective-permissive for the Termux domain was verified
  directly by the live-policy check above; no SELinux-only denial test from raw
  Termux was run.
- Comparison note: root commands from Termux run as uid 0 with the project's
  permissive `u:r:shell:s0` root-executor context, not KernelSU-Next's
  `u:r:su:s0` label. Root DAC operations, module visibility, policy access,
  overlay/app-facing `su`, and permissive app-domain behavior work on this
  build; scripts that require the literal `su` SELinux context would need a
  separate context-transition feature.

## Automated verification

- Host C: `make test-c` passed (`TEST_C_RC=0`, `integration ok`):
  `test_srm` 165 checks, `test_jailbreak_policy` all checks,
  `test_ksud` 67 checks, `test_selinux_stage` 100 checks, `test_bpf_diag`
  29 checks, `test_zygisk` 171 checks.
- Android: `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug
  :verifyS20Payload` with temporary Windows SDK paths in `local.properties`,
  temporary `ANDROID_USER_HOME`, native rebuild tasks excluded. Final build
  `BUILD SUCCESSFUL` in 5m56s, exit 0; **283 tests in 47 suites, 0 failures,
  0 errors, 0 skipped**; lint **0 errors, 35 warnings, 8 hints**;
  `:verifyS20Payload` passed; `local.properties` restored.
- Payload built with WSL NDK 27.2.12479018; `srm/prebuilt/android/` and
  `SHA256SUMS` updated; final installed APK digest matches.

## Device state after validation

- `srmd` PID 32079, TCP loopback port 36863, `overlay=on app_su=on`,
  `jailbreak=active policy=modified policy_saved=yes`, policy and saved SHA-256
  `adc10cc799a42260e1d01b4be075e49a17cca7fbfca7d41437ba5155f2ff1545`.
- `zygote64` PID 15748 (15749 zygote32), Termux PID 32446; boot ID unchanged
  from `93199902-7e3e-4331-8179-5204ba413113`; SELinux `Enforcing`; screen lock
  disabled `true`.
- Policy now includes the explicit `uid 10414 pkg com.termux allow` rule.
- Temporary device scripts, test file and screenshots were removed after
  copying evidence into this folder.

## Remaining open items

- **Module install gap remains:** SRM's manual module install still does not
  create Zygisk Next's `module.prop.orig`; fresh stop/start needed manual
  recovery in pass 4. A backend/installer fix is still needed.
- Zygisk supervisor reattach (Zygote PID change without `zygisk start`) remains
  host-tested only.
- Historical `03:14:52Z` grant remains unattributed; keep as a separate release
  blocker.
- Production signing, clean native NDK/Rust rebuild, release R8 validation,
  Manager lock runtime, clean-install onboarding and wider accessibility/workflow
  checks remain open as in earlier passes.
- Raw Termux SELinux-only denial parity and `u:r:su:s0` context transitions were
  not implemented.
