# WeChatAI 项目交接文档（下一阶段：图片 / 表情包消息支持）

> 版本：2026-11-24 深夜（HEAD = `67ff886`，工作区干净）
> 用途：新会话开发者 + 代码审查 agent 的**唯一入口文档**。先读完本文，再按第 1 节的“必读文件”清单定点阅读；**不要遍历整个仓库**。
> 本文之外不需要读的材料：`app/build/`、`toolchain/`、`reports/`、`docs/01~07`（可选）、工作区根目录任何点文件。

---

## 0. 一句话现状

已完成：Android App（大脑）+ WAuxiliary 插件（双手）的个人微信 AI 智能体。链路 = 微信消息 → 插件 → 本机 HTTP 桥(127.0.0.1:18765) → App → 大模型 → 回复 → 插件 → 微信。
真机验收已通过：OnePlus PJZ110 / Android 17 / KernelSU+Zygisk LSPosed / 微信 8.0.65 / WAuxiliary 1.2.7.r1499；真实微信消息自动回复（息屏后台约 2s）、多轮记忆/摘要/态度/人格演化、App 重启持久化均已验证。
**未完成的新需求：图片消息、表情包消息目前被插件直接过滤，AI 完全收不到。** 本交接文档即为此新功能准备。

---

## 1. 仓库地图与必读文件

工作区：`D:/WeChatAI_Mobile`（Windows + Git Bash/MSYS，命令里的绝对设备路径前加 `MSYS_NO_PATHCONV=1`）。

### 1.1 目录职责

