# Supported devices

## Physical evidence and support boundary

PhantomSU is an internal research build. No device has completed public-release acceptance.

| Device | SoC / ABI | Android | Kernel | Bootloader | Last recorded installed Manager |
| --- | --- | --- | --- | --- | --- |
| Samsung Galaxy S20+ `SM-G986U1` | Snapdragon 865 / arm64-v8a | 13 (API 33) | Stock `4.19.113-27095354` | Locked | Build 74 (internal) |

[Pass 49](docs/DEVICE_VALIDATION_CHECKLIST.md) used a separate test app, version 76,
for 13 physical checks. [Pass 51](docs/PARITY_MATRIX.md) covered focused Manager
tests on the host and isolated device checks outside the UI. Neither replaced
the installed Manager. The interface at `35fc661` was reviewed offscreen.

### Earlier device records

- [Pass 14](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass14.md) recorded an inventory of six modules, measured storage and a WebUI reopening on build 45 (SHA-256 `889dc2b6…2477`). This is evidence for specific operations on one installation.
- [Pass 25](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass25.md) exercised a separate shortcut fixture with an in-memory publisher. The installed Manager remained unchanged.
- [Pass 27](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass27.md) confirmed matching certificates but an incompatible host version, debug flag and test activity. The full Manager instrumentation methods did not run.
- [Pass 32](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass32.md) separates host verification from the [remaining physical checks](docs/DEVICE_VALIDATION_CHECKLIST.md). Matching a bundled profile does not establish support for other devices or software versions.

**User 0 and isolation scope.** Only Android user 0 is supported; work profiles
and other users are reported unsupported. Packages sharing an Android UID share
provider root checks, so a grant to one package is a whole-UID grant. The
Manager discloses that scope and does not guarantee per-package isolation.

**Optional third-party support vs built-in behavior.** Shizuku, Zygisk Next
and the external GhostLock chain are optional providers with their own
prerequisites; KernelSU-Next-style Manager screens and SRM grants are built-in
to PhantomSU. An unavailable provider is shown as unavailable, not as a working
upstream feature. Kernel installation, permanent root and early-boot-only
features are out of scope.

## Kernel profile reference

The table in
[docs/kernel_profiles/SUPPORTED_DEVICES.md](docs/kernel_profiles/SUPPORTED_DEVICES.md)
lists kernels with bundled profiles. It is a profile-matching reference, not a
support claim for PhantomSU.

## Prerequisites

- Android 12 or later (minSdk 31), arm64-v8a.
- Exact kernel release match for a bundled profile before a root session starts.
- Shizuku installed, running as shell, and authorized for PhantomSU.
- Required external native prerequisites present for a clean APK build; see
  [README.md](README.md) and [KNOWN_ISSUES.md](KNOWN_ISSUES.md).
- Secure Android screen lock to use and validate the optional Manager lock.
