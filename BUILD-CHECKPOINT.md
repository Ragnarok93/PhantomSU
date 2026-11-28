# PhantomSU build checkpoint — installed and verified on SM-G986U1

Installed APK: `build/app/outputs/apk/debug/PhantomSU-v0.1(1)-arm64-v8a-debug.apk`
sha256 `59106fec34f6606929fea38f2a92659b32546ad70a397c9cd557e84c35dd4152`
(23,767,002 bytes, `com.phantomsu.app` v0.1 code 1, minSdk 31 / target 37, arm64-v8a)

Installed with `adb install -r -t` on R5CN102RCQZ, cold-launched and driven through
every screen; see `rootmgr/evidence/phantom/` in the workspace repo for the
screenshots and the per-screen log.

Debug builds embed `BuildInfo`'s build timestamp, so a later rebuild is behaviourally
identical but has a different APK digest; the digest above identifies the artifact
that was installed and verified.

Reproducibility proof on this tree: `clean :app:assembleDebug` succeeded in 9m08s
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
| Manager: gateway unavailable | `PendingGhostlockGateway` is the merged transport; fail-closed by design |
| Diagnostics: root service not running | `srmd` absent on this boot |

Not exercised: the Run / arm path (a second chain against a live one was out of
scope), and the manager pages' live data (no gateway transport yet).
