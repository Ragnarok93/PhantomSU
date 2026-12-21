# PhantomSU

[English](README.md)

PhantomSU 是面向特定 Samsung 设备的内核 root 管理器。当前版本包含 KernelSU-Next
风格的管理器界面（Superuser、Modules、Repositories、Settings）和 SRM 用户态服务工具。

> **警告。** 这是研究软件，目前只在一台 Galaxy S20+（`SM-G986U1`，内核
> `4.19.113-27095354`）上做过设备验证。启用 root 会削弱设备安全性并可能导致数据丢失。
> 安装前请阅读 [KNOWN_ISSUES.md](KNOWN_ISSUES.md)、[SECURITY.md](SECURITY.md) 和
> [RECOVERY.md](RECOVERY.md)。

## 当前状态（2026-12-21，`Release-Candidate` 分支）

- 当前分支基于提交 `4c8d435`，包含管理器完善工作。
- 自动测试已通过（283 项，0 失败，47 个测试套件），lint 0 错误；`:verifyS20Payload` 通过。
- 当前 build 37 调试包（sha256 `0078f14c2677e9108e66ff3c970663ae1880b4cfcb8815c84b504b5e88d80c7e`）已安装到 SM-G986U1 并完成设备验证。Termux 的 `su`、模块 `action.sh` 以及 `late-load`、`metamount`、`post-mount`、`service`、`boot-completed` 启动脚本在 `u:r:su:s0` 中运行；`prepare` 与管理员 `srm` shell 保持 `u:r:shell:s0`。
- 生产发布必须配置 release 签名密钥；缺少密钥时发布构建会失败。临时 CI 测试构建必须显式传入
  `-PallowDebugSignedRelease=true`，且不能作为正式发布包。
- 设备验证仅支持 SM-G986U1；其他设备或内核 profile 不等于已支持。

## 管理器功能

- 设置备份与恢复：通过 Android 文件选择器导出/导入，校验 schema 与完整性，支持预览、差异比较、
  分项恢复、确认、取消和失败回滚。不导出或恢复凭据、令牌、会话、授权记录和模块清单。
- 仓库目录：支持内置/自定义源、连接测试、离线缓存标记、最近同步时间、持久搜索与筛选、
  按更新时间排序、已安装版本比较、更新提示和外部链接确认。
- 更新检查与安装交接：使用固定 HTTPS 公网传输，区分稳定版与预发布版，处理限流、离线和取消，
  记录最近成功检查时间；仅下载带 SHA-256 摘要的 arm64-v8a APK，校验摘要、包名、版本号和签名证书后，
  经用户明确确认才打开 Android 安装器，不会静默安装或降级。
- 审计与诊断：审计日志支持本地化时间、分页、操作/时间/日期范围筛选、保留窗口筛选、复制、
  文本或 JSON 保存和分享；诊断预览支持更完整的脱敏和保存。管理器不保存本地审计历史，
  不提供清空设备审计或原生日志轮转。
- 本地权限模板：创建、编辑、复制、删除、导入、导出、校验、预览、搜索、排序和修改差异；
  模板不会自动应用到设备授权。
- 仓库：排序调整、配置导入/导出；导航：浮动（90% 不透明度）或标准底栏；
  模块大小仅在后端提供时显示，当前后端不提供时明确显示不可用。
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
