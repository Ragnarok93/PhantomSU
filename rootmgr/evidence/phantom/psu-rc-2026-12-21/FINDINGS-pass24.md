# FINDINGS — pass 24 (2026-12-23)

Branch `Release-Candidate`, HEAD `4b011e5ad189ea18f6f176f76b710a86f9d4a48b`,
tracking `origin/Release-Candidate` at the same SHA. Pass-24 work is uncommitted
and lives outside the repository in the isolated workspace below. No commit,
push, workflow dispatch, install, uninstall or device data change was performed.
Candidate remains internal.

## 1. Source identity

- Repository: `PhantomSU-repro` (nested git repo under workspace root).
- HEAD: `4b011e5ad189ea18f6f176f76b710a86f9d4a48b`.
- Working tree: passes 17-23 edits present (11 tracked + 10 untracked). No reset or reapply.
- Source files used:
  - `app/src/main/kotlin/com/srm/manager/ui/ShortcutUi.kt`
    (SHA-256 `f48a556d8ef93003cbfb4f9b7f5d8000295eb23b76e3fae23f102ffd863e4b74`)
  - `app/src/main/kotlin/com/srm/manager/data/ManagerShortcuts.kt`
    (SHA-256 `938521a7a6f074e7c945c8708caf9741b05c0ebeb523572695b440c53ce4f1af`)
- Companion generator `PhantomSU-Shortcut-Fixture.py` was not present on the workstation.
  The isolated project was implemented directly following the pass-24 boundaries.

## 2. Isolated workspace

- Path: `C:\Users\Admin\PhantomSU-QA\pass24-20261222202107`
- Root project name: `ShortcutFixture` (single module `:app`).
- Application ID: `com.phantomsu.shortcutfixture`
- Test application ID: `com.phantomsu.shortcutfixture.test`
- Resource namespace: `com.ghostlock.app` (R package kept compatible with source).
- Min SDK 31, target SDK 37, compile SDK 37.2.
- JDK 21, Gradle 9.7.1, AGP 9.1.0, Kotlin 2.4.20, Compose 1.12.1, Material3 1.3.2.

## 3. Source extraction

- `ManagerShortcuts.kt` copied verbatim; SHA-256 matches input (`938521a7...`).
- `ShortcutUi.kt` trimmed to the `CreateShortcutDialog` block plus private helpers
  (`shortcutKindLabel`, `shortcutNameErrorLabel`) and `ShortcutPinBus`. The
  platform `AndroidShortcutPublisher` and `ShortcutPinReceiver` were replaced with
  an inert publisher stub that cannot contact the launcher. `ShortcutReviewDialog`
  was removed (not needed for the dialog under test).
- Isolated `ShortcutUi.kt` SHA-256: `c29382151ee8e5274f8bd8518b6473c055821d3898794b69661c30456a10eed5`.
- Verified present in the extracted dialog: `CreateShortcutDialog`, callback
  handling (`acceptPinCallback` path via `ShortcutPinSession`), timeout fallbacks
  (`SHORTCUT_PIN_RETURN_GRACE_MS`, `SHORTCUT_PIN_FALLBACK_TIMEOUT_MS`,
  `LaunchedEffect`, `settleNotConfirmed`), retry helper
  (`shortcutPinRetryEligible`) and button label logic (`mgr_shortcut_pin_again` /
  `mgr_shortcut_pin`).
- Inert stubs added: `ModuleInfo`, minimal `ManagerSnapshot`, `AndroidShortcutPublisher`.
- Strings copied from `app/src/main/res/values/strings.xml` (43 `mgr_shortcut_*` entries).

## 4. Local assembly

Commands (run from the PhantomSU checkout, isolated project as `-p` target):

```
gradlew.bat -p <out> projects --console=plain
gradlew.bat -p <out> assembleDebug assembleDebugAndroidTest --console=plain --stacktrace
```

- `projects`: BUILD SUCCESSFUL, root `ShortcutFixture`, only `:app`. No Manager modules.
- `assembleDebug`: BUILD SUCCESSFUL.
- `assembleDebugAndroidTest`: BUILD SUCCESSFUL.
- No NDK, Rust, native payload or Git versioning tasks appeared.

## 5. Artifact verification

