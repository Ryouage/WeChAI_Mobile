# 测试报告

> 检查点时间：2026-11-24（会话中断前）。本文件记录**已实际执行**的验证结果与**待复跑**项，避免把未验证内容写成已通过。

## 1. 测试环境

| 项目 | 值 |
|---|---|
| 目标设备（部署对象） | **已 root + Zygisk**，可安装 LSPosed + WAuxiliary（具体机型/Android/微信版本未提供，验收时记录） |
| 本地联调测试机（仅 App 侧/协议验证） | HONOR EBG-AN10，Android 12（SDK 31），HarmonyOS 4.2.0.121，**无 root**；**不代表目标环境** |
| 微信（本地联调机） | 8.0.71（WAuxiliary 声明适配 8.0.44~8.0.65，存在版本风险） |
| 构建 | targetSdk 34 / compileSdk 34 / minSdk 26（本地联调机为 Android 12，可正常安装运行 34 target 的应用） |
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

- `CoreTest`：工具协议解析（reply/tool/code fence/纯文本）、回复消毒与分段/长度限制、记忆检索排序、人格有界演化与证据门槛、态度有界更新、JSON 容错、trait 裁剪；**Phase A 新增**：桥接协议可选字段（旧文本事件缺省 text、图片事件 msg_type/media_path、表情包空文本占位兜底、未知 msg_type 回落 text）。
- `AgentEngineTest`：正常回复、纯文本兜底、工具调用与审计、未授权工具拒绝、LLM HTTP 错误 → error action、暂停 skip、重复事件 skip、提示词包含记忆/人格；**Phase A 新增**：图片占位事件正常回复、L0 存占位文本、提示词含占位标记与"不要编造"。
- `ConsolidatorTest`：摘要/记忆/态度巩固、人格反思有界演化与历史记录、LLM 失败降级、巩固阈值；**Phase A 新增**：L1 提取跳过纯占位消息。
- `PromptBuilderTest`（Phase A 新增）：图片/表情包提示词包含占位说明与反编造约束，文本消息不受影响。

## 3. 插件 JVM 仿真测试（37/37 通过）

命令：
```bash
bash test/plugin-harness/run.sh          # mock 模式（内置 Mock WA API + Mock 桥接）
bash test/plugin-harness/run.sh real 18765 <token>   # 真实 App 桥接
```

实现方式：BeanShell 2.0b5 + MockHost（模拟 WA 全局函数：sendText/queryHistoryMsg/getFriendList/getGroupList/配置读写/日志/通知等），加载真实插件脚本 `plugin/WeChatAI/main.java` 与 `src/*.java`，驱动 `onHandleMsg` 并断言发出的消息。

mock 模式结果（2026-11-25 Phase A 复跑）：**通过 37 / 失败 0，全部通过 ✓**。
real 模式（插件连接真实 App 桥接）已纳入 §4 的 E2E 第 14 步，**通过**。

> 基线修复：插件 v1.0.4 的回复唤醒锁在脚本方法签名中用到 `android.os.PowerManager.WakeLock`，而 harness 缺该 stub 导致 `loadJava` 失败、harness 曾一度不可用。Phase A 已新增 `test/plugin-harness/src/android/os/PowerManager.java`（含 `newWakeLock` 与 `WakeLock`），基线恢复 22/22 后才扩展媒体用例。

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
- **Phase A 新增（15 项）**：图片私聊触发回复、事件 `msg_type=image`、文本占位 `[图片]`、事件不带 `media_path`（Phase A 不下载）、历史图片归一化为 `[图片]`、图片回复发往正确会话；表情包 `msg_type=emoji`、占位 `[表情包]`、无 `media_path`；群图片未 @ 不回复、@ 时回复；图片重复投递去重；自己发出的图片不触发命令/回复；媒体用例后文本链路回归。
- Phase A 实测发现 **WA `downloadImg` 与 BeanShell 多线程不兼容**（后台线程卡在解释器锁、worker 被拖死、触发 ANR），因此最终实现改为「只占位、不下载」，`media_path` 预留 Phase B；相关断言随之收敛为 37 项。

### 已修复：`real` 模式联调挂起

