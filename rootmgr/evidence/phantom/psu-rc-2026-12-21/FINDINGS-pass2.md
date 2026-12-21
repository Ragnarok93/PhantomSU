# SM-G986U1 validation — second pass, 2026-12-21 (P0 picker)

Device: Samsung SM-G986U1, Android 13 (API 33), build
TP1A.220624.014.G986U1UESCHXL1, kernel `4.19.113-27095354`, serial
R5CN102RCQZ, Android user 0, screen override 1080x2400, density 450.

## Final artifact

- Debug APK: `build/app/outputs/apk/debug/PhantomSU-v0.1(37)-arm64-v8a-debug.apk`
- Size: 25,695,319 bytes
- SHA-256: `87cbf9237bebb5c97af86a84cf09e0957d39d43bf836b140493ad4de9fe61271`
- Package `com.phantomsu.app`, versionCode 37, versionName 0.1, targetSdk 37
- Debug signer SHA-256:
  `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae`
  (same certificate as the installed build; `adb install -r -t` kept app data)
- Built with Windows Gradle 9.7.1 / JDK 21 and the existing `jniLibs`. The
  native build tasks were excluded because the Windows SDK has no NDK; the
  debug keystore was copied to a temporary `ANDROID_USER_HOME` and the real
  keystores were not changed. `:verifyS20Payload` passed.

## P0 picker — confirmed cause and fix

- Termux is installed as `com.termux`, uid 10414, `enabled=0` (default) on user 0.
  A second package, `com.termux.gui`, shares uid 10414 (`sharedUser`), is
  `enabled=4` (disabled-until-used) and is therefore excluded as disabled.
- The old picker (`installedChoices`) filtered out every app where
  `pm.getPackagesForUid(uid)?.singleOrNull() != packageName`. On this device that
  removed `com.termux` and `com.termux.gui` because the UID is shared. It was the
  first and only stage that lost Termux: the query returned the package and the
  label, but the shared-UID filter dropped it. Windows with 0 existing records
  never reached the list.
- Before the fix, on the installed build, browsing showed system and ordinary
  apps, but searching `termux` produced `No eligible apps found`
  (`45-picker-termux-before.png`).
- Fix: `AppPickerModel.kt` discovers ordinary user-0 packages and keeps shared-UID
  packages as distinct rows. Stable identity is `0:<packageName>`. Disabled apps
  (including disabled-until-used), system/profile UIDs outside 10000..19999 and
  the Manager's own UID are excluded with counts. Missing label falls back to the
  package name; missing icon falls back to a generic icon. Search is
  case-insensitive over label, package and UID. Rows are deduplicated by package
  and sorted by display label then package. `AppPicker` exposes active-filter
  text, Reset filters, Refresh, loading, failure+Retry, no-eligible and no-match
  states, refreshes on resume and package broadcasts, and shows shared-UID
  siblings. Confirmation still uses the exact uid+package and requires a live
  session; cancelling or closing performs no write.

### Device observations (final artifact unless noted)

- Unfiltered picker: `213 eligible apps · 38 shown · 175 system apps hidden ·
  24 disabled excluded` (`49-picker-after.png`).
- Search `termux` (label, mixed/partial): one row `Termux`, package `com.termux`,
  `UID 10414 · shares UID with com.termux.gui` (`50-picker-termux-after.png`,
  and final artifact `73-picker-final.png`).
- Search exact package `com.termux`: same single row
  (`51-picker-package-search.png`).
- Comparison app already listed with a grant: `aShell You`,
  `in.hridayan.ashell`, `UID 10019 · Manage on Superuser page`
  (`52-picker-ashell-after.png`). Previously unlisted eligible app: `GitHub`,
  `com.github.android`, uid 10028, appeared once in search `github` together with
  `Azahar` and `DuckStation` (`58-picker-github.png`).
- Review dialog for Termux showed the shared-UID warning and exact package/UID
  (`54-picker-termux-review.png`). Cancel returned to the picker; closing showed
  `Authorized apps (2)` (`55`, `56`).
