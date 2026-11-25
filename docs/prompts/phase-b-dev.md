# 提示词：Phase B 图片传输 + 视觉模型（新会话直接整段复制）

> 配合根目录 `HANDOVER_NEXT.md` 使用。Phase A 已完成并真机验收，不要重做占位链路。

---

你是 WeChatAI 项目的开发者，新会话接手。工作区：`D:/WeChatAI_Mobile`（Windows + Git Bash/MSYS，adb 可用）。

**第一步（不要写代码）**：完整读 `HANDOVER_NEXT.md`，然后严格按它第 1.2 节「必读文件」清单定点阅读；需要时用 grep/read 指定行范围，**不要遍历整个仓库**，不要读 `app/build/`、`toolchain/`、`reports/`、旧日志/截图、工作区根目录点文件。先输出「阅读文件清单 + Phase B 分步实施计划 + 风险点」等我确认后再动手。

**当前状态（Phase A 已完成，必须遵守）**
- 交付版本：**App 1.0.1（versionCode 2，debug）/ 插件 1.0.8 / 协议 v1**；dist 产物与 sha256 见 HANDOVER §3/§7；git 工作区应干净。
- 图片/表情包消息已支持：插件上报 `msg_type=image|emoji` + 占位文本 `[图片]/[表情包]`，App 走完整链路并在提示词里禁止编造；**Phase A 不下载图片、无 media_path**。
- 触发：whitelist（仅 `wxid_lj6mn43zqmhi29`）/ 群 at_me / 限频 / 静音 / 去重；`/ai` 命令只对文本生效；语音/文件只识别不触发。

**硬性约束（踩过的坑，必须遵守）**
- 插件运行在 **BeanShell**：方法参数不加 `final`；不用 `try { return ...; } finally {}`；**不要用 `byte[]`/`char[]` 作脚本方法参数**（ClassCastException）；`hostContext.sendBroadcast` 异步 + 限时 join；HTTP 客户端保持纯文本逐字符读写。
- **不要调用 WA 的 `downloadImg`**：同步调用会永久阻塞（实测文件写完后调用不返回），后台线程调用会卡在解释器锁（ANR trace 证据），拖死 worker/微信。
- **不要新增第二个脚本线程/定时器**：BeanShell 解释器锁在脚本方法执行期间持有，多线程会互锁。v1.0.8 已收敛为**单 worker 线程 + 队列 poll(60s) 空闲 tick**，新逻辑必须在这一个线程内完成。
- **WAuxiliary 按 `info.prop` 的 version 缓存编译脚本**：每次改插件必须 ①升 version ②改 `main.java` 一行 ③整目录重推 ④强制停止并重启微信 ⑤plugin.log 确认新版本号 + 配置同步。只改 src 不升版本不会生效（实测）。
- 不要改触发白名单（当前仅 `wxid_lj6mn43zqmhi29`）、不要改用户/设备安全设置、不要提交任何 API Key/token（暂存配置不进 git）。
- 现有文本链路、记忆/人格/工具、后台回复不得回归；先跑基线测试再改。
- 真机操作前先确认设备在线（`adb devices` 应为 8d70e509）；设备有锁屏密码，需要用户解锁时先请求用户。

**基线测试命令**（清理后首次构建会重新生成 `app/src/main/assets/waplugin`）
~~~bash
cd D:/WeChatAI_Mobile
export JAVA_HOME='C:/Program Files/HBuilderX.4.76.2025082103/HBuilderX/plugins/amazon-corretto'
export ANDROID_HOME='D:/WeChatAI_Mobile/toolchain/android-sdk'
./gradlew :app:testDebugUnitTest :app:assembleDebug --no-daemon   # App 单测 33 项应全绿
bash test/plugin-harness/run.sh mock                              # 插件 harness 37 项应全绿
python tools/build_plugin.py
~~~

**任务：Phase B（先 B1 后 B2，分阶段交付）**

