# Tenth-pass findings and handoff — 2026-12-21

Device target: Samsung Galaxy S20+ `SM-G986U1`, Android 13 (API 33), build
`TP1A.220624.014.G986U1UESCHXL1`, stock kernel `4.19.113-27095354`, locked
bootloader, arm64-v8a, Android user 0, display override 1080x2400 / density
450. No device command, install, data change, credential change, module change,
reboot or screenshot was performed in this pass. Device state below is the
last recorded state from pass 9, not a new probe.

- Starting revision: `b844628741f381ed2271c0e4ac21cd0eda824eb7` on
  `Release-Candidate` (git rev-list count 38).
- Ending revision: uncommitted working-tree changes on the same HEAD. No
  commit and no push.
- Installed device artifact: pass-8/9 build 37 debug APK
  `0078f14c2677e9108e66ff3c970663ae1880b4cfcb8815c84b504b5e88d80c7e`
  (26,397,442 bytes), signer `c5228023...`; unchanged.
- Device state recorded at pass 9: `srmd` PID 18574, TCP 40821; policy
  `policy.conf` SHA-256
  `56dfe6a89ed426f7c8a3b74d62a7b6939115e4a508908b25f95fb88bf71c235c` with
  three rules (`in.hridayan.ashell` 10019, `com.phantomsu.app` 2000,
  `com.termux` 10414); loaded/saved policy
  `adc10cc799a42260e1d01b4be075e49a17cca7fbfca7d41437ba5155f2ff1545`;
  SELinux Enforcing; boot ID `93199902-7e3e-4331-8179-5204ba413113`.

## New artifact and toolchain record

| Field | Value |
| --- | --- |
| Artifact | `build/app/outputs/apk/release/PhantomSU-v0.1(38)-arm64-v8a-release.apk` |
| Build variant | `release`, `-PallowDebugSignedRelease=true` (non-production test APK) |
| Version label / code | versionName `0.1`, versionCode `38` (git rev-list count 38); package `com.phantomsu.app`; targetSdk 37; native-code `arm64-v8a` |
| Size / SHA-256 | 4,204,259 bytes; `b691d333511a7903eebbd21757338985e5f0ad78c4902b00bad6d5aba29b1a65` |
| Signature | APK Signature Scheme v2 verified; one signer `CN=Android Debug, O=Android, C=US`; cert SHA-256 `37a33801970045a8ca87ef8db58f5c16979ceffcf9a606840a45218697fbec2f` (debug key, differs from device `c5228023...`) |
| Archive check | `unzip -tq` clean |
| Build command / result | `sh gradlew_run.sh :app:assembleRelease -PallowDebugSignedRelease=true --no-daemon --offline -x buildGhostlockNative -x buildGhostlockExtract -x prepareGhostlockJniLibs -x prepareGhostlockExtractJniLibs -x verifyS20Payload` with `ANDROID_NDK_HOME=C:/temp/fake-ndk`; BUILD SUCCESSFUL in 6m4s, 52 tasks. Log `/tmp/psu-release-build8.log`. |
| Why native tasks excluded | Windows host has no NDK/Rust toolchain and WSL has no NDK directory. Checked-in prebuilt SRM binaries are checksum-gated by `prepareSrmHarnessAssets`; `verifyS20Payload` is separately covered by the final Gradle command. This is not a clean native rebuild. |
| Device install | Not installed. The debug signer differs from the installed debug signer, so this APK cannot replace the device debug install; no production signing material is available. |
| Dependency manifest | AGP 9.1.0; Kotlin/compose plugin 2.4.20; Compose activity-compose 1.13.0, foundation 1.12.1, runtime-saveable 1.12.1, material3 1.3.2, material-icons-extended 1.7.8; typesafe config 1.4.9; Apache Commons Compress 1.28.0; profile-core module; JDK 21; Gradle 9.7.1; SDK platform 37.2; build-tools 36.1.0; expected NDK 27.2.12479018 (not present); host GCC/make in WSL Ubuntu-24.04 with libsepol/zlib. Commons Compress is used for `ZipFile` and BZip2 only; OTA XZ uses pure-Kotlin `XzDecoder`. |

## Implemented changes (uncommitted)

### P0.1 — Consent integrity and shared UID