- Reset filters restored the 38-row default list (`59-picker-reset.png`).
- Policy file before and after picker/cancel/final check was identical:
  `uid 10019 pkg in.hridayan.ashell allow` and
  `uid 2000 pkg com.phantomsu.app allow` only.

### Termux grant incident (disclosed)

At 03:14:52Z (21:14:52 local) `audit.log` recorded
`uid=2000 pid=18265 op=grant decision=allow com.termux via=root-delegation`,
followed by the app's normal refresh audit lines. No Allow action was issued by
the validation commands at that time, and the cause was not identified.
`policy.conf` was immediately restored with the same gateway the app uses:
`sh /data/local/tmp/srm/gateway.sh revoke 10414` returned
`revoked uid=10414 rules=1 sessions_closed=0` (`71-termux-revoke.txt`). The
policy file again has exactly the original two rules. Termux discovery remains
independent of that rule; the final picker and update checks ran after the
revoke.

## Other P0 fixes

### Update-check networking

- Cause: `AboutScreen` launched `UpdateChecker.check` in the composition's
  main-dispatcher coroutine, and `fetch` performed blocking `InetAddress`
  and HTTPS work there. Android rejects main-thread networking; the resolver
  catch converted that exception to `Could not resolve download host.`
- Fix: `UpdateChecker.fetch` now runs under `withContext(Dispatchers.IO)`.
  `PublicHttp` exposes `DownloadHostResolutionException` with its cause.
  `UpdateChecker` distinguishes `DNS_ERROR`, `TIMEOUT`, `TLS_ERROR`,
  `INVALID_ENDPOINT`, `RATE_LIMITED`, `NO_RELEASE`, `SERVER_ERROR`,
  `MISSING_METADATA`, `OFFLINE` and cancellation.
- Device before: `Could not resolve download host.` (`47-update-check-before.png`).
  Device after: `No published release was found for this project.` (HTTP 404
  from `api.github.com` for `Ragnarok93/PhantomSU`; `60-update-check-after.png`).
  The live check now reaches the service. No release exists, so download,
  progress, cancel and installer handoff were not exercised.
- Unit tests cover the dispatcher switch, status codes and every mapped failure.
  Trust checks (public address, HTTPS pinning, GitHub host allow-list) remain.

### Large fonts, navigation and Home

- Cause of original clipping: fixed 64 dp items held one-line 9 sp labels in a
  narrow pill and a two-column Home row; at 2.0 labels clipped and the
  `Superusers` card wrapped.
- Fix: at font scale >= 1.5 the floating and standard bars use wider/taller
  items with single-line 8 sp labels (system scale still applies), the pill
  padding/spacing shrink, and the Home count cards become full-width rows with
  the count right-aligned. Standard navigation uses an adaptive custom bar at
  large fonts; the normal M3 bar is unchanged below 1.5.
- Device checks:
  - Floating Home at 1.0, 1.15, 1.3, 1.5, 1.75, 2.0: no clipped labels, no
    awkward Home count wrap (`61-float-home-*`, final `66-float-home-2.0-final`,
    final build `72-home-final.png`).
  - Standard at 2.0 (`64-standard-home-2.0-fixed.png`) and floating at 2.0
    (`66-float-home-2.0-final.png`) show full `Superuser`, `Modules`,
    `Settings` labels.
  - Landscape at 2.0: floating and standard bars stay inside the screen with
    full labels (`69`, `70`). Content scrolls behind the bars as designed.
  - Picker at 2.0 shows header, search, filter chip, active-filter row and the
    Termux row with shared-UID text (`67`, `68`); helper text was shortened after
    that capture so keyboard-open layouts give the list more room.
  - Not every style/scale/orientation combination was captured; standard at
    1.0-1.75 and landscape at other scales were not individually inspected.
- Note: an intermediate large-font standard build briefly rendered a full-height
  selected item; fixed before the final artifact by bounding item height and
  removing `fillMaxSize` from the inner column (`63-standard-home-2.0.png` is
  the discarded-bug capture; `64` is the fixed capture).

### Onboarding persistence

- Base `4c8d435` (and older) had no onboarding code or preference. Build 37
  introduced the dialog and stored only `seen=true`. Therefore the dialog shown
  once after upgrading from the old build was expected, not lost user state.
