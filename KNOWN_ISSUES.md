# Known issues and release blockers

## Pass 36 release decision

**Internal test build only; no public release.** [Parity matrix](docs/PARITY_MATRIX.md) · [Device checklist](docs/DEVICE_VALIDATION_CHECKLIST.md)

- **Parity-gap assessment.** Only two of the six remaining gaps can close in userspace: the `ksud module risk` rule engine and Manager screen shortcuts (static Superuser/Modules/Settings shortcuts and dynamic module WebUI shortcuts). `ksud profile` enforcement, `ksud sepolicy` live patching and `ksud feature` kernel feature queries need kernel UAPI or exec hooks; only their storage/check parts are userspace. Android users 1+ or work profiles need multi-user backend and app support, and the backend rejects `userId != 0`. Pass 36 closes the risk engine; screen shortcuts stay a userspace follow-up.
- **Module install risk gate.** `srmd` scans ZIP installs from the Manager and `ksud module install` with the KernelSU-Next bundled risk catalog (hash `2606fd6d…`, 6 rules, 11 patterns), using the same token boundaries, rule order and first-matching-file behavior. High and Extreme rules block the install. Low and Medium rules pause and require the Volume Down key within 5 seconds through the root executor (`getevent`), otherwise the install stops. `ksud module risk enable|disable|status` is available in the compiled `ksud` and the generated `/data/adb/ksud` wrapper and writes `<config_root>/internal.ksud.risk/persist/risk.enabled` (`true`/`false`), enabled by default. Scan errors fail closed; denials are audited.
- **Risk-gate limits.** Matching is ASCII-only (no Unicode NFKC folding) and uses the bundled catalog only (no remote `risk.json` refresh). ZIP64, encrypted entries, unsupported compression methods, more than 4096 entries, more than 8 MiB per file and more than 256 MiB scanned total fail closed. Directory installs are not scanned. The Manager and `srm`/`ksud` install calls are not streamed, so the pause prompt and timeout text appear only after the install call returns; the 5-second Volume Down poll runs inside `srmd` while the caller waits. The root-copy fallback for ZIPs only root can read and the physical `getevent` Volume Down path were not tried on the device.
- **Host verification.** `make -C srm test-c` passed (`test_srm` 194 checks, `test_ksud` 95, `test_risk` 88, `test_selinux_stage` 100, `test_bpf_diag` 29, `test_zygisk` 171, `test_soft_reboot` 65, `module_install_test ok` with risk wrapper case 11b, `integration ok` with the risk daemon gate). No Kotlin changed; last local JVM/Robolectric reports remain 438 tests in 66 suites, 0 failures/errors/skipped, and lint 0 errors / 70 warnings / 9 hints. Android prebuilts were rebuilt; `:app:assembleRelease -PallowDebugSignedRelease=true` passed in 7m 21s and built `build/app/outputs/apk/release/PhantomSU-v0.1(74)-arm64-v8a-release.apk` (4,484,140 bytes; SHA-256 `d463e0e52d5277d4ba12070b2b18bca119d7c3a6d142a7dc7d96210aae5ea557`; APK Signature Scheme v2 verified, one signer `CN=Android Debug`, certificate SHA-256 `c5228023…70b8ae`, not the installed build 74 signer `77de8d0…`); packaged `srmd` (`c60e4956…`), `srm` (`4e276f10…`), `ksud` (`a7b87e94…`), `busybox` (`f60f64bc…`) and the unchanged libraries match `srm/prebuilt/android/SHA256SUMS`.
- **Release blockers unchanged.** Production signing credentials are absent; only a debug-signed optimized test APK can be built. The S20+ keeps build 74 (`com.phantomsu.app`, versionCode 74, last update 2026-12-23 21:41:36) and its different signer; no phone command, install, reboot or settings change ran. Deployed `/data/local/tmp/srm` remains `srmd` `b17f84fd…`, `srm` `df45ce55…`; the pass-36 prebuilts were not deployed. Full Manager physical acceptance, provider recovery/rollback, directory migration verification, historical 03:14:52Z grant attribution and risk-gate checks on the device remain open. No release was published.

## Pass 35 release decision

**Internal test build only; no public release.** [Parity matrix](docs/PARITY_MATRIX.md) · [Device checklist](docs/DEVICE_VALIDATION_CHECKLIST.md)

