# SM-G986U1 validation — ninth pass, 2026-12-21 (metamount stage su domain)

Device: Samsung SM-G986U1, Android 13 (API 33), build
TP1A.220624.014.G986U1UESCHXL1, kernel `4.19.113-27095354`, serial
R5CN102RCQZ, Android user 0, display override 1080x2400, density 450.

## Request

Test the `metamount` boot stage with an isolated probe metamodule to confirm
it also runs in `u:r:su:s0` without changing grants or policy, then clean up
the probe.

## Artifact and code

- No code or artifact changed in this pass. The installed and deployed build
  remains the pass-8 artifact `0078f14c2677e9108e66ff3c970663ae1880b4cfcb8815c84b504b5e88d80c7e`
  (26,397,442 bytes), with `srmd`
  `14e2cf7a74c7c84c7f5c63ea6c875d7685d48d2d80f8a6d31423b7ff44125991`,
  `libjailbreak.so` `9d2148e1...`, `libexecshim.so` `e4d4e003...`, `su`
  `b1a6aaf0...` and `busybox` `c8526f58...`.

## Device test

- Created an isolated fake ADB tree under `/data/local/tmp/psu-meta-adb` with
  one probe metamodule `zz-meta-probe` (`module.prop` has `metamodule=1`,
  `metamount.sh` prints uid, context, child context, module path and mount
  namespace). No module was added under `/data/adb/modules`.
- Ran the production `/data/local/tmp/srm/boot_hook.sh metamount` stage through
  the root executor with the same `su_exec` and exec-shim wrapper as
  `srmd` `run_boot_stage()`.
- Results:
  - `STAGE_BEGIN stage=metamount uid=0 ctx=u:r:su:s0 ... metamodule=zz-meta-probe`
  - `META_BEGIN id=zz-meta-probe pid=15748 ... uid=0`
  - `META_PROBE uid=0 ctx=u:r:su:s0 child=u:r:su:s0 module=zz-meta-probe modpath=/data/local/tmp/psu-meta-adb/modules/zz-meta-probe pwd=/ mnt=mnt:[4026535149]`
  - `META_END id=zz-meta-probe pid=15748 rc=0`
  - the same script ran in the other zygote namespace (`pid=15749`,
    `mnt=mnt:[4026534236]`) with `ctx=u:r:su:s0`, child `u:r:su:s0`, `rc=0`
  - `META_RESULT id=zz-meta-probe script=/data/local/tmp/psu-meta-adb/modules/zz-meta-probe/metamount.sh ok=2 failed=0`
  - `STAGE_END stage=metamount rc=0`; `root_client_rc=0`
  - root marker `/data/local/tmp/psu-metamount-root-file` recorded both
    namespace runs with `ctx=u:r:su:s0` and was owned by `0:0`.
- `srm jailbreak status` reported zygote PIDs `15748,15749`, `overlay=on`,
  `app_su=on`, `jailbreak=active policy=modified policy_saved=yes`.

## Grants, policy and cleanup

- No grant or policy operation occurred; audit tail contains only status reads
  after the pass-8 prepare log.
- `policy.conf` SHA-256
  `56dfe6a89ed426f7c8a3b74d62a7b6939115e4a508908b25f95fb88bf71c235c`
  before cleanup and after cleanup, with the same three rules
  (`in.hridayan.ashell 10019`, `com.phantomsu.app 2000`, `com.termux 10414`).
  `policy_sha=saved_sha=adc10cc799a42260e1d01b4be075e49a17cca7fbfca7d41437ba5155f2ff1545`.
- Cleanup removed `/data/local/tmp/psu-meta-adb`,
  `/data/local/tmp/psu-meta-db`, `/data/local/tmp/psu-h-metamount.txt` and the
  root marker. No `/data/local/tmp/psu-*` probe files remain; root listing shows
  the six original modules (`bindhosts`, `privmod`, `rezygisk`, `webprobe`,
  `zygisk-assistant`, `zygisksu`).
- Device state: `srmd` PID 18574, TCP port 40821; SELinux `Enforcing`; boot ID
  unchanged `93199902-7e3e-4331-8179-5204ba413113`.
- Transcript: `98-metamount-su-domain-state.txt`.

## Checks and open items

- No code changed, so the pass-8 host `make test-c` and Gradle checks (283
  tests in 47 suites, lint 0 errors/35 warnings/8 hints, `:verifyS20Payload`)
  remain the latest build checks.
- `metamount` is now device-verified in both zygote mount namespaces. Remaining
  open items are unchanged: SRM module install `module.prop.orig` backup for
  Zygisk Next, Zygisk supervisor reattach device test, historical `03:14:52Z`
  grant attribution, production signing, clean native NDK/Rust rebuild, release
  R8 validation, Manager lock runtime, clean-install onboarding and wider
  visual/accessibility workflows.