| 路径 | 职责 | 何时读 |
|---|---|---|
| `HANDOVER_NEXT.md` | 本文 | 必读 |
| `app/` | Android App（Kotlin/Compose） | 必读关键文件见下 |
| `plugin/WeChatAI/` | WAuxiliary 插件（BeanShell：main.java + src/*.java） | 必读 |
| `test/plugin-harness/` | 插件 JVM 仿真测试（BeanShell + MockHost） | 改插件时读 |
| `tools/` | 构建/部署/测试脚本、Mock LLM | 用到时读 |
| `docs/` | 01 架构、02 桥接协议、03 安装、04 记忆人格、05 工具安全、06 测试、07 限制 | 选读（细节权威文档） |
| `dist/` | 交付物：debug APK + 插件 zip | 发布时更新 |
| `reports/` | 真机验收截图证据（gitignored） | 只用来看证据，不要读 |
| `resume.sh` | 一键构建+单测+插件打包 | 必读命令 |

### 1.2 必读文件（按阅读顺序）

1. `app/build.gradle.kts`（版本、SDK、依赖）
2. `app/src/main/AndroidManifest.xml`（FGS、权限、WakeReceiver/WakeService、BootReceiver）
3. `app/src/main/java/com/wechatai/app/core/model/Models.kt`（**ChatEvent / StoredMessage / 记忆数据结构**）
4. `app/src/main/java/com/wechatai/app/core/bridge/BridgeJson.kt`（**协议解析：事件字段**）
5. `app/src/main/java/com/wechatai/app/core/agent/AgentEngine.kt`（**事件处理主流程**）
6. `app/src/main/java/com/wechatai/app/BridgeController.kt`（HTTP 路由与鉴权、debug 接口）
7. `app/src/main/java/com/wechatai/app/core/agent/PromptBuilder.kt`（系统提示词/用户提示词）
8. `app/src/main/java/com/wechatai/app/core/llm/Llm.kt`（LLM 客户端与消息结构：**目前只支持文本**）
9. `app/src/main/java/com/wechatai/app/core/config/Config.kt`（设置结构/默认 provider/触发规则/工具权限）
10. `app/src/main/java/com/wechatai/app/data/WeChatAiDb.kt`（SQLite schema，v1，onUpgrade 为空）
11. `plugin/WeChatAI/main.java`（入口回调）
12. `plugin/WeChatAI/src/Service.java`（**消息入口/过滤/队列/worker**，文本门在 wcaiOnHandleMsg）
13. `plugin/WeChatAI/src/Bridge.java`（事件组装、HTTP、回复处理、唤醒锁）
14. `plugin/WeChatAI/src/Config.java`（插件 config.prop 键）
15. `plugin/WeChatAI/src/Http.java`（纯文本 HTTP 客户端；BeanShell 兼容注意点）
16. `test/plugin-harness/src/harness/MockMsg.java`（测试用消息对象：目前 isText 恒 true）
17. `test/plugin-harness/src/harness/Harness.java`（插件仿真测试入口/断言）
18. `tools/install_on_target.sh`、`tools/build_plugin.py`、`tools/check_target.sh`

### 1.3 App 其余文件的职责（无需全读）

- `AppContainer.kt`：状态/日志/桥生命周期/记忆巩固调度/设置仓库
- `core/agent/Consolidator.kt`：L2 摘要 + L1 记忆提取 + L3 态度 + L4 人格反思（**提示词近期修过：只提取对方事实**）
- `core/agent/PromptBuilder.kt` / `ToolProtocol.kt` / `ReplySanitizer.kt`
- `core/persona/PersonaEngine.kt`：人格/态度有界演化（单步上限）
- `core/memory/*`：AgentStore 接口、SQLite 实现、检索
- `core/tools/Tools.kt`：工具注册/权限/限频/审计
- `service/AgentService.kt`：FGS（类型 dataSync，targetSdk 34）
- `service/WakeReceiver.kt / WakeService.kt`：被插件唤醒（兜底）
- `data/SettingsRepository.kt`：设置持久化（token 等）
- `ui/*`：Compose 界面（改功能通常不需要动）
- `deploy/PluginDeployer.kt`：App 内一键部署插件/导出 zip

---

## 2. 运行架构与协议（开发图片消息必须理解）

```
微信(WeChat 8.0.65, 进程内 LSPosed+WAuxiliary)
  └─ 插件 main.java onHandleMsg(MSG) → Service.wcaiOnHandleMsg
       ├─ 仅文本: if (!m.isText()) return;   ← 图片/表情包在此被丢弃（本次要改）
       ├─ 命令处理（自己发出的消息 → /ai 命令）
       ├─ 触发过滤（whitelist/keyword/all、群 at_me、限频、静音、去重）
       └─ 放入 LinkedBlockingQueue → worker 线程
            └─ Bridge.wcaiDispatchToApp：确保 App 唤醒(ensure) → 持唤醒锁 → 组装事件 JSON
                 → HTTP POST 127.0.0.1:18765/v1/event（Header X-WCAI-Token）
App(com.wechatai.app, FGS 常驻)
  └─ LocalHttpServer → BridgeController（鉴权/限频）→ BridgeJson.eventFromRoot
       → AgentEngine.handleEvent：去重→存 L0→检索记忆/摘要/态度→PromptBuilder
       → LLM(OpenAI/Anthropic/Gemini) → 回复 → JSON action=reply
       → 插件解析 reply → sendText(talker, text) → 微信
```

### 2.1 HTTP 协议（v1）

- 地址：`http://127.0.0.1:18765`，Header：`X-WCAI-Token: <App 设置里的 bridge.token>`（插件 config.prop 的 `wcai_bridge_token`）。
- 路由：
  - `GET /v1/ping`（状态/插件最后在线）
  - `GET /v1/plugin/config`（插件拉配置）
  - `POST /v1/event`（聊天事件→回复）
  - `POST /v1/heartbeat`（心跳）
  - `GET /` 或 `/health`（HTML 状态页）
  - **仅 debug 构建**：`POST /v1/debug/settings`（写完整 AppSettings JSON）、`GET /v1/debug/state`、`POST /v1/debug/consolidate`、`POST /v1/debug/reflect`、`POST /v1/debug/reset`（清空数据）
- 事件 JSON（插件端组装在 `Bridge.wcaiBuildEvent`）：
```json
{"protocol":1,"event_id":"evt-<msgId>-<createTime>","plugin_version":"1.0.4",
 "host":{"ver_name":"8.0.65","ver_code":"2940","login_wxid":"...","device":"..."},
 "message":{"msg_id":123,"talker":"wxid_xxx","sender":"wxid_xxx","sender_name":"昵称",
            "is_group":false,"is_at_me":false,"text":"...","create_time":1795...},
 "history":[{"...":"可选历史"}],
 "extra":{}}
```
- 回复 JSON（App 返回）：`{"ok":true,"action":"reply|skip|error","reply":{"text":"...","parts":["..."],"delay_ms":600},"engine":{...}}`；`skip` 带 `reason`（duplicate/paused/rate_limited…）。
- **兼容性原则**：新增字段必须可选；旧 App 忽略未知字段，旧插件不带字段时 App 按文本处理；不要破坏文本链路。

### 2.2 插件配置（config.prop，位于插件目录）

键：`wcai_bridge_host/port/token`、`wcai_enabled`、`wcai_trigger_mode`（all/keyword/whitelist）、`wcai_whitelist_users`、`wcai_keyword`、`wcai_group_enabled`、`wcai_group_trigger_mode`（at_me/all…）、`wcai_rate_limit`、`wcai_blacklist_*`、`wcai_sync_from_app`、`wcai_trace_enabled`（默认 false）、`wcai_selftest_send` 等；App 设置里的 triggers 会通过 `/v1/plugin/config` 同步覆盖（除 trace/selftest 等本地键）。

### 2.3 App 数据库（`/data/data/com.wechatai.app/databases/wechatai.db`）

表：`messages`（_id,msg_id,talker,sender,sender_name,is_self,text,create_time,event_id）、`memories`、`summaries`、`persona`、`evolutions`、`attitudes`、`tool_audit`、`kv`。schema v1，`onUpgrade` 为空（**加图片字段需 DB_VERSION+1 并写迁移**；也可先用 text 占位规避迁移）。

---

## 3. 环境与命令（直接复制可用）

- JDK：`C:/Program Files/HBuilderX.4.76.2025082103/HBuilderX/plugins/amazon-corretto`
- Android SDK：`D:/WeChatAI_Mobile/toolchain/android-sdk`
- Python：`D:/Python/python.exe`（或 `python`）
- adb 已加入 PATH；目标设备当前序列号 `8d70e509`（USB 连接；**设备有锁屏密码，需用户手动解锁**）
- 目标机：OnePlus PJZ110 / Android 17 (SDK 37) / KernelSU + Zygisk LSPosed / 微信 8.0.65 / WAuxiliary 1.2.7.r1499
- App 包名：`com.wechatai.app`；APK 版本 1.0.0（versionCode 1，targetSdk 34，minSdk 26）
- 插件目录：`/sdcard/Android/media/com.tencent.mm/WAuxiliary/Plugin/WeChatAI/`
- 插件当前版本：1.0.4；交付物：`dist/WeChatAI-App-1.0.0-debug.apk`（sha256 bf56eec…）、`dist/WeChatAI-Plugin-1.0.4.zip`（sha256 2aa762b…）

构建 + 单测 + 打包（等价 resume.sh）：
```bash
cd D:/WeChatAI_Mobile
export JAVA_HOME='C:/Program Files/HBuilderX.4.76.2025082103/HBuilderX/plugins/amazon-corretto'
export ANDROID_HOME='D:/WeChatAI_Mobile/toolchain/android-sdk'
./gradlew :app:testDebugUnitTest :app:assembleDebug --no-daemon
python tools/build_plugin.py          # 生成 dist/WeChatAI-Plugin-<version>.zip
```

插件仿真测试（改插件必跑）：
```bash
bash test/plugin-harness/run.sh mock   # BeanShell JVM 仿真（Harness 内置 22 项断言）
```

真机部署：
```bash
bash tools/install_on_target.sh   # 安装 APK + 推送插件（脚本在无 root 本地设备未验证，失败按 docs/03 手动）
bash tools/check_target.sh        # 只读检查（PASS/WARN/FAIL）
```
**插件更新（关键坑）**：WAuxiliary 会缓存已编译脚本。只改 `src/*.java` 不生效！必须：
1) 升 `info.prop version`；2) 改 `main.java`（加一行注释即可强制重编译）；3) 整目录重推（或 `tools/install_on_target.sh`）；4) 强制停止并重启微信；5) 确认 plugin.log 出现新版本号并收到心跳。
微信侧还需：微信→设置→WAuxiliary→插件→插件设置，打开「插件总开关」，再单独启用 WeChatAI，重启微信。

App 调试接口（本机 PC）：
```bash
adb forward tcp:18765 tcp:18765
TOKEN=$(adb shell run-as com.wechatai.app cat /data/data/com.wechatai.app/shared_prefs/wechatai_settings.xml | grep -o 'X-WCAI[^<]*' | head -1)  # 或见下方备用法
# 更稳妥：token 在 shared_prefs 的 JSON 里，直接看文件
adb shell run-as com.wechatai.app cat /data/data/com.wechatai.app/shared_prefs/wechatai_settings.xml
curl -H "X-WCAI-Token: $TOKEN" http://127.0.0.1:18765/v1/ping
curl -H "X-WCAI-Token: $TOKEN" http://127.0.0.1:18765/v1/debug/state
```
外部 Mock LLM（PC 上）：
```bash
python tools/mock_llm.py 19090        # OpenAI 兼容 mock，含工具/巩固/反思响应
adb reverse tcp:19090 tcp:19090
# 然后 POST /v1/debug/settings 把 provider 指向 http://127.0.0.1:19090/v1
```
真机 E2E（需要 App 已安装、adb forward、mock）：
```bash
python tools/e2e_test.py     # 33 项检查（含插件↔App 集成）
```

日志：
- 插件日志：`/sdcard/Android/media/com.tencent.mm/WAuxiliary/Plugin/WeChatAI/plugin.log`（WA 写，可能延迟刷盘）
- 插件 trace：`.../WAuxiliary/Cache/wcai_trace.log`（需 config.prop `wcai_trace_enabled=true`，默认关闭；默认关闭是为了避免 sdcard I/O 拖慢消息路径）
- App 日志：App 内「运行日志」；DB 可用 root 拷贝查看（见 §2.3）

---

## 4. 现有关键实现细节（改图片/表情包前必读）

### 4.1 插件侧（BeanShell）

- 入口：`main.java onHandleMsg(Object msgInfoBean)` → `Service.wcaiOnHandleMsg`。
- **文本门**（要改的位置）：`Service.wcaiOnHandleMsg` 开头：
  ```java
  boolean isText = false;
  try { isText = m.isText(); } catch (Throwable t) { return; }
  if (!isText) return;              // ← 图片/表情包在这个 return 被丢弃
  String content = m.getContent();  // 文本内容
  ```
- 之后：`isSend`（自己发的→命令）、`wcaiEnabled`、静音、群/私聊、`wcaiShouldTrigger`、`wcaiRateAllowed`、去重 `wcaiSeenMsg`，然后组装 job（kind/talker/sender/content/is_group/is_at_me/msg_id/create_time）放队列。
- worker 线程（`wcaiWorker`）→ `Bridge.wcaiDispatchToApp`：
  1) `wcaiEnsureAppAwake()`（先 ping；失败才异步发唤醒广播）；
  2) 取 PARTIAL_WAKE_LOCK（v1.0.4 新增，防 ColorOS 在等回复窗口冻结微信）；
  3) `wcaiBuildEvent` 组装 JSON → `wcaiHttpPost("/v1/event", ..., 180000)`；
  4) `wcaiHandleAppResponse` 解析 reply/parts → `sendText(talker, text)`；
  5) finally 释放唤醒锁。
- BeanShell 兼容禁忌（踩过坑）：方法参数不能加 `final`；不要用 `try { return ...; } finally {}`（会让方法变成 void）；**不要用 `byte[]`/`char[]` 作为脚本方法参数**（WA 运行时出现 `ClassCastException: Cannot cast primitive value to object type [B`）——HTTP 客户端已改为纯文本逐字符读写；`hostContext.sendBroadcast` 在部分状态会卡住，已放到独立线程 join(1200ms) 里兜底。
- 测试用 MockMsg 目前 `isText() 恒 true`，需扩展 `isImage()/isEmoji()/getImageMsg()` 才能覆盖新分支。

### 4.2 App 侧

- `BridgeJson.eventFromRoot` 解析 `message.*` 到 `ChatEvent`（`core/model/Models.kt`，字段见 §2.1）。新增 `msg_type/media_path` 时在此加 `optString`（可选、默认 "text"）。
- `AgentEngine.handleEvent`：paused/configured/dedupe 检查 → `store.appendMessages(入站)` → 检索 memory/summary/attitude → `PromptBuilder.buildSystem` → LLM（`ToolProtocol` 处理工具调用）→ 存回复 → 返回 reply。图片事件应在此把占位文本（如 `[图片]`）当作消息文本走完整链路。
- `PromptBuilder`：系统提示词中会包含摘要/记忆/态度/人格/工具说明。Phase A 需要加一句“对方可能发送图片/表情包，系统只给了占位标记，不要编造图片细节”。
- `Llm.kt`：`LlmMessage(role, content: String)` 目前纯文本；Phase B 需扩展多模态（OpenAI `content: [{type:"text"},{type:"image_url",...}]`；Anthropic/Gemini 各自格式），ProviderConfig 增加视觉能力字段/独立 vision provider。
- `WeChatAiDb`：`DB_VERSION` schema v1，`onUpgrade` 空。增字段需迁移；或 Phase A 不动 DB，把 `[图片]` 存进 text（推荐先这样，最小改动）。

### 4.3 触发/安全现状态

- 触发模式：`whitelist`，仅 `wxid_lj6mn43zqmhi29`（用户第二账号，昵称「渚」）。测试账号由用户控制，**不要改成 all**。
- 插件已启用：WA 插件总开关 + WeChatAI 单插件开关（WA 默认总开关关闭，必须在 UI 里开）。
- 后台存活：ColorOS 需把 **微信** 和 **WeChatAI App** 的耗电管理都设为「完全允许后台行为」；已设置。我们临时还改过屏幕设置（`settings put system screen_off_timeout 600000`、`svc power stayon true`），测试结束应恢复。
- 模型：DeepSeek（OpenAI 兼容，deepseek-chat）当前配置在设备 App 内，Key 是用户临时提供的，用户将删除/更换；**任何文档/代码/仓库都不要写 Key**。
- 记忆巩固提示词已修：只提取对方（用户）事实、不提取 AI 自述；单元测试 `ConsolidatorTest.extractPromptOnlyUsesPeerMessages`。

---

## 5. 新功能需求：图片 / 表情包消息

### 5.1 目标（建议分阶段）

**Phase A（先做，零额外 API 成本，推荐交付）**
1. 插件识别非文本消息：`m.isImage()` / `m.isEmoji()`（以及可选 voice/file）；
2. 图片消息：下载图片（WA API：`downloadImg(m.getImageMsg(), cacheDir + "/wcai_img_" + md5 + ".jpg")`），事件中带 `msg_type="image"`、`media_path=<本地路径>`，文本占位 `[图片]`；
3. 表情包：事件带 `msg_type="emoji"`，文本占位 `[表情包]`（WA 没有读表情包内容的接口，只能标记）；
4. App 端把占位文本当作消息文本处理并在提示词里说明；AI 以文字回应（不承诺"看懂"图片）。
5. 触发规则沿用（白名单/限频/群 at_me 等）；命令（`/ai ...`）仍只对文本生效。
6. 版本：插件 1.0.5；App 1.0.1（如改 App）；协议 v1 加可选字段；测试 + 文档 + dist 更新。

**Phase B（可选，需用户提供视觉模型 API）**
- 插件下载图片后，App 将本地图片编码为 data URL / multipart，调用**多模态模型**（Qwen-VL / GPT-4o-mini / Gemini Flash 等；DeepSeek deepseek-chat 不支持图片）；
- 扩展 `LlmMessage` 为多模态内容；新增 ProviderConfig 视觉开关或独立 vision provider；
- 表情包可先用视觉模型描述其画面，再把描述作为上下文；
- 注意：费用、隐私（图片上传第三方）、失败降级到 Phase A 占位。

**Phase C（更远）**：语音 ASR、文件文本提取、AI 主动发表情包/图片（WA 有 `sendImage`/`sendEmoji`）。

### 5.2 建议改动点清单（按文件）

**插件**
- `Service.java`：在文本门之前/之后分流；非文本消息也走 `wcaiShouldTrigger`（whitelist 判断 sender；群聊 @me 对图片如何判定需明确——建议图片仅在私聊/群 @ 时触发）；job 增加 `msg_type`、`media_path`（可选）。
- `Bridge.java`：`wcaiBuildEvent` 的 `message` 对象新增 `msg_type`、`media_path`（可选，旧 App 忽略）；`wcaiDispatchToApp` 签名与 worker 参数传递同步改；图片下载在 worker 或入口完成，路径放 cacheDir。
- `Config.java`：可选开关（如 `wcai_allow_media=true`）与图片最大尺寸/超时。
- `main.java`：仅版本注释变更（配合缓存刷新）。
- `info.prop`：version 1.0.5。
- Mock：`test/plugin-harness/src/harness/MockMsg.java` 增加 `isImage()/isEmoji()/getImageMsg()`（返回模拟 md5/url），`Harness.java` 增加“图片消息触达 App”“表情包标记”断言；`mock_prelude.bsh` 可能需要 stub `downloadImg`。

**App**
- `Models.kt`：`ChatEvent` 增 `msgType: String = "text"`、`mediaPath: String? = null`、`mediaMime: String? = null`；`StoredMessage` 可选加 `msgType/mediaPath`（不迁移则不入库路径）。
- `BridgeJson.kt`：解析 `message.msg_type`、`message.media_path`（默认 text/空）。
- `AgentEngine.kt`：入站文本 = 占位（如 `[图片]`），其余流程不变；把原始 mediaPath 传给 prompt/存储（Phase B）。
- `PromptBuilder.kt`：Phase A 加“图片/表情包只有占位标记，不可编造画面细节”；Phase B 加图片说明。
- `Llm.kt`：仅 Phase B 需要多模态。
- `WeChatAiDb.kt`：Phase B 需要持久化 mediaPath 时加迁移（DB_VERSION+1）。
- 测试：`AgentEngineTest` 增加图片占位事件→reply；`BridgeJson` 单测（`CoreTest`）；E2E `tools/e2e_test.py` 增加图片事件用例（若插件同时改）。

**验收（DoD）**
- 单元测试全绿；插件 harness 全绿；App 真机安装新版本、插件 1.0.5 加载（plugin.log 版本号+心跳）；
- 用户第二账号发图片/表情包 → 微信收到 AI 文字回应（Phase A），且文本消息回归测试通过；
- 更新 `docs/03/04/06/07`、`HANDOFF_NEXT.md` 状态、`dist/`；不提交任何 Key/token。

---

## 6. 安全 / 隐私 / 风险（审查重点）

- App 是 **debug APK**：`debuggable=true`、`allowBackup=true`、`/v1/debug/*` 可写设置/清空数据；仅限本机调试，release 需关闭。
- 桥接 token 明文在插件 `config.prop`（外部存储可读）和 App shared_prefs；HTTP 仅绑定 127.0.0.1，无 TLS。
- 用户提供的临时大模型 API Key 在 App shared_prefs（明文）；当前设备上有 DeepSeek 临时 Key，用户将删除/轮换；**不要写入仓库/文档**。
- 微信自动化有风控风险：仅白名单测试联系人；避免高频/群发；用户已知账号限制风险的提示。
- 部署依赖设备已有 root + Zygisk + LSPosed + WAuxiliary；本 App 不新增 root，但 WAuxiliary 本身是 hook 框架，ColorOS 风险列表会记录相关包，debug 包可调试性也是痕迹。
- 隐私：聊天内容会发送到用户配置的大模型 API；图片 Phase B 会上传图片到视觉 API，需要用户明确同意。

---

## 7. 当前交付状态（2026-11-25 00:05 收尾后）

**设备已恢复到"普通可使用"状态（开发暂停、不会自动回复）：**

- App 1.0.0（debug）仍安装，但已 **force-stop**；`autoStart=false`（重启不会自启）；无前台服务通知。
- **自动回复已关闭**：`paused=true`、`agent.autoReplyEnabled=false`、`triggers.enabled=false`。
- **App 内大模型 Key 已清空**（用户已在 DeepSeek 控制台删除临时 Key；`provider.apiKey=""`）。
- **测试数据已清空**：messages/memories/summaries/attitudes 全部 0，persona 回到初始 v1（`/v1/debug/reset`）。
- 插件 v1.0.4 仍安装且 WAuxiliary 侧启用，但插件配置 `wcai_enabled=false`（已从 App 同步），不会处理/回复任何消息；白名单配置仍保留（wxid_lj6mn43zqmhi29）、trace 关闭。
- 设备设置恢复：`screen_off_timeout=30000`、`svc power stayon false`；adb forward/reverse 已清空。
- ColorOS 电池设置保留：微信 + WeChatAI 均「完全允许后台行为」（下次开发需要，勿取消）。
- 微信本身可正常使用；手机仍有锁屏密码，开发时需用户解锁。
- 已知限制：
  - 极短时间连发多条微信消息时，WA 回调可能丢个别消息（实测 3/4）；建议测试间隔发送。
  - L1 记忆提取偶发漏（摘要能包含，如"杭州出差"）；可在后续调提取提示/阈值。
  - 插件 log 刷盘有延迟；trace 默认关闭（开启会增加 sdcard I/O）。
  - 图片/表情包完全不支持（本次新功能）。
  - release 打包/签名/加固未做；`docs/08-final-report.md` 未写。
- 交付物 sha256：
  - `dist/WeChatAI-App-1.0.0-debug.apk` = bf56eecf6adff7e934a2e1355079e9e52b1053386aad436b17f3e4932fe72daa
  - `dist/WeChatAI-Plugin-1.0.4.zip` = 2aa762b7e4bfeb8d36ca60cce12c0e3989aa2a93bb038f1932c6f3aeae193f95

### 7.1 下次开发前如何"重新启用"（必须按顺序）

1. 用手机桌面打开 `WeChatAI` App（启动即会自动拉起前台服务与本地桥接）。
2. 在 App「设置 → 大模型」填写**用户新提供的 API Key**（或先用 Mock LLM：`python tools/mock_llm.py 19090` + `adb reverse tcp:19090 tcp:19090`，再在 App 里配 `http://127.0.0.1:19090/v1`）。
3. 打开自动回复与触发器：`paused=false`、`agent.autoReplyEnabled=true`、`triggers.enabled=true`；如需开机自启再把 `autoStart=true`；触发规则保持 whitelist（仅测试账号）即可。
4. 在电脑上重建桥接映射：`adb forward tcp:18765 tcp:18765`，取 token 后 `GET /v1/ping` 确认 `engine=ready`。
5. **重启一次微信**，让插件重新同步 App 配置（config.prop 的 `wcai_enabled` 会变回 true），并确认 plugin.log 出现 `已加载` + 心跳。
6. 之后按 §5 开始图片/表情包功能开发；每次改插件遵守 §3 的缓存刷新流程。

---

## 8. 新会话启动检查清单

1. `cd D:/WeChatAI_Mobile && git log --oneline -3 && git status`（确认干净、HEAD 67ff886+）
2. `adb devices`（应看到 8d70e509；若设备锁屏需请用户解锁）
3. 构建：见 §3 命令；先跑 `./gradlew :app:testDebugUnitTest` 确认基线绿
4. 桥接：`adb forward tcp:18765 tcp:18765` + 取 token + `/v1/ping`
5. 插件：`adb shell ... cat plugin.log` 看是否加载 + 心跳；改插件后按 §3 缓存坑重推
6. 开始实现：先输出阅读文件清单与计划，再改代码；每完成一个阶段跑单测/harness/真机验证