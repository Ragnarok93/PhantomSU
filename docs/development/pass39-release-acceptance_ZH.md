[English](pass39-release-acceptance.md) | 简体中文

# Pass 39 发布验收：封闭 Alpha 就绪状态

状态：**受阻 — 仅限内部候选版本。在发布阻塞项解决前，不得发布、分发或安装封闭 Alpha。**

## 最终验收后续工作 · 2027-01-01

**决定：封闭 Alpha 为 NO-GO。** 起始修订：`main` 上的 `cc6cbd3247affcb66cc66ac57c71ab18b1c36e4d`（父提交 `81682cd4f740e1d1d519807fd0f41240798f47f2`）。结束修订：HEAD 仍为 `cc6cbd3247affcb66cc66ac57c71ab18b1c36e4d`，加上未提交的最终验收工作树（源码、测试、资源、双语文档与新证据）；未提交、推送、移动标签、发布、改动特权组件或安装生产包。已有提交、`final-readiness-2027-01-01` 标签、仓库外快照及 `build/app/reports/final-readiness/` 的旧证据与清单均已保留。新证据位于 `build/app/reports/final-acceptance/`，包含独立的脱敏 `evidence-manifest.json` 与 `.sha256`。

### P0 — B4 管理器侧保护与限制

- **阻止替换：** `ModuleReplacementGuard` 在任何后端调用之前阻止所有对已安装模块的替换（模块 ID 大小写不敏感匹配）。当前特权 `srm install` 没有经验证的数据保留机制，因此即使调用方确认，管理器也不会执行替换。缺少或无效的包身份报告 `OPERATION_FAILED`；模块清单不可用或格式错误、缺少清单、存储状态未知以及已安装模块匹配报告 `PRESERVATION_UNKNOWN`。这些情况均不会调用后端安装。
- **持久化全新安装验证：** 全新安装先写入一条持久化意图记录（应用 files 目录中的 `phantomsu-manager-recovery.json`，使用临时文件 + fsync + 禁止覆盖的原子重命名）。只有刷新后的 `srm modules` 快照独立显示精确的目标模块 ID 与预期版本，并且记录已清除后，才报告成功。后端失败或未验证结果保留记录。
- **诊断与保留：** `RecoveryDiagnostic` 区分 `OPERATION_FAILED`、`RECOVERY_INCOMPLETE`、`RECOVERY_FAILED`、`PRESERVATION_UNKNOWN` 与 `RECOVERY_VERIFIED`。损坏、不可读、不可用或未解决的记录绝不会被覆盖或静默清除。启动、刷新与重试会核对记录；旧操作的回调不能清除较新的记录。Android 文件存储与保护机制通过持久化记录在新控制器实例、进程死亡、管理器重启和旋转后继续生效。
- **剩余限制：** 特权安装器、B4 补丁与生产运行时未改动，补丁仍未应用。端到端生产数据保留仍未获证明，因此 **B4 仍为 BLOCKED**。管理器仍阻止全部已安装模块替换；只有独立验证的全新安装可以报告成功。默认 `ManagerController` 构造函数为既有单元测试使用内存存储；生产 `MainActivity` 注入持久化 Android 文件存储。
- **覆盖：** 10 项隔离合成保护测试（存储不可用、损坏/截断记录、写入中断、冲突状态、过期回调、数据缺失、恢复失败、诊断区分、文件存储重启持久化）以及 5 项管理器/控制器测试（后端前阻止替换、已验证全新安装、未验证后刷新验证、跨重启保留后端失败、格式错误记录）。既有误报成功与更新审查回归测试已更新为使用全新 ID 或断言替换被阻止。未添加生产绕过或测试标志。

### P1 — 引导测试独立性

- 首次启动与回访用户测试分为独立类。`OnboardingInstrumentedSupport` 在触碰偏好设置前拒绝除隔离包 `com.phantomsu.acceptance` 之外的任何包，只清理隔离的引导/锁定/外观测试存储，并使用显式同步。`DeviceReadyRule` 唤醒休眠设备并用明确诊断关闭锁屏。生产代码没有引导绕过或隐藏测试标志。用户确认引导时先用 `.commit()` 持久化再隐藏对话框；损坏、错误类型、负值或未来版本的偏好设置均有防御性处理；对话框已抽取以支持大字体与本地化测试。
- **结果：** 最终隔离构建 83 在三轮连续全新安装上 **34/34 PASS**（每轮卸载并重新安装主机/测试 APK；每轮运行前设备屏幕处于休眠；无需手动完成引导；耗时 25.279 秒、25.168 秒、25.589 秒）。34 个方法也分别在独立仪器调用中 **34/34 PASS**。原有 13 项测试全部保留（11 项管理器验收 + 2 项快捷方式对话框）；13 项引导测试覆盖全部 12 个必需场景；8 项测试渲染可见的 B4 警告与恢复反馈，覆盖英文浅色、英文深色、简体中文和大字体。历史 11/13 手动引导失败证据仍保留在旧就绪证据中。本次过程中发现并修复的中间失败仅涉及测试或验收副本（一次性验收工作树中的快捷方式目标包、复用测试进程时切换语言、对非滚动确认按钮调用 `performScrollTo`、启动器时序断言）。

### P2 — B7 真机结果（与主机分开）

设备：SM-G986U1，Android 13 / API 33，构建 `TP1A.220624.014.G986U1UESCHXL1`，内核 `4.19.113`。构建身份：构建 74 为历史基线；构建 81 为已安装生产调试包（`com.phantomsu.app`，仅观察，未改动）；构建 82 为此前隔离验收调试构建；**新构建 83** 为隔离验收调试包（`com.phantomsu.acceptance`，versionCode 83，versionName 0.1，主机 APK SHA-256 `272fb29646a8a51a1245c7c9b151deb76aa7ece8ff23ad31076d374de351fbe1`，测试 APK SHA-256 `2e295a4c307f0e51854d3053f54ebbb4a8adbfb0035689f9d7612e462cf3ba6c`，调试证书 `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae`，仅 v2）。一次性验收工作树对 `com.phantomsu.acceptance` 使用了 `shortcuts.xml` 目标包覆盖；仓库中的生产文件未改动。

- **仪器测试（真机，PASS）：** 三轮全新安装各 34/34 PASS，单独运行也 34/34 PASS；覆盖全新引导、偏好持久化、旋转、完成前后进程重建、英文、2.0 字体简体中文、大字体可达控件、返回中断、回访用户、损坏/不兼容偏好、管理器锁定要求、管理器审查/更新/备份/恢复/快捷方式/WebUI/功能可用性界面，以及 B4 警告/反馈的视觉渲染。
- **认证：** 硬件上 **BLOCKED / NOT TESTED**。`locksettings get-disabled=true`，`CredentialType: None`，已录入指纹数为 0；未更改凭据或录入。无凭据锁定门、受保护内容隐藏、旋转/进程重建与 `FLAG_SECURE` 仍有主机/仪器测试覆盖（构建 83 上 `lockGateHidesContentAndShowsAccessibleCredentialError` PASS）。真实凭据成功/取消、生物识别成功/失败/中断、1/60/300 秒重新上锁、宽限期凭据变化与延迟回调硬件流程仍未测试。
- **无障碍：** **自动检查 PASS / TalkBack NOT TESTED。** 正常与 2.0 字体英文/中文、大字体可达控件、可滚动对话框、竖屏与横屏旋转由构建 83 仪器测试与 8 张新截图覆盖。Samsung TalkBack 未安装，无障碍与触摸探索关闭，因此实时 TalkBack 朗读与焦点顺序仍为 **NOT TESTED**。
- **管理器可靠性：** **PASS（构建 83 隔离自动检查），并保留真机夹具。** 备份预览与损坏/中断恢复日志处理在构建 83 仪器测试中 PASS；SAF 导出/导入/还原在构建 82 上完成真机验证，其 `BackupScreen` 代码在构建 83 未变。服务不可用提示、合成服务不可用配置展示、惰性最终扫描结果、静态快捷方式契约、快捷方式对话框全新状态，以及后台/旋转/进程重建在自动化或隔离夹具中 PASS；实时配置编辑/服务交接与实时待处理请求扫描仍为 **BLOCKED**（无实时授权服务，生产辅助程序未改动）。构建 83 未重跑交互式 One UI Home 固定快捷方式及实时 WebUI/SAF 选择器，对本修订为 **NOT TESTED**。

### P3 — B1 与 B2 证据审查

- 公开签名记录：构建 74、81、82、83 都使用同一 Android 调试证书 `c5228023…70b8ae`，RSA 2048，仅 APK 签名方案 v2（v1/v3/v3.1 为 false）。它们都是调试/本地产物，不是生产签名构建。生产签名连续性**未建立**，现有证据**不支持**生产升级声明，生产签名/安装/升级仍为 **BLOCKED**。未生成、请求或暴露任何私钥材料。
- 合成迁移覆盖新增引导确认偏好用例，并与既有锁定配置、外观/仓库/模板元数据、决策历史、部分备份、损坏记录和中断还原重试并列（`ManagerMigrationCompatibilityTest`，5 项测试 PASS）。引导状态在重载后保留且绝不会从备份还原；损坏引导状态按失败关闭并保持在本地。生产全新安装与升级仍为 **NOT TESTED**。

### P4 — B8 最终质量、回归与 lint

- **最终源码主机门禁（PASS）：** **589 项测试 / 89 个套件**，0 失败/错误/跳过（基线 568 项 / 86 套件，加 20 项新 JVM/Robolectric 测试与 1 项新迁移测试；套件增加 3 个）。`:app:lintDebug`：**53 警告 / 0 提示 / 0 错误**（`UseKtx` 30、`GradleDependency` 8、`PluralsCandidate` 7、`TypographyDashes` 4、`NewerVersionAvailable` 2、`ApplySharedPref` 1、`SetJavaScriptEnabled` 1）；未添加 lint 抑制或依赖变更；比 54 警告基线少一项 `UseKtx`。Release Kotlin 与 debug androidTest Kotlin 编译 PASS。管理器报告检查 PASS。Python 工具测试 **20 项报告 + 5 项真机 UI + 9 项校验器 = 34 项 PASS**。
- **回归：** 保留的基线对比（旧 `69f9383` 实现 + 相同 9 个测试文件）仍为修复前 68 项 / 12 失败、修复后 68 项 / 0 失败，全部 12 个用例存在于最终门禁且无兼容垫片。新 B4 失败前/成功后探针：在修复前的 `cc6cbd3` 一次性树上运行 `ReplacementSafetyBeforeProbeTest` 得到 **FAIL**（替换调用到后端；`installCalls=1`），在修复后的树上得到 **PASS**（`installCalls=0`）。最终树没有生产测试垫片。
- **脱敏与保留：** 旧证据、旧 559 文件清单与快照未改动。新证据只包含隔离测试日志、哈希与设备环境元数据；新清单记录已验证的 SHA-256 哈希及敏感模式扫描结果。

### P5 — 界面与文档

未改视觉设计：Material 3 Expressive 呈现、半透明悬浮导航胶囊与 `FLAG_SECURE` 均未变。新的 B4 警告与恢复反馈使用既有 Material 组件及英文/中文本地化字符串。8 张截图（PNG，构建 83，1080×2400 竖屏）位于 `build/app/reports/final-acceptance/screenshots/`：`b4-review-warning-{en-light,en-dark,zh,large-text}.png` 与 `b4-safety-feedback-{en-light,en-dark,zh,large-text}.png`。英文与中文验收文档同步更新。

### 更新后的 B1–B8 验收矩阵

| 项目 | 状态 | 证据与剩余依赖 |
| --- | --- | --- |
| B1 · 签名 | **BLOCKED** | 构建 74/81/82/83 仅有同一调试证书（`c5228023…70b8ae`，仅 v2）。没有生产签名产物、生产连续性证据或私钥材料审查。 |
| B2 · 安装 | **BLOCKED（生产）；PASS（合成兼容性）** | `ManagerMigrationCompatibilityTest` 5/5 与既有备份/日志测试 PASS；生产全新安装与升级仍为 **NOT TESTED**。 |
| B3 · 风险反馈 | **CLOSED** | 仅最终扫描结果；实时警告/倒计时推迟。最终结果展示测试 PASS；实时待处理请求扫描对话框不在此已关闭范围内。 |
| B4 · 恢复 | **BLOCKED（生产）；FAIL（未打补丁夹具，保留）；PASS（一次性打补丁副本，保留）；PASS（管理器侧保护）** | 152/155 夹具核对未变；管理器阻止不安全替换、保留未解决记录并区分五种诊断。特权补丁仍未应用；生产数据保留未获证明。 |
| B5 · 目录权限终态 | **CLOSED WITH LIMITED ACCEPTANCE** | 所有者接受已记录的 0770/GID 2000 终态；数据保留仍未获证明。 |
| B6 · 审计归因 | **CLOSED BY OWNER ATTESTATION** | 所有者确认 2026-12-21 03:14:52 UTC 的 Termux 授权；原始证据未改动。 |
| B7 · 真机验收 | **BLOCKED — 部分 PASS** | 构建 83：三轮全新安装 34/34 仪器测试、34/34 单独运行、8 张截图；自动化无障碍/布局/恢复/快捷方式检查 PASS。真实凭据/生物识别/重新上锁、实时 TalkBack、实时配置/服务交接与实时待处理扫描为 **BLOCKED / NOT TESTED**；未更改凭据或权限。 |
| B8 · 最终验证 | **BLOCKED — 部分 PASS** | 最终源码主机门禁 589/89 PASS；lint 53 警告/0 提示/0 错误；Python 34 PASS；报告检查 PASS；回归前后 PASS。生产签名发布产物、生产门禁与发布批准仍为 **NOT TESTED / BLOCKED**。 |

### 剩余所有者控制的前置条件

1. **B4：** 批准并应用特权可靠性补丁、重建特权运行时，并授权合成模块数据保留检查；在数据保留得到独立验证前，不要让管理器替换已安装模块。
2. **B1：** 提供可验证的生产签名连续性（公开证书历史、生产签名构建/渠道或 v3 轮换链），不得暴露私钥。
3. **B2：** 提供 versionCode 高于已安装基线的生产签名 APK，并授权在获批一次性设备上执行保留数据的升级与全新安装检查。
4. **B7：** 配置安全设备凭据并录入生物识别（或批准仅测试用凭据）、安装 TalkBack，并授权一次性实时服务以检查配置编辑/交接与待处理请求扫描。
5. **B8：** 从获批修订以生产签名构建最终产物，在该精确产物上重跑主机/报告门禁，完成生产签名校验，并单独批准发布。仍禁止发布。

## 最终就绪状态防御性验证 · 2027-01-01

**决定：封闭 Alpha 为 NO-GO。** 起始修订：`main` 上的 `69f9383b9e9980e96ba9fcb0ef32b127cfbb42d0`。结束修订：`main` 上的 `81682cd4f740e1d1d519807fd0f41240798f47f2`（29 个文件的最终就绪改动；未发布或改动生产环境）。通过本地标签 `final-readiness-2027-01-01` 和仓库外快照 `../final-readiness-snapshot-2027-01-01/` 保存（29 个文件、清单、补丁、完整历史 bundle 与已脱敏证据）。23 个文件的 lint、回归与证据后续改动是 `81682cd` 之后 `main` 上的独立本地提交（未推送）；提交前副本保存在快照 `followup/` 目录，`build/app/reports/final-readiness/evidence-manifest.json` 记录后续提交的精确修订与证据哈希。证据：`build/app/reports/final-readiness/`（夹具、主机门禁、基线回归、仪器测试、截图、设备前后记录）。

### 本次提交中的防御性修复

- **不再误报重新加载或安装成功：** `ManagerRepository.softRestart()` 在状态命令失败、回复无法解析、结果为 `complete ok=0` 或失败、启动后服务空闲或轮询超时时返回失败。`ManagerPresentation.softRestartState` 将 `complete` 且 `ok=false` 映射为 `FAILED`。`ManagerController` 的两条安装路径都使用 `installResultSucceeded()`，失败标记优先于退出码 0。
- **备份值安全：** `BackupCodec`/`Models`/`SettingsBackup`/`AppearancePreferences` 在写入恢复日志或任何偏好设置之前校验值域。无效值会拒绝整个导入；部分设置备份只更新已提供的键并保留未指定的键；直接偏好恢复会原子地拒绝无效映射。
- **隐私与决策完整性：** 诊断归档除三段包名外，也会遮蔽两段包名并保留版本字符串。待处理决策在系统时钟回拨后结算时保持时间戳不倒退，不再被丢弃；重复操作 ID 及损坏、截断、部分迁移的记录仍会被阻止并保留。
- **B2 兼容性覆盖：** 新增 `ManagerMigrationCompatibilityTest`，使用合成旧版本数据覆盖外观/语言/导航、管理器锁设置、仓库来源与权限模板、备份 schema 1 往返与部分恢复、旧决策日志、重复 ID、时钟修正及中断恢复重试。前后对比未发现有效旧记录的差异；已校验修正后的行为：无效值在写入前被拒绝、部分备份保留未指定键、损坏/重复记录被阻止并保留原始字节、时钟回拨后待处理结果只结算一次。
- 生产/特权文件与 [B4 可靠性补丁](pass40-reliability-fix-proposal.patch) 保持不变且未应用。未修改漏洞利用、签名、策略或发布流程。

### 验证结果

| 检查 | 结果 |
| --- | --- |
| 专项主机回归测试 | **PASS** — 10 个套件共 91 项测试，0 失败/错误/跳过（`focused-tests/`）。 |
| 基线回归对比 | **修复后 PASS／修复前预期失败** — 在旧实现 `69f9383` 上叠加相同的 9 个测试文件：**68 项测试／12 项失败／0 错误／0 跳过**；当前树：**68 项测试／0 失败**。修复前失败的测试覆盖备份值域校验、部分恢复、损坏/旧日志处理、软重启失败报告、安装失败标记、时钟回拨结算、两段包名诊断脱敏与展示层失败映射（`regression-before/`、`regression-after/`）。 |
| 后续 lint 主机门禁（同一树，两阶段） | **PASS** — 86 个套件共 568 项测试，0 失败/错误/跳过；lint **54 警告、0 提示、0 错误/致命**；release Kotlin 与 debug androidTest Kotlin 编译 PASS（`host-gate-post-lint/`；lint 前门禁保留在 `host-gate-final/`，为 70 警告／9 提示）。测试在第一阶段运行；lint 与两项编译在 WSL 恢复后的第二阶段以退出码 0 完成，两阶段之间源码未变。 |
| 报告检查 Python 测试 | **PASS** — 报告检查 20 项、真机界面 5 项、发布校验 9 项（`host-gate-final/python-*.log`；lint 后重跑记录在 `host-gate-post-lint/python-*.log`）。 |
| Manager 报告检查 | **PASS** — 当前配置：568 项测试／86 套件／0 失败；lint 54 警告／0 提示／0 错误（`host-gate-post-lint/manager-report-check.json`、`report-check.log`）。 |
| B4 合成夹具（一次性副本） | **当前树 FAIL：** 模块可靠性 19/33 失败、模块中断 33/54 失败、元数据恢复 17/39 失败、元数据中断 13/26 失败；现有 `module_install_test.sh`（15 例）与 `test_soft_reboot`（70 项）PASS。**一次性打补丁副本 PASS：** 33/0、57/0、39/0、26/0 及两个现有套件均 PASS。**计数核对：** 未打补丁 152 = 33 + 54 + 39 + 26；打补丁 155 = 33 + 57 + 39 + 26。脚本相同，未新增断言；多出的 3 项来自 Case 3 的三次 `check_dir_matches_before` 调用：未打补丁安装器删除了模块目录，每次只记录一项 `directory missing`，而打补丁后记录哈希与目录树两项（`b4-fixtures/RECONCILIATION.md`）。补丁仍未应用；生产恢复为 **BLOCKED**。 |
| 隔离真机（SM-G986U1，Android 13） | **BLOCKED** — 部分检查 PASS。初始隔离构建 82 截图早于 lint 修改；随后从最终 lint 后源码重建构建 82（SHA-256 `78f1deb0…20e4`，调试证书 `c5228023…70b8ae`，仅 v2）。在重建 APK 上 **PASS**：完成引导页后设备端仪器测试 **13/13**；引导页、服务不可用时的配置区域（`No live service — nothing to show.`，隐藏编辑控件）、模板短破折号校验（`1–64`、`1–80`）与筛选复数（`1 of 2 templates`）、英文/中文 2.0 字体下带复数差异的 SAF 导出/导入预览与恢复，以及损坏恢复日志提示且字节保留（`consolidated/`，新增 21 张截图；加上早期截图共 53 张，另 1 份 `FLAG_SECURE` 说明）。**BLOCKED：** 真实凭据/生物识别/定时重新上锁检查（`locksettings get-disabled=true`，指纹数 0）、TalkBack（未安装）、实时配置编辑/保存/重置与服务交接，以及实时待处理请求扫描对话框。 |
| 设备清理 | **PASS** — 两个隔离包及临时/导出的测试文件已移除（保留原有用户文件）；生产 `com.phantomsu.app` 调试构建 81 未变（versionCode 81，lastUpdateTime 2027-01-01 10:02:09）；生产 shared preferences/files 清单 diff 为空（47 个文件）；harness SHA-256 与 PID 30629 未变；`accelerometer_rotation` 1、`user_rotation` 0、`font_scale` 1.3、常亮 0；安全设置中的无障碍设置未变（无障碍关闭，仅 CircleToSearch，触摸探索关闭）。本轮设备上没有历史构建 74。 |

### Lint 审计后续 · 2027-01-01

