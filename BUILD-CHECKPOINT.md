# PhantomSU build checkpoint — installed and verified on SM-G986U1

## Current device artifact: code 14 (2026-12-12, real-reboot proof)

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
