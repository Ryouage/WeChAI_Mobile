> **新会话入口（开发新功能 / 代码审查）**：先读 `HANDOVER_NEXT.md`；配套提示词：`docs/prompts/next-feature-dev.md`、`docs/prompts/code-review.md`。

# HANDOFF · WeChatAI（微信个人 AI 智能体）

> 检查点时间：2026-11-23 23:55；目标设备部署与联调：2026-11-24 19:35
> 状态：**目标设备已完成真实微信消息自动回复验收 ✅（Mock LLM：收消息→插件→App→LLM→App→插件→微信回复，已在聊天中可见）；后台存活通过 ColorOS「完全允许后台行为」解决；插件 v1.0.2。下一步：多轮记忆/人格/重启持久化验收，之后可换真实大模型 API。**
>
> **重要环境约定（用户澄清）：目标设备具备 root 权限与 Zygisk，可安装 LSPosed + WAuxiliary。**
> 当前通过 adb 连接的测试机（HONOR EBG-AN10，无 root）仅用于 App 侧与协议联调，**不作为目标环境参考**；真实微信内插件验收以目标设备为准。

---

## 1. 目标（原始需求）

编写一个安卓 APP，基于开源 LSPosed 模块 **WAuxiliary**，实现一款基于微信运行的、具有**分层记忆**和**有限工具权限**的个人 AI 智能体：

- 接入大模型 API；
- 在安卓设备上**后台运行**；
- 按设定好的人格提示词**自主回复微信消息**；
- 可选：不设定过多初始人格提示词，让 AI 随聊天记录增加产生**性格的自主变化**与**对列表聊天对象态度的自主变化**。

## 2. 当前完成度总览

| 模块 | 状态 |
|---|---|
| 架构设计（App 大脑 + WAuxiliary 插件手脚，本机 HTTP 桥接） | ✅ 完成并有文档 |
| Android App（Kotlin/Compose）：模型接入、分层记忆、人格演化、工具权限、后台服务、控制台 UI | ✅ 完成 |
| App 真机验证（安装、UI、桥接、LLM、工具、巩固、反思） | ✅ 32/32 E2E 通过 |
| WAuxiliary 插件（BeanShell）：触发/过滤/桥接/设置/命令/重连 | ✅ 完成 |
| 插件 JVM 仿真测试（Mock WA API） | ✅ 21/22（唯一失败为测试断言问题，已修复待复跑） |
| 插件 ↔ 真实 App 联调 E2E（JVM） | ✅ 33/33（含联调步骤） |
| 真实微信内插件端到端验证 | ⏳ 目标设备已就绪；**待用户批准后部署 App+插件并验收** |
| 文档 | ✅ 除最终报告外基本完成（已按 root+Zygisk 目标设备更新） |
| 交付物 | ✅ `dist/WeChatAI-App-1.0.0-debug.apk`、`dist/WeChatAI-Plugin-1.0.0.zip` |

## 3. 已实现内容

### 3.1 Android App（`app/`）

**核心（纯 JVM，可单测）** `app/src/main/java/com/wechatai/app/core/`：
- `llm/Llm.kt`：OpenAI 兼容 / Anthropic / Gemini 三种客户端；可替换 `LlmTransport`（HttpURLConnection 实现 + 测试注入）
- `agent/AgentEngine.kt`：消息处理主流程（L0 写入、上下文检索、LLM 循环、工具调用、回复消毒）
- `agent/PromptBuilder.kt`：人格/态度/摘要/记忆/工具/协议的完整系统提示词
- `agent/Consolidator.kt`：L2 摘要、L1 记忆提取、L3 态度更新、周期人格反思
- `agent/ToolProtocol.kt`、`agent/ReplySanitizer.kt`
- `memory/`：`AgentStore` 接口、`InMemoryAgentStore`、`MemoryRetrieval`（关键词+时间衰减+重要性+关系相关）
- `persona/PersonaEngine.kt`：有界演化（性格 ≤0.05/次、态度 ≤0.08/次、证据门槛、价值观/边界不可变）
- `tools/Tools.kt`：工具注册表、权限（off/auto）、限频、审计；工具：memory_search/memory_save/time_now/web_search/note_add/note_list/persona_note
- `bridge/LocalHttpServer.kt`、`bridge/BridgeJson.kt`：本机 HTTP/1.1 服务与协议编解码
- `config/Config.kt`、`model/Models.kt`、`util/Json.kt`

