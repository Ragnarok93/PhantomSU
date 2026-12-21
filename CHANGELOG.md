# Changelog

## Unreleased (Release-Candidate working tree, based on `4c8d435`)

### P0 — Metamount stage verified in `u:r:su:s0` (ninth pass, 2026-12-21)

- No code or artifact change. Tested the production `boot_hook.sh metamount`
  stage with an isolated probe metamodule in a fake ADB tree. The stage, the
  probe script and its child all reported `uid=0 ctx=u:r:su:s0` in both zygote
  mount namespaces (`pid=15748` and `pid=15749`), `ok=2 failed=0`, root marker
  `0:0`. `srmd` remains pass-8 artifact `0078f14c...`.
- Grants and policy unchanged (`policy.conf` `56dfe6a8...`, three rules;
  loaded/saved policy `adc10cc7...`); no reboot. Probe tree, marker and helper
  command files were removed; six original modules remain. Evidence
  `FINDINGS-pass9.md`, transcript `98`.

### P0 — Boot-stage module scripts enter permissive `u:r:su:s0` (eighth pass, 2026-12-21)

- Decision: KernelSU-Next runs its boot stages as `u:r:su:s0`, so module boot
  scripts should too. `srmd.c` `run_boot_stage()` now uses
  `spawn_capture_ex(..., as_su=1)` for `late-load`, `metamount`, `post-mount`,
  `service` and `boot-completed`; the setup-only `prepare` stage stays in
  `u:r:shell:s0`. Admin `srm` shells also stay in `u:r:shell:s0`.
- Device: production `boot_hook.sh` stages with an isolated probe module showed
  `STAGE_BEGIN`, `BOOT_SCRIPT` parent and child all `uid=0 ctx=u:r:su:s0`; the
  root marker was `0:0`. `srmd` startup prepare stayed `u:r:shell:s0` and exited
  0. Policy file SHA-256 `56dfe6a8...` and loaded/saved policy `adc10cc7...`
  were unchanged; no grants and no reboot. Probe files removed; six original
  modules remain. Evidence `FINDINGS-pass8.md`, transcript `97`.
- Final artifact `0078f14c2677e9108e66ff3c970663ae1880b4cfcb8815c84b504b5e88d80c7e`
  (26,397,442 bytes) installed. Final Gradle check: BUILD SUCCESSFUL in 4m26s,
  283 tests in 47 suites, lint 0 errors/35 warnings/8 hints,
  `:verifyS20Payload` passed; host `make test-c` passed. Open items are
  unchanged.

### P0 — Module actions enter permissive `u:r:su:s0` (seventh pass, 2026-12-21)

- `srm/src/srmd.c`: added `spawn_capture_ex(..., as_su)`. `run_boot_action()`
  now uses `as_su=1`, so the on-demand `boot_hook.sh action` stage and
  `action.sh` run through `JB_OP=su_exec` in permissive `u:r:su:s0`. Other boot
  stages and admin `srm` shells stay in `u:r:shell:s0`.
- Device: temporary probe module action reported `STAGE_BEGIN`, action parent,
  and action child all `u:r:su:s0`; action exited 0 and created a `0:0` file.
  Grant file and policy were unchanged: `policy.conf` SHA-256 `56dfe6a8...`
  before and after, same three rules; `jailbreak status` kept `policy_sha`
  `adc10cc7...`; no reboot. Probe module and test files were removed. Evidence
  `FINDINGS-pass7.md`, transcript `96`.
- Final artifact `915a16b91df26d0be9b9b80d93a19ad21050dac0450a9ca8a62344a87bfbf2d3`
  (26,397,440 bytes) installed. Final Gradle check: BUILD SUCCESSFUL in 4m19s,
  283 tests in 47 suites, lint 0 errors/35 warnings/8 hints,
  `:verifyS20Payload` passed; host `make test-c` passed. Open items are
  unchanged.

### P0 — App-facing `su` enters permissive `u:r:su:s0` (sixth pass, 2026-12-21)

- `srm/src/jailbreak_helper.c`: added quiet `JB_OP=su_exec`. It enters
  `u:r:su:s0` (direct `setcon`, fallback `adbd` then `su`), verifies
  `/proc/self/attr/current`, unsets `LD_PRELOAD`, and execs `/system/bin/sh -c`
  with `JB_CMD`; `JB_QUIET=1` keeps command output clean.