后续修复在未添加任何 lint 抑制的情况下解决了 **16 项警告和全部 9 项提示**：12 个真实计数文案改为英文/中文 `<plurals>` 并更新 Kotlin 调用方，2 个模板范围文案改用短破折号，引导页已读标志改用 `apply()`，移除未使用的 `run_blocked_shizuku`，并修复 9 项自动装箱状态提示。其余 **54 项警告、0 提示、0 错误** 按决定保留：`UseKtx` 31（风格）、`GradleDependency` 8 与 `NewerVersionAvailable` 2（依赖升级）、`PluralsCandidate` 7 个误报（UID/会话/包/schema 版本文案）、`TypographyDashes` 4 个误报（内核版本连字符）、`ApplySharedPref` 1（`DecisionJournal` 需要同步 commit 保证决策持久化）以及 `SetJavaScriptEnabled` 1（受限来源的模块 WebUI 需要 JS；已禁用不安全的文件/内容/混合设置）。详情：[`lint-audit.md`](../../build/app/reports/final-readiness/lint-audit.md) 与 `host-gate-post-lint/`。

### 最终合并检查 · 2027-01-01

- **源码绑定：** lint 后门禁在准确的后续源码上运行。WSL 构建树中全部 1,509 个受跟踪的构建/测试/lint 输入与最终源码 blob 一致，仅文档文件不同，且门禁后源码未变。`build/app/reports/final-readiness/evidence-manifest.json` 记录准确的后续提交、树哈希和每个脱敏证据文件的 SHA-256。
- **无兼容垫片的回归覆盖：** 在 `69f9383` 上使用相同 9 个测试文件时失败的 12 个用例，均在 lint 后门禁中存在并通过；最终树只有一个生产 `installResultSucceeded()` 定义（`RiskFeedback.kt:55`），没有兼容垫片。证据：`regression-before/`、`regression-after/`、`consolidated/regression-evidence.txt`。
- **Lint 分类：** 54 项警告 = 31 项 `UseKtx` 风格建议、8 项 `GradleDependency` + 2 项 `NewerVersionAvailable` 依赖建议、7 项 `PluralsCandidate` 误报（UID/会话/包/schema/摘要文案）、4 项 `TypographyDashes` 误报（内核版本连字符）、1 项 `ApplySharedPref`（决策日志需要同步 commit）和 1 项 `SetJavaScriptEnabled`（受限来源 WebUI）。未添加 lint 抑制或依赖变更。
- **可独立完成的非特权检查：** 认证状态模拟、无障碍/本地化和恢复报告的主机套件通过（15 个套件／113 项测试，`consolidated/host-evidence/`）；上述重建构建 82 的检查通过。真实凭据/生物识别流程与实时 TalkBack 仍受设备前置条件阻塞。
- **B4：** 证据未变；152/155 核对日志与 `b4-fixtures/RECONCILIATION.md` 保留。生产 B4 仍为 **FAIL（未打补丁夹具）/ BLOCKED（生产）**；补丁仍未应用。

### 更新后的 B1–B8 验收矩阵

| 项目 | 状态 | 证据与剩余依赖 |
| --- | --- | --- |
| B1 · 签名 | **BLOCKED** | 历史构建 74、已安装的生产包调试构建 81 与隔离验收调试构建 82 使用同一调试证书，仅 v2；没有生产签名 APK、v3/v3.1 轮换链或生产签名材料。这些都不是生产签名版本。 |
| B2 · 安装 | **BLOCKED（生产）；PASS（隔离合成）** | 新增及现有合成兼容性测试通过。生产全新安装与保留数据升级仍为 NOT TESTED；历史 v74→v75 不构成生产证据。 |
| B3 · 风险反馈 | **已关闭（所有者范围）** | 仅最终扫描结果；实时警告与倒计时推迟。主机测试覆盖结果/缺失结果文案；实时待处理对话框为 BLOCKED。 |
| B4 · 恢复 | **BLOCKED（生产）；FAIL（未打补丁夹具）；PASS（一次性打补丁副本）；PASS（管理器误报修复）** | 新夹具在当前树复现数据丢失/虚假恢复（152 项检查）；一次性打补丁副本通过（155 项检查）。152/155 核对表明未新增断言：未打补丁树丢失目录时，Case 3 的三次条件目录检查每次只记录一项而非两项。生产补丁未应用，生产恢复未获证明。 |
| B5 · 目录权限 | **限定范围验收后关闭** | 所有者接受已记录的权限；数据保留未获证明。 |
| B6 · 审计归因 | **依据所有者声明关闭** | 所有者确认 2026-12-21 03:14:52 UTC 的 Termux 授权；原始事件记录保留。 |
| B7 · 真机 | **BLOCKED** — 部分检查 PASS | 初始隔离构建 82 检查通过；随后从最终 lint 后源码重建构建 82，重复检查通过（仪器测试 13/13、引导页、服务不可用配置、模板校验/复数、英文/中文 2.0 字体下带复数差异的 SAF 导入导出、损坏日志提示及清理；`consolidated/`）。真实凭据、生物识别、定时重新上锁、实时 TalkBack、实时配置编辑/服务交接与实时待处理请求扫描对话框在限制下仍不可用。 |
| B8 · 最终验证 | **BLOCKED** — 部分检查 PASS | 在准确最终源码上的 lint 后主机门禁（568 项测试／86 套件，0 失败；lint 54 警告／0 提示／0 错误，无抑制并已分类）、覆盖全部 12 个修复前失败用例且最终树无垫片的基线回归（修复前 68/12，修复后 68/0）、Python 检查及最终 lint 后构建 82 检查通过。最终生产签名产物身份、签名校验与发布批准仍为 NOT TESTED。 |

### 剩余所有者控制的前置条件

1. **B4：** 批准特权可靠性补丁，并授权使用合成数据进行恢复测试；在此之前生产恢复保持 BLOCKED。
2. **B1：** 提供可验证的生产签名连续性证据（公开证书历史、生产签名构建/渠道或 v3 轮换链），不得暴露私钥。
3. **B2：** 提供 versionCode 高于已安装基线的生产签名 APK，并授权在一次性设备上执行保留数据的升级/全新安装测试。
4. **B7：** 提供已配置屏幕凭据并录入生物识别的获批测试设备（或允许仅测试用的相关变更），安装 TalkBack，并授权实时服务环境以验证实时配置编辑/服务交接和实时待处理请求扫描对话框。服务不可用时的配置展示与交互式 SAF 导入导出已通过。
5. **B8：** 从已提交修订构建最终产物并使用生产签名，在该产物上重跑主机/报告门禁，完成生产签名校验并批准发布。发布仍被禁止。

## 里程碑决定 · 2027-01-01

| 项目 | 决定 | 证据范围 |
| --- | --- | --- |
| B3 · 风险反馈 | **按范围关闭。** 项目所有者选择[仅报告最终结果](pass37-risk-status-design_ZH.md)。 | 实时警告和倒计时已推迟。实体按键确认和生产环境中的行为仍需验证。 |
| B5 · 目录权限 | **限定范围验收后关闭。** 项目所有者接受 Pass 45 记录的最终状态。 | 当次检查未观察到迁移过程，也没有可供对照的早期文件哈希清单。**数据是否保留尚未得到证明。** |
| B6 · 审计归因 | **依据所有者声明关闭。** 所有者确认先前的 Termux 授权由本人发起并批准，并接受证据的局限。 | 日志记录了授权事件，无法独立确认操作人、操作界面或权限是否被使用。 |

### 最终就绪验证后五项待完成的验收

| 项目 | 尚缺的证据 |
| --- | --- |
| B1 · 签名 | 已记录的构建 74 与正式版本之间的签名连续性。已记录和观察到的调试证书均不足以证明这一点。 |
| B2 · 安装 | 实际生产应用的全新安装和保留数据的原地升级。隔离合成兼容性测试通过；历史 v74 → v75 不构成生产证据。 |
| B4 · 恢复 | 工作区已修复管理器误报成功，且一次性打补丁夹具通过。生产修复仍未应用；现有数据和策略能否恢复仍待验证。 |
| B7 · 真机 | 真实凭据/生物识别/定时重新上锁、TalkBack、实时配置编辑与服务交接，以及实时待处理请求扫描对话框。初始隔离界面、仪器测试、服务不可用时的配置展示与交互式 SAF 导入导出，以及最终 lint 后构建 82 的重复检查均已通过。详见[真机清单](../DEVICE_VALIDATION_CHECKLIST.md)。 |
| B8 · 最终验证 | 同一版本的生产签名产物身份和完整性、生产签名校验和发布批准。最终源码上的主机测试、lint 分类与 Python 检查，以及最终 lint 后构建 82 检查均已通过。 |

上述决定未授权更改设备或设备上的数据。

### 各次检查覆盖的版本

三个构建号对应不同产物：

- **构建 74（历史）：** 早先记录的 `com.phantomsu.app` 基线（versionCode 74，lastUpdateTime 2026-12-23 21:41:36）。2027-01-01 验证期间设备上没有安装它。
- **构建 81（已安装的生产包调试构建）：** 设备上安装的是 `com.phantomsu.app` versionCode 81（lastUpdateTime 2027-01-01 10:02:09，调试证书 `c5228023…70b8ae`，仅 v2）。本轮只做观察；未重新构建、启动、升级或改动它。它不是生产签名版本。
- **构建 82（隔离验收构建）：** `com.phantomsu.acceptance` versionCode 82（调试证书 `c5228023…70b8ae`，仅 v2），先从 lint 前就绪树构建，后从最终 lint 后提交重建（SHA-256 `78f1deb0…20e4`）用于重复真机检查。每次检查后均已卸载并清理测试数据与导出的 JSON。

最终就绪验证结果：86 个套件 568 项主机测试（后续 lint：54 警告／0 提示／0 错误），基线回归修复前/后 68 项测试由 12 项失败变为 0 失败，13 项设备端仪器检查（在重建的 lint 后构建 82 上重复）和 53 张真机截图（lint 前 32 张 + lint 后 21 张）加 1 份 `FLAG_SECURE` 说明。Pass 49 记录了 81 个套件 538 项主机测试，以及独立测试应用版本 76 的 13 项真机检查，当时设备保持构建 74。[Pass 51](../PARITY_MATRIX.md) 未改动构建 74。`35fc661` 的界面更改仅经过离屏检查。早期结果只适用于对应记录中的版本。

### 管理器专项检查 · 2027-01-01

在主机上的独立 Android 库中，7 个套件的 43 项测试全部通过，涵盖管理器锁与
Activity 生命周期（19 项）、授权确认和本地决策日志（22 项）以及扫描提示（2 项）。
测试使用 Robolectric API 33 和 35 及模拟状态，未连接实际服务。原有锁实现未通过
3 项凭据失效测试和 1 项计时边界测试。修复后，凭据失效时即使仍在宽限期内也会
重新上锁，迟到的成功回调无法解锁。保存日志失败时，确认窗口保持打开且不会提交操作。

独立预览项目通过了 8 项组件测试和 5 项本地化测试。离屏渲染使用了示例数据。
本次检查未涵盖完整应用构建、正式版本升级、真机身份验证或 TalkBack 实测。

<details>
<summary>Pass 41–49 的历史验收报告与决定</summary>

## Pass 49 内核核心功能对等与最终 Manager 完善

**决定：封闭 Alpha 仍受阻 — 仅限内部候选版本。** Pass 49 完成核心对等与最终 Manager 完善：Diagnostics 改称**重新加载模块服务**（英文/中文），不再出现 KernelSU-Next 重启文案；普通 WebUI 下载采用显式确认、Android 文档选择器、字节进度、取消/临时文件清理，且不会自动打开文件；其余独立 Manager 缺口与功能可用性报告已完成；内核相关功能明确标记为不支持；全新主机与隔离 v76 实机检查通过。未提交、未改生产签名、未改特权机制、未发布。证据：`build/app/reports/pass49-parity/`（`pass49-final-acceptance-summary.json`）。Pass 48 在下方已被取代；原证据保留。逐项对比见 [PARITY_MATRIX.md](../PARITY_MATRIX.md)。

### P0 — 重新加载文案

- Diagnostics 卡片标题、操作按钮、确认对话框、操作标签与提供程序文案现为 `Reload module services` / `重新加载模块服务`；帮助说明为 `Runs cleanup hooks, applies pending module removals and reloads module stages. Android does not restart...` / `运行清理钩子、应用待处理的模块移除并重新加载模块阶段。Android 不会重启。...`。英文与中文中误导性的 `KernelSU-Next soft restart` 及剩余软重启文案已移除；`LocalizationTest` 校验精确字符串。
- 内部标识与命令保持不变：`srm soft-reboot`、`ManagerOperation.SoftRestart`、`SoftRestartState`。Pass 48 移除的 Home 用户空间重启界面及现有特权 jailbreak 激活/状态机制未改；特权生产 diff 为 0 行。服务不可用时操作保持禁用；未重跑实时重载。
- 隔离 v76 实机通过英文 1.3 字体及中文 1.3/2.0 字体检查：标题、包含非重启陈述的帮助文本、无 `KernelSU-Next`/软重启文案、不可用状态与禁用操作。证据：`ui-06-diagnostics.xml`、`ui-13-diagnostics-zh.xml`、`ui-14-diagnostics-zh-2x.xml`、`screenshots/p49-04-diagnostics-reload.png`、`p49-08-diagnostics-zh.png`、`p49-09-diagnostics-zh-2x.png`。

### P1 — 其余 Manager 功能对等

| 修复缺口 | 改动 | 回归与设备证据 |
| --- | --- | --- |
| WebUI 普通文件下载原本不支持 | `WebUiDownload` 仅接受合成本地来源 `https://phantomsu.local/` 与 `application/octet-stream`；显式确认对话框与 Android `CreateDocument` 选择器；文件名校验（非空、1–128 字符、禁用/控制字符、`.`/`..`/末尾点或空格）；确定性/不确定性字节进度；取消/失败时在 `NonCancellable + Dispatchers.IO` 下删除部分目标与缓存临时文件；报告错误；永不自动打开或执行 | `WebUiDownloadTest`（8）、`WebUiDownloadDialogTest`（3）、实机 `webUiDownloadDialogsValidateAndShowProgressAtLargeFont` 与 `webUiNestedHistoryExternalLinksAndDownloadPolicyStayIsolated` |
| 非活动 Superuser 行缺少身份信息 | 已过期/非活动行现显示应用标签、包图标、包名/UID、时长、非活动状态与撤销（`mgr_superuser_inactive_rule_line`、`mgr_superuser_inactive_status`） | 主机展示/界面测试；实时授权会话不可用 |
| 模块生命周期筛选未持久化 | 筛选保存到 `shared_prefs/module_view.xml`（`status_filter`）与 `rememberSaveable`；无效值回退到全部状态 | `ModuleViewStoreTest`（2）、实机 `persistedModuleLifecycleFilterSurvivesReopenAndRendersAtLargeFont` |
| 备份预览未说明被排除的传入分区 | `excludedRestoreSections` 与可见的排除分区提示（英文/中文） | `PermissionTemplateBackupTest`、`BackupScreenTest`、实机 2.0 字体 `backupPreviewShowsExcludedSectionsInSandbox` |
| 未报告功能可用性 | Diagnostics 新增功能可用性分区（位于归档之前），归档新增 `[Feature availability]` 行；支持项为 root 授权、模块管理、重新加载模块服务、WebUI 文件下载；不支持项为按应用内核配置、实时 SELinux 策略编辑、内核功能控制、次要 Android 用户、已移除的 Android 用户空间重启 | `FeatureAvailabilityTest`（2）、实机英文/中文 2.0 字体测试、实机英文/中文检查 |
| 模板校验与仅本地范围需要呈现 | Permission templates 页面显示支持字段校验提示与仅本地提示 | 实机 `ui-09-templates.xml`、`screenshots/p49-06-templates.png` |

分类明确且机制未变：按应用内核配置强制执行（UID/GID/能力/SELinux 域）、独立实时 SELinux 策略编辑、内核功能控制与次要 Android 用户仍不支持；本地模板、已保存模板与无生效配置比较、现有 SELinux 模式控制与 jailbreak 策略激活保持现状；次要用户被后端拒绝。静态/动态 WebUI 快捷方式、自定义图标/回退、WebUI 桥接与历史/外链隔离保留（静态快捷方式契约实机通过；Pass 44 Home 固定/自定义图标证据保留）。非特权隔离应用没有活动 root 会话/模块 WebUI，因此未验证带实时模块 WebUI 的端到端 SAF 选择器/写入。

### P2/P3 — 界面、可访问性与实机验收

- 保留 Material 3 Expressive/One UI 界面、英文/中文字符串与大字体滚动。隔离 v76 实机检查重新加载文案（英文 1.3 字体；中文 1.3/2.0 字体）、功能可用性行（英文 1.3 字体；中文 2.0 字体）、模板校验/仅本地提示（英文 1.3 字体）、中文切换、Home 无电源菜单/用户空间重启控件（英文 1.3 字体）及小屏滚动；已恢复基线 font_scale 1.3。
- 实机仪器测试 **13/13** 通过：6 个 Pass 49 验收方法（持久化模块筛选、WebUI 下载对话框、2.0 字体英文功能可用性、2.0 字体中文功能可用性、2.0 字体备份预览排除分区、WebUI 历史/外链/下载策略）加 7 个既有方法（4 个 Manager 验收方法、静态快捷方式契约与 2 个快捷方式对话框测试）。快捷方式契约现从目标上下文读取包名，因此在正式包与隔离包均通过。Shizuku/root 服务不可用时，隔离模块页显示不可用指引且不显示筛选芯片；筛选持久化由实机仪器测试验证。
- 设备前提以只读方式捕获且未变：`locksettings get-disabled=true`、指纹数量 0、Owner `trusted=0`。已认证成功/取消/重锁流程仍受阻（无安全锁或已录入生物识别）；未更改凭据、锁或授权。Pass 47/48 锁定状态与 Home/Diagnostics 证据保留。物理手指 TalkBack 与真实特权服务/安装交接仍未验证。
- 保留 5,000 ms 警告基线（`RISK_PROMPT_TIMEOUT_MS = 5000L`，`canConfirm=false`，1,000 ms 宽限仅用于模拟，生产 UI 未接线）。B3 仍受阻。
- Pass 40 补丁与六个夹具的 SHA-256 与 Pass 48 一致；`git apply --check` 通过；补丁仍未应用、未批准。特权生产 diff（`srm/tools/module_install.sh`、`srm/src/soft_reboot.c`）为 0 行；事件目录 diff 0；B6 原始哈希与 Pass 45 原始捕获未变；03:14:52Z 授予的归因仍未解决。

### P4 — 验证

- **完整主机门槛（全新一次性副本，未打补丁源码树）：** `:app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin :app:compileDebugAndroidTestKotlin --console=plain --no-daemon --max-workers=1 --no-configuration-cache` 通过（exit 0，**BUILD SUCCESSFUL，11 分 21 秒**）：**538 测试 / 81 套件，0 失败/错误/跳过**，**111 必需方法各一次**，lint **0 错误 / 70 警告 / 9 提示**（79 项），release 与 androidTest Kotlin 编译通过。报告检查 current 与 `--profile pass34` PASS。Python：`test_report_check.py` 20、`test_verify_release_apk.py` 9、`test_physical_ui_tests.py` 5（WSL）PASS。证据：`host-gate.log`、`host-gate.rc`、`junit/`、`lint-results-debug.xml`、`host-check-current.json`、`host-check-pass34.json`。门槛之后仅修改 androidTest 包名契约测试：`:app:compileDebugAndroidTestKotlin`（rc 0）与测试 APK 重建（BUILD SUCCESSFUL 1 分 12 秒）通过；主代码/单元测试/lint 源码未变。
- **聚焦测试：** Pass 49 聚焦 51 测试 / 7 套件通过，覆盖 WebUI 下载、功能可用性、模块视图存储、对话框界面、备份、模板与本地化。
- **隔离实机验收：** 安装 `com.phantomsu.acceptance` v76（调试签名，v2 签名；证书 `c5228023…70b8ae`；主机 APK SHA-256 `4eb77f8d…0658d`；测试 APK SHA-256 `b3543442…8bf94`）与 `com.phantomsu.acceptance.test`；仪器测试 13/13 通过；按上述完成人工检查；保留截图与 UI dump。最终清理移除两个隔离包、外部数据与临时文件；`com.phantomsu.app` build 74 未变（versionCode 74，firstInstallTime 2026-12-19 23:03:41，lastUpdateTime 2026-12-23 21:41:36）；锁、指纹与设置值与安装前捕获一致。证据：`device-checks.txt`、`device-pass49-before.txt`、`device-cleanup.txt`、`instrumentation.log`、`screenshots/`、UI dump 与 `pass49-final-acceptance-summary.json`。
- **未改动：** 生产签名材料、特权代码、生产应用/数据与发布批准。未推送、未提交。

### Pass 49 B1–B8 矩阵（实际验证；夹具、物理与生产区分）