**Android 层** `app/src/main/java/com/wechatai/app/`：
- `data/WeChatAiDb.kt`：SQLite 实现（messages/memories/summaries/persona/evolutions/attitudes/tool_audit/kv）
- `data/SettingsRepository.kt`：设置 JSON 持久化、令牌生成（首次启动落盘）
- `AppContainer.kt`、`BridgeController.kt`：依赖装配、路由、鉴权、限频、心跳、调试接口（仅 debug 构建）
- `service/AgentService.kt`：前台服务（dataSync）+ 常驻通知 + 5 分钟 tick
- `service/BootReceiver.kt`：开机自启
- `deploy/PluginDeployer.kt`：从 assets 一键部署插件到微信插件目录 / 导出 zip
- `ui/`：Compose 控制台（首页/记忆/人格/模型/设置/工具/插件部署/日志/模拟聊天/联系人档案）
- `app/build.gradle.kts`：preBuild 自动把 `plugin/WeChatAI` 同步进 APK assets（一键部署用）

### 3.2 WAuxiliary 插件（`plugin/WeChatAI/`）

- `info.prop`、`main.java`（加载模块 + 宿主回调）
- `src/Http.java`：原生 Socket HTTP 客户端（避开 localhost 明文策略；含 chunked 解码）
- `src/Config.java`：配置读写（config.prop）、静默时段、CSV 列表、会话 mute
- `src/Bridge.java`：事件组装（含 queryHistoryMsg 历史/群信息）、POST /v1/event、回复分条发送、心跳、错误节流通知
- `src/Service.java`：onLoad/onUnload、单线程队列 worker、定时同步/心跳线程、去重、限频、触发判断
- `src/Commands.java`：`/ai status|on|off|test|sync|mute|unmute|bind|token|clear|help`
- `src/SettingsUi.java`：原生 Dialog 设置（桥接地址/令牌/触发方式/群设置/黑白名单选择器/限频/静默/前缀/状态）
- `readme.md`

### 3.3 测试与工具（2026-11-24 更新）

- `app/src/test/java/com/wechatai/app/core/`：CoreTest、AgentEngineTest、ConsolidatorTest（JVM）
- `test/plugin-harness/`：BeanShell 2.0b5 + MockHost（模拟 WA API/桥接）+ Android 类 stub + `Harness.java`（22 项断言，支持 mock/real 模式）
- `tools/mock_llm.py`：OpenAI 兼容 Mock LLM（工具协议、巩固/反思 JSON、请求日志）
- `tools/e2e_test.py`：App 真机 E2E（32 项断言；第 14 步插件联调待修复）
- `tools/build_plugin.py`、`tools/build_apk.bat`、`tools/install_on_target.sh`（目标设备 adb 安装辅助）
- `README.md`、`docs/01~07`
- `resume.sh`（一条命令恢复：构建+单测+插件打包；`DEVICE_E2E=1` 可跑真机 E2E）

### 3.4 文档

- `docs/01-architecture.md`：总体架构、消息流、模块划分、分层记忆、数据模型、安全
- `docs/02-bridge-protocol.md`：桥接协议 v1（ping/plugin config/event/heartbeat/错误码）
- `docs/03-installation.md`：安装、部署插件、启用、命令、FAQ
- `docs/04-memory-persona.md`：分层记忆与人格演化设计细节
- `docs/05-tools-security.md`：工具权限、审计、桥接安全、隐私
- `docs/06-testing.md`：测试报告（已验证/待复跑/真机验收清单）
- `docs/07-limitations.md`：限制与风险

