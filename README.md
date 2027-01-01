# PhantomSU

[![Build PhantomSU APK](https://github.com/Ragnarok93/PhantomSU/actions/workflows/build.yml/badge.svg)](https://github.com/Ragnarok93/PhantomSU/actions/workflows/build.yml)

A root manager in the shape of KernelSU-Next for Samsung devices whose stock
kernel matches a GhostLock profile. It has a Superuser page, Magisk-format module
installs, `ksud`-compatible module listing, a boot hook and an audit log.

Root comes from the GhostLock exploit chain (CVE-2026-43499), not a kernel patch.
This repository is the app: it arms the chain, then starts and drives the root
service.

> **Warning.** Research software for one owned test device. It weakens phone
> security while a chain is armed, can lose data, and is not ready for daily
> use. Read [Known limits](#known-limits) before you install.

## Status

**Internal test builds only.** Tested on one Galaxy S20+ (`SM-G986U1`, Android
13, user 0, kernel `4.19.113-27095354`); profiles for 5.10 and 5.15 kernels are
also included. Host tests pass, but production signing and data-preserving
upgrade are unverified. Local debug builds use a different key and cannot update
the installed test build in place.

The current tree adds KernelSU-Next module parity, `su` root profiles, the module
install risk gate and Manager refinements. Device acceptance is still pending.
For details and open gaps, see [known issues](KNOWN_ISSUES.md),
[build checkpoint](BUILD-CHECKPOINT.md), [parity matrix](docs/PARITY_MATRIX.md),
[supported devices](SUPPORTED_DEVICES.md) and [recovery](RECOVERY.md).

## How it works

```
PhantomSU app (uid 101xx)
  └─ Shizuku shell (uid 2000)
       └─ /data/local/tmp/srm/gateway.sh
            └─ srm / ksud  (uid 2000 client)
                 └─ srmd  (uid 2000 daemon, policy, grants, modules, audit)
                      └─ /data/local/tmp/gl/a55_root_client  (uid 0, GhostLock chain)
```

- The app never holds root. It runs `srm` and `ksud` through Shizuku.
- `srmd` stays at uid 2000. On this firmware DEFEX kills a foreign ELF run as
  uid 0, so the daemon delegates privileged work to the uid-0 client.
- `srmd` refuses to run without a proven uid-0 client. Arm the chain first, then
  start the service. After a reboot, repeat both steps.
- `srm/` holds the C sources, tools and tests; verified arm64 binaries live in
  `srm/prebuilt/android/`. The app stages them to `/data/local/tmp/srm` and
  verifies the manifest hashes before the first gateway call.

## Requirements

- A device whose `uname -r` matches a profile in the app. The match is exact; an
  unknown release is refused. The proven device is the Galaxy S20+ (`SM-G986U1`)
  on `4.19.113-27095354`.
- Android 12 or later (minSdk 31), arm64-v8a.
- [Shizuku](https://github.com/RikkaApps/Shizuku) running as shell, with the
  app's permission granted. The app cannot start Shizuku on this firmware.
- The GhostLock chain staged at `/data/local/tmp/gl`.

## Build

You need JDK 21, Android SDK platform `37.2`, build-tools `36.0.0`, NDK
`27.2.12479018`, and a Rust toolchain with the `aarch64-linux-android` target.

```sh
# once per machine; local.properties is gitignored
printf 'sdk.dir=%s\nndk.dir=%s\n' "$ANDROID_HOME" "$ANDROID_HOME/ndk/27.2.12479018" > local.properties

./gradlew :app:assembleDebug :app:testDebugUnitTest
```

- The APK lands in `build/app/outputs/apk/debug/`. `versionCode` is the git
  commit count, so an uncommitted build keeps the previous code.
- `:verifyS20Payload` pins the committed `libghostlock_s20.so` (g49 payload with
  the R5 AVC-node effective-permissive route). A different payload stops the
  build.
- The g49 chain also needs `liba59_server.so`, `liba55_root_client.so`,
  `libperf_target.so` and `libhybrid_exp32.so` in
  `app/src/main/jniLibs/arm64-v8a/`. These four files are not in git. JVM unit
  tests do not need them.
- `:app:testDebugUnitTest` runs JVM/Robolectric tests and needs no NDK.
- `make -C srm test-c` builds and runs the SRM host C tests. Run
  `srm/tools/update_prebuilt.sh` with `NDK_ROOT` set to rebuild the pinned arm64
  binaries, then refresh `srm/prebuilt/android/SHA256SUMS`.
- `:app:assembleRelease` is R8-shrunk. Production release builds need
  `KEYSTORE_PATH`, `KEYSTORE_PASS`, `KEY_ALIAS` and `KEY_PASSWORD`; otherwise use
  `-PallowDebugSignedRelease=true` for a non-production test APK.

### Continuous integration

- `.github/workflows/build.yml` runs on `main` and `Release-Candidate` pushes:
  unit tests, lint and `:app:assembleRelease` (JDK 21, ONDK `r30.1`), then verifies
  the APK with `apksigner`.
- `.github/workflows/manager-checks.yml` runs on `Release-Candidate` and its PRs:
  checks SRM checksums, runs C tests, JVM tests and lint, and builds a debug-signed
  non-production smoke APK. It receives no signing secrets.
- For production updates, set Actions secrets `SIGNING_KEY` (base64 keystore),
  `KEY_STORE_PASSWORD`, `ALIAS` and `KEY_PASSWORD`, and variable
  `RELEASE_CERT_SHA256` (fingerprint of the trusted certificate). The release
  file is published only if keystore and APK match that fingerprint.

## Install and use

```sh
adb install -r -t build/app/outputs/apk/debug/PhantomSU-v0.1\(<commit count>\)-arm64-v8a-debug.apk
```

1. Start Shizuku and grant PhantomSU access.
2. Open PhantomSU and check that the kernel is recognised.
3. Tap **Start root session**. Exit code 0 means uid 0 was proved.
4. The app starts the root service. The Home card shows the service state; the
   Superuser page lists grants and waiting requests.
5. Use Modules to list, install (`.zip`), disable, enable or remove modules.

After a reboot, repeat steps 1 and 3. The service does not survive a reboot.

## Known limits

- **Jailbreak mode needs a tap after boot.** `srm jailbreak activate` loads the
  saved effective-permissive policy and mounts the module overlay over `/system`
  for newly forked apps. SELinux stays `Enforcing`; permissive is per-domain.
- **Zygisk is provider-driven late-load only.** `srmd` owns the transaction:
  checks, policy merge, overlay mount, provider start and rollback. Old
  post-fs-data-only providers are rejected. See [docs/zygisk.md](docs/zygisk.md).
- **`post-fs-data` is skipped in late-load mode.** ZIP install runs
  `customize.sh`; other module stages run at activation.
- **`sepolicy.rule` is merged when valid.** Invalid merges fall back to the base
  policy. `disable` keeps module files; `remove` runs `uninstall.sh`.
- **One user.** Policy and sessions assume user 0.
- **Sessions have no inactivity expiry by default.** A session ends at reboot,
  explicit close or revocation, or an explicit finite consent deadline or timed
  grant cap. `srmd --ttl SEC` can enable an inactivity limit; `0` (the default)
  disables it.
- **Root profiles are userspace `su` profiles.** Kernel-enforced `ksud profile`
  hooks stay unsupported.
- **Power menu is unavailable in normal installs.** It needs a privileged
  permission that the app does not have. The emulated soft restart is scoped to
  PhantomSU modules and does not restart Android or the root session.
- **App-facing `su` needs overlay, a permissive app domain and an allow rule.**
  Without the overlay, the Superuser screen reports that `su` is missing. A saved
  grant only records policy. Apps sharing an Android UID share root checks.
- **Shizuku is a hard dependency.** No Shizuku, no transport, no Manager.
- **A thawed chain is powerful.** The uid-0 client can run commands as root while
  the chain is armed. Revoke access and close sessions when done.
- **Modules, root profiles and jailbreak policy are tested on the host or in
  isolation in several places.** Device validation is incomplete; see the
  [device checklist](docs/DEVICE_VALIDATION_CHECKLIST.md).

## Troubleshooting

| Symptom | Cause and fix |
| --- | --- |
| "Root service not running" | The daemon is absent. Tap **Retry**, or start it through Shizuku. |
| `Start failed: … did not prove uid 0` | The chain is not armed on this boot. Tap **Start root session** first. |
| "Shizuku unavailable" / "Shizuku permission required" | Start Shizuku and grant PhantomSU access. |
| "Direct root gateway unavailable" | Stage `/data/local/tmp/gl` from the GhostLock path. |
| "Harness verification failed" | Packaged SRM assets failed their checksum check. Reinstall the Manager. |
| Modules empty, `ksud module list` works | Tap **Open manager session**. |
| Jailbreak inactive after boot | Tap **Activate jailbreak mode** after **Start root session**. |

## Repository layout

| Path | Contents |
| --- | --- |
| `app/` | Android app: UI, profiles, Shizuku transport, SRM manager |
| `srm/` | SRM harness C sources (`srmd`, `srm`, `ksud`, `su`, helpers), tools, tests and prebuilt arm64 artifacts |
| `src/core/` | Native exploit runtime (`ghostlock`) |
| `profile-core/` | Kernel profile parsing and export |
| `tools/extract_rs/` | Rust extractor: boot image or OTA to profile |
| `docs/` | Kernel profiles, parity matrix, Zygisk contract, development rules |
| `.github/workflows/` | CI builds and checks |
| `BUILD-CHECKPOINT.md` | Installed artifacts, digests, measured defects, device proofs |

## Documentation

- [Changelog](CHANGELOG.md), [known issues](KNOWN_ISSUES.md)
- [Security policy](SECURITY.md), [recovery and removal](RECOVERY.md)
- [Build checkpoint](BUILD-CHECKPOINT.md), [parity matrix](docs/PARITY_MATRIX.md)
- [Zygisk provider contract](docs/zygisk.md)
- [Kernel profiles and porting](docs/kernel_profiles/README.md)
- [Device validation checklist](docs/DEVICE_VALIDATION_CHECKLIST.md)
- Chinese summary: [README_ZH.md](README_ZH.md)

## Credits and license

Licensed under [Apache License 2.0](LICENSE). PhantomSU builds on:

- [NebuSec/CyberMeowfia](https://github.com/NebuSec/CyberMeowfia)
- [JoinChang/ghostlock-oneplus](https://github.com/JoinChang/ghostlock-oneplus)
- [x-spy/CVE-2026-43499-popsicle](https://github.com/x-spy/CVE-2026-43499-popsicle)
- [KernelSU](https://github.com/tiann/KernelSU) for the manager and `ksud` shape
- [Shizuku](https://github.com/RikkaApps/Shizuku) for the shell transport
