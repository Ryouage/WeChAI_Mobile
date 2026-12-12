# WeChatAI 交接文档（App 1.8.1 / 插件 1.4.7）

**更新于 2026-12-12。** 新会话先读本页和 [§9 启动清单](#9-新会话启动检查清单)，再按任务查看相关验收记录。完整代码审查走 §10。

**当前状态**

- 交付为 App **1.8.1**（versionCode 31，协议 v1，DB v3）和插件 **1.4.7**（`20261207c`）。12-10 原签名 APK 已覆盖安装，内置插件 1.4.7。产物和校验值见 [安装文档](docs/03-installation.md#21-交付物与-sha256-校验)。当前分支和 HEAD 在仓库根目录用 Git 核对。
- **12-12 分身后台恢复验收通过。** 用户开启 ColorOS 的 WeChatAI 自启动后，重启手机并首次解锁，分身自动上线。分三组结束进程，系统自动恢复 **10/10**，最长耗时 64.153 秒。另测首条真实私聊文本唤醒已退出的 App，用户确认立即收到回复。沿用现有前台服务和插件唤醒机制，未改代码或交付包。详见 [测试报告 §18.32](docs/06-testing.md#1832-12-12-分身后台恢复与真实消息冷启动)。
- 联系人搜索和稳定排序已验收。12-10 分身隔离验收 **5/5**，正式 APK 又用现有联系人复核界面。12-08 的 DB v3 迁移与真实好友同步见 [§0.0-29](docs/handover/history-2026-11-to-12.md#29-12-08-通讯录同步真机验收-pass用户确认-dist-刷新--合并-master)。App JVM **408 项**为 12-10 基线，插件仿真 **199 项**和主机 E2E **22 项**为 12-07 基线。模拟器新版隔离 E2E 为 **30/0**，见 [测试报告 §18.29](docs/06-testing.md#1829-12-07-待办全量收口dist-刷新--p2-b-停读真机复现--设备-e2e-新合同--语音夹具)。
- 分身语音复核中，两条均转写并回复，第二条数字不符。HTTP 503 占位回退通过。单条复测识别出 `6382`，回复附加了说明。原配置已恢复，见 [§0.0-31](docs/handover/history-2026-11-to-12.md#31-12-10-分身连续语音asr-503-回退与-6382-复测)。

**操作约束**

- 保持机主 user 0 的 App 自动回复暂停、插件 1.4.3 停用。分身 user 999 使用插件 1.4.7，自动回复启用，自动 ASR 关闭。保留两个用户的 App 设置、数据库、微信数据和 `config.prop`。
- 现有手机禁止 `connectedDebugAndroidTest`、卸载 App、清空数据或运行整体替换设置的 E2E。设备 E2E 用隔离模拟器的全新次用户。操作手机界面、发消息或录音时请用户配合。新语音样本发往 ASR 服务或将转写交给主模型前，须另获用户同意。详见 [§0.0-9](docs/handover/history-2026-11-to-12.md#9-接续范围与保留现场)。
- 接手先做只读检查。`resume.sh` 会尝试清除 ADB 正向和反向映射，并可能覆盖 `dist/` 交付包。需要主动重建时先看 §9 的运行说明。

**待办与恢复条件**

- **后台存活仍待验证长时间拔线息屏和深度休眠。** 本次 USB 供电息屏约 7 分钟，设备空闲状态仍为 `ACTIVE`。后续需确认实际空闲状态，并分别核对桥接响应和首条消息送达。保留已开启的系统自启动和「完全允许后台行为」设置。
- **真实账号切换暂缓。** 等有兼容的微信与 WAuxiliary 环境，能登录并切换两个测试账号且正常加载插件，再验证转码期间切号的隔离护栏。
- **OEM 云备份与设备迁移暂缓。** 等有独立测试设备和对应 OEM 云备份环境，或可用于迁移的源设备与目标设备，再验证真实链路。模拟器已通过备份排除哨兵测试。两项详见 [§0.0-32](docs/handover/history-2026-11-to-12.md#32-12-10-账号切换与-oem-迁移暂缓验收)。
- 联系人刷新性能和 ASR 日常启用为后续候选。P1-R1 继续排除，C2 和 release 打包暂缓。

**按任务读取**

| 任务 | 先读 |
|---|---|
| 后台存活、自启动或消息唤醒 | [安装与设置 §2.2](docs/03-installation.md#22-后台服务与系统自启动)、[测试报告 §18.32](docs/06-testing.md#1832-12-12-分身后台恢复与真实消息冷启动)、[已知限制 §3](docs/07-limitations.md#3-后台存活)。本机报告在 `reports/background-reliability-20261212.md`，证据在 `.gradle/review-user/bg-20261212/`。 |
| 通讯录同步、搜索和排序 | [§0.0-29 同步验收](docs/handover/history-2026-11-to-12.md#29-12-08-通讯录同步真机验收-pass用户确认-dist-刷新--合并-master)、[§0.0-30 搜索与排序验收](docs/handover/history-2026-11-to-12.md#30-12-10-通讯录搜索稳定排序与真机验收)。修改桥接接口时查 [桥接协议](docs/02-bridge-protocol.md)。 |
| 语音、账号切换或 OEM 迁移 | [§0.0-31 语音复核](docs/handover/history-2026-11-to-12.md#31-12-10-分身连续语音asr-503-回退与-6382-复测)、[§0.0-32 暂缓条件](docs/handover/history-2026-11-to-12.md#32-12-10-账号切换与-oem-迁移暂缓验收)。操作真机前读 [§0.0-9 设备约束](docs/handover/history-2026-11-to-12.md#9-接续范围与保留现场)。 |
| 图片、表情包、重发或历史媒体 | [§5 早期真机验收](docs/handover/history-2026-11-to-12.md#5-phase-bc1c3c4-真机验收证据2026-11-25--11-26--11-27)，再按需查本文 §4.4、§7 与 [测试报告](docs/06-testing.md)。 |
| 构建、部署或复跑测试 | [§9 启动清单](#9-新会话启动检查清单)、[安装与交付](docs/03-installation.md)、[测试报告](docs/06-testing.md)。本地构建命令见本文 §3。 |
| 完整代码审查 | [代码审查提示词](docs/prompts/code-review.md) 与本文 §10。 |


本机证据按需查阅。12-06 审查报告在 `reports/code-review-20261206.md`（基线 `75264a6`，P1-A/B、P2-A–E、P3-A/B 已修），更早一轮在 `reports/code-review-20261203.md`。12-07 修复证据在 `.gradle/review-user/p2bce-p3-20261207/`，通讯录开发证据和含插件回滚副本的真机证据分别在同级 `contact-sync-20261207/` 与 `contact-sync-device-20261208/`。

---

## 0.0 近期会话记录（2026-11-29 ~ 12-10）

[打开历史归档中的 §0.0（第 1–32 条）](docs/handover/history-2026-11-to-12.md#00-近期会话记录2026-11-29--12-10)。沿用原引用方式，例如 §0.0-9 对应归档第 9 条。

---

## 0. 一句话现状

Android App 与 WAuxiliary 插件通过本机回环桥接。当前交付、设备状态及待办见 [首页](#wechatai-交接文档app-181--插件-147)。模块职责见 [架构设计 §2](docs/01-architecture.md#2-消息流)。

- 模型配置库、视觉设置与 UI 历史见 §7.1。语音转写与占位回退见 [桥接协议](docs/02-bridge-protocol.md) 和 [归档 §0.0-31](docs/handover/history-2026-11-to-12.md#31-12-10-分身连续语音asr-503-回退与-6382-复测)。
- 11-29 的分身适配与当前消息去重是历史修复，见 [归档 §0.0-1](docs/handover/history-2026-11-to-12.md#1-应用分身多用户-user-999已跑通--新增能力)、[§0.0-3](docs/handover/history-2026-11-to-12.md#3-修掉只说一句却说发了两声) 及 [测试报告 §18.9](docs/06-testing.md#189-多用户应用分身适配--当前消息重复问题修复2026-11-29app-181--插件-142)。当前分身部署方法见 [安装文档 §4.0](docs/03-installation.md#40-应用分身多用户部署)。
- 12-04 的旧交付和审查批次见 [归档 §0.0-6](docs/handover/history-2026-11-to-12.md#6-真机部署与-voicewav-instrumented-验证2026-12-04)。

**「重启微信」功能已撤销（2026-11-29，按用户决定；不要重复尝试）**：曾实现首页「重启微信」按钮（App 1.7.13，su 强停微信 + LAUNCHER 拉起，WeChatRestarter + 7 项单测），真机排查后确认**本设备两条路径均不可达**：① root 方案（KernelSU allow_su 授权 + sepolicy 全量放行后）：设备 SuSFS 安全设计**按调用 uid（≥10000）隐藏其他应用进程**——App 内 root 会话（uid=0 但源自 App fork）`pidof`/`/proc` 看不到微信 pid、kill 报 bad pid、`am`/`app_process` exec 被 SELinux 拒（补 sepolicy 亦不通，dmesg 无对应 AVC=拒绝在 DAC/内核 ksu 处理层）；② 普通 API `ActivityManager.killBackgroundProcesses`（KILL_BACKGROUND_PROCESSES normal 权限已声明授予）被 ColorOS 拒杀微信（微信被系统保护）。按用户确认撤销：git revert 三个 commit（代码/文档/dist，1.7.12 基线恢复 289/289）、真机降级装回 1.7.12（`adb install -r -d` 允许 debug 降级）、**设备侧 KernelSU profile 已恢复原状（allow_su=false + use_default、sepolicy 清空，App 内 su 实测已失效）**。若未来重启微信需求再现，可行方向仅剩：微信内插件自身触发（无下行命令通道）、或 root 后由外部（adb/PC）执行——不要在 App 内重试 root kill 路线。

### 0.1 交接速览

见 [首页的当前状态与操作约束](#wechatai-交接文档app-181--插件-147)。机主与分身的端口和部署差异见 [安装文档 §4.0](docs/03-installation.md#40-应用分身多用户部署)。

---

## 1. 仓库地图与必读文件

以下路径以当前仓库根目录为准。Windows Git Bash/MSYS 中，命令若包含 Android 设备上的绝对路径，按需加 `MSYS_NO_PATHCONV=1`。

### 1.1 目录职责

文件职责和源码入口见 [架构设计 §3](docs/01-architecture.md#3-模块划分)。安装脚本、打包和交付物见 [安装文档](docs/03-installation.md)，测试工具及本机证据入口分别见 [测试报告 §6](docs/06-testing.md#6-自动化资产) 和首页。

### 1.2 必读文件（按阅读顺序）

先读首页和 §9，再按任务索引选读。改桥接先看协议，改记忆先查提示词与数据管理，改权限或媒体边界先查安全说明。具体源码入口按 [架构设计 §3](docs/01-architecture.md#3-模块划分) 定位，测试入口见 [测试报告 §6](docs/06-testing.md#6-自动化资产)。

### 1.3 App 其余文件的职责（无需全读）

按 [App 模块划分](docs/01-architecture.md#31-appkotlin) 查找包职责，从对应入口调用链开始阅读。

---

## 2. 运行架构与协议

微信插件负责触发、入队和发送，Android App 负责桥接准入、媒体处理、记忆与主模型。消息流和单 worker 的职责见 [架构设计 §2–3](docs/01-architecture.md#2-消息流)。

### 2.1 HTTP 协议（v1）

桥接监听本机回环，默认端口 18765，使用 `X-WCAI-Token`。协议保持 v1，新增字段须为可选。事件、语音、重发媒体、通讯录、鉴权与调试路由见 [桥接协议](docs/02-bridge-protocol.md)。

### 2.2 插件配置（config.prop）

插件的桥接地址和令牌保存在 `config.prop`。行为配置同步与本地选项见 [桥接协议 §2](docs/02-bridge-protocol.md#2-get-v1pluginconfig)。更新插件时保留现有 `config.prop`。

### 2.3 App 数据库与媒体缓存

当前 DB 为 v3。表结构与增量迁移见 [架构设计 §6](docs/01-architecture.md#6-数据模型sqlite-摘要)。媒体字节只在 App 私有缓存，会话归属、删除和重发指针见 [记忆与人格 §6](docs/04-memory-persona.md#6-数据管理)。

---

## 3. 环境与命令（直接复制可用）

- 本地构建、插件打包和交付 SHA-256 见 [安装文档](docs/03-installation.md)。`resume.sh` 的运行影响见 §9。
- 当前记录的设备为 OnePlus PJZ110（ADB 序列号 `8d70e509`）。App 1.8.1（versionCode 31，DB v3）装在 user 0 与 user 999。机主插件 1.4.3 停用，分身插件为 **1.4.7 / `20261207c`**，自动 ASR 关闭。真机操作先核对首页约束，验收记录见 [§0.0-29](docs/handover/history-2026-11-to-12.md#29-12-08-通讯录同步真机验收-pass用户确认-dist-刷新--合并-master)、[§0.0-30](docs/handover/history-2026-11-to-12.md#30-12-10-通讯录搜索稳定排序与真机验收)。

插件仿真、隔离 E2E、Mock 联调与诊断命令见 [测试报告 §6](docs/06-testing.md#6-自动化资产)。当前基线和设备保护约束见首页。

真机部署前先按 [安装文档 §4.0–4.1](docs/03-installation.md#40-应用分身多用户部署) 做只读检查并核对目标用户。获批更新分身时，备份后逐文件覆盖，保留 `config.prop`，重启对应用户的微信后在 `plugin.log` 核对版本、构建标记和配置同步。

调试 API 约定见 [桥接协议](docs/02-bridge-protocol.md)，鉴权、凭据掩码与备份边界见 [安全说明](docs/05-tools-security.md)。

---

## 4. 现有关键实现细节（改代码前必读）

### 4.1 插件侧（BeanShell）

插件保持单 worker，并从宿主 Context 定位媒体目录。实现入口见 [架构设计 §3.2](docs/01-architecture.md#32-wauxiliary-插件beanshell)，媒体字段与回复兼容见 [桥接协议](docs/02-bridge-protocol.md)。修改归属或分流时按 [测试报告 §6](docs/06-testing.md#6-自动化资产) 用能命中分支的仿真夹具复跑。

### 4.2 App 侧

`BridgeController` 和 `AppContainer` 实施会话准入和媒体解析，`AgentEngine` 与 `PromptBuilder` 组装回复。按任务查 [源码入口](docs/01-architecture.md#3-模块划分)、[提示词与数据管理](docs/04-memory-persona.md#5-提示词组装) 或 [安全与隐私](docs/05-tools-security.md#7-数据与隐私)。缓存归属和历史重识别限制见 [已知限制 §4](docs/07-limitations.md#4-大模型相关)。

### 4.3 触发/安全现状态

保留测试账号白名单、机主暂停与分身 ASR 关闭的现场，详细设备限制见首页和 [§0.0-9](docs/handover/history-2026-11-to-12.md#9-接续范围与保留现场)。凭据掩码、媒体下载、缓存路径和第三方上传边界见 [安全说明](docs/05-tools-security.md)。

### 4.4 Phase C3 链路速查（重发媒体）

重发使用本会话最近一次成功缓存的图片或表情包。提示词、模型标记、意图兜底、`reply.media` 和发送失败时的行为见 [桥接协议 §3.2](docs/02-bridge-protocol.md#32-回复媒体-replymediaphase-c3app--插件可选)。

---

## 5. Phase B/C1/C3/C4 真机验收证据（2026-11-25 / 11-26 / 11-27）

[打开历史归档中的 §5（§5.1–§5.9）](docs/handover/history-2026-11-to-12.md#5-phase-bc1c3c4-真机验收证据2026-11-25--11-26--11-27)。各验收项目保留原章节编号。[归档 §5.9](docs/handover/history-2026-11-to-12.md#59-p1p2-修复迭代2026-11-27app-151未部署无真机复跑) 的「未部署、无真机复跑」是初始状态，末尾已追加 [同日真机复跑结果](docs/06-testing.md#175-真机复跑2026-11-27-23032322app-151--插件-132未重推插件)。当时的 App 1.5.1 APK 和 11-27 本机审查报告当前工作区未留存。

---

## 6. 限制与风险（当前）

- 图片视觉使用缩略图，C2 原图方案暂缓。表情包下载、近期媒体重发、缓存归属、历史重识别和数据库降级的限制见 [已知限制 §4](docs/07-limitations.md#4-大模型相关)。
- 插件兼容性、单 worker、后台存活、触发与隐私风险见 [已知限制](docs/07-limitations.md)。App 没有针对双账号互相自动回复的熔断。
- 当前设备操作、授权和暂缓事项以首页为准。C2 原图样本已清理，实验与复验方法见 [测试报告 §15](docs/06-testing.md#15-附录phase-c2wxgf-原图解码0-号实验结论2026-11-27c2-暂停)。

---

## 7. 新功能状态与下一阶段

### 7.1 Phase B/C1/C3/C4.1/C4.3 已交付（不要重做）

已交付图片与表情包理解、近期媒体重发、视觉描述缓存和成本统计、媒体元信息落库与按需重识别。协议和重发约定见 [桥接协议](docs/02-bridge-protocol.md)，提示词与存储见 [记忆与人格](docs/04-memory-persona.md)，历次测试计数与真机验收见 [测试报告 §10–17](docs/06-testing.md#10-phase-a-图片表情包真机验收记录2026-11-25) 和 [归档 §5](docs/handover/history-2026-11-to-12.md#5-phase-bc1c3c4-真机验收证据2026-11-25--11-26--11-27)。

- **历史模型和视觉 UI 改版**。语言模型配置库、聚合目录和手动思考参数见 [测试报告 §18](docs/06-testing.md#18-模型页改版语言模型配置库-ui2026-11-28app-160) 与 [§18.2](docs/06-testing.md#182-思考档位接入请求链路2026-11-28app-170)。视觉合并开关、复用语言模型配置和独立编辑页见 [测试报告 §18.3](docs/06-testing.md#183-视觉模型配置-ui-改版2026-11-28app-177)。开关样式与按钮对齐见 [§18.5](docs/06-testing.md#185-启用视觉改标准开关2026-11-29app-1711)、[§18.6](docs/06-testing.md#186-设为使用使用中按钮固定宽度对齐2026-11-29app-1712)。原 `reports/ui-177/` 截图当前工作区未留存，文字验收记录仍可查阅。
- **历史 UI 修复**。Snackbar 白字问题、固定文字颜色清理和窄按钮排版的复测记录见 [测试报告 §18.3](docs/06-testing.md#183-视觉模型配置-ui-改版2026-11-28app-177) 与 [§18.4](docs/06-testing.md#184-选项按钮排版修复2026-11-29app-1710)。

### 7.2 Phase C 后续建议（按优先级）

**C4 四项（C4.1 描述缓存 / C4.2 媒体落库 DB v2 / C4.3 成本统计 / C4.4 历史媒体重识别）均已交付并真机验收；C2 暂停。** 后续方向：

1. **语音 ASR**：转写链路和占位回退已交付，分身自动 ASR 日常启用仍是后续候选。真实音频与转写的使用遵守首页的授权约束。
2. **文件文本提取**：文档/文本类文件读取并注入上下文。
3. **C2 原图路线（暂停）**：仅在用户确认重启后再设计原图回补。实验表明原图在设备使用者点开大图后才出现，不能作为当前消息的输入。见 §7.2.1。
4. **release 打包/签名加固**：release 构建、签名、关闭 `/v1/debug/*`、隐私政策；**用户明确暂不 release，仅记录，不启动**。

> 记忆巩固会排除媒体消息和纯占位文本。历史重识别不写 L1/L2，详见 [记忆与人格](docs/04-memory-persona.md)。

#### 7.2.1 附录：C2 wxgf 原图——2026-11-27 实测修正与暂停结论

原图落盘时机、缩略图哈希路径、wxgf 格式和 HD JPEG 降级路径见 [测试报告 §15](docs/06-testing.md#15-附录phase-c2wxgf-原图解码0-号实验结论2026-11-27c2-暂停) 与 [已知限制 §4.1](docs/07-limitations.md)。12 个原图样本已按用户要求清理，保留的是实验结论和复验方法。

### 7.3 不要重新发明（硬约束）

- Phase A 占位链路**保留**：无视觉/失败时必须回落占位，提示词"看不到画面/不要编造"文案不得删除。
- 插件单 worker、队列和目录归属约束见 [架构设计 §3.2](docs/01-architecture.md#32-wauxiliary-插件beanshell)。
- **禁止调用 WA `downloadImg`**（任何线程）。
- 插件按 version 缓存脚本：改插件必须升 version + 改 main.java + 整目录重推 + 重启微信。
- 桥接协议新增字段必须可选，`protocol` 保持 1，文本链路不得回归。
- 表情包下载限定腾讯系域名，逐跳校验，图片 CDN key 不用于下载。详见 [安全说明 §7](docs/05-tools-security.md#7-数据与隐私)。
- **事件入口**：静默、去重预检、限频、媒体解析及引擎写去重标记的约定见 [桥接协议 §3](docs/02-bridge-protocol.md)。
- **请求体上限（P2-5）**：超过 2MB 必须显式 413 `payload_too_large`，不得回退成「截断后交 router」。
- **C1 落盘边界**：表情包下载字节必须走 `MediaCache.storeBytes`（魔数校验/原子写/trim），不要另写一套缓存逻辑；不打印完整 cdnurl/filekey 或 image_key。
- **C3 重发边界**：仅本会话最近缓存媒体。重发标记、意图兜底、大小上限、发送失败及旧版行为见 [桥接协议 §3.2](docs/02-bridge-protocol.md#32-回复媒体-replymediaphase-c3app--插件可选)。
- 触发重发仍须保留 `PromptContext.hasCachedMedia` 提示词段、`ToolProtocol` 标记解析和关键词意图兜底。

- **HTTP 响应读取不得回退**：`Http.java` 必须保持分块字节读取（局部 `byte[16KB]`）+ 一次性 UTF-8 解码，4MB 上限不变；禁止回退逐字符解释执行（大响应会卡死 worker）；C3 发送仍在既有 worker 线程，不新增线程/定时器。
- 触发白名单保持仅 `wxid_lj6mn43zqmhi29`（除非用户明确要求）。
- 凭据掩码、媒体上传授权和缓存路径约束见 [安全说明 §7](docs/05-tools-security.md#7-数据与隐私)。
- 媒体缓存、单联系人清除及去重键生命周期见 [记忆与人格 §6](docs/04-memory-persona.md#6-数据管理)。
- **C4.1 缓存边界**：按会话及媒体字节的完整 SHA-256 保存成功且非空的视觉描述。复用时写独立副本，删除联系人只清理其归属缓存。配置匹配、旧条目与清理规则见 [限制文档 §4.4](docs/07-limitations.md#44-视觉描述缓存与成本统计phase-c41c43-现状与限制)，演进记录见 [§0.0-22](docs/handover/history-2026-11-to-12.md#22-12-06-p2-d-媒体视觉描述按会话复制用户批准的产品语义变更)。
- **C4.3 统计边界**：请求、缓存命中及真实 API 耗时和 token 统计见 [限制文档 §4.4](docs/07-limitations.md#44-视觉描述缓存与成本统计phase-c41c43-现状与限制)。
- **C2 暂停约束**：不得按「原图在 `image2/<md5>/<md5>.jpg` 且事件处理时可读」的旧假设实现 C2；如需重启必须先完成「原图回补」数据通道设计并取得用户确认。
- 分身部署使用独立的桥接端口，白名单按消息发送者设置。详见 [安装文档 §4.0](docs/03-installation.md#40-应用分身多用户部署)。
- BeanShell 求值异常与分支验证见 [测试报告 §6](docs/06-testing.md#6-自动化资产)，历史缺陷见 [§0.0-2](docs/handover/history-2026-11-to-12.md#2-修掉一个-p1-真机回归严重会影响主用户)。
- **时间戳单位约束（2026-12-03）**：插件上报的 `create_time` 单位不受协议保证，**任何入口都必须经 `normalizeTimestampMs()` 归一化到毫秒**后再落库/比较/排序；`mergeHistory` 必须用 `isCurrentMessage()`（优先 msgId 判等）排除当前消息，不得回退到 `removeAll{...out.indexOf(it)>out.size-3}` 的写法。
- **AI↔AI 循环未加固（已知风险，用户明确暂不修）**：`isSend` 只挡本机发出的消息，两边都开 AI 且白名单互相包含时会无限对话。若将来启用双账号，必须在插件增加「连续 N 轮无人类输入自动熔断」，或至少保证两侧白名单不互相包含。
- SQLite 和内存存储的清理契约以 `KvRetention` 为准。
- **视觉改版约束（2026-11-28，不可回退）**：UI 合并开关必须经 `VisionConfig.withMergedSwitch` 同步写 enabled/consent（不得改成单字段/绕过 consent）；`isConfigured()` 仍要求双开+provider 完整（`VisionConfigTest` 锁定）；视觉二级页保存不得改动 enabled/consent；「复用语言模型配置」仅拷贝接口四字段、保留视觉侧默认参数；`VisionConfig` 数据模型/JSON 字段不得删改（debug state 与桥接兼容面）。
- **模型页改版约束（2026-11-28，不可回退）**：`AppSettings.provider` 仍是引擎唯一消费点（「设为使用」=拷贝 profile→provider，不得改成引擎直读 modelProfiles）；`modelProfiles[].apiKey` 必须过 `SettingsRedaction` 掩码（新增密钥字段必须登记）；图片消息 `image_url` 永不下载、SSRF 白名单等媒体红线不受本改版影响；保存校验（Base URL 非空 + ≥1 勾选模型）不得放宽；预置数据（ModelPresets）仅预填上下文、可被用户覆盖；**思考参数由用户自主配置（1.7.5；1.7.6 thinking 支持 enabled/disabled）：thinking/reasoning_effort 两参数原样直传、无任何家族/探测/档位逻辑；默认（都未启用）请求体字节不变（红线回归有单测锁定）；Anthropic/Gemini 原生端点不注入；聚合源只 GET OpenRouter 公开目录、不带任何 Key/用户数据，失败必须静默降级（不得阻塞「获取模型列表」）**。
- DB 增量迁移与降级边界见 [架构设计 §6](docs/01-architecture.md#6-数据模型sqlite-摘要) 和 [已知限制 §4.5](docs/07-limitations.md)。
- **历史重识别约束（C4.4）**：只处理 `messagesWithMedia` 且文件仍存在者；不触发主模型回复、不写 L1/L2；`force=true` 才绕过 C4.1 缓存；一次 limit ≤20；视觉未配置返回 400；文件缺失计 `missing` 不报错。

---

## 8. 交付状态与工作区

- 当前版本、设备状态和校验值以首页及 [安装文档 §2.1](docs/03-installation.md#21-交付物与-sha256-校验) 为准。
- 插件、备份规则和隔离 E2E 的离线验收见 [测试报告 §18.17](docs/06-testing.md#1817-12-06-插件-144-与已提交-app-桥接的离线回归)、[§18.18](docs/06-testing.md#1818-12-06-备份排除离线回归)、[§18.19](docs/06-testing.md#1819-12-06-隔离-e2e-主机验证) 和 [§18.20](docs/06-testing.md#1820-12-06-隔离-e2e-主机测试纳入仓库)。
- git：Phase C3：`95cd20c`、`84d73e0`、`23b1900`、`fe04eb5`、`4736a7c`；C4.1/C4.3：`9af4cc3`、`2bfe8eb`、`4a36bc3`；C4.2/C4.4：`c4067ab`（代码+单测）、`fe7337e`（文档+dist App 1.5.0）；交接/审查提示词：`4a9cccb`；**模型页改版（语言模型配置库 + 思考参数自主配置，App 1.7.6）：`5258e3a`（2026-11-28，26 文件 +1895/-118；中间版本 APK 1.6.0~1.7.5 已清理未保留）**；**视觉改版（合并开关 + 复用语言模型二级编辑页，App 1.7.7）：`db32150`（7 文件 +357/-79）+ `23eab31`（docs）**；**Snackbar 白底黑字修复（App 1.7.8）：`37cb027` + `ecef063`（docs）**；**Typography 固定颜色清理（App 1.7.9）：`b69e2a4`（14 文件）+ `ae47aa1`（dist）**；**弃置产物清理：见 git log**；**P1/P2 修复（2026-11-27 晚）：`961d41f`（P1-1 掩码）、`59cc599`（P1-2 重定向）、`89ce86a`（P1-4 kv）、`999e61d`（P2-1 去重前移）、`b8fa7a7`（P2-2 截断）、`dddf4d1`（P2-5 413）、`c95c85e`（P2-6 鉴权）、`ec5d5cf`（P2-7 唤醒）、`5fce868`（P3-9/P3-13）、`99abb67`（docs）、`a9af18e`（1.5.1 + dist APK）**；**审查遗留补齐（2026-11-28，§17.15）：`cf9cc80`（G1 e2e debug 路由）、`0480154`（G2 plugin_version）、`2bd9705`（G3 harness 解码超限）、`251f11b`（G4 桥接并发/慢客户端）、`d39baba`（G5 onDowngrade）、`e325638`（G6/P3-8 部署版本）+ 1.5.6/文档收尾 commit**；**2026-11-29 会话（UI 四轮 + 重启微信撤销 + 语音 ASR）**：`692f88b`（排版修复 1.7.10）→ `c491ea0`/`c6dd1d2`（docs+dist）→ `1e0e95f`（启用视觉开关 1.7.11）→ `c5b8178`/`aea8786` → `9b534c6`（按钮宽度对齐 1.7.12）→ `8a45cab`/`dfcd00a` → `b6fa7f1`/`84655d6`/`1a9feda`（撤销 1.7.13 重启微信）→ `7793c24`（撤销教训）→ `abc01bc`…（1.7.13 已撤）→ `c7d6f2c`（语音 ASR 1.8.0）→ `be83ba5`/`9fa1549` → `79b1174`（ASR 改 WAV 修复）→ `4d2bd4e`/`954822d`（回退定位 1.4.1 真实语音端到端）（见 `git log --oneline`；新会话先 `git status` 确认工作区干净）；**2026-12-03 会话（分身适配 + 两个修复）**：`6331c62`（插件 1.4.2 多用户 + bufid 回归）、`10ab413`（App 1.8.1 时间戳归一化 + 当前消息去重）、`ada0fc7`（dist）、`0ca775f`（docs）、`27b1c76`（gitignore reports/）+ 交接文档刷写；**2026-12-03/04 会话（代码审查 P1 修复）**：`ca2fd2b`（批次1：P1-N1 语音跨会话 + P1-N2 media_path 信任边界 + P1-N4 记忆范围固定，插件 1.4.3）、`163c24e`（批次2：P1-N3 VoiceWav MediaCodec 加固；P1-R1 用户决定不做）、`f8c83f3`（VoiceWavInstrumentedTest 9/9 真机 + dist 插件 1.4.3 + 数据清空事故记录）、`da86067`（真机验证收尾记录）+ 本次交接文档刷写（真实账号验证 PASS）。
- **交付说明与历史记录**
  1. 当前 12-10 原签名 APK 内置插件 **1.4.7 / `20261207c`**。当前及历史交付物、校验值和插件来源见 [安装文档 §2.1](docs/03-installation.md#21-交付物与-sha256-校验)。12-04 旧 APK 内置的 **1.4.3** 为历史版本。
  2. 安装脚本的默认 APK 和覆盖方式见 [安装文档 §4.1](docs/03-installation.md#41-目标设备快速安装adb)。
  3. 11-28 旧脚本真机 36/36 与 12-07 新版模拟器隔离流程 30/0 分属不同批次。后者的恢复结果见 [测试报告 §18.29](docs/06-testing.md#1829-12-07-待办全量收口dist-刷新--p2-b-停读真机复现--设备-e2e-新合同--语音夹具)。Windows 下 APK 路径及安装脚本边界见 [安装文档 §4.1](docs/03-installation.md#41-目标设备快速安装adb)。
  4. C1 的 `Service.java` 重复 helper 清理已完成（`564234d`）；C4 系列未改插件；
  5. C1/C3 真实模型/视觉 Key 复测均已完成，临时 Key 已从设备清除；C4 验收全用 Mock，无需真实 Key；
  6. C2 原图样本已按用户要求清理，实验记录与复验方法见 [测试报告 §15](docs/06-testing.md#15-附录phase-c2wxgf-原图解码0-号实验结论2026-11-27c2-暂停)。
  7. C3/C4 验收未收集聊天截图（日志与 Debug 接口为证据，见 [§5.4](docs/handover/history-2026-11-to-12.md#54-phase-c3-ai-主动重发最近媒体2026-11-26-2309--2315)、[§5.6](docs/handover/history-2026-11-to-12.md#56-phase-c41-视觉描述缓存--c43-成本延迟统计2026-11-27)、[§5.8](docs/handover/history-2026-11-to-12.md#58-phase-c42-媒体落库db-v2-c44-历史媒体重识别2026-11-27)）。
- 工作区：构建产物和缓存（如 `app/build/`、`.kotlin/`、`test/plugin-harness/out/`）不要提交。`.gradle/` 也存有本机证据和回滚副本，清理时按子目录核对。保留 `dist/`、`toolchain/`、`reports/`（gitignored）和 `research/`（gitignored）。
- C3 历史验收结束后曾恢复 Mock、关闭 trace 并清除临时 Key。当前操作约束见首页。

---

## 9. 新会话启动检查清单

1. **先查看仓库现场。** 在当前仓库根目录运行下面的命令，保留已有改动和未跟踪文件。

   ```bash
   git log --oneline -5
   git --no-optional-locks status --short --branch
   git diff
   git diff --cached
   git ls-files --others --exclude-standard
   ```

2. **按任务找证据。** 从首页确认当前交付、测试基线和待办。通讯录看 [§0.0-29](docs/handover/history-2026-11-to-12.md#29-12-08-通讯录同步真机验收-pass用户确认-dist-刷新--合并-master)、[§0.0-30](docs/handover/history-2026-11-to-12.md#30-12-10-通讯录搜索稳定排序与真机验收)，语音看 [§0.0-31](docs/handover/history-2026-11-to-12.md#31-12-10-分身连续语音asr-503-回退与-6382-复测)（早期闭环见 [§0.0-10](docs/handover/history-2026-11-to-12.md#10-12-05-分身语音精确归属)、[§0.0-11](docs/handover/history-2026-11-to-12.md#11-12-05-分身真实语音自动回复闭环)），账号切换和 OEM 迁移看 [§0.0-32](docs/handover/history-2026-11-to-12.md#32-12-10-账号切换与-oem-迁移暂缓验收)。需要重跑时，按受影响模块选择 [测试报告 §6](docs/06-testing.md#6-自动化资产) 的命令。
3. **区分本地构建和交付重建。** 只跑单测或本地 APK 构建时用 §3 指向的安装文档里的 Gradle 命令。`bash resume.sh` 用于主动重建，缺少 `local.properties` 时会创建该文件。若找到 `adb`，脚本会尝试用 `--remove-all` 清掉正向和反向端口映射。打包时会重写插件 ZIP，并可能用本地构建覆盖 `dist/` 的同版本 APK。设置 `DEVICE_E2E=1` 还会启动设备 E2E。脚本的 JDK 回退带有 Windows 路径，在 Linux 上按 §3 配置并直接执行 Gradle。
4. **设备操作前复核首页约束和 [§0.0-9](docs/handover/history-2026-11-to-12.md#9-接续范围与保留现场)。** 隔离设备 E2E 用 `wcai_e2e_test` 模拟器。每轮创建全新空白次用户，先 `am start-user -w <id>` 再 `am switch-user <id>`，预授权 `POST_NOTIFICATIONS` 并初始化桥接。Windows 用 `python -X utf8`，详见 [测试报告 §18.24](docs/06-testing.md#1824-12-06-模拟器设备-e2e-首次完整跑通) 和 [§18.29](docs/06-testing.md#1829-12-07-待办全量收口dist-刷新--p2-b-停读真机复现--设备-e2e-新合同--语音夹具)。经授权更新真机分身插件时，逐文件备份和覆盖，保留 `config.prop`，加载后核对构建标记和配置同步。

### 9.1 可复制的新对话提示词

```text
请在当前 WeChatAI 仓库根目录继续推进。先读 HANDOVER_NEXT.md 首页和 §9，按清单只读核对 Git 现场，保留已有改动。根据本轮任务查对应记录并按受影响模块验证。resume.sh 会尝试清除 ADB 端口映射并可能覆盖 dist 交付包，只在明确需要主动重建时运行。

涉及设备时遵守首页操作约束和 docs/handover/history-2026-11-to-12.md 第 9 条（原 §0.0-9），保持机主 App 自动回复暂停、插件停用，分身自动 ASR 关闭。设备 E2E 使用隔离模拟器的全新次用户。需要操作手机界面、录音或发消息时直接告诉我。上传新语音样本或将转写交给主模型前先征得我同意。完成后更新交接并附结果和证据位置。
```

---

## 10. 完整代码审查（新对话入口）

审查以当前 Git 工作区和首页的交付基线为准。[归档 §0.0-13](docs/handover/history-2026-11-to-12.md#13-12-05-新对话接续快照) 是 12-05 接续快照，供追溯历史。

1. 新开一个对话，复制 [代码审查提示词](docs/prompts/code-review.md) 标记区间内的正文。
2. 先读首页、[§9 启动清单](#9-新会话启动检查清单) 和任务对应的专题文档，再按 [架构源码索引](docs/01-architecture.md#3-模块划分) 定点读代码。审查只写 `reports/code-review-<日期>.md`。
3. 审查重点（摘要）：插件 BeanShell 约束与单 worker 稳定性、桥接鉴权/调试路由/请求上限、Key/token/隐私、Agent 主流程与记忆注入、工具权限/SSRF、**DB v3 增量迁移、通讯录代次及媒体生命周期**、**C4.1 描述缓存/C4.4 重识别成本与边界**、Android 平台组件暴露/FGS、测试缺口、文档与代码一致性。
4. 审查产出按 **P0（发布前必修）/P1（高风险）/P2（应修）/P3（建议）** 分级，每条含 `文件:行`、影响、证据、修复建议、验证方法；另给「测试缺口清单」「文档与实现不一致清单」「Top 10 风险」。release 打包本身不在当前范围，但 P0/P1 中与发布相关的必须标注。
5. 审查完成后，如需修复，按 [§9 启动清单](#9-新会话启动检查清单) 对照首页基线和 [测试报告 §6](docs/06-testing.md#6-自动化资产) 复跑受影响模块，遵守设备保护约束。
