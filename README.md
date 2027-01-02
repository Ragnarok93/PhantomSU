English · [简体中文](README_ZH.md)

# PhantomSU

PhantomSU is an Android manager for temporary root sessions. You can review which apps
have access, inspect installed modules, and check the audit log. The interface is
available in English and Simplified Chinese.

> [!WARNING]
> **Internal testing only.** PhantomSU uses a kernel exploit that can weaken device
> protections, crash the phone, or cause data loss. No device has passed public
> release acceptance. Keep it off your daily phone. Read the [known issues](KNOWN_ISSUES.md)
> and [recovery guide](RECOVERY.md) before testing.
>
> The final defensive validation pass on 2027-01-01 fixed Manager false-success
> and settings-restore validation defects. The final acceptance follow-up adds
> Manager-side B4 replacement safeguards, durable recovery diagnostics, and
> isolated onboarding tests; it does not change the privileged runtime. Production
> recovery (B4), production signing (B1), production upgrade (B2) and the
> remaining device checks (B7) remain open. Closed alpha is still not approved.

## Find your way around

| Tab | What you can check |
| --- | --- |
| **Home** | Check the current session and service status alongside counts of active grants and installed modules. |
| **Superuser** | Review pending requests, active and expired grants, and the package name and Android UID behind each entry. |
| **Modules** | Search the inventory, filter by state, sort by storage use, and review the source and version of an update. |
| **Settings** | Change appearance and language, manage the app lock, back up preferences, or open diagnostics. |

Under **Settings → Navigation**, **Floating** keeps the translucent pill above the
gesture bar. **Standard** uses a full-width bottom bar. Appearance options include
wallpaper colors and a black background in dark mode. Changing the language
inside the app requires Android 13 or later.

If a feature is missing, open **Settings → Diagnostics and audit log** and check
**Feature availability**. A saved access rule can remain visible after the session
ends. **Reload module services** affects modules only. Android keeps running.

## Compatibility and limits

The Manager targets Android 12 or later on ARM64. Physical testing has focused on
the Samsung Galaxy S20+ **SM-G986U1** with Android 13 and stock kernel
`4.19.113-27095354`. A matching profile alone cannot establish support for a
different device or firmware. See [device coverage](SUPPORTED_DEVICES.md).

- **Account scope.** Only Android user 0 is covered. Secondary users and work
  profiles are unsupported. Apps that share a UID share the same access decision.
- **Sessions.** Root access ends on reboot. The Manager depends on Shizuku for
  service communication. App profiles apply in userspace. Kernel-wide profile
  enforcement is unavailable.
- **Modules.** Compatibility varies by module and provider. Package checks have
  limited coverage and cannot guarantee safety. The Manager can show final scan
  results, but live warning countdowns are unavailable.

## Protect your data

- **Manager lock** uses your Android screen lock. If the credential becomes
  unavailable, the Manager locks on return, even within the grace period.
  Restoring a screen lock still requires a fresh unlock.
- **If the Manager cannot save a decision**, the review stays open and the
  action is blocked. Preserve the app data when reporting the problem.
- **Before an update**, use **Settings → Backup and restore** to save your
  preferences, repository sources, and local permission templates. Review the
  changes before restoring. Backups exclude grants, credentials, sessions, and
  installed modules.
- **If an update fails**, keep the existing app and its data intact. Uninstalling
  deletes local settings and can leave service data and modules behind. Follow
  [recovery and removal](RECOVERY.md).
- **Before sharing diagnostics**, check the preview for personal information.
  Recent audit entries are excluded by default. You can include up to 50 for one
  preview. Report sensitive issues privately using the [security policy](SECURITY.md).

## Release status

**Closed alpha is blocked.** An interrupted module replacement can lose data
or report recovery incorrectly. Production signing, fresh installation, an
upgrade that preserves data, [physical device tests](docs/DEVICE_VALIDATION_CHECKLIST.md)
and verification of the final build are still open. The 2027-01-01 pass observed
installed debug build 81 of the production package (`com.phantomsu.app`), tested
isolated acceptance build 82 (`com.phantomsu.acceptance`, removed after checks),
and did not have historical build 74 on the device; none is a production-signed
release. Because initial build 82 captures pre-dated the lint edits, build 82 was
rebuilt from the final post-lint source (SHA-256 `78f1deb0…20e4`) and the
affected checks were repeated: instrumentation 13/13, onboarding, unavailable-
service profile presentation, template validation, interactive SAF export/import
with EN/ZH plural differences at 2.0 font, restore and corrupt-journal notice
passed. Real credential, biometric, timed relock, live TalkBack, live profile/
service handoff and pending-request dialog checks remain blocked. The
[release checklist](docs/development/pass39-release-acceptance.md) records
the accepted limits on scan feedback, storage evidence and audit attribution.

For a visual review, run the [Manager preview workflow](.github/workflows/manager-release-previews.yml)
manually in GitHub Actions. It uses Compose Desktop to render sample screens
offscreen in English and Simplified Chinese, including large-text layouts.
The workflow produces previews only and builds no APK.

[Feature comparison](docs/PARITY_MATRIX.md) · [Changelog](CHANGELOG.md) ·
[Build history](BUILD-CHECKPOINT.md) · [Engineering standards](docs/development/engineering-standards.md)

## Credits and license

PhantomSU is licensed under [Apache 2.0](LICENSE). The Manager draws on
[KernelSU](https://github.com/tiann/KernelSU) and KernelSU-Next and uses
[Shizuku](https://github.com/RikkaApps/Shizuku). The project also builds on
the work of NebuSec/CyberMeowfia, JoinChang/ghostlock-oneplus, and
x-spy/CVE-2026-43499-popsicle.
