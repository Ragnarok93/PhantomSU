# Changelog

## Unreleased · Pass 36 — module install risk gate and parity-gap assessment

- **Parity-gap assessment:** of the six remaining KernelSU-Next gaps, the `ksud module risk` rule engine and Manager screen shortcuts are userspace-closable. `ksud profile` enforcement, `ksud sepolicy` live patching and `ksud feature` kernel flags need kernel UAPI or exec hooks; Android users 1+ needs multi-user backend/app support and the backend rejects `userId != 0`. Pass 36 implements the risk engine; screen shortcuts remain a userspace follow-up.
- **Install-time risk detection:** `srmd` scans ZIP installs from the Manager and `ksud module install` with the bundled KernelSU-Next catalog (hash `2606fd6d…`, 6 rules, 11 patterns). High/Extreme rules block; Low/Medium rules pause and require Volume Down within 5 seconds through the root executor, otherwise the install stops. Scan failures fail closed and decisions are audited.
- **Risk setting:** `ksud module risk enable|disable|status` works in the compiled `ksud` and `/data/adb/ksud` wrapper and stores `true`/`false` in `<config_root>/internal.ksud.risk/persist/risk.enabled`; missing or unreadable means enabled.
- **Limits:** ASCII-only matching (no Unicode NFKC), bundled catalog only (no remote `risk.json` refresh), ZIP64/encrypted/unsupported compression/>4096 entries/>8 MiB per file/>256 MiB total fail closed, directory installs are not scanned, and Manager/CLI output is not streamed so the pause prompt appears only after the install call returns. Physical Volume Down confirmation and the root-copy fallback were not device-tested.
- **Verification:** `make -C srm test-c` passes (`test_risk` 88 checks, `test_ksud` 95, `test_srm` 194, `test_selinux_stage` 100, `test_bpf_diag` 29, `test_zygisk` 171, `test_soft_reboot` 65, `module_install_test ok`, `integration ok`). No Kotlin changed; last JVM/Robolectric reports remain 438 tests in 66 suites and lint 0/70/9. Rebuilt prebuilts and `:app:assembleRelease -PallowDebugSignedRelease=true` produced `build/app/outputs/apk/release/PhantomSU-v0.1(74)-arm64-v8a-release.apk` (4,484,140 bytes, SHA-256 `d463e0e5…e5ea557`, v2-signed, `CN=Android Debug`, cert `c5228023…70b8ae`), not installed on the S20+.

## Unreleased · Pass 35 — KernelSU-Next Jailbreak Mode parity batch

- **Module icons and updates:** `module.prop` `actionIcon` and `webuiIcon` resolve to regular files inside the module directory and reach module cards, shortcut pinning and WebUI `moduleInfo()`. `updateJson` is checked with bounded public-HTTPS transfers, shows release notes before review, and installs through the same package review and install path; updates are never applied without confirmation.
- **Metamodules and module config:** one metamodule may be installed at a time; removing a regular module runs the active metamodule's `metauninstall.sh`; Zygisk installs preserve `module.prop.orig`. `ksud module config get|set|list|delete|clear` supports persistent and temporary values, `--stdin`, `--internal` and the 32-entry/key/value limits.
- **Soft restart and WebUI:** scoped PhantomSU soft restart (Manager Diagnostics, `srm soft-reboot`, `ksud soft-reboot`) reloads module stages and replaces module services without restarting Android, Zygote, `system_server` or the root session. Module WebUI JavaScript adds `createShortcut()` and streamed `fileOutputStream()`.
- **32-bit Zygisk:** `libexecshim32.so` (armv7) replaces the 64-bit preload only for 32-bit ELF execs; verified on the S20+ with a live 32-bit app and a controlled Zygisk stop/start.
- **Verification and limits:** `make -C srm test-c` passes; local JVM/Robolectric reports show 438 tests in 66 suites (0 failures/errors/skipped) and lint 0 errors / 70 warnings / 9 hints; `:app:compileReleaseKotlin` passes; `:app:assembleRelease -PallowDebugSignedRelease=true` passes and produces `build/app/outputs/apk/release/PhantomSU-v0.1(74)-arm64-v8a-release.apk` (4,473,472 bytes, SHA-256 `9f7568a7…971eb8`), APK Signature Scheme v2 signed with one `CN=Android Debug` signer (`c5228023…70b8ae`). Production signing keys are absent, the installed build 74 has a different signer, and the new Manager UI was not installed or clicked on the device.

