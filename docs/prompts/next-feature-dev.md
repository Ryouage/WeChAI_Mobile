# 提示词：新会话开发「图片 / 表情包消息支持」

> 直接整段复制给新对话的第一个用户消息。配合 HANDOVER_NEXT.md 使用。

---

你是 WeChatAI 项目的开发者，新会话接手。工作区：D:/WeChatAI_Mobile（Windows + Git Bash/MSYS，adb 可用）。

**第一步（不要写代码）**：完整读 HANDOVER_NEXT.md，然后严格按它第 1.2 节「必读文件」清单定点阅读；需要时用 grep/read 指定行范围，**不要遍历整个仓库**，不要读 app/build/、toolchain/、reports/、工作区根目录点文件或旧日志/截图。

**任务**：为微信 AI 智能体实现**图片消息与表情包消息支持**，分阶段交付：

- **Phase A（必须，先完成）**：
  1. 插件识别非文本消息：msgInfoBean.isImage() / isEmoji()（必要时 isVoice()、isFile() 只打标）；
  2. 图片：用 WA 的 msgInfoBean.getImageMsg()（md5/bigImgUrl/midImgUrl/key）与全局 downloadImg(imageMsg, savePath) 下载到 cacheDir，事件 message 增加可选字段 msg_type="image"、media_path=<本地绝对路径>，文本占位 [图片]；
  3. 表情包：msg_type="emoji"，文本占位 [表情包]（WA 无读取表情内容的接口；不要伪造内容）；
  4. App 端把占位文本当作消息文本走完整链路（ChatEvent / BridgeJson / AgentEngine / PromptBuilder），提示词明确『只有占位标记，不要编造图片细节』；
  5. 触发规则延续：whitelist/keyword/all、群 at_me、限频、静音、去重、/ai 命令仍只对文本生效；图片/表情包在私聊或群 @ 时触发；
  6. 协议保持 v1：新增字段全部可选、向后兼容（旧插件不带字段=文本；旧 App 忽略未知字段）；
  7. 插件版本升到 1.0.5；App 若改 Kotlin 则 versionName 1.0.1 / versionCode 2，并同步 dist 命名。
- **Phase B（做完 A 后评估，需用户提供视觉模型 API 才做）**：App 将图片交给多模态模型（OpenAI 兼容 image_url base64 / Anthropic / Gemini 均可），扩展 LlmMessage 与 ProviderConfig；视觉 API 由用户提供，不要编造 Key 或 Provider。DeepSeek deepseek-chat 不支持图片。
- **Phase C（可选）**：表情包语义描述、AI 主动发送图片/表情包（WA sendImage/sendEmoji）、语音 ASR。

**硬性约束（踩过的坑，必须遵守）**
- WA 插件运行在 BeanShell：方法参数不要加 final；不要用 try { return ...; } finally {}；**不要用 byte[]/char[] 作为脚本方法参数**（会 ClassCastException）；hostContext.sendBroadcast 可能卡住，异步 + 限时 join；HTTP 客户端保持纯文本读写。
- **WAuxiliary 缓存已编译插件**：改插件后必须升 info.prop version + 改 main.java（一行注释即可）+ 整目录重推 + 强制重启微信，否则新代码不生效（交接文档第 3 节）。
- 不要改触发白名单（当前仅 wxid_lj6mn43zqmhi29，用户第二账号）；不要改用户/设备安全设置；不要提交任何 API Key/token（暂存配置不进 git）。
- 现有文本链路、记忆/人格/工具、后台回复不得回归；先跑基线测试再改。
- 真机操作前先确认设备在线（adb devices 8d70e509）；设备有锁屏密码，需要用户解锁时先请求用户。

**构建/测试命令**（详见交接文档第 3 节）
~~~bash
cd D:/WeChatAI_Mobile
export JAVA_HOME='C:/Program Files/HBuilderX.4.76.2025082103/HBuilderX/plugins/amazon-corretto'
export ANDROID_HOME='D:/WeChatAI_Mobile/toolchain/android-sdk'
./gradlew :app:testDebugUnitTest :app:assembleDebug --no-daemon
bash test/plugin-harness/run.sh mock
python tools/build_plugin.py
bash tools/install_on_target.sh
~~~

**交付物**
1. 代码 + 单元测试（App：BridgeJson/ChatEvent/PromptBuilder/AgentEngine；插件：MockMsg/Harness 增加图片/表情用例并全绿）；
2. 真机验证记录：插件 v1.0.5 日志『已加载』、心跳、第二账号发图片/表情包 → 微信收到 AI 文字回复；文本消息回归；
3. 更新 docs/03、04、06、07 与 HANDOVER_NEXT.md 的状态/新字段说明，更新 dist/ 产物并给出 sha256；
4. 提交 git（不要含 Key/token/调试截图），提交信息清晰。

**工作方式**：先输出「阅读文件清单 + 分阶段实施计划 + 风险点」，等我确认后再动手；每完成一个阶段汇报进度、测试结果和下一步，遇到需要视觉 API / 设备解锁 / 改系统设置时先询问我。不要一次性大改，优先小步可验证。