- `AuthorizationConsent.kt`: `PendingConsent` with non-secret operation ID,
  created time, request ID, duration, session and actor UID, user ID; 120 s
  expiry; revalidation of package/UID scope, user 0, session, actor, pending
  request and existing-rule guards at confirmation; correlation fields on
  result.
- `ConsentReviewDialog.kt`: single explicit review dialog for picker grants,
  pending approve/deny, refused-app grant/deny, details deny/revoke,
  expired-grant revoke and undeny; synchronous double-tap lock; revalidate
  before write; local decision record.
- `DecisionJournal.kt`: local SharedPreferences ring journal (50 entries) with
  non-sensitive action, scope, actor/session or unknown, outcome, timestamps
  and operation ID; no credentials or session tokens.
- `ManagerController.kt` / `ManagerApp.kt`: all policy/request actions route
  through review; automatic Manager self-grant remains system bookkeeping.
- `AuditLog.kt` / `AuditView.kt`: explicit coverage/truncation/completeness-
  unknown; category distinction policy change vs system bookkeeping vs app
  request vs other; unknown confirmation correlation shown.
- `AuthorizationConsentTest.kt`, `AuthorizationStatusTest.kt` and related
  tests: zero-write browsing/filter/review/cancel/back/dismiss/rotation/
  restoration/reconnect/scope-change/late-callback cases; single matching write
  on deliberate confirmation including double-tap/timeout; identity and
  decision comparisons beyond counts; stale-state and record codec checks.
- Redacted incident timeline:
  `rootmgr/evidence/phantom/psu-rc-2026-12-21/INCIDENT-termux-grant-2026-12-21.md`.
  The 03:14:52Z grant remains unattributed; it is not attributed to Cancel.
  Backend `audit.log` still has no Manager operation-ID/confirmation field.

### P0.2 — Build and update compatibility

- Canonical asset name `PhantomSU-arm64-v8a-release.apk` shared by
  `gradle.properties`, `.github/workflows/build.yml` staging and
  `ManagerUpdate.kt` exact-name selector; test/debug/wrong-ABI/missing-digest/
  ambiguous assets rejected.
- `UpdateChecker.kt` / `UpdatePreferences.kt`: versionCode from JSON or tags
  (`v0.1+38`, `v0.1(38)`), release-array/single-object parsing, explicit
  prerelease channel selection, HTTP 404 → `NOT_FOUND` rather than conclusive
  no-release, empty ineligible list → `NO_RELEASE`, equal-name/newer-code and
  missing-code handling; opt-in launch check with 6-hour rate limit and
  last success/attempt persistence.
- `ManagerUpdateInstaller.kt`: pure upgrade rejection checks for package,
  version, code and signer mismatch before installer handoff.
- `ManagerUpdateTest.kt` / `ManagerUpdateContractTest.kt`: exact CI filename,
  workflow/properties contract, representative GitHub JSON, missing digest,
  wrong ABI/test/debug, wrong package/signer/version code, ambiguity,
  prerelease, 404, launch rate limit, incomplete/cancelled download, tag
  parsing, and matching fixture reaching installer review. Live GitHub asset
  download and device installation were not run.

### P0.3 — Reproducible release and recovery

- `app/build.gradle.kts`: declared `prepareSrmHarnessAssets` dependency for
  `generate*LintReportModel`, `generate*LintVitalReportModel` and all `lint*`
  tasks. This fixed release-lint implicit-dependency failures.
- `app/proguard-rules.pro`: reproduced R8 failure on missing
  `com.github.luben.zstd.ZstdInputStream` and
  `org.tukaani.xz.{MemoryLimitException,SingleXZInputStream,XZInputStream}`
  referenced by unused commons-compress zstd/xz decompressor paths. Added four
  exact `-dontwarn` rules; no shrinking/resource-shrinking disable and no
  blanket suppression. R8 and resource optimization then succeeded.
- `.github/workflows/build.yml`: non-release Manager checks and report upload;
  `Release-Candidate` push trigger for non-release test artifacts; canonical
  production staging remains release-signed main only and rejects mismatched
  signer.
- `.github/workflows/manager-checks.yml`: clearly labeled optimized
  nonproduction debug-signed smoke job using ONDK/Rust; uploads
  `PhantomSU-nonrelease-smoke-...apk`; production signing secrets absent.
  No CI run was triggered/monitored because the tree was not committed/pushed.