- **Parity batch solved on host.** The uncommitted tree adds `actionIcon` and `webuiIcon` support from `module.prop` through `srm moduleinfo`, Manager cards and shortcut creation; `updateJson` update checks with bounded public-HTTPS transfers, release notes and install only after the shared package review; single-metamodule install enforcement, `metauninstall.sh` removal hook and `module.prop.orig` preservation after Zygisk installs; `ksud module config` (persistent/temporary values, `--stdin`, `--internal`, limits); scoped PhantomSU soft restart; module WebUI `createShortcut()` and `fileOutputStream()`; and the armv7 `libexecshim32.so` for 32-bit Zygisk preload. No update is applied without explicit confirmation.
- **Remaining parity limits.** `ksud module risk enable|disable|status` and install-time rule scanning are not implemented; Manager package review gives structural and risk labels only. `ksud profile`, `ksud sepolicy` and `ksud feature` map to kernel-backed KernelSU-Next commands with no direct equivalent in this late-load backend; PhantomSU keeps its own jailbreak policy/SELinux commands and template review. Manager screen shortcuts and Android users 1+ or work profiles remain unsupported.
- **Host verification.** `make -C srm test-c` passed (`test_srm` 194 checks, `test_ksud` 86, `test_selinux_stage` 100, `test_bpf_diag` 29, `test_zygisk` 171, `test_soft_reboot` 65, `integration ok`, including `moduleinfo` icons/`updateJson` and `ksud module config`). Local JVM/Robolectric reports: 438 tests in 66 suites, 0 failures/errors/skipped; lint 0 errors / 70 warnings / 9 hints (same counts as the pass-34 baseline); `:app:compileReleaseKotlin` passed; `:app:assembleRelease -PallowDebugSignedRelease=true` passed in 8m 6s and built `build/app/outputs/apk/release/PhantomSU-v0.1(74)-arm64-v8a-release.apk` (4,473,472 bytes; SHA-256 `9f7568a73b27e4ad168ef57766d3f4636b62a971e86630b215c56007d9971eb8`; APK Signature Scheme v2 verified, one signer `CN=Android Debug`, certificate SHA-256 `c5228023…70b8ae`); packaged `srmd` (`5e56d8a3…`), `srm` (`f96033fe…`), `ksud` (`cf526e6e…`) and `libexecshim32.so` (`952ac21c…`) match `srm/prebuilt/android/SHA256SUMS`.
- **Release blockers unchanged.** Production signing credentials are absent; only a debug-signed optimized test APK can be built. The S20+ runs build 74 (`com.phantomsu.app`, versionCode 74, last update 2026-12-23 21:41:36) with a signer different from the local debug key, so a local test APK cannot update it in place. Full Manager physical acceptance, provider recovery/rollback, directory migration verification, historical 03:14:52Z grant attribution and the new UI/device checks (module icons, `updateJson` updates, module config, soft restart) remain open. No release was published.

## Pass 34 release decision

**Internal only.** [Evidence and checks](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass34.md) · [Device checklist](docs/DEVICE_VALIDATION_CHECKLIST.md)

- **Physical gate unchanged.** No compatible, owner-approved current-source debug host and matching test APK pair exists. CI build 66 has a different certificate from the installed build 45 and cannot update it in place. No phone command ran; the installed Manager, credentials, keys, grants, launcher, modules and settings are untouched.
- The separate Audit screen export now saves off the UI thread. Recreation during an outstanding export opens no destination and shows an interrupted message that requires a fresh export; the pending audit copy is never kept in saved state or preferences. Host tests compare saved text and JSON bytes with filtered events and share text, and cover filters, pagination, time windows, copy, cancellation, write failure, later screen data, both languages and long text.
- Local host checks on code `98275c3`: 427 tests in 65 suites (0 failures/errors/skips), lint 0 errors / 70 warnings / 9 hints with no rule or message change from the local pass-33 baseline, release Kotlin compile, current report checker PASS (56 required methods once) and both Python suites pass. These are host results, not physical document-provider or screen-reader acceptance.
- Production signing, upgrade continuity, provider recovery, directory migration, historical grant attribution and the remaining physical acceptance gates stay open. No release was published.

## Pass 33 release decision

**Internal only.** [Evidence and checks](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass33.md) · [Device checklist](docs/DEVICE_VALIDATION_CHECKLIST.md)

- **Physical gate unchanged.** No compatible, owner-approved current-source debug host and matching test APK pair exists. CI build 66 has a different certificate from the installed build 45 and cannot update it in place. No phone command ran; the installed Manager, credentials, keys, grants, launcher, modules and settings are untouched.
- Diagnostics export now saves off the UI thread. Recreation during an outstanding save opens no destination and shows an interrupted message that requires a fresh preview; the raw archive is never kept in saved state or preferences. Host tests compare preview, saved bytes and share text and cover cancellation, write failure, 0/1/60 entries, both languages and long text.
- Local host checks on code `0057972`: 415 tests in 64 suites (0 failures/errors/skips), lint 0 errors / 70 warnings / 9 hints with no rule or message change from the local baseline, release Kotlin compile, current report checker PASS (56 required methods once) and both Python suites pass. These are host results, not physical document-provider or screen-reader acceptance.
- Production signing, upgrade continuity, provider recovery, directory migration, historical grant attribution and the remaining physical acceptance gates stay open. No release was published.

## Pass 32 release decision

**Internal only.** [Evidence and checks](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass32.md) · [Next local assignment](docs/qa/PhantomSU-Pass-33-Engineering-Prompt.md)