For the earlier uncommitted work and open gates, see [KNOWN_ISSUES.md](KNOWN_ISSUES.md) and [docs/PARITY_MATRIX.md](docs/PARITY_MATRIX.md).

## Unreleased · Passes 21–32

- **Diagnostics** now omits recent audit entries by default. An optional switch includes up to 50 entries for one preview. The report filters configuration and dependency fields and masks additional quoted values and authorization headers.
- **Manager lock** handles cancellation, late callbacks, repeated stops and a stop at clock zero. Short layouts scroll and expose error feedback to accessibility services.
- **Settings restore** checks the recovery journal, protects pending recovery, detects changes after preview and leaves empty imports unselected. Document operations run off the UI thread.
- **Shortcuts and tests** gained accessible controls, stronger retry checks and a physical runner limited to the verified, installed test pair. The isolated fixture passed two methods. Current full Manager acceptance remains open.

For the limits of each result, see [pass 25](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass25.md), [pass 29](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass29.md), [pass 31](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass31.md) and [pass 32](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass32.md). No public release is recorded here.

## Pass 20 — Clean-copy reproducibility and Android journey verification (2026-12-23)

- **Reproducibility:** a disposable source copy without build outputs reproduces 57 suites / 356 tests, 0 failures, lint 0 errors/69 warnings, and `compileReleaseKotlin`. Configuration cache fails on a non-git copy due to `gitVersionCode`; documented.
- **Compose regression:** added `ShortcutRetryComposeTest.lateCallbackForDismissedAttemptDoesNotAffectReopenedAttempt` (late callback after dismissal ignored; reopened attempt keeps its own identity/target; no extra dispatch or success). Three original named tests still pass.
- **CI:** workflows inspected; aggregate logic matches the local truth table. Fixture is absent on `main`; runner verification blocked on authorization. No commit/push/dispatch.
- **Android journey:** blocked on this host (no API 33 image, no adb, no AVD, no device authorization). Compose behavior established only under Robolectric API 33.
- **Evidence:** clean-copy manifest, test XML and lint XML saved under `pass20/`. Candidate stays internal.

## Pass 19 — Restore Compose test and prove CI failure handling (2026-12-23)

- **Compose tests:** fixed `ui-test-manifest` scope to `debugImplementation`; host smoke and two retry tests pass (355 tests/57 suites). Dialog gained `initialSession` injection; pass-17 eligibility helper unchanged.
- **CI matrix:** 16 combinations validated locally; only all-success passes; missing/skipped/cancelled fail. Real runner run unavailable.
- **Lint/build:** 0 errors/69 warnings; `compileReleaseKotlin` passes; assemble blocked by missing NDK/Rust. No new APK.
- **Evidence:** test XML, merged manifest, lint XML saved under `pass19/`.

## Pass 18 — Manager verification and remaining test gaps (2026-12-22)

- **CI:** validated workflow wiring, step IDs, aggregate raw-outcome gate and strict uploads; ran synthetic gate locally. Fixture remains dispatch-only.
- **Compose tests:** added `ui-test-junit4` and `ui-test-manifest` 1.12.1 dependencies. A Robolectric-hosted Compose test is blocked by activity resolution; shared eligibility logic stays unit-tested (352 tests).
- **Lint:** base 67 vs changed 69 warnings; the +2 are `GradleDependency` from the new Compose test dependencies. No source-warning regression.
- **Build:** tests 352/55 pass, lint 0 errors, `compileReleaseKotlin` passes. Full optimized assemble blocked by missing NDK/Rust (CI uses ONDK r30.1). No new APK.
- **Device/recovery/signing:** unchanged and open. Candidate stays internal.

## Pass 17 — CI aggregate failure path and async Pin again fix (2026-12-22)

- **Shortcut feedback:** removed the separate `retryShortcutId` flag. `Pin again` label and forced retry now derive from one function, `shortcutPinRetryEligible`, using the settled phase and the exact current shortcut id. Asynchronous transitions into `ALREADY_PINNED` now arm the next explicit retry. 352 Manager tests in 55 suites pass (was 350).
- **CI:** `manager-checks.yml` now defers the aggregate failure decision until SRM, JVM, lint and release Kotlin compilation all finish. Uploads require files. A disposable fixture workflow exercises the failure path.
- **Evidence:** added `FINDINGS-pass17.md` with the artifact identity table, build-size reconciliation notes and QA gate status. Original pass-16 measurements preserved.
- **Open:** Compose UI tests still blocked by missing dependencies; directory migration, device tests, signing, recovery and consent gates remain open. Build stays internal.