## 4. 已验证的证据

1. **单元测试**：`./gradlew :app:testDebugUnitTest` → BUILD SUCCESSFUL。
2. **App 真机 E2E**：`python tools/e2e_test.py` → **通过 33，失败 0**（安装/启动、鉴权、回复、工具审计、去重、记忆巩固、人格反思 v1→v2、暂停、心跳、插件↔真实 App 联调）。
3. **真机 UI 截图**：`reports/screen_tap.png`（App 首页：后台服务运行中、桥接 127.0.0.1:18765、DeepSeek、人格 v1）、`reports/screen_page2.png`（桌面图标）。
4. **插件仿真**：21/22（mock 模式；唯一失败为测试断言，已修复待复跑）。
5. 交付物哈希：
   - APK `dist/WeChatAI-App-1.0.0-debug.apk` sha256 `2e5922bfb04115333d810bfa2c1556c7bd71972ca53f8e653f37a1c90646f839`
   - 插件 zip `dist/WeChatAI-Plugin-1.0.0.zip` sha256 `05ba4021ff24af97e93af29601e0aa0082ceea998f935e7c91e88cea2209f4a5`

## 4.0 目标设备部署联调进展（2026-11-24 19:35）

已打通：
1. debug APK 安装并运行（Android 17；为兼容 ColorOS 将 FGS 类型改为 dataSync，targetSdk 34 不受 Android 15 六小时限制影响）；
2. 插件部署到 WAuxiliary 插件目录；**WAuxiliary「插件总开关」默认关闭**，已在 微信→设置→WAuxiliary→插件 中打开，并单独启用 WeChatAI 1.0.1；
3. 插件加载成功：trace 显示 ping/config/heartbeat 全部 200，App 侧 `plugin_last_seen_at` 更新，插件 config.prop 被同步重写（keyword 触发、owner wxid）；
4. 后台存活：ColorOS 应用速冻实测会冻结 App（广播/startService 唤醒无效）；已在系统设置把 WeChatAI 耗电管理设为「完全允许后台行为」，之后后台 80 秒+ 桥接仍正常。

部署中修复：
- WA 的 BeanShell 对 byte[]/数组参数不兼容（ClassCastException）→ 插件 HTTP 客户端重写为纯文本逐字符读写；
- 增加 WakeReceiver/WakeService 与插件异步限时唤醒广播（作为兜底，不阻塞）；
- 插件版本 1.0.1；打包脚本按 info.prop 读取版本。

真实收发验收（2026-11-24 19:54）：第二账号发送「小满测试 finale」，App 收到事件并回复（replies_today=4、Mock requests=7），微信聊天中出现 AI 回复「你好呀，我是小满，刚看到消息。」，截图 reports/target_reply_success_chat.png。✅

**重要坑：WAuxiliary 会缓存已编译插件脚本**，只改文件不生效；必须提升版本+修改 main.java+整目录重推后重启微信。v1.0.2 部署后发送链路验证成功（开机自检消息发到文件传输助手）。

