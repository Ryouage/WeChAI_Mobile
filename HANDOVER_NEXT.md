# WeChatAI 项目交接文档（Phase B 已交付：图片传输 + 视觉模型）

> 版本：**2026-11-25 22:00**（Phase B 完成并真机验收；App 1.1.1 / 插件 1.1.2）
> 用途：新会话开发者 + 代码审查 agent 的**唯一入口文档**。先读完本文，再按 §1.2「必读文件」清单定点阅读；**不要遍历整个仓库**。
> 上一阶段提示词 `docs/prompts/phase-b-dev.md` 已完成，仅作历史参考；Phase C 提示词尚未创建（建议按 §7.2 先规划）。
> 本文之外不需要读的材料：`app/build/`（构建产物）、`.gradle/`、`.kotlin/`、`toolchain/`、`reports/`（历史截图，gitignored）、`research/`、工作区根目录点文件、旧 `HANDOFF.md`（Phase A 之前的旧交接，已被本文取代）。

---

## 0. 一句话现状

已交付：Android App（大脑）+ WAuxiliary 插件（双手）的个人微信 AI 智能体。链路 = 微信消息 → 插件 → 本机 HTTP 桥(127.0.0.1:18765) → App → 大模型 → 回复 → 插件 → 微信。

**Phase A（已完成）**：图片/表情包消息不再被插件过滤；插件以 `msg_type=image|emoji` + 占位文本上报，App 走完整链路并在提示词中禁止编造，L1 不提取纯占位消息。

**Phase B（本次已完成，2026-11-25 真机验收）**：
1. **B1 图片传输**：插件在图片消息时读取微信**进程内已解密的缩略图 JPEG**（`THUMBNAIL_DIRPATH://th_<hash>`），流式读取 ≤900KB、校验魔数后 Base64 作为可选字段 `image_b64`/`image_mime` 上报；**不调用 WA `downloadImg`、不联网、不新增线程**。App 解码 → 魔数/大小校验 → 原子写入私有 `cache/media/` → `media_path`；失败回落占位。
2. **B2 视觉模型**：`LlmMessage` 扩展为多模态；新增 `VisionConfig`（**双开关**：启用 + 同意上传图片）；图片消息且视觉已配置时走**两段式**（视觉模型生成客观描述 → 描述注入主模型系统提示词 → 主模型用原 provider/人格回复）；任何失败回落 Phase A 占位。OpenAI 兼容（DeepSeek `deepseek-flash` 实测）、Anthropic、Gemini 均支持。

**验收**：App JVM 单测 **63/63**、插件 harness **54/54**、真机 B1/B2 均通过（证据见 §5）。

**版本**：App **1.1.1**（versionCode 4，debug，minSdk 26 / targetSdk 34）/ 插件 **1.1.2**（构建标记 `image-b1c`）/ 桥接协议 **v1**（Phase B 新增字段全部可选，向后兼容）。

---

## 1. 仓库地图与必读文件

工作区：`D:/WeChatAI_Mobile`（Windows + Git Bash/MSYS；命令里的绝对设备路径前加 `MSYS_NO_PATHCONV=1`）。

### 1.1 目录职责

