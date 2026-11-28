简体中文 | [English](phantomsu-consolidation-progress.md)

# PhantomSU 整合进度（2026-11-28）

## 基线

目标检出初始提交为 `a7f86f3dc65ffcbacabfdd4f8b1284ce585b9677`。导入的 GhostLock 已提交源码基线为 `d318057c267743c8a5254f793f88a6440a8b1978`。GhostLock 无关本地改动未导入，也未修改。

## 已完成 Batch 1

- 将 GhostLock 已提交源码树导入此 PhantomSU 检出。
- APK identity 改为 `com.phantomsu.app`，标签改为 `PhantomSU`。
- 将 SRM Manager Kotlin 代码和 unit tests 导入同一 `:app` module。
- 移除 SRM 的独立 launcher activity，并修复多余右花括号。
- 从合并源码移除 SRM 的 Shizuku transport。Manager 使用 `PendingGhostlockGateway`，在认证 GhostLock root-child gateway 存在前 fail closed。
- 新增 Material 3 的 One UI 风格 shell，包含 Overview、Root、Manager 和 Tools。Android 12+ 使用 dynamic color；既有 GhostLock editor 在增量迁移期间保留在 Tools。

UI 遵循 Android Material 3 Compose 的 themed component/dynamic color 指引，以及三到五个同级目标使用 navigation bar 的指引：<https://developer.android.com/develop/ui/compose/designsystems/material3> 与 <https://developer.android.com/develop/ui/compose/components/navigation-bar>。

## 明确未实现

- 直接 uid 0 root-child gateway 与第三方 app API。
- KernelSU/Magisk 兼容的 `/system/bin/su` interception、modules、Zygisk 或 mounts。
- 任意设备侧实验、module load、re-arm、stop 或 restart。

## 验证状态

- `git diff --check`：通过。
- 合并后的 SRM Kotlin source 检查：无 trailing whitespace，且无 `ShizukuGateway` 或 `rikka.shizuku` 引用：通过。
- Gradle compile：受阻。Windows host 没有可用 JDK；`java` 不存在且 `JAVA_HOME` 无效。JDK 可用前，不得把本 Batch 视为 APK build 成功。
