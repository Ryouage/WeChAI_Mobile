# 提示词：WeChatAI 完整代码审查（当前交付状态，只读）

> 用法：新开一个对话，把「=== 提示词开始 ===」到「=== 提示词结束 ===」之间的全部文本作为第一条用户消息发送。
> 配套文档：`HANDOVER_NEXT.md`（唯一入口）、`docs/01~07`（细节权威）。审查产出写入 `reports/code-review-<日期>.md`（gitignored），**不修改源码**。

=== 提示词开始 ===

你是资深 Android/Kotlin + Java/BeanShell + 安全与隐私审查工程师。任务：对 D:/WeChatAI_Mobile 的 WeChatAI 项目（Android App「大脑」+ WAuxiliary 微信插件「双手」）做一次**完整、只读、可执行**的代码审查，输出分级问题报告与修复建议。

## 0. 当前交付状态（审查基线，先确认再开始）

- App **1.5.0**（versionCode 8，debug，minSdk 26/targetSdk 34）；插件 **1.3.2**（WAuxiliary，BeanShell，构建标记 `c3-media2`）；桥接协议 **v1**；DB **schema v2**。
- 自动化基线：App JVM 单测 **124/124**、插件 harness **67/67**（以你实跑结果为准）。
- 已交付阶段（**不要把它们当成待实现功能**）：Phase A（非文本占位）、B1/B2（图片缩略图传输 + 视觉两段式）、C1（表情包语义）、C3（AI 重发最近媒体）、C4.1（视觉描述缓存）、C4.3（视觉成本/延迟统计）、C4.2（媒体落库 DB v2）、C4.4（历史媒体重识别）。
- **C2（wxgf 原图解码）已按实验结论暂停**：原图只在设备使用者点开大图时由微信瞬时落盘，插件收图后 <1s 处理事件，事件处理时原图不存在；**不要按旧假设建议「直接解码原图」**（详见 HANDOVER §5.7/§7.2.1 与 docs/06 §15）。
- release 打包/签名**不在本次范围**（用户明确暂缓），但发布相关的高风险问题必须标注。
- 仓库应干净（HEAD 见 `git log`）；工作区有未提交改动时先报告，不要回滚。

## 1. 上下文预算规则（重要）

1. 第一件事**完整读 `HANDOVER_NEXT.md`**（约 650 行，项目地图/架构/协议/DB/限制/验收/红线）。
2. 然后只按 HANDOVER §1.2「必读文件」清单定点读；其余文件用 `grep -n` 定位后 `read offset/limit` 读指定行范围。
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
- `docs/02-bridge-protocol.md`、`docs/03-installation.md`、`docs/04-memory-persona.md`、`docs/06-testing.md`（§14/§16 验收）、`docs/07-limitations.md`（§4.1/§4.4/§4.5）

## 3. 已知硬约束/红线（判断修复建议时不得违反）

1. 插件**单 worker 线程 + 队列 poll(60s)**：禁止新增脚本线程/定时器；BeanShell 限制：方法参数不能 `final`、不能 `try{return}finally{}`、`byte[]` 只能作局部变量、不用 `java.nio.file.Paths.get`。
2. **禁止调用 WA `downloadImg`**（任何线程）；插件不联网、不新增加载/下载逻辑。
3. `plugin/WeChatAI/src/Http.java` 必须保持**分块字节读取（局部 byte[16KB]）+ 一次性 UTF-8 解码、4MB 响应上限**，不得回退逐字符解释执行。
4. 改插件必须：升 `info.prop` version + 改 `main.java` 一行 + 整目录重推 + 重启微信 + 在 plugin.log 确认新版本；审查只给建议、不实际部署。
5. 协议 v1：**新增字段必须可选、`protocol` 保持 1、文本链路不回归**；插件侧 2MB 请求体/900KB 图片等上限不能悄悄放宽。
6. 触发白名单保持仅 `wxid_lj6mn43zqmhi29`（除非用户明确要求改）。
7. 任何 API Key/token **不得**进入仓库/文档/日志/截图/提交信息；视觉上传必须 enabled+consent 双开关。
8. App 媒体缓存只写私有 `cacheDir`；**媒体字节不入 DB**（DB v2 只存 msg_type/media_path/media_md5）。
9. DB v2：迁移只允许 `ALTER TABLE ADD COLUMN`（`DbMigrations`），不得 DROP/重建/删旧数据；C4.1 缓存必须「成功才缓存、失败不缓存、换 provider/model/BaseURL 失效」。
10. C4.4 历史重识别只做 debug 按需操作：不触发 AI 回复、不写 L1/L2、force 才绕过缓存。
11. 已交付的 B1/B2/C1/C3/C4 行为不可回退（尤其：图片消息的 `image_url` 永不下载、仅 emoji 白名单下载、C3 发送失败不影响文字）。

## 4. 审查维度（逐项给结论 + 证据；不确定的标「待验证/存疑」）

