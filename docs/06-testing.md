# 测试报告

> 检查点时间：2026-11-24（会话中断前）。本文件记录**已实际执行**的验证结果与**待复跑**项，避免把未验证内容写成已通过。

## 1. 测试环境

| 项目 | 值 |
|---|---|
| 测试机 | HONOR EBG-AN10，Android 12（SDK 31），HarmonyOS 4.2.0.121 |
| 微信 | 8.0.71（WAuxiliary 声明适配 8.0.44~8.0.65，存在版本风险） |
| root / LSPosed | **无**（设备当前无可用的 Zygisk/LSPosed；KernelSU 应用存在但未启用） |
| 构建环境 | JDK 17.0.12（HBuilderX 内置 Corretto），Gradle 8.9，Android SDK platform-34 / build-tools 34.0.0 |
| Mock LLM | 本机 Python HTTP 服务（`tools/mock_llm.py`），通过 `adb reverse` 供手机访问 |
| App | com.wechatai.app，debug 构建 |

## 2. JVM 单元测试（已通过）

命令：
```bash
cd D:/WeChatAI_Mobile
export JAVA_HOME='C:/Program Files/HBuilderX.4.76.2025082103/HBuilderX/plugins/amazon-corretto'
export ANDROID_HOME='D:/WeChatAI_Mobile/toolchain/android-sdk'
./gradlew :app:testDebugUnitTest --no-daemon
```

结果：**BUILD SUCCESSFUL**。覆盖：

- `CoreTest`：工具协议解析（reply/tool/code fence/纯文本）、回复消毒与分段/长度限制、记忆检索排序、人格有界演化与证据门槛、态度有界更新、JSON 容错、trait 裁剪。
- `AgentEngineTest`：正常回复、纯文本兜底、工具调用与审计、未授权工具拒绝、LLM HTTP 错误 → error action、暂停 skip、重复事件 skip、提示词包含记忆/人格。
- `ConsolidatorTest`：摘要/记忆/态度巩固、人格反思有界演化与历史记录、LLM 失败降级、巩固阈值。

## 3. 插件 JVM 仿真测试（21/22 → 修正断言后待复跑）

命令：
```bash
bash test/plugin-harness/run.sh          # mock 模式（内置 Mock WA API + Mock 桥接）
bash test/plugin-harness/run.sh real 18765 <token>   # 真实 App 桥接
```

实现方式：BeanShell 2.0b5 + MockHost（模拟 WA 全局函数：sendText/queryHistoryMsg/getFriendList/getGroupList/配置读写/日志/通知等），加载真实插件脚本 `plugin/WeChatAI/main.java` 与 `src/*.java`，驱动 `onHandleMsg` 并断言发出的消息。

最近一次 mock 模式结果（修复前）：**21 通过 / 1 失败**，唯一失败是测试自身断言错误（多段回复第二段实际带上了回复前缀，属于预期行为），已修正断言，**待复跑确认 22/22**。

覆盖场景：
- onLoad 自动从 App 同步配置、上报心跳
- 私聊消息触发回复、回复目标会话正确、事件含 talker 与历史
- 群聊未 @我 不回复；@我 回复并带 `[AtWx=...]`
- `/ai status`、`/ai off` 后不回复、`/ai mute` 后不回复、`/ai unmute`
- 静默时段不回复
- App 返回 skip 时不发送；App 返回错误时通知提醒
- 多段回复分条发送、回复前缀生效
- 同一 msgId 重复投递去重
- onUnload 清理

### 待修复：`real` 模式联调挂起

在 2026-11-23 23:52 的 E2E 中，第 14 步「插件 ↔ 真实 App 联调」出现挂起（E2E 进程与 Harness JVM 一直等待），已人工终止。下次优先排查：
1. 手动运行 `bash test/plugin-harness/run.sh real 18765 <token>`（需先 `adb forward tcp:18765 tcp:18765` 并启动 App），观察 Harness 是否异常退出但 JVM 因插件非 daemon 线程不退出；
2. 在 `Harness.main` 外层加 `try/finally { System.exit(...) }`；
3. E2E 中对 harness 子进程增加超时、输出落盘与 kill 清理。

