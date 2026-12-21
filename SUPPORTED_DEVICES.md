# Supported devices

## Verified for PhantomSU Manager work

| Device | SoC / ABI | Android | Kernel | Bootloader | Current status |
| --- | --- | --- | --- | --- | --- |
| Samsung Galaxy S20+ `SM-G986U1` | Snapdragon 865 / arm64-v8a | 13 (API 33) | Stock `4.19.113-27095354` | Locked | Manager and SRM device evidence recorded through the pass-8/9 build 37 debug artifact (`0078f14c...`, 26,397,442 bytes). The current eleventh-pass working tree has host checks and a clean debug-signed candidate (`394d4938...`) only; it still needs device retest and was not installed. |

No other Samsung device is advertised as supported. A matching kernel profile
does not prove that every Manager feature, module, Zygisk provider or privilege
operation works on that device.

Manager work in the current eleventh-pass working tree (launcher shortcuts,
shared local/catalog package review, synchronous consent journal blocking,
consent recovery/audit tests, plus the tenth-pass consent review, update
contract, backup recovery journal, template provenance/refresh and soft-restart
unavailable state) is source-, unit- and host-test-verified only unless an older
artifact evidence entry says otherwise. A successful compile or debug-signed
release smoke build is not a device install or upgrade test. Use
[docs/DEVICE_VALIDATION_CHECKLIST.md](docs/DEVICE_VALIDATION_CHECKLIST.md) for
the required device checks before any support claim.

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
