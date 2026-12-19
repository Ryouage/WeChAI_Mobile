# 安装与配置

## 1. 环境要求

> **目标设备要求：已 root + 已启用 Zygisk（Magisk / KernelSU + Zygisk Next 等），可安装 LSPosed。**
> 本项目开发过程中通过 adb 连接的临时测试机没有 root，仅用于 App 侧与协议联调，**不代表目标环境**。

| 项目 | 要求 |
|---|---|
| 手机 | Android 8.0+（minSdk 26），**已 root + Zygisk**，安装 LSPosed（Zygisk 版） |
| 微信 | WAuxiliary 理论适配 8.0.44 ~ 8.0.65；请以目标设备实际微信版本与 WAuxiliary 说明为准 |
| WAuxiliary | 最新版（1.2.7+），LSPosed 作用域勾选微信 |
| 大模型 | 任意 OpenAI 兼容接口（DeepSeek/OpenAI/Kimi/GLM/通义/SiliconFlow/自建），或 Anthropic、Gemini |
| 视觉模型（可选） | 支持图片输入的多模态 API：DeepSeek **deepseek-flash**、Qwen-VL、GPT-4o-mini、Gemini Flash 等；**deepseek-chat 不支持图片**。不配置则图片/表情包消息回落占位提示词 |
| 构建环境（可选） | JDK 17、Android SDK platform-34 / build-tools 34.0.0 |

在仓库根目录构建，使用本机 JDK 17。跨 Windows 和 Linux 使用同一工作区时，核对 `local.properties` 的 `sdk.dir` 是否指向本机 SDK。

```bash
export ANDROID_HOME="${ANDROID_HOME:-$PWD/toolchain/android-sdk}"
./gradlew :app:testDebugUnitTest :app:assembleDebug --no-daemon
```

