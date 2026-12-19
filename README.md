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

Device-proven on `SM-G986U1`, kernel `4.19.113-27095354`, build
`PhantomSU-v0.1(14)`:

| Capability | State |
| --- | --- |
| Arm the chain, get uid 0 through the delegated client | Works (`srm su -c 'id -u; id -un'` → `0 root`) |
| Start the root service from the app (also after a real reboot) | Works |
| `Retry` on the down state | Works |
| Superuser: requests, one use / 10 min / always / deny, deny veto, revoke | Works |
| Modules: install from the file picker, enable, disable, remove, list | Works, matches `ksud module list` |
| Boot hook, audit log, session packages | Works (`BOOT_HOOK rc=0`) |
| Jailbreak mode: effective-permissive policy, module overlay | Works (`srm jailbreak activate`; overlay covers app processes forked after the mount) |
| Module ZIP install, `customize.sh`, late-load stages, module ELF helpers | Works (`late-load` and `post-mount` blocking; `service` and `boot-completed` non-blocking; `post-fs-data` is skipped in late-load mode) |
| `su` for approved apps | Works (test app with a permanent grant: `su -c id` → uid 0, `su -v` → PhantomSU) |
| Zygisk | Real late-load injection through providers with `late-load.sh` (NyaZygisk v2.7); old post-fs-data-only ReZygisk v1.0.0 is skipped. The manager selects one enabled late-load provider, probes real provider status via `srm su`, and starts `srm jailbreak activate`; there is no built-in kernel injector. |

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

## Requirements

- A device whose `uname -r` matches a profile in the app. The match is exact; an
  unknown release is refused before anything runs. The proven device is the
  Galaxy S20+ (`SM-G986U1`) on `4.19.113-27095354`.