| ID | 状态 | 具体证据（Pass 49 / 保留） | 仍需所有者提供的准确输入 |
| --- | --- | --- | --- |
| B1 | **受阻** | 发布校验器与九个测试未变且通过；元数据仅确认调试/本地证书连续性；隔离 v76 为调试签名；无正式签名产物。 | 提供/授权与已安装证书 `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae` 匹配的生产签名材料，或包含它的已批准 v3 proof-of-rotation 谱系；密钥值仅通过私有秘密路径提供。 |
| B2 | **受阻** | 夹具：Pass 42 隔离 v74→v75 升级证据保留。生产：未运行；已安装 `com.phantomsu.app` build 74 未动。 | versionCode >74 的兼容正式签名 APK，并授权对 build 74 执行保留数据的 `adb install -r` 及全新安装检查；不卸载/不清除数据。 |
| B3 | **受阻** | 保留 5,000 ms 基线；生产 UI 仍未接线；当前门槛与报告检查通过。 | 记录 `pass37-risk-status-design.md` 五项决定并批准接线，或收窄为仅最终结果；保留 5,000 ms 基线，未单独批准则不含 1,000 ms 宽限。 |
| B4 | **受阻** | 补丁与六个夹具的 SHA-256 与 Pass 48 一致；补丁可干净应用、仍未应用、特权生产 diff 0 行；三个残余限制仍未关闭、未接受。 | 批准/拒绝/调整四项审查内容与三个残余限制；随后授权应用补丁、native `srm` 重建及保留授权/策略的合成模块真机检查。 |
| B5 | **部分** | 保留 Pass 45 只读后状态：0770/GID 2000、访问检查、279 个模块哈希；未运行迁移，无迁移前哈希基线。 | 确认/接受当前后状态迁移结果并授权设备验证记录，或授权合成模块前后迁移检查。 |
| B6 | **部分** | 原始证据哈希未变（`ba101f8a…`、`22ea0e29…`），事件目录 diff 0，Pass 45 原始捕获哈希未变（`f6cf140e…`）；03:14:52Z 授予归因未解决。 | 该授予的独立可信归因证据，或明确书面接受残余风险并保留原始证据。 |
| B7 | **部分** | 保留 Pass 47 锁定状态与 Pass 48 Home/Diagnostics 实机证据；Pass 49 隔离 v76 仪器测试 13/13（+6 个 P3 方法）及人工英文/中文 1.3/2.0 字体检查通过；前提仍不具备（`locksettings get-disabled=true`，指纹 0）。凭据/生物识别成功、取消/失败/中断认证、自动重锁、录入后生物识别不可用、物理手指 TalkBack、真实特权交接与正式产物观察未测试。 | 配置安全锁并录入生物识别，或授权临时测试凭据，然后验证受阻的认证流程；提供手动物理手指 TalkBack 观察；B1 后授权真实特权服务/安装交接与正式产物观察。 |
| B8 | **受阻** | 校验器/测试/CI 就绪；全新 Pass 49 完整主机门槛通过（538 测试 / 81 套件、111 必需方法各一次、lint 0/70/9、release + androidTest 编译、current + pass34 报告检查）；隔离 v76 实机检查通过；无正式产物、最终发布树门槛或发布授权。 | B1–B7 后提供或授权正式签名产物，运行最终发布树 Gradle 门槛与报告检查，使用 `tools/verify_release_apk.py` 验证，并另行授权发布。 |

## Pass 48 KernelSU-Next 核心功能对等（已被 Pass 49 取代；证据保留）

**决定：封闭 Alpha 仍受阻 — 仅限内部候选版本。** Pass 48 验证了软件重启能力，移除了不支持的 Home 电源菜单界面，修复了其余可独立实现的 Manager 功能缺口，并重新运行主机与隔离实机检查。未提交、未改生产签名、未改特权机制、未发布。证据：`build/app/reports/pass48-parity/`（`pass48-final-acceptance-summary.json`）。Pass 47 在下方已被取代；原证据保留。

### P0 — 软件重启正确性

- **能力证据（只读）：** Android 用户空间重启需要特权 `REBOOT` 权限与平台支持（仅当 `init.userspace_reboot.is_supported=1` 时 `PowerManager.isRebootingUserspaceSupported()` 为 true）。目标 `SM-G986U1`（Android 13/API 33、`G986U1UESCHXL1`、内核 `4.19.113-27095354`）上 `init.userspace_reboot.is_supported` 与 `ro.init.userspace_reboot.supported` 均未设置。已安装 `com.phantomsu.app` build 74 不是系统包（`pm list packages -s` 无匹配），仅申请 `INTERNET`、`USE_BIOMETRIC`、`REQUEST_INSTALL_PACKAGES` 与 `QUERY_ALL_PACKAGES`，没有 `REBOOT` 权限（`reboot_permission_lines=0`）。未执行任何重启命令。证据：`device-readonly-before.txt`。
- **移除界面与文案：** 移除 Home 顶栏电源菜单按钮、`SoftReboot` 审阅界面、11 条电源/重启文案及未使用的 `mgr_host_cancel` 文案（英文与简体中文）。删除 `SoftRebootReviewTest`（2 个主机测试）。未加入特权绕过。
- **保留作用域软重启：** Diagnostics 只保留 PhantomSU 作用域软重启（`srm soft-reboot`）：清理钩子、待处理模块移除与模块服务。文案明确 Android、zygote、system_server 与 root 会话保持运行；这不是 Android 用户空间重启或完整重启。
- **实机检查（隔离 `com.phantomsu.acceptance` v75，调试证书 `c5228023…70b8ae`，SHA-256 `3cdd837d…4d5e1`）：** Home 界面与截图无电源菜单按钮、无用户空间重启文案。Diagnostics 显示 `KernelSU-Next soft restart`、作用域说明及服务不可用时的禁用 `Soft restart` 按钮。未调用重启。证据：`ui-01-home.xml`、`ui-04-diagnostics.xml`、`screenshots/p48-01-home.png`、`screenshots/p48-02-diagnostics-soft-restart.png`。

### P1 — 其余 Manager 功能对等

复审结论：现有 Superuser 展示/审阅、模块元数据/搜索/排序、仓库缓存/来源处理、安装包审阅/风险反馈、备份/恢复/恢复日志、审计/诊断、快捷方式与 WebUI 桥接已覆盖可独立实现的 Manager 行为。本次修复的具体缺口：

| 修复缺口 | 改动 | 回归证据 |
| --- | --- | --- |
| 模板校验允许 `deny` 与限时 allow 同时存在 | 冲突规则现在拒绝 `deny` 与一次性、限时或永久 allow 组合（`PermissionTemplate.kt`） | `templateRejectsDenyCombinedWithAnyAllowMode` |
| 备份预览列出不可恢复分区 | `previewDiff` 仅比较可恢复分区；授权与模块清单被排除 | `backupPreviewOmitsSectionsThatAreNeverRestored` |
| 仓库与模块更新下载无字节进度 | `DownloadProgress(written, total=-1)`；已知大小显示确定进度条/文字，未知大小显示不确定进度条与已写字节；取消/清理不变 | `RepositoryInstallTest`、`ModuleUpdateTest` 进度用例 |
| 模块清单无生命周期筛选 | 新增 `ModuleStatusFilter` 芯片：All states、Enabled、Disabled、Removal pending；可持久化并与搜索/排序组合 | `lifecycleFilterSeparatesStatesAndCombinesWithSearch` |
| WebUI 顶栏返回直接关闭而非后退 | 新增 `WebUiHistory`；系统返回与顶栏返回逐页后退，仅在根页关闭 | `WebUiHistoryTest`（2 用例） |
| 模板预览把草稿与自身比较为生效状态 | 预览现在将已保存模板与无生效配置比较 | `PermissionTemplateBackupTest` 预览断言 |

内核相关分类不变：应用配置强制执行（UID/GID/能力/SELinux 域）、独立实时 SELinux 策略变更、内核特性开关及 Android 次要用户在没有内核接口时仍不支持或未实现。现有特权 jailbreak 激活机制未改。本地权限模板、配置审阅与支持字段校验仍可用。

### P2/P3 — 界面、安全与可靠性

- 保留 Material 3 Expressive 与 One UI 界面。移除了不支持的 Home 电源控件；生命周期筛选芯片与字节进度文案沿用现有组件。不存在误导性重启控件。
- 设备前提以只读方式捕获且未变：`locksettings get-disabled=true`、指纹数量 0、Owner `trusted=0`。已认证流程仍受阻（无安全锁或已录入生物识别）；未更改凭据、锁或授权。Pass 47 锁定状态证据保留。
- 保留 5,000 ms 警告基线（`RISK_PROMPT_TIMEOUT_MS = 5000L`，`canConfirm=false`，1,000 ms 宽限仅用于模拟，生产 UI 未接线）。B3 仍受阻。
- Pass 40 补丁与六个夹具的 SHA-256 与 Pass 46/47 一致；`git apply --check` 通过；补丁仍未应用、未批准。特权生产 diff（`srm/tools/module_install.sh`、`srm/src/soft_reboot.c`）为 0 行。三个残余限制仍未关闭、未接受。证据：`pass48-preservation.txt`。
- B6 原始证据、事件目录 diff 与 Pass 45 原始捕获哈希未变；03:14:52Z 授予的归因仍未解决，B6 仍开放。

### P4 — 验证

- **完整主机门槛（全新一次性副本，未打补丁源码树）：** `:app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin :app:compileDebugAndroidTestKotlin --console=plain --no-daemon --max-workers=1 --no-configuration-cache` 通过（exit 0，**BUILD SUCCESSFUL，11 分 26 秒**）：**520 测试 / 77 套件，0 失败/错误/跳过**，**102 必需方法各一次**，lint **0 错误 / 70 警告 / 9 提示**，release 与 androidTest Kotlin 编译通过。报告检查 current 与 `--profile pass34` PASS。Python：`test_report_check.py` 20、`test_verify_release_apk.py` 9、`test_physical_ui_tests.py` 5（WSL）PASS。证据：`host-gate.log`、`host-gate.rc`、`junit/`、`lint-results-debug.xml`、`host-check-current.json`、`host-check-pass34.json`。第一次门槛尝试有 11 个 `ModuleUpdateReviewTest` 失败，原因是新增筛选行把按钮推到 Robolectric 默认小视口之外；测试类现使用目标视口 `w411dp-h891dp`，重跑通过。
- **聚焦测试：** 模板/备份、展示、仓库安装、模块更新与 WebUI 历史共 48 测试 / 5 套件通过；视口修复后 `ModuleUpdateReviewTest` 11 测试通过。
- **隔离实机验收：** 安装 `com.phantomsu.acceptance` v75（调试签名，SHA-256 `3cdd837d…4d5e1`），仅在隔离包内接受首次使用提示，按上述检查 Home 与 Diagnostics 并截图。清理移除隔离包、外部数据与临时文件；`com.phantomsu.app` build 74 未变（versionCode 74，firstInstallTime 2026-12-19 23:03:41，lastUpdateTime 2026-12-23 21:41:36）；锁、指纹与设置值与安装前捕获一致。证据：`device-checks.txt`、`device-pass48-before.txt`、`device-cleanup.txt`、截图与 UI dump。
- **未改动：** 生产签名材料、特权代码、生产应用/数据与发布批准。未推送、未提交。

### Pass 48 B1–B8 矩阵（实际验证；夹具、物理与生产区分）

| ID | 状态 | 具体证据（Pass 48 / 保留） | 仍需所有者提供的准确输入 |
| --- | --- | --- | --- |
| B1 | **受阻** | 发布校验器与九个测试未变且通过；元数据仅确认调试/本地证书连续性；隔离 v75 为调试签名；无正式签名产物。 | 提供/授权与已安装证书 `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae` 匹配的生产签名材料，或包含它的已批准 v3 proof-of-rotation 谱系；密钥值仅通过私有秘密路径提供。 |
| B2 | **受阻** | 夹具：Pass 42 隔离 v74→v75 升级证据保留。生产：未运行；已安装 `com.phantomsu.app` build 74 未动。 | versionCode >74 的兼容正式签名 APK，并授权对 build 74 执行保留数据的 `adb install -r` 及全新安装检查；不卸载/不清除数据。 |
| B3 | **受阻** | 保留 5,000 ms 基线；生产 UI 仍未接线；当前门槛与报告检查通过。 | 记录 `pass37-risk-status-design.md` 五项决定并批准接线，或收窄为仅最终结果；保留 5,000 ms 基线，未单独批准则不含 1,000 ms 宽限。 |
| B4 | **受阻** | 补丁与六个夹具的 SHA-256 与 Pass 46/47 一致；补丁可干净应用、仍未应用、特权生产 diff 0 行；三个残余限制仍未关闭、未接受。 | 批准/拒绝/调整四项审查内容与三个残余限制；随后授权应用补丁、native `srm` 重建及保留授权/策略的合成模块真机检查。 |
| B5 | **部分** | 保留 Pass 45 只读后状态：0770/GID 2000、访问检查、279 个模块哈希；未运行迁移，无迁移前哈希基线。 | 确认/接受当前后状态迁移结果并授权设备验证记录，或授权合成模块前后迁移检查。 |
| B6 | **部分** | 原始证据哈希未变（`ba101f8a…`、`22ea0e29…`），事件目录 diff 0，Pass 45 原始捕获哈希未变（`f6cf140e…`）；03:14:52Z 授予归因未解决。 | 该授予的独立可信归因证据，或明确书面接受残余风险并保留原始证据。 |
| B7 | **部分** | 保留 Pass 47 锁定状态实机检查；Pass 48 隔离 v75 实机 Home/Diagnostics 检查通过（无电源菜单控件；作用域软重启文案；不可用时禁用按钮）；前提仍不具备（`locksettings get-disabled=true`，指纹 0）。凭据/生物识别成功、取消/失败/中断认证、自动重锁及录入后生物识别不可用路径未测试。 | 配置安全锁并录入生物识别，或授权临时测试凭据，然后验证受阻的认证流程；提供手动物理手指 TalkBack 观察；B1 后授权真实特权服务/安装交接与正式产物观察。 |
| B8 | **受阻** | 校验器/测试/CI 就绪；全新 Pass 48 完整主机门槛通过（520 测试 / 77 套件、102 必需方法各一次、lint 0/70/9、release + androidTest 编译、current + pass34 报告检查）；隔离实机 P0 检查通过；无正式产物、最终发布树门槛或发布授权。 | B1–B7 后提供或授权正式签名产物，运行最终发布树 Gradle 门槛与报告检查，使用 `tools/verify_release_apk.py` 验证，并另行授权发布。 |

## Pass 47 最终认证与验收（已被 Pass 48 取代；证据保留）

**决定：封闭 Alpha 仍受阻 — 仅限内部候选版本。** Pass 47 以只读方式检查设备认证前提，确认仍不具备（`locksettings get-disabled=true`，指纹数量 0；未更改锁屏、PIN、生物识别或凭据）。因此 P0 的已认证流程仍受阻。所有可独立到达的锁定状态检查已在隔离 `com.phantomsu.acceptance` v75 应用上实机运行并通过。未改动应用、Android 测试或 native 源码，因此未重跑测试或完整主机门槛。已安装 `com.phantomsu.app` build 74 未变；隔离包与临时文件已移除；特权生产 diff 为空；Pass 40 补丁与夹具、5,000 ms 警告基线、B6 原始证据与 Pass 44 完整主机门槛基线均保留。证据：`build/app/reports/pass47-auth-acceptance/`（`pass47-final-acceptance-summary.json`）。

### P0 — 物理认证

- **隔离包：** 在一次性 WSL 副本中从当前工作树构建为 `com.phantomsu.acceptance` v75，应用名 `PhantomSU Acceptance`，调试证书 `c5228023…70b8ae`，SHA-256 `b5c3e3e2…a009`。锁偏好（`enabled=true`、`relock_seconds=0`）仅写入一次性隔离包，因为设备没有安全锁，而应用内锁开关需要安全锁。未触动生产数据、授权或凭据。证据：`artifact-check.txt`、`prefs-inject.txt`。
- **实机验证（通过）：**
  - **凭据不可用：** 已锁定的 `MainActivity` 显示锁定标题、无凭据提示与 Unlock；点击 Unlock 显示 `Device credential unavailable.` 并保持锁定。
  - **认证前敏感内容保护：** UI dump 仅包含锁屏文本，无 Superuser/Modules/Advanced 应用内容；每个锁定状态下设备端 screencap 返回 rc=1、0 字节。清理后启动器截屏返回 rc=0、1,401,159 字节，证明截屏路径有效。
  - **锁定时旋转：** 横屏旋转（`hierarchy rotation=1`）仍保持锁屏、隐藏应用内容并阻止截屏；已恢复竖屏（`rotation=0`）以及 `accelerometer_rotation=1` / `user_rotation=0`。
  - **锁定时进程重建：** 按 HOME 并 `am kill` 后 PID 17828 结束；重新启动为 PID 18105；锁定标题、无凭据提示与 Unlock 仍在，应用内容仍不可见，截屏仍被阻止。
- **真实阻塞（未测试）：** Android 凭据认证成功；生物识别认证成功；取消、失败和中断的认证；后台后自动重锁（需要先成功解锁）；以及录入后生物识别不可用（锁定、移除或停用）。这些需要所有者配置好设备认证前提，或明确授权临时测试凭据。设备没有安全锁，指纹数量为 0。
- **缺陷：** 已测试路径中未发现可复现的 Manager-only 缺陷。未改动源码或测试；未添加回归测试，未重跑受影响测试。

### P1 — 最终可靠性审查

- **B4 补丁与夹具保留：** Pass 40 补丁与六个夹具的 SHA-256 与 Pass 46 一致；`git apply --check` 通过；`srm/tools/module_install.sh` 与 `srm/src/soft_reboot.c` 的 `git diff` 为空。补丁仍未应用、未批准。
- **三个残余恢复限制已明确列出（均未关闭、未修复、未接受）：**（1）`.abort_msg` 与 `.injecting` 的标记清除非原子，`.abort_msg` 消失后后续运行报告 `abort_marker=absent` 且不重试清除 `.injecting`；（2）成功激活后的备份清理忽略 `rm -rf` 失败，中断可能留下不完整隐藏备份；（3）恢复分支对悬空符号链接备份只测试 `-e` 未测试 `-L`，日志可能缺少保留路径。在批准补丁前，所有者必须接受这些限制或要求修复。
- **警告行为保留：** `RISK_PROMPT_TIMEOUT_MS = 5000L`；`RISK_PROMPT_GRACE_CAP_MS = 1000L` 仅用于模拟；所有状态 `canConfirm=false`；生产 UI 仍未接线。源码未改（SHA-256 `ce8f5534…e8d6`）。
- **B6 历史事件仍开放：** `71-termux-revoke.txt` SHA-256 `ba101f8a…c90`，事件记录 SHA-256 `22ea0e29…7cd`，事件目录 diff 为空，Pass 45 原始捕获 SHA-256 `f6cf140e…468d`；03:14:52Z 授予的归因仍未解决，无新的可信证据。

### P2 — 最终验收评估

- **未重跑测试：** 未改动应用、Android 测试或 native 源码，因此未重跑聚焦测试或完整 Gradle 主机门槛。Pass 44 完整门槛仍为当前：515 测试 / 77 套件、96 必需方法各一次、lint 0/70/9、release + androidTest 编译、报告检查通过。发布校验器与其九个测试未变；Pass 42–44 物理证据保留。未生成生产产物、未改签名、未发布。
- **B7 更新：** 实机锁定状态检查现已覆盖无凭据行为、锁定时旋转、锁定时进程重建以及内容保护。真实凭据/生物识别成功、取消/失败/中断认证、后台后自动重锁、录入后生物识别不可用检查、物理手指 TalkBack、真实特权交接与正式产物观察仍未验证。

### Pass 47 B1–B8 矩阵（实际验证；夹具、物理与生产区分）

| ID | 状态 | 具体证据（Pass 47 / 保留；夹具、物理与生产区分） | 仍需所有者提供的准确输入 |
| --- | --- | --- | --- |
| B1 | **受阻** | 校验器与九个测试未变；元数据仅确认调试/本地证书连续性；无正式签名产物。 | 提供/授权与已安装证书 `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae` 匹配的生产签名材料，或包含它的已批准 v3 proof-of-rotation 谱系；密钥值仅通过私有秘密路径提供。 |
| B2 | **受阻** | 夹具：Pass 42 隔离 v74→v75 升级证据保留。生产：未运行；已安装 `com.phantomsu.app` build 74 未动。 | versionCode >74 的兼容正式签名 APK，并授权对 build 74 执行保留数据的 `adb install -r` 及全新安装检查；不卸载/不清除数据。 |
| B3 | **受阻** | 夹具：保留 5,000 ms 基线；30 个警告/锁相关测试通过（Pass 46）；不可用、冲突和过期状态均不可批准；生产 UI 仍未接线。 | 记录 `pass37-risk-status-design.md` 五项决定并批准接线，或收窄为仅最终结果；保留 5,000 ms 基线，未单独批准则不含 1,000 ms 宽限。 |
| B4 | **受阻** | 补丁与六个夹具的 SHA-256 与 Pass 46 一致；补丁可干净应用、未应用、特权 diff 0 行；三个残余限制已明确列出且仍未关闭（未修复、未接受）。生产：无特权改动。 | 批准/拒绝/调整四项审查内容与 Pass 46/47 三个残余限制；随后授权应用补丁、native `srm` 重建及保留授权/策略的合成模块真机检查。 |
| B5 | **部分** | 已记录 Pass 45 只读后状态：0770/GID 2000、访问检查、279 个模块哈希；未运行迁移，无迁移前哈希基线。 | 确认/接受当前后状态迁移结果并授权设备验证记录，或授权合成模块前后迁移检查。 |
| B6 | **部分** | 原始证据哈希未变（`ba101f8a…`、`22ea0e29…`），事件目录 diff 为空，Pass 45 原始捕获哈希未变（`f6cf140e…`）；03:14:52Z 授予归因未解决；无新的可信证据。 | 该授予的独立可信归因证据，或明确书面接受残余风险并保留原始证据。 |
| B7 | **部分** | Pass 47 实机锁定状态检查通过：无凭据提示与 Unlock 错误、锁定时旋转、锁定时进程重建（PID 17828→18105）、内容不可见、安全截屏 rc=1/0 字节对比启动器基线 rc=0/1,401,159 字节；隔离包已移除。前提不具备（`locksettings get-disabled=true`，指纹数 0）：凭据/生物识别成功、取消/失败/中断认证、后台后自动重锁及录入后生物识别不可用路径未测试。Pass 42–44 证据保留；无 Manager-only 缺陷。 | 配置安全锁并录入生物识别，或授权临时测试凭据，然后验证受阻的认证流程；提供手动物理手指 TalkBack 观察；B1 后授权真实特权服务/安装交接与正式产物观察。 |
| B8 | **受阻** | 校验器/测试/CI 就绪；Pass 44 完整主机门槛仍为当前（515 测试 / 77 套件）；Pass 47 锁定状态实机检查通过；无正式产物、最终发布树门槛或发布授权。 | B1–B7 后提供或授权正式签名产物，运行最终发布树 Gradle 门槛与报告检查，使用 `tools/verify_release_apk.py` 验证，并另行授权发布。 |

