# Known issues and release blockers

This file records limitations of the current `Release-Candidate` working tree.
It is not a release announcement.

## Release blockers

1. **Production signing is not configured in this checkout.** A production release
   requires a release keystore and the four signing values (`KEYSTORE_PATH`,
   `KEYSTORE_PASS`, `KEY_ALIAS`, `KEY_PASSWORD`) plus signing-certificate
   continuity. Without them, `assembleRelease` fails unless the explicit
   non-production opt-in `-PallowDebugSignedRelease=true` is passed. That opt-in
   produces a test APK, not a distributable release.
2. **Current working tree is only partially device-verified.** The eighth-pass
   debug artifact (sha256 `0078f14c...`, 26,397,442 bytes) was installed on the
   SM-G986U1 and verified for module boot-stage context (a probe module through
   production `boot_hook.sh` stages reports `u:r:su:s0` for stage, parent and
   child, exit 0, root marker `0:0`; grants and policy unchanged). The
   seventh-pass result remains: module action `action.sh` runs in `u:r:su:s0`.
   The sixth-pass result remains: app-facing `su` runs in `u:r:su:s0` (real
   Termux `su -c id` and `su cat /proc/self/attr/current` report
   `u:r:su:s0`, child shells inherit it). The fifth-pass results remain:
   effective-permissive policy (all concrete `untrusted_app` targetSdk
   domains), loopback TCP app `su` identity/output and a real Termux root
   shell. The setup-only `prepare` stage and admin `srm` shells stay in
   `u:r:shell:s0`. The ninth pass verified `metamount` with an isolated probe
   metamodule in both zygote mount namespaces (`ctx=u:r:su:s0`, `ok=2
   failed=0`; probe removed, grants and policy unchanged); the artifact is
   unchanged. Earlier passes covered Zygisk
   overlay remount, Superuser policy/access status separation, shared-UID
   review/cancel, large-font picker and the 24-combination navigation/font
   matrix (283 unit tests in 47 suites, lint 35 warnings/0 errors). Most P1/P2
   workflows, authentication and the wider visual/accessibility matrix remain
   unverified; see `FINDINGS-pass8.md`, `FINDINGS-pass7.md`,
   `FINDINGS-pass6.md`, `FINDINGS-pass5.md`, `FINDINGS-pass4.md`,
   `FINDINGS-pass3.md` and `FINDINGS-pass2.md`.
3. **Native prerequisites for an independent clean APK build are incomplete.**
   `liba59_server.so`, `liba55_root_client.so`, `libperf_target.so` and
   `libhybrid_exp32.so` are external ignored files, and the GhostLock chain at
   `/data/local/tmp/gl` is not staged by this repository. The pinned
   `libghostlock_s20.so` checksum still gates APK packaging. Release assembly also
   needs the documented NDK and Rust target.
4. **Manager lock runtime is unverified.** The test device has no secure Android
   screen lock, so biometric/device-credential unlock, immediate/1/5-minute
   relock, background timeout, cancellation, process recreation and Recent Apps
   protection could not be exercised. `FLAG_SECURE` and prompt cancellation are
   source-tested only by compilation/review.
5. **Release-variant R8/resource-shrinking output is not verified on device.**
   Debug unit tests do not prove the shrunk release APK keeps all Manager
   screens, reflection-sensitive paths and WebUI behavior.
6. **Zygisk Next module install backup remains open.** SRM's manual module
   install does not create Zygisk Next's `module.prop.orig` as its `customize.sh`
   does. After `zygisk stop`, the next start failed in pass 4 until the original
   prop was restored from the bundled ZIP and `module.prop.orig` was created
   manually. A backend/installer fix is still needed so fresh stop/start works
   without manual recovery.
7. **The 03:14:52Z grant is still unattributed.** Audit recorded
   `uid=2000 pid=18265 op=grant decision=allow com.termux via=root-delegation`
   with no matching automation tap; it was reverted at 03:20:03Z. The cause,
   actor and confirmation remain unknown and this stays a release blocker
   separate from later reported user-authorized activity.

## Verified limitations of the current tree

