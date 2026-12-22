# PhantomSU pass-14 — Shortcut pin callback fix and Manager checks

Date: 2026-12-22. Branch: `Release-Candidate`, HEAD
`248e25b` (stop-hang fix, committed/pushed before this pass). All pass-14
work is uncommitted on top of that revision. No commit or push was made.

## Baseline preserved

The pre-fix candidate build 45 is preserved as historical:

- `PhantomSU-v0.1(45)-arm64-v8a-release.apk`, 4,406,951 bytes, SHA-256
  `4edd46fe0da8534be28827e80682206a7329be8be6d465d33b2980a3fc1a6be3`,
  debug-signed.
- Its earlier result (348 tests in 55 suites, lint 0 errors / 61 warnings /
  9 hints) predates the callback fix and was not transferred to the patched
  artifact.
- Historical device observations are retained: module inventory 6 of 6,
  total module storage 12.1 MiB (6 of 6 measured), bindhosts storage
  870.0 KiB and updated `2026-12-22T06:43:27Z`.

## Patch reconciliation and source changes

The accompanying `PhantomSU-Shortcut-Pin-Callback.patch` was not present in
the workspace (`find` across the project and temp locations found no such
file), so `git apply --check` could not be run. The local files were compared
with `248e25b` and the three described changes were reconciled manually:

- `app/src/main/kotlin/com/srm/manager/ui/ShortcutUi.kt`: `ShortcutPinReceiver`
  now passes the raw `resultCode` to `acceptPinCallback`; unused
  `android.app.Activity` import removed.
- `app/src/main/kotlin/com/srm/manager/data/ManagerShortcuts.kt`:
  `acceptPinCallback` now takes `resultCode: Int` and accepts only `-1`
  (`Activity.RESULT_OK`) and `0` (observed Samsung One UI approval). It still
  requires `ShortcutContract.ACTION_PIN_RESULT`, a nonblank attempt id, and a
  registered attempt; delivery remains one-time and is not inferred from
  request submission, a timer or a previously pinned shortcut.
- `app/src/test/kotlin/com/srm/manager/data/ManagerShortcutsTest.kt`: added
  and updated coverage for Samsung code 0, standard code -1, unexpected codes
  (1, -2), wrong action with 0/-1, null/blank/stale attempt ids, duplicate
  deliveries and cleanup after confirmation/dismissal. Cancellation, retry,
  timeout and synchronous-callback tests are kept. `ManagerShortcutsTest` now
  has 14 tests.

The receiver stays `exported="false"` in `AndroidManifest.xml`.

## Permission review — mode 0737 (independent release blocker)

The working tree from the previous pass still sets module directories to
`0737` in `srmd`, `boot_hook.sh prepare` and `module_install.sh`. That mode is
temporarily needed for the uid-2000 `srmd` to read/measure module storage, but
it gives the Unix "other" class read, write and search bits.

An isolated, non-executable host fixture was created under WSL root, owned
`0:0`, and tested as uid 2000:

| Mode | Directory listing (read) | `touch` in directory (write/search) |
| --- | --- | --- |
| `0733` | denied (`ls: Permission denied`) | allowed |
| `0737` | allowed (listed fixture dir/file) | allowed |
| `0730` | denied | not tested |

Conclusion: `0737` grants directory listing to every local uid in the "other"
class, not only to uid-2000 `srmd`. The pre-existing `0733` already granted
other write/search. Least privilege needs a separate design (for example a
dedicated group/ACL or root-side measurement) and L-level review before wider
deployment.

No phone permissions were broadened or changed in this resume. Existing phone
module directories remain `drwx-wxrwx` (`0737`) from the prior pass. This
blocker is separate from the launcher callback fix.

## Host verification and patched artifact

Incremental WSL command (offline, no daemon, 1.7 GB heap, 2 workers):

```
sh gradlew_run.sh :app:assembleRelease :app:testDebugUnitTest :app:lintDebug \
  :app:compileReleaseKotlin :verifyS20Payload -PallowDebugSignedRelease=true \
  --offline --no-daemon --max-workers=2 \
  -Dorg.gradle.jvmargs="-Xmx1700m -XX:MaxMetaspaceSize=768m"
```