| 路径 | 职责 | 何时读 |
|---|---|---|
| `HANDOVER_NEXT.md` | 本文 | 必读 |
| `app/` | Android App（Kotlin/Compose） | 必读关键文件见下 |
| `app/src/main/java/com/wechatai/app/core/media/` | **Phase B 新增**：图片缓存/解析/视觉描述 | 改图片链路时必读 |
| `plugin/WeChatAI/` | WAuxiliary 插件（BeanShell：main.java + src/*.java） | 必读 |
| `test/plugin-harness/` | 插件 JVM 仿真测试（BeanShell + MockHost，**54 断言**） | 改插件时读 |
| `tools/` | 构建/部署/测试脚本、Mock LLM（含视觉模式） | 用到时读 |
| `docs/` | 01 架构、02 桥接协议、03 安装、04 记忆人格、05 工具安全、06 测试、07 限制 | 选读（细节权威文档） |
| `dist/` | 交付物：App 1.1.1 APK + 插件 1.1.2 zip（历史版本保留） | 发布时更新 |
| `reports/` | 真机验收截图证据（gitignored） | 只看证据，不要读 |
| `resume.sh` | 一键构建+单测+插件打包 | 必读命令 |

### 1.2 必读文件（按阅读顺序）

1. `app/build.gradle.kts`（版本 1.1.1/versionCode 4、SDK、依赖、preBuild 同步插件 assets）
2. `app/src/main/AndroidManifest.xml`（FGS、权限、WakeReceiver/WakeService、BootReceiver）
3. `app/src/main/java/com/wechatai/app/core/model/Models.kt`（**ChatEvent 的 msgType/mediaPath/imageMd5/imageUrl/imageKey/imageB64/imageMime**）
4. `app/src/main/java/com/wechatai/app/core/bridge/BridgeJson.kt`（**协议解析：Phase B 图片载荷可选字段与长度上限**）
5. `app/src/main/java/com/wechatai/app/core/media/MediaCache.kt`（**B1：base64→魔数→大小→.part→rename→trim 40 文件/32MB**）
6. `app/src/main/java/com/wechatai/app/core/media/ImageMediaResolver.kt`（事件→缓存，仅 image+b64）
7. `app/src/main/java/com/wechatai/app/core/media/ImageDescriber.kt`（**B2：LlmVisionDescriber，视觉提示词与失败返回 null**）
8. `app/src/main/java/com/wechatai/app/core/agent/AgentEngine.kt`（**事件处理主流程 + resolveImageDescription 两段式**）
9. `app/src/main/java/com/wechatai/app/core/agent/PromptBuilder.kt`（**媒体说明 Phase B 三态**：有描述/占位/表情包）
10. `app/src/main/java/com/wechatai/app/AppContainer.kt`（**mediaCache/mediaResolver/视觉 describer 注入、运行日志、resolveMedia**）
11. `app/src/main/java/com/wechatai/app/BridgeController.kt`（HTTP 路由/鉴权；**debug/logs、debug/state.media、apiKey/token 掩码**）
12. `app/src/main/java/com/wechatai/app/core/llm/Llm.kt`（**多模态：LlmImage/LlmMessage.images，OpenAI/Anthropic/Gemini 序列化**）
13. `app/src/main/java/com/wechatai/app/core/config/Config.kt`（**VisionConfig(enabled/consent/provider/maxTokens/timeout)** + AppSettings）
14. `app/src/main/java/com/wechatai/app/core/agent/Consolidator.kt`（L1 提取跳过纯占位消息）
15. `app/src/main/java/com/wechatai/app/data/WeChatAiDb.kt`（SQLite schema **v1**，onUpgrade 为空；媒体不落库）
16. `plugin/WeChatAI/main.java`（入口回调 + 构建注释行，配合版本强制重编译；当前 build 20261125h）
17. `plugin/WeChatAI/src/Service.java`（**消息入口/非文本分流/单 worker/B1 缩略图解析与 base64/定时 tick**）
18. `plugin/WeChatAI/src/Bridge.java`（事件组装：**image_md5/image_url/image_key/image_b64/image_mime 可选字段**、HTTP、回复处理、history 归一化）
19. `plugin/WeChatAI/src/Config.java`（插件 config.prop 键；Phase B 未新增键）
20. `plugin/WeChatAI/src/Http.java`（纯文本 HTTP 客户端；BeanShell 兼容注意点）
21. `test/plugin-harness/src/harness/MockMsg.java`（测试用消息对象：text/image/emoji/**imgPath/imageMsgNull**）
22. `test/plugin-harness/src/harness/Harness.java`（插件仿真测试入口/**54 断言**，Phase B 用例在 #12 附近）
23. `test/plugin-harness/src/android/os/PowerManager.java`（JVM stub；缺它 harness 会 loadJava 失败）
24. `tools/install_on_target.sh`（默认 APK 1.1.1）、`tools/build_plugin.py`、`tools/check_target.sh`、`tools/mock_llm.py`（**视觉模式**）

### 1.3 App 其余文件的职责（无需全读）

- `core/agent/ToolProtocol.kt` / `ReplySanitizer.kt`：工具协议解析、回复消毒分段
- `core/persona/PersonaEngine.kt`：人格/态度有界演化（单步上限）
- `core/memory/*`：AgentStore 接口、SQLite 实现、检索
- `core/tools/Tools.kt`：工具注册/权限/限频/审计
- `service/AgentService.kt`：FGS（类型 dataSync，targetSdk 34）
- `service/WakeReceiver.kt / WakeService.kt`：被插件唤醒（兜底）
- `data/SettingsRepository.kt`：设置持久化（token、provider、**vision** 等）
- `ui/ModelScreen.kt`：**视觉模型配置 UI**（启用/同意/BaseURL/Key/模型/maxTokens/复用/预设/测试视觉）
- `ui/MainViewModel.kt`：设置更新、**测试视觉连接**（内联 PNG）
- `ui/*` 其他：Compose 界面（改功能通常不需要动）
- `deploy/PluginDeployer.kt`：App 内一键部署插件/导出 zip

---

## 2. 运行架构与协议

```
微信(WeChat 8.0.65, 进程内 LSPosed+WAuxiliary)
  └─ 插件 main.java onHandleMsg(MSG) → Service.wcaiOnHandleMsg
       ├─ 文本：命令(/ai) / 触发过滤 / 去重 / 限频 / 入队
       ├─ 图片：isImage() → msg_type=image，占位 [图片]
       │    ├─ 提取 image_md5 / image_url(big→mid) / image_key（字符串，App 备用）
       │    ├─ getImgPath() 虚拟路径 THUMBNAIL_DIRPATH://th_<hash>
       │    └─ worker 内解析微信私有目录 th_<hash> → 读 ≤900KB → JPEG/PNG/GIF 魔数 → image_b64/image_mime
       ├─ 表情包：isEmoji() → msg_type=emoji，占位 [表情包]（无图片字段）
       ├─ 语音/文件/视频：只识别、不触发
       └─ 放入 LinkedBlockingQueue → 单 worker 线程（poll 60s 空闲 tick 做心跳/同步）
            └─ Bridge.wcaiDispatchToApp：ensure 唤醒 App → 唤醒锁 → 组装事件 JSON
                 → HTTP POST 127.0.0.1:18765/v1/event（Header X-WCAI-Token）
App(com.wechatai.app, FGS 常驻)
  └─ LocalHttpServer → BridgeController（鉴权/限频）
       → BridgeJson.eventFromRoot（Phase B 图片载荷字段）
       → AppContainer.resolveMedia：MediaCache 解码/校验/原子落盘 cache/media → mediaPath
       → AgentEngine.handleEvent：去重→存 L0→检索记忆/摘要/态度
            ├─ 视觉未配置：PromptBuilder 占位提示词（看不到画面/不要编造）
            └─ 视觉已配置：ImageDescriber 调视觉 API 生成描述
                 → PromptBuilder 三态（有描述/占位/表情包）→ 主模型
       → LLM(OpenAI/Anthropic/Gemini) → 回复 → JSON action=reply
       → 插件解析 reply → sendText(talker, text) → 微信
```

### 2.1 HTTP 协议（v1）

- 地址：`http://127.0.0.1:18765`，Header：`X-WCAI-Token: <App 设置里的 bridge.token>`（插件 config.prop 的 `wcai_bridge_token`）。
- 路由：`GET /v1/ping`、`GET /v1/plugin/config`、`POST /v1/event`、`POST /v1/heartbeat`、`GET /` / `/health`；仅 debug 构建：`POST /v1/debug/settings`、`GET /v1/debug/state`、`GET /v1/debug/logs?limit=`、`POST /v1/debug/consolidate`、`POST /v1/debug/reflect`、`POST /v1/debug/reset`。
- 事件 JSON（插件端组装在 `Bridge.wcaiBuildEvent`）：

```json
{"protocol":1,"event_id":"evt-<msgId>-<createTime>","plugin_version":"1.1.2",
 "host":{"ver_name":"8.0.65","ver_code":"2940","login_wxid":"...","device":"..."},
 "message":{"msg_id":123,"talker":"wxid_xxx","sender":"wxid_xxx","sender_name":"昵称",
            "is_group":false,"is_at_me":false,"text":"[图片]","msg_type":"image",
            "image_md5":"f62beb4c...","image_url":"305f0201...（CDN key，非 URL）",
            "image_key":"<32hex>","image_b64":"<缩略图 JPEG base64>","image_mime":"image/jpeg",
            "create_time":1795...},
 "history":[{"...":"可选历史，图片/表情已归一化为占位"}],
 "extra":{}}
```

- **Phase B 新增可选字段**（协议 v1 向后兼容；详见 `docs/02-bridge-protocol.md` §3.1）：
  - `image_md5`（≤128）/ `image_url`（≤4096，**新版 CDN key 不是 http URL**）/ `image_key`（≤128，AES key，仅保存备用）
  - `image_b64`（≤1,600,000 字符，微信本地已解密缩略图 base64）/ `image_mime`（当前固定 image/jpeg，App 以魔数为准）
  - `media_path`：**App 侧产物，插件不上报**；插件事件中不出现（仅 App 内部 ChatEvent 使用）
- 兼容矩阵：新 App+旧插件=占位；旧 App+新插件=忽略未知字段按占位；新 App+新插件=缓存+可选视觉；`protocol` 仍为 1。
- 回复 JSON：`{"ok":true,"action":"reply|skip|error","reply":{"text":"...","parts":["..."],"delay_ms":600},"engine":{...}}`；`skip` 带 `reason`（duplicate/paused/rate_limited…）。
- **兼容性原则**：新增字段必须可选；旧 App 忽略未知字段，旧插件不带字段时 App 按文本处理；不要破坏文本链路。

### 2.2 插件配置（config.prop）

键：`wcai_bridge_host/port/token`、`wcai_enabled`、`wcai_trigger_mode`（all/keyword/whitelist/prefix）、`wcai_whitelist_users`、`wcai_keyword`、`wcai_group_enabled`、`wcai_group_trigger_mode`（at_me/all…）、`wcai_rate_limit`、`wcai_blacklist_*`、`wcai_sync_from_app`、`wcai_trace_enabled`（默认 false）、`wcai_selftest_send` 等；App 设置里的 triggers 会通过 `/v1/plugin/config` 同步覆盖（除 trace/selftest 等本地键）。**Phase B 未新增 config 键**（视觉配置只在 App 设置里，插件不感知）。

### 2.3 App 数据库与媒体缓存

表：`messages`（_id,msg_id,talker,sender,sender_name,is_self,text,create_time,event_id）、`memories`、`summaries`、`persona`、`evolutions`、`attitudes`、`tool_audit`、`kv`。**schema 仍为 v1，onUpgrade 为空**：图片/表情包只以占位文本入库，`msg_type/media_path/image_*` 不落库。若要持久化媒体，需要 DB_VERSION+1 并写迁移。

媒体缓存（不入库）：`<cacheDir>/media/img_<md5或eventId>.<jpg|png|gif|webp>`（`/data/user/0/com.wechatai.app/cache/media/`）；先写 `.part` 再 rename；trim：最多 40 个文件且总量 ≤32MB，按修改时间删旧；系统清缓存/卸载会删除。

---

## 3. 环境与命令（直接复制可用）

- JDK：`C:/Program Files/HBuilderX.4.76.2025082103/HBuilderX/plugins/amazon-corretto`
- Android SDK：`D:/WeChatAI_Mobile/toolchain/android-sdk`
- Python：`D:/Python/python.exe`（或 `python`）
- adb 已加入 PATH；目标设备序列号 `8d70e509`（USB；**设备有锁屏密码，真机操作前确认已解锁**）
- 目标机：OnePlus PJZ110 / Android 17 (SDK 37) / KernelSU + Zygisk LSPosed / 微信 8.0.65 / WAuxiliary 1.2.7.r1499.4dcd678
- App 包名：`com.wechatai.app`；**App 1.1.1（versionCode 4，targetSdk 34，minSdk 26，debug）**
- 插件目录：`/sdcard/Android/media/com.tencent.mm/WAuxiliary/Plugin/WeChatAI/`；**插件 1.1.2**
- 交付物与 sha256：
  - `dist/WeChatAI-App-1.1.1-debug.apk` = `afe976f3e72b79ab28393c6da70cf9c12bfdb01c44ff19291569801a6bd7e7d8`
  - `dist/WeChatAI-Plugin-1.1.2.zip` = `2a1eae3aa420c3bb2d0067afe7d52280857709134b691f0c954cfd51c4e785b6`
  - 历史产物保留：App 1.0.1 / App 1.1.0 / 插件 1.0.8（Phase A 验收见 `docs/06-testing.md` §10）

构建 + 单测 + 打包（等价 resume.sh）：
```bash
cd D:/WeChatAI_Mobile
export JAVA_HOME='C:/Program Files/HBuilderX.4.76.2025082103/HBuilderX/plugins/amazon-corretto'
export ANDROID_HOME='D:/WeChatAI_Mobile/toolchain/android-sdk'
./gradlew :app:testDebugUnitTest :app:assembleDebug --no-daemon   # App 单测 63 项应全绿
python tools/build_plugin.py                                      # 生成 dist/WeChatAI-Plugin-<version>.zip
```

插件仿真测试（改插件必跑，当前 **54/54**）：
```bash
bash test/plugin-harness/run.sh mock                  # BeanShell JVM 仿真（Harness 54 项断言）
bash test/plugin-harness/run.sh real 18765 <token>    # 真实 App 桥接（可选）
```

真机部署：
```bash
bash tools/check_target.sh        # 只读检查（PASS/WARN/FAIL）
bash tools/install_on_target.sh   # 安装 App 1.1.1 + 推送插件（失败按 docs/03 手动）
```

**插件更新（关键坑，实测多次踩中）**：
WAuxiliary **按 `info.prop` 的 version 缓存已编译插件**。只改 `src/*.java` 或 `main.java` 不升版本，重启微信后仍运行旧代码。必须：
1) 升 `info.prop` 的 version；2) 改 `main.java`（加/改一行注释即可，当前 build 20261125h）；3) 整目录重推（或 `tools/install_on_target.sh`）；4) 强制停止并重启微信；5) 确认 plugin.log 出现新版本号（`v1.1.2 已加载 · 构建 image-b1c`）与心跳/配置同步。

微信侧还需：微信→设置→WAuxiliary→插件→插件设置，打开「插件总开关」，再单独启用 WeChatAI，重启微信。

App 调试接口（本机 PC）：
```bash
adb forward tcp:18765 tcp:18765
# token 在 App shared_prefs 的 settings_json 里：
MSYS_NO_PATHCONV=1 adb shell run-as com.wechatai.app cat /data/data/com.wechatai.app/shared_prefs/wechatai_settings.xml
curl -H "X-WCAI-Token: <TOKEN>" http://127.0.0.1:18765/v1/ping
curl -H "X-WCAI-Token: <TOKEN>" http://127.0.0.1:18765/v1/debug/state     # 含 media{last_*}
curl -H "X-WCAI-Token: <TOKEN>" "http://127.0.0.1:18765/v1/debug/logs?limit=50"
```
`/v1/debug/state` 对 `provider.apiKey`、`bridge.token`、`vision.provider.apiKey` 做掩码；debug 构建可写设置/清数据，仅限本机调试。

外部 Mock LLM（PC 上；需要时启动）：
```bash
python tools/mock_llm.py 19090        # OpenAI 兼容 mock：工具/巩固/反思 + Phase B 视觉模式
adb reverse tcp:19090 tcp:19090
# 然后 POST /v1/debug/settings 把 provider 指向 http://127.0.0.1:19090/v1
# 视觉模式：请求含 OpenAI image_url / Anthropic image / Gemini inline_data 时返回固定描述；
#           GET http://127.0.0.1:19090/__stats 可看 requests/tool_calls/consolidations/reflections/vision
```
真机 E2E（需要 App 已安装、adb forward、mock）：
```bash
python tools/e2e_test.py     # 33 项检查（含插件↔App 集成；**不含视觉断言**，Phase B 由单测/harness/专项验收覆盖）
```

日志：
- 插件日志：`/sdcard/Android/media/com.tencent.mm/WAuxiliary/Plugin/WeChatAI/plugin.log`（WA 写，可能延迟刷盘）
- 插件 trace：`.../WAuxiliary/Cache/wcai_trace.log`（需 config.prop `wcai_trace_enabled=true`，默认关闭；`[IMG]` 诊断在此）
- App 日志：App 内「运行日志」；debug 接口 `GET /v1/debug/logs?limit=`（默认 100，1..500）
- DB：`adb exec-out run-as com.wechatai.app cat databases/wechatai.db > wechatai.db`（注意 `adb shell cat` 会被 CRLF 破坏二进制）
- 线程栈：`kill -3` 抓 `/data/anr/trace_*`

---

## 4. 现有关键实现细节（改代码前必读）

### 4.1 插件侧（BeanShell）

- 入口：`main.java onHandleMsg(Object msgInfoBean)` → `Service.wcaiOnHandleMsg`。
- **非文本分流**（Service.wcaiOnHandleMsg）：
  - `m.isText()` → 原文本逻辑（命令/触发/去重/限频/入队）；
  - `m.isImage()` → `msg_type=image`、content=`[图片]`，并提取图片字符串字段（见 B1）；`m.isEmoji()` → `msg_type=emoji`、content=`[表情包]`（无图片字段）；
  - 其他（voice/file/video）→ 只 trace 打标、不触发；
  - 触发规则：非文本走 `wcaiShouldTrigger(..., isMedia=true)`：私聊沿用 whitelist/all；群聊**仅 @我**（微信图片消息本身无法携带 @，实际基本不触发）；`/ai` 命令仍只对文本生效；自己发出的媒体直接忽略。
- **单线程 worker（v1.0.8 起）**：onLoad 只启动一个 worker 线程；worker 用 `LinkedBlockingQueue.poll(60s)` 取任务，空闲 tick 时执行心跳/配置同步（`wcaiRunPeriodicTick`）。**不要新增第二个脚本线程/定时器**——BeanShell 解释器锁在脚本方法执行期间持有，多线程会互相永久阻塞（v1.0.4~1.0.7 实测 scheduler sleep 60s 持锁导致 worker 卡死/延迟）。
- **B1 图片通道（v1.1.2，worker 内完成）**：
  1. 事件入队前（onHandleMsg 内）提取 `imageMd5=getImageMsg().getMd5()`、`imageUrl=bigImgUrl 空则 midImgUrl`、`imageKey=getKey()`、`imageLocalPath=getImgPath()`；`ImageMsg=null` 或异常时字段留空；
  2. worker 中 `wcaiResolveImageFile(localPath, md5)`：`THUMBNAIL_DIRPATH://th_<hash>` → 枚举 `/data/data/com.tencent.mm/MicroMsg/*/image2` 账号目录，拼 `<hash前2>/<hash3-4>/th_<hash>`，最多 **6 次 × 250ms** 重试；找不到再用 `md5` 找原图 `<md5>.jpg`（原图多为 wxgf，会被魔数拒绝）；
  3. `wcaiReadImageBase64(path)`：文件 ≤**900KB**，流式读取，校验 JPEG（FF D8 FF）/PNG/GIF 魔数，Base64 NO_WRAP 返回；
  4. 事件带 `image_b64`+`image_mime=image/jpeg`（无则不带）；`media_path` 恒为空；诊断走 trace 不污染 plugin.log。
- **WA `downloadImg` 不可用（禁止项）**：同步调用会永久阻塞（图片文件写入 WA Cache 但调用不返回）；后台线程调用会卡在 BeanShell 解释器锁（ANR trace：`Thread-6 Blocked waiting to lock held by Thread-5`），拖死 worker 甚至微信。**任何线程都不要调用它**。
- **wxgf 发现（B1 探针，2026-11-25 21:26）**：图片消息 XML 的 `cdnbigimgurl/cdnmidimgurl` 是新版 CDN **key**（形如 `305f0201...`），不是 http URL；`getKey()` 返回 32hex AES key；`getImgPath()` 返回 `THUMBNAIL_DIRPATH://th_<hash>`；微信原图 `<md5>.jpg` 是 wxgf 私有 HEVC（38 字节头 + 标准 HEVC Annex-B：VPS/SPS/PPS/IDR），本阶段不解码；缩略图 `th_<hash>` 是已解密 JPEG（约 120~180px）。
- **BeanShell 兼容禁忌（踩过坑）**：方法参数不能加 `final`；不要用 `try { return ...; } finally {}`；**不要用 `byte[]`/`char[]` 作为脚本方法参数/返回值**（ClassCastException，`byte[]` 只能作局部变量，方法间传 base64 `String`）；**不要用 `java.nio.file.Paths.get`**（插件环境不可用，统一 `java.io.File`）；`hostContext.sendBroadcast` 可能卡住，需异步 + 限时 join；HTTP 客户端保持纯文本逐字符读写。
- `cacheDir` 是 WA 插件缓存目录（`/sdcard/Android/media/com.tencent.mm/WAuxiliary/Cache`），B1 未使用；历史遗留的 `wcai_img_*.jpg` 可清理。