## Pass 16 — CI reconciliation and shortcut lookup state (2026-12-22)

- **CI:** job `157843952030` reported the SRM M5 teardown at 465 ms against a
  500 ms precondition while the second request stayed 5 ms. Local reproduction
  passed at 824 ms. The assertion was not weakened. The Manager workflow now
  lets JVM tests, lint and report uploads continue when the SRM family fails,
  while a final step keeps the SRM result mandatory.
- **Directory access:** source uses mode `0770` with GID 2000. Existing phone
  directories remain `0737`; migration is still open.
- **Shortcut feedback:** publisher lookup now reports present, absent or
  unknown. Forced retry uses one callback and timeout outcome rule. Selection
  changes reset stale feedback. 350 Manager tests in 55 suites pass.
- **Build:** build 46,
  `PhantomSU-v0.1(46)-arm64-v8a-release.apk`, 4,408,911 bytes, SHA-256
  `2c0e6111cd9a54fc5f618c0e1fed6b9fe504266bdfe6b76d78205ebd2be6f4ce`,
  internal debug signer. Lint 0 errors/61 warnings.

## Unreleased (Release-Candidate working tree on `248e25b`; pass 14 uncommitted)

### P1 — Shortcut pin callback result-code fix and pass-14 verification (fourteenth pass, 2026-12-22)

- **Shortcut pin callback:** `ShortcutPinReceiver` passes the raw broadcast
  result code; `acceptPinCallback` accepts standard `RESULT_OK` (-1) and the
  observed Samsung One UI approval code 0 only for the expected action and a
  registered, nonblank attempt. Consumption stays one-time; unknown, blank,
  stale and wrong-action deliveries are ignored; the receiver stays
  `exported=false`. `ManagerShortcutsTest` now has 14 tests.
- **Verification:** patched build 45 (`PhantomSU-v0.1(45)-arm64-v8a-release.apk`,
  4,406,991 bytes, SHA-256
  `889dc2b640ccf2ae7318c8cba4e6b568c241cd8c80e7f722441d4ac6fd672477`,
  debug signer `c5228023...`) built with `BUILD SUCCESSFUL in 20m 30s`, exit 0;
  349 tests in 55 suites, 0 failures/errors/skipped; lint 0 errors/61 warnings/
  9 hints; `:verifyS20Payload` passed. Device: fresh Cancel settled neutral,
  Retry Pin showed "Shortcut pinned." with one code-0 callback; WebUI session
  renewal, Shizuku recovery, theme persistence and cleanup checked. The
  accompanying patch file was absent; edits were reconciled manually.
- **Open:** module directory mode `0737` gives other read/list to all local uids
  (isolated fixture confirmed; independent release blocker, not changed on
  phone); repeat prompt Cancel/Back on an already-pinned shortcut still
  delivers a Samsung code-0 callback and shows pinned; production signing,
  provider metadata recovery/rollback and historical grant attribution remain
  open. Evidence: `FINDINGS-pass14.md`.

## Historical Unreleased (Release-Candidate working tree, based on `b844628`; eleventh pass uncommitted)

### P0/P1 — Manager shortcuts, shared package review, consent journal blocking and clean native candidate (eleventh pass, 2026-12-21)

- **Manager shortcuts:** new shortcut contract and pin coordinator; optional app
  icon; pinned-shortcut receiver `exported=false`; availability rechecks
  service, module error, live session, actor UID, module present/enabled/not
  remove-pending and feature flag; launcher launch has no privileged effect and
  opens an explicit review dialog. Tests: `ManagerShortcutsTest` (6).
- **Shared package review:** common local/catalog `PackageReview` model and
  dialog with structural ZIP validation, root `module.prop` parse, SHA-256,
  version change, catalog ID match, digest/provenance and risk/unknown/blocking
  reasons. Local picker and catalog download both require review and explicit
  confirm; cancel paths clean pending state. Tests: `PackageReviewTest` (6).
- **Consent journal:** record commits synchronously before dispatch; failed
  record blocks the backend call and reports an error; first callback settles
  once; duplicate callbacks are ignored; journal-update failure is reported;
  unknown results never replay. Tests: `ConsentObservabilityTest` (4).
- **Recovery/audit/catalog tests:** added interruption/failed clear/retry and
  duplicate/unknown coverage; total host tests now 323 in 52 suites.
