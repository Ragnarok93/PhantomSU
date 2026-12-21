# PhantomSU pass-13 retest — build 39 candidate on SM-G986U1

Date: 2026-12-21. Branch: `Release-Candidate`, commit
`cd89efc8a755d3d452d37ade1c34a654daf80e73` (pushed before device tests).
The pass-12 evidence (`FINDINGS-pass12.md`, `pass11-device/`) is kept unchanged.

## Host checks and artifact

Clean WSL build command:

```
CARGO_BUILD_JOBS=1 sh gradlew_run.sh clean :app:assembleRelease \
  :app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin \
  :verifyS20Payload -PallowDebugSignedRelease=true --offline --no-daemon \
  --max-workers=2 -Dorg.gradle.jvmargs="-Xmx1700m -XX:MaxMetaspaceSize=768m"
```

Result: `BUILD SUCCESSFUL in 23m 11s`, exit 0.

- Unit tests: **339 tests in 54 suites**, 0 failures, 0 errors, 0 skipped.
  New/expanded: `ManagerShortcutsTest` (12), `LocalPackageNameTest` (7),
  `LocalizationTest` (3: resource/placeholder parity across all `strings*.xml`,
  no raw visible UI literals, all `R.string`/`R.plurals` references exist).
  English and Simplified Chinese each have **1,379 string keys** (4 unused new
  keys removed after lint: `mgr_jailbreak_save_policy`,
  `mgr_package_review_failed_generic`, `mgr_about_update_check_cancelled`,
  `mgr_apps_filter_none`).
- Lint: **0 errors, 61 warnings, 9 hints** (`build/app/reports/lint-results-debug.html`,
  `.txt`, `.xml`). Warnings: 32 `UseKtx`, 19 `PluralsCandidate`, 6
  `TypographyDashes`, 2 `ApplySharedPref`, 1 `UnusedResources`, 1
  `SetJavaScriptEnabled`; hints: 9 `AutoboxingStateCreation`. Compared with the
  pass-11 baseline (36 warnings / 8 hints) this adds 25 warnings and 1 hint:
  19 new `PluralsCandidate`, 6 new `TypographyDashes`, and 9 (was 8)
  `AutoboxingStateCreation`; `UnusedResources` returned to the 1 baseline item.
  The 83 `LocalContextGetResourceValueCall` errors and 3 `StringFormatMatches`
  errors from the localization work were fixed before this run.
- Release Kotlin compile and `:verifyS20Payload` passed in the same clean run.
- Candidate APK:
  `build/app/outputs/apk/release/PhantomSU-v0.1(39)-arm64-v8a-release.apk`,
  **4,399,563 bytes**, SHA-256
  `6103d72a9a625b9f3065530057f23a3cae1a33deb919bbca9de7b8f1f9f27883`,
  versionCode 39, versionName 0.1, minSdk 31, targetSdk 37, native code
  `arm64-v8a`, APK signer debug certificate SHA-256
  `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae`.
  It was built from the clean working tree that became `cd89efc8`; its
  versionCode is 39 because `git rev-list --count HEAD` was 39 (HEAD
  `fc03cc9`) at build time. This is a debug-signed nonproduction test build
  for internal testing only, not a distributable release.

## CI verification on `cd89efc8`

Both push workflows ran to completion on the pushed commit (the only workflow
change was removing `archive: false` from "Upload non-release Manager reports"
in `build.yml`; `if: always()`, the two report paths, the single-APK
`archive: false`, and the signing restrictions were kept; no
`continue-on-error` was added).