- Android 12 or later (minSdk 31), arm64-v8a.
- [Shizuku](https://github.com/RikkaApps/Shizuku) running as shell, with the app's
  permission granted. The transport cannot start itself on this firmware.
- The device side of the harness at `/data/local/tmp/srm` (`srm`, `srmd`, `ksud`,
  `gateway.sh`) and the chain at `/data/local/tmp/gl`. Those come from the
  GhostLock harness tree, not from this repository.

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
  `libperf_target.so` and `libhybrid_exp32.so` in the same directory. Those
  four helper files are ignored by git and must be present before the build.
  The g49 runner scripts are in `app/src/main/assets/gl/`.
- `:app:testDebugUnitTest` runs 141 JVM/Robolectric tests and needs no NDK.
- A release build (`:app:assembleRelease`) is R8-shrunk and drops resources, so it
  is much smaller than a debug build.

### Continuous integration

`.github/workflows/build.yml` builds `:app:assembleRelease` on every push to
`main` that touches a non-markdown file, with JDK 21 and ONDK `r30.1`, verifies
the APK with `apksigner`, and records the signer SHA-256 in the run summary.
Pull requests and unconfigured pushes produce a temporary
`PhantomSU-test-<run>-<attempt>.apk`. These builds cannot reliably update
one another. Keep the original signing key backed up privately.

For production updates, configure the four Actions secrets `SIGNING_KEY`
(base64 keystore), `KEY_STORE_PASSWORD`, `ALIAS`, and `KEY_PASSWORD`.
Set the Actions variable `RELEASE_CERT_SHA256` to the SHA-256 fingerprint of
the original trusted signing certificate. Both the keystore and the final APK
must match this fingerprint before publication as `PhantomSU-release.apk`.
Manual runs require release credentials by default and must use main for
release signing. A new key cannot restore compatibility with an old signer.

## Install and use

```sh
adb install -r -t build/app/outputs/apk/debug/PhantomSU-v0.1(14)-arm64-v8a-debug.apk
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
- **Zygisk injection via late-load provider.** There is no built-in kernel
  injector; a Zygisk provider that ships `late-load.sh` (such as NyaZygisk
  v2.7) starts during `srm jailbreak activate` under the effective-permissive
  policy and injects zygote. The manager selects one enabled late-load
  provider, runs that activation path, and reports success only after
  `srm su` reads `zygote_64_status=injected` and SELinux effective permission
  is still permissive. Old providers with only `post-fs-data.sh` (installed
  ReZygisk v1.0.0) are skipped, as in KernelSU-Next late-load.
- **`post-fs-data` is skipped in late-load mode.** ZIP install runs
  `customize.sh`; `system.prop`, `late-load.sh`/`late-load.d`,
  `post-mount.sh`/`post-mount.d`, `service.sh`/`service.d` and
  `boot-completed.sh`/`boot-completed.d` run at activation.
- **`sepolicy.rule` is merged when valid.** Module `sepolicy.rule` files are
  merged during `srm jailbreak activate` into the effective-permissive policy
  and validated before loading; if merge validation fails, activation falls
  back to the base effective-permissive policy. `disable`, `remove`, `remove
  now` and deferred removal (on next `srmd` start) run `uninstall.sh`; removing
  a module does not remove data outside its module directory.
- **One user.** Policy and sessions assume user 0; a work profile or a second
  user is not covered.
- **Shizuku is a hard dependency.** No Shizuku, no transport, no Manager.
- **A thawed chain is powerful.** While it is armed, the uid-0 client can run
  commands as root. Revoke access and close sessions when you are done.

## Troubleshooting

| Symptom | Cause and fix |
| --- | --- |
| "Root service not running" | The daemon is absent. Tap **Retry**; it starts the daemon through the shell. |
| `Start failed: … did not prove uid 0` | The chain is not armed on this boot. Tap **Start root session** first. |
| "Direct root gateway unavailable" | Shizuku is not running, or the app has no permission. Start Shizuku, grant access, retry. |
| `srm: cannot connect to srmd` | Same as the first row: the daemon is not up. |
| Modules empty, `ksud module list` works | The page needs a session. Tap **Open manager session**. |
| Jailbreak inactive after boot (`overlay=off`, `jailbreak=inactive`) | Tap **Activate jailbreak mode** after **Start root session**. |

## Repository layout

| Path | Contents |
| --- | --- |
| `app/` | Android app: UI, profiles, Shizuku transport, the SRM manager (`com.srm.manager`) |
| `src/core/` | Native exploit runtime (`ghostlock`) |
| `profile-core/` | Kernel profile parsing and export |
| `tools/extract_rs/` | Rust extractor: boot image or OTA → profile |
| `docs/kernel_profiles/` | Profile schema, porting guide, supported devices |
| `docs/development/` | Engineering and documentation rules |
| `.github/workflows/` | CI: release APK build and upload |
| `BUILD-CHECKPOINT.md` | Installed artifacts, digests, measured defects, device proofs |

## Documentation

- [Build checkpoint and device proofs](BUILD-CHECKPOINT.md)
- [Kernel profiles and porting](docs/kernel_profiles/README.md),
  [profile schema](docs/kernel_profiles/PROFILE_SCHEMA.md)
- [Supported devices](docs/kernel_profiles/SUPPORTED_DEVICES.md)
- [Adding a component](docs/development/adding-a-component.md),
  [engineering standards](docs/development/engineering-standards.md)

`README_ZH.md` still documents the upstream GhostLock tool and is not updated for
PhantomSU.

## Credits and license

Licensed under [Apache License 2.0](LICENSE). PhantomSU builds on:

- [NebuSec/CyberMeowfia](https://github.com/NebuSec/CyberMeowfia)
- [JoinChang/ghostlock-oneplus](https://github.com/JoinChang/ghostlock-oneplus)
- [x-spy/CVE-2026-43499-popsicle](https://github.com/x-spy/CVE-2026-43499-popsicle)
- [KernelSU](https://github.com/tiann/KernelSU) for the manager and `ksud` shape
- [Shizuku](https://github.com/RikkaApps/Shizuku) for the shell transport