- **Clean candidate:** clean WSL native release build with NDK 27.2 and R8;
  candidate `394d4938...` (4,223,595 bytes, debug signer `c5228023...`, matches
  installed build 37 debug key). Manifest receiver name fixed after lint
  `MissingClass`. Lint offline 0 errors, 36 warnings, 8 hints (6 dependency/version
  warnings not evaluated offline). Not installed, not production-signed.
- **Still open:** production signing, isolated upgrade/device runtime, Compose
  UI tests, TalkBack/accessibility/dark/large-text runtime, provider metadata
  recovery, 03:14:52Z incident attribution, CI run for this tree.

### P0/P1 — Consent, update contract, recovery and parity work (tenth pass, 2026-12-21, historical)

- **Consent integrity and audit:** unified explicit review dialog for grant,
  approve/deny, revoke, undeny and timed/once/permanent decisions; revalidates
  package, UID, user 0, actor, session, pending request and existing-rule guards;
  120-second pending expiry; synchronous double-tap lock; non-sensitive
  operation-ID decision journal; audit separates policy changes from system
  bookkeeping and shows coverage/truncation/unknown correlation. Historical
  03:14:52Z Termux grant remains unresolved and is documented in
  `rootmgr/evidence/phantom/psu-rc-2026-12-21/INCIDENT-termux-grant-2026-12-21.md`;
  it is not attributed to Cancel. Backend still lacks operation-ID correlation.
- **Build/update contract:** canonical `PhantomSU-arm64-v8a-release.apk` in
  `gradle.properties`, CI staging and Manager selection; exact-name/digest/ABI/
  package/version/signer gates; GitHub JSON/tag versionCode handling, explicit
  prerelease channel, opt-in rate-limited launch check, 404 vs empty releases.
  Contract tests cover exact CI output, wrong ABI/package/signer/version code,
  ambiguity, missing digest, cancellation/incomplete download and installer
  review handoff.
- **Release/recovery:** added missing lint-report-model/task dependency on
  `prepareSrmHarnessAssets`; reproduced the R8 missing commons-compress optional
  zstd/xz classes and added four narrow `-dontwarn` rules. Host debug-signed
  optimized smoke APK built: `PhantomSU-v0.1(38)-arm64-v8a-release.apk`,
  4,204,259 bytes, sha256 `b691d333511a7903eebbd21757338985e5f0ad78c4902b00bad6d5aba29b1a65`,
  v2 signature verified, debug signer `37a33801...`, native tasks excluded.
  Not production-signed, not installed. Added durable backup recovery journal
  with atomic snapshot and restart rollback tests, plus non-release CI smoke job.
- **P1 differences:** template provenance/version/last-refresh, supported-field
  summary, intended-vs-effective comparison, conflict-retaining read-only remote
  refresh and offline cache; module size ascending/descending and measured vs
  unknown counts; distinct soft-restart unavailable reasons including
  `NOT_IMPLEMENTED`; README/README_ZH/KNOWN_ISSUES/SECURITY/RECOVERY/
  SUPPORTED_DEVICES/checklist/parity matrix updated.
- **Checks:** host `make -C srm test-c` passed (165+67+100+29+171 checks plus
  policy and integration). Final Gradle command
  `:app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin :verifyS20Payload`
  BUILD SUCCESSFUL (4m11s): 302 tests in 49 suites, 0 failures/errors/skipped;
  lint 0 errors/41 warnings/8 hints (+6 warnings vs pass 8, mostly `UseKtx` style
  warnings in new code); payload check passed. Native build tasks were excluded
  on Windows and a placeholder NDK configuration path was supplied; clean
  NDK/Rust rebuild remains blocked. No commit/push and no device install or new
  screenshots this pass; existing screenshots under
  `rootmgr/evidence/phantom/psu-rc-2026-12-21/` remain prior-pass evidence.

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

### Pass 15 — Repeat pin feedback and permission source correction

- Shortcut pinning now checks the exact stable shortcut ID before submission.
  A shortcut already reported pinned shows "Already pinned." and does not make
  an automatic second request. An explicit retry can still request another
  launcher prompt. Unknown pin state uses neutral wording.
- Added `ShortcutPinPhase.ALREADY_PINNED` and localized "Already pinned." in
  English and Simplified Chinese.
- Source permission setting now uses mode `0770` with the daemon group for
  module directories, modules root and bpf directory instead of `0737`/`0777`.
  Existing device directories remain unchanged and still need migration.
- Updated pass-15 findings, parity matrix, known issues and device checklist.
