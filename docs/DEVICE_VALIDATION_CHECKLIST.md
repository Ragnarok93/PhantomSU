# SM-G986U1 device validation checklist

## Current evidence · 2027-01-01

**Final readiness pass: BLOCKED — partial checks PASS; closed alpha remains NO-GO.**
The device observed on 2027-01-01 had installed production-package debug build 81
(`com.phantomsu.app`, versionCode 81, lastUpdateTime 2027-01-01 10:02:09, same
debug certificate, v2 only); it was not modified or launched by this pass. The
isolated acceptance build 82 (`com.phantomsu.acceptance`, versionCode 82, debug,
v2 only) was first built from the pre-lint readiness tree for the initial physical
checks, then rebuilt from the final post-lint commit (SHA-256 `78f1deb0…20e4`)
for repeated checks because the initial captures pre-dated the lint edits. The
historical recorded baseline is build 74 (versionCode 74, lastUpdateTime
2026-12-23 21:41:36); it was not present on the device during this pass. Production
was not modified, and the isolated test packages, test data and temporary files
were removed after checks. Evidence: `build/app/reports/final-readiness/`,
`consolidated/` and
[pass39-release-acceptance.md](development/pass39-release-acceptance.md).

- Isolated `com.phantomsu.acceptance` v82 (debug, v2) on the approved Galaxy S20+
  SM-G986U1, Android 13/API 33: on-device instrumentation **13/13 PASS**.
- Physical UI PASS: onboarding; Home/Modules unavailable-service guidance; English
  and Simplified Chinese at 1.3 and 2.0 font scales; floating and standard
  navigation (preference and rendered UI); backup preview and corrupt journal
  notice with bytes preserved; rotation; backgrounding and process recreation;
  static shortcut actions for Settings, Modules and Superuser; lock gate hides
  content and reports an unavailable credential. The lock screen screenshot is
  intentionally blocked by `FLAG_SECURE` and is recorded as a note.
- Remaining nonprivileged physical follow-up PASS (initial isolated build 82,
  screenshots 27–33 in `physical-final/`, retained as pre-lint historical
  evidence): onboarding completes to Home; Superuser shows the `Default root
  profile` section with `No live service — nothing to show.` and hides `Edit
  default profile` while the service is unavailable; interactive SAF export
  through Android DocumentsUI CreateDocument wrote a schema-1 backup and reported
  `Settings backup exported.`; interactive SAF import through OpenDocument opened
  the restore preview (`Schema 1 · integrity verified`, section counts,
  excluded-data notice) and `Restore selected` reported `Settings restored from
  backup.`.
- Post-lint rebuild repeat PASS (`consolidated/`, final build 82 SHA-256
  `78f1deb0…20e4`, 21 screenshots 34–49): onboarding persists `seen=true`;
  instrumentation passes **13/13** after onboarding (the fresh-install first run
  failed 11/13 only because onboarding was not complete; log retained);
  unavailable-service Superuser profile shows the notice and hides editing;
  template dialog validates `1–64` and `1–80` with en dashes and the filtered
  list shows `2 templates` / `1 of 2 templates`; SAF export writes a 1,350-byte
  schema-1 file (no auth/session/module data); after changing theme and audit
  retention, import preview shows `Settings differ (3 → 3 keys)` and `Appearance
  differs (7 → 7 keys)` in English, and `设置不同（3 → 3 个键）` / `外观不同（7 → 7
  个键）` in Chinese at 2.0 font; `还原所选` reports `已从备份还原设置。` and prefs
  confirm appearance and audit retention restored (templates kept); an injected
  corrupt recovery journal shows `Recovery journal is unreadable. Settings were
  not changed; inspect the backup journal file.` and preserves the bytes
  (SHA-256 `890cf951…038d`). Host simulation, accessibility/localization and
  recovery-reporting suites: 15 suites / 113 tests, 0 failures
  (`consolidated/host-evidence/`).
- Cleanup verified after the post-lint repeat (`consolidated/device-after-cleanup.txt`
  and `accessibility-state-after.txt`): isolated packages and test files removed,
  original downloaded file kept, production app/data inventory diff empty,
  harness hashes and PID 30629 unchanged, font 1.3 / rotation 0 / acceleration 1 /
  stay-on 0, secure accessibility settings unchanged and TalkBack absent.
- BLOCKED prerequisites (unchanged): `locksettings get-disabled=true`, fingerprint
  count 0, no credential/biometric changes allowed → real credential
  authentication, biometric success/failure/cancellation/interruption, 1/5-minute
  relocking and credential loss during grace are not tested; TalkBack package is
  absent → live focus order/announcements not tested; live profile editor/save/
  reset and live service handoff, plus the live pending-request scanner dialog,
  remain unavailable without a live root service (production helper untouched);
  prior pass results are historical only. The unavailable-service profile
  presentation and ordinary interactive SAF export/import are now PASS above.

Pass 49 recorded 13 successful device checks using a separate test app (v76) and
538 host tests across 81 suites. [Pass 51](PARITY_MATRIX.md) covered focused
Manager device checks outside the Manager UI. The interface at `35fc661` was
reviewed offscreen.

- **B3 closed by scope.** The owner chose final outcomes only. Physical confirmation
  and production behavior still need verification. Historical live-warning tests
  describe a deferred prototype.
- **B5 closed by limited acceptance.** The owner accepted the directory permissions
  recorded in Pass 45 (`0770`, GID `2000`). The check observed the end state only.
  With no matching baseline for its 279 hashes, data preservation remains unproven.
- **B6 closed by owner attestation.** The owner confirms initiating and approving
  the 2026-12-21 03:14:52 UTC Termux grant and accepts the evidence limits.
  Pass 45 confirmed the event. The log cannot identify the person or screen
  involved or show whether the permission was used. The revocation and later
  authorization are separate events.

### Current Manager UI checks

- [ ] The selected tab remains accessible in both navigation styles, including large text.
- [ ] Scrolling reaches the last item with the keyboard open and after it closes.
- [ ] Theme, language and navigation choices fit on narrow screens in both languages.
- [ ] After restoring preferences, Settings shows the restored audit history selection.
- [ ] Device credential and biometric success, cancellation, failure and interruption leave the Manager in the expected lock state. Check immediate, one-minute and five-minute relocking.
- [ ] On a test profile with no usable credential, protected content stays hidden even within a relock delay. Restoring availability requires fresh authentication.
- [ ] TalkBack announces an unsuccessful decision save. The review remains open and no action is submitted. Use an isolated fixture with synthetic history.
- [ ] The scanner status is announced once, the pending state shows no countdown and a missing result never implies safety.
- [ ] Verify the current profile UI, launcher entry points, restore flow and service handoff on the same candidate. Record the build and any skipped tests.

The [acceptance record](development/pass39-release-acceptance.md) lists the remaining
checks. The checkmarks in the following archive apply only to the earlier builds.

<details>
<summary>Previous device checks and historical acceptance criteria</summary>

## Pass 49 core functionality parity and final Manager refinement status

- **Closed alpha remains BLOCKED — internal candidate only.** Pass 49 renamed the Diagnostics soft restart to **Reload module services** (EN/ZH) with no misleading KernelSU-Next reboot wording, added ordinary WebUI downloads with explicit confirmation and Android's document picker (progress, cancel, filename validation, failure reporting, temp cleanup, no auto-open), completed independent Manager gaps, and classified kernel profiles, live SELinux policy editing, kernel feature controls and secondary users as unsupported. Fresh host gate passed: **538 tests / 81 suites** (0 failures/errors/skipped), **111 required methods once**, lint **0/70/9**, release + androidTest Kotlin compile, current + pass34 report checks, Python 20 + 9 + 5 (WSL). Device prerequisites remain unchanged (`locksettings get-disabled=true`, fingerprint count 0; credentials unchanged). Isolated `com.phantomsu.acceptance` v76 (debug cert `c5228023…70b8ae`, host SHA-256 `4eb77f8d…0658d`, test SHA-256 `b3543442…8bf94`) physical checks PASS: on-device instrumentation **13/13** (including persisted module lifecycle filter at large font, WebUI download dialogs at 2.0 font, feature availability EN/ZH at 2.0 font, backup preview excluded sections at 2.0 font, WebUI history/external links/download policy and static shortcut contract); manual checks verified reload wording/help (EN at 1.3 font; ZH at 1.3 and 2.0 font), feature availability unsupported rows, template validation/local-only notices, Chinese switch, Home without power/userspace controls and small-screen scrolling; font restored to 1.3. The isolated nonprivileged Modules page shows unavailable-service guidance without filter chips (persisted filter is covered by the on-device instrumented test). Isolated packages/temp files removed; production `com.phantomsu.app` build 74 preserved (versionCode 74, firstInstallTime 2026-12-19 23:03:41, lastUpdateTime 2026-12-23 21:41:36); lock/fingerprint/settings unchanged. Pass 47/48 evidence, Pass 40 patch/fixtures, 5,000 ms warning baseline and B6 originals preserved. B1–B4/B8 BLOCKED, B5/B6/B7 PARTIAL. B1–B8 matrix and exact owner inputs: [pass39-release-acceptance.md](development/pass39-release-acceptance.md) ([中文](development/pass39-release-acceptance_ZH.md)); evidence: `build/app/reports/pass49-parity/` (`pass49-final-acceptance-summary.json`).

## Pass 48 core functionality parity status (superseded by Pass 49; evidence retained)

- **Closed alpha remains BLOCKED — internal candidate only.** Pass 48 removed the unsupported Home power-menu/software-reboot UI after read-only evidence showed userspace reboot is unavailable (`init.userspace_reboot.is_supported` unset, app not a system package, no `REBOOT` permission), fixed remaining independent Manager gaps, and passed a fresh host gate: 520 tests / 77 suites, 102 required methods once, lint 0/70/9, release + androidTest Kotlin compile, current + pass34 report checks, Python 20 + 9 + 5 (WSL). Device prerequisites are still absent (`locksettings get-disabled=true`, fingerprint count 0; credentials unchanged). Isolated `com.phantomsu.acceptance` v75 physical checks PASS: Home has no power-menu control, Diagnostics shows the scoped `KernelSU-Next soft restart` card with accurate wording and disabled action while Shizuku is unavailable; screenshots retained. Isolated package/temp files removed; production `com.phantomsu.app` build 74 preserved (install times 2026-12-19 23:03:41 / 2026-12-23 21:41:36); lock/fingerprint/settings unchanged. Pass 47 locked-state evidence, Pass 40 patch/fixtures, 5,000 ms warning baseline and B6 originals preserved. B1–B8 and exact owner inputs: [pass39-release-acceptance.md](development/pass39-release-acceptance.md) ([中文](development/pass39-release-acceptance_ZH.md)); evidence: `build/app/reports/pass48-parity/` (`pass48-final-acceptance-summary.json`).

## Pass 47 final authentication and acceptance status (superseded by Pass 48; evidence retained)

