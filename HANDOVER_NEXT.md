# WeChatAI 交接看板（实时单页 · SSOT）

> **更新于 2026-12-17**（文档结构于 12-20 瘦身重构）。静态规范见 [AGENTS.md](AGENTS.md) 与 [docs/00-invariants.md](docs/00-invariants.md)。
> **本文件硬上限 ≤130 行**：只维护当前基线、最近 1–2 轮变更、待办与路由。

## 1. 当前基线快照

| 项目 | 当前值 |
|---|---|
| 本轮起点 | `db1d089`（`master`，dist 二进制已 gitignore） |
| App / DB / 协议 | `1.8.2`（versionCode `32`，debug）/ DB **`v4`** / 协议 **`v1`** |
| 插件 | **`1.4.12`**（构建标记 `20261217a`，9 文件源码与 APK/ZIP 一致） |
| 自动化基线 | App JVM 全量通过（新增口语化、撤回与误触发回归，Debug APK 仅模拟器验证）· 插件仿真 **`237/237`** · 主机 E2E **`22/22`**（12-13）· 隔离模拟器 E2E **`30/0`**（12-07） |
| APK SHA-256 | `264e5636d671a87c636cf0f20b8667fe854204f53b4aeac707567431c4d40d2f`（原证书 `a49d3249…f85aee`） |
| Plugin ZIP SHA-256 | `3772686264eac7af5a5bd1005d745922b09d74e20ef6f43b6374f3cca542844a`（`dist/WeChatAI-Plugin-1.4.12.zip`） |
| 真机回退包 | `.gradle/review-fix-1217/`（`rollback.apk` 为 12-16 版 `9a5a3c4e…`、`plugin-backup-1.4.11/`） |

## 2. 最近两轮变更摘要

1. **口语化工具（工作区，未部署真机）**：全新模拟器次用户，Qwen3-4B 与 Gemma 3 4B，配置 600 字。修复同句撤回误写、无上下文追加、否定句虚假确认与会议时间猜测。连续追问依据本地同发言者操作，支持上一条查询。扩展轮各 31 条，核对各 4 条预期笔记；发现 Gemma 转述时口头误认写入，追加引用保护。最终专项各 9 条，未误调，各仅保存预期 2 条。Gemma 未指定翻译语言时偶尔仅释义。Debug 构建、JVM 全量通过。
2. **自然语言工具（`db1d089`，未部署真机）**：隔离次用户，Qwen3-4B 与 Gemma 3 4B 在 600 字配置下初测均有未写入却称保存的问题。明确的查时间、笔记读写与追问采用单工具提示，校验模型选择与权限，按执行结果回复。扩展复测各 18 条、各 10 次成功调用，核对 SQLite 每模型仅 3 条授权笔记，禁写、撤权、否定句与会话隔离通过。Debug 构建与 JVM 全量通过。仅覆盖常见中文表达。
   - 前期模拟器及短预算修复见 [12 月交接历史](docs/handover/history-2026-12.md)。
   - 上次真机基线见 [12-17 安全与隔离修复验收 §18.45](docs/archive/testing/2026-12-acceptance.md#1845-12-17-代码审查d44465824-项全量修复回归验证与真机部署验收)。
   - 更早历史（12-10 ~ 12-15）：[history-2026-12-mid.md](docs/handover/history-2026-12-mid.md) · （11-25 ~ 12-10）：[history-2026-11-to-12.md](docs/handover/history-2026-11-to-12.md)。

## 3. 当前待办与恢复条件

- **待复核**：小模型仍可能生成越界原文，回复规则可能误判或漏判，已测 Qwen3 与 Gemma 3，其他模型未验证。
- **候选方向**：① DeepSeek `/v1/tools/search` 独立搜索接口（目前优先用原生 `deepseek_web_search`/`deepseek_read_url`）；② 文件文本提取；③ 后台存活长间隔真机复看与联系人列表首帧耗时；④ 分身自动 ASR 日常启用。
- **暂缓 / 排除**：真实账号切换与 OEM 云备份迁移（缺双账号/独立设备环境，见 [归档 §0.0-32](docs/handover/history-2026-11-to-12.md#32-12-10-账号切换与-oem-迁移暂缓验收)）；C2 原图路线暂停；P1-R1 排除；release 打包暂缓。

## 4. 真机现场与操作硬约束

- **目标设备**：OnePlus PJZ110（ADB `8d70e509`，Android 17 / KernelSU + Zygisk LSPosed / 微信 8.0.65 / WAuxiliary 1.2.7）。
- **双用户保护**：机主 **`user 0`** 保持 App 自动回复暂停、插件 `1.4.3` 停用（DB v4 空表）；分身 **`user 999`** 保持插件 `1.4.12`、自动回复启用、**自动 ASR 关闭**。保留 ColorOS 自启动与「完全允许后台行为」设置。
- **绝对禁止**：现有手机禁止 `connectedDebugAndroidTest`、卸载 App、清空数据或整体替换设置的 E2E。设备 E2E 仅在隔离模拟器的全新次用户执行。
- **审批门禁**：操作手机界面、发消息、录音、更新真机插件、上传新语音样本或将转写交主模型前，必须先获用户同意。详见 [归档 §0.0-9](docs/handover/history-2026-11-to-12.md#9-接续范围与保留现场)。

## 5. 按任务按需读取路由

| 任务领域 | 先读文档 | 源码入口 / 备注 |
|---|---|---|
| 架构与模块定位 | [01-architecture.md](docs/01-architecture.md#3-模块划分) | App: `app/src/main/java/com/wechatai/app/` |
| 桥接协议 / 通讯录 / 心跳 | [02-bridge-protocol.md](docs/02-bridge-protocol.md) | `BridgeController.kt`、`plugin/WeChatAI/src/Bridge.java` |
| 安装 / 分身部署 / 在线状态 | [03-installation.md](docs/03-installation.md) | 改插件必按 [00-invariants.md §1](docs/00-invariants.md#1-插件侧wauxiliary--beanshell) |
| 记忆 / 人格 / 特殊关系 / 提示词 | [04-memory-persona.md](docs/04-memory-persona.md) | `AgentEngine.kt`、`PromptBuilder.kt`、`Consolidator.kt` |
| 安全 / 工具权限 / 脱敏 / SSRF | [05-tools-security.md](docs/05-tools-security.md) | `SettingsRedaction.kt`、`Tools.kt`、`MediaFetcher.kt` |
| 测试命令 / 模拟器 E2E / 排查 | [06-testing.md](docs/06-testing.md) | 历史验收查 `docs/archive/testing/` |
| 已知限制与风险 | [07-limitations.md](docs/07-limitations.md) | 含后台存活、C4 缓存/成本边界 |
| 完整只读代码审查 | [code-review.md](docs/prompts/code-review.md) | 产出仅写 `reports/code-review-<YYYYMMDD>.md` |

## 6. 交接更新规则（防复胖）

1. 完成任务后**原地刷新** §1 基线与 §2 摘要；不要在末尾无限追加章节。
2. §2 超过 2 轮时，将较早条目迁入 `docs/handover/history-YYYY-MM.md`；本文件保持 **≤130 行**。
3. 新真机验收记录按月追加至 `docs/archive/testing/YYYY-MM-acceptance.md`，不在 `docs/06-testing.md` 堆流水账。
4. 不在 `docs/01~07` 或 `docs/prompts/` 中重复抄写易变的测试计数与当前版本号，统一指向本文件。