Result: `BUILD SUCCESSFUL in 20m 30s`, exit 0, 97 tasks (23 executed,
74 up-to-date). The focused `ManagerShortcutsTest` run before this also
passed (`BUILD SUCCESSFUL in 2m 35s`).

- Unit tests: **349 tests in 55 suites**, 0 failures, 0 errors, 0 skipped.
  `ManagerShortcutsTest`: 14 tests, 0 failures/errors.
- Lint: **0 errors, 61 warnings, 9 hints**.
- Release Kotlin compile and `:verifyS20Payload` passed in the same run.

Artifacts preserved in `pass14-build/`: `test-summary.txt`,
`lint-results-debug.txt`, `lint-results-debug.xml`. The WSL distro restarted
after the build ended and cleared `/tmp`; the raw Gradle log was not
preserved, but the command/result above and the generated report files remain.

Patched APK:

- File: `PhantomSU-v0.1(45)-arm64-v8a-release.apk`
- Size: **4,406,991 bytes** (+40 bytes vs pre-fix build 45)
- SHA-256: `889dc2b640ccf2ae7318c8cba4e6b568c241cd8c80e7f722441d4ac6fd672477`
- versionCode 45, versionName 0.1, minSdk 31, targetSdk 37, `arm64-v8a`
- Signer: debug certificate SHA-256
  `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae`
  (same debug signer as pre-fix build 45; internal non-production build only).

## Device verification (SM-G986U1)

Install with `adb -s R5CN102RCQZ install -r -t` over pre-fix build 45:
**Success**. `versionCode=45`, `lastUpdateTime=2026-12-22 07:12:56`,
`firstInstallTime` stayed `2026-12-19 23:03:41` (app data kept). Boot id
`12de1927-70bf-4ac7-9369-fd68154417ac`, SELinux `Enforcing`, `srmd` PID
29761 unchanged. No grant, policy, module, screen-lock or reboot state was
changed.

| Check | Observation | Result |
| --- | --- | --- |
| Home after upgrade | Root session active; 3 superusers, 6 modules; Zygisk Injected; provider `zygisksu · 1.5.3 (880-22a1bf5-release)`. | pass |
| Modules storage | `Total module storage: 12.1 MiB (6 of 6 modules measured).`; bindhosts `Storage 870.0 KiB`, `Updated 2026-12-22T06:43:27Z`. | pass (historical inventory preserved) |
| Shortcut Cancel → Retry → Pin | Fresh pin opened Samsung "Add to Home screen?". Cancel returned to the dialog and settled to neutral "Pinning wasn't confirmed. You can try again." with Pin enabled; no callback broadcast. Retry then Add showed "Shortcut pinned." once. One `com.phantomsu.app.action.PIN_RESULT` broadcast was delivered at `07:16:56.073` with `resultCode=0`, receiver `com.srm.manager.ui.ShortcutPinReceiver`, `exported=false`; `dumpsys shortcut` showed `Pinned: phantomsu-webui-bindhosts`. | **pass** |
| Repeat request while already pinned | After the successful pin, tapping Pin again and then Cancel on the Samsung prompt delivered a code-0 `PIN_RESULT` at `07:17:38.459`; a second repeat Cancel delivered code 0 at `07:19:29.402`; pressing Back on the prompt also delivered code 0. The dialog showed "Shortcut pinned." and the existing shortcut stayed pinned. Callbacks arrived about 50 ms after the prompt response (well before the 600 ms return grace period); this is launcher behavior for an already-pinned shortcut, not a timeout/grace issue. The statement was true for the existing shortcut, but a cancelled repeat prompt still produced an approval callback from this launcher. Recorded, no further code change. | observed / limitation |
| Late callback after dismissal | Not forced on device. The receiver is not exported, so a shell broadcast cannot reach it; unit tests cover dismissal dropping registration and late/duplicate callbacks being ignored. | unit-tested only |
| WebUI load and session recovery | bindhosts WebUI loaded. Closed the app's manager session externally (`gateway.sh close 3`, sessions `count=0`), then closed and reopened the WebUI. The app opened new sessions (9, 11) and loaded the WebUI again. | **pass (recovery)** |
| WebUI unrecoverable session error message | Stable marker `session required` mapped to localized message; verified by host unit tests only, not induced on device. | unit-tested only |
| Service unavailable and recovery | Killed `shizuku_server` PID 2428; relaunch showed the "Shizuku is not running or not installed. Start Shizuku, then retry." banner, "Shizuku unavailable" card, `—` counts, and Unavailable kernel/Zygisk. Restarted with `/data/local/tmp/shizuku_starter` (PID 9614); relaunch showed Root session active, 3 superusers, 6 modules, Zygisk Injected and the provider again. | **pass** |
| Settings/theme persistence and process recreation | Selected Dark (highlighted, dark UI); force-stopped and relaunched; Dark was still selected. Restored System (highlighted). No crash. | **pass** |
| Interrupted flow | Back cancelled the Samsung prompt. Because the shortcut already existed, the repeat behavior above applied (code-0 callback, "Shortcut pinned."). Dialog close worked; no crash. Fresh Cancel had already settled neutral. | partial/observed |