- **Manager update download/installer handoff is device-unverified.** The update
  screen can download an arm64-v8a release APK only when the release provides a
  SHA-256 digest, then verifies the digest and signing certificate before an
  explicit confirmation opens the Android package installer. Live GitHub asset
  availability, download progress and installer handoff were not exercised on
  device. Releases without an arm64-v8a APK with a digest open the release page
  only; installation is never silent.
- **Audit clear and native retention are unavailable.** The Manager can filter
  by date range, operation and retention window, paginate, copy, save as text or
  JSON and share the bounded recent audit view. The Manager keeps no local
  history. It cannot clear device `audit.log` records or configure native log
  rotation, and says so in the UI.
- **Permission templates are local only.** Create/edit/duplicate/delete/import/
  export/preview works in the template screen, but templates are not applied to
  app grants or synchronized automatically.
- **Last-access filtering is inventory-limited.** Application details show the
  last access from the loaded audit view only; there is no complete historical
  per-app access database.
- **Per-module size is not reported by the current backend.** The Manager parses
  an optional `size` field and shows storage size/total when present. The
  current `srmd` `module-info` reply has no size field, so module cards show an
  explicit unavailable state. User-created shortcuts to Manager screens are not
  implemented.
- **Localization is partial.** English strings are still hardcoded in many
  Manager screens. Existing Chinese translation is incomplete, and dates now
  use the device locale in the audit log and sync/update labels.
- **Large-font navigation is matrix-verified; other accessibility checks remain partial.** Floating and Standard navigation were checked in portrait and landscape at font scales 1.0/1.15/1.3/1.5/1.75/2.0 (24 combinations, labels present); representative screenshots were visually checked and the picker was checked at 2.0 with the keyboard open. TalkBack, dynamic colors, reduced motion, translated layouts and touch-target measurements were not run.
- **Superuser status, consent and shared-UID scope are implemented and tested; provider-failure states are unit-tested only.** Saved rules show `Allowed by policy` separately from `Access unverified` (or `Denied for that recorded request` when a matching denial follows the latest decision). Shared-UID review/card text states that provider root checks affect the whole UID and does not claim package isolation. The app-facing `su` warning comes from existing jailbreak status.    Picker review/Cancel/close on the final artifact left policy unchanged; a stale confirmation is rejected on identity/scope changes in tests. Real provider-failure/refresh on device remains open.
- **Update check reaches the service, but no release exists to download.** The
  live check returns `No published release was found for this project.`;
  download progress, cancellation and installer handoff remain untested on
  device.
- **Users and work profiles.** Only Android user 0 is supported. Other users and
  work profiles are reported unsupported; backend enforcement is not added.
- **Power menu.** Android userspace reboot is accurately reported unavailable
  on a normal install because `REBOOT` is not granted. KernelSU-Next emulated
  soft restart is not implemented and no full reboot is substituted.
- **Zygisk fresh start is device-verified; supervisor and module-install
  backup remain open.** On the fourth-pass artifact, stop then fresh start of
  Zygisk Next made Zygote restart from PID 22466 to 15748 and kept
  `overlay=on app_su=on`; real Termux ran `su -v`. The supervisor path (Zygote
  PID change without `zygisk start`) is host-tested only. SRM's manual module
  install did not copy `module.prop` to `module.prop.orig` as Zygisk Next's
  `customize.sh` does; `zygisk stop` followed by `zygisk start` failed until
  the original prop was restored from the bundled ZIP and `module.prop.orig`
  was recreated. A backend/installer fix is still needed.
- **No automated Compose screenshot/diff tests.** Device screenshots are manual
  adb captures; before/after baseline images for confirmed visual defects are
  limited to the pass captures.
- **Repository ZIP install compatibility** is not verified for the S20+.
  Downloads are HTTPS-pinned and validated, but end-to-end install/update on a
  live device is not part of this change.
- **Settings restore is transactional per preference file but not a single
  cross-file database transaction.** It captures current values and rolls back
  already-applied sections if a later section fails. A process kill during the
  restore itself can leave a partial restore; re-import the backup to recover.

## Device prerequisites not available in this validation environment

- Secure screen lock for Manager authentication tests.
- Controlled, inert fixtures for privileged grant, module, ZIP and Zygisk tests.
- Release signing credentials and an independently verified release artifact.
- A clean checkout with the ignored native helper libraries.
