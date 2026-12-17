# WeChatAI 架构设计

> 版本 v1.0 · 目标：在 Android 上基于 LSPosed 模块 **WAuxiliary** 运行一个具有**分层记忆**、**有限工具权限**、**人格演化**能力的个人微信 AI 智能体。

## 1. 总体架构

系统由两个部分组成，通过本机回环 HTTP（127.0.0.1）通信：

```
┌──────────────────────────── Android 手机 ────────────────────────────┐
│                                                                       │
│   ┌──────────────────────┐         ┌──────────────────────────────┐  │
│   │  WeChatAI APK (大脑)  │         │  微信进程 (com.tencent.mm)     │  │
│   │  ───────────────────  │         │  ──────────────────────────   │  │
│   │  前台服务 AgentService│◀──HTTP──│  WAuxiliary (LSPosed 模块)    │  │
│   │  · 桥接 HTTP Server   │ 127.0.0.1│   └─ WeChatAI 插件 (BeanShell)│  │
│   │  · AgentEngine        │  端口可配 │       · 消息触发/过滤/限频    │  │
│   │  · 分层记忆 (SQLite)  │         │       · 调用桥接 /v1/event    │  │
│   │  · 人格/态度状态       │         │       · sendText 发送回复     │  │
│   │  · 工具注册表/权限     │         │       · 设置界面/命令         │  │
│   │  · Compose 控制台 UI   │         │       · 插件一键部署          │  │
│   └──────────┬───────────┘         └──────────────▲───────────────┘  │
│              │ HTTPS                                │ Hook              │
│              ▼                                      │                   │
│       LLM API (OpenAI/DeepSeek/Kimi/Claude/Gemini/自建兼容接口)          │
└───────────────────────────────────────────────────────────────────────┘
```

**为什么拆成两个部分？**

| 方案 | 评价 |
|---|---|
| 全部写进 WAuxiliary 插件（BeanShell） | 能跑，但受 BeanShell 语法/性能限制，无 UI、无数据库、难测试、更新困难 |
| 全部写进 APK（用无障碍/通知读取微信） | 不需要 root，但拿不到完整消息流，也不满足"基于 WAuxiliary"的要求 |
| **APK 做大脑 + 插件做手脚（本方案）** | 逻辑用 Kotlin 实现，可单元测试、可在无 root 设备上模拟运行；插件只在微信进程内做收发；职责清晰、可独立升级 |

**后台运行**：AgentService 是 `dataSync` 类型前台服务，常驻通知显示引擎/桥接状态；`BOOT_COMPLETED` 自启（可在系统设置中授权）。WAuxiliary 插件运行在微信进程内，只要微信存活即可接收消息；两者互相独立，App 重启不影响插件，插件重载只需重新连上桥接。

## 2. 消息流

1. 微信收到消息后，WAuxiliary 调用插件 `onHandleMsg(msgInfoBean)`，由 `Service.java` 分流文本、图片、表情包和语音。
2. 插件检查发送者、触发规则、静默、去重和限频。通过规则的图片、表情包和语音与文本共用工作队列。文件和视频不进入自动回复链路。
3. 插件在已有 worker 中组装事件、读取可用媒体并发送桥接请求。语音需从当前账号精确定位后才附带转码音频。媒体字段和降级行为见 [桥接协议](02-bridge-protocol.md)。
4. `BridgeController` 在鉴权后按会话串行准入，先检查静默、去重和限频，再通过 `AppContainer` 解析媒体。视觉识别与 ASR 按各自的配置和上传同意执行，失败时用占位文本继续处理。
5. App 的 AgentEngine：
   - 写入 L0 工作记忆；
   - 读取人格状态 L3、联系人态度、L2 摘要、检索 L1 情景记忆；
   - 组装系统提示词 + 对话历史 + 当前消息；
   - 调用 LLM（可多轮工具调用）；
   - 消毒/切分回复，写入 L0 的助手消息；
   - 异步触发巩固任务（摘要/记忆提取/态度与人格更新）。
6. App 返回 `{action:"reply", reply:{text, delay_ms, parts}}`。
7. 插件在同一个 worker 内按回复分段发送文字，之后才尝试发送所附的第一项媒体。发送失败记录日志。

## 3. 模块划分

### 3.1 App（Kotlin）

| 包 | 职责 |
|---|---|
| `core.llm` | LLM 客户端抽象：OpenAI 兼容 / Anthropic / Gemini；HTTP 传输可替换（便于 JVM 测试） |
| `core.memory` | 分层记忆模型、存储接口（SQLite/InMemory）、检索打分、巩固管线 |
| `core.persona` | 人格向量、态度向量、有界演化算法、演化日志 |
| `core.tools` | 工具定义、权限级别、注册表、内置工具实现、审计 |
| `core.agent` | 提示词组装、回复协议解析、回复消毒、主流程 |
| `core.media` | 私有媒体缓存、图片解析、视觉描述缓存、语音解码 |
| `core.bridge` | 本地 HTTP 服务器、路由、事件/响应模型（纯 JVM 可实现 + 测试） |
| `data` | SQLiteOpenHelper 实现 AgentStore、设置仓库 |
| `service` | AgentService 前台服务、BootReceiver、巩固调度器 |
| `deploy` | 插件包部署（外部存储/下载目录）、安装引导 |
| `ui` | Compose 控制台 |