- `BackupRecovery.kt` / `SettingsBackup.kt`: durable journal file with atomic
  snapshot write and previous-snapshot restore on interruption; corrupt-journal
  report; recovery invoked on ManagerApp and BackupScreen startup; apply clears
  journal on success. `BackupRecoveryTest.kt` covers codec/corruption and
  interruption after each section.
- Provider metadata loss/manual recovery remains a release blocker:
  `module.prop.orig` backup on module install and autonomous failed/interrupted
  provider-update recovery are not implemented or fixture-verified. Recovery
  with disconnected/incompatible/stale providers was not run.

### P1 — Functional differences and P2 documentation

- `PermissionTemplate.kt` / `TemplateRefresh.kt` / `TemplateScreen.kt` /
  `BackupCodec.kt`: template provenance (`source`, `sourceUrl`,
  `lastRefreshedAt`), supported-field summary, intended-vs-effective
  comparison, conflict-retaining optional read-only public-HTTPS refresh and
  offline cache. Tests cover validation, conflict retention, cache round trip
  and unsupported/insecure inputs. Applied-profile equivalence remains partial.
- `ManagerPresentation.kt` / `ModuleBrowser.kt` / `ManagerApp.kt`: module size
  ascending/descending with unknown last, measured vs unknown counts, distinct
  `SoftRestartState` reasons including `NOT_IMPLEMENTED`; tests cover ordering,
  totals and reason classification. Backend size metadata and soft restart
  implementation remain missing; shortcuts remain missing.
- Docs reconciled: `README.md`, `README_ZH.md`, `KNOWN_ISSUES.md`,
  `SECURITY.md`, `RECOVERY.md`, `SUPPORTED_DEVICES.md`, `BUILD-CHECKPOINT.md`,
  `CHANGELOG.md`, `docs/PARITY_MATRIX.md`,
  `docs/DEVICE_VALIDATION_CHECKLIST.md`, and this findings file.

## Checks, failures and corrected reruns

1. **Host C/integration (`make -C srm test-c`, via WSL Ubuntu-24.04): passed.**
   `test_srm` 165 checks / 0 failures; `test_jailbreak_policy` all passed;
   `test_ksud` 67 / 0; `test_selinux_stage` 100 / 0; `test_bpf_diag` 29;
   `test_zygisk` 171 / 0; plugin and integration (`integration ok`) passed.
   Log `/tmp/psu-make-test.log`.
2. **Unit test intermediate failures (fixed, no test skipped/weakened):**
   - First release compile failed with unresolved `ServiceState` in
     `ManagerPresentation.kt`; added the missing import.
   - First full unit run: 302 tests, 1 failure in
     `PermissionTemplateBackupTest.templateProvenanceComparisonAndRemoteRefreshKeepLocalCopies`
     because the new fixture set `allowOnce=true` and `deny=true` at once; fixed
     the fixture to a valid deny template with the local id/version conflict
     setup; targeted rerun passed 7/7.
3. **Final required Gradle command: passed.** With a temporary escaped Windows
   `local.properties` (`sdk.dir=C\:/Users/Admin/AppData/Local/Android/Sdk`),
   native tasks excluded and `ANDROID_NDK_HOME=C:/temp/fake-ndk` for
   configuration only:
   `sh gradlew_run.sh :app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin :verifyS20Payload --no-daemon --offline ...`
   BUILD SUCCESSFUL in 4m11s, 54 tasks (log `/tmp/psu-final-gradle3.log`).
   - Unit: **302 tests in 49 suites**, 0 failures, 0 errors, 0 skipped.
   - Lint: **0 errors, 41 warnings, 8 hints** (was 0 errors/35 warnings/8 hints
     in pass 8; net +6 warnings). New `UseKtx` style warnings appear in
     `DecisionJournal.kt` (line 124), `TemplateRefresh.kt` (2) and
     `UpdatePreferences.kt` (4); no lint error was baselined or disabled.
   - `:app:compileReleaseKotlin` passed; `:verifyS20Payload` passed.
   - An earlier lint attempt failed with 1 `PropertyEscape` error on the
     temporary unescaped Windows `local.properties`; fixed the temporary host
     property escaping and reran to green. This was a host property issue, not
     a suppressed code error.