## Pass 46 最终安全与可靠性验收（已被 Pass 47 取代；证据保留）

**决定：封闭 Alpha 仍受阻 — 仅限内部候选版本。** Pass 46 冻结功能扩展与发布校验器，完成 Pass 40 数据完整性补丁的技术审查，使用隔离、非特权夹具验证 Manager 恢复/迁移与警告语义，确认设备凭据前提仍不具备，并保留生产状态。未改动应用、Android 测试或 native 源码。已安装 `com.phantomsu.app` 仍为 build 74（versionCode 74，firstInstallTime 2026-12-19 23:03:41，lastUpdateTime 2026-12-23 21:41:36）；`com.phantomsu.acceptance` 不存在；`locksettings get-disabled=true`；指纹数量为 0；特权生产 diff 为空；Pass 40 补丁仍未应用且 `git apply --check` 通过。证据：`build/app/reports/pass46-final-acceptance/`（`device-state-readonly.txt`、`focused-host-summary.json`、`focused-host-tests.log`、`verify-release-apk-unit.txt`、`python-report-check-tests.txt`、`python-physical-ui-tests.txt`、`b4-fixture-sha256.txt`、`risk-warning-baseline.txt`、`b6-original-preservation.txt`、`signing-continuity-from-metadata.txt`、`pass46-final-acceptance-summary.json`）。

### P0 — 安全与可靠性结果

- **B4 最终技术审查（补丁与夹具未改动；未批准）：** 审查补丁与全部六个回归夹具。`srm/tools/module_install.sh` 与 `srm/src/soft_reboot.c` 的 `git diff` 为空；夹具 SHA-256 未变并已记录。补丁覆盖移开/回滚、恢复路径冲突 fail-closed、报告保留的恢复副本路径、临时文件复制加改名恢复、验证恢复前保留标记、缺失/空 `module.prop.orig` fail-closed、以及过期/冲突临时文件处理。三个残余限制已记录在 `pass40-reliability-fix-proposal.md`：标记清除在 `.abort_msg` 与 `.injecting` 之间非原子（若 `.abort_msg` 已不存在，后续运行报告 `abort_marker=absent` 且不重试清除 `.injecting`）；成功激活后的备份清理忽略 `rm -rf` 失败，且清理中断可能留下未报告的或不完整隐藏备份；恢复分支对悬空符号链接备份只测试 `-e` 未测试 `-L`。审查场景中未发现新的数据丢失路径；B4 仍需所有者批准四项内容并决定这些限制。
- **Manager 恢复/迁移夹具（主机、隔离、非特权）：** 聚焦 Gradle 运行通过 **116 测试 / 15 套件，0 失败/错误/跳过**（`focused-host-summary.json`、`focused-host-tests.log`）。套件：`BackupRecoveryTest` 12、`BackupStorageTest` 4、`PermissionTemplateBackupTest` 7、`BackupScreenTest` 21、`BackupScreenLifecycleTest` 2、`ManagerRecoveryProviderUiTest` 7、`ManagerSessionRecoveryTest` 7、`RiskPromptTrackerTest` 12、`RiskStatusPromptComposeTest` 12、`RiskPromptLifecycleTest` 2、`RiskFeedbackTest` 4、`ManagerLockGateTest` 13、`ManagerLockGateLifecycleTest` 2、`ProfileMigrationEquivalenceTest` 1、`LegacyProfileConverterTest` 10。这是夹具验证（一次性应用数据/临时文件），不是生产设备数据。
- **警告基线：** 保留 5,000 ms 基线（`RISK_PROMPT_TIMEOUT_MS = 5000L`）；临时模型在所有状态下不提供批准控件（`canConfirm=false`），测试确认不可用、格式错误、旧会话、过期扫描、冲突截止时间与过期状态都不会成为批准（过期保持 `WindowClosed` 且 `confirmedOnTime=false`，直到有效最终结果）。临时 UI 仍未接入生产读写；B3 仍受五项所有者决定阻塞。
- **B6 历史事件：** 原始证据未变（`71-termux-revoke.txt` SHA-256 `ba101f8a…c90`，事件记录 `22ea0e29…7cd`，事件目录 diff 为空）；Pass 45 原始捕获（`0139046b…fed5`，11,135 行）仍是可用原始上下文。未发现新的可信归因证据；03:14:52Z 授予的归因仍未解决，原始文件保留。
- **特权生产：** `srm/tools/module_install.sh` 与 `srm/src/soft_reboot.c` 变更行数为 0；补丁仍待单独审查/批准。

### P1 — 物理认证验收

- **前提不具备；凭据未改：** 2026-12-29 只读设备捕获显示 Android 13/API 33、`locksettings get-disabled=true`、指纹传感器数量 0、无 `com.phantomsu.acceptance` 包，生产 `com.phantomsu.app` build 74 保留。无法测试真实凭据认证、生物识别认证、取消认证与自动重锁；未设置或更改锁屏、PIN、生物识别或凭据。Pass 46 未安装或更改隔离验收包。
- **Manager 锁与内容行为：** 聚焦主机测试通过：锁门隐藏内容、单一可访问解锁操作、凭据不可用错误、提示取消/所有权、立即与定时重锁边界、重复停止保留最早时间、`FLAG_SECURE` 添加/恢复、待定提示期间 Activity 重建、旋转后再次锁定（`ManagerLockGateTest` 13、`ManagerLockGateLifecycleTest` 2）。Pass 42–44 保留的物理证据覆盖隔离应用旋转（1080x2400→2400x1080）、进程终止/重建恢复 Settings、定时警告后台/旋转、锁门 `FLAG_SECURE` 与隐藏受保护内容及 0 字节截屏（Pass 44）。解锁后的物理锁门后台/自动重锁仍未验证，因为没有安全锁；Pass 46 未发现可复现的 Manager-only 缺陷，未改应用代码。

### P2 — 发布验收

- **校验器保留：** `tools/verify_release_apk.py` 与其九个单元测试未改动；`python3 tools/test_verify_release_apk.py` 9/9 通过。工作流与 Pass 45 相同。
- **来自现有元数据的签名连续性与兼容要求：** 已安装 build 74 证书为 `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae`（`CN=Android Debug`，RSA 2048，v2 true，v1/v3 false）；与本地 debug74、本地 release74（调试签名）及 androidTest/测试夹具一致。本地 release74 仍为 versionCode 74、调试签名、仅 v2（SHA-256 `d463e0e5…a557`）；它不是正式发布，校验器因其 versionCode 与缺少 v3 而拒绝。生产验收仍要求正式签名 APK：传统范围 v2、当前范围 v3、单一签名者、当前证书等于预期且等于已安装证书或位于包含已安装证书的 v3/v3.1 轮换谱系、`com.phantomsu.app`、仅 arm64-v8a、minSdk 31、targetSdk 37、不可调试、versionCode >74，以及 12 个 `assets/srm` 载荷哈希。**B1 仍受阻。**
- **保留的升级/物理证据：** Pass 42 隔离 v74→v75 升级证据保留（仅夹具：versionCode 74→75、firstInstallTime 不变、lastUpdateTime 更新、合成文件/偏好快照相同、未重播引导；生产 `com.phantomsu.app` 未动）。未运行正式产物安装/升级；**B2 仍受阻**。
- **回归/检查：** 聚焦 Gradle 116/15 通过；Python `test_verify_release_apk.py` 9、`test_report_check.py` 20、`test_physical_ui_tests.py` 5 通过（WSL）；`git diff --check` 通过。因未改动相关应用、Android 测试或 native 源码，未重跑完整 Gradle 主机门槛；Pass 44 完整门槛仍为当前（515 测试 / 77 套件、96 必需方法各一次、lint 0/70/9、release + androidTest 编译、报告检查）。除注明物理外，均为夹具/主机验证。

### Pass 46 B1–B8 矩阵（夹具与生产区分）

| ID | 状态 | 具体证据（Pass 46 / 保留；夹具与生产区分） | 仍需所有者提供的准确输入 |
| --- | --- | --- | --- |
| B1 | **受阻** | 发布校验器与 9 个单元测试通过；现有元数据仅确认已安装调试 build 74 与本地调试/测试产物的证书连续性；无正式签名产物。 | 提供/授权与已安装证书 `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae` 匹配的生产签名材料，或包含它的已批准 v3 proof-of-rotation 谱系；密钥值仅通过私有秘密路径提供。 |
| B2 | **受阻** | 夹具：Pass 42 隔离 v74→v75 升级通过。生产：未运行；已安装 `com.phantomsu.app` build 74 未动。 | versionCode 大于 74 的兼容正式签名 APK，并授权对 build 74 执行保留数据的 `adb install -r` 及全新安装检查；不卸载/不清除数据。 |
| B3 | **受阻** | 夹具：保留 5,000 ms 基线；tracker/Compose/lifecycle/feedback 共 30 个警告/锁相关测试通过；不可用、冲突和过期状态均不可批准。生产 UI 仍未接线。 | 记录 `pass37-risk-status-design.md` 五项决定并批准接线，或收窄为仅最终结果；保留 5,000 ms 基线，未单独批准则不含 1,000 ms 宽限。 |
| B4 | **受阻** | 夹具：Pass 42/45 一次性补丁副本通过 155/155 检查；当前树夹具按预期失败（已记录）；Pass 46 最终审查完成，补丁可干净应用、未应用、特权 diff 0 行、夹具哈希未变；残余清理/报告限制已记录。生产：无特权改动。 | 批准/拒绝/调整 `pass40-reliability-fix-proposal.md` 四项审查内容并决定 Pass 46 残余限制；随后授权应用补丁、native `srm` 重建及保留授权/策略的合成模块真机检查。 |
| B5 | **部分** | 夹具：boot-hook case 14 通过（已记录）。设备只读后状态：0770/GID 2000、访问检查、279 个模块哈希（Pass 45）；未运行迁移，无迁移前哈希基线。 | 确认/接受当前后状态迁移结果并授权设备验证记录，或授权合成模块前后迁移检查。 |
| B6 | **部分** | 原始证据哈希未变（`ba101f8a…`、`22ea0e29…`）且事件目录 diff 为空；Pass 45 原始审计上下文保留；03:14:52Z 授予归因未解决；无新的可信证据。 | 该授予的独立可信归因证据，或明确书面接受残余风险并保留原始证据。 |
| B7 | **部分** | 主机夹具：15 个锁门测试通过；Pass 42–44 物理证据保留（旋转、进程重建、FLAG_SECURE、快捷方式、TalkBack 键盘路径、下载取消失效修复）。设备前提：锁屏禁用 true、指纹数 0、凭据未改；真实凭据/生物识别/取消/自动重锁未测试；物理手指 TalkBack、真实特权交接与正式产物未测试。 | 配置安全锁并录入生物识别，或授权临时测试凭据；提供手动物理手指 TalkBack 观察；B1 后授权真实特权服务/安装交接与正式产物观察。 |
| B8 | **受阻** | 校验器/测试/CI 就绪；Pass 44 完整主机门槛仍为当前，Pass 46 聚焦测试（116/15）与 Python 9+20+5 通过；无正式产物、最终发布树门槛或发布授权。 | B1–B7 后提供或授权正式签名产物，运行最终发布树 Gradle 门槛与报告检查，使用 `tools/verify_release_apk.py` 验证，并另行授权发布。 |

## Pass 45 生产阻塞项里程碑（已被 Pass 46 取代；证据保留）

**决定：封闭 Alpha 仍受阻 — 仅限内部候选版本。** Pass 45 仅完成不需要所有者签名密钥、所有者策略决定或凭据更改的 B1–B8 工作。未改动应用、Android 测试或 native 源码；已安装 `com.phantomsu.app` build 74 保持不变（versionCode 74，firstInstallTime 2026-12-19 23:03:41，lastUpdateTime 2026-12-23 21:41:36）；`com.phantomsu.acceptance` 不存在；`locksettings get-disabled` 为 `true`；特权生产 diff 为空。证据：`build/app/reports/pass45-blocker-milestone/`（`pass45-blocker-summary.json`）。

可独立完成的工作：

- **B1/B8 发布产物门槛：** 新增 `tools/verify_release_apk.py` 与 `tools/test_verify_release_apk.py`（9 个单元测试通过）。门槛要求传统 API 范围 v2 true、当前范围 v3 true、单一签名者、当前证书等于预期证书，且当前证书等于已安装证书或 v3/v3.1 轮换谱系包含已安装证书；同时强制 `com.phantomsu.app`、仅 arm64-v8a、minSdk 31、targetSdk 37、不可调试、versionCode 大于已安装 build 74，并校验 APK 内 12 个 `assets/srm` 文件与 APK 内 manifest 及 `srm/prebuilt/android/SHA256SUMS` 的哈希。已接入 `.github/workflows/build.yml` 的正式签名构建（已安装证书锚点 `c5228023…70b8ae`，可用仓库变量 `INSTALLED_CERT_SHA256` 覆盖），单元测试接入 `.github/workflows/manager-checks.yml`。使用一次性测试密钥（仅在 WSL `/tmp` 生成并删除；未读取或创建生产密钥）的集成检查：单项 v2+v3 通过；包含已安装证书的 v3/v3.1 轮换谱系通过；缺少谱系被拒绝；本地调试签名 release74（versionCode 74、无 v3）被拒绝。工作流 YAML 解析通过。
- **B2/B3/B4/B7：** 未执行所有者受阻操作。Pass 40 恢复补丁仍通过 `git apply --check`，仍未应用；`srm/tools/module_install.sh` 与 `srm/src/soft_reboot.c` diff 为零。Pass 42–44 夹具与证据保持不变。
- **B5 只读后状态：** 设备模块根目录、六个模块目录与 `module_configs` 均为模式 `0770`、GID `2000`；生产应用 uid（`10130`）访问 `modules/zygisksu` 被拒绝，shell uid `2000` 允许；已捕获 279 个模块文件 SHA-256。Pass 45 未运行 chmod/chown/迁移。仅有后状态：没有迁移前哈希基线或所有者迁移批准记录，B5 仍未关闭。
- **B6 只读原始捕获：** 设备保留的 `audit.log` 仍包含第 8318 行（`sha256 0139046b…fed5`，11,135 行，1,202,723 字节）。已捕获 8310–8330 行与撤销第 8348 行至 `b6-audit-raw-capture.txt`。确认引用行内容，并显示相邻 03:14:52Z diag/mount-probe 与 03:14:53–54Z 状态探测，但未增加人员或进程归因。原始事件证据哈希仍为 `ba101f8a…` 与 `22ea0e29…`；事件目录 diff 为空。原始捕获缺口已关闭；归因仍未解决。
- **检查：** `tools/test_verify_release_apk.py` 9/9 通过；校验器集成预期通过/失败用例通过；`git diff --check` 通过。因未改动应用、Android 测试或 native 源码，未重跑 Gradle 主机门槛；Pass 44 全新门槛仍有效（515 测试 / 77 套件、96 必需方法各一次、lint 0/70/9、release + androidTest 编译、报告检查、Python 20+5）。

### Pass 45 阻塞项分类（B1–B8）

| ID | 状态 | Pass 45 已完成 | 仍需所有者提供的准确输入 |
| --- | --- | --- | --- |
| B1 | **受阻** | 发布校验器及 CI 连续性/谱系/载荷门槛就绪。 | 提供或授权与已安装 build 74 证书 `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae` 匹配的生产签名材料，或包含该证书的已批准 v3 轮换谱系；密钥值仅通过私有秘密路径提供。 |
| B2 | **受阻** | 未执行生产操作；Pass 42 隔离升级证据保留。 | 提供 versionCode 大于 74 的兼容正式签名 APK，并授权对 `com.phantomsu.app` build 74 执行保留数据的 `adb install -r` 及一次性目标全新安装检查；不得卸载或清除数据。 |
| B3 | **受阻** | 未实现生产契约或接线。 | 记录 `pass37-risk-status-design.md` 的五项决定并批准接线，或明确收窄为仅最终结果；保留 5,000 ms park-start，未单独批准则不含 1,000 ms 宽限。 |
| B4 | **受阻** | 补丁检查通过；生产 diff 为空；夹具保留。 | 批准/拒绝/调整 `pass40-reliability-fix-proposal.md` 的四项审查内容；批准后授权应用补丁、native 重建及保留授权/策略的合成模块真机检查。 |
| B5 | **部分** | 已捕获只读真机后状态（0770/GID 2000、访问检查、279 个哈希）。 | 确认/接受当前后状态迁移结果并授权设备验证记录，或若需新的迁移前基线，则授权合成模块前后迁移检查。 |
| B6 | **部分** | 已只读捕获原始审计第 8318 行及上下文；原始证据保留。 | 03:14:52Z 授予的独立可信归因证据，或明确书面接受残余风险并保留原始证据。 |
| B7 | **受阻/部分** | 未更改凭据或特权设备状态。 | 配置安全锁并录入生物识别，或授权临时测试凭据；提供手动物理手指 TalkBack 观察（ADB 无法注入）并在 B1 后授权真实特权服务/安装交接与正式产物观察。 |
| B8 | **受阻** | 校验器/测试/CI 就绪；无正式产物。 | B1–B7 后提供或授权正式签名产物，运行最终发布树 Gradle 门槛与报告检查，使用 `tools/verify_release_apk.py` 验证，并另行授权发布。 |

## Pass 44 最终 Manager 真机验收与发布就绪更新（已被 Pass 45 取代；证据保留）

**决定：封闭 Alpha 仍受阻 — 仅限内部候选版本。** Pass 44 使用隔离、非特权 `com.phantomsu.acceptance` v75 + `com.phantomsu.acceptance.test` 配对在连接的 SM-G986U1 上完成所有可独立执行的真机 Manager 检查，修复了一个可复现的 Manager 取消缺陷，并保持已安装 `com.phantomsu.app` build 74 不变（versionCode 74，`firstInstallTime` 2026-12-19 23:03:41，`lastUpdateTime` 2026-12-23 21:41:36）。两个隔离包与设备外部文件已移除；已对 user 0 卸载 TalkBack 并恢复无障碍设置（仅保留 CircleToSearch 服务，无障碍关闭，触摸探索关闭）；未更改设备凭据或锁屏设置（`locksettings get-disabled true`）。特权生产文件未改动（`git diff -- srm/tools/module_install.sh srm/src/soft_reboot.c` 为空）；恢复提案补丁与回归夹具保留且未应用。B6 历史事件仍未归因，原始证据已保留。证据位于 `build/app/reports/pass44-device-acceptance/`（`pass44-device-evidence.json`）及 `build/app/reports/pass44-final-acceptance-summary.json`。

### Pass 44 根因证据（主机、物理夹具与未完成工作分开）