根因与修复：
1. **Harness JVM 不退出**：插件启动的 scheduler/worker 线程非 daemon，Harness 抛异常后 JVM 继续存活导致父进程等待。已在 `Harness.main` 外层加 `try/finally + System.exit`。
2. **子进程编码**：Windows 下 Python `subprocess` 默认 GBK 解码 harness 的 UTF-8 中文输出会抛 UnicodeDecodeError；E2E 已显式指定 `encoding="utf-8", errors="replace"`。
3. **real 模式断言**：real 模式下 MockHost 不记录 `lastEventBody`，事件体断言仅应在 mock 模式执行；已加条件。
修复后 E2E 第 14 步 **通过**（`全部通过 ✓`）。

## 4. App 真机端到端测试（32/32 通过）

命令：
```bash
python tools/e2e_test.py
```

链路：PC 脚本 → `adb forward` → 手机 App（真实 SQLite/引擎/桥接） → `adb reverse` → PC Mock LLM。

**最近一次完整 E2E 结果（2026-11-24 复跑）：通过 33，失败 0。** 覆盖：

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
| 插件↔App 联调 | JVM 仿真插件 real 模式连接真实 App 桥接，全部断言通过 |

证据：运行日志（检查点前）见会话记录；截图：
- `reports/screen_page2.png`：桌面上的 WeChatAI 图标
- `reports/screen_tap.png`：App 首页真机截图（后台服务运行中、桥接 127.0.0.1:18765、模型 DeepSeek、人格 v1）

> 注意：`tools/e2e_out.log` 在挂起的那次运行中被截断为 0 字节；重新执行 `python tools/e2e_test.py` 可复现 32/32。

## 5. 目标设备（root + Zygisk）真机插件验收清单（待执行）

> 目标设备已具备 root 与 Zygisk。以下步骤在**目标设备**执行；本地无 root 测试机的数据仅用于 App 侧验证，不作为验收依据。

### 5.1 环境准备

0. 记录：机型、Android 版本、微信版本、LSPosed 版本、WAuxiliary 版本、root 方案（Magisk/KernelSU + Zygisk）。
1. root 管理器启用 **Zygisk**，重启；安装 **LSPosed（Zygisk 变体）**；
2. 安装 WAuxiliary APK（`io.github.wauxv.v1`），LSPosed 中启用并勾选**微信**作用域；
3. 强行停止微信并重新打开（或重启设备），确认 微信 → 设置 → 出现 **WAuxiliary** 入口；
4. 安装 WeChatAI App，打开一次并授权通知/自启动/电池不优化；
5. 部署插件（任选）：
   - App「设置 → 插件部署 → 部署插件」；
   - 或 `bash tools/install_on_target.sh`（adb）；
   - 或手动复制到 `/storage/emulated/0/Android/media/com.tencent.mm/WAuxiliary/Plugin/WeChatAI`；
6. 微信 → 设置 → WAuxiliary → 插件管理 → 启用 WeChatAI → 填入桥接地址/令牌 → 测试连接；
7. App 配置模型（真实大模型或本地 mock，建议先用真实 API 小流量验证）。

### 5.2 功能验收

1. **私聊**：好友发消息 → 插件日志出现"收到消息" → App 调用 LLM → 微信收到回复；回复在预期延迟内、内容自然、不分段异常；
2. **群聊**：默认未 @ 不回复；@ 我时回复并带 `[AtWx=...]`；切到"所有消息"模式验证再改回；
3. **触发规则**：白名单/黑名单/关键词/前缀各验证一次；静默时段内不回复；`/ai off` 后不回复、`/ai on` 恢复；
4. **限频**：连续快速发消息，超过每分钟限制后跳过（App 日志 reason=rate_limited）；
5. **会话暂停**：`/ai mute` / 会话列表长按开关；
6. **记忆**：多轮聊天后触发巩固 → App「记忆」页出现摘要/记忆；再问此前说过的事，AI 能通过 `memory_search` 或提示词记忆回答；
7. **人格/态度**：多轮互动后手动「立即反思」或等待阈值 → 人格版本 +1、演化历史有记录、单次变化有界；联系人档案态度值变化合理；
8. **稳定性**：杀微信/杀 App/重启手机后，后台服务与插件能恢复连接；
9. **兼容性**：记录 WAuxiliary 日志中是否有 Hook/API 异常；若微信版本超出 WAuxiliary 适配范围，说明风险。
10. **图片消息（Phase A）**：第二账号在私聊发一张图片 → 插件日志出现 `收到图片消息，已入队` 与 `已回复 渚 · 1 段 · Xms` → App 事件 `msg_type=image`、`text=[图片]`（Phase A 无 `media_path`）→ 微信收到 AI 文字回复，且回复不描述图片画面细节；
11. **表情包消息（Phase A）**：第二账号发表情包 → App 收到 `msg_type=emoji`、`text=[表情包]`、无 `media_path` → 微信收到 AI 文字回复；
12. **文本回归**：媒体验收后再发普通文本，回复链路正常；`/ai status` 等命令仍只对文本生效；
13. **群聊媒体**：群内发图片（未 @）→ 不回复（图文消息无法携带 @，属预期限制）。

