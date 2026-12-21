# PhantomSU eleventh pass — clean candidate, shortcuts, package review and checks

Date: 2026-12-21. Branch: `Release-Candidate` (uncommitted, no commit/push).
Base and end HEAD: `b844628741f381ed2271c0e4ac21cd0eda824eb7` (`git rev-list --count HEAD` = 38).
Remote `origin/Release-Candidate` was not changed.

## 1. Baseline

- Pass-10 tree was present before edits. Recorded baseline digests:
  `git diff` SHA-256 `1895f5bbf29b9e8f0174c8693f4deda4fd5a715c505e1342412a40695d675524`;
  `git status --porcelain` SHA-256 `847ae176081f4ffb06d3fb8c80fbef6843095f2235e0f7d1ad7d22fc5241c32b`.
- Pass-10 evidence (`FINDINGS-pass10.md`, lint reports, pass-10 host smoke APK
  backup) was preserved. The backup hash matched the pass-10 record
  (`b691d333511a7903eebbd21757338985e5f0ad78c4902b00bad6d5aba29b1a65`,
  4,204,259 bytes, debug signer `37a33801...`).
- `local.properties` uses WSL paths: SDK `/home/ubuntu/Android/Sdk`, NDK
  `/home/ubuntu/Android/Sdk/ndk/27.2.12479018`.
- The primary phone was not touched: no install, uninstall, wipe, key change,
  device command or screenshot. Installed artifact remains build 37 debug
  (`0078f14c2677e9108e66ff3c970663ae1880b4cfcb8815c84b504b5e88d80c7e`,
  26,397,442 bytes, debug signer `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae`).

## 2. Changes (source/tests)

New pure cores and Compose/Android wrappers:

- `data/ManagerShortcuts.kt`, `ui/ShortcutUi.kt`: launcher shortcut contract and
  publisher; optional app icon; pinned-shortcut receiver (`exported=false`);
  availability recheck for service, module error, live session, actor UID,
  module present/enabled/not remove-pending and feature flag. Launch always has
  effect `NONE`; UI opens a review dialog and requires explicit confirm.
- `data/PackageReview.kt`, `ui/PackageReviewDialog.kt`: shared local/catalog
  package review. Structural ZIP validation, root `module.prop` parse, SHA-256,
  version change, catalog ID match, digest/provenance, unknown/risk/blocking
  reasons, bounded local copy.

Wired flows:

- `ManagerController.kt`, `MainActivity.kt`, `PhantomSuApp.kt`,
  `AndroidManifest.xml`, `ManagerApp.kt`: shortcut request/dismiss/confirm state;
  manifest receiver name fixed to fully qualified
  `com.srm.manager.ui.ShortcutPinReceiver` after lint found the relative name.
- `ManagerApp.kt`, `RepositoryScreen.kt`: local picker queues packages through
  review; catalog download goes to review before explicit confirm; cancel paths
  clean pending review/download state.
- `DecisionJournal.kt`, `ConsentReviewDialog.kt`: synchronous journal commit
  before dispatch; failed record blocks backend call; first callback wins;
  duplicate callbacks are ignored; journal update failure is reported.
  `decisionOutcomeFor` keeps unknown results uncertain; no replay.

Added/updated host tests (+21 tests, +3 suites):

- `ManagerShortcutsTest` (6), `PackageReviewTest` (6),
  `ConsentObservabilityTest` (4), `BackupRecoveryTest` (5, +2),
  `ModuleCatalogTest` (13, +2), `AuditViewTest` (5, +1).

No privilege, injection, policy, authorization-boundary or exploit code changed.

## 3. Build and artifact

Clean native release build in WSL (after resetting an OOM-hung WSL):

- Command: `sh gradlew_run.sh clean :app:assembleRelease
  -PallowDebugSignedRelease=true --offline --no-daemon --max-workers=2
  -Dorg.gradle.jvmargs="-Xmx1700m -XX:MaxMetaspaceSize=768m"` with
  `CARGO_BUILD_JOBS=1`.
- Result: BUILD SUCCESSFUL in 10m 12s, 57 tasks. Log:
  `build-release-pass11.log`.
