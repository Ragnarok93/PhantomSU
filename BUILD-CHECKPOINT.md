# Build history

These records describe earlier test builds. See the [release checklist](docs/development/pass39-release-acceptance.md) for the latest recorded acceptance results.

## Pass 32 · Internal test source and device baseline

[Manager source 9e4d98b](https://github.com/Ragnarok93/PhantomSU/commit/9e4d98b98d93ab5428f6984e20147e47dafe5cfc) includes the diagnostics privacy change and the final label. [Pass 32 findings](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass32.md) record the GitHub results. The following documentation revision does not identify a new phone installation.

| Evidence | Revision or build | Limit |
| --- | --- | --- |
| Last phone inventory | [Build 45](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass27.md), SHA-256 `889dc2b640ccf2ae7318c8cba4e6b568c241cd8c80e7f722441d4ac6fd672477` | Older host, debug test activity absent. |
| Lock changes | [14a6f23](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass31.md) | 403 host tests, 62 suites. The later evidence revision failed a separate host integration timing check. |
| Diagnostics | [9e4d98b](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass32.md) | Current source. Physical acceptance pending. |

See [known issues](KNOWN_ISSUES.md) for the release gates. Earlier notes below apply to the revisions recorded in them.

## Pass 29 checkpoint (2026-12-23, source `3d119f1`, docs/evidence follow-up)

- **Revision:** branch `Release-Candidate`; started from pushed `6369e3c` after fast-forward from `9191cf2`, clean tree; source commit `3d119f1f2fb81acbb3a30a3b93e783fea8283947`; docs/evidence commit follows and final local/tracking/live remote SHAs are reported in the delivery note. No reset or force-push; installed Manager preserved.
- **Host checks on `3d119f1`:** WSL Ubuntu 24.04, JDK 21, Gradle 9.7.1, SDK platform 37.2, build-tools 36.0.0. Baseline on `6369e3c`: 381 tests in 59 suites, lint 0 errors / 70 warnings / 9 hints. Final `:app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin` BUILD SUCCESSFUL in 7m36s (53 tasks); 388 tests in 60 suites, 0 failures/errors/skips; current report checker PASS (default profile; 60 files/60 suites/388 tests; all 31 required pass-27 methods once); lint 0 errors / 70 warnings / 9 hints with zero rule/message delta against the same-environment baseline. Both Python suites pass in WSL (16 and 5 tests).
- **Source/test changes:** new `BackupScreenLifecycleTest` uses `ActivityScenario` activity recreation (not composable removal or process death) during a pending export result and during blocked provider write; added `BackupScreenTest` cancellation/write-failure, same-count repository stale preview with Chinese localization and source-only re-import, and large-font English/Chinese empty/stale states. `.gitattributes` enforces LF for `*.sh` so the WSL runner simulation works on a Windows checkout. Backup schema, exclusions, selective restore, cancellation and cleanup unchanged; no real settings, credentials, modules or native backend touched.
- **Device / pair:** No phone command, install, data clear, key, launcher or settings change. First missing input: authorized current-source debuggable Manager host APK and matching test APK. Installed build 45 remains `889dc2b640ccf2ae7318c8cba4e6b568c241cd8c80e7f722441d4ac6fd672477`, signer `c5228023…b8ae`, version 45, not debuggable, no debug test activity; pass-27 test APK is from older source `aa1ea32`. `RUN_APPROVED_UI_TESTS` and target/pair variables remain unset; no instrumentation or preflight replay.
- **Open gates:** authorized exact-pair reversible instrumentation plan, real Samsung launcher, TalkBack, secure-lock authentication, rotation, physical 2.0 font and physical process loss on disposable data; production signing/upgrade continuity, provider recovery, directory migration and historical grant attribution. Candidate remains internal; no release published.
- **Evidence:** [`rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass29.md`](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass29.md) and sanitized baseline/final reports under `pass29/`.

## Pass 27 checkpoint (2026-12-23, source `aa1ea32`, docs/evidence follow-up)

- **Revision:** branch `Release-Candidate`, source commit `aa1ea32fc92d688a541703761400f9f5cd1bfd97` (`git rev-list --count` = 54); docs/evidence commit follows and final local/tracking/live remote SHAs are reported in the delivery note. Started from pushed `9a31ed7` after safe fast-forward from `7aa4c86`; no reset/force-push. Tree clean before pass-27 edits; only the new `pass27` evidence and docs changed after the source commit.
- **Host checks on `aa1ea32`:** WSL Ubuntu 24.04, JDK 21, Gradle 9.7.1, SDK platform 37.2, build-tools 36.0.0. `:app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin :app:assembleDebugAndroidTest` BUILD SUCCESSFUL in 8m42s (91 tasks). 378 tests in 59 suites, 0 failures/errors/skips; report checker PASS; Python checker 13 tests OK; lint 0 errors / 70 warnings / 9 hints (baseline on `9a31ed7`: 365/58, 0 failures, 71 warnings / 9 hints; one `UseKtx` removed in `AppearancePreferences`). New `BackupScreenTest` has 13 Robolectric API 33 tests.
- **Source changes:** serialized background backup recovery/import/export/restore with injectable IO dispatcher and Mutex, progress and busy action gates, fresh import snapshots/previews, cancellation before commit, no success toast on failure, shared recovery outcome mapping with PENDING, aligned Chinese notices, error semantics/color, appearance revision StateFlow refreshing host theme/language/navigation, synchronized `SettingsBackup.current`, extended `PhantomSU-Device-Preflight.py`. Backup schema unchanged; no new exported data.
- **Android test pair:** compiled from `aa1ea32`; `PhantomSU-v0.1(54)-debug-androidTest.apk`, 1,128,107 bytes, SHA-256 `207256c51893bae98bfcb14f1c736df7d130f9939d367ff2c67f41407e0550bd`, package `com.phantomsu.app.test`, target `com.phantomsu.app`, runner `androidx.test.runner.AndroidJUnitRunner`, debug variant, debuggable true, minSdk 31 / targetSdk 37, signer `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae`. Both `ShortcutDialogInstrumentedTest` methods present in DEX. Current debug merged manifest is package `com.phantomsu.app`, versionCode 54, debuggable true with `androidx.activity.ComponentActivity`; full debug host APK was not built locally.
- **Phone preflight (read-only):** SM-G986U1 Android 13 API 33 user 0 arm64-v8a. Installed Manager build 45 is 4,406,991 bytes, SHA-256 `889dc2b640ccf2ae7318c8cba4e6b568c241cd8c80e7f722441d4ac6fd672477`, signer `c5228023…b8ae`, release-or-internal, not debuggable, no debug test activity, version 45 vs expected 54. Test APK signer matches but version/debug/activity mismatch makes preflight result 1; signer alone is insufficient. CI build 52 signer `4434511a…8b62` cannot update build 45. No phone mutation, installation, data clear or instrumentation run; no new key/credential handling.
- **Open gates:** authorized current-source debuggable host+test pair with debug test activity and reversible exact-pair plan for instrumentation; real Samsung launcher, TalkBack, visual/translated layouts at 2.0 both orientations, secure-lock authentication, process-death on disposable data; production signing/upgrade continuity, provider metadata recovery, directory migration (`0737` on phone vs `0770`/GID 2000 source) and historical grant attribution. Primary phone credentials unchanged; candidate stays internal; no release published.
- **Evidence:** [`rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass27.md`](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass27.md) and sanitized baseline/final reports under `pass27/`. CI links and results are recorded in the findings.

## Twentieth-pass checkpoint (2026-12-23, base `4b011e5`, uncommitted working tree)

- **Revision:** HEAD `4b011e5ad189ea18f6f176f76b710a86f9d4a48b`, branch `Release-Candidate`, tracking `origin/Release-Candidate` at the same SHA. No commit/push.
- **Working tree:** 11 tracked edits + 10 untracked files (passes 17-19 plus pass-20 regression). `git diff --check` clean.
- **Clean-copy verification:** disposable source copy (no build outputs) reproduces 57 suites / 356 tests, 0 failures, 0 errors, 0 skips (was 355; +1 regression). Lint 0 errors, 69 warnings, 9 hints. `:app:compileReleaseKotlin` BUILD SUCCESSFUL. Full assemble still blocked by missing NDK/Rust.
- **Compose regression:** `ShortcutRetryComposeTest.lateCallbackForDismissedAttemptDoesNotAffectReopenedAttempt` added and passes.
- **CI:** aggregate logic reviewed against local truth table; fixture absent on `main`; runner verification blocked on authorization. No dispatch performed.
- **Android journey:** blocked (no API 33 image, no adb, no AVD, no device authorization). Robolectric API 33 only.
- **Release gates still open:** production signing, directory migration, provider recovery/rollback, consent attribution, TalkBack/secure-lock, translated layouts, interrupted restore, native rebuild.
- **Candidate stays internal.**

## Eleventh-pass checkpoint (2026-12-21, base `b844628`, uncommitted working tree)

- **Revision:** HEAD `b844628741f381ed2271c0e4ac21cd0eda824eb7`, branch
  `Release-Candidate`, 38 commits; end is the uncommitted working tree on the
  same HEAD. No commit/push. Final tree digests are in
  `rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass11.md`.
- **Installed device artifact unchanged:** build 37 debug APK
  `0078f14c2677e9108e66ff3c970663ae1880b4cfcb8815c84b504b5e88d80c7e`
  (26,397,442 bytes). No device command, install or device state change in pass
  11. The installed debug signer is `c5228023...`.
- **Candidate artifact:** `build/app/outputs/apk/release/PhantomSU-v0.1(38)-arm64-v8a-release.apk`,
  4,223,595 bytes, SHA-256
  `394d49388c1cddb9bac0433bf77785add9c6e978ab97cb3f19d79575ebc0d098`,
  package `com.phantomsu.app`, versionCode 38, versionName 0.1, targetSdk 37,
  arm64-v8a only, v2 debug signature `c5228023...`, zipalign valid. This is a
  nonproduction test artifact, not installed and not distributable.
- **Clean native build:** WSL Ubuntu 24.04, JDK 21.0.13.1, Gradle 9.7.1, AGP
  9.1.0, Kotlin 2.4.20, SDK platform 37.2, NDK 27.2.12479018, rustc/cargo
  1.99.1. `clean :app:assembleRelease -PallowDebugSignedRelease=true --offline
  --no-daemon --max-workers=2 -Dorg.gradle.jvmargs="-Xmx1700m
  -XX:MaxMetaspaceSize=768m"` with `CARGO_BUILD_JOBS=1`: BUILD SUCCESSFUL in
  10m 12s, 57 tasks (`build-release-pass11.log`). AGP warns `CXX1104` (expects
  NDK 28.2.13676358; local 27.2 used). Initial WSL build stalled under memory
  pressure and needed WSL reset and reduced heap.
- **Final checks:** `:app:assembleRelease :app:testDebugUnitTest :app:lintDebug
  :app:compileReleaseKotlin :verifyS20Payload` after fixing the manifest
  receiver name: BUILD SUCCESSFUL in 11m 50s, 97 tasks, exit 0
  (`checks-pass11.log`). 323 tests in 52 suites, 0 failures; lint 0 errors,
  36 warnings, 8 hints. Host `make -C srm test-c` passed in WSL (`integration
  ok`, `MAKE=0`); count log was lost in WSL reset.
- **Native hashes:** rebuilt `libghostlock.so`
  `cdae7ce8af563cdbf630e29dbd187df3d4d06cdbf6a79d8e5ce24dd0cb9ca658`;
  rebuilt `libextract.so`
  `4de93fdc3de6f71cc657f3cc63e122fede01cc8349e85a9b0ea9b27256447be4`;
  supplied prebuilt `libghostlock_s20.so`
  `7bea6a61fd3bbbd0c75ee994661690952201ab7e89b0b703b115787578061a6e`.
  `liba55_root_client`, `liba59_server`, `libhybrid_exp32`, `libperf_target`
  come from ignored prebuilts.
- **R8:** four narrow zstd/xz `-dontwarn` rules remain. R8 usage removed
  optional zstd/XZ classes and `ZipFile.createZstdInputStream`; reachable
  `ZipFile`, BZip2, `PackageReview`, `ShortcutContract` remain. No optimized APK
  runtime ZIP test was possible.
- **Remaining blockers:** production signing; no isolated device/AVD for
  upgrade or runtime tests (arm64 APK cannot run on available x86_64 emulator;
  primary must stay untouched); no Compose UI test deps offline;
  provider metadata recovery gap; 03:14:52Z incident attribution; CI run
  `50754211957` covers only `b844628`.

## Tenth-pass checkpoint (2026-12-21, base `b844628`, uncommitted working tree, historical)

- **Start/end revision:** start `b844628741f381ed2271c0e4ac21cd0eda824eb7`
  (`Release-Candidate`, git rev-list count 38); end is uncommitted working tree
  on the same HEAD. No commit/push.
- **Installed device artifact unchanged:** pass-8/9 build 37 debug APK
  `0078f14c2677e9108e66ff3c970663ae1880b4cfcb8815c84b504b5e88d80c7e`
  (26,397,442 bytes). No new device install, device state change or screenshot
  in this pass; all tenth-pass Manager/runtime claims are host-tested only.
- **Toolchain inventory:** Windows host JDK 21 and Gradle 9.7.1, Android SDK
  `C:/Users/Admin/AppData/Local/Android/Sdk`, build-tools 36.1.0; no Windows
  NDK/Rust for a clean native rebuild. WSL Ubuntu-24.04 has `make`, `gcc`,
  `libsepol`/zlib host deps and ran `make -C srm test-c`. `local.properties` was
  temporarily set to an escaped Windows SDK path for Gradle/lint and then
  restored to `/home/ubuntu/Android/Sdk` with
  `ndk.dir=/home/ubuntu/Android/Sdk/ndk/27.2.12479018`.
- **Checked-in prebuilts/external requirements:** `srm/prebuilt/android/`
  binaries are gated by `srm/prebuilt/android/SHA256SUMS` during
  `prepareSrmHarnessAssets`; `libghostlock_s20.so` is gated by
  `verifyS20Payload` (SHA-256
  `7bea6a61fd3bbbd0c75ee994661690952201ab7e89b0b703b115787578061a6e`). External
  ignored native helpers (`liba59_server.so`, `liba55_root_client.so`,
  `libperf_target.so`, `libhybrid_exp32.so`) and the device GhostLock chain
  remain external requirements; a checksum pass does not prove native
  rebuildability. `commons-compress:1.28.0` is the only code dependency added
  this pass (Manager uses `ZipFile` and BZip2; OTA XZ uses pure-Kotlin
  `XzDecoder`).
- **R8 reproduction/fix:** with Gradle lint-model dependency on
  `prepareSrmHarnessAssets` fixed for `generateReleaseLintVitalReportModel` and
  `lintVitalAnalyzeRelease`, `:app:assembleRelease` reached R8 and failed on
  missing optional `com.github.luben.zstd.ZstdInputStream` and
  `org.tukaani.xz.{MemoryLimitException,SingleXZInputStream,XZInputStream}`
  referenced only by `commons-compress` zstd/xz decompressor paths. Added four
  narrow `-dontwarn` rules in `app/proguard-rules.pro`; shrinking and resource
  optimization were not disabled. Rerun BUILD SUCCESSFUL in 6m4s (52 tasks).
- **Host release smoke artifact (not distributable):**
  `build/app/outputs/apk/release/PhantomSU-v0.1(38)-arm64-v8a-release.apk`,
  4,204,259 bytes, SHA-256
  `b691d333511a7903eebbd21757338985e5f0ad78c4902b00bad6d5aba29b1a65`,
  package `com.phantomsu.app`, versionName `0.1`, versionCode `38`, targetSdk
  37, native-code `arm64-v8a`. `unzip -tq` clean; apksigner verified APK
  Signature Scheme v2, one signer `CN=Android Debug, O=Android, C=US`, cert
  SHA-256 `37a33801970045a8ca87ef8db58f5c16979ceffcf9a606840a45218697fbec2f`.
  Built with `-PallowDebugSignedRelease=true`, native tasks
  (`buildGhostlockNative`, `buildGhostlockExtract`,
  `prepareGhostlockJniLibs`, `prepareGhostlockExtractJniLibs`,
  `verifyS20Payload`) excluded and `ANDROID_NDK_HOME=C:/temp/fake-ndk` only to
  satisfy configuration-time NDK path resolution. It packages checked-in
  prebuilt jniLibs, is not production-signed, differs from the device debug
  signer `c5228023...`, and was not installed. Release archive validation,
  serialization, WebUI, navigation and update checks on the shrunk APK were not
  run on device.
- **Final required host checks:** host `make -C srm test-c` passed via WSL
  (`test_srm` 165, `test_ksud` 67, `test_selinux_stage` 100, `test_bpf_diag`
  29, `test_zygisk` 171, policy and integration all passed). Gradle
  `:app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin :verifyS20Payload`
  BUILD SUCCESSFUL in 4m11s (54 tasks): **302 tests in 49 suites**, 0
  failures/errors/skipped; lint **0 errors, 41 warnings, 8 hints**; payload
  check passed. Native tasks were excluded on Windows and `ANDROID_NDK_HOME`
  pointed to an empty placeholder for configuration only. Lint initially
  failed once on unescaped Windows `local.properties` (`PropertyEscape`), then
  passed with escaped `sdk.dir=C\:/Users/...`; no code error was suppressed.
- **Planar/UI smoke not run:** no Compose/instrumentation tests configured;
  no emulator/secondary device; no production signing credentials; no new
  screenshots. Existing prior-pass screenshots remain under
  `rootmgr/evidence/phantom/psu-rc-2026-12-21/` (e.g. `54-picker-termux-review.png`,
  `95-termux-su-domain-final.png`, matrix captures, transcripts `95`-`98`).
- **CI:** `.github/workflows/build.yml` now also runs non-release Manager
  checks/reports on `Release-Candidate` pushes and stages the canonical
  `PhantomSU-arm64-v8a-release.apk` only for release-signed main builds;
  `.github/workflows/manager-checks.yml` adds a clearly labeled debug-signed
  optimized smoke job. No CI run was triggered or monitored because nothing
  was committed or pushed.
- **Remaining blockers:** production signing/certificate continuity, clean
  native NDK/Rust rebuild, Manager lock runtime, provider metadata loss and
  autonomous provider recovery, live GitHub update download/installer handoff,
  backend operation-ID correlation for 03:14:52Z incident, applied-profile
  equivalence, Compose/instrumentation, and device retest of the shrunk/tenth
  tree. Evidence `rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass10.md`.

## Ninth-pass verification note (2026-12-21, same artifact)

- **No rebuild:** the pass-8 artifact remains installed and deployed
  (`0078f14c2677e9108e66ff3c970663ae1880b4cfcb8815c84b504b5e88d80c7e`, 26,397,442
  bytes; `srmd` `14e2cf7a...`).
- **Metamount stage verified:** ran production `boot_hook.sh metamount` with an
  isolated probe metamodule under `/data/local/tmp/psu-meta-adb`, through the
  same `su_exec` + exec-shim wrapper as `run_boot_stage()`. In both zygote
  namespaces (`pid=15748`, `pid=15749`), `STAGE_BEGIN`, `META_PROBE` and child
  reported `uid=0 ctx=u:r:su:s0`; `META_RESULT ok=2 failed=0`; root marker
  `0:0`. `srm jailbreak status` showed `overlay=on app_su=on
  jailbreak=active`.
- **Unchanged state:** `policy.conf` `56dfe6a8...` with same three rules;
  `policy_sha=saved_sha=adc10cc7...`; no grants, `Enforcing`, boot ID
  `93199902-...` unchanged. Probe files removed; six original modules remain.
  Evidence `FINDINGS-pass9.md`, transcript `98`.
- Host/Gradle checks are unchanged from pass 8 (no code change): `make test-c`
  passed; 283 tests in 47 suites, lint 0 errors/35 warnings/8 hints,
  `:verifyS20Payload` passed.

## Eighth-pass checkpoint (2026-12-21, base `4c8d435`)

- **Decision:** boot-stage module scripts should use permissive
  `u:r:su:s0`, matching KernelSU-Next boot stages (`exec u:r:su:s0 root --
  /data/adb/ksud ...`). Setup-only `prepare` stays in `u:r:shell:s0` so it
  works before policy activation.
- **Final eighth-pass artifact (installed on SM-G986U1):** debug APK
  `PhantomSU-v0.1(37)-arm64-v8a-debug.apk`, 26,397,442 bytes, sha256
  `0078f14c2677e9108e66ff3c970663ae1880b4cfcb8815c84b504b5e88d80c7e`; installed
  APK digest matches. Packaged and deployed payload hashes: `srmd`
  `14e2cf7a74c7c84c7f5c63ea6c875d7685d48d2d80f8a6d31423b7ff44125991`,
  `libjailbreak.so` `9d2148e1...`, `su` `b1a6aaf0...`, `busybox` `c8526f58...`.
- **Change:** `run_boot_stage()` uses `spawn_capture_ex(..., as_su=1)` for
  `late-load`, `metamount`, `post-mount`, `service` and `boot-completed`;
  `prepare` and admin `srm` shells stay `u:r:shell:s0`.
- **Device result:** `srmd` startup prepare logged `uid=0
  ctx=u:r:shell:s0` and `BOOT_HOOK rc=0`. Isolated probe module through
  production `boot_hook.sh` stages printed `STAGE_BEGIN`, `BOOT_SCRIPT` parent
  and child as `uid=0 ctx=u:r:su:s0` for all four script stages; root marker
  was `0:0`. Real modules were not rerun (`jailbreak activate` not invoked).
  Policy `56dfe6a8...` and `policy_sha=saved_sha=adc10cc7...` unchanged; no
  grants, no reboot. Probe files removed; six original modules remain.
  Evidence `FINDINGS-pass8.md`, transcript `97`.
- **Automated verification:** host `make test-c` passed (`test_srm` 165,
  `test_ksud` 67, `test_selinux_stage` 100, `test_bpf_diag` 29, `test_zygisk`
  171, policy and integration passed). Final Gradle check `BUILD SUCCESSFUL`
  (4m26s, exit 0): **283 tests in 47 suites**, 0 failures/errors/skipped;
  lint **0 errors, 35 warnings, 8 hints**; `:verifyS20Payload` passed.
- **Device state:** `srmd` PID 18574, TCP port 40821; SELinux `Enforcing`;
  boot ID unchanged; overlay `on`, `app_su=on`, `jailbreak=active
  policy=modified`.
- **Still open:** SRM module install must preserve `module.prop.orig` for Zygisk
  Next; Zygisk supervisor reattach host-tested only; historical 03:14:52Z grant
  attribution; production signing, clean native rebuild, R8 zstd/xz, Manager lock
  runtime, clean-install onboarding and wider workflows.

## Seventh-pass checkpoint (2026-12-21, base `4c8d435`)

- **Final seventh-pass artifact (installed on SM-G986U1):** debug APK
  `PhantomSU-v0.1(37)-arm64-v8a-debug.apk`, 26,397,440 bytes, sha256
  `915a16b91df26d0be9b9b80d93a19ad21050dac0450a9ca8a62344a87bfbf2d3`; installed
  APK digest matches. Packaged and deployed payload hashes: `srmd`
  `e51bdb8b0538b4693599c6d31fded071d5147ad583b80cc1861dc02cf33ffa3a`,
  `libjailbreak.so` `9d2148e1...`, `su` `b1a6aaf0...`, `busybox` `09e3d616...`.
- **Module action context:** `srmd.c` adds `spawn_capture_ex(..., as_su)`;
  `run_boot_action()` uses `as_su=1` so on-demand `action.sh` runs through
  `JB_OP=su_exec` in permissive `u:r:su:s0`. Other boot stages and admin `srm`
  shells stay in `u:r:shell:s0`.
- **Real device result:** temporary probe module action with the packaged
  `srmd` printed `STAGE_BEGIN stage=action ... ctx=u:r:su:s0`,
  `ACTION_PARENT uid=0 ctx=u:r:su:s0`, `ACTION_CHILD ctx=u:r:su:s0`, created a
  `0:0` file and exited `rc=0`. Grants and policy unchanged: `policy.conf`
  SHA-256 `56dfe6a8...` before/after/after-cleanup, same three rules,
  `policy_sha=saved_sha=adc10cc7...`; no grant operation in audit. Probe module
  and test files removed; six original modules remain. Evidence
  `FINDINGS-pass7.md`, transcript `96`.
- **Automated verification:** host `make test-c` passed (`test_srm` 165,
  `test_ksud` 67, `test_selinux_stage` 100, `test_bpf_diag` 29, `test_zygisk`
  171, policy and integration passed). Final Gradle check `BUILD SUCCESSFUL`
  (4m19s, exit 0): **283 tests in 47 suites**, 0 failures/errors/skipped;
  lint **0 errors, 35 warnings, 8 hints**; `:verifyS20Payload` passed.
- **Device state:** `srmd` PID 11112, TCP port 59101; SELinux `Enforcing`;
  boot ID unchanged; overlay `on`, `app_su=on`, `jailbreak=active
  policy=modified`.
- **Still open:** SRM module install must preserve `module.prop.orig` for Zygisk
  Next; Zygisk supervisor reattach host-tested only; historical 03:14:52Z grant
  attribution; production signing, clean native rebuild, R8 zstd/xz, Manager lock
  runtime, clean-install onboarding and wider workflows.

## Sixth-pass checkpoint (2026-12-21, base `4c8d435`)

- **Final sixth-pass artifact (installed on SM-G986U1):** debug APK
  `PhantomSU-v0.1(37)-arm64-v8a-debug.apk`, 26,397,440 bytes, sha256
  `847b24b2c8f03afbf90e7aad7503c9a4d9dbeda18f41d5c09d0672aced944ca7`; installed
  APK digest matches. Packaged and deployed payload hashes: `srmd`
  `a5ee7139e0d0b687ab6c2a440d8a21af5ba2a388644d356667452be16a3d3c05`,
  `libjailbreak.so`
  `9d2148e18fa8ce76ead409bba36698dd0b7425109208eafdc0ad4472e13030af`,
  `su` `b1a6aaf0...`, `srm` `41a11958...`, `busybox` `792d0dff...`.
- **App-facing `su` context:** `jailbreak_helper.c` adds `JB_OP=su_exec`
  (setcon to `u:r:su:s0` with `adbd` fallback, verify attr/current, exec
  `/system/bin/sh -c JB_CMD`); `srmd.c` wraps only app-facing `su` session
  shells through `/system/bin/true` with `LD_PRELOAD=libjailbreak.so` and
  `JB_QUIET=1`. Boot, module-action and admin `srm` shells stay in
  `u:r:shell:s0`. Live policy already marks `su` permissive (bit 1420); policy
  and rules unchanged.
- **Real Termux result:** `su cat /proc/self/attr/current` -> `u:r:su:s0`;
  `su -c id` -> `uid=0(root) gid=0(root) groups=0(root),3009(readproc)
  context=u:r:su:s0`. Script run as root printed parent and child
  `ctx=u:r:su:s0`, created a `0:0` file, and listed modules. Output stayed
  clean; audit showed shell allow and normal session close. Evidence
  `FINDINGS-pass6.md`, screenshots `93`-`95`, transcript `95`.
- **Automated verification:** host `make test-c` passed (`test_srm` 165,
  `test_ksud` 67, `test_selinux_stage` 100, `test_bpf_diag` 29, `test_zygisk`
  171, policy and integration passed). Final Gradle check `BUILD SUCCESSFUL`
  (6m3s, exit 0): **283 tests in 47 suites**, 0 failures/errors/skipped;
  lint **0 errors, 35 warnings, 8 hints**; `:verifyS20Payload` passed.
- **Device state:** `srmd` PID 5297, TCP port 59313; policy unchanged (SHA-256
  `adc10cc7...`); SELinux `Enforcing`; boot ID unchanged; Termux allow rule
  unchanged. Temporary device test files cleaned.
- **Still open:** SRM module install must preserve `module.prop.orig` for Zygisk
  Next; Zygisk supervisor reattach host-tested only; historical 03:14:52Z grant
  attribution; production signing, clean native rebuild, R8 zstd/xz, Manager lock
  runtime, clean-install onboarding and wider workflows.

## Fifth-pass checkpoint (2026-12-21, base `4c8d435`)

- **Final fifth-pass artifact (installed on SM-G986U1):** debug APK
  `PhantomSU-v0.1(37)-arm64-v8a-debug.apk`, 26,397,441 bytes, sha256
  `35ba8858739e491e9eb81cfbcca2549fe192e9d5e04328d38adb24b4f91c7690`; installed
  APK digest matches. Packaged `assets/srm/srmd` sha256
  `ac0216a8b3d3023d1c462e04ab5b13a72cf9d6de7f27e4f31adff59fccef97ad`, `srm`
  `41a11958...`, `su` `b1a6aaf0...`, `libjailbreak.so` `bdb2f354...`;
  deployed `/data/local/tmp/srm/` hashes match packaged files. Built with WSL
  NDK 27.2.12479018 and Windows Gradle 9.7.1 / JDK 21; `:verifyS20Payload`
  passed; `local.properties` restored.
- **Effective permissive for Termux:** `jailbreak_policy.h/.c` now requires and
  sets all concrete `untrusted_app` targetSdk domains (`untrusted_app_25`, `_27`,
  `_29`, `_30`, plus `untrusted_app`) with `shell`, `su`, `adbd`, `zygote` and
  `system_server` (10 names). `srmd.c` validates all ten; `policy-generate`
  broadens a live modified policy missing required domains; `activate`
  regenerates a stale saved policy. Host policy SHA-256 `82ecf081...`; device
  generated saved/live policy SHA-256 `adc10cc7...`. Live libsepol check:
  `JB_POLICY_CHECK result=ok ... permissive_count=10 ... 1447(untrusted_app_27)`,
  SELinux `Enforcing`, no reboot (boot ID unchanged).
- **TCP app `su` fix:** `su.c` now appends `P<pid>` to the `shell` request,
  sends plain TCP data, prints `out=` output and returns the exit code;
  `proto.c` strips trailing `P<pid>` from `shell` requests. This removed the
  `op=shell decision=deny missing_pid` failure after grant. A running Termux
  process had the old `su` in its mount namespace; force-stop/reopen loaded the
  new `su` (`b1a6aaf0...`).
- **Authorization and real Termux result:** Termux allow rule
  `uid 10414 pkg com.termux allow` written at `05:51:31Z` via supported
  root-delegation gateway (`op=grant decision=allow com.termux
  via=root-delegation`); policy now has three rules. Real Termux `su -c id` ->
  `uid=0(root) gid=0(root) groups=0(root),3009(readproc)
  context=u:r:shell:s0`; `su whoami` -> `root`; `su touch` created a root-owned
  file; `su ls /data/adb/modules` listed six modules; `su cat` read
  `policy.conf`. Evidence `FINDINGS-pass5.md`, `89`-`91` screenshots,
  `92-termux-root-final-state.txt`.
- **Automated verification:** host `make test-c` passed (`test_srm` 165,
  `test_ksud` 67, `test_selinux_stage` 100, `test_bpf_diag` 29, `test_zygisk`
  171, policy and integration passed). Final Gradle check `BUILD SUCCESSFUL`
  (5m56s, exit 0): **283 tests in 47 suites**, 0 failures/errors/skipped;
  lint **0 errors, 35 warnings, 8 hints**; `:verifyS20Payload` passed.
- **Device state:** `srmd` PID 32079, TCP port 36863, `overlay=on app_su=on`,
  `jailbreak=active policy=modified`; `zygote64` PID 15748; Termux PID 32446
  context `u:r:untrusted_app_27:s0:c158,c257,c512,c768`; boot ID unchanged;
  SELinux `Enforcing`; lock disabled. Temporary device scripts/files cleaned.
- **Still open:** SRM module install must preserve `module.prop.orig` for Zygisk
  Next; Zygisk supervisor reattach host-tested only; historical 03:14:52Z grant
  attribution; production signing, clean native rebuild, R8 zstd/xz, Manager lock
  runtime, clean-install onboarding and wider workflows. Root scripts that
  require `u:r:su:s0` (rather than permissive `u:r:shell:s0`) need a separate
  context-transition feature.

## Fourth-pass checkpoint (2026-12-21, base `4c8d435`)

- **Final fourth-pass artifact (installed on SM-G986U1):** debug APK
  `PhantomSU-v0.1(37)-arm64-v8a-debug.apk`, 26,205,432 bytes, sha256
  `4a765a48aab7595a1bfa385474a7bfb672e7ae1e5e3c1a5c4779658fc7aa367f`; installed
  APK digest matches. Packaged `assets/srm/srmd` sha256
  `21679988ac162aa057d18937670d1620885504be4c70508cf19b9d61fb95af1b`. Built with
  Windows Gradle 9.7.1 / JDK 21, existing `jniLibs`, native rebuild tasks
  excluded, `:verifyS20Payload` passed, `local.properties` restored.
- **Fixed app-facing `su` path:** `srmd.c` remounts the jailbreak overlay after
  Zygisk Next restart confirmation and when `zygote64` changes; Manager starts
  `srmd` with `--tcp 0` so app peers use loopback TCP instead of the denied
  `untrusted_app_27` unix-socket path. Host C tests passed (`make test-c`);
  `ManagerRepositoryStartTest` asserts `--tcp 0`.
- **Device verification:** after Manager cold start, `srmd` PID 11070 logged
  `ready tcp=127.0.0.1:33557`; `sock.port` is 0644. Termux `su -v` prints
  `PhantomSU su 1.0 (SRM1)`. Termux `su -c id` creates
  `op=request decision=pending com.termux id=1 timeout=10s` and then
  `op=request-timeout`, printing `su: permission request was denied or timed
  out`. Policy remains the original two rules; no Termux grant, approval or
  policy change was made. A real Termux root result was not obtained and
  Termux acceptance stays open. `86-termux-su-connect-pending.png`,
  `87-manager-tcp-start.png`.
- **Fresh Zygisk Next start verified:** `zygisk stop` moved the provider to
  `ready` (`overlay=off app_su=off`). The first fresh start failed because SRM's
  manual module install did not create `module.prop.orig`; Zygisk Next's
  `customize.sh` normally copies it. Restored the original 211-byte
  `module.prop` from the bundled ZIP and created `module.prop.orig`, then the
  fresh start succeeded: Zygote restarted from PID 22466 to 15748, start detail
  `overlay restored app_su=on`, jailbreak `overlay=on app_su=on`, audit
  `05:27:30Z op=zygisk decision=allow start`. The Zygote restart killed old
  `srmd`; restarted it with the Manager cold-start line (PID 23224, TCP port
  42571). Real Termux then printed `PhantomSU su 1.0 (SRM1)` and `su -c id`
  again reached pending request `id=1` (timeout, no grant). Policy stayed at two
  rules, boot ID unchanged, screen lock still disabled. Evidence
  `88-zygisk-fresh-start.txt`, `88-termux-su-after-zygisk-fresh-start.png`.
- **Automated verification:** `:app:testDebugUnitTest :app:lintDebug
  :app:assembleDebug :verifyS20Payload` BUILD SUCCESSFUL, exit 0; **283 tests in
  47 suites**, 0 failures/errors/skipped; lint **35 warnings, 0 errors**.
- **Device state:** boot ID, screen lock (disabled), grants and modules
  unchanged; overlay on, app-facing `su` present; historical 03:14:52Z grant
  remains unattributed.
- **Still open:** Termux compatibility acceptance (needs an authorized allow
  rule and a real Termux uid 0 result), SRM module install must preserve
  `module.prop.orig` for Zygisk Next so stop/start works without manual
  recovery, production signing, clean native rebuild, R8 zstd/xz, Manager lock
  runtime, clean-install onboarding and wider workflows.

## Third-pass checkpoint (2026-12-21, base `4c8d435`)

- **Final third-pass artifact (installed on SM-G986U1):** debug APK
  `PhantomSU-v0.1(37)-arm64-v8a-debug.apk`, 25,981,838 bytes, sha256
  `c1730d287002978bb8a1c5f0b85adf5307da24f4501ddb55637e88ee9e781efc`, signer
  `c5228023...`; installed APK digest matches. Built with Windows Gradle 9.7.1 /
  JDK 21, existing `jniLibs`, native rebuild excluded (no Windows NDK),
  `:verifyS20Payload` passed, `local.properties` restored.
- **Termux P0 remains open:** `com.termux 0.118.3` (uid 10414, shares UID with
  `com.termux.gui`) reports “No su program found on this device” before
  contacting `srmd`; device has `jailbreak overlay=off app_su=off`, no candidate
  app-facing `su` path, and policy/audit has no Termux rule or request. The
  Manager now warns about the missing app-facing `su`. Acceptance still needs a
  real Termux successful root result on the target build. The reported later
  intentional Termux authorization is not present after the 03:20:03Z revoke
  and was not reapplied.
- **Status and consent fixes:** `AuthorizationStatus.kt` separates policy from
  access outcome (`Access unverified` unless a matching recorded denial follows
  the latest decision) and adds shared-UID scope plus app-facing `su` status;
  `AuthorizationConsent.kt` validates one pending selection and rejects stale
  identity/scope changes before a single write. Details dialog layout/label was
  fixed after device review. `ManagerController` skips redundant reconnect
  self-grants; `SrmFormat` parses `app_su=on`.
- **Automated verification:** `:app:testDebugUnitTest :app:lintDebug
  :app:assembleDebug :verifyS20Payload` BUILD SUCCESSFUL, exit 0; **283 tests in
  47 suites**, 0 failures/errors/skipped; lint **35 warnings, 0 errors**. New
  tests: `AuthorizationStatusTest` (11), `AuthorizationConsentTest` (6),
  `ManagerSelfGrantTest`; picker/format suites still pass.
- **Device verification:** Superuser shows the missing app-facing `su` warning
  and separate `Allowed by policy` / `Access unverified` labels; Details dialog
  shows the same separation; shared-UID review text and `Allow for UID 10414`;
  Cancel/close and exact-package/label/GitHub searches unchanged decisions;
  picker at 2.0 with keyboard open. Both navigation styles × portrait/landscape
  × font scales 1.0/1.15/1.3/1.5/1.75/2.0 passed label checks (24/24). Evidence
  `FINDINGS-pass3.md`, screenshots `74`-`81` and 24 `matrix-*` files.
- **Device state:** policy file remains the original two rules; audit after
  baseline line 8638 has zero new `grant`/`revoke`/`deny`/`auth`/`request`/
  `approve` operations; boot ID unchanged; lock disabled; `srmd` PID 20191 and
  `shizuku_server` PID 28896 unchanged; font 1.3, auto-rotation 1, rotation 0,
  floating navigation restored.
- **Still open:** Termux compatibility acceptance, 03:14:52Z grant attribution,
  production signing, clean native NDK/Rust build, R8 zstd/xz classes, Manager
  lock runtime, clean-install onboarding (no emulator/AVD), wider P1/P2
  workflows, accessibility and CI for this uncommitted tree.

## Second-pass checkpoint (2026-12-21, base `4c8d435`)

This section describes the uncommitted `Release-Candidate` working tree. The
sections below are historical checkpoints and are not evidence for this tree.

- **Base commit:** `4c8d435` (`docs(manager): record SM-G986U1 device verification and findings`).
- **Second-pass artifact (installed on SM-G986U1):** debug APK
  `PhantomSU-v0.1(37)-arm64-v8a-debug.apk`, 25,695,319 bytes, sha256
  `87cbf9237bebb5c97af86a84cf09e0957d39d43bf836b140493ad4de9fe61271`, signer
  `c5228023...` (same certificate as the previous install; data preserved).
  Built with Windows Gradle 9.7.1/JDK 21, existing `jniLibs`, native rebuild
  tasks excluded (no Windows NDK), `:verifyS20Payload` passed.
- **P0 fixed — Superuser picker:** the old filter dropped every shared-UID
  package, so Termux (`com.termux`, uid 10414, shared with `com.termux.gui`)
  disappeared. New `AppPickerModel.kt` uses normal PackageManager visibility,
  stable user 0 + package identity, shared-UID rows with an explicit warning,
  disabled/system/self exclusions with counts, label/package/UID search,
  active-filter reset, loading/error/retry/empty states, refresh on resume and
  package broadcasts, and generic icon/label fallbacks. Device: `termux` search,
  exact `com.termux` search, `github` search, review/Cancel and Reset verified;
  policy file stayed at the original two rules.
- **P0 fixed — update check:** blocking DNS/HTTPS ran on the main dispatcher and
  Android rejected it, surfacing as `Could not resolve download host.`
  `UpdateChecker.fetch` now uses `Dispatchers.IO` and maps DNS, timeout, TLS,
  invalid endpoint, rate limit, missing release, server error, malformed
  metadata and offline states. Device now reports `No published release was
  found for this project.` (HTTP 404 from the configured endpoint).
- **P0 fixed — large fonts/navigation/Home:** adaptive floating/standard bars
  and full-width Home count cards at font scale >= 1.5; labels no longer clip at
  2.0. Device captures cover floating 1.0-2.0, standard 2.0, picker at 2.0 and
  landscape 2.0; other standard scales were not individually captured.
- **Onboarding:** base `4c8d435` had no onboarding pref, so the first dialog
  after the earlier upgrade was expected. Versioned acknowledgment now keeps
  legacy `seen=true` as version 1 and uses synchronous commit. No dialog appeared
  on the final upgrade; fresh-install path is unit-tested only.
- **Termux grant incident:** an unexpected `com.termux` grant appeared in
  `audit.log` during the pass (03:14:52Z, peer uid 2000 pid 18265,
  `via=root-delegation`). It was reverted with `gateway.sh revoke 10414`; the
  policy file again has only `in.hridayan.ashell` and `com.phantomsu.app`.
- **Automated verification (final tree):**
  `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug :verifyS20Payload`
  BUILD SUCCESSFUL, exit 0. 268 tests in 44 suites, 0 failures/errors/skipped;
  lint 35 warnings, 0 errors. New coverage: `AppPickerModelTest`,
  `OnboardingTest`, update failure classification and IO dispatch, and
  `RunProcessTest` timeout/interruption/drain/cleanup/recovery.
- **Evidence:** `rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass2.md`
  and screenshots `43`-`73`. Device state after: boot ID and service PIDs
  unchanged, lock still disabled, Shizuku/INTERNET granted, font 1.3,
  auto-rotation on / rotation 0, floating navigation restored.
- **Still open:** production signing, clean native NDK/Rust build, release R8
  failure (missing zstd/xz classes), Manager lock runtime (no secure lock),
  complete accessibility/visual matrix, update download/installer handoff
  (no release exists), and unexpected grant cause.

### Earlier first-pass checkpoint (2026-12-20/21)

- **Base commit:** `4c8d435` (`docs(manager): record SM-G986U1 device verification and findings`).
- **Device validation:** partial device pass ran on 2026-12-21 with the debug APK
  `PhantomSU-v0.1(37)-arm64-v8a-debug.apk` (25,945,370 bytes, sha256
  `9553bb79dda173bc2addca969c9ae2d09ad98d173a5e4f082c0b5ae5248f020e`, signed
  with the WSL debug certificate matching the previously installed build). It
  installed over the old build and kept app data, grants, boot ID and service
  PIDs. Evidence and screenshots are in
  `rootmgr/evidence/phantom/psu-rc-2026-12-21/` with `FINDINGS.md` there; the
  checklist has the per-item status. A runtime blocker found on device was fixed:
  `runProcess` now uses a helper thread with blocking `waitFor()` and `join()` so
  Shizuku's remote process does not throw from `waitFor(timeout)`;
  `RunProcessTest` (2 tests) passes. Remaining failures: font scale 2.0 clips
  navigation labels and wraps the Home card; update check reports `Could not
  resolve download host.` on a working network. Native build tasks were skipped
  because the Windows SDK lacks the NDK and WSL did not respond; existing
  `jniLibs` were packaged after `:verifyS20Payload` passed. Full unit-test and
  lint reruns after the `runProcess` fix were not done.
- **Automated tests:** `:app:testDebugUnitTest` passed on Windows JDK 21 after
  the final parity pass: 246 tests, 0 failures, 0 errors, 0 skipped (41 suites).
  New suites are `ManagerUpdateTest` and `AuditViewTest`; `ReleaseReadinessTest`
  adds navigation-backup and source-order/import coverage.
- **Android lint and release compile:** `:app:lintDebug` and
  `:app:compileReleaseKotlin` passed after narrowing `validateReleaseSigning` to
  actual APK/AAB packaging tasks. Lint reported warnings only. The release R8
  task (`:app:minifyReleaseWithR8`) failed on missing zstd/xz classes from
  commons-compress (`ZstdInputStream`, `org.tukaani.xz.*`); release assembly is
  not validated.
- **Release assembly:** not built as a distributable artifact. Production signing
  credentials are absent in this checkout. `assembleRelease` fails unless release
  signing is complete or `-PallowDebugSignedRelease=true` is passed explicitly
  for a temporary test APK.
- **Current Manager work:** release signing guard, bounded concurrent process
  execution with timeout/cancel, Manager busy feedback, lock `FLAG_SECURE` and
  prompt cancellation, onboarding, Home root-session status consistency, status
  and navigation bar colors, WebUI log gating, setting backup/restore screen,
  repository sync/offline/update indicators, connection tests, reordering and
  config import/export, permission template screen with search/sort/differences,
  pinned-HTTPS update checks with verified APK download and installer handoff,
  diagnostics redaction/SAF save, paginated localized audit with date range and
  text/JSON export, 90% floating navigation opacity plus standard navigation
  style, and CI lint/release-compile/report retention. See
  `docs/DEVICE_VALIDATION_CHECKLIST.md` for the device checks still required.
- **Release blockers:** see `KNOWN_ISSUES.md`. Main blockers are absent production
  signing credentials, unverified current-build device behavior, missing external
  native helper libraries for an independent clean APK build, and Manager lock
  runtime blocked by the test device's lack of a secure screen lock.

## Historical device artifact: code 14 (2026-12-12, real-reboot proof)

Installed now: `build/app/outputs/apk/debug/PhantomSU-v0.1(14)-arm64-v8a-debug.apk`,
sha256 `352a3c3d40cf9eefffdee76173f0c822cfe03b54bf2990ca02ea4b76d38ef350`,
versionCode 14. A real reboot (`adb reboot`, new boot id) left no `srmd` process.
After unlocking, starting the Shizuku transport once (its own starter over adb; it
has no boot autostart here), launching the app and tapping its *Start root
session* control, the app started the daemon itself: page `started pid=21459`,
`srm ping` -> `pong uid=2000`, `BOOT_HOOK rc=0`, Modules page `Session 3 opened`
with `count=3`. No `srmd` start line was typed anywhere; `srmd` stays uid 2000.
Retry from a real down state also started it (pid 22335, ping `sessions=1`).

Two defects fixed for this: `ShizukuGateway.execute` blocked the main thread and
caused an ANR on the first post-reboot launch (now `Dispatchers.IO`), and nothing
re-read the Manager after a successful arm, so the daemon (which refuses to start
without a proven uid-0 client) was never started (`GhostlockEffect.RootSessionReady`
now triggers `managerController.refresh()`). Transcript:
`rootmgr/evidence/phantom/phantomsu-reboot-proof.txt`; screenshots
`psu-reboot-home.png`, `psu-reboot-modules.png`, `psu-retry-down.png`,
`psu-retry-up.png`.

CI for this change: head `60db02595f306a8fe275b3ddeba47dcdb1d5aa60`, workflow run
**48939280406**, conclusion `success`. Host check for the same tree:
`:app:assembleDebug :app:testDebugUnitTest` BUILD SUCCESSFUL.

## Earlier device artifact: code 12 (2026-12-12, root-service start fix)

Installed now: `build/app/outputs/apk/debug/PhantomSU-v0.1(12)-arm64-v8a-debug.apk`,
sha256 `902e990bd63d973205032a1837a4d2acc878998995a2ec8aa452c3ca9818062b`,
versionCode 12. This build starts `srmd` from the app when it is not running.
Before it, a stopped daemon left the Manager page on "Root service not running"
and Retry only re-sent a ping that could not connect; nothing in the app issued a
start line. Device proof: killed `srmd`, launched the app, the page reported
`started pid=23641`, `pgrep -x srmd` matched, `srm su`/`ksud module list` answered,
BOOT_HOOK rc=0, and the Modules page listed three packages. Transcript:
`rootmgr/evidence/phantom/phantomsu-srmd-autostart.txt`, screenshots
`psu-srmd-autostart.png` and `psu-srmd-autostart-modules.png`.

Not proven on this build: a start after a real reboot, and the module
install/enable/disable/remove buttons (the earlier proof for those ran on the
code 3 build).

Installed APK: `build/app/outputs/apk/debug/PhantomSU-v0.1(3)-arm64-v8a-debug.apk`
sha256 `6b178524c4b93bd2bd59fcb267cf900ef2fe8dbd0f6efb4fff53fc23f2881186`
(23,891,227 bytes, `com.phantomsu.app` v0.1 code 3, minSdk 31 / target 37, arm64-v8a)

Installed with `adb install -r -t` on R5CN102RCQZ; the device's
`/data/app/.../base.apk` digests to the same sha256. Transcripts:
`rootmgr/evidence/phantom/phantomsu-latest-install.txt` (Superuser page) and
`rootmgr/evidence/phantom/phantomsu-modules.txt` (module install/enable/disable/remove
through the picker); screenshots `rootmgr/evidence/phantom/psu-manager-*.png` and
`rootmgr/evidence/phantom/mod-*.png`.

## Module management through the app (2026-12-12, device-proven)

Manager → Modules → *Install session package (.zip)* opens SAF, and the picked zip is
staged, unpacked and installed with `srm install`, which delegates the copy to the uid-0
child. The staging directory must be 0755: `mktemp -d` makes it 0700 and the uid-0 child in
the shell SELinux domain is then refused at `cd` (`STEP copy rc=2`), which installed an
empty module (`phprobe:enabled:?`). `ManagerRepository.installModuleZip` now creates
`/data/local/tmp/srm/import.$$` with `mkdir -m 755` and runs `chmod -R a+rX` before the
install. On the device, with that change: pick `phprobe.zip` → app message `Install
package ok: installed from=…`, list `phprobe · enabled · version v1.0.0`, `ksud module list`
`count=4 … phprobe:enabled:v1.0.0`, audit `module-install allow`.

Removal needed a daemon change in `rootmgr/src/srmd.c`, not an app change: the installed
tree is root-owned, so the uid-2000 daemon cannot delete a root-owned `system/`
(`module-remove decision=deny remove failed`). An immediate removal now runs through the
same root child (`priv_module_remove`, `<db>/remove.log`).

The installed APK now carries the SRM manager UI (Superuser / Modules / Diagnostics /
About inside the Manager destination), driven live through Shizuku →
`gateway.sh` → `srm`. On device, with a real pending request and a real deny rule:

| Tap in the Manager page | Device effect |
| --- | --- |
| `10 min` on request 1 | `policy.conf` gained `uid 2000 pkg com.example.psuprobe allow until 1797047806`; audit `op=approve … request=1 600s` |
| `Lift veto` on `com.example.vetops` | the deny line left `policy.conf`; audit `op=undeny … removed=1 now=deny` |
| Authorized apps row | `com.phantomsu.app · uid 2000 · always` (grant duration shown) |

Host checks for the same tree: `:app:testDebugUnitTest` 121 tests, 0 failures
(`SrmFormatTest` covers once/expiresAt/permanent, pending parse, and the duration
labels) and `:app:assembleDebug` with `:verifyS20Payload` passing.

A separate `com.srm.manager` app is **not** the manager: that standalone APK was
installed earlier in the thread, it is now uninstalled (`pm list packages` shows no
`com.srm.manager`), and the tree for it in `rootmgr/manager/` stays as the reference
implementation only.

Earlier installed artifacts, kept for history: `PhantomSU-v0.1(1)…` sha256
`59106fec34f6606929fea38f2a92659b32546ad70a397c9cd557e84c35dd4152` and
`PhantomSU-v0.1(3)…` sha256
`5d274c94c2e1038b5bedecba92c9a4ae56e8117219388f9bc16e3e2d1c77f874` (the 16:58
build, identical to the one that was installed before this change and without the
manager request/duration/veto UI).

Debug builds embed `BuildInfo`'s build timestamp, so a later rebuild is behaviourally
identical but has a different APK digest; the digest above identifies the artifact
that was installed and verified.

Reproducibility proof on an earlier tree: `clean :app:assembleDebug` succeeded in 9m08s
with `:verifyS20Payload` executed, produced `PhantomSU-v0.1(2)-arm64-v8a-debug.apk`
sha256 `fa362b9de1ae1b6c79fe21f6558772f71f2e20b254d089d45d27659b1d8cea7b`, and the
`lib/arm64-v8a/libghostlock_s20.so` inside it digests to
`4f96d1519f6dd60151206964b3b03efddd36cb2a3c32f96b45b240bf3a105d78` — the pinned
payload, unchanged. The version code moved from 1 to 2 only because `versionCode`
is `git rev-list --count HEAD` and this checkpoint added a commit.

## Reproduce

```sh
export ANDROID_HOME=$HOME/Android/Sdk
export ANDROID_SDK_ROOT=$ANDROID_HOME
export ANDROID_NDK_HOME=$ANDROID_HOME/ndk/27.2.12479018
printf 'sdk.dir=%s\nndk.dir=%s\n' "$ANDROID_HOME" "$ANDROID_NDK_HOME" > local.properties
./gradlew clean :app:assembleDebug \
    -Dorg.gradle.jvmargs="-Xmx2048m -Dfile.encoding=UTF-8" -Dorg.gradle.workers.max=2
```

- `local.properties` is gitignored and machine-specific; generate it with the two
  lines above (`sdk.dir`, `ndk.dir`) instead of copying a path.
- The heap override is required: `gradle.properties` sets `-Xmx512m`, and D8 dies
  with `java.lang.OutOfMemoryError: Java heap space` in `:app:mergeExtDexDebug` on a
  clean build. `gradle.properties` is deliberately unchanged.
- `gradlew` is stored with LF endings (WSL cannot exec a CRLF shebang:
  `./gradlew: cannot execute: required file not found`).
- `:verifyS20Payload` must pass; it pins
  `app/src/main/jniLibs/arm64-v8a/libghostlock_s20.so` at
  sha256 `4f96d1519f6dd60151206964b3b03efddd36cb2a3c32f96b45b240bf3a105d78`.
  The directory is gitignored, so the payload is committed force-added; copy it from
  the GhostLock 600 tree (`ghostlock-app/app/src/main/jniLibs/arm64-v8a/`) and check
  the digest before building.
- The build also needs the NDK (`27.2.12479018`) for `libghostlock.so` and the Rust
  `aarch64-linux-android` target for `libextract.so`.

## Changes that made it build

| Change | Why |
| --- | --- |
| `gradlew` CRLF → LF | Shebang was unexecutable from WSL |
| `local.properties` (`sdk.dir`, `ndk.dir`) | Gradle could not find the SDK |
| `app/src/main/jniLibs/arm64-v8a/libghostlock_s20.so` | `verifyS20Payload` requires the pinned payload |
| `PhantomSuApp.kt`: `rememberSaveable` imported from `runtime.saveable` | It is not in `androidx.compose.runtime`; the import did not resolve |
| `app/build.gradle.kts`: `androidx.compose.runtime:runtime-saveable:1.12.1` | The graph only carried it as a constraint, so the import still failed |

`gradle.properties` is unchanged at `-Xmx512m`; the heap override above is passed on
the command line only, so the file's setting (and the low-memory default it encodes)
still needs a decision before CI builds this project.

## Merge defects fixed in this checkpoint

- **Navigation trap.** `PhantomSuApp` returned early for the Manager and Tools
  destinations, which removed the only bottom bar; entering Manager left no way back
  and made Tools unreachable. Both destinations now render inside the shell.
- **Unreachable manager pages.** `ManagerApp(embedded = true)` dropped its own
  bottom bar, so Superuser/Modules/Diagnostics/About had no switcher. Embedded mode
  now shows a `ScrollableTabRow` header.
- **Overlapping status labels.** Card titles and status text collided
  (`PhantomSU Manager` + `Direct gateway pending`). The title now takes a weight and
  the status is width-capped and end-aligned.
- **Ambiguous status wording.** "Root session / Not connected" and "GhostLock
  session / Not armed" read as device-wide facts while a chain armed by another
  build was live. They are now scoped to this app and the card states that device
  chain state needs the root gateway, which the app cannot read at its uid.

## Status truthfulness (checked against the device, 2026-11-28)

| App shows | Device says |
| --- | --- |
| Device `samsung SM-G986U1` | `ro.product.brand=samsung`, `ro.product.model=SM-G986U1` |
| Kernel `4.19.113-27095354` | `uname -r` matches |
| Profile available / Supported | builtin profile for that release exists |
| Shizuku `Ready` | `shizuku_server` running as shell, app permission granted |
| App session `Idle` / `Not armed` | no run started by this app on this boot |
| Device chain `Needs the root gateway` | app uid cannot read `service.env`; no false "rooted"/"not rooted" claim |
| Manager: live rows | Manager pages are fed by `ShizukuGateway` → `gateway.sh`; the in-app *direct* GhostLock gateway is still `PendingGhostlockGateway`, fail-closed by design |
| Diagnostics: root service not running | `srmd` absent on this boot |

Not exercised: the Run / arm path (a second chain against a live one was out of
scope) and the module install picker from this app.

Manager test note: `ManagerScannerScanTest` hard-coded the old application id
`com.ghostlock.app` as the self package, so Robolectric's own app
(`com.phantomsu.app`) appeared in the scan and three tests failed. The tests now pass
`app.packageName`, which is what `ManagerScanner.scan` is given at runtime.

## Repository build after the origin/main merge (2026-12-12)

`origin/main` had six commits this tree did not have: the unified PhantomSU UI
(`PhantomPage` host, `PhantomSuTheme`, `PhantomProfileDialogs`), the advanced
settings page, and a CI workflow that builds and uploads only the PhantomSU APK.
The module-management work merged with no textual conflict, but one semantic
conflict appeared: the new hosted `ManagerOverview` read `snapshot.pending`,
which this branch renamed to `snapshot.requests` when `srm pending` replaced the
key set. `:app:compileDebugKotlin` failed with `Unresolved reference 'pending'`;
the line now reads `snapshot.requests.size`.

Merged tree check (WSL, NDK 27.2.12479018, `:app:assembleDebug :app:testDebugUnitTest`):
BUILD SUCCESSFUL, rc=0, `testDebugUnitTest` green.

Repository artifact from that build: `build/app/outputs/apk/debug/PhantomSU-v0.1(11)-arm64-v8a-debug.apk`,
sha256 `3d06d5cdfe1f9f534d7f350738058cf8065e66adc5fa3fc12f22d4cfbbe074db`
(23,840,954 bytes, versionCode 11 = commit count). This APK has the merged UI
and is **not** the artifact installed on the phone: the phone still runs the
code 3 build `6b178524…881186` that carries the device proof above. A device
re-proof of the picker and module buttons on the merged UI is still open.

## CI result for the pushed head (2026-12-12, observed)

Remote head read back with `git ls-remote origin refs/heads/main`:
`2a316cc071d414a166cb63763cdee99c10d1965d`, same as the local commit.

Workflow "Build PhantomSU APK" (id 434098416), run **48934621115**, run number 5,
event `push`, head `2a316cc071d414a166cb63763cdee99c10d1965d`:
status `completed`, conclusion `success`, job started 05:09:04Z and finished
05:14:36Z. All 24 steps succeeded, including `Build Release APK`,
`Verify and stage APK` (`apksigner verify` passed) and `Upload APK`.

Artifact: `PhantomSU-ci.apk`, 2,602,534 bytes, sha256
`936c5e44da48732669b39963ace9769d1bafd8b00b532e44e0b3ea2ebb18a119`,
created 05:14:10Z, expires 2027-03-12. Name prefix `ci` means debug-signed: the
four release signing secrets are not set, and the workflow says so with a notice.

### Run for the root-service start fix: green

Head `38613ea3ea9273e5a27a6b6746c5599391041b9b` ("fix(manager): start srmd from
the app when the service is not running"), workflow run **48936811441**, run
number 7, event `push`: status `completed`, conclusion `success`, 05:33:11Z to
05:37:03Z. Artifact `PhantomSU-ci.apk`, 2,603,386 bytes, sha256
`760c2a30c092e93b1a5ce4d6bf4e0e0cb602dd58773a37112d9b7de2699d7ff5`.

Markdown-only commits after a green run (such as this one) get no run of their
own: the workflow ignores `**.md` paths. For those, the last green run is the
code head it names.

What this run does and does not prove:

- It proves `:app:assembleRelease` builds from the pushed tree with JDK 21, ONDK
  r30.1 and the repository's own SDK, and that the APK verifies.
- It does **not** run `:app:testDebugUnitTest`; the workflow has no test step, so
  the 121 unit tests are covered only by local runs. That gap was not changed
  here, so no check was weakened.
- The APK is 2.6 MB against 23.8 MB locally because CI builds `release` (R8
  shrink plus `packaging.resources.excludes`), not `debug`. Corrected here: the
  earlier note said the payload was missing, which is wrong. The downloaded
  artifact contains `lib/arm64-v8a/libghostlock_s20.so` (304,464 bytes),
  `libextract.so`, `libghostlock.so`, `classes.dex` and the kernel profiles.
- Nothing here is device proof, and the merged UI is still unproved on the phone.

## Pass 17 note (2026-12-22)

- Host checks for this pass: 352 Manager JVM tests in 55 suites, 0 failures; lint 0 errors/67 warnings. C tests unchanged from pass 16.
- No new APK was produced or published. Build 45 (`889dc2b6...`) remains the last installed device build; build 46 (`2c0e6111...`) remains the last local optimized build.
- CI workflow now defers the aggregate failure decision; a disposable fixture workflow is provided.

## Pass 18 note (2026-12-22)

- Tests 352/55 pass; lint 0 errors/69 warnings; `compileReleaseKotlin` passes. Full assemble blocked by missing NDK/Rust. CI wiring validated synthetically. See FINDINGS-pass18.md.

## Pass 19 note (2026-12-23)

- Tests 355/57 pass; lint 0 errors/69 warnings; `compileReleaseKotlin` passes. Compose host smoke + retry pass. Assemble blocked by missing NDK/Rust. See FINDINGS-pass19.md.
