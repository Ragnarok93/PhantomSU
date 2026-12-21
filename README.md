# PhantomSU

[![Build PhantomSU APK](https://github.com/Ragnarok93/PhantomSU/actions/workflows/build.yml/badge.svg)](https://github.com/Ragnarok93/PhantomSU/actions/workflows/build.yml)

A root manager in the shape of KernelSU-Next, for Samsung devices whose stock
kernel matches a GhostLock profile: a Superuser page with per-app grants, a
module page that installs Magisk-format zips, `ksud`-compatible module listing, a
boot hook and an audit log. It is developed and proven on the Galaxy S20+
(`SM-G986U1`, kernel `4.19.113-27095354`); the repository also ships profiles for
5.10 and 5.15 kernels.

Root itself comes from the GhostLock exploit chain (CVE-2026-43499), not from a
kernel patch. This repository is the app: it arms the chain, then starts and
drives the root service.

> **Warning.** This is research software for one owned test device. It weakens
> the security of the phone while a chain is armed, it can lose data, and it is
> not ready for daily use. Read [Known limits](#known-limits) before you install.

## Status

> **Current `Release-Candidate` branch (2026-12-21, eleventh pass, uncommitted working tree on `b844628`):**
> The installed and device-checked artifact remains the pass-8/9 build 37 debug
> APK (sha256 `0078f14c2677e9108e66ff3c970663ae1880b4cfcb8815c84b504b5e88d80c7e`,
> 26,397,442 bytes). The eleventh-pass tree is uncommitted and unpushed on
> `b844628` and was not installed on the primary SM-G986U1. No device state
> changed in this pass.
>
> - **Host checks (eleventh pass):** 323 unit tests in 52 suites, 0 failures;
>   lint 0 errors, 36 warnings, 8 hints (offline lint; 4 dependency and 2 version
>   warnings were not evaluated); `:verifyS20Payload` passes; `make -C srm
>   test-c` passed in WSL (`integration ok`, `MAKE=0`).
> - **Clean native candidate:** WSL clean build with NDK 27.2.12479018, Rust
>   1.99.1 and R8 produced
>   `PhantomSU-v0.1(38)-arm64-v8a-release.apk` (4,223,595 bytes, SHA-256
>   `394d49388c1cddb9bac0433bf77785add9c6e978ab97cb3f19d79575ebc0d098`,
>   package `com.phantomsu.app`, versionCode 38, targetSdk 37, arm64-v8a). v2
>   debug signature verified with cert `c5228023...` (same debug key as installed
>   build 37; differs from pass-10 Windows smoke signer `37a33801...`). It is a
>   nonproduction, non-distributable test artifact and was not installed.
> - **Added (host-tested only):** Manager launcher shortcuts (non-exported pin
>   receiver, optional icon, review/confirm dialog, no launch effect, availability
>   and actor/session/module recheck); shared local/catalog package review (ZIP
>   structure, root `module.prop`, SHA-256, version/catalog/digest/provenance,
>   explicit confirm, cancel cleanup); consent journal commits before dispatch,
>   blocks on record failure, settles first callback once and reports update
>   failure; added recovery/audit/catalog tests.
> - **Fixed:** internal type exposure and `PackageReview` syntax compile errors;
>   test expectation/logic failures; WSL build memory stall (use 1.7 GB Gradle
>   heap, 2 workers, 1 Cargo job); lint `MissingClass` from the manifest receiver
>   name (now fully qualified `com.srm.manager.ui.ShortcutPinReceiver`, rebuilt).
> - **Still open:** production signing and certificate continuity; isolated
>   device/AVD upgrade and runtime checks (primary build 37 must not change;
>   available emulator is x86_64 and APK is arm64-only); Compose UI tests (test deps
>   absent offline); optimized APK ZIP/shortcut/review/Manager-lock runtime;
>   TalkBack, large text, reduced motion, dark/AMOLED/dynamic color and Chinese
>   device checks; provider metadata recovery gap and failed provider rollback;
>   03:14:52Z Termux grant attribution (backend has no operation ID; revoke is
>   separate); CI run `50754211957` covers only `b844628`, so revised workflows
>   are unrun. The build stays internal.
>
> **Prior tenth-pass record (historical):**
>
> **Current `Release-Candidate` branch (2026-12-21, tenth pass, uncommitted working tree on `b844628`):**
> The installed and device-checked artifact remains the pass-8/9 build 37 debug
> APK (sha256 `0078f14c2677e9108e66ff3c970663ae1880b4cfcb8815c84b504b5e88d80c7e`,
> 26,397,442 bytes). App-facing `su`, module actions and module boot stages
> (`late-load`, `metamount`, `post-mount`, `service`, `boot-completed`) were
> verified in `u:r:su:s0` on that artifact; the setup-only `prepare` stage and
> admin `srm` shells stay `u:r:shell:s0`. The tenth pass adds host-tested only:
> explicit consent review with identity/user/session revalidation, 120-second
> expiry, double-tap lock, non-sensitive operation-ID decision journal and
> audit separation of policy changes vs system bookkeeping; the canonical
> `PhantomSU-arm64-v8a-release.apk` build/update contract with digest, package,
> version and signer gates plus opt-in rate-limited launch checks and explicit
> prerelease support; a durable backup recovery journal; template provenance,
> intended-vs-effective comparison and optional validated read-only remote
> refresh with offline cache; module size ordering and measured/unknown totals;
> and distinct KernelSU-Next soft-restart unavailable reasons.
> Host checks for this working tree: host C/integration `make -C srm test-c`
> passed; 302 unit tests in 49 suites passed with 0 failures; lint 0 errors,
> 41 warnings, 8 hints (six more style warnings than pass 8, mostly `UseKtx` in
> new code). A debug-signed optimized release smoke APK
> (`PhantomSU-v0.1(38)-arm64-v8a-release.apk`, 4,204,259 bytes, sha256
> `b691d333511a7903eebbd21757338985e5f0ad78c4902b00bad6d5aba29b1a65`, signer
> `37a33801...`, debug certificate) reached R8 after four narrowly scoped
> `-dontwarn` rules for unused commons-compress zstd/xz classes; its native
> tasks were excluded and it is not production-signed, not distributable and
> not installed on the device. Production signing, clean native NDK/Rust
> rebuild, Manager lock runtime, provider metadata recovery, live update
> handoff, Compose/instrumentation and device retest remain blocked or
> unverified. The historical 03:14:52Z grant remains unattributed and stays an
> open incident separate from the later revocation. Keep this build internal.
> Read [KNOWN_ISSUES.md](KNOWN_ISSUES.md), [RECOVERY.md](RECOVERY.md) and
> [CHANGELOG.md](CHANGELOG.md) first.

The Manager also includes settings backup/restore through Android's document
picker (with preview, differences, selective sections, durable recovery journal
and rollback; routine backups exclude live authorizations and executable
modules), permission-template search, edit summaries, provenance, comparison and
optional read-only refresh, repository offline/sync/update indicators,
connection tests, reordering and configuration import/export, pinned-HTTPS
update checks with canonical asset selection, verified APK download and
explicit installer handoff, audit coverage/truncation labels with date-range
filters and text/JSON export, broader diagnostics redaction and SAF save,
configurable floating or standard navigation, first-run onboarding, lock
`FLAG_SECURE`/prompt cancellation, bounded concurrent shell execution, and a
release-signing guard that prevents silent debug-signed production builds. The
device findings from build 36 and current-build visual/accessibility checks
remain partially unverified on the tenth-pass tree; see the parity matrix and
device checklist.

Historical device-proven behavior on `SM-G986U1`, kernel
`4.19.113-27095354`, build
`PhantomSU-v0.1(36)-arm64-v8a-debug.apk` (commit `4c8d435`):

| Capability | State |
| --- | --- |
| Arm the chain, get uid 0 through the delegated client | Works (`srm su -c 'id -u; id -un'` → `0 root`) |
| Start the root service from the app (also after a real reboot) | Works |
| `Retry` on the down state | Works |
| Superuser: requests, one use / 10 min / always / deny, deny veto, revoke | Works |
| Modules: install from the file picker, enable, disable, remove, list | Works, matches `ksud module list` |
| Boot hook, audit log, session packages | Works (`BOOT_HOOK rc=0`) |
| Jailbreak mode: effective-permissive policy, module overlay | Works (`srm jailbreak activate`; policy marks `shell`, all concrete `untrusted_app` targetSdk domains, `su`, `adbd`, `zygote` and `system_server` permissive; overlay covers app processes forked after the mount) |
| Module ZIP install, `customize.sh`, late-load stages, module ELF helpers | Works (`late-load` and `post-mount` blocking; `service` and `boot-completed` non-blocking; `post-fs-data` is skipped in late-load mode) |
| `su` for Termux | Device-verified on build 37 (sixth pass) with a permanent grant: overlay `app_su=on`, loopback TCP `srmd`, `untrusted_app_27` permissive. Termux `su -c id` returns `uid=0(root) ... context=u:r:su:s0`; `su cat /proc/self/attr/current` prints `u:r:su:s0`, child shells inherit `u:r:su:s0`, and `su whoami`, `su touch` (root-owned file), `su ls /data/adb/modules` and `su cat` of `policy.conf` succeed. App-facing `su` uses the permissive `u:r:su:s0` domain; the setup-only `prepare` stage and admin `srm` shells stay in `u:r:shell:s0`. Other apps still need separate validation. |
| Module `action.sh` and boot-stage script context | Device-verified on build 37 (seventh through ninth passes): an on-demand module action runs `boot_hook.sh action` and `action.sh` in permissive `u:r:su:s0`. Boot-stage module scripts in `late-load`, `metamount`, `post-mount`, `service` and `boot-completed` also use `u:r:su:s0`; a probe module reported `u:r:su:s0` for all four blocking/background script stages, and an isolated probe metamodule verified `metamount` in both zygote mount namespaces (`ok=2 failed=0`). `prepare` and admin `srm` shells stay in `u:r:shell:s0`. Probe files were removed; grants and policy were unchanged. |
| Zygisk | Provider-driven late-load transactions via `srm zygisk start|stop|status`, with a NyaZygisk adapter, supervisor state machine, rollback and per-app `Umount modules` policy. Fresh Zygisk Next stop/start verified on the fourth-pass artifact: Zygote restarted from PID 22466 to 15748 and kept `overlay=on app_su=on`. The supervisor path and module-install `module.prop.orig` backup still need work. Old post-fs-data-only ReZygisk is rejected; there is no built-in kernel injector. |

The exact artifacts, digests, commands and screenshots are in
[BUILD-CHECKPOINT.md](BUILD-CHECKPOINT.md).

## How it works

```
PhantomSU app (uid 101xx)
  └─ Shizuku shell (uid 2000)
       └─ /data/local/tmp/srm/gateway.sh
            └─ srm / ksud  (uid 2000 client)
                 └─ srmd  (uid 2000 daemon, policy, grants, modules, audit)
                      └─ /data/local/tmp/gl/a55_root_client  (uid 0, GhostLock chain)
```

- The app never holds root. It runs the same `srm` and `ksud` client a shell user
  would, through Shizuku.
- `srmd` stays at uid 2000 on purpose. On this firmware DEFEX kills a foreign ELF
  executed as uid 0, so the daemon delegates only the privileged *work* to the
  uid-0 client.
- `srmd` checks the client at startup and refuses to run without a proven uid-0
  client (`--root-exec … did not prove uid 0; refusing to start`). So the order is
  always: arm the chain, then the service.
- After a successful arm the app starts the daemon itself with the cold-start
  line, waits for `srm ping`, and refreshes every page. `Retry` does the same from
  the down state.
- The SRM harness is part of this repository and the APK. `srm/` holds the C
  sources, tools and tests; pinned arm64 binaries live in `srm/prebuilt/android/`.
  Gradle stages them with `gateway.sh`, `boot_hook.sh`, `module_install.sh` and a
  version/hash `manifest.txt` as `assets/srm/`. Before the first gateway call,
  `HarnessDeployer` verifies the manifest hashes, stages `/data/local/tmp/srm.next`,
  preserves `db/` and `pfd/`, swaps the directory with rollback, and stops the old
  `srmd` so the next start runs the new binary.

## Requirements

- A device whose `uname -r` matches a profile in the app. The match is exact; an
  unknown release is refused before anything runs. The proven device is the
  Galaxy S20+ (`SM-G986U1`) on `4.19.113-27095354`.
- Android 12 or later (minSdk 31), arm64-v8a.
- [Shizuku](https://github.com/RikkaApps/Shizuku) running as shell, with the app's
  permission granted. The transport cannot start itself on this firmware.
- The SRM harness is deployed by the manager from the APK to
  `/data/local/tmp/srm`. The GhostLock chain at `/data/local/tmp/gl` still comes
  from the GhostLock exploit staging path.

## Build

You need JDK 21, Android SDK platform `37.2`, build-tools `36.0.0`, NDK
`27.2.12479018`, and a Rust toolchain with the `aarch64-linux-android` target.

```sh
# once per machine; local.properties is gitignored
printf 'sdk.dir=%s\nndk.dir=%s\n' "$ANDROID_HOME" "$ANDROID_HOME/ndk/27.2.12479018" > local.properties

./gradlew :app:assembleDebug :app:testDebugUnitTest
```

- The APK lands in `build/app/outputs/apk/debug/` as
  `PhantomSU-v0.1(<commit count>)-arm64-v8a-debug.apk`. `versionCode` is the git
  commit count, so an uncommitted build keeps the previous code.
- `:verifyS20Payload` runs before the APK is packaged and pins
  `app/src/main/jniLibs/arm64-v8a/libghostlock_s20.so` at sha256
  `7bea6a61fd3bbbd0c75ee994661690952201ab7e89b0b703b115787578061a6e`
  (g49 payload with the R5 AVC-node effective-permissive route).
  The file is committed; a different payload stops the build.
- The g49 chain also needs `liba59_server.so`, `liba55_root_client.so`,
  `libperf_target.so` and `libhybrid_exp32.so` beside the pinned payload. Those
  four helper files are ignored by git and are external prerequisites for a
  clean checkout; APK builds (`assembleDebug`/`assembleRelease`) need them in
  `app/src/main/jniLibs/arm64-v8a/`, while JVM unit tests do not. The g49 runner
  scripts are in `app/src/main/assets/gl/`.
- Both APK variants package `assets/srm/` (the pinned prebuilt binaries, tools
  and generated `manifest.txt`). `:app:prepareSrmHarnessAssets` independently
  verifies each prebuilt binary against the checked-in
  `srm/prebuilt/android/SHA256SUMS` before staging; the generated manifest is
  separate from those committed checksums. An existing installation at
  `/data/local/tmp/srm` is upgraded by `HarnessDeployer` before the first
  gateway call; asset presence alone is not a standalone installation. The app
  still requires a Shizuku shell and the staged GhostLock chain at
  `/data/local/tmp/gl`.
- `:app:testDebugUnitTest` runs JVM/Robolectric tests (including the SRM
  deployer, Zygisk status parser and repository contract tests) and needs no NDK.
- The SRM harness source builds on host with `make -C srm test-c` (C unit and
  daemon integration tests). To rebuild the pinned arm64 artifacts, run
  `srm/tools/update_prebuilt.sh` with `NDK_ROOT` set; then run
  `:app:prepareSrmHarnessAssets` or assemble the APK. `srm/prebuilt/android/SHA256SUMS`
  pins the packaged binaries. The bundled dynamic arm64 BusyBox 1.36.1 is
  rebuilt from the pinned upstream tarball by
  `srm/tools/build_busybox_android.sh`; its exact configuration is in
  `srm/tools/busybox_android.config` and the bionic source fixes are in
  `srm/tools/busybox_android.patch`.
- A release build (`:app:assembleRelease`) is R8-shrunk and drops resources, so it
  is much smaller than a debug build. Production release builds require all four
  signing values (`KEYSTORE_PATH`, `KEYSTORE_PASS`, `KEY_ALIAS`, `KEY_PASSWORD`).
  Without them, release packaging fails unless the non-production test opt-in
  `-PallowDebugSignedRelease=true` is passed. Debug builds always use the debug key.
  Release signing credentials are not present in this checkout, so an independent
  production release cannot be built here.

### Continuous integration

`.github/workflows/build.yml` builds `:app:assembleRelease` on every push to
`main` that touches a non-markdown file, with JDK 21 and ONDK `r30.1`, verifies
the APK with `apksigner`, and records the signer SHA-256 in the run summary.
`.github/workflows/manager-checks.yml` is a non-release workflow for
`Release-Candidate` and PRs to it: it verifies the checked-in SRM checksums, runs
`make -C srm test-c`, `:app:testDebugUnitTest`, `:app:lintDebug` and
`:app:compileReleaseKotlin`, uploads test and lint reports even on failure, and
receives no signing secrets. A second clearly labeled job builds a debug-signed
optimized nonproduction smoke APK with ONDK/Rust and uploads it as
`PhantomSU-nonrelease-smoke-...apk`; it is not distributable and never receives
production signing material. See
[docs/PARITY_MATRIX.md](docs/PARITY_MATRIX.md) for per-feature status and
remaining device checks.
Pull requests and unconfigured pushes produce a temporary
`PhantomSU-test-<run>-<attempt>.apk`. These builds cannot reliably update
one another. Keep the original signing key backed up privately.

For production updates, configure the four Actions secrets `SIGNING_KEY`
(base64 keystore), `KEY_STORE_PASSWORD`, `ALIAS`, and `KEY_PASSWORD`.
Set the Actions variable `RELEASE_CERT_SHA256` to the SHA-256 fingerprint of
the original trusted signing certificate. Both the keystore and the final APK
must match this fingerprint before publication as `PhantomSU-arm64-v8a-release.apk`.
Manual runs require release credentials by default and must use main for
release signing. A new key cannot restore compatibility with an old signer.

## Install and use

```sh
adb install -r -t build/app/outputs/apk/debug/PhantomSU-v0.1\(<commit count>\)-arm64-v8a-debug.apk
```

1. Start Shizuku (for example through its own ADB starter) and grant PhantomSU
   access.
2. Open PhantomSU and check that the kernel is recognised.
3. Tap **Start root session**. The chain runs and prints its log; exit code 0
   means uid 0 was proved.
4. The app starts the root service. The Home card shows `started pid=…` and
   `Root service`; the Superuser page lists grants and waiting requests.
5. Modules → **Open manager session** to list packages, **Install session package
   (.zip)** to install one, and Disable / Enable / Remove on each row.

After a reboot, repeat steps 1 and 3. The service does not survive a reboot,
because the chain does not: `srmd` only runs with a live uid-0 client.

## Known limits

- **Jailbreak mode needs a tap after boot.** `srm jailbreak activate` loads
  the saved effective-permissive policy and mounts the module overlay over
  `/system` in the zygote mount namespaces. It affects apps forked after the
  mount. SELinux stays `Enforcing` (`enforce=1`); permissive is per-domain in the
  loaded policy, never an enforce write.
- **Zygisk is provider-driven late-load only.** `srmd` owns the transaction:
  firmware/kernel check, root session check, provider detection, adapter
  selection, `sepolicy.rule` merge and validation, effective-permissive policy,
  Zygote overlay mount, provider start, bounded status confirmation and
  rollback. `srm zygisk status` is normalized; `srm zygisk umount <pkg> on|off`
  writes the per-app unmount policy. The NyaZygisk adapter is implemented; other
  providers are reported unsupported until their late-load behavior and adapter
  are verified. Old providers with only `post-fs-data.sh` (installed ReZygisk
  v1.0.0) are rejected, as in KernelSU-Next late-load. Real injection, Zygote
  restart reattachment and root-loss behavior require device validation; see
  [docs/zygisk.md](docs/zygisk.md).
- **`post-fs-data` is skipped in late-load mode.** ZIP install runs
  `customize.sh`; `system.prop`, `late-load.sh`/`late-load.d`,
  `post-mount.sh`/`post-mount.d`, `service.sh`/`service.d` and
  `boot-completed.sh`/`boot-completed.d` run at activation.
- **`sepolicy.rule` is merged when valid.** Module `sepolicy.rule` files are
  merged during `srm jailbreak activate` into the effective-permissive policy
  and validated before loading; if merge validation fails, activation falls
  back to the base effective-permissive policy. `disable` only writes the
  `disable` marker and keeps module files and data; `enable` removes the marker.
  `remove`, `remove now` and deferred removal (on next `srmd` start) run
  `uninstall.sh`; `restore` cancels a pending removal. Removing a module does
  not remove data outside its module directory.
- **One user.** Policy and sessions assume user 0; a work profile or a second
  user is not covered.
- **Power menu.** Android userspace reboot is offered only when the platform
  reports support and the privileged `REBOOT` permission is granted; PhantomSU
  is not a system app, so this is unavailable in normal installs. KernelSU-Next
  emulated soft restart is not implemented by this backend. No full reboot is
  substituted.
- **App-facing `su` is not the same as a saved policy rule.** The Superuser screen reports that `/system/bin/su` is not mounted while jailbreak overlay is off; apps that call `su` report that `su` is missing. With overlay on, loopback TCP transport, a permissive app domain and an explicit allow rule, Termux returns a real uid-0 shell on the target build (fifth pass). Without an allow rule the request times out. A saved grant only records policy. Packages sharing an Android UID share provider root checks: the review dialog discloses the whole-UID scope and does not claim package isolation.
- **Shizuku is a hard dependency.** No Shizuku, no transport, no Manager.
- **A thawed chain is powerful.** While it is armed, the uid-0 client can run
  commands as root. Revoke access and close sessions when you are done.

## Troubleshooting

| Symptom | Cause and fix |
| --- | --- |
| "Root service not running" | The daemon is absent. Tap **Retry**; it starts the daemon through the shell. |
| `Start failed: … did not prove uid 0` | The chain is not armed on this boot. Tap **Start root session** first. |
| "Shizuku unavailable" | Shizuku is not running or not installed. Start Shizuku and retry. |
| "Shizuku permission required" | Grant PhantomSU access in Shizuku, then retry. |
| "Direct root gateway unavailable" | The staged GhostLock gateway is missing. Arm the chain and stage `/data/local/tmp/gl`. |
| "Harness verification failed" | Packaged SRM assets failed their manifest or checksum check. Reinstall the Manager. |
| `srm: cannot connect to srmd` | Same as the first row: the daemon is not up. |
| Modules empty, `ksud module list` works | The page needs a session. Tap **Open manager session**. |
| Jailbreak inactive after boot (`overlay=off`, `jailbreak=inactive`) | Tap **Activate jailbreak mode** after **Start root session**. |

## Repository layout

| Path | Contents |
| --- | --- |
| `app/` | Android app: UI, profiles, Shizuku transport, the SRM manager (`com.srm.manager`) |
| `srm/` | SRM harness C sources (`srmd`, `srm`, `ksud`, `su`, `bpf_diag`, helpers), tools, tests and pinned android artifacts |
| `src/core/` | Native exploit runtime (`ghostlock`) |
| `profile-core/` | Kernel profile parsing and export |
| `tools/extract_rs/` | Rust extractor: boot image or OTA → profile |
| `docs/kernel_profiles/` | Profile schema, porting guide, supported devices |
| `docs/development/` | Engineering and documentation rules |
| `.github/workflows/` | CI: release APK build and upload |
| `BUILD-CHECKPOINT.md` | Installed artifacts, digests, measured defects, device proofs |

## Documentation

- [Changelog](CHANGELOG.md), [known issues and release blockers](KNOWN_ISSUES.md)
- [Security policy and model](SECURITY.md), [recovery and removal](RECOVERY.md)
- [Build checkpoint and device proofs](BUILD-CHECKPOINT.md)
- [Manager parity matrix](docs/PARITY_MATRIX.md)
- [Zygisk provider contract and harness deployment](docs/zygisk.md)
- [Kernel profiles and porting](docs/kernel_profiles/README.md),
  [profile schema](docs/kernel_profiles/PROFILE_SCHEMA.md)
- [Supported devices](SUPPORTED_DEVICES.md)
- [Device validation checklist](docs/DEVICE_VALIDATION_CHECKLIST.md)
- [Adding a component](docs/development/adding-a-component.md),
  [engineering standards](docs/development/engineering-standards.md)
- Chinese summary: [README_ZH.md](README_ZH.md)

## Credits and license

Licensed under [Apache License 2.0](LICENSE). PhantomSU builds on:

- [NebuSec/CyberMeowfia](https://github.com/NebuSec/CyberMeowfia)
- [JoinChang/ghostlock-oneplus](https://github.com/JoinChang/ghostlock-oneplus)
- [x-spy/CVE-2026-43499-popsicle](https://github.com/x-spy/CVE-2026-43499-popsicle)
- [KernelSU](https://github.com/tiann/KernelSU) for the manager and `ksud` shape
- [Shizuku](https://github.com/RikkaApps/Shizuku) for the shell transport