### 4.2 App 侧

- `BridgeJson.eventFromRoot` 解析 `message.*` 到 `ChatEvent`：`msgType`（text/image/emoji，非法回落 text）、`mediaPath`（可选）、Phase B 图片载荷字段（空串→null；`image_b64` >1,600,000 字符 / `image_url` >4096 / md5/key >128 丢弃）；媒体消息若 `text` 为空用占位兜底。
- `AppContainer.resolveMedia`（在 `BridgeController.handleEventBody` 里、送 engine 之前）：`ImageMediaResolver` 仅处理 image 且带 b64 的事件 → `MediaCache.storeBase64`（解码失败/非图像/超大/写失败均返回 null）→ 更新 debug state `media.last_*` 并记日志（成功 INFO `图片缓存成功: path · N B · ext`，失败 WARN `图片缓存失败（回落占位）`）→ 用 `event.copy(mediaPath=...)` 交给引擎。
- `AgentEngine.handleEvent`：paused/configured/dedupe → 存 L0（占位文本，media_path 不落库）→ 检索 memory/summary/attitude → **`resolveImageDescription`**：仅 image + vision.isConfigured + mediaPath 非空 + describer 存在时调用视觉；成功记 INFO `视觉识别成功: <前100字>`，失败/null 记 `视觉识别失败（回落占位）` → `PromptBuilder.buildSystem`（`PromptContext.msgType/mediaPath/imageDescription`）→ LLM → 存回复。
- `PromptBuilder` 三态：image+有描述 → 「通过视觉模型看到了画面内容：<描述>」+「只能依据识别结果，不要编造识别结果之外的细节」；image+无描述 → 原占位文案（看不到画面/不要编造/可请对方文字说明）；emoji → 占位无法读取。文本消息不插入媒体段。
- `Llm.kt`：`LlmImage(base64, mime)`、`LlmMessage(role, content, images=emptyList())`；**无图时请求体与改造前完全一致**（OpenAI content 仍是 String）；有图时 OpenAI `content:[{type:"text"},{type:"image_url",image_url:{url:"data:<mime>;base64,..."}}]`、Anthropic `{type:"image",source:{type:"base64",media_type,data}}`、Gemini `inline_data:{mime_type,data}`；Anthropic/Gemini 原有 role 合并逻辑保留并拼接 images。
- `VisionConfig`（AppSettings.vision）：`enabled=false`、`consent=false`、`provider`、`maxTokens=900`、`timeoutMs=60000`；`isConfigured() = enabled && consent && provider.isConfigured()`（双开关，隐私同意必须显式打开）。UI 在「模型」页视觉区（启用/同意/BaseURL/Key/模型/maxTokens/复用上方配置/DeepSeek Flash 预设/测试视觉-内联 PNG）。
- `ImageDescriber.kt`：`LlmVisionDescriber` 用 `LlmClientFactory` + 视觉 provider 发单条 user 消息（temperature 0.2，maxTokens=config.maxTokens）；提示词只描述看到的主体/场景/颜色风格/文字，不确定就说不确定；文件 >2MB/非图片/HTTP 错误/空文本 → null。**任何失败都回落占位**。
- debug：`GET /v1/debug/logs?limit=` 返回内存日志；`/v1/debug/state` 增加 `media{last_at,last_path,last_bytes,last_ok}` 并对三个密钥字段掩码。
- `WeChatAiDb`：schema v1，Phase B 未迁移；媒体不落库，历史图片仍为占位。