- **Closed alpha remains BLOCKED — internal candidate only.** Device prerequisites are still absent (`locksettings get-disabled=true`, fingerprint count 0; credentials unchanged). Pass 47 ran all independently reachable locked-state checks physically on isolated `com.phantomsu.acceptance` v75 and passed: no-credential guidance and Unlock error, landscape rotation while locked, process recreation while locked (`am kill`, PID 17828→18105), protected content absent, locked screencap rc=1/0 bytes versus launcher baseline rc=0/1,401,159 bytes. Isolated package and temp files removed; production `com.phantomsu.app` build 74 preserved (install times 2026-12-19 23:03:41 / 2026-12-23 21:41:36); rotation, font and accessibility settings restored. Credential/biometric success, cancelled/failed/interrupted authentication, automatic relock after backgrounding and enrolled-biometric-unavailable checks remain NOT TESTED. No application, test or native source changed; Pass 40 patch/fixtures, 5,000 ms warning baseline, B6 originals and Pass 44 gate baseline preserved; no Manager-only defect found. B1–B8 matrix and exact owner inputs: [pass39-release-acceptance.md](development/pass39-release-acceptance.md) ([中文](development/pass39-release-acceptance_ZH.md)); evidence: `build/app/reports/pass47-auth-acceptance/` (`pass47-final-acceptance-summary.json`).

## Pass 46 final security and reliability acceptance status (superseded by Pass 47; evidence retained)

- **Closed alpha remains BLOCKED — internal candidate only.** Pass 46 froze feature work and the release verifier, completed the B4 technical review (patch unapplied; privileged diff empty), passed 116 focused fixture tests / 15 suites for Manager recovery/migration, warning semantics and lock gate, preserved Pass 42–44 physical evidence, and confirmed device prerequisites remain absent for real credential/biometric checks (`locksettings get-disabled=true`, fingerprint count 0; credentials unchanged). Installed `com.phantomsu.app` build 74 preserved (versionCode 74, install times 2026-12-19 23:03:41 / 2026-12-23 21:41:36). B1–B8 matrix and exact owner inputs: [pass39-release-acceptance.md](development/pass39-release-acceptance.md) ([中文](development/pass39-release-acceptance_ZH.md)); evidence: `build/app/reports/pass46-final-acceptance/` (`pass46-final-acceptance-summary.json`).

## Pass 44 final physical Manager acceptance status (superseded by Pass 46; evidence retained)

