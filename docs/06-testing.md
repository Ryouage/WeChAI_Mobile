# 测试报告

> 最新交付和各批测试基线见 [交接首页](../HANDOVER_NEXT.md)。下文的版本、通过数和待办按各次验收日期记录。2026-11-29 历史检查点为 App 1.8.0（versionCode 30）和插件 1.4.1。
> 历史记录（Phase A、目标设备部署等）保留在 §5~§10；Phase B 验收见 §11；Phase C1 验收见 §12；Phase C3 验收见 §13；Phase C4.1/C4.3 验收见 §14；C2 0 号实验结论见 §15；C4.2/C4.4 验收见 §16；**审查修复与补齐记录见 §17（§17.1~§17.15）**。

## 1. 测试环境

| 项目 | 值 |
|---|---|
| 目标设备（部署对象） | OnePlus PJZ110，Android 17（SDK 37），KernelSU + Zygisk LSPosed，微信 8.0.65，WAuxiliary 1.2.7；详见 §6.2 |
| 本地联调测试机（仅 App 侧/协议验证） | HONOR EBG-AN10，Android 12（SDK 31），HarmonyOS 4.2.0.121，**无 root**；**不代表目标环境** |
| 微信（本地联调机） | 8.0.71（WAuxiliary 声明适配 8.0.44~8.0.65，存在版本风险） |
| 构建 | targetSdk 34 / compileSdk 34 / minSdk 26（本地联调机为 Android 12，可正常安装运行 34 target 的应用） |
| 构建环境 | JDK 17.0.12（HBuilderX 内置 Corretto），Gradle 8.9，Android SDK platform-34 / build-tools 34.0.0 |
| Mock LLM | 本机 Python HTTP 服务（`tools/mock_llm.py`），通过 `adb reverse` 供手机访问；Phase B 起支持视觉模式（检测到 image_url/inline_data 返回固定描述，`/__stats` 含 `vision` 计数）；Phase C3 起支持重发意图（文本含「再发/重发/复读/再来一次/再来一张」时返回带 `resend_last_media:true` 的回复） |
| App | com.wechatai.app，debug 构建；Phase C4.2/C4.4 验收版本 **1.5.0（versionCode 8）**（C4.1/C4.3 时为 1.4.0），插件 **1.3.2**（构建标记 `c3-media2`，C4 系列未改插件） |

## 2. JVM 单元测试（已通过）

