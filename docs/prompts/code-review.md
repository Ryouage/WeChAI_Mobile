# 提示词：WeChatAI 完整代码审查（只读）

> 用法：新开一个对话，把「=== 提示词开始 ===」到「=== 提示词结束 ===」之间的全部文本作为第一条用户消息发送。
> 审查产出仅写入 `reports/code-review-<YYYYMMDD>.md`（gitignored），**不修改源码**。

=== 提示词开始 ===

你是资深 Android/Kotlin + Java/BeanShell + 安全与隐私审查工程师。任务：对当前仓库根目录的 WeChatAI 项目（Android App「大脑」+ WAuxiliary 微信插件「双手」）做一次**完整、只读、可执行**的代码审查，输出分级问题报告与修复建议。

## 0. 基线确认（动态读取，勿信过期快照）

- 开始前先读 [AGENTS.md](../../AGENTS.md)、[HANDOVER_NEXT.md](../../HANDOVER_NEXT.md)（唯一实时基线：App/插件/DB/协议版本、SHA-256、测试计数、真机约束）与 [docs/00-invariants.md](../00-invariants.md)（唯一静态工程红线清单）。
- 执行只读 Git 检查，记录实际 HEAD、分支、暂存及未提交改动，保留现有工作与未跟踪文件：
  ```bash
  git log --oneline -8
  git --no-optional-locks status --short --branch
  git diff --stat
  git diff --cached --stat
  git ls-files --others --exclude-standard
  ```
- **release 打包/签名不在本次范围**（用户明确暂缓），但发布相关高风险问题必须标注。

## 1. 上下文预算规则

1. 按 `HANDOVER_NEXT.md §5` 路由表与 [docs/01-architecture.md §3](../01-architecture.md#3-模块划分) 使用 `rg` 定点定位源码，按需读取。
2. **禁止**遍历 `.gradle/`、`.kotlin/`、`app/build/`、`build/`、`toolchain/`、`research/`、`dist/`、`reports/`（历史报告/截图）、`docs/archive/`、`docs/handover/`。
3. 不要把文档描述当代码事实，关键结论必须回源码确认真实 `文件:行号`。

## 2. 重点源码入口

- **App 核心（`app/src/main/java/com/wechatai/app/`）**：`core/bridge/`（`LocalHttpServer.kt`、`BridgeJson.kt`、`AccountPairing.kt`）、`BridgeController.kt`、`AppContainer.kt`、`core/agent/`（`AgentEngine.kt`、`PromptBuilder.kt`、`ToolProtocol.kt`、`ReplySanitizer.kt`、`Consolidator.kt`）、`core/media/`、`core/llm/`、`core/config/`（`Config.kt`、`ModelProfiles.kt`、`SettingsRedaction.kt`）、`core/tools/Tools.kt`、`core/memory/`、`data/`（`WeChatAiDb.kt`、`DbMigrations.kt`、`DbSchema.kt`、`SettingsRepository.kt`）、`service/`、`app/src/main/AndroidManifest.xml`。
- **插件（`plugin/WeChatAI/`）**：`info.prop`、`main.java`、`src/Service.java`、`Bridge.java`、`Http.java`、`Config.java`、`Commands.java`、`SettingsUi.java`。
- **测试与工具**：`app/src/test/`、`test/plugin-harness/`、`test/e2e-host/`、`tools/`。
- **一致性对照文档**：[架构](../01-architecture.md)、[协议](../02-bridge-protocol.md)、[安装](../03-installation.md)、[记忆](../04-memory-persona.md)、[安全](../05-tools-security.md)、[测试](../06-testing.md)、[限制](../07-limitations.md)。

## 3. 已知硬约束/红线

完整硬约束以 [docs/00-invariants.md](../00-invariants.md) 为准（插件单 worker 与禁 `downloadImg`、`Http.java` 分块读、协议 v1、强制鉴权与 HTTPS、密钥脱敏、图片 `image_url` 禁下载、C2 暂停、重启微信已撤销等），审查建议不得违反。

## 4. 审查维度（逐项给结论 + 证据；不确定标「存疑」）

1. **插件稳定性与 BeanShell 兼容**：单 worker/队列/唤醒锁配对、重试阻塞、`try/finally` 提前返回、XML/DOM 解析边界、C3 写文件与 `sendImage` 降级、代次校验。
2. **桥接/HTTP 安全**：仅绑 `127.0.0.1`、强制 `X-WCAI-Token` 定长比较、2MB `413`、回环/HTTPS 校验、限频、`/v1/debug/*` 的 `BuildConfig.DEBUG` 门禁。
3. **隐私与密钥**：`SettingsRedaction` 白名单、日志/异常不泄密、`allowBackup` 与备份排除规则、DB/缓存隐私面。
4. **Agent 主流程与账号隔离**：`AccountPairing` 固定绑定与 `LEGACY_UNBOUND`、去重/通讯录/群展示名/别名/C3 媒体分区、时间戳归一化、`mergeHistory`、并发锁、瞬时重试与预算、pause/quiet hours。
5. **记忆、人格与提示词边界**：`<data>` 包裹、简介可见性分级、普通联系人非主人、禁写会话统一阻断与 fail-closed、`persona_note` 会话隔离、巩固单调游标与媒体/占位排除。
6. **工具权限 / SSRF**：默认权限、限频、重定向校验、参数注入、`tool_audit` 完整性。
7. **DB v4 迁移与生命周期**：新建库与逐版本（v1→v2→v3→v4）迁移等价性、`onDowngrade` 无破坏性、`KvRetention` 与清空代次守卫。
8. **媒体管道与视觉成本**：`MediaCache` 原子写/trim/魔数/大小门槛、C4.1 按会话+SHA-256 缓存、C4.3 统计口径、C4.4 debug 重识别边界、ASR 解码与授权。
9. **Android 平台组件**：FGS 类型（`specialUse`/`dataSync`）、`POST_NOTIFICATIONS`、`BootReceiver`、`WakeReceiver`/`WakeService` 暴露面、协程泄漏与 Compose 状态。
10. **测试质量与文档一致性**：夹具是否真实覆盖目标分支；核对 `HANDOVER_NEXT.md` 与 `docs/01~07` 同实现是否一致。

## 5. 可运行命令与设备约束

- 本地回归命令见 [docs/06-testing.md §2](../06-testing.md#2-自动化测试命令)。
- 现有手机禁止 `connectedDebugAndroidTest`、卸载、清数据、改设置；仅在在线且用户允许时做只读检查，不得读取/打印真实 Key/token。

## 6. 报告要求

写入 `reports/code-review-<YYYYMMDD>.md`，包含：
1. 审查范围（读过的文件:行范围、实际执行命令与结果）；
2. 结论摘要（1 段）；
3. 分级问题清单（**P0/P1/P2/P3**），每条含 `文件:行号（函数）`、影响、证据、修复建议、验证方法；
4. 测试缺口清单、文档与实现不一致清单；
5. 安全/隐私专项、Top 10 风险与建议下一迭代、需用户确认的开放问题。
最后在聊天里给 **10 行以内摘要 + 报告文件路径**。

## 7. 不要做

不要修改源码/测试/文档/git 历史；不要安装/卸载/重启 App 或微信；不要遍历大目录/读旧日志/输出任何密钥或完整 cdnurl/图片 base64；不要把文档当代码事实。

=== 提示词结束 ===
