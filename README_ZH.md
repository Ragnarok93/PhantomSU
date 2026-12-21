# PhantomSU

[English](README.md)

PhantomSU 是面向特定 Samsung 设备的内核 root 管理器。当前版本包含 KernelSU-Next
风格的管理器界面（Superuser、Modules、Repositories、Settings）和 SRM 用户态服务工具。

> **警告。** 这是研究软件，目前只在一台 Galaxy S20+（`SM-G986U1`，内核
> `4.19.113-27095354`）上做过设备验证。启用 root 会削弱设备安全性并可能导致数据丢失。
> 安装前请阅读 [KNOWN_ISSUES.md](KNOWN_ISSUES.md)、[SECURITY.md](SECURITY.md) 和
> [RECOVERY.md](RECOVERY.md)。

## 当前状态（2026-12-21，`Release-Candidate` 分支，第十一轮未提交工作树，基于 `b844628`）

- 已安装并完成设备验证的仍是第八/九轮 build 37 调试包（sha256 `0078f14c2677e9108e66ff3c970663ae1880b4cfcb8815c84b504b5e88d80c7e`，26,397,442 字节）。第十一轮工作树未安装到主设备；未提交、未推送，HEAD 仍为 `b844628`。
- 第十一轮主机检查通过：323 项单元测试（52 个测试套件，0 失败）；lint 0 错误、36 警告、8 提示；`:verifyS20Payload` 通过；`make -C srm test-c` 在 WSL 中通过（观察到 `integration ok` 与 `MAKE=0`，计数日志在 WSL 重置后丢失）。
- 第十一轮新增（仅主机/单元测试验证）：Manager 启动快捷方式（固定快捷方式接收器 `exported=false`、可选图标、创建/审查对话框；启动无特权效果，确认时重校验服务、会话、身份、模块状态与功能开关）；本地/仓库共用的包审查（ZIP 结构、根 `module.prop`、SHA-256、版本变化、catalog ID、来源与阻断/未知原因，仓库下载与本地选择都需明确确认，取消时清理状态）；同意决策日志改为派发前同步提交，记录失败即阻断调用，并处理首次回调、重复回调与日志更新失败。
- 干净 WSL 原生发布构建（NDK 27.2、Rust 1.99.1、R8、`verifyS20Payload`）生成调试签名候选包 `PhantomSU-v0.1(38)-arm64-v8a-release.apk`（4,223,595 字节，sha256 `394d49388c1cddb9bac0433bf77785add9c6e978ab97cb3f19d79575ebc0d098`，调试证书 `c5228023...`，与已安装 build 37 的调试密钥相同）。R8 保留四项限定范围的 zstd/xz `-dontwarn`；可选 zstd/XZ 类被删除，可达 `ZipFile` 与 BZip2 保留。该包不是生产签名、不可分发，也未安装。
- 仍被阻塞或未验证：生产签名/密钥连续性、隔离设备或模拟器上的升级验证、优化包的 ZIP/快捷方式/审查/Manager 锁运行时、Compose/仪器测试、TalkBack/大字体/减少动效/深色/AMOLED/中文设备复测、真实更新安装交接、Provider 元数据恢复缺口与失败的 Provider 回滚。历史 03:14:52Z Termux 授权事件仍未归因（后端缺少操作 ID）；撤销仍是单独操作。CI 运行 `50754211957` 仅覆盖 `b844628`，本树 CI 未运行。
- 生产签名、构建约束与发布门槛保持：缺少 release 密钥时发布构建失败；临时测试构建必须显式传入 `-PallowDebugSignedRelease=true`；统一发布资产名为 `PhantomSU-arm64-v8a-release.apk`。
- 设备验证仅支持 SM-G986U1 的 Android 用户 0；共享 UID 的包共享 root 检查，不保证逐包隔离。

## 第十轮记录（历史）

- 已安装并完成设备验证的仍是第八/九轮 build 37 调试包（sha256 `0078f14c2677e9108e66ff3c970663ae1880b4cfcb8815c84b504b5e88d80c7e`，26,397,442 字节）。Termux 的 `su`、模块 `action.sh` 以及 `late-load`、`metamount`、`post-mount`、`service`、`boot-completed` 启动脚本在该包上验证为 `u:r:su:s0`；`prepare` 与管理员 `srm` shell 保持 `u:r:shell:s0`。第十轮工作树尚未安装到设备。
- 第十轮主机检查通过：`make -C srm test-c` 通过；302 项单元测试（49 个测试套件，0 失败）；lint 0 错误、41 警告、8 提示；`:verifyS20Payload` 通过。六条新增警告主要是新代码中的 `UseKtx` 风格提示。
- 第十轮新增（仅主机/单元测试验证）：显式同意审查（身份、用户 0、会话重校验、120 秒过期、双击锁、无敏感操作 ID 决策日志）、审计区分策略变更与系统记账；统一发布资产名 `PhantomSU-arm64-v8a-release.apk` 的构建/更新契约（摘要、包名、版本号、签名证书门槛；启动检查可选并限流；预发布为显式选项）；持久备份恢复日志；模板来源、预期/实际对比与可选的只读远程刷新及离线缓存；模块大小排序与已测量/未知计数；KernelSU-Next 软重启不可用原因。
- 优化构建冒烟：使用调试签名和排除原生任务构建出 `PhantomSU-v0.1(38)-arm64-v8a-release.apk`（4,204,259 字节，sha256 `b691d333511a7903eebbd21757338985e5f0ad78c4902b00bad6d5aba29b1a65`，调试证书签名 `37a33801...`）；R8 通过四项限定范围的 `-dontwarn`（commons-compress 未使用的 zstd/xz 可选类）。该包不是生产签名、不可分发、未安装到设备。
- 生产签名、干净原生 NDK/Rust 重建、Manager 锁运行时、Provider 元数据恢复、真实更新安装交接、Compose/仪器测试和设备复测仍被阻塞或未验证。历史 03:14:52Z Termux 授权事件仍未归因，与后续撤销分开保留为未关闭事件。
- 生产发布必须配置 release 签名密钥；缺少密钥时发布构建会失败。临时 CI 测试构建必须显式传入 `-PallowDebugSignedRelease=true`，且不能作为正式发布包；发布资产统一命名为 `PhantomSU-arm64-v8a-release.apk`。
- 设备验证仅支持 SM-G986U1 的 Android 用户 0；共享 UID 的包共享 root 检查，不保证逐包隔离。其他设备或内核 profile 不等于已支持。

## 管理器功能

- 设置备份与恢复：通过 Android 文件选择器导出/导入，校验 schema 与完整性，支持预览、差异比较、
  分项恢复、确认、取消和失败回滚；导入前原子写入持久恢复日志，进程中断后重启恢复到完整旧快照。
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
- 模块与重启：模块大小排序、已测量/未知计数（不把未知当 0）；当前后端不报告大小；
  KernelSU-Next 软重启显示独立的不可用原因，不用完整重启替代。
- 首次运行说明、Manager 锁 `FLAG_SECURE` 与提示取消、WebUI 调试日志开关、状态栏主题颜色、
  Home 会话状态一致性、并发输出读取、超时和取消处理。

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