- **隔离配对与设备：** SM-G986U1 序列号 `R5CN102RCQZ`，Android 13/API 33，构建 `G986U1UESCHXL1`。修复前 host APK SHA-256 `f4a6fb73…3734`；修复后 host APK SHA-256 `89e06f4de1f4c7a810ca1352baa35a31508f98ad587ae138b6d50add68e28e6c`；test APK `86768b19…8d58`；均使用调试证书 `c5228023…70b8ae`。证据：`artifact-and-install.txt`、`artifact-fixed-sha256.txt`、`device-cleanup.txt`。
- **One UI Home 固定快捷方式与自定义图标（合成清单）：** 生产 `refreshDynamicShortcuts` 发布 alpha（红色自定义 192x192 PNG）、beta（蓝色自定义）、gamma（绿色自定义）、delta（回退）；`maxShortcutCountPerActivity=15`。在 One UI Home 应用抽屉长按 `PhantomSU Acceptance`，弹窗显示静态 Superuser/Modules（回退幽灵图标）及动态 alpha（红）、beta（蓝）。把应用添加到主屏后，从弹窗拖拽固定 alpha 与 beta，两者显示在主屏。像素统计：固定 alpha 156x156 区域 19,259 个红色像素（#ff0000 19,167）；固定 beta 156x156 区域 19,259 个蓝色像素（#0000ff 19,167）。点击固定 alpha 启动 `com.phantomsu.acceptance/.MainActivity`，显示 "Module alpha"、"WebUI"、"The root service is unavailable. The shortcut did not run anything." 与 Close；无特权操作。限制：弹窗只显示四行（静态 Superuser、Modules + 动态 alpha、beta），gamma/delta 与静态 Settings 未在弹窗显示。证据：`instrumentation/publishSyntheticShortcutsWithCustomIconsForLauncher.txt`、`shortcut-dump-with-synthetic.txt`、`logcat-pass44-markers.txt`、`ui-launcher-*`、`ui-after-pinned-alpha-tap.xml`、`screenshots/p44-launcher-*`、`p44-pinned-alpha-launch*.png`。
- **真实 TalkBack（三星内置 13.5.02.8）：** 前提：`com.samsung.android.accessibility.talkback` 位于 `/system/priv-app/TalkbackSE`，但对 user 0 `installed=false` 且无障碍关闭。用 `cmd package install-existing --user 0` 安装，与 CircleToSearch 一起启用（`accessibility_enabled=1`、`touch_exploration_enabled=1`），并确认绑定为默认 TalkBack（`requestTouchExplorationMode=true`、`requestFilterKeyEvents=true`）。首次训练与电话权限提示阻止进入应用，取消会循环回到提示，因此临时授予 TalkBack `READ_PHONE_STATE`，关闭训练，清理时撤销授权并卸载。在隔离 Settings 页面，Tab/Tab/DPAD_RIGHT/DPAD_DOWN 将蓝色无障碍焦点高亮从 Settings 标题移到 "Use wallpaper colors"（102,293 像素变化，5 条 SamsungTTS 合成日志）。三次 DPAD_DOWN 依次把焦点移到 "Black background in dark mode"、"Show service status banners"、"English"（差异 227,447 / 291,820 / 175,329 像素），每次都有 TalkBack SamsungTTS 请求（3.02 s、2.82 s、2.82 s）。在聚焦的 "Use wallpaper colors" 开关行按 ENTER，`checked` false→true→false 并有 TalkBack 播报，最后恢复原状态。UI dump 提供标签及 checkable/checked 状态；在测试的 Manager 页面未发现无标签可操作控件或焦点顺序缺陷。限制：ADB 注入 tap 绕过 TalkBack 触摸探索直接激活控件；ADB 注入 swipe 未被处理为 TalkBack 手势。物理手指探索/双击手势未验证；已验证真实 TalkBack 键盘导航/播报路径。已恢复：user 0 TalkBack `installed=false`，无障碍设置仅 CircleToSearch、无障碍关闭、触摸探索关闭、无绑定服务。证据：`talkback-install-existing.txt`、`talkback-verification.txt`、`talkback-restore.txt`、`talkback-permission-notes.txt`、`logcat-talkback-*.txt`、`ui-talkback-*.xml`、`screenshots/p44-talkback-*.png`。
- **凭据/生物识别认证与 FLAG_SECURE：** 无法测试真实凭据/生物识别解锁、取消与重新锁定：`locksettings get-disabled=true`、`CredentialType None`、指纹数 0，且禁止更改设备凭据。需要所有者决定：配置安全锁并录入生物识别，或授权临时测试凭据。`lockGateSecureWindowSetsFlagAndHidesProtectedContent` 通过（设置 FLAG_SECURE、隐藏受保护内容、仅显示锁标题/Unlock 文本、无凭据信息）；主机 `adb exec-out screencap` 返回 0 字节文件 rc 0，`adb shell screencap -p` 失败 rc 1 且输出 0 字节文件。证据：`instrumentation/lockGateSecureWindowSetsFlagAndHidesProtectedContent*.txt`、`ui-secure-lock-gate.xml`、`logcat-pass44-secure-window.txt`、`screenshots/p44-secure-window.png`（0 字节）。
- **网络下载进度、失败、取消与清理：** 模块失败/重试通过：HTTP 503 与流中断显示错误并清理归档；重试进入审阅；取消清理；3 次尝试，0 次交接。自更新通过真实回环 TCP：8 次递增进度回调至 262,144/262,144 字节并校验摘要；HTTP 503、截断流与摘要不匹配均抛错并清理文件。**可复现 Manager 缺陷：** 修复前停滞下载取消测试失败：`Cancel did not finish within 3000 ms (elapsed=3044ms, zips=1, downloadDialog=true)` 与 `Cancel did not close the stalled read promptly (elapsed=1504ms, filesLeft=1)`。根因：`Dispatchers.IO` 上阻塞的 `input.read(buffer)` 不被协程取消打断；`DownloadResponse`/body 只在读取返回后（30 s 读超时）才关闭，取消后的 IOException 还可能被当作普通失败。修复：新增 `PublicHttp.withCancellableResponse(response, block)`（取消时关闭响应/body，并用 `ensureActive()` 将取消后失败转为取消），`DownloadResponse.close()` 同时关闭 body 与调用 `onClose`，并应用于 `RepositoryDownloader.fetchText`、`RepositoryDownloader.downloadUrl`、`UpdateDownloader.download`、`UpdateChecker.fetch`。修复后真机：模块停滞取消 112 ms 关闭且 `zips=0, installCalls=0`；自更新取消 2 ms 且 `filesLeft=0`；失败/重试与进度/失败回归再次通过。主机回归测试加入 `ModuleUpdateTest` 与 `ManagerUpdateTest`。证据：`instrumentation/*__pre-fix.txt`、`instrumentation/*__post-fix.txt`、`logcat-pass44-stalled-cancel-prefix.txt`、`logcat-pass44-post-fix-markers.txt`、`screenshots/p44-01-*.png`、`p44-02-*.png`。
- **主机门槛（干净未打补丁源码树）：** 在干净未打补丁源码树上全新运行 Pass 44 门槛（`:app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin :app:compileDebugAndroidTestKotlin --console=plain --no-daemon --max-workers=1 --no-configuration-cache`，exit 0，**BUILD SUCCESSFUL，6 分 59 秒**）：**515 测试 / 77 套件，0 失败/错误/跳过**，96 必需方法各一次；lint **0 错误 / 70 警告 / 9 提示（79 问题）**；release 与 androidTest Kotlin 编译通过；current 与 `--profile pass34` 报告检查 PASS。Python：`tools/test_report_check.py` 20 测试 PASS，`tools/test_physical_ui_tests.py` 5 测试 PASS（WSL）。证据：`host-gate-pass44.log`、`host-gate-pass44.rc`、`pass44-host-summary.json`、`pass44-host-archive-summary.json`、`pass44-host-check-current.out`、`pass44-host-check-pass34.out`、`python-report-check-tests.out`、`python-physical-ui-tests.out`。
- **P1/P2 保留项与剩余所有者决定：** `srm/tools/module_install.sh` 与 `srm/src/soft_reboot.c` diff 为空；恢复提案补丁与夹具保留待生产审查。B6 无新的独立归因证据；原始审计证据不变，事件仍未解决。生产签名材料及兼容正式发布 APK（B1/B2）、限时警告决定与接线（B3）、B4 特权补丁批准/native 重建、B5 设备 GID 迁移、B6 独立归因或残余风险接受仍需所有者决定。真实凭据/生物识别检查需要所有者配置安全锁；物理手指 TalkBack 手势、真实特权服务/安装交接与正式产物运行仍未支持或未验证。

### Pass 44 发布就绪矩阵（当前）

状态含义：**通过（主机）** 仅自动主机；**通过（物理夹具）** 在连接设备上用隔离非特权应用与合成数据观察；**部分** 已有部分结果但仍有生产或设备要求；**受阻** 发布门未关闭；**可选** 封闭 Alpha 不要求。

| 领域 | 主机结果 | 物理夹具结果 | 未完成的生产要求 | 状态 |
| --- | --- | --- | --- | --- |
| 主机测试、lint 和编译门槛 | Pass 44 干净未打补丁树全新门槛（`--no-daemon --max-workers=1 --no-configuration-cache`，exit 0，6 分 59 秒）：515 测试 / 77 套件（0 失败/错误/跳过）、96 必需方法各一次、lint 0/70/9（79 问题）、release + androidTest Kotlin 编译；current 与 pass34 报告检查 PASS；Python 20 + 5（WSL）PASS。 | 不适用。 | B1–B7 后最终发布树重跑完整门槛。 | **通过（主机）** |
| Manager 导航与启动器 | launcher 5、Navigation 2、SoftRebootReview 2 等主机通过。 | Pass 42 冷/热启动、标签、Back、旋转、进程终止/重建与静态快捷方式通过。Pass 44：One UI Home 固定 alpha 打开 MainActivity 模块 alpha 快捷方式审阅，无特权操作。 | 真实凭据/生物识别解锁与取消、真实服务与正式产物运行。 | **部分（物理）** |
| Manager 快捷方式 | 快捷方式计划 4、服务 5、对话框测试主机通过。 | Pass 43 发布 4 个合成动态快捷方式；Pass 44 在真实 One UI Home 验证：长按弹窗显示静态 Superuser/Modules（回退）+ alpha 红/beta 蓝自定义图标，两者固定到主屏，像素统计确认红/蓝渲染，固定 alpha 打开 MainActivity 快捷方式审阅。限制：弹窗只显示 4 行，gamma/delta 启动器渲染未观察。 | 真实特权服务与正式产物运行；全部四个动态条目的启动器侧观察。 | **部分（物理）** |
| 无障碍与大字体 | 2.0 字体中英文与语义用例主机通过。 | Pass 43 验证 2.0 字体与阻止审阅语义。Pass 44 启用真实三星 TalkBack 13.5.02.8，确认绑定服务，用键盘导航移动无障碍焦点且 TTS 逐项播报，用 Enter 切换开关并播报，验证标签/状态，并恢复 TalkBack/无障碍。限制：ADB 注入 tap/swipe 绕过 TalkBack 触摸探索；物理手指手势未验证。 | 物理手指/手势与横屏 TalkBack 审查；正式产物运行。 | **部分（物理）** |
| 更新审阅 | ModuleUpdateReviewTest 11、ModuleUpdateTest 9、ManagerUpdateTest（扩展）主机通过，含停滞取消回归。 | Pass 43 审阅/取消/确认/冲突/过期方法通过。Pass 44 模块失败/重试、自更新回环进度/失败/清理与停滞取消测试在修复后通过（模块 112 ms、自更新 2 ms、归档/文件已清理）。 | 真实服务/网络下载、安装交接与正式产物运行；特权安装路径。 | **部分（物理）** |
| 设置恢复与文档提供器 | BackupScreen 21、Lifecycle 2、Recovery 12、Storage 4、ManagerRecoveryProviderUiTest 7 通过。 | 真实 DocumentsUI 导出/导入；选择性恢复与注入中断日志恢复在 Pass 42 通过。 | 真实恢复中进程终止与正式产物运行。 | **部分（物理）** |
| 限时风险警告（P2） | Tracker 12、Compose 12、生命周期 2 通过；保留 5,000 ms 基线。 | 临时对话框 3/3 物理方法在 Pass 42 通过（0:05→0:03、过期、无确认、冲突截止、延迟结果、后台/旋转、不可用）。 | 生产 UI 仍未接线；B3 所有者五项决定与生产契约；实际投递与 CLI/物理音量键测量未做。 | **部分（物理临时）** |
| 签名连续性与生产签名 | 已安装 build 74 证书 `c5228023…70b8ae` 与本地 debug/test 产物一致；无生产密钥/凭据。 | 只读设备证书比较确认已安装调试构建连续性；Pass 44 隔离 APK 使用同一证书。 | 所有者提供匹配已完成证书或获批 v3 谱系的生产签名材料；构建验证 v2+v3 且 versionCode > 74 的发布 APK。 | **部分 — B1** |
| 保留数据升级 | 隔离 v74→v75 升级通过；`firstInstallTime` 不变、`lastUpdateTime` 更新、合成文件/偏好快照相同、未重播引导。 | 真机隔离 `com.phantomsu.acceptance` v74→v75 用合成数据验证。 | 兼容发布签名 APK 覆盖现有 `com.phantomsu.app` build 74 并保留数据/设置；不卸载/不清除。 | **部分 — B2** |
| Provider 恢复与回滚 | 当前树夹具失败 33/19（模块）与 39/17（元数据）；既有 15 用例与 70 检查通过。一次性补丁副本 155/155 通过。 | 设备未运行；特权生产改动待审查。 | 所有者批准补丁、native `srm` 重建与设备合成模块观察；保留授权/策略。 | **受阻 — B4 部分** |
| 目录权限迁移 | 既有 boot-hook 夹具 case 14 通过（`0737`→`0770`，内容/嵌套模式保留）；GID 2000 未验证。 | 设备未运行。 | 所有者批准的保留数据设备迁移，包含前后模式/GID/访问与内容哈希。 | **受阻 — B5 部分** |
| 历史审计归因 | 只读审查完成；本地哈希 `ba101f8a…`/`22ea0e29…` 不变；证据 diff 为空；归因未解决。 | Pass 44 无新的独立证据。 | 独立可信归因证据或所有者明确接受残余风险；保留原始文件。 | **受阻 — B6** |
| 真机验收（B7） | 主机套件与聚焦取消测试通过；运行器 Python 5 通过（Pass 42）。 | Pass 42：7/7 准备方法、手动检查、3/3 警告方法与隔离升级。Pass 43：7/7 合成更新/快捷方式方法。Pass 44：One UI Home 固定/自定义图标渲染与固定启动、真实 TalkBack 焦点/播报/激活（键盘路径）、锁门 FLAG_SECURE 物理证据、模块/自更新回环进度/失败/清理及修复后停滞取消。 | 真实凭据/生物识别解锁/取消/重锁（无安全锁且未更改）、物理手指 TalkBack 手势、真实特权服务/安装交接、特权 Provider/迁移与正式产物观察。 | **部分 — B7** |
| 最终发布构建与检查 | Pass 44 干净未打补丁树全新门槛（515 测试 / 77 套件、96 必需方法各一次、lint 0/70/9、release + androidTest 编译、报告检查、Python 20 + 5）与报告检查仍为当前。 | 仅隔离合成升级。 | 兼容 versionCode/签名的发布产物、载荷验证、B1–B7 后完整门槛。 | **部分 — B8** |
| 可选对等功能 | 未实现/不要求（MetaModule/Customization 页面、按应用配置、内核 profile/sepolicy/feature、多用户、1,000 ms 宽限）。 | 未测试；非封闭 Alpha 阻塞项。 | 若后续选择则单独设计批准。 | **可选** |

### Pass 44 阻塞项分类（B1–B8）

| ID | 状态 | 新证据与剩余门槛 |
| --- | --- | --- |
| B1 | **部分解决** | 只读拉取已安装 APK 建立调试证书连续性（base `cb8d5023…93bd`、证书 `c5228023…70b8ae`）与所有本地 debug/test 产物一致；Pass 44 隔离 APK 使用同一证书。无生产签名凭据/密钥库，本地 release74 为调试签名仅 v2。要求：匹配已安装证书或获批 v3 谱系的生产签名材料，验证 v2+v3 与 versionCode > 已安装构建。 |
| B2 | **部分解决** | 隔离 `com.phantomsu.acceptance` v74→v75 保留数据升级用合成数据通过；生产 `com.phantomsu.app` 保持 build 74 且未改动（versionCode 74，安装时间不变）。要求：批准的 `adb install -r` 使用兼容正式产物，验证数据/设置保留与全新安装行为。 |
| B3 | **部分解决** | 临时跟踪器/对话框在设备上以惰性事件/假时钟与 5,000 ms 基线物理验证（3/3 方法）；生产 UI 仍未接线，五项所有者决定未记录。要求：所有者决定/生产实现或缩窄为仅最终结果范围；除非单独批准，不加入 1,000 ms 宽限。 |
| B4 | **部分解决** | 当前树夹具失败与一次性补丁副本 155/155 通过不变；特权生产文件未改动且补丁未应用（`git diff` 为空）；提案与夹具保留待审查。要求：所有者批准、应用补丁、native 重建、设备合成模块检查并保留授权/策略。 |
| B5 | **部分解决** | 既有 boot-hook `prepare` 夹具 case 14 通过 0737→0770 并保留哈希/嵌套模式；GID 2000 与设备迁移仍未验证。要求：所有者批准的设备迁移，包含前后模式、组、访问与内容哈希。 |
| B6 | **未解决** | 只读审查审计证据；原始证据哈希不变；line 8318 归因仍未解决（Unix socket 内核 peer PID；Manager 网关日志同为 `via=root-delegation`）。要求：独立可信证据或所有者明确接受残余风险；保留原始文件。 |
| B7 | **部分解决** | Pass 44 在隔离应用上新增独立物理证据：One UI Home 固定快捷方式及红/蓝自定义图标、固定启动审阅；真实 TalkBack 13.5.02.8 通过键盘导航实现焦点/播报/激活及标签/状态；FLAG_SECURE 物理截屏阻止；模块失败/重试、自更新回环进度/失败/清理及 Manager 修复后快速停滞取消。未完成：真实凭据/生物识别解锁/取消/重锁（无安全锁且未更改凭据）、物理手指 TalkBack 手势、真实服务/安装交接、特权 Provider/迁移与正式产物。 |
| B8 | **部分解决** | Pass 44 干净未打补丁树全新主机门槛（515 测试 / 77 套件、96 必需方法各一次、lint 0/70/9、release + androidTest 编译、报告检查、Python 20 + 5）；新增证据报告。要求 B1–B7 后：生产发布构建/签名/载荷验证与最终发布树门槛。 |

### Pass 44 缺陷与修正

1. **Manager 生产缺陷已修复：** 取消停滞的模块或自更新下载会等待 30 s socket 读超时并留下部分文件/对话框。已修复 `PublicHttp.kt`、`RepositoryInstall.kt`、`ManagerUpdate.kt` 与 `UpdateChecker.kt`；在 `ModuleUpdateTest.kt` 与 `ManagerUpdateTest.kt` 添加主机回归测试；修复前真机失败保留为 `*__pre-fix.txt`，修复后通过为 `*__post-fix.txt`。
2. **TalkBack 前提需要临时电话权限：** 首次训练循环要求授予 TalkBack `READ_PHONE_STATE`；清理时撤销授权并对 user 0 卸载 TalkBack。无障碍设置已精确恢复；未改凭据或锁屏。
3. **TalkBack 下 ADB 输入限制：** 注入 tap 直接激活控件，注入 swipe 不移动 TalkBack 焦点，因此使用真实 TalkBack 键盘导航/播报路径；物理手指探索/双击手势仍未验证。
4. **失败的门槛尝试已保留，最终干净树通过：** 验收补丁副本因快捷方式 `targetPackage` 被改为 `com.phantomsu.acceptance`，失败 `MainActivityLauncherTest.mergedManifestAndThreeStaticShortcutsTargetMainActivityWithExactPages`（`host-gate-pass44-acceptance-copy-failed.log`）。首次干净未打补丁树运行完成了四项任务，但因一次性副本缺少 `.git`、构建脚本调用 `git` 而配置缓存存储失败（`host-gate-pass44-config-cache-failed.log`）。同一干净树加 `--no-configuration-cache` 重跑，exit 0，6 分 59 秒通过（`host-gate-pass44.log`、`host-gate-pass44.rc`）。
5. **清理已验证：** 仅剩 `com.phantomsu.app`，versionCode 74 与安装时间不变；`/sdcard/Android/data/com.phantomsu.acceptance` 不存在；启动器无验收快捷方式/图标；TalkBack `installed=false`；无障碍设置恢复；Windows 与 WSL 临时副本已删除；Pass 42–43 证据保留。

## Pass 43 剩余 Manager 真机验收更新（已被 Pass 44 取代；证据保留）

**决定：封闭 Alpha 仍受阻 — 仅限内部候选版本。** Pass 43 使用同一隔离、非特权 `com.phantomsu.acceptance` v75 + `com.phantomsu.acceptance.test` 配对在连接的 SM-G986U1 上完成剩余独立 Manager 真机检查。已安装的 `com.phantomsu.app` build 74 未被修改：versionCode 74、`firstInstallTime` 2026-12-19 23:03:41、`lastUpdateTime` 2026-12-23 21:41:36 不变。运行后已卸载两个隔离包并删除设备外部文件；设备设置保持 font_scale 1.3、自动旋转 1、旋转 0、无障碍 CircleToSearch 服务且 accessibility 关闭、锁屏禁用（`locksettings get-disabled true`）。未改动凭据、签名材料、特权生产文件或正式数据。未发现 Manager 生产缺陷，Pass 43 未改生产或仓库测试代码；一次性夹具仅位于 `build/app/reports/pass43-device-acceptance/`。

### Pass 43 根因证据（主机、物理夹具与未完成工作分开）

- **隔离配对与设备：** SM-G986U1 序列号 `R5CN102RCQZ`，Android 13/API 33。Host APK SHA-256 `fe03c6fb…38fc4`，test APK SHA-256 `37f42a1f…2c3b`，均使用调试证书 `c5228023…70b8ae`；USB 重连后用 `adb install -r -t` 安装，完成后卸载。证据：`artifact-and-install.txt`、`cleanup-and-production-after.txt`。
- **动态启动器快捷方式（生产 `refreshDynamicShortcuts`，假网关，合成模块清单）：** `maxShortcutCountPerActivity=15`，容量 12。先发布陈旧项 `phantomsu-webui-stale`，再用 7 个模块清单发布恰好 4 个启用+webroot+非待删除项（`phantomsu-webui-alpha/beta/gamma/delta`）；禁用、待删除、无 webui 被排除，陈旧项被移除。标签与 Intent extras（`ACTION_OPEN_SHORTCUT`、`com.ghostlock.app.ui.MainActivity`、kind WEBUI、module id、actor uid 2000）匹配。alpha 传入自定义 base64 PNG 输入（316 字符），beta 走回退；启动器侧图标渲染与 One UI Home 固定未观察。清单不可用时为空操作并保留条目；容量+2 溢出仅发布 12 个并排除最后两个。`dumpsys shortcut` 捕获 4 个动态 `Dyn` 条目（rank 0–3）加 3 个静态清单快捷方式，共 7 个；更新测试后 dump 仅剩 3 个静态项，确认陈旧项已移除。证据：`instrumentation/dynamicShortcutsPublishSyntheticInventoryRetireStaleAndRespectCapacity.txt`、`instrumentation/dynamicShortcuts-dump-capture-run.txt`、`shortcut-dump-with-synthetic.txt`、`shortcut-dump.txt`、`logcat-pass43-markers.txt`。
- **更新下载、审阅、取消、冲突与清理（假 `SrmGateway`、假下载器/客户端、无害内存 ZIP；无真实 Shizuku、root 或网络）：** 6/6 方法通过。审阅+取消下载一次，显示一个临时归档、来源主机 `cdn.example.org` 与版本 2.0.0，无安装交接并删除归档。确认双击仅调用一次安装交接并删除归档。门控下载中取消：删除部分归档、关闭对话框、显示已取消信息，零交接。versionCode 冲突（3 对 2）在 2.0 字体下显示阻止标题与带错误语义状态、文本 "Version code conflict"、Install 禁用，取消后删除归档。模块 id 冲突显示 "does not match catalog module id"、Install 禁用，取消后删除归档。确认前模块被移除并刷新为空清单：显示过期信息、丢弃归档、零交接。1080x2400 截图 `screenshots/01-update-review-dialog.png`、`02-update-downloading-cancel.png`、`03-update-blocked-conflict-large-font.png`。证据：`instrumentation/update*.txt`。
- **无障碍与身份验证：** 2.0 字体阻止审阅方法在设备验证标题与错误语义。物理 TalkBack 仍不可用：`com.samsung.android.accessibility.talkback` 未出现在 user 0，`accessibility_enabled=0`。真实凭据/生物识别取消仍未测试：`locksettings get-disabled=true`，未更改凭据。
- **准备埋点：** 7 个 `RemainingAcceptanceInstrumentedTest` 方法全部通过（各 `OK (1 test)`）；仅为在合成项存在时捕获 `dumpsys shortcut` 重跑快捷方式方法一次。未改生产或仓库测试代码，因此 Pass 42 主机门槛（512 测试 / 77 套件、lint 0/70/9、报告与 Python 检查）仍是当前主机证据。
- **缺陷与限制：** 未发现 Manager 生产缺陷。仅夹具预编译修正：因 `ShortcutInfo` 图标 getter 非公开，移除了图标检索断言；改为断言/记录图标输入，启动器渲染仍属主机/启动器覆盖。剩余限制：物理 TalkBack、真实凭据/生物识别取消、One UI Home 长按/固定/自定义图标渲染、真实特权服务/网络及正式产物检查。
- **未完成的生产要求（不变）：** 生产发布签名及 v2/v3（B1）；兼容发布产物对正式 `com.phantomsu.app` 的保留数据升级（B2）；限时警告所有者决定与生产接线（B3）；B4 特权补丁批准、native 重建与设备检查；B5 设备 GID 迁移；B6 独立归因或残余风险接受；特权 Provider/设备检查。

