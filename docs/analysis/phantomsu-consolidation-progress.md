# PhantomSU consolidation progress (2026-11-28)

## Baseline

The target checkout began at `a7f86f3dc65ffcbacabfdd4f8b1284ce585b9677`. The imported GhostLock committed source baseline is `d318057c267743c8a5254f793f88a6440a8b1978`. GhostLock's unrelated local work was not imported or modified.

## Batch 1 completed changes

- Imported GhostLock's committed source tree into this PhantomSU checkout.
- Changed the APK identity to `com.phantomsu.app` and label to `PhantomSU`.
- Imported the SRM Manager Kotlin code and unit tests into the same `:app` module.
- Removed SRM's separate launcher activity and repaired its stray closing brace.
- Removed SRM's Shizuku transport from the merged source. The manager uses `PendingGhostlockGateway`, which fails closed until the authenticated GhostLock root-child gateway exists.
- Added a Material 3 One UI-influenced shell with Overview, Root, Manager, and Tools destinations. It uses dynamic color on Android 12+ and keeps the legacy GhostLock editor under Tools during incremental migration.

The UI follows Android's Material 3 Compose guidance for themed components and dynamic color, plus its navigation-bar guidance for three to five peer destinations: <https://developer.android.com/develop/ui/compose/designsystems/material3> and <https://developer.android.com/develop/ui/compose/components/navigation-bar>.

## Explicitly not implemented

- The direct uid 0 root-child gateway and third-party app API.
- KernelSU/Magisk-compatible `/system/bin/su` interception, modules, Zygisk, or mounts.
- Any device-side experiment, module load, re-arm, stop, or restart.

## Verification status

- `git diff --check`: passed.
- Merged SRM Kotlin source check: no trailing whitespace and no `ShizukuGateway` or `rikka.shizuku` references: passed.
- Gradle compilation: blocked. This Windows host has no usable JDK; `java` is absent and `JAVA_HOME` is invalid. Do not treat this batch as a successful APK build until a JDK is made available.