A 阶段验收（2026-11-24 20:15）已完成：多轮记忆/摘要/态度/人格/重启持久化均验证通过（Mock LLM）。
- 记忆：8 条内容相关记忆；摘要随聊天内容更新（咖啡/猫/爬山/考试/吉他/电影/下雨/大理等）。
- 态度：affinity 0.90、trust 0.74、stance「亲近的朋友」、interaction_count 8。
- 人格：v1→v3，warmth 0.55→0.61、empathy 0.60→0.70（单步≤0.05），narrative/style 生成。
- 重启 App 后数据完整保留；插件重启微信后自动重连。
- **已知限制**：第二账号在约 1 秒内连发 4 条消息时，WA 回调只触发了 3 条、发出 2 条回复（极短时间连发会丢回调/串行处理延迟）；单条/间隔发送正常。插件 v1.0.3 已关闭 trace 文件写入以减少 sdcard I/O 开销。
- 触发方式当前为白名单（仅 wxid_lj6mn43zqmhi29 自动回复）。
B 阶段（真实 DeepSeek 接入）与 C 阶段（提示词修复）已完成：
- DeepSeek deepseek-chat 已接入并验证真实回复；白名单触发（仅 wxid_lj6mn43zqmhi29）。
- 修复 ColorOS 冻结微信导致的回复延迟：微信也设为「完全允许后台行为」；插件 v1.0.4 在"收到消息→等待 App 回复→发送"期间持有 PARTIAL_WAKE_LOCK，实测息屏后台回复约 2 秒。
- 记忆巩固提示词修复：摘要只描述对方与关系；记忆提取只从对方消息提取、明确不提取 AI 自述/寒暄。新增单测 extractPromptOnlyUsesPeerMessages。
- 干净记忆测试（清空数据后真实对话）：记忆仅 2 条（糯米、冰美式），无 AI 自述噪声；摘要干净并包含杭州出差；DeepSeek 回复中自然引用了"糯米"（例如"糯米怎么办，找人帮忙照看吗？"）。
- 已知小问题：L1 记忆提取对"下周三去杭州出差"未入库（摘要里有），可在后续优化提取提示/阈值。
收尾已完成（2026-11-25 00:05）：App 已 force-stop、自动回复/触发器关闭、App 内大模型 Key 清空（控制台临时 Key 由用户删除）、测试数据清空、插件 wcai_enabled=false、恢复屏幕超时/stayon、清理 adb 映射；设备可正常使用。下次开发重新启用步骤见 HANDOVER_NEXT.md §7.1。

## 4.1 目标设备实测（2026-11-24，只读）

目标设备已接入 adb（序列号 `8d70e509`）并通过 `bash tools/check_target.sh` 只读检查（PASS=10 / WARN=2 / FAIL=0）：

| 检查项 | 结果 |
|---|---|
| 设备/系统 | OnePlus **PJZ110**，**Android 17（SDK 37）**，ColorOS 17.0.0.103 |
| root | **KernelSU**（`su -c id` → `uid=0(root)`） |
| Zygisk/LSPosed | `zygisk_lsposed`、`zygisksu` 模块已安装，LSPosed 日志正常 |
| 微信 | **8.0.65**（WAuxiliary 适配范围内） |
| WAuxiliary | `io.github.wauxv.v1` **1.2.7.r1499**，日志确认已注入微信进程；另有旧包 `me.hd.wauxv` 1.2.7.r1418 |
| 插件目录 | `/sdcard/Android/media/com.tencent.mm/WAuxiliary/Plugin` 已存在（当前仅 demo 插件） |
| 页大小/ABI | 4KB / arm64-v8a（无 16KB 对齐问题） |
| 待办 | App 未安装、WeChatAI 插件未部署 |

**本轮 Android 17 兼容加固**（已构建、单测通过）：
- API 34+ 前台服务改用 `specialUse`（避免 Android 15+ dataSync 6 小时限制），API 29~33 回退 `dataSync`；
- manifest 增加 `FOREGROUND_SERVICE_SPECIAL_USE` 权限、`foregroundServiceType="dataSync|specialUse"`、special-use subtype 属性；
- MainActivity 在 Android 13+ 请求通知权限；
- 新增 `tools/check_target.sh` 只读环境检查脚本；
- 新 APK sha256：`512a6d25e7ba016b52411cb8cea9b88afd585c6af43413d5179e7d920ee8e4a8`（插件 zip 未变：`05ba4021...`）。