| Release question | Evidence still needed |
| --- | --- |
| Can a user keep their data across the intended upgrade? | Production certificate continuity and a verified upgrade path. The last observed phone installation was build 45. |
| Has the current Manager run on the supported phone? | Full Manager acceptance on an approved physical target. Host tests do not cover the actual Android credential prompt, Recents, TalkBack or physical process death. |
| Are modules fully validated? | Current-device acceptance and recovery evidence. Earlier module inventory, package review and WebUI observations are limited to their specific builds. Provider metadata recovery and migration of existing directory permissions are still open. |
| Can the historical 03:14:52Z grant be attributed? | The [incident evidence](rootmgr/evidence/phantom/psu-rc-2026-12-21/INCIDENT-termux-grant-2026-12-21.md) leaves the actor unknown. The later revocation does not resolve attribution. |
| Are automated checks consistently passing? | The evidence-only commit `2930f62` failed a host timing check even though its JUnit and lint reports passed. Keep the failure visible in release review. |

The privacy change concerns Manager diagnostics. The separate Audit screen retains its own export behavior. Users should review actual text before sharing.

## Historical pass 31 release status

**Internal only.** [Findings](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass31.md) · [Pass 31 assignment](docs/qa/PhantomSU-Pass-31-Engineering-Prompt.md)

- The lock timeout logic now keeps the earliest stop time and treats an elapsed clock of zero as a valid stop. Host tests cover pending-prompt cancellation, retries, repeated stops, timeout boundaries, activity recreation, rotation and large-font English and Chinese lock layouts with long errors.
- Physical authentication, TalkBack, Recent Apps privacy, real rotation and process loss still need an approved current-source debuggable host and matching test APK. The primary phone was not changed.
- Production signing, upgrade continuity, provider recovery, directory migration, historical grant attribution and the other physical acceptance gates remain open.

## Pass 30 release status

**Internal only.** [Findings](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass30.md) · [Next local assignment](docs/qa/PhantomSU-Pass-31-Engineering-Prompt.md)

- Real biometric and credential flows still require a suitable approved physical device. The existing Manager installation is unchanged. The earlier debug host and test-pair block remains.
- GitHub job 158673269652 failed while Maven Central was rate limiting requests. This explains the earlier dependency and configuration cache errors. Future rate limiting is still possible.
- Production signing, upgrade continuity, provider recovery, directory migration, historical grant attribution and the other physical acceptance gates remain open.

## Pass 29 release status