### 4.3 触发/安全现状态

- 触发模式：**whitelist**，仅 `wxid_lj6mn43zqmhi29`（用户第二账号，昵称「渚」）。测试账号由用户控制，**不要改成 all**。
- 插件已启用：WA 插件总开关 + WeChatAI 单插件开关。
- 后台存活：ColorOS 需把 **微信** 和 **WeChatAI App** 的耗电管理都设为「完全允许后台行为」（已设置，勿取消）。
- 模型配置：设备当前配置以 `/v1/debug/state` 为准；**不要把任何 API Key/token 写入仓库/文档/日志/截图/提交信息**（文档一律用 `sk-***` 占位）。B2 真机验收时曾临时在设备填入用户真实 DeepSeek Key（含 `deepseek-flash` 视觉配置），后续新会话先检查/清理，不要把 Key 带出设备。
- 视觉隐私：必须 enabled+consent 双开才会上传图片；插件不联网、不调用视觉 API。

---

## 5. Phase B 真机验收证据（2026-11-25）

自动化基线：App `./gradlew :app:testDebugUnitTest --no-daemon` **63/63**；插件 `bash test/plugin-harness/run.sh mock` **54/54**。

### 5.1 B1 图片传输（2026-11-25 21:26 探针 + 21:44 验收）