### Pass 43 发布就绪矩阵（当前）

状态含义：**通过（主机）** 仅自动主机；**通过（物理夹具）** 在连接设备上用隔离非特权应用与合成数据观察；**部分** 已有部分结果但仍有生产或设备要求；**受阻** 发布门未关闭；**可选** 封闭 Alpha 不要求。

| 领域 | 主机结果 | 物理夹具结果 | 未完成的生产要求 | 状态 |
| --- | --- | --- | --- | --- |
| 主机测试、lint 和编译门槛 | Pass 43 未改生产或仓库测试代码，Pass 42 全新门槛仍为当前证据（`--no-daemon --max-workers=1`，19 分 41 秒）：512 测试 / 77 套件（0 失败/错误/跳过）、96 必需方法各一次、lint 0/70/9、release + androidTest Kotlin 编译、报告检查、Python 20 + 5（WSL）。 | 不适用。 | B1–B7 后最终发布树重跑完整门槛。 | **通过（主机）** |
| Manager 导航与启动器 | launcher 5、Navigation 2、SoftRebootReview 2 等主机通过。 | 隔离应用冷/热启动、标签、Back、旋转、进程终止/重建通过；静态快捷方式打开精确页面。 | 真实凭据/生物识别取消、One UI Home 长按观察、正式产物运行。 | **部分（物理）** |
| Manager 快捷方式 | 快捷方式计划 4、服务 5、对话框测试主机通过。 | 三个静态快捷方式打开精确页面；两项惰性对话框埋点通过；Pass 43 生产 `refreshDynamicShortcuts` 合成清单恰好发布 4 个合格项，排除禁用/待删除/无 webui，移除陈旧项，验证标签与 Intent extras，清单不可用空操作，溢出限制为 12，记录自定义 PNG/回退输入；`dumpsys shortcut` 显示 4 动态 + 3 静态（7/15）。 | One UI Home 长按/固定观察、启动器侧自定义图标渲染、真实服务与正式产物运行。 | **部分（物理）** |
| 无障碍与大字体 | 2.0 字体中英文与语义用例主机通过。 | 2.0 字体与中英文在设备显示；2.0 字体阻止更新审阅经埋点验证标题与错误语义（Pass 43）；两项惰性对话框埋点通过。 | 物理 TalkBack 标签/焦点/播报（三星 TalkBack 对 user 0 installed=false；`accessibility_enabled=0`）；触控目标与横屏 TalkBack 审查。 | **部分（物理）** |
| 更新审阅 | ModuleUpdateReviewTest 11、ModuleUpdateTest 8 及取消/过期/重复/临时清理主机通过。 | 惰性大字体确认/取消及阻止审阅错误方法设备通过；Pass 43 合成假网关/假下载器方法通过：审阅+取消清理归档零交接、双击确认仅一次交接、门控下载取消删除部分归档、2.0 字体 versionCode 冲突与模块 id 冲突阻止且禁用 Install 并在取消时清理、确认时过期选择丢弃归档零交接。 | 真实服务/网络下载、安装交接与正式产物运行；特权安装路径。 | **部分（物理）** |
| 设置恢复与文档提供器 | BackupScreen 21、Lifecycle 2、Recovery 12、Storage 4、ManagerRecoveryProviderUiTest 7 通过。 | 真实 DocumentsUI 导出/导入；偏好文件验证仅外观与仅管理器恢复；注入中断日志恢复一次并显示提示、清理；进程终止/重建恢复设置页。 | 真实恢复中进程终止与正式产物运行。 | **部分（物理）** |
| 限时风险警告（P2） | Tracker 12、Compose 12、生命周期 2 通过；保留 5,000 ms 基线。 | 临时对话框 3/3 物理方法通过：0:05→0:03、过期、无确认控件、冲突截止时间迟到确认关闭、延迟最终结果、后台/旋转、不可用状态。 | 生产 UI 仍未接线；B3 所有者五项决定与生产契约；实际投递与 CLI/物理音量键测量未做。 | **部分（物理临时）** |
| 签名连续性与生产签名 | 只读确认正式 build 74 证书 `c5228023…70b8ae` 与本地 debug/test 产物一致；Pass 43 隔离 APK 使用同一证书；无生产密钥/凭据。 | 只读设备证书比较确认已安装调试构建连续性。 | 所有者提供匹配已完成证书或获批 v3 谱系的生产签名材料；构建验证 v2+v3 且 versionCode > 74 的发布 APK。 | **部分 — B1** |
| 保留数据的升级 | 隔离 v74→v75 升级通过；firstInstallTime 不变、lastUpdateTime 更新、合成数据快照一致、未重播引导。 | 设备上隔离 `com.phantomsu.acceptance` v74→v75 用合成数据验证。 | 兼容生产签名 APK 覆盖正式 `com.phantomsu.app` build 74，保留数据/设置，不得卸载/清除。 | **部分 — B2** |
| Provider 恢复与回滚 | 当前树夹具失败 33/19、39/17；既有 15 用例/70 检查通过；一次性补丁副本 155/155 通过。 | 未在设备运行；特权生产改动待审。 | 批准补丁、重建 native `srm`、设备合成模块观察并保留授权/策略。 | **受阻 — B4 部分** |
| 目录权限迁移 | 既有 boot-hook 夹具 case 14 通过（0737→0770，内容/嵌套模式保留）；GID 2000 未验证。 | 未在设备运行。 | 所有者批准的保留数据设备迁移及前后模式/GID/访问/内容哈希。 | **受阻 — B5 部分** |
| 历史审计归因 | 只读审查完成；原始哈希 `ba101f8a…`/`22ea0e29…` 未变，证据 diff 为空；归因未解决。 | 无新的独立证据。 | 独立可信归因证据或所有者明确接受残余风险；保留原件。 | **受阻 — B6** |
| 真机验收（B7） | 7 个准备方法编译通过，运行器 Python 5 通过，主机套件通过。 | Pass 42：7/7 准备方法、手动检查、3/3 物理限时警告方法及隔离 v74→v75 升级通过。Pass 43：7/7 合成方法（合成清单动态快捷方式与 6 项更新下载/取消/冲突/过期/清理流程，使用无害内存 ZIP）通过；截图与快捷方式 dump 已保存。 | 真实凭据/生物识别取消、物理 TalkBack、One UI Home 固定/自定义图标渲染、特权 Provider/迁移和正式产物仍未完成。 | **部分 — B7** |
| 最终发布构建与检查 | Pass 42 全新主机门槛和报告检查仍为当前（Pass 43 未改生产/测试代码）。 | 仅隔离合成升级。 | 兼容 versionCode/签名的发布产物、载荷验证、B1–B7 后完整门槛。 | **部分 — B8** |
| 可选功能 | 未实现/不要求（MetaModule/Customization、每应用配置、内核配置/sepolicy/功能、多用户、1,000 ms 宽限）。 | 未测试；非封闭 Alpha 阻塞项。 | 如以后选择，需单独设计批准。 | **可选** |

### Pass 43 阻塞项分类（B1–B8）

| ID | 状态 | 最新证据与剩余门槛 |
| --- | --- | --- |
| B1 | **部分解决** | 只读拉取正式 APK 建立调试证书连续性（base `cb8d5023…93bd`、证书 `c5228023…70b8ae`）与所有本地 debug/test 产物一致；Pass 43 隔离 APK 使用同一证书。无生产签名凭据/密钥库，本地 release74 为调试签名仅 v2。要求生产签名材料匹配已安装证书或获批 v3 谱系，验证 v2+v3 与 versionCode > 已安装构建。 |
| B2 | **部分解决** | 隔离 `com.phantomsu.acceptance` v74→v75 合成数据升级通过；正式 `com.phantomsu.app` 仍为 build 74 且未改动（versionCode 74、安装时间不变）。要求批准 `adb install -r` 使用兼容生产发布产物，验证数据/设置存活与全新安装。 |
| B3 | **部分解决** | 临时跟踪器/对话框已用惰性事件与假时钟在设备按 5,000 ms 基线物理验证，3/3 方法通过；生产 UI 仍未接线，五项所有者决定未记录。要求所有者决定并实现生产契约，或明确收窄为仅最终结果范围；1,000 ms 宽限未经单独批准不得进入生产。 |
| B4 | **部分解决** | 当前树夹具 33/19、54/33、39/17、26/13 失败；一次性补丁副本 155/155 通过加既有 15 用例/70 检查；特权生产文件未变且补丁未应用（`git diff` 为空）；Pass 43 未改特权文件。要求批准、应用补丁、重建 native、设备合成模块验证并保留授权/策略。 |
| B5 | **部分解决** | 既有 boot-hook case 14 通过 0737→0770 保留哈希/嵌套模式；GID 2000 与设备迁移仍未验证。要求所有者批准的设备迁移含前后模式/组/访问/哈希。 |
| B6 | **未解决** | 只读审计证据审查完成，原始哈希未变；第 8318 行归因仍未解决（Unix socket 内核对端 PID；Manager 网关记录相同 `via=root-delegation`）。要求独立可信证据或所有者明确接受残余风险；保留原件。 |
| B7 | **部分解决** | 隔离应用完成：Pass 42 — 7/7 埋点、冷/热/导航/Back/旋转/进程重建、静态快捷方式、2.0 字体、中英文、DocumentsUI 导出/导入、选择性恢复、注入中断恢复、3/3 物理限时警告与隔离升级。Pass 43 — 7/7 合成方法：合成清单动态启动器快捷方式（发布/排除/移除/标签/Intent/容量/不可用；`dumpsys shortcut` 4 动态 + 3 静态；12 容量溢出）与更新下载/审阅/取消/双击确认/部分归档取消/2.0 字体 versionCode 冲突/模块 id 冲突/确认时过期，含归档清理与零或一次交接。未完成：真实凭据/生物识别取消（无安全锁且不更改）、物理 TalkBack（user 0 installed=false；accessibility 关闭）、One UI Home 固定/长按与启动器侧自定义图标渲染、真实服务/网络交接、正式产物及特权 Provider/迁移。 |
| B8 | **部分解决** | 因 Pass 43 未改生产或仓库测试代码，Pass 42 全新主机门槛仍为当前（512 测试/77 套件、96 必需方法、lint 0/70/9、release+androidTest 编译、报告检查、Python 20+5）；已添加 Pass 43 证据报告。要求 B1–B7 后：生产发布构建/签名/载荷验证与最终发布树门槛。 |

### Pass 43 缺陷与更正

1. 未发现 Manager 生产缺陷；Pass 43 未改生产或仓库测试代码。一次性夹具仅在 `build/app/reports/pass43-device-acceptance/`。
2. 仅夹具预编译修正：因 `ShortcutInfo` 图标 getter 非公开，移除图标检索断言；改为记录/断言自定义 PNG 与回退输入。启动器侧图标渲染仍属主机/启动器覆盖。
3. 首次安装因手机关闭 ADB 失败；USB 重连后两个隔离 APK 安装成功，7 个方法全通过。仅为捕获 4 个合成项注册时的 `dumpsys shortcut` 重跑快捷方式方法一次。
4. 物理 TalkBack 仍不可用（`com.samsung.android.accessibility.talkback` 未出现在 user 0，`accessibility_enabled=0`），设备无安全锁（`locksettings get-disabled=true`）；未更改凭据。不声称 TalkBack 或真实凭据/生物识别通过。
5. 清理已验证：仅剩 `com.phantomsu.app`，versionCode 74 与安装时间不变；`/sdcard/Android/data/com.phantomsu.acceptance` 不存在；设备设置不变；Windows/WSL 临时副本与端口扫描助手已删除；Pass 42 证据保留。

## Pass 42 最终真机验收更新（已被 Pass 43 取代；证据保留）

**决定：封闭 Alpha 仍受阻 — 仅限内部候选版本。** Pass 42 在连接的 SM-G986U1 上使用隔离、非特权的 `com.phantomsu.acceptance`（v75 及 `com.phantomsu.acceptance.test` 测试包）完成授权真机检查；已安装的 `com.phantomsu.app` build 74 缺少准备测试宿主所需的快捷方式元数据，因此未在正式包上运行。正式应用未被重装、卸载、升级或修改：versionCode 74、`firstInstallTime` 2026-12-19 23:03:41、`lastUpdateTime` 2026-12-23 21:41:36 不变，base APK 字节一致（SHA-256 `cb8d5023…93bd`）。全部隔离包、设备临时文件、测试备份和注入日志已删除；设备设置已恢复（font_scale 1.3、自动旋转 1、旋转 0、无障碍 CircleToSearch 服务且 accessibility 关闭、亮度 117）；未更改凭据或正式数据。

**更正的签名事实（只读）。** 只读拉取正式包 base APK 并用 `apksigner` 验证：证书 SHA-256 `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae`，`CN=Android Debug`，RSA 2048，v2 true / v1、v3 false，与本地 debug74、release74（调试签名）、androidTest75 及隔离 APK 一致。Pass 41 的 `77de8d0`/`63a805c9` 是 dumpsys 字符串，不是证书前缀摘要；本文件和 `pass42-certificate-facts.json` 更正该解释。**已安装调试构建及本地 debug/test 产物的签名连续性已建立**；生产发布签名凭据仍不存在，本地 release 产物均为调试签名且仅 v2。

**Pass 42 发现并解决的问题。** (1) 准备方法 `blockedUpdateReviewCannotConfirmAndAnnouncesError` 首次在设备失败：测试选择器只按文本 `Installation blocked` 查找单节点，但对话框同时有标题标签和带错误语义的状态行；测试改为选择同时具有 `SemanticsProperties.Error` 的节点，随后七个准备方法全通过。这是 `app/src/androidTest/kotlin/com/srm/manager/ui/ManagerAcceptanceInstrumentedTest.kt` 的仅测试修正，未改 Manager 生产代码。(2) 临时限时警告物理夹具最初在旋转时丢失测试 Compose 内容；最终夹具复用 MainActivity 的 ComposeView 与原生 `configChanges` 路径，三个物理方法全通过。该夹具仅在 `build/app/reports/pass42-device-acceptance/` 作为证据，不是生产代码。(3) 三星 TalkBack 对 user 0 为 installed=false，无法在不改用户包状态的前提下启用；安全设置尝试被 Android 回退并已精确恢复无障碍设置，不声称通过 TalkBack。

### Pass 42 根因证据（主机、物理夹具与未完成生产要求分开）

- **主机（Pass 42 全新）：** 首次门槛在 `:app:testDebugUnitTest` 中因 `Gradle build daemon disappeared unexpectedly` 失败（8 GB WSL 可能内存压力）并留下孤儿测试 worker，日志保存为 `host-gate-attempt1-daemon-crash.log`。终止 worker 后改用 `:app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin :app:compileDebugAndroidTestKotlin --rerun-tasks --console=plain --no-daemon --max-workers=1` 重跑：**BUILD SUCCESSFUL，19 分 41 秒**，退出 0；**77 个套件共 512 个 JVM/Robolectric 测试，0 失败/错误/跳过**，96 个必需方法各一次；lint **0 错误 / 70 警告 / 9 提示（79 个问题）**；`tools/test_report_check.py` 20 项和 `tools/test_physical_ui_tests.py` 5 项通过（物理运行器在 WSL 中运行；Windows Python 因假 `adb` 缺少 POSIX 执行位失败）；当前与 `--profile pass34` 报告检查通过。证据：`build/app/reports/pass42-device-acceptance/host-gate.log`、`pass42-host-summary.json`、`pass42-host-archive-summary.json`。
- **物理夹具结果（连接的 SM-G986U1，Android 13/API 33，隔离 v74→v75 配对）：** 测试选择器修正后七个惰性埋点方法全通过；冷启动 1206 ms、热启动 58 ms、标签导航、Back、旋转、进程终止/重建、静态快捷方式（Superuser/Modules/Settings）、2.0 字体与中英文显示、DocumentsUI 导出/导入、仅外观与仅管理器设置的偏好文件校验、注入中断日志后的恢复提示与清理、三项限时警告物理方法均通过。证据：`build/app/reports/pass42-device-acceptance/`（`pass42-device-evidence.json`、埋点日志、截图、UI dump、偏好文件及升级快照）。
- **恢复/安全夹具：** 当前树全新夹具失败 33/19、54/33、39/17、26/13；既有 module_install 15 用例与 soft_reboot 70 检查通过；仅在一次性补丁副本中 33/0、57/0、39/0、26/0（共 155 项恢复检查）及既有 15 用例/70 检查通过。生产特权文件未变，补丁**未应用**。审计证据哈希未变，归因仍未解决。证据：`build/app/reports/pass42-device-acceptance/recovery-fixtures/summary.txt`。
- **未完成的生产要求：** 生产发布签名及 v2/v3；兼容发布产物对正式 `com.phantomsu.app` 的保留数据升级；限时警告所有者决定与生产接线（B3）；B4 特权补丁批准、native 重建与设备检查；B5 设备 GID 迁移；B6 独立归因或残余风险接受；真实凭据/生物识别取消（设备无安全锁，未更改凭据；锁门无凭据路径与内容隐藏仅通过埋点夹具验证）；物理 TalkBack（包不可用）；合成更新实际下载/取消/冲突/临时清理；One UI Home 动态模块快捷方式固定/容量/自定义图标；特权 Provider/设备检查。

### Pass 42 发布就绪矩阵（当前）

状态含义：**通过（主机）** 仅自动主机；**通过（物理夹具）** 在连接设备上用隔离非特权应用与合成数据观察；**部分** 已有部分结果但仍有生产或设备要求；**受阻** 发布门未关闭；**可选** 封闭 Alpha 不要求。

| 领域 | 主机结果 | 物理夹具结果 | 未完成的生产要求 | 状态 |
| --- | --- | --- | --- | --- |
| 主机测试、lint 和编译门槛 | Pass 42 全新门槛在首次守护进程崩溃后以 `--no-daemon --max-workers=1` 重跑通过（19 分 41 秒）：512 测试 / 77 套件（0 失败/错误/跳过）、96 必需方法各一次、lint 0/70/9、release + androidTest Kotlin 编译、报告检查、Python 20 + 5（WSL）。 | 不适用。 | B1–B7 后最终发布树重跑完整门槛。 | **通过（主机）** |
| Manager 导航与启动器 | launcher 5、Navigation 2、SoftRebootReview 2 等主机通过。 | 隔离应用冷/热启动、标签、Back、旋转、进程终止/重建通过；静态快捷方式打开精确页面。 | 真实凭据/生物识别取消、One UI Home 长按观察、正式产物运行。 | **部分（物理）** |
| Manager 快捷方式 | 快捷方式计划 4、服务 5、对话框测试主机通过。 | 三个静态快捷方式已注册并打开精确页面；两项惰性对话框埋点通过。 | 动态模块快捷方式合成清单、固定、自定义图标/回退、启动器容量与用户固定项。 | **部分（物理）** |
| 无障碍与大字体 | 2.0 字体中英文与语义用例主机通过。 | 2.0 字体与中英文在设备显示；标题/错误语义经埋点通过。 | 物理 TalkBack 标签/焦点/播报（三星 TalkBack 对 user 0 installed=false）；触控目标与横屏 TalkBack 审查。 | **部分（物理）** |
| 更新审阅 | ModuleUpdateReviewTest 11、ModuleUpdateTest 8 及取消/过期/重复/临时清理主机通过。 | 惰性大字体确认/取消及阻止审阅错误方法设备通过。 | 连接服务后的实际合成远程下载、取消/冲突/过期/临时清理；其余目前仅主机覆盖。 | **部分（物理）** |
| 设置恢复与文档提供器 | BackupScreen 21、Lifecycle 2、Recovery 12、Storage 4、ManagerRecoveryProviderUiTest 7 通过。 | 真实 DocumentsUI 导出/导入；偏好文件验证仅外观与仅管理器恢复；注入中断日志恢复一次并显示提示、清理；进程终止/重建恢复设置页。 | 真实恢复中进程终止与正式产物运行。 | **部分（物理）** |
| 限时风险警告（P2） | Tracker 12、Compose 12、生命周期 2 通过；保留 5,000 ms 基线。 | 临时对话框 3/3 物理方法通过：0:05→0:03、过期、无确认控件、冲突截止时间迟到确认关闭、延迟最终结果、后台/旋转、不可用状态。 | 生产 UI 仍未接线；B3 所有者五项决定与生产契约；实际投递与 CLI/物理音量键测量未做。 | **部分（物理临时）** |
| 签名连续性与生产签名 | 只读确认正式 build 74 证书 `c5228023…70b8ae` 与本地 debug/test 产物一致；无生产密钥/凭据。 | 只读设备证书比较确认已安装调试构建连续性。 | 所有者提供匹配已完成证书或获批 v3 谱系的生产签名材料；构建验证 v2+v3 且 versionCode > 74 的发布 APK。 | **部分 — B1** |
| 保留数据的升级 | 隔离 v74→v75 升级通过；firstInstallTime 不变、lastUpdateTime 更新、合成数据快照一致、未重播引导。 | 设备上隔离 `com.phantomsu.acceptance` v74→v75 用合成数据验证。 | 兼容生产签名 APK 覆盖正式 `com.phantomsu.app` build 74，保留数据/设置，不得卸载/清除。 | **部分 — B2** |
| Provider 恢复与回滚 | 当前树夹具失败 33/19、39/17；既有 15 用例/70 检查通过；一次性补丁副本 155/155 通过。 | 未在设备运行；特权生产改动待审。 | 批准补丁、重建 native `srm`、设备合成模块观察并保留授权/策略。 | **受阻 — B4 部分** |
| 目录权限迁移 | 既有 boot-hook 夹具 case 14 通过（0737→0770，内容/嵌套模式保留）；GID 2000 未验证。 | 未在设备运行。 | 所有者批准的保留数据设备迁移及前后模式/GID/访问/内容哈希。 | **受阻 — B5 部分** |
| 历史审计归因 | 只读审查完成；原始哈希 `ba101f8a…`/`22ea0e29…` 未变，证据 diff 为空；归因未解决。 | 无新的独立证据。 | 独立可信归因证据或所有者明确接受残余风险；保留原件。 | **受阻 — B6** |
| 真机验收（B7） | 7 个准备方法编译通过，运行器 Python 5 通过，主机套件通过。 | 7/7 准备方法经仅测试修正后通过；手动检查和 3/3 物理限时警告方法通过；隔离 v74→v75 通过。 | 凭据/生物识别取消、TalkBack、实际更新审阅、动态启动器快捷方式、特权 Provider/迁移和正式产物仍未完成。 | **部分 — B7** |
| 最终发布构建与检查 | 当前树全新主机门槛和报告检查通过。 | 仅隔离合成升级。 | 兼容 versionCode/签名的发布产物、载荷验证、B1–B7 后完整门槛。 | **部分 — B8** |

