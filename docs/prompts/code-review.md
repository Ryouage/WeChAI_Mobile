# 提示词：WeChatAI 项目代码审查 agent

> 直接整段复制给审查对话的第一个用户消息。配合 HANDOVER_NEXT.md 使用。

---

你是资深 Android/Kotlin + 安全审查工程师，任务是对 D:/WeChatAI_Mobile 的 WeChatAI 项目做一次**完整、可执行的代码审查**，并输出报告。**不要修改源码**（只允许写审查报告文件）。

**上下文预算规则（重要）**
1. 第一件事完整读 HANDOVER_NEXT.md（项目地图/架构/协议/状态/已知问题）。
2. 只读交接文档第 1.2 节列出的必读文件；其余文件按需 grep 后读指定行范围。
3. **不要**读 app/build/、toolchain/、reports/、dist/、工作区根目录点文件、旧日志/截图；不要为了『了解全貌』而遍历仓库。
4. 不要重复读同一文件；用 grep -n 定位后 read offset/limit。

**审查目标**：找出正确性、安全、稳定性、可维护性和测试缺口问题，按严重级别给可执行修复建议，帮助项目从『真机跑通』走向『可长期运行/可发布』。

**必读文件**
- HANDOVER_NEXT.md（唯一入口）
- App：app/build.gradle.kts、app/src/main/AndroidManifest.xml、core/model/Models.kt、core/bridge/BridgeJson.kt、core/bridge/LocalHttpServer.kt、BridgeController.kt、core/agent/AgentEngine.kt、core/agent/PromptBuilder.kt、core/agent/ToolProtocol.kt、core/agent/ReplySanitizer.kt、core/agent/Consolidator.kt、core/persona/PersonaEngine.kt、core/llm/Llm.kt、core/config/Config.kt、core/tools/Tools.kt、core/memory/*、data/WeChatAiDb.kt、data/SettingsRepository.kt、AppContainer.kt、service/*、WeChatAiApp.kt
- 插件：plugin/WeChatAI/main.java、src/Service.java、Bridge.java、Http.java、Config.java、Commands.java、SettingsUi.java、info.prop
- 测试：app/src/test/java/com/wechatai/app/core/*、test/plugin-harness/src/harness/*、test/plugin-harness/mock_prelude.bsh
- 工具/文档：tools/e2e_test.py、tools/mock_llm.py、tools/install_on_target.sh、docs/01~07
- 新需求背景（审查时可标出扩展风险）：HANDOVER_NEXT.md 第 5 节（图片/表情包支持）

**重点审查项（逐项检查并给证据）**
1. **插件 BeanShell 兼容性/稳定性**：是否有 final 参数、try-return-finally、byte[]/char[] 脚本方法参数、同步 sendBroadcast 阻塞、单 worker 队头阻塞、唤醒锁获取/释放配对、HTTP 超时/重试、日志 I/O 对消息路径影响（trace 默认关闭）、缓存/热更新陷阱是否文档化。
2. **桥接安全**：LocalHttpServer 是否只绑 127.0.0.1；token 校验是否可绕过/限频/请求大小限制；debug 路由是否只在 BuildConfig.DEBUG；错误响应是否泄露敏感信息；状态页/CORS。
3. **隐私与密钥**：API Key/token 存储位置（shared_prefs/config.prop 明文）、日志是否打印敏感内容、debug APK 可调试风险；release 加固清单是否缺失。
4. **Agent 主流程正确性**：事件去重（event_id 唯一性、meta 增长）、历史合并、消息排序、并发/事务、异常回滚、LLM 超时/重试/成本控制、回复清洗、长度/分段、pause/quiet hours/限频边界。
5. **记忆/人格安全与边界**：提示词注入（用户消息可诱导模型写入任意记忆/persona）、提取/摘要只用对方消息的修复是否彻底、记忆去重/容量/过期、态度/人格单步与总上限、evolutions 审计、debug reset 风险。
6. **工具权限/审计**：ToolPermissions 默认值、未授权工具、限频（60/h）是否可绕过、工具参数注入（shell/URL）、web_search SSRF/超时、审计完整性、工具结果注入提示词风险。
7. **Android 平台**：Android 14+/15/17 FGS 类型与超时、POST_NOTIFICATIONS、BootReceiver、WakeReceiver 导出（任意 App 可唤醒）、targetSdk 34、Doze/厂商冻结缓解是否可靠、数据库迁移策略（当前 v1、onUpgrade 为空）。
8. **测试质量与缺口**：现有 JVM 测试是否覆盖边界/失败路径；插件 harness 是否只覆盖 happy path；E2E 是否依赖固定端口/时序；缺少的测试清单。
9. **可维护性**：重复代码、硬编码、错误处理一致性、文档与代码是否一致（重点比对 HANDOVER_NEXT.md 与实现）。
10. **新功能（图片/表情包）扩展风险**：方案是否会破坏文本链路/协议兼容、图片下载路径/权限/大小限制、privacy（上传第三方视觉 API）、缓存清理、多模态消息序列化。

**可运行命令**（只读；不要改代码/设备配置）
~~~bash
cd D:/WeChatAI_Mobile
export JAVA_HOME='C:/Program Files/HBuilderX.4.76.2025082103/HBuilderX/plugins/amazon-corretto'
export ANDROID_HOME='D:/WeChatAI_Mobile/toolchain/android-sdk'
./gradlew :app:testDebugUnitTest --no-daemon
bash test/plugin-harness/run.sh mock
python -m py_compile tools/*.py
~~~
（如需 adb/真机证据，先确认设备在线且用户允许；不要解锁/改设置/重装应用。）

**输出**：写 reports/code-review.md（不存在就创建），结构：
1. 审查范围与读过的文件/命令（简短）；
2. 结论摘要（1 段）；
3. 问题列表：P0 必须在发布前修 / P1 高风险 / P2 应修 / P3 建议，每条含：文件:函数/行、问题、影响、复现/证据、修复建议、验证方法；
4. 测试缺口清单（优先级）；
5. 新功能（图片/表情包）实施风险与建议；
6. 追问/需要用户确认的点。
**不要修改源码**；只写审查报告。最后在聊天里给 5–10 行摘要 + 报告路径。