4. **Release smoke probes (failures retained and corrected):**
   - Earlier probes failed on implicit dependency from
     `generateReleaseLintVitalReportModel` and then `lintVitalAnalyzeRelease`
     on `prepareSrmHarnessAssets`; fixed task matching in `app/build.gradle.kts`.
   - Next probe reproduced exact R8 missing zstd/xz classes; added the four
     narrow rules and reran to BUILD SUCCESSFUL (6m4s).
   - No clean native build was possible; native tasks were excluded and
     checked-in prebuilt jniLibs used. Logs `/tmp/psu-release-build5.log`
     through `/tmp/psu-release-build8.log`.

## Capability handoff table

| Capability | Upstream source | PhantomSU implementation | Artifact | Test | Result | Remaining limitation |
| --- | --- | --- | --- | --- | --- | --- |
| Preserved device baseline (su, module action, boot/metamount stage, Zygisk fresh start) | KernelSU-Next v3.4.2 Jailbreak Mode equivalents | Existing SRM/helper implementation unchanged this pass | Build 37 debug APK `0078f14c...` (26,397,442 bytes) | Pass 5–9 device transcripts 95–98 and FINDINGS-pass5–9; clean host `srm` tests pass | verified (prior artifact only) | Tenth-pass tree not installed; no new device retest; historical 03:14:52Z grant still open |
| Consent integrity, shared-UID review and audit separation | SuperUser, request and audit UI | Review dialog, revalidation, expiry, double-tap lock, decision journal, audit category/coverage | Uncommitted tree | `AuthorizationConsentTest`, `AuthorizationStatusTest`, audit tests; 302/49 host tests | partial | Fake-backend only; provider failure/refresh not device-verified; backend has no operation-ID correlation |
| Build/update contract and installer handoff | Update checker / GitHub release flow | Canonical asset, exact-name selector, digest/package/version/signer gates, prerelease option, launch rate limit, 404 handling | Host smoke APK metadata `b691d333...` | `ManagerUpdateTest`, `ManagerUpdateContractTest` | partial | Matching fixture reaches installer review; live GitHub download, cancellation UI, installer handoff and in-place upgrade blocked/unverified; no published release |
| Reproducible release, R8 and CI | Release build and update distribution | Lint task dependencies, narrow zstd/xz rules, non-release CI checks and debug-signed smoke job | Debug-signed smoke APK `PhantomSU-v0.1(38)-arm64-v8a-release.apk`, 4,204,259 bytes, SHA-256 `b691d333...`, v2 verified; signer `37a33801...` | Host `assembleRelease` 6m4s; final Gradle check 4m11s; `make test-c` passed | partial | Native tasks excluded/placeholder NDK; production signing/cert continuity blocked; shrunk APK not device-tested; CI not run (no push) |
| Backup/restore and durable recovery journal | Settings backup/restore | Durable atomic recovery journal, restart rollback, corrupt-journal report, non-secret sections only | Uncommitted tree | `BackupRecoveryTest` interruption after each section, `PermissionTemplateBackupTest` | partial | Provider metadata loss/manual recovery blocker; provider disconnected/incompatible/stale recovery UI not run; no real process-kill device test |
| Templates and profiles | AppProfile/Template screens | Provenance, revision, last refresh, supported-field summary, comparison, conflict-retaining read-only refresh, offline cache | Uncommitted tree | Template refresh/provenance/comparison tests | partial | Actual applied-profile equivalence not independently demonstrated; no device profile test |
| Module inventory and ordering | Module / ModuleRepo screens | Size sort ascending/descending, unknown last, measured/unknown totals; stable identity/search retained | Uncommitted tree | `ManagerPresentationTest`, browser tests | partial | Backend has no size field; measured size device check pending; shortcuts missing |
| Repositories, module updates and risk review | ModuleRepo and archive checks | Existing archive/URL checks and queue/cache behavior retained; no new trust claims | Uncommitted tree | Existing host tests | partial | Inert archive/device install-update runtime and trust provenance review remain unverified; repository browsing is not a completed update |
| Audit history | Audit screen | Coverage/truncation/completeness-unknown visible, local decision journal, text/JSON export | Uncommitted tree | Audit/consent/journal tests | partial | No real history paging/stable cursors/native retention; filter is not deletion; backend gaps/restart markers unavailable |
| WebUI | Module WebUI | Existing chooser/insets/back/log gating retained; no new changes | Prior device artifact only | Prior screenshots/tests | partial | Stale tabs, rotation, disabled modules, external links/downloads need tenth-pass device recheck |
| Restart and dependencies | KernelSU-Next soft restart | Distinct unavailable reasons including `NOT_IMPLEMENTED`; never substitutes full reboot | Uncommitted tree | `ManagerPresentationTest` | unsupported | Soft restart itself not implemented; unavailable label leaves feature gap open |
| Shortcuts | KernelSU-Next module shortcuts | Not implemented | — | — | missing | User-named optional-icon WebUI/action shortcuts with lock/module/stale checks absent |
| Provider metadata update/recovery | Provider/module install lifecycle | Manual recovery procedure only; no autonomous implementation | — | Not run | blocked | Zygisk Next `module.prop.orig` backup and failed/interrupted provider update rollback missing; inert-fixture and device evidence absent |
| Manager lock runtime | KernelSU-Next lock screen | Existing lock/`FLAG_SECURE` code retained | Prior tree | Source/compile only | not run | Primary phone lacks secure screen lock; emulator/secondary device not available; credential removal, rotation, process death, deep links, shortcuts untested |
| P2 visual/accessibility matrix and automated screenshots | Material 3 Expressive Manager UI | Existing validated navigation/picker/shared-UID baseline retained | Prior screenshots | Prior pass 3 matrix; no new tenth-pass matrix | partial | No automated Compose screenshot suite in tenth pass; TalkBack order, reduced motion, translated layouts, touch targets, clean onboarding, process-death UI, AMOLED/dynamic checks incomplete |
| 03:14:52Z grant attribution | Backend audit log | Incident timeline and new prevention/detection controls only | Historical device log lines 8318/8348 | Evidence review; no new device log capture | blocked | Human actor/intent/confirmation cannot be established; backend lacks operation-ID field; incident remains open blocker |