### Pass 42 阻塞项分类（B1–B8）

| ID | 状态 | 最新证据与剩余门槛 |
| --- | --- | --- |
| B1 | **部分解决** | 只读拉取正式 APK 建立调试证书连续性（base `cb8d5023…93bd`、证书 `c5228023…70b8ae`）与所有本地 debug/test 产物一致；无生产签名凭据/密钥库，本地 release74 为调试签名仅 v2。要求生产签名材料匹配已安装证书或获批 v3 谱系，验证 v2+v3 与 versionCode > 已安装构建。 |
| B2 | **部分解决** | 隔离 `com.phantomsu.acceptance` v74→v75 合成数据升级通过；正式 `com.phantomsu.app` 仍为 build 74 且未改动。要求批准 `adb install -r` 使用兼容生产发布产物，验证数据/设置存活与全新安装。 |
| B3 | **部分解决** | 临时跟踪器/对话框已用惰性事件与假时钟在设备按 5,000 ms 基线物理验证，3/3 方法通过；生产 UI 仍未接线，五项所有者决定未记录。要求所有者决定并实现生产契约，或明确收窄为仅最终结果范围；1,000 ms 宽限未经单独批准不得进入生产。 |
| B4 | **部分解决** | 当前树夹具 33/19、54/33、39/17、26/13 失败；一次性补丁副本 155/155 通过加既有 15 用例/70 检查；特权生产文件未变且补丁未应用（`git diff` 为空）。要求批准、应用补丁、重建 native、设备合成模块验证并保留授权/策略。 |
| B5 | **部分解决** | 既有 boot-hook case 14 通过 0737→0770 保留哈希/嵌套模式；GID 2000 与设备迁移仍未验证。要求所有者批准的设备迁移含前后模式/组/访问/哈希。 |
| B6 | **未解决** | 只读审计证据审查完成，原始哈希未变；第 8318 行归因仍未解决（Unix socket 内核对端 PID；Manager 网关记录相同 `via=root-delegation`）。要求独立可信证据或所有者明确接受残余风险；保留原件。 |
| B7 | **部分解决** | 隔离应用完成 7/7 埋点、冷/热/导航/Back/旋转/进程重建、静态快捷方式、2.0 字体、中英文、DocumentsUI 导出/导入、选择性恢复、注入中断恢复、3/3 物理限时警告与隔离升级。未完成：真实凭据/生物识别取消（无安全锁且不更改）、物理 TalkBack（user 0 installed=false）、实际更新下载/冲突/清理、One UI Home 动态模块快捷方式、正式产物及特权 Provider/迁移。 |
| B8 | **部分解决** | Pass 42 全新主机门槛（512 测试/77 套件、96 必需方法、lint 0/70/9、release+androidTest 编译、报告检查、Python 20+5）与证据报告已更新。要求 B1–B7 后：生产发布构建/签名/载荷验证与最终发布树门槛。 |

### Pass 42 缺陷与更正

1. `ManagerAcceptanceInstrumentedTest.blockedUpdateReviewCannotConfirmAndAnnouncesError` 首次失败因文本选择器匹配两个节点（`Installation blocked` 标签与带错误语义状态行）；测试选择器改为要求 `SemanticsProperties.Error`，七个准备方法全通过。未改生产 Manager 代码。
2. 临时警告夹具最初在旋转时丢失 Compose 内容，因通用测试 Activity 被重建；最终夹具复用 MainActivity 的 ComposeView，由 manifest `configChanges` 处理旋转。仅夹具变更；三项方法全通过；失败尝试日志 `attempt*-failed-...txt` 保留供审计。
3. TalkBack 因 `com.samsung.android.accessibility.talkback` 对 user 0 installed=false 无法物理启用；安全设置尝试被 Android 回退，已恢复全部无障碍设置，不声称 TalkBack 通过。
4. 未修改特权生产文件、签名凭据或正式应用数据；`docs/development/pass40-reliability-fix-proposal.patch` 仍可干净应用且保持未应用。
5. 主机门槛首次在 `:app:testDebugUnitTest` 中因 `Gradle build daemon disappeared unexpectedly` 失败（已终止孤儿测试 worker）；第二次使用 `--no-daemon --max-workers=1` 在 19 分 41 秒内通过。只有第二次计为通过证据；首次日志保留。`tools/test_physical_ui_tests.py` 需要 WSL Python（假 `adb` 的 POSIX 执行位）；Windows Python 的 5 项失败属环境原因，不计入结果。

**Pass 41 历史快照（真机前；已被 Pass 42 取代 — 其中 `77de8d0`/`63a805c9` 是 dumpsys 字符串，并非证书前缀）：** 封闭 Alpha 仍为**受阻 — 仅限内部候选版本**。最新主机门槛通过：**77 个套件共 512 个 JVM/Robolectric 测试（0 失败/错误/跳过）**，96 个必需方法各一次，`:app:lintDebug` **0 错误 / 70 警告 / 9 提示（79 个问题）**（此前 62/9；新增 8 条均为未改动构建依赖的 `GradleDependency` 提示，无新增源码警告），`:app:compileReleaseKotlin`、`:app:compileDebugAndroidTestKotlin`、当前与 pass-34 报告检查、`tools/test_report_check.py`（20 个测试）及 `tools/test_physical_ui_tests.py`（5 个测试）均通过。已应用并测试仅限 Manager 的可靠性修复；P0 中断夹具仅在一次性补丁副本中通过；特权补丁**未应用**（`git diff -- srm/tools/module_install.sh srm/src/soft_reboot.c` 为空）。未改动凭据、签名、设备或数据。详情：`build/app/reports/pass41-final-acceptance-summary.json`、`pass41-host-summary.json`、`pass41-host-archive-summary.json`。

Pass 39 仅增加验收文档与审阅材料。Pass 41 增加仅 Manager 可靠性修复/测试及隔离中断恢复夹具；特权 `srm` 生产文件保持不变，等待单独批准。工作树仍在 `Release-Candidate` 上未提交，HEAD 为 `9261009823d5f79ddfe877715ebc650153a78fa3`，保留所有既有本地改动。主机检查是必要条件但非充分条件；所有真实阻塞项关闭前候选保持内部状态。

## Pass 41 历史决定摘要（已被上方 Pass 42 取代）