- `srm/src/srmd.c`: app-facing `su` shell sessions (`app_peer`) run commands
  through `/system/bin/true` with the helper and the existing exec-shim wrapper.
  Boot, module-action and admin `srm` shells stay in `u:r:shell:s0`.
- Device: real Termux `su cat /proc/self/attr/current` and `su -c id` report
  `u:r:su:s0`; a child shell inherited `u:r:su:s0`, root file writes and module
  listing still work, and output has no helper logs. `su` was already
  permissive in the live policy (bit 1420); no policy change or reboot. Evidence
  `FINDINGS-pass6.md`, screenshots `93`-`95`, transcript `95`.
- Final artifact `847b24b2c8f03afbf90e7aad7503c9a4d9dbeda18f41d5c09d0672aced944ca7`
  (26,397,440 bytes) installed. Final Gradle check: BUILD SUCCESSFUL in 6m3s,
  283 tests in 47 suites, lint 0 errors/35 warnings/8 hints,
  `:verifyS20Payload` passed; host `make test-c` passed. Open items are
  unchanged.

### P0 — Termux root and effective permissive SELinux (fifth pass, 2026-12-21)

- `srm/src/jailbreak_policy.h` / `.c`: effective-permissive policy now sets all
  concrete `untrusted_app` targetSdk domains (`untrusted_app_25`, `_27`, `_29`,
  `_30`, plus `untrusted_app`), alongside `shell`, `su`, `adbd`, `zygote` and
  `system_server` (10 required names). `srmd.c` validates all ten;
  `policy-generate` broadens an already-modified live policy when required
  domains are missing, and `activate` revalidates a saved policy and regenerates
  on a required-domain mismatch. Host policy hash is now `82ecf081...`.
- `srm/src/proto.c` / `su.c`: the TCP app-facing `su` shell request now carries
  and strips `P<pid>`, uses a plain TCP send, prints the daemon's escaped `out=`
  result and returns its exit code. This closes the `missing_pid` denial after
  Termux was granted and makes `su -c id` print real output.
- Device: saved policy SHA-256 `adc10cc7...`; live libsepol check reports
  `permissive_count=10` including `untrusted_app_27` (bit 1447) while SELinux
  stays `Enforcing`. Termux allow rule `uid 10414 pkg com.termux allow` was
  written at `05:51:31Z` via root delegation. Real Termux `su -c id` returns
  `uid=0(root) ... context=u:r:shell:s0`; `su whoami`, `su touch` (file owned
  by 0:0), `su ls /data/adb/modules` and `su cat` of `policy.conf` all succeed.
  Evidence `FINDINGS-pass5.md`, screenshots `89`-`91`, transcript `92`.
- Final artifact `35ba8858739e491e9eb81cfbcca2549fe192e9d5e04328d38adb24b4f91c7690`
  (26,397,441 bytes) installed over the previous build. Final Gradle check:
  BUILD SUCCESSFUL, 283 tests in 47 suites, lint 0 errors/35 warnings/8 hints,
  `:verifyS20Payload` passed; host `make test-c` passed. The module-install
  `module.prop.orig` gap, Zygisk supervisor path and historical 03:14:52Z grant
  attribution remain open.

### P0 — Termux app-facing su reachability (fourth pass, 2026-12-21)

- `srm/src/srmd.c`: added `zygisk_remount_overlay()` after confirmed Zygisk
  Next restart and in the supervisor when the `zygote64` PID changes; start now
  requires `overlay=on` and `app_su=on`. `device_integration.sh` asserts both.
  Rebuilt `srmd` (`21679988...`) and updated its checksum.
- `ManagerRepository.kt`: the Manager cold-start line now passes `--tcp 0`, so
  `srmd` uses the existing loopback TCP transport. This removes the SELinux
  unix-socket denial for Termux (`untrusted_app_27`) without changing SELinux
  or authorization policy. `ManagerRepositoryStartTest.kt` asserts the flag.
- Device: on the fourth artifact (`4a765a48...`, 26,205,432 bytes), Manager
  started `srmd` PID 11070 at `tcp=127.0.0.1:33557`. Termux `su -v` prints
  `PhantomSU su 1.0 (SRM1)`; `su -c id` now reaches `srmd` and creates a
  pending request instead of failing with `Permission denied`. No Termux allow
  rule exists, so the request times out; no grant or policy change was made.
  Real Termux root result remains open. 283 tests in 47 suites passed; lint 35
  warnings, 0 errors; assembly and `:verifyS20Payload` passed.
