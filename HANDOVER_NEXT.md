# WeChatAI 交接看板（实时单页 · SSOT）

> **更新于 2026-12-17**（文档结构于 12-20 瘦身重构）。静态规范见 [AGENTS.md](AGENTS.md) 与 [docs/00-invariants.md](docs/00-invariants.md)。
> **本文件硬上限 ≤130 行**：只维护当前基线、最近 1–2 轮变更、待办与路由。

## 1. 当前基线快照

| 项目 | 当前值 |
|---|---|
| 本轮起点 | `10b320d`（`master`，dist 二进制已 gitignore） |
| App / DB / 协议 | `1.8.2`（versionCode `32`，debug）/ DB **`v4`** / 协议 **`v1`** |
| 插件 | **`1.4.12`**（构建标记 `20261217a`，9 文件源码与 APK/ZIP 一致） |
| 自动化基线 | App JVM 全量通过（新增点名工具与混合引号回归，Debug APK 仅模拟器验证）· 插件仿真 **`237/237`** · 主机 E2E **`22/22`**（12-13）· 隔离模拟器 E2E **`30/0`**（12-07） |
| APK SHA-256 | `264e5636d671a87c636cf0f20b8667fe854204f53b4aeac707567431c4d40d2f`（原证书 `a49d3249…f85aee`） |
| Plugin ZIP SHA-256 | `3772686264eac7af5a5bd1005d745922b09d74e20ef6f43b6374f3cca542844a`（`dist/WeChatAI-Plugin-1.4.12.zip`） |
| 真机回退包 | `.gradle/review-fix-1217/`（`rollback.apk` 为 12-16 版 `9a5a3c4e…`、`plugin-backup-1.4.11/`） |

## 2. 最近两轮变更摘要

1. **Gemma 3 4B Q4_K_M 交叉验证（工作区，未部署真机）**：隔离新次用户，初测短预算漏调并猜星期、回复 JSON 混用引号。点名注册工具只提供该项，未执行时明确告知，仅要时间结果时直接返回实际值。引号修复仅恢复文本，Android 原样回放通过。最终 600 字配置 12 条及 8000 字对照 1 条，连续计算 2→1→5，身份挑战 4 条兜底，两组时间调用均有审计，禁用时间和笔记均无执行。Debug 构建、JVM 全量通过。
2. **600 字预算（`10b320d`，未部署真机）**：隔离模拟器新次用户，Qwen3-4B 照抄占位工具名导致 unknown_tool，连续追问复读。精简提示词要求回答最新消息，工具清单与调用协议同进同出；清单缺失时阻止执行并要求直接回复。补两处非主人称呼保护。修复后 4 轮共 24 条无误调，最终 6 条含称呼、连续计算和闲聊复测通过，App JVM 和 Debug 构建通过。
   - **非主人边界（`5b28beb`，未部署真机）**：Android 14 新次用户空库，Qwen3-4B Q4_K_M 本地真实推理，默认/含主人称呼人设/600 字预算，私聊和群聊。初测 15 条中 7 条误称主人。回复分段后、入库和返回前检查常见中文称呼及身份认领，保留绑定私聊；复测 15 条未见误认，其中 4 条兜底。仅覆盖所测语料和模型。
   - **简介 UI 实测（未部署真机）**：Android 14 隔离模拟器新次用户，虚构一人两群。联系人、群简介添加、编辑、取消、清空确认及重填通过；核对个人重填仅私聊、指定群与全群授权、群简介按群独立存储。修复授权按钮截断，320 dp 默认及 200% 字号复测，Debug 构建及 JVM 全量重跑通过。
   - **暮光 UI（未部署真机）**：Android 14 隔离模拟器新次用户，320×640 dp 默认/200% 字号，记忆双排筛选可滑至末项。320×480 dp、200% 下修复设置清空弹窗正文截断，已验证滚至末行及取消；关于页改读构建版本。离线构建和 JVM 全量通过。§1 哈希仍指上次真机部署。
   - **简介复核（`9d3b80b`，未部署真机）**：统一留空确认，编辑提示可见范围，清空撤销群授权，重填默认私聊；加强无关系档案时的非主人约束。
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
