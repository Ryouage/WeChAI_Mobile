# 交接历史归档：2026-12 上中旬（12-10 ~ 12-16 交付流水与历史提交）

> 冷归档：自原 `HANDOVER_NEXT.md` 无损迁出。最新实时状态见 [HANDOVER_NEXT.md](../../HANDOVER_NEXT.md)；更早记录（11-25 ~ 12-10）见 [history-2026-11-to-12.md](history-2026-11-to-12.md)。

## 1. 历次交付与验证状态流水（12-10 ~ 12-16）

- **12-16（历史交付）初始人设省略默认名「小满」修复已验收（[测试 §18.43](../archive/testing/2026-12-acceptance.md#1843-12-16-初始人设省略默认名小满修复与真机覆盖安装)）。** 当 `persona.activePrompt(config.basePersona)` 非空时，[PromptBuilder](../../app/src/main/java/com/wechatai/app/core/agent/PromptBuilder.kt) 开头改为中性身份句（不再注入 `你叫「小满」`），保留普通联系人非主人边界。该轮包与回退保留于 `.gradle/review-fix-1217/rollback.apk` 与 `.gradle/persona-name-1216/`。

- **12-15 稳定基线已交付与验收（App JVM 475/475、插件仿真 216/216，详见[测试 §18.42](../archive/testing/2026-12-acceptance.md#1842-12-15-deepseek-原生联网读链接微信链接卡片与真机稳定性验收)）**：
  1. **DeepSeek 原生联网与读链接**：[Config](../../app/src/main/java/com/wechatai/app/core/config/Config.kt)、[ModelProfiles](../../app/src/main/java/com/wechatai/app/core/config/ModelProfiles.kt)、[Llm](../../app/src/main/java/com/wechatai/app/core/llm/Llm.kt)、[PromptBuilder](../../app/src/main/java/com/wechatai/app/core/agent/PromptBuilder.kt)、[ReplySanitizer](../../app/src/main/java/com/wechatai/app/core/agent/ReplySanitizer.kt) 及模型编辑页新增独立 `webSearch`（`deepseek_web_search`）与 `readUrl`（`deepseek_read_url`）开关（默认关、视觉/ASR/记忆巩固不注入），保留本地 `web_search` 供非 DeepSeek 模型使用，暂未接入独立 `/v1/tools/search` 接口。真机实测确认触发服务端联网工具调用。
  2. **微信链接卡片解析与插件稳定性（`1.4.9 → 1.4.11` / `20261215b`，1.4.12 进一步加固）**：[Service.java](../../plugin/WeChatAI/src/Service.java) 与 [Bridge.java](../../plugin/WeChatAI/src/Bridge.java) 解析微信 `isLink()` 及网页类 `isApp()`，并移除自动错误路径中的后台 `notify()`/`toast()`（命令如 `/ai test` 改走 `sendText` 回复），在 worker 挂载 `UncaughtExceptionHandler`。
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

- **12-14 群聊个人关系版已原签名覆盖安装 PJZ110 并完成全链路真机验收**。App 1.8.2、DB v4、插件 1.4.9 不变。用户要求保留数据、不重启微信。两边微信 PID 未变，双用户设置、数据库各 10 张业务及系统表原有行摘要及分身插件配置摘要均一致，机主服务保持停止，分身引擎 ready。JVM 446 项通过，Android 测试源码已编译。APK SHA-256 为 `40a73f92116584d3a42592fe0435782569a4bda08c8873fd5fca53d33a3dd910`，交付包、回退 APK 和校验摘要在 `.gradle/group-relationships/`。详见[个人关系与群聊隔离](../04-memory-persona.md#个人关系与群聊隔离)与[真机验收 §18.41](../archive/testing/2026-12-acceptance.md#1841-12-14-跨群个人关系非好友转好友继承与私聊闭环真机验收)。群 A（`7316` 主账号、`8427` 非好友）、群 B 跨群共享（`9538`）、非好友转好友通讯录同步继承（`contacts` 3 → 4）以及临时放行白名单后的私聊闭环（`1649`）均已真机验收通过，三方隔离 `0/0/0`，测后白名单已恢复为仅主账号 1 人并复核 App 与插件 `config.prop` 一致。去标识化结果见 `.gradle/live-group-check/result.txt`。用户确认保留原联动，仅允许记忆写入的会话推动关系演化，真机全局 memory_save 关闭，分身已有特殊绑定。

- **12-14 手动通讯录同步已原签名覆盖安装并在 PJZ110 分身验收**。App 1.8.2，分身插件 1.4.9（20261214a），机主插件未动。记忆 → 联系人 → 从当前通讯录同步。分身微信重启后自动同步 3 人 1 批 82 ms，用户点击按钮后第二轮 3 人 1 批 58 ms。机主微信进程未变，双用户 App 设置一致，插件逐文件更新保留 config.prop，重载后同步时间更新。JVM 441、仿真 211 通过。最新版签名 APK、插件 ZIP、日志与回退副本见 `.gradle/manual-contacts/`，dist 仍为旧版。详见[手动同步协议](../02-bridge-protocol.md#手动同步插件-149-起)。

- **12-14 特殊关系联系人筛选修复版已原签名覆盖安装 PJZ110**。APK SHA-256 为 `efade48f67999512e82a9912a5301be22e4744536c9183639cdd9181598ad354`，证据和回退包见 `.gradle/relations-picker/`。清除后重新私聊建立的当前账号档案可在通讯录同步前选择和保存。JVM 438 项通过，双用户设置、数据库表数据与分身插件配置摘要一致，只有分身服务运行，引擎 ready。19:57:40 档案匹配当前唯一白名单且符合候选条件，未操作界面或绑定。dist 未更新。

- **12-14 特殊关系保护已原签名覆盖安装 PJZ110**。[关系设置说明](../04-memory-persona.md#特殊关系db-v4)。App 1.8.2，插件未改。JVM 436 项通过，debug APK 构建和 Android 测试源码编译通过。真机 APK SHA-256 为 `cb1b0baebb34b952509b656cd0241545d6cf3215aa5eaf146f4e1e60e28d9608`，原签名包、回退包和校验摘要在 `.gradle/relations-1214/`，dist 仍为上一版细滑条包。安装前后双用户设置摘要、分身插件配置摘要、各库 10 张非 sqlite_ 前缀表原有列数据摘要一致。分身自动迁移 DB v4，19:56:16 收到自然心跳、引擎 ready，机主后台服务保持停止，DB v3 待下次打开时迁移。默认未绑定，未操作手机界面或发送消息。

- **12-14 细滑条版已同签名覆盖安装到 PJZ110。** 性格、演化设置和 Temperature 共用 4dp 轨道、14dp 滑块，无刻度点。JVM 432 项通过。真机 APK 与 `dist/WeChatAI-App-1.8.2-debug.apk` 已逐字节核对，SHA-256 均为 `9276928ab0ebf2694124f55f16f3b152a73df61f73353149f74839708adff9f9`。双用户设置摘要、数据库标识和大小、分身插件配置摘要安装前后一致。17:56:04 分身恢复通信，引擎 ready。本次同步未重新构建或安装，未操作手机界面。

- **12-14 人格页紧凑版已同签名覆盖安装到 PJZ110。** 八项滑块合并到一张卡片并隐藏刻度点，保存按钮移至人格状态右上角。JVM 432 项通过。设备 APK SHA-256 为 `e3d5f5335747d54e18448f373678366be5629c15cb4218af5d3f9f31c1760b3c`，与新包相同。机主与分身设置摘要、数据库标识和大小、分身插件配置摘要安装前后一致。该轮仅部署，未操作人格页。

- **12-14 初始人格设置已在真机分身验收。** App 同版本、原签名覆盖。模型提取、滑块调整、保存锁定、重置解锁均已验证。结束时分身为待保存状态，保留虚构提示词草稿，保存前不参与回复。JVM 432、主机 E2E 22 通过。安装包及回退包位于 `.gradle/persona-1214/`。见[测试 §18.40](../archive/testing/2026-12-acceptance.md#1840-12-14-初始人格编辑锁定和重置真机验收)。

- **12-14 真机已用原签名覆盖安装暮光深色 UI，保留计时诊断。** JVM 429 项通过，分身首页和记忆页已查看。14:55:00 收到自然心跳，首页从「等待连接」更新为「在线」，分身引擎就绪。本轮未发送真实消息。机主与分身设置、数据库标识和大小及分身插件配置安装前后一致。`dist/` 已同步真机原签名 APK 和含分段计时的插件 ZIP，版本号不变。见[测试 §18.39](../archive/testing/2026-12-acceptance.md#1839-12-14-暮光真机覆盖安装)。

- **12-13 计时诊断基线。** App 和分身插件沿用 1.8.2 / 1.4.8 版本号，诊断 APK 和回退文件保存在本机证据目录。两条私聊的三层请求 ID 均一致，插件分段耗时合计 1.767 和 1.780 秒。实时采样已按用户要求收尾。遇到慢回复时，在重启 App 前按同一请求 ID 收集日志。见[计时部署与验收 §18.37](../archive/testing/2026-12-acceptance.md#1837-12-13-回复分段计时真机验收)。

- **12-13 源码已修复 12-12 审查的 3 项 P2 和 5 项 P3，已交付。** 复核基线为 `71c8ecd`，原报告在本机 `reports/code-review-20261212-71c8ecd.md`。同步首批改用心跳代次，完整保护需要 App 和插件同时更新。其余包括账号归属校验、批内去重、局部刷新、批量读取记忆开关、空白搜索、独立写入线程和失败退避。见[协议 §4.1](../02-bridge-protocol.md#41-post-v1contacts可选)和[测试 §18.35](../archive/testing/2026-12-acceptance.md#1835-12-13-通讯录审查修复)。

- 交付为 App **1.8.2**（versionCode 32，协议 v1，DB v3）和插件 **1.4.8**（`20261213a`）。12-13 原签名覆盖安装，分身插件已更新，机主插件未改。两端桥接已恢复。分身首次同步 3 人，1 批 70 ms。用户确认实际私聊延迟后收到回复，App 处理 15.625 秒，尚未细分模型等待与本地处理时间。见[真机验收 §18.36](../archive/testing/2026-12-acceptance.md#1836-12-13-真机覆盖安装与分身插件更新)及[交付包校验](../03-installation.md#21-交付物与-sha256-校验)。
- **12-12 插件在线状态已更新。** App 依据有效心跳、成功解析的桥接消息和已写入的通讯录批次判断最近通信。真机首次心跳前收到消息后，首页、插件页和通知均显示「在线」，用户确认回复正确。拔线复测期间收到自然心跳，未触发 15 分钟阈值。见[测试报告 §18.34](../archive/testing/2026-12-acceptance.md#1834-12-12-插件在线状态与真机覆盖安装)。
- **12-13 源码回归。** JVM 424、插件仿真 207、主机 E2E 22、隔离设备 E2E 30 项均通过。Android 14 KVM 默认时限下 34 项通过、0 失败、2 项缺夹具跳过。真机验收单列在 §18.36。
- **上一版回归基线。** 12-12 App JVM **416 项**、主机 E2E **22 项**通过，Android 14 模拟器集成测试 **29 项通过、2 项跳过**。12-12 审查另报插件仿真 **199 项**及 Android **31 项**通过，后者有两项取决于外部夹具。[隔离模拟器 E2E 30/0](../archive/testing/2026-12-acceptance.md#1829-12-07-待办全量收口dist-刷新--p2-b-停读真机复现--设备-e2e-新合同--语音夹具)沿用 12-07 记录。
- **12-12 分身后台恢复验收通过。** 用户开启 ColorOS 的 WeChatAI 自启动后，重启手机并首次解锁，分身自动上线。分三组结束进程，系统自动恢复 **10/10**，最长耗时 64.153 秒。另测首条真实私聊文本唤醒已退出的 App，用户确认立即收到回复。沿用现有前台服务和插件唤醒机制，未改代码或交付包。详见 [测试报告 §18.32](../archive/testing/2026-12-acceptance.md#1832-12-12-分身后台恢复与真实消息冷启动)。
- **12-12 自然深度休眠下的真实消息验收通过（1 轮）。** 拔线约 67 分 43 秒，分身 App 和分身微信进程保持不变。首段深度空闲持续约 60 分钟，期间两次短暂亮屏。维护窗口结束约 116 秒后，分身在息屏、深度空闲状态下收到文本，用户确认即时收到正确回复。详见 [测试报告 §18.33](../archive/testing/2026-12-acceptance.md#1833-12-12-拔线待机与深度休眠消息验收)。
- 联系人搜索和稳定排序已验收。12-10 分身隔离验收 **5/5**，正式 APK 又用现有联系人复核界面。12-08 的 DB v3 迁移与真实好友同步见 [§0.0-29](history-2026-11-to-12.md#29-12-08-通讯录同步真机验收-pass用户确认-dist-刷新--合并-master)。
- 分身语音复核中，两条均转写并回复，第二条数字不符。HTTP 503 占位回退通过。单条复测识别出 `6382`，回复附加了说明。原配置已恢复，见 [§0.0-31](history-2026-11-to-12.md#31-12-10-分身连续语音asr-503-回退与-6382-复测)。


## 2. 历史 Git 提交链与交付说明

- git：Phase C3：`95cd20c`、`84d73e0`、`23b1900`、`fe04eb5`、`4736a7c`；C4.1/C4.3：`9af4cc3`、`2bfe8eb`、`4a36bc3`；C4.2/C4.4：`c4067ab`（代码+单测）、`fe7337e`（文档+dist App 1.5.0）；交接/审查提示词：`4a9cccb`；**模型页改版（语言模型配置库 + 思考参数自主配置，App 1.7.6）：`5258e3a`（2026-11-28，26 文件 +1895/-118；中间版本 APK 1.6.0~1.7.5 已清理未保留）**；**视觉改版（合并开关 + 复用语言模型二级编辑页，App 1.7.7）：`db32150`（7 文件 +357/-79）+ `23eab31`（docs）**；**Snackbar 白底黑字修复（App 1.7.8）：`37cb027` + `ecef063`（docs）**；**Typography 固定颜色清理（App 1.7.9）：`b69e2a4`（14 文件）+ `ae47aa1`（dist）**；**弃置产物清理：见 git log**；**P1/P2 修复（2026-11-27 晚）：`961d41f`（P1-1 掩码）、`59cc599`（P1-2 重定向）、`89ce86a`（P1-4 kv）、`999e61d`（P2-1 去重前移）、`b8fa7a7`（P2-2 截断）、`dddf4d1`（P2-5 413）、`c95c85e`（P2-6 鉴权）、`ec5d5cf`（P2-7 唤醒）、`5fce868`（P3-9/P3-13）、`99abb67`（docs）、`a9af18e`（1.5.1 + dist APK）**；**审查遗留补齐（2026-11-28，§17.15）：`cf9cc80`（G1 e2e debug 路由）、`0480154`（G2 plugin_version）、`2bd9705`（G3 harness 解码超限）、`251f11b`（G4 桥接并发/慢客户端）、`d39baba`（G5 onDowngrade）、`e325638`（G6/P3-8 部署版本）+ 1.5.6/文档收尾 commit**；**2026-11-29 会话（UI 四轮 + 重启微信撤销 + 语音 ASR）**：`692f88b`（排版修复 1.7.10）→ `c491ea0`/`c6dd1d2`（docs+dist）→ `1e0e95f`（启用视觉开关 1.7.11）→ `c5b8178`/`aea8786` → `9b534c6`（按钮宽度对齐 1.7.12）→ `8a45cab`/`dfcd00a` → `b6fa7f1`/`84655d6`/`1a9feda`（撤销 1.7.13 重启微信）→ `7793c24`（撤销教训）→ `abc01bc`…（1.7.13 已撤）→ `c7d6f2c`（语音 ASR 1.8.0）→ `be83ba5`/`9fa1549` → `79b1174`（ASR 改 WAV 修复）→ `4d2bd4e`/`954822d`（回退定位 1.4.1 真实语音端到端）（见 `git log --oneline`；新会话先 `git status` 确认工作区干净）；**2026-12-03 会话（分身适配 + 两个修复）**：`6331c62`（插件 1.4.2 多用户 + bufid 回归）、`10ab413`（App 1.8.1 时间戳归一化 + 当前消息去重）、`ada0fc7`（dist）、`0ca775f`（docs）、`27b1c76`（gitignore reports/）+ 交接文档刷写；**2026-12-03/04 会话（代码审查 P1 修复）**：`ca2fd2b`（批次1：P1-N1 语音跨会话 + P1-N2 media_path 信任边界 + P1-N4 记忆范围固定，插件 1.4.3）、`163c24e`（批次2：P1-N3 VoiceWav MediaCodec 加固；P1-R1 用户决定不做）、`f8c83f3`（VoiceWavInstrumentedTest 9/9 真机 + dist 插件 1.4.3 + 数据清空事故记录）、`da86067`（真机验证收尾记录）+ 本次交接文档刷写（真实账号验证 PASS）。
- **交付说明与历史记录**
  1. `dist/` 中当前 12-17 原签名 APK 内置插件 **1.4.12 / `20261217a`**，与 `dist/WeChatAI-Plugin-1.4.12.zip` 及源码 9 个文件逐字节一致。当前及历史交付物、校验值和插件来源见 [安装文档 §2.1](../03-installation.md#21-交付物与-sha256-校验)。12-15 的 `1.4.11` 与 12-04 的 `1.4.3` 均已保留为历史版本。
  2. 安装脚本的默认 APK 和覆盖方式见 [安装文档 §4.1](../03-installation.md#41-目标设备快速安装adb)。
  3. 11-28 旧脚本真机 36/36 与 12-07 新版模拟器隔离流程 30/0 分属不同批次。后者的恢复结果见 [测试报告 §18.29](../archive/testing/2026-12-acceptance.md#1829-12-07-待办全量收口dist-刷新--p2-b-停读真机复现--设备-e2e-新合同--语音夹具)。Windows 下 APK 路径及安装脚本边界见 [安装文档 §4.1](../03-installation.md#41-目标设备快速安装adb)。
  4. C1 的 `Service.java` 重复 helper 清理已完成（`564234d`）；C4 系列未改插件；
  5. C1/C3 真实模型/视觉 Key 复测均已完成，临时 Key 已从设备清除；C4 验收全用 Mock，无需真实 Key；
  6. C2 原图样本已按用户要求清理，实验记录与复验方法见 [测试报告 §15](../archive/testing/2026-11-phase-a-to-c4.md#15-附录phase-c2wxgf-原图解码0-号实验结论2026-11-27c2-暂停)。
  7. C3/C4 验收未收集聊天截图（日志与 Debug 接口为证据，见 [§5.4](history-2026-11-to-12.md#54-phase-c3-ai-主动重发最近媒体2026-11-26-2309--2315)、[§5.6](history-2026-11-to-12.md#56-phase-c41-视觉描述缓存--c43-成本延迟统计2026-11-27)、[§5.8](history-2026-11-to-12.md#58-phase-c42-媒体落库db-v2-c44-历史媒体重识别2026-11-27)）。
- 工作区：构建产物和缓存（如 `app/build/`、`.kotlin/`、`test/plugin-harness/out/`、`dist/*.apk`、`dist/*.zip`）不要提交。`.gradle/` 也存有本机证据和回滚副本，清理时按子目录核对。本地保留 `dist/`（仅二进制产物 gitignored）、`toolchain/`（gitignored）、`reports/`（gitignored）和 `research/`（gitignored）。
- C3 历史验收结束后曾恢复 Mock、关闭 trace 并清除临时 Key。当前操作约束见首页。