## Cleanup and restored state

- Removed only the test-created `phantomsu-webui-bindhosts` launcher item with
  launcher long-press → Remove. Verified `dumpsys shortcut` has no pinned
  PhantomSU shortcut and `cmd shortcut get-shortcuts` returns no PhantomSU
  shortcut. No package-wide shortcut reset was used. Unrelated home icons and
  shortcuts remained (`ChatGPT`, `Brave`, `My Files`, `Beacon`).
- Shortcut dialog closed.
- Removed confirmed temporary device files: `/data/local/tmp/psu-fixture.zip`,
  `/data/local/tmp/ui.xml`, `/data/local/tmp/hp.xml`,
  `/data/local/tmp/hp2.xml`. No `/sdcard/psu14-*` file remained. Removed host
  temp `psu-ui.xml`.
- Final device state: boot id unchanged, SELinux `Enforcing`, `srmd` PID
  29761, `shizuku_server` running (PID 9614), app sessions `count=0`, 6 module
  directories unchanged (`drwx-wxrwx`, mode `0737`), `font_scale=1.3`,
  `accelerometer_rotation=1`, `user_rotation=0`, accessibility service
  unchanged. Language English and theme System restored.

Screenshots added in `pass14-device/`:
`05-shortcut-cancel-build45fix.png`, `06-shortcut-pinned-build45fix.png`,
`07-shortcut-repeat-cancel-build45fix.png`,
`08-shortcut-repeat-cancel2-build45fix.png`,
`09-webui-bindhosts-build45fix.png`,
`10-webui-session-renewed-build45fix.png`,
`11-service-unavailable-build45fix.png`,
`12-service-recovered-build45fix.png`, `13-theme-dark-build45fix.png`,
`14-theme-dark-relaunch-build45fix.png`,
`15-theme-system-restored-build45fix.png`,
`16-shortcut-back-cancel-build45fix.png`,
`17-shortcut-removed-build45fix.png`.
Earlier `00`–`04` screenshots from the pre-fix build remain unchanged.

## Not run / blocked

- Production release signing credentials absent; patched build 45 is a
  debug-signed internal artifact.
- Mode `0737` module-directory permission is an independent release blocker;
  not changed in this pass.
- Provider metadata recovery / failed provider rollback remain open.
- The historical `03:14:52Z` grant attribution remains open.
- Fresh-install and isolated-device tests were not run; the live SM-G986U1
  holds user data and no spare arm64 target/AVD is available.
- Manager lock runtime (no secure screen lock), TalkBack spoken output
  (TalkBack not installed), and Compose instrumentation tests (offline
  dependencies missing) remain untested.
- Live provider-failure/driver-failure and unrecoverable WebUI session error
  UI were not induced on the primary device; use inert fixtures or host tests.