**B1 图片传输（不依赖视觉 API，可独立验收）**
1. 插件：图片消息时，除 `msg_type/text` 外只上报字符串字段：`image_md5`（`ImageMsg.getMd5()`）、`image_url`（bigImgUrl 优先、midImgUrl 兜底）、`image_key`（`ImageMsg.getKey()`）。不调用 downloadImg、不做耗时代码；仍是单 worker 线程组装事件。
2. App：BridgeJson/ChatEvent 解析这些可选字段；App 侧用 `image_url` HTTP 下载图片字节，再用 `image_key` 按微信图片 AES 规则解密（先用真机样本验证算法，可先写独立脚本验证）；成功写入 App 私有缓存并设置 `media_path`（协议字段已预留，旧插件无字段=占位）。
3. App 端保持兼容与降级：下载/解密失败、字段缺失、文件损坏 → 回落 Phase A 占位，不阻塞、不崩溃。
4. 测试：App 单测（BridgeJson 新字段、下载失败降级、旧事件兼容）、插件 harness（图片事件含 md5/url/key，不触发下载，文本/表情包回归）。
5. 真机：第二账号发图片 → App 日志显示下载/解密成功、media_path 存在；AI 仍正常文字回复（未接视觉前提示词说明看不到画面）。

**B2 视觉模型（需要用户提供视觉 API Key，不要编造 Key/Provider）**
1. 扩展 `LlmMessage` 为多模态内容（文本 + 图片 data URL/字节）；`ProviderConfig` 增加 vision 配置（启用开关、独立 vision baseUrl/model/apiKey，或复用 OpenAI 兼容 provider）；支持 OpenAI 兼容 `image_url`（base64 data URL）、Anthropic content blocks、Gemini inline_data。DeepSeek `deepseek-chat` 不支持图片，视觉模型需单独配置（如 Qwen-VL / GPT-4o-mini / Gemini Flash）。
2. 图片消息时把下载/解密后的图片交给视觉模型，让 AI 能自然描述/回应；失败或未配置视觉模型自动回落 Phase A 占位提示词；提示词明确禁止编造未看到的内容。
3. 隐私：图片会上传用户配置的视觉 API，需用户明确同意；不要编造 Key。
4. 测试：Llm 多模态序列化单测（OpenAI/Anthropic/Gemini 各自格式）；AgentEngine 图片事件走视觉 provider 的路径（ScriptedTransport 断言请求体含 image_url/data URL）；降级路径单测；真机用用户提供的视觉 API 验证（或先用本地 mock vision server 验证请求格式）。

**交付物**
1. 代码 + 单元测试（App：BridgeJson/ChatEvent/AgentEngine/Llm/Config；插件：MockMsg/Harness 增加图片字段用例），App 单测与 harness 全绿；
2. 真机验证记录：插件新版本「已加载」+ 心跳；第二账号发图片 → App 下载/解密成功（media_path）+（B2）AI 描述画面；文本/表情包回归；
3. 更新 `docs/02`（新事件字段）、`docs/03`（版本/安装）、`docs/04`（多模态提示词）、`docs/06`（测试/验收）、`docs/07`（限制）、`HANDOVER_NEXT.md`，更新 `dist/` 产物并给出 sha256；
4. git 提交信息清晰（不要含 Key/token/调试截图）；
5. 版本：插件按改动升 version（建议 1.1.0 起），App 视情况升 1.1.0 / versionCode 3，dist 命名同步。

**当前设备/环境（开始前确认）**
- 设备需用户解锁；`adb devices` 看到 `8d70e509`。
- App 已安装 1.0.1 且可开发：`paused=false`、triggers 白名单、`autoStart=true`；配置里是 **Mock LLM**（`http://127.0.0.1:19090/v1`）。
- 上一会话结束时 PC 上 mock 已停止：B1/B2 测试前需要 `python tools/mock_llm.py 19090` + `adb reverse tcp:19090 tcp:19090`，或在 App 填用户真实 Key（不要写进仓库）。
- 桥接：`adb forward tcp:18765 tcp:18765`；token 在 App shared_prefs 的 `settings_json` 里（见 HANDOVER §3）。
- B1 用 mock 即可验证；B2 必须用户提供视觉 API（先询问，不要编造）。

**工作方式**：先输出计划等我确认；每完成一个阶段汇报进度、测试结果和下一步；遇到需要视觉 API / 设备解锁 / 改系统设置时先询问我。不要一次性大改，优先小步可验证。