## Regressions

- No automated regression observed: all 302 unit tests, host C/integration
  tests, lint (0 errors), release Kotlin compile and payload hash check passed.
- Pass-3 navigation/picker/shared-UID checks and pass-5–9 `u:r:su:s0` results
  are preserved in source/tests and historical evidence; no reproducible
  missing-Termux picker regression was found. Tenth-pass runtime/device
  behavior was not tested, so these are not new device-verified results.
- No product source was changed to hide a failure; the only suppressions added
  are four exact `-dontwarn` entries for unused optional commons-compress
  zstd/xz classes, with shrinking still enabled.

## Exact blockers, owners and prerequisites

1. **Production signing and signer continuity** — owner: repository
   maintainer. Prerequisite: authorized release keystore in private
   `local.properties`/GitHub secrets (`SIGNING_KEY`, `KEY_STORE_PASSWORD`,
   `ALIAS`, `KEY_PASSWORD`, `RELEASE_CERT_SHA256`). Never request keys in chat
   or commit signing material. The debug-signed smoke APK cannot update the
   installed debug artifact or any production install.
2. **Clean native NDK/Rust rebuild** — owner: build/release maintainer.
   Prerequisite: NDK 27.2.12479018 or ONDK r30.1, Rust with
   `aarch64-linux-android`, checked-in `SRM` prebuilt validation and the
   external ignored native helpers (`liba59_server.so`, `liba55_root_client.so`,
   `libperf_target.so`, `libhybrid_exp32.so`). Current Windows/WSL hosts lack
   an NDK suitable for a clean build; excluded native tasks are disclosed.
3. **R8/resource-shrunk APK device checks** — owner: device QA. Prerequisite:
   an installable signed APK (matching debug signer on a test install, or
   authorized production signer) on SM-G986U1; exercise Home, picker,
   Superuser, Modules, WebUI, backup/restore, update and navigation on the
   optimized build. Host smoke is not device proof.
4. **Manager lock runtime** — owner: device QA. Prerequisite: configured
   emulator or secondary test device with secure screen lock/biometrics;
   do not change the primary phone's credentials. Cover fallback, cancel,
   relock intervals, Recent Apps privacy, rotation, process death, deep links,
   shortcuts and credential removal.
5. **Provider metadata loss and autonomous recovery** — owner: Zygisk/provider
   and SRM/Manager backend owners. Prerequisite: preserve/create
   `module.prop.orig` during module install; add failed/interrupted provider
   update rollback and accurate recoverable state; test with inert fixtures and
   verify disconnected/incompatible/stale provider UI. Manual recovery steps
   are documented only; no autonomous recovery exists.