**部署计划（等待用户批准，批准后按顺序执行）**：
1. `adb install -r dist/WeChatAI-App-1.0.0-debug.apk`；
2. `bash tools/install_on_target.sh`（把插件推到 WAuxiliary 插件目录）；
3. 重启微信，等插件加载（LSPosed/插件日志出现 WeChatAI 加载记录）；
4. 启动 App 后台服务，通过调试接口验证插件心跳/配置同步（不发送任何微信消息）；
5. 再进行真实消息自动回复验收（需第二账号或群聊 @ 条件）。

## 5. 未完成 / 已知问题（按优先级）

1. **【已修复】插件 real 模式联调挂起**：根因 = Harness 异常后非 daemon 线程使 JVM 不退出 + Windows 子进程 GBK 解码 UTF-8 输出；已加 `try/finally System.exit`、E2E `encoding="utf-8"`、real 模式断言分支。E2E 33/33（含联调）通过。
2. **【P1，当前最高优先级，待用户批准】目标设备部署 + 真实微信验收**：目标设备（OnePlus PJZ110 / Android 17 / KernelSU / Zygisk LSPosed / 微信 8.0.65 / WAuxiliary 1.2.7 已注入）环境检查全部通过；按 §4.1 部署计划执行，并按 `docs/06-testing.md §5` 验收真实消息收发、记忆、人格演化与重启恢复。
3. **【已完成】targetSdk 恢复 34**：已改回 `targetSdk = 34` 并重跑单元测试/构建（以目标设备现代 Android 为准；31 只是本地排查荣耀启动拦截时的临时值）。
4. **【P2】插件 mock 模式复跑**：修复断言后重跑 `bash test/plugin-harness/run.sh` 确认 22/22，并更新 `docs/06-testing.md`。
5. **【P2】最终报告**：`docs/08-final-report.md` 未写（汇总成果、验证范围、限制、使用说明）。
6. **【P2】E2E 日志被截断**：`tools/e2e_out.log` 当前 0 字节（挂起运行导致），复跑即可恢复。
7. **【P3】插件设置 UI 较简陋**；可选增强（好友/群选择器已实现，更多设置在 App 中）。

## 6. 关键文件索引

```
D:/WeChatAI_Mobile/
├── README.md                    项目总览与快速开始
├── HANDOFF.md                   本文件
├── resume.sh                    一条命令恢复/继续（见 §9）
├── settings.gradle.kts / build.gradle.kts / gradle.properties / local.properties
├── app/
│   ├── build.gradle.kts         含 plugin assets 自动同步任务
│   └── src/main/java/com/wechatai/app/
│       ├── core/...             LLM/记忆/人格/工具/Agent/桥接（纯 JVM）
│       ├── data/...             SQLite + 设置
│       ├── service/...          前台服务/开机自启
│       ├── deploy/PluginDeployer.kt
│       └── ui/...               Compose 控制台
├── app/src/main/assets/waplugin/WeChatAI/   （构建时由 plugin/ 同步生成的副本）
├── app/src/test/java/com/wechatai/app/core/  单元测试
├── plugin/WeChatAI/             WAuxiliary 插件（可交付目录）
├── test/plugin-harness/         插件 JVM 仿真（run.sh / src / mock_prelude.bsh / lib）
├── tools/                       mock_llm.py / e2e_test.py / build_plugin.py / build_apk.bat
├── docs/01~07                   设计/协议/安装/记忆人格/工具安全/测试/限制
├── dist/                        交付物（APK + 插件 zip）
├── reports/                     真机截图（screen_*.png）
├── research/                    调研资料（WAuxiliary 仓库、APK 反编译、官方插件示例）— 不入库
└── toolchain/                   本地工具链（JDK/Gradle/SDK/jadx）— 不入库
```

## 7. 环境与工具链（断点恢复必须知道）