- `Onboarding.kt` now uses versioned acknowledgment
  (`ack_version`, `ONBOARDING_VERSION=1`) and treats legacy `seen=true` as
  version 1. Acknowledging writes both keys with `commit()`.
- Device: after installing the new build over build 37 (prefs contained only
  `seen=true`), onboarding did not reappear; the pref file stayed valid.
  Fresh-install and materially revised-version behavior are unit-tested
  (`OnboardingTest`) because a clean data install would delete current data.
  Lint warns `ApplySharedPref` for the intentional synchronous `commit()`.

## Automated verification (final tree)

- Command: `./gradlew.bat :app:testDebugUnitTest :app:lintDebug
  :app:assembleDebug :verifyS20Payload` with Windows SDK paths (temporary
  `local.properties`), temporary `ANDROID_USER_HOME` holding the WSL debug
  keystore, and native rebuild tasks excluded (no Windows NDK). `BUILD
  SUCCESSFUL`, exit 0; `:verifyS20Payload` ran.
- Unit tests: 268 tests in 44 suites, 0 failures, 0 errors, 0 skipped.
  New/changed suites: `AppPickerModelTest` (8 tests), `OnboardingTest` (5),
  `ManagerUpdateTest` (added IO dispatch, status mapping and four
  `RunProcessTest` cases: stdin/close, timeout destroy, interruption, concurrent
  pipe drain, wait failure/recovery).
- Lint: 35 warnings, 0 errors (includes the intentional `ApplySharedPref`
  warning for onboarding `commit()`).
- First full attempt failed one Robolectric setup test
  (`BuiltinProfilesTest`, `NoSuchFileException` on its temp data directory) when
  the command was cut off by the tool timeout; the clean rerun passed all 268.
- Instrumentation/Compose UI tests were not run (none applicable/configured).

## Device state after validation

- Boot ID unchanged: `93199902-7e3e-4331-8179-5204ba413113`.
- Screen lock remains disabled (`cmd lock_settings get-disabled` = `true`).
- Shizuku `API_V23` and `INTERNET` remain granted.
- `srmd` PID 20191 and `shizuku_server` PID 28896 unchanged.
- Policy file restored to the original two rules (see above).
- Display settings restored: font scale 1.3, `accelerometer_rotation=1`,
  `user_rotation=0`; navigation style restored to `floating`; app launched in
  portrait.
- Onboarding pref: legacy `seen=true` retained; no data was cleared.

## Evidence additions

`43-superuser-before.png`, `44-picker-before.png`,
`45-picker-termux-before.png`, `46-picker-ashell-before.png`,
`47-update-check-before.png`, `48-superuser-after.png`,
`49-picker-after.png`, `50-picker-termux-after.png`,
`51-picker-package-search.png`, `52-picker-ashell-after.png`,
`53-picker-other-app.png`, `54-picker-termux-review.png`,
`55-picker-after-cancel.png`, `56-superuser-after-cancel.png`,
`57-picker-rar.png`, `58-picker-github.png`, `59-picker-reset.png`,
`60-update-check-after.png`, `61-float-home-<scale>.png` for 1.0/1.15/1.3/
1.5/1.75/2.0, `62`/`63` intermediate large-font checks, `64`/`65` fixed,
`66-float-home-2.0-final.png`, `67`/`68` picker at 2.0,
`69`/`70` landscape 2.0, `71-termux-revoke.txt`, `72-home-final.png`,
`73-picker-final.png`.

## Remaining open items

- Production signing credentials, clean native NDK/Rust rebuild in this
  environment, release R8 validation, and the R8 missing zstd/xz classes remain
  blockers for a release artifact.
- Manager lock runtime remains blocked by the device's missing secure screen
  lock.
- Fresh-install onboarding, TalkBack, dynamic colors, complete style/scale/
  orientation matrix, new picker error/refresh under real provider failure,
  update download/installer handoff (no published release), and the wider P1/P2
  workflow items remain not run or partial.
- The source of the unexpected `com.termux` grant during this pass was not
  found; keep it on the investigation list (audit shows `via=root-delegation`,
  peer uid 2000, pid 18265).