**插件在线状态**由 `core.bridge.PluginActivity` 统一计算。`AppContainer` 使用独立的内存状态流保存最近通信与心跳的单调时钟读数，停止桥接时清空。间隔计算包含深度休眠时间，不依赖系统日期。状态变化不会触发整库刷新。桥接接口原有心跳时间戳仍按系统时间上报，见[心跳协议](02-bridge-protocol.md#4-post-v1heartbeat可选)。

首页与插件页复用 `PluginStatusRows`，可见时每 30 秒或到达阈值时重算，回到前台立即刷新。`AgentService` 在通信、暂停状态、亮屏或状态到期时重算通知，仅在文案变化时更新。计时不唤醒设备，插件无需增加心跳或线程。

### 3.2 WAuxiliary 插件（BeanShell）

`info.prop` + `main.java` + `src/*.java`（通过 `loadJava` 加载），兼容 WA 插件 API 的最新文档（v1.2.7 插件体系）。不依赖 loadDex/loadJar，最大兼容性；只使用文档公开接口（sendText、queryHistoryMsg、getFriend*、getGroup*、get/post 不用，改用原生 Socket HTTP，避免明文策略限制）。

`Service.java` 使用容量 64 的队列和单个 BeanShell worker。`poll` 最长等待 60 秒，队列空闲或到达周期时，在同一个 worker 中做配置刷新、心跳及通讯录同步。除 `Bridge.java` 发送唤醒广播时限时 ≤1.2s 的单次辅助线程（`wcaiWakeThread`）外，禁止再起脚本线程或定时器。微信媒体目录由 `wcaiMicroMsgRoot()` 从宿主 Context 的私有目录定位。另有仅供无 Context 的 JVM 仿真使用的目录注入入口。

**按改动定位实现**

| 范围 | 源码入口 |
| --- | --- |
| 构建与运行 | `app/build.gradle.kts`、`app/src/main/AndroidManifest.xml`、`service/AgentService.kt` |
| 插件收发与配置 | `plugin/WeChatAI/main.java`、`src/Service.java`、`src/Bridge.java`、`src/Config.java`、`src/Http.java` |
| App 桥接与媒体 | `BridgeController.kt`、`AppContainer.kt`、`core/bridge/BridgeJson.kt`、`core/media/` |
| 引擎、记忆与存储 | `core/agent/AgentEngine.kt`、`PromptBuilder.kt`、`Consolidator.kt`、`core/memory/`、`data/DbMigrations.kt`、`data/WeChatAiDb.kt` |
| 模型配置 | `core/config/ModelProfiles.kt`、`core/llm/ModelListClient.kt`、`ModelMetaClient.kt`、`ModelMetaResolver.kt`，以及 `ui/ModelScreen.kt`、`ModelEditScreen.kt`、`VisionEditScreen.kt` |

App Kotlin 源码入口以 `app/src/main/java/com/wechatai/app/` 为根。用户选用模型配置时，将配置写入 `AppSettings.provider`，引擎从该字段读取当前模型。权限与测试见 [安全](05-tools-security.md) 和 [测试](06-testing.md)。

## 4. 分层记忆模型

| 层 | 名称 | 存储 | 更新时机 | 作用 |
|---|---|---|---|---|
| L0 | 工作记忆（原始对话） | `messages` 表 | 每条消息 | 最近对话窗口，直接进入提示词 |
| L1 | 情景记忆（事件/事实/偏好/约定） | `memories` 表 | 巩固任务（每 N 条或空闲） | 长期可检索记忆，按相关度+时间+重要性召回 |
| L2 | 摘要记忆（每联系人滚动摘要） | `summaries` 表 | 巩固任务 | 压缩长历史，提供关系脉络 |
| L3 | 人格与关系状态 | `persona`、`attitudes` 表 | 反思任务（周期性/每 N 次巩固） | 自我叙事+性格向量；对每个联系人的态度向量+叙述 |
| L4 | 演化历史 | `evolutions` 表 | 每次演化 | 可解释、可回滚的成长记录 |

### 4.1 记忆提取

巩固任务把一段对话交给 LLM，输出 JSON 数组，每条含 `kind/text/importance/tags`；与已有记忆做相似去重（字符级 Jaccard + 语义合并），重要性高/时间近的优先保留；低价值记忆按衰减遗忘。

### 4.2 检索打分

`score = 0.45 * 关键词相关 + 0.25 * 时间衰减 + 0.20 * 重要性 + 0.10 * 关系相关`，取 top-K（默认 8 条），同时受提示词字符预算约束。

### 4.3 人格演化（可选功能）

- 初始只需一份非常简短的人设（甚至留空使用默认"自然、真诚"基线）。
- 性格向量：`warmth/curiosity/humor/empathy/assertiveness/honesty/playfulness/energy`，初始 0.5。
- 态度向量（每个联系人）：`affinity/trust/familiarity/patience` + 阶段立场 + 自然语言叙述。
- 反思输入为当前性格、用户初始人设和近期高重要性的共享 L1 记忆。性格增量和联系人态度更新各有独立约束，详见 [记忆与人格 §4](04-memory-persona.md#4-反思与人格演化可选功能)。
- 用户设定的人设和边界独立于反思增量。可关闭演化或清空演化记录，当前没有逐版本回滚按钮，见 [已知限制 §5](07-limitations.md#5-记忆与人格)。
- 这一切可关闭（"固定人格"模式），默认开启但每次反思的改动会写入演化历史，可在 UI 查看。

## 5. 工具与权限

| 工具 | 说明 | 默认权限 |
|---|---|---|
| `memory_search` | 检索长期记忆 | 允许 |
| `memory_save` | 主动写入记忆 | 关闭（可按会话控制） |
| `time_now` | 当前时间/星期 | 允许 |
| `web_search` | 联网搜索（需配置搜索 API） | 关闭 |
| `note_add` / `note_list` | 个人笔记 | 关闭 |
| `persona_note` | 仅限当前会话的关系/相处觉察（不进全局反思） | 关闭 |

- 权限级别：`off` / `auto`（静默执行）；后台场景不提供 `confirm` 交互，需要确认的工具直接视为 off 并记录。
- 全局限制：每轮最多 2 次工具调用、每工具每小时限频、参数长度限制、超时。
- 审计：每次调用写入 `tool_audit`，App 工具页可查。
- 安全边界：工具不能执行任意代码/文件/系统操作；联网工具只做只读 GET；微信侧动作（发消息）只由插件执行且受触发规则/限频约束。

## 6. 数据模型（SQLite 摘要）

当前数据库版本为 **v4**，由 `DbMigrations` 和 `DbSchema` 定义。

- `messages` 保存 L0 消息。v1→v2 增加 `msg_type`、`media_path` 和 `media_md5`（增量探测跳过已存在列），媒体字节仍在私有缓存。
- `memories`、`summaries`、`persona`、`attitudes` 和 `evolutions` 分别保存长期记忆、摘要、人格、联系人态度及演化记录；v3→v4 在 `attitudes` 增加 `loyalty`、`special_state`、`last_private_owner`。
- v2→v3 新增 `contacts` 保存好友通讯录。联系人界面合并通讯录与互动档案，并按配对账号隔离；引擎热路径通过 `findContact(ownerWxid, wxid)` 定点查询。`AppContainer.directorySync` 独立于引擎状态，每批提交后只刷新联系人列表和联系人计数。
- `tool_audit` 保留工具审计。会话设置和缓存指针等用 `kv` 保存，生命周期见 [记忆与人格 §6](04-memory-persona.md#6-数据管理)。

## 7. 安全与隐私

- LLM API Key 仅保存在 App 私有目录（SQLite/SharedPreferences），不上传第三方。
- 桥接服务器只绑定 `127.0.0.1`，所有路由强制要求非空 `X-WCAI-Token` 令牌且不可关闭；插件侧强制仅连接数值回环地址（`127.0.0.1`/`::1`）和合法端口（`1..65535`）；App 远端模型、视觉、ASR、搜索与模型列表接口强制 HTTPS，仅本机回环（`127.0.0.1`/`localhost`/`::1`）允许 HTTP。
- 私聊默认触发模式为 `all`，配置了非空白名单后仅匹配其中的发送者。群聊默认仅 @ 我时回复，且受群聊开关、限频、静默和会话暂停约束。现有手机的保护性配置见 [交接首页](../HANDOVER_NEXT.md)。
- 所有记忆/人格数据可导出/清空；提供"停止自动回复"和"全局 Kill Switch"。
- 日志脱敏：不记录 API Key；消息内容默认只在本地数据库。

## 8. 已知限制

- **LSPosed + WAuxiliary 需要 root 环境**。当前目标设备为 OnePlus PJZ110 / Android 17（KernelSU + Zygisk LSPosed + 微信 8.0.65 + WAuxiliary 1.2.7），Phase A/B/C 均已在真机微信完成端到端验收；本地 JVM 仿真（harness）用于插件逻辑回归。
- 微信与 WAuxiliary 版本兼容性、宿主限制与后台存活见 [已知限制](07-limitations.md)。
- LLM 非流式调用，超长回复会切分。图片与表情包可用视觉描述，语音可用 ASR 转写，主模型通过文字理解这些输入。详细边界见 [已知限制](07-limitations.md)。
