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
│   │  前台服务 EngineService│◀──HTTP──│  WAuxiliary (LSPosed 模块)    │  │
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

**后台运行**：EngineService 是 `dataSync` 类型前台服务，常驻通知显示引擎/桥接状态；`BOOT_COMPLETED` 自启（可在系统设置中授权）。WAuxiliary 插件运行在微信进程内，只要微信存活即可接收消息；两者互相独立，App 重启不影响插件，插件重载只需重新连上桥接。

## 2. 消息流

1. 微信收到一条文本消息 → WAuxiliary 调用插件 `onHandleMsg(msgInfoBean)`。
2. 插件做**本地过滤**（自己发送/非文本/黑白名单/群聊开关/触发模式/静默时段/限频/会话级开关/去重）。
3. 插件异步（不阻塞微信 UI 线程）组装事件 JSON：当前消息、发送者、会话、群信息，以及 `queryHistoryMsg` 取到的最近 N 条上下文。
4. `POST http://127.0.0.1:<port>/v1/event` 到 App 的桥接服务（可选令牌头）。
5. App 的 AgentEngine：
   - 写入 L0 工作记忆；
   - 读取人格状态 L3、联系人态度、L2 摘要、检索 L1 情景记忆；
   - 组装系统提示词 + 对话历史 + 当前消息；
   - 调用 LLM（可多轮工具调用）；
   - 消毒/切分回复，写入 L0 的助手消息；
   - 异步触发巩固任务（摘要/记忆提取/态度与人格更新）。
6. App 返回 `{action:"reply", reply:{text, delay_ms, parts}}`。
7. 插件按 `delay_ms` 延迟、必要时分条 `sendText(talker, ...)` 发送；失败只记录日志并限频告警，不重试发送以避免重复。

## 3. 模块划分

### 3.1 App（Kotlin）

| 包 | 职责 |
|---|---|
| `core.llm` | LLM 客户端抽象：OpenAI 兼容 / Anthropic / Gemini；HTTP 传输可替换（便于 JVM 测试） |
| `core.memory` | 分层记忆模型、存储接口（SQLite/InMemory）、检索打分、巩固管线 |
| `core.persona` | 人格向量、态度向量、有界演化算法、演化日志 |
| `core.tools` | 工具定义、权限级别、注册表、内置工具实现、审计 |
| `core.agent` | 提示词组装、回复协议解析、回复消毒、主流程 |
| `core.bridge` | 本地 HTTP 服务器、路由、事件/响应模型（纯 JVM 可实现 + 测试） |
| `data` | SQLiteOpenHelper 实现 AgentStore、设置仓库 |
| `service` | EngineService 前台服务、BootReceiver、巩固调度器 |
| `deploy` | 插件包部署（外部存储/下载目录）、安装引导 |
| `ui` | Compose 控制台 |

### 3.2 WAuxiliary 插件（BeanShell）

`info.prop` + `main.java` + `src/*.java`（通过 `loadJava` 加载），兼容 WA 插件 API 的最新文档（v1.2.7 插件体系）。不依赖 loadDex/loadJar，最大兼容性；只使用文档公开接口（sendText、queryHistoryMsg、getFriend*、getGroup*、get/post 不用，改用原生 Socket HTTP，避免明文策略限制）。

## 4. 分层记忆模型

| 层 | 名称 | 存储 | 更新时机 | 作用 |
|---|---|---|---|---|
| L0 | 工作记忆（原始对话） | `messages` 表 | 每条消息 | 最近对话窗口，直接进入提示词 |
| L1 | 情景记忆（事件/事实/偏好/约定） | `memories` 表 | 巩固任务（每 N 条或空闲） | 长期可检索记忆，按相关度+时间+重要性召回 |
| L2 | 摘要记忆（每联系人滚动摘要） | `summaries` 表 | 巩固任务 | 压缩长历史，提供关系脉络 |
| L3 | 人格与关系状态 | `persona_state`、`attitudes` 表 | 反思任务（周期性/每 N 次巩固） | 自我叙事+性格向量；对每个联系人的态度向量+叙述 |
| L4 | 演化历史 | `persona_history`、`attitude_history` | 每次演化 | 可解释、可回滚的成长记录 |

### 4.1 记忆提取

巩固任务把一段对话交给 LLM，输出 JSON 数组，每条含 `kind/text/importance/tags`；与已有记忆做相似去重（字符级 Jaccard + 语义合并），重要性高/时间近的优先保留；低价值记忆按衰减遗忘。