1. **插件稳定性与 BeanShell 兼容**：Service 单 worker/队列/唤醒锁获取释放配对；图片缩略图解析/重试（6×250ms）对 worker 的阻塞；`[IMG]/[EMOJI]` 日志与 trace（默认关闭）；缓存/版本重编译陷阱；异常路径是否可能卡死 worker；`wcaiExtractXmlAttr` 扫描式 XML 解析的边界（引号/转义/超长）；C3 写文件+sendImage 失败路径。
2. **桥接/HTTP 安全**：LocalHttpServer 是否只绑 127.0.0.1、token 比较/空 token、请求体 2MB 上限（超长 content-length 截断后的行为）、限频、错误响应泄露、`/v1/debug/*` 是否严格 `BuildConfig.DEBUG`、状态页/CORS/任意 Host；插件 HTTP 超时与重试。
3. **隐私与密钥**：settings shared_prefs / config.prop 明文 Key/token；日志/异常是否打印 Key、完整 cdnurl/filekey、图片 base64；debug state 掩码是否覆盖全部密钥字段；`allowBackup`、`usesCleartextTraffic`、`MANAGE_EXTERNAL_STORAGE` 等声明的必要性；C4.1 描述缓存与 DB v2 媒体元信息的隐私面。
4. **Agent 主流程正确性**：事件去重（`seen_event_*` kv 是否无限增长）、meta 增长、历史合并 O(n²)/排序、并发（contactLock）、异常回滚、LLM 超时/重试/成本、回复清洗/分段/长度、pause/quiet hours/限频/静默边界、C3 resend 标记与兜底、C4.1 缓存命中/写回时序。
5. **记忆/人格/提示词注入**：用户消息能否诱导写入任意 L1/L2/persona；`Consolidator` 跳过纯占位消息的逻辑在 **DB v2** 下是否仍正确（目前按文本精确等于 `[图片]`/`[表情包]` 判断，是否应改按 msg_type）；L1 容量/去重/过期；态度/人格单步与总上限；evolutions 审计；debug reset 风险；历史媒体描述是否可能被当成事实写入 L1。
6. **工具权限/SSRF**：ToolPermissions 默认值、未授权工具路径、限频 60/h 可绕过性、web_search 的 URL/超时/SSRF、工具参数注入、`tool_audit` 完整性、工具结果进入提示词的注入风险。
7. **DB v2/迁移/数据生命周期**：onCreate 与 onUpgrade 的 schema 一致性；onDowngrade 语义（≤1.4.0 旧版会抛错）；迁移失败/事务；`trimMessages`/`clearContactData`/`clearAll` 是否覆盖新列与 kv（`vision_desc_*`、`media_last_*`、`seen_event_*` 的增长与清理）；`messagesWithMedia` SQL 注入/talker 过滤/limit；媒体文件被 trim 后 DB 里的 media_path 悬空处理；C4.1 缓存无 TTL 的容量风险。
8. **媒体管道（B1/C1/C3/C4）**：`MediaCache` 原子写/trim/并发（两个事件同时写同名文件）、魔数校验、MAX_BYTES 一致性（900KB/1.2MB/2MB/1.6M 字符等门槛是否自洽）、SSRF 白名单是否可绕过（大小写/后缀仿冒/IP/重定向）、HttpMediaFetcher 超时；C3 `reply.media` 大小/数量校验、插件写文件路径/文件名安全、sendImage 失败降级；C4 debug reanalyze 读取 DB 路径是否可能被篡改导致越权读文件；C4.1/EXIF/方向等已知限制是否记录。
9. **视觉与成本**：缓存 key 语义（image_md5 vs 文件 SHA-256）、provider 失效维度、失败不缓存、统计计数定义（requests/cache_hits/api_calls/latency/tokens 是否一致）、reanalyze force 的 API 成本与限流、视觉调用在 /v1/event 同步链路中的延迟（超时/阻塞）、图片 >2MB/非图片/空描述的降级是否完整、GIF/动图限制。
10. **Android 平台/组件**：FGS 类型（dataSync/specialUse）与 Android 14+/17 限制、POST_NOTIFICATIONS、BootReceiver、**exported 的 WakeReceiver/WakeService 是否可被任意 App 唤醒**、targetSdk 34 行为、SharedPreferences 并发、Coroutine scope/泄漏、Compose 状态、manifest 权限最小化、debug/release 差异。
11. **测试质量与缺口**：124 个 JVM 测试是否覆盖关键边界与失败路径；插件 harness 是否只覆盖 happy path（67 断言分布）；**DB 迁移只有「SQL 契约单测 + 真机一次性验证」，没有 Robolectric/androidTest** 的残余风险；`tools/e2e_test.py` 是否与当前版本/接口一致（是否已过时）；mock 断言是否过拟合；缺失测试清单（按优先级）。
12. **文档与代码一致性**：逐项核对 HANDOVER §2.3/§4/§5.6~5.8/§7.3 与 `docs/02/03/04/06/07` 中的版本号、sha256、测试计数（124/67）、DB v2 描述、debug 路由列表、C2 暂停声明、C4 缓存/重识别限制是否与实际代码一致；发现不一致按「文档问题/代码问题」分类。

## 5. 可运行命令（只读；不要改代码、不要提交、不要动设备配置）

```bash
cd D:/WeChatAI_Mobile
export JAVA_HOME='C:/Program Files/HBuilderX.4.76.2025082103/HBuilderX/plugins/amazon-corretto'
export ANDROID_HOME='D:/WeChatAI_Mobile/toolchain/android-sdk'
git log --oneline -8 && git status --short
./gradlew :app:testDebugUnitTest --no-daemon
bash test/plugin-harness/run.sh mock
python -m py_compile tools/*.py
```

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
