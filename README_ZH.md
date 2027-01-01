# PhantomSU

[English](README.md)

PhantomSU 是面向特定 Samsung 设备的内核 root 管理器。当前版本包含 KernelSU-Next
风格的管理器界面（Superuser、Modules、Repositories、Settings）和 SRM 用户态服务工具。

> **警告。** 这是研究软件，目前只在一台 Galaxy S20+（`SM-G986U1`，内核
> `4.19.113-27095354`）上做过设备验证。启用 root 会削弱设备安全性并可能导致数据丢失。
> 安装前请阅读 [KNOWN_ISSUES.md](KNOWN_ISSUES.md)、[SECURITY.md](SECURITY.md) 和
> [RECOVERY.md](RECOVERY.md)。

## 当前状态

**仅限内部测试。** 真机仍是 Galaxy S20+（SM-G986U1，Android 13，用户 0）上的构建 74，签名与本机调试密钥不同，不能原地升级。当前代码加入模块安装风险检测、KernelSU-Next 模块兼容、管理器改进以及第 51 轮 `su`/root 配置。主机测试和隔离设备检查通过；未在手机上安装新 APK，也未向生产树部署重建的 harness。下表记录较早的验证结果。

| 项目 | 验证范围 |
| --- | --- |
| 管理器 | [第 31 轮](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass31.md)通过 403 项测试。[第 32 轮](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass32.md)通过 408 项测试，其中包括 5 项诊断隐私测试。真机生物识别、TalkBack、最近任务隐私保护及进程终止后的恢复仍待验证。 |
| 模块 | [构建 45](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass14.md)显示了 6 个已安装模块，测得全部 6 个模块的存储占用，并成功重新打开一个 WebUI。其他模块的兼容性以及提供程序更新失败后的恢复仍待验证。 |
| 真机测试 | [第 25 轮](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass25.md)使用的是独立测试应用。[第 27 轮](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass27.md)确认手机上安装的旧版管理器缺少调试测试所需的 Activity。完整管理器仍未通过真机验收。 |
| 发布 | 正式签名和保留应用数据的升级路径仍待验证。GitHub 构建通过并不代表可以公开发布。 |

**诊断隐私。** 默认不包含最近的审计记录。可选择在本次预览中加入最多 50 条记录。保存或分享前请检查实际文本，其中仍可能包含设备信息、错误详情和个人信息。

请参阅[已知问题](KNOWN_ISSUES.md)、[支持设备](SUPPORTED_DEVICES.md)、[恢复指南](RECOVERY.md)和[功能对照表](docs/PARITY_MATRIX.md)。历史记录见[第 10 轮](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass10.md)和[第 11 轮](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass11.md)。

## 管理器功能

- 设置备份与恢复：通过 Android 文件选择器导出/导入，校验 schema 与完整性，支持预览、差异比较、
  分项恢复、确认、取消和失败回滚；导入前原子写入持久恢复日志，恢复失败时会提示重试，真机进程终止后的行为仍待验证。
  不导出或恢复凭据、令牌、会话、有效授权记录和可执行模块清单。
- 同意审查与审计：策略更改和待处理请求经统一显式审查对话框确认；确认时重校验包、UID、用户、会话与请求；
  本地保存无敏感信息的操作 ID 决策记录；审计界面区分策略变更与系统记账，显示覆盖范围与截断，
  不把筛选当作设备日志删除。诊断预览支持脱敏和保存。
- 本地权限模板：创建、编辑、复制、删除、导入、导出、校验、预览、搜索、排序和修改差异；
  显示来源、版本、最近刷新与支持字段摘要；支持可选的只读远程模板校验刷新、冲突保留和离线缓存；
  模板不会自动应用到设备授权，实际生效配置等价性仍为部分验证。
- 仓库与更新：支持内置/自定义源、连接测试、离线缓存标记、搜索筛选、配置导入/导出和排序；
  更新检查使用固定 HTTPS，区分稳定版与预发布版，启动检查可选且限流，HTTP 404 不当作无发布版本的结论；
  仅接受唯一且带 SHA-256 摘要的 `PhantomSU-arm64-v8a-release.apk`，校验摘要、包名、版本号和签名证书后，
  经用户明确确认才打开 Android 安装器。
- 模块与重启：模块大小排序、已测量/未知计数（不把未知当 0）；构建 45 已在测试设备上显示实际大小；
  KernelSU-Next 软重启仅作用于 PhantomSU 模块和模块服务：管理器 → 诊断提供确认与状态，
  `srm soft-reboot [status|dry-run]` 和 `ksud soft-reboot [--dry-run|--status]` 使用同一任务；
  清理钩子使用保护桩，只停止跟踪 cgroup 中的进程，应用待处理移除并重新加载模块阶段，
  不重启 Android、zygote、`system_server` 或 root 会话，也不用完整重启替代。
  已通过主机测试和隔离假目录设备探针验证；真实模块未重启，生产管理器按钮未在设备上点击。