**Internal only.** See the [verification report](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass29.md) and [physical UI checklist](docs/DEVICE_VALIDATION_CHECKLIST.md#pass-28-physical-ui-runner).

- Host checks pass on source `3d119f1`: 388 tests in 60 suites, 0 failures/errors/skips; lint 0 errors / 70 warnings / 9 hints with no rule-and-message change from the local baseline; current checker PASS with all 31 required methods once; both WSL Python suites pass.
- Seven focused backup tests close the pass-29 offline gaps: queued export result after activity recreation writes the recovered snapshot once; export cancellation and provider write failure never report success; same-count repository stale preview stays localized, preserves newer config and permits source-only re-import; large-font English and Simplified Chinese empty/stale states remain usable. Activity recreation uses real host activity recreation in Robolectric, not composable removal or process death.
- First missing input remains an authorized current-source debuggable Manager host APK and matching test APK. Installed build 45 is unchanged (version 45, not debuggable, no debug test activity); the pass-27 test APK is from older source `aa1ea32`. No phone changes or instrumentation ran. Real launcher, TalkBack, secure-lock authentication, rotation, physical 2.0 font, physical process loss, production signing/upgrade continuity, provider recovery, directory migration and historical grant attribution remain open. No release was published.

## Pass 28 release status

**Internal only.** See the [verification report](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass28.md) and [physical UI checklist](docs/DEVICE_VALIDATION_CHECKLIST.md#pass-28-physical-ui-runner).

- The last device preflight matched the public certificate but rejected the host version, debug flag and missing debug test activity. The new runner cannot correct a missing pair. No pass-28 device run took place.
- Restores reject a changed selection snapshot. Re-import to review a new preview. An empty backup now starts with no sections selected. Device process loss and export delivery during recovery still need direct evidence.
- Real launcher, secure lock, TalkBack, translated layouts, production signing and upgrade continuity remain open. Prior provider recovery, directory migration and consent incident findings remain unresolved.

## Pass 27 release status

Keep the candidate internal. [Pass 27 findings](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass27.md) record the local backup-flow and Android test-pair verification on source commit `aa1ea32` (version code 54).

- Local host checks pass: 378 tests in 59 suites, 0 failures/errors/skips, lint 0 errors / 70 warnings / 9 hints, `:app:compileReleaseKotlin` and `:app:assembleDebugAndroidTest` pass. The 13 new `BackupScreenTest` cases cover English/Chinese unreadable-journal recovery errors, no success toast, snapshot survival, import cancellation, selective appearance restore, one-time recovery and restart replay, slow-storage progress/gating off the main thread, manager/backup notice agreement and host appearance refresh. Robolectric restart simulation is not a process kill.
- The current test APK is `PhantomSU-v0.1(54)-debug-androidTest.apk`, 1,128,107 bytes, SHA-256 `207256c51893bae98bfcb14f1c736df7d130f9939d367ff2c67f41407e0550bd`, debug variant, target `com.phantomsu.app`, runner `androidx.test.runner.AndroidJUnitRunner`, signer `c5228023…b8ae`. Both `ShortcutDialogInstrumentedTest` methods are present in DEX.
- Preflight result against the approved SM-G986U1 is 1 because installed Manager build 45 is not a compatible host: it is version 45 instead of 54, `release-or-internal`, not debuggable and has no `androidx.activity.ComponentActivity` test activity. Its signer `c5228023…b8ae` and digest `889dc2b6…2477` match prior records, but the matching signer alone is insufficient. CI build 52 from `e3e74fb` still has signer `4434511a…8b62` and cannot update build 45. No phone changes or instrumentation run were authorized or performed.
- Full Manager instrumentation, real Samsung launcher behavior, TalkBack, English/Chinese scale 2.0/orientation inspection, secure-lock authentication and process-death testing remain open; first prerequisite is an authorized current-source debuggable host+test pair with the debug test activity and an exact-pair reversible plan. Production signing/upgrade continuity, provider recovery, directory migration and the historical grant remain open. No release was published and signing policy was unchanged.

## Pass 26 release status

Keep the candidate internal. [Pass 26 findings](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass26.md) reconcile the committed evidence through pass 25 with GitHub Actions and the latest Manager changes.

- The two pass-25 device tests used a separate application and an in-memory publisher. The installed build 45 did not run the current Manager tests. The one-run approval was used.
- Restore now checks journal persistence and deletion. A failed rollback or cleanup leaves recovery pending. An unreadable journal blocks replacement. Real process interruption and screen-level behavior still need testing with disposable data.
- The historical grant at 03:14:52Z remains unattributed. Provider recovery, existing directory migration, production signing and upgrade continuity remain open. Secure lock, TalkBack and translated layouts still need device evidence.
- Both GitHub workflows passed at `e3e74fb`. CI build 52 has a different signer from the installed Manager and cannot update it in place. The separate workflow fixture has not been dispatched.

See [pass 27](docs/qa/PhantomSU-Pass-27-Engineering-Prompt.md) for the next local verification. The dated notes below retain the original status at each pass.

## Twentieth-pass status update (2026-12-23)

- Branch `Release-Candidate`, HEAD `4b011e5` (unchanged remote). Pass-20 work is uncommitted on top of passes 17-19 (11 tracked edits + 10 untracked files).
- Clean-copy reproducibility verified: a disposable source copy without build outputs reproduces 57 suites, 356 tests, 0 failures/errors/skips after the new regression; lint 0 errors/69 warnings; `compileReleaseKotlin` passes. Configuration cache fails on a non-git copy because `gitVersionCode` runs `git rev-list`; use `--no-configuration-cache` or a git checkout.
- Compose regression added: `ShortcutRetryComposeTest.lateCallbackForDismissedAttemptDoesNotAffectReopenedAttempt` (late callback after dismissal ignored; reopened attempt keeps its own identity/target; no extra dispatch or success).
- CI: workflows inspected; aggregate logic matches the local truth table. Fixture is absent on `main`, so dispatch-only runner verification is blocked on authorization to create a disposable branch or isolated test repo. No commit/push/dispatch performed.
- Android user journey: blocked on this host. No API 33 system image (only android-36.1 x86_64), no adb in PATH, no AVD, no device authorization. Compose behavior is established only under Robolectric API 33.
- Directory migration, provider recovery/rollback, consent attribution, production signing, TalkBack/secure-lock and translated-layout verification remain open. Candidate stays internal.


## Nineteenth-pass status update (2026-12-23)

- Compose UI test restored: dependency scope fixed (manifest → debugImplementation), host smoke passes, two retry tests pass. 355 tests in 57 suites, 0 failures. Lint 0 errors/69 warnings. `compileReleaseKotlin` passes; full assemble still blocked by missing NDK/Rust.
- CI failure matrix validated locally (16 combinations; only all-success passes). Real runner run still unavailable.
- Device, recovery, signing, directory migration remain open. Candidate internal.

## Eighteenth-pass status update (2026-12-22)

- Branch `Release-Candidate`, base `4b011e5`. Pass 18 added Compose test dependencies, validated CI wiring and the synthetic aggregate gate, compared lint (base 67 vs changed 69, +2 from new deps), and ran full tests (352/55, 0 failures). `compileReleaseKotlin` passed; full assemble blocked by missing NDK/Rust.
- Compose UI test is blocked by Robolectric activity resolution (no `ComponentActivity` in manifest). Shared eligibility logic remains unit-tested.
- Open: production signing, isolated-device tests, directory migration, provider recovery/rollback, consent attribution.

## Seventeenth-pass status update (2026-12-22)

- Branch `Release-Candidate`, base `4b011e5` (pass 16 committed and pushed). Pass-17 changes add the async "Pin again" eligibility fix, the deferred CI aggregate failure step, a disposable fixture workflow and documentation.
- Host checks: 352 Manager JVM tests in 55 suites, 0 failures; lint 0 errors/67 warnings; C tests unchanged from pass 16.
- Build artifacts unchanged: build 45 `889dc2b6...` remains the last installed device build; build 46 `2c0e6111...` remains the last local optimized build. No new APK was published.
- Directory source remains `0770` with GID 2000; phone directories remain `0737`. Migration still open.
- Open: production signing, isolated-device tests, secure-lock/TalkBack, provider recovery/rollback, interrupted restore, the 03:14:52Z attribution, Compose UI tests.

## Sixteenth-pass status update (2026-12-22)

- Branch `Release-Candidate`, base `457b3a5`; pass-16 work is uncommitted.
- Build 46: `PhantomSU-v0.1(46)-arm64-v8a-release.apk`, 4,408,911 bytes,
  SHA-256 `2c0e6111cd9a54fc5f618c0e1fed6b9fe504266bdfe6b76d78205ebd2be6f4ce`,
  internal debug signer `c5228023...`.
- Host checks: C tests passed; 350 Manager JVM tests in 55 suites passed;
  lint 0 errors/61 warnings; optimized build passed.
- CI: job `157843952030` reported SRM teardown 465 ms against a 500 ms
  precondition while the second request stayed 5 ms. Local reproduction passed
  with 824 ms. The test assertion was not weakened.
- Directory source now uses `0770` with group ID 2000. Existing phone
  directories remain `0737` and migration is still open.
- Shortcut lookup now distinguishes present, absent and unknown. Forced retry
  uses one callback/timeout outcome rule. 350 tests pass.
- Open: production signing, secure-lock/TalkBack/isolated-device tests,
  provider recovery/rollback, interrupted restore and the 03:14:52Z
  attribution.

This file records limitations of the current `Release-Candidate` working tree.
It is not a release announcement.

## Fourteenth-pass status update (2026-12-22)

- Branch `Release-Candidate`, HEAD `248e25b`; all pass-14 work is uncommitted.
  The accompanying `PhantomSU-Shortcut-Pin-Callback.patch` was absent locally;
  the three shortcut callback edits were reconciled manually.
- Patched build 45 `PhantomSU-v0.1(45)-arm64-v8a-release.apk` (4,406,991 bytes,
  SHA-256 `889dc2b640ccf2ae7318c8cba4e6b568c241cd8c80e7f722441d4ac6fd672477`,
  debug signer `c5228023...`) installed over pre-fix build 45 with data kept.
  Host incremental build passed: 349 tests in 55 suites, 0 failures; lint
  0 errors/61 warnings/9 hints; `:verifyS20Payload` passed. The pre-fix build 45
  (4,406,951 bytes, SHA-256 `4edd46fe...`, 348 tests/55 suites) is historical.
- Device verified: fresh Samsung Cancel → Retry → Pin now settles neutral after
  Cancel and shows "Shortcut pinned." once after Add (one code-0 PIN_RESULT
  broadcast delivered to the non-exported receiver); test shortcut removed
  through launcher UI only; WebUI session renewal after external session close;
  Shizuku unavailable/recovery; Dark theme persistence across force-stop and
  System restore; no crash. Evidence: `FINDINGS-pass14.md`,
  `pass14-resume.txt`, `pass14-build/`, `pass14-device/05`–`17`.
- Open: mode `0737` module directories give other read/list to all local uids
  (isolated fixture confirmed; independent release blocker, not changed on
  phone); repeat prompt Cancel/Back on an already-pinned shortcut still
  produces a Samsung code-0 callback and shows pinned; late callback after
  dismissal is unit-tested only; production signing, provider metadata
  recovery/rollback, historical 03:14:52Z grant attribution, secure-lock/
  TalkBack/Compose instrumentation and isolated-device tests remain open.

## Thirteenth-pass status update (2026-12-21)

- Code commit `cd89efc8a755d3d452d37ade1c34a654daf80e73` is pushed on
  `Release-Candidate`. Installed device artifact is the debug-signed optimized
  build 39 `PhantomSU-v0.1(39)-arm64-v8a-release.apk` (4,399,563 bytes,
  SHA-256 `6103d72a9a625b9f3065530057f23a3cae1a33deb919bbca9de7b8f1f9f27883`,
  debug signer `c5228023...`), installed over build 38 with data kept.
- D1, D2 and D3 passed device retests on `SM-G986U1`; Home, consent cancel,
  backup export/import preview, service-unavailable/recovery, locale
  persistence/restore and cleanup also passed. Evidence:
  `rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass13.md` and
  `pass13-device/`.
- Host checks: clean build passed; 339 tests in 54 suites, 0 failures/errors/
  skipped; lint 0 errors/61 warnings/9 hints (new vs pass 11: 19
  `PluralsCandidate`, 6 `TypographyDashes` warnings, 1 `AutoboxingStateCreation`
  hint); resource parity 1,379 keys in English and Simplified Chinese. Both
  GitHub workflows on `cd89efc8` succeeded (runs `50848162862` and
  `50848162866`); the non-release report upload produced archive
  `manager-nonrelease-reports-50848162862-1` (120,249 B), not downloaded here
  because artifact download requires GitHub auth.
- Open gaps: production signing absent (build 39 is internal-test only);
  TalkBack spoken output untested (TalkBack not installed; content descriptions
  are localized); Manager lock runtime untested (no secure screen lock);
  Samsung launcher pinned without a success callback, so the "Shortcut
  pinned." state was not observed on device; 2.0 module action row scrolls
  horizontally and landscape dialog bodies scroll; isolated-target tests
  (interrupted restore, catalog review, provider failures, test-signed update
  handoff) not run; Compose UI tests blocked by missing offline
  `ui-test-junit4`/`ui-test-manifest`; provider metadata recovery and failed
  provider rollback remain; 03:14:52Z incident attribution remains open.
- CI flakiness observed on the docs/evidence-only commit `71d3e71` (no code or
  `srm` changes after `cd89efc8`): `Manager checks (non-release)` run
  `50853126176` failed attempts 1-2 in the pre-existing timing-sensitive SRM
  integration check `srm/tests/integration.sh:703` (`teardown T=100/288ms`
  below the `>=500ms` assertion; it passed on `cd89efc8` with `823ms`), and
  attempt 3 passed SRM but hit Maven Central HTTP 429 while resolving test
  dependencies. `Build PhantomSU APK` and the optimized smoke job passed.
  Attempt 4 passed both jobs, so run `50853126176` concluded `success` and
  both workflows on `71d3e71` are green. The code commit `cd89efc8` also has
  both workflows green; the SRM integration timing check and external Maven
  availability remain known CI reliability limits.

## Eleventh-pass status update (2026-12-21)

- Current tree HEAD is `b844628` (uncommitted); installed device artifact is
  still build 37 (`0078f14c...`, 26,397,442 bytes). The eleventh-pass candidate
  `PhantomSU-v0.1(38)-arm64-v8a-release.apk` (4,223,595 bytes, SHA-256
  `394d4938...`) is debug-signed (`c5228023...`) and not installed.
- Production signing is still absent; the candidate is not distributable. Keep
  the build internal.
- New eleventh-pass work (shortcuts, shared package review, consent journal
  blocking, recovery/audit tests) is host-tested only: 323 tests/52 suites,
  lint 0 errors/36 warnings/8 hints, clean native release build passed.
- Open gaps: no isolated device/AVD upgrade or runtime test (primary build 37
  must not change; available emulator is x86_64 and APK is arm64-only); Compose
  UI tests blocked by missing offline `ui-test-junit4`/`ui-test-manifest`;
  optimized APK runtime ZIP/shortcut/review/lock checks not run; provider
  metadata recovery gap and failed provider rollback remain; 03:14:52Z incident
  attribution remains open; CI run `50754211957` covers only `b844628`, so
  revised workflows are unrun. The detailed list below retains pass-10 text.

## Release blockers

1. **Production signing is not configured in this checkout.** A production release
   requires a release keystore and the four signing values (`KEYSTORE_PATH`,
   `KEYSTORE_PASS`, `KEY_ALIAS`, `KEY_PASSWORD`) plus signing-certificate
   continuity. Without them, `assembleRelease` fails unless the explicit
   non-production opt-in `-PallowDebugSignedRelease=true` is passed. That opt-in
   produces a test APK, not a distributable release. The canonical publication
   asset name is `PhantomSU-arm64-v8a-release.apk`. The tenth-pass host smoke
   built a debug-signed optimized APK (`PhantomSU-v0.1(38)-arm64-v8a-release.apk`,
   4,204,259 bytes, sha256
   `b691d333511a7903eebbd21757338985e5f0ad78c4902b00bad6d5aba29b1a65`, signer
   `37a33801...`, debug certificate); it is not installed and cannot update the
   device debug artifact (`c5228023...`).
2. **Current tenth-pass working tree is host-tested only; the installed artifact
   remains the pass-8/9 build 37 debug APK.** The installed artifact (sha256
   `0078f14c2677e9108e66ff3c970663ae1880b4cfcb8815c84b504b5e88d80c7e`,
   26,397,442 bytes) was verified for module boot-stage context, including
   `metamount` in both zygote mount namespaces (`ok=2 failed=0`), module action
   `action.sh`, app-facing `su` (real Termux `su -c id` / context
   `u:r:su:s0`), effective-permissive policy, shared-UID review and the
   24-combination navigation/font matrix. The setup-only `prepare` stage and
   admin `srm` shells stay in `u:r:shell:s0`. No new APK was installed in the
   tenth pass. Final tenth-pass host checks passed: `make -C srm test-c` (unit
   and integration), 302 unit tests in 49 suites with 0 failures, lint 0 errors/
   41 warnings/8 hints, `:verifyS20Payload`, and a debug-signed optimized release
   smoke probe (native tasks excluded, not distributable). Manager lock runtime,
   Compose/instrumentation tests, live in-app update handoff, provider-failure
   and recovery UI, applied-profile equivalence and wider visual/accessibility
   checks remain unverified; see `FINDINGS-pass10.md` and `FINDINGS-pass2.md`
   through `FINDINGS-pass9.md`.
3. **Native prerequisites for an independent clean APK build are incomplete.**
   `liba59_server.so`, `liba55_root_client.so`, `libperf_target.so` and
   `libhybrid_exp32.so` are external ignored files, and the GhostLock chain at
   `/data/local/tmp/gl` is not staged by this repository. The pinned
   `libghostlock_s20.so` checksum still gates APK packaging. Release assembly also
   needs the documented NDK and Rust target. The tenth-pass release smoke
   excluded the native tasks, packaged checked-in prebuilt jniLibs and supplied
   a placeholder NDK configuration path; it is not a clean native rebuild.
4. **Manager lock runtime is unverified.** The test device has no secure Android
   screen lock, so biometric/device-credential unlock, immediate/1/5-minute
   relock, background timeout, cancellation, process recreation and Recent Apps
   protection could not be exercised. `FLAG_SECURE` and prompt cancellation are
   source-tested only by compilation/review.
5. **Release-variant R8 now builds on the host smoke path but is not verified on
   device.** Reproduced missing `commons-compress` optional zstd/xz classes; four
   narrowly scoped `-dontwarn` rules let R8 and resource shrinking complete with
   `-PallowDebugSignedRelease=true`. The resulting 4,204,259-byte debug-signed
   APK (v2 signature verified, package `com.phantomsu.app`, versionName 0.1,
   versionCode 38) was not installed or exercised on the SM-G986U1. Production
   signing and device checks of shrunk Manager screens/WebUI remain blockers.
6. **Zygisk Next module install backup is host-fixed but not device-verified.**
   SRM's `tools/module_install.sh` ZIP installer now keeps the ZIP's original
   `module.prop` as `module.prop.orig` for `id=zygisksu` or a module with the
   `machikado` marker when `customize.sh` skips the copy or leaves it empty.
   The inert host test `srm/tests/module_install_test.sh` covers the installer
   path, an existing or empty backup, an upgrade and a non-Zygisk module. No
   fresh install or `zygisk stop`/`zygisk start` sequence was run on the
   SM-G986U1, so the installed build 45 tree still needs manual recovery until
   a device install is authorized. Failed or interrupted provider metadata
   updates and autonomous provider recovery/rollback are not implemented or
   verified with inert fixtures; this remains a release blocker tracked
   separately from Manager settings recovery.
7. **The 03:14:52Z grant is still unattributed.** Audit recorded
   `uid=2000 pid=18265 op=grant decision=allow com.termux via=root-delegation`
   with no matching automation tap; it was reverted at 03:20:03Z. The cause,
   actor and confirmation remain unknown and this stays a release blocker
   separate from the later revocation and user-authorized activity; do not
   attribute it to Cancel. Tenth-pass prevention/detection controls now include
   an explicit review dialog with identity/user/session revalidation, 120-second
   expiry, synchronous double-tap lock, operation-ID decision journal entries
   and audit separation of policy changes vs system bookkeeping. The backend
   still has no Manager operation-ID/confirmation field, so historical
   attribution cannot be established. See
   `rootmgr/evidence/phantom/psu-rc-2026-12-21/INCIDENT-termux-grant-2026-12-21.md`.
8. **Module directory mode migration is still open.** Pass 15 changed the
   source so `srmd`, `boot_hook.sh prepare` and `module_install.sh` use mode
   `0770` with the daemon's group instead of `0737`. This keeps read/write/search
   for the uid-2000 daemon and root, and removes all access for other local
   uids. Existing device module directories are still `0737`; the migration has
   not been run or verified on the phone. Storage measurement no longer depends
   on broad other access. The blocker stays open until source and device state
   are both verified. Tracked separately from the shortcut callback fix.

## Previously recorded limitations

- **Manager update download/installer handoff is contract-tested but device-unverified.**
  Selection now requires exactly one canonical `PhantomSU-arm64-v8a-release.apk`
  with a valid SHA-256 digest; wrong ABI, test/debug assets, missing digests,
  ambiguity, equal/lower version codes and signer mismatches are rejected before
  installer handoff. Launch checks are opt-in and rate-limited; prerelease
  support is an explicit option; HTTP 404 is not reported as conclusive absence
  of releases. Fixture tests reach installer review for matching metadata, but
  live GitHub asset availability, download progress, installer rejection and a
  successful in-place upgrade were not exercised on device.
- **Audit clear and native retention are unavailable.** The Manager can filter
  by date range, operation and retention window, paginate, copy, save as text or
  JSON and share the bounded recent audit view; coverage, truncation and
  completeness unknown are shown explicitly. A local non-sensitive decision
  journal records Manager confirmations and operation IDs, but the Manager keeps
  no complete local native audit history, cannot clear device `audit.log`
  records or configure native log rotation, and never presents a display filter
  as retention or deletion.
- **Permission templates are local plus optional read-only remote refresh.**
  Create/edit/duplicate/delete/import/export/preview/search works, with source,
  revision, last refresh, intended-vs-effective comparison and supported-field
  summary. Remote refresh validates public HTTPS, retains local conflicts, keeps
  provenance and an offline cache, and never applies templates automatically.
  Actual applied-profile equivalence remains partial until independently
  demonstrated.
- **Last-access filtering is inventory-limited.** Application details show the
  last access from the loaded audit view only; there is no complete historical
  per-app access database.
- **Per-module size is not reported by the current backend.** The Manager parses
  an optional `size` field, supports smallest/largest ordering and reports
  measured totals plus unknown counts without treating unknown as zero. The
  current `srmd` `module-info` reply has no size field, so module cards show an
  explicit unavailable state. User-named module WebUI/action review shortcuts
  with stale/disabled/removed checks are not implemented.
- **Localization is partial.** English strings are still hardcoded in many
  Manager screens. Existing Chinese translation is incomplete, and dates now
  use the device locale in the audit log and sync/update labels.
- **Large-font navigation is matrix-verified; other accessibility checks remain partial.** Floating and Standard navigation were checked in portrait and landscape at font scales 1.0/1.15/1.3/1.5/1.75/2.0 (24 combinations, labels present); representative screenshots were visually checked and the picker was checked at 2.0 with the keyboard open. TalkBack, dynamic colors, reduced motion, translated layouts and touch-target measurements were not run.
- **Superuser consent integrity is implemented and unit-tested; provider-failure states are unit-tested only.** Saved rules show `Allowed by policy` separately from `Access unverified` (or `Denied for that recorded request` when a matching denial follows the latest decision); historical green outcomes are shown only when a trustworthy existing event binds app, decision and session, otherwise unknown is shown. Explicit review, expiry, revalidation, double-tap lock, zero writes during browsing/cancel/dismiss/rotation/restoration/reconnect/scope changes and one matching write per confirmation are fake-backend tested. Shared-UID text states provider root checks affect the whole UID and does not claim package isolation. Picker review/Cancel/close on the final artifact left policy unchanged. Real provider-failure/refresh on device remains open.
- **Update check reaches the service, but no release exists to download.** The
  live check returns `No published release was found for this project.`;
  download progress, cancellation and installer handoff remain untested on
  device.
- **Users and work profiles.** Only Android user 0 is supported. Other users and
  work profiles are reported unsupported; backend enforcement is not added.
- **Power menu.** Android userspace reboot is accurately reported unavailable
  on a normal install because `REBOOT` is not granted. KernelSU-Next emulated
  soft restart is implemented in the uncommitted tree for PhantomSU modules and
  module services only, with separate dependency reasons (`NOT_IMPLEMENTED`,
  Shizuku unavailable, permission missing, incomplete installation, service
  unavailable, session ended, unsupported profile); no full reboot is
  substituted. Host tests and an isolated fake-tree probe on `SM-G986U1` (two
  cycles) verified cleanup hooks, guarded `stop`/`reboot`/`setprop` refusal,
  tracked cgroup cleanup, pending removal, service replacement, and unchanged
  protected PIDs, boot ID and real module hashes. The Manager button,
  confirmation dialog and status display were host-tested only; the APK was not
  installed or clicked on the device, and real modules were not restarted.
- **Zygisk fresh start is device-verified; supervisor remains open.** On the
  fourth-pass artifact, stop then fresh start of Zygisk Next made Zygote
  restart from PID 22466 to 15748 and kept `overlay=on app_su=on`; real Termux
  ran `su -v`. The supervisor path (Zygote PID change without `zygisk start`) is
  host-tested only. Earlier, SRM's manual module install did not copy
  `module.prop` to `module.prop.orig` as Zygisk Next's `customize.sh` does, and
  `zygisk stop` followed by `zygisk start` failed until the file was recreated
  manually. The installer now creates that backup in source and has an inert
  host test; a fresh physical install and stop/start retest have not run.
- **No automated Compose screenshot/diff tests.** Device screenshots are manual
  adb captures; before/after baseline images for confirmed visual defects are
  limited to the pass captures.
- **Repository ZIP install compatibility** is not verified for the S20+.
  Downloads are HTTPS-pinned and validated, but end-to-end install/update on a
  live device is not part of this change.
- **Settings restore uses a durable recovery journal, not a single cross-file
  database transaction.** Before mutation, the complete previous snapshot is
  written atomically; a failed section rolls back applied sections, and a process
  kill is recovered on the next Manager or Backup screen launch to the complete
  previous snapshot. Corrupt journals are reported without changing settings.
  Provider metadata recovery is separate and remains blocked/unverified.

## Device prerequisites not available in this validation environment

- Secure screen lock for Manager authentication tests.
- Controlled, inert fixtures for privileged grant, module, ZIP and Zygisk tests.
- Release signing credentials and an independently verified release artifact.
- A clean checkout with the ignored native helper libraries.

## Pass 22 note
- Instrumentation test APK signer does not match installed Manager signer; physical device execution blocked. No device changes.