- Toolchain: WSL Ubuntu 24.04, JDK 21.0.13.1, Gradle 9.7.1, AGP 9.1.0, Kotlin
  2.4.20, SDK platform 37.2, build-tools 36.0.0/36.1.0, NDK 27.2.12479018,
  rustc/cargo 1.99.1. AGP warns `CXX1104` because `android.ndkVersion` expects
  28.2.13676358 while `local.properties` selects 27.2.12479018; native tasks
  used 27.2.
- Native hashes: built `build/native/ghostlock` `617f68b7...`; rebuilt
  `libextract.so` `4de93fdc3de6f71cc657f3cc63e122fede01cc8349e85a9b0ea9b27256447be4`;
  rebuilt `libghostlock.so` `cdae7ce8af563cdbf630e29dbd187df3d4d06cdbf6a79d8e5ce24dd0cb9ca658`;
  external supplied `libghostlock_s20.so` `7bea6a61fd3bbbd0c75ee994661690952201ab7e89b0b703b115787578061a6e`
  (prebuilt payload, not rebuilt); ignored prebuilts `liba55_root_client.so`,
  `liba59_server.so`, `libhybrid_exp32.so`, `libperf_target.so` packaged as-is.
- Final fix: first final Gradle run failed lint `MissingClass` because the
  manifest used `.ui.ShortcutPinReceiver` (resolves to
  `com.ghostlock.app.ui.ShortcutPinReceiver`). Fixed to the full class name and
  rebuilt. Final command (`checks-pass11.log`): `:app:assembleRelease
  :app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin
  :verifyS20Payload` — BUILD SUCCESSFUL in 11m 50s, 97 tasks, exit 0.

Candidate artifact (final rebuilt file):

- `build/app/outputs/apk/release/PhantomSU-v0.1(38)-arm64-v8a-release.apk`
- Size: 4,223,595 bytes
- SHA-256: `394d49388c1cddb9bac0433bf77785add9c6e978ab97cb3f19d79575ebc0d098`
- Package `com.phantomsu.app`, versionName `0.1`, versionCode `38`, minSdk 31,
  targetSdk 37, native-code `arm64-v8a`.
- v2 signature verifies; one debug signer `CN=Android Debug, O=C=US`, cert
  SHA-256 `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae`
  (same debug key as installed build 37; differs from pass-10 Windows smoke
  signer `37a33801...`). `zipalign -c 4` passes.
- Packaged receiver is `com.srm.manager.ui.ShortcutPinReceiver` with
  `exported=false`. Native library hashes in the APK match the built files.

R8 optional-dependency rules:

- The four narrow `-dontwarn` rules stay for optional zstd/XZ references of
  commons-compress. R8 usage shows optional `ZstdCompressorInputStream`,
  `XZCompressorOutputStream` and `ZipFile.createZstdInputStream` were removed;
  `ZipFile`, `BZip2CompressorInputStream`, `PackageReview`, `ShortcutContract`
  and `ManagerShortcutsKt` remain. `XzDecoder` is pure Kotlin for OTA payloads;
  no reachable zstd path was found.

## 4. Checks and failures

| Check | Result | Evidence / limit |
| --- | --- | --- |
| Host unit tests, debug | 323 tests, 52 suites, 0 failures, 0 errors, 0 skipped | Final command; XML in `build/app/test-results/testDebugUnitTest` |
| Host lint, debug | 0 errors, 36 warnings, 8 hints (44 total) | `lint-results-debug-pass11.xml/.txt` |
| Release Kotlin compile, `:verifyS20Payload` | Pass | Final command log |
| Optimized release build | Pass after manifest fix | 4,223,595 bytes, hash above |
| Native C integration, `make -C srm test-c` | Pass | WSL output observed `integration ok`, `MAKE=0`; WSL `/tmp` log was lost in reset, so C case counts were not re-tallied in pass 11 |
| APK metadata/signature/zip | Pass | aapt2, apksigner, zipalign, SHA-256, ZIP lib hashes |

Failures fixed in this pass:

1. Compile errors after initial edits: internal types exposed by public shortcut
   API; `PackageReview` `when` syntax.
2. `PackageReviewTest` archive-name expectation and version/edited-cache/audit
   duplicate test logic.