按 [安装文档的环境要求](03-installation.md#1-环境要求) 在当前仓库根目录运行。

```bash
./gradlew :app:testDebugUnitTest --no-daemon
```

结果：**BUILD SUCCESSFUL**。Phase A 基线 33 项 → Phase B 63 项 → Phase C1 后 83 项 → Phase C3 后 97 项 → Phase C4.1/C4.3 后 112 项 → Phase C4.2/C4.4 后 124 项 → P1/P2 修复后 169 项 → 补测试缺口（第一批）175 项 → 第二批 190 项 → P1-3 备份加固 197 项 → P2-3 媒体边界 204 项 → P2-4 记忆开关 219 项 → P2-8 慢请求保护 227 项 → **审查遗留补齐后共 233 项（2026-11-28 全绿；本次条目以 §17 为准）** → 模型页改版 257（§18）→ 聚合元数据 277（§18.1）→ 思考档位链路 300/301/284/291/292/282 → **283（§18.2 thinking 加 disabled）→ 视觉 UI 改版后 289 项（§18.3，2026-11-28 全绿）**：

| 测试类 | 项数 | 说明 |
|---|---|---|
| `CoreTest` | 25 | 工具协议/消毒/检索/人格/JSON + Phase A 媒体字段 + Phase B 图片载荷字段 + Phase C3 `resend_last_media`/`reply.media`/`CachedMedia` JSON |
| `AgentEngineTest` | 39 | 主流程 + Phase A 占位 + Phase B 视觉两段式 + Phase C1 表情包视觉/降级 + Phase C3 重发媒体/意图兜底 + Phase C4.1 描述缓存命中/失效/降级 + C4.3 统计回调 + **C4.4 历史媒体重识别（命中/强制/缺失/过滤/失败）** |
| `SlowRequestGuardTest` | 8 | P2-8 新增（§17.12）：视觉超时只收紧不放宽 + 真实调用路径 readTimeout 断言 + 失败降级 |
| `MemoryPolicyTest` | 10 | P2-4 新增（§17.11）：默认 off/会话级三态覆盖/群独立/工具拦截/清空联系人删键/deleteMeta |
| `ConsolidatorTest` | 17 | 摘要/记忆/态度/反思/降级/阈值 + §17.7 阈值下限/游标边界 + §17.9 媒体一律不进 L1（类型判定/文案漂移/旧数据）与 L2 路径测量 |
| `PromptBuilderTest` | 12 | Phase A 占位 + Phase B 图片三态 + Phase C1 表情包有/无描述态 + Phase C3 `hasCachedMedia` 重发段 |
| `MediaCacheTest` | 19 | Phase B：Base64→魔数→落盘→trim；Phase C1：`storeBytes` 字节落盘 |
| `LlmMultimodalTest` | 7 | Phase B 新增：OpenAI/Anthropic/Gemini 多模态序列化 |
| `VisionDescriberTest` | 7 | Phase B 新增：视觉请求/失败降级/双开关；Phase C4.3：`describeDetailed` 返回 usage/耗时 |
| `MediaFetcherTest` | 12 | Phase C1 新增：SSRF 白名单 + HttpMediaFetcher 失败语义（不发起真实网络请求） |
| `VisionDescCacheTest` | 8 | Phase C4.1 新增：缓存 JSON 往返/损坏/空描述/空 key/provider/model/BaseURL 失效/存储异常/覆盖写 |
| `MediaPersistenceTest` | 6 | Phase C4.2 新增：StoredMessage 媒体字段默认/内存 store 往返/带媒体历史过滤与排序/limit/迁移 SQL 契约（仅 ADD COLUMN）/版本幂等 |
| `SettingsRedactionTest` | 4 | P1-1 新增：debug state 四个密钥字段掩码（无明文/格式/短 Key/非密钥字段保留） |
| `ModelProfilesTest` | 14 | 模型页改版新增（§18，1.7.5 调整）：预置上下文按家族/未知回落/格式化；条目与配置 JSON 往返；**旧 thinkingLevel 档位字段自动迁移（非 off → reasoningEffort）**；思考参数摘要；旧 settings JSON 兼容/坏 JSON |
| `ModelListClientTest` | 11 | 模型页改版新增（§18，1.7.5 调整）：三接口格式 URL/鉴权头/解析、Gemini inputTokenLimit、非对话模型过滤、7 类错误语义 |
| `ModelMetaTest` | 19 | 聚合元数据新增（§18.1，1.7.5 调整）：OpenRouter 目录解析/变体过滤/软失败/缓存；匹配精确>前缀（剩余段须 `.-_`/数字）>后缀、确定性 tie-break；合并降级链（供应商真值>聚合>预置表）；思考档位断言已随参数自主配置移除 |
| `LlmReasoningTest` | 8 | 思考参数自主配置新增（§18.2）：thinking enabled/disabled 原样注入、reasoning_effort 任意取值透传、双参数独立、默认字段集回归、Anthropic+Gemini 原生端点不注入 |
| `EventGateTest` | 5 | P2-1 新增：去重预检在限频与媒体解析之前（重复事件 fetcher 0 次、指针不变、文本路径不变） |
| `KVRetentionTest` | 7 | P1-4 新增：清空联系人删 kv 指针/seen_event 7 天过期清理/vision_desc 500 上限/默认实现空操作 |
| `LocalHttpServerTest` | 10 | P2-5 新增（§17.15 扩至 10）：真实 socket 级 413/200/超长 header 行/畸形请求行/连接关闭/query 拆分 + **并发 4 连接不串包/慢客户端不阻塞** |
| `BridgeAuthTest` | 8 | P2-6 新增：401/200 鉴权路径、定长比较语义、allowRemote 删除后的 JSON 兼容 |
| `DbMigrationSqliteTest` | 8 | 缺口 3 新增（§17.6，§17.15 扩至 8）：**真实 SQLite** 执行 v1→v2 迁移——旧库 99 条不丢、12 列、旧行默认值、逐列不变、重复执行被拒、新建库与迁移库 schema 一致 + **onDowngrade(2→1) 数据保留仿真 / onDowngrade 源码无破坏性操作契约** |
| `PluginDeployerVersionTest` | 2 | P3-8 新增（§17.15）：assets 内置插件版本与仓库插件目录一致性防漂移 + `parseVersion` 边界（精确 key/空值/无 version/version_x 不误匹配） |
| `RateLimiterTest` | 7 | 缺口 8 新增（§17.7）：限频窗口翻转/逐时间戳滑窗/会话隔离/并发不超发/空闲队列清理 |
| `BackupRulesTest` | 7 | P1-3 新增（§17.8）：备份排除规则守护——两套规则齐备、settings/db 排除、cloud+transfer 双段、仅 exclude、domain 合法、cache 用 root 域 |

覆盖：

- `CoreTest`：工具协议解析（reply/tool/code fence/纯文本）、回复消毒与分段/长度限制、记忆检索排序、人格有界演化与证据门槛、态度有界更新、JSON 容错、trait 裁剪；**Phase A 新增**：桥接协议可选字段（旧文本事件缺省 text、图片事件 msg_type/media_path、表情包空文本占位兜底、未知 msg_type 回落 text）；**Phase B 新增**：图片载荷可选字段（image_md5/image_url/image_key/image_b64/image_mime）解析、缺失为 null、超长字段丢弃、旧事件图像字段缺省兼容；**Phase C3 新增**：`ToolProtocol` 解析 reply 的 `resend_last_media`（含缺省 false、tool 输出不带该标记）、`BridgeJson.replyResponse` 有/无 `reply.media` 的序列化、`CachedMedia` JSON 往返与空/非法/缺 path 容错。
- `AgentEngineTest`：正常回复、纯文本兜底、工具调用与审计、未授权工具拒绝、LLM HTTP 错误 → error action、暂停 skip、重复事件 skip、提示词包含记忆/人格；**Phase A 新增**：图片占位事件正常回复、L0 存占位文本、提示词含占位标记与"不要编造"；**Phase B 新增**：图片事件+视觉已配置 → 描述注入主模型提示词；视觉未配置 → 保持占位且不调用 describer；视觉失败 → 回落占位；**Phase C1 新增**：表情包事件+视觉已配置 → 描述注入；视觉未配置/识别失败 → 回落占位；emoji 当前消息文本附带识别结果；**Phase C3 新增**：模型输出 `resend_last_media` 时附加缓存媒体（b64 解码等于文件字节、提示词含重发段）、无缓存媒体/文件缺失时忽略且文字照发、普通回复绝不自带媒体、模型漏标记时关键词意图兜底；**Phase C4.1 新增**：命中描述缓存时不调用视觉描述器且缓存描述进提示词、miss 写缓存且第二次同 md5 命中、视觉失败不写缓存、换视觉模型后重新调用并覆盖缓存、无 image_md5 时按文件 SHA-256 命中、旧式 `ImageDescriber` lambda 仍可缓存；**Phase C4.3**：hit/miss/fail 统计回调（含命中时回传缓存的 token 用量）。
- `ConsolidatorTest`：摘要/记忆/态度巩固、人格反思有界演化与历史记录、LLM 失败降级、巩固阈值；**Phase A 新增**：L1 提取跳过纯占位消息。
- `PromptBuilderTest`：Phase A 图片/表情包占位与反编造约束、文本消息无媒体段；**Phase B 新增**：图片有/无视觉描述态；**Phase C1 新增**：表情包有描述（体现含义/氛围、禁说看不到、历史占位无关）与无描述（保持 Phase A 占位文案）两态；**Phase C3 新增**：`hasCachedMedia=true` 时提示词含「重发媒体」段与 `resend_last_media` 字段名，`false` 时完全不含。
- `MediaCacheTest`（Phase B 新增，Phase C1 扩展）：JPEG Base64 落盘、PNG/GIF/WEBP 魔数识别、非法 Base64/非图片/空输入拒绝、超大 payload 拒绝、同名提示覆盖、trim 到 40 文件、文件名清洗；**Phase C1 新增**：`storeBytes` 直接落盘、非图片/空/超限拒绝、与 Base64 路径共用魔数校验与原子写。
- `LlmMultimodalTest`（Phase B 新增）：OpenAI 无图保持纯字符串 content、有图输出 `image_url` data URL；Anthropic image block + system 字段；Gemini inline_data parts；Anthropic/Gemini role 合并保留图片并拼接文本；VisionConfig JSON 往返与旧 settings 缺省兼容。
- `VisionDescriberTest`（Phase B 新增）：OpenAI 视觉请求含 data URL、文件缺失/非图片/HTTP 错误返回 null、视觉未启用或未同意时不发请求、Anthropic 视觉格式；**Phase C4.3 新增**：`describeDetailed` 返回 response usage（10/5）与耗时，`describe` 兼容委托。
- `MediaFetcherTest`（Phase C1 新增）：SSRF 白名单允许腾讯 CDN 域名（大小写不敏感）、拒绝 file/ftp/localhost/IPv4/IPv6/白名单外域名/仿冒后缀/超长 URL；`HttpMediaFetcher` 对非法 URL 直接返回 null、不发起真实网络请求；`fun interface` 可注入假实现。
- `VisionDescCacheTest`（Phase C4.1 新增）：kv 缓存 JSON 往返（desc/model/耗时/token/时间）、key 前缀+小写+BaseURL 归一化、损坏 JSON/空描述/空 key 拒绝、换 provider 类型/BaseURL/model 视为 miss、存储读写异常静默、同 key 覆盖写。
- `MediaPersistenceTest`（Phase C4.2 新增）：StoredMessage 旧数据默认 text/NULL、媒体字段内存 store 往返、`messagesWithMedia` 过滤 text/空路径并按时间倒序/talker/limit、迁移 SQL 清单（3 条 ALTER、无 DROP/DELETE/CREATE、最新版本幂等）。
- `AgentEngineTest`（Phase C4.4 扩展）：历史媒体重识别命中缓存不调 API、未命中调用并写缓存、`force` 绕过缓存、媒体文件缺失计入 missing、talker/limit 过滤、视觉未配置时全部失败；**P1-4b 扩展**：过期 `seen_event_*` 清理与 24h 节流。
- `PromptBuilderTest`（P2-2 扩展）、`MediaFetcherTest`（P1-2 扩展）、`SettingsRedactionTest`/`EventGateTest`/`KVRetentionTest`/`LocalHttpServerTest`/`BridgeAuthTest`（P1-1/P2-1/P1-4/P2-5/P2-6 新增）见 §17.1。

## 3. 插件 JVM 仿真测试（82/82 通过）

命令：
```bash
bash test/plugin-harness/run.sh          # mock 模式（内置 Mock WA API + Mock 桥接）
bash test/plugin-harness/run.sh real 18765 "$WCAI_TEST_TOKEN"   # 已获批的真实 App 桥接
```

实现方式：BeanShell 2.0b5 + MockHost（模拟 WA 全局函数：sendText/queryHistoryMsg/getFriendList/getGroupList/配置读写/日志/通知等），加载真实插件脚本 `plugin/WeChatAI/main.java` 与 `src/*.java`，驱动 `onHandleMsg` 并断言发出的消息。

mock 模式结果（2026-11-26 Phase C3 复跑）：**通过 67 / 失败 0，全部通过 ✓**（Phase A 基线 37 + Phase B 新增 17 + Phase C1 新增 5 + Phase C3 新增 8）。此后经 P3-1（76）、P3-2（80）、**审查遗留补齐（82，2026-11-28，§17.15：+2 解码 >700KB 媒体拒绝）**。
real 模式（插件连接真实 App 桥接）已纳入 §4 的 E2E 第 14 步，**通过**。

> 基线修复：插件 v1.0.4 的回复唤醒锁在脚本方法签名中用到 `android.os.PowerManager.WakeLock`，而 harness 缺该 stub 导致 `loadJava` 失败、harness 曾一度不可用。Phase A 已新增 `test/plugin-harness/src/android/os/PowerManager.java`（含 `newWakeLock` 与 `WakeLock`），基线恢复 22/22 后才扩展媒体用例。

覆盖场景：
- onLoad 自动从 App 同步配置、上报心跳
- 私聊消息触发回复、回复目标会话正确、事件含 talker 与历史
- 群聊未 @我 不回复；@我 回复并带 `[AtWx=...]`
- `/ai status`、`/ai off` 后不回复、`/ai mute` 后不回复、`/ai unmute`
- 静默时段不回复
- App 返回 skip 时不发送；App 返回错误时通知提醒
- 多段回复分条发送、回复前缀生效
- 同一 msgId 重复投递去重
- onUnload 清理
- **Phase A 新增（15 项）**：图片私聊触发回复、事件 `msg_type=image`、文本占位 `[图片]`、事件不带 `media_path`（Phase A 不下载）、历史图片归一化为 `[图片]`、图片回复发往正确会话；表情包 `msg_type=emoji`、占位 `[表情包]`、无 `media_path`；群图片未 @ 不回复、@ 时回复；图片重复投递去重；自己发出的图片不触发命令/回复；媒体用例后文本链路回归。
- Phase A 实测发现 **WA `downloadImg` 与 BeanShell 多线程不兼容**（后台线程卡在解释器锁、worker 被拖死、触发 ANR），因此最终实现改为「只占位、不下载」，`media_path` 预留 Phase B；相关断言随之收敛为 37 项。
- **Phase B 新增（17 项，Phase B 最终 54/54）**：图片事件上报 `image_md5`/`image_url`（big 优先、mid 兜底）/`image_key`；本地缩略图（真实 JPEG 夹具）→ `image_b64`+`image_mime` 且 base64 解码后为 JPEG 魔数；`THUMBNAIL_DIRPATH://` 虚拟路径无法解析时不上报 b64 但正常回复；`ImageMsg=null` 时优雅降级（不带图片字段、仍回复）；表情包不带上图片字段；`downloadImg` 未被调用护栏；图片消息不再打印 `[IMG-PROBE]` 探针日志；媒体用例后文本链路回归。
- **Phase C1 新增（5 项，最终 59/59）**：带 XML 的表情包消息仍触发回复；上报 `image_md5`（表情 md5）；上报清洗后的 `cdnurl`（`*#*`→`:`、`&amp;`→`&`，http 直链）；表情包事件仍不带 `media_path`；不调用 `downloadImg`。
- **Phase C3 新增（8 项，最终 67/67）**：App 回复带媒体时文字仍发送、触发 WA `sendImage`、发往正确会话、媒体文件写入插件缓存且字节与下发一致、`已重发媒体` 日志存在；非法 base64 时文字仍发送、不调用 `sendImage`、不崩溃。

### 已修复：`real` 模式联调挂起

根因与修复：
1. **Harness JVM 不退出**：插件启动的 scheduler/worker 线程非 daemon，Harness 抛异常后 JVM 继续存活导致父进程等待。已在 `Harness.main` 外层加 `try/finally + System.exit`。
2. **子进程编码**：Windows 下 Python `subprocess` 默认 GBK 解码 harness 的 UTF-8 中文输出会抛 UnicodeDecodeError；E2E 已显式指定 `encoding="utf-8", errors="replace"`。
3. **real 模式断言**：real 模式下 MockHost 不记录 `lastEventBody`，事件体断言仅应在 mock 模式执行；已加条件。
修复后 E2E 第 14 步 **通过**（`全部通过 ✓`）。

## 4. App 真机端到端测试（36/36 通过，2026-11-28）

当前设备脚本只对已安装 App 的隔离测试用户工作。参数见 §18.10，隔离和主机复跑见 §18.19–18.20。下表记录 11-28 历史脚本的真机结果。

链路：PC 脚本 → `adb forward` → 手机 App（真实 SQLite/引擎/桥接） → `adb reverse` → PC Mock LLM。

**2026-11-28 历史真机 E2E** 在设备 8d70e509 上通过 36 项。当前隔离设备流程的复跑结果见 [§18.29](#1829-12-07-待办全量收口dist-刷新--p2-b-停读真机复现--设备-e2e-新合同--语音夹具)。历史覆盖范围如下。

> 口径说明：11-28 版本有 **37 个 `check()` 调用点**，其中 1 个是异常兜底分支，实际唯一断言 **36 项**（历史口径 32/33 项见 git 历史；**2026-11-28 审查遗留补齐新增 3 个 check**——`/v1/debug/media/history` ×2、`/v1/debug/media/reanalyze` 视觉未配置 400，对应审查缺口 7，见 §17.15 G1）。2026-11-28 真机复跑 36/36 全绿（3 项新增 check 逐一 PASS：history limit=5 → 200、reanalyze → 400 `vision_not_configured`、history talker+limit → 200）；本次安装的 APK 为 **App 1.5.6**（覆盖安装）。Phase B/C1/C3 不含视觉/重发断言，对应自动化覆盖在 JVM 单测与插件 harness，真机专项验收见 §11/§12/§13。

| 分类 | 断言 |
|---|---|
| 安装/启动 | APK 安装成功、MainActivity 冷启动成功 |
| 鉴权 | 无令牌 401、错误令牌 401 |
| 配置下发 | debug 接口写入模型/行为配置、重启桥接可用、清空数据 |
| 插件配置接口 | `/v1/plugin/config` 返回触发规则 |
| 消息回复 | mock LLM 回复写入 reply、分段/延迟字段正确 |
| 工具调用 | `time_now` 被调用并写入 tool_audit |
| 去重 | 重复 event_id 返回 skip/duplicate |
| 记忆巩固 | 摘要生成、2 条记忆落库、态度 affinity 0.5→0.55、摘要/记忆内容可在 state 查询 |
| 人格反思 | 人格版本 1→2、自我叙事含"倾听"、empathy 0.60→0.65（≤0.05 有界）、演化历史记录理由 |
| 暂停 | paused 时返回 skip/paused |
| 心跳 | `/v1/heartbeat` 后 state 显示插件在线 |
| 插件↔App 联调 | JVM 仿真插件 real 模式连接真实 App 桥接，全部断言通过 |

证据：运行日志（检查点前）见会话记录；截图：
- `reports/screen_page2.png`（当前工作区未留存）：桌面上的 WeChatAI 图标
- `reports/screen_tap.png`（当前工作区未留存）：App 首页真机截图（后台服务运行中、桥接 127.0.0.1:18765、模型 DeepSeek、人格 v1）

> 注意：`tools/e2e_out.log`（当前工作区未留存） 在挂起的那次运行中被截断为 0 字节；当时按该版本的脚本重跑得到 33/33。

## 5. 目标设备（root + Zygisk）真机插件验收清单（新版本回归）

> 以下清单供获批的目标设备验收。现有手机须先遵守 [交接归档 §0.0-9 的设备保护约束](handover/history-2026-11-to-12.md#9-接续范围与保留现场)。机主与常用分身不用于设备 E2E，普通安装脚本不可直接用作分身更新。无 root 联调机只用于 App 侧验证。
> 历史：该清单已于 2026-11-24 部署实测、2026-11-25 完成 Phase A/Phase B 验收、2026-11-26 完成 Phase C1/Phase C3 验收（见 §9~§13）；后续升级微信/插件/App 后按本清单复跑。

### 5.1 环境准备

0. 记录：机型、Android 版本、微信版本、LSPosed 版本、WAuxiliary 版本、root 方案（Magisk/KernelSU + Zygisk）。
1. root 管理器启用 **Zygisk**，重启；安装 **LSPosed（Zygisk 变体）**；
2. 安装 WAuxiliary APK（`io.github.wauxv.v1`），LSPosed 中启用并勾选**微信**作用域；
3. 强行停止微信并重新打开（或重启设备），确认 微信 → 设置 → 出现 **WAuxiliary** 入口；
4. 安装 WeChatAI App，打开一次并授权通知/自启动/电池不优化；
5. 部署插件（任选）：
   - App「设置 → 插件部署 → 部署插件」；
   - 或 `bash tools/install_on_target.sh`（adb）；
   - 或手动复制到 `/storage/emulated/0/Android/media/com.tencent.mm/WAuxiliary/Plugin/WeChatAI`；
6. 微信 → 设置 → WAuxiliary → 插件管理 → 启用 WeChatAI → 填入桥接地址/令牌 → 测试连接；
7. App 配置模型（真实大模型或本地 mock，建议先用真实 API 小流量验证）。

### 5.2 功能验收

1. **私聊**：好友发消息 → 插件日志出现"收到消息" → App 调用 LLM → 微信收到回复；回复在预期延迟内、内容自然、不分段异常；
2. **群聊**：默认未 @ 不回复；@ 我时回复并带 `[AtWx=...]`；切到"所有消息"模式验证再改回；
3. **触发规则**：白名单/黑名单/关键词/前缀各验证一次；静默时段内不回复；`/ai off` 后不回复、`/ai on` 恢复；
4. **限频**：连续快速发消息，超过每分钟限制后跳过（App 日志 reason=rate_limited）；
5. **会话暂停**：`/ai mute` / 会话列表长按开关；
6. **记忆**：多轮聊天后触发巩固 → App「记忆」页出现摘要/记忆；再问此前说过的事，AI 能通过 `memory_search` 或提示词记忆回答；
7. **人格/态度**：多轮互动后手动「立即反思」或等待阈值 → 人格版本 +1、演化历史有记录、单次变化有界；联系人档案态度值变化合理；
8. **稳定性**：杀微信/杀 App/重启手机后，后台服务与插件能恢复连接；
9. **兼容性**：记录 WAuxiliary 日志中是否有 Hook/API 异常；若微信版本超出 WAuxiliary 适配范围，说明风险。
10. **图片消息（Phase A）**：第二账号在私聊发一张图片 → 插件日志出现 `收到图片消息，已入队` 与 `已回复 渚 · 1 段 · Xms` → App 事件 `msg_type=image`、`text=[图片]`（Phase A 无 `media_path`）→ 微信收到 AI 文字回复，且回复不描述图片画面细节；
11. **表情包消息（Phase A 基线）**：第二账号发表情包 → App 收到 `msg_type=emoji`、`text=[表情包]`、无 `media_path` → 微信收到 AI 文字回复（Phase C1 升级后行为见第 18~19 步：有 `image_md5`/`image_url`，可能带 `media_path`）；
12. **文本回归**：媒体验收后再发普通文本，回复链路正常；`/ai status` 等命令仍只对文本生效；
13. **群聊媒体**：群内发图片（未 @）→ 不回复（图文消息无法携带 @，属预期限制）；
14. **图片传输（Phase B，B1）**。第二账号发送图片后，核对插件缩略图诊断、App 的「图片缓存成功」和 `/v1/debug/state.media.last_ok=true`。缓存文件按会话和内容哈希命名，随后确认文本仍可正常回复。
15. **视觉模型（Phase B，B2）**。在测试 App 中启用视觉并配置服务。UI 只有一个合并开关，同步设置 `enabled` 与 `consent`。启用时验证客观描述，关闭后验证占位回退。使用 Mock 可检查请求和提示词，真实视觉效果须另行授权后验证。
16. **降级**：视觉填错 Key/断网/图片缺失时，AI 仍正常文字回复（占位），App 日志出现 `视觉识别失败（回落占位）` 或 `图片缓存失败（回落占位）`，不崩溃；
17. **媒体缓存**。核对 `/v1/debug/state.media` 的 `last_path` 和 `last_bytes`。重启后历史文本仍为占位，DB 中只保存媒体元信息。
18. **表情包语义（Phase C1）**。发测试表情包后核对插件 `[EMOJI]` 诊断、App 的「表情包缓存成功」和 `media.last_ok=true`。视觉启用且已同意上传时，检查视觉描述进入当轮，诊断只用长度、状态和文件类型。
19. **表情包降级**：断网/视觉关闭/cdnurl 失效时，表情包事件仍正常文字回复（占位提示词），App 日志出现 `表情包缓存失败（回落占位）` 或 `视觉识别失败（回落占位）`，不崩溃；确认图片消息的 `image_url` 仍不触发任何下载（仅 emoji 允许按白名单下载）。
20. **AI 重发最近媒体（Phase C3）**：第二账号先发一张图/表情包（App 日志 `图片缓存成功`/`表情包缓存成功`），再发文本「再发一遍刚才那个表情」→ App 日志 `已附加重发媒体: emoji …B`（模型漏标记时为 `命中重发意图（模型未加标记，兜底附加媒体）`）→ 插件 trace `resp bytes=…` → `resp media n=1` → `media decoded len=…` → `media sendImage ok`，插件日志 `已重发媒体: wcai_send_….png · N B · kind=emoji`；微信侧先收到文字、约 300ms 后再收到同一张图片/表情（发送文件 sha256 应与源缓存一致）。旧插件（≤1.2.3）忽略 `reply.media`、只发文字属预期，需升级插件复测。
21. **视觉描述缓存与成本统计（C4.1/C4.3）**。在同一会话和同一视觉配置下重放相同媒体字节。首次识别后，再次处理时应增加 `cache_hits`，不增加 `api_calls` 或 Mock 的视觉调用计数。匹配依据是会话与实际字节的 SHA-256，微信 `image_md5` 不作为匹配键。跨会话复用与旧条目行为见 [已知限制 §4.4](07-limitations.md#44-视觉描述缓存与成本统计phase-c41c43-现状与限制)。
22. **媒体落库和历史重识别（C4.2/C4.4）**。当前 DB 为 v3，v1→v2 媒体列和 v2→v3 通讯录迁移分别见 [测试报告 §16](#16-phase-c42-媒体落库db-v2-c44-历史媒体重识别验收记录2026-11-27) 和 [测试报告 §18.31](#1831-12-08-通讯录同步真机验收用户确认-pass)。用 debug 历史路由核对媒体元信息。按需重识别应遵守缓存与强制刷新规则，原文件缺失计入 `missing`，过程中不触发回复或写入 L1/L2。

> Phase A 真机验收可先用 `tools/mock_llm.py`（运行方法见本报告 §6），无需真实 API Key；回复内容为 mock。
> Phase B 的 B1 可用 Mock 验证传输，B2 同样可用 Mock 验证视觉请求和描述注入。需要评估真实服务识别效果时，先取得用户授权。
> Phase C1 的表情包下载+视觉注入用 mock 即可验证（Mock 视觉返回固定描述）；真实视觉 API 复测同样需要用户临时提供 Key，不写入文件。
> Phase C3 的重发媒体用 Mock LLM 即可验证（mock 对「再发/重发/复读/再来一次/再来一张」返回带 `resend_last_media:true` 的回复）；真实主模型路径已用 DeepSeek 复测（见 §13）。

### 5.3 验收记录模板

```
日期/执行人：
目标设备：机型 / Android / root方案+Zygisk / LSPosed版本
微信版本： / WAuxiliary版本：
App构建：targetSdk 34, versionName 1.5.0 (versionCode 8) / 插件 1.3.2（构建 c3-media2）
结果：通过 X / 失败 Y
失败项与日志（App 运行日志 / WAuxiliary 日志 / logcat）：
备注：
```

## 6. 自动化资产

| 文件 | 用途 |
|---|---|
| `app/src/test/java/com/wechatai/app/core/*.kt` | core 单元测试 |
| `test/plugin-harness/` | 插件 JVM 仿真（BeanShell + MockHost + Mock 桥接） |
| `tools/mock_llm.py` | OpenAI 兼容 Mock LLM（含工具协议、巩固/反思 JSON、Phase B 视觉模式：检测到 image_url/inline_data 返回固定画面描述，`/__stats` 含 `vision` 计数；Phase C3：用户文本含「再发/重发/复读/再来一次/再来一张」时返回带 `resend_last_media:true` 的回复） |
| `test/e2e-host/` | 隔离 E2E 主机回归（模拟 ADB 与 App，真实本机回环 mock） |
| `tools/e2e_test.py` | App 设备 E2E（独立 Android 次用户） |
| `tools/build_plugin.py` | 插件 zip 打包 |
| `tools/e2e_out.log`（当前工作区未留存） | E2E 输出（检查点时为 0 字节，需重跑） |

### 日常复跑与诊断

- App JVM 复跑用 `./gradlew :app:testDebugUnitTest --rerun-tasks`。插件用本报告 §3 的 harness。媒体和路径护栏的夹具须真实进入分支，例如准备仿真用 `MicroMsg` 目录，避免空枚举让循环体从未执行。BeanShell 未定义变量等求值异常可能越过脚本内的异常处理，在 worker 外层结束当前任务。新增护栏用变异对照确认断言可失败，再复跑恢复后的源码。
- 主机 E2E 可用 `python3 -m unittest discover -s test/e2e-host -v`。设备 E2E 复用 §18.10 的参数示例、§18.24 的模拟器准备和 §18.26 的首写与退出恢复规则。每轮创建全新空白次用户，先 `am start-user -w <id>` 再切到前台。现有手机的机主和常用分身禁止运行设备 E2E 或 `connectedDebugAndroidTest`。
- 在隔离环境手动联调时，可用 `WCAI_MOCK_BIND=127.0.0.1 python3 tools/mock_llm.py 19090` 启动回环 Mock。用本轮专用的 ADB 反向映射让测试 App 访问 `http://127.0.0.1:19090/v1`，结束后只清除本轮映射。调用计数见 `/__stats`。通过测试 App 配置 Mock 地址，或在隔离环境按 [调试设置协议](02-bridge-protocol.md) 写入完整测试设置。
- 排查时按目标 Android 用户查 `WAuxiliary/Plugin/WeChatAI/plugin.log`。临时开启 `wcai_trace_enabled` 才会有 `WAuxiliary/Cache/wcai_trace.log`，结束后还原开关。App 可查「运行日志」或在获批的调试实例用桥接令牌读取 `GET /v1/debug/logs?limit=50` 和 `GET /v1/debug/state`。重发故障先确认 App 已附加媒体，再查插件发送结果。二进制 SQLite 快照用 [数据管理](04-memory-persona.md#6-数据管理) 中的 `adb exec-out`，避免经交互 shell 破坏字节。不要把凭据或原始会话内容写进验收日志。

## 6.1 Android 14/15 注意事项

- 应用 targetSdk 34；在 Android 14+ 上前台服务需要声明 `FOREGROUND_SERVICE_DATA_SYNC`（已声明）。
- Android 15+ 限制"从 BOOT_COMPLETED 启动 dataSync 类型前台服务"：本项目已在 `BootReceiver` 中捕获异常并发送"未自动启动，点按恢复"通知；如遇开机未自启，打开一次 App 即可恢复。
- 目标设备的 Zygisk/LSPosed 版本需与 Android 版本匹配；升级系统后需重装 LSPosed/WAuxiliary。

## 6.2 目标设备环境实测（2026-11-24，只读检查）

使用 `bash tools/check_target.sh` 对已接入的目标设备做只读检查，结果 **PASS=10 / WARN=2 / FAIL=0**：

| 检查项 | 结果 |
|---|---|
| 设备 | OnePlus **PJZ110**，**Android 17（SDK 37）** |
| root | **KernelSU**，`su -c id` → `uid=0(root)`（`u:r:ksu:s0`） |
| Zygisk / LSPosed | 模块 `zygisk_lsposed`、`zygisksu` 已安装 |
| WAuxiliary | `io.github.wauxv.v1` **1.2.7.r1499**，LSPosed 日志确认已注入微信进程 |
| 微信 | **8.0.65**（在 WAuxiliary 官方适配范围 8.0.44~8.0.65 内） |
| 插件目录 | `/sdcard/Android/media/com.tencent.mm/WAuxiliary/Plugin` 已存在（当前仅 demo） |
| 页大小 / ABI | 4096（4KB）/ arm64-v8a（无 16KB 对齐问题） |
| 待办 | WeChatAI App 未安装；WeChatAI 插件未部署 |

> 该检查只读，不修改设备；部署与重启微信需用户批准后执行。

## 6.3 Android 14+/15+/17 兼容加固（2026-11-24）

- **前台服务类型**：API 34+ 改用 `specialUse`（避免 Android 15+ 对 dataSync 每 24 小时 6 小时的运行时长限制），API 29~33 继续用 `dataSync`；manifest 声明 `dataSync|specialUse` 并写入 `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`。
- **权限**：新增 `FOREGROUND_SERVICE_SPECIAL_USE`；MainActivity 在 Android 13+ 请求 `POST_NOTIFICATIONS`。
- **开机限制兜底**：BootReceiver 捕获前台服务启动异常并发送"点按恢复"通知（Android 12+/15+ 限制）。
- 验证：`aapt2 dump xmltree` 确认 `foregroundServiceType=0x40000001`、specialUse 属性与权限；单元测试 8+4+11 全通过；APK 构建成功（targetSdk 34）。
- 待验证：目标设备安装后验证 specialUse 前台服务、通知权限、后台存活（部署步骤需批准）。

## 6.4 Phase B/C1/C3 新增测试资产（2026-11-25 / 2026-11-26）

- **Phase B（2026-11-25）**：App 单测新增文件：`MediaCacheTest`（9）、`LlmMultimodalTest`（7）、`VisionDescriberTest`（6）；并在 `CoreTest`/`AgentEngineTest`/`PromptBuilderTest` 中扩展图片字段解析、视觉两段式与三态提示词用例。
- 插件 harness：`MockMsg` 新增 `imgPath`/`imageMsgNull` 等图片夹具；`Harness` 的 Phase B 17 项断言覆盖字段上报、mid 兜底、本地缩略图 → base64 → JPEG 魔数、虚拟路径失败降级、`ImageMsg=null` 降级、表情包不带图片字段、`downloadImg` 未被调用护栏、探针日志不落 plugin.log。
- `tools/mock_llm.py` 视觉模式：`has_image_request()` 检测 OpenAI `image_url` / Anthropic `image` / Gemini `inline_data`，命中时返回固定描述 `MOCK_VISION_TEXT` 并累加 `stats["vision"]`；`GET /__stats` 返回 `{requests, tool_calls, consolidations, reflections, vision}`；请求日志新增 `vision` 布尔字段（base64 会截断，避免日志过大）。
- 调试接口（仅 debug 构建）：`GET /v1/debug/logs?limit=`（默认 100，范围 1..500）、`/v1/debug/state.media{last_at,last_path,last_bytes,last_ok}`，用于真机验收取证。
- **Phase C1（2026-11-26）**：App 单测新增 `MediaFetcherTest`（5 项，覆盖 **SSRF 白名单** 与 `HttpMediaFetcher` 失败语义：允许腾讯 CDN 域名、拒绝 file/ftp/localhost/IPv4/IPv6/白名单外/仿冒后缀/超长 URL、非法 URL 不发起真实网络请求）；`MediaCacheTest` +10（`storeBytes` 字节落盘、非图片/空/超限拒绝、与 Base64 路径共用魔数校验与原子写）；`AgentEngineTest` +3（表情包视觉注入/未配置/失败降级）；`PromptBuilderTest` +2（表情包有/无描述态）。插件 harness 新增 5 项表情 XML 断言（仍触发回复、上报 `image_md5`、上报清洗后 `cdnurl`、无 `media_path`、不调用 `downloadImg`）。`tools/mock_llm.py` 无需改动（复用视觉模式）；调试接口无新增，`/v1/debug/state.media` 同时覆盖图片与表情包缓存。
- **Phase C3（2026-11-26）**：App 单测新增 14 项：`AgentEngineTest` +6（resend 标记附加、无 provider/无缓存媒体、文件缺失忽略、普通回复不带媒体、提示词条件段落、意图兜底）；`CoreTest` +6（`ToolProtocol` 解析 `resend_last_media` 含缺省、`BridgeJson.replyResponse` 有/无 media、`CachedMedia` JSON 往返与容错）；`PromptBuilderTest` +2（`hasCachedMedia` 有/无条件重发段）。插件 harness +8：`MockHost` 新增 `sentImages`/`MOCK_MEDIA_BYTES` 与回复媒体模式（`media`/`media-bad`）——媒体回复文字仍发送、触发 `sendImage`、发往正确会话、媒体文件写入且字节与下发一致、重发日志、非法 base64 不发送不崩溃且文字仍发。`tools/mock_llm.py` 新增「再发/重发/复读/再来一次/再来一张」关键词 → 返回带 `resend_last_media:true` 的回复。调试接口未新增字段（沿用 `/v1/debug/logs`、`/v1/debug/state.media`）。

常用取证命令：

```bash
adb forward tcp:18765 tcp:18765
TOKEN=$(MSYS_NO_PATHCONV=1 adb shell run-as com.wechatai.app cat /data/data/com.wechatai.app/shared_prefs/wechatai_settings.xml | grep -o '"token":"[^"]*"' | cut -d'"' -f4)
curl -s -H "X-WCAI-Token: $TOKEN" "http://127.0.0.1:18765/v1/debug/logs?limit=50"
curl -s -H "X-WCAI-Token: $TOKEN" "http://127.0.0.1:18765/v1/debug/state"
```

## 7. 检查点状态

- 2026-11-23 23:58：`bash resume.sh` 已验证通过（构建/单测/插件打包/工作区干净）。
- 2026-11-24：targetSdk 恢复 34；插件 mock 模式 22/22；E2E 补齐插件↔App 联调后 33/33；targetSdk 34 构建与单测通过。
- 2026-11-25：Phase A（§10）与 Phase B（§11）真机验收通过；App 单测 63/63、插件 harness 54/54；交付 App 1.1.1 / 插件 1.1.2。
- 2026-11-26：Phase C1（§12）表情包语义真机验收通过；App 单测 **83/83**、插件 harness **59/59**；交付 App 1.2.0 / 插件 1.2.3。
- 2026-11-26（深夜）：Phase C3（§13）AI 主动重发媒体（最近图片/表情）真机验收通过；App 单测 **97/97**、插件 harness **67/67**；交付 App 1.3.0 / 插件 1.3.2。
- 2026-11-27：Phase C4.1（§14）视觉描述缓存 + C4.3 成本/延迟统计完成并真机验证（mock 视觉调用次数 4 次请求→2 次 API、重启后 0 次 API）；App 单测 **112/112**、插件 harness **67/67**；交付 App 1.4.0 / 插件 1.3.2（未改）。C2 0 号实验（§15）结论：原图仅在用户点开大图时落盘、事件处理时不可得，**C2 暂停**。
- 2026-11-27（下午）：Phase C4.2（§16）媒体落库 DB v2（真机 v1 库 99 条消息迁移后 12 列、数据不丢）+ C4.4 历史媒体重识别（history/reanalyze 接口、force 强制刷新、重启持久化）真机验收通过；App 单测 **124/124**、插件 harness **67/67**；交付 App 1.5.0 / 插件 1.3.2（未改）。
- 2026-11-27（晚）：代码审查 P1/P2 修复（§17）：P1-1/P1-2/P1-4、P2-1/P2-2/P2-5/P2-6/P2-7 + P3-9/P3-13 + 文档同步；App 单测 **124 → 169**、插件 harness **67/67（零改动）**；交付 App **1.5.1**（versionCode 9）/ 插件 1.3.2（未改）；**未部署、未真机复跑**。
- 待目标设备执行：§5 完整回归清单（新版本部署后复跑；B2/C1 真实视觉、C3 真实主模型需用户临时提供 API Key，填入设备、不写文件）。

## 9. 目标设备部署实测记录（2026-11-24，OnePlus PJZ110 / Android 17 / KernelSU+Zygisk LSPosed / 微信 8.0.65 / WAuxiliary 1.2.7）

### 已打通

1. 安装 debug APK，Android 17 上 FGS 正常（曾用 specialUse；为兼容 ColorOS 改为 dataSync，targetSdk 34 不触发 Android 15 的 6 小时限制）。
2. 插件部署到 `/sdcard/Android/media/com.tencent.mm/WAuxiliary/Plugin/WeChatAI`；WAuxiliary「插件」页能识别。
3. **WAuxiliary「插件总开关」默认关闭**，必须在 微信→设置→WAuxiliary→插件→插件设置 打开，并单独启用 WeChatAI（否则插件不会加载）。
4. 插件加载后成功连接 App：trace 证据显示 ping 200 → /v1/plugin/config 200 → /v1/heartbeat 200；App 侧 `plugin_last_seen_at` 更新；插件目录 config.prop 被同步重写（keyword 触发、owner wxid 等）。
5. App 保持后台存活：ColorOS 设置「完全允许后台行为」后，退到后台 80 秒以上仍可响应桥接（未设置时会被 `do_freezer_trap` 冻结）。

### 关键修复（部署过程中发现并解决）

- **BeanShell 兼容**：WA 运行时的 BeanShell 对 `byte[]`/数组参数存在 ClassCastException（"Cannot cast primitive value to object type [B"）；已将插件 HTTP 客户端重写为纯文本逐字符读写，不再使用 byte[]/char[] 数组参数。
- **后台冻结**：ColorOS 应用速冻无法用广播/startService 唤醒（实测无效）；正确解法是系统电池设置「完全允许后台行为」；同时保留插件的异步唤醒广播（限时 1.2s，不阻塞）作为兜底。
- **WakeReceiver/WakeService**：App 增加导出唤醒接收器/服务；广播在部分 ROM 上可能挂起，插件侧已放入独立线程限时等待。

### 待完成

- 真实微信消息自动回复验收：**已通过（2026-11-24 19:54）**。第二账号发送「小满测试 finale」，App 记录事件并调用 Mock LLM，微信聊天中出现回复「你好呀，我是小满，刚看到消息。」（截图 reports/target_reply_success_chat.png）。
- **部署坑（已解决）**：WAuxiliary 会缓存已编译插件脚本，仅修改 src 文件不生效；需提升插件版本 + 修改 main.java + 整目录重推 + 重启微信，才会加载新代码（v1.0.2 实测生效）。
- 下一步：多轮消息触发记忆巩固/摘要、人格反思、App 重启持久化、群聊 @ 测试。
### 多轮记忆 / 人格 / 重启持久化验收（2026-11-24 20:15，Mock LLM）

- 多轮消息：messages 9→37；回复正常；记忆 8 条（咖啡/猫/爬山/考试等），摘要随新内容更新；态度 affinity 0.90、trust 0.74、stance「亲近的朋友」；人格 v1→v3（warmth 0.55→0.61、empathy 0.60→0.70，单步≤0.05 有界），narrative/style 生成。
- 反思：mock reflections=3；新对话不足时手动 reflect 返回 evolved=false（证据门槛生效）。
- 重启持久化：force-stop 后重启，messages/memories/summary/persona/attitude 完整保留；FGS 正常；微信重启后插件自动重连并心跳。
- **已知限制**：极短时间内连发多条消息（约 1 秒 4 条）时 WA 回调可能只触发部分消息（实测 3/4），且插件串行处理带来延迟；单条或间隔发送正常。后续可在插件侧增加批量/回调补漏处理。
- 插件 v1.0.3：trace 文件写入改为可配置（默认关闭），减少 sdcard I/O。
### 真实 DeepSeek + 后台延迟修复 + 干净记忆测试（2026-11-24 23:15）

- **真实模型**：DeepSeek（OpenAI 兼容，deepseek-chat）。真实微信消息自动回复验证通过。
- **延迟问题**：曾出现回复延迟数十秒；根因是 ColorOS 在等待窗口冻结微信进程。修复：
  1. 微信应用耗电管理设为「完全允许后台行为」；
  2. 插件 v1.0.4 在"收到消息→等待 App 回复→发送回复"期间持有 PARTIAL_WAKE_LOCK（最长 180s）。
  实测息屏后台场景：消息入库到回复入库约 2 秒。
- **记忆巩固提示词修复（C 阶段）**：
  - 摘要只描述对方（用户）的信息、关系与未完成话题，不记录 AI 自述；
  - 记忆提取仅使用对方消息（代码层过滤 isSelf），明确不提取 AI 自我介绍/寒暄；
  - 新增单测 `extractPromptOnlyUsesPeerMessages`。
- **干净记忆测试**：清空数据后，用真实微信说"养了猫叫糯米 / 喜欢冰美式 / 下周三去杭州出差"。结果：
  - L1 记忆仅 2 条：糯米、冰美式（无 AI 自述噪声）；
  - 摘要干净，包含杭州出差与糯米照看话题；
  - DeepSeek 在后续回复中自然引用"糯米"（"糯米怎么办，找人帮忙照看吗？"），证明真实记忆被使用；
  - 小问题：杭州出差未写入 L1 记忆（摘要已包含），后续可调提取阈值/提示。

## 10. Phase A 图片/表情包真机验收记录（2026-11-25）

**环境**：OnePlus PJZ110 / Android 17（SDK 37）/ KernelSU + Zygisk LSPosed / 微信 8.0.65 / WAuxiliary 1.2.7.r1499.4dcd678；App **1.0.1**（versionCode 2，debug）；插件 **1.0.8**；Mock LLM（`tools/mock_llm.py 19090`，adb reverse）。

**步骤与结果**：

1. 插件加载（plugin.log）：`WeChatAI 微信智能体 v1.0.8 已加载 · 构建 media-b · 桥接 127.0.0.1:18765 · 登录 wxid_43xuohs6jj0t22`，随后 `WeChatAI 已从 App 同步配置`；
2. 第二账号（wxid_lj6mn43zqmhi29）私聊依次发送图片 / 表情包 / 文本，插件日志：

```
18:33:15 WeChatAI 收到图片消息，已入队: wxid_lj6mn43zqmhi29 · msgId=10149792
18:33:17 WeChatAI 已回复 渚 · 1 段 · 633ms
18:33:23 WeChatAI 收到表情包消息，已入队: wxid_lj6mn43zqmhi29 · msgId=10149794
18:33:25 WeChatAI 已回复 渚 · 1 段 · 595ms
18:33:32 WeChatAI 已回复 渚 · 1 段 · 605ms   ← 文本消息
```

3. App 侧（`/v1/ping` + SQLite）：`replies_today=4`、`messages=8`；messages 表包含 `[图片]` → AI 回复、`[表情包]` → AI 回复、`文本回归测试` → AI 回复；
4. 微信聊天窗口实际收到对应文字回复（用户确认）。

**结论**：Phase A 通过。图片/表情包以占位标记走完整链路并正常文字回复；文本链路不回归；群聊未 @ 的媒体不触发（设计如此）。

**本轮发现并修复的问题**：

- WAuxiliary 会**按插件 version 缓存已编译脚本**：只改 `main.java`/`src` 不升 version，微信重启后仍运行旧代码（两轮现象完全一致，v1.0.5→1.0.6 升版后强制重编译才验证通过，后续 1.0.7/1.0.8 同理）；
- WA `downloadImg` 与 BeanShell 多线程不兼容：后台线程调用会卡在解释器锁（ANR trace：`Thread-6 Blocked waiting to lock held by Thread-5`），worker 被拖死 → 最终改为「只占位、不下载」，`media_path` 预留 Phase B；
- v1.0.4 起存在的 scheduler 线程与 worker 争抢 BeanShell 解释器锁问题：scheduler 在 `Thread.sleep(60000)` 期间持锁，worker 随机被阻塞（实测表情包/文本延迟超过 1 分钟）。v1.0.8 改为**单线程 worker + 队列 poll(60s) 空闲 tick** 后，本次实测三条消息均在 700ms 内回复。

## 11. Phase B 图片传输 + 视觉模型真机验收记录（2026-11-25）

**环境**：OnePlus PJZ110 / Android 17（SDK 37）/ KernelSU + Zygisk LSPosed / 微信 8.0.65 / WAuxiliary 1.2.7.r1499.4dcd678；App **1.1.1**（versionCode 4，debug）；插件 **1.1.2**（加载构建标记 `image-b1c`）；桥接 127.0.0.1:18765；Mock LLM（`tools/mock_llm.py 19090`，adb reverse）。B2 阶段临时使用用户提供的真实 DeepSeek 官方 API Key（`sk-***`，仅会话内填入设备，不写入仓库/文档/日志）。

**自动化基线（2026-11-25 全绿）**：

- App：`./gradlew :app:testDebugUnitTest --no-daemon` → **63/63**（Phase A 33 → Phase B 63，新增 MediaCacheTest 9 / LlmMultimodalTest 7 / VisionDescriberTest 6 及既有测试扩展）；
- 插件：`bash test/plugin-harness/run.sh mock` → **54/54**（Phase A 37 + Phase B 17）。

### 11.1 B1：图片传输真机验收（2026-11-25 21:26 探针 + 21:44 验收）

1. **探针结论**（真机，第二账号 wxid_lj6mn43zqmhi29 发图）：
   - 图片消息 XML 的 `cdnbigimgurl`/`cdnmidimgurl` 是新版 CDN **key**（形如 `305f0201...`），不是 http URL；`getBigImgUrl()`/`getMidImgUrl()` 返回该 key；
   - `ImageMsg.getKey()` 返回 32 hex AES key（本阶段未用于解密，仅保存备用）；
   - `msgInfoBean.getImgPath()` 返回虚拟路径 `THUMBNAIL_DIRPATH://th_<hash>`；
   - 微信原图 `<md5>.jpg` 实测为 wxgf 私有 HEVC 格式（38 字节头 + 标准 HEVC Annex-B：VPS/SPS/PPS/IDR），本阶段不解码；
   - 缩略图 `th_<hash>` 是已解密 JPEG（约 120~180px），可作视觉输入。
2. **插件 v1.1.2 方案**（不调用 WA `downloadImg`、不联网、不新增线程）：图片消息时提取 `image_md5`/`image_url`（big→mid 兜底）/`image_key`；在唯一 worker 线程内把 `THUMBNAIL_DIRPATH://th_<hash>` 解析为 `/data/data/com.tencent.mm/MicroMsg/<账号hash>/image2/<hash前2位>/<hash第3-4位>/th_<hash>`（枚举 MicroMsg 下账号目录，最多 6 次×250ms 重试），流式读取（≤900KB）、校验 JPEG/PNG/GIF 魔数后 base64，作为可选字段 `image_b64` + `image_mime` 上报；找不到/失败则不带，App 回落占位。
3. **App 1.1.1 方案**：BridgeJson 解析可选字段（空串→null；`image_b64` >1,600,000 字符 / `image_url` >4096 / md5/key >128 丢弃）→ Base64 解码 → 魔数校验（JPEG/PNG/GIF/WEBP）→ 解码后 >1.2MB 丢弃 → 原子写 `<cacheDir>/media/img_<md5或eventId>.<ext>`（`.part`→rename）→ trim（≤40 文件且 ≤32MB）→ `ChatEvent.mediaPath`；失败记 WARN 并回落占位。DB 仍 schema v1，媒体不落库。
4. **新增调试接口（仅 debug 构建）**：`GET /v1/debug/logs?limit=`（默认 100，范围 1..500）返回内存运行日志；`/v1/debug/state` 新增 `media{last_at,last_path,last_bytes,last_ok}`。
5. **验收证据（2026-11-25 21:44，真实微信图片消息经真实桥接）**：

```text
插件日志:
WeChatAI 图片本地命中: /data/data/com.tencent.mm/MicroMsg/e3d77943.../image2/e4/1d/th_e41d15... · b64Len=9768

App 日志:
图片缓存成功: /data/user/0/com.wechatai.app/cache/media/img_f62beb4ca19a5f9ed696592951707aa5.jpg · 7324B · jpg

/v1/debug/state:
media.last_ok=true

微信侧:
图片消息 → AI 文本回复 635ms；随后文本消息回归 652ms
```

6. **结论**：B1 通过。插件不下载原图、App 私有缓存正确（缓存文件与微信缩略图 sha256 一致）；失败/缺失路径均由单测与 harness 覆盖并回落占位。

### 11.2 B2：视觉模型真机验收（2026-11-25）

- **配置**：App「模型」页视觉模型区开启「启用视觉」+「同意上传图片」，接口类型 OpenAI 兼容，Base URL/模型指向 DeepSeek 官方 API 的 `deepseek-flash`，`maxTokens=900`；主模型使用用户真实 Key（Key 仅存在于设备 shared_prefs，测试结束未写入任何文件）。
- **注入方式**：合成图片事件经真实桥接 `127.0.0.1:18765` 注入（不改插件、不依赖微信发图），验证完整 App 链路：BridgeJson → MediaCache → 视觉 API → PromptBuilder → 主模型。
- **结果**：

```text
App 日志:
视觉识别成功: 这张图片的客观描述如下：主体：一位Q版（Chibi）风格的二次元女孩…蓝色长发…女仆头饰…尾鳍…

主模型回复:
这个小蓝毛女仆好可爱，敬礼的姿势加上围裙上的小鲸鱼，有点戳到我。你是刷到觉得可爱，还是最近在补番解压呀？

engine:
provider=DeepSeek model=deepseek-flash latency=1482ms（端到端 4.76s）
```

- **说明**：回复准确描述了画面（Q 版蓝发女仆、敬礼、围裙小鲸鱼），没有编造识别结果之外的细节；主模型仍是原 provider + 原人格提示词。
- **Mock 视觉服务验证请求格式**（不消耗真实 API）：视觉请求体含 `data:image/jpeg;base64,`（OpenAI `image_url`），主模型提示词含视觉描述；`/__stats` 的 `vision` 计数递增。
- **真实微信图片验收（第二账号发图，2026-11-25 22:06，发现并修复 1 个问题）**：
  - 链路：插件日志 `收到图片消息` + `图片本地命中: …/image2/6b/be/th_6bbeaa965dbce6893211f7916c310685 · b64Len=6560` → App `图片缓存成功: /data/user/0/com.wechatai.app/cache/media/img_9cb50d6a94922bff9fcdb04ba2117ea8.jpg · 4919B` → `视觉识别成功: 图片主体是前景中盛开的白色花枝与枝条，背景是层叠的深色连绵山脉…`；缓存文件与微信缩略图 sha256 一致（`f734efcc…`，4919B，68×120 JPEG）。
  - **首次回复跑偏**：用户连发多张图时，主模型回复「这次三张图好像没加载出来，我这边显示空白…」。根因：历史对话中积累多条 `[图片]` 占位文本，主模型把历史占位与本条图片混淆，忽略了系统提示词里的视觉描述。
  - **修复**：① 视觉识别结果同时附在**当前用户消息文本**（`[图片]（图片内容：<识别结果>）`）；② 提示词明确「你确实已经看到图片，禁止说看不到/没加载出来/显示空白，也不要让对方重发」，并说明「历史里的 [图片]/[表情包] 只是旧消息占位，与本条图片无关」。
  - **修复后复测**（同一张真实图片字节 + 真实 DeepSeek API，经真实桥接）：`视觉识别成功: 图片主体是前景中盛开的白色花枝与枝条，背景是层叠的深色连绵山脉…`；主模型回复「这张舒服，白花配着后面的山，虽然有点糊但很有那种山里的安静劲儿。是你爬山路上拍的？」；端到端 4.54s，无编造。
- **降级路径**：视觉未配置/未同意/文件缺失/HTTP 错误/空描述均回落 Phase A 占位提示词（原有"看不到画面/不要编造"文案不变），单测逐条覆盖；真机先 mock 后真实 API，未出现崩溃或阻塞。
- **结论**：B2 通过。

### 11.3 本轮发现与处理

- **WA `downloadImg` 仍不可用**：Phase B 坚持不调用；图片通道改为读取微信本地已解密缩略图（B1），不联网、不新增线程。
- **image_url 不是 URL**：新版微信 CDN key，App 无法直接 HTTP 下载；AES 解密（AES-128-ECB/PKCS7，key=32hex aeskey）本阶段未走通（无可用密文样本），App 仅解析保存备用。原图 wxgf/HEVC 本阶段不解码。
- **BeanShell 兼容**：图片读取使用 `java.io.File`/`FileInputStream`/`ByteArrayOutputStream`；`byte[]` 只作局部变量，不能作脚本方法参数/返回值；不使用 `java.nio.file.Paths.get`（插件环境不可用）；所有图片处理在单 worker 内完成。
- **缩略图依赖**：必须微信已缓存缩略图；找不到时插件静默降级、App 回落占位，已在 harness 用真实 JPEG 夹具与虚拟路径失败用例覆盖。
- **历史占位干扰当前视觉（真实发图时发现）**：用户连发多图时，历史里的多条 `[图片]` 占位会让主模型误判「三张图没加载出来」并忽略视觉描述。已通过「识别结果附带当前消息文本 + 提示词禁止说看不到 + 历史占位与本条无关」修复并真机复测（详见 §11.2）。
- **测试计数**：App 单测 Phase A 33 → Phase B 63；插件 harness 37 → 54（+17）。
- **文档口径修复**：§4 的 E2E 32/32 与 33 矛盾统一为 **33/33**（34 个 `check()` 调用点含 1 个异常兜底）。

## 12. Phase C1 表情包语义真机验收记录（2026-11-26）

**环境**：OnePlus PJZ110 / Android 17（SDK 37）/ KernelSU + Zygisk LSPosed / 微信 8.0.65 / WAuxiliary 1.2.7.r1499.4dcd678；App **1.2.0**（versionCode 5，debug）；插件 **1.2.3**（构建标记 `emoji-c1`）；桥接 127.0.0.1:18765；Mock LLM（`tools/mock_llm.py 19090`，adb reverse，视觉模式返回固定描述）。真实视觉 API 已复测通过（2026-11-26，用户临时提供 DeepSeek Key，测试后已从设备清除）：视觉准确识别表情包（中老年男性、黑络腮胡、白色圆环头箍、紫色外衣），主模型回复「这是好事啊——所以是什么好事，说来听听？」，端到端 5.35s。

**自动化基线（2026-11-26 全绿）**：

- App：`./gradlew :app:testDebugUnitTest --no-daemon` → **83/83**（Phase B 63 + C1 新增 20）；
- 插件：`bash test/plugin-harness/run.sh mock` → **59/59**（Phase B 54 + C1 新增 5）。

### 12.1 真机探针：表情包消息 XML（2026-11-26）

第二账号 wxid_lj6mn43zqmhi29 发表情包，插件日志/探针确认：

- `msg_type=emoji` 原始 XML 含 `md5` 与 `cdnurl`；
- `cdnurl` 是 **http 明文直链**（形如 `http*#*//vweixinf.tc.qq.com/110/20401/stodownload?m=<md5>&filekey=...`，XML 里 `*#*` 是 `:` 的转义），**免鉴权可直接下载**，返回明文 PNG/JPEG/GIF：同一样本实测 PNG 300×287 138KB，另一枚返回 JPEG 64854B；
- 本地 `/data/data/com.tencent.mm/MicroMsg/<账号>/emoji/<md5>` 缓存文件是**加密的（文件头随机）**，本阶段不使用；
- 与图片消息不同：图片消息的 `image_url` 是 CDN key（非 URL），表情包的 `image_url` 才是可下载直链。

### 12.2 验收步骤与结果

1. 插件加载：`WeChatAI 微信智能体 v1.2.3 已加载 · 构建 emoji-c1 · 桥接 127.0.0.1:18765`；
2. 第二账号私聊发送表情包，插件日志：

```text
[EMOJI] rawLen=1764 md5=78c34c56324a85f32a983c9a3a12074b urlLen=324 urlHost=vweixinf.tc.qq.com
WeChatAI 收到表情包消息，已入队: wxid_lj6mn43zqmhi29 · msgId=...
WeChatAI 已回复 渚 · 1 段 · 1496ms
```

3. App 侧日志（`/v1/debug/logs`）：

```text
表情包缓存成功: /data/user/0/com.wechatai.app/cache/media/img_78c34c56324a85f32a983c9a3a12074b.jpg · 64854B · jpg
视觉识别成功: ...
```

4. `/v1/debug/state.media.last_ok=true`；Mock LLM 请求日志确认视觉请求体含 `data:image/...;base64,`（OpenAI `image_url`），主模型请求随后正常回复；
5. 微信侧实际收到 AI 文字回复（用户确认）；随后文本消息回归正常。

**结论**：Phase C1 通过。表情包消息从"仅占位"升级为"可下载图案 + 视觉识别 + 主模型自然回应"；失败路径全部回落 Phase A 占位文案，不阻塞、不崩溃；图片消息的 CDN key 仍不下载。

### 12.3 本轮发现

- **cdnurl 直链可用**：表情包 CDN 直链免鉴权、http 明文，可直接下载；无需 AES 解密、无需 WA `downloadImg`。
- **本地 emoji 缓存加密**：`MicroMsg/<账号>/emoji/<md5>` 文件头随机、非明文图片，本阶段未使用。
- **GIF/动图限制**：动图表情以原始字节交视觉 API，部分 provider 可能不支持 → 按失败降级；静态 PNG/JPEG 已实测（PNG 300×287、JPEG 64854B）。
- **SSRF 白名单**：App 仅下载 `.qq.com/.qpic.cn/.weixin.qq.com/.wechat.com/.gtimg.cn/.tencent.com` 后缀域名；非白名单域名的合法表情包主机会降级，属已知取舍（见 `docs/07-limitations.md` §4.2）。
- **真实视觉 API 复测通过（2026-11-26）**：用户临时提供 DeepSeek Key（不写入仓库/文档，测试后已从设备清除）。合成表情事件（真实表情包 PNG 138KB，image_b64 注入）→ App `表情包缓存成功 … img_041e65dd….png · 138429B` → `视觉识别成功: 主体：中老年男性特写…黑色络腮胡…白色圆环状头箍…紫色外衣…` → 主模型回复「这是好事啊——所以是什么好事，说来听听？」（engine=DeepSeek/deepseek-flash，端到端 5.35s，无编造）。
- **测试计数**：App 单测 Phase B 63 → C1 83（+20）；插件 harness 54 → 59（+5）。

## 13. Phase C3 AI 主动重发媒体真机验收记录（2026-11-26）

**环境**：OnePlus PJZ110 / Android 17（SDK 37）/ KernelSU + Zygisk LSPosed / 微信 8.0.65 / WAuxiliary 1.2.7.r1499.4dcd678；App **1.3.0**（versionCode 6，debug）；插件 **1.3.2**（构建标记 `c3-media2`）；桥接 127.0.0.1:18765；Mock LLM（`tools/mock_llm.py 19090`，adb reverse）；真实主模型 DeepSeek（临时 Key，`sk-***`，仅会话内填入设备，测试后已清除）。

**自动化基线（2026-11-26 全绿）**：

- App：`./gradlew :app:testDebugUnitTest --no-daemon` → **97/97**（Phase C1 83 + C3 新增 14）；
- 插件：`bash test/plugin-harness/run.sh mock` → **80/80**（Phase B 54 + C1 5 + C3 8 + §17.6 大响应回归 4 + §17.13 文件名清洗 5 + §17.14 过期媒体清理 4）。

### 13.1 实现要点

1. **App 记忆最近媒体**：`MediaCache` 成功缓存后，`AppContainer.rememberLastMedia` 把 `CachedMedia(path,kind,mime,md5,at)` 写入 DB `kv` 的 `media_last_<talker>`（kind=image|emoji；文件仍在私有 `cache/media/`，DB 不含字节）。
2. **提示词**：`PromptContext.hasCachedMedia=true` 时系统提示词新增「## 重发媒体（可选；用户明确要求时必须执行）」段，要求模型在 reply JSON 输出 `resend_last_media:true`，含示例、禁止只在文字里答应、用户再要就再发。
3. **App 附加媒体**：`ToolProtocol` 解析 `resend_last_media`；命中且本地缓存文件有效（`isFile`、0<size≤500KB）时重新读取文件并 Base64 编入 `reply.media`（最多 1 项）。模型漏标记但用户文本含「再发/重发/复读/再来一次/再来一张」时兜底附加，日志 `命中重发意图（模型未加标记，兜底附加媒体）`。
4. **桥接响应**：`BridgeJson.replyResponse` 在 `action=reply` 且 media 非空时输出 `reply.media:[{kind,mime,md5,b64}]`（b64 不截断）；普通文本回复不带该字段。
5. **插件发送（1.3.2）**：`wcaiHandleAppResponse` 解析 `reply.media` → Base64 解码（限 b64≤900,000 字符、解码后≤700,000 字节）→ 写插件 `cacheDir/wcai_send_<md5>.<ext>` → 调用 WA `sendImage(talker, path)`；一次最多发 1 张；文字与媒体之间间隔 300ms；失败仅记日志、不影响文字回复。
6. **大响应 bug 修复（验收中发现，重要）**：插件 `Http.java` 原实现用「逐字符解释执行」读取 HTTP 响应，响应体含媒体 base64（约 188KB）时会卡死 worker，导致 App 的文字和媒体回复都收不到（真实微信侧表现为完全不回复）。修复为**分块读取字节（局部 `byte[16KB]`）+ 一次性 UTF-8 解码**，4MB 上限不变；修复后 188,439 字节响应约 90ms 读完。该修复对今后所有大响应都有效。

### 13.2 真机 E2E 证据

1. **Mock 视觉/主模型 E2E（23:09）**：用户在微信发送「再发一遍刚才那个表情」→ 插件 trace 与插件日志：

```text
POST /v1/event
resp bytes=188310（约 90ms）
resp media n=1
sendText ok
media decoded len=138429
media file=…/Cache/wcai_send_041e65dd….png exists=true len=138429
media sendImage ok

WeChatAI 已回复 渚 · 1 段 · 93ms
WeChatAI 已重发媒体: wcai_send_041e65dd….png · 138429B · kind=emoji
```

发送文件 sha256 与源表情包完全一致（`87cf8c54…`）。

2. **真实 DeepSeek 主模型 + 真实微信 E2E（23:15）**：用户再次发送同一句 → App 日志与插件 trace/日志：

```text
App:
已附加重发媒体: emoji 138429B
回复(DeepSeek/deepseek-flash, 1484ms)（2 段：「好，再发一次～」「这是最后一遍啦，再点我要收费了（开玩笑）」）

插件 trace:
resp bytes=188439
resp media n=1
sendText ok 0/1
media sendImage ok

插件日志:
WeChatAI 已回复 渚 · 2 段 · 1534ms
WeChatAI 已重发媒体: … · 138429B
```

3. **真实 API 合成事件（兜底路径）**：模型未输出 `resend_last_media` 时，App 命中意图兜底并附加媒体（`media_count=1`），日志 `命中重发意图（模型未加标记，兜底附加媒体）`，验证「用户明确要求时一定发」。
4. **取证说明**：本次未收集截图、未做用户确认；插件 trace 与插件/App 日志为验收证据。测试结束后已恢复 Mock 配置、关闭 trace、清除临时 Key。

**结论**：Phase C3 通过。用户明确要求重发时，AI 能把本会话最近一次缓存的图片/表情真正再发一次；文字回复不受媒体链路影响；失败/超限/旧插件均安全降级为纯文字；插件大响应读取修复同时消除了「含媒体回复卡死」的严重缺陷。

**限制（详见 `docs/07-limitations.md` §4.3）**：一次最多 1 张；源文件 ≤500KB（插件 b64≤900,000 字符、解码后≤700,000 字节）；只重发本会话最近一次缓存媒体，trim/系统清理后回落纯文字；意图兜底为关键词匹配，可能在其它语义下误触发；不重发未缓存/更早历史媒体；插件发送失败只记日志、不重试。

## 14. Phase C4.1 视觉描述缓存 + C4.3 成本/延迟统计验收记录（2026-11-27）

**环境**：OnePlus PJZ110 / Android 17（SDK 37）/ KernelSU + Zygisk LSPosed / 微信 8.0.65 / WAuxiliary 1.2.7.r1499.4dcd678；App **1.4.0（versionCode 7，debug）**；插件 **1.3.2**（C4 未改插件，仍为「构建 c3-media2」）；桥接 127.0.0.1:18765；Mock LLM（`tools/mock_llm.py 19090` + `adb reverse`），主模型与视觉均指向 mock。

**自动化基线（2026-11-27）**：

- App：`./gradlew :app:testDebugUnitTest --no-daemon` → **112/112**（Phase C3 97 + C4 新增 15：`VisionDescCacheTest` 8、`AgentEngineTest` +6、`VisionDescriberTest` +1）；
- 插件：`bash test/plugin-harness/run.sh mock` → **67/67**（C4 未改插件，与 C3 一致）。

### 14.1 实现要点

1. **缓存存储（不迁移 DB）**：复用 DB `kv` 表，key = `vision_desc_<图片内容标识>`，value = `{desc, provider_type, provider_base_url, model, latency_ms, prompt_tokens, completion_tokens, at}` JSON；**C4.1 阶段 DB 仍为 schema v1**（实测 `PRAGMA user_version=1`），不新增表/列（C4.2 起 DB 升 v2，见 §16）。
2. **缓存 key**：优先插件上报的 `image_md5`（表情包为资源 md5，跨消息稳定）；缺失时用本地媒体文件内容 SHA-256 前 32 hex（内容寻址）；两者都不可得则不缓存。
3. **失效维度**：命中要求 provider 类型 + BaseURL（去尾斜杠）+ model 与当前视觉配置完全一致；换模型/换服务商/换 BaseURL 视为 miss，成功后覆盖为新值。
4. **命中路径**：`AgentEngine.resolveImageDescription` 先查缓存，命中直接返回描述（日志 `视觉描述缓存命中: …`），**不调用视觉 API**；失败/空描述不写缓存（`视觉识别失败（回落占位）` 行为不变）。
5. **统计（C4.3）**：`VisionOutcome(hit|miss|fail, latencyMs, promptTokens, completionTokens, descChars)` 回调 → `AppContainer.EngineState` 累计；`/v1/debug/state.vision` 输出 `requests/cache_hits/api_calls/failures/latency_ms_total/prompt_tokens/completion_tokens/last_at/last_latency_ms/cache_enabled`。token 用量来自 `LlmResponse.usage`（OpenAI `prompt_tokens/completion_tokens`、Anthropic `input_tokens/output_tokens`、Gemini `usageMetadata`），**只累计真实 API 调用**，缓存命中不计入耗时/token。
6. **单测覆盖**：缓存 JSON 往返/损坏 JSON/空描述/空 key/换 provider/换 model/换 BaseURL/存储异常/覆盖写；引擎命中不调 describer、miss 写缓存且二次命中、失败不缓存、换模型失效、无 md5 用文件哈希、旧式 `ImageDescriber` lambda 仍可缓存；`LlmVisionDescriber.describeDetailed` 返回 usage/latency 且 `describe` 兼容委托。

### 14.2 真机验证（合成事件经真实桥接，Mock 视觉）

1. **调用次数对比（首次运行）**：4 个媒体事件（图片同 md5 ×2、表情包同 md5 ×2）→ `mock /__stats.vision` 增量 **2**（只有 2 次真实视觉调用），App `/v1/debug/state.vision`：

```json
{"requests":4,"cache_hits":2,"api_calls":2,"failures":0,"latency_ms_total":22,"prompt_tokens":200,"completion_tokens":100,"cache_enabled":true}
```

App 日志：第 1 张 `视觉识别成功: …`、第 2 张 `视觉描述缓存命中: …`；表情包同样。
2. **DB 持久化**：拉取 `databases/wechatai.db` 校验 `PRAGMA user_version=1`；`kv` 中 `vision_desc_*` 共 2 条，含 `desc/model/latency_ms/prompt_tokens/completion_tokens/at`。
3. **跨进程有效**：`am force-stop com.wechatai.app` → 重新启动 → 注入同 md5 图片/表情事件 → `mock /__stats.vision` 增量 **0**；`state.vision = {"requests":2,"cache_hits":2,"api_calls":0,...}`。
4. **1.4.0 合成事件回归**：文本消息正常回复；新图片（新 md5）调用视觉、同图第二次命中（mock vision 增量 2 = 新图片 + 新表情）；表情包正常；C3 重发文本返回 `reply.media` 1 项（kind=emoji、mime=image/png、b64 非空），`state.media.last_ok=true`。
5. **真实微信回归（2026-11-27 13:16–13:17，第二账号 wxid_lj6mn43zqmhi29，Mock LLM/视觉，插件 1.3.2 未改）**：
   - 文本「在吗」→ App 日志 `收到消息` → `回复(Mock LLM/mock-model, 18ms)`；插件日志 `WeChatAI 已回复 渚 · 1 段`；
   - 图片 → 插件 `图片本地命中: …/image2/f7/a1/th_f7a1234b…` → App `图片缓存成功` + `视觉识别成功` → 回复（71ms）；DB 新增 `vision_desc_4e4fca753d7af9e4311a1b3b9816eeb6`（latency 42ms、prompt/completion=100/50）；
   - 表情包 → 插件 `[EMOJI] rawLen=1764 md5=d15bfd82dee962dde42d4f8a19404124 urlLen=324 urlHost=vweixinf.tc.qq.com` → App `表情包缓存成功`（GIF 61,723B）+ `视觉识别成功` → 回复（377ms）；DB 新增 `vision_desc_d15bfd82dee962dde42d4f8a19404124`（latency 50ms）；
   - 「再发一遍刚才那个表情」→ App `已附加重发媒体: emoji 61723B` → 插件 `WeChatAI 已重发媒体: wcai_send_d15bfd82….gif · 61723B · kind=emoji`（13:17:36 文字、13:17:37 媒体），微信侧收到同一表情；
   - 统计：本次真实回归 `state.vision` 增量 requests=2、api_calls=2、cache_hits=0（均为新内容）；累计 `{"requests":5,"cache_hits":1,"api_calls":4,"failures":0,"latency_ms_total":100,"prompt_tokens":400,"completion_tokens":200}`；App 无 ERROR、插件无发送失败。
6. **说明**：C4.1 缓存验证 = 可控合成事件（同 md5 两次）+ 真实微信回归（真实图片/表情各写入 1 条缓存）；Mock LLM/视觉无需真实 Key；C2 已暂停（见 §15），未做原图对比。

**结论**：C4.1/C4.3 通过：同一内容（同 md5 / 同文件哈希）的重复视觉查询不再调用视觉 API，缓存跨 App 重启有效，DB 未迁移；成本/延迟可在 `/v1/debug/state.vision` 观测。插件零改动、协议不变（仍 v1）。

**限制与已知取舍（详见 `docs/07-limitations.md` §4.4）**：缓存无 TTL、条目数随图片数增长（kv 表，清数据清空）；统计为内存计数，App 重启清零；`image_md5` 稳定性取决于微信（同一图片重复发送可能产生不同 md5，此时缓存不命中——收益主要来自同一内容重复出现/表情包资源 md5 稳定）；缓存 value 中描述为明文，仅存于 App 私有 DB。

## 15. 附录：Phase C2（wxgf 原图解码）0 号实验结论（2026-11-27，C2 暂停）

**问题**：微信原图（wxgf/HEVC）能否在插件处理消息事件时读取？原任务假定路径为 `MicroMsg/<账号hash>/image2/<md5前2位>/<md5第3-4位>/<md5>.jpg`。

**方法**：第二账号（wxid_lj6mn43zqmhi29）发图 → PC 每 2s 轮询 `image2` 目录（root 只读）+ 抓 App/插件日志拿 md5/缩略图 hash；分「未查看」「点开后」两阶段记录；第三轮同时记录微信前台焦点变化以对齐点开时刻。

**结果（3 轮）**：

| 轮次 | 收图 | 未查看阶段 | 点开证据 | 原图/hd 落盘 |
|---|---|---|---|---|
| 1 | 12:47:34 | ~51s 内无原图 | 12:48:2x 点开（用户 12:48:42 反馈） | 12:48:25.71 · 39,162B wxgf |
| 2 | 12:52:51 | 12:53:03–12:55:00 无 | 实际点开较晚（CUE→落盘 138.6s） | 12:57:26.38 · 116,492B（ICC 前缀） |
| 3 | 12:58:58 | 12:59:07–13:00:26 无 | **焦点切到 `…gallery.ImageGalleryUI` 13:00:42.134** | **mtime 13:00:41.996（点开瞬间 <0.5s）** |

**关键结论**：

1. **路径修正**：原图在 `image2/<缩略图 hash>/<缩略图 hash>.jpg`（`getImgPath()` 的 `THUMBNAIL_DIRPATH://th_<hash>` 去掉 `th_` 前缀）；**不是** `<image_md5>.jpg`（3 轮 md5 路径均不存在）。
2. **时机修正**：原图/hd 只在**设备使用者点开大图**时由微信瞬时落盘（第三轮 <0.5s），未查看时不出现、不会后台自动下载。插件在收图后 <1s 即处理事件 → **事件处理时原图必然不存在**，C2「原图优先」对当前消息不可行。
3. **格式修正**：抽检 12 个 wxgf 样本（7KB~116KB），结构 = `"wxgf"` + 可变长头（实测 29/34/38/42B…及 ICC 前缀 607/613/697B）+ Annex-B；自首个 `00 00 00 01 40 01`（VPS）起为 VPS(32)/SPS(33)/PPS(34)/IDR(19)。解析器不能写死 38 字节，必须搜索 VPS 并校验序列（若未来有数据源）。
4. **附带发现**：同刻还会生成 `th_<hash>hd`（普通 JPEG，约缩略图 3× 线性尺寸，如 120×104→349×303、56×125→163×364），若未来做「原图回补」可作解码失败时的即时降级。
5. **决策**：按用户确认 **暂停 C2 主链路**（不凭假设实现），转 C4；12 个离线样本已在验证后按用户要求清理（仓库外不保留微信原图），格式/时机/路径结论保留在本文档与 HANDOVER，需要时可按本附录方法重新采集。

## 16. Phase C4.2 媒体落库（DB v2）+ C4.4 历史媒体重识别验收记录（2026-11-27）

**环境**：同 §14（OnePlus PJZ110 / Android 17 / KernelSU+Zygisk LSPosed / 微信 8.0.65 / WAuxiliary 1.2.7；App **1.5.0**（versionCode 8，debug）；插件 **1.3.2**（未改）；Mock LLM/视觉；真实桥接 127.0.0.1:18765）。

**自动化基线（2026-11-27）**：

- App：`./gradlew :app:testDebugUnitTest --no-daemon` → **124/124**（C4.1 112 + C4.2/C4.4 新增 12：`AgentEngineTest` +6、`MediaPersistenceTest` +6）；
- 插件：`bash test/plugin-harness/run.sh mock` → **67/67**（未改插件）。

### 16.1 实现要点

1. **DB v2**：messages 增加 `msg_type TEXT DEFAULT 'text'` / `media_path TEXT` / `media_md5 TEXT`；`onUpgrade` 只执行 `ALTER TABLE ADD COLUMN`（SQL 清单在 `DbMigrations`，纯 JVM 单测校验契约；无 DROP/DELETE/CREATE）；`onDowngrade` 保留数据不做破坏性回退（**1.5.0 起有效**；≤1.4.0 旧版 App 无该处理，回装会因版本降级抛错，需清数据才能回退）；`appendMessages/recentMessages/readMessage/messagesWithMedia` 读写新列；媒体**字节仍不落库**。
2. **L0 落库**：入站 image/emoji 消息写入 `msg_type/media_path/media_md5`（media_path 为解析成功后的私有缓存路径，失败为 NULL）。
3. **C4.4 重识别**：`AgentEngine.reanalyzeMedia(talker?, limit, settings, force)` 读取 `messagesWithMedia` → 文件仍存在则走视觉链路（复用 C4.1 缓存；`force` 时忽略缓存并覆盖）→ 返回 `scanned/processed/cache_hits/api_calls/failures/missing`；不触发主模型回复、不写 L1/L2；媒体文件被 trim/清理记为 `missing`。
4. **debug 接口（仅 debug 构建）**：`GET /v1/debug/media/history?limit=&talker=`（只读列出已落库媒体）、`POST /v1/debug/media/reanalyze`（body `{"talker":"可选","limit":5,"force":false}`，limit 1..20；视觉未配置返回 400）；不参与插件协议。

### 16.2 真机证据

1. **v1 → v2 迁移（真实旧库 99 条消息）**：
   - 升级前快照：`PRAGMA user_version=1`，messages 9 列，99 条（wxid_lj6mn43zqmhi29 98 + 群 1）；
   - 安装 App 1.5.0 首次启动后：`user_version=2`，12 列（新增 msg_type/media_path/media_md5），**消息数仍为 99**（旧数据保留；旧行 `msg_type` 默认 text、media_* 为 NULL）；
   - SQL 语法另用 sqlite3 对 v1 schema 模拟执行迁移 ALTER + v2 新建 schema，均通过。
2. **媒体落库**：真实桥接注入图片事件（`image_md5=feedc0de…`）与文本事件 → `GET /v1/debug/media/history` 返回 `msg_type=image、media_path=/data/user/0/com.wechatai.app/cache/media/img_feedc0de….jpg、media_md5=feedc0de…`；再注入表情事件后 history=2（image+emoji）；拉取 DB `messages` 表同样可见对应行。
3. **C4.4 重识别**：
   - 事件处理时已写 C4.1 缓存 → `POST reanalyze {"limit":5,"force":false}` → `{"scanned":1,"processed":1,"cache_hits":1,"api_calls":0,"failures":0,"missing":0}`；
   - `{"limit":1,"force":true}` → `api_calls:1`，Mock vision 计数 +1；
   - 图片+表情两条 → `{"scanned":2,"processed":2,"cache_hits":2,"api_calls":0}`。
4. **重启持久化**：`am force-stop` → 重启 App → history 仍返回相同媒体行，`reanalyze` 仍 `cache_hits=1/api_calls=0`（C4.1 缓存来自 DB kv）；ping engine=ready。
5. **回归**：1.5.0 上文本/图片/表情均正常回复；C3 重发文本返回 `reply.media` 1 项（kind=emoji、b64 非空）正常。
6. **说明**：全部使用 Mock LLM/视觉 + 合成事件（无需真实 Key）；验证用的 DB 副本与微信原图样本已在结束后删除（仓库外不保留用户数据）。

**结论**：C4.2/C4.4 通过：旧库自动迁移且不丢数据，媒体元信息随 L0 落库，历史媒体可按需重识别（优先命中 C4.1 缓存、force 可强制刷新），App 重启后数据持久；插件零改动、协议不变（debug 接口不参与插件协议）。



---

## 17. P1/P2 修复记录（2026-11-27，代码审查 2026-11-27 后续迭代）

**背景**：按 `reports/code-review-20261127.md`（当前工作区未留存）（只读审查报告，未跟踪）修复 P1 的 P1-1/P1-2/P1-4（P1-3 属发布准备期，本次不做）与 P2-1/P2-2/P2-5/P2-6/P2-7，另处理 P3-9/P3-13 与文档同步。**本次不部署、不改设备、不采集真机数据**：只改代码 + 跑 JVM 单测/harness（红线 9）。

**环境**：同 §1（JDK 17.0.12 / Gradle 8.9，命令见 §2）。基线（动手前实跑）：`git log` HEAD `4a9cccb`，工作区仅 `reports/` 与任务提示词未跟踪；`./gradlew :app:testDebugUnitTest --rerun-tasks --no-daemon` = **124/124**；`bash test/plugin-harness/run.sh mock` = **67/67**。

### 17.1 修复清单（问题编号 → 改动 → 测试证据）

| 编号 | 改动文件 | 一句话说明 | 测试证据 |
|---|---|---|---|
| **P1-1** | `BridgeController.kt`、新增 `core/config/SettingsRedaction.kt`、新增 `SettingsRedactionTest.kt` | debug state 的掩码从 3 个补到 **4 个**（`provider.apiKey`/`vision.provider.apiKey`/`search.apiKey`/`bridge.token`），掩码逻辑抽为纯 JVM 对象 | `SettingsRedactionTest` 4 项：四个字段均无明文、格式 `abcd****wxyz`、短/空 Key 回落 `***`、非密钥字段保留 |
| **P1-2** | `core/media/MediaFetcher.kt`、`MediaFetcherTest.kt` | `instanceFollowRedirects=false`；3xx 手动解析 `Location`（`URI.resolve` 处理相对地址）并**重新过白名单**，最多跟随 1 次，最终仍只接受 2xx | `MediaFetcherTest` 5 → **12** 项：302→`127.0.0.1` 返回 null 且**不发起第二次请求**、非腾讯域拒绝、白名单域跟随成功、跳数超限放弃、相对 `Location` 解析、3xx 无 Location/404/空 body 均失败 |
| **P1-4** | `AgentStore.kt`（`pruneSeenEvents`/`trimVisionDescs` 默认空实现）、`WeChatAiDb.kt`、`InMemoryAgentStore.kt`、新增 `core/memory/KvRetention.kt`、`AgentEngine.kt`、`AppContainer.kt`、新增 `KVRetentionTest.kt` | a) `clearContactData` 补删 `media_last_*`/`last_consolidated_*`/`mute_*`（键名 Kotlin 侧拼接、值走参数绑定）；b) `seen_event_*` 7 天 TTL 清理，引擎内存字段 **24h 节流**；c) `vision_desc_*` 上限 **500**，写入成功后按 rowid 近似写入顺序裁剪 | `KVRetentionTest` **7** 项 + `AgentEngineTest` **2** 项（过期键被清、未过期保留、24h 节流生效、其它前缀不受影响） |
| **P2-1** | `BridgeController.kt`、新增 `core/bridge/EventGate.kt`、新增 `EventGateTest.kt` | 去重预检前移到 `handlePluginEvent` 的 `allowRate`/`resolveMedia` **之前**（命中即 `{ok:true,action:skip,reason:duplicate}`）；引擎内仍是权威写入点 | `EventGateTest` **5** 项：同 event_id 二次投递 fetcher 调用 **0** 次、限频额度不二次扣、`media_last_<talker>` 的 at 不变；文本路径无媒体时 `mediaPath` 仍为 null |
| **P2-2** | `core/agent/PromptBuilder.kt`、`PromptBuilderTest.kt` | `buildSystem` 末尾按 `maxPromptChars`（默认 12000）整体截断（保留前 N-1 +「提示词已截断」标记；≤0 视为不限制），设置项/JSON 不变 | `PromptBuilderTest` 8 → **12** 项：超长人设、自我叙事+记忆叠加均 ≤ 上限；短提示词不截断/无标记；边界 |
| **P2-5** | `core/bridge/LocalHttpServer.kt`、新增 `LocalHttpServerTest.kt` | `content-length > 2MB` 直接 **413** `{"ok":false,"code":"payload_too_large"}`（不再截断交 router）；413 后只用 `available()` 丢弃缓冲区残留（不阻塞等待），随后正常关连接 | `LocalHttpServerTest` **8** 项（真实 ServerSocket + 客户端 socket）：413 且**不进 router**、恰好 2MB 仍 200、正常请求 body 完整、超长 header 行 16KB 截断不崩、畸形请求行 400、路由异常响应、响应后连接关闭、query 与 path 拆分 |
| **P2-6** | `BridgeController.kt`、`core/config/Config.kt`、新增 `BridgeAuthTest.kt` | token 比较改 `MessageDigest.isEqual`（任一侧空一律不等）；删除从未生效的 `BridgeConfig.allowRemote`（data class/toJson/fromJson 同步删，无其它引用） | `BridgeAuthTest` **8** 项：错误 token 401、缺/空 token 401、正确 token 200、`authEnabled=false` 放行、空配置 token 免鉴权、`toJson` 不再输出 allowRemote、旧 settings JSON（含多余键）正常解析 |
| **P2-7** | `service/WakeReceiver.kt` | `onReceive` 先校验 `intent?.action == ACTION_WAKE`（常量与 Manifest intent-filter 对齐）；**不加 permission**（插件无法签同权限）、exported 维持现状 | JVM 层无覆盖点（BroadcastReceiver 依赖 Android 运行时）；可选真机只读对比 `adb shell am broadcast` 两种 action，本次未做（不部署/不动设备） |
| **P3-9** | `core/config/Config.kt`、`ui/ModelScreen.kt`、`LlmMultimodalTest.kt` | 删除死字段 `VisionConfig.timeoutMs`（视觉实际超时来自 `provider.timeoutMs`），旧 settings 残留键自然忽略 | `LlmMultimodalTest` 既有往返用例 + 新增「旧 JSON 残留 timeoutMs 仍相等」断言 |
| **P3-13** | `AppContainer.kt` | 视觉缓存注释「DB 仍为 v1」→ v2 | 编译即验证（纯注释） |
| 文档 | `docs/02`、`docs/03`、`docs/04`、`docs/07` | 掩码口径统一为「四个密钥字段」；docs/02:181 与 docs/03 FAQ 的「DB 仍 schema v1/媒体不落库」改为「字节不落库、元信息落库（DB v2）」；下载描述改为「不自动跟随重定向、下一跳重新过白名单、最多 1 次」；`maxPromptChars` 描述与实现一致 | 与代码逐条对照 |

### 17.2 测试计数变化

- **App JVM 单测：124 → 169**（新增 `SettingsRedactionTest` 4、`KVRetentionTest` 7、`EventGateTest` 5、`LocalHttpServerTest` 8、`BridgeAuthTest` 8；扩展 `MediaFetcherTest` +7、`AgentEngineTest` +2、`PromptBuilderTest` +4）。
- **插件 harness：67 → 71**（本次**插件零改动**，仍为 1.3.2 / `c3-media2`；+4 为大响应回归，见 §17.6）。
- 命令与基线一致：`./gradlew :app:testDebugUnitTest --rerun-tasks --no-daemon`（**必须 --rerun-tasks**）、`bash test/plugin-harness/run.sh mock`。

| 测试类 | 项数 | 本次变化 |
|---|---|---|
| `AgentEngineTest` | 35 | +2（P1-4b 过期清理/节流） |
| `CoreTest` | 25 | 不变 |
| `MediaCacheTest` | 19 | 不变 |
| `PromptBuilderTest` | 12 | +4（P2-2） |
| `MediaFetcherTest` | 12 | +7（P1-2） |
| `BridgeAuthTest` | 8 | 新增（P2-6） |
| `LocalHttpServerTest` | 8 | 新增（P2-5） |
| `VisionDescCacheTest` | 8 | 不变 |
| `KVRetentionTest` | 7 | 新增（P1-4） |
| `LlmMultimodalTest` | 7 | 不变（既有用例内加断言） |
| `VisionDescriberTest` | 7 | 不变 |
| `ConsolidatorTest` | 6 | 不变 |
| `MediaPersistenceTest` | 6 | 不变 |
| `EventGateTest` | 5 | 新增（P2-1） |
| `SettingsRedactionTest` | 4 | 新增（P1-1） |

### 17.3 行为变化与红线核对

- 文本链路：字段解析/限频/去重语义未变；去重只是**提前判定**（引擎内的权威写入保留，幂等），重复事件不再二次扣限频、重复下载、后移重发指针。
- SSRF：白名单本身**未放宽**，只收紧了重定向目标；「白名单域 302 → 非白名单」现在会被拒并回落占位（预期取舍）。
- 协议：未新增/修改任何桥接字段，`protocol` 仍为 1；插件零改动；2MB/900KB 等上限未放宽。
- DB：schema 仍为 v2，**无迁移 SQL 变化**；只新增清理路径（DELETE 精确键 / 过期 seen_event / 超限 vision_desc），不改表结构、不删业务数据。
- C4.1/C4.4 语义：只缓存成功且非空描述、失败不缓存、换 provider/model/BaseURL 失效、`force` 才绕缓存等边界均未改动。
- 插件红线：单 worker + `poll(60s)`、不调 `downloadImg`、`Http.java` 分块字节读取均未触碰。
- 未做（按决策点/范围）：P2-4（memory_save 默认值）、P2-8（慢请求保护）、插件 P3-1/P3-2。P1-3 已落地（§17.8）、P2-3 已落地（§17.9）；EncryptedSharedPreferences 仍属 release 准备期。

### 17.4 交付物

- App **1.5.1**（versionCode 9，debug）：`./gradlew :app:assembleDebug` 产物重建为 `dist/WeChatAI-App-1.5.1-debug.apk`（当前工作区未留存）（1.5.0 及更早保留在 `dist/`），sha256 见 `docs/03` §2.1。
- 插件 **1.3.2** 未变（`dist/WeChatAI-Plugin-1.3.2.zip`（当前工作区未留存） sha256 不变）。
- 真机复跑已完成（2026-11-27 23:03–23:22），逐项证据见 §17.5（含 413/401/唤醒 action/表情包真实下载链路/C4.4/C3 与 E2E 33/33）。

### 17.5 真机复跑（2026-11-27 23:03–23:22，App 1.5.1 / 插件 1.3.2，未重推插件）

**环境**：OnePlus PJZ110 / Android 17 / 微信 8.0.65 / WAuxiliary 1.2.7.r1499.4dcd678；Mock LLM+视觉（`tools/mock_llm.py 19090` + `adb reverse`）；桥接 `adb forward tcp:18765`；触发白名单仍仅 `wxid_lj6mn43zqmhi29`。

**安装与数据**：`adb install -r dist/WeChatAI-App-1.5.1-debug.apk` 覆盖 1.5.0 成功；`dumpsys` 显示 versionCode 9 / versionName 1.5.1；`/v1/ping` 返回 `1.5.1`；升级前 107 条消息 / 6 条记忆 / kv 72 键保持不变（覆盖安装不做 DB 动作，`user_version` 仍 2、messages 12 列）。

| 项 | 真机证据 | 结论 |
|---|---|---|
| **1.5.1 升级** | versionCode 9/versionName 1.5.1；ping `version=1.5.1`；数据/DB 结构不变 | 通过 |
| **P2-6 鉴权** | 正确 token → 200；错误 token → 401 `unauthorized`；无 header → 401；空 header → 401；POST /v1/event 错误 token 亦 401 | 通过 |
| **P2-5 413** | `Content-Length: 2097153` → `HTTP/1.1 413 Payload Too Large` + `{"code":"payload_too_large"}`，**未进入 router**（无 request_id）；恰好 2MB（2,097,139B）→ 仍 200 | 通过 |
| **P1-1 掩码** | 临时写入假 Key `tvly-FAKEKEY-…` → `/v1/debug/state` 仅返回 `tvly****cdef`，明文不出现在响应；provider/vision/search/bridge 四字段均掩码；`bridge.allowRemote` 与 `vision.timeoutMs` 已不在输出中 | 通过（随后已还原设置） |
| **P2-1 去重** | 同 event_id 连投两次：首次正常处理（表情包缓存 67B），二次 `{"ok":true,"action":"skip","reason":"duplicate"}`；`media.last_at` 未后移；日志`收到消息`/`表情包缓存成功`各 1 条 | 通过 |
| **P2-7 唤醒** | App 运行中：`am broadcast -a NOT_WAKE -p com.wechatai.app` → 无日志；`-n com.wechatai.app/.service.WakeReceiver`（无 action）→ 无日志；`-a com.wechatai.app.action.WAKE` → `收到唤醒广播: com.wechatai.app.action.WAKE` | 通过 |
| **P1-4 kv** | 真实 DB（v2，kv 77 键）副本上执行实现同款 SQL：7 天 TTL 删过期/留新（合成探针验证）；500 上限裁剪 18 条后=500；`clearContactData` 精确键删 3 个且不误删 `media_last_wxid_other` | 通过（SQL 契约在真实 schema 上成立） |
| **P1-2 表情包真实链路** | 第二账号发表情包 → 插件 `[EMOJI] rawLen=2073 md5=724955b5… urlLen=284 urlHost=wxapp.tc.qq.com` → App `表情包缓存成功: …/img_724955b5….gif · 9850B · gif` → `state.media.last_ok=true` → 视觉 mock 计数 0→1 → 微信侧 `已回复 渚 · 1 段 · 347ms`；**无** `表情包缓存失败（回落占位）` | 通过（收紧重定向未破坏成功路径） |
| **CDN 重定向旁证** | 对 `wxapp.tc.qq.com`/`vweixinf.tc.qq.com` 根路径探测：均为 404 且无 `Location`（无 30x），与真机直连 200 一致 | 佐证 |
| **C4.2 落库** | 真实 emoji 行：`msg_type=emoji`、`media_path=…/img_724955b5….gif`、`media_md5=724955b5…`；`messages` 12 列、`user_version=2`；media_path/md5 最大长度 82/32（无字节入库） | 通过 |
| **C4.4 重识别** | `GET /v1/debug/media/history?limit=5` → 2 条（真实 emoji + 合成 image）；`reanalyze {"limit":3,"force":false}` → `scanned:2 processed:2 cache_hits:1 api_calls:1`；`{"limit":1,"force":true}` → `outcome=api`、mock vision 计数 +1 | 通过 |
| **C3 重发** | 文本「再发一遍刚才那个表情」→ `action=reply` 且 `reply.media` 1 项（kind=emoji、mime=image/png、b64 非空） | 通过 |
| **文本链路回归** | 普通文本、图片占位、表情包后续文本均正常回复；`/v1/debug/consolidate` 正常（摘要/记忆/态度） | 通过 |
| **App E2E** | `python tools/e2e_test.py` → **33/33** | 通过 |
| **自动化基线** | `./gradlew :app:testDebugUnitTest --rerun-tasks` = **169/169**（补缺口后 175/175，见 §17.6）；`bash test/plugin-harness/run.sh mock` = **67/67**（补缺口后 71/71） | 通过 |

**A/B 对照（重要）**：首次跑 e2e 出现 2 个失败（`摘要内容落库`/`记忆内容落库`，均断言「火锅」）。用 `adb install -r -d` 回装 1.5.0 基线复跑，**同样 31/33 且失败项完全相同** → 与本次 P1/P2 改动无关。根因是 `tools/mock_llm.py` 的 `detect_facts` **变量遮蔽**：`for kw, kind, text, tags in rules` 覆盖了函数参数 `text`，判断退化为「关键词是否出现在规则自身文本里」→ 15 条规则恒命中，「火锅」默认分支不可达。已修复（循环变量改名），并同步把 e2e 两条断言改为验证「本会话对话内容（考试）被巩固落库」，修复后 33/33。详见 commit `0cedb24`。

**遗留（非阻塞）**：本轮为缺陷修复迭代，未做真实视觉 API / 真实主模型复测（沿用 Mock）；未重推插件（零改动，仍 1.3.2 / `c3-media2`）。

**说明**：复跑过程中曾把 debug state 中**已掩码**的 token 误回写设置（存储变成 `1239****b467`），已用开测前的原始 settings 备份完整还原 32 位真实 token，并校验 `len=32`、全 hex、`/v1/ping` 正常、插件心跳恢复；无残留影响。
### 17.6 测试缺口补齐（2026-11-27 晚，纯 JVM，无行为变更）

针对审查报告 §4「测试缺口清单」的第 1、3、6① 项补齐两处真实执行证据。

**缺口 3：DB 迁移只有 SQL 契约单测 → 补真实 SQLite 执行**

- 技术选型：新增测试依赖 `org.xerial:sqlite-jdbc:3.46.1.3`（约 14MB），在**真实 SQLite** 上执行迁移 SQL；未引入 Robolectric（其 `android-all` 预置包 151MB，而本项只需 SQLite 引擎，不需要 Android 运行时）。
- 防漂移改造：把建表/建索引 DDL 从 `WeChatAiDb.onCreate` 抽到 `DbSchema`（生产代码行为完全不变，`onCreate` 改为遍历 `DbSchema.CREATE_ALL`）；测试与运行时共用同一份 SQL，不存在两套 DDL。
- 新增 `DbMigrationSqliteTest`（**6 项**）：
  1. `v1ToV2MigrationKeepsAllOldRowsAndAddsColumns`：构造真实 v1 库（messages 9 列 + 99 条旧消息）→ 执行 `DbMigrations.sqlFor(1,2)` → 断言 user_version=2、12 列、**99 条一条不丢**、旧行 `msg_type` 默认 `text` 且 `media_*` 为 NULL；
  2. `migrationIsAdditiveAndDoesNotTouchExistingColumns`：迁移前后逐列比对 9 个旧列的值完全一致；
  3. `migrationSqlIsIdempotentWhenReappliedOrAlreadyV2`：`sqlFor(2,2)` 为空；重复执行同一批 ALTER 被 SQLite 拒绝（证明必须靠版本号避免重复执行）；
  4. `freshV2DatabaseMatchesMigratedSchema`：新建库（onCreate）与「v1 迁移上来的库」messages/kv 列与版本号完全一致；
  5. `newColumnsAcceptMediaMetadataForNewRows`：迁移后新行可写 `msg_type/media_path/media_md5`，与旧行共存；
  6. `productionDdlMatchesDeclaredColumns`：生产建表语句与声明的列清单一致（防两边漂移）。
- **变异验证（证明测试非空转）**：把 `V1_TO_V2` 中一条 ALTER 临时改成 `DROP COLUMN event_id`，5 项立即 FAIL；还原后全绿（`git diff` 确认 `DbMigrations.kt` 无残留改动）。

**缺口 6①：插件 harness 缺大响应回归 → 补 >1MB 响应用例**

- `MockHost` 新增 `replyMode="media-large"`：响应体 >1MB 且含 1,400,000 字符 base64（对应 v1.3.2 修过的「逐字符读响应卡死 worker」的真实场景）。
- `Harness` 新增 4 项（**67 → 71**）：>1MB 响应仍能读完并回复、处理未卡死 worker（≤15s）、超过 b64 上限时不调用 `sendImage`、大响应之后文本链路立刻恢复。
- 红线核对：仅新增测试夹具，**未改 `Http.java`**（分块 `byte[16KB]` + 一次性 UTF-8 解码保持原样），未放宽任何协议上限。

**计数**：App JVM 单测 **169 → 175**（`DbMigrationSqliteTest` +6）；插件 harness **67 → 71**（大响应 +4）。命令同 §2/§3，均**真实执行通过**（`--rerun-tasks`）。

### 17.7 测试缺口补齐（第二批：缺口 4 / 8，2026-11-27 晚）

继续补审查报告 §4「测试缺口清单」的第 4、8 项。均为纯 JVM、无行为变更（一处内部重构，语义不变）。

**缺口 4：`visionCacheKey` 边界（`AgentEngineTest` +4 → 39）**

- `visionCacheKeyRejectsTooShortOrTooLongMd5AndFallsBackToFileHash`：md5 长度 7（<8）与 65（>64）被拒并退化为文件 SHA-256；**严格边界 8 与 64 都应接受**（走 md5 分支）。
- `visionCacheKeyLowercasesAndTrimsMd5`：大写 + 首尾空白归一化为小写后作 key；同一内容换大小写再发 → 命中缓存、不再调 API。
- `visionCacheKeySkipsHashingForOversizedFile`：文件 > 1.5MB（`MAX_VISION_HASH_BYTES`）且无 md5 → **不缓存但照常识别**（用 RecordingCache 断言零写入）。
- `visionCacheKeyIgnoresNonHexMd5ButStillUsesItAsKey`：显式锁定现状语义（key 只校验长度 8..64、不校验字符集），避免未来改动无意改变命中范围。

**缺口 8：限频/并发（新增 `RateLimiterTest` 7 项 + `ConsolidatorTest` +4 → 10）**

- 重构：把 `AppContainer.allowRate` 的滑动窗口实现抽为纯 JVM `RateLimiter`（`@Synchronized` + 每会话队列），`AppContainer.allowRate` 委托给它，**行为完全一致**；额外提供 `countInWindow`/pruneIdle（后者对应审查 P3-10「按 talker 无限增长」的清理入口）。
- `RateLimiterTest`：
  1. 窗口内达上限即拒绝且**不计数**；2. 窗口翻转后恢复；3. 滑动窗口按**逐时间戳**而非固定桶（三条消息跨窗口验证）；4. 不同会话互不影响；5. `maxPerMin<=0` 不限制且不计数；6. **8 线程 × 50 次并发**竞争同一会话额度 → 放行数必须恰好等于上限；7. `pruneIdle` 只清理已滑空的会话。
- `ConsolidatorTest`：`shouldReflect` 此前 **0 覆盖**，补 4 项——关闭人格演化不反思、阈值下限 `coerceAtLeast(3)`（配 1/2 时按 3 生效）、`shouldConsolidate` 下限为 2、只统计 `last_consolidated_*` 游标之后的消息。
- **变异验证（证明测试非空转）**：去掉 `RateLimiter.allow` 的 `@Synchronized`/队列锁 → 只有 `concurrentCallsNeverExceedLimit` 失败（精确命中目标用例），还原后全绿、`git diff` 无残留。

**计数**：App JVM 单测 **175 → 190**；插件 harness **71/71 未变**。均 `--rerun-tasks` 真实执行通过。

#### 17.7.1 收尾：1.5.2 重建与 e2e 脚本修复

- **1.5.2 重建**：本轮有生产代码改动（新增 `DbSchema`、新增 `RateLimiter` 并让 `AppContainer.allowRate` 委托），原 `dist/` 的 1.5.1 APK 已不对应源码，故升 `versionCode 9→10` / `versionName 1.5.1→1.5.2` 并重建 `dist/WeChatAI-App-1.5.2-debug.apk`（当前工作区未留存）（sha256 `d01e2a7fb854ce670dfa591b5653fc4645e4cf8db7b236d80ca3fc349807d24a`，AAPT 校验 versionCode=10 / versionName=1.5.2）；1.5.1 产物保留。
- **行为一致性验证（真机）**：1.5.2 覆盖安装后 `tools/e2e_test.py` = **33/33**（鉴权、回复、工具、巩固、反思、暂停、去重、心跳、插件联调全部通过），证明 `DbSchema`/`RateLimiter` 重构未改变行为。
- **e2e 脚本缺陷修复（国区 Windows）**：`tools/e2e_test.py` 的 `run()` 用 `text=True` 但未指定编码，中文 Windows 下按 GBK 解码 adb 输出的 UTF-8 中文会触发解码失败 → 捕获线程崩溃 → `stdout` 变成 `None` → `read_token()` 抛 `TypeError`，脚本直接不可用。改为显式 `encoding="utf-8", errors="replace"`，并对 `r.stdout` 兜底空串。修复后 `read_token()` 正常读到 32 位 token。
- **未完成**：本轮想在真机上再验一次「`rate_limit_per_min` 调低 → 第 N+1 条 `rate_limited`」的端到端行为，脚本中途把 debug state 里已掩码的 token 回写导致鉴权失败，该用例已放弃（限频逻辑由 `RateLimiterTest` 的 7 项纯 JVM 用例覆盖，含 8 线程并发）；设备设置已用开测前备份完整还原（token 32 位、白名单、rate=20、视觉双开）。

### 17.8 P1-3 备份加固（2026-11-27 晚，**未启动 release 流程**）

审查 P1-3：`allowBackup=true` + `settings_json` 明文含 4 类密钥（provider/vision/search 的 apiKey + bridge.token），备份会把密钥带出设备。本轮只做**加固**，不做 release 打包/签名（用户明确暂缓）。

**做法（保留 allowBackup=true）**：换机/重装仍可迁移人格与记忆，但用两套排除规则把含密钥的 `wechatai_settings.xml`、数据库与缓存排除在云备份/设备迁移之外：

| 文件 | 适用版本 | manifest 属性 |
|---|---|---|
| `res/xml/data_extraction_rules.xml` | Android 12+ | `android:dataExtractionRules` |
| `res/xml/backup_rules.xml` | Android 11 及以下 | `android:fullBackupContent` |

两套口径一致，各 5 条 exclude：`sharedpref/wechatai_settings.xml`、`database/wechatai.db`、`root/cache`、`root/code_cache`、`file/media`（云备份与设备迁移两段都排除，避免漏一个出口）。

**过程中修正的真实缺陷**：初版把缓存写成 `domain="file" path="cache"`——但 `cacheDir` 位于应用私有目录**根下**（`root` 域），不是 `files/`。写错域会让该条规则静默失效。已改为 `root/cache`（`code_cache` 同理），并在测试中锁定「cache 必须用 root 域、不得写成 file 域」。

**守护测试 `BackupRulesTest`（7 项）**：manifest 声明两套规则且 allowBackup=true、两份规则都排除 settings/db、data-extraction 的 cloud-backup 与 device-transfer 两段都排除、规则用 exclude 而非 include 白名单、**所有 domain 都是 AOSP 允许值**、cache/code_cache 归属 root 域、规则与 manifest 中无密钥字面量。

**变异验证**：删掉 `device-transfer` 段里的 settings 排除 → 恰好 `dataExtractionRulesCoverCloudBackupAndDeviceTransfer` 失败；还原后全绿。

**真机验证的边界（如实记录，未把它当作证据）**：
- `adb backup`（已废弃）**不遵守** manifest 的备份配置——实测即使 `allowBackup=false`，它仍把 `sp/wechatai_settings.xml`（2430B）与 `db/wechatai.db`（73728B）原样导出。因此不能拿 `adb backup` 验证排除规则。
- 改用真实备份框架（`bmgr` + `com.android.localtransport`）：`backupnow` 报 Success、logcat 可见 `Calling doFullBackup() on com.wechatai.app` 且**无规则解析错误**，但该 ColorOS 设备的 transport 未落盘该包的数据块（`backing-up/` 下为空、`@pm@` 仅含包名元数据），**无法从数据侧判定排除是否生效**。
- 结论：规则已正确编译进 APK（`aapt2 dump xmltree` 可见 5 条 exclude 与正确 domain）、manifest 属性生效（`aapt2 dump xmltree AndroidManifest.xml` 见 `allowBackup=true` / `fullBackupContent` / `dataExtractionRules`）、domain 取值经 AOSP 允许集校验；**真机端到端备份演练不做结论**，记为待有可落盘 transport 的设备时复验。

**产物**：升 `versionCode 10→11` / `versionName 1.5.2→1.5.3`，重建 `dist/WeChatAI-App-1.5.3-debug.apk`（当前工作区未留存）（sha256 `dd36d15ea49198b9aa30548222f3bbbd6ed1189720c7fb3884d5dd3e44921bba`，AAPT 校验 versionCode=11 / versionName=1.5.3）；1.5.0/1.5.1/1.5.2 保留。

**验证**：单测 **190 → 197**（`BackupRulesTest` +7）；harness **71/71** 未变；1.5.3 真机 `tools/e2e_test.py` = **33/33**。

### 17.9 P2-3 媒体消息不进 L1 + L2 路径实测（2026-11-28）

**决策**：用户确认「媒体消息不进 L1」边界不变，采用比审查原方案更严格的写法——**媒体消息（`msgType != text`）一律不进 L1，不论有没有 `mediaPath`、有没有视觉描述**。

**改动**（`Consolidator.kt`）：
```kotlin
// 之前：只看文本是否精确等于占位串
val peerMsgs = msgs.filter { !it.isSelf && !isMediaPlaceholderOnly(it.text) }
// 之后：类型维度 + 文本兜底
val peerMsgs = msgs.filter { !it.isSelf && !isMediaMessage(it) && !isMediaPlaceholderOnly(it.text) }
```
- `isMediaMessage(m) = m.msgType != "text"`（用 DB v2 的 `msg_type`）；`WeChatAiDb.readMessage` 已把 NULL 兜底为 `"text"`，**v1 旧数据不会被误判成媒体**。
- 保留 `isMediaPlaceholderOnly` 作文本兜底：手工打出字面量 `[图片]` 的纯文本消息仍跳过（方向保守）。

**修掉的真实漏洞**：旧逻辑只认「文本精确等于四个占位串」。一旦插件文案漂移（`"[图片] "` 带尾随空格、新增 `[视频]`），媒体消息会被当成正常文本喂进 L1 提取器——正是这条规则要防的事。

**新增测试 `ConsolidatorTest` +7（10 → 17）**：
1. 媒体消息**无 `mediaPath`** 时也不进 L1；2. 文案漂移（`"[图片] "`、`[视频]`）仍被 `msg_type` 拦下；3. 手工字面量 `[图片]` 仍按文本兜底跳过；4. 旧数据（`msg_type=text`）照常提取不被误判；5. 只有媒体消息时不调用提取器；6. **L2 路径测量**：确认摘要提示词**含** `[图片]`/`[表情包]` 占位、且**不含**视觉描述；7. L1 提示词不含占位。

**变异验证**：把过滤条件改回「只按文本判定」→ 只有第 2 项（文案漂移）失败，还原后全绿。

**L2 实测结论（回答「L2 那条可能记下图片的路径是否真的发生」）**：

- **设备真实数据：无样本可判定。** 当前库 `summaries` 仅 1 条（`wxid_e2e_friend`），且该会话**摘要更新前媒体消息 0 条**（媒体消息都在摘要之后）；其余两个会话无摘要。所以「已发生/未发生」在这台设备的现有数据上**无法证明**。
- **但代码级已确定两个必要条件都成立**：
  1. 摘要提示词走的是**未过滤的全量消息**（`buildSummaryPrompt(previous, msgs, ...)`，`msgs` 没有 `isMediaPlaceholderOnly` 也没有 `msgType` 过滤），而 `transcript()` 只读 `m.text`，媒体消息的 `text` 就是占位串 → **L2 输入里确实有 `[图片]`/`[表情包]`**；
  2. `buildSummaryPrompt` 里**没有任何**关于图片/媒体的约束（源码检索：0 处提及）→ 模型没被要求忽略占位。
- **因此判定**：L2「可能记下图片」的通道**真实存在且未被任何约束阻断**，只是本次样本未触发；Mock LLM 不看占位内容，用 Mock 也无法验证，需要真实模型才能给出发生率。
- **未做（等决策）**：是否在 `buildSummaryPrompt` 加一句「`[图片]`/`[表情包]` 只是占位，不要描述图片内容」的约束。这是**行为变更**（会改变摘要内容），留给用户决定；已记录为待办。

**计数**：App 单测 **197 → 204**；harness **71/71** 未变。

### 17.10 L2 摘要提示词加「媒体占位无内容」约束（2026-11-28，用户确认「加」）

**背景**：§17.9 已确认 L2 有两个必要条件——摘要输入含 `[图片]`/`[表情包]` 占位，且提示词**没有任何**媒体约束 → 模型可能把「对方发过图片」写进 300 字摘要（甚至臆测画面）。用户确认收紧。

**改动**（`Consolidator.buildSummaryPrompt`）：
```
注意：记录中的 [图片]、[表情包]、[语音]、[文件] 只是占位标记，
你看不到图片/表情/语音/文件的任何内容；不要描述或猜测它们的画面与内容，
也不要把「对方发了图片」写成具体事实。
```
- 占位标记统一收敛为 `Consolidator.MEDIA_PLACEHOLDERS`（`[图片]`/`[表情包]`/`[语音]`/`[文件]`），L1 过滤与 L2 提示词共用同一份，避免两处漂移。
- 保留占位进入摘要输入：**不**过滤掉媒体消息，只约束模型如何对待它们（保留「对方发过图片」的对话节奏线索，同时禁止臆测内容）。

**测试**：原「记录现状」的用例改名为 `l2SummaryPromptCarriesMediaPlaceholdersWithExplicitNoDescriptionRule`，断言：占位仍进输入、四个占位标记都被点名、提示词含「只是占位标记」/「不要描述或猜测」/「具体事实」、且**不含**视觉描述（描述从不落库）。

**变异验证**：删掉这两行约束 → 恰好该用例失败；还原后全绿（`Consolidator.kt` 无残留改动）。

**未改**：L1 的「媒体一律不进」边界（§17.9）不变；视觉描述仍只用于当轮提示词、从不写 L0/L1/L2。

**计数**：App 单测仍 **204/204**（用例改造而非新增）；harness **71/71**。

### 17.11 P2-4 记忆写入默认关闭 + 按会话单独控制（2026-11-28，用户确认）

**决策**：`memory_save` 全局默认 **off**（防记忆投毒/被对话诱导固化），并按用户要求做成**可在 UI 按联系人或群单独设置**；关闭采用方案 B——**该会话的全部记忆写入都停**（`memory_save` 工具 + 自动巩固），对话本身照常回复；群聊按会话（`xxx@chatroom`）独立成一个条目。

**实现**：

| 层级 | 位置 | 行为 |
|---|---|---|
| 全局 | `ToolPermissions.DEFAULT_MODES` | `memory_save` → `MODE_OFF`（`memory_search` 仍 `auto`，检索不受影响） |
| 会话级 | `kv` 键 `memory_policy_<talker>` | `"1"`=禁止、`"0"`=显式允许、键不存在=跟随全局 |
| 判定 | `MemoryPolicy.writingAllowed(全局, kv值)`（纯 JVM） | 显式禁止 > 全局；显式允许 > 全局（用户为该会话放行） |
| 工具 | `MemorySaveTool.run` + `ToolContext.memoryWriteAllowed` | 关闭时返回「该会话未开启记忆写入（可在联系人档案里打开）」并记审计 |
| 自动巩固 | `AppContainer.scheduleConsolidation` | 关闭时**跳过巩固**（否则「我关了记忆它还自己记」） |
| 手动巩固 | `POST /v1/debug/consolidate` | 关闭时返回 `{"ok":false,"code":"memory_disabled"}`（防止绕过） |
| 清理 | `KvRetention.contactKeys` | 清空联系人时一并删 `memory_policy_*`（4 个键） |

**UI**：
- 「联系人档案」新增**记忆权限**卡片：跟随全局 / 允许 / 禁止 三态按钮 + 说明（关闭后不写记忆、不更新摘要，已存记忆保留，聊天照常）。
- 「记忆」页联系人列表行内显示红色「记忆已关闭」标记。
- 「工具权限」页补充说明：写入记忆默认关闭，打开后仍可按联系人单独禁止。

**新增 `AgentStore.deleteMeta(key)`**（默认实现 + `WeChatAiDb`/内存实现）：`inherit` 语义要求**删除键**而不是写空串，否则 `stateOf("")` 与「键不存在」虽同为 inherit，但会污染 kv。

**测试**：
- 新增 `MemoryPolicyTest` **10 项**：默认 off、inherit 跟随全局、显式覆盖、状态值往返、群与私聊隔离、工具被拦/放行、全局 off 时授权层先拒、清空联系人删键、`deleteMeta` 真删。
- `AgentEngineTest` **+3**：全局默认 off 判定、会话级覆盖、群独立；另 +1「全局开时巩固能正常写摘要/记忆」。
- `KVRetentionTest` 同步为 4 个联系人键。
- **共 219/219**（原 204 + 15）。

**变异验证**：① 把 `memory_save` 默认改回 `auto` → 3 项立即失败；② 删掉 `AppContainer` 的巩固守卫 → **测试未能捕获**（该守卫在 Android 层，无容器级测试），已在源码注释中标注该缺口，并把契约固定在 `memoryWritingAllowed` 的 3 项引擎测试上。

**真机验证（1.5.4）**：
- 设备 `settings.tools = {}`（未落显式权限）→ 走默认 off。
- `POST /v1/debug/consolidate`（全局 off）→ `{"ok":false,"code":"memory_disabled","message":"该会话已关闭记忆写入"}`。
- 显式下发 `memory_save=auto` → 同一接口返回 `{"ok":true,"summarized":true,...}`，说明开关双向有效。
- 设备无 `sqlite3` 命令，**会话级开关未能在真机上直接注入验证**（需经 UI 点击）；其判定由 10+3 项单测覆盖，UI 路径待下次人工点检。

**e2e 脚本同步**：`base_settings` 的 `tools` 从 `{}` 改为显式 `{"memory_save":"auto",...}`——脚本要验证「巩固产生摘要/记忆」，必须显式打开；否则会得到 `memory_disabled`（这正是新默认生效的证明）。改后 `tools/e2e_test.py` = **33/33**。

**产物**：升 `versionCode 11→12` / `versionName 1.5.3→1.5.4`，重建 `dist/WeChatAI-App-1.5.4-debug.apk`（当前工作区未留存）（sha256 `35fb37184b8a8ebcc601f7d435f7070327f7c66f0e269916a07f7f9cf9b4fc69`）；1.5.0~1.5.3 保留。

### 17.12 P2-8 慢请求保护：视觉超时只收紧到 30s（2026-11-28，用户确认）

**背景**：一条媒体事件端到端 = 视觉识别 + 主模型两段。视觉超时取自 `settings.vision.provider.timeoutMs`（默认 60s，可被用户配到更大），叠加主模型 60s，极端情况单条事件可占用约 2 分钟；插件单 worker 同步等待、App HTTP 池仅 4 线程，连环发图会互相排队。

**设计边界（刻意保守）**：

| 原则 | 说明 |
|---|---|
| **只收紧视觉，不动主模型** | 主模型慢是模型特性，收紧会误伤正常长回复；本次只给视觉加硬上限 |
| **只能收紧，不能放宽** | 实际值 = `min(配置值, 30s)`；配置本就小于 30s 时尊重配置 |
| **失败即降级** | 超时走既有失败路径 → `视觉识别失败（回落占位）`，文字照常回复，不影响主链路 |
| **防御异常配置** | 配置为 0/负数按 30s 处理；过小值抬到 3s 下限（避免必然失败） |

实现：`SlowRequestGuard.effectiveVisionTimeoutMs()`（纯 JVM）；`LlmVisionDescriber` 在构造 client 前用它替换 `provider.timeoutMs`，仅在需要收紧时才 copy 出新的 provider。

**测试 `SlowRequestGuardTest` 8 项（219 → 227）**：
- 纯函数 4 项：120s/60s → 30s、恰好 30s 不变、小于上限时**不得被放大**（10s/5s 保持）、0/负数与过小值兜底、`isVisionTimeoutCapped` 诊断。
- 真实调用路径 4 项（注入 `RecordingTransport` 记录实际 `readTimeout`）：**配置 120s 时实际按 30s 发起**、配置 8s 时保持 8s、失败返回 null 不抛异常且同样走 30s、双开关未开时**不发起任何请求**。

**变异验证**：把 `effectiveVisionTimeoutMs` 换成直传 `config.provider.timeoutMs` → 2 项调用路径用例失败；还原后全绿。

**真机验证（1.5.5，决定性证据）**：
- 架一个 `sleep 35s` 的慢视觉服务，把视觉 BaseURL 指向它、`timeoutMs` 设 120s，注入表情包事件。
- 结果：**事件耗时 30.2s**（服务要 35s 才返回）→ 证明 30s 上限在真机生效，若按 120s 配置会等到 35s 才失败。
- App 日志完整链路：`表情包缓存成功 … 70B · png` → `视觉识别失败（回落占位）` → `回复(Mock LLM, 30092ms)`，**文字照常回复**，降级无损。
- 设置读写路径亦验证：下发 120s 后回读为 120000（配置层），实际使用值由守卫收紧（已还原）。

**未做**：未加「事件级整体 deadline」（比视觉+主模型两段的联合上限），因为它需要跨调用计时且会改变主模型行为；本次只解决视觉这一段最不可控的部分。

**产物**：升 `versionCode 12→13` / `versionName 1.5.4→1.5.5`，重建 `dist/WeChatAI-App-1.5.5-debug.apk`（当前工作区未留存）（sha256 `20c81f34bbd1a88485c589a093f1d8d9b332ba83d9d41a7abc15f20609b088ce`）。

### 17.13 P3-1 插件媒体文件名清洗 + 插件 1.3.3 升版本（2026-11-28，真机验收）

**问题**（审查 P3-1）：`wcaiSendAppMedia` 把桥接响应里的 `md5` 直接拼进文件名 `wcai_send_<md5>.<ext>`。md5 是外部输入（App 下发），含 `../` 时可让写入路径逃出插件缓存目录。App 侧 `MediaCache.sanitizeHint` 早已按白名单清洗，插件侧缺失。

**改动**（`plugin/WeChatAI/src/Bridge.java`，唯一改动的插件文件）：
```java
// 之前
String name = "wcai_send_" + ((md5 != null && md5.length() > 0) ? md5 : String.valueOf(System.currentTimeMillis())) + "." + ext;
// 之后
String hint = wcaiSafeFileHint(md5);
if (hint.length() == 0) hint = String.valueOf(System.currentTimeMillis());
String name = "wcai_send_" + hint + "." + ext;
```
新增 `wcaiSafeFileHint()`：只保留 `[0-9a-zA-Z_-]`、最多 64 字符、清洗后为空则回退时间戳。**用字符循环而非正则**，规避 BeanShell 解释器兼容问题（插件脚本禁忌项）。

**插件升版本（红线流程，三项全做）**：
| 项 | 改动 |
|---|---|
| `info.prop` | `version 1.3.2 → 1.3.3`、`updateTime 20261125 → 20261128`（WA 按 version 缓存已编译插件，不升则不生效） |
| `main.java` | 构建注释 `build 20261126g → 20261128a` |
| `Service.java` | 加载日志构建标记 `c3-media2 → p31-sanitize` |

**harness（67 → 76，+5 项；另 +4 为 §17.6 大响应）**：MockHost 新增可控 `mediaMd5`，注入恶意值 `../../evil dir/a b\\c:d*e?.png` 后断言：恶意 md5 仍能发送、文件名只含安全字符、无目录穿越、**文件仍在 `cacheDir` 内**、清洗后的片段出现在文件名里。

**变异验证**：把 `wcaiSafeFileHint(md5)` 换回直传 `md5` → 「P3-1 恶意 md5 仍能发送」失败（路径穿越导致写文件直接失败）；还原后 76/76。

**真机验收（决定性对照）**：
1. **正常 md5 无副作用**：真实表情包 → `[EMOJI] md5=724955b5… urlHost=wxapp.tc.qq.com` → `wcai_send_724955b5d83037f3322680f5be1711ec.gif · 9850B`，hex md5 清洗后原样保留，微信收到重发。
2. **恶意 md5 被清洗**：App 下发 `md5="../../../evil-p31-probe"` → 插件实际写出 `wcai_send_evil-p31-probe.png · 70B`，日志 `已重发媒体: wcai_send_evil-p31-probe.png`。
3. **未逃逸**：全盘 `find … -name '*evil*'` **只有 1 处**（就在 `Cache/` 内）；`WAuxiliary/` 与上级目录结构完好。若未清洗，文件名会是 `wcai_send_../../../evil-p31-probe.png`，写入点将落在缓存目录之外。
4. 测试残留文件已清理。

**插件加载确认**：强制停止并重启微信后，`plugin.log` 出现 `WeChatAI 微信智能体 v1.3.3 已加载 · 构建 p31-sanitize` —— 版本缓存坑已绕过（未升版本时 WA 会继续跑旧脚本）。

**产物**：`dist/WeChatAI-Plugin-1.3.3.zip`（当前工作区未留存）（9 files，25,189B；1.3.2 保留为历史）。**App 无需改动**（本次只在插件侧），App 仍为 1.5.5。

**红线核对**：未新增脚本线程/定时器；未调用 `downloadImg`；`Http.java` 分块字节读取未动；协议 `protocol=1` 未变、未新增字段；2MB/900KB 上限未放宽；插件仍单 worker + `poll(60s)`。

### 17.14 P3-2 插件清理过期重发媒体 + 插件 1.3.4（2026-11-28，真机验收）

**问题**（审查 P3-2）：C3 重发把待发媒体写成 `cacheDir/wcai_send_<md5>.<ext>`，**发送后从不删除**，长期使用无上限累积（每文件 ≤700KB）。审查当时的顾虑是「`sendImage` 是否异步引用文件未验证，立即删可能导致发送失败」，因此保守起见只记录在案。

**方案（按用户确认的「延迟一段时间 / 下次发送前清理旧的」）**：不做「发完立即删」，改为**下次发送前清理 + 时间窗 + 数量上限**。

| 设计点 | 说明 |
|---|---|
| **不立即删** | 规避 `sendImage` 异步引用未验证的风险：刚发出的文件绝不会被删 |
| **保留窗口 24h** | 只删 `mtime` 早于 24 小时的 `wcai_send_*`；跨轮验证过「上一轮刚发的下次清理时仍在」 |
| **数量上限 20** | 即使都很新也只保留最近 20 个（约 ≤14MB），防刷屏式重发撑爆目录 |
| **原地清理** | 在既有 `wcaiSendAppMedia`（worker 线程）内同步执行，**不新增线程/定时器**（插件红线） |
| **异常静默** | 清理失败只写 trace，绝不影响本条媒体发送 |

实现：`Bridge.java` 新增 `wcaiPruneOldSentMedia()`（遍历 cacheDir → 过滤 `wcai_send_` 前缀 → 按 mtime 插入排序 → 删过期或超量的）；常量用脚本级变量 `WCAI_SENT_MEDIA_KEEP_MS`（24h）/ `WCAI_SENT_MEDIA_MAX_FILES`（20），规避 BeanShell 静态字段限制。

**harness（76 → 80，+4 项）**：
- P3-2 清理后仍能发送媒体；过期 `wcai_send_*` 已被清理；不误删其它缓存文件（`wcai_trace.log` 保留）；**上一轮刚发的文件在下次清理时未被删除**（跨轮验证保留窗口）。

**变异验证（两次，第二次暴露了测试盲区）**：
1. 去掉 `wcaiPruneOldSentMedia()` 调用 → 「过期 wcai_send_* 已被清理」失败；
2. 把保留窗口改成 0 → **首版测试没抓住**。原因：清理发生在写文件**之前**，我最初断言的「刚发出的文件未被删除」恒为真（它根本不在待删列表里）。改为**跨轮断言**（发 A → 再发 B → 验 A 仍在）后，该变异被精确捕获。这条修正本身说明「保守不删新文件」的边界现在被测试锁住了。

**真机验收（1.3.4）**：
- 预置一个 mtime=2026-10-28 的 `wcai_send_expiredprobe.png`（模拟历史残留）。
- 真实表情包 + 「再发一遍」触发清理后：

| 文件 | mtime | 结果 |
|---|---|---|
| `wcai_send_expiredprobe.png`（构造） | 10-28 | **已删除** |
| `wcai_send_041e65dd….png` | 11-26 23:15（超 24h） | **已删除** |
| `wcai_send_d15bfd82….gif` | 11-27 13:17（超 24h） | **已删除** |
| `wcai_send_724955b5….gif` | 当日 03:09（未满 24h） | 保留 |
| `wcai_send_345e2435….gif`（本轮新发） | 12:18 | 正常发出 · 296,324B |

- `Cache/` 从 4 个 `wcai_send_*` 降到 **3 个**、总大小 1.6M；重发本身正常（日志 `已重发媒体: … · 296324B`）。

**插件升版本（三项全做）**：`info.prop 1.3.3 → 1.3.4`、`main.java build 20261128a → 20261128b`、`Service.java` 构建标记 `p31-sanitize → p32-prune`。重启微信后日志确认 `v1.3.4 已加载 · 构建 p32-prune`。

**产物**：`dist/WeChatAI-Plugin-1.3.4.zip`（当前工作区未留存）（9 files，sha256 `787fb647ec6cc5346953a636ee046a674ac22054c7bf50a3c232b55b4023d493`）；1.3.2/1.3.3 保留为历史。**App 零改动**（仍 1.5.5）。

**红线核对**：未新增线程/定时器（清理在既有 worker 线程内）；未调 `downloadImg`；`Http.java` 分块读未动；协议未变、未新增字段；2MB/900KB 上限未放宽。

### 17.15 审查遗留补齐记录（2026-11-28，测试缺口 5 项 + 文档不一致 2 项，App 1.5.6）

**来源**：`reports/code-review-20261127.md`（当前工作区未留存） §4「测试缺口清单」与 §5「文档不一致清单」的**残留项**（P1/P2/P3 主体修复见 §17.1~§17.14）。本轮共 6 项（G1~G6），逐项独立 commit；除 G6（P3-8，改 App 生产代码并升版 1.5.6，**已获用户确认**）外均为纯测试/脚本改动，无行为变更。

| 项 | 审查编号 | 改动 | 测试证据 |
|---|---|---|---|
| G1 | 缺口 7 | `tools/e2e_test.py`：#13 心跳后新增 3 个 check——`GET /v1/debug/media/history?limit=5`（200+ok+`media` 数组）、`POST /v1/debug/media/reanalyze`（e2e 下发的 settings **不含 vision 配置** → 断言 400 + `code=vision_not_configured`，即 C4.4「未配置视觉 400」边界；200+六字段分支由 AgentEngineTest C4.4 单测覆盖）、`GET /v1/debug/media/history?talker=wxid_e2e_friend&limit=1`（参数容错）。check() 调用点 34→37、有效断言 33→36，§4 口径说明同步 | **真机复跑通过**（2026-11-28 设备 8d70e509 上线后补跑：**e2e 36/36 全绿**，3 项新 check 逐一 PASS：`code=200 total=0` / `400 vision_not_configured` / `code=200 total=0`；e2e 安装的 APK 即本轮 1.5.6，覆盖安装） |
| G2 | 文档不一致 #9 | e2e `plugin_version` 抽为脚本顶部常量 `PLUGIN_VERSION = "1.3.4"`，事件载荷与心跳两处引用（原失真为 1.0.0，与 `plugin/WeChatAI/info.prop` 一致） | 协议字段可选、向后兼容；语法校验通过 |
| G3 | 缺口 6③ | harness：`MockHost` 新增 `replyMode="media-too-big"`（解码后 700,001 字节的真实形状载荷）+ `Harness` 2 个 check（文字仍发送 / 不调 `sendImage` 且 worker 存活）；与 `media-large`（1.4M 字符占位串触发字符上限）是不同语义载荷，未合并 | **harness 80→82**；变异验证：把 `Bridge.java` 的 900,000 字符门与 700,000 字节门同时关掉 → 新 check FAIL（sendImage 被调用）→ 还原全绿 |
| G4 | 缺口 1 剩余 | `LocalHttpServerTest` 新增 2 项：①并发 4 连接（与服务端 `newFixedThreadPool(4)` 等规模，4 个不同长度 body 并发，各自响应回显自己的长度=不串包，router 恰收 4 个请求）；②慢客户端（只发半个请求行挂起）不阻塞其它连接（完整请求 <5s 拿到 200，远小于 soTimeout 15s） | **App 227→229**；变异验证：服务端池临时改 1 → 慢客户端用例 FAIL（请求排在 15s 挂起连接之后、客户端 10s 超时）→ 还原 |
| G5 | 缺口 3 剩余 | `DbMigrationSqliteTest` 新增 2 项：①真实 SQLite 模拟「v2 库被旧版 App 打开」——onDowngrade 等价动作（空实现 + 框架置 `user_version=1`）后断言 101 行（99 旧+2 媒体）不丢、12 列仍在、媒体元信息逐字段保留、旧版按显式列名读旧行正常；②`WeChatAiDb.onDowngrade` 源码契约——片段内不得出现 drop/delete/alter/execSQL/rebuild（含注释） | **App 229→231**；变异验证：onDowngrade 里加 `DROP TABLE messages` 注释 → 契约用例 FAIL → 还原 |
| G6 | P3-8 / 文档不一致 #10 | `PluginDeployer` 删硬编码 `VERSION="1.0.0"`；新增纯函数 `parseVersion(infoPropText)`（按首个 `=` 精确匹配 `version` 键，空值→null）与 `bundledVersion(context)`（读 `assets/waplugin/WeChatAI/info.prop`，preBuild 从真插件目录同步；读不到回退 `"unknown"`，不回退旧版本号）；`deploy()` 写出的 VERSION 文件与 `exportZip()` 的 zip 名都改用它 | **App 231→233**（+2：assets 副本与仓库 `plugin/WeChatAI/info.prop` 版本一致性防漂移契约 + `parseVersion` 边界；比任务预估的 +1 多 1 项，因防漂移契约单独成测） |

**G3 附带发现（数学事实，已写入夹具注释）**：`Bridge.java:467` 的「解码 >700,000 字节」分支对**合法 base64 输入不可达**——900,000 字符上限内最多解出 675,000 字节；而 700,001 字节必然编码为 933,336 字符（>900,000，先被字符门拦截）。该分支属防御性深一层；夹具锁定的是用户可见结果（>700KB 媒体绝不被发送、文字照发、worker 不崩），若未来字符上限放宽超过 933,336，同一夹具自动落到字节门。本轮**未改插件源码**（插件保持 1.3.4）。

**计数变化**：App 单测 **227 → 233**（G4 +2、G5 +2、G6 +2）；harness **80 → 82**（G3 +2）；e2e check() 调用点 **34 → 37**（有效断言 **33 → 36，2026-11-28 真机复跑 36/36**，见 G1 行）。

**行为变更（仅 G6）**：App 内「一键部署」写出的 VERSION 文件内容、「导出插件包」的 zip 文件名从 `1.0.0` 修正为内置插件实际版本（当前 1.3.4）。WAuxiliary 按 `info.prop` 的 version 缓存编译产物，VERSION 文件仅记录用途，无兼容性影响。随本项升版 **App 1.5.6（versionCode 14）**，APK `dist/WeChatAI-App-1.5.6-debug.apk`（当前工作区未留存） sha256 `ccf3cffb59d26bfaae156aadad22d1598e34b19081cf4825949b8aba3dad55b0`（AAPT 校验 versionCode=14/versionName=1.5.6），`docs/03` §2.1 表与 `tools/install_on_target.sh` 默认 APK 已同步。

**红线核对**：插件零改动（G3 只改 harness 夹具，未触发升版本流程）；协议/DB schema 未变；2MB/900KB/700KB 上限未放宽；`onDowngrade` 空实现语义未动（仅测试）；触发白名单未动；无 Key/token 落仓库；`reports/` 保持未跟踪未提交。

**审查报告条目 → 状态登记**（原报告在 `reports/`，未修改；登记于此）：
- 缺口 1（LocalHttpServer 并发/soTimeout）→ **已解决**（G4；解析/413/超长 header 等已在 §17.6 前 P2-5 覆盖）
- 缺口 3（onDowngrade 2→1）→ **已解决**（G5；onUpgrade 真实 SQLite 已在 §17.6）
- 缺口 6③（解码 >700,000 字节拒绝）→ **已解决**（G3；并确认该分支为防御性深一层、对合法 base64 不可达）
- 缺口 7（e2e 未覆盖 C3/C4 debug 路由）→ **已解决**（G1，真机复跑 36/36）
- 文档不一致 #9（e2e plugin_version 失真）→ **已解决**（G2）
- 文档不一致 #10 = P3-8（导出 zip/VERSION 版本失真）→ **已解决**（G6，App 1.5.6）

### 18 模型页改版：语言模型配置库 UI（2026-11-28，App 1.6.0）

**需求**（用户任务 1，UI 与操作逻辑修改第一项）：语言模型第一级仅保留已保存配置项 + 添加/编辑；添加/编辑页含接口格式选项框、API Key、Base URL、供应商名称备注、获取模型列表按键；模型列表按 Key+URL 自动获取、勾选进入配置；上下文与思考等级预填预置数据且保留修改窗口；保存后列表显示 `供应商备注_模型备注`。

**实现**（App-only，插件/协议/DB 零改动）：

| 模块 | 内容 |
|---|---|
| 数据 | `ModelProfiles.kt` 新增 `ModelProviderProfile`/`ModelProfileEntry`/`ThinkingLevel`/`ModelPresets`；`AppSettings.modelProfiles`（settings_json 可选字段，旧 JSON→空列表）；`provider` 仍为「当前使用」权威配置（引擎零改动），「设为使用」时拷贝（name=供应商备注_模型备注，temperature/maxTokens/timeoutMs 保留现值） |
| 拉列表 | `core/llm/ModelListClient.kt`：OpenAI `GET {base}/models`(Bearer)、Anthropic `GET {base}/v1/models`(x-api-key+version)、Gemini `GET {base}/v1beta/models?key=`（去 `models/` 前缀、仅 generateContent）；非对话模型过滤（embedding/dall-e/whisper/tts/moderation/sora/davinci/babbage/curie）；失败以 error 返回不抛异常 |
| 预置 | `ModelPresets`：按模型名启发式（deepseek 64K、claude 200K、gemini 1M、kimi/moonshot 按档位、qwen-long 10M、glm-4-long 1M、gpt-5 400K、o 系列 200K…未命中 128K）；思考等级 reasoner/r1/o1-o3-o4/qwq→高、thinking/glm-4.5+/qwen3→中，其余关闭；全部可改 |
| UI | `ModelScreen.kt` 第一级重写（配置列表行=标题+格式·上下文·思考副标题+设为使用/●使用中；＋添加配置；生成参数卡片保留为全局、视觉卡片不动）；`ModelEditScreen.kt` 新增二级页（格式/Key/URL/备注/获取列表/勾选/修改窗口 AlertDialog：备注+上下文 K+思考等级四选；保存校验 URL+≥1 模型；已有配置可删除，确认弹窗说明「当前使用不受影响」）；`AppRoot` 加 `model_edit` 路由与标题 |
| 安全 | `SettingsRedaction` 新增第 5 组掩码 `modelProfiles[].apiKey`（debug state 不泄露） |
| 工具 | `tools/mock_llm.py` 新增 `GET /v1/models`（mock-chat/mock-reasoner/text-embedding-mock，后者用于真机验证客户端过滤）；`test/plugin-harness` `ScriptedTransport` 记录 GET headers（+`getHeaders`，向后兼容） |

**自动化**：App 单测 **233→257→277→300**（+24：`ModelProfilesTest` 12 = 预置上下文/思考/格式化/JSON 往返/旧 JSON 兼容/坏 JSON；`ModelListClientTest` 11 = 三格式 URL+鉴权头+解析+过滤+7 类错误语义；`SettingsRedactionTest` +1 = 配置库 Key 掩码）；harness **82/82**（插件零改动复跑）；e2e **36/36**（App 1.6.0 覆盖安装后复跑）。

**真机验证（2026-11-28，设备 8d70e509，App 1.6.0 versionCode 15，Mock LLM+`adb reverse`）**：

| 步骤 | 结果 |
|---|---|
| 第一级 | 空状态提示＋添加按钮→保存后列表显示 **Mock_mock-chat / Mock_infer**（副标题 OpenAI 兼容·128K·思考:关闭/高）；生成参数、视觉卡片保留 |
| 添加页 | 格式选项框（●OpenAI 兼容/Anthropic/Gemini）、Key（掩码圆点）、URL、备注、「获取模型列表」、保存/测试连接 |
| 拉列表 | App→Mock `GET /v1/models` 成功返回 mock-chat/mock-reasoner（**text-embedding-mock 被客户端过滤**）；断连时显示 `获取失败: Failed to connect to /127.0.0.1:19090`（错误路径验证） |
| 勾选+预填 | 勾选后行内显示预填（mock-chat: 备注=模型名·128K·思考:关闭；mock-reasoner: 128K·**思考:高**） |
| 修改窗口 | AlertDialog（备注/上下文 K/思考等级四选，高预选）；备注改 "infer" 确定后行内回显 `备注:infer · 128K · 思考:高` |
| 保存 | 持久化验证（settings_json：id/apiFormat/note/baseUrl/apiKey/models 逐字段，contextTokens=131072、thinkingLevel=off/high）；Snackbar「模型配置已保存」；自动回列表 |
| 设为使用 | provider 同步：name=**Mock_infer**、type/baseUrl/model=mock-reasoner、生成参数保留；debug state 中 provider.apiKey 与 modelProfiles[].apiKey 均 `***` |
| 链路 | 注入真实 `/v1/event` 文本事件 → `action=reply`，engine.provider=Mock_infer、model=mock-reasoner、9ms |
| 编辑/删除 | 回编辑页完整回显（勾选/备注/预置）、「删除配置」确认弹窗（文案含「当前使用中的模型不受影响」）→ 删除后 modelProfiles=0、provider 不变 |
| 环境恢复 | 验证后恢复：provider=MockLLM/mock-model、whitelist=[wxid_lj6mn43zqmhi29]、owner_wxid=''、IME（搜狗/百度）重新启用、验证配置已删除 |

**已知操作注意**（非缺陷）：`input text`/连发 DEL 在中文 IME 下不可靠（拼音联想/丢键），真机 UI 自动化建议先禁用 IME 或人工输入；uiautomator dump 在该 ColorOS 上可能返回陈旧层级，以截屏为准。

**红线核对**：插件零改动（1.3.4 未重推未重启微信）；协议/DB schema 未变；白名单/触发未动；无 Key/token 落仓库（验证用 test-key 为 Mock 约定值）；`reports/` 截图仅本地证据。


### 18.1 模型元数据预填接聚合源（2026-11-28，App 1.6.1）

**背景**：§18 交付后用户反馈「获取的模型上下文与思考等级是错误的」。根因：供应商模型列表接口（OpenAI/Anthropic）只返回 id 列表，不返回上下文/思考元数据，1.6.0 用本地预置表按模型名猜（静态、过时：deepseek 已到 v4.1 1M 而表写 64K、gpt-4.1 实为 1M 而表写 128K、kimi-k2 表写 256K 实为 131072）。

**实现**（App-only，插件/协议/DB 零改动）：

| 模块 | 内容 |
|---|---|
| `ModelMetaClient` | OpenRouter 公开目录 `GET https://openrouter.ai/api/v1/models`（免 Key）；解析 `context_length` + `supported_parameters`（`reasoning`/`include_reasoning`/`thinking` → 支持推理）；跳过 `~` 限速变体、剥离 `:batch` 变体后去重；内存缓存 6h（失败保留旧缓存）；连接 5s/读 8s；**任何失败静默降级（空目录），不阻塞获取列表主流程；不出站任何 Key/用户数据** |
| `ModelMetaResolver` | 纯 JVM 匹配合并：目录 id 末段精确(100)>前缀(80，剩余段须 `.` `-` `_`/数字开头，防 `gpt-4`→`gpt-4o` 误配)>后缀(70)；同分取 id 字典序最小；上下文降级链=**供应商真值(Gemini `inputTokenLimit`)>聚合 `context_length`>预置表**；思考=名字启发式（高/中保持）→目录标记推理且启发式关闭→中 |
| `ModelListClient` | `Result` 携带 `FetchedModel(id, contextTokens)`；Gemini 读 `inputTokenLimit`（1.7.5 起 FetchedModel 不再携带思考档位——思考参数由用户自主配置） |
| ViewModel/UI | 「获取模型列表」并行拉取供应商列表+聚合目录后合并（async/await）；勾选预填上下文回落 `ModelPresets`；`AppContainer` 持有 `modelMetaClient` 单例 |
| 预置表校正 | deepseek 64K→128K、gpt-4.1 128K→1M（作为聚合不可达时的兜底） |

**自动化**：App 单测 **257→277**（`ModelMetaTest` +20：目录解析/变体过滤/软失败/缓存、匹配精确/版本前缀/松前缀拒绝/后缀/确定性 tie-break、合并降级链/思考提升/顺序保持；`ModelListClientTest` 改断言 +Gemini inputTokenLimit）；harness 82/82（插件零改动）；e2e 36/36（1.6.1 覆盖安装后复跑）。

**真机验证（设备 8d70e509，App 1.6.1，Mock 返回真实模型名）**：
- `deepseek-chat` → **160K**·关闭（聚合精确命中 `deepseek/deepseek-chat` ctx=163840；1.6.0 会错填 128K）
- `kimi-k2` → **128K**·关闭（聚合精确命中 `moonshotai/kimi-k2` ctx=131072；1.6.0 预置表错填 256K）
- `deepseek-reasoner` → 128K·高（目录无精确条目 → 预置表回落 + 名字启发式；降级路径 ✓）
- `text-embedding-mock` 被过滤 ✓
- **真实供应商交叉验证**：用户本人随后在设备上以百度千帆（qianfan.baidubce.com v2 兼容端点）拉取并保存 `deepseek-v4.1-flash`，预填上下文 **1048576（1M）** 与 OpenRouter 目录一致（`deepseek-v4.1-flash` 前缀命中 `-1017` 变体）——聚合链路对真实第三方端点生效；该配置为用户数据，保留未动。

**e2e 副作用实录（重要规程）**：`tools/e2e_test.py` 经 `/v1/debug/settings` **整体替换** settings_json——会一并清掉 `modelProfiles`（含用户配置）并改写 triggers。本轮（App 1.6.1）复跑 e2e 36/36 后已恢复 whitelist/owner_wxid/provider，但**用户本人添加的千帆配置被清除且无法复原**（debug state 中 apiKey 仅掩码）。该流程已在 12-04 改为拒绝有用户数据的环境，只面向隔离测试用户，见 §18.10。

**红线核对**：插件零改动；协议/DB schema 未变；聚合源只 GET 公开目录、不带 Key/用户数据；失败静默降级不阻塞主流程；无 Key/token 落仓库。


### 18.2 思考档位接入请求链路（2026-11-28，App 1.7.0）

**背景**：§18.1 后思考等级仍只是配置元信息（不随请求发送）；且聚合目录只返回「是否支持思考」布尔，不区分 low/medium/high/xhigh/max 档位。用户确认做完整方案（枚举+档位表+接入请求）。

**实现**（App-only，插件/协议/DB 零改动）：

| 模块 | 内容 |
|---|---|
| `ThinkingLevel` | 枚举扩展：off/low/medium/high/**xhigh/max**（中文 关/低/中/高/超高/最大）+ rank 序 |
| ~~`ReasoningTiers`~~（**1.7.2 移除**） | 1.7.0/1.7.1 的家族档位表与参数映射（EFFORT_OPENAI/DEEPSEEK_EFFORT/BUDGET_ANTHROPIC/BUDGET_GEMINI/GLM_SWITCH/QWEN_BUDGET/NONE + clamp）**按用户要求整体移除**，改为直传语义 |
| 请求链路 | `ProviderConfig.thinkingParam/reasoningEffort`（1.7.5 起激活时从勾选条目同步；thinkingParam 取值 ""/enabled/disabled，reasoningEffort "" = 不添加）→ `AgentEngine` 两处主链路 `LlmRequest.thinkingParam/reasoningEffort` → **OpenAI 兼容客户端原样注入 `thinking` 与 `reasoning_effort`（无家族改写/无探测）**；**Anthropic/Gemini 原生端点不注入**（思考参数仅对 OpenAI 兼容端点生效）；「测试连接」同样携带两参数。视觉描述/巩固/反思请求不携带（保持现状） |
| UI | 修改窗口对**全部模型统一渲染六档**（关/低/中/高/超高/最大，1.7.2 直传语义）；列表副标题中文档位 |
| 回归红线 | **两参数都未启用（默认/旧数据）时请求体与无思考参数完全一致**——`LlmReasoningTest` 逐字段锁定（无 reasoning_effort/thinking/enable_thinking/thinkingConfig，字段集合逐一断言）；档位探测机制已随 1.7.5 撤销 |

**自动化**：App 单测 **277→300→301→284→291→292→282→283**（1.7.2 删除家族档位表；1.7.5 撤销探测后 `LlmReasoningTest` 重写为参数直传断言 8 项：thinking enabled/disabled 原样注入、effort 任意取值透传、双参数独立、默认字段集回归、Anthropic+Gemini 原生端点不注入；`ModelProfilesTest` +旧字段迁移与参数摘要；`ModelMetaTest` 移除思考档位断言）；harness 82/82（插件零改动）。

**真机验证（设备 8d70e509，App 1.7.0，Mock 1.7.0 含 gemini `:generateContent` 端点与多家族模型名）**：
- provider=model=gpt-5、thinkingLevel=high → 注入真实事件 → mock 请求日志请求体含 **`"reasoning_effort": "high"`**，无 GLM/Qwen 字段（端到端：配置→激活→引擎→客户端→HTTP）
- thinkingLevel=off → 请求体 keys 仅 `max_tokens/messages/model/stream/temperature`，**无任何 reasoning 字段**（回归红线 ✓）
- **DeepSeek 家族修正（App 1.7.1）**：provider=model=deepseek-v4.1-flash → 注入事件 → mock 请求日志 **reasoning_effort 序列 ['low', 'max']**（low/max 两档端到端 ✓；off 不发送、medium→clamp high 由单测锁定）
- **直传简化（App 1.7.2）**：`glm-4.6`+超高 → 请求体 **`"reasoning_effort": "xhigh"`** 原样透传（1.7.1 会改写为 thinking.type，1.7.2 起不再改写）；`deepseek-v4.1-flash`+低 → `"reasoning_effort": "low"`；均无 thinking/enable_thinking 家族字段；off/空回归不变
- **档位探测（App 1.7.3/1.7.4）→ 已撤销（1.7.5）**：探测+对照组机制（1.7.3 逐档 HTTP 探测、1.7.4 对照组假档位防「静默忽略」虚报）按用户要求于 1.7.5 整体撤销，改为思考参数自主配置（见下）
- **思考参数自主配置（App 1.7.5；1.7.6 thinking 加 disabled）**：修改窗口 = ①`thinking` 参数三态选择（不添加/enabled/disabled，请求体 `thinking: {"type": <值>}`，对应 GLM 等）；②`reasoning_effort` 参数开关 + 取值输入（快选 off/low/medium/high/xhigh/max、可手输任意值，请求体原样直传）；两参数独立、按模型条目保存、激活同步、默认都不添加 → 请求体与无思考参数完全一致；旧字段自动迁移（thinkingLevel 非 off → reasoningEffort；thinkingEnabled=true → thinkingParam=enabled）。真机：deepseek-v4.1-flash + thinkingParam=disabled + effort=low → mock 请求体含 **`thinking: {type:disabled}` 与 `reasoning_effort: "low"`**；默认态两字段均无（回归 ✓）
- 设备现场已恢复（provider=MockLLM/mock-model、thinkingLevel 空、whitelist/owner/token 原样）

**红线核对**：插件零改动；协议/DB schema 未变；默认档请求体字节不变（单测锁定）；档位/预算映射集中在 ReasoningTiers；无 Key/token 落仓库。

### 18.3 视觉模型配置 UI 改版（2026-11-28，App 1.7.7）

**需求**：视觉配置的「启用视觉」与「同意上传图片」两开关合并为单个开关；第一级视觉卡片保留合并后的「启用视觉」+「复用语言模型配置」两个按钮；其余配置项复用语言模型编辑页（ModelEditScreen）改版后的 UI。

**改动（App-only，插件/协议/DB 零改动，引擎零改动）**：

| 文件 | 内容 |
|---|---|
| `Config.kt` | `VisionConfig` 新增 `withMergedSwitch(on)`（开=enabled/consent 同步置 true、关=同步置 false）与 `mergedSwitchOn`（显示态=`enabled && consent`）；**数据模型/JSON/`isConfigured()` 不变**——隐私红线不变（仍双开才上传） |
| `MainViewModel.kt` | 新增 `setVisionEnabled(on)`（合并开关唯一写入口，toast 提示）与 `saveVisionProvider(provider, maxTokens)`（只保存 provider/maxTokens，不触碰开关）；`testVisionConnection` 未配置文案去掉「勾选同意」措辞 |
| `ModelScreen.kt` | 视觉卡片重写：说明文字 + 配置摘要行（标题=provider.name，副标题=`格式 · 模型 · maxTokens tokens` 或「未配置 · 点击录入」，点击进入二级页）+「● 启用视觉」合并开关 +「复用语言模型配置」按钮（拷贝主模型 type/baseUrl/apiKey/model，保留视觉侧 temperature=0.2/maxTokens=900/timeout=60s，name=视觉模型）；原平铺表单（格式三选/URL/Key/模型/Tokens/保存/预设）全部移除 |
| `VisionEditScreen.kt`（新增） | 「编辑视觉模型」二级页，复用 ModelEditScreen 结构：①接口与密钥（格式三选/URL/Key/名称备注）；②模型列表（「获取模型列表」+**单选**勾选，已选项显示聚合上下文预填信息仅供参考；拉取失败时已选项仍可见）；③视觉参数（视觉最大 Tokens + DeepSeek Flash 预设 + 建议 ≥900 提示）；底部「保存配置」（校验 URL 非空+已选模型，同语言模型页）与「测试视觉」（先静默保存再测试，停留页面）；保存不改动 enabled/consent |
| `AppRoot.kt` | 新增 `vision_edit` 子页路由与标题「编辑视觉模型」；ModelScreen 增加 `onOpenVisionEdit` 回调 |
| `VisionConfigTest.kt`（新增 6 项） | 合并开/关同步置位、不改 provider/maxTokens、旧数据 enabled=true/consent=false 显示为关且打开后双 true、`isConfigured` 仍要求双开+provider 完整（红线回归）、JSON 往返仍保留双字段 |

**自动化**：App 单测 **283→289**（+VisionConfigTest 6）；harness **82/82**（插件零改动）；插件包重构建无差异（1.3.4 不变）。

**真机验证（设备 8d70e509，App 1.7.7 覆盖安装，数据保留；原截图目录 `reports/ui-177/` 当前工作区未留存）**：
1. **配置跨升级保留**：vision.enabled/consent=true、deepseek-flash @ api.deepseek.com、modelProfiles 2 条（千帆/DeepSeek，用户重填的真实 Key）完好。
2. **视觉链路回归（真实 DeepSeek API）**：注入合成「白底蓝色三角」PNG 事件（talker=wxid_e2e_friend，不经插件、不发真实微信）→ `图片缓存成功 img_bff902ee….png · 371B` → `视觉识别成功: 蓝色三角形…背景为纯白色`（准确）→ 主模型正常回复（3021ms）；`/v1/debug/state.vision`: requests=1, api_calls=1, failures=0。
3. **UI 结构**：第一级视觉卡片=摘要行（「视觉模型 · OpenAI 兼容 · deepseek-flash · 900 tokens」）+「● 启用视觉」+「复用语言模型配置」，平铺表单已移除；点摘要行进入「编辑视觉模型」二级页（三卡片齐全、已选模型预填、保存/测试视觉在底部）。
4. **合并开关联动**：点开关关 → `/v1/debug/state` vision.enabled=false **且** consent=false（同步置位）；再点开 → 双 true，按钮恢复「● 启用视觉」。

**追加修复 2（App 1.7.9，Typography 固定颜色清理）**：按用户要求移除 `AppTypography` 全部固定 `color`（6 个样式）——这是 1.7.8 Snackbar 白字事故的根因。外观 1:1 保持：33 处无显式色的 `bodySmall/labelSmall` 提示文本自动扫描后显式补 `WcaiMuted`（多行调用 1 处补丁语法错误已修），对话框 1 处 `bodyMedium` 补 `WcaiText`；白色正文类从 `LocalContentColor`（onBackground/onSurface=WcaiText）继承不变；按钮/输入框/导航栏颜色链路（labelLarge/label colors/NavigationBarItemDefaults）不经过被清理的样式，不受影响。真机核对首页（KeyValueRow/StatTile 灰标签）、模型页、视觉编辑页、人格页、设置页与 Snackbar（仍白底黑字）截图均与 1.7.8 一致（`reports/ui-177/v179_*.png`）；无功能/协议/DB 变更，单测 289/82 不变。

**追加修复（App 1.7.8）**：用户反馈保存配置时底部白色横幅（Snackbar）文字为白色、可读性极差。根因：默认 Snackbar 容器取 `inverseSurface`（浅色），且全局 `Typography` 把 `bodyMedium` 颜色固定为浅色 `WcaiText`，Snackbar 内部 `Text` 的样式色会盖过 `contentColor` 参数（`style.color.takeOrElse`）——单传 `containerColor/contentColor` 只能改背景。修复：AppRoot 唯一 `SnackbarHost` 改为自定义 content 的 Snackbar（容器显式白色 + 消息 Text 显式黑色，App 全部 toast 走此一处）。真机复验：触发「视觉已启用」toast 截图确认白底黑字清晰可读（`reports/ui-177/snackbar_toast_fixed.png`（当前工作区未留存））；无功能/协议/DB 变更，单测不变 289/82。

**红线核对**：插件零改动；协议/DB schema 未变；`isConfigured()` 双开语义不变（单测锁定）；`SettingsRedaction` 掩码面不变（未新增密钥字段）；模型页语言模型部分未触碰（ModelProfilesTest/ModelListClientTest/ModelMetaTest/LlmReasoningTest/SettingsRedactionTest 随全量基线通过）；无 Key/token 落仓库（文档一律 `sk-…` 占位）。

### 18.4 选项按钮排版修复（2026-11-29，App 1.7.10）

**需求（用户反馈）**：① 模型参数对话框中 thinking 三个选项（不添加/enabled/disabled）单行宽度不够、字符甩到按钮内第二行；② 表示选中/未选中两态的按钮在选中时因「● 」前缀使文字变长产生换行。

**根因**：选中态用 `"(if (选中) "● " else "") + label` 文字前缀实现——选中时文字变长，在 `weight(1f)` 均分的窄按钮里放不下而换行甩字；effort 六选项（off/low/medium/high/xhigh/max）硬塞一行同样溢出。

**修复（App-only，插件/协议/DB/引擎零改动）**：

| 文件 | 改动 |
|---|---|
| `Components.kt` | 新增 `OptionButton(text, selected, onClick, modifier, enabled)`：选中态用**颜色**表达（绿底 `WcaiGreen` + 深色字 + SemiBold），未选中=透明底+边框+浅色字；`maxLines=1 + ellipsis + softWrap=false` 兜底超长标签；`contentPadding` 收窄（水平 8dp/垂直 6dp）适配窄按钮 |
| `ModelEditScreen.kt` | 格式三选（OpenAI 兼容/Anthropic/Gemini）、thinking 三选改 `OptionButton`；effort 六快选项由 `Row` 改 **`FlowRow`**（按内容宽度自然排列、放不下时整按钮换行，不再硬塞一行） |
| `VisionEditScreen.kt` | 格式三选改 `OptionButton` |
| `MemoryScreen.kt` | 记忆权限三选（跟随全局/允许/禁止）改 `OptionButton` |
| `ModelScreen.kt` | 「● 启用视觉」改 `OptionButton("启用视觉", selected=mergedSwitchOn)`；ProfileRow「● 使用中/设为使用」改 `OptionButton("使用中"/"设为使用", selected=active)` |

共替换 8 处「● 前缀」选中态（grep 复核 UI 目录仅剩注释一处）。选中态语义不变：开关仍走 `setVisionEnabled`（合并开关唯一写入口）、`isConfigured()` 双开红线不动。

**自动化**：App 单测 **289/289**；harness **82/82**（插件零改动）。

**真机验证（设备 8d70e509，App 1.7.10 覆盖安装 versionCode 27，数据保留）**：
1. 覆盖安装后 `/v1/ping` version=1.7.10、engine=ready；vision.enabled/consent=true、modelProfiles 2 条、provider=deepseek-flash 全部保留。
2. uiautomator 结构核验：模型页第一级按钮文本=`设为使用`/`使用中`（无●前缀）；编辑页格式三选文本干净；参数对话框 thinking 三选 + effort 六选项（FlowRow 两行布局：off/low/medium/high 一行、xhigh/max 换行）、点击 enabled/medium 切换选中正常；视觉编辑页格式三选、记忆人详情记忆权限三选（跟随全局/允许/禁止）文本全部单行完整。
3. 截图证据 `reports/ui-fix/`（当前工作区未留存）（model_page/model_edit/params_dialog_selected/vision_edit/memory_permission_selected 等 9 张）；视觉模型子代理（GLM-5.3-Flash）逐图审查确认：全部按钮文字单行完整无换行甩字、选中态绿底清晰、无截断省略号 → **排版修复验收 PASS**。
4. 探索过程改动的 `memory_policy_wxid_e2e_friend` 已恢复（删 kv 键回到「跟随全局」），DB 属主修正回 u0_a181、user_version=2、74 条消息完整。

**红线核对**：插件零改动（harness 82/82 不变）；协议/DB schema 未变；引擎/数据模型零改动（纯 Compose UI 层）；`VisionConfig` 数据模型与 `withMergedSwitch` 语义不变；无新增密钥字段；无 Key/token 落仓库/文档（截图仅含界面结构，Key 均掩码显示）。

### 18.5 「启用视觉」改标准开关（2026-11-29，App 1.7.11）

**需求（用户指定）**：视觉卡片第一级的「启用视觉」由胶囊按钮（OptionButton 颜色化选中态）改为标准**开关（Switch）**。

**改动（App-only，单文件）**：`ModelScreen.kt` 视觉卡片——配置摘要行（provider 名称/副标题，点击进二级页）与「启用视觉」改为上下堆叠，启用项用既有 `SwitchRow`（左标签 + 右 Material Switch，绿轨道+深色滑块为开）；`onCheckedChange` 直调 `vm.setVisionEnabled(on)`（合并开关唯一写入口不变，`withMergedSwitch` 同步 enabled/consent 的语义与隐私红线零改动）。

**验证**：单测 **289/289**；真机 1.7.11 覆盖安装后——① uiautomator 结构：开关节点 `checked=true clickable=true`，与「启用视觉」标签同行右侧；② **开关联动红线复验**：切关 → `/v1/debug/state` vision.enabled=**false 且 consent=false**（双字段同步），切开 → 双 **true**（用户原配置已恢复开启）；③ 截图 `reports/ui-fix/vision_switch_off.png`（当前工作区未留存） / `vision_switch_on.png`（灰轨道/绿轨道两态）交视觉模型子代理审查确认布局正常。

**红线核对**：插件零改动；协议/DB 未变；`SwitchRow` 复用现有组件（记忆页/模型参数页同款）；`setVisionEnabled` 仍是唯一写入口；无新增密钥字段。

### 18.6 「设为使用/使用中」按钮固定宽度对齐（2026-11-29，App 1.7.12）

**需求（用户指定）**：语言模型列表各行的「设为使用」（4 字）与「使用中」（3 字）按钮宽度随内容收缩，列表各行按钮宽度不一致。

**改动（App-only，单行）**：`ModelScreen.kt` ProfileRow 的 OptionButton 加 `Modifier.widthIn(min = 92.dp)`——按 4 字宽度统一最小宽度，按钮不再随内容收缩。

**验证**：单测 **289/289**；真机 1.7.12 覆盖安装后 uiautomator 实测：两条配置行按钮容器宽度完全一致（均 242px）、右缘对齐（right_edge=1006px）；「使用中」3 字在统一宽度内居中自然。截图 `reports/ui-fix/profile_buttons_aligned.png`（当前工作区未留存）。

**红线核对**：插件零改动；协议/DB 未变；纯 UI 一行改动；无新增密钥字段。

### 18.8 语音 ASR（2026-11-29，App 1.8.0 + 插件 1.4.0）

**当时的需求（现状见 [交接 §7.2](../HANDOVER_NEXT.md#72-phase-c-后续建议按优先级)）**：语音消息自动转写为文本注入主模型（同视觉两段式：语音→ASR API→转写注入提示词与当前消息文本）。

**链路（协议 v1 新增可选字段，向后兼容）**：
```
微信语音消息 → 插件 isVoice() → content XML 解析 bufid/voicelength
  → voice2/<bufid前2>/<bufid[2:4]>/msg_<bufid>.amr 读 SILK（微信进程内已解密）
  → WA 宿主 silkToMp3 转 cacheDir 临时 mp3 → base64 → 事件字段 voice_b64/voice_ms
→ App：BridgeJson 解析（≤2,000,000 字符 / voice_ms 1..600_000）
  → EventGate.resolveVoice → MediaCache.storeBytes 落盘（新增 MP3 魔数 ff Ex/ID3；≤1.2MB）
  → AgentEngine.resolveVoiceTranscript（asr.isConfigured 双开红线 + maxSeconds 超长跳过）
  → AsrClient（OpenAI 兼容 POST {base}/audio/transcriptions，multipart：file/model/language=zh）
  → 转写注入 PromptBuilder（语音两态：有转写=听到了内容；无转写=没能转写+禁止编造）+ 当前消息文本「（语音内容：…）」
```

**关键调研结论（探针验证，2026-11-29 凌晨）**：微信语音 = SILK v3（文件头 `02 23 21 53 49 4c 4b 5f 56 33`）；voice2 路径规律 `<bufid前2>/<bufid[2:4]>/msg_<bufid>.amr`；插件进程可读 voice2 文件；WA `silkToMp3` 可用（SILK 5184B→MP3 21696B 实测）；探针曾因 onLoad 主线程 HTTP 报 NetworkOnMainThreadException——正式实现全部在 worker 线程。

**实现**：
| 侧 | 文件 | 内容 |
|---|---|---|
| 插件（1.4.0） | Service.java | isVoice 分流（msgType=voice、占位 [语音]）；XML 解析 bufid/voicelength → job 字段；worker 内 wcaiResolveVoiceFile（voice2 枚举）+ wcaiConvertVoiceToMp3Base64（silkToMp3→base64，>2MB 拒、>1.5MB 拒、临时 mp3 即删）；失败回落占位（语音文件未找到/转码失败日志） |
| 插件（1.4.0） | Bridge.java | wcaiDispatchToApp/wcaiBuildEvent 加 voiceB64/voiceMs 参数；事件可选字段 voice_b64/voice_ms |
| App（1.8.0） | Models/BridgeJson/EventGate/AppContainer | ChatEvent.voiceB64/voiceMs + MSG_TYPE_VOICE；解析上限；admit 加 resolveVoice；resolveVoice 落盘（MediaCache sniffMagic 新增 MP3——**修复点：voice mp3 曾因魔数不被识别而静默拒绝**） |
| App（1.8.0） | AsrClient.kt（新增） | OpenAI 兼容 audio/transcriptions（multipart；AsrTransport 注入可测；仅 OpenAI 类型，Anthropic/Gemini 无 ASR 语义） |
| App（1.8.0） | Config.kt | AsrConfig（enabled/consent 双开红线 + provider + maxSeconds=60，withMergedSwitch 同视觉语义）；AppSettings.asr |
| App（1.8.0） | AgentEngine/PromptBuilder | resolveVoiceTranscript（超长跳过日志）；AsrTranscriber 接口注入；PromptContext.voiceTranscript；语音两态提示词 + 当前消息「（语音内容：…）」 |
| App（1.8.0） | ModelScreen/AsrEditScreen/AppRoot/MainViewModel | 模型页新增「语音识别（ASR）」卡片（摘要行+合并开关+复用按钮，同视觉卡片结构）；asr_edit 二级页（URL/Key/名称/模型/上限秒数/保存/Whisper/Groq 预设）；setAsrEnabled/saveAsrProvider |
| App（1.8.0） | SettingsRedaction | 第六组掩码 asr.provider.apiKey |
| mock | mock_llm.py | /audio/transcriptions 端点返回固定转写「明天下午三点记得开会，把材料也带上」+ stats.asr 计数 |

**自动化**：App 单测 **307/307**（+18：AsrClientTest 9——成功/端点拼接/Bearer+表单/HTTP 错误/空 text/空字节/未配置/非 OpenAI/非法 JSON；AsrConfigTest 3——合并开关/双开红线/JSON 往返；CoreTest voice 解析 4；PromptBuilderTest voice 两态 2）；插件 harness **96/96**（+14：voice XML 解析/触发回复/占位文本/voice_ms/voice_b64 转码上报+帧头校验/silkToMp3 调用/downloadImg 护栏/media_path 缺失/回落两态；MockHost 加 silkToMp3 mock、mock voice 目录经系统属性注入）。

**真机验证（设备 8d70e509，App 1.8.0 + 插件 1.4.0 覆盖安装）**：
1. 插件 v1.4.0 已加载（adb root kill + 重启微信路径）。
2. **合成语音事件（真实微信语音 mp3 21814B，经真实桥接 /v1/event）**：
   - 未配置 ASR：`语音缓存成功 img_voice_evt-…mp3 · 21814B · mp3` → 回复走占位态（「语音我这边没听清，方便打字说一下吗？」）——**降级正确**；
   - 配置 ASR → mock（127.0.0.1:19090，http://127.0.0.1:19090/v1，whisper-1）：`语音转写成功(14ms): 明天下午三点记得开会，把材料也带上` → mock stats.asr=1 → 主模型回复「收到！明天下午三点开会，材料我记着了，不会忘。」（还调了 memory_save 存记忆）——**完整链路 PASS**。
3. 验证后设备设置已从备份恢复流程验证（真实 DeepSeek Key 完好 apiKeyLen=35、vision 双开、modelProfiles 2 条）；探针 debug 路由 `/v1/debug/voice/probe` 已移除并重验 307/307；**ASR 配置已按用户提供的 SiliconFlow Key 启用（设备侧，用户实测用）**。
4. **真实 SiliconFlow ASR 实测（2026-11-29，用户提供 Key，只存设备）**：`curl` 直接验证——标准 WAV 200（纯音乐转写空文本）、截短 WAV 200、**WA silkToMp3 产物 mp3 全部 500（24k/16k/长语音三种变体一致）**；Android c2.android.mp3.decoder 同样判该流 CORRUPTED（work failed: 14）→ 结论：**WA silkToMp3 产物为坏流，与服务无关**。
   **修复（App 侧）**：新增 `VoiceWav`（MediaCodec async callback + extractor.readSampleData 帧对齐喂入 + HandlerThread 隔离 + 哨兵值队列——手工切块喂入判 CORRUPTED、同步模式触发 Android 14 "Pending dequeue" 已知 bug、`LinkedBlockingQueue.offer(null)` NPE，三个坑逐一踩过并修复）；`AsrClient.transcribe` 支持 fileName/fileMime；适配器 mp3→WAV→上传。
   **修复后真机验证**：合成语音事件（真实微信语音 mp3）→ `ASR wav 转换成功: 24236B` → SiliconFlow 真实转写成功（探针历史语音转写「别管了。」9.6s；mock 14ms）→ 主模型自然回应转写内容。最终清理版（探针路由已移除）复验通过。
5. **真实语音消息端到端（2026-11-29 13:14，用户用「渚」账号发真实语音）**：插件 `[VOICE] rawLen=4 bufid= voicelength=0`——**真机语音 content 不含 voicemsg XML**（bufid 拿不到）→ **修复（插件 1.4.1）**：① voice2 目录哈希实测修正为 `md5(bufid)` 前 4 位（`md5("34130011...")=3ca5... → voice2/3c/a5/msg_<bufid>.amr`；此前按 bufid 字符直取目录是错的）；② bufid 拿不到时**回退扫描 voice2 取 60 秒窗口内最新 .amr**（递归扫描，worker 线程内）。真机重发验证：`语音回退定位（最新文件）→ 语音本地命中转码 b64Len=63488 → App 语音缓存 47616B → ASR wav 转换成功 285740B → SiliconFlow 真实转写 3402ms：「你要的是这个金斧头还是这个银木头？」→ 主模型自然回应`——**完整端到端 PASS**。
6. UI：模型页「语音识别（ASR）」卡片与 asr_edit 页真机 uiautomator 结构核验齐全（截图 `reports/ui-fix/asr_card_real.png`（当前工作区未留存）、`asr_edit_real.png`）

**红线核对**：协议新增字段全部可选（voice_b64/voice_ms；旧 App 忽略、旧插件不带→App 占位）；`protocol` 仍 1；插件不联网不新增线程（转码在既有 worker，WA 宿主 API）；语音字节只在微信进程（读）与 App 私有 cacheDir（落盘），不落库；ASR 双开红线（enabled+consent，AsrConfig 单测锁定）；`asr.provider.apiKey` 掩码（SettingsRedaction 单测范围）；失败/超长/未配置一律回落占位，文本链路无回归（307/307 既有用例全绿）；真机设置恢复流程遵守「整体替换取值源=原始 XML」教训（真实 Key 完好）。

**本节收尾状态**。真实 SiliconFlow 转写、真实微信专用语音的端到端复测及 ASR 界面结构核对已在上文记录。截图当前工作区未留存。较新的精确归属和分身闭环分别见 [§18.13](#1813-12-05-分身真实语音归属及单样本验收)、[§18.14](#1814-12-05-分身真实语音自动回复闭环)，故障回退和数字单条复测见 [归档 §0.0-31](handover/history-2026-11-to-12.md#31-12-10-分身连续语音asr-503-回退与-6382-复测)。

### 18.9 多用户（应用分身）适配 + 当前消息重复问题修复（2026-11-29，App 1.8.1 + 插件 1.4.2）

**一、用户反馈：分身 AI「我只说了一句，它却说我发了两声」**

复盘证据（分身 user 999，走真实 DeepSeek）：
- 插件日志 `收到消息: 樱尾羽希 → 你好` **仅 1 条**；App 日志同样只有 1 条；
- DB `messages` 表「你好」**仅 1 条**（msg_id=789051）→ **消息本身没有重复，是模型读错了上下文**；
- 直接原因：测试期间注入的合成事件残留在同一会话历史里（上一轮 AI 回的是「收到收到~…」），模型把这声「收到收到」算进了用户本轮发言。

**二、由此暴露的两个真实缺陷（已修）**

1. **时间戳单位未做防御**（`AgentEngine.kt:175` 一带）：
   App 内部一律毫秒，但插件上报的 `create_time` 来自微信、协议未约定单位。一旦同会话混入秒级与毫秒级（实测合成事件为 10 位秒、真机微信为 13 位毫秒）：
   - `recentMessages` / `sortedBy { createTime }` 排序错乱（秒级数字恒小于毫秒级，旧消息会排到新消息之后）；
   - `mergeHistory` 的 `abs(t1-t2) < 2000` 去重判断失效。
   修复：新增 `com.wechatai.app.core.model.normalizeTimestampMs`（<1e11 视为秒并 ×1000，0/负数原样返回），在 `BridgeJson.parseEvent` 的 message 与 history 两处统一归一化。

2. **当前消息去重逻辑不可靠**（`mergeHistory`）：
   原实现用 `out.removeAll { … out.indexOf(it) > out.size - 3 }` —— 在遍历中修改集合且依赖 `indexOf`，条件本身脆弱。而主流程是**先落库当前消息、再读 recentMessages**，因此 stored 里必然包含当前这条；插件侧虽按 msgId 排除，但 `getMsgId()` 为 0 时会漏排。一旦漏排，当前消息会同时出现在 history 与末尾 user 消息里，模型看到重复的一轮（即用户感知的「说两声」）。
   修复：抽出 `isCurrentMessage(msgId, text, createTime)`，**优先按 msgId 判等**，退化到「相同文本 + 时间差 <2s（归一化后比较）」；对 stored 与 pluginHistory 两个来源都过滤；排序也改用归一化后的时间。

**三、测试**

| 用例 | 断言 |
|---|---|
| `normalizeTimestampMsKeepsMilliseconds` | 13 位毫秒原样返回 |
| `normalizeTimestampMsConvertsSeconds` | 10 位秒 → 毫秒，与同刻毫秒值相等 |
| `normalizeTimestampMsLeavesUnknown` | 0 / 负数原样返回 |
| `parseEventNormalizesSecondsToMillis` | message 与 history 的 create_time 均归一化 |
| `parseEventKeepsMillisUnchanged` | 毫秒值不被二次放大 |
| `currentMessageAppearsOnlyOnceInPrompt` | 干净会话下请求体中当前消息**只出现 1 次** |
| `currentMessageNotDuplicatedWhenAlsoInStoredHistory` | 同一消息再次进来时提示词不出现两次 |
| `secondsAndMillisTimestampsDoNotBreakHistoryOrder` | 混用单位时历史仍按「旧→新」入提示词 |

App 单测 **307 → 315 全绿**。

**四、变异测试（确认新用例非空转）**

把 `mergeHistory` 里对 stored 的当前消息过滤删掉（复现原缺陷）后重跑：
**315 项中 2 项 FAIL**（`currentMessageAppearsOnlyOnceInPrompt`、`currentMessageNotDuplicatedWhenAlsoInStoredHistory`）；
恢复代码后回到 315/315 全绿。

**五、真机验证（App 1.8.1，user 999，真实 DeepSeek）**

清空分身对话记录后：
- 干净会话发「你好」→ `你好呀，这么晚还没睡？`（1107ms）——**不再误判「两声」**；
- 同会话再发一次「你好」→ `你好呀～ 刚加上好友吧？我叫小满。…`（964ms）——**仍无误判**；
- 复测后已清空验证数据（messages=0），分身配置（真实 DeepSeek / 视觉 / ASR / 2 条模型配置 / 端口 18766 / 触发关闭 / 白名单主账号）全部保留。

**遗留（非阻塞）**：历史里**已经**被误判污染的会话不会被自动清洗（本次已手工清空分身的）。若其它会话出现类似误判，可用同一方式清 `messages` 表，或等历史自然滚出 `maxHistoryMessages` 窗口。


### 18.10 2026-12-04 审查遗留修复离线验证

起点为 `c1af236`，附带报告为 `reports/code-review-20261203.md`。本次设备离线，源码插件为 1.4.4、协议 v1、DB v2。此前的设备部署和 P1 验收见 [归档 §0.0-5](handover/history-2026-11-to-12.md#5-代码审查-p1-修复2026-12-03本轮) 与 [§0.0-6](handover/history-2026-11-to-12.md#6-真机部署与-voicewav-instrumented-验证2026-12-04)。当前交付另见 [交接首页](../HANDOVER_NEXT.md)。

| 验证 | 覆盖 |
| --- | --- |
| App JVM 自动化 | 同文不同 ID／发送者、未知时间、旧库混合单位截窗，SQLite 精确前缀删除，缓存原子并发发布，语音转写只在用户角色，回复和工具请求总字符预算，备份规则，鉴权前置、半包拒绝、停机回收和媒体／文本池隔离 |
| 网络测试 | 只在主机回环使用合成 ASR 端点，验证 multipart、拒绝自动重定向、超长和慢速响应降级。表情下载使用模拟 DNS 和受控传输断言地址校验、分块字节预算与总期限 |
| 插件 JVM 仿真 | 主用户／分身目录和内容归属，缩略图与原图独立分支，语音精确路径、缺失／歧义、大小门槛、失败清理、XML 属性、队列老化、停用及慢唤醒 |
| 变异 | 在四份临时副本分别破坏 Context 取根、缩略图、原图和精确语音路径。四份均触发对应失败断言 |
| Android 用例 | `ReviewRegressionInstrumentedTest` 使用测试 APK 的私有数据库，包含暂停与静默、并发重复投递、删除期间的巩固取消、Android SQLite 删除计数、敏感路由和唤醒组件可见性 |

最终强制重跑 JVM **342/342**（30 个套件），插件 **134/134**。四组变异在独立副本触发预期断言。`assembleDebug` 和 `assembleDebugAndroidTest` 构建成功，APK 内置插件的 9 个文件逐字节匹配 1.4.4 源码。AAPT 确认 `WakeService` 非导出及两套备份规则。Python 脚本语法检查及主用户拒绝路径通过。Android 测试 APK 已构建，设备用例未执行。本地 App 和测试 APK 的证书一致。该证书与上次 `dist` 交付的 APK 证书不同，本次构建用于本地验证。

设备端仍需验证 WA 宿主兼容、MediaCodec、ColorOS 唤醒、真实腾讯 CDN 以及 OEM 备份和迁移。语音没有可靠 bufid 的设备仍使用 `[语音]` 占位。

E2E 脚本要求提前在独立测试用户安装 debug App，并设置专用桥接端口。脚本拒绝主用户和已有用户数据，申请不会覆盖现有条目的 ADB 转发，退出时清理本次映射。以下为参数示例。

```bash
python tools/e2e_test.py --serial TEST_SERIAL --user 110 \
  --device-bridge-port 18776 --host-bridge-port 28776 \
  --device-llm-port 19091 --host-llm-port 29091
```

### 18.11 2026-12-04 至 12-05 分身真机回归

ColorOS PJZ110，分身 user 999。同签名覆盖安装 App 1.8.1（31）和分身测试 APK。安装前后比对两套用户的 App 设置、桥接令牌、插件配置摘要和原数据库文件标识，均一致。机主测试前未发现 App 数据库，安装后同样未发现。分身插件 1.4.4 的九个文件使用原始字节流核对一致。机主插件和 `dist/` 保留 1.4.3。

| 验证 | 结果 |
| --- | --- |
| 本地自动化 | App JVM 343 项通过，插件仿真 134 项通过 |
| 分身 Android 用例 | 15 项通过，1 项跳过。含原生 SQLite、并发去重、暂停与静默、清理期间的巩固保护、敏感路由及服务可见性、设备上的 MediaCodec、ASR 模拟接口和腾讯公网 CDN |
| 分身真实模型 | 合成文本 953 ms，图像 2,531 ms，重复图像 625 ms。真实视觉调用 1 次，重复图像命中缓存 1 次，重复文本事件被跳过。测试直接调用 App 桥接，未向微信会话发送消息 |
| 本机 HTTP | 动态 ADB 转发端口可访问，缺少令牌返回 401，超限返回 413。截断正文的 TCP 半关闭经过 ADB 转发时未收到状态行，JVM 本地套接字用例通过 |
| WAuxiliary | 1.4.4 在分身宿主加载，12-05 12:39（北京时间）日志记录配置同步成功 |
| ColorOS 后台 | 切到分身微信后，内核显示 App 进入 `do_freezer_trap`，桥接多次超时。主动发送同一唤醒 action 后仍未及时恢复。正常后台自动回复验收未通过 |

分身 Android 回归为每个用例分配独立的临时设置和数据库名。真实模型烟测另用一个合成会话 `wxid_review_device_cf740cfa4203`，该会话由分身 App 保存。

12-04 首次验收期间，ADB 列表显示设备在线，设备端命令却无响应。定向重建 ADB 会话后，列表曾短暂没有设备，后续 ADB 命令恢复。用户确认线缆未断开，手机在超时期间仍显示 USB 调试已打开。插件文件的首次字节比较受 `adb shell` 换行转换影响，改用原始字节输出后确认一致。12-05 后台观察的 0、15、30、50、70 秒检查点均显示 App 冻结且请求超时，之后 ADB 文件读取、shell 和前台启动命令陆续超时。

公网 CDN 用例下载的是公开图片。实际微信表情、当前版本的真实微信收发、真实微信语音与 ASR 服务商全链路、OEM 备份和迁移均待验证。语音用例跳过的原因是缺少真实 MP3 样本，分身 ASR 当前关闭。

#### ADB 命令恢复后的复核

- 手动拉回分身 App 后，桥接立即返回 HTTP 200，确认收到过分身插件心跳。控制连接保留不足长度的正文时返回 408，非本机 Host 返回 400。ADB 半关闭仍未返回状态行。
- 两套 App 的设置、桥接令牌和数据库文件标识再次核对一致，机主插件配置摘要也一致。分身插件配置在同步后写回，记录了北京时间 12:39:15 的同步时间，配置文件摘要随之变化。当前桥接地址、端口和令牌匹配，同时比对的 16 项 App 下发配置全部一致。同步前只保存了文件摘要，无法核对改写涉及的每一个字段。
- 第二次切到分身微信的瞬间桥接仍返回 200。8、16、26 秒复测均超时，同期 ADB 的进程查询也超时。这一轮无法判定唤醒广播是否送达，也无法单凭这组结果确认进程何时再次冻结。此前已有 ADB 仍能读取内核状态时观测到的冻结证据。

#### 手机本地探针复测

手机上的临时脚本独立完成切换、HTTP 探测、内核等待状态读取和前台恢复。探针使用无令牌的本地请求，正常的 401 表示服务器可达且鉴权仍生效。

| 分身状态 | 手机上直接访问桥接 | App 内核状态 |
| --- | --- | --- |
| App 前台及刚切到分身微信 | 401 | 正常等待网络事件 |
| 切换后约 8 秒及 16 秒 | 无响应 | `do_freezer_trap` |
| 发出测试唤醒广播及 3 秒后 | 无响应 | `do_freezer_trap` |
| 脚本将同一进程的 App 界面带回前台 | 401 | 正常等待网络事件 |

同一时段电脑端 `adb get-state` 一直返回 `device`，普通 shell 和端口转发都曾超时。手机本地探针在此期间继续记录，证明 App 后台冻结和本地桥接无响应在手机上真实发生。电脑端命令后来自行恢复，物理 USB 断开没有证据。测试广播的 shell 完成回执只表明广播命令结束，未证实接收器执行。

分身又运行了完整 Android 回归，16 项通过，1 项缺真实微信语音样本跳过。新增用例在手机内部建立本地 TCP 连接，声明 5 字节正文，只发 2 字节后关闭发送方向。桥接服务器返回 HTTP 400，业务路由零次调用。该用例只更新了分身测试 APK。最终 App 前台已启动，带令牌的桥接请求通过，分身插件最新同步时间为北京时间 13:35:43，地址、令牌和 16 项下发配置重新比对一致。

### 18.12 12-05 晚间 ADB 对照与真实消息验收

ColorOS PJZ110，Android 17，Windows ADB 37.0.3。使用手机本地脚本记录桥接、进程、USB 配置及手机 `adbd` 日志，同时在电脑侧采集 USB 后端日志，并测试普通 shell、exec-out 和桥接转发。

| 条件 | 手机桥接与进程 | 电脑 ADB |
| --- | --- | --- |
| 分身微信前台，Windows 默认 LIBADBUSB | App 冻结，本机桥接超时。拉回 App 前台后恢复 | 12 轮 shell、exec-out、转发均超时，设备状态始终为 `device` |
| 分身微信前台，Windows NATIVE 后端 | 相同行为 | 同样 12 轮超时。21:43:06–21:43:38 持续有 USB 写入完成记录，没有成功的 USB 读取，约 21:43:40 恢复 |
| 系统设置页前台，Windows NATIVE 后端 | 手机约 29 秒内持续返回 401，App 未冻结 | 20 轮 shell、exec-out、转发全部正常 |
| 真实消息验收后退出分屏，再切到分身微信，Windows NATIVE 后端 | 两轮均未冻结，延长轮持续观察约 49 秒 | 短轮 20 次和延长轮 64 次探测全部正常 |

两次故障窗口，手机端 USB 功能为 `mtp,adb`、控制器为 `configured`，手机 `adbd` PID 不变。手机日志在故障窗口没有记录到新探测的服务打开请求。可定位到 ADB 的 USB 数据交换停滞，Windows 的写入完成记录无法证明手机应用层收到命令。尚无充分证据确认是手机 USB 驱动、手机 ADB 内部等待，还是 Windows 侧共用的 USB 路径。

用户补充说明，在查找分身 WeChatAI 的独立耗电设置时，已将系统列表中唯一显示的 WeChatAI 的后台行为设为「完全允许」。该设置是否同时作用于机主和分身，以及保存时间相对 21:45 系统设置页对照轮的先后，均未核实。两条正常对照不能用于单独判断前台应用的影响。若此设置覆盖分身，它可以解释后两轮 App 未被冻结。ADB 同期恢复是否受该设置影响，尚未做只改变这一项的前后对照。

用 `bmgr` 只读检查，分身 Android 用户 999 未启用 Backup Manager；机主有本地、设备迁移和 Google 传输组件。当前没有独立目标设备，也未对机主执行实际备份或还原。

用户找不到分身 App 的独立耗电设置，随后用分屏或小窗同时保持分身 WeChatAI 与分身微信可见。从白名单中的主微信账号发送四个明确的测试样本，用户确认均收到真实自动回复。App 日志与缓存记录交叉核对如下。

| 真实消息 | App 侧结果 | App 回复处理耗时 |
| --- | --- | --- |
| 文本 | 收到文本事件，生成回复 | 793 ms |
| 普通表情包 | 收到表情事件，下载和缓存真实媒体，视觉识别成功 | 4,565 ms |
| 图片 | 收到图片事件，缓存微信插件传来的图片，视觉识别成功 | 4,400 ms |
| 语音 | 收到语音事件并回复，分身 ASR 未开启，按占位处理 | 382 ms |

真实语音服务商转写及 OEM 整机迁移仍未验证。该消息批次证明两个分身界面同时保持可见时的主账号到分身端到端链路。仅微信前台的冻结在本轮前半段两次复现，后半段两次未复现，尚不能判定已经消除。

两轮正常对照中，手机日志首次拉取早于日志文件写完，稍后均补齐。Windows 事件通道没有命中故障窗口内的相关事件。测试结束后删除手机上的临时探针，清理 ADB 转发，将电脑 ADB 恢复到默认 LIBADBUSB 且关闭跟踪，设备端 shell 验证可用。分身 App 停在前台。

保留「完全允许后台行为」后，北京时间 21:59:01 至 22:02:26 的 42 次探测中，ADB shell 和带令牌的桥接请求全部成功。监测后段确认分身微信在前台，当时尚未发送测试消息。

用户随后按全屏场景补测，确认分身微信收到真实自动回复，体感基本无等待。当前设置下的后台自动回复用例通过。该条消息没有单独记录精确端到端耗时，也未同步采集 ADB 跟踪，既往 ADB 超时的根因仍待定位。

### 18.13 12-05 分身真实语音归属及单样本验收

主账号向分身 user 999 的白名单私聊发送一条专用录音。临时 WAuxiliary 插件在收信阶段采样，用户随后长按同一条录音，探针通过正消息 ID 确认是同一消息。两次检查均从当前微信进程打开的 `EnMicroMsg.db` 唯一确定活动账号目录，只检查由消息字段推导的精确 `voice2` 路径。

| 验证项 | 结果 |
| --- | --- |
| WAuxiliary 语音访问器与 XML | `getVoiceMsg()`、`getVoicePath()`、`getVoiceFilePath()` 和 `getBufId()` 均未暴露。正文长 4 字符，消息来源长 133 字符，均未找到 `bufid` 属性 |
| WAuxiliary 消息路径 | `getImgPath()` 两次均有 26 字符，按 `voice2` 路径规则唯一命中当前账号的同一个 2,775 字节文件，头部匹配有效音频格式 |
| 本机 WAV 解码 | 用工作区插件的精确定位和 WA `silkToMp3` 转码得到 14,016 字节的 MP3。分身 `VoiceWavInstrumentedTest` 9 项全部通过，含历史缺样本跳过的真实产物解码用例 |
| 插件 JVM 仿真 | 改动前 134 项通过，改动后 140 项通过。覆盖无 XML 的 `getImgPath()`、当前账号不明、仅其他账号命中、宿主标识与 XML 冲突、越界输入。原有多账号歧义、缺文件和无标识用例继续通过 |
| 真实 ASR | 用户保存服务配置、关闭自动 ASR，并授权转写同一条专用录音。分身一次性测试通过 `VoiceWav` 将 14,016 字节的 MP3 解码为 84,140 字节 WAV，经 `AsrClient` 发给配置的服务。返回 7 字符，匹配预期测试短语，1 项通过 |

首次测试构建证书与设备安装证书不同，安装前检查拦截。用现有 debug 签名对临时测试 APK 重签并校验后，只覆盖安装分身测试包。首次解码夹具经 ADB 输入时被截断，修正为设备内字节传输，核对源文件与 App 私有夹具的摘要一致后重跑通过。App 正式包和分身常驻插件未替换。

一次性 ASR 验收通过后，覆盖恢复分身原测试 APK，经摘要确认与验证前一致。App 安装包及保存后的设置均经复核保持一致，临时插件和测试音频缓存已清理。单样本验收期间自动 ASR 保持关闭，常驻插件的闭环验收见 §18.14。

诊断目录为 `.gradle/review-user/voice-ownership-999/`。归属、转码、Android 解码和插件仿真分别见 `device-match.log`、`device-conversion.log`、`android-voice-regression.log` 和 `plugin-harness-updated.log`，真实转写及清理见 `asr-single-sample.log` 和 `asr-cleanup.log`。真机探针和转写结果仅记录字段是否存在、长度和匹配结论，语音原件保存在微信会话中。

### 18.14 12-05 分身真实语音自动回复闭环

备份 user 999 常驻插件后，只覆盖入口和 `src/Service.java`。复核九个文件与工作区一致，覆盖未改写分身 App 设置或插件配置。分身重新加载构建 `20261205-voice-owner` 并成功同步。验收前，机主插件为关闭状态，机主 App 自动回复仍开启。用户暂停机主 App，复核机主 App 与插件两侧状态后开始测试。

用户在分身临时开启 ASR，用白名单内的主微信账号录制并发送一条专用语音，口头要求回复三个阿拉伯数字。用户授权该录音交给已配置的 ASR 服务，以及将转写交给主语言模型用于本条回复。

| 阶段 | 结果 |
| --- | --- |
| 收信与归属 | 一条语音事件，原事件占位 4 字符。常驻插件记录一次 `getImgPath()` 精确匹配后的转码，Base64 长 48,128 字符，App 缓存 MP3 36,096 字节 |
| 真实转写 | 一次成功，23 字符，耗时 1,077 ms |
| 生成与回送 | App 生成一段回复，处理 1,805 ms。插件记录发送一段，桥接耗时 1,828 ms。用户确认原会话只收到一条预期数字回复 |
| 失败与回退 | 真机样本无 ASR、桥接、发送失败。插件仿真 140 项通过、0 失败，覆盖归属不明、无标识、缺文件、冲突、其他账号及歧义时的占位回退 |

验收后复核分身 ASR 开关关闭、服务配置保留、更新版插件仍在运行。机主 App 保持暂停，机主插件保持停用。本轮只更新分身插件，未安装 App 或执行设备端 Android 回归，上一轮分身语音解码 9 项通过仍保留。

证据目录为 `.gradle/review-user/voice-auto-reply-999/`。`deployment.log` 记录部署核对，`device-closed-loop.json` 记录阶段计数、长度及耗时，`final-state.json` 记录结果确认和开关状态，`plugin-harness.log` 记录仿真结果。原插件的九个文件保存在 `plugin-before/`。

### 18.15 12-05 提交前语音归属回归

- 工作区 App JVM **343 项通过**，插件仿真 **143 项通过**。从 `c1af236` 只应用语音改动的独立副本，插件仿真 **123 项通过**。同名文件同时存在于两个账号目录、宿主标识与 XML `bufid` 冲突时，继续回落为 `[语音]`。补测入队账号与当前账号不一致，以及转码期间切换账号后丢弃已生成的音频。
- App JVM 首轮使用默认主机临时目录，缓存相关用例及其依赖用例共 34 项失败。将 JVM 临时目录设为工作区内可写目录并禁用构建缓存后，30 个套件重新运行，0 失败、0 跳过。回归日志保存在本机 `.gradle/review-user/voice-commit-review/`。
- 设备语音闭环证据仍以 §18.14 为准。提交前补充的账号切换护栏仅做 JVM 仿真，尚未覆盖安装分身插件。当前自动 ASR 关闭，机主自动回复暂停。继续排除 P1-R1，release 暂缓。

### 18.16 12-05 审查遗留改动的分批回归

每批从上一提交导出独立快照，只应用该批补丁，禁用 Gradle 构建缓存后执行 App JVM 用例。各批均为 0 失败、0 跳过。

| 批次 | App JVM | 验证范围 |
| --- | --- | --- |
| 桥接与鉴权 `5e7e80d` | 328 项 | 含鉴权 9 项、HTTP 桥接 15 项，覆盖读正文前拒绝未授权请求、合法回环转发、正文边界、慢连接释放和事件工作池隔离。唤醒服务改为非导出，保留受频率限制的插件广播入口 |
| 媒体与模型传输 `c6235a1` | 335 项 | 覆盖媒体内容寻址、缓存原子发布、CDN 下载校验、ASR multipart 和响应边界。Android 测试 APK 构建成功 |
| 事件与记忆一致性 | 343 项 | 覆盖会话内事件去重、历史时间归一化、提示词预算、真实 SQLite 清理计数及记忆写入规则。Android 测试 APK 构建成功，包含删除联系人的在途巩固用例 |

日志和测试计数在本机 `.gradle/review-user/split/`，按批次命名。仅执行离线测试和 debug 测试 APK 构建。现有设备未操作，待验证的设备侧边界仍见 §18.11–18.15。插件传输与队列、备份规则、E2E 工具及相关文档改动仍保存在工作区。P1-R1 继续排除，release 暂缓。

### 18.17 12-06 插件 1.4.4 与已提交 App 桥接的离线回归

插件批次 `6f44ccb` 的 App 基线为 `85f5aa8`。基于 Git 导出构建独立快照，App JVM 使用 Gradle 离线模式并禁用构建缓存。插件仿真和回环协议夹具均使用本机回环、合成数据和 WAuxiliary 桩。

| 测试 | 结果 | 核对点 |
| --- | --- | --- |
| App JVM | 343 通过，0 失败，0 跳过 | 含真实 socket HTTP 桥接 15 项 |
| 插件仿真 | 150 通过，0 失败 | 慢速分块时总期限生效；失败 POST 不重试；回复分段受配置限制；本地队列最多 64 项，满队列及过期任务不发往 App；停用取消旧在途、排队及剩余媒体发送；超限或归属不明时保留 `[语音]` |
| 插件到 App 回环夹具 | 1 通过，0 失败，0 跳过 | 插件 socket 实际连接已提交的 `LocalHttpServer`，由 `BridgeAuth` 检查测试令牌，由 `BridgeJson` 解码请求、编码回复。App 接收 2,097,152 字节，插件在发送前拒绝 2,097,153 字节。1,600,000 字符附件可解析，事件超限去附件后仍保留 `[语音]`、语音时长和历史 `msg_id` |

新增快速停用再启用用例在修复前唯一失败，旧队列或在途回复仍能继续。停用作废先前事件后复跑通过。回环夹具覆盖协议层，回复来自本地夹具。WAuxiliary 真机回调、Android instrumented 测试、ASR 与主模型实调、设备 E2E 和 OEM 迁移均未运行。

证据目录为 `.gradle/review-user/plugin-20261206/`。计数见 `summary.json`，修复前故障见 `plugin-regression-before.log`，最终仿真见 `plugin-committed.log`，App 结果见 `app-jvm.log` 和 `app-jvm-xml/`，回环结果见 `wire-gradle.log` 与 `wire-requests.log`。

### 18.18 12-06 备份排除离线回归

`c92c029` 独立快照在补齐已提交插件目录后，App JVM **343 项通过，0 失败，0 跳过**，包含备份规则 7 项。debug APK 构建成功。AAPT2 确认清单引用两套规则，旧版、云备份、设备迁移各有 9 项排除，包含设置文件及其 `.bak`、主数据库及其 WAL、SHM、journal、缓存目录和媒体目录。仅从设备迁移段删去 WAL 排除的快照有 1 项预期失败，定位到 `device-transfer`，恢复后提交的文件与已验证快照一致。

首轮快照漏带构建需要的已提交插件目录，导致插件打包版本守护用例失败。补齐后复跑全绿。实际 OEM 备份、迁移和还原未运行。证据见 `.gradle/review-user/backup-e2e-20261206/` 下的 `backup-summary.json`、`backup-build.log`、`backup-jvm-xml/`、`backup-mutation.log` 及 `apk-*.log`。

### 18.19 12-06 隔离 E2E 主机验证

`c41e687` 两份 Python 脚本语法检查通过；主机 **14 项通过，0 失败**。使用模拟 ADB 与桥接响应检查设备及用户选择、目标拒绝、鉴权、空库识别、写入前设置复核、端口冲突和异常释放。另使用真实 Python mock 进程验证本机回环监听、就绪通知和端口独占。当时的日志和临时夹具见同一证据目录的 `e2e-offline.log`、`e2e-offline.py`、`e2e-summary.json`。仓库内复跑入口见 §18.20。

设备 E2E 和实际 Android ADB 映射未运行。执行前需要一个不含现有资料、无微信的独立 Android 次用户，预装 debug App 并启用桥接鉴权。脚本会写入测试设置和合成测试资料，测试结束会释放本次主机 mock 和 ADB 映射。现有手机不用于此流程。参数见交接 §3。

### 18.20 12-06 隔离 E2E 主机测试纳入仓库

在仓库根目录执行：

```bash
python -m unittest discover -s test/e2e-host -v
```

14 项通过。前 13 项替换 ADB 与 App HTTP，覆盖设备选择、写入前检查和映射清理。最后 1 项启动真实 Python mock，使用系统分配的回环端口检查就绪、HTTP 响应及重复绑定拒绝。分别在临时副本中移除错误令牌守卫、反向映射清理，两项针对性检查均按预期失败。

离线核对了 `dist/` 四个历史产物的 SHA-256。App 1.8.1 APK 内的 9 个插件文件与 1.4.3 ZIP 逐字节一致。版本和校验值见 `docs/03-installation.md` §2.1。证据在 `.gradle/review-user/offline-closeout-20261206/` 的 `e2e-host.log`、`artifact-inventory.json` 和 `*-mutation.log`。设备 E2E 与 OEM 备份还原仍待独立目标。

### 18.21 12-06 三项审查修复的离线回归

| 测试 | 结果 |
| --- | --- |
| App JVM | 346 通过，0 失败，0 跳过。覆盖 debug 路由鉴权矩阵、两联系人的反思隔离和在途反思失效 |
| WAuxiliary 插件仿真 | 修复前 150 通过、3 失败。修复后 153 通过、0 失败 |
| E2E 主机 | 14 通过，0 失败 |
| Android 测试源码 | 编译通过。覆盖真实控制器的私有读取、模型调用和持久化副作用，以及删除联系人时取消在途反思 |

插件仿真用固定时钟跨入配置的静默区间，三个用例分别验证模型等待后的首段、分段等待后的余段、媒体等待后的图片。修复前仅这三个用例失败。日志位于 `.gradle/review-user/three-fixes-20261206/`。本轮只运行离线验证，Android instrumented 测试、设备 E2E 和实际插件部署待独立目标。

### 18.22 12-06 加固后离线终态与分身真机部署验收

加固轮（H-1~H-4）后总指挥独立复跑：App JVM **349 通过、0 失败、0 跳过**（新增 parseEvolution 拒绝/限幅 3 项）；插件仿真 **154 通过、0 失败**（新增静默解除恢复显式断言，端点包含变异 153/1 证明非空转）；E2E 主机 **14 OK**。mock 反思响应恢复叙事/风格/理由字段作为对抗探针，临时恢复生产叙事追加的变异在 JVM 与 e2e 断言均 FAIL，恢复后全绿。证据在 `.gradle/review-user/orchestration-20261206/harden/` 与 `post-harden/`。

原设备（8d70e509）接入后按既有保护流程完成分身真机验收：

| 步骤 | 结果 |
| --- | --- |
| 签名核对 | 新 debug APK 与 androidTest APK 证书 SHA-256 均与设备已安装一致（a49d3249…f85aee），同签名覆盖安装，未卸载、未清数据 |
| 数据保留 | user0 与 user999 设置 SHA-256 安装前后完全一致；DB 尺寸不变（73728B / 90112B） |
| instrumented 回归（am instrument --user 999） | 20 项：18 通过、0 失败、2 假设跳过（CDN 验收地址未显式提供；真实语音夹具初缺）。新增 `sharedMemoriesSqliteFiltersNullContactOrdersAndLimits` 真机 PASS（NULL 过滤、DESC 排序、limit 0/1/2/4/10 边界、与 memoriesFor(null) 语义对照） |
| VoiceWav 专项 | 以已验收专用录音的既有转码产物（good.mp3，11-29 探针）经 root 拷入分身私有 filesDir 并 chown 后重跑，**9/9 通过、0 跳过**；临时夹具用后清理 |
| 插件 1.4.5 部署 | 逐文件覆盖 8 个差异文件，config.prop 未触碰（md5 前后一致）；9 文件与工作区 md5 逐一相同；重启分身微信后 `v1.4.5 已加载 · 构建 20261206a · 桥接 127.0.0.1:18766` + 「已从 App 同步配置」；18766 LISTEN，/v1/ping = 1.8.1/ready，plugin_last_seen_at 非 0 |
| 构建标记修正 | Service.java 日志构建串同步为 20261206a（原遗漏仍显示 20261205-voice-owner），重推该文件并重启分身微信，17:02:07 日志确认新构建串加载+同步成功；修正后仿真 154/0 复跑留档 `harness-after-buildfix.log`。修正后设备 9 文件 md5 与工作区逐一相同（`device-plugin-md5-final.txt`）；config.prop 仅 `wcai_last_sync_at` 时间戳随运行同步写回，token 与全部配置键不变 |
| 最终状态 | 分身设置摘要与部署前一致；机主 App paused=true、机主插件 wcai_enabled=false 双关红线保持；分身自动回复沿用启用状态 |

证据目录 `.gradle/review-user/device-999-20261206/`（设置快照与摘要、插件备份 `plugin-999-before/`、instrument 日志、构建日志、设备插件 md5 清单）。未运行设备 E2E 与 OEM 迁移（仍待独立目标）。

### 18.23 12-06 真实消息闭环与账号切换护栏部分验证

- **真实消息闭环 PASS（用户确认）**：主账号→分身真实文本两条，插件 17:14:01 / 17:14:30 回复「樱尾羽希」各 1 段（989ms / 867ms），App `replies_today=2`、`last_event_at` 非 0。1.4.5 全链路真机验证通过。证据 `plugin-closed-loop.log`。
- **账号切换尝试（用户操作）**：切换账号时新账号因微信版本限制登录失败，原账号已登出——17:18:40 插件重载日志登录 wxid 为空。登出态下语音归属护栏 `wcaiSameVoiceAccount`（入队账号==当前登录账号）必然不匹配，在途语音回落 `[语音]` 占位（fail-closed，代码级确认 + 日志佐证）。**账号替换分支**（转码期间活动消息库换账号）需另一账号成功登录，本次未触发，仍仅仿真覆盖；不绕过版本限制强行登录。
- **恢复过程观察**：同进程重新登录不触发 onLoad，worker 心跳停滞约 5 分钟（plugin_last_seen 停在 17:18）；期间 App 被 ColorOS 冻结（18766 在 tcp6 LISTEN 但进程后台）。拉 App 前台 + 重启分身微信后 17:24:07 恢复：登录 wxid_lj6mn43zqmhi29、配置同步、心跳 age 27s、engine ready。证据 `plugin-account-switch-episode.log`。
- 最终状态：分身自动回复启用、ASR 关闭、机主双关保持。护栏专项结论：**登出分支真机佐证，账号替换分支待自然场景或维持仿真**。

### 18.24 12-06 模拟器设备 E2E 首次完整跑通

环境：用户启用 WHPX 后，sdkmanager 安装 emulator 37.3.10 + `system-images;android-34;google_apis;x86_64`；AVD `wcai_e2e_test`（pixel_6  profile，4GB RAM，8GB 数据分区）。`emulator -accel-check` = WHPX(10.0.22621) installed and usable；引导约 40 秒。模拟器序列号 emulator-5554，与手机 8d70e509 互不影响。

隔离用户准备（脚本要求 user>0、已装 App、无微信、设置/资料全空）：`pm create-user` → `am start-user` → `am switch-user`（**必须切前台用户，否则 Activity 不启动**）→ 装 App → `pm grant POST_NOTIFICATIONS`（**Android 13+ 通知权限弹窗会阻塞 FGS 启动，须先授权**）→ 启动 App 生成默认设置 → run-as 写入桥接端口 18776/随机令牌/鉴权开（cp 方式，临时文件用后即删）→ 重启 App。

| 轮次 | 用户 | 结果 |
| --- | --- | --- |
| 首跑 | 10 | 28 项业务断言 PASS；末项打印时 Windows GBK 控制台编码崩溃（`↔` 字符），非功能失败 |
| 二跑 | 11 | 30 项 PASS（含插件↔App 联调），同编码崩溃；`-I` 隔离模式忽略 PYTHONIOENCODING |
| 终跑 | 12 | **30 通过、0 失败，exit 0**（`python -X utf8` 强制 UTF-8 模式） |

终跑覆盖：桥接鉴权（无令牌/错误令牌 401）、消息回复/延迟分段、工具调用与审计、重复去重、记忆巩固/摘要/长期记忆/态度落库、人格反思（版本递增、仅结构化性格、有界 0.05、演化历史）、暂停跳过、插件心跳与在线状态、媒体历史/重识别边界（视觉未配置 400）、**插件↔App 真实桥接联调（harness real 模式全部通过）**。

清理与后续：测试用户 10/11/12 均已删除，模拟器仅剩 Owner；脚本自清理 forward/reverse 映射。bmgr 已启用并选择 LocalTransport（`bmgr enable true` + `bmgr transport com.android.localtransport/.LocalTransport`），**OEM 备份/还原测试在模拟器上具备执行条件**（待安排哨兵数据验证）。

已知坑（供复跑）：① 次用户 Activity 需 `am switch-user` 切前台；② POST_NOTIFICATIONS 须 adb 预授权；③ run-as 写入用 cp 绝对路径（sh -c 多词命令在 subprocess 下参数传递异常）；④ Windows 控制台须 `-X utf8`（`-I` 会忽略 PYTHONIOENCODING）；⑤ 每轮 E2E 须全新空白用户（脚本守卫拒绝已有资料）。

证据：`.gradle/review-user/emulator-feasibility-20261206/`（accel-check/avd-create/emulator/sdkmanager 日志、三轮 e2e 日志、初始化脚本）。

### 18.25 12-06 OEM 备份/还原哨兵测试（模拟器 LocalTransport）

目标：验证 `backup_rules.xml` / `data_extraction_rules.xml` 的隐私排除在**真实 Android 14 备份/还原管线**生效（此前仅有 XML/AAPT2 契约与变异测试）。

环境：emulator-5554（API 34 google_apis），隔离用户 13，bmgr LocalTransport。先决条件（踩坑记录）：① 次用户须 `settings --user N put secure user_setup_complete 1`（否则备份/Activity 被拒）；② App 须非 stopped 态（force-stop 后 `PACKAGE_STOPPED` 拒备份，须先 am start）；③ 每用户独立 `bmgr enable true` + `activate true` + `transport com.android.localtransport/.LocalTransport`。

哨兵设计：
- **应排除**：wechatai_settings.xml（注入哨兵 Key `SENTINEL_KEY_MUST_NOT_BACKUP_7f3a`）、.bak、wechatai.db（kv 注入哨兵行）、-wal/-shm（注入哨兵内容）、cache/media/sentinel_cache.bin。
- **阳性对照（应备份+还原）**：files/sentinel_keep.txt、shared_prefs/sentinel_prefs.xml（证明备份机制本身工作，排除"全没备份"的假阴性）。

流程：植入哨兵 → `bmgr --user 13 backupnow com.wechatai.app` = Success（5120B）→ 记录 md5 → 删除全部哨兵文件（.bak/WAL/SHM 曾被 App 启动覆盖/清理，还原前重新注入确保验证完整）→ `bmgr --user 13 restore 1 com.wechatai.app` → restoreFinished: 0 → 逐项核验。

| 项目 | 预期 | 还原后 | 判定 |
| --- | --- | --- | --- |
| wechatai_settings.xml（含哨兵 Key） | 排除 | ABSENT | ✅ |
| wechatai_settings.xml.bak | 排除 | ABSENT | ✅ |
| wechatai.db（含哨兵行） | 排除 | ABSENT | ✅ |
| wechatai.db-wal / -shm | 排除 | ABSENT | ✅ |
| cache/media/sentinel_cache.bin | 排除 | ABSENT | ✅ |
| sentinel_prefs.xml（阳性对照） | 还原 | md5 552d9832… 与备份前一致 | ✅ |
| sentinel_keep.txt（阳性对照） | 还原 | md5 200c43a5… 内容一致 | ✅ |

**结论：隐私排除规则在真实备份/还原管线生效**——凭证（settings/Key/token）、用户 DB 及侧车、媒体缓存均不会被备份带出；非排除数据正常备份还原。db-journal 为 0 字节空文件未单独注入（规则已覆盖，契约测试锁定）。

清理：用户 13 已删除，模拟器仅剩 Owner。证据：`.gradle/review-user/oem-backup-sentinel-20261206/`（pre/post-restore-md5.txt、verdict.txt）。

局限：LocalTransport 为本地磁盘传输，验证的是 FullBackup 排除管线；OEM 云传输（如 GMS BackupTransportService）与真实设备迁移（device-transfer 段）的传输层行为仍需相应环境，但排除规则由同一 FullBackup 引擎执行，本测试已覆盖规则生效性。

### 18.26 P2-C 隔离 E2E 首写保护与退出恢复

- 首写在 App 内同时检查设置修订号与消息、记忆、联系人数。409 `settings_conflict` 表示设置已变化，409 `data_not_empty` 表示已有资料。两种情况均立即中止，释放本次映射和 mock。只有收到首写成功响应才会注册退出恢复。
- 默认退出时，在撤销映射与停止 mock 前调用 `/v1/debug/reset`，清空本轮测试资料并恢复原设置，以便复跑。业务断言失败时也会尝试恢复。输出的测试实例行包含用户、序列号及恢复结果。恢复失败会告警并以非零状态退出，复跑前需手工清理或新建用户。
- `--keep-data` 保留测试资料和测试设置，供人工检查现场。旧 debug App 若缺少修订号，脚本会省略 `expect_revision`。自动恢复需要支持 `settings_restored` 的 debug App，使用旧版人工留档时可显式传入 `--keep-data`。
- 本轮验证在主机离线执行。设备 E2E 待模拟器窗口，仅限预装 debug App、无微信且设置和资料为空白的独立次用户。现有手机的 user 0 和 user 999 不参与。

### 18.27 12-07 P2-B/C/E 与 P3-A/B 修复批次

| 批次 | 提交或状态 | 验收范围 |
| --- | --- | --- |
| 1 | `3089c81` | P2-B 插件写请求总期限及后续文本派发。P2-E 缺宿主标识的 XML-only 语音回落占位。 |
| 2 | `efc110f` | P3-A 提示词预算地板与视觉数据围栏。P3-B 解码收尾先限时等待回调，再释放 codec。 |
| 3 | `58191ce` | P2-C 设置首写 CAS、空资料准入及退出恢复合同。 |
| 返工 1 | `7cc6889` | 补齐引擎级预算与视觉转义、CAS 参数类型校验、解码线程中断位恢复和 worker 跳过诊断。插件构建标识为 `20261207b`。 |

离线回归证据集中在 `.gradle/review-user/p2bce-p3-20261207/`。插件 mock harness 全新编译后 169 通过、0 失败（`rework1-harness.log`）。App JVM 从 370 增至 377 项，使用 `--rerun-tasks --no-daemon` 强制重跑后 377 通过、0 失败、0 跳过（`rework1-jvm.log`）。主机 E2E 重新运行，22 项通过（`rework1-host.log`）。历次变异对照见 `mutation-manifest.md`。临时降低引擎预算下限和绕过用户消息视觉转义各触发 1 项预期失败，恢复后全量 JVM 通过（`rework1-mutation.log`）。

待设备验证

1. **P2-B** 在真机核验 `SocketChannel` 非阻塞分块写、回环缓冲区行为、写超时后 worker 继续派发。harness 仅覆盖对端停止读取的主机夹具。
2. **P3-B** 在厂商 codec 上核验先 `join` 再释放的收尾顺序，并执行 `VoiceWavInstrumentedTest` 的同一静音夹具连续快速解码三次用例。
3. **P2-C** 在模拟器空白独立次用户复跑设备 E2E。该用户需预装 debug App、无微信、设置和资料为空。核验首写 CAS、空资料准入及退出清理并恢复原设置。
4. **插件 1.4.6** 获批后部署真机。版本升至 `1.4.6`，`main.java` 与 onLoad 构建串均为 `20261207b`。备份后整目录重推并保留设备上的 `config.prop`，重启微信使 WAuxiliary 重新加载脚本，再核对加载日志。

现有手机继续遵守 [归档 §0.0-9](handover/history-2026-11-to-12.md#9-接续范围与保留现场) 的数据保护约束。设备 E2E 仅使用模拟器，现有手机禁止运行 `connectedDebugAndroidTest`、卸载或清空数据。获批执行分身插桩时，仅同签名覆盖测试 APK，并使用 `am instrument --user 999` 和独立夹具。

### 18.28 12-07 真机设备验证（OnePlus 8d70e509，§18.27 待验证项 1/2/4 完成）

- **同签名覆盖安装**：master `400c054` 构建 App APK 与 androidTest APK，apksigner 证书 SHA-256 `a49d3249…f85aee` 与设备已装指纹一致；`adb install -r` 双 APK 成功。安装前后双用户 settings SHA-256 与 DB 尺寸完全一致（`pre/post-install-state.txt`），instrumented 跑完后复核仍一致。全程未运行 connectedDebugAndroidTest、未卸载、未清数据。
- **instrumented 22 项（am instrument --user 999）**：20 通过、0 失败、2 假设跳过（真实语音夹具缺失——12-06 验收后已按隐私红线清理；公网腾讯 CDN DNS/TLS 用例按既有假设条件跳过）。**P3-B 新用例「同一静音夹具连续快速解码三次」真机 PASS**（厂商 codec 上 join 先行释放顺序无崩溃、无回归）；VoiceWav 其余 8 项合成夹具用例全过。证据 `instrument-999-full.log`。
- **分身插件 1.4.6 部署**：设备侧 cp 备份 9 文件（md5 8/8 核对一致，`plugin-999-before-bin/`；`adb shell su cat` 文本模式会破坏字节，备份必须走设备侧 cp + adb pull），逐文件覆盖 5 个差异文件（main.java/info.prop/Bridge/Http/Service），config.prop 未触碰（mtime 保持运行时同步值）。部署后 9/9 md5 与工作区一致。root `am force-stop --user 999 com.tencent.mm` + `am start --user 999 LauncherUI` 重启分身微信（shell 身份 monkey/am 默认作用 user0，分身操作必须 su 且显式 --user 999），plugin.log 出现 **`v1.4.6 已加载 · 构建 20261207b · 桥接 127.0.0.1:18766`**。
- **P2-B 真机业务验证（新 SocketChannel 写路径）**：加载后心跳经新写路径成功（App `收到插件心跳`，plugin_last_seen 非 0）；**真实文本闭环 PASS（用户确认）**——主账号→分身一条文本，App `收到消息 type=text·3字` → 真实模型 914ms → 插件 `已回复 樱尾羽希 · 1 段 · 947ms`，用户确认微信收到预期回复且仅一条。replies_today=1。证据 `heartbeat-verified.txt`、`plugin-closed-loop.log`、`closed-loop-state.txt`。
- **观察（非缺陷，与 §0.0-19 既往一致）**：① 分身 App 被 ColorOS 冻结时 18766 无监听、插件 ConnectException，拉前台即恢复；② 微信进程 cgrp 退到 h-background 后 worker poll tick 延迟（线程栈证实 worker 存活于 LinkedBlockingQueue.poll，两次 kill -3 dump schedstat 有增量），微信回前台后心跳即达——心跳/配置同步依赖宿主前台调度，属 ColorOS 后台管控既有行为。
- **清理**：临时 forward tcp:28766 已撤；设备 /data/local/tmp 备份副本已删（本地 `.gradle/review-user/device-20261207/plugin-999-before-bin/` 保留可恢复原插件）；未触碰机主 user0 插件（仍 1.4.3 停用）与双关红线。
- **仍待验证**：§18.27 第 3 项设备 E2E 新合同复跑（模拟器空白次用户）；P2-B 停读对端的最坏情形真机复现（本轮为正常业务路径验证，harness 已覆盖停读夹具）；真实语音夹具 instrumented 用例（需用户另行授权专用录音）。

### 18.29 12-07 待办全量收口（dist 刷新 / P2-B 停读真机复现 / 设备 E2E 新合同 / 语音夹具）

- **dist 刷新**：`WeChatAI-App-1.8.1-debug.apk` 重构建（sha256 `134495ca4f709c5c189b1225dc4feab6ccb1a6ea8beaba3545d4aa8b013ae4b2`，内置插件 1.4.6/20261207b）；`WeChatAI-Plugin-1.4.6.zip`（sha256 `e5192aee93c16bf15040c96cd862f78cb6928e16a82cefc4f221b8f5bbb5276e`）。APK 内置插件与 ZIP 9 文件逐字节一致。历史 1.7.12/1.4.2/1.4.3 产物保留。
- **P2-B 停读最坏情形真机复现 PASS**（OnePlus user999）：设备侧 app_process 停读服务器（18799，accept 后不读，rcvbuf 内核调优 2304）+ 临时探针插件（worker 线程内一次性执行，不新增线程）。2,000,026 字节 POST 对停读对端 **1574ms 按 1500ms 总期限退出**（多轮 1558–1632ms）；停读超时后对真实桥接 GET **59ms 内 200**，worker 完全恢复。验后设备恢复净 1.4.6（8/8 md5 与工作区一致，v1.4.6·20261207b 加载日志核对），config.prop trace 临时开启已按备份还原，探针文件/设备临时目录/Cache 结果全部清理。证据与排查记录（含中间轮次时序错配的 epoch 对齐归因）见 `.gradle/review-user/device-20261207/stall-probe/VERDICT.md`。
- **设备 E2E 新合同复跑 30/0（exit 0）**：模拟器 wcai_e2e_test 全新次用户 10（无微信、空白资料），新 App APK 预装。首写走服务端 CAS（expect_revision）+ require_empty_data；业务断言全过（含插件↔App 真实桥接联调 169 项）；**退出恢复=成功**（reset 带原 settings，跑后用户回到空白态：setupCompleted=false、modelProfiles=[]、provider 恢复原值），ADB 映射全撤，可复跑合同生效。user 10 验后删除，模拟器已关闭。证据 `e2e-emulator-run.log`、`emu-user10-settings{,-after}.xml`（掩码核对，无凭据回显）。
- **语音夹具 instrumented 10/10（0 跳过）**：用户授权新录专用语音，主账号→分身真实发送，1.4.6 精确匹配+转码（b64Len=26368，P2-E 新守卫下真机语音路径回归通过）；取 App 媒体缓存的转码 mp3（19,776B，MPEG-2 低采样率）作夹具，`am instrument --user 999` VoiceWav 套件 **10/10 全过**（含「真实微信语音转码产物解码成功」与「连续快速解码三次」）。夹具验后从设备 filesDir 与本地证据目录删除（未发 ASR、未交主模型）。证据 `instrument-voicewav-fixture.log`。
- **踩坑**：模拟器次用户须先 `am start-user -w <id>` 再 `am switch-user`（直接 switch 未启动用户报 Failed to switch）；停读探针服务器与插件的时序须 epoch 对齐归因，避免把服务器侧延迟误判为插件缺陷。
- 至此 §18.27 待设备验证四项全部完成。剩余遗留：OEM 云传输/真实设备迁移（需相应环境）、护栏账号替换分支（待自然场景）、P3 观察项（escapeVisionData 标签名前空白变体、debug/settings 维护池等）。

### 18.30 12-07 账号好友通讯录同步离线验证

- App JVM 使用 `gradlew :app:testDebugUnitTest --rerun-tasks --no-daemon` 全量重编译，398 通过、0 失败、0 跳过。新增 SQLite v2 → v3 迁移契约、重复执行和旧数据保留测试，并验证批次写入、同账号快照替换、跨账号清理、并集计数、显示名和通讯录标记、按联系人和全量清理、路由鉴权与字段边界以及调试状态。
- 插件使用 `bash test/plugin-harness/run.sh mock`，186 通过、0 失败。新增首次心跳同步、分批请求体、好友过滤、异常项跳过、停用和登出、读取及上传期间切换账号、404 后消息回归以及 24 小时节流验证。
- E2E 主机使用 `python -X utf8 -m unittest discover -s test/e2e-host -v`，现有 22 项主机检查全通过。
- 变异验证入口由总指挥执行并记录在 mutation-manifest。禁用 `wcaiSyncContactsAt` 发请求前的账号核对应使 harness 的「读取好友期间切换账号时整次丢弃」失败。禁用 `ContactsBatch.startsSnapshot` 应使 `completeFirstBatchReplacesSnapshotAndLaterBatchesAppend` 和 `sqliteUsesSnapshotAndOwnerPredicatesAndCountsTheUnion` 失败。

**R1 变异入口（由总指挥执行）**

- 删除 `BridgeController.handle` 将 `POST /v1/contacts` 交给 `ContactsSyncRoute` 的分发分支，`bridgeDispatchesContactsAndReportsActualStoredCount` 应失败。该夹具调用实际控制器的 `handle`，并检查底层存储行与响应计数。
- 在生产 `ContactsSql.applyBatch` 中禁用快照删除或单行写入，`sqliteUsesSnapshotAndOwnerPredicatesAndCountsTheUnion` 应失败。从 `DbSchema.CLEAR_ALL_TABLES` 移除 `contacts`，`sqliteClearAllTableListDeletesContacts` 应失败。两项均使用真实 SQLite。
- 禁用 `ContactsSync.invalidateOnClear` 的代次递增，或禁用 `ContactsSync.storeBatch` 对后续批次的代次检查，`clearAllRejectsAnInFlightBatchAndAllowsAFreshSnapshot` 和 `clearContactDataAlsoRejectsAnInFlightBatchWithoutPurgingOtherContacts` 均应失败。用例检查 409、零写入及新代次。删掉插件后续批次的 `sync_generation` 或继续发送 409 后的批次，应使 harness 的代次透传或停止上传断言失败。
- harness 通过 `wcaiSyncContactsAt(now)` 注入时间。禁用 `wcaiContactsBackoffUntil` 的检查，应使 404 或 401 退避期内跳过读取、上传和日志的断言失败。
- R1 返工后独立复跑基线为 App JVM 406/0/0（`--rerun-tasks`，25 个任务执行）、harness 198/0、E2E 主机 22 OK。变异 M3（禁用 `generation++`）捕获 2 项失败，M4（从 `CLEAR_ALL_TABLES` 移除 `contacts`）捕获 1 项失败，恢复后全绿，证据见 `mutation-manifest.md`。

### 18.31 12-08 通讯录同步真机验收（用户确认 PASS）

- App v2→v3 迁移：同签名覆盖安装（证书与已装一致），双用户 settings SHA 不变；双库 user_version=3、contacts 表建立，8 张旧表行数相等且 messages/memories/kv/attitudes 逐行内容一致（安装前 DB 已备份）。
- 分身插件 1.4.7（20261207c）：cp 备份→6 文件覆盖→9/9 md5 与工作区一致，config.prop 未碰；重启后加载+配置同步成功。
- getFriendList() 专项与闭环：首次同步 `n=3 batches=1 ok=1 cost=111`（0 WARN）；contacts 3 行（昵称/真实备注可读，本人/公众号/系统账号过滤）；attitudes/messages 零污染；stats.contacts=4=UNION 去重；UI 联系人页 2 互动档案+2「通讯录」徽标好友，用户确认。
- 红线：机主双关保持、分身 ASR 关闭、无卸载/清数据；临时 forward 与设备临时文件已清理。dist 已刷新（APK `c358a7b6…` + 1.4.7 ZIP `12232e7f…`，9 文件逐字节一致）。
- 踩坑：Activity 为 `.ui.MainActivity`；`monkey --user 999` 拉起 user0 微信，分身须显式 `am start --user 999`；ADB 瞬时 offline 用 `adb reconnect offline` 恢复。
- 证据：`.gradle/review-user/contact-sync-device-20261208/`（VERDICT.md、DB 副本、plugin-999-before/、UI dump、md5 清单）。

### 18.32 12-12 分身后台恢复与真实消息冷启动

**结论**　2026-12-12，用户开启 ColorOS 的 WeChatAI 自启动并重启手机后，首次解锁、前台服务重启、微信心跳唤醒和首条真实私聊文本唤醒均通过。连续结束进程会延长恢复时间。沿用现有前台服务和插件，未引入额外守护进程。

设备为 OnePlus PJZ110，Android 17，USB 供电。仓库基线为 `57b2c3b`，沿用 12-10 原签名 App 1.8.1 和分身插件 1.4.7（`20261207c`）。分身使用 user 999、端口 18766，机主使用 user 0、端口 18765。时间均为北京时间。无令牌 ping 返回 401 仅表示桥接可达且鉴权生效。分身恢复还需带令牌 ping 返回 200、引擎为 `ready`，并核对前台服务和监听端口。

#### 启动拦截与恢复

| 场景 | 实测结果 |
|---|---|
| 开启系统自启动前 | App 内「开机自动启动」已开启，电池允许列表已有 WeChatAI。首次解锁后结束分身 App 进程，系统记录 `prevent restart service`。11:07:28 分身微信心跳触发的 WAKE 也被跳过，原因为 `oplus startup`。当时两个用户均已解锁，分身包状态为 `stopped=false` |
| 开启系统自启动后重启手机 | 首次解锁前两个用户均为 `RUNNING_LOCKED`，桥接不可达。约 11:21:00 用户首次解锁，系统随后为两个用户的 BootReceiver 创建进程。11:21:12 分身桥接启动并收到插件心跳。未手动打开 App 或微信 |
| 切入分身微信 | 系统温启动微信时冻结分身 App 约 3 秒。探测脚本首次鉴权 ping 在 2.5 秒后超时，等待 0.5 秒重试，约 7.7 ms 返回 200，PID 未变。此项未验证冻结时的真实消息送达 |
| 前台服务运行时结束进程 | 11:30:15.668 进程退出，系统安排重启。11:30:16.835 桥接启动，耗时 1.167 秒，早于下一次微信心跳 |
| 前台服务和进程均已退出 | 先单独停止分身服务，再结束分身 App 进程，保留分身微信运行。11:31:12.949 微信自然心跳发出 WAKE。广播入队后 163 ms 桥接启动，535 ms 收到真实心跳 |

#### 10 轮进程恢复压力测试

每轮只结束已核实的分身 WeChatAI 进程（SIGKILL），保留已启动服务的系统重启机制。全程未对应用包执行强行停止。下表按系统记录进程死亡至 App 记录桥接启动计算，数值按各组内执行顺序排列。

| 轮次 | 系统安排的等待（秒） | 实测桥接恢复（秒） |
|---|---|---|
| 1–4 | 1、4、16、64 | 1.226、4.185、16.221、64.153 |
| 5–7 | 1、4、16 | 1.174、4.139、16.119 |
| 8–10 | 1、4、16 | 1.217、4.194、16.208 |

**10/10 轮由系统自动恢复。** 每轮均记录 `restartService` 和新 PID，恢复后仅一个分身前台服务、一个 18766 监听，两次鉴权探测均为 `ready`。首组等待增至 64 秒后，为缩短离线时间，第 5、8 轮前分别让服务稳定运行超过 60 秒，两次等待均重置为 1 秒。未测试无间隔连续结束 10 次。系统等待重启时可能在两个列表重复展示同一个 ServiceRecord，需结合 PID 和端口确认实际运行状态。

#### 首条真实消息冷启动

先确认分身 App 进程、服务和端口监听均不存在，微信仍在运行。第一轮由 12:01 的定时心跳提前唤醒，不计入消息验收。第二轮在 12:02:01 确认分身 App 已退出，约 3 分 12 秒后用户从机主微信发出一条私聊文本。

| 时间 | 证据 |
|---|---|
| 12:05:12.868 | 分身微信发出 WAKE，系统记录 `DELIVERED` |
| 12:05:12.887 | 系统为分身 WakeReceiver 创建新进程 |
| 12:05:12.987 | 桥接启动，距广播入队 119 ms |
| 12:05:13.521 | App 收到一条文本消息 |
| 12:05:14.101 | App 生成一段回复，记录处理耗时 579 ms。插件记录已回复一段，用户确认即时收到 |

**首条消息唤醒并送达通过。** 广播入队至回复生成耗时 **1.233 秒**，不含此前的微信收信时间和此后的投递时间。新进程截至 12:06:05 未收到心跳，回复计数由 0 增至 1。未见重复回复，未核验回复是否逐字等于指定数字。

#### 现场保留与未验证范围

- 两用户 App 设置摘要未变，插件配置仅同步时间更新。机主 App 仍暂停，插件 1.4.3 停用。机主插件令牌与 App 不匹配，插件请求返回 401，本次保留原配置。分身自动回复开启、自动 ASR 关闭。用户设置的系统自启动保持开启。
- USB 供电息屏 410 秒的 5 次探测均可达，期间收到一次自然心跳。设备空闲状态在首尾检查时均为 `ACTIVE`。后续拔线待机与自然深度休眠验收见 [§18.33](#1833-12-12-拔线待机与深度休眠消息验收)。
- 本机报告 `reports/background-reliability-20261212.md` 和证据目录 `.gradle/review-user/bg-20261212/` 不随 Git 分发。启动与恢复可查 `retest-wake.log`、`boot-routing.log`、`boot-check.log`、`enabled-freeze.log`、`enabled-wake.log`。压力测试见 `stress/times.txt` 和逐轮 JSON（第 3 轮补查见 `stress/r03-final.json`），真实消息见 `stress/cold2-prepare.log`、`stress/cold2-watch.log`、`stress/cold2-final.log`。

### 18.33 12-12 拔线待机与深度休眠消息验收

**通过（1 轮）。** 分身在 Android 自然深度空闲（Doze）期间收到一条真实私聊文本并回复。用户确认即时收到且内容正确。收信和生成回复时屏幕均关闭，系统已结束维护窗口，USB 尚未接回。

2026-12-12，仓库基线 `4ab8d99`。沿用 §18.32 的 OnePlus PJZ110、Android 17、App 1.8.1 和分身插件 1.4.7。设备保留系统自启动和后台运行设置。用户拔线、锁屏后静置手机，60 分钟计时结束后从另一台设备发送测试消息。手机端脚本未强制进入空闲、未持有唤醒锁，也未定时访问桥接。

| 北京时间 | 设备记录 |
|---|---|
| 12:39:21.470 | 手机停止充电，12:39:45 再次息屏。从停止充电到 USB 恢复供电共约 67 分 43 秒 |
| 12:41:46 至 12:43:56 | 系统先进入轻度空闲，随后转入深度空闲 |
| 12:43:56.509 至 13:43:57.493 | 首段深度空闲持续 60 分 0.984 秒。13:16 和 13:29 各有一次短暂亮屏，分别约 1.8 秒和 13.9 秒。系统未记录因此退出深度空闲，不能据此认定屏幕连续关闭满一小时 |
| 13:43:57.493 至 13:44:27.541 | 系统进入约 30 秒的维护窗口，随后再次进入深度空闲 |
| 13:46:23.681 | 维护窗口结束约 116 秒后，分身 App 收到文本消息 |
| 13:46:24.187 | App 生成一段回复，耗时 506 ms。插件记录事件 HTTP 请求耗时 517 ms，已回复一段 |
| 13:47:04.956 至 13:47:04.999 | USB 恢复供电，系统因充电退出深度空闲，距回复生成约 41 秒 |

**证据与边界**

- 拔线后四次本机快照均显示锁屏、未充电、`mForceIdle=false`、`mState=IDLE`，分身端口 18766 只有一个监听。最后一次快照在 13:36:07。收发时的状态由系统事件、DeviceIdle 历史和电池历史交叉核对。506 ms 和 517 ms 的测量区间重叠，微信端到端耗时未单独计时。
- 分身 App 和分身微信的 PID 在拔线前、四次快照及复连后保持一致。复连后鉴权通过，引擎为 `ready`，回复计数从 1 增至 2。机主微信进程自行退出后重启，导致脚本的其他进程检查返回 `other_ok=false`。两用户 App 设置及插件配置摘要不变，仅分身配置同步时间更新。
- 多次心跳间隔超过 15 分钟。跨拔线前后的最长间隔约 21 分 27 秒。当时版本可能显示「未连接」，本次未直接观察到误报。后续状态优化见 [§18.34](#1834-12-12-插件在线状态与真机覆盖安装)。仅验证本机一次自然深度空闲中的真实消息，未覆盖整夜、多机型或长时间进程冻结。
- 手机端临时文件已校验并清理。本机证据位于 `.gradle/review-user/bg-20261212/idle60/`。时间线见 `timeline.log`，休眠与电源记录见 `phone-samples.log`、`after-events.log`、`idle-history.log` 和 `after-history.log`，进程与回复见 `before.log`、`processes.log`、`probe-check.log`、`after-app.log` 和 `retrieved.log`。原始记录不随 Git 分发。

### 18.34 12-12 插件在线状态与真机覆盖安装

**首次心跳前的真实消息验收通过。** 新 App 依据最近有效通信更新状态，保留独立的心跳时间。2026-12-12 在 `eb35861` 基础上修改 App，沿用 1.8.1（versionCode 31）、协议 v1 和 DB v3。未改插件源码、版本或 ZIP。交付包、校验值和状态含义见[安装说明 §2.1–2.3](03-installation.md#21-交付物与-sha256-校验)。

#### 回归结果

| 范围 | 结果与覆盖 |
|---|---|
| App JVM | 全量 416 项通过，0 失败、0 跳过。新增 8 项，覆盖 15 和 30 分钟边界、约 21 分 27 秒心跳间隔、恢复前台时重算、通信和心跳分离、刷新周期及无效心跳 |
| Android 14 隔离模拟器 | 新建次用户，31 项中 29 项通过、0 失败、2 项跳过。缺少外部腾讯 CDN 验收地址和真实语音夹具。同日稍后的审查记录为 31 项通过，夹具来源未核实。新增 5 项覆盖首次消息、鉴权和诊断请求、通讯录写入、暂停期间通信及原心跳字段语义 |
| 页面与通知 | 模拟器验证等待连接、在线、长时间未通信、桥接停止、重启后等待连接及通讯录同步恢复在线。有效消息先于心跳时，最近心跳保持「暂无记录」 |
| 主机 E2E | 22 项通过。插件仿真和隔离设备 E2E 的历史基线另见[交接首页](../HANDOVER_NEXT.md)，本次未复跑这两套测试 |

最终构建执行 `:app:testDebugUnitTest`、`:app:assembleDebug` 和 `:app:assembleDebugAndroidTest`，使用 `--rerun-tasks`。本地打包前核对源码与 1.4.7 ZIP 的文件内容，仅部分换行符不同。通过临时 Gradle 初始化脚本指定原调试签名和 ZIP 中的原始插件文件，最终 APK 内置 9 个文件与 ZIP 逐字节一致。

#### 真机验收

OnePlus PJZ110，Android 17，分身 user 999。以下为北京时间。

| 时间 | 现场结果 |
|---|---|
| 17:31:42–17:31:44 | 校验加密备份和原签名后仅覆盖安装 App，手机 APK 的 SHA-256 与本次 `dist/` 交付包一致。安装前后立即比对，两用户 App 设置、数据库文件、各库 11 张表及插件配置均一致 |
| 17:32:05 | 分身引擎已就绪。首页和通知显示「等待连接」，读取 ping 和调试日志未建立在线状态 |
| 17:32:39–17:34:16 | 白名单私聊触发一段回复，App 处理 898 ms，用户确认收到正确回复。首页、插件页及通知均显示「在线」。最近通信从「刚刚」变为「1 分钟前」，最近心跳仍为「暂无记录」 |
| 17:34:31–17:57:13 | 拔线约 22 分 42 秒。17:40:15.318 自然进入深度空闲，17:57:13.451 因充电退出，持续约 16 分 58 秒。17:46:40.478 收到首个心跳，距消息约 14 分 01 秒 |
| 17:57:16–17:58:57 | 接回时距心跳约 10 分 36 秒，用户、首页与通知均确认「在线」。下一次心跳刷新两项时间，页面随后显示「1 分钟前」 |

**范围与保留情况。** 休眠时长超过 15 分钟，但中途收到了自然心跳，真机未形成连续 15 分钟无通信的窗口。临时通知采样只留下拔线前两次记录，断电期间依据系统事件、电池历史和 App 心跳核对，未验证全过程通知显示。分身原 52 条消息均保留，新增测试收发各一条，联系人及媒体保留，记忆仅访问时间和次数更新。机主插件 1.4.3 停用、自动回复暂停，分身插件 1.4.7 启用、自动 ASR 关闭。两用户配置未变，临时监测文件已清理。

本机报告位于 `reports/plugin-presence-device-20261212.md`。构建和回归记录在 `.gradle/review-user/plugin-presence-20261212/` 的 `final-build.log`、`instrument.log`、`final-ui.log`、`host-check.log`，真机证据在其 `phone/` 下的 `install.log`、`watch.log`、`plugin-page.log`、`wake2-events.log`、`wake2.log` 和 `verified.log`。原始日志和备份仅本机保留。

### 18.35 12-13 通讯录审查修复

本轮针对 `71c8ecd` 的审查报告修改源码。仅在主机和隔离的 Android 14 模拟器验证，未操作真机、上传语音、修改版本或刷新交付包。协议 v1 与 DB v3 保持不变。

| 项目 | 验证内容 |
|---|---|
| P2-1、P2-2 | JVM 覆盖跨账号尾批、无首批的尾批、清理全部或单人数据后迟到的首批、旧进程代次、旧插件兼容。Android 测试从真实回环 HTTP 心跳取代次，验证 401、清理后 409、正常重试和空快照 |
| P2-3、P3-1 | 205 人分批写入使独立通讯录状态更新两次，引擎状态对象保持不变。检查关闭、开启、跟随全局三态。另用 2,000 人比较批量读取和列表绘制 |
| P3-2、P3-3 | 阻塞写入时四个并发请求中三个可处理，一个返回 503，事件和心跳仍可用。仿真覆盖 401、404、409、429、连续 500、超时、读取失败、切号及成功重置 |
| P3-4、P3-5 | 单批同 ID 最后一项生效，响应和调试计数一致。显示名、昵称、备注的普通空格、全角空格、不间断空格与连续空格可匹配 |
| 补充测试 | 在独立库创建 v1、v2 结构，经生产 SQLiteOpenHelper 升级到 v3，核对旧消息、媒体列、元数据和通讯录。Compose 测试控制状态面板生命周期和时钟，分别校验两个面板与未暂停时通知文案的在线、15 分钟、30 分钟、停止状态。未模拟系统通知栏实屏或物理休眠 |

**构建环境**　Linux、JDK 21、Gradle 8.9、compileSdk 34。原工作区的 SDK 路径指向 Windows，在临时副本指定 Linux Build Tools 35.0.0 和本地 aapt2。强制执行 `:app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest --rerun-tasks`，72 个任务实际执行，临时 APK 内置插件 9 个文件与源码逐字节一致。未使用 `resume.sh`。

**主机回归**　JVM 424 项、插件仿真 207 项、主机 E2E 22 项全部通过。`bash test/plugin-harness/run.sh mock` 支持 Linux 与 Windows。Linux 下使用 JVM 的符号链接读取实现模拟 Android 的 `Os.readlink`。

**隔离设备 E2E**　临时 Linux 模拟器 `wcai_e2e_test`，Android 14 x86_64，软件模拟，独立 ADB 服务，空白次用户 10。首次 29/30，配置写入时间早于心跳和通讯录上传结束，私聊等待超时后下一条群聊检查也失败。仿真增加首次通讯录同步成功断言后才开始计时，保留原有 8 秒私聊时限。复跑 **30/30**，含插件与 App 联调，脚本报告恢复成功。

**性能解读**　JVM 内存 SQLite 的 2,000 次单条查询与 1 次批量查询均找出 500 个关闭项，一轮分别约 18.45 ms、1.37 ms。该数字只反映合成查询。Compose 的 LazyColumn 只组合首屏可见行。三次软件模拟测量中，首屏逐行查询从 8 次变为 0 次。旧路径和新路径首绘分别约 4.50/6.58 秒、6.17/5.81 秒、5.24/6.27 秒。KVM 复测时约为 121/177 毫秒，查询仍从 8 次降至 0 次。测试从设置内容开始计到首次绘制，排除数据准备和排序。软件模拟波动较大，不能据此认定真机首帧提速。

**Android 集成复测**　首次纯软件模拟出现 System UI 无响应，切换前台超时。改用独立的面板生命周期驱动 Compose 测试后通过。纯软件模拟还多次在并发去重测试的首次请求到达模拟模型前超时。增加第二条请求的启动同步和首次到达计时，显式传入 `-e wcaiSoftwareEmulator true` 时仅前置等待延长到 30 秒，并发阶段仍限 5 秒。重启前的最后一轮软件模拟未留下完整结果。

12-13 上午在新建的 Android 14 KVM 模拟器次用户 10 上重新构建和验证。未传入软件模拟参数，使用默认 5 秒。**36 项中 34 项通过、0 失败、2 项因夹具缺失跳过**。并发去重用例的首次请求约 138 毫秒到达模拟模型。跳过项为外部腾讯 CDN 地址和真实微信语音夹具。未进行真机测试。设备 E2E 再次 **30/30**，设置恢复成功，切回模拟器主用户后确认临时用户已移除。JVM 424 项再次全通过。证据见原仓库的 `.gradle/review-user/contacts-review-20261213/` 下的 `build.log`、`testDebugUnitTest/`、`instrument-kvm.log`、`draw-kvm.log`、`e2e-kvm.log`、`harness-final.log` 和 `host`。

### 18.36 12-13 真机覆盖安装与分身插件更新

用户授权后，在 PJZ110（Android 17）保留数据更新 App 和分身插件。12-13 的修复已同步回原仓库 `476939d`。App 版本调整为 1.8.2（32），插件为 1.4.8（`20261213a`）。协议 v1、DB v3 不变。版本调整后再次构建，JVM 424 项与插件仿真 207 项全部通过。模拟器和主机 E2E 数字见 §18.35。

- 原签名 APK 的证书 SHA-256 为 `a49d3249df5d979b5503835c5ba77df887a0f5a252a7a96acd87837740f85aee`。覆盖安装前设备 APK 与上版交付物一致，安装后 APK 与新版交付物一致。安装前后 user 0、999 各自的设置文件 SHA-256、数据库 inode 和大小均未改变。未卸载、未清理数据、未运行真机 instrumentation 或重置设置脚本。
- 仅逐文件更新分身插件。部署前备份旧版代码，写入 5 个不同文件后核实全部 9 个文件与源码、ZIP 和 APK 内置副本一致。覆盖阶段 `config.prop` 摘要不变。仅重启分身微信，机主微信进程未变。
- 机主 18765 与分身 18766 均通过鉴权，两个前台服务运行。机主保留原有的暂停和未配置模型状态，机主插件未改。分身引擎 ready，自动 ASR 关闭，令牌匹配。11:16:41 首次心跳，好友 3 人，1 批成功，插件记录 70 ms，通讯录存储 3 人，与互动档案合并后 4 人。
- 用户发送白名单私聊文字后确认延迟收到回复。11:17:21.179 App 收到文本，11:17:36.804 生成一段回复。App 处理 15,625 ms，插件请求 15,640 ms，消息数从 54 增至 56。链路可用，尚未确定模型调用和本地处理各自耗时，不能据此判断日常延迟。未采集聊天正文。未实测真实切号或清空操作。

本机验收记录在 `.gradle/review-user/deploy-20261213/`，包括 `build.log`、`harness.log`、`before.txt`、`after-install.txt`、`plugin-update.log`、`reload.log`、`reply-check.log` 和旧插件代码。交付包哈希见[安装文档 §2.1](03-installation.md#21-交付物与-sha256-校验)。

### 18.37 12-13 回复分段计时真机验收

计时版沿用 App 1.8.2（32）和插件 1.4.8（`20261213a`）。原签名覆盖安装后，两侧设置文件 SHA-256、数据库 inode 和大小与安装前一致。仅覆盖分身插件的 `Bridge.java` 和 `Service.java`，最终 9 个文件都与 APK 内置副本一致，`config.prop` 摘要一致。仅重启分身微信，机主微信进程保持原 PID。分身首次同步 3 位好友，耗时 72 ms。诊断 APK SHA-256 为 `b1cd445b5da30b4ec7fb9e2797bc4ad7d8113631ea4e966bce04cb5fc0cac69b`。

| 私聊样本 | App 总耗时 | 主模型 | 插件桥接 | 发送前等待 | 插件各段合计 |
|---|---:|---:|---:|---:|---:|
| 用户确认收到的验收样本 | 694 ms | 649 ms | 706 ms | 909 ms | 1,767 ms |
| 后续样本 | 620 ms | 603 ms | 627 ms | 989 ms | 1,780 ms |

每条样本的插件、App、模型 HTTP 日志使用同一请求 ID。验收样本的模型 HTTP 发送、等待响应头、读取响应体分别为 179、132、330 ms。插件桥接包含 App 耗时，App 总耗时包含模型耗时。两条样本都小于本次观察阈值 10 秒，原有 15 秒长延迟未重现。

JVM 427、插件仿真 209、主机测试 22 项通过，App 和测试 APK 已构建。HTTP 夹具注入的 110 ms 响应头等待、180 ms 正文等待分别测得 110、180 ms。证据目录为 `.gradle/review-user/reply-timing-20261213/`，含 `live-samples.jsonl`、计时安装包和回退文件。诊断构建未写入 `dist/`。实时观察已结束，ADB 转发已清理。后续出现长延迟时，应尽快按请求 ID 取 App 日志和插件日志。App 日志只保留本进程最近的记录。计时字段见[桥接协议 §3](02-bridge-protocol.md#3-post-v1event-核心)。

### 18.38 12-14 暮光深色界面重构

沿用固定深色模式，背景为 `#05050A`，卡片为 `#151422`。底部顺序为首页、模型、记忆、人格、设置。首页「触发规则」打开设置首项，「模拟聊天」移至快捷入口。首页和插件页共用插件在线状态与时间计算。未改桥接、计时、存储或插件逻辑。

本地离线执行 `:app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest` 成功。JVM 429 项通过，0 失败、0 跳过，包含两项新增的主题对比度测试。构建日志在 `.gradle/twilight/build.log`，测试报告在 `app/build/reports/tests/testDebugUnitTest/index.html`。本次调试包证书 SHA-256 为 `eab9612dad18d536b214293824978964bd4127205f8d93655f60c900ca10b3a7`，与 §18.36 真机证书不同。未更新 dist 或真机，部署前需使用原签名重新打包并校验。

构建时未提供 /dev/kvm，未运行模拟器测试。待隔离模拟器复核首页状态与开关、底栏和系统栏、横向筛选、长文本及大字体下的按钮和弹窗。

### 18.39 12-14 暮光真机覆盖安装

对 §18.38 的 App APK 用原调试签名重签，证书与 §18.36 一致。PJZ110 上原 APK 与 §18.37 计时版哈希一致，已备份。执行保留数据覆盖安装，设备 APK SHA-256 与暮光包相同，均为 `da6b78aa68fa25fbfe022bca03509c17ba66f35819e40e0b50e6acbeb1560474`。App 沿用 1.8.2（32），安装时未重启微信，也未更改手机上的插件。

机主和分身设置摘要、数据库 inode 和大小、分身插件 config.prop 摘要均未变。两个前台服务运行，机主保持暂停且未配置模型，分身引擎 ready，自动 ASR 关闭。用户操作分身 App，实测 1080×2376、420 dpi 下首页渐变、四格状态、统计、底部导航和记忆页筛选及卡片，未见文字重叠。安装后首次截图为「等待连接」。14:55:00.281 分身插件自然心跳到达，复查前台首页显示「在线」，引擎保持 ready。证据见 `heartbeat.log`、`online.png` 和 `final.json`。本轮未发真实消息。

本机证据在 `.gradle/twilight/`，包括 `WeChatAI-1.8.2-twilight.apk`、`rollback.apk`、`before.json`、`after.json`、`home.png` 和 `memory.png`。截图仅供本机复核。

12-14 验收后将上述原签名 APK 同步到 `dist/`，沿用原文件名。插件 ZIP 同步了分段计时涉及的 `Bridge.java` 和 `Service.java`，9 个文件与 APK 内置副本及源码逐字节一致。校验值见[安装文档 §2.1](03-installation.md#21-交付物与-sha256-校验)。更新交付物未再次操作真机。

### 18.40 12-14 初始人格编辑、锁定和重置真机验收

本次沿用 App 1.8.2（32）、DB v3 和插件 1.4.8。离线 Gradle 构建通过，JVM 432 项、主机 E2E 22 项通过。PJZ110 原包为 §18.39 暮光版，同签名覆盖安装后设备 APK SHA-256 为 `23ad880a043b8b74bbb345bc47d43dcffad1c461ba1d7ecf23edd84408192ffa`，与本次安装包一致。未改插件、未卸载、未清空应用数据，未在真机执行仪器测试。

分身初始为「待保存」。经用户同意，使用虚构图书管理员提示词调用一次已配置的模型。自动输入的英文因输入法改写被验收脚本拦截，未提交。用户手动填写中文后继续。

| 维度 | 提取结果 | 拖动后保存并锁定 | 重置后 |
|---|---:|---:|---:|
| 温暖 | 60 | 61 | 55 |
| 好奇 | 50 | 50 | 55 |
| 幽默 | 15 | 15 | 45 |
| 共情 | 90 | 90 | 60 |
| 主见 | 30 | 30 | 45 |
| 坦诚 | 50 | 50 | 70 |
| 活泼 | 20 | 20 | 45 |
| 精力 | 30 | 30 | 50 |

保存后顶部显示「初始人设 · 已锁定」，八项分数区无滑块，提示词无编辑框。点击重置后出现取消与确认选项，确认后提示词保留为可编辑草稿，页面显示「待保存」。调试接口复核人格版本 1、八项默认值、人格演化历史 0 条。本次未预置非空历史，未做杀进程重启验证。安装前后和重置后的双用户设置摘要、数据库 inode 及大小、分身插件配置摘要一致。机主保持暂停，分身自动 ASR 关闭。未发微信消息。

本机证据位于 `.gradle/persona-1214/`。安装包为 `WeChatAI-1.8.2-persona.apk`，回退包为 `rollback.apk`。UI 控件核对见 `modelresult.json`、`drag.json`、`scroll0.json`、`scroll1.json`、`locked.json`、`dialog.json`、`unlocked.json`，重置结果见 `reset-check.json`。本轮未覆盖 dist。

17:36:03.987 分身插件恢复自然通信，桥接返回引擎 ready，见同目录 `heartbeat.log`。

### 18.41 12-14 跨群个人关系、非好友转好友继承与私聊闭环真机验收

在 PJZ110（`8d70e509`）分身 user 999（App 1.8.2、DB v4、插件 1.4.9）完成全链路真机验收，未卸载、未清空数据、未重启微信，全程保持机主 user 0 后台服务停止/暂停、分身自动回复与群聊回复启用、自动 ASR 关闭、全局 `memory_save` 关闭与原有特殊绑定不变。

1. **群 A（`7316` 与 `8427`）**：绑定主账号（`7316`）在群 A 触发回复 1 条，群 A 独立建档，主账号沿用原个人档案且分数未变；另一位非好友（`8427`）在群 A 触发回复 1 条，独立新建普通个人档案（亲近 15% / 信任 20% / 熟悉 0% / 耐心 50% / 忠诚 0%，`interaction_count = 0`，`updated_at = 1797254415250`，`special_state` 与 `last_private_owner` 均为空），不在通讯录（`contacts` 共 3 人）。
2. **跨群共享个人关系（`9538`）**：同一非好友在另一测试群 B 触发回复 1 条（关联同一 `event_id`）。核对发言者与 `8427` 一致、群 B 与群 A 不同；群档案从 1 份增至 2 份，个人档案总数保持 3 份不变；该成员仍仅 1 份个人档案，五维分数、`interaction_count`、`updated_at`、`special_state` 与事前基线逐字段一致（因全局 `memory_save` 关闭未触发演化，连续性由唯一行与 `updated_at` 未重建确认）。
3. **非好友转好友继承关系（通讯录同步）**：用户互加好友并在分身 App 执行「记忆 → 联系人 → 从当前通讯录同步」（插件日志记录 `n=4 batches=1 ok=1 cost=52`）。核对同一 ID 写入 `contacts`（`contacts` 总数 3 → 4），`attitudes` 中仍为 1 份记录（总计 5 份：个人 3 份、群 2 份），五维分数、`interaction_count`、`updated_at`、`special_state` 与同步前逐字段一致，仅通讯录归属变化、关系未重置。
4. **私聊闭环与三方隔离（`1649`）**：经用户明确授权，通过 `/v1/debug/settings` 临时将该好友加入分身 `whitelist_users`（1 → 2）并同步至插件后，好友发送私聊并收到 1 条回复（关联同一 `event_id`）。核对 `talker == sender` 且与 `8427`/`9538` 同人；个人档案仍为同一份（总计 5 份：个人 3 份、群 2 份），五维分数、`interaction_count = 0`、`updated_at = 1797254415250`、`special_state` 均未重置，`last_private_owner` 由空更新为非空，证实私聊命中既有个人档案。四组标记（`7316`、`8427`、`9538`、`1649`）在非所属会话的消息、记忆、摘要中全部为 `0/0/0`，主账号绑定分数全程未变。
5. **白名单恢复与复核**：测后立即通过 `/v1/debug/settings` 将分身 App `whitelist_users` 恢复为仅主账号 1 人，复核落盘 `settings_json` SHA-256 与放行前完全一致；用户执行 `/ai sync` 后，分身插件 `plugin.log` 记录 `23:59:15 WeChatAI 已从 App 同步配置`，`config.prop` 中 `wcai_whitelist_users` 恢复为 1 人（`wcai_last_sync_at = 1797263955130`）。机主保持暂停、分身服务 PID 未变。

去标识化验收证据与分阶段基线保存在本机 `.gradle/live-group-check/`（`result.txt`、`post8427_base.json`、`post9538_base.json`、`post_sync_base.json`、`pre1649_settings_hash.txt`）。验收通过后已将真机同款原签名 APK（SHA-256 `40a73f92116584d3a42592fe0435782569a4bda08c8873fd5fca53d33a3dd910`）与插件 1.4.9 ZIP（SHA-256 `7d05ffad6f22b8ac9417dc18220675dbd7ce79272c3137a8202398cd98767895`）同步至 `dist/`，9 个内置插件文件与 ZIP 及源码逐字节一致。

### 18.42 12-15 DeepSeek 原生联网/读链接、微信链接卡片与真机稳定性验收

在 PJZ110（`8d70e509`）分身 user 999 完成原生联网、链接卡片解析及真机稳定性闭环验收，全程保持机主 user 0 后台服务停止/暂停、插件 `1.4.3` 停用、分身自动 ASR 关闭与双用户设置/数据库/微信数据完整。

1. **DeepSeek 原生联网与读链接（App 1.8.2）**：在 `ProviderConfig` 与 `ModelProfileEntry` 新增独立开关 `webSearch`（`deepseek_web_search`）与 `readUrl`（`deepseek_read_url`），均默认关闭（关闭时请求体零改动、视觉/ASR/记忆巩固绝不注入），开启后 `OpenAiCompatibleClient` 将只读超时下限抬至 120s（受 150s `RequestBudget` 约束），移除本地 `web_search` 文档避免冲突，并在 `ReplySanitizer` 清洗引用标注/Markdown 链接。分身启用 `DeepSeek_Flash`（`webSearch=true`、`readUrl=true`）实测，日志确认多次触发 `模型原生联网工具调用: 5 次` / `1 次`。
2. **微信链接卡片与 `notify()` 崩溃修复（插件 `1.4.9 → 1.4.10 → 1.4.11` / `20261215b`）**：`Service.java` 与 `Bridge.java` 新增微信链接卡片（`isLink()` 及网页类 `isApp()` type `5/4/3/76`，排除小程序/文件/引用/转账/红包等并拦截 `<!DOCTYPE`/`<!ENTITY`）标题、摘要与链接提取及历史同步，真机实测发送链接卡片后经 `deepseek_read_url` 读取并准确回复。另通过 `logcat -b crash` 与 `dumpsys activity exit-info` 定位分身微信当日 6 次意外退出的根因——WAuxiliary `1.2.7.r1499.4dcd678` 内置 `notify()` 缺 `smallIcon` 会直接抛裸 `IllegalArgumentException` 并穿透 BeanShell `try/catch`；插件 `1.4.11`（`20261215b`）移除 `wcaiNotifyErrorThrottled` 中的 `notify()` 与后台 `toast()`（改写日志），并为 `wcaiWorkerThread` 挂载 `Thread.UncaughtExceptionHandler`，更新后 0 崩溃。
3. **非 2xx 脱敏日志、429/5xx 重试与「发两条才回一条」根因修复**：`UrlConnectionTransport` 改为在非 2xx 时读取有界 `errorStream`（≤4KB）并提取脱敏分类/结构化错误码（绝不回显原始 `error.message` 或密钥），`AgentEngine` 在主模型遇到瞬时 `429`/`5xx` 时按剩余预算与暂停状态执行最多 1 次重试，并在 `AppContainer` 记录 `WARN` 日志。借助该日志与分身数据库排查出「发两条才回一条」真因：16 条历史窗口开头恰好落在 `assistant` 上时（含多段回复与本机时钟微弱滞后导致的时间戳倒挂），DeepSeek `deepseek-flash` 按首条非 system 消息必须为 `user` 的规则秒拒 `HTTP 400 invalid_request_error`；修复 `OpenAiCompatibleClient` 剥离开头 `assistant` 及 `AgentEngine` 回复落库时间取 `maxOf(clock.now(), eventTime + 1L)` 后，原签名覆盖安装至 PJZ110，用户实机连续对话确认通过。
4. **回归与交付同步**：App JVM 单测 **475** 项（42 suites，0 失败 0 跳过）、插件仿真 **216** 项（0 失败）、`:app:assembleDebug` 与 `:app:compileDebugAndroidTestKotlin` 通过；本机保留证据目录 `.gradle/native-web-1215/`、`.gradle/plugin-link-1215/`、`.gradle/llm-retry-1215/`、`.gradle/plugin-1411-1215/`、`.gradle/history-order-1215/`。`dist/` 已同步真机同款原签名 APK（SHA-256 `144de69fd031b4a63c1bf2a6cfff9b42b12268485db4f4b49d1d94a99b4526a9`）与插件 `1.4.11` ZIP（SHA-256 `122acd9d48de271c8831ce55b910bc0ca103670b8582ed30bd7a2edadd0b4280`），9 个插件文件逐字节一致。

### 18.43 12-16 初始人设省略默认名「小满」修复与真机覆盖安装

1. **问题与修复**：`PromptBuilder.buildSystem` 原在系统提示词最开头固定注入默认名 `你叫「{agentName}」`（未改过时为「小满」），导致即使在「初始人设」写了自定义名字，模型仍易在对话中自称「小满」。现改为仅在 `persona.activePrompt(config.basePersona)` 为空且 `agentName` 非空时注入默认名；配置了有效初始人设时开头使用中性身份句（含紧凑预算兜底分支），并在初始人设标题明确「优先级高于上面的默认身份与性格倾向，姓名与角色设定以此为准」，同时保留普通联系人非主人边界；未配置有效初始人设或处于重置编辑草稿态时仍保留默认名。
2. **单测与构建**：App JVM 单测 **477/477**（42 suites，0 失败 0 跳过；在 `PromptBuilderTest` 新增 `initialPersonaOmitsDefaultAgentNameAndElevatesPriority`、`blankOrEditingInitialPersonaKeepsDefaultAgentName` 并更新超长截断断言），`:app:assembleDebug` 通过。
3. **真机原签名覆盖安装（PJZ110 `8d70e509`）**：原签名证书 SHA-256 `a49d3249df5d979b5503835c5ba77df887a0f5a252a7a96acd87837740f85aee`，新 APK SHA-256 `9a5a3c4ebef444ceb87c9fd9dda1f0399433d18bdda0bedad716fc628f4ee75e`。通过 `snapshot.py` 核对安装前后 `before.json`/`after.json`：双用户设置哈希（user 0 `a6701ed9137d` / user 999 `db5a0e502794`）、SQLite 表行数与内容哈希（user 0 DB v3 `3745831:81920` / user 999 DB v4 `3649011:167936`）、微信 PID 与分身插件 `config.prop`（`580a2d9e…`）全部一致；user 0 保持停止，user 999 桥接 `ready`（`1.8.2`、`paused=false`、`provider_web_search=true`、`provider_read_url=true`、`api_key_redacted=true`）。
4. **证据与交付**：本机证据与回退包（`rollback.apk`，SHA-256 `144de69fd031b4a63c1bf2a6cfff9b42b12268485db4f4b49d1d94a99b4526a9`）保存在 `.gradle/persona-name-1216/`；已同步 `dist/WeChatAI-App-1.8.2-debug.apk`，内置 9 个插件文件与 `dist/WeChatAI-Plugin-1.4.11.zip` 及源码逐字节一致。

### 18.44 12-16 L1/L2 确定主语、笔记归一化与私聊别名映射（源码基线）

1. **改动内容（纯 App 侧；DB 保持 v4、插件 `1.4.11` 与桥接协议 v1 不变）**：
   - `MemorySubject`：新增主语解析与模糊代词归一化工具（私聊按传入显示名 > 通讯录 > 态度 > 消息发言名解析，群聊仅用群内 `senderName`/`sender` 不读私聊备注；替换句首/句中「对方 / 用户 / TA」并转义特殊字符，多人群聊归属不明的模糊主语条目丢弃）。
   - `Consolidator`：私聊/群聊 L1 情景记忆与 L2 关系摘要提取提示词均要求使用具体联系人或群成员名称为主语（群聊带成员列表与 `speaker` 归属），落库阶段执行 `MemorySubject` 归一化并在同批提取中实时更新去重候选。
   - `MemorySaveTool`、`NoteAddTool`、`PersonaNoteTool`：接入 `ToolContext.subjectName` 并做模糊代词归一化（`memory_save` 私聊补全主语前缀，`note_add`/`persona_note` 仅替换模糊代词以保留普通备忘原文）。
   - `MemoryRetrieval` 与 `MemoryScreen`：相似记忆去重合并时优先保留不含模糊主语的新文本；「记忆 → 情景记忆」列表展示来源联系人/群聊（或「共享」）并支持按来源名称搜索。
   - `PromptBuilder`、`AgentEngine` 与 `AgentStore.listContactsWithOwner()`：群聊在提示词中将摘要与往事分别标注为「本群聊天摘要」和「本群相关往事」，避免与个人关系混用；私聊在存在不同备注/微信昵称/历史态度名称时注明别名映射，群聊不注入私聊别名，并通过 `listContactsWithOwner()` 按 `ownerWxid` 隔离不同登录账号的通讯录条目。
2. **验证结果**：
   - `./gradlew :app:testDebugUnitTest :app:assembleDebug --no-daemon`：`BUILD SUCCESSFUL`，App JVM 单测 **491/491**（43 suites，0 失败 0 跳过；新增 `MemorySubjectTest` 5 项、`ConsolidatorTest` 5 项、`MemoryPolicyTest` 2 项、`PromptBuilderTest` 1 项、`AgentEngineTest` 1 项），`:app:assembleDebug` 编译通过。
3. **部署状态**：本轮为源码基线提交，尚未刷新 `dist/` 或覆盖安装到真机 PJZ110（真机与 `dist/` 仍为 §18.43 的 `9a5a3c4e…` 包）。

### 18.45 12-17 代码审查（d444658）24 项全量修复、回归验证与真机部署验收

1. **修复与配对入口补全**：针对 `reports/code-review-20261217.md` 完成全量 24 项（P0–P3）及测试/文档/超时一致性修复，并补齐预升级遗留数据库（`LEGACY_UNBOUND`）的显式配对确认入口：`AppContainer` 冷启动预加载已配对状态并在 `resetAllData()` 清零、`HomeScreens`「连接详情」展示配对状态/告警与「确认绑定当前账号」按钮、`MainViewModel.confirmLegacyPairing` 与 debug 接口 `POST /v1/debug/pair`（受 token 鉴权且 Release 隐藏）。
2. **全量自动化验证**：
   - `./gradlew :app:testDebugUnitTest --rerun-tasks :app:assembleDebug :app:compileDebugAndroidTestKotlin --no-daemon`：`BUILD SUCCESSFUL`，App JVM 单测 **515/515**（48 suites，0 失败 0 跳过，覆盖 `AgentEngineAccountIsolationTest`、`ToolWritePolicyTest`、`EndpointAndRedactionTest`、`ContactDetailCoordinatorTest`、`AgentStoreContractTest` 及扩充的 12 个测试套件）；`:app:assembleDebug` 与 Android 测试源码均编译通过。
   - `bash test/plugin-harness/run.sh mock`：插件仿真 **237/237** 全部通过（0 失败）。
3. **原签名打包与 9 文件逐字节校对**：
   - 原签名证书 SHA-256 为 `a49d3249df5d979b5503835c5ba77df887a0f5a252a7a96acd87837740f85aee`。
   - `dist/WeChatAI-App-1.8.2-debug.apk`（`10,377,846` B）SHA-256 为 `264e5636d671a87c636cf0f20b8667fe854204f53b4aeac707567431c4d40d2f`；`dist/WeChatAI-Plugin-1.4.12.zip`（`37,487` B）SHA-256 为 `3772686264eac7af5a5bd1005d745922b09d74e20ef6f43b6374f3cca542844a`。
   - 核对插件 9 个源文件、App `assets/waplugin/WeChatAI/`、APK 内置 `assets/waplugin/WeChatAI/` 与 `WeChatAI-Plugin-1.4.12.zip` 四方 SHA-256 逐文件完全一致。
4. **PJZ110（`8d70e509`）真机保留数据部署与迁移验收**：
   - 部署前运行 `snapshot.py before` 备份 `rollback.apk`（12-16 版 `9a5a3c4e…`）及全套 user 999 插件 `1.4.11` 备份（含 `config.prop`）。
   - 执行 `adb install -r` 覆盖安装新 APK（`Success`），user 999 `AgentService` 自动恢复并监听 `127.0.0.1:18766`；随后仅推送 9 个插件文件更新分身插件至 `1.4.12 / 20261217a`（不覆盖 `config.prop`）并仅重启 user 999 微信，`plugin.log` 记录 `WeChatAI 微信智能体 v1.4.12 已加载 · 构建 20261217a` 及「已从 App 同步配置」。
   - **桥接鉴权与遗留账号确认**：无令牌请求 `/v1/ping` 返回 `401 unauthorized`，带令牌返回 `200`（`version=1.8.2`、`engine=ready`、`paused=false`、`token_required=true`）；确认绑定前 `/v1/debug/state` 正确拦截 `LEGACY_UNBOUND`（`paired_login_wxid=""`、`account_mismatch=true`），调用带令牌 `POST /v1/debug/pair` 返回 `200 ok=true` 后复查 `paired_login_wxid` 非空、`account_mismatch=false`、`plugin_ver=1.4.12`，全部密钥/令牌字段保持掩码脱敏。
   - **部署前后状态核对**：installed APK 与 `dist/WeChatAI-App-1.8.2-debug.apk` 逐字节一致；user 0 设置（`a6701ed9137d`）、DB 表数据（升级至 v4，全表 0 行）、后台停止态（`RemoteDisconnected`）及机主微信主/push 进程 PID（`9486` / `25219`）全部未动；user 999 设置（`db5a0e502794`）、DB v4 全部业务表行数与内容 SHA-256（`messages=161`、`memories=20`、`summaries=1`、`attitudes=4`、`contacts=4`）安装前后逐字节完全一致，`config.prop` 全文 28 键除插件运行时写入的 `wcai_last_sync_at` 外无任何改动。本轮证据与回退包保存在 `.gradle/review-fix-1217/`。