真机（OnePlus PJZ110 / Android 17 / 微信 8.0.65 / WAuxiliary 1.2.7.r1499.4dcd678），App 1.1.1 + 插件 1.1.2，第二账号 wxid_lj6mn43zqmhi29 发图：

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

补充：缓存文件与微信缩略图 sha256 一致；探针确认为新版 CDN key + wxgf(HEVC) 原图 + th_<hash> 已解密 JPEG（详见 §4.1）。

### 5.2 B2 视觉模型（2026-11-25）

配置：App「模型」页视觉区开启「启用视觉」+「同意上传图片」，OpenAI 兼容，DeepSeek 官方 API `deepseek-flash`，maxTokens=900（Key 为会话内临时配置，未写入任何文件）。合成图片事件经真实桥接 127.0.0.1:18765 注入，验证完整 App 链路：

```text
App 日志:
视觉识别成功: 这张图片的客观描述如下：主体：一位Q版（Chibi）风格的二次元女孩…蓝色长发…女仆头饰…尾鳍…

主模型回复:
这个小蓝毛女仆好可爱，敬礼的姿势加上围裙上的小鲸鱼，有点戳到我。你是刷到觉得可爱，还是最近在补番解压呀？

engine:
provider=DeepSeek model=deepseek-flash latency=1482ms（端到端 4.76s）
```