- **主机证据（Pass 41 最新）：通过。** 77 个套件共 512 个 JVM/Robolectric 测试，0 失败/错误/跳过（Pass 39 记录为 506/77；Pass 40 增加 3 个恢复测试，Pass 41 增加 3 个 Manager 测试）；96 个必需方法各出现一次；完整门槛 `:app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin :app:compileDebugAndroidTestKotlin` 在 8 分 35 秒内通过；lint 0 错误 / 70 警告 / 9 提示（79 个问题；此前 62/9，仅新增 8 条 `GradleDependency` 提示）；当前与 `--profile pass34` 报告检查通过；`tools/test_report_check.py` 20 个测试、`tools/test_physical_ui_tests.py` 5 个测试通过。
- **封闭 Alpha 就绪状态：受阻。** B1–B8 均未完全解决：B4、B5、B8 部分解决；B1、B2、B3、B6、B7 仍未解决。
- **限时警告仍为临时草案。** 模拟测试保留 5,000 毫秒等待开始基线；`RiskPromptTrackerTest`（12）新验证冲突的较早截止时间不会把迟到确认计为按时。可选的 1,000 毫秒渲染宽限只作为单独模拟存在。生产行为未变，也未记录任何设计批准。
- **未改动凭据或数据。** 未创建、替换或删除任何签名密钥或密钥库。未清除或改动用户数据、应用数据、模块、授权或策略。未执行手机命令、安装或发布。
- **审阅材料：** 完整设计文档、Manager 差异和脱敏验证报告见[审阅包](#owner-review-package)以及 `build/app/reports/pass39-review/REVIEW_PACKAGE.md`。

<a id="owner-review-package"></a>
## 所有者审阅包

| 材料 | 位置 | 范围 |
| --- | --- | --- |
| 待批准设计文档（英文） | [`docs/development/pass37-risk-status-design.md`](pass37-risk-status-design.md) | 五项引用的所有者决定、替代方案、建议、后果与确切批准；时序表；四条证据行；生产契约尚未实现。 |
| 待批准设计文档（中文） | [`docs/development/pass37-risk-status-design_ZH.md`](pass37-risk-status-design_ZH.md) | 包含相同五项引用决定与边界的配套中文文档。 |
| Manager 差异 | `build/app/reports/pass39-review/manager-diff.patch` | 相对 HEAD 的已跟踪与新增 Manager 应用、资源、Manifest 和测试文件统一差异。 |
| 完整工作树差异 | `build/app/reports/pass39-review/working-tree.patch` | 相对 HEAD 的全部已跟踪与新增路径，包括文档和报告工具。 |
| 证书元数据（只读） | `build/app/reports/pass39-certificate-metadata.json` | 由 `apksigner` 提取的完整本地 APK 证书/签名方案元数据、签名配置、已记录前缀与连续性缺口；未打开密钥库。 |
| 审计归因调查 | `build/app/reports/pass39-audit-attribution.json` | 对第 8318 行的只读源码/证据分析、原始证据哈希、原始捕获缺口及未解决归因。 |
| 脱敏主机报告（当前） | `build/app/reports/pass38-summary.json` | 506 测试 / 77 套件 / 96 必需方法、lint 计数，不含凭据或本地路径。 |
| 脱敏主机报告（pass-34 子集） | `build/app/reports/pass38-archive-summary.json` | 同一运行按 `--profile pass34` 检查。 |
| 脱敏 Pass 39 发布报告 | `build/app/reports/pass39-release-acceptance-summary.json` | 主机证据、夹具验证、签名/升级事实、阻塞项清单和可选对等增强清单。 |
| 审阅索引 | `build/app/reports/pass39-review/REVIEW_PACKAGE.md` | 本次快照的文件清单、大小、SHA-256 摘要与脱敏声明。 |

这些报告的脱敏规则：不含密钥库密码、密钥、令牌、设备序列号、用户账户数据、绝对工作站路径或未脱敏设备日志。本地 APK 证书元数据（公开证书摘要）为连续性比对完整记录；手机已安装和 CI 的证书因本地没有完整元数据而只保留前缀；完整已安装指纹保存在所有者控制的发布记录中。

## Pass 41 历史发布就绪矩阵（已被上方 Pass 42 矩阵取代）

以下历史行仅供审计，不能作为当前状态；其中将 `77de8d0`/`63a805c9` 当作证书前缀的内容以 Pass 42 更正事实为准。

状态含义：**通过（主机）** 仅表示自动化主机检查；**受阻** 表示不允许发布封闭 Alpha；**可选** 表示封闭 Alpha 不要求。

| 领域 | 支持证据 | 封闭 Alpha 要求 | 状态 |
| --- | --- | --- | --- |
| 主机测试、lint 和编译门槛 | Pass 41 最新门槛 8 分 35 秒通过：512 测试 / 77 套件（0 失败/错误/跳过），96 必需方法一次，lint 0 错误 / 70 警告 / 9 提示（79 个问题；此前 62/9，仅新增 8 条 `GradleDependency` 提示），`:app:compileReleaseKotlin`、`:app:compileDebugAndroidTestKotlin`、当前和 pass-34 报告检查、`tools/test_report_check.py` 20 个测试、`tools/test_physical_ui_tests.py` 5 个测试均通过。 | 在最终发布树和任何获批契约改动后重跑完整门槛（包括 lint）；保持必需方法完整。 | **通过（主机）** |
| Manager 导航与启动器 | `MainActivityLauncherTest`（5）、`LauncherNavigationTest`（2）、`SoftRebootReviewTest`（2）在 API 33 Robolectric 上通过，使用假锁屏、假 Activity 生命周期和仅页面导航。未使用真机或真实凭据。 | 在获批设备上观察 One UI Home、真实取消/解锁凭据、冷/热启动、`onNewIntent`、Back、旋转、进程丢失和电源菜单审阅。 | **受阻**（真机） |
| Manager 快捷方式 | `DynamicShortcutPlanTest`（4）、`DynamicShortcutServiceTest`（5）使用隔离启动器容量/服务夹具、假模块、用户固定项保留和陈旧图标门控通过。 | 在 One UI Home 上观察静态快捷方式、动态 WebUI 快捷方式、自定义图标/回退、启动器限制、退役和用户固定项。 | **受阻**（真机） |
| 无障碍与大字体 | 2.0 字体英/中文用例和语义检查在 `RiskStatusPromptComposeTest`（2 个大字体）、`ManagerRecoveryProviderUiTest`（4 个大字体）、`ManagerLockGateTest`（2 个大字体）和 `BackupScreenTest`（2 个大字体）中通过；对存在的标题/错误/live-region 语义做了断言。未观察 TalkBack。 | 在获批设备上验证英文和中文 TalkBack 标签、焦点顺序、错误和操作，2.0 字体、两个方向，以及触控目标和裁剪。 | **受阻**（真机） |
| 更新审阅 | `ModuleUpdateReviewTest`（11）使用 `FakeUpdateClient` 和本地 ZIP 夹具通过：远程来源、未知/相同/更旧版本码、ID/版本码冲突、重试、取消、重建、过期选择、双击、最多一次交接和归档清理。Pass 41 新增加载期间及确认前同版本号 `versionCode` 变更检测：归档丢弃且零交接；`ModuleUpdate.kt` 覆盖调度边界取消清理；`ManagerApp.kt` 在审阅前和单次确认交接前重新验证已安装且启用/未移除的最新详情。最新定向与完整主机运行通过。 | 在获批设备上使用合成模块和目标验证真实更新下载、取消、旋转/进程丢失、冲突/过期情况和清理。 | **受阻**（真机；主机修复通过） |
| 设置恢复 | `ManagerRecoveryProviderUiTest`（7）使用 Robolectric 沙箱日志、假快照和假 Provider 状态通过：一次性恢复、保留先前设置、损坏日志英文/中文文本（2.0 字体）、不自动重试、断开/过期 Provider 文本。`BackupScreenTest`、`BackupScreenLifecycleTest`、`BackupRecoveryTest` 和 `BackupStorageTest` 在主机覆盖日志/回滚/重建。 | 在获批设备上验证恢复期间真实进程中断、真实文档提供器导出/导入、一次性恢复、损坏日志处理和无数据丢失。 | **受阻**（真机） |
| 限时风险警告（P0） | 仅临时跟踪器/对话框：`RiskPromptTrackerTest`（12）、`RiskStatusPromptComposeTest`（12）、`RiskPromptLifecycleTest`（2）。保留 5,000 毫秒基线、半开窗口、已关闭窗口与最终结果分离、无确认控件及保守的不可用/过期/冲突处理；冲突的较早截止时间保持关闭且未确认。UI 未接入生产读取或界面。 | 所有者记录设计文档中的五项决定。要么批准并按 5,000 毫秒基线实现生产契约，要么明确把封闭 Alpha 声明收窄为 Pass 37 仅最终结果行为。可选宽限模型不属于生产行为。 | **受阻**（设计/实现） |
| 签名连续性与生产签名 | Pass 41 最新只读检查：签名环境变量未设置、仓库内无密钥库、`local.properties` 仅有 SDK/NDK 路径；本地 release/debug/androidTest APK 均使用同一调试证书 `c5228023…70b8ae`（RSA 2048，仅 v2）；生产发布签名配置启用 v2/v3。手机 build 74 前缀仍为 `77de8d0…`；CI build 75 调试前缀 `63a805c9…`；本地仍无完整已安装证书。未改动任何凭据。 | 所有者提供或授权证书匹配已安装 build 74 的签名材料，或包含它的获批 v3 轮换谱系。构建并验证 versionCode 大于已安装 build 的发布签名 APK；验证 v2 和 v3，不得替换现有凭据。 | **受阻 — B1 未解决** |
| 保留数据的升级 | 当前没有产物可以更新手机上的 build 74。上次本地 build 74 证书不同且 versionCode 相同。当前工作树没有升级测试。 | 使用 `adb install -r` 将兼容的发布签名产物覆盖安装到现有安装；验证数据和设置存活。不得卸载或清除数据。 | **受阻 — B2 未解决** |
| Provider 恢复与回滚 | `module_install.sh` 在激活失败时删除已安装模块且缺少恢复目录保护；`soft_reboot.c` 在复制 `module.prop.orig` 前删除中止标记并忽略复制失败。最新保留夹具在当前树失败（33 项/19 失败；39 项/17 失败）；新中断夹具失败（54 项/33 失败；26 项/13 失败），既有夹具通过（15 用例；70 检查）。审阅补丁**未应用**；仅在一次性补丁副本中：保留 33/0、39/0，中断 57/0、26/0，既有 15 用例与 70 检查通过。 | 所有者审阅并批准 `pass40-reliability-fix-proposal.patch`、重建 native `srm`，并在获批设备上用合成模块观察且保留授权/策略；随后补充 B4 证据。 | **受阻 — B4 部分解决** |
| 目录权限迁移 | 现有 boot-hook `prepare` 将旧 `0737` 模块目录迁移为 `0770`；隔离夹具 case 14 在当前树通过，保留文件哈希和嵌套模式。GID 2000 归属及设备状态仍未以非特权方式验证。既有 `module_install_test.sh` 15 用例与 `test_soft_reboot` 70 检查最新通过。 | 所有者批准的保留数据迁移，在获批设备上验证前后模式/组/访问和内容哈希；不得删除或重建模块数据。 | **受阻 — B5 部分解决** |
| 历史审计归因 | 只读调查确认第 8318 行（`uid=2000 pid=18265 op=grant ... com.termux via=root-delegation`）记录的是当时 Unix socket 上内核提供的对端客户端 PID，不是 srmd；Manager 网关产生相同的 `via=root-delegation` 行，因此无法区分路径与人类操作者。本地原始 `71-termux-revoke.txt` 不含第 8318 行，该行仅存在于二手引用。最新哈希未变（`ba101f8a…`、`22ea0e29…`）且 `git diff -- rootmgr/evidence` 为空。 | 用独立可信证据解决归因，或取得所有者对该残留发布风险的明确接受。保留原始审计证据。 | **受阻 — B6 未解决** |
| 真机验收 | 准备的埋点保持不变且最新 `:app:compileDebugAndroidTestKotlin` 通过；`tools/test_physical_ui_tests.py` 5 个测试通过。七个惰性方法仍未在真机运行；未执行手机命令、构建/安装 APK 或设备改动。 | 用合成夹具、无数据清除地完成下文获批设备清单，包括锁屏、启动器、快捷方式、无障碍、更新审阅、恢复、Provider/迁移和风险门禁观察。 | **受阻 — B7 未解决** |
| 独立 MetaModule/Customization 界面、独立 Install/Flash 路由 | 本地合并界面覆盖已审阅任务；布局与上游 v3.4.2 不同。 | 封闭 Alpha 不要求。后续比较任务/结果后再处理。 | **可选** |
| 按应用 AppProfile/Template/Custom 分配 | 存在本地模板存储；缺少按应用分配和有效 profile 强制。 | 封闭 Alpha 不要求；内核支持的强制需要单独设计/UAPI。 | **可选** |
| 内核支持 `ksud profile` 强制、实时 `ksud sepolicy`、`ksud feature` | 在此目标上明确不支持；需要内核 UAPI 或钩子。 | 封闭 Alpha 不要求。 | **可选** |
| Android 用户 1+ 与工作资料 | 明确不支持；后端拒绝 `userId != 0`。 | 封闭 Alpha 不要求。 | **可选** |
| 可选 1,000 毫秒渲染宽限 | 仅单独模拟；最大总等待 6,000 毫秒；无首帧不增加宽限；渲染确认绝不算同意。 | 封闭 Alpha 不要求。以后选择时需单独批准。 | **可选** |

## Pass 41 历史发布阻塞项（已被上方 Pass 42 B1–B8 表取代）

以下是封闭 Alpha 的唯一阻塞项。**均未完全解决。** 每项关闭前，候选版本不得离开内部状态。

| ID | 阻塞项 | 分类 | 最新证据与剩余门槛 |
| --- | --- | --- | --- |
| B1 | 签名连续性与生产签名 | **未解决** | 最新只读检查：签名环境变量未设置、无密钥库、`local.properties` 仅有 SDK/NDK 路径；本地 release/debug/androidTest APK 均使用调试证书 `c5228023…70b8ae`，仅 v2；生产配置启用 v2/v3；手机 build 74 前缀 `77de8d0…` 与 CI build 75 前缀 `63a805c9…` 不同。要求：所有者提供/授权具备证书连续性或获批 v3 轮换谱系的签名材料、完整已安装证书指纹、验证 v2/v3、versionCode 大于已安装 build，不得替换凭据。 |
| B2 | 保留数据的升级 | **未解决** | 没有兼容的发布签名产物；本地 build 74 为调试签名且版本码相同，不能更新手机。要求：获批 `adb install -r` 使用兼容签名者，数据/设置存活，并做全新安装检查；不得卸载或清除数据。 |
| B3 | 限时警告决定与范围 | **未解决** | 仅临时跟踪器/对话框（`RiskPromptTracker` 12、Compose 12、生命周期 2）；保留 5,000 毫秒基线；冲突截止时间保持迟到确认关闭且未确认；不可用/过期/冲突处理保守；UI 未接入。要求：所有者记录五项决定并以 5,000 毫秒基线实现生产版本，或明确把封闭 Alpha 声明收窄为仅最终结果行为；可选 1,000 毫秒宽限未经单独批准不得进入生产。 |
| B4 | Provider 元数据恢复与回滚 | **部分解决** | 已复现缺陷：当前树保留可靠性夹具失败 33/19、恢复夹具 39/17，新中断模块 54/33、元数据 26/13；既有夹具通过 15 用例/70 检查。仅在一次性补丁副本：保留 33/0、39/0，中断 57/0、26/0，既有 15 用例和 70 检查通过。提案已定稿待审（`docs/development/pass40-reliability-fix-proposal.md`）；特权文件未变（`git diff` 为空）。要求：所有者批准、应用补丁、重建 native `srm`，并在获批设备上用合成模块观察且保留授权/策略。 |
| B5 | 目录权限迁移 | **部分解决** | 现有 boot-hook `prepare` 将旧 `0737` 模块目录修复为 `0770`；隔离夹具 case 14 在当前树通过，保留内容哈希和嵌套模式。GID 2000 归属仍未以非特权方式验证；未运行设备迁移。要求：所有者批准的保留数据设备迁移，含前后模式/组/访问和内容哈希，不得删除/重建。 |
| B6 | 历史审计归因 | **未解决** | 源码审查：第 8318 行 PID 18265 是内核 `SO_PEERCRED` 客户端进程；Manager 与其他 uid-2000 网关路径均记录相同 `via=root-delegation`；本地原始捕获缺第 8318 行；人类操作者未知。最新哈希未变（`ba101f8a…`、`22ea0e29…`），证据 diff 为空。要求：独立可信归因证据或所有者明确接受残留风险；保留原始证据。 |
| B7 | 获批设备真机验收 | **未解决** | 准备的埋点未变且最新 `:app:compileDebugAndroidTestKotlin` 通过；运行器测试 5/5；七个惰性方法仅准备未运行。未执行手机命令、APK 安装或设备改动。要求：用合成夹具、无数据清除地完成获批设备清单（锁屏凭据、One UI Home、快捷方式、TalkBack/2.0 字体、文档提供器/恢复、更新审阅、旋转/进程丢失、Provider/迁移和风险门禁）。 |
| B8 | 最终候选构建与最终检查 | **部分解决** | 最新工作树主机门槛通过（512 测试/77 套件、96 必需方法、lint 0 错误/70 警告/9 提示、release + androidTest Kotlin 编译、报告检查、Python 20 + 5）并更新脱敏报告。要求 B1–B7 后：构建兼容版本码的发布签名产物，验证包名/版本/签名者/v2+v3/载荷哈希，在发布树重跑完整主机/lint 门槛并更新报告/矩阵。 |

</details>

## 签名与升级兼容性要求

以下为签名与升级审阅时的历史记录。

| 项目 | 记录的值或状态 |
| --- | --- |
| 应用身份 | `applicationId` `com.phantomsu.app`；命名空间 `com.ghostlock.app`；minSdk 31，targetSdk 37；仅 arm64-v8a；versionName `0.1`。 |
| 版本码 | `git rev-list --count HEAD`；HEAD `9261009` 计数为 **75**。手机已安装 build 为 versionCode **74**。Pass 42 构建隔离 v75（调试证书 `c5228023…70b8ae`）；此前 CI `63a805c9` 是 dumpsys 值，不是经验证书摘要。 |
| 手机已安装 build 74 | `com.phantomsu.app`，versionCode 74，base APK SHA-256 `cb8d50234bd05cc05e757e90f1e8da83551f319ed8463f05c10320aac32993bd`（与本地 debug74 字节一致），证书 SHA-256 `c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae`，CN=Android Debug，RSA 2048，v2 true / v3 false。 |
| 上次本地 APK | `build/app/outputs/apk/release/PhantomSU-v0.1(74)-arm64-v8a-release.apk`（4,484,140 字节；SHA-256 `d463e0e5…e5ea557`）由 `CN=Android Debug`（RSA 2048）调试签名，证书 SHA-256 `c5228023…70b8ae`，单一签名者。`apksigner` 验证 v2 true，v1/v3 false。使用调试签名配置和 versionCode 74；未安装、非生产签名，不能更新手机 build 74。 |
| 本地证书元数据 | Pass 39 元数据已被 Pass 42 `build/app/reports/pass42-device-acceptance/pass42-certificate-facts.json` 取代：正式 base APK 与全部本地 debug/test 产物共享完整证书 SHA-256 `c5228023…70b8ae`；本地 release 产物为调试签名仅 v2。生产发布签名块启用 v2 和 v3，但无生产密钥库/凭据。Pass 39 的 `77de8d0`/`63a805c9` 前缀解释错误（dumpsys 字符串），其“本地无完整已安装证书”陈述也已更正。 |
| 签名配置 | 已检查的 `local.properties` 和环境没有 `KEYSTORE_PATH`、`KEYSTORE_PASS`、`KEY_ALIAS`、`KEY_PASSWORD`。未创建或改动任何签名密钥。发布打包受 `validateReleaseSigning` 保护。 |

要求：

- **R1 — 身份。** 升级路径保持 `applicationId` `com.phantomsu.app`、命名空间 `com.ghostlock.app`、minSdk/targetSdk 和 arm64-v8a 打包不变。更改应用 ID 就是另一个应用，不会保留数据。
- **R2 — 版本码。** 发布构建的 versionCode 必须严格大于已安装 build 74，并大于任何先前已安装的 alpha/测试 build。记录构建时的精确 `git rev-list --count HEAD`。不得复用 versionCode 74；不得降级。
- **R3 — 签名者连续性。** 发布证书必须匹配已安装 build 74 证书，或使用包含它的 APK Signature Scheme v3 轮换谱系。Pass 42 只读拉取正式 base APK 取得完整已安装证书 SHA-256：`c52280233413f380159fb7ab6dcd76bad1336e94e5d3163fee6c28bdbc70b8ae`，与本地 debug74 及所有本地 debug/test APK 一致；已安装调试构建的连续性已建立。匹配此证书或获批 v3 轮换谱系的生产发布签名凭据仍缺失。无关的新密钥不能更新已安装应用，不得作为兼容密钥呈现。
- **R4 — 签名与载荷验证。** 发布签名启用 v2 和 v3。验证两种方案和单一预期签名者。现有本地调试签名 APK 仅含 v2，因此生产发布必须验证 v2 true 且 v3 true。任何应用内更新路径使用规范发布资产名称 `PhantomSU-arm64-v8a-release.apk`。按 `srm/prebuilt/android/SHA256SUMS` 验证打包 SRM 载荷哈希。
- **R5 — 数据保留。** 仅在获批目标或获批克隆上使用 `adb install -r`。绝不卸载应用或清除应用数据。验证 `firstInstallTime` 不变、`lastUpdateTime` 改变、引导完成状态保留，外观/语言/Manager 设置、仓库来源、模板、备份日志和现有备份 schema 1 数据仍存在。除非获批测试计划另有说明，授权、策略、模块和审计日志保持不变。
- **R6 — 应用内更新门禁。** 提供的 APK 必须在安装器交接前通过现有包名、versionCode、签名证书和 SHA-256 检查。拒绝相同或更低 versionCode 及签名者不匹配。调试和测试产物绝不可作为发布更新提供。
- **R7 — 凭据处理。** 不得替换、删除或重新生成现有密钥库或凭据。仅通过获批私密路径（`local.properties` 或 CI 密钥）提供签名值。不得打印、提交或写入报告、诊断或备份。
- **R8 — 升级证据。** 在所有者发布记录中记录：产物 SHA-256、完整证书 SHA-256、versionCode/versionName、安装命令结果、前后 `firstInstallTime` 和 `lastUpdateTime`、数据存活观察及任何失败。脱敏报告只保留证书前缀，不含个人数据。

保留数据的升级验收步骤（Pass 42 已在 `com.phantomsu.acceptance` 完成隔离合成 v74→v75 升级：firstInstallTime 保留、数据快照一致、未重播引导；正式 `com.phantomsu.app` 的以下步骤仍未运行）：

1. 记录当前已安装 versionCode、完整签名证书指纹、首次/最后安装时间和要保留的合成数据（设置、日志、仓库来源、模板、策略/模块状态）。
2. 按 R1–R4 用兼容签名和 versionCode 构建发布产物；验证签名和载荷。
3. 在获批目标上使用 `adb install -r` 安装；不得卸载、`pm clear`、`-d` 或更换应用 ID。
4. 确认应用启动、引导不重复、所有记录数据存在，策略/模块/审计状态与升级前记录一致。
5. 在一次性获批目标上运行全新安装及锁屏/启动器/更新审阅/设置恢复快速检查。
6. 若没有兼容签名者或更高版本的先前 build，停止并保持候选内部。回滚需要同签名者且 versionCode 更高的 build；不支持降级。

## 恢复、迁移、审计归因与真机验收

### 恢复

- **设置恢复：** 主机用例覆盖日志往返、回滚、中断恢复、一次性恢复、Activity 重建、损坏日志和过期预览。**要求：** 在获批设备上用合成备份和真实文档提供器观察恢复/导入期间真实进程中断。确认日志保留、恢复只运行一次、回滚后先前设置存活、损坏日志英文/中文文本准确、失败时不报告成功。保留日志和原始备份；不得清除应用数据。
- **Provider 元数据恢复/回滚：** 已记录手动恢复（恢复 `module.prop.orig` 并在 Zygisk 重启前重建）；自主恢复和 Provider 更新失败回滚仍未完成。**要求：** 用隔离夹具证明 Provider 更新失败后回滚且不改动授权/策略，再在获批设备上用合成模块观察。检查期间不得改动实时授权或策略。
- **Harness/更新失败恢复：** 主机测试覆盖暂存 Harness 回滚和部分更新清理。**要求：** 在真机清单中包含任何失败更新/下载观察；root 会话活动时不得删除 `/data/local/tmp/srm`，也不得清除应用数据。

### 迁移

**B5 已于 2027-01-01 限定范围验收并关闭。** [Pass 14](../../rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass14.md)
记录了六个模式为 `0737` 的目录。Pass 45 随后记录了模块根目录、六个模块目录和配置目录的
模式 `0770`、GID `2000`、访问检查和 279 个文件哈希。这些哈希只反映最终状态。
隔离夹具保留了测试文件。由于缺少同一设备在变更前后的配对哈希，无法确认实际文件内容是否保留。

- **应用/设置数据：** 备份 schema 保持 1。**要求：** R5 的保留数据升级验证现有设置和备份数据在升级后仍可加载；alpha 中不得引入破坏性迁移。升级本身就是应用数据的迁移路径。

### 审计归因

**B6 已于 2027-01-01 依据所有者声明关闭。** 所有者确认，**2026-12-21 03:14:52 UTC**
的 Termux 授权由本人发起并批准，并接受现有证据的局限。
事件时间线
记录了当天 03:20:03 UTC 的撤销，以及 05:51:31 UTC 另行批准的授权。
本次声明仅针对第一次授权。

Pass 45 找回了原始审计条目，更新了先前仅依据引文的判断。原始条目证实了事件的发生。
操作人的归因依据是所有者的声明。日志本身无法独立确认操作人、操作界面或权限是否被使用。
原始证据保持不变。

<details>
<summary>早期评估，已由 Pass 45 的原始记录及所有者声明更新</summary>

- **历史 03:14:52Z Termux 授权：** 原始证据显示 `uid=2000 pid=18265 op=grant decision=allow com.termux via=root-delegation`，没有 Manager 操作 ID 或确认字段。只读调查（`build/app/reports/pass39-audit-attribution.json`）：在事发时使用的 Unix socket 传输上，srmd 从内核 `SO_PEERCRED` 获取 `pr.pid`，所以 18265 是短暂对端客户端进程，不是 srmd（pass 1-3 记录的守护进程 PID 为 20191）。Manager 的 `grant` 路径通过 Shizuku 以 uid 2000 执行 `gateway.sh`，因此与其他 uid-2000 网关路径记录完全相同的 `via=root-delegation` 行；`via=manager-ui` 只用于直接应用 UID 对端，不会标记 Manager 路径。build 37 没有确认日志或操作 ID。`71-termux-revoke.txt`（SHA-256 `ba101f8a…`）不含第 8318 行；该行只出现在二手引用中，审计截图覆盖 02:09-02:16Z，而非 03:14:52Z。原始证据未改动（`71-termux-revoke.txt` SHA-256 `ba101f8a…`，事件记录 `22ea0e29…`；事件目录无 git diff）。人类操作者、意图和路径仍未知；后来撤销不能归因授权。**要求：** 从仍保留的设备记录取得独立可信证据（需所有者授权的只读捕获；不得导出个人数据），或在封闭 Alpha 前记录所有者明确接受此残留发布风险。不得改写或删除审计历史。

</details>

### 真机验收

前提：获批的 SM-G986U1（Android 13 / API 33，用户 0，arm64-v8a）或获批克隆、用于升级的兼容发布签名产物、仅合成夹具，以及明确可逆测试计划。不得卸载现有应用或清除其数据。不得在获批计划之外改动主手机凭据、授权、模块或策略。

所需观察（与主机结果分开记录）：

- **安装与升级：** 兼容发布签名升级保留数据（B2）、一次性获批目标全新安装、包名/版本/签名者检查、拒绝不匹配签名者。
- **锁屏与凭据：** 真实生物识别/凭据解锁、取消提示保持内容隐藏、重新锁定计时、旋转/重建重新锁定、最近任务隐私。
- **启动器与导航：** One UI Home 静态 Superuser/Modules/Settings 快捷方式、冷/热启动、`onNewIntent`、Back、重复投递、取消解锁、旋转、进程丢失；Home 电源菜单链接只打开 Diagnostics 软重启审阅，绝不重启。
- **动态快捷方式：** 带自定义图标/回退的合成模块 WebUI 快捷方式、启动器容量和三个保留静态槽位、陈旧受管项退役、用户固定项保留、忽略陈旧图标回调。
- **无障碍：** 英文和简体中文 TalkBack 标签/焦点/操作/错误、2.0 字体两个方向、触控目标、无裁剪；任何 TalkBack 限制记为发布发现。
- **更新审阅：** 通过远程来源真实下载合成模块、取消、冲突/过期情况、旋转/进程丢失、双击、最多一次交接、临时归档清理。
- **设置恢复：** 真实文档提供器导出/导入、中断恢复/进程丢失并一次性恢复且保留设置、损坏日志错误、失败时不报告成功。
- **诊断与审计：** 仅使用受控文档目标、预览隐私开关、保存文本与预览一致、取消不发送；不得导出实际个人历史。
- **风险反馈（B7）。** 扫描器状态、最终结果、实体按键确认和超时行为仍需真机验证。缺少结果不能视为已批准。
- **恢复（B4）。** 更新失败后能否保留已有数据和访问决定仍待验证。B5 决定仅涉及已观察到的目录权限。

验收规则：只有在获批设备上针对记录的构建 SHA-256 和签名者实际观察到后，才可把真机项标为通过。主机结果、模拟器结果、Activity 重建和假数据绝不能算作真机验收。

## 所有者授权与真机访问对应表

| 项目 | 所有者授权 | 真机访问 | 仅主机或已完成 |
| --- | --- | --- | --- |
| B1 证书连续性与签名材料 | **需要：** 授权使用匹配 build 74 的现有签名材料，或批准包含它的 v3 轮换谱系；仅通过获批私密路径提供签名值。 | 视情况需要：仅当必须从设备读取完整已安装 build 74 证书时；所有者也可从自有记录提供。 | 只读本地证书元数据和签名门禁检查已完成；未打开密钥库。生产构建等待签名材料。 |
| B2 保留数据的升级 | **需要：** 批准在获批目标或克隆上执行 `adb install -r` 及合成数据保留计划。 | **需要：** 兼容发布签名产物覆盖安装 build 74（或获批克隆），并检查数据存活。 | 无；主机无法证明。 |
| B3 风险反馈 | **已决定。** 仅报告最终结果。 | 真机检查仍归 B7。 | 限时警告原型已推迟。 |
| B4 Provider 回滚 | **需要：** 批准合成模块真机检查并保持授权/策略。 | **需要：** 在获批设备上用合成 Provider/模块观察。 | 实现/隔离夹具证明属于主机工作，仍需完成。 |
| B5 目录权限 | **已接受。** 仅限 Pass 45 记录的最终状态。 | 本次决定不涉及新的设备检查。 | 主机夹具无法证明真机数据已保留。 |
| B6 审计归因 | **已关闭。** 所有者确认了第一次授权并接受证据的局限。 | 本次决定不涉及新的设备检查。 | Pass 45 证实了事件的发生。日志无法独立确认操作人。 |
| B7 真机验收 | 可逆的设备测试计划和任何凭据使用均需批准。 | 目标版本的身份验证、无障碍、恢复和风险反馈仍需检查。 | 主机夹具仅覆盖隔离环境中的行为。 |
| B8 最终发布构建与门槛 | **需要：** 与 B1 相同的授权，以生成生产签名产物。 | 构建/主机检查不需要；安装/升级验证属于 B2。 | 发布构建、`apksigner`/载荷验证、`:app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin`、报告检查和报告重新生成属于主机工作。 |

任何检查都不需要替换凭据、重新生成密钥库、卸载应用、清除应用数据、commit、push 或发布。

## 封闭 Alpha 的决定和待验收事项

1. **B3 和 B5 已在限定范围内关闭。** 项目所有者将风险反馈限定为最终结果，并接受已观察到的权限。真机验收和数据保留仍缺少验证。
2. **B1 — 建立签名连续性。** 使用 `build/app/reports/pass39-certificate-metadata.json` 中记录的缺口。所有者提供或授权延续已安装 build 74 证书的签名材料（或获批 v3 轮换谱系），并在所有者记录中确认完整已安装证书 SHA-256。构建 versionCode 大于 74 和任何已安装测试 build 的发布签名 APK，验证 v2/v3 和载荷哈希。不得替换凭据或创建无关的新发布密钥。
3. **B2 — 证明保留数据的升级。** 在获批目标/克隆上使用 `adb install -r` 安装兼容发布产物，确认数据/设置/日志/仓库/模板/策略/模块存活，并在一次性目标上运行全新安装检查。绝不卸载或清除数据。
4. **B4 — Provider 恢复。** 更新中断后，已有数据和访问决定是否保留仍缺少端到端证据。
5. **B6 已依据所有者声明关闭。** 决定仅限于 03:14:52 UTC 的授权。撤销记录和后续另行批准的授权均为独立事件。
6. **B7 — 完成真机验收。** 对发布产物执行上述获批设备观察，包括真实锁屏、启动器、快捷方式、TalkBack/大字体、更新审阅、设置恢复/文档提供器、旋转/进程丢失和风险门禁。每项结果与主机检查分开记录。
7. **B8 — 运行最终发布门槛。** 构建发布产物，验证包名/版本/签名者/签名/载荷，在发布树上重跑 `:app:testDebugUnitTest :app:lintDebug :app:compileReleaseKotlin`（包括一次新的 lint 运行），重新生成脱敏报告，验证报告检查配置并更新本矩阵。只有此后所有者才可把候选移出内部状态。

B1–B8 关闭前，候选保持内部。本次验收审阅不得 commit、push、发布、创建更新发布或安装到主手机。

## Pass 39 验证边界

- 主机验证使用 API 33 Robolectric 和隔离、非特权夹具。导航/快捷方式使用假锁屏和启动器服务；更新审阅使用假下载和本地 ZIP 字节；设置恢复使用沙箱日志和假快照；无障碍使用主机语义和 2.0 字体配置；限时警告测试使用惰性事件源和假时钟。这些都不能证明真实启动器、文档提供器、TalkBack、凭据、进程丢失或设备安装。
- 506 个测试的应用/测试树自通过运行以来未改动。Pass 39 后续只刷新 lint（退出码 0，6 分 29 秒，0 错误 / 62 警告 / 9 提示）、记录证书元数据和审计调查材料并更新报告/文档；未改动应用、测试或 Native 源码。
- 未改动生产状态契约、`srmd`/`ksud` 代码、访问策略、内核或注入代码。临时 `RiskStatusPrompt.kt` 和 `RiskStatusPromptDialog.kt` 仍是未接入的审阅代码。
- Pass 37–39 未改动 Native 代码，因此最新 Native C 结果仍为 pass-36 结果。未组装 pass-39 APK。
- 参见 [KNOWN_ISSUES.md](../../KNOWN_ISSUES.md)、[DEVICE_VALIDATION_CHECKLIST.md](../DEVICE_VALIDATION_CHECKLIST.md)、[PARITY_MATRIX.md](../PARITY_MATRIX.md)、[RECOVERY.md](../../RECOVERY.md)、[SECURITY.md](../../SECURITY.md) 和[事件记录](../../rootmgr/evidence/phantom/psu-rc-2026-12-21/INCIDENT-termux-grant-2026-12-21.md)。