> Phase A 真机验收可先用 `tools/mock_llm.py`（见 HANDOVER_NEXT.md §3），无需真实 API Key；回复内容为 mock。

### 5.3 验收记录模板

```
日期/执行人：
目标设备：机型 / Android / root方案+Zygisk / LSPosed版本
微信版本： / WAuxiliary版本：
App构建：targetSdk 34, versionName 1.0.1 (versionCode 2) / 插件 1.0.8
结果：通过 X / 失败 Y
失败项与日志（App 运行日志 / WAuxiliary 日志 / logcat）：
备注：
```

## 6. 自动化资产

| 文件 | 用途 |
|---|---|
| `app/src/test/java/com/wechatai/app/core/*.kt` | core 单元测试 |
| `test/plugin-harness/` | 插件 JVM 仿真（BeanShell + MockHost + Mock 桥接） |
| `tools/mock_llm.py` | OpenAI 兼容 Mock LLM（含工具协议、巩固/反思 JSON） |
| `tools/e2e_test.py` | App 真机 E2E |
| `tools/build_plugin.py` | 插件 zip 打包 |
| `tools/e2e_out.log` | E2E 输出（检查点时为 0 字节，需重跑） |
## 6.1 Android 14/15 注意事项

- 应用 targetSdk 34；在 Android 14+ 上前台服务需要声明 `FOREGROUND_SERVICE_DATA_SYNC`（已声明）。
- Android 15+ 限制"从 BOOT_COMPLETED 启动 dataSync 类型前台服务"：本项目已在 `BootReceiver` 中捕获异常并发送"未自动启动，点按恢复"通知；如遇开机未自启，打开一次 App 即可恢复。
- 目标设备的 Zygisk/LSPosed 版本需与 Android 版本匹配；升级系统后需重装 LSPosed/WAuxiliary。

## 6.2 目标设备环境实测（2026-11-24，只读检查）

使用 `bash tools/check_target.sh` 对已接入的目标设备做只读检查，结果 **PASS=10 / WARN=2 / FAIL=0**：

| 检查项 | 结果 |
|---|---|
| 设备 | OnePlus **PJZ110**，**Android 17（SDK 37）** |
| root | **KernelSU**，`su -c id` → `uid=0(root)`（`u:r:ksu:s0`） |
| Zygisk / LSPosed | 模块 `zygisk_lsposed`、`zygisksu` 已安装 |
| WAuxiliary | `io.github.wauxv.v1` **1.2.7.r1499**，LSPosed 日志确认已注入微信进程 |
| 微信 | **8.0.65**（在 WAuxiliary 官方适配范围 8.0.44~8.0.65 内） |
| 插件目录 | `/sdcard/Android/media/com.tencent.mm/WAuxiliary/Plugin` 已存在（当前仅 demo） |
| 页大小 / ABI | 4096（4KB）/ arm64-v8a（无 16KB 对齐问题） |
| 待办 | WeChatAI App 未安装；WeChatAI 插件未部署 |

> 该检查只读，不修改设备；部署与重启微信需用户批准后执行。

## 6.3 Android 14+/15+/17 兼容加固（2026-11-24）

- **前台服务类型**：API 34+ 改用 `specialUse`（避免 Android 15+ 对 dataSync 每 24 小时 6 小时的运行时长限制），API 29~33 继续用 `dataSync`；manifest 声明 `dataSync|specialUse` 并写入 `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`。
- **权限**：新增 `FOREGROUND_SERVICE_SPECIAL_USE`；MainActivity 在 Android 13+ 请求 `POST_NOTIFICATIONS`。
- **开机限制兜底**：BootReceiver 捕获前台服务启动异常并发送"点按恢复"通知（Android 12+/15+ 限制）。
- 验证：`aapt2 dump xmltree` 确认 `foregroundServiceType=0x40000001`、specialUse 属性与权限；单元测试 8+4+11 全通过；APK 构建成功（targetSdk 34）。
- 待验证：目标设备安装后验证 specialUse 前台服务、通知权限、后台存活（部署步骤需批准）。