### 4.2 检索打分

`score = 0.45 * 关键词相关 + 0.25 * 时间衰减 + 0.20 * 重要性 + 0.10 * 关系相关`，取 top-K（默认 8 条），同时受提示词字符预算约束。

### 4.3 人格演化（可选功能）

- 初始只需一份非常简短的人设（甚至留空使用默认"自然、真诚"基线）。
- 性格向量：`warmth/curiosity/humor/empathy/assertiveness/honesty/playfulness/energy`，初始 0.5。
- 态度向量（每个联系人）：`affinity/trust/familiarity/patience` + 阶段立场 + 自然语言叙述。
- 反思任务输入：近期记忆 + 摘要 + 当前状态 + 互动统计；输出**有界增量**（性格单项单次 ≤0.05，态度单项 ≤0.08），并给出理由与证据。
- 保护：核心价值/安全边界为不可变锚点；familiarity 主要由互动量决定；用户可在 App 中冻结/重置/回滚。
- 这一切可关闭（"固定人格"模式），默认开启但每次反思的改动会写入演化历史，可在 UI 查看。

## 5. 工具与权限

| 工具 | 说明 | 默认权限 |
|---|---|---|
| `memory_search` | 检索长期记忆 | 允许 |
| `memory_save` | 主动写入记忆 | 允许（限频） |
| `time_now` | 当前时间/星期 | 允许 |
| `web_search` | 联网搜索（需配置搜索 API） | 关闭 |
| `note_add` / `note_list` | 个人笔记 | 关闭 |
| `persona_note` | 聊天中的自我观察，供演化参考 | 关闭 |

- 权限级别：`off` / `auto`（静默执行）；后台场景不提供 `confirm` 交互，需要确认的工具直接视为 off 并记录。
- 全局限制：每轮最多 2 次工具调用、每工具每小时限频、参数长度限制、超时。
- 审计：每次调用写入 `tool_audit`，App 工具页可查。
- 安全边界：工具不能执行任意代码/文件/系统操作；联网工具只做只读 GET；微信侧动作（发消息）只由插件执行且受触发规则/限频约束。

## 6. 数据模型（SQLite 摘要）

```
messages(id, msg_id, talker, sender, sender_name, is_self, text, create_time, event_id)
memories(id, contact_id, kind, text, importance, emotion, tags, source, confidence,
         created_at, last_access_at, access_count, expires_at)
summaries(contact_id PK, summary, topics, message_count, updated_at)
persona_state(id=1, name, self_narrative, traits_json, style, values_json,
              boundaries_json, version, updated_at)
persona_history(id, version, self_narrative, traits_json, reason, created_at)
attitudes(contact_id PK, display_name, affinity, trust, familiarity, patience,
          stance, narrative, interaction_count, updated_at)
attitude_history(id, contact_id, dims_json, reason, created_at)
tool_audit(id, request_id, tool, args, result, ok, created_at)
kv(key PK, value)
```

## 7. 安全与隐私

- LLM API Key 仅保存在 App 私有目录（SQLite/SharedPreferences），不上传第三方。
- 桥接服务器只绑定 127.0.0.1，默认要求令牌（首次启动自动生成，可在设置中关闭/重置）；仅本机应用可连接。
- 插件默认只回复白名单/被 @ 的消息；群聊默认仅 @ 时回复；支持黑白名单、静默时段、限频、会话级暂停。
- 所有记忆/人格数据可导出/清空；提供"停止自动回复"和"全局 Kill Switch"。
- 日志脱敏：不记录 API Key；消息内容默认只在本地数据库。

## 8. 已知限制

- **LSPosed + WAuxiliary 需要 root 环境**。当前目标设备为 OnePlus PJZ110 / Android 17（KernelSU + Zygisk LSPosed + 微信 8.0.65 + WAuxiliary 1.2.7），Phase A/B/C 均已在真机微信完成端到端验收；本地 JVM 仿真（harness）用于插件逻辑回归。
- WAuxiliary 官方适配微信 8.0.44~8.0.65，测试机微信为 8.0.71，插件 API 兼容性存在风险，插件做了防御式编程。
- LLM 非流式调用；超长回复会被切分。Phase B/C 起支持图片与表情包多模态：App 视觉模型（VisionConfig 双开关）先把图片/表情包识别成文字描述，再注入主模型提示词；主模型本身仍只接收文本。语音输入尚未支持。
