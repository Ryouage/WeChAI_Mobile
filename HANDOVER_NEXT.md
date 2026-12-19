# WeChatAI 交接看板（实时单页 · SSOT）

> **更新于 2026-12-17**（文档结构于 12-20 瘦身重构）。静态规范见 [AGENTS.md](AGENTS.md) 与 [docs/00-invariants.md](docs/00-invariants.md)。
> **本文件硬上限 ≤130 行**：只维护当前基线、最近 1–2 轮变更、待办与路由。

## 1. 当前基线快照

| 项目 | 当前值 |
|---|---|
| 基线提交 | `461fe41`（`master`，dist 二进制已 gitignore） |
| App / DB / 协议 | `1.8.2`（versionCode `32`，debug）/ DB **`v4`** / 协议 **`v1`** |
| 插件 | **`1.4.12`**（构建标记 `20261217a`，9 文件源码与 APK/ZIP 一致） |
| 自动化基线 | App JVM **`515/515`**（48 suites）· 插件仿真 **`237/237`** · 主机 E2E **`22/22`**（12-13）· 隔离模拟器 E2E **`30/0`**（12-07） |
| APK SHA-256 | `264e5636d671a87c636cf0f20b8667fe854204f53b4aeac707567431c4d40d2f`（原证书 `a49d3249…f85aee`） |
| Plugin ZIP SHA-256 | `3772686264eac7af5a5bd1005d745922b09d74e20ef6f43b6374f3cca542844a`（`dist/WeChatAI-Plugin-1.4.12.zip`） |
| 真机回退包 | `.gradle/review-fix-1217/`（`rollback.apk` 为 12-16 版 `9a5a3c4e…`、`plugin-backup-1.4.11/`） |

## 2. 最近两轮变更摘要

1. **12-17 代码审查（`d444658`）全量 24 项修复与真机覆盖安装**（详见 [2026-12 验收归档 §18.45](docs/archive/testing/2026-12-acceptance.md#1845-12-17-代码审查d44465824-项全量修复回归验证与真机部署验收)，原报告在本机 `reports/code-review-20261217.md`）：
   - **账号配对与隔离**：新增 `AccountPairing`（空库自动绑定、旧库返回 `LEGACY_UNBOUND` 需在「连接详情 → 确认绑定当前账号」或 `POST /v1/debug/pair` 确认），缺号/切号/旧代次一律拒绝；去重、通讯录、群展示名、别名与 C3 媒体按账号分区。
   - **桥接与端点安全**：所有桥接路由强制 `X-WCAI-Token`；插件仅允许 `127.0.0.1`/`::1` 与 `1..65535` 端口；App 远端强制 HTTPS；`SettingsRedaction` 白名单脱敏；`/ai test` 改走 `sendText`；链接卡片改 DOM 严格解析。
   - **记忆/提示词/竞态**：个人简介可见性分级（默认 `private`）；不可信字段包裹 `<data>`；禁写会话统一阻断 `memory_save`/`note_add`/`persona_note`/巩固且 fail-closed；巩固改用单调 `_id` 游标与 `member_clear_gen_` 守卫。
   - **部署结果**：PJZ110 已原签名覆盖安装，分身 `user 999` 升级插件 `1.4.12` 并确认绑定原账号（`account_mismatch=false`），核心数据 `0` 丢失（`161/20/1/4/4`）；`user 0` 升级至 DB v4 并保持停用。
2. **12-16 L1/L2 确定主语与初始人设省略默认名**（已并入上述 `1.8.2` 包）：
   - L1/L2 明确联系人与群成员主语、笔记归一化、私聊别名映射（[归档 §18.44](docs/archive/testing/2026-12-acceptance.md#1844-12-16-l1l2-确定主语笔记归一化与私聊别名映射源码基线)）。
   - 配置初始人设非空时省略默认名「小满」，保留非主人边界（[归档 §18.43](docs/archive/testing/2026-12-acceptance.md#1843-12-16-初始人设省略默认名小满修复与真机覆盖安装)）。
   - 更早历史（12-10 ~ 12-15）：[history-2026-12-mid.md](docs/handover/history-2026-12-mid.md) · （11-25 ~ 12-10）：[history-2026-11-to-12.md](docs/handover/history-2026-11-to-12.md)。

## 3. 当前待办与恢复条件

- **待按需复核**：12-15 联系人/群独立简介 UI 交互，以及普通联系人未补简介时的非主人边界真实对话。
- **待复核 UI**：隔离模拟器检查暮光深色 UI 窄屏、大字体、横向筛选与弹窗（[归档 §18.38](docs/archive/testing/2026-12-acceptance.md#1838-12-14-暮光深色界面重构)）。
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