## 4. App 真机端到端测试（32/32 通过）

命令：
```bash
python tools/e2e_test.py
```

链路：PC 脚本 → `adb forward` → 手机 App（真实 SQLite/引擎/桥接） → `adb reverse` → PC Mock LLM。

**最近一次完整 App E2E 结果：通过 32，失败 0。** 覆盖：

| 分类 | 断言 |
|---|---|
| 安装/启动 | APK 安装成功、MainActivity 冷启动成功 |
| 鉴权 | 无令牌 401、错误令牌 401 |
| 配置下发 | debug 接口写入模型/行为配置、重启桥接可用、清空数据 |
| 插件配置接口 | `/v1/plugin/config` 返回触发规则 |
| 消息回复 | mock LLM 回复写入 reply、分段/延迟字段正确 |
| 工具调用 | `time_now` 被调用并写入 tool_audit |
| 去重 | 重复 event_id 返回 skip/duplicate |
| 记忆巩固 | 摘要生成、2 条记忆落库、态度 affinity 0.5→0.55、摘要/记忆内容可在 state 查询 |
| 人格反思 | 人格版本 1→2、自我叙事含"倾听"、empathy 0.60→0.65（≤0.05 有界）、演化历史记录理由 |
| 暂停 | paused 时返回 skip/paused |
| 心跳 | `/v1/heartbeat` 后 state 显示插件在线 |

证据：运行日志（检查点前）见会话记录；截图：
- `reports/screen_page2.png`：桌面上的 WeChatAI 图标
- `reports/screen_tap.png`：App 首页真机截图（后台服务运行中、桥接 127.0.0.1:18765、模型 DeepSeek、人格 v1）

> 注意：`tools/e2e_out.log` 在挂起的那次运行中被截断为 0 字节；重新执行 `python tools/e2e_test.py` 可复现 32/32。

## 5. 真机插件验收清单（尚未执行，需要带 root/LSPosed 的设备）

1. 安装 WAuxiliary APK，LSPosed 中启用并勾选微信作用域，重启微信；
2. 部署插件到 `/storage/emulated/0/Android/media/com.tencent.mm/WAuxiliary/Plugin/WeChatAI`；
3. 微信 → 设置 → WAuxiliary → 插件管理，启用 WeChatAI，打开设置填入桥接地址/令牌，测试连接；
4. App 配置模型、启动后台服务；
5. 用另一账号/好友发消息，验证：回复内容、延迟、群 @ 回复、白名单、静默时段、限频、mute、`/ai status`；
6. 观察 App 日志与 `/v1/debug/state`：消息、记忆、态度、人格演化是否按预期增长；
7. 杀进程/重启手机后验证后台恢复与插件重连。

## 6. 自动化资产

| 文件 | 用途 |
|---|---|
| `app/src/test/java/com/wechatai/app/core/*.kt` | core 单元测试 |
| `test/plugin-harness/` | 插件 JVM 仿真（BeanShell + MockHost + Mock 桥接） |
| `tools/mock_llm.py` | OpenAI 兼容 Mock LLM（含工具协议、巩固/反思 JSON） |
| `tools/e2e_test.py` | App 真机 E2E |
| `tools/build_plugin.py` | 插件 zip 打包 |
| `tools/e2e_out.log` | E2E 输出（检查点时为 0 字节，需重跑） |
## 7. 检查点状态（2026-11-23 23:58）

- `bash resume.sh` 已验证通过：Gradle BUILD SUCCESSFUL（含单元测试）、插件 zip 重建成功、dist 产物重建后 git 工作区干净。
- 当前 HEAD 提交 `9fa6658`；上一条检查点提交 `7eb4471`。
- 待复跑/待修项见 `HANDOFF.md` §5 与本文 §3、§5。
