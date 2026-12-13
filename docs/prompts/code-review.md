# 提示词：WeChatAI 完整代码审查（当前交付状态，只读）

> 用法：新开一个对话，把「=== 提示词开始 ===」到「=== 提示词结束 ===」之间的全部文本作为第一条用户消息发送。
> 配套文档：`HANDOVER_NEXT.md`（唯一入口）、`docs/01~07`（细节权威）。审查产出写入 `reports/code-review-<日期>.md`（gitignored），**不修改源码**。

=== 提示词开始 ===

你是资深 Android/Kotlin + Java/BeanShell + 安全与隐私审查工程师。任务：对当前仓库根目录的 WeChatAI 项目（Android App「大脑」+ WAuxiliary 微信插件「双手」）做一次**完整、只读、可执行**的代码审查，输出分级问题报告与修复建议。

## 0. 当前交付状态（审查基线，先确认再开始）

- 当前交付为 App **1.8.2**（versionCode 32，debug，minSdk 26/targetSdk 34）、插件 **1.4.8 / `20261213a`**、桥接协议 **v1**、DB **v3**。开始时核对 [交接首页](../../HANDOVER_NEXT.md) 与当前 Git 状态。
- 对照基线见[交接首页](../../HANDOVER_NEXT.md)。[12-12 回归](../06-testing.md#1834-12-12-插件在线状态与真机覆盖安装)为 App JVM **416 项**、主机 E2E **22 项**通过，Android 集成测试 **29 项通过、2 项跳过**。插件 harness **199 项**在 12-12 审查复跑通过，Android 两项外部夹具齐全时该轮报告记录 31 项通过。[隔离模拟器 E2E 30/0](../06-testing.md#1829-12-07-待办全量收口dist-刷新--p2-b-停读真机复现--设备-e2e-新合同--语音夹具)沿用 12-07 记录。12-13 源码验证与真机交付见测试报告 §18.35–18.36。报告分列实际运行结果和既有基线。
- 已交付范围见 [交接 §7.1](../../HANDOVER_NEXT.md#71-phase-bc1c3c41c43-已交付不要重做)，另含语音 ASR 和账号好友通讯录同步。当前风险、待办和设备约束见 [交接首页](../../HANDOVER_NEXT.md)。
- **C2 原图路线暂停**。原图只在设备使用者点开大图时落盘，实验见 [归档 §5.7](../handover/history-2026-11-to-12.md#57-phase-c2-0-号实验wxgf-原图获取时机2026-11-27c2-暂停) 和 [测试报告 §15](../06-testing.md#15-附录phase-c2wxgf-原图解码0-号实验结论2026-11-27c2-暂停)。
- release 打包/签名**不在本次范围**（用户明确暂缓），但发布相关的高风险问题必须标注。
- 记录工作区的实际 HEAD、分支、暂存及未提交改动。保留现有工作和未跟踪文件。

## 1. 上下文预算规则（重要）

1. 先读 [交接首页](../../HANDOVER_NEXT.md) 和 [§9 启动清单](../../HANDOVER_NEXT.md#9-新会话启动检查清单)，按任务索引直达专题或相关验收记录。
2. 源码入口见 [架构设计 §3](../01-architecture.md#3-模块划分) 和本文 §2。使用 `rg` 定点定位，按需读取源码。
3. **不要**读 `app/build/`、`.gradle/`、`.kotlin/`、`toolchain/`、`reports/`（历史截图）、`research/`、`dist/`、工作区根目录点文件、旧日志/截图；**不要**为了「了解全貌」遍历仓库。
4. 不要重复读同一文件；不要凭 HANDOVER/docs 的描述当代码事实，关键结论必须回代码确认行号。

## 2. 必读文件（按优先级；其余 grep 后定点读）

**App 核心**
- `app/build.gradle.kts`、`app/src/main/AndroidManifest.xml`
- `core/model/Models.kt`（ChatEvent/StoredMessage/ReplyMedia）
- `core/bridge/BridgeJson.kt`、`core/bridge/LocalHttpServer.kt`、`BridgeController.kt`
- `core/agent/AgentEngine.kt`、`PromptBuilder.kt`、`ToolProtocol.kt`、`ReplySanitizer.kt`、`Consolidator.kt`
- `core/media/MediaCache.kt`、`ImageMediaResolver.kt`、`MediaFetcher.kt`、`ImageDescriber.kt`、`VisionDescCache.kt`、`LastMedia.kt`
- `core/llm/Llm.kt`、`core/config/Config.kt`、`core/tools/Tools.kt`、`core/memory/AgentStore.kt`、`core/memory/InMemoryAgentStore.kt`
- `data/WeChatAiDb.kt`、`data/DbMigrations.kt`、`data/SettingsRepository.kt`、`AppContainer.kt`、`WeChatAiApp.kt`、`service/*`
- UI 只按需看：`ui/MainViewModel.kt`、`ui/ModelScreen.kt`（密钥/视觉配置/测试连接）

**插件（BeanShell）**
- `plugin/WeChatAI/main.java`、`src/Service.java`、`Bridge.java`、`Http.java`、`Config.java`、`Commands.java`、`SettingsUi.java`、`info.prop`

**测试与工具**
- `app/src/test/java/com/wechatai/app/core/*.kt`（含 C4 新增 `VisionDescCacheTest.kt`、`MediaPersistenceTest.kt`）
- `test/plugin-harness/src/harness/*`、`test/plugin-harness/mock_prelude.bsh`、`test/plugin-harness/run.sh`
- `tools/e2e_test.py`、`tools/mock_llm.py`、`tools/install_on_target.sh`、`tools/build_plugin.py`

**文档（用于一致性核对，不作为事实来源）**
- 按任务查 [架构](../01-architecture.md)、[协议](../02-bridge-protocol.md)、[安装](../03-installation.md)、[记忆](../04-memory-persona.md)、[安全](../05-tools-security.md)、[测试](../06-testing.md) 和 [限制](../07-limitations.md)。

## 3. 已知硬约束/红线（判断修复建议时不得违反）

1. 插件**单 worker 线程 + 队列 poll(60s)**：禁止新增脚本线程/定时器；BeanShell 限制：方法参数不能 `final`、涉及 `try` 内提前返回和 `finally` 时须仿真验证清理及返回值（`wcaiSyncContactsAt` 的 void 提前返回已有覆盖）、`byte[]` 只能作局部变量、不用 `java.nio.file.Paths.get`。
2. **禁止调用 WA `downloadImg`**。插件通过本机桥接收发，媒体读取限定宿主当前账号目录。
3. `plugin/WeChatAI/src/Http.java` 必须保持**分块字节读取（局部 byte[16KB]）+ 一次性 UTF-8 解码、4MB 响应上限**，不得回退逐字符解释执行。
4. 改插件必须：升 `info.prop` version + 改 `main.java` 一行 + 整目录重推 + 重启微信 + 在 plugin.log 确认新版本；审查只给建议、不实际部署。
5. 协议 v1：**新增字段必须可选、`protocol` 保持 1、文本链路不回归**；插件侧 2MB 请求体/900KB 图片等上限不能悄悄放宽。
6. 触发白名单保持仅 `wxid_lj6mn43zqmhi29`（除非用户明确要求改）。
7. 任何 API Key/token **不得**进入仓库/文档/日志/截图/提交信息；视觉上传必须 enabled+consent 双开关。
8. App 媒体缓存只写私有 `cacheDir`，读取时校验实际文件路径。数据库只保留媒体元信息。
9. 保持增量迁移：v1→v2 增加媒体列，v2→v3 新增通讯录表，保留旧数据。视觉缓存按会话与内容归属，匹配配置时可复用并保存独立副本。
10. C4.4 历史重识别只做 debug 按需操作：不触发 AI 回复、不写 L1/L2、force 才绕过缓存。
11. 已交付的 B1/B2/C1/C3/C4 行为不可回退（尤其：图片消息的 `image_url` 永不下载、仅 emoji 白名单下载、C3 发送失败不影响文字）。

## 4. 审查维度（逐项给结论 + 证据；不确定的标「待验证/存疑」）

1. **插件稳定性与 BeanShell 兼容**：Service 单 worker/队列/唤醒锁获取释放配对；图片缩略图解析/重试（6×250ms）对 worker 的阻塞；`[IMG]/[EMOJI]` 日志与 trace（默认关闭）；缓存/版本重编译陷阱；异常路径是否可能卡死 worker；`wcaiExtractXmlAttr` 扫描式 XML 解析的边界（引号/转义/超长）；C3 写文件+sendImage 失败路径。
2. **桥接/HTTP 安全**：LocalHttpServer 是否只绑 127.0.0.1、token 比较/空 token、请求体 2MB 上限（超限应拒绝而非截断交给路由）、限频、错误响应泄露、`/v1/debug/*` 是否严格 `BuildConfig.DEBUG`、状态页/CORS/任意 Host；插件 HTTP 超时与重试。
3. **隐私与密钥**：settings shared_prefs / config.prop 明文 Key/token；日志/异常是否打印 Key、完整 cdnurl/filekey、图片 base64；debug state 掩码是否覆盖全部密钥字段；`allowBackup`、`usesCleartextTraffic`、`MANAGE_EXTERNAL_STORAGE` 等声明的必要性；C4.1 描述缓存与 DB 媒体元信息的隐私面。
4. **Agent 主流程正确性**：事件去重（`seen_event_*` kv 是否无限增长）、meta 增长、历史合并 O(n²)/排序、并发（contactLock）、异常回滚、LLM 超时/重试/成本、回复清洗/分段/长度、pause/quiet hours/限频/静默边界、C3 resend 标记与兜底、C4.1 缓存命中/写回时序。
5. **记忆、人格与提示词边界**：核对 `Consolidator` 是否同时排除媒体类型和纯占位文本、记忆权限是否约束工具和自动巩固、清理后在途任务能否写回、反思是否仅使用允许的共享记忆。历史重识别不写 L1/L2。
6. **工具权限/SSRF**：ToolPermissions 默认值、未授权工具路径、限频 60/h 可绕过性、web_search 的 URL/超时/SSRF、工具参数注入、`tool_audit` 完整性、工具结果进入提示词的注入风险。
7. **DB v3、迁移与生命周期**：核对新建库和逐版本迁移的等价性、降级及旧数据保留、联系人和全部资料清除、KV 与媒体归属，以及通讯录同步代次和在途批次。
8. **媒体管道（B1/C1/C3/C4）**：`MediaCache` 原子写/trim/并发（两个事件同时写同名文件）、魔数校验、MAX_BYTES 一致性（900KB/1.2MB/2MB/1.6M 字符等门槛是否自洽）、SSRF 白名单是否可绕过（大小写/后缀仿冒/IP/重定向）、HttpMediaFetcher 超时；C3 `reply.media` 大小/数量校验、插件写文件路径/文件名安全、sendImage 失败降级；C4 debug reanalyze 读取 DB 路径是否可能被篡改导致越权读文件；C4.1/EXIF/方向等已知限制是否记录。
9. **视觉与成本**：会话归属、文件字节 SHA-256、旧条目兼容与跨会话独立副本、provider 失效维度、失败不缓存、统计计数定义（requests/cache_hits/api_calls/latency/tokens 是否一致）、reanalyze force 的 API 成本与限流、视觉调用在 /v1/event 同步链路中的延迟（超时/阻塞）、图片 >2MB/非图片/空描述的降级是否完整、GIF/动图限制。
10. **Android 平台/组件**：FGS 类型（dataSync/specialUse）与 Android 14+/17 限制、POST_NOTIFICATIONS、BootReceiver、**exported 的 WakeReceiver/WakeService 是否可被任意 App 唤醒**、targetSdk 34 行为、SharedPreferences 并发、Coroutine scope/泄漏、Compose 状态、manifest 权限最小化、debug/release 差异。
11. **测试质量与缺口**：按现有 JVM、插件仿真、主机 E2E、Android 仪器测试和隔离模拟器各自的覆盖面检查。确认夹具确实经过目标分支，区分自动化结果和真实设备未验证的部分。
12. **文档与代码一致性**：核对交接首页、专题文档和源码中的交付版本、SHA-256、不同日期的测试基线、DB v3、鉴权、语音、缓存和暂缓事项。历史文档通过保留编号的直达链接引用，报告注明本机未留存的证据。

## 5. 可运行命令（只读；不要改代码、不要提交、不要动设备配置）

```bash
git log --oneline -8
git --no-optional-locks status --short --branch
git diff
git diff --cached
git ls-files --others --exclude-standard
```

- 需要运行本地回归时，使用 [测试报告 §6](../06-testing.md#6-自动化资产)。构建和测试会生成本地缓存或产物。设备 E2E 使用隔离模拟器，现有手机禁止运行设备 E2E 和 `connectedDebugAndroidTest`。
- 需要 adb/真机证据时：仅在设备已在线且用户允许时做**只读**命令（`adb devices`、`dumpsys`、`/v1/debug/*` 只读 GET）；**不要**解锁、改设置、装/卸载、重启 App/微信、改数据库。
- 不要读取/打印真实 API Key/token；debug 接口的掩码字段就按掩码看，不要尝试还原。

## 6. 报告要求

写入 `reports/code-review-<YYYYMMDD>.md`（`reports/` 已 gitignored；不存在则创建），结构：

1. **审查范围**：读过的文件清单（含行范围）、执行过的命令与结果（测试计数/失败）；
2. **结论摘要**（1 段：整体质量、最大风险、是否建议发布）；
3. **问题清单**：按 P0（发布前必修）/P1（高风险）/P2（应修）/P3（建议）分组。每条包含：`文件:行号（函数）`、问题描述、影响（安全/正确性/隐私/稳定性/成本）、证据/复现步骤、修复建议（具体到函数与思路）、验证方法（补哪个测试/命令）；
4. **测试缺口清单**（按优先级，注明建议加在哪个测试类）；
5. **文档与实现不一致清单**（文档位置 vs 代码位置，建议以哪边为准）；
6. **安全/隐私专项**（Key/token、调试接口、组件暴露、SSRF、提示词注入、DB 缓存隐私）；
7. **Top 10 风险** 与 **建议的下一迭代**（按投入产出排序）；
8. **需要用户确认的开放问题**（不要自行假设产品决策）。

## 7. 质量标准

- 每条问题必须有**真实文件:行号**与代码/命令证据；不确定的写「存疑（需验证）」并给验证方法，不要编造。
- 区分「已确认 bug」与「可疑点」；不要把代码风格偏好标为 P0/P1。
- 报告不超过必要篇幅（重点问题优先），但 P0/P1 必须完整。
- 最后在聊天里给 **10 行以内摘要 + 报告文件路径**。

## 8. 不要做

- 不要修改源码/测试/文档/git 历史（只允许写 `reports/code-review-*.md`）；
- 不要提交、不要安装/卸载/重启 App 或微信、不要刷新固件/改系统设置；
- 不要遍历大目录、不要读旧日志/截图/构建产物；
- 不要把 HANDOVER 当事实来源而不看代码；不要重复实现修复方案；
- 不要在报告/日志/聊天中输出任何 Key/token/完整 cdnurl/图片 base64。

=== 提示词结束 ===