## 7. 检查点状态

- 2026-11-23 23:58：`bash resume.sh` 已验证通过（构建/单测/插件打包/工作区干净）。
- 2026-11-24：targetSdk 恢复 34；插件 mock 模式 22/22；E2E 补齐插件↔App 联调后 33/33；targetSdk 34 构建与单测通过。
- 待目标设备执行：§5 真实微信 + WAuxiliary 验收。
## 9. 目标设备部署实测记录（2026-11-24，OnePlus PJZ110 / Android 17 / KernelSU+Zygisk LSPosed / 微信 8.0.65 / WAuxiliary 1.2.7）

### 已打通

1. 安装 debug APK，Android 17 上 FGS 正常（曾用 specialUse；为兼容 ColorOS 改为 dataSync，targetSdk 34 不触发 Android 15 的 6 小时限制）。
2. 插件部署到 `/sdcard/Android/media/com.tencent.mm/WAuxiliary/Plugin/WeChatAI`；WAuxiliary「插件」页能识别。
3. **WAuxiliary「插件总开关」默认关闭**，必须在 微信→设置→WAuxiliary→插件→插件设置 打开，并单独启用 WeChatAI（否则插件不会加载）。
4. 插件加载后成功连接 App：trace 证据显示 ping 200 → /v1/plugin/config 200 → /v1/heartbeat 200；App 侧 `plugin_last_seen_at` 更新；插件目录 config.prop 被同步重写（keyword 触发、owner wxid 等）。
5. App 保持后台存活：ColorOS 设置「完全允许后台行为」后，退到后台 80 秒以上仍可响应桥接（未设置时会被 `do_freezer_trap` 冻结）。

### 关键修复（部署过程中发现并解决）

- **BeanShell 兼容**：WA 运行时的 BeanShell 对 `byte[]`/数组参数存在 ClassCastException（"Cannot cast primitive value to object type [B"）；已将插件 HTTP 客户端重写为纯文本逐字符读写，不再使用 byte[]/char[] 数组参数。
- **后台冻结**：ColorOS 应用速冻无法用广播/startService 唤醒（实测无效）；正确解法是系统电池设置「完全允许后台行为」；同时保留插件的异步唤醒广播（限时 1.2s，不阻塞）作为兜底。
- **WakeReceiver/WakeService**：App 增加导出唤醒接收器/服务；广播在部分 ROM 上可能挂起，插件侧已放入独立线程限时等待。

### 待完成

- 真实微信消息自动回复验收：**已通过（2026-11-24 19:54）**。第二账号发送「小满测试 finale」，App 记录事件并调用 Mock LLM，微信聊天中出现回复「你好呀，我是小满，刚看到消息。」（截图 reports/target_reply_success_chat.png）。
- **部署坑（已解决）**：WAuxiliary 会缓存已编译插件脚本，仅修改 src 文件不生效；需提升插件版本 + 修改 main.java + 整目录重推 + 重启微信，才会加载新代码（v1.0.2 实测生效）。
- 下一步：多轮消息触发记忆巩固/摘要、人格反思、App 重启持久化、群聊 @ 测试。
### 多轮记忆 / 人格 / 重启持久化验收（2026-11-24 20:15，Mock LLM）

- 多轮消息：messages 9→37；回复正常；记忆 8 条（咖啡/猫/爬山/考试等），摘要随新内容更新；态度 affinity 0.90、trust 0.74、stance「亲近的朋友」；人格 v1→v3（warmth 0.55→0.61、empathy 0.60→0.70，单步≤0.05 有界），narrative/style 生成。
- 反思：mock reflections=3；新对话不足时手动 reflect 返回 evolved=false（证据门槛生效）。
- 重启持久化：force-stop 后重启，messages/memories/summary/persona/attitude 完整保留；FGS 正常；微信重启后插件自动重连并心跳。
- **已知限制**：极短时间内连发多条消息（约 1 秒 4 条）时 WA 回调可能只触发部分消息（实测 3/4），且插件串行处理带来延迟；单条或间隔发送正常。后续可在插件侧增加批量/回调补漏处理。
- 插件 v1.0.3：trace 文件写入改为可配置（默认关闭），减少 sdcard I/O。
### 真实 DeepSeek + 后台延迟修复 + 干净记忆测试（2026-11-24 23:15）

