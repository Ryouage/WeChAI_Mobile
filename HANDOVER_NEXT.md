# WeChatAI 交接文档（App 1.8.2 / 插件 1.4.12）

**更新于 2026-12-17。** 新会话先读本页和 [§9 启动清单](#9-新会话启动检查清单)，再按任务查看相关验收记录。完整代码审查走 §10。

## 下一会话从这里继续 · 12-17 代码审查全量修复（24 项 P0–P3）已完成真机覆盖安装、插件 1.4.12 升级与 `dist/` 同步

- **12-17 审查修复、真机部署与配对闭环（针对 `d444658` 的 [审查报告](reports/code-review-20261217.md)，App 1.8.2 原签名 + 插件 `1.4.12` / `20261217a`，详见 [测试 §18.45](docs/06-testing.md#1845-12-17-代码审查d44465824-项全量修复回归验证与真机部署验收)）：**
  1. **账号固定配对与全链路隔离（#01–#04, #19, #24）**：新增 [AccountPairing](app/src/main/java/com/wechatai/app/core/bridge/AccountPairing.kt)，空库首次接入 `login_wxid` 自动绑定，已有旧库未配对返回 `LEGACY_UNBOUND` 并需在首页「连接详情 → 确认绑定当前账号」或 `POST /v1/debug/pair` 确认绑定，缺账号/切号/旧 `login_generation` 一律拒绝；事件去重、通讯录归属（点查 `findContact` + 批次归属校验）、群成员展示名（退化确定性 `"成员<6hex>"` 且防历史/入站私密备注泄露）、先群后私别名隔离及 C3 重发媒体（`CachedMedia.ownerWxid` + `MediaOwner.scoped`）全部按账号分区；插件 [Bridge.java](plugin/WeChatAI/src/Bridge.java) 与 [Service.java](plugin/WeChatAI/src/Service.java) 在入队、语音转码、HTTP 投递与多段发送间实时校验会话与代次。
  2. **桥接、端点与日志安全（#09, #15–#17, #22, #23）**：App 所有桥接路由强制 `X-WCAI-Token` 鉴权（禁止关闭或空令牌）；插件 [Http.java](plugin/WeChatAI/src/Http.java) / [Config.java](plugin/WeChatAI/src/Config.java) 仅允许数值回环（`127.0.0.1` / `::1`）与 `1..65535` 端口；App 所有远端 LLM/视觉/ASR/搜索/模型列表强制 HTTPS（仅 `127.0.0.1`/`localhost`/`::1` 允许 HTTP）；[SettingsRedaction](app/src/main/java/com/wechatai/app/core/config/SettingsRedaction.kt) 改为白名单构造并清洗 URL 凭据/查询/秘钥路径段，上游报错固定安全类别白名单；插件 `/ai test` 改为 `sendText` 回复（后台 0 `toast()`），链接卡片改为 DOM 严格解析。
  3. **提示词、记忆权限、巩固与竞态（#05–#08, #10–#14, #18, #20, #21, §6）**：个人简介新增可见性分级（默认仅私聊 `private`，可选 `selected_groups` / `all_groups`），不可信字段统一包裹 `<data>` 标签，紧凑预算守住身份/非主人边界与联动禁网；会话关闭记忆时统一阻断 `memory_save`/`note_add`/`persona_note` 且读取异常 fail-closed、`persona_note` 明确为仅限当前会话（不进全局 `reflect()`）；巩固改用每阶段单调 `_id` 游标与编号对话行、`member_clear_gen_` 竞态守卫、SQLite 幂等列探测及 `ContactDetailCoordinator` 乱序防覆盖。
  4. **真机与交付物同步**：App JVM **515/515**（48 suites，0 失败 0 跳过）、插件仿真 **237/237**（0 失败），`:app:assembleDebug` 与 `:app:compileDebugAndroidTestKotlin` 通过。PJZ110（`8d70e509`）已原签名覆盖安装（APK SHA-256 `264e5636d671a87c636cf0f20b8667fe854204f53b4aeac707567431c4d40d2f`，原证书 `a49d3249…f85aee`）并升级分身插件至 **1.4.12 / `20261217a`**，`dist/` 已同步同款 APK 与 `WeChatAI-Plugin-1.4.12.zip`（SHA-256 `3772686264eac7af5a5bd1005d745922b09d74e20ef6f43b6374f3cca542844a`），9 个内置文件逐字节一致；分身 user 999 已确认绑定原唯一历史账号（`account_mismatch=false`），核心数据 `0` 丢失，机主 user 0 保持停止与数据未动。

**12-16（L1/L2 确定主语、笔记归一化、群聊摘要/往事标题区分与私聊别名映射）已一并包含在上述 `1.8.2` 真机交付与 `dist/` 中（详见[测试 §18.44](docs/06-testing.md#1844-12-16-l1l2-确定主语笔记归一化与私聊别名映射源码基线)）。**

- **12-16（历史交付）初始人设省略默认名「小满」修复已验收（[测试 §18.43](docs/06-testing.md#1843-12-16-初始人设省略默认名小满修复与真机覆盖安装)）。** 当 `persona.activePrompt(config.basePersona)` 非空时，[PromptBuilder](app/src/main/java/com/wechatai/app/core/agent/PromptBuilder.kt) 开头改为中性身份句（不再注入 `你叫「小满」`），保留普通联系人非主人边界。该轮包与回退保留于 `.gradle/review-fix-1217/rollback.apk` 与 `.gradle/persona-name-1216/`。

- **12-15 稳定基线已交付与验收（App JVM 475/475、插件仿真 216/216，详见[测试 §18.42](docs/06-testing.md#1842-12-15-deepseek-原生联网读链接微信链接卡片与真机稳定性验收)）**：
  1. **DeepSeek 原生联网与读链接**：[Config](app/src/main/java/com/wechatai/app/core/config/Config.kt)、[ModelProfiles](app/src/main/java/com/wechatai/app/core/config/ModelProfiles.kt)、[Llm](app/src/main/java/com/wechatai/app/core/llm/Llm.kt)、[PromptBuilder](app/src/main/java/com/wechatai/app/core/agent/PromptBuilder.kt)、[ReplySanitizer](app/src/main/java/com/wechatai/app/core/agent/ReplySanitizer.kt) 及模型编辑页新增独立 `webSearch`（`deepseek_web_search`）与 `readUrl`（`deepseek_read_url`）开关（默认关、视觉/ASR/记忆巩固不注入），保留本地 `web_search` 供非 DeepSeek 模型使用，暂未接入独立 `/v1/tools/search` 接口。真机实测确认触发服务端联网工具调用。
  2. **微信链接卡片解析与插件稳定性（`1.4.9 → 1.4.11` / `20261215b`，1.4.12 进一步加固）**：[Service.java](plugin/WeChatAI/src/Service.java) 与 [Bridge.java](plugin/WeChatAI/src/Bridge.java) 解析微信 `isLink()` 及网页类 `isApp()`，并移除自动错误路径中的后台 `notify()`/`toast()`（命令如 `/ai test` 改走 `sendText` 回复），在 worker 挂载 `UncaughtExceptionHandler`。
  3. **脱敏错误日志、429/5xx 重试与首条 `assistant` 400 修复**：`UrlConnectionTransport` 有界读取非 2xx `errorStream`（≤4KB）并提取脱敏类别/错误码（不回显原始 `error.message` 或密钥）；`AgentEngine` 对主模型瞬时 `429`/`5xx` 做预算/暂停感知的单次重试并写 `WARN` 日志；同步修复 `OpenAiCompatibleClient` 历史窗口首条 `assistant` 触发 DeepSeek `HTTP 400 invalid_request_error`（「发两条才回一条」）及落库时间戳偶发早于入站时间的问题，用户真机连续对话确认通过。
  4. **前置 12-15 联系人独立简介与普通联系人非主人边界**：已在 `1.8.2` 中合并交付，UI 交互与普通联系人非主人真实对话仍待按需抽空复核。

- **12-14 上一轮完整通过项**（去标识化证据在 `.gradle/live-group-check/result.txt` 及各阶段 `post*_base.json`）：
  1. **群 A（`7316` 主账号、`8427` 非好友）**：均确认收到 1 条回复，群 A 独立建档，主账号沿用原档案且分数未变，非好友独立新建普通档案（15%/20%/0%/50%/0%）。
  2. **跨群共享（`9538` 群 B）**：同一非好友在群 B 收到 1 条回复（同 `event_id`），群档案 1 → 2，个人档案保持 3 份不变，`updated_at`/`interaction_count`/五维分数/`special_state` 与事前基线逐字段一致。
  3. **非好友转好友继承**：互加好友并手动通讯录同步后，`contacts` 3 → 4，同一 ID 的 `attitudes` 仍为 1 份且五维分数、`updated_at` 等完全未重置。
  4. **私聊闭环与三方隔离（`1649`）**：经用户同意临时放行白名单并同步插件后，私聊收到 1 条回复（同 `event_id`），命中既有个人档案（分数/时间戳未重置，`last_private_owner` 由空变为非空）；`7316`/`8427`/`9538`/`1649` 在其他会话的消息、记忆、摘要中全部为 `0/0/0`。测后已立即恢复白名单为 1 人（`settings_json` SHA-256 与放行前完全一致），并复核插件 `config.prop` 同步恢复为 1 人。
- **后续可选推进**：见下方「待办与恢复条件」（如隔离模拟器复核暮光 UI 窄屏/大字体、或按需推进其他功能）。

**当前状态**

- **12-17 代码审查（`d444658`）24 项全量修复已原签名覆盖安装 PJZ110 并同步 `dist/`。** App 1.8.2（32）、DB v4（user 999 已确认绑定，user 0 已升级 v4 且停用保空表）、插件 **1.4.12**（`20261217a`）。JVM **515/515**（48 suites，0 失败 0 跳过）、插件仿真 **237/237**（0 失败），`:app:assembleDebug` 与 `:app:compileDebugAndroidTestKotlin` 通过；真机 APK 与 `dist/WeChatAI-App-1.8.2-debug.apk` SHA-256 均为 `264e5636d671a87c636cf0f20b8667fe854204f53b4aeac707567431c4d40d2f`，原签名证书 SHA-256 `a49d3249df5d979b5503835c5ba77df887a0f5a252a7a96acd87837740f85aee`，分身插件与 `dist/WeChatAI-Plugin-1.4.12.zip`（SHA-256 `3772686264eac7af5a5bd1005d745922b09d74e20ef6f43b6374f3cca542844a`）源码 9 文件逐字节一致；安装前后双用户设置哈希、user 999 业务表行数与内容哈希（161/20/1/4/4）、机主微信主/push PID、分身 `config.prop` 配置键一致，user 0 停止、user 999 已配对且引擎 `ready`，本轮证据与回退包（`rollback.apk` 为 12-16 版 `9a5a3c4e…`、`plugin-backup-1.4.11/` 为插件 1.4.11 备份）保存在 `.gradle/review-fix-1217/`。

- **12-16 L1/L2 确定主语、笔记归一化与私聊别名映射（已合入 12-17 真机包与 `dist/`）。** App JVM **491** 项全通过（43 suites，0 失败 0 跳过）。

- **12-16 初始人设省略默认名「小满」修复已原签名覆盖安装 PJZ110 并同步 `dist/`。** App 1.8.2（32）、DB v4（user 999）/ DB v3（user 0 停用未迁移）、插件 **1.4.11**（`20261215b`）。JVM **477** 项全通过（42 suites，0 失败 0 跳过），`:app:assembleDebug` 通过；真机 APK 与 `dist/WeChatAI-App-1.8.2-debug.apk` SHA-256 均为 `9a5a3c4ebef444ceb87c9fd9dda1f0399433d18bdda0bedad716fc628f4ee75e`，原签名证书 SHA-256 `a49d3249df5d979b5503835c5ba77df887a0f5a252a7a96acd87837740f85aee`，分身插件与 `dist/WeChatAI-Plugin-1.4.11.zip`（SHA-256 `122acd9d48de271c8831ce55b910bc0ca103670b8582ed30bd7a2edadd0b4280`）源码 9 文件逐字节一致；安装前后双用户设置哈希、数据库表行数与内容哈希、微信 PID、分身插件 `config.prop` 一致，user 0 停止，user 999 引擎 `ready`，本轮证据与回退包（`rollback.apk` 为 12-15 版 `144de69f…`）保存在 `.gradle/persona-name-1216/`。

- **12-15 原生联网/读链接、微信链接卡片与真机稳定性修复已原签名覆盖安装 PJZ110 并验收通过。** App 1.8.2（32）、DB v4（user 999）/ DB v3（user 0 停用未迁移）、插件 **1.4.11**（`20261215b`）。JVM **475** 项全通过，插件仿真 **216** 项全通过，`assembleDebug` 与 `compileDebugAndroidTestKotlin` 编译通过；真机 APK 与 `dist/WeChatAI-App-1.8.2-debug.apk` SHA-256 均为 `144de69fd031b4a63c1bf2a6cfff9b42b12268485db4f4b49d1d94a99b4526a9`，分身与 `dist/WeChatAI-Plugin-1.4.11.zip`（SHA-256 `122acd9d48de271c8831ce55b910bc0ca103670b8582ed30bd7a2edadd0b4280`）源码 9 文件逐字节一致，本轮证据与回退包保存在 `.gradle/native-web-1215/`、`.gradle/plugin-link-1215/`、`.gradle/llm-retry-1215/`、`.gradle/plugin-1411-1215/`、`.gradle/history-order-1215/`。user 0 保持停止（DB v3），user 999 引擎 `ready` 且启用 `DeepSeek_Flash` 原生联网/读链接。

- **12-15（前序提交）联系人独立简介与普通联系人非主人边界已合并至当前 `1.8.2` 包（待抽空复核 UI 与普通联系人对话）。** 支持「联系人简介 / 群简介」独立编辑（`kv` 表 `contact_bio_<id>`，上限 800 字，巩固不覆盖）及普通联系人显式非主人边界；安装前后校验通过，该功能真实 UI 交互与普通联系人对话仍待按需抽空复核。

- **12-14 群聊个人关系版已原签名覆盖安装 PJZ110 并完成全链路真机验收**。App 1.8.2、DB v4、插件 1.4.9 不变。用户要求保留数据、不重启微信。两边微信 PID 未变，双用户设置、数据库各 10 张业务及系统表原有行摘要及分身插件配置摘要均一致，机主服务保持停止，分身引擎 ready。JVM 446 项通过，Android 测试源码已编译。APK SHA-256 为 `40a73f92116584d3a42592fe0435782569a4bda08c8873fd5fca53d33a3dd910`，交付包、回退 APK 和校验摘要在 `.gradle/group-relationships/`。详见[个人关系与群聊隔离](docs/04-memory-persona.md#个人关系与群聊隔离)与[真机验收 §18.41](docs/06-testing.md#1841-12-14-跨群个人关系非好友转好友继承与私聊闭环真机验收)。群 A（`7316` 主账号、`8427` 非好友）、群 B 跨群共享（`9538`）、非好友转好友通讯录同步继承（`contacts` 3 → 4）以及临时放行白名单后的私聊闭环（`1649`）均已真机验收通过，三方隔离 `0/0/0`，测后白名单已恢复为仅主账号 1 人并复核 App 与插件 `config.prop` 一致。去标识化结果见 `.gradle/live-group-check/result.txt`。用户确认保留原联动，仅允许记忆写入的会话推动关系演化，真机全局 memory_save 关闭，分身已有特殊绑定。

- **12-14 手动通讯录同步已原签名覆盖安装并在 PJZ110 分身验收**。App 1.8.2，分身插件 1.4.9（20261214a），机主插件未动。记忆 → 联系人 → 从当前通讯录同步。分身微信重启后自动同步 3 人 1 批 82 ms，用户点击按钮后第二轮 3 人 1 批 58 ms。机主微信进程未变，双用户 App 设置一致，插件逐文件更新保留 config.prop，重载后同步时间更新。JVM 441、仿真 211 通过。最新版签名 APK、插件 ZIP、日志与回退副本见 `.gradle/manual-contacts/`，dist 仍为旧版。详见[手动同步协议](docs/02-bridge-protocol.md#手动同步插件-149-起)。

- **12-14 特殊关系联系人筛选修复版已原签名覆盖安装 PJZ110**。APK SHA-256 为 `efade48f67999512e82a9912a5301be22e4744536c9183639cdd9181598ad354`，证据和回退包见 `.gradle/relations-picker/`。清除后重新私聊建立的当前账号档案可在通讯录同步前选择和保存。JVM 438 项通过，双用户设置、数据库表数据与分身插件配置摘要一致，只有分身服务运行，引擎 ready。19:57:40 档案匹配当前唯一白名单且符合候选条件，未操作界面或绑定。dist 未更新。

- **12-14 特殊关系保护已原签名覆盖安装 PJZ110**。[关系设置说明](docs/04-memory-persona.md#特殊关系db-v4)。App 1.8.2，插件未改。JVM 436 项通过，debug APK 构建和 Android 测试源码编译通过。真机 APK SHA-256 为 `cb1b0baebb34b952509b656cd0241545d6cf3215aa5eaf146f4e1e60e28d9608`，原签名包、回退包和校验摘要在 `.gradle/relations-1214/`，dist 仍为上一版细滑条包。安装前后双用户设置摘要、分身插件配置摘要、各库 10 张非 sqlite_ 前缀表原有列数据摘要一致。分身自动迁移 DB v4，19:56:16 收到自然心跳、引擎 ready，机主后台服务保持停止，DB v3 待下次打开时迁移。默认未绑定，未操作手机界面或发送消息。

- **12-14 细滑条版已同签名覆盖安装到 PJZ110。** 性格、演化设置和 Temperature 共用 4dp 轨道、14dp 滑块，无刻度点。JVM 432 项通过。真机 APK 与 `dist/WeChatAI-App-1.8.2-debug.apk` 已逐字节核对，SHA-256 均为 `9276928ab0ebf2694124f55f16f3b152a73df61f73353149f74839708adff9f9`。双用户设置摘要、数据库标识和大小、分身插件配置摘要安装前后一致。17:56:04 分身恢复通信，引擎 ready。本次同步未重新构建或安装，未操作手机界面。

- **12-14 人格页紧凑版已同签名覆盖安装到 PJZ110。** 八项滑块合并到一张卡片并隐藏刻度点，保存按钮移至人格状态右上角。JVM 432 项通过。设备 APK SHA-256 为 `e3d5f5335747d54e18448f373678366be5629c15cb4218af5d3f9f31c1760b3c`，与新包相同。机主与分身设置摘要、数据库标识和大小、分身插件配置摘要安装前后一致。该轮仅部署，未操作人格页。

- **12-14 初始人格设置已在真机分身验收。** App 同版本、原签名覆盖。模型提取、滑块调整、保存锁定、重置解锁均已验证。结束时分身为待保存状态，保留虚构提示词草稿，保存前不参与回复。JVM 432、主机 E2E 22 通过。安装包及回退包位于 `.gradle/persona-1214/`。见[测试 §18.40](docs/06-testing.md#1840-12-14-初始人格编辑锁定和重置真机验收)。

- **12-14 真机已用原签名覆盖安装暮光深色 UI，保留计时诊断。** JVM 429 项通过，分身首页和记忆页已查看。14:55:00 收到自然心跳，首页从「等待连接」更新为「在线」，分身引擎就绪。本轮未发送真实消息。机主与分身设置、数据库标识和大小及分身插件配置安装前后一致。`dist/` 已同步真机原签名 APK 和含分段计时的插件 ZIP，版本号不变。见[测试 §18.39](docs/06-testing.md#1839-12-14-暮光真机覆盖安装)。

- **12-13 计时诊断基线。** App 和分身插件沿用 1.8.2 / 1.4.8 版本号，诊断 APK 和回退文件保存在本机证据目录。两条私聊的三层请求 ID 均一致，插件分段耗时合计 1.767 和 1.780 秒。实时采样已按用户要求收尾。遇到慢回复时，在重启 App 前按同一请求 ID 收集日志。见[计时部署与验收 §18.37](docs/06-testing.md#1837-12-13-回复分段计时真机验收)。

- **12-13 源码已修复 12-12 审查的 3 项 P2 和 5 项 P3，已交付。** 复核基线为 `71c8ecd`，原报告在本机 `reports/code-review-20261212-71c8ecd.md`。同步首批改用心跳代次，完整保护需要 App 和插件同时更新。其余包括账号归属校验、批内去重、局部刷新、批量读取记忆开关、空白搜索、独立写入线程和失败退避。见[协议 §4.1](docs/02-bridge-protocol.md#41-post-v1contacts可选)和[测试 §18.35](docs/06-testing.md#1835-12-13-通讯录审查修复)。

- 交付为 App **1.8.2**（versionCode 32，协议 v1，DB v3）和插件 **1.4.8**（`20261213a`）。12-13 原签名覆盖安装，分身插件已更新，机主插件未改。两端桥接已恢复。分身首次同步 3 人，1 批 70 ms。用户确认实际私聊延迟后收到回复，App 处理 15.625 秒，尚未细分模型等待与本地处理时间。见[真机验收 §18.36](docs/06-testing.md#1836-12-13-真机覆盖安装与分身插件更新)及[交付包校验](docs/03-installation.md#21-交付物与-sha256-校验)。
- **12-12 插件在线状态已更新。** App 依据有效心跳、成功解析的桥接消息和已写入的通讯录批次判断最近通信。真机首次心跳前收到消息后，首页、插件页和通知均显示「在线」，用户确认回复正确。拔线复测期间收到自然心跳，未触发 15 分钟阈值。见[测试报告 §18.34](docs/06-testing.md#1834-12-12-插件在线状态与真机覆盖安装)。
- **12-13 源码回归。** JVM 424、插件仿真 207、主机 E2E 22、隔离设备 E2E 30 项均通过。Android 14 KVM 默认时限下 34 项通过、0 失败、2 项缺夹具跳过。真机验收单列在 §18.36。
- **上一版回归基线。** 12-12 App JVM **416 项**、主机 E2E **22 项**通过，Android 14 模拟器集成测试 **29 项通过、2 项跳过**。12-12 审查另报插件仿真 **199 项**及 Android **31 项**通过，后者有两项取决于外部夹具。[隔离模拟器 E2E 30/0](docs/06-testing.md#1829-12-07-待办全量收口dist-刷新--p2-b-停读真机复现--设备-e2e-新合同--语音夹具)沿用 12-07 记录。
- **12-12 分身后台恢复验收通过。** 用户开启 ColorOS 的 WeChatAI 自启动后，重启手机并首次解锁，分身自动上线。分三组结束进程，系统自动恢复 **10/10**，最长耗时 64.153 秒。另测首条真实私聊文本唤醒已退出的 App，用户确认立即收到回复。沿用现有前台服务和插件唤醒机制，未改代码或交付包。详见 [测试报告 §18.32](docs/06-testing.md#1832-12-12-分身后台恢复与真实消息冷启动)。
- **12-12 自然深度休眠下的真实消息验收通过（1 轮）。** 拔线约 67 分 43 秒，分身 App 和分身微信进程保持不变。首段深度空闲持续约 60 分钟，期间两次短暂亮屏。维护窗口结束约 116 秒后，分身在息屏、深度空闲状态下收到文本，用户确认即时收到正确回复。详见 [测试报告 §18.33](docs/06-testing.md#1833-12-12-拔线待机与深度休眠消息验收)。
- 联系人搜索和稳定排序已验收。12-10 分身隔离验收 **5/5**，正式 APK 又用现有联系人复核界面。12-08 的 DB v3 迁移与真实好友同步见 [§0.0-29](docs/handover/history-2026-11-to-12.md#29-12-08-通讯录同步真机验收-pass用户确认-dist-刷新--合并-master)。
- 分身语音复核中，两条均转写并回复，第二条数字不符。HTTP 503 占位回退通过。单条复测识别出 `6382`，回复附加了说明。原配置已恢复，见 [§0.0-31](docs/handover/history-2026-11-to-12.md#31-12-10-分身连续语音asr-503-回退与-6382-复测)。

**操作约束**

- 保持机主 user 0 的 App 自动回复暂停、插件 1.4.3 停用。分身 user 999 使用插件 **1.4.12**（`20261217a`），自动回复启用，自动 ASR 关闭。保留两个用户的 App 设置、数据库、微信数据和 `config.prop`。
- 保留 ColorOS 已开启的 WeChatAI 系统自启动和「完全允许后台行为」设置。
- 现有手机禁止 `connectedDebugAndroidTest`、卸载 App、清空数据或运行整体替换设置的 E2E。设备 E2E 用隔离模拟器的全新次用户。操作手机界面、发消息或录音时请用户配合。新语音样本发往 ASR 服务或将转写交给主模型前，须另获用户同意。详见 [§0.0-9](docs/handover/history-2026-11-to-12.md#9-接续范围与保留现场)。
- 接手先做只读检查。`resume.sh` 会尝试清除 ADB 正向和反向映射，并可能覆盖 `dist/` 交付包。需要主动重建时先看 §9 的运行说明。

**待办与恢复条件**

- **12-15 联系人独立简介与普通联系人非主人待按需复核。** 待有需要时在分身 App 与微信复核：① 添加/编辑/清空联系人及群简介、列表预览、单联系人清空后保留手写简介、与 AI 印象并行不覆盖；② 普通私聊/群聊联系人在未补充简介时默认不被认作主人、特殊关系主账号仍正常生效。
- **DeepSeek `/v1/tools/search` 独立搜索接口暂未接入。** 按用户决定当前优先使用 Chat Completions 原生工具 `deepseek_web_search`/`deepseek_read_url`，保留原有本地 `web_search` 工具供非 DeepSeek 模型扩展。
- **暮光 UI 待复核。** 在隔离模拟器检查窄屏、大字体、横向筛选和弹窗，见[§18.38](docs/06-testing.md#1838-12-14-暮光深色界面重构)。
- **后台存活后续候选。** 15、30 分钟边界已有单测。若整夜待机时自然出现足够长的通信间隔，可在真机补看「最近在线」「长时间未通信」及恢复显示。
- **真实账号切换暂缓。** 等有兼容的微信与 WAuxiliary 环境，能登录并切换两个测试账号且正常加载插件，再验证转码期间切号的隔离护栏。
- **OEM 云备份与设备迁移暂缓。** 等有独立测试设备和对应 OEM 云备份环境，或可用于迁移的源设备与目标设备，再验证真实链路。模拟器已通过备份排除哨兵测试。两项详见 [§0.0-32](docs/handover/history-2026-11-to-12.md#32-12-10-账号切换与-oem-迁移暂缓验收)。
- 联系人列表已减少查询，真机首帧耗时仍待验证。ASR 日常启用为后续候选。P1-R1 继续排除，C2 和 release 打包暂缓。

**按任务读取**

| 任务 | 先读 |
|---|---|
| 插件在线状态与心跳 | [状态说明](docs/03-installation.md#23-查看插件在线状态)、[心跳协议](docs/02-bridge-protocol.md#4-post-v1heartbeat可选)、[§18.34 回归与真机验收](docs/06-testing.md#1834-12-12-插件在线状态与真机覆盖安装)。本机报告在 `reports/plugin-presence-device-20261212.md`，证据在 `.gradle/review-user/plugin-presence-20261212/`。 |
| 后台存活、自启动或消息唤醒 | [安装与设置 §2.2](docs/03-installation.md#22-后台服务与系统自启动)、[§18.32 后台恢复与冷启动](docs/06-testing.md#1832-12-12-分身后台恢复与真实消息冷启动)、[§18.33 深度休眠](docs/06-testing.md#1833-12-12-拔线待机与深度休眠消息验收)、[已知限制 §3](docs/07-limitations.md#3-后台存活)。本机报告在 `reports/background-reliability-20261212.md`，证据在 `.gradle/review-user/bg-20261212/`。 |
| 通讯录同步、搜索和排序 | [§0.0-29 同步验收](docs/handover/history-2026-11-to-12.md#29-12-08-通讯录同步真机验收-pass用户确认-dist-刷新--合并-master)、[§0.0-30 搜索与排序验收](docs/handover/history-2026-11-to-12.md#30-12-10-通讯录搜索稳定排序与真机验收)。修改桥接接口时查 [桥接协议](docs/02-bridge-protocol.md)。 |
| 语音、账号切换或 OEM 迁移 | [§0.0-31 语音复核](docs/handover/history-2026-11-to-12.md#31-12-10-分身连续语音asr-503-回退与-6382-复测)、[§0.0-32 暂缓条件](docs/handover/history-2026-11-to-12.md#32-12-10-账号切换与-oem-迁移暂缓验收)。操作真机前读 [§0.0-9 设备约束](docs/handover/history-2026-11-to-12.md#9-接续范围与保留现场)。 |
| 图片、表情包、重发或历史媒体 | [§5 早期真机验收](docs/handover/history-2026-11-to-12.md#5-phase-bc1c3c4-真机验收证据2026-11-25--11-26--11-27)，再按需查本文 §4.4、§7 与 [测试报告](docs/06-testing.md)。 |
| 构建、部署或复跑测试 | [§9 启动清单](#9-新会话启动检查清单)、[安装与交付](docs/03-installation.md)、[测试报告](docs/06-testing.md)。本地构建命令见本文 §3。 |
| 完整代码审查 | [代码审查提示词](docs/prompts/code-review.md) 与本文 §10。 |


本机证据按需查阅。12-06 审查报告在 `reports/code-review-20261206.md`（基线 `75264a6`，P1-A/B、P2-A–E、P3-A/B 已修），更早一轮在 `reports/code-review-20261203.md`。12-07 修复证据在 `.gradle/review-user/p2bce-p3-20261207/`，通讯录开发证据和含插件回滚副本的真机证据分别在同级 `contact-sync-20261207/` 与 `contact-sync-device-20261208/`。

---

## 0.0 近期会话记录（2026-11-29 ~ 12-10）

[打开历史归档中的 §0.0（第 1–32 条）](docs/handover/history-2026-11-to-12.md#00-近期会话记录2026-11-29--12-10)。沿用原引用方式，例如 §0.0-9 对应归档第 9 条。

---

## 0. 一句话现状

Android App 与 WAuxiliary 插件通过本机回环桥接。当前交付、设备状态及待办见 [首页](#wechatai-交接文档app-182--插件-1412)。模块职责见 [架构设计 §2](docs/01-architecture.md#2-消息流)。

- 模型配置库、视觉设置与 UI 历史见 §7.1。语音转写与占位回退见 [桥接协议](docs/02-bridge-protocol.md) 和 [归档 §0.0-31](docs/handover/history-2026-11-to-12.md#31-12-10-分身连续语音asr-503-回退与-6382-复测)。
- 11-29 的分身适配与当前消息去重是历史修复，见 [归档 §0.0-1](docs/handover/history-2026-11-to-12.md#1-应用分身多用户-user-999已跑通--新增能力)、[§0.0-3](docs/handover/history-2026-11-to-12.md#3-修掉只说一句却说发了两声) 及 [测试报告 §18.9](docs/06-testing.md#189-多用户应用分身适配--当前消息重复问题修复2026-11-29app-181--插件-142)。当前分身部署方法见 [安装文档 §4.0](docs/03-installation.md#40-应用分身多用户部署)。
- 12-04 的旧交付和审查批次见 [归档 §0.0-6](docs/handover/history-2026-11-to-12.md#6-真机部署与-voicewav-instrumented-验证2026-12-04)。

**「重启微信」功能已撤销（2026-11-29，按用户决定；不要重复尝试）**：曾实现首页「重启微信」按钮（App 1.7.13，su 强停微信 + LAUNCHER 拉起，WeChatRestarter + 7 项单测），真机排查后确认**本设备两条路径均不可达**：① root 方案（KernelSU allow_su 授权 + sepolicy 全量放行后）：设备 SuSFS 安全设计**按调用 uid（≥10000）隐藏其他应用进程**——App 内 root 会话（uid=0 但源自 App fork）`pidof`/`/proc` 看不到微信 pid、kill 报 bad pid、`am`/`app_process` exec 被 SELinux 拒（补 sepolicy 亦不通，dmesg 无对应 AVC=拒绝在 DAC/内核 ksu 处理层）；② 普通 API `ActivityManager.killBackgroundProcesses`（KILL_BACKGROUND_PROCESSES normal 权限已声明授予）被 ColorOS 拒杀微信（微信被系统保护）。按用户确认撤销：git revert 三个 commit（代码/文档/dist，1.7.12 基线恢复 289/289）、真机降级装回 1.7.12（`adb install -r -d` 允许 debug 降级）、**设备侧 KernelSU profile 已恢复原状（allow_su=false + use_default、sepolicy 清空，App 内 su 实测已失效）**。若未来重启微信需求再现，可行方向仅剩：微信内插件自身触发（无下行命令通道）、或 root 后由外部（adb/PC）执行——不要在 App 内重试 root kill 路线。

### 0.1 交接速览

见 [首页的当前状态与操作约束](#wechatai-交接文档app-182--插件-1412)。机主与分身的端口和部署差异见 [安装文档 §4.0](docs/03-installation.md#40-应用分身多用户部署)。

---

## 1. 仓库地图与必读文件

以下路径以当前仓库根目录为准。Windows Git Bash/MSYS 中，命令若包含 Android 设备上的绝对路径，按需加 `MSYS_NO_PATHCONV=1`。

### 1.1 目录职责

文件职责和源码入口见 [架构设计 §3](docs/01-architecture.md#3-模块划分)。安装脚本、打包和交付物见 [安装文档](docs/03-installation.md)，测试工具及本机证据入口分别见 [测试报告 §6](docs/06-testing.md#6-自动化资产) 和首页。

### 1.2 必读文件（按阅读顺序）

先读首页和 §9，再按任务索引选读。改桥接先看协议，改记忆先查提示词与数据管理，改权限或媒体边界先查安全说明。具体源码入口按 [架构设计 §3](docs/01-architecture.md#3-模块划分) 定位，测试入口见 [测试报告 §6](docs/06-testing.md#6-自动化资产)。

### 1.3 App 其余文件的职责（无需全读）

按 [App 模块划分](docs/01-architecture.md#31-appkotlin) 查找包职责，从对应入口调用链开始阅读。

---

## 2. 运行架构与协议

微信插件负责触发、入队和发送，Android App 负责桥接准入、媒体处理、记忆与主模型。消息流和单 worker 的职责见 [架构设计 §2–3](docs/01-architecture.md#2-消息流)。

### 2.1 HTTP 协议（v1）

桥接监听本机回环，默认端口 18765，使用 `X-WCAI-Token`。协议保持 v1，新增字段须为可选。事件、语音、重发媒体、通讯录、鉴权与调试路由见 [桥接协议](docs/02-bridge-protocol.md)。

### 2.2 插件配置（config.prop）

插件的桥接地址和令牌保存在 `config.prop`。行为配置同步与本地选项见 [桥接协议 §2](docs/02-bridge-protocol.md#2-get-v1pluginconfig)。更新插件时保留现有 `config.prop`。

### 2.3 App 数据库与媒体缓存

当前 DB 为 v4。表结构与增量迁移见 [架构设计 §6](docs/01-architecture.md#6-数据模型sqlite-摘要)。媒体字节只在 App 私有缓存，会话归属、删除和重发指针见 [记忆与人格 §6](docs/04-memory-persona.md#6-数据管理)。

---

## 3. 环境与命令（直接复制可用）

- 本地构建、插件打包和交付 SHA-256 见 [安装文档](docs/03-installation.md)。`resume.sh` 的运行影响见 §9。
- 当前记录的设备为 OnePlus PJZ110（ADB 序列号 `8d70e509`）。App 1.8.2（versionCode 32，DB v4）装在 user 0（停用保空表）与 user 999（已确认绑定原唯一账号）。机主插件 1.4.3 停用，分身插件为 **1.4.12 / `20261217a`**，自动 ASR 关闭。真机操作先核对首页约束，验收记录见 [§18.45](docs/06-testing.md#1845-12-17-代码审查d44465824-项全量修复回归验证与真机部署验收)、[§18.43](docs/06-testing.md#1843-12-16-初始人设省略默认名小满修复与真机覆盖安装) 与 [§18.42](docs/06-testing.md#1842-12-15-deepseek-原生联网读链接微信链接卡片与真机稳定性验收)。

插件仿真、隔离 E2E、Mock 联调与诊断命令见 [测试报告 §6](docs/06-testing.md#6-自动化资产)。当前基线和设备保护约束见首页。

真机部署前先按 [安装文档 §4.0–4.1](docs/03-installation.md#40-应用分身多用户部署) 做只读检查并核对目标用户。获批更新分身时，备份后逐文件覆盖，保留 `config.prop`，重启对应用户的微信后在 `plugin.log` 核对版本、构建标记和配置同步。

调试 API 约定见 [桥接协议](docs/02-bridge-protocol.md)，鉴权、凭据掩码与备份边界见 [安全说明](docs/05-tools-security.md)。

---

## 4. 现有关键实现细节（改代码前必读）

### 4.1 插件侧（BeanShell）

插件保持单 worker，并从宿主 Context 定位媒体目录。实现入口见 [架构设计 §3.2](docs/01-architecture.md#32-wauxiliary-插件beanshell)，媒体字段与回复兼容见 [桥接协议](docs/02-bridge-protocol.md)。修改归属或分流时按 [测试报告 §6](docs/06-testing.md#6-自动化资产) 用能命中分支的仿真夹具复跑。

### 4.2 App 侧

`BridgeController` 和 `AppContainer` 实施会话准入和媒体解析，`AgentEngine` 与 `PromptBuilder` 组装回复。按任务查 [源码入口](docs/01-architecture.md#3-模块划分)、[提示词与数据管理](docs/04-memory-persona.md#5-提示词组装) 或 [安全与隐私](docs/05-tools-security.md#7-数据与隐私)。缓存归属和历史重识别限制见 [已知限制 §4](docs/07-limitations.md#4-大模型相关)。

### 4.3 触发/安全现状态

保留测试账号白名单、机主暂停与分身 ASR 关闭的现场，详细设备限制见首页和 [§0.0-9](docs/handover/history-2026-11-to-12.md#9-接续范围与保留现场)。凭据掩码、媒体下载、缓存路径和第三方上传边界见 [安全说明](docs/05-tools-security.md)。

### 4.4 Phase C3 链路速查（重发媒体）

重发使用本会话最近一次成功缓存的图片或表情包。提示词、模型标记、意图兜底、`reply.media` 和发送失败时的行为见 [桥接协议 §3.2](docs/02-bridge-protocol.md#32-回复媒体-replymediaphase-c3app--插件可选)。

---

## 5. Phase B/C1/C3/C4 真机验收证据（2026-11-25 / 11-26 / 11-27）

[打开历史归档中的 §5（§5.1–§5.9）](docs/handover/history-2026-11-to-12.md#5-phase-bc1c3c4-真机验收证据2026-11-25--11-26--11-27)。各验收项目保留原章节编号。[归档 §5.9](docs/handover/history-2026-11-to-12.md#59-p1p2-修复迭代2026-11-27app-151未部署无真机复跑) 的「未部署、无真机复跑」是初始状态，末尾已追加 [同日真机复跑结果](docs/06-testing.md#175-真机复跑2026-11-27-23032322app-151--插件-132未重推插件)。当时的 App 1.5.1 APK 和 11-27 本机审查报告当前工作区未留存。

---

## 6. 限制与风险（当前）

- 图片视觉使用缩略图，C2 原图方案暂缓。表情包下载、近期媒体重发、缓存归属、历史重识别和数据库降级的限制见 [已知限制 §4](docs/07-limitations.md#4-大模型相关)。
- 插件兼容性、单 worker、后台存活、触发与隐私风险见 [已知限制](docs/07-limitations.md)。App 没有针对双账号互相自动回复的熔断。
- 当前设备操作、授权和暂缓事项以首页为准。C2 原图样本已清理，实验与复验方法见 [测试报告 §15](docs/06-testing.md#15-附录phase-c2wxgf-原图解码0-号实验结论2026-11-27c2-暂停)。

---

## 7. 新功能状态与下一阶段

### 7.1 Phase B/C1/C3/C4.1/C4.3 已交付（不要重做）

已交付图片与表情包理解、近期媒体重发、视觉描述缓存和成本统计、媒体元信息落库与按需重识别。协议和重发约定见 [桥接协议](docs/02-bridge-protocol.md)，提示词与存储见 [记忆与人格](docs/04-memory-persona.md)，历次测试计数与真机验收见 [测试报告 §10–17](docs/06-testing.md#10-phase-a-图片表情包真机验收记录2026-11-25) 和 [归档 §5](docs/handover/history-2026-11-to-12.md#5-phase-bc1c3c4-真机验收证据2026-11-25--11-26--11-27)。

- **历史模型和视觉 UI 改版**。语言模型配置库、聚合目录和手动思考参数见 [测试报告 §18](docs/06-testing.md#18-模型页改版语言模型配置库-ui2026-11-28app-160) 与 [§18.2](docs/06-testing.md#182-思考档位接入请求链路2026-11-28app-170)。视觉合并开关、复用语言模型配置和独立编辑页见 [测试报告 §18.3](docs/06-testing.md#183-视觉模型配置-ui-改版2026-11-28app-177)。开关样式与按钮对齐见 [§18.5](docs/06-testing.md#185-启用视觉改标准开关2026-11-29app-1711)、[§18.6](docs/06-testing.md#186-设为使用使用中按钮固定宽度对齐2026-11-29app-1712)。原 `reports/ui-177/` 截图当前工作区未留存，文字验收记录仍可查阅。
- **历史 UI 修复**。Snackbar 白字问题、固定文字颜色清理和窄按钮排版的复测记录见 [测试报告 §18.3](docs/06-testing.md#183-视觉模型配置-ui-改版2026-11-28app-177) 与 [§18.4](docs/06-testing.md#184-选项按钮排版修复2026-11-29app-1710)。

### 7.2 Phase C 后续建议（按优先级）

**C4 四项（C4.1 描述缓存 / C4.2 媒体落库 DB v2 / C4.3 成本统计 / C4.4 历史媒体重识别）均已交付并真机验收；C2 暂停。** 后续方向：

1. **语音 ASR**：转写链路和占位回退已交付，分身自动 ASR 日常启用仍是后续候选。真实音频与转写的使用遵守首页的授权约束。
2. **文件文本提取**：文档/文本类文件读取并注入上下文。
3. **C2 原图路线（暂停）**：仅在用户确认重启后再设计原图回补。实验表明原图在设备使用者点开大图后才出现，不能作为当前消息的输入。见 §7.2.1。
4. **release 打包/签名加固**：release 构建、签名、关闭 `/v1/debug/*`、隐私政策；**用户明确暂不 release，仅记录，不启动**。

> 记忆巩固会排除媒体消息和纯占位文本。历史重识别不写 L1/L2，详见 [记忆与人格](docs/04-memory-persona.md)。

#### 7.2.1 附录：C2 wxgf 原图——2026-11-27 实测修正与暂停结论

原图落盘时机、缩略图哈希路径、wxgf 格式和 HD JPEG 降级路径见 [测试报告 §15](docs/06-testing.md#15-附录phase-c2wxgf-原图解码0-号实验结论2026-11-27c2-暂停) 与 [已知限制 §4.1](docs/07-limitations.md)。12 个原图样本已按用户要求清理，保留的是实验结论和复验方法。

### 7.3 不要重新发明（硬约束）

- Phase A 占位链路**保留**：无视觉/失败时必须回落占位，提示词"看不到画面/不要编造"文案不得删除。
- 插件单 worker、队列和目录归属约束见 [架构设计 §3.2](docs/01-architecture.md#32-wauxiliary-插件beanshell)。
- **禁止调用 WA `downloadImg`**（任何线程）。
- 插件按 version 缓存脚本：改插件必须升 version + 改 main.java + 整目录重推 + 重启微信。
- 桥接协议新增字段必须可选，`protocol` 保持 1，文本链路不得回归。
- 表情包下载限定腾讯系域名，逐跳校验，图片 CDN key 不用于下载。详见 [安全说明 §7](docs/05-tools-security.md#7-数据与隐私)。
- **事件入口**：静默、去重预检、限频、媒体解析及引擎写去重标记的约定见 [桥接协议 §3](docs/02-bridge-protocol.md)。
- **请求体上限（P2-5）**：超过 2MB 必须显式 413 `payload_too_large`，不得回退成「截断后交 router」。
- **C1 落盘边界**：表情包下载字节必须走 `MediaCache.storeBytes`（魔数校验/原子写/trim），不要另写一套缓存逻辑；不打印完整 cdnurl/filekey 或 image_key。
- **C3 重发边界**：仅本会话最近缓存媒体。重发标记、意图兜底、大小上限、发送失败及旧版行为见 [桥接协议 §3.2](docs/02-bridge-protocol.md#32-回复媒体-replymediaphase-c3app--插件可选)。
- 触发重发仍须保留 `PromptContext.hasCachedMedia` 提示词段、`ToolProtocol` 标记解析和关键词意图兜底。

- **HTTP 响应读取不得回退**：`Http.java` 必须保持分块字节读取（局部 `byte[16KB]`）+ 一次性 UTF-8 解码，4MB 上限不变；禁止回退逐字符解释执行（大响应会卡死 worker）；C3 发送仍在既有 worker 线程，不新增线程/定时器。
- 触发白名单保持仅 `wxid_lj6mn43zqmhi29`（除非用户明确要求）。
- 凭据掩码、媒体上传授权和缓存路径约束见 [安全说明 §7](docs/05-tools-security.md#7-数据与隐私)。
- 媒体缓存、单联系人清除及去重键生命周期见 [记忆与人格 §6](docs/04-memory-persona.md#6-数据管理)。
- **C4.1 缓存边界**：按会话及媒体字节的完整 SHA-256 保存成功且非空的视觉描述。复用时写独立副本，删除联系人只清理其归属缓存。配置匹配、旧条目与清理规则见 [限制文档 §4.4](docs/07-limitations.md#44-视觉描述缓存与成本统计phase-c41c43-现状与限制)，演进记录见 [§0.0-22](docs/handover/history-2026-11-to-12.md#22-12-06-p2-d-媒体视觉描述按会话复制用户批准的产品语义变更)。
- **C4.3 统计边界**：请求、缓存命中及真实 API 耗时和 token 统计见 [限制文档 §4.4](docs/07-limitations.md#44-视觉描述缓存与成本统计phase-c41c43-现状与限制)。
- **C2 暂停约束**：不得按「原图在 `image2/<md5>/<md5>.jpg` 且事件处理时可读」的旧假设实现 C2；如需重启必须先完成「原图回补」数据通道设计并取得用户确认。
- 分身部署使用独立的桥接端口，白名单按消息发送者设置。详见 [安装文档 §4.0](docs/03-installation.md#40-应用分身多用户部署)。
- BeanShell 求值异常与分支验证见 [测试报告 §6](docs/06-testing.md#6-自动化资产)，历史缺陷见 [§0.0-2](docs/handover/history-2026-11-to-12.md#2-修掉一个-p1-真机回归严重会影响主用户)。
- **时间戳单位约束（2026-12-03）**：插件上报的 `create_time` 单位不受协议保证，**任何入口都必须经 `normalizeTimestampMs()` 归一化到毫秒**后再落库/比较/排序；`mergeHistory` 必须用 `isCurrentMessage()`（优先 msgId 判等）排除当前消息，不得回退到 `removeAll{...out.indexOf(it)>out.size-3}` 的写法。
- **AI↔AI 循环未加固（已知风险，用户明确暂不修）**：`isSend` 只挡本机发出的消息，两边都开 AI 且白名单互相包含时会无限对话。若将来启用双账号，必须在插件增加「连续 N 轮无人类输入自动熔断」，或至少保证两侧白名单不互相包含。
- SQLite 和内存存储的清理契约以 `KvRetention` 为准。
- **视觉改版约束（2026-11-28，不可回退）**：UI 合并开关必须经 `VisionConfig.withMergedSwitch` 同步写 enabled/consent（不得改成单字段/绕过 consent）；`isConfigured()` 仍要求双开+provider 完整（`VisionConfigTest` 锁定）；视觉二级页保存不得改动 enabled/consent；「复用语言模型配置」仅拷贝接口四字段、保留视觉侧默认参数；`VisionConfig` 数据模型/JSON 字段不得删改（debug state 与桥接兼容面）。
- **模型页改版约束（2026-11-28，不可回退）**：`AppSettings.provider` 仍是引擎唯一消费点（「设为使用」=拷贝 profile→provider，不得改成引擎直读 modelProfiles）；`modelProfiles[].apiKey` 必须过 `SettingsRedaction` 掩码（新增密钥字段必须登记）；图片消息 `image_url` 永不下载、SSRF 白名单等媒体红线不受本改版影响；保存校验（Base URL 非空 + ≥1 勾选模型）不得放宽；预置数据（ModelPresets）仅预填上下文、可被用户覆盖；**思考参数由用户自主配置（1.7.5；1.7.6 thinking 支持 enabled/disabled）：thinking/reasoning_effort 两参数原样直传、无任何家族/探测/档位逻辑；默认（都未启用）请求体字节不变（红线回归有单测锁定）；Anthropic/Gemini 原生端点不注入；聚合源只 GET OpenRouter 公开目录、不带任何 Key/用户数据，失败必须静默降级（不得阻塞「获取模型列表」）**。
- DB 增量迁移与降级边界见 [架构设计 §6](docs/01-architecture.md#6-数据模型sqlite-摘要) 和 [已知限制 §4.5](docs/07-limitations.md)。
- **历史重识别约束（C4.4）**：只处理 `messagesWithMedia` 且文件仍存在者；不触发主模型回复、不写 L1/L2；`force=true` 才绕过 C4.1 缓存；一次 limit ≤20；视觉未配置返回 400；文件缺失计 `missing` 不报错。

---

## 8. 交付状态与工作区

- 真机、回退包和 `dist/` 均标为 1.8.2（32），请按 SHA-256 区分。当前真机与 `dist/WeChatAI-App-1.8.2-debug.apk` 均为 12-17 代码审查全量修复原签名版（SHA-256 `264e5636d671a87c636cf0f20b8667fe854204f53b4aeac707567431c4d40d2f`，源包 `.gradle/review-fix-1217/WeChatAI-1.8.2-review-1217.apk`，同目录 `rollback.apk` 为 12-16 版 `9a5a3c4ebef444ceb87c9fd9dda1f0399433d18bdda0bedad716fc628f4ee75e`）。`dist/WeChatAI-Plugin-1.4.12.zip`（SHA-256 `3772686264eac7af5a5bd1005d745922b09d74e20ef6f43b6374f3cca542844a`）内 9 个文件与当前 APK 内置副本及源码逐字节一致。更早版本回退链依次在 `.gradle/persona-name-1216/`、`.gradle/history-order-1215/`、`.gradle/contact-bio-1215/`、`.gradle/group-relationships/`、`.gradle/manual-contacts/`、`.gradle/relations-picker/`、`.gradle/relations-1214/`、`.gradle/slim-sliders/`、`.gradle/persona-compact/`、`.gradle/persona-1214/`、`.gradle/twilight/`。校验值见[安装文档 §2.1](docs/03-installation.md#21-交付物与-sha256-校验)。
- 插件、备份规则和隔离 E2E 的离线验收见 [测试报告 §18.17](docs/06-testing.md#1817-12-06-插件-144-与已提交-app-桥接的离线回归)、[§18.18](docs/06-testing.md#1818-12-06-备份排除离线回归)、[§18.19](docs/06-testing.md#1819-12-06-隔离-e2e-主机验证) 和 [§18.20](docs/06-testing.md#1820-12-06-隔离-e2e-主机测试纳入仓库)。
- git：Phase C3：`95cd20c`、`84d73e0`、`23b1900`、`fe04eb5`、`4736a7c`；C4.1/C4.3：`9af4cc3`、`2bfe8eb`、`4a36bc3`；C4.2/C4.4：`c4067ab`（代码+单测）、`fe7337e`（文档+dist App 1.5.0）；交接/审查提示词：`4a9cccb`；**模型页改版（语言模型配置库 + 思考参数自主配置，App 1.7.6）：`5258e3a`（2026-11-28，26 文件 +1895/-118；中间版本 APK 1.6.0~1.7.5 已清理未保留）**；**视觉改版（合并开关 + 复用语言模型二级编辑页，App 1.7.7）：`db32150`（7 文件 +357/-79）+ `23eab31`（docs）**；**Snackbar 白底黑字修复（App 1.7.8）：`37cb027` + `ecef063`（docs）**；**Typography 固定颜色清理（App 1.7.9）：`b69e2a4`（14 文件）+ `ae47aa1`（dist）**；**弃置产物清理：见 git log**；**P1/P2 修复（2026-11-27 晚）：`961d41f`（P1-1 掩码）、`59cc599`（P1-2 重定向）、`89ce86a`（P1-4 kv）、`999e61d`（P2-1 去重前移）、`b8fa7a7`（P2-2 截断）、`dddf4d1`（P2-5 413）、`c95c85e`（P2-6 鉴权）、`ec5d5cf`（P2-7 唤醒）、`5fce868`（P3-9/P3-13）、`99abb67`（docs）、`a9af18e`（1.5.1 + dist APK）**；**审查遗留补齐（2026-11-28，§17.15）：`cf9cc80`（G1 e2e debug 路由）、`0480154`（G2 plugin_version）、`2bd9705`（G3 harness 解码超限）、`251f11b`（G4 桥接并发/慢客户端）、`d39baba`（G5 onDowngrade）、`e325638`（G6/P3-8 部署版本）+ 1.5.6/文档收尾 commit**；**2026-11-29 会话（UI 四轮 + 重启微信撤销 + 语音 ASR）**：`692f88b`（排版修复 1.7.10）→ `c491ea0`/`c6dd1d2`（docs+dist）→ `1e0e95f`（启用视觉开关 1.7.11）→ `c5b8178`/`aea8786` → `9b534c6`（按钮宽度对齐 1.7.12）→ `8a45cab`/`dfcd00a` → `b6fa7f1`/`84655d6`/`1a9feda`（撤销 1.7.13 重启微信）→ `7793c24`（撤销教训）→ `abc01bc`…（1.7.13 已撤）→ `c7d6f2c`（语音 ASR 1.8.0）→ `be83ba5`/`9fa1549` → `79b1174`（ASR 改 WAV 修复）→ `4d2bd4e`/`954822d`（回退定位 1.4.1 真实语音端到端）（见 `git log --oneline`；新会话先 `git status` 确认工作区干净）；**2026-12-03 会话（分身适配 + 两个修复）**：`6331c62`（插件 1.4.2 多用户 + bufid 回归）、`10ab413`（App 1.8.1 时间戳归一化 + 当前消息去重）、`ada0fc7`（dist）、`0ca775f`（docs）、`27b1c76`（gitignore reports/）+ 交接文档刷写；**2026-12-03/04 会话（代码审查 P1 修复）**：`ca2fd2b`（批次1：P1-N1 语音跨会话 + P1-N2 media_path 信任边界 + P1-N4 记忆范围固定，插件 1.4.3）、`163c24e`（批次2：P1-N3 VoiceWav MediaCodec 加固；P1-R1 用户决定不做）、`f8c83f3`（VoiceWavInstrumentedTest 9/9 真机 + dist 插件 1.4.3 + 数据清空事故记录）、`da86067`（真机验证收尾记录）+ 本次交接文档刷写（真实账号验证 PASS）。
- **交付说明与历史记录**
  1. `dist/` 中当前 12-17 原签名 APK 内置插件 **1.4.12 / `20261217a`**，与 `dist/WeChatAI-Plugin-1.4.12.zip` 及源码 9 个文件逐字节一致。当前及历史交付物、校验值和插件来源见 [安装文档 §2.1](docs/03-installation.md#21-交付物与-sha256-校验)。12-15 的 `1.4.11` 与 12-04 的 `1.4.3` 均已保留为历史版本。
  2. 安装脚本的默认 APK 和覆盖方式见 [安装文档 §4.1](docs/03-installation.md#41-目标设备快速安装adb)。
  3. 11-28 旧脚本真机 36/36 与 12-07 新版模拟器隔离流程 30/0 分属不同批次。后者的恢复结果见 [测试报告 §18.29](docs/06-testing.md#1829-12-07-待办全量收口dist-刷新--p2-b-停读真机复现--设备-e2e-新合同--语音夹具)。Windows 下 APK 路径及安装脚本边界见 [安装文档 §4.1](docs/03-installation.md#41-目标设备快速安装adb)。
  4. C1 的 `Service.java` 重复 helper 清理已完成（`564234d`）；C4 系列未改插件；
  5. C1/C3 真实模型/视觉 Key 复测均已完成，临时 Key 已从设备清除；C4 验收全用 Mock，无需真实 Key；
  6. C2 原图样本已按用户要求清理，实验记录与复验方法见 [测试报告 §15](docs/06-testing.md#15-附录phase-c2wxgf-原图解码0-号实验结论2026-11-27c2-暂停)。
  7. C3/C4 验收未收集聊天截图（日志与 Debug 接口为证据，见 [§5.4](docs/handover/history-2026-11-to-12.md#54-phase-c3-ai-主动重发最近媒体2026-11-26-2309--2315)、[§5.6](docs/handover/history-2026-11-to-12.md#56-phase-c41-视觉描述缓存--c43-成本延迟统计2026-11-27)、[§5.8](docs/handover/history-2026-11-to-12.md#58-phase-c42-媒体落库db-v2-c44-历史媒体重识别2026-11-27)）。
- 工作区：构建产物和缓存（如 `app/build/`、`.kotlin/`、`test/plugin-harness/out/`、`dist/*.apk`、`dist/*.zip`）不要提交。`.gradle/` 也存有本机证据和回滚副本，清理时按子目录核对。本地保留 `dist/`（仅二进制产物 gitignored）、`toolchain/`（gitignored）、`reports/`（gitignored）和 `research/`（gitignored）。
- C3 历史验收结束后曾恢复 Mock、关闭 trace 并清除临时 Key。当前操作约束见首页。

---

## 9. 新会话启动检查清单

1. **先查看仓库现场。** 在当前仓库根目录运行下面的命令，保留已有改动和未跟踪文件。

   ```bash
   git log --oneline -5
   git --no-optional-locks status --short --branch
   git diff
   git diff --cached
   git ls-files --others --exclude-standard
   ```

2. **按任务找证据。** 从首页确认当前交付、测试基线和待办。通讯录看 [§0.0-29](docs/handover/history-2026-11-to-12.md#29-12-08-通讯录同步真机验收-pass用户确认-dist-刷新--合并-master)、[§0.0-30](docs/handover/history-2026-11-to-12.md#30-12-10-通讯录搜索稳定排序与真机验收)，语音看 [§0.0-31](docs/handover/history-2026-11-to-12.md#31-12-10-分身连续语音asr-503-回退与-6382-复测)（早期闭环见 [§0.0-10](docs/handover/history-2026-11-to-12.md#10-12-05-分身语音精确归属)、[§0.0-11](docs/handover/history-2026-11-to-12.md#11-12-05-分身真实语音自动回复闭环)），账号切换和 OEM 迁移看 [§0.0-32](docs/handover/history-2026-11-to-12.md#32-12-10-账号切换与-oem-迁移暂缓验收)。需要重跑时，按受影响模块选择 [测试报告 §6](docs/06-testing.md#6-自动化资产) 的命令。
3. **区分本地构建和交付重建。** 只跑单测或本地 APK 构建时用 §3 指向的安装文档里的 Gradle 命令。`bash resume.sh` 用于主动重建，缺少 `local.properties` 时会创建该文件。若找到 `adb`，脚本会尝试用 `--remove-all` 清掉正向和反向端口映射。打包时会重写插件 ZIP，并可能用本地构建覆盖 `dist/` 的同版本 APK。设置 `DEVICE_E2E=1` 还会启动设备 E2E。脚本的 JDK 回退带有 Windows 路径，在 Linux 上按 §3 配置并直接执行 Gradle。
4. **设备操作前复核首页约束和 [§0.0-9](docs/handover/history-2026-11-to-12.md#9-接续范围与保留现场)。** 隔离设备 E2E 用 `wcai_e2e_test` 模拟器。每轮创建全新空白次用户，先 `am start-user -w <id>` 再 `am switch-user <id>`，预授权 `POST_NOTIFICATIONS` 并初始化桥接。Windows 用 `python -X utf8`，详见 [测试报告 §18.24](docs/06-testing.md#1824-12-06-模拟器设备-e2e-首次完整跑通) 和 [§18.29](docs/06-testing.md#1829-12-07-待办全量收口dist-刷新--p2-b-停读真机复现--设备-e2e-新合同--语音夹具)。经授权更新真机分身插件时，逐文件备份和覆盖，保留 `config.prop`，加载后核对构建标记和配置同步。

### 9.1 可复制的新对话提示词

```text
请在当前 WeChatAI 仓库根目录继续推进。先读 HANDOVER_NEXT.md 首页和 §9，按清单只读核对 Git 现场，保留已有改动。根据本轮任务查对应记录并按受影响模块验证。resume.sh 会尝试清除 ADB 端口映射并可能覆盖 dist 交付包，只在明确需要主动重建时运行。

涉及设备时遵守首页操作约束和 docs/handover/history-2026-11-to-12.md 第 9 条（原 §0.0-9），保持机主 App 自动回复暂停、插件停用，分身自动 ASR 关闭。设备 E2E 使用隔离模拟器的全新次用户。需要操作手机界面、录音或发消息时直接告诉我。上传新语音样本或将转写交给主模型前先征得我同意。完成后更新交接并附结果和证据位置。
```

---

## 10. 完整代码审查（新对话入口）

审查以当前 Git 工作区和首页的交付基线为准。[归档 §0.0-13](docs/handover/history-2026-11-to-12.md#13-12-05-新对话接续快照) 是 12-05 接续快照，供追溯历史。

1. 新开一个对话，复制 [代码审查提示词](docs/prompts/code-review.md) 标记区间内的正文。
2. 先读首页、[§9 启动清单](#9-新会话启动检查清单) 和任务对应的专题文档，再按 [架构源码索引](docs/01-architecture.md#3-模块划分) 定点读代码。审查只写 `reports/code-review-<日期>.md`。
3. 审查重点（摘要）：插件 BeanShell 约束与单 worker 稳定性、桥接鉴权/调试路由/请求上限、Key/token/隐私、Agent 主流程与记忆注入、工具权限/SSRF、**DB v3 增量迁移、通讯录代次及媒体生命周期**、**C4.1 描述缓存/C4.4 重识别成本与边界**、Android 平台组件暴露/FGS、测试缺口、文档与代码一致性。
4. 审查产出按 **P0（发布前必修）/P1（高风险）/P2（应修）/P3（建议）** 分级，每条含 `文件:行`、影响、证据、修复建议、验证方法；另给「测试缺口清单」「文档与实现不一致清单」「Top 10 风险」。release 打包本身不在当前范围，但 P0/P1 中与发布相关的必须标注。
5. 审查完成后，如需修复，按 [§9 启动清单](#9-新会话启动检查清单) 对照首页基线和 [测试报告 §6](docs/06-testing.md#6-自动化资产) 复跑受影响模块，遵守设备保护约束。