| 项目 | 路径 / 值 |
|---|---|
| JDK 17 | `C:/Program Files/HBuilderX.4.76.2025082103/HBuilderX/plugins/amazon-corretto`（java/javac 17.0.12） |
| Gradle 8.9 | `D:/WeChatAI_Mobile/toolchain/gradle/gradle-8.9`（仓库带 wrapper，分发地址已指向腾讯镜像） |
| Android SDK | `D:/WeChatAI_Mobile/toolchain/android-sdk`（platform-34、build-tools 34.0.0、platform-tools） |
| jadx | `D:/WeChatAI_Mobile/toolchain/jadx`（调研用，已反编译 WAuxiliary 到 `toolchain/dl/wauxv_src`） |
| adb | `C:/Program Files (x86)/platform-tools/adb.exe`（已在 PATH） |
| Python | `D:/Python/python.exe`（3.12） |
| Node | v24（未用于本项目，可忽略） |
| GitHub 代理 | `http://127.0.0.1:7897`（Clash；下载 GitHub 时用 `export https_proxy=...`） |
| Maven 镜像 | Aliyun（已写入 settings.gradle.kts） |
| Gradle 镜像 | `https://mirrors.cloud.tencent.com/gradle/` |
| Android SDK 镜像 | `https://mirrors.cloud.tencent.com/AndroidSDK/` |
| 目标设备（部署对象） | **有 root + Zygisk**（具体机型/Android 版本/微信版本未提供，部署时记录）；可安装 LSPosed + WAuxiliary |
| 当前 adb 连接设备（目标设备） | OnePlus PJZ110，Android 17（SDK 37），序列号 8d70e509，KernelSU + Zygisk LSPosed，微信 8.0.65，WAuxiliary 1.2.7 |
| 历史开发联调设备 | HONOR EBG-AN10（Android 12，无 root，已断开），仅用于 App/协议自动化验证 |

**注意（MSYS/Git Bash）**：运行 adb 涉及设备绝对路径时加 `export MSYS_NO_PATHCONV=1`，否则 `/sdcard/...` 会被转换成 Windows 路径。

## 8. 常用命令

```bash
# 环境变量（每次新 shell 需要）
export JAVA_HOME='C:/Program Files/HBuilderX.4.76.2025082103/HBuilderX/plugins/amazon-corretto'
export ANDROID_HOME='D:/WeChatAI_Mobile/toolchain/android-sdk'

cd D:/WeChatAI_Mobile

# 构建 APK
./gradlew :app:assembleDebug --no-daemon
# 单元测试
./gradlew :app:testDebugUnitTest --no-daemon
# 插件打包
python tools/build_plugin.py
# 目标设备只读环境检查（root+Zygisk）
bash tools/check_target.sh
# 插件 mock 仿真
bash test/plugin-harness/run.sh
# App 真机 E2E（需连接手机；首次需手动点开 App 一次）
python tools/e2e_test.py
# 启动 mock LLM（E2E 会自动启动；手动调试时）
python tools/mock_llm.py 19090
# 安装/启动 App
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.wechatai.app/.ui.MainActivity
# 读取桥接令牌
adb shell run-as com.wechatai.app cat shared_prefs/wechatai_settings.xml
```

## 9. 恢复步骤（断电后）

```bash
cd D:/WeChatAI_Mobile
bash resume.sh
```

`resume.sh` 会：设置工具链环境变量 → 重建 local.properties（如缺失）→ 清理 adb forward/reverse → 构建 APK + 跑单元测试 → 打包插件 → 打印交付物路径与下一步清单。可选设置 `DEVICE_E2E=1` 额外跑真机 E2E（需设备在线且 App 已手动启动过一次）。

**恢复脚本已验证（2026-11-23 23:58）**：`bash resume.sh` 退出码 0， Gradle `BUILD SUCCESSFUL`（含 `:app:testDebugUnitTest`），插件 zip 重建成功，dist/ 产物重建后 git 工作区保持干净。

## 9.1 检查点 git 状态