6. **Live update handoff and upgrade** — owner: release maintainer + device QA.
   Prerequisite: a published release with exactly one canonical
   `PhantomSU-arm64-v8a-release.apk` and valid digest, signed by the authorized
   signer; then test download progress/cancel/retry, installer review/rejection,
   cache cleanup and in-place upgrade with data intact. Do not publish an
   artifact to satisfy a test.
7. **Historical incident attribution (03:14:52Z)** — owner: `srmd`/backend
   owner. Prerequisite: backend audit records a Manager operation ID and
   confirmation/actor metadata while preserving redaction; the existing
   device audit format cannot establish the historical actor. Keep original
   evidence; do not attribute to Cancel by inference.
8. **Backend size metadata, shortcuts, applied-profile equivalence and real
   audit paging** — owners: SRM/backend and Manager owners. Prerequisites:
   trustworthy module size reporting; optional-icon user-named shortcuts with
   lock/module/stale checks; independently demonstrated applied-profile
   equivalence; stable audit cursors/gap and restart metadata if the source
   exposes them.
9. **Compose/instrumentation, automated screenshots and accessibility** —
   owner: UI/QA owner. Prerequisite: configured Compose/instrumentation test
   environment/emulator and inert fixtures; automate Home, picker, shared-UID
   review, Modules, repositories, profile comparison, backup, audit, Settings
   and lock in both navigation styles, portrait/landscape, six font scales,
   English/Chinese, TalkBack order, reduced motion and touch targets.
10. **CI execution** — owner: repository owner. Prerequisite: commit/push or
    PR (not done in this pass); monitor the non-release checks and smoke job
    through completion, retain reports and disclose skipped production gates.

## Screenshots

No new screenshots were captured in the tenth pass. Existing prior-pass
evidence remains under
`rootmgr/evidence/phantom/psu-rc-2026-12-21/` (not tenth-pass proof):
- `01-home-after-install.png`
- `54-picker-termux-review.png`
- `59-picker-reset.png`
- `95-termux-su-domain-final.png`
- `matrix-floating-portrait-1.0.png`, `matrix-standard-landscape-2.0.png`
  and the other 22 matrix captures.
- Transcripts `95-termux-su-domain-state.txt`,
  `96-module-action-su-domain-state.txt`,
  `97-boot-stage-su-domain-state.txt`,
  `98-metamount-su-domain-state.txt`.

## Two independent decisions

### 1. Functional equivalence for capabilities supported by the target mode

**Decision: partial, not yet functionally equivalent.** The target-mode
device baseline is verified only on the pass-8/9 build 37 debug artifact for
app-facing `su`, module action, boot-stage and metamodule scripts, and fresh
Zygisk stop/start. The tenth-pass Manager work closes many source/unit gaps
(explicit consent review and decision journal, update/build contract, durable
settings recovery, template provenance/refresh, module size ordering, honest
soft-restart unavailable state), but equivalence remains incomplete:
applied-profile equivalence is partial, provider metadata recovery/rollback
is missing, shortcuts are missing, real history paging/native retention is
unavailable, soft restart itself is unsupported, and WebUI, repository,
risk-review, lock, optimized-release and accessibility behavior are not
device-verified on the current tree. Do not claim full KernelSU-Next Manager
equivalence.

### 2. Distribution readiness

**Decision: not ready; keep the build internal.** P0 blockers remain:
production signing and certificate continuity, clean reproducible native build
and signed upgrade path, unresolved 03:14:52Z consent incident attribution,
device verification of consent/provider-failure states, provider metadata
loss/failed-update recovery, shrunk-release and lock device checks, and live
update handoff. The host smoke artifact is explicitly debug-signed,
nonproduction and not installed. Consent integrity, security review,
reproducibility, signed upgrades, device checks and recovery are not all
satisfied, so this tree must not be published or treated as a daily-use
release.

## Ordinary-user state on the target device

An ordinary user cannot yet install, update, recover and understand the current
state end-to-end on the target device. The installed build 37 debug artifact is
internal, the tenth-pass smoke APK has a different debug signer and cannot
update it, no published release asset exists, settings recovery is verified
only by host tests (real process-kill/UI behavior not run), and provider
metadata loss still needs manual recovery. The Manager does show clearer
consent scope, backup/recovery status, audit coverage/unknown correlation and
distinct unavailable reasons, but the provider metadata incident and
historical grant attribution remain open release blockers.