- **Closed alpha remains BLOCKED — internal candidate only.** Pass 44 completed the independently achievable physical Manager checks on the attached Galaxy S20+ SM-G986U1 (Android 13/API 33, `G986U1UESCHXL1`) with the isolated nonprivileged `com.phantomsu.acceptance` v75 + `com.phantomsu.acceptance.test` pair (pre-fix host APK `f4a6fb73…3734`, fixed host APK `89e06f4d…8e6c`, test APK `86768b19…8d58`, debug cert `c5228023…70b8ae`). Installed `com.phantomsu.app` build 74 preserved unchanged (versionCode 74, firstInstallTime 2026-12-19 23:03:41, lastUpdateTime 2026-12-23 21:41:36). Both isolated packages and device-external files removed; launcher has no acceptance shortcut/app; TalkBack uninstalled for user 0 and accessibility settings restored (CircleToSearch only, accessibility off, touch exploration off); `locksettings get-disabled true` unchanged; no credential, privileged file or production data changed. Recovery proposal patch/fixtures preserved unapplied; B6 incident unresolved.
- **One UI Home shortcuts/custom icons (synthetic inventory):** production `refreshDynamicShortcuts` published alpha red custom, beta blue custom, gamma green custom, delta fallback (`maxShortcutCountPerActivity=15`). Long-press popup showed static Superuser/Modules (fallback) + dynamic alpha (red) and beta (blue); pinned both to home screen; pixel counts confirmed 19,259 red (#ff0000 19,167) and 19,259 blue (#0000ff 19,167); pinned alpha opened MainActivity shortcut review for Module alpha with no privileged action. Limit: popup showed 4 rows only; gamma/delta launcher rendering not observed.
- **Real TalkBack (Samsung 13.5.02.8):** installed for user 0 with `cmd package install-existing`, enabled alongside CircleToSearch, confirmed bound; keyboard navigation moved accessibility focus with blue highlight and SamsungTTS announcements across Settings controls; ENTER toggled and restored the focused switch; labels/states verified. Limit: ADB-injected taps/swipes bypassed TalkBack touch exploration; physical finger gestures not verified. Restored to TalkBack `installed=false` and original accessibility settings.
- **Credential/biometric authentication:** NOT TESTED: no secure lock (`locksettings get-disabled=true`, `CredentialType None`, fingerprints 0); credentials not changed. FLAG_SECURE lock-gate test passed: protected content hidden, host screencap 0 bytes rc 0, shell screencap failed rc 1 with 0-byte file. Owner must configure a secure lock and enroll biometrics (or authorize a temporary credential) for unlock/cancel/relock checks.
- **Network downloads and Manager defect:** module failure/retry passed; self-update loopback progress/failure/cleanup passed. Reproducible defect: stalled cancel waited for read timeout pre-fix (module 3044 ms, zips=1, dialog open; self-update 1504 ms, filesLeft=1). Fixed with `withCancellableResponse` and body-closing `DownloadResponse.close()` in `PublicHttp.kt`, `RepositoryInstall.kt`, `ManagerUpdate.kt`, `UpdateChecker.kt`; host regression tests added. Post-fix: module cancel 112 ms (zips=0), self-update cancel 2 ms (filesLeft=0), failure/retry and progress regressions passed.
- **Host gate:** Fresh Pass 44 gate on a clean unpatched tree passed (exit 0, 6m59s): 515 tests / 77 suites (0 failures/errors/skipped), 96 required methods once, lint 0/70/9 (79 issues), release + androidTest Kotlin compile, current and pass34 report checks PASS, Python 20 + 5 (WSL) PASS.. Evidence: `build/app/reports/pass44-device-acceptance/` (`pass44-device-evidence.json`, instrumentation logs pre/post fix, TalkBack logs/UI dumps, shortcut dumps, launcher/TalkBack/lock screenshots, cleanup log) and `build/app/reports/pass44-final-acceptance-summary.json`.
- **B1–B8 current status:** B1 PARTIALLY RESOLVED; B2 PARTIALLY RESOLVED; B3 PARTIALLY RESOLVED; B4 PARTIALLY RESOLVED (patch/fixtures preserved unapplied); B5 PARTIALLY RESOLVED; B6 OUTSTANDING (attribution unresolved, originals preserved); B7 PARTIALLY RESOLVED (Pass 44 added One UI Home pin/custom icons, real TalkBack keyboard path, FLAG_SECURE and fixed download cancellation; remaining real credential/biometric auth, physical finger TalkBack gestures, live privileged service/install handoff, privileged provider/migration and production artifact); B8 PARTIALLY RESOLVED (Pass 44 host gate current; production release artifact/signing/final gate absent). Closed alpha remains BLOCKED. Full matrix: [docs/development/pass39-release-acceptance.md](development/pass39-release-acceptance.md) ([中文](development/pass39-release-acceptance_ZH.md)).

## Pass 43 remaining physical Manager acceptance status (superseded by Pass 44; evidence retained)

- **Closed alpha remains BLOCKED — internal candidate only.** Pass 43 completed the remaining independent Manager checks on the attached Galaxy S20+ SM-G986U1 (Android 13/API 33, `G986U1UESCHXL1`) with the isolated nonprivileged `com.phantomsu.acceptance` v75 + `com.phantomsu.acceptance.test` pair (host APK SHA-256 `fe03c6fb…38fc4`, test APK `37f42a1f…2c3b`, debug cert `c5228023…70b8ae`). The installed `com.phantomsu.app` build 74 was preserved unchanged (versionCode 74, firstInstallTime 2026-12-19 23:03:41, lastUpdateTime 2026-12-23 21:41:36). Both isolated packages, device external files, Windows/WSL temp copies and scan helpers were removed; device settings unchanged (font_scale 1.3, auto-rotate 1, rotation 0, CircleToSearch accessibility service with accessibility disabled, `locksettings get-disabled true`); no credential, privileged file or production data changed.
- **Dynamic launcher shortcuts (synthetic inventory):** production `refreshDynamicShortcuts` passed: `maxShortcutCountPerActivity=15`, capacity 12; 4 eligible entries (`alpha/beta/gamma/delta`) published from 7 modules, disabled/pending-removal/no-webui excluded and stale entry retired; labels and launch intent extras matched; custom PNG input and fallback accepted; unavailable inventory no-op; overflow capped at 12. `dumpsys shortcut` showed 4 dynamic + 3 static (7 total) while published, 3 static after the update tests. Launcher-side icon rendering and One UI Home pinning NOT observed.
- **Update download/cancel/conflict/cleanup (harmless in-memory ZIPs, fake gateway/downloader; no network/Shizuku/root):** 6/6 methods passed: review+cancel never handed off and removed the archive; confirm double-tap handed off once and removed the archive; cancel during gated download removed the partial archive; versionCode conflict at font_scale 2.0 blocked with heading/error semantics and disabled Install, Cancel removed the archive; module-id conflict blocked and cleaned; stale selection at Confirm discarded the archive with zero handoffs. Screenshots 1080x2400 captured.
- **Accessibility/authentication:** 2.0 font blocked review heading/error semantics passed on device. TalkBack NOT tested: `com.samsung.android.accessibility.talkback` not listed for user 0, `accessibility_enabled=0`, only CircleToSearch service. Real credential/biometric cancellation NOT tested: `locksettings get-disabled=true`; credentials not changed.
- **Defects:** no Manager production defect found; no production or repository test code changed in Pass 43 (harness only under `build/app/reports/pass43-device-acceptance/`). Pass 42 fresh host gate remains current (512 tests/77 suites, 96 required methods once, lint 0/70/9, report checks, Python 20+5). Evidence: `build/app/reports/pass43-device-acceptance/` (`pass43-device-evidence.json`, `instrumentation/` 7/7, `screenshots/`, shortcut dumps, cleanup log) and `build/app/reports/pass43-final-acceptance-summary.json`.
- **B1–B8 current status:** B1 PARTIALLY RESOLVED; B2 PARTIALLY RESOLVED; B3 PARTIALLY RESOLVED; B4 PARTIALLY RESOLVED; B5 PARTIALLY RESOLVED; B6 OUTSTANDING (attribution unresolved, originals preserved); B7 PARTIALLY RESOLVED (Pass 43 added synthetic dynamic shortcuts and update download/cancel/conflict/stale/cleanup; remaining real credential/biometric cancel, physical TalkBack, One UI Home pin/icon rendering, privileged provider/migration and production artifact); B8 PARTIALLY RESOLVED (Pass 42 host gate current; production release artifact absent). Closed alpha remains BLOCKED. Full matrix: [docs/development/pass39-release-acceptance.md](development/pass39-release-acceptance.md) ([中文](development/pass39-release-acceptance_ZH.md)).

## Pass 42 final on-device acceptance status (superseded by Pass 43; evidence retained)

- **Closed alpha remains BLOCKED — internal candidate only.** Pass 42 ran authorized physical checks on the attached Galaxy S20+ SM-G986U1 (Android 13/API 33, `G986U1UESCHXL1`) with an isolated nonprivileged `com.phantomsu.acceptance` v75 + `com.phantomsu.acceptance.test` pair. The installed `com.phantomsu.app` build 74 was preserved unchanged (base SHA-256 `cb8d5023…93bd`, versionCode 74, firstInstallTime 2026-12-19 23:03:41, lastUpdateTime 2026-12-23 21:41:36). All isolated packages, device temp files, test backups and injected journals were removed; device settings were restored exactly (font_scale 1.3, auto-rotate 1, rotation 0, accessibility CircleToSearch service with accessibility disabled, brightness 117); no credentials, privileged production code or existing production data changed.
- **Signing facts corrected (read-only pull).** Installed base APK cert SHA-256 `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae`, `CN=Android Debug`, RSA 2048, v2 true / v1 and v3 false; byte-identical to local debug74 and matching local release74 (debug-signed), androidTest75 and isolated APKs. Earlier `77de8d0`/`63a805c9` values were dumpsys strings, not certificate prefixes. Continuity is established for the installed debug build and local debug/test artifacts; production release signing credentials/keystore remain absent and local release artifacts are v2-only debug builds.
- **Prepared instrumentation executed on device.** Initial 6/7; `blockedUpdateReviewCannotConfirmAndAnnouncesError` failed because two nodes carry `Installation blocked` (heading label plus error-annotated status line). Fixed the test selector to require `SemanticsProperties.Error` (test-only change in `app/src/androidTest/kotlin/com/srm/manager/ui/ManagerAcceptanceInstrumentedTest.kt`); final 7/7 pass across `ManagerAcceptanceInstrumentedTest` and `ShortcutDialogInstrumentedTest`. No Manager production defect was found. Evidence: `build/app/reports/pass42-device-acceptance/instrumentation-fixed/` and original failure log in `instrumentation/`.
- **Manual and physical checks observed on attached display:** cold launch 1206 ms with onboarding then Home; warm/HOT launch 58 ms; Home/Superuser/Modules/Settings navigation; Back from Settings→Home and Back from Home→launcher; rotation 1080x2400→2400x1080 preserving Modules; font_scale 2.0 and EN/ZH in-app localization without crash; three static shortcuts registered and cold-launched to exact pages without actions; process kill/recreation restored the Settings page; lock toggle disabled with no-credential message (real credential/biometric cancellation NOT tested — no secure lock configured and credentials were not changed); Settings backup export and selective import through real DocumentsUI (appearance-only restore then manager-only restore verified in preference files; exported file removed); injected interrupted-restore journal recovered once with notice, restored appearance and deleted journal; isolated `com.phantomsu.acceptance` v74→v75 in-place upgrade preserved firstInstallTime `2026-12-27 16:14:25`, updated lastUpdateTime, left file/prefs snapshots identical and did not replay onboarding. TalkBack NOT tested: `com.samsung.android.accessibility.talkback` is installed=false for user 0 and secure-setting enable was reverted; accessibility settings restored. Evidence: `build/app/reports/pass42-device-acceptance/pass42-device-evidence.json` and logs/screens/XML under that directory.
- **Timed-warning physical fixture (inert, provisional, not production wiring):** `build/app/reports/pass42-device-acceptance/PhysicalRiskPromptTest.kt` passed 3/3 methods on the physical display: 0:05→0:03 after 1200 ms simulated delay, expiry with no approval, no confirmation control while waiting, conflicting deadline late confirmation closed/unconfirmed, on-time 4900 ms confirmation delivered 5400 ms showing recorded-awaiting-result then delayed confirmed final result, backgrounding preserved deadline, rotation 2400x1080 preserved state, and unavailable status. Harness-only rotation fixes were required (attempts 1–4 logs retained); no Manager production change. Production UI remains unwired; B3 owner decisions still required.
- **Recovery/security fixtures fresh:** current tree module reliability 33/19 fail, interruption 54/33 fail, metadata 39/17 fail, interruption C 26/13 fail; existing module_install 15 cases and soft_reboot 70 checks pass. Disposable patched copy only: 33/0, 57/0, 39/0, 26/0 (155 checks) plus existing 15 cases/70 checks pass. `docs/development/pass40-reliability-fix-proposal.patch` still applies cleanly and is NOT applied; `git diff` for privileged files is empty. Audit evidence hashes unchanged (`ba101f8a…`, `22ea0e29…`) and attribution remains unresolved; original evidence preserved.
- **Fresh host gate:** attempt 1 failed with `Gradle build daemon disappeared unexpectedly` during `:app:testDebugUnitTest` (likely memory pressure in 8 GB WSL; orphan worker killed; log `host-gate-attempt1-daemon-crash.log`). Attempt 2 with `--rerun-tasks --console=plain --no-daemon --max-workers=1` passed with BUILD SUCCESSFUL in 19m41s: 512 JVM/Robolectric tests in 77 suites (0 failures/errors/skipped), 96 required methods once, lint 0 errors / 70 warnings / 9 hints (79 issues), `:app:compileReleaseKotlin`, `:app:compileDebugAndroidTestKotlin`, current/pass-34 report checks, 20 report-check Python tests and 5 physical-runner Python tests (WSL; Windows Python failed only on fake `adb` exec bits). Evidence: `host-gate.log`, `pass42-host-summary.json`, `pass42-host-archive-summary.json`.
- **B1–B8 current status:** B1 PARTIALLY RESOLVED (debug continuity proven; production v2/v3 signing missing); B2 PARTIALLY RESOLVED (isolated synthetic upgrade passed; production upgrade outstanding); B3 PARTIALLY RESOLVED (physical provisional warning passes; owner decisions/production wiring outstanding); B4 PARTIALLY RESOLVED (unapplied patch; disposable fixtures pass); B5 PARTIALLY RESOLVED (fixture only; device GID/migration outstanding); B6 OUTSTANDING (attribution unresolved, originals preserved); B7 PARTIALLY RESOLVED (7/7 prepared methods, manual checks, physical warning harness and isolated upgrade pass; real credential/biometric cancel, TalkBack, live update flows, dynamic launcher shortcuts, privileged checks and production artifact remain); B8 PARTIALLY RESOLVED (fresh host gate/report passed; production release artifact absent). Closed alpha remains BLOCKED. Full matrix: [docs/development/pass39-release-acceptance.md](development/pass39-release-acceptance.md) ([中文](development/pass39-release-acceptance_ZH.md)).

## Pass 41 historical acceptance status (no device run; superseded by Pass 42 — `77de8d0`/`63a805c9` were not certificate prefixes)

- **Closed alpha remains BLOCKED — internal candidate only.** No phone command, installation, APK build, data clear, credential/signing change or device change was made. All prior local changes are preserved on uncommitted `Release-Candidate` (HEAD `9261009823d5f79ddfe877715ebc650153a78fa3`).
- **Fresh host gate:** 512 JVM/Robolectric tests in 77 suites (0 failures/errors/skipped), 96 required methods once, lint 0 errors / 70 warnings / 9 hints (79 issues; prior 62/9; +8 `GradleDependency` advisories on unchanged dependencies), `:app:compileReleaseKotlin`, `:app:compileDebugAndroidTestKotlin`, current/pass-34 report checks, 20 report-check Python tests and 5 physical-runner Python tests passed. Manager-only fixes: conflicting-deadline late confirmation stays closed/unconfirmed; downloaded archive cleanup covers cancellation; update review re-verifies fresh installed-enabled `versionCode`/detail before review and before the single confirm handoff, discarding archives on stale/cancel/fail. New tests pass (`RiskPromptTrackerTest` 12, `ModuleUpdateReviewTest` 11, `ModuleUpdateTest` 8); 5,000 ms baseline and conservative unavailable/expired/conflicting behavior preserved.
- **P0 interruption fixtures (isolated, nonprivileged):** new `srm/tests/interruption_recovery_test.sh` (57 checks) and `srm/tests/test_soft_reboot_interruption.c` (26 checks) cover unexpected termination during replacement/restore, repeated recovery attempts and conflicting recovery data; retained 33-check module and 39-check metadata fixtures are unchanged. Current tree: retained fail 33/19 and 39/17, new interruption fail 54/33 and 26/13, existing `module_install_test.sh` 15 cases and `test_soft_reboot` 70 checks pass. Disposable `/tmp` patched copy only: retained 33/0 and 39/0, interruption 57/0 and 26/0, existing 15 cases and 70 checks pass. Proposal finalized for review; patch is NOT applied and privileged files have empty `git diff`.
- **P2 fresh read-only facts:** signing env vars unset, no keystores in repo, `local.properties` only SDK/NDK paths; local release/debug/androidTest APKs share debug cert `c5228023…70b8ae` (v2 only), production config enables v2/v3; installed build 74 prefix `77de8d0…` and CI build 75 prefix `63a805c9…` differ; full installed cert still unavailable. Original incident evidence unchanged (`ba101f8a…`, `22ea0e29…`; empty evidence diff).
- **B1–B8:** B1 OUTSTANDING; B2 OUTSTANDING; B3 OUTSTANDING; B4 PARTIALLY RESOLVED (fixtures + finalized unapplied patch; approval, native rebuild and device check needed); B5 PARTIALLY RESOLVED (boot-hook `prepare` 0737→0770 isolated fixture case 14 passes preserving content and nested mode; GID/device verification needed); B6 OUTSTANDING; B7 OUTSTANDING; B8 PARTIALLY RESOLVED (fresh worktree host gate/report pass; release build and post-B1–B7 gate remain). None fully resolved.
- **Prepared physical instrumentation unchanged:** seven inert methods (five `ManagerAcceptanceInstrumentedTest` + two `ShortcutDialogInstrumentedTest`) compile via fresh `:app:compileDebugAndroidTestKotlin`; runner tests 5/5. They have **not** run on a device. **Owner authorization is still required** for: an approved device/clone and compatible release-signed artifact for `adb install -r` + physical checks (B2/B7); real lock credentials/biometric cancellation, One UI Home/static and dynamic shortcuts/custom icons/power-menu review; TalkBack 2.0 font EN/ZH and touch targets/orientation; real document-provider export/import and process interruption; update download/cancel/conflict/rotation/process loss; synthetic-provider update rollback and directory migration before/after mode/GID/content hashes; risk-gate Volume Down/CLI timing observations; and B6 independent attribution evidence or explicit residual-risk acceptance. Do not uninstall, clear data, edit live grants/policy or replace credentials.
- **Evidence:** `build/app/reports/pass41-final-acceptance-summary.json`, `pass41-host-summary.json`, `pass41-host-archive-summary.json`; matrix in [docs/development/pass39-release-acceptance.md](development/pass39-release-acceptance.md).

## Pass 40 prepared physical acceptance and isolated fixtures (not run on device) (historical)

- **No phone command, install, data clear, credential change or signing-key change was made.** Closed alpha stays BLOCKED; B1–B8 below remain the gate. The historical authorization incident remains an open security concern (B6) and its original evidence is unchanged.
- **Prepared inert physical instrumentation:** `ManagerAcceptanceInstrumentedTest` adds five checks: manifest/static-shortcut navigation mapping without launching an action; lock-gate content hiding, 2.0 font and accessible credential-unavailable error; enabled update-review confirm/cancel callbacks at 2.0 font; blocked update-review disabled confirm with error semantics; and settings recovery using in-memory preferences plus a temporary sandbox removed after the test. Existing `ShortcutDialogInstrumentedTest` keeps its two fake-publisher methods. `tools/physical_ui_tests.py` now runs all seven methods across both classes, rechecks the installed pair before each method and stops on failure; pair-only, dry-run and explicit-target behavior is unchanged. `:app:compileDebugAndroidTestKotlin` and the host Python runner tests pass; the instrumentation has not run on a device. Real One UI Home, credentials/biometric prompts, TalkBack/touch targets/orientation, document provider/process loss, update download and release install/upgrade still need approved-device observation.
- **Isolated nonprivileged fixtures:** `srm/tests/module_install_test.sh` passes all 15 cases, including case 14 (boot prepare repairs legacy `0737` module directories to `0770`, preserves file hashes and nested mode) and case 15 (failed update during customize leaves installed provider files and disable flag unchanged). `srm/tests/test_soft_reboot.c` passes 70 checks, including executing the real Zygisk Next abort-cleanup shell command in a temporary tree (marker removed, `module.prop` restored, backup and unrelated files preserved). `BackupStorageTest` passes 4 cases, including new all-section journal recovery with unrelated preferences preserved and selective settings restore that leaves other sections intact. These are host fixtures only; group ownership 2000, real service restart and device observations remain unverified.
- **New defects found; production code was not changed under the freeze:** (1) `srm/tools/module_install.sh` removes `$DEST` before `mv "$STAGE" "$DEST"`; an isolated activation failure probe leaves `modules/zygisksu` missing and loses its metadata and user data. The old module must be preserved and restored or left in a recoverable backup on activation failure. (2) `srm/src/soft_reboot.c` deletes the Zygisk Next abort marker before copying `module.prop.orig`, and ignores a failed copy with `|| true`; a read-only fixture reports `abort_marker=cleared` while `module.prop` still contains the exit text. B4 remains open. The code for B4/B5 already exists on HEAD, so earlier wording that no implementation existed was inaccurate; only the isolated-fixture portions are now demonstrated, with the two defects above still blocking B4.

- **Pass 40 reliability regression fixtures (test-only; production code NOT changed):** Added `srm/tests/module_install_reliability_test.sh` (33 checks, including existing recovery path collision and move-aside failure) and `srm/tests/test_soft_reboot_recovery.c` (39 checks, including stale restore temp and interrupted recovery states). Current tree: module fixture **FAIL — 33 checks, 19 failed** (failed replacement loses module directory, hashes, tree and recovery copy; no restoration report; collision continues and preserve failure is not handled); metadata fixture **FAIL — 39 checks, 17 failed** (read-only copy reports success, deletes abort/injecting markers, leaves exit text in `module.prop`; missing backup silently succeeds; interrupted states are not verified). Settings interrupted-recovery regression now also checks SHA-256 journal/snapshot hashes; targeted `BackupRecoveryTest` (12 tests) and `BackupStorageTest` (4 tests) pass. Proposed production edits are in `docs/development/pass40-reliability-fix-proposal.md` and `.patch`; they are NOT applied, and `git diff` for `srm/tools/module_install.sh` and `srm/src/soft_reboot.c` is empty. In a disposable `/tmp` patched copy only: module fixture **PASS — 33 checks, 0 failed**, metadata fixture **PASS — 39 checks, 0 failed**, existing `module_install_test.sh` 15 cases PASS and existing `test_soft_reboot` 70 checks PASS. B4 stays open until owner review, implementation, native rebuild and device checks. Manager instrumentation is preserved unchanged: `:app:compileDebugAndroidTestKotlin` passes and `tools/test_physical_ui_tests.py` passes 5/5; the seven methods remain prepared only, not run on device.
- **Release readiness:** closed alpha remains **BLOCKED**. The two B4 reliability defects now have failing regression fixtures and need a separately reviewed fix; B1, B2, B3, B5, B6, B7 and B8 remain open. The historical authorization incident (B6) stays unresolved; original evidence hashes are unchanged (`ba101f8a…`, `22ea0e29…`). No device data or credentials were changed.

## Pass 39 closed-alpha acceptance prerequisites (prepared only, not run)

- **Candidate stays internal; closed alpha is BLOCKED.** The definitive gate is [docs/development/pass39-release-acceptance.md](development/pass39-release-acceptance.md). No phone command, installation, removal, data clear, credential change or signing-key change was made in Pass 39. Never uninstall the existing app or clear its data.
- **Before physical checks:** B1 signing continuity/production signing and B2 data-preserving upgrade must close first. The release APK must carry versionCode greater than installed build 74 and any installed test build, with a certificate matching build 74 (Pass 42 read-only pull: full certificate SHA-256 `c5228023…70b8ae`; earlier `77de8d0…` was a dumpsys value, not a certificate prefix) or an approved v3 rotation lineage containing it. The last local release APK is debug-signed `c5228023…70b8ae` and cannot update the phone's build 74. Signing values are absent and release packaging fails closed; do not replace credentials.
- **Upgrade acceptance:** `adb install -r` only on an approved target or clone. Verify `firstInstallTime` unchanged, `lastUpdateTime` updated, onboarding not repeated, and appearance/language/settings, repository sources, templates, backup journal and schema 1 data survive. Verify grants, policy, modules and audit state are unchanged unless the approved plan allows otherwise. Run a fresh-install check on a disposable approved target.
- **Recovery and migration:** verify interrupted settings restore/process loss with a synthetic backup and real document provider (one-time recovery, retained settings, corrupt-journal text EN/ZH); verify provider metadata rollback after a failed synthetic-provider update; verify approved directory migration from `0737` to source `0770`/GID 2000 with before/after mode and content hashes. Preserve data; never edit live grants or policy outside the approved plan.
- **Navigation, shortcuts and accessibility:** verify One UI Home static Superuser/Modules/Settings shortcuts, cold/warm launch, `onNewIntent`, Back, duplicate delivery, cancelled unlock, rotation, process loss; dynamic WebUI shortcut with custom icon/fallback, capacity/three reserved static slots, stale retirement, user pins and stale icon callback; Home power-menu review only; TalkBack labels/focus/actions/errors in English and Simplified Chinese, 2.0 font both orientations and touch targets.
- **Update review and risk gate:** verify a real synthetic-module update download, cancel, conflict/stale case, rotation/process loss, double tap, at most one handoff and temp archive cleanup; verify scanner switch, structural block, 5-second CLI timing, physical Volume Down confirm/timeout, blocked item with no confirm control, and that never-confirmed/exit-0 results are not treated as approval. If the timed prompt is approved and wired (B3), keep simulated UI timing, live delivery, CLI timing and physical confirmation as four separate evidence rows; concurrent live reads must be measured independently. Do not mark the live prompt or physical confirmation passed before implementation and measurement.
- **Audit attribution and evidence:** resolve the historical `03:14:52Z` Termux grant actor with independent trusted evidence or record explicit owner acceptance of the residual risk while preserving the original evidence. Read-only source review found line 8318's PID is a kernel `SO_PEERCRED` client PID and that both the Manager gateway and other uid-2000 shell paths log the same line; the raw local capture lacks line 8318, so attribution remains unresolved. Record each physical observation with build SHA-256, signer prefix, date and synthetic fixture; host, Robolectric, emulator and activity-recreation results never count as device acceptance.
- **Review package:** complete design documents, Manager diff and redacted reports are indexed in `build/app/reports/pass39-review/REVIEW_PACKAGE.md`; host fixture evidence is in `build/app/reports/pass39-release-acceptance-summary.json`. Host checks on Pass 39: 506 tests / 77 suites and release Kotlin compile were re-run and passed; 96 required methods once; report checks and 20 Python checks passed; fresh `:app:lintDebug` rerun passed in 6m29s with 0 errors / 62 warnings / 9 hints (71 issues), and refreshed current and pass-34 report checks pass. The final release-tree gate and lint rerun remain required after B1–B7 changes (B8). Read-only certificate metadata and audit investigation records are in `build/app/reports/pass39-certificate-metadata.json` and `pass39-audit-attribution.json`.

## Pass 38 independent Manager verification

- No phone command, installation, removal, data clear, launcher, module or settings change was made. Do not uninstall the existing app or clear its data. The last recorded S20+ build is 74 (signer begins `77de8d0`); CI build 75 debug signer begins `63a805c9`. Production signing, data-preserving upgrade, signing continuity, provider rollback, directory migration (`0770`/GID 2000 vs `0737`), historical `03:14:52Z` audit attribution and current-build physical acceptance remain open.
- Host verification on `9261009` plus pass-38 uncommitted tree: 506 JVM/Robolectric tests in 77 suites (0 failures/errors/skips), lint 0 errors / 70 warnings / 9 hints (CI historical 0/71/9 separate), `:app:compileReleaseKotlin` passes, current report checker 506/77/96 methods once, `--profile pass34` passes the current report as a subset, synthetic historical 403/62/56 accepted by pass34 and rejected by current, Python tests 20 pass. Before additions, 453 tests in 69 suites and 68 required methods were reported with 19 Python checks; a concurrent baseline run had one transient `LocalizationTest` failure while EN strings preceded ZH strings and is not used as PASS. Host checks are not physical acceptance.
- **Open — timed warning:** Manager-only fake-clock model/dialog and Compose/lifecycle tests are host-tested but unwired; design approval is not recorded. Keep simulated rendering, live delivery, CLI timing and physical confirmation as four distinct evidence rows; concurrent live reads remain unverified unless measured independently. Do not mark the live timed warning passed. Device observation checklist (prepared only, not run):
  - [ ] Baseline first frame at 1,200 ms with deadline 5,000 ms: observe at most 3,800 ms remaining (countdown never exceeds `0:03`), record the lost 1,200 ms, and verify no visible frame closes the window at 5,000 ms without claiming a final outcome.
  - [ ] First event at or after 5,000 ms: observe no actionable prompt and no restarted timer; show that the window closed and keep the outcome unknown until a valid result.
  - [ ] Confirmation at 4,900 ms whose result arrives at 5,400 ms: preserve the on-time confirmation; show completion only if the result establishes it.
  - [ ] Confirmation boundary: 4,999 ms accepted as on time; 5,000 ms and 5,001 ms closed and never approved or completed.
  - [ ] Two queued items with a delayed first event: show only the active item with its own reason and countdown; never transfer the other item's result, reason or countdown.
  - [ ] Stale scan, prior session, missing fields, invalid deadline or malformed record: clear the prompt and show unavailable with no confirmation control; never infer safe or success.
  - [ ] Background, return, rotation and process recreation: stop visible updates while hidden, refresh on return against the original deadline, and never extend or replay an action.
  - [ ] Blocked item: show the reason with no confirmation action.
  - [ ] Separate evidence: record simulated UI timing, real Manager delivery, CLI timing and physical confirmation separately. Measure concurrent live reads independently before marking them verified.
  - [ ] Optional separately simulated 1,000 ms render grace remains a review question, not production behavior; do not expect it on device unless separately approved and implemented.
- **Open — device checks for pass-38 host work:** update-review cleanup/cancellation/rotation, One UI Home shortcuts and `onNewIntent`, real credential cancellation, rotation/process loss, dynamic shortcut icons/limits, power-menu navigation, provider recovery/rollback, real document provider and TalkBack/2.0 font EN/ZH remain unverified on a device.
- **Open — upstream evidence:** v3.4.2 `SuperUser.kt` 177–184 routes to `AppProfileScreenDestination(app)`; `AppProfile.kt` 199–235 is general Manager UI with embedded Default/Template/Custom choices. Effective profile enforcement is separate and unsupported; compare tasks/outcomes before counting consolidated screens as gaps.

## Historical pass 37 Manager parity checks

- No phone command, installation, removal, data clear, launcher, module or settings change was made. Do not uninstall the existing app or clear its data. The last recorded S20+ build is 74 (signer begins `77de8d0`); CI build 75 debug signer begins `63a805c9`. Production signing, data-preserving upgrade and current-build physical acceptance remain unproven.
- Host verification on `9261009` plus pass-37 working tree: 453 JVM/Robolectric tests in 69 suites (0 failures/errors/skips), lint 0 errors / 70 warnings / 9 hints, `:app:compileReleaseKotlin` passes, current report checker passes with 68 named methods once, archive `--profile pass34` passes with 56 methods, and `tools/test_report_check.py` passes 19 tests. Host checks are not physical acceptance.
- **Open — risk warning:** the live prompt/countdown is not implemented pending design approval; only scanner switch and final-result classification are host-tested (see the design proposal). Do not mark the timed warning as passed.
- **Open — downloaded update review:** remote label/source host, numeric-code comparison, conflict blocking, retry/cancel and single handoff are host-tested. Physical update, rotation/background dismissal, interrupted download and process loss are not checked.
- **Open — shortcuts/navigation:** static and dynamic shortcut mapping/planning and power-menu availability are host-tested. One UI Home, TalkBack, real credentials, process loss and custom icons are not checked.

Use only synthetic fixtures on an approved target. Keep each observation separate from host tests.

### Pass 37 physical checklist (all open)

- [ ] **One UI Home static shortcuts:** long-press the PhantomSU icon and open Superuser, Modules and Settings shortcuts. Expected: each opens the matching page (`Apps`, `Modules`, `Settings` in the app) after unlock; Back returns normally; cold and warm launches, rotation, cancelled unlock and duplicate intents do not run any action. Host mapping expects `ACTION_SUPERUSER`→Apps, `ACTION_MODULES`→Modules, `ACTION_SETTINGS`→Settings and unknown/null actions do nothing.
- [ ] **Dynamic WebUI shortcuts:** with a synthetic module that has WebUI enabled, open the existing shortcut review screen and pin it. Expected: the shortcut appears with a custom icon or the fallback; disabling/removing the module retires only managed WebUI entries; user-pinned Action/WebUI shortcuts remain; the launcher limit reserves three static slots; stale icon callbacks do not overwrite a newer icon.
- [ ] **Home and Diagnostics power controls:** confirm Home has no power-menu button and no Android userspace reboot control. In Diagnostics, confirm the scoped "Reload module services" card says it runs cleanup hooks, pending module removals and module stages only, that Android does not restart, and that an unavailable service disables the action. Pass 49 isolated v76 check already PASS for the disconnected state in EN at 1.3 font and ZH at 1.3 and 2.0 font; live service reload remains open.
- [ ] **Risk protection status:** open Settings and a local/catalog/remote-update review. Expected: scanner enabled, disabled and unknown states match `ksud module risk status`; a disabled/unknown scanner shows a warning; an unscanned package is never labelled safe.
- [ ] **Timed risk warning (blocked on design approval):** after approval, install a synthetic Low/Medium-risk ZIP. Expected: the prompt shows the affected item, reason and remaining time from the authoritative `srmd` deadline before expiry; Volume Down confirms, no input expires, rotation/backgrounding and two queued items keep the correct deadline, a missing event never becomes approval and a blocked item offers no confirmation. Record CLI timing and physical Volume Down checks separately. Current status: not implemented; do not pass.
- [ ] **Real credential and process-loss flows:** verify real credential prompts on the lock screen, cancelled unlock, rotation, recent-app privacy, TalkBack announcements in English and Simplified Chinese, and process loss during review/update/shortcut navigation. Expected: protected content stays hidden on cancellation, pending navigation resumes only after unlock, and no action runs automatically.
- [ ] **Interrupted settings recovery and large fonts:** confirm interrupted settings recovery, long labels and 2.0 font scale in both orientations with TalkBack. Expected: recovery notice appears once, export/import remains reachable and stale previews cannot overwrite newer values.
- [ ] **Backup distinction:** verify settings backup excludes live authorizations and secrets and is separate from upstream module and allowlist backup. Expected: no live authorization or secret is exported; module/allowlist backup is a distinct action.

## Pass 34 audit export decision

- No compatible, owner-approved current-source debug host and matching test APK pair exists. The installed Manager remains build 45. The missing prerequisite is recorded once in [pass 33](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass33.md); no phone command, preflight rerun, install, removal, data clear, key, launcher, module or settings change was made. No further device checks are scheduled until that input changes.
- Host verification on code `98275c3`: 427 tests in 65 suites (0 failures/errors/skips), lint 0 errors / 70 warnings / 9 hints, release Kotlin compile, current report checker PASS and both Python suites pass. New `AuditExportTest` cases verify Audit export text and JSON bytes and share text against filtered events, filters, pagination, time windows, copy, cancellation, write failure, recreation during an outstanding export, off-UI-thread storage, empty/disabled states, English and Simplified Chinese and long text. These are Robolectric host results, not physical document-provider, share, rotation, process-death or screen-reader acceptance.
- The open physical Audit history and diagnostics items below and the remaining lock, signing, upgrade, provider and attribution gates are unchanged.

## Pass 33 diagnostics export decision

- No compatible, owner-approved current-source debug host and matching test APK pair exists. The installed Manager remains build 45. The missing prerequisite is recorded once in [pass 33](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass33.md); no phone command, preflight rerun, install, removal, data clear, key, launcher, module or settings change was made. No further device checks are scheduled until that input changes.
- Host verification on code `0057972`: 415 tests in 64 suites (0 failures/errors/skips), lint 0 errors / 70 warnings / 9 hints, release Kotlin compile, current report checker PASS and both Python suites pass. Host cases compare Diagnostics preview, saved bytes and share text; cover cancellation, write failure, recreation during an outstanding save, off-UI-thread storage, 0/1/60 entries, English and Simplified Chinese and long text. These are Robolectric host results, not physical document-provider, share, interruption or screen-reader acceptance.
- The open physical diagnostics items below and the remaining lock, signing, upgrade, provider and attribution gates are unchanged.

## Pass 32 diagnostics privacy

The [host checks](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass32.md) are separate from these open physical observations. Use only synthetic content on an approved target. Do not export actual device history.

- [ ] With no audit entries, confirm the preview is available without the optional switch.
- [ ] With disposable entries, confirm the default preview has counts but no recent log text. Toggle once, preview, close and preview again. Only the middle preview should include entries.
- [ ] Check the single switch label, focus order and announcements in English and Simplified Chinese, at 2.0 font scale in both orientations.
- [ ] Confirm that a saved copy matches the reviewed text and that cancelling does not send anything. Use a controlled test destination. Do not send a message or share externally.

## Pass 31 lock acceptance note

- No phone command, preflight rerun, install, removal, data clear, key, launcher or settings change. The installed Manager remains build 45. The first missing input is reported once in [pass 31](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass31.md): an authorized current-source debuggable Manager host APK and matching test APK for the SM-G986U1 pair. `RUN_APPROVED_UI_TESTS` stays unset.
- Host verification on source `14a6f23`: 403 tests in 62 suites (0 failures/errors/skips), lint 0 errors / 70 warnings / 9 hints, `compileReleaseKotlin` and current report checker pass with all 56 required methods once. New host cases cover real `ManagerLockGate` prompt cancellation, late callbacks, retries, repeated stops, deterministic timeout boundaries, activity recreation, rotation and 2.0 font English and Chinese layouts with long errors. These are Robolectric host results, not physical authentication or TalkBack.
- Still open, with the first prerequisite or gate: real biometric/credential unlock, physical rotation and 2.0 font, TalkBack announcements, Recent Apps privacy, physical process loss, production signing/upgrade continuity, provider recovery, directory migration and historical grant attribution.

## Pass 30 lock acceptance

The automated cases run on a host. Keep the physical checklist below open until actual observations are available. Use only an approved physical target that already has a secure credential. Preserve the primary phone's lock settings.

- [ ] Confirm the lock heading and instructions are readable with English and Chinese at 2.0 font scale. Reach the unlock control in landscape and verify spoken errors with TalkBack.
- [ ] Cancel a prompt, leave the screen and return. A retry must accept feedback only from the current prompt. Confirm that protected content stays hidden on cancellation.
- [ ] Verify the original window privacy setting when leaving the gate. Record actual Recent Apps behavior separately from host window-flag assertions.

See [pass 30](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass30.md) and [the pass-31 handoff](qa/PhantomSU-Pass-31-Engineering-Prompt.md).

## Pass 28 physical UI runner

The last recorded phone has build 45. It cannot host these tests. No run or installation is authorized by this checklist. Use an explicitly selected, approved physical SM-G986U1 (API 33, arm64-v8a, user 0). The test publisher is in memory.

Run `bash tools/run-instrumented-tests.sh` from the repository root in a shell with Python 3, `ANDROID_SDK_ROOT` or `ANDROID_HOME`, and SDK tools including adb, aapt2 and apksigner. Set `DEVICE_SERIAL` privately for one transport. Do not set `TARGET_AVD`. Use one of these modes.

| Mode | Inputs | What success means |
| --- | --- | --- |
| Identity only | `DRY_RUN=1` | The model, API, ABI, user and Manager presence were checked. No pair or test result. |
| Pair check | Unset `DRY_RUN`. Supply `TEST_APK`, `EXPECTED_HOST_SHA256`, `EXPECTED_TEST_SHA256` and positive `EXPECTED_VERSION_CODE` for a reviewed pair. Leave `RUN_APPROVED_UI_TESTS` unset. | Both single APKs are already installed and their bytes match the provided digests. Debug metadata, host activity, package, target, certificate agreement and runner checks passed. No test ran. |
| Prepared UI methods | Only after express approval for those exact inputs, set `RUN_APPROVED_UI_TESTS=1` for that invocation only. | All methods in `TARGETS` (currently seven: two shortcut dialog methods plus five Manager acceptance methods) must finish successfully. The runner rechecks the pair before each method and stops on failure. Inspect the exit status and every entry in the new run directory. Pass 42 ran this seven-method set on the isolated nonprivileged `com.phantomsu.acceptance` v75 + `.test` pair and all 7 passed after the test-only selector fix (see the Pass 42 status section above); the installed `com.phantomsu.app` build 74 was not used for the run. |

The physical path does not call Gradle or install, uninstall or clear packages. It creates a unique directory in `REPORT_DIR` (default `build/physical-ui`) and records sanitized method results in `results.json` as they complete. A partial file is incomplete. A host timeout does not prove the device stopped. Do not retry automatically. Verify the source and approvals separately from preflight.

The standalone `PhantomSU-Device-Preflight.py` remains a comparison tool. Without `--require-installed-tests`, it can compare a local test APK with an installed host even when the test package is absent. A comparison alone is insufficient for execution.

See [findings](../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass28.md) and [local handoff](qa/PhantomSU-Pass-29-Engineering-Prompt.md).

## Pass 29 note (2026-12-23, source `3d119f1`)

- No phone command, preflight rerun, install, removal, data clear, key, launcher or settings change. Installed Manager remains build 45. First missing prerequisite reported once: authorized current-source debuggable Manager host APK and matching test APK for the SM-G986U1 pair; `RUN_APPROVED_UI_TESTS`, `DEVICE_SERIAL`, expected digests/version, `TEST_APK` and `TARGET_AVD` remain unset.
- Host verification: baseline 381 tests/59 suites, lint 0 errors/70 warnings/9 hints; final source `3d119f1` `:app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin` successful, 388 tests in 60 suites (0 failures/errors/skips), lint 0 errors/70 warnings/9 hints and no rule/message delta; current checker PASS; WSL Python suites 16 and 5 tests pass. New tests cover queued export after activity recreation, cancellation/write failure, same-count repository stale preview and source-only re-import, large-font English/Simplified Chinese states. Activity recreation is not process death.
- Still open with the first prerequisite: approved exact-pair instrumentation, real Samsung launcher, TalkBack, secure-lock authentication, rotation, physical 2.0 font, physical process loss, production signing/upgrade continuity, provider recovery, directory migration and historical grant attribution.

## Pass 27 note (2026-12-23, source `aa1ea32`)

- Read-only phone inventory only: SM-G986U1, Android 13 (API 33), user 0,
  arm64-v8a; installed Manager remains build 45 (SHA-256 `889dc2b6…2477`,
  signer `c5228023…b8ae`, release-or-internal, not debuggable, no
  `androidx.activity.ComponentActivity`). No installation, removal, data
  clear, grant, module, launcher or reboot change; no new device run.
- Host verification on source `aa1ea32`: 378 tests in 59 suites (0
  failures/errors/skips), lint 0 errors / 70 warnings / 9 hints,
  `compileReleaseKotlin` and `assembleDebugAndroidTest` pass. New 13-test
  `BackupScreenTest` covers English/Simplified Chinese recovery errors, no
  success toast, snapshot survival, import cancellation, selective appearance
  restore, recovery restart replay, slow-storage progress/gating off the main
  thread and host appearance refresh. These are Robolectric API 33 tests, not
  device or process-death results.
- Current test APK: `PhantomSU-v0.1(54)-debug-androidTest.apk`, SHA-256
  `207256c51893bae98bfcb14f1c736df7d130f9939d367ff2c67f41407e0550bd`,
  1,128,107 bytes, target `com.phantomsu.app`, runner
  `AndroidJUnitRunner`, debug variant; both `ShortcutDialogInstrumentedTest`
  methods present in DEX. Preflight result 1: installed host is version 45
  (expected 54), not debuggable and lacks the debug test activity, despite the
  matching signer. First missing prerequisite for instrumentation: authorized
  current-source debuggable host+test pair with the debug test activity and an
  exact-pair reversible test/cleanup approval.
- Still open, with first prerequisite or gate: real Samsung launcher,
  TalkBack, English/Chinese at 2.0 in both orientations, secure-lock
  authentication (blocked unless an authorized target has a secure lock),
  process-loss on disposable data (approved target/plan), production
  signing/upgrade continuity, provider recovery, directory migration and
  historical grant attribution. Primary phone credentials unchanged; candidate
  remains internal.

## Pass 20 note (2026-12-23)

- No new device or emulator run was performed. Host-only verification: clean copy
  reproduces 356 tests/57 suites, lint 0 errors/69 warnings, compileReleaseKotlin.
- Android journey remains blocked on this host: no API 33/arm64 system image,
  no adb, no AVD, no device authorization. Robolectric API 33 only.
- Directory migration, secure-lock/TalkBack, translated layouts, interrupted
  restore and Samsung-launcher repeat-prompt behavior remain open.


Target: Samsung Galaxy S20+ `SM-G986U1`, Snapdragon 865, ARM64, Android 13
(API 33), stock kernel `4.19.113-27095354`, locked bootloader.

Status for the current `Release-Candidate` working tree: **device retests on
patched build 45 on 2026-12-22; host checks pass from pass 14** (uncommitted
on HEAD `248e25b`). See
`rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass14.md` and
`pass14-resume.txt` for host checks, artifact and device results. Patched build
45 (`889dc2b640ccf2ae7318c8cba4e6b568c241cd8c80e7f722441d4ac6fd672477`, 4,406,991
bytes, debug signer `c5228023...`) is installed over pre-fix build 45; data
survived. Fresh Samsung Cancel → Retry → Pin showed neutral after Cancel and
"Shortcut pinned." once after Add; WebUI session renewal, Shizuku unavailable/
recovery, theme persistence and process recreation passed; test shortcut was
removed through launcher UI only. Mode `0737` module directories remain an
independent permission release blocker (not changed on phone). Production
signing, secure-lock, TalkBack, provider-failure and isolated-device tests and
the remaining checklist items are still open. Use the
Pass 16 update: base `457b3a5`; build 46 `2c0e6111cd9a54fc5f618c0e1fed6b9fe504266bdfe6b76d78205ebd2be6f4ce` passed host checks (350 tests, lint 0 errors/61 warnings, optimized build). CI SRM teardown precondition failed on one authorized job; local run passed. Mode `0737` source is now `0770`, but phone directories are unchanged. checklist below on an isolated test phone with a secure screen lock before any
support claim. See `FINDINGS-pass9.md` for the prior full device verification.
See
`FINDINGS-pass8.md` for the artifact, device state and remaining gaps; the
seventh pass is in
`FINDINGS-pass7.md`; the sixth pass is in
`FINDINGS-pass6.md`; the fifth pass is in
`FINDINGS-pass5.md`; the fourth pass is in
`FINDINGS-pass4.md`, the third pass in `FINDINGS-pass3.md`, the second pass in
`FINDINGS-pass2.md` and the first pass in `FINDINGS.md`.
Automated unit tests and lint do not replace these checks. Mark an item passed
only after observing it on the device. Use inert fixtures for privileged paths
and never change screen lock, grants, modules, or reboot state unless the test
plan allows it.

Fourteenth-pass build 45 patched device result (2026-12-22, optimized
R8-debug-signed APK, upgrade over pre-fix build 45): install succeeded and app
data survived (`firstInstallTime` unchanged). Fresh Pin → Samsung Cancel
settled neutral; Retry → Add showed "Shortcut pinned." with one delivered
`PIN_RESULT` broadcast (`resultCode=0`, receiver `exported=false`). Repeat
Cancel/Back on an already-pinned shortcut delivered code 0 and showed pinned
(recorded launcher behavior). External session close then WebUI reopen renewed
sessions and loaded; Shizuku stop showed unavailable banner and card, restart
recovered; Dark theme survived force-stop/relaunch and System was restored.
Test shortcut removed via launcher only; no package-wide reset; temporary files
removed; no grants/policy/modules/reboot changed. Mode `0737` permission
blocker reviewed with isolated host fixture only. Host: 349 tests/55 suites,
0 failures; lint 0/61/9; build `BUILD SUCCESSFUL in 20m 30s`.

Thirteenth-pass build 39 candidate device result (2026-12-21, optimized
R8-debug-signed APK, upgrade over build 38): `adb install -r -t` succeeded and
app data survived; crash log empty. Host clean build passed with 339 tests in
54 suites, 0 failures; lint 0 errors/61 warnings/9 hints (25 new warnings: 19
`PluralsCandidate`, 6 `TypographyDashes`; 9 hints); `:verifyS20Payload` and
release Kotlin compile passed. Both CI workflows on `cd89efc8` succeeded;
`manager-nonrelease-reports-50848162862-1` (120,249 B) exists as an archive,
but its contents were not downloaded without GitHub auth. D1: three Samsung
launcher pin cancels settled to "Pinning wasn't confirmed." with Pin enabled;
an authorized pin added `phantomsu-webui-bindhosts` (launcher sent no success
callback, so the neutral state stayed); the shortcut opened WebUI review only;
wrong actor UID was refused; the test shortcut was removed. D2: the valid and
invalid package reviews showed `pass13-inert-valid.zip` /
`pass13-not-a-zip.zip` as Source and Archive (no `msf:` id); the invalid ZIP
was blocked with Install disabled; cancels left 6 modules. D3: Chinese applied
immediately and persisted after relaunch across Home, Superuser, Modules,
Settings, backup, shortcut, consent and package dialogs; portrait/landscape
rotation and process death with dialogs open caused no crash; 1.3 and 2.0
portrait/landscape screenshots passed visual clipping check (module action row
scrolls horizontally at 2.0; landscape dialog body scrolls); English restored
with 0 CJK leftovers. TalkBack spoken output was not tested (not installed);
content descriptions are localized. Home, consent cancel (Termux rule
unchanged), backup export/import preview (965 B JSON), service-unavailable and
recovery after Shizuku restart passed. Test files removed from Downloads;
baseline restored (English, font 1.3, rotation baseline); no grants, policy or
modules changed. Manager lock (no secure screen lock), provider failures,
interrupted restore and isolated-target tests remain open.

Eleventh-pass build 38 candidate device result (2026-12-21, optimized
R8-debug-signed APK, upgrade over build 37): `adb install -r -t` succeeded and
app data survived. Cold launch 298 ms first, 188-214 ms later; crash log empty.
Shizuku unavailable banner appeared before Shizuku start; after start Home
showed Root session active, 3 superusers, 6 modules, Zygisk Injected and
provider `zygisksu`. Superuser showed shared-UID disclosure for Termux and
consent-revoke Cancel left the rule unchanged. Bindhosts shortcut dialog
opened and the Samsung launcher pin prompt appeared; **cancelling the launcher
prompt left the dialog stuck at Requesting… (D1, open)**. Shortcut review intent
opened safely; wrong actor UID was refused; Cancel ran nothing. Local packs
review worked for a 232 B inert valid ZIP and a 26 B invalid ZIP (blocked,
Install disabled); cancel left module count at 6. One picker selection showed
opaque `msf:1000636821` as the file name (D2, open). Settings backup exported
965 B JSON with empty `authorizations`/`modules`; import preview verified schema
1 and integrity and showed no differences; both cancelled/cleaned. Manager lock
shows disabled guidance because the device has no secure screen lock. Chinese
language switch persisted but most labels stayed English (D3, open). Font scale
1.5 loaded Home and Modules 6/6 without crash; device baseline 1.3 restored.
Device test files were removed from Downloads; no grants, policy or modules were
changed. Full checklist items not covered here remain open.

Scoped soft-restart result (uncommitted tree, host tests plus isolated device probe):
`make -C srm test-c` passed (`test_soft_reboot` 39 checks, `test_ksud` 86 checks,
`integration.sh` soft-reboot status/dry-run/refusal section). On `SM-G986U1` a
candidate `srmd` ran with an isolated fake ADB/modules tree and fake cgroup
`/sys/fs/cgroup/srm-soft-probe`; two soft-restart cycles ran cleanup hooks,
refused `stop`/`reboot`/`setprop` through guard stubs, stopped old probe
daemons, applied a pending removal in the first cycle, reloaded all module
stages and replaced the probe daemon. Protected PIDs (`1`, `784`, real `srmd`
`3630`, zygotes `27516`/`27517`, `system_server` `27858`, `zn-nsdaemon-zygote`
`27851`), boot ID `12de1927-70bf-4ac7-9369-fd68154417ac` and SHA-256 hashes of
the six real `module.prop` files were unchanged. The probe tree, cgroup and
candidate daemon were removed. Manager button/confirmation/status was host
tested only and was not installed or clicked on the device; real modules were
not restarted.

Tenth-pass result (host only, no device install): `make -C srm test-c` passed;
302 unit tests in 49 suites passed with 0 failures; lint 0 errors/41 warnings/
8 hints; `:app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin
:verifyS20Payload` passed with native tasks excluded on Windows and a
placeholder NDK configuration path. A debug-signed optimized smoke APK
(`PhantomSU-v0.1(38)-arm64-v8a-release.apk`, 4,204,259 bytes, SHA-256
`b691d333...`, debug signer `37a33801...`, v2 verified) built with native tasks
excluded; it was not installed and is not production-signed. Consent review,
decision journal, update contract, backup recovery journal, template refresh,
module size ordering and soft-restart reasons are unit-tested only; provider
metadata recovery and autonomous provider recovery are not implemented/tested.
No new screenshots or device state checks were run.

Ninth-pass result (same pass-8 artifact, no code change): the `metamount` boot
stage was tested with an isolated probe metamodule in a fake ADB tree. The
stage, probe script and child reported `uid=0 ctx=u:r:su:s0` in both zygote
mount namespaces (`pid=15748`, `pid=15749`), `ok=2 failed=0`, root marker
`0:0`. Grants and policy were unchanged; probe files were removed.
Eighth-pass result: debug APK `PhantomSU-v0.1(37)-arm64-v8a-debug.apk`
(26,397,442 bytes, SHA-256
`0078f14c2677e9108e66ff3c970663ae1880b4cfcb8815c84b504b5e88d80c7e`, debug signer
`c5228023...`) installed over the previous build with the same certificate.
Module boot-stage scripts in `late-load`, `metamount`, `post-mount`, `service`
and `boot-completed` now enter permissive `u:r:su:s0`; setup-only `prepare` and
admin `srm` shells stay in `u:r:shell:s0`. A probe module through production
`boot_hook.sh` stages reported `ctx=u:r:su:s0` for the stage, parent and child,
and created a `0:0` marker. `srmd` startup prepare reported
`ctx=u:r:shell:s0` and exit 0. Grants and policy are unchanged (`policy.conf`
SHA-256 `56dfe6a8...` before/after, same three rules; loaded/saved policy
`adc10cc7...`); SELinux is `Enforcing` and boot ID is unchanged. Probe files
were removed. Full `jailbreak activate` was not run to avoid rerunning real
module scripts. Unit verification: 283 tests in 47 suites, 0 failures; lint
0 errors, 35 warnings, 8 hints; `:verifyS20Payload` passed. The module-install
`module.prop.orig` gap and historical 03:14:52Z grant attribution remain open.
Seventh-pass result (historical): artifact `915a16b9...`; module action
`action.sh` entered `u:r:su:s0`.
Sixth-pass result (historical): artifact `847b24b2...`; app-facing `su`
entered `u:r:su:s0` and real Termux reported `u:r:su:s0`.
Fifth-pass result (historical): artifact `35ba8858...`; effective-permissive
covered all 10 required domains including `untrusted_app_27`, Termux allow
rule `uid 10414 pkg com.termux allow` was written at `05:51:31Z`, and real
Termux root commands worked in `u:r:shell:s0`.
Fourth-pass result (historical): artifact `4a765a48...`; loopback TCP start and
Zygisk fresh start verified, but Termux root stayed blocked by the missing allow
rule. Third-pass status/consent, shared-UID and navigation/font checks remain
in `FINDINGS-pass3.md`.

Second-pass result (historical): artifact `87cbf923...`; 268 tests in 44 suites;
picker discovery/shared-UID, update check and onboarding legacy upgrade verified.

First-pass result (historical): build `9553bb79dda173bc2addca969c9ae2d09ad98d173a5e4f082c0b5ae5248f020e`;
the `runProcess` wait fix was made during that run. The font scale 2.0 and
update-check failures recorded there were fixed in the second pass.

## Install and lifecycle

- [ ] Fresh install of the debug APK on a clean app-data state.
      (Third/second pass: onboarding fresh-install behavior is unit-tested only;
      app data was not cleared; no emulator/AVD available.)
- [x] Upgrade install over the previous build with the same signing key; app data
      and settings survive. (Second pass: `install -r -t` preserved policy,
      authorized count, modules and preferences; onboarding legacy `seen=true`
      did not re-prompt.)
- [x] Reject install/update when the signing certificate differs. (Observed
      `INSTALL_FAILED_UPDATE_INCOMPATIBLE` with a different debug certificate.)
- [x] Cold startup reaches Home without crash or ANR. (1080 ms after the fix.)
- [ ] Process death and recreation restores the current page and filter state.
      (Page and scroll restored for About; filter state not tested.)
- [ ] Rotation and background/foreground restore the current page, dialogs and
      pending form input without losing state.
- [ ] Baseline startup time and scrolling smoothness recorded. (Cold start
      recorded; smoothness not measured.)

## Appearance, navigation and accessibility

- [x] Floating navigation at 90% opacity renders correctly above the gesture bar.
- [x] Floating and Standard navigation styles switch and persist after restart.
- [x] Labels are not clipped at font scales 1.0, 1.15, 1.3, 1.5 and 2.0.
      (Third pass: both styles × portrait/landscape × 1.0/1.15/1.3/1.5/1.75/2.0
      checked, 24/24 label checks passed; picker at 2.0 with keyboard open;
      representative screenshots visually checked. See `matrix-*` capture 74-81.)
- [ ] Portrait and landscape layouts have no overlap, cutout or inset problems.
      (Third pass: 24-combination matrix captured; content scrolls behind nav bars
      as designed. Left cutout margin remains visible in landscape; TalkBack,
      dynamic colors, reduced motion and translated layouts not run.)
- [ ] System, light, dark and AMOLED themes render correctly; dynamic wallpaper
      colors apply when enabled. (System/Light/Dark/AMOLED rendered; dynamic
      wallpaper colors not tested.)
- [x] Status and navigation bar colors and icon contrast follow the theme.
- [ ] TalkBack reads buttons, switches, labels and dialogs sensibly.
- [ ] Touch targets meet Android accessibility guidance.
- [ ] Reduced-motion and large-font settings do not hide actions.

## Manager lock (needs a secure screen lock on a test device)

- [ ] Biometric unlock succeeds; device credential fallback succeeds.
- [ ] Failed or cancelled authentication does not grant access or lock out the app.
- [ ] Relock after immediately, 1 minute and 5 minutes behaves as selected.
- [ ] Background timeout locks on return; process recreation locks again.
- [ ] Recent Apps preview is protected while the lock is enabled.
- [ ] Rotation/config change does not bypass the lock.
- [x] Device without a screen lock shows the lock control disabled with guidance.

## Home, Superuser and diagnostics

- [x] Home shows accurate service, session, kernel, Android, model and provider
      states; no contradictory Start button while a session is active.
- [x] Unavailable services show an explicit state, not a success message. (Seen
      before the `runProcess` fix and in the module storage unavailable text.)
- [ ] Superuser list, search, expires/revoked states, deny/revoke with inert
      fixtures, and confirmation dialogs behave as documented. (Third pass:
      saved rules show `Allowed by policy` separately from `Access unverified`;
      Details dialog shows the same separation; shared-UID review text names
      sibling packages and whole-UID provider scope; confirm button text
      `Allow for UID 10414`; Cancel/close and label/exact-package/GitHub searches
      left policy unchanged. Deny/revoke/expiry UI states not exercised on device;
      stale-confirmation and single-write behavior covered by fake-backend tests.)
- [x] Fresh Zygisk Next start remounts the overlay and keeps app-facing `su`.
      (Fourth pass: `zygisk stop` then start restarted Zygote PID 22466 ->
      15748; start detail `overlay restored app_su=on`; jailbreak status
      `overlay=on app_su=on`; real Termux `su -v` -> `PhantomSU su 1.0
      (SRM1)`. First attempt failed because `module.prop.orig` was missing from
      the SRM manual install; restored original `module.prop` from the bundled
      ZIP and added `module.prop.orig`. Policy stayed at two rules; no grant.
      Evidence `88-zygisk-fresh-start.txt`.)
- [ ] Zygisk supervisor reattaches the overlay when `zygote64` changes without
      `zygisk start`. (Host C tests only; not device-induced.)
- [x] Termux compatibility acceptance. (Sixth pass: overlay on, loopback TCP,
      `untrusted_app_27` present in live permissive map (bit 1447), Termux allow
      rule `uid 10414 pkg com.termux allow` unchanged. Real Termux
      `su -c id` -> `uid=0(root) gid=0(root) groups=0(root),3009(readproc)
      context=u:r:su:s0`; `su cat /proc/self/attr/current` -> `u:r:su:s0`;
      child shell inherited `u:r:su:s0`; root file owned by 0:0; `su ls
      /data/adb/modules` listed modules; `su cat` read `policy.conf`. Evidence
      `FINDINGS-pass6.md`, screenshots `93`-`95`, transcript `95`.)
- [x] App-facing `su` command context. (Sixth pass: `libjailbreak.so` helper
      `su_exec` enters permissive `u:r:su:s0` and execs `/system/bin/sh -c`;
      `srmd` applies it to app-facing `su` session shells. Device verified with
      real Termux and direct helper proof; no policy change or reboot. Boot
      stages and admin `srm` shells stay in `u:r:shell:s0`.)
- [x] Module action `action.sh` context. (Seventh pass: `run_boot_action()`
      uses `spawn_capture_ex(..., as_su=1)` so the `boot_hook.sh action` stage
      and `action.sh` run in `u:r:su:s0`. A temporary probe module action
      printed `ctx=u:r:su:s0` for stage, parent and child, created a `0:0` file,
      and exited 0. Policy and grants were unchanged; probe module and files
      were removed. Evidence `FINDINGS-pass7.md`, transcript `96`.)
- [x] Boot-stage module script context. (Eighth pass: `run_boot_stage()` uses
      `spawn_capture_ex(..., as_su=1)` for `late-load`, `metamount`,
      `post-mount`, `service` and `boot-completed`; `prepare` and admin `srm`
      shells stay in `u:r:shell:s0`. Production `boot_hook.sh` stages with an
      isolated probe module printed `ctx=u:r:su:s0` for stage, parent and child,
      exited 0, and wrote a `0:0` marker. `srmd` startup prepare stayed
      `u:r:shell:s0` with exit 0. Policy and grants were unchanged; probe files
      were removed. Full `jailbreak activate` was not run on real modules.
      Evidence `FINDINGS-pass8.md`, transcript `97`.)
- [x] `metamount` stage context. (Ninth pass: production `boot_hook.sh
      metamount` with an isolated probe metamodule ran in both zygote mount
      namespaces; stage, probe script and child reported `uid=0
      ctx=u:r:su:s0`; `META_RESULT ok=2 failed=0`; root marker `0:0`. Grants and
      policy unchanged; probe tree and files removed. Evidence
      `FINDINGS-pass9.md`, transcript `98`.)
- [ ] Historical 03:14:52Z grant attribution (open release blocker). (Audit line
      8318 `uid=2000 pid=18265 op=grant decision=allow com.termux
      via=root-delegation`; no matching automation tap; cause/actor/confirmation
      not established. This pass produced zero new authorization decision audit
      operations after baseline line 8638.)
- [ ] Diagnostics preview is redacted; SAF save and share work; offline state
      still builds the archive.
- [ ] Audit history filters (search, application, operation, last-hour/day/
      7/30/90-day, retention window, From/To dates), pagination, text and JSON
      export, copy and share work. Clearing device records remains unavailable
      and is labelled so. (Observed: controls present, no-clear statement, 200
      entries over 4 pages, Page 2 loaded, JSON export saved 33,509 bytes; not
      every filter, copy or share tested.)

## Settings, backup and templates

- [ ] Settings groups (Appearance, Navigation, Language, Security, Root
      configuration, Modules, Backup, Audit history, Developer options, System,
      Compatibility) open and persist choices.
- [ ] Appearance and settings backup export through SAF; import shows preview,
      differences and section chooser; restore and rollback work. (Export saved
      969 bytes; import preview verified schema 1 and integrity and showed four
      sections; restore and rollback not run.)
- [ ] Invalid, tampered, oversized and secret-containing backup files are rejected.
- [ ] Permission template create/edit/duplicate/delete/import/export/search/sort/
      preview works; templates are not applied to device grants. (Empty state
      and New template validation observed; full CRUD not run.)
- [ ] Repository source reorder, enable/disable, add/edit/remove, connection
      test, config import/export and confirmation work. (Sources screen and
      controls observed; actions not exercised.)

## Repositories and modules

- [ ] Catalog sync shows live time; offline/cached state and last successful sync
      are correct; malformed metadata does not replace last good cache. (25
      modules and live sync time observed; offline/cache paths not tested.)
- [ ] Search, source filter and sort persist across navigation and restart.
- [ ] Installed-version and update badges are accurate against current modules.
- [ ] Repository download validates archive and URLs; cancellation and errors are
      reported.
- [ ] Module search/sort, metadata, storage size unavailable state, enable/disable
      with inert fixture, WEBUI/action/remove/restore dialogs behave as documented.
      (Search narrowed to 1 of 6; storage unavailable text observed; no module
      action was pressed.)
- [ ] Module install of an inert test ZIP succeeds; invalid ZIP is rejected;
      cancellation leaves no partial state.

## Updates and recovery

- [ ] Update check reaches the service on a working network; offline, rate-limit
      and cancellation states are correct. (Second pass: reaches the service and
      shows `No published release was found for this project.` for HTTP 404 on
      the final artifact; earlier `Could not resolve download host.` failure was
      fixed by moving the fetch to `Dispatchers.IO`. Tenth pass adds opt-in,
      rate-limited launch checks, explicit prerelease channel and contract tests
      distinguishing 404 from no eligible release; live checks and device UI
      remain unverified. No published release existed.)
- [ ] Verify the canonical `PhantomSU-arm64-v8a-release.apk` asset selector,
      launch-check cancellation/rate limit and prerelease choice on device UI.
      (Tenth pass: fixture/contract tests only.)
- [ ] Release with a valid arm64-v8a APK and SHA-256 digest offers download;
      progress and cancel work; partial file is removed on cancel/failure.
- [ ] Digest mismatch, wrong package, older version or signer mismatch is rejected
      before installer handoff.
- [ ] Explicit confirmation opens the Android package installer; no silent install
      occurs; unknown-sources guidance appears when needed.
- [ ] Interrupted backup, corrupt preferences, failed import and interrupted
      harness upgrade recovery steps in `RECOVERY.md` behave as written.
      (Tenth pass: durable settings recovery journal is tested for interruption
      after each section and corrupt journal; device UI and real process-kill
      recovery not run. Provider metadata loss/failed provider update rollback
      is a release blocker and remains untested even with inert fixtures.)
- [ ] Verify recovery UI with disconnected, incompatible and stale providers;
      preserve original provider metadata and user settings on failed or
      interrupted updates. (Not run; no autonomous provider recovery exists.)

## Release variant

- [ ] Build the release variant with authorized signing credentials (never commit
      keys) and verify APK signature schemes and certificate identity.
      (Tenth pass: production credentials absent; only a debug-signed optimized
      smoke APK was built. v2 signature verified for the debug signer only.)
- [ ] Install and launch the R8/resource-shrunk release APK on the SM-G986U1.
      (Tenth pass: not installed; host smoke R8/resource shrinking completed
      after four narrow commons-compress `-dontwarn` rules. Serialization,
      WebUI, navigation and update checks on the shrunk APK were not run.)
- [ ] Repeat the core screens, WebUI bridge, Shizuku service binding, backup and
      update flows on the optimized release build.

## Evidence

Record build identity, APK SHA-256, date, device state and screenshots for every
passing item. Do not mark a check passed from a unit test or an older build.

Related documents: [PARITY_MATRIX.md](PARITY_MATRIX.md),
[KNOWN_ISSUES.md](../KNOWN_ISSUES.md), [RECOVERY.md](../RECOVERY.md).

Fifteenth-pass source and host result (2026-12-22): shortcut pinning now checks
the exact stable shortcut ID before submission and shows "Already pinned." for a
known pinned shortcut without an automatic second request. Mode `0737` source
was changed to `0770` with the daemon group. The recorded phone directories
still showed `0737` at that time. See B5 above for the later Pass 45 observation.
No new device install was made in that pass.

## Pass 17 note (2026-12-22)

- No new device tests run. Build 45 (`889dc2b6...`) remains the last installed device build. CI workflow aggregate failure path is now deferred and exercisable via the disposable fixture workflow. Compose UI tests still blocked by missing dependencies. See `FINDINGS-pass17.md`.

## Pass 18 note (2026-12-22)

- No new device tests. CI wiring validated synthetically. Compose UI test blocked by Robolectric activity resolution. Full assemble blocked by missing NDK/Rust locally (CI uses ONDK r30.1). See FINDINGS-pass18.md.

## Pass 22 note (2026-12-23)

- Physical Samsung SM-G986U1 (API 33, user 0) baseline recorded. Installed
  Manager build 45, SHA-256 `889dc2b6...`, signer `c5228023...`.
- Instrumentation test APK signer `37a33801...` does not match. Both reviewed
  methods not run. No device changes made.
- See `FINDINGS-pass22.md`.

## Pass 19 note (2026-12-23)

- Compose host smoke + retry tests pass under Robolectric API 33. CI matrix validated locally. Full assemble blocked by missing NDK/Rust. See FINDINGS-pass19.md.

## Pass 36 note (2026-12-25)

- No phone command, install, reboot or settings change. The S20+ keeps build 74 (`com.phantomsu.app`, versionCode 74, last update 2026-12-23 21:41:36) with a signer different from the local debug key. Deployed `/data/local/tmp/srm` is unchanged: `srmd` `b17f84fd...`, `srm` `df45ce55...`, `ksud` `cf526e6e...`, `libexecshim32.so` `952ac21c...`. The pass-36 prebuilts (`srmd` `c60e4956...`, `srm` `4e276f10...`, `ksud` `a7b87e94...`, `busybox` `f60f64bc...`) were not deployed.
- Host verification: `make -C srm test-c` passed (`test_srm` 194 checks, `test_ksud` 95, `test_risk` 88, `test_selinux_stage` 100, `test_bpf_diag` 29, `test_zygisk` 171, `test_soft_reboot` 65, `module_install_test ok`, `integration ok` including the risk gate). No Kotlin changed; last local JVM/Robolectric reports remain 438 tests in 66 suites (0 failures/errors/skipped) and lint 0 errors / 70 warnings / 9 hints. `:app:assembleRelease -PallowDebugSignedRelease=true` passed in 7m 21s and built `build/app/outputs/apk/release/PhantomSU-v0.1(74)-arm64-v8a-release.apk` (4,484,140 bytes, SHA-256 `d463e0e5…e5ea557`), v2-signed with one signer, `CN=Android Debug`, cert `c5228023…70b8ae` (not the installed build 74 signer). Packaged hashes match `srm/prebuilt/android/SHA256SUMS`.
- New device checks open: physical Volume Down confirmation for a Low/Medium ZIP (with the 5-second timeout path) from the Manager and `ksud module install`; High/Extreme block display in the Manager; root-copy fallback for a ZIP only root can read; and `ksud module risk` on the deployed harness. Manager screen shortcuts, `ksud profile`, `ksud sepolicy`, `ksud feature` and Android users 1+ stay open (profile/sepolicy/feature need kernel hooks; users 1+ need multi-user backend support).

## Pass 35 note (2026-12-25)

- No phone install or settings change. The S20+ keeps build 74 (`com.phantomsu.app`, versionCode 74, last update 2026-12-23 21:41:36); its signer differs from the local debug keystore, so local test APKs cannot update it in place.
- Deployed harness `/data/local/tmp/srm`: `srmd` `b17f84fd...`, `srm` `df45ce55...`, `ksud` `cf526e6e...`, `libexecshim32.so` `952ac21c...`. The rebuilt prebuilts for this pass (`srmd` `5e56d8a3...`, `srm` `f96033fe...`) were not deployed.
- Host verification: `make -C srm test-c` passed (`test_srm` 194 checks, `test_ksud` 86, `test_selinux_stage` 100, `test_bpf_diag` 29, `test_zygisk` 171, `test_soft_reboot` 65, integration ok). Manager JVM/Robolectric: 438 tests in 66 suites, 0 failures/errors/skipped; lint 0 errors / 70 warnings / 9 hints; `:app:compileReleaseKotlin` passed; `:app:assembleRelease -PallowDebugSignedRelease=true` passed in 8m 6s and built `build/app/outputs/apk/release/PhantomSU-v0.1(74)-arm64-v8a-release.apk` (4,473,472 bytes, SHA-256 `9f7568a7…971eb8`), v2-signed with one signer, `CN=Android Debug`, cert SHA-256 `c5228023…70b8ae` (not the installed build 74 signer `77de8d0…`). Packaged `srmd` (`5e56d8a3…`), `srm` (`f96033fe…`), `ksud` (`cf526e6e…`) and `libexecshim32.so` (`952ac21c…`) match `srm/prebuilt/android/SHA256SUMS`.
- New device checks still open: module card updates from `actionIcon`/`webuiIcon`; shortcut pinning with a module icon; `updateJson` badge, release notes, reviewed update install and failure states on a real module; `ksud module config` from inside a module and `--internal`; single-metamodule refusal and `metauninstall.sh` during a real removal; Manager Diagnostics soft restart on real modules; and a live 32-bit Zygisk app check on the newly built shim (the prior shim was checked on the S20+).

</details>
