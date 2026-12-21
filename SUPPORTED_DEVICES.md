# Supported devices

## Verified for PhantomSU Manager work

| Device | SoC / ABI | Android | Kernel | Bootloader | Current status |
| --- | --- | --- | --- | --- | --- |
| Samsung Galaxy S20+ `SM-G986U1` | Snapdragon 865 / arm64-v8a | 13 (API 33) | Stock `4.19.113-27095354` | Locked | Manager device evidence recorded at commit `4c8d435` (build 36). The current uncommitted working tree still needs device retest. |

No other Samsung device is advertised as supported. A matching kernel profile
does not prove that every Manager feature, module, Zygisk provider or privilege
operation works on that device.

Manager work in the current uncommitted working tree (navigation style, verified
update download/installer handoff, audit date-range and JSON export, repository
config import/export, template search) is source- and unit-test-verified only.
Use [docs/DEVICE_VALIDATION_CHECKLIST.md](docs/DEVICE_VALIDATION_CHECKLIST.md)
for the required device checks before any support claim.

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
