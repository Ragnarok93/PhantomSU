# PhantomSU

[![Build PhantomSU APK](https://github.com/Ragnarok93/PhantomSU/actions/workflows/build.yml/badge.svg)](https://github.com/Ragnarok93/PhantomSU/actions/workflows/build.yml)

A root manager in the shape of KernelSU-Next, for Samsung devices whose stock
kernel matches a GhostLock profile: a Superuser page with per-app grants, a
module page that installs Magisk-format zips, `ksud`-compatible module listing, a
boot hook and an audit log. Earlier builds were tested on one Galaxy S20+
(`SM-G986U1`, kernel `4.19.113-27095354`); the repository also ships profiles for
5.10 and 5.15 kernels.

Root itself comes from the GhostLock exploit chain (CVE-2026-43499), not from a
kernel patch. This repository is the app: it arms the chain, then starts and
drives the root service.

> **Warning.** This is research software for one owned test device. It weakens
> the security of the phone while a chain is armed, it can lose data, and it is
> not ready for daily use. Read [Known limits](#known-limits) before you install.

## Status

**Internal test builds only.** The S20+ (SM-G986U1, Android 13, user 0) runs build 74 (`com.phantomsu.app`, versionCode 74, last update 2026-12-23 21:41:36). Local debug builds use a different key and cannot update it in place. The current tree adds the module install risk gate, KernelSU-Next module parity features, Manager refinements and Pass 51 `su`/root-profile parity. Host tests and isolated device checks pass; no new APK was installed and the rebuilt harness was not deployed to the production tree. A debug-signed R8 test APK from Pass 36 was built on the host (`build/app/outputs/apk/release/PhantomSU-v0.1(74)-arm64-v8a-release.apk`, 4,484,140 bytes, SHA-256 `d463e0e5…e5ea557`).

| Area | What the evidence supports |
| --- | --- |
| Manager | [Pass 31](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass31.md) recorded 403 passing tests. [Pass 32](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass32.md) recorded 408 passing tests including five diagnostics privacy cases. Real biometric authentication, TalkBack, Recent Apps privacy and physical process loss are still open. |
| Modules | [Build 45](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass14.md) displayed six installed modules, measured all six and reopened a WebUI. This does not establish compatibility with arbitrary modules or recovery after a provider update. |
| Device testing | [Pass 25](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass25.md) used a separate test app. [Pass 27](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass27.md) identified the older installed host and missing debug activity. Full Manager acceptance is pending. |
| Distribution | Production signing and a data-preserving upgrade remain unverified. A successful GitHub build alone does not establish either. |

**Diagnostics privacy.** Recent audit entries are excluded by default. You can include up to 50 entries in one preview. Review the actual text before saving or sharing. The preview can still contain device details, error messages and personal information.

See [known issues](KNOWN_ISSUES.md), [supported devices](SUPPORTED_DEVICES.md), [recovery](RECOVERY.md) and the [parity matrix](docs/PARITY_MATRIX.md). Older measurements are archived in [pass 10](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass10.md) and [pass 11](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass11.md).

**Manager features.** Settings backups support preview, selective restore and recovery after a failed write. Backups exclude authorizations and module inventory. The Manager also includes permission templates, repository search and offline cache indicators, update review, audit filters, navigation choices and Chinese localization. For what has been exercised on a phone, see the [device checklist](docs/DEVICE_VALIDATION_CHECKLIST.md).

**Module install risk gate (pass 36).** `srmd` scans ZIP installs from the Manager and `ksud module install` with the bundled KernelSU-Next risk catalog (6 rules, 11 patterns): High/Extreme installs are blocked; Low/Medium installs pause for the Volume Down key within 5 seconds, otherwise they stop. `ksud module risk enable|disable|status` (compiled binary and `/data/adb/ksud` wrapper) controls the setting, which defaults to enabled. Limits: ASCII-only matching (no Unicode NFKC), bundled catalog only (no remote `risk.json` refresh), ZIP64/encrypted/unsupported compression/too many entries/oversize scans fail closed, directory installs are not scanned, and output is not streamed so the pause prompt appears only after the install call returns. Host tests pass; the path was not tried on the device. Userspace screen shortcuts and `su` root profiles (Pass 51) cover the userspace-closable gaps; kernel-enforced `ksud profile`, live `ksud sepolicy`, `ksud feature` and Android users 1+ still need kernel or multi-user backend support. See [PARITY_MATRIX.md](docs/PARITY_MATRIX.md).

**Jailbreak Mode module parity.** The current tree adds KernelSU-Next module behavior: `actionIcon` and `webuiIcon` are resolved inside the module directory for module cards, shortcut pinning and WebUI `moduleInfo()`; `updateJson` checks advertise newer releases, show release notes and install only after the shared package review; one metamodule may be installed at a time, the active metamodule's `metauninstall.sh` runs before a regular module is removed, and Zygisk installs keep `module.prop.orig`; `ksud module config` supports persistent/temporary values, `--stdin` and `--internal` with size and entry limits; 32-bit Zygisk preload uses the armv7 `libexecshim32.so`. Module WebUI JavaScript also gains `createShortcut()` and `fileOutputStream()`. Host checks pass; the new Manager UI was not installed or clicked on the device.

**Jailbreak Mode `su` parity (Pass 51).** The app-facing `su` now supports KernelSU-Next options: target user, `-g`/`--group`, `-G`/`--supp-group`, `-Z`/`--context`, `-M`/`-mm`/`--mount-master`, `-l`/`--login`/`-`, `-p`/`--preserve-environment`, `-s`/`--shell`, `-W`/`--no-wrapper`, long option names and `--ksu-no-new-privs`. A root shell keeps the caller mount namespace by default, so the module overlay is visible; `-M` and `-mm` select the global namespace. The root helper imports the caller environment, updates `HOME`/`USER`/`LOGNAME`/`SHELL` from the target account unless `-p` is used, appends `/data/adb/ksu/bin` to `PATH`, uses umask 022 and sets `ENV` only when `/data/adb/ksu/.ksurc` exists. Default and per-app root profiles are stored in `<db>/profiles.conf` (mode 0600) and set UID, GID, supplementary groups, capabilities, SELinux context, mount namespace mode and no-new-privs. The Manager adds default and per-app profile editors; Diagnostics lists userspace root profiles as supported and keeps kernel profiles unsupported. Pass 51 passed host C tests (`test_srm`: 247 checks), focused JVM tests and an isolated device check with rebuilt `su`, `srmd`, `libjailbreak.so` and `libexecshim*.so`; the prebuilt binaries and `SHA256SUMS` are refreshed. Limits: kernel-enforced profiles stay unsupported; a profile with too few capabilities (for example `caps=ff`, without `CAP_SYS_ADMIN`) can start a shell but is killed when it runs a foreign ELF because the DEFEX shim needs a bind mount, while full-capability profiles work. The Manager profile editors were not installed or clicked on a device. See [PARITY_MATRIX.md](docs/PARITY_MATRIX.md).

### Historical device results

The table below records earlier work on the SM-G986U1. Entries refer to build 36 at `4c8d435` unless a later build or pass is named. Its observations belong to those builds. For the latest evidence by revision see the [build checkpoint](BUILD-CHECKPOINT.md).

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
| Zygisk | Provider-driven late-load transactions via `srm zygisk start|stop|status`, with a NyaZygisk adapter, supervisor state machine, rollback and per-app `Umount modules` policy. Fresh Zygisk Next stop/start verified on the fourth-pass artifact: Zygote restarted from PID 22466 to 15748 and kept `overlay=on app_su=on`. The provider recovery path still needs separate validation. Old post-fs-data-only ReZygisk is rejected; there is no built-in kernel injector. |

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
- **Root profiles are userspace `su` profiles.** Default and per-app profiles
  apply to `su` sessions; kernel-enforced `ksud profile` hooks stay unsupported.
  Profiles with too few capabilities (for example `caps=ff`) can fail to run a
  foreign ELF through the DEFEX shim because it uses a bind mount; full-capability
  profiles work.
- **Power menu.** Android userspace reboot is offered only when the platform
  reports support and the privileged `REBOOT` permission is granted; PhantomSU
  is not a system app, so this is unavailable in normal installs. KernelSU-Next
  emulated soft restart is scoped to PhantomSU: Manager → Diagnostics offers it
  with confirmation and status, and `srm soft-reboot [status|dry-run]` plus
  `ksud soft-reboot [--dry-run|--status]` expose the same job. Cleanup hooks run
  with guard stubs; only tracked cgroup processes are stopped, pending removals
  are applied, and module stages reload without restarting Android, zygote,
  `system_server` or the root session. Verified by host tests and an isolated
  probe tree; real modules were not restarted. No full reboot is substituted.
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