- Fresh Zygisk Next start verified on the same artifact: stop then start
  restarted Zygote from PID 22466 to 15748, remounted the overlay in the new
  namespace (`overlay=on app_su=on`, start detail `overlay restored
  app_su=on`), and real Termux `su -v` succeeded. The first attempt exposed an
  install gap: SRM's manual module install did not create Zygisk Next's
  `module.prop.orig`; after restoring the original prop from the bundled ZIP
  and adding `module.prop.orig`, fresh start worked. Policy stayed at two
  rules; no Termux grant was made. Evidence `88-zygisk-fresh-start.txt`.

### P0 — Termux investigation, status separation and consent (third pass, 2026-12-21)

- Added `AuthorizationStatus.kt`: Superuser cards and the Details dialog now
  show saved policy (`Allowed by policy` / `Denied by policy`) separately from
  observed app outcome (`Access unverified`, or `Denied for that recorded
  request` only when a matching denial follows the latest decision). Added a
  shared-UID scope notice and an app-facing `su` warning from the existing
  `jailbreak status` result (`app_su`).
- Added `AuthorizationConsent.kt`: one reviewed pending selection; confirmation
  validates service, live session, supported UID, package identity, current
  shared-UID scope and existing policy before one write. Stale confirmations are
  rejected. Fake-backend tests prove zero writes for non-confirming actions and
  exactly one matching decision for deliberate confirmation, for shared-UID and
  single-package controls.
- Picker review and card text disclose that provider root checks are per UID and
  affect every package sharing the UID; the saved rule names the selected
  package and no package-isolation claim is made. Manager reconnect skips a
  self-grant when an allow rule already exists.
- Termux P0 findings on SM-G986U1: `com.termux 0.118.3` (uid 10414, shared with
  `com.termux.gui`) reports the wrapper message because `jailbreak overlay=off
  app_su=off` and no candidate app-facing `su` path exists; no Termux rule or
  audit request is present. Termux compatibility remains **open** pending a
  real Termux root result on the target build. The historical 03:14:52Z grant
  remains unattributed and a release blocker.
- Device verification on final artifact
  `c1730d287002978bb8a1c5f0b85adf5307da24f4501ddb55637e88ee9e781efc`
  (25,981,838 bytes): 283 unit tests in 47 suites passed, lint 35 warnings and
  0 errors, assembly and `:verifyS20Payload` passed; 24-combination
  navigation/font matrix passed label checks; picker checked at 2.0 with the
  keyboard open; policy file unchanged and zero new authorization decision
  audit operations.

### P0 — Stabilization pass (2026-12-21)

- Superuser app picker now discovers eligible user-0 packages even when they
  share a UID with another package (this hid Termux). It keeps separate rows
  per package, warns about shared-UID siblings, shows package and UID, searches
  display name, package and UID case-insensitively, exposes active filters with
  one-tap reset, falls back to package name and a generic icon, handles
  loading/failure/no-eligible/no-match states, and refreshes on resume and
  package changes. The picker and review flow do not write policy unless the
  user confirms Allow.
- Update check runs network calls off the main thread and distinguishes DNS,
  timeout, TLS, invalid endpoint, rate limit, missing release, server error,
  malformed metadata and offline states.
- Floating and Standard navigation and Home count cards adapt at large font
  scales so labels are not clipped and `Superusers` does not wrap.
- Onboarding acknowledgment is versioned; legacy `seen=true` counts as version 1
  and is not shown again after upgrade. Acknowledgment is committed synchronously.
- Verification on the final debug artifact: 268 unit tests in 44 suites pass,
  lint reports 35 warnings and 0 errors, assembly and `:verifyS20Payload` pass.

### P0 — Release integrity, stability and protection

- Release builds now fail unless complete release signing credentials are present.
  Temporary CI test releases require the explicit `-PallowDebugSignedRelease=true`
  flag; debug builds always use the debug key. Release workflow passes the opt-in
  only when release secrets are absent.