Host APK (`app-debug.apk`):
- Path: `app/build/outputs/apk/debug/app-debug.apk`
- Bytes: 28,346,910
- SHA-256: `76aa315e38bc37081320c9403c5c4f2999f7ad11e740c63d3658f1276f5d6a9f`
- Application ID: `com.phantomsu.shortcutfixture`
- minSdk 31, targetSdk 37
- Permissions: only `com.phantomsu.shortcutfixture.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (self, from AndroidX)
- Signer: Android Debug, SHA-256 `37a33801970045a8ca87ef8db58f5c16979ceffcf9a606840a45218697fbec2f`

Test APK (`app-debug-androidTest.apk`):
- Path: `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`
- Bytes: 2,514,537
- SHA-256: `af86d2e5990fc0f13256f26bf777c03a003a33f1be2df36ef55dc00db22b9c28`
- Package: `com.phantomsu.shortcutfixture.test`
- Instrumentation target: `com.phantomsu.shortcutfixture`
- Runner: `androidx.test.runner.AndroidJUnitRunner`
- Signer: Android Debug, SHA-256 `37a33801970045a8ca87ef8db58f5c16979ceffcf9a606840a45218697fbec2f` (matches host)
- Test class `com.srm.manager.ui.FixtureRetryTest` present (classes3.dex)
- Method names present: `callbackAllowsAnotherRetry`, `timeoutAllowsAnotherRetry`

Both APKs share the same debug signer (`37a33801...`), as required.

## 6. Original-to-adapted test mapping

| Pass-21 method (original) | Fixture method (adapted) | Differences |
| --- | --- | --- |
| `ShortcutDialogInstrumentedTest.freshStateRendersAndSendsNoRequest` | (not required by pass-24; covered by host Compose smoke tests) | n/a |
| `ShortcutDialogInstrumentedTest.cancelRetryTimeoutIssuesOneAttemptPerTap` | `FixtureRetryTest.callbackAllowsAnotherRetry` and `FixtureRetryTest.timeoutAllowsAnotherRetry` | Setup: same module `m3probe`, actorUid 2000, FakePublisher with `hasPinnedShortcut = false` then pinned. Timing: first method delivers a launcher callback via `callbacks.deliver(...)`; second settles through `mainClock.advanceTimeBy(FALLBACK_TIMEOUT_MS + 100)` with no callback. Assertions: zero dispatches on first tap, `Already pinned.` + `Pin again` appear, then one dispatch on explicit retry, delayed callback arms a second retry (stable ID retained, attempt ID changes), stale callback rejected; timeout path yields exactly two dispatches. UI target: standalone host `com.phantomsu.shortcutfixture` instead of `com.phantomsu.app`; inert publisher; no real launcher. |
| `ShortcutRetryComposeTest.delayedCallbackArmsSecondRetry` | `callbackAllowsAnotherRetry` | Same logic, moved to instrumented (device) test class with local `ShortcutPinCallbacks` instance instead of `ShortcutPinBus.callbacks`. |
| `ShortcutRetryComposeTest.timeoutArmsSecondRetry` | `timeoutAllowsAnotherRetry` | Same logic, device clock via Compose test rule. |

The original pass-21 tests remain unexecuted against the full Manager and are preserved.

## 7. Physical execution

Not run. No install authorization was granted for this pass. The two temporary package IDs
(`com.phantomsu.shortcutfixture`, `com.phantomsu.shortcutfixture.test`) were not installed on
the SM-G986U1. The installed Manager (build 45, SHA-256 `889dc2b6...`) and its data, settings
and launcher state were left unchanged. No device changes were made.

Pending action (narrow): install the reviewed pair, run only `callbackAllowsAnotherRetry` and
`timeoutAllowsAnotherRetry`, capture start/terminal records, durations, failures and screenshots,
confirm no real Samsung launcher pin request, then remove both temporary packages and re-verify
the original Manager digest and shortcut count.

## 8. Five independent statuses

| Area | Status |
| --- | --- |
| Source extraction | passed |
| Local assembly | passed |
| Package verification | passed |
| Physical execution | not run |
| Full Manager acceptance | blocked |

## 9. First concrete failure and smallest missing prerequisite

- No build or packaging failure occurred. The first (and only) open prerequisite is install
  authorization for the two temporary UI packages on the SM-G986U1 (API 33, user 0), plus
  the physical run and cleanup described in section 7. Full Manager acceptance additionally
  requires an authorized Manager build signed with the installed app's key (`c5228023...`) so
  the current shortcut UI can be exercised in place without replacing build 45.