- 模块安装风险检测（第 36 轮）：`srmd` 对 Manager 和 `ksud module install` 的 ZIP 安装使用 KernelSU-Next 内置规则目录（6 条规则、11 个模式）扫描；High/Extreme 直接阻止，Low/Medium 暂停 5 秒等待音量下键确认，超时则停止。`ksud module risk enable|disable|status` 在编译版和 `/data/adb/ksud` 包装脚本中可用，默认启用。限制：仅 ASCII 匹配（不做 Unicode NFKC）、仅内置目录（不刷新远程 `risk.json`）、ZIP64/加密/不支持的压缩/条目或扫描大小超限按失败关闭处理、目录安装不扫描；输出不流式传输，暂停提示在安装调用返回后才显示。主机测试通过，未做真机验证。剩余差距中，管理器屏幕快捷方式和 `su` root 配置（第 51 轮）可在用户态关闭；内核强制的 `ksud profile`、实时 `ksud sepolicy`、`ksud feature` 和 Android 多用户 1+ 仍需要内核或多用户后端支持。
- KernelSU-Next 模块兼容：`module.prop` 的 `webuiIcon`/`actionIcon` 在模块目录内解析，用于模块卡片、快捷方式和 WebUI `moduleInfo()`；
  `updateJson` 检查更新、显示更新说明，并经统一安装包审核后下载安装；同一时间仅允许一个元模块，移除普通模块前运行活动元模块的
  `metauninstall.sh`，Zygisk 安装保留 `module.prop.orig`；`ksud module config` 支持持久/临时值、`--stdin`、`--internal`
  以及条数和大小限制；32 位 Zygisk preload 使用 armv7 `libexecshim32.so`；模块 WebUI JS 新增 `createShortcut()` 与
  `fileOutputStream()`。主机测试通过，新的管理器界面未在设备上安装或点击。
- KernelSU-Next `su` 兼容（第 51 轮）：应用侧 `su` 支持目标用户、`-g`/`-G`、`-Z`/`--context`、`-M`/`-mm`/`--mount-master`、`-l`/`-`/`--login`、`-p`/`--preserve-environment`、`-s`/`--shell`、`-W`/`--no-wrapper`、长选项和 `--ksu-no-new-privs`。root shell 默认保留调用方的挂载命名空间，因此可以看到模块叠加层；`-M`/`-mm` 选择全局命名空间。root 辅助程序读取调用方环境，除非使用 `-p` 否则按目标账户设置 `HOME`/`USER`/`LOGNAME`/`SHELL`，把 `/data/adb/ksu/bin` 追加到 `PATH`，使用 umask 022，仅在 `/data/adb/ksu/.ksurc` 存在时设置 `ENV`。默认和按应用 root 配置保存在 `<db>/profiles.conf`（权限 0600），可设置 UID、GID、附加组、能力、SELinux 上下文、挂载命名空间模式和 no-new-privs。管理器新增默认和按应用配置编辑器；诊断页面把用户态 root 配置列为支持，内核配置仍为不支持。第 51 轮通过主机 C 测试（`test_srm` 247 项）、相关 JVM 测试和隔离设备检查；预编译二进制与 `SHA256SUMS` 已更新。限制：内核强制配置仍不支持；能力过少的配置（例如 `caps=ff`，缺少 `CAP_SYS_ADMIN`）在运行外部 ELF 时会被杀死，因为 DEFEX shim 需要 bind mount；完整能力配置可用。管理器配置编辑器未在设备上安装或点击。详见[功能对照表](docs/PARITY_MATRIX.md)。
- 首次运行说明、Manager 锁 `FLAG_SECURE` 与提示取消、WebUI 调试日志开关、状态栏主题颜色、
  Home 会话状态一致性、并发输出读取、超时和取消处理。
- 会话默认没有无活动期限。会话在重启、显式关闭或撤销、或达到显式有限同意期限或定时授权上限时结束；
  `srmd --ttl SEC` 可启用无活动限制，`0`（默认）表示不启用。

## 构建要求

- JDK 21、Android SDK platform `37.2`、build-tools `36.0.0`、NDK `27.2.12479018`。
- Rust toolchain 与 `aarch64-linux-android` target。
- 未被 git 跟踪的外部原生依赖：`liba59_server.so`、`liba55_root_client.so`、
  `libperf_target.so`、`libhybrid_exp32.so`，以及设备上的 GhostLock 链。
- 完整构建说明和命令见 [README.md](README.md) 与 [BUILD-CHECKPOINT.md](BUILD-CHECKPOINT.md)。

## 恢复与移除

卸载应用会删除管理器设置、缓存、本地模板和应用文件，但不会自动删除 root 服务数据、模块或
`/data/local/tmp/gl`。恢复步骤、保留数据范围和移除顺序见 [RECOVERY.md](RECOVERY.md)。

## 参考

- [更新记录](CHANGELOG.md)
- [已知问题和发布阻塞项](KNOWN_ISSUES.md)
- [安全策略](SECURITY.md)
- [恢复与移除](RECOVERY.md)
- [支持设备](SUPPORTED_DEVICES.md)
- [管理器一致性矩阵](docs/PARITY_MATRIX.md)

## 来源与许可证

采用 [Apache License 2.0](LICENSE)，基于以下项目：

- [NebuSec/CyberMeowfia](https://github.com/NebuSec/CyberMeowfia)
- [JoinChang/ghostlock-oneplus](https://github.com/JoinChang/ghostlock-oneplus)
- [x-spy/CVE-2026-43499-popsicle](https://github.com/x-spy/CVE-2026-43499-popsicle)
- [KernelSU](https://github.com/tiann/KernelSU) 与 KernelSU-Next 的管理器形态
- [Shizuku](https://github.com/RikkaApps/Shizuku) 的 shell 传输