3. Clean WSL build stalled under host memory pressure (8 GB host, about 3.8 GB
   WSL, default 3 GB Gradle heap). After runner/WSL restart, the 1.7 GB heap,
   `--max-workers=2`, `CARGO_BUILD_JOBS=1` build completed.
4. Lint error `MissingClass` for the manifest receiver name; fixed with the
   fully qualified class name, rebuilt and rechecked.
5. `srm` binary log from Windows `make` was not copied to WSL, so the recorded
   `integration ok`/`MAKE=0` output could not be re-read after WSL restart.

Lint delta reconciliation:

- Pass 10: 41 warnings, 8 hints (32 `UseKtx`, 4 `GradleDependency`,
  2 `NewerVersionAvailable`, 1 `UnusedResources`, 1 `SetJavaScriptEnabled`,
  1 `ApplySharedPref`).
- Pass 11: 36 warnings, 8 hints (32 `UseKtx`, 2 `ApplySharedPref`,
  1 `UnusedResources`, 1 `SetJavaScriptEnabled`). `ApplySharedPref` adds
  `DecisionJournal.kt:164` (intentional synchronous commit before dispatch keeps
  the second on `PhantomSuApp.kt:424`). `UseKtx` is unchanged at 32. The
  4 `GradleDependency` and 2 `NewerVersionAvailable` warnings are absent because
  this WSL lint run is `--offline`; they are not code removals.
- Pass-9→pass-10 `UseKtx` reconciliation (measured earlier): seven new
  `UseKtx` findings in `DecisionJournal.kt` (1), `TemplateRefresh.kt` (2) and
  `UpdatePreferences.kt` (4); one older finding disappeared when the About
  screen preference write moved from `ManagerApp.kt` to `UpdatePreferences`;
  net +6.

Not verified / blocked:

- No Compose UI, instrumentation or screenshot tests: `ui-test-junit4` and
  `ui-test-manifest` are not in the offline cache, no network. No AVD; emulator
  cannot run the arm64-only APK. No spare device; primary build 37 must not be
  changed.
- Optimized APK runtime paths (valid ZIP, unsupported/corrupt/cancelled review,
  shortcut intents, review UI, lock, TalkBack, large text, reduced motion,
  AMOLED/dynamic color, Chinese) were not exercised on a device or emulator.
  Host tests cover the pure logic; R8 mapping/usage and APK checks cover the
  artifact only.
- Isolated upgrade from build 37 to build 38 was not run. The candidate debug
  signer now matches installed build 37, but no isolated device or emulator was
  available. No public release was published.
- Provider metadata recovery gap and failed provider rollback remain unverified.
  Incident grant at 03:14:52Z stays unresolved; revoke is separate; backend lacks
  an operation ID, so a new ID cannot identify the old actor.
- CI run `50754211957` only covers `b844628`; pass-10/11 workflow changes are
  uncommitted and unrun. No CI run for this tree.
- Production signing/keystore/certificate continuity is absent. Candidate is a
  debug-signed, optimized, nonproduction test artifact and must stay internal.

## 5. Verdicts

- **Target-mode functional equivalence: partial.** Shortcuts, shared package
  review, consent journal blocking and recovery/audit coverage improved and pass
  host tests, plus a clean native debug-signed candidate exists. Real-device
  runtime, Compose/TalkBack/accessibility checks, isolated upgrade, soft restart,
  provider recovery parity and historical incident attribution remain open.
- **Distribution readiness: not ready (keep internal).** No production signer,
  no device-validated candidate, no executed CI for this tree, open provider
  metadata recovery gap and open incident attribution.

First incomplete ordinary-user step: install/upgrade the candidate on an
isolated test phone with a secure lock screen, then exercise first launch,
shortcut/review consent, package review, and backup recovery. This was not run
because the primary SM-G986U1 at build 37 must stay unchanged and no spare
device/emulator is available.

## 6. Revisions and tree

- HEAD unchanged: `b844628741f381ed2271c0e4ac21cd0eda824eb7`; branch
  `Release-Candidate`; 38 commits; no commit/push.