- Shell execution through Shizuku now drains stdout and stderr concurrently,
  applies a 180-second timeout, destroys timed-out or cancelled processes, and
  returns a clear timeout exit code. Operations can be cancelled from Manager
  feedback.
- Busy operations now report why an action was rejected instead of silently
  dropping it.
- Manager lock adds `FLAG_SECURE` while active, cancels the biometric prompt when
  backgrounded or disposed, and preserves existing window flags on exit.
- Settings backup and restore add schema/integrity validation, SAF export/import,
  preview, differences, selective sections, confirmation, cancellation and
  rollback. Credentials, sessions, tokens, authorizations and module inventory are
  excluded from settings backup.
- Home no longer shows contradictory root status: when a Manager root session is
  active, the Root access card shows `Root session active` and disables Start.
- System status and navigation bar colors follow the selected light, dark, AMOLED
  and dynamic palette.

### P1 — Manager workflows

- Repository catalog adds last-successful-sync times, offline/cached indicators,
  persistent search and source filter, sorting by update date, installed-version
  and update-availability comparison, explicit link confirmation, connection
  testing, and custom/built-in trust labels.
- Update checks use the pinned public HTTPS transport, have bounded response
  sizes, identify stable versus pre-release channels, report rate limits
  separately, keep a last-successful-check timestamp, and support cancellation.
- Diagnostics preview adds Manager configuration, dependency status, broader
  redaction for tokens and secret assignments, and SAF save in addition to share.
- Audit log adds localized timestamps, 50-entry pagination, a seven-day filter,
  and SAF save in addition to copy and share. Clear-history and native retention
  remain unavailable.

### P2 — Manager experience

- Added a local permission-template screen with create, edit, duplicate, delete,
  import, export, validation and preview. Templates are not applied to device
  grants automatically.
- Added a first-run onboarding dialog covering supported configuration,
  dependencies, temporary sessions, security and data-loss risks, recovery,
  diagnostics and unsupported features.
- WebUI asset, navigation and blocked-request logs are gated by the opt-in WebUI
  debug setting.
- Floating navigation item width and label sizing were adjusted for font scale
  1.3 and landscape.

### P3 — Testing and CI

- Added regression tests for settings backup repository state, backup rejection,
  catalog update dates and installed-version comparison, sync timestamps,
  diagnostics redaction, pre-release metadata and template versioning.
- Manager checks workflow now runs `:app:lintDebug` and uploads test and lint
  reports even on failure.

### Final parity pass (same working tree)

- Floating navigation opacity changed from 80% to 90%; floating items now share
  available width up to 340 dp to reduce large-font label clipping.
- Added configurable navigation style: Floating (default) or Standard Material
  bottom bar. The choice is stored with appearance preferences, included in
  settings backup and shown in diagnostics.
- Added in-app Manager update download and installer handoff: release asset
  parsing with size/SHA-256 digest, arm64-v8a APK selection, bounded public-HTTPS
  download with redirect validation, progress, cancellation and temp cleanup,
  digest and signing-certificate verification, explicit confirmation dialog and
  FileProvider handoff to the Android package installer. No silent install or
  downgrade is possible.
- Audit history adds inclusive From/To date fields, 30/90-day and retention-window
  filters, JSON structured export through SAF, and text stating that the Manager
  keeps no local history and cannot clear device audit records. Settings add the
  7/30/90-day retention view preference.
- Repository sources can be reordered, exported to a text configuration and
  imported with URL/duplicate validation, confirmation and cache cleanup.
- Permission templates add search, sorting, result count and edit change
  summaries.
- Module details accept optional backend `size`/`updatedAt` fields and show
  `Storage size not reported by this backend` when absent. Total storage shows
  only when every module reports a size; the current `srmd` backend does not.
- Settings adds Navigation, Audit history and Developer options groups.
- Added `ManagerUpdateTest` and `AuditViewTest`; extended `ReleaseReadinessTest`
  for navigation backup values and source ordering/import.

### P4 — Documentation

- Added `CHANGELOG.md`, `SECURITY.md`, `KNOWN_ISSUES.md`, `RECOVERY.md` and root
  `SUPPORTED_DEVICES.md`.
- Updated `README.md`, `README_ZH.md`, `BUILD-CHECKPOINT.md` and
  `docs/PARITY_MATRIX.md` to separate automated tests, historical device evidence
  and unverified current-build behavior.
