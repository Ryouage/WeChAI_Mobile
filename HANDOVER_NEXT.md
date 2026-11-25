# WeChatAI 项目交接文档（下一阶段：Phase B 视觉 / 图片传输）

> 版本：2026-11-25 18:50（Phase A 图片/表情包支持已完成并真机验收；工作区已清理，准备 Phase B）
> 用途：新会话开发者 + 代码审查 agent 的**唯一入口文档**。先读完本文，再按第 1.2 节“必读文件”清单定点阅读；**不要遍历整个仓库**。
> 下一阶段开发提示词：**`docs/prompts/phase-b-dev.md`**（直接整段复制到新对话）。
> 本文之外不需要读的材料：`app/build/`（已清理）、`toolchain/`、`reports/`、`docs/01~07`（可选）、工作区根目录任何点文件。

---

## 0. 一句话现状

已完成：Android App（大脑）+ WAuxiliary 插件（双手）的个人微信 AI 智能体。链路 = 微信消息 → 插件 → 本机 HTTP 桥(127.0.0.1:18765) → App → 大模型 → 回复 → 插件 → 微信。

**本阶段（Phase A）已完成**：图片消息、表情包消息不再被插件过滤；插件识别 `isImage()/isEmoji()`，以占位文本 `[图片]/[表情包]` + 可选 `msg_type` 字段上报，App 把占位文本走完整链路（ChatEvent → BridgeJson → AgentEngine → PromptBuilder → LLM），提示词明确“只有占位标记、看不到画面、不要编造”，L1 记忆不提取纯占位消息。真机验收通过：第二账号发图片/表情包/文本，均在 ~700ms 内收到 AI 文字回复（2026-11-25 18:33）。

**尚未完成（Phase B，需用户提供视觉模型 API）**：App 侧把图片交给多模态模型。由于 WA `downloadImg` 与 BeanShell 多线程不兼容，Phase A **不下载图片**；Phase B 的图片传输方案见 §5。

**版本**：App **1.0.1**（versionCode 2，debug）/ 插件 **1.0.8** / 协议 **v1**（新增字段全可选，向后兼容）。

---

## 1. 仓库地图与必读文件

工作区：`D:/WeChatAI_Mobile`（Windows + Git Bash/MSYS；命令里的绝对设备路径前加 `MSYS_NO_PATHCONV=1`）。

### 1.1 目录职责