Mock 视觉服务另验：视觉请求体含 `data:image/jpeg;base64,`（OpenAI image_url），主模型提示词含视觉描述；`/__stats.vision` 递增。失败降级（未配置/未同意/文件缺失/HTTP 错误/空描述）由单测覆盖。

**真实微信图片验收（2026-11-25 22:06，第二账号 wxid_lj6mn43zqmhi29 发图）**：插件 `图片本地命中: …/image2/6b/be/th_6bbeaa… · b64Len=6560` → App `图片缓存成功: …/cache/media/img_9cb50d6a94922bff9fcdb04ba2117ea8.jpg · 4919B` → 视觉识别出「前景盛开的白色花枝 + 背景层叠深色山脉」，主模型回复「这张舒服，白花配着后面的山，虽然有点糊但很有那种山里的安静劲儿。是你爬山路上拍的？」（端到端 4.54s，无编造）；缓存文件与微信缩略图 sha256 一致（`f734efcc…`，4919B，68×120 JPEG）。

**发现的坑（已修，重要）**：用户连发多图时，历史里累积的多条 `[图片]` 占位会让主模型误判「三张图没加载出来」并忽略视觉描述。修复：① 视觉识别结果同时附在当前 user 消息文本（`[图片]（图片内容：…）`）；② 提示词明确禁止说「看不到/没加载出来/显示空白」，并说明历史里的 `[图片]/[表情包]` 只是旧消息占位、与本条图片无关。修复后真机复测通过（见 docs/06 §11.2）。