构建会同步插件 assets，APK 输出到 `app/build/outputs/apk/debug/`。需要强制复跑时可加 `--rerun-tasks`。`bash resume.sh` 用于主动重建，会尝试清除 ADB 转发并可能覆盖 `dist/`。其操作范围见 [AGENTS.md](../AGENTS.md#4-本地常用验证命令)。

### 1.1 目标设备准备 LSPosed + WAuxiliary

1. 确认 root 管理器（Magisk / KernelSU）已启用 **Zygisk**（Zygisk Next 也可），重启生效；
2. 安装 **LSPosed（Zygisk 变体）**，在 LSPosed 管理器中确认模块状态正常；
3. 安装 WAuxiliary APK（`io.github.wauxv.v1`，可从 GitHub Releases 获取）；
4. LSPosed → 模块 → 启用 **WAuxiliary** → 作用域勾选 **微信（com.tencent.mm）**；
5. 强制停止微信并重新打开（或重启手机），进入 微信 → 设置 → 应出现 **WAuxiliary** 入口；
6. 记录目标设备信息（Android 版本、微信版本、WAuxiliary 版本、LSPosed 版本），填入 `docs/06-testing.md` 验收记录。

> 没有 root 时：插件无法运行，但 App 仍可用「模拟聊天」完整体验记忆/人格/工具逻辑。

## 2. 安装 App

> 当前交付为 App **1.8.2**（versionCode 32，debug，DB v4，12-17 代码审查全量修复原签名版）和插件 **1.4.12 / `20261217a`**。协议 v1 不变。完整的账号固定配对、全链路隔离与本地安全加固需要同时更新 App 和插件。安装 APK 不会替换微信已加载的插件；若在**已有旧数据（升级安装）**的实例上首次启用新版本，触发 `LEGACY_UNBOUND` 保护时需在 App「首页 → 连接详情 → 确认绑定当前账号」或 debug 接口 `POST /v1/debug/pair` 确认归属账号后方可恢复自动回复与同步。
>
> 早期 Phase B / C1 / C3 / C4 功能演进与数据库迁移细节已归档至 [历史版本变更日志](archive/changelog-2026-11-to-12.md)。
> Phase A/B/C1 的早期验收记录见 Git 历史及 [2026-11 测试归档 §10–§12](archive/testing/2026-11-phase-a-to-c4.md#10-phase-a-图片表情包真机验收记录2026-11-25)。当前交付物校验见下表。

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
# 或使用交付物：
adb install -r dist/WeChatAI-App-1.8.2-debug.apk
```

### 2.1 交付物与 sha256 校验

> 为保持源码仓库精简，`dist/*.apk` 与 `dist/*.zip` 已加入 `.gitignore`，不再提交到 Git 历史；以下为当前版本本地构建/Releases 交付物的校验参考：

| 交付物 | sha256 | 说明 |
|---|---|---|
| `dist/WeChatAI-App-1.8.2-debug.apk` | `264e5636d671a87c636cf0f20b8667fe854204f53b4aeac707567431c4d40d2f` | **当前交付（12-17 原签名，10,377,846 B）**，包含 12-17 代码审查（`d444658`）24 项全量修复、遗留账号绑定确认 UI / `POST /v1/debug/pair` 与 12-16 L1/L2 确定主语，内置插件 1.4.12 / `20261217a`，DB v4（已在 PJZ110 覆盖安装验收） |
| `dist/WeChatAI-Plugin-1.4.12.zip` | `3772686264eac7af5a5bd1005d745922b09d74e20ef6f43b6374f3cca542844a` | **当前插件（12-17，37,487 B）**，支持登录态实时校验与代次防倒退、群展示名私密备注防御、`127.0.0.1`/`::1` 回环强制、`/ai test` 改走对话回复与严格 DOM 卡片解析，构建 `20261217a`，与当前 1.8.2 APK 内置 9 个文件及源码逐字节一致 |

```bash
# Git Bash / Linux / macOS
sha256sum dist/WeChatAI-App-1.8.2-debug.apk dist/WeChatAI-Plugin-1.4.12.zip
# Windows PowerShell
Get-FileHash dist\WeChatAI-App-1.8.2-debug.apk, dist\WeChatAI-Plugin-1.4.12.zip -Algorithm SHA256
```

> 安装前核对 SHA-256。当前 12-17 真机安装包与上表 1.8.2 APK 逐字节一致，内置的 9 个文件与插件 1.4.12 ZIP 及源码完全一致，已在 PJZ110 完成覆盖安装与分身插件升级验收，详见 [2026-12 验收归档 §18.45](archive/testing/2026-12-acceptance.md#1845-12-17-代码审查d44465824-项全量修复回归验证与真机部署验收)、[§18.43](archive/testing/2026-12-acceptance.md#1843-12-16-初始人设省略默认名小满修复与真机覆盖安装)、[§18.42](archive/testing/2026-12-acceptance.md#1842-12-15-deepseek-原生联网读链接微信链接卡片与真机稳定性验收) 与 [§18.41](archive/testing/2026-12-acceptance.md#1841-12-14-跨群个人关系非好友转好友继承与私聊闭环真机验收)。
>
> **历史版本变更日志（App 1.5.0 ~ 1.8.1）**：已无损归档至 [docs/archive/changelog-2026-11-to-12.md](archive/changelog-2026-11-to-12.md)，含通讯录同步、语音 ASR、模型页/视觉 UI 改版、备份加固、记忆开关与慢请求保护说明。

首次打开 App 后：

1. 授予通知权限（Android 13+），并在系统设置中允许自启动 / 后台运行 / 电池不优化，否则后台服务可能被杀。
2. 「模型」页：选择预设或填写 Base URL、API Key、模型名，点「测试连接」。
3. 「模型」页 → **视觉模型（图片理解）**（可选，1.7.7 新 UI）：点击视觉配置摘要行进入「**编辑视觉模型**」二级页——选接口类型、填 Base URL / API Key / 名称备注、「获取模型列表」后勾选一个支持图片输入的模型（推荐 DeepSeek `deepseek-flash`，注意 `deepseek-chat` 不支持图片；也可用 Qwen-VL / GPT-4o-mini / Gemini Flash），最大 Tokens 建议 ≥900（`deepseek-flash` 有 reasoning，过小可能返回空 content），点「保存配置」（可先「测试视觉」）；也可直接点第一级「**复用语言模型配置**」按钮拷贝当前主模型配置。
   - 回到第一级打开「**启用视觉**」开关即生效（开关同时包含上传图片同意；内部为 enabled+consent 双字段同步置位，隐私红线不变：双开才上传）。
   - 图片/表情包会上传到你填写的视觉 API，费用与第三方隐私政策由你确认；不配置则图片/表情包消息只回占位提示词，不上传任何图片。表情包图片本身先从腾讯 CDN 下载到本机（仅白名单域名），不会因此经过第三方视觉 API——上传只发生在视觉双开关打开时。
4. 「人格」页：可选，写一两句初始人设；建议保持「允许人格演化」开启。
5. 按[下一节](#22-后台服务与系统自启动)设置后台服务和系统自启动。

> **国产 ROM 提示**：荣耀/华为等系统会拦截"从未手动启动过"的侧载应用被 adb 拉起。首次安装后请在桌面手动点开一次 App；之后 adb 启动即可正常工作。

### 2.2 后台服务与系统自启动

1. 在需要运行的 WeChatAI 实例中打开「设置 → 后台与通知」，启用「开机自动启动」。如果服务尚未运行，点「启动后台服务」，确认常驻通知出现。
2. 在 ColorOS 系统设置里搜索「自启动」，允许 WeChatAI 自启动。再到「应用 → WeChatAI → 耗电管理」，选择「完全允许后台行为」。这两项分别影响启动和后台运行。目标机曾在电池允许列表已有 WeChatAI 的情况下拦截服务重启及微信唤醒。
3. 手机重启后先输入密码完成首次解锁。要验证自启动，可先停留在桌面，观察常驻通知。之后在「设置 → 后台与通知 → 运行日志」核对桥接启动与插件心跳的时间。手动打开 App 本身也可能启动服务。

使用分身时按[多用户部署说明](#40-应用分身多用户部署)核对目标用户和端口。机主和分身都可能启动前台服务，自动回复仍由各自的暂停状态和插件开关控制。实测结果及限制见 [2026-12 验收归档 §18.32](archive/testing/2026-12-acceptance.md#1832-12-12-分身后台恢复与真实消息冷启动)。

### 2.3 查看插件在线状态

首页和插件页分别展示「最近通信」和「最近心跳」。通信包括有效心跳、成功解析的插件消息以及成功写入的通讯录批次。第一条消息先于心跳到达时，插件可以显示「在线」，最近心跳仍为「暂无记录」。

| 状态 | 含义 |
|---|---|
| 桥接未启动 | 本机桥接未运行，先检查后台服务 |
| 等待连接 | 桥接已启动，本轮尚无有效通信 |
| 在线 | 最近通信距今不足 15 分钟 |
| 最近在线 | 最近通信距今满 15 分钟但不足 30 分钟，系统休眠可能延迟心跳 |
| 长时间未通信 | 距最近通信已满 30 分钟，建议检查微信和插件 |

停止桥接会清空页面的通信记录。插件在线仅表示近期发生过通信，自动回复还取决于暂停开关、触发条件及模型配置。暂停时常驻通知优先显示暂停提示。

## 3. 部署 WAuxiliary 插件

准备更新时，先核对目标 Android 用户、App APK 和插件来源。App 一键部署使用 APK 内置副本。手动复制、脚本推送和从源码导出的 ZIP 使用仓库对应修订。现有手机的部署与数据保护约束见 [交接首页](../HANDOVER_NEXT.md) 和 [归档 §0.0-9](handover/history-2026-11-to-12.md#9-接续范围与保留现场)。

当前真机用户状态与插件版本见 [HANDOVER_NEXT.md](../HANDOVER_NEXT.md#4-真机现场与操作硬约束)。

先确认微信插件目录：`/storage/emulated/0/Android/media/com.tencent.mm/WAuxiliary/Plugin`（首次启用 WAuxiliary 后才会创建）。

### 方式 A：App 一键部署

App → 底部「设置」→「插件部署」：
1. 点「去授权文件访问」，在系统设置中允许 WeChatAI「所有文件访问权限」（Android 11+ 需要 MANAGE_EXTERNAL_STORAGE 才能写入微信的外部插件目录）；
2. 回到 App 点「部署插件」，成功后会显示目标路径；
3. 如需给别人安装，可点「导出插件包」生成 zip（默认在 Download 目录）。

### 方式 B：手动复制

把仓库的 `plugin/WeChatAI` 整个目录复制到：
```
/storage/emulated/0/Android/media/com.tencent.mm/WAuxiliary/Plugin/WeChatAI/
```
目录内应包含 `info.prop`、`main.java`、`src/`、`readme.md`。对已有插件更新时先备份，逐文件覆盖这四处源码和元数据，保留 `config.prop`。

### 方式 C：zip 包

```bash
python tools/build_plugin.py
# 按源码 info.prop 生成 ZIP，解压后得到 WeChatAI/ 目录
```

## 4. 启用插件

> WAuxiliary 会缓存脚本。更新后重启对应 Android 用户的微信，并在 `plugin.log` 核对加载版本、构建标记及配置同步。分身历史验收曾在版本号保持 1.4.4 时，通过更新入口构建标记和源码、重启微信加载新版。

正式发版时同步更新 `info.prop` 的版本和 `main.java` 的构建标记。当前交付插件为 **1.4.8 / `20261213a`**，源码、交付 ZIP 和 APK 内置副本的标记一致。更新现有分身时先备份，通过 §4.0.3 的步骤逐文件更新并保留 `config.prop`。

1. 微信 → 我 → 设置 → **WAuxiliary** → **插件管理**；
2. 找到「WeChatAI 微信智能体」并启用（如没有，重启微信或重新载入插件列表）；
3. 点击插件设置：
   - 桥接地址：`127.0.0.1:18765`（与 App 设置页一致）
   - 访问令牌：从 App「设置 → 桥接服务」复制
   - 点「测试连接」，应提示连接成功；
   - 按需设置私聊/群聊触发方式、白名单/黑名单、静默时段、限频。

## 4.0 应用分身（多用户）部署

适用于 ColorOS「应用分身」（`MultiApp`，Android user **999**）等把微信复制到第二用户的场景。App 与插件可以在分身里独立运行，与主用户**互不干扰**。

### 4.0.1 必须给分身分配独立桥接端口

**回环地址在 Android 各 user 之间是共享的**（同一网络命名空间）。若两个实例都用默认 `18765`，后启动的会抢占端口、先启动的绑不上（实测：分身 App 启动后 `127.0.0.1:18765` 被 u999 进程独占，主用户 App 端口失效）。

约定：**主用户 user0 = 18765，分身 user999 = 18766**（实际可任选空闲端口，只需两侧一致）。

### 4.0.2 插件代码需按宿主 userId 解析微信数据目录

分身微信的数据在 `/data/user/999/com.tencent.mm/MicroMsg`，而 `/data/data/com.tencent.mm` 指向 **user 0** 且对分身进程是 `Permission denied`。因此插件**不得硬编码** `/data/data/com.tencent.mm/MicroMsg`。

`Service.java` 的 `wcaiMicroMsgRoot()` 使用宿主 `Context` 私有目录的 `MicroMsg`。目录不可用时回落媒体占位。系统属性 `wcai.mock.micromsg.dir` 供没有 Android Context 的 JVM 仿真使用。

### 4.0.3 部署步骤（实测流程）

```bash
# 1) 装 App 到分身用户（同一包名可同时存在于多个 user）
adb install -r --user 999 dist/WeChatAI-App-1.8.2-debug.apk

# 2) 按 §3 方式 B 把插件文件逐个复制到分身插件目录
# /storage/emulated/999/Android/media/com.tencent.mm/WAuxiliary/Plugin/WeChatAI/
# 对已有插件先备份，保留 config.prop。
```

3) **在分身微信里打开开关（关键，必须手工）**：分身微信 → 我 → 设置 → WAuxiliary → **插件** 标签 →
   1. 打开「**插件总开关**」（提示「重启微信生效」，先重启一次分身微信）；
   2. 重启后再打开「**WeChatAI 微信智能体**」单项开关。

   > 总开关打开后，单项开关在重启微信前处于不可用状态。重启后查看 `plugin.log` 的加载版本和 `127.0.0.1:18766` 桥接地址。

4) 分身 App 侧设置：桥接端口改 **18766**（设置页「端口」→ 应用会重启桥接），令牌与 `config.prop` 的 `wcai_bridge_token` 一致；触发白名单填**给分身发消息的人**（不是分身自己的 wxid）。

### 4.0.4 分身侧白名单语义（易错）

`wcaiShouldTrigger` 比对的是**消息发送者 sender**。分身微信登录账号记为 A，则白名单应填**与 A 对话的人**（如主账号 B）。若误填 A 自己，则只有「A 发给 A」才会触发，真机上等于不工作。

### 4.0.5 验收判据

- 使用分身令牌访问 `GET http://127.0.0.1:18766/v1/ping`，确认返回 `version=1.8.2`、`engine=ready`。未带令牌时的 401 只能确认桥接可达且鉴权生效。
- 分身 `plugin.log` 显示预期版本和构建标记，桥接地址为 `127.0.0.1:18766`；
- 主/分身端口**同时** LISTEN（`ss -ltnp | grep 1876`）；
- 验证心跳时，检查 `/v1/debug/state` 的 `state.plugin_last_seen` 是否更新。该字段为 0 时仍可能已收到消息，见[在线状态说明](#23-查看插件在线状态)。

## 4.1 目标设备快速安装（adb）

部署前建议先做只读环境检查：

```bash
bash tools/check_target.sh
```

检查项包括：设备/Android 版本、root、Zygisk/LSPosed 模块、WAuxiliary 是否注入微信、微信版本、插件目录、App/插件是否已安装、页大小/ABI。全部 PASS 后再执行安装。

仅在已获批的普通安装目标上运行下列脚本。脚本调用未指定 `--user` 的 `adb install -r`，插件默认写入 `/sdcard/Android/media/com.tencent.mm/WAuxiliary/Plugin/WeChatAI`。它不负责选择 Android 用户。现有手机的分身更新走 [§4.0.3 分身部署](#403-部署步骤实测流程)，逐文件备份、覆盖并保留 `config.prop`。

```bash
bash tools/install_on_target.sh   # 安装 App 1.8.2 并推送插件（脚本默认 APK 已指向 dist/WeChatAI-App-1.8.2-debug.apk）
# 默认使用 dist APK 与当前源码插件。可用 APK=... 指定已核验的 APK
```

在 Windows Git Bash 中覆盖 `APK` 时使用 `D:/...` 形式的绝对路径。脚本为设备路径设置了 `MSYS_NO_PATHCONV=1`。

脚本会：安装 App APK → 在目标设备创建插件目录 → 逐个 push 插件文件 → 打印 LSPosed/WAuxiliary 启用与验收清单。
（脚本在无 root 的本地测试机上未做最终验证；如失败请按上面手动步骤操作。）

## 5. 触发规则说明

| 配置 | 选项 |
|---|---|
| 私聊触发 | 回复所有消息 / 仅白名单联系人 / 包含关键词 / 以指定前缀开头 |
| 群聊触发 | 仅 @我 / 所有消息 / 关键词 / 前缀；可整体关闭群聊回复 |
| 黑白名单 | 私聊用户、群聊均可设置；黑名单优先 |
| 静默时段 | 如 `23:30-07:30`，期间不自动回复（命令仍可用） |
| 限频 | 每会话每分钟最多回复次数（App 与插件双重限频） |
| 会话暂停 | 微信会话列表长按 →「WeChatAI 会话开关」；或发送 `/ai mute` |

### 5.1 图片 / 表情包消息与媒体重发、视觉缓存、媒体落库（Phase B + C1 + C3 + C4.1/C4.3 + C4.2/C4.4 + 语音 ASR）

| 消息 | 是否触发 | 当前行为 |
|---|---|---|
| 私聊图片 | 按私聊触发规则 | 插件读取微信已解密的本地缩略图 → `image_b64` 上报 → App 写私有缓存得到 `media_path` → 视觉已启用+同意则先识别画面，否则占位提示词；最终都由主模型文字回复 |
| 私聊表情包 | 按私聊触发规则 | **Phase C1**：插件从原始 XML 提取表情 `md5` 与可下载 `cdnurl`（清洗后随 `image_md5`/`image_url` 上报）→ App 仅对白名单腾讯 CDN 下载表情图片 → 私有缓存 → 视觉已启用+同意则识别图案含义并注入提示词 → 主模型自然回应；下载/识别失败回落 Phase A 占位 |
| 群聊图片/表情包 | 仅 @我 | 微信图片消息本身无法携带 @，因此群图片实际基本不会触发；未 @ 时静默丢弃 |
| 用户要求重发最近图片/表情（Phase C3） | 任意文本消息触发 | 用户发「再发一遍刚才那个表情/图」等 → App 取本会话最近一次成功缓存的媒体，随回复 `reply.media` 下发 → 插件写 `wcai_send_<md5>.<ext>` → WA `sendImage` 再发一次；一次最多 1 张，失败只记日志、不影响文字回复 |
| 语音 | 按媒体触发规则 | 精确定位当前账号的语音文件并转码后，插件可随事件附带音频。App 仅在 ASR 已启用、同意上传且配置完整时转写。无法精确归属、ASR 关闭或转写失败时按 `[语音]` 占位处理。详见 [桥接协议 §3.1](02-bridge-protocol.md)。 |
| 文件/视频 | 不触发 | 当前不进入自动回复链路。 |
| `/ai ...` 命令 | 仅文本 | 自己发出的图片/表情包不会触发命令 |

- **插件不下载图片/表情包**：不调用 WA `downloadImg`（BeanShell 多线程下会永久阻塞/死锁）。图片消息时插件只提取 `image_md5`、`image_url`（bigImgUrl→midImgUrl 兜底）、`image_key` 字符串；然后在唯一 worker 线程内把 `getImgPath()` 返回的虚拟路径 `THUMBNAIL_DIRPATH://th_<hash>` 解析为微信进程内已解密的缩略图文件（从宿主上下文解析 `MicroMsg`，再按 `<账号hash>/image2/<hash前2位>/<hash第3-4位>/th_<hash>` 查找，最多 6 次×250ms 重试），流式读取（≤900KB）、校验 JPEG/PNG/GIF 魔数后 Base64 上报 `image_b64`/`image_mime`。找不到/失败则不带该字段，App 回落占位。
- **图片消息的 `image_url` 是 CDN key（非 URL），App 永不下载**；只有 `msg_type=emoji` 才允许按 `image_url` 联网取图。
- **表情包语义（Phase C1）**：插件收到 `msg_type=emoji` 时读取原始 XML，提取 `md5` 与 `cdnurl`（属性解析容忍 `name = "value"` 两侧空格；`*#*`→`:`、`&amp;`→`&`；仅 http/https 且 12~4000 字符），复用可选字段 `image_md5`/`image_url` 上报；诊断日志一行 `[EMOJI] rawLen=... md5=... urlLen=... urlHost=...`，只打印长度与 host（不打印完整 URL）。真机确认 `cdnurl` 是 **http 明文直链、免鉴权可直接下载**，返回明文 PNG/JPEG/GIF；本地 `/data/data/com.tencent.mm/MicroMsg/<账号>/emoji/<md5>` 缓存文件是**加密的（文件头随机）**，本阶段不使用。
- **App 侧下载与缓存**。表情包优先使用附带的 `image_b64`，其次用通过校验的 `image_url`。App 以同一媒体缓存入口校验、原子写入和裁剪。图片消息的 CDN key 不用于下载。下载、重定向与缓存命名见 [桥接协议 §3.1](02-bridge-protocol.md) 和 [安全说明 §7](05-tools-security.md#7-数据与隐私)。
- **视觉两段式（图片与表情包都适用）**：视觉已配置（启用+同意+provider 完整）时，App 读本地图片 → 视觉模型生成客观描述（提示词要求只描述看到的、不确定就说不确定）→ 描述注入主模型系统提示词，并同时附在当前消息文本（`[图片]（图片内容：…）` / `[表情包]（图片内容：…）`）；主模型仍用原 provider 与人格回复。任何失败（未配置/文件缺失/下载失败/HTTP 错误/空描述）回落 Phase A 占位提示词（"看不到画面/不要编造"文案不变）。
- **触发后仍受静默时段、限频、会话静音、去重约束**；图片/表情包仍以占位文本写 L0、不进入 L1 记忆提取，视觉描述不落库。
- **隐私**：表情包下载是**设备直接向腾讯 CDN 取图**（不经第三方视觉 API）；视觉识别仍受「启用视觉」+「同意上传图片」双开关约束，未同意不会上传任何图片。
- **AI 主动重发最近媒体（Phase C3）**：App 成功缓存图片/表情后，把本会话最近一次媒体的指针（路径/kind/mime/md5/时间，不含字节）写入 DB `kv` 的 `media_last_<talker>`。用户明确要求重发时，系统提示词要求模型在 reply JSON 输出 `resend_last_media: true`；App 命中且本地缓存文件有效（`isFile`、0 < size ≤ 500KB）就把该文件 Base64 编入回复 `reply.media`（最多 1 项）。**意图兜底**：模型漏输出标记、但用户文本含「再发/重发/复读/再来一次/再来一张」时，App 也会自动附加最近媒体（日志 `命中重发意图（模型未加标记，兜底附加媒体）`）。插件（v1.3.2 起）解析 `reply.media` → Base64 解码写插件 `cacheDir/wcai_send_<md5>.<ext>`（b64 ≤900,000 字符、解码后 ≤700,000 字节）→ 调用 WA `sendImage(talker, path)`；**文字先发，间隔 300ms 再发媒体**，一次最多 1 张。
- **重发只限本会话最近一张（12-17 账号隔离加固）**：只重发当前配对账号下、当前会话最近一次成功缓存的图片/表情，且校验指针 `ownerWxid` 与文件归属 `MediaOwner.scoped(login_wxid, talker)`；`cache/media/` 被 trim（40 文件/32MB）或系统清理后无法重发，回落纯文字；不会跨账号/跨会话取图。插件写文件/`sendImage` 失败只记日志、**不重试、不影响文字回复**；trace 埋点保留但默认关闭。
- **插件大响应修复（v1.3.2）**：`Http.java` 原实现对 HTTP 响应逐字符解释执行，遇到约 188KB 的含媒体响应会卡死 worker（真实微信侧表现为完全不回复）；v1.3.2 改为分块字节读取（局部 `byte[16KB]`）+ 一次性 UTF-8 解码，188,439 字节响应约 90ms 读完，4MB 上限不变。

## 6. 微信内命令（仅本人发送有效）

| 命令 | 功能 |
|---|---|
| `/ai` | 帮助 |
| `/ai status` | 查看插件状态（桥接、触发、限频、最近错误） |
| `/ai on` / `/ai off` | 开关自动回复 |
| `/ai test` | 测试与 App 的连接 |
| `/ai sync` | 从 App 同步触发规则 |
| `/ai mute` / `/ai unmute` | 暂停/恢复当前会话 |
| `/ai bind 127.0.0.1:18765` | 设置桥接地址 |
| `/ai token <令牌>` | 设置访问令牌 |
| `/ai clear` | 清理插件本地去重缓存 |

## 7. 常见问题

- **测试连接失败**：确认 App 后台服务在运行（通知栏）、端口一致、令牌一致；部分系统会限制微信访问本机端口，可尝试重启微信。
- **插件不回复**：依次检查 WAuxiliary 是否启用、微信版本是否在适配范围、触发规则、静默时段、是否被加入黑名单、App 是否暂停。
- **后台服务消失或消息唤不醒 App**。先核对[自启动和耗电设置](#22-后台服务与系统自启动)，再确认对应用户的微信和插件仍在运行。短时间反复结束进程会延长系统重启等待。需要立即恢复时，打开对应用户的 WeChatAI，检查后台服务和桥接状态。
- **息屏后显示「最近在线」或「长时间未通信」**。先看[最近通信和心跳](#23-查看插件在线状态)，再到「设置 → 后台与通知 → 运行日志」核对收信和回复记录。仅测试连接不会刷新在线时间。
- **没有回应但插件日志有错误**：查看 App「设置 → 运行日志」，或在微信插件设置中查看最近错误。
- **图片消息 AI 只回一句、不描述画面**：先确认 App「模型」页视觉模型区已打开「启用视觉」合并开关并保存（同时更新启用和上传同意状态）、且 provider（BaseURL/Key/模型）完整；再确认插件日志有 `图片本地命中`、App 调试状态 `/v1/debug/state.media.last_ok=true`。视觉未配置/识别失败/图片未缓存都会按设计回落占位，不报错。
- **视觉接口报错或返回空 content**：`deepseek-chat` 不支持图片，请改用 `deepseek-flash` 等视觉模型；`deepseek-flash` 有 reasoning，`maxTokens` 建议 ≥900（默认 900），过小可能只返回推理、content 为空。
- **图片没有缓存成功（media_path 为空）**：常见原因是微信尚未把该聊天图片的缩略图写入本地缓存（可先打开该图片再重发）、聊天记录被清理、或缩略图文件超过 900KB 上限。插件 trace（`wcai_trace_enabled=true`）会记录 `[IMG]` 与 `图片本地未找到` 原因；App 侧会记 WARN `图片缓存失败（回落占位）`。
- **历史消息里的图片仍显示占位**：DB v2 只落库媒体**元信息**（路径/类型/md5），字节仍在 `cache/media/`，历史图片/表情包消息仍以 `[图片]`/`[表情包]` 占位参与上下文；文件仍在时可用 debug 接口 `POST /v1/debug/media/reanalyze` 按需重识别（C4.4，不触发回复），这是已知限制（见 `docs/07-limitations.md` §4.1/§4.2）。
- **表情包 AI 没描述图案/只回了句话**：先确认插件日志有 `[EMOJI] rawLen=... md5=... urlLen=... urlHost=...`（说明插件已解析到表情 md5/cdnurl），再看 App 日志是否有 `表情包缓存成功: ...` 与 `/v1/debug/state.media.last_ok=true`。若出现 `表情包缓存失败（回落占位）`，常见原因：cdnurl 过期/失效、CDN 域名不在白名单、下载超时（4s/6s）、超过 1.2MB、或当前网络不可达；视觉未同时开启「启用视觉」+「同意上传图片」也会回落占位。以上都属设计内降级，不影响文字回复。
- **表情包会下载/上传吗**：仅表情包允许 App 按白名单腾讯 CDN 直链下载到本机私有缓存（图片消息的 CDN key 永不下载），下载不经过第三方；只有视觉双开关打开时，本地图片才会上传到你配置的视觉 API；日志不打印完整 URL/Key。
- **视觉描述缓存**：按会话和文件内容的完整 SHA-256 归属。同一视觉配置下可复用匹配描述，服务类型、Base URL 或模型变化时重新识别。用 `/v1/debug/state.vision` 查看计数，详细规则见 [已知限制 §4.4](07-limitations.md#44-视觉描述缓存与成本统计phase-c41c43-现状与限制)。
- **媒体落库与历史重识别（App 1.5.0，C4.2/C4.4）**：图片/表情消息的 `msg_type/media_path/media_md5` 会随 L0 写入 DB（v2；不含图片字节，路径指向私有 `cache/media/`）。debug 接口 `GET /v1/debug/media/history?limit=` 查看已落库媒体；`POST /v1/debug/media/reanalyze {"limit":5,"force":false}` 对最近历史媒体按需重跑视觉链路（只刷新描述缓存、不触发回复；`force=true` 强制重新识别并覆盖缓存；文件被 trim/清理的消息计入 `missing`）。
- **说了「再发一遍」但没收到图/表情**：先确认版本（App 1.5.0 + 插件 1.3.2）；只有**本会话最近一次成功缓存**的图片/表情才能重发，缓存从未成功、被 trim（40 文件/32MB）或系统清理时只能退回文字。模型漏输出标记时 App 会按关键词兜底，日志出现 `命中重发意图（模型未加标记，兜底附加媒体）` 即表示已尝试附加；插件成功日志为 `已重发媒体: wcai_send_<md5>.<ext> · N B · kind=emoji`，失败只记日志、不重试，不影响已发送的文字。若插件仍为旧版（≤1.2.3）会忽略 `reply.media`，只会发文字，需升级插件。
- **能重发几次/多大**：一次回复最多重发 **1 张**；每次用户明确要求都可以再发，但始终是本会话最近一次缓存的**同一张**媒体（不会翻更早的历史媒体）。上限：App 侧源文件 ≤500KB；插件侧 b64 ≤900,000 字符且 Base64 解码后 ≤700,000 字节，超限跳过（文字照发）。
- **重发会重新上传/下载吗**：不会。重发直接读取 App 私有 `cache/media/` 里的原缓存文件字节，不联网、不重新下载、不经过第三方视觉 API，也不新增隐私暴露面。
- **图片/视觉相关费用**：视觉请求会计入你配置的视觉 API 账单；单张图约 1~5 秒（deepseek-flash 有 reasoning），可在 App 中关闭「启用视觉」随时回到占位模式。