| Workflow / run | Jobs | Result | Artifacts |
| --- | --- | --- | --- |
| Build PhantomSU APK — [run 50848162862](https://github.com/Ragnarok93/PhantomSU/actions/runs/50848162862) | `Build PhantomSU APK` ([job 156937798930](https://github.com/Ragnarok93/PhantomSU/actions/runs/50848162862/job/156937798930)) | success | `manager-nonrelease-reports-50848162862-1` (120,249 B, archived); `PhantomSU-test-50848162862-1.apk` (4,064,619 B) |
| Manager checks (non-release) — [run 50848162866](https://github.com/Ragnarok93/PhantomSU/actions/runs/50848162866) | `Manager checks (no signing)` ([job 156937798070](https://github.com/Ragnarok93/PhantomSU/actions/runs/50848162866/job/156937798070)); `Optimized nonproduction Manager smoke` ([job 156937797396](https://github.com/Ragnarok93/PhantomSU/actions/runs/50848162866/job/156937797396)) | success | `manager-unit-test-report` (77,077 B); `manager-lint-report` (40,079 B); `PhantomSU-nonrelease-smoke-50848162866-1.apk` (4,064,615 B) |

The report upload step succeeded and produced one report artifact (120,249 B)
for the two report paths, so the report archive is now created. Artifact
download requires GitHub authentication in this environment (anonymous API
returned HTTP 401), so the archive was not opened to inspect the HTML files;
the workflow run, job and artifact creation/size were verified through the API.

Note on the later docs/evidence commit `71d3e71` (same code, adds the
`pass13-device/` PNGs, so the push workflows ran again): `Build PhantomSU APK`
run `50853126172` succeeded. `Manager checks (non-release)` run `50853126176`
hit unrelated infrastructure/timing failures in `Manager checks (no signing)`:
attempts 1 and 2 failed in the pre-existing timing-sensitive SRM integration
check `srm/tests/integration.sh:703` (`the teardown did not take a real window`,
`T=100ms` and `T=288ms` against the `T>=500ms` assertion; the same test passed
on `cd89efc8` with `T=823ms`), and attempt 3 passed the SRM tests
(`T=816ms`, `integration ok`) but failed in `:app:testDebugUnitTest` because
Maven Central returned HTTP 429 (`Too Many Requests`) while resolving
`junit:junit:4.13.2` / the Kotlin Compose plugin. The optimized smoke job passed
on all attempts. Attempt 4 passed both jobs (`Manager checks (no signing)`
and the smoke job), so run `50853126176` concluded `success` on the rerun and
both workflows on `71d3e71` are green. No `srm` or Gradle code changed after
`cd89efc8`; the authorized code commit `cd89efc8` also has both workflows
green.

## Device install

- Device: Samsung Galaxy S20+ `SM-G986U1`, Android 13 (API 33), kernel
  `4.19.113-27095354`, serial `R5CN102RCQZ`, user 0.
- `adb -s R5CN102RCQZ install -r -t` of the build 39 candidate over installed
  build 38 (same debug signer `c5228023...`): **Success**.
- Package state after install: versionCode 39, versionName 0.1, minSdk 31,
  targetSdk 37; `firstInstallTime` stayed `2026-12-19 23:03:41`;
  `lastUpdateTime` became `2026-12-21 10:38:30`. App data, onboarding-seen and
  appearance/language settings survived.
- Shizuku was already running (`shizuku_server` as shell UID). No grant,
  policy or module was changed at any point in this pass.

## Defect retests

| Test | Observation | Result |
| --- | --- | --- |
| D1 — pin cancel settles | Modules → bindhosts → Shortcut → Pin shortcut opened Samsung launcher "Add to Home screen?". Cancel returned to the dialog, which settled to "Pinning wasn't confirmed. You can try again." with Close and Pin shortcut enabled. Cancel → Retry → Cancel was repeated twice more (three cancels total); every attempt settled the same way, no "Requesting…" stall, no auto retry. | **pass** |
| D1 — authorized pin and shortcut lifecycle | With user authorization, Pin shortcut → Add created the shortcut on the home screen; `dumpsys shortcut` listed `Pinned: phantomsu-webui-bindhosts`. The dialog showed the neutral "Pinning wasn't confirmed." state even after a fast Add: Samsung's launcher did not deliver a success callback. The "Shortcut pinned." state was not observed on this launcher (unit tests cover the matching-callback path); no error or cancellation was shown and the request was not replayed. Tapping the pinned shortcut opened "WebUI shortcut review" with "Manager lock, identity and module availability were checked again now." and "Confirm to open this module's WebUI. Nothing runs on launch."; Cancel closed it and nothing ran. | pass (confirmed state not delivered by Samsung launcher) |
| D1 — invalid actor and cleanup | Direct `ACTION_OPEN_SHORTCUT` intent for bindhosts WEBUI with actor UID 99999 opened the review with "The Manager actor or identity changed. The shortcut did not run anything." and only Close. The test shortcut was removed from the home screen (long-press → Remove); `dumpsys shortcut` then showed no pinned PhantomSU shortcut. | pass |
| D2 — valid local package display name | Selected the pushed 219 B inert `pass13-inert-valid.zip` (root `module.prop` only) in the install picker. Review showed `Source: pass13-inert-valid.zip (Local file)`, `Archive: pass13-inert-valid.zip · 219 B`, SHA-256 `68c2b252...`, version v1 (1), risk reasons and unknown evidence. No `msf:` document id appeared. Cancel showed "Package install cancelled before changes were made." and module count stayed 6. | **pass** |
| D2 — invalid package blocked | Selected the pushed 27 B non-ZIP `pass13-not-a-zip.zip`. Review showed "Package cannot be installed", `Source/Archive: pass13-not-a-zip.zip`, "Installation blocked · Invalid ZIP archive.". The Install package button parent accessibility node was `clickable=true enabled=false` (disabled). Cancel was clean and module count stayed 6. | **pass** |
| D3 — full Chinese UI | Language 中文 applied immediately without relaunch and persisted after force-stop relaunch. Home, Superuser, Modules, Settings, Backup & restore, shortcut dialog, consent revoke dialog, package review (valid and invalid), and backup import preview rendered in Simplified Chinese; navigation labels showed 首页/超级用户/模块/设置. | **pass** |
| D3 — dialogs, rotation, process death | Shortcut dialog and consent revoke dialog stayed in Chinese when rotated portrait ↔ landscape; Cancel worked in both orientations. With the shortcut dialog open in landscape, the process was killed (`am kill`) while backgrounded; relaunch restored the Modules screen in Chinese with no crash (the dialog closed). | **pass** |
| D3 — 1.3 / 2.0 screenshots and clipping | Chinese portrait/landscape screenshots were captured at device baseline 1.3 and at 2.0 for Home, Modules and Settings, plus dialogs at 1.3. Labels wrapped or fit; at 2.0 the module action row scrolls horizontally by design and reachable buttons stay clickable; landscape dialog body text scrolls inside the dialog with title and buttons visible. No clipped key label observed. | pass (visual check) |
| D3 — English restore and persistence | Switched back to English; applied immediately and persisted after force-stop relaunch. Accessibility-tree text on Home had 0 CJK characters (only the language option "中文" is expected). | **pass** |
| D3 — TalkBack labels | Accessibility tree content descriptions are localized (e.g. 电源菜单, 排序模块, 打开 WebUI bindhosts, 返回, 随机 vs English Power menu, Sort modules, Open WebUI bindhosts, Back). Spoken TalkBack output was not tested: TalkBack is not installed on the device (only `com.samsung.accessibility`). | partial |
| Localization exceptions | Product/technical tokens stay Latin in Chinese: PhantomSU, Manager, Shizuku, WebUI, Root, Android, Zygisk, Provider/UID, ZIP, SHA-256; third-party module metadata (bindhosts, `status: ready`, versions/authors, `Privileged Install Test`) is unchanged by design; the language choices System/English/中文 keep their names. | documented |

## Regression and cleanup checks

| Test | Observation | Result |
| --- | --- | --- |
| Home (English) | After upgrade and after restoring English: Root session active, 0 pending requests · Manager sessions: 1, Superusers 3, Modules 6, Zygisk Injected · monitor and daemon running, Provider `zygisksu · 1.5.3 (880-22a1bf5-release)`. | pass |
| Service unavailable and recovery | Stopped `shizuku_server` (pid 9931); after relaunch Home showed the dismissible "Shizuku is not running or not installed. Start Shizuku, then retry." banner and the "Shizuku unavailable" card, counts `—`, Kernel/Zygisk Unavailable. Restarted Shizuku with `/data/local/tmp/shizuku_starter` (new `shizuku_server` pid 15356); relaunch showed Root session active, 3 superusers, 6 modules again. | pass |
| Consent review cancel | Superuser → Termux → Revoke access (Chinese) showed the shared-UID 10414 disclosure, Manager actor UID 2000, session #2 and operation `acdfc73c-6339-4015-a0f7-a8a1bf94acd7`. Cancel closed it; Termux stayed 策略允许 · 永久 (policy unchanged, 3 rules). | pass |
| Backup export and import preview | Export created `phantomsu-settings-20261221-105015.json` (965 B) and showed 已导出设置备份。Import preview showed "架构 1 · 完整性已验证", "未发现与当前设置的差异。", Manager settings/appearance/sources/templates sections and exclusion text; cancelled without restoring. | pass |
| Cleanup | Removed `pass13-inert-valid.zip`, `pass13-not-a-zip.zip` and the exported JSON from Downloads; Downloads has no pass-13 leftovers. App-private review cache could not be inspected directly because the release build is not debuggable. Crash buffer had no PhantomSU entries. | done (cache not directly inspected) |
| Restored state | Language English; `font_scale=1.3`; `accelerometer_rotation=1`; `user_rotation=0`; `adb_wifi_enabled=1`; `lockscreen.disabled=0`; `enabled_accessibility_services` unchanged (`CircleToSearchAccessibilityService`); no pinned PhantomSU shortcut; Shizuku server running (pid 15356); build 39 installed; 3 superuser rules and 6 modules unchanged. | done |

Unexpected observation: an accidental tap during scrolling opened the zygisksu
WebUI, which displayed `srm: ERR module actions need an authorized session
(SRM_SESSION)`. It was closed with Close; no module action, grant or policy
changed. This was not investigated in pass 13.

## Evidence files

Screenshots are in `pass13-device/` (35 PNGs, captured with
`adb exec-out screencap -p`): `00-home-en.png`, `01-shortcut-dialog-en.png`,
`02-launcher-prompt.png`, `03-pin-cancel-settled-en.png`,
`04-pin-cancel-third-en.png`, `05-pin-success-en.png`,
`06-home-with-shortcut.png`, `07-shortcut-review-en.png`,
`08-shortcut-invalid-actor-en.png`, `10-shortcut-removed.png`,
`11-documentsui.png`, `12-package-review-valid-en.png`,
`14-package-review-invalid-en.png`, `15-language-zh-selected.png`,
`16-home-zh-relaunch.png`, `17-superuser-zh.png`, `18-modules-zh.png`,
`19-shortcut-dialog-zh.png`, `20-shortcut-dialog-zh-landscape.png`,
`21-after-process-death-zh.png`, `22-consent-review-zh.png`,
`23-consent-review-zh-landscape.png`, `24-backup-zh.png`,
`26-backup-import-preview-zh.png`, `27-home-zh-2.0-portrait.png`,
`28-home-zh-2.0-landscape.png`, `29-modules-zh-2.0-portrait.png`,
`30-modules-zh-2.0-landscape.png`, `31-settings-zh-2.0-portrait.png`,
`32-settings-zh-2.0-landscape.png`, `33-package-review-valid-zh.png`,
`34-package-review-invalid-zh.png`, `35-home-en-restored.png`,
`36-service-unavailable-en.png`, `37-service-restored-en.png`.

## Not run / limits

- TalkBack spoken output (TalkBack not installed); only content descriptions in
  the accessibility tree were checked.
- Manager lock runtime (device has no secure screen lock; none was set).
- "Shortcut pinned." confirmed state on a launcher that delivers the pin
  callback; Samsung's launcher pinned the shortcut without a success callback.
- Provider-failure/refresh UI, catalog review/download, live update/installer
  handoff, interrupted restore, module install/removal, and isolated-target
  tests (secure-lock device, test-signed update handoff) were not run: no
  isolated device/AVD is available and the primary device holds live data.
- Compose/instrumentation tests remain unavailable offline
  (`ui-test-junit4`/`ui-test-manifest` missing); Robolectric/JVM tests only.
- CI report archive HTML was not downloaded (needs authenticated GitHub
  access); run success and artifact creation/size were verified.
- Production signing and distribution remain blocked; build 39 is a
  debug-signed test artifact for internal testing only. The 03:14:52Z
  historical grant attribution remains open.