### 5.3 回归

- 文本消息：正常回复（652ms），工具/记忆/人格链路未改动；
- 表情包：仍只占位、无图片字段、不触发视觉；
- 旧协议事件（无 image_* 字段）：解析为 null，按占位处理（单测覆盖）；
- 群聊媒体：仍仅 @我 触发（图片无法携带 @，实际基本不触发）。

---

## 6. 限制与风险（当前）

- **图片只到缩略图**：视觉输入是微信已解密的 `th_<hash>` JPEG（约 120~180px），大图/文字截图识别质量有限；**原图 wxgf/HEVC 不解码**；`image_url` 是 CDN key 不是 URL，App 无法下载；AES 解密（AES-128-ECB/PKCS7，key=32hex）本阶段未走通（无可用密文），`image_url/image_key` 仅保存备用。
- **依赖微信已缓存缩略图**：聊天记录被清理、缩略图未落盘或文件 >900KB 时插件不带 b64，App 回落占位（不报错；插件最多 6 次×250ms 重试）。
- **媒体不落库**：DB schema v1；历史图片仍为占位；`cache/media/` 会被 trim（40 文件/32MB）或系统清理。
- **请求体/大小上限**：桥接请求体 2MB；插件原始图片 ≤900KB；App 解码后 ≤1.2MB；`image_b64` >1,600,000 字符、`image_url` >4096、md5/key >128 丢弃；超限回落占位。
- **视觉 API 费用/延迟**：图片上传用户配置的视觉服务，费用自担；`deepseek-flash` 有 reasoning，单张约 1~5s，maxTokens 建议 ≥900；`deepseek-chat` 不支持图片。
- **隐私**：必须 enabled+consent 双开；Key 只存设备 shared_prefs；debug 构建可被同机 root/调试读取，release 需关闭 `/v1/debug/*`。
- **BeanShell 雷区**：单 worker 线程不可加线程/定时器；不调用 WA `downloadImg`；插件按 version 缓存脚本，改插件必须升版本+改 main.java+整目录重推+重启微信。
- **微信风控**：仅白名单测试联系人，避免高频/群发。
- **已知历史问题**：极短时间连发多条（~1s 4 条）WA 回调可能丢个别消息；插件 log 刷盘有延迟；L1 记忆偶发漏（摘要能包含）；release 打包/签名未做；`docs/08-final-report.md` 未写。
- **触发白名单未变**：仅 `wxid_lj6mn43zqmhi29`；语音/文件/视频不触发；`/ai` 只对文本。

---

## 7. 新功能状态与下一阶段

### 7.1 Phase B 已交付（不要重做）