- **真实模型**：DeepSeek（OpenAI 兼容，deepseek-chat）。真实微信消息自动回复验证通过。
- **延迟问题**：曾出现回复延迟数十秒；根因是 ColorOS 在等待窗口冻结微信进程。修复：
  1. 微信应用耗电管理设为「完全允许后台行为」；
  2. 插件 v1.0.4 在"收到消息→等待 App 回复→发送回复"期间持有 PARTIAL_WAKE_LOCK（最长 180s）。
  实测息屏后台场景：消息入库到回复入库约 2 秒。
- **记忆巩固提示词修复（C 阶段）**：
  - 摘要只描述对方（用户）的信息、关系与未完成话题，不记录 AI 自述；
  - 记忆提取仅使用对方消息（代码层过滤 isSelf），明确不提取 AI 自我介绍/寒暄；
  - 新增单测 `extractPromptOnlyUsesPeerMessages`。
- **干净记忆测试**：清空数据后，用真实微信说"养了猫叫糯米 / 喜欢冰美式 / 下周三去杭州出差"。结果：
  - L1 记忆仅 2 条：糯米、冰美式（无 AI 自述噪声）；
  - 摘要干净，包含杭州出差与糯米照看话题；
  - DeepSeek 在后续回复中自然引用"糯米"（"糯米怎么办，找人帮忙照看吗？"），证明真实记忆被使用；
  - 小问题：杭州出差未写入 L1 记忆（摘要已包含），后续可调提取阈值/提示。

## 10. Phase A 图片/表情包真机验收记录（2026-11-25）

**环境**：OnePlus PJZ110 / Android 17（SDK 37）/ KernelSU + Zygisk LSPosed / 微信 8.0.65 / WAuxiliary 1.2.7.r1499.4dcd678；App **1.0.1**（versionCode 2，debug）；插件 **1.0.8**；Mock LLM（`tools/mock_llm.py 19090`，adb reverse）。

**步骤与结果**：

1. 插件加载（plugin.log）：`WeChatAI 微信智能体 v1.0.8 已加载 · 构建 media-b · 桥接 127.0.0.1:18765 · 登录 wxid_43xuohs6jj0t22`，随后 `WeChatAI 已从 App 同步配置`；
2. 第二账号（wxid_lj6mn43zqmhi29）私聊依次发送图片 / 表情包 / 文本，插件日志：

```
18:33:15 WeChatAI 收到图片消息，已入队: wxid_lj6mn43zqmhi29 · msgId=10149792
18:33:17 WeChatAI 已回复 渚 · 1 段 · 633ms
18:33:23 WeChatAI 收到表情包消息，已入队: wxid_lj6mn43zqmhi29 · msgId=10149794
18:33:25 WeChatAI 已回复 渚 · 1 段 · 595ms
18:33:32 WeChatAI 已回复 渚 · 1 段 · 605ms   ← 文本消息
```

3. App 侧（`/v1/ping` + SQLite）：`replies_today=4`、`messages=8`；messages 表包含 `[图片]` → AI 回复、`[表情包]` → AI 回复、`文本回归测试` → AI 回复；
4. 微信聊天窗口实际收到对应文字回复（用户确认）。

**结论**：Phase A 通过。图片/表情包以占位标记走完整链路并正常文字回复；文本链路不回归；群聊未 @ 的媒体不触发（设计如此）。

**本轮发现并修复的问题**：

- WAuxiliary 会**按插件 version 缓存已编译脚本**：只改 `main.java`/`src` 不升 version，微信重启后仍运行旧代码（两轮现象完全一致，v1.0.5→1.0.6 升版后强制重编译才验证通过，后续 1.0.7/1.0.8 同理）；
- WA `downloadImg` 与 BeanShell 多线程不兼容：后台线程调用会卡在解释器锁（ANR trace：`Thread-6 Blocked waiting to lock held by Thread-5`），worker 被拖死 → 最终改为「只占位、不下载」，`media_path` 预留 Phase B；
- v1.0.4 起存在的 scheduler 线程与 worker 争抢 BeanShell 解释器锁问题：scheduler 在 `Thread.sleep(60000)` 期间持锁，worker 随机被阻塞（实测表情包/文本延迟超过 1 分钟）。v1.0.8 改为**单线程 worker + 队列 poll(60s) 空闲 tick** 后，本次实测三条消息均在 700ms 内回复。