- Final tree digests (after all pass-11 source, test and doc edits):
  `git diff` SHA-256 `0a5bcc14186c51224a104112a980ac9ca86961ffde56f0115ece17881a12bdb9`;
  `git status --porcelain` SHA-256
  `b5de7941f0713da0a63793b860d5ab056932f7b342a0760ce17b1a99207b1b57`;
  inventory 62 paths (41 modified tracked files, 21 untracked files).
- New source/tests: `ManagerShortcuts.kt`, `ShortcutUi.kt`, `PackageReview.kt`,
  `PackageReviewDialog.kt`, `ManagerShortcutsTest.kt`, `PackageReviewTest.kt`,
  `ConsentObservabilityTest.kt`.
- Modified source/tests: `ManagerController.kt`, `MainActivity.kt`,
  `PhantomSuApp.kt`, `AndroidManifest.xml`, `ManagerApp.kt`,
  `RepositoryScreen.kt`, `DecisionJournal.kt`, `ConsentReviewDialog.kt`,
  `BackupRecoveryTest.kt`, `ModuleCatalogTest.kt`, `AuditViewTest.kt`.
- Docs/evidence updated: this file, pass-11 lint/check/build logs,
  `README.md`, `README_ZH.md`, `BUILD-CHECKPOINT.md`, `CHANGELOG.md`,
  `KNOWN_ISSUES.md`, `docs/PARITY_MATRIX.md`,
  `docs/DEVICE_VALIDATION_CHECKLIST.md`, `RECOVERY.md`, `SECURITY.md`,
  `SUPPORTED_DEVICES.md`.

## 7. Evidence matrix (capability, previous, change, artifact, test, result, limitation)

| Capability | Previous | Change | Artifact | Test | Result | Limitation |
| --- | --- | --- | --- | --- | --- | --- |
| Clean testable candidate | Pass-10 host smoke built on Windows; Android/publication checks skipped | Clean WSL WSL/native release build with NDK 27.2, R8, `verifyS20Payload`, full checks | `PhantomSU-v0.1(38)-arm64-v8a-release.apk`, 4,223,595 B, SHA-256 `394d4938...`, debug signer `c5228023...` | `checks-pass11.log`; verification commands | pass build | Debug signer only; not device-tested; production signing blocked |
| Manager shortcuts | Not present | Contract, availability recheck, review dialog, pin receiver, create/review UI | Current tree; candidate APK manifest receiver `exported=false` | `ManagerShortcutsTest` (6); compile; APK manifest check | host pass | Pin launcher/live intent runtime not exercised on device/emulator |
| Shared package review | Separate/partial local and catalog checks | Shared analyzer/dialog, ZIP/module.prop/digest/provenance/version checks, explicit confirm and cancel cleanup | Current tree; candidate APK | `PackageReviewTest` (6); existing catalog tests; R8 mapping | host pass | Optimized APK runtime ZIP paths not exercised; UI not tested |
| Consent journal/observability | Synchronous double-tap lock; journal wrote after dispatch risk | Sync commit before dispatch, record failure blocks call, first-callback settlement, duplicate guard, journal update failure report | Current tree | `ConsentObservabilityTest` (4); existing consent tests | host pass | No Compose UI test; provider failure/refresh unverified |
| Recovery/audit/catalog tests | Pass-10 recovery/audit/catalog coverage | Added interruption/failed clear/retry and duplicate/unknown cases | Current tree | 323 tests / 52 suites, 0 failed | host pass | Provider metadata recovery gap open; no device runtime |
| Lint | 41 warnings, 8 hints; 4 dependency/2 version warnings | Rechecked offline; fixed manifest `MissingClass`; new `ApplySharedPref` justified | `lint-results-debug-pass11.xml/.txt` | `:app:lintDebug` | pass 0 errors / 36 warnings / 8 hints | Online dependency warnings not reevaluated offline |
| Device/upgrade | Device baseline build 37; pass-10 not installed | No device change; candidate signer matches build 37 debug signer | Installed build 37 `0078f14c...` unchanged | No device command | not run | No spare device/AVD; primary must not change; upgrade blocked |
| Release distribution | Debug-signed smoke; no production key | Candidate remains debug-signed; CI workflows unrun | Candidate APK; CI run `50754211957` (old HEAD only) | Metadata/signature checks | not ready | Production keystore, live update, CI run for tree, provider recovery, incident attribution open |