- B1：插件读本地缩略图 → `image_b64` → App `cache/media` → `media_path`；失败降级占位。**不下载原图、不联网、不新增线程。**
- B2：`LlmMessage` 多模态 + `VisionConfig` 双开关 + `ImageDescriber` 视觉描述 + `PromptBuilder` 三态 + 主模型两段式；失败降级占位。
- 调试：`/v1/debug/logs`、`/v1/debug/state.media`、debug state 密钥掩码。
- 测试：App 63、harness 54、Mock LLM 视觉模式。

### 7.2 Phase C 建议（按优先级）

1. **wxgf/HEVC 原图解码**：用 HEVC 解码器/转码库把 `<md5>.jpg` 解出原图，提升视觉清晰度；解码放 App 侧或独立工具进程，避免插件线程风险。
2. **表情包语义**：WA 无公开接口，需研究表情资源路径/缓存（只读、不可调用 downloadImg）；或仅对已知表情包映射。
3. **AI 主动发图/表情**：WA `sendImage/sendEmoji` 能力验证（注意 BeanShell 线程与 UI 阻塞）；需用户明确授权与频率限制。
4. **语音 ASR**：语音消息下载/转写（同样避开 downloadImg；评估本地 ASR 或用户提供的 ASR API，隐私需双开关）。
5. **文件文本提取**：文档/文本类文件读取并注入上下文。
6. 其他：媒体落库（DB v2 迁移）、历史图片重新识别、视觉描述缓存、成本/延迟控制。

### 7.3 不要重新发明（硬约束）

- Phase A 占位链路**保留**：无视觉/失败时必须回落占位，提示词"看不到画面/不要编造"文案不得删除。
- 插件**单 worker 线程 + 队列 poll(60s) 空闲 tick**；不新增脚本线程/定时器。
- **禁止调用 WA `downloadImg`**（任何线程）。
- 插件按 version 缓存脚本：改插件必须升 version + 改 main.java + 整目录重推 + 重启微信。
- 桥接协议新增字段必须可选，`protocol` 保持 1，文本链路不得回归。
- 触发白名单保持仅 `wxid_lj6mn43zqmhi29`（除非用户明确要求）。
- **任何 Key/token 不进仓库、文档、日志、截图、提交信息**；视觉图片只在 enabled+consent 双开后上传。
- App 媒体缓存只在私有 `cacheDir`，不写外部存储、不落库。

---

## 8. 交付状态与工作区

- 交付物：App **1.1.1**（debug）/ 插件 **1.1.2**，sha256 见 §3。
- 文档已同步：`docs/02`（协议 §3.1 Phase B 字段/兼容矩阵）、`docs/03`（版本/sha256/视觉配置/§5.1/FAQ）、`docs/04`（L0 不落库、提示词三态、§7 多模态已实现）、`docs/06`（63/54、E2E 33/33 口径修复、§10 Phase A、**§11 Phase B 验收**）、`docs/07`（§4.1 现状/限制、§6 安全）、`tools/install_on_target.sh`（默认 APK 1.1.1）。
- git：Phase B 相关提交以 `git log` 为准（写本文时最新：`e08a907` 插件 B1、`5b3b917` App B1、`07bd5b2` dist App 1.1.0+插件 1.1.2；App 1.1.1 视觉/多模态代码与本次文档更新属于后续提交，提交前 `git status` 确认）。
- 工作区：`app/build/`、`.gradle/`、`.kotlin/`、`test/plugin-harness/out/` 属构建缓存，**不要提交**；`dist/`、`toolchain/`、`reports/`（gitignored）、`research/`（gitignored）保留。首次构建会重新生成部分目录，属正常。
- 设备：Phase B 验收后保持可继续开发状态；设备上的模型/视觉配置可能仍是临时配置，新会话先检查，不要假设 Key 存在。

---

## 9. 新会话启动检查清单

1. `cd D:/WeChatAI_Mobile && git log --oneline -5 && git status`（确认改动范围，不要回滚他人未提交改动）
2. 完整读本文；按 §1.2 定点读文件，先输出「阅读文件清单 + 计划 + 风险」再动手。
3. `adb devices`（应看到 `8d70e509`；锁屏需请用户解锁）
4. 自动化基线：`./gradlew :app:testDebugUnitTest`（应 **63/63**）；`bash test/plugin-harness/run.sh mock`（应 **54/54**）
5. 桥接：`adb forward tcp:18765 tcp:18765` + 取 token + `/v1/ping`（engine=ready）；需要时确认 `/v1/debug/state.media`。
6. 插件：看 `plugin.log` 是否 `v1.1.2 已加载 · 构建 image-b1c` + 配置同步；改插件后按 §3 缓存坑重升版本重推。
7. Mock：需要时 `python tools/mock_llm.py 19090` + `adb reverse tcp:19090 tcp:19090`；视觉联调可用其视觉模式（`/__stats.vision`）。
8. 真机图片/视觉验收按 `docs/06-testing.md` §5.2 第 14~17 步与 §11；B2 需要用户提供真实视觉 API Key（临时填入，不写文件）。
9. 开始实现：先输出阅读文件清单与计划，再改代码；每完成一个阶段跑单测/harness/真机验证，并同步 `docs/` 与本文。