- 仓库：本地 git（**没有配置 remote**，因此提交只在本地，不会推送；这是有意为之，避免把个人数据/构建产物推到公开仓库）。
- 提交（截至 2026-11-24）：
  - `7eb4471` chore: checkpoint WeChatAI v1.0（完整代码/文档/测试/工具）
  - `9fa6658` chore: remove temporary BeanShell probe scripts
  - `f0f1ab8` docs: checkpoint validation, git state and resume evidence
  - `96352be` feat: target root+Zygisk environment, fix plugin<->App E2E, targetSdk 34
  - `5e3ae0c` feat: target device verified (OnePlus/Android17); Android 14+ specialUse FGS; readonly target checker（当前 HEAD）
- 未入库内容及原因（见 `.gitignore`）：
  - `toolchain/`（JDK/Gradle/Android SDK/jadx，约 1GB+，可从镜像重新安装，路径见 §7）
  - `research/`（WAuxiliary 仓库、APK 反编译结果、插件示例，约 60MB+，可重新 clone）
  - `app/build/`、`.gradle/`、`test/plugin-harness/out/`、`app/src/main/assets/waplugin/`（构建产物，`resume.sh` 可重建）
  - `reports/*.png`（真机截图，本机保留，文档 §4 有说明）
  - `*.log`、`local.properties`（本机路径）
- dist/ 交付物已入库（小体积、便于恢复核对）；`resume.sh` 重建后内容一致，工作区保持干净。
- 2026-11-24 最新验证：targetSdk 34 构建 + 单元测试通过；插件 mock 仿真 22/22；E2E 33/33（含插件↔真实 App 联调）；dist 已用 targetSdk 34 重建。

## 10. 关键坑与修复记录（避免重复踩）

1. **BeanShell 2.0b5 语法限制**（WA 插件运行时同源风险）：
   - 方法参数不能带 `final`；已全部移除；
   - `try { return ...; } finally { ... }` 会导致方法被当成 void（实测）；`Http.wcaiHttpRequest` 已改为"局部结果变量 + finally 后 return"；
   - 避免依赖匿名内部类捕获局部变量 → `Service.java` 改为 LinkedBlockingQueue + 单 worker 线程。
2. **荣耀系统首次启动拦截**：侧载应用在"用户从未手动启动过"时，`adb shell am start`/monkey 均失败（Error type 3 / result -91/-92），桌面手动点开一次后 adb 启动正常。E2E 已适配（真机验收时注意）。
3. **App 设置未落盘**：最初 SettingsRepository 只在内存生成令牌，导致设备上读不到 token；已改为 init 时持久化。
4. **重复 MainActivity**：ui/ui 路径下误建同名文件曾导致编译失败；已修正。
5. **E2E 巩固/反思时序**：无新消息时 consolidate 会提前返回、不累计反思轮次；E2E 改为"发消息 → 巩固"多次累计。
6. **WAuxiliary APK 反编译**：插件运行时/敏感逻辑被混淆/加固，无法从 APK 拿到 API 实现；以官方插件文档 + 同版本插件示例为准（`research/WAuxiliary_Plugin/`）。
7. **设备无 root**：先前会话的 ghostroot 方案无持久化且 overlay 不可用；当前设备仍无 LSPosed，因此真实微信端到端未验证。

## 11. 下一步建议（优先级顺序）

1. 修插件 real 模式联调挂起 → 让 `python tools/e2e_test.py` 全绿（含第 14 步）。
2. 复跑插件 mock 仿真确认 22/22；更新 `docs/06-testing.md`。
3. 在目标设备（root+Zygisk）安装 LSPosed + WAuxiliary + 插件，按 `docs/06-testing.md §5` 做真实微信验收；也可运行 `bash tools/install_on_target.sh` 辅助安装（脚本未在当前设备验证）。
4. ~~targetSdk 恢复 34~~ ✅ 已完成并重跑构建/单测。
5. 写 `docs/08-final-report.md`，汇总交付物、验证范围、限制与使用手册。
6. 可选增强：流式输出、主动发起消息、单个记忆/人格回滚 UI、语义向量检索、多账号隔离。