| 路径 | 职责 | 何时读 |
|---|---|---|
| `HANDOVER_NEXT.md` | 本文 | 必读 |
| `app/` | Android App（Kotlin/Compose） | 必读关键文件见下 |
| `plugin/WeChatAI/` | WAuxiliary 插件（BeanShell：main.java + src/*.java） | 必读 |
| `test/plugin-harness/` | 插件 JVM 仿真测试（BeanShell + MockHost，37 断言） | 改插件时读 |
| `tools/` | 构建/部署/测试脚本、Mock LLM | 用到时读 |
| `docs/` | 01 架构、02 桥接协议、03 安装、04 记忆人格、05 工具安全、06 测试、07 限制 | 选读（细节权威文档） |
| `dist/` | 交付物：debug APK + 插件 zip | 发布时更新 |
| `reports/` | 真机验收截图证据（gitignored） | 只用来看证据，不要读 |
| `resume.sh` | 一键构建+单测+插件打包 | 必读命令 |

### 1.2 必读文件（按阅读顺序）

1. `app/build.gradle.kts`（版本、SDK、依赖、preBuild 同步插件 assets）
2. `app/src/main/AndroidManifest.xml`（FGS、权限、WakeReceiver/WakeService、BootReceiver）
3. `app/src/main/java/com/wechatai/app/core/model/Models.kt`（**ChatEvent 的 msgType/mediaPath** / StoredMessage / 记忆结构）
4. `app/src/main/java/com/wechatai/app/core/bridge/BridgeJson.kt`（**协议解析：msg_type/media_path 可选字段**）
5. `app/src/main/java/com/wechatai/app/core/agent/AgentEngine.kt`（**事件处理主流程**；占位文本即消息文本）
6. `app/src/main/java/com/wechatai/app/BridgeController.kt`（HTTP 路由/鉴权/debug 接口；ping 版本取 BuildConfig）
7. `app/src/main/java/com/wechatai/app/core/agent/PromptBuilder.kt`（系统提示词；**本条消息媒体说明 + 禁止编造**）
8. `app/src/main/java/com/wechatai/app/core/agent/Consolidator.kt`（**L1 提取跳过纯占位消息**）
9. `app/src/main/java/com/wechatai/app/core/llm/Llm.kt`（LLM 客户端与消息结构：**目前只支持文本，Phase B 扩展**）
10. `app/src/main/java/com/wechatai/app/core/config/Config.kt`（设置结构；Phase B 加视觉 Provider）
11. `app/src/main/java/com/wechatai/app/data/WeChatAiDb.kt`（SQLite schema v1，onUpgrade 为空；媒体不落库）
12. `plugin/WeChatAI/main.java`（入口回调 + **构建注释行（配合版本强制重编译）**）
13. `plugin/WeChatAI/src/Service.java`（**消息入口/非文本分流/单线程 worker/定时 tick**）
14. `plugin/WeChatAI/src/Bridge.java`（事件组装、HTTP、回复处理、唤醒锁、history 归一化）
15. `plugin/WeChatAI/src/Config.java`（插件 config.prop 键）
16. `plugin/WeChatAI/src/Http.java`（纯文本 HTTP 客户端；BeanShell 兼容注意点）
17. `test/plugin-harness/src/harness/MockMsg.java`（测试用消息对象：text/image/emoji/voice/file）
18. `test/plugin-harness/src/harness/Harness.java`（插件仿真测试入口/37 断言）
19. `test/plugin-harness/src/android/os/PowerManager.java`（**JVM stub；缺它 harness 会 loadJava 失败**）
20. `tools/install_on_target.sh`、`tools/build_plugin.py`、`tools/check_target.sh`

### 1.3 App 其余文件的职责（无需全读）

- `AppContainer.kt`：状态/日志/桥生命周期/记忆巩固调度/设置仓库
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

## 2. 运行架构与协议

```
微信(WeChat 8.0.65, 进程内 LSPosed+WAuxiliary)
  └─ 插件 main.java onHandleMsg(MSG) → Service.wcaiOnHandleMsg
       ├─ 文本：命令(/ai) / 触发过滤 / 去重 / 限频
       ├─ 图片：isImage() → msg_type=image，文本占位 [图片]（Phase A 不下载）
       ├─ 表情包：isEmoji() → msg_type=emoji，文本占位 [表情包]
       ├─ 语音/文件/视频：只识别、不触发（保持原有过滤）
       └─ 放入 LinkedBlockingQueue → 单 worker 线程（poll 60s 空闲 tick 做心跳/同步）
            └─ Bridge.wcaiDispatchToApp：确保 App 唤醒(ensure) → 持唤醒锁 → 组装事件 JSON
                 → HTTP POST 127.0.0.1:18765/v1/event（Header X-WCAI-Token）
App(com.wechatai.app, FGS 常驻)
  └─ LocalHttpServer → BridgeController（鉴权/限频）→ BridgeJson.eventFromRoot
       → AgentEngine.handleEvent：去重→存 L0→检索记忆/摘要/态度→PromptBuilder（含媒体说明）
       → LLM(OpenAI/Anthropic/Gemini) → 回复 → JSON action=reply
       → 插件解析 reply → sendText(talker, text) → 微信
```

### 2.1 HTTP 协议（v1）

- 地址：`http://127.0.0.1:18765`，Header：`X-WCAI-Token: <App 设置里的 bridge.token>`（插件 config.prop 的 `wcai_bridge_token`）。
- 路由：`GET /v1/ping`、`GET /v1/plugin/config`、`POST /v1/event`、`POST /v1/heartbeat`、`GET /` / `/health`；仅 debug 构建：`POST /v1/debug/settings`、`GET /v1/debug/state`、`POST /v1/debug/consolidate`、`POST /v1/debug/reflect`、`POST /v1/debug/reset`。
- 事件 JSON（插件端组装在 `Bridge.wcaiBuildEvent`）：

```json
{"protocol":1,"event_id":"evt-<msgId>-<createTime>","plugin_version":"1.0.8",
 "host":{"ver_name":"8.0.65","ver_code":"2940","login_wxid":"...","device":"..."},
 "message":{"msg_id":123,"talker":"wxid_xxx","sender":"wxid_xxx","sender_name":"昵称",
            "is_group":false,"is_at_me":false,"text":"[图片]","msg_type":"image","create_time":1795...},
 "history":[{"...":"可选历史，图片/表情已归一化为占位"}],
 "extra":{}}
```

- **Phase A 的新增可选字段**（协议 v1 向后兼容）：
  - `msg_type`：`text`（缺省）| `image` | `emoji`；未知值 App 按 text 处理。
  - `media_path`：**Phase A 不产生**（不下载图片），字段保留给 Phase B；App 可忽略。
  - `text` 仍必填：图片固定 `[图片]`、表情包固定 `[表情包]`；旧 App 的 `text required` 校验天然通过，旧插件不带字段时新 App 按 text。
- 回复 JSON：`{"ok":true,"action":"reply|skip|error","reply":{"text":"...","parts":["..."],"delay_ms":600},"engine":{...}}`；`skip` 带 `reason`（duplicate/paused/rate_limited…）。
- **兼容性原则**：新增字段必须可选；旧 App 忽略未知字段，旧插件不带字段时 App 按文本处理；不要破坏文本链路。

### 2.2 插件配置（config.prop）

键：`wcai_bridge_host/port/token`、`wcai_enabled`、`wcai_trigger_mode`（all/keyword/whitelist/prefix）、`wcai_whitelist_users`、`wcai_keyword`、`wcai_group_enabled`、`wcai_group_trigger_mode`（at_me/all…）、`wcai_rate_limit`、`wcai_blacklist_*`、`wcai_sync_from_app`、`wcai_trace_enabled`（默认 false）、`wcai_selftest_send` 等；App 设置里的 triggers 会通过 `/v1/plugin/config` 同步覆盖（除 trace/selftest 等本地键）。Phase A 未新增 config 键。

### 2.3 App 数据库（`/data/data/com.wechatai.app/databases/wechatai.db`）

表：`messages`（_id,msg_id,talker,sender,sender_name,is_self,text,create_time,event_id）、`memories`、`summaries`、`persona`、`evolutions`、`attitudes`、`tool_audit`、`kv`。**schema 仍为 v1，onUpgrade 为空**：图片/表情包只以占位文本入库，`msg_type/media_path` 不落库；Phase B 若要持久化图片路需要 DB_VERSION+1 并写迁移。

---

## 3. 环境与命令（直接复制可用）

- JDK：`C:/Program Files/HBuilderX.4.76.2025082103/HBuilderX/plugins/amazon-corretto`
- Android SDK：`D:/WeChatAI_Mobile/toolchain/android-sdk`
- Python：`D:/Python/python.exe`（或 `python`）
- adb 已加入 PATH；目标设备序列号 `8d70e509`（USB；**设备有锁屏密码，真机操作前确认已解锁**）
- 目标机：OnePlus PJZ110 / Android 17 (SDK 37) / KernelSU + Zygisk LSPosed / 微信 8.0.65 / WAuxiliary 1.2.7.r1499.4dcd678
- App 包名：`com.wechatai.app`；**App 1.0.1（versionCode 2，targetSdk 34，minSdk 26）**
- 插件目录：`/sdcard/Android/media/com.tencent.mm/WAuxiliary/Plugin/WeChatAI/`；**插件 1.0.8**
- 交付物：
  - `dist/WeChatAI-App-1.0.1-debug.apk` sha256 `4e911fbbdf8f2e78f6c8ce481a85a30a9aa4ba552b383c16d80e44b4e1944aca`
  - `dist/WeChatAI-Plugin-1.0.8.zip` sha256 `58f8a1f11870ad1d17b00f010c4ebefeb4023255b183eccd5ec8bcaf0e45b32c`

构建 + 单测 + 打包（等价 resume.sh）：
```bash
cd D:/WeChatAI_Mobile
export JAVA_HOME='C:/Program Files/HBuilderX.4.76.2025082103/HBuilderX/plugins/amazon-corretto'
export ANDROID_HOME='D:/WeChatAI_Mobile/toolchain/android-sdk'
./gradlew :app:testDebugUnitTest :app:assembleDebug --no-daemon
python tools/build_plugin.py          # 生成 dist/WeChatAI-Plugin-<version>.zip
```
> 工作区已清理（2026-11-25）：`app/build/`、`.gradle/`、`.kotlin/`、`app/src/main/assets/`（preBuild 会重新生成插件 assets）、`test/plugin-harness/out/`、旧 `*.log` 均已删除。**第一次构建会重新生成这些目录，属正常现象**；`dist/`、`toolchain/`、`reports/`、`research/`、`local.properties` 保留。

插件仿真测试（改插件必跑，当前 **37/37**）：
```bash
bash test/plugin-harness/run.sh mock   # BeanShell JVM 仿真（Harness 37 项断言）
```

真机部署：
```bash
bash tools/install_on_target.sh   # 安装 APK + 推送插件（失败按 docs/03 手动）
bash tools/check_target.sh        # 只读检查（PASS/WARN/FAIL）
```

**插件更新（关键坑，实测两次踩中）**：
WAuxiliary **按 `info.prop` 的 version 缓存已编译插件**。只改 `src/*.java` 或 `main.java` 不升版本，重启微信后仍运行旧代码（本轮 Phase A 调试时 v1.0.5 连续两轮现象完全一致）。必须：
1) 升 `info.prop` 的 version；2) 改 `main.java`（加/改一行注释即可）；3) 整目录重推（或 `tools/install_on_target.sh`）；4) 强制停止并重启微信；5) 确认 plugin.log 出现新版本号与心跳/配置同步。

微信侧还需：微信→设置→WAuxiliary→插件→插件设置，打开「插件总开关」，再单独启用 WeChatAI，重启微信。

App 调试接口（本机 PC）：
```bash
adb forward tcp:18765 tcp:18765
# token 在 App shared_prefs 的 settings_json 里：
MSYS_NO_PATHCONV=1 adb shell run-as com.wechatai.app cat /data/data/com.wechatai.app/shared_prefs/wechatai_settings.xml
curl -H "X-WCAI-Token: <TOKEN>" http://127.0.0.1:18765/v1/ping
curl -H "X-WCAI-Token: <TOKEN>" http://127.0.0.1:18765/v1/debug/state
```
外部 Mock LLM（PC 上；**清理后已停止，需要时按下面命令启动**）：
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
- 插件 trace：`.../WAuxiliary/Cache/wcai_trace.log`（需 config.prop `wcai_trace_enabled=true`，默认关闭）
- App 日志：App 内「运行日志」；DB 可用 root 拷贝查看（注意：`adb shell cat` 会被 CRLF 破坏二进制，用 `adb exec-out`）

---

## 4. 现有关键实现细节（改代码前必读）

### 4.1 插件侧（BeanShell）

- 入口：`main.java onHandleMsg(Object msgInfoBean)` → `Service.wcaiOnHandleMsg`。
- **非文本分流**（Service.wcaiOnHandleMsg）：
  - `m.isText()` → 原文本逻辑（命令/触发/去重/限频/入队）；
  - `m.isImage()` → `msg_type=image`、content=`[图片]`；`m.isEmoji()` → `msg_type=emoji`、content=`[表情包]`；
  - 其他（voice/file/video）→ 只 trace 打标、不触发（保持原有过滤行为）；
  - 触发规则：非文本走 `wcaiShouldTrigger(..., isMedia=true)`：私聊沿用 whitelist/all（keyword/prefix 因占位不匹配而不触发）；群聊**仅 @我**（微信图片消息本身无法携带 @，实际基本不触发）；`/ai` 命令仍只对文本生效；自己发出的媒体直接忽略。
  - 图片**不下载**（关键约束，见下），事件里只有 msg_type 与占位文本。
- **单线程 worker（v1.0.8）**：onLoad 只启动一个 worker 线程；worker 用 `LinkedBlockingQueue.poll(60s)` 取任务，空闲 tick 时执行心跳/配置同步（`wcaiRunPeriodicTick`）。**不要新增第二个脚本线程**——BeanShell 解释器锁在脚本方法执行期间持有，多线程会互相永久阻塞（本轮实测：scheduler 线程 sleep 60s 持锁导致 worker 卡死/延迟）。
- worker → `Bridge.wcaiDispatchToApp`：ensure 唤醒 App → PARTIAL_WAKE_LOCK → `wcaiBuildEvent`（含 msg_type）→ POST `/v1/event`（180s）→ `wcaiHandleAppResponse` 解析 reply/parts → `sendText`。
- `wcaiHistoryArray`：历史里的图片/表情归一化为 `[图片]`/`[表情包]`，语音/文件等跳过，避免把微信原始 XML 喂模型。
- **BeanShell 兼容禁忌（踩过坑）**：方法参数不能加 `final`；不要用 `try { return ...; } finally {}`；**不要用 `byte[]`/`char[]` 作为脚本方法参数**（ClassCastException）；`hostContext.sendBroadcast` 可能卡住，需异步 + 限时 join；**不要调用 WA 的 `downloadImg`**（见下）。
- **WA `downloadImg` 不可用**：同步调用会永久阻塞（图片文件写入 WA Cache 但调用不返回）；放后台线程调用会卡在 BeanShell 解释器锁（ANR trace：`Thread-6 Blocked waiting to lock held by Thread-5`），拖死 worker 甚至微信。Phase B 必须绕开它：插件只上报图片 md5/bigImgUrl/key 字符串，由 App 侧下载 + AES 解密。
- `cacheDir` 是 WA 插件缓存目录（`/sdcard/Android/media/com.tencent.mm/WAuxiliary/Cache`），Phase A 未使用；历史遗留的 `wcai_img_*.jpg` 可清理。

### 4.2 App 侧

- `BridgeJson.eventFromRoot` 解析 `message.*` 到 `ChatEvent`：`msgType`（默认 text，白名单 text/image/emoji，非法回落 text）、`mediaPath`（可选，空串→null）；媒体消息若 `text` 为空则用占位兜底。
- `AgentEngine.handleEvent`：paused/configured/dedupe → 存 L0（占位文本）→ 检索 memory/summary/attitude → `PromptBuilder.buildSystem`（`PromptContext.msgType/mediaPath`）→ LLM → 存回复。媒体消息不改变主流程。
- `PromptBuilder`：当 `ctx.msgType != text` 时插入「本条消息的媒体说明」：只有占位标记、看不到画面、**不要编造细节**、可自然回应/请对方描述。
- `Consolidator`：L1 提取的 peerMsgs 过滤纯占位消息（`[图片]`/`[表情包]`/`[语音]`/`[文件]`），避免把占位/编造画面记成长期事实。
- `Llm.kt`：`LlmMessage(role, content: String)` 纯文本；Phase B 需扩展多模态（OpenAI `content:[{type:"text"},{type:"image_url",...}]`；Anthropic/Gemini 各自格式），`ProviderConfig` 增加视觉能力/独立 vision provider。
- `WeChatAiDb`：schema v1，Phase A 未迁移；媒体不落库。
- ping 的 version 已改为 `BuildConfig.VERSION_NAME`。

### 4.3 触发/安全现状态

- 触发模式：**whitelist**，仅 `wxid_lj6mn43zqmhi29`（用户第二账号，昵称「渚」）。测试账号由用户控制，**不要改成 all**。
- 插件已启用：WA 插件总开关 + WeChatAI 单插件开关。
- 后台存活：ColorOS 需把 **微信** 和 **WeChatAI App** 的耗电管理都设为「完全允许后台行为」（已设置，勿取消）。
- 模型：设备 App 当前配置 **Mock LLM**（`http://127.0.0.1:19090/v1`，`adb reverse` 到 PC 的 `tools/mock_llm.py`），**不是真实 Key**；用户真实大模型 Key 仍为空。**任何文档/代码/仓库都不要写 Key/token**。
- 记忆巩固提示词已修：只提取对方（用户）事实、不提取 AI 自述；单测 `extractPromptOnlyUsesPeerMessages`。

---

## 5. 新功能状态：图片 / 表情包消息

### 5.1 Phase A（已完成，2026-11-25 真机验收）

1. 插件识别非文本：`isImage()/isEmoji()`；voice/file 只打标不触发；
2. 图片：`msg_type=image`、占位 `[图片]`；**不下载图片、无 media_path**（WA downloadImg 不可用，见 §4.1）；
3. 表情包：`msg_type=emoji`、占位 `[表情包]`（WA 无表情内容接口，不伪造）；
4. App 把占位文本走完整链路；提示词明确「只有占位标记，不要编造图片细节」；L1 不提取纯占位消息；
5. 触发规则延续（whitelist/all、群 at_me、限频、静音、去重、/ai 只对文本）；图片/表情包在私聊按规则触发、群聊仅 @；
6. 协议 v1 可选字段向后兼容；App 1.0.1 / 插件 1.0.8；
7. 真机验收（2026-11-25 18:33）：图片/表情包/文本均 ~600-700ms 收到 AI 文字回复；DB 记录 `[图片]`/`[表情包]`/文本 + 对应回复。

### 5.2 Phase B（下一步，需用户提供视觉模型 API）

- **图片传输（先做）**：插件在收到图片消息时只提取并上报字符串——`image_md5`、`image_url`（bigImgUrl 优先，midImgUrl 兜底）、`image_key`（`ImageMsg.getKey()`，微信 CDN AES 密钥）——**不调用 downloadImg**。App 侧用这些信息 HTTP 下载图片字节 + AES 解密（微信图片为 AES 加密，需按 key 处理；具体算法先用真机样本验证），写入 App 私有缓存。
- **多模态**：`LlmMessage` 扩展为 text/parts；`ProviderConfig` 增加 vision 配置（是否启用、独立 vision baseUrl/model/apiKey）；OpenAI 兼容传 `image_url`（base64 data URL）；Anthropic/Gemini 各自格式。DeepSeek `deepseek-chat` **不支持图片**。
- **降级**：视觉未配置/下载失败/解密失败 → 回落到 Phase A 占位文本；提示词保持不变。
- **隐私**：图片会上传用户配置的视觉 API，需用户明确同意；费用与第三方隐私由用户决定。
- **验收**：用户提供视觉 API Key 后，图片消息能让 AI 描述画面内容（且不编造）；失败正确降级；文本/表情包不回归。

### 5.3 Phase C（更远）

表情包语义描述（视觉模型看表情包图）、AI 主动发图片/表情包（WA `sendImage`/`sendEmoji`）、语音 ASR、文件文本提取。

---

## 6. 安全 / 隐私 / 风险（审查重点）

- App 是 **debug APK**：`debuggable=true`、`allowBackup=true`、`/v1/debug/*` 可写设置/清空数据；仅限本机调试，release 需关闭。
- 桥接 token 明文在插件 `config.prop`（外部存储可读）和 App shared_prefs；HTTP 仅绑定 127.0.0.1，无 TLS。
- 用户提供的大模型 Key 在 App shared_prefs（明文）；当前设备只有 Mock 配置，无真实 Key；**不要写入仓库/文档**。
- 微信自动化有风控风险：仅白名单测试联系人；避免高频/群发；用户已知账号限制风险。
- 插件多线程是雷区：解释器锁会导致永久阻塞；新增线程/定时器前先读 §4.1。
- WA `downloadImg` 会把插件/微信拖死（已实测），后续不要在任何线程调用它。
- 隐私：聊天内容会发送到用户配置的大模型 API；Phase B 图片上传视觉 API 需用户明确同意。
- 真机调试时注意：`adb shell cat` 读 DB 会被 CRLF 破坏，使用 `adb exec-out su -c 'cat ...'`；`kill -3` 抓线程栈写到 `/data/anr/trace_*`。

---

## 7. 当前交付状态（2026-11-25 18:50 Phase A 收尾 + 工作区清理后）

**设备保持「可继续开发」状态（按用户要求）**：

- App 1.0.1（debug）已安装并运行：前台服务运行中、桥接 18765 监听、`/v1/ping` → `engine=ready`、`paused=false`。
- 大模型配置：**Mock LLM**（`http://127.0.0.1:19090/v1`，任意占位 apiKey）。**上一会话结束时 PC 上的 `tools/mock_llm.py 19090` 已停止**（清理时关闭），`adb reverse tcp:19090` 映射仍在；下次测试前需重新启动 mock（见 §7.1 第 2 步）或在 App 里填用户真实 Key，否则 AI 回复会报错。
- 触发器：`triggers.enabled=true`、whitelist、仅 `wxid_lj6mn43zqmhi29`、group at_me、rate_limit=20；`paused=false`、`autoStart=true`。
- 插件 v1.0.8 已部署并加载（plugin.log 18:31:19 已加载、18:31:21 同步配置）；`wcai_enabled` 从 App 同步为 true。
- 设备设置：屏幕/电池设置未改动；ColorOS 电池白名单保留；`adb forward tcp:18765` 与 `adb reverse tcp:19090` 保留（换 USB/重启设备后需重建）。
- 测试数据：本轮验收留下少量消息/记忆（Mock LLM 生成，均为测试内容），可随时 `POST /v1/debug/reset` 清空；人格回到初始 v1。
- 已知限制（本阶段）：
  - 图片**不下载**、无 `media_path`（Phase B 解决）；
  - 表情包无内容、只有占位；
  - 群聊图片实际无法 @，基本不触发（设计如此）；
  - 极短时间连发多条微信消息时 WA 回调可能丢个别消息（实测历史问题）；建议测试间隔发送；
  - 插件 log 刷盘有延迟；trace 默认关闭（开启会增加 sdcard I/O）；
  - L1 记忆提取偶发漏（摘要能包含，如"杭州出差"）；
  - release 打包/签名/加固未做；`docs/08-final-report.md` 未写。
- 交付物 sha256：
  - `dist/WeChatAI-App-1.0.1-debug.apk` = `4e911fbbdf8f2e78f6c8ce481a85a30a9aa4ba552b383c16d80e44b4e1944aca`
  - `dist/WeChatAI-Plugin-1.0.8.zip` = `58f8a1f11870ad1d17b00f010c4ebefeb4023255b183eccd5ec8bcaf0e45b32c`

### 7.1 下次开发前如何启动/切换

1. 手机解锁；确认 `adb devices` 看到 `8d70e509`。
2. 重建 PC↔手机映射：`adb forward tcp:18765 tcp:18765`；如需 Mock LLM：`python tools/mock_llm.py 19090` + `adb reverse tcp:19090 tcp:19090`。
3. 打开 App（如已被杀）；不需要手动点「启动后台服务」（autoStart=true）；`GET /v1/ping` 确认 `engine=ready`。
4. 如需真实模型：App「模型」页填用户新提供的 Key（或 `POST /v1/debug/settings`）；不要把 Key 写进仓库。
5. 改插件后按 §3 的缓存流程（升 version + 改 main.java + 整目录重推 + 重启微信），确认 plugin.log 新版本号 + 同步配置。
6. 开始 Phase B：先做「插件上报 md5/url/key → App 下载解密」的传输方案，再接视觉模型；改插件前先跑 `bash test/plugin-harness/run.sh mock` 基线（应 37/37）。**新会话直接使用 `docs/prompts/phase-b-dev.md` 的提示词。**

### 7.2 本次交付提交 / 清理清单 / 下一阶段入口（2026-11-25）

- **git 提交（Phase A + 清理）**：
  - `712b9e1` feat(plugin): Phase A image/emoji placeholders + single-thread worker (v1.0.8)
  - `d97d10e` feat(app): optional msg_type/media_path + media prompt & L1 filter (1.0.1)
  - `cdaa0ee` docs: Phase A image/emoji acceptance, protocol fields and limitations
  - 本次清理/交接提交见 `git log -1`（清理缓存、删除根目录旧的 `plugin_zzdiag_*` 调试文件、新增 Phase B 提示词、更新本文）。
- **工作区清理**：删除 `app/build/`（~74MB）、`.gradle/`（~2MB）、`.kotlin/`、`app/src/main/assets/`（preBuild 自动重建）、`test/plugin-harness/out/`、`test/plugin-harness/harness_*.log`、`tools/mock_llm_requests.log`、`tools/e2e_out.log`、根目录 `resume_check*.log`，以及已无引用的根目录调试插件文件 `plugin_zzdiag_info.prop` / `plugin_zzdiag_main.java`。保留：`dist/`（交付物）、`toolchain/`（SDK）、`reports/`（历史验收证据，gitignored）、`research/`（资料，gitignored）、`local.properties`（本机构建配置，gitignored）。
- **下一阶段唯一入口**：读本文 + `docs/prompts/phase-b-dev.md`；Phase B 第一步 = 插件只上报 `image_md5/image_url/image_key` 字符串 → App 下载 + AES 解密 → `media_path`；第二步 = 用户提供视觉 API 后接多模态。
- **不要重新发明**：Phase A 的占位链路、单 worker 线程、版本缓存流程、WA `downloadImg` 禁忌都已验证/固化在本文 §4。

---

## 8. 新会话启动检查清单

1. `cd D:/WeChatAI_Mobile && git log --oneline -3 && git status`（确认干净）
2. `adb devices`（应看到 `8d70e509`；锁屏需请用户解锁）
3. 构建/单测基线：`./gradlew :app:testDebugUnitTest`（33 项）；`bash test/plugin-harness/run.sh mock`（37 项）
4. 桥接：`adb forward tcp:18765 tcp:18765` + 取 token + `/v1/ping`（engine=ready）
5. 插件：看 `plugin.log` 是否 `v1.0.8 已加载` + 配置同步；改插件后按 §3 缓存坑重推
6. 开始实现：先输出阅读文件清单与计划，再改代码；每完成一个阶段跑单测/harness/真机验证
