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
| 视觉模型（可选） | 支持图片输入的多模态 API：DeepSeek **deepseek-flash**、Qwen-VL、GPT-4o-mini、Gemini Flash 等；**deepseek-chat 不支持图片**。不配置则图片消息回落占位提示词 |
| 构建环境（可选） | JDK 17、Android SDK platform-34 / build-tools 34.0.0 |

### 1.1 目标设备准备 LSPosed + WAuxiliary

1. 确认 root 管理器（Magisk / KernelSU）已启用 **Zygisk**（Zygisk Next 也可），重启生效；
2. 安装 **LSPosed（Zygisk 变体）**，在 LSPosed 管理器中确认模块状态正常；
3. 安装 WAuxiliary APK（`io.github.wauxv.v1`，可从 GitHub Releases 获取）；
4. LSPosed → 模块 → 启用 **WAuxiliary** → 作用域勾选 **微信（com.tencent.mm）**；
5. 强制停止微信并重新打开（或重启手机），进入 微信 → 设置 → 应出现 **WAuxiliary** 入口；
6. 记录目标设备信息（Android 版本、微信版本、WAuxiliary 版本、LSPosed 版本），填入 `docs/06-testing.md` 验收记录。

> 没有 root 时：插件无法运行，但 App 仍可用「模拟聊天」完整体验记忆/人格/工具逻辑。

## 2. 安装 App

> 当前交付版本：**App 1.1.1（versionCode 4，debug）/ 插件 1.1.2**；桥接协议仍为 **v1**（Phase B 新增字段全部可选，向后兼容）。
> App 1.1.1 支持 Phase B：图片消息的本地缩略图 Base64 上报、App 私有媒体缓存、视觉模型两段式识别与失败降级。插件 1.1.2 在插件进程内读取微信已解密的缩略图（不调用 WA `downloadImg`、不联网、不新增线程）。
> 历史产物仍保留：App 1.0.1 / 插件 1.0.8（Phase A，验收记录见 `docs/06-testing.md` §10）。

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
# 或使用交付物：
adb install -r dist/WeChatAI-App-1.1.1-debug.apk
```

### 2.1 交付物与 sha256 校验

| 交付物 | sha256 |
|---|---|
| `dist/WeChatAI-App-1.1.1-debug.apk` | `afe976f3e72b79ab28393c6da70cf9c12bfdb01c44ff19291569801a6bd7e7d8` |
| `dist/WeChatAI-Plugin-1.1.2.zip` | `2a1eae3aa420c3bb2d0067afe7d52280857709134b691f0c954cfd51c4e785b6` |

```bash
# Git Bash / Linux / macOS
sha256sum dist/WeChatAI-App-1.1.1-debug.apk dist/WeChatAI-Plugin-1.1.2.zip
# Windows PowerShell
Get-FileHash dist\WeChatAI-App-1.1.1-debug.apk -Algorithm SHA256
```

> 校验值不一致时不要安装/部署。历史交付物（App 1.0.1、插件 1.0.8）仍在 `dist/`，其 sha256 见 git 历史和 `docs/06-testing.md` §10。

首次打开 App 后：

1. 授予通知权限（Android 13+），并在系统设置中允许自启动 / 后台运行 / 电池不优化，否则后台服务可能被杀。
2. 「模型」页：选择预设或填写 Base URL、API Key、模型名，点「测试连接」。
3. 「模型」页 → **视觉模型（图片理解）**（可选）：选择接口类型（OpenAI 兼容 / Anthropic / Gemini），填写视觉 Base URL、API Key、模型名（推荐 DeepSeek `deepseek-flash`，注意 `deepseek-chat` 不支持图片；也可用 Qwen-VL / GPT-4o-mini / Gemini Flash），最大 Tokens 建议 ≥900（`deepseek-flash` 有 reasoning，过小可能返回空 content），点「保存视觉配置」→「测试视觉」。
   - 必须同时打开「**启用视觉**」和「**同意上传图片**」两个开关才会真正调用视觉 API；只开一个不生效（隐私双开关）。
   - 图片会上传到你填写的视觉 API，费用与第三方隐私政策由你确认；不配置则图片消息只回占位提示词，不上传任何图片。
4. 「人格」页：可选，写一两句初始人设；建议保持「允许人格演化」开启。
5. 「设置 → 后台与通知」：确认后台服务已启动，通知栏出现 WeChatAI 常驻通知。
6. **重要（ColorOS/OnePlus 等）**：系统设置 → 应用 → WeChatAI → 耗电管理 → 选择「完全允许后台行为」并确认。
   实测若不设置，ColorOS 的"应用速冻"会在后台冻结 App 进程，插件访问桥接会超时、无法自动回复；
   设置后 App 可长期后台存活（已实测 80 秒+ 后台仍可正常响应）。

> **国产 ROM 提示**：荣耀/华为等系统会拦截"从未手动启动过"的侧载应用被 adb 拉起。首次安装后请在桌面手动点开一次 App；之后 adb 启动即可正常工作。

## 3. 部署 WAuxiliary 插件

先确认微信插件目录：`/storage/emulated/0/Android/media/com.tencent.mm/WAuxiliary/Plugin`（首次启用 WAuxiliary 后才会创建）。

### 方式 A：App 一键部署（推荐；也可用 `tools/install_on_target.sh`）

App → 底部「设置」→「插件部署」：
1. 点「去授权文件访问」，在系统设置中允许 WeChatAI「所有文件访问权限」（Android 11+ 需要 MANAGE_EXTERNAL_STORAGE 才能写入微信的外部插件目录）；
2. 回到 App 点「部署插件」，成功后会显示目标路径；
3. 如需给别人安装，可点「导出插件包」生成 zip（默认在 Download 目录）。

### 方式 B：手动复制

把仓库的 `plugin/WeChatAI` 整个目录复制到：
```
/storage/emulated/0/Android/media/com.tencent.mm/WAuxiliary/Plugin/WeChatAI/
```
目录内应包含 `info.prop`、`main.java`、`src/`、`readme.md`。

### 方式 C：zip 包

```bash
python tools/build_plugin.py
# 生成 dist/WeChatAI-Plugin-1.1.2.zip，解压后得到 WeChatAI/ 目录
```

## 4. 启用插件

> **更新插件时注意**：WAuxiliary 会缓存已编译脚本。只改 `src/*.java` 不会生效；必须同时提升 `info.prop` 的 version、改一行 `main.java`（强制重编译）、**整目录重推**、强制停止并重启微信，最后在 `plugin.log` 里确认出现新版本号与心跳。当前插件版本 1.1.2，加载日志中的构建标记为 `构建 image-b1c`。

1. 微信 → 我 → 设置 → **WAuxiliary** → **插件管理**；
2. 找到「WeChatAI 微信智能体」并启用（如没有，重启微信或重新载入插件列表）；
3. 点击插件设置：
   - 桥接地址：`127.0.0.1:18765`（与 App 设置页一致）
   - 访问令牌：从 App「设置 → 桥接服务」复制
   - 点「测试连接」，应提示连接成功；
   - 按需设置私聊/群聊触发方式、白名单/黑名单、静默时段、限频。

## 4.1 目标设备快速安装（adb）

部署前建议先做只读环境检查：

```bash
bash tools/check_target.sh
```

检查项包括：设备/Android 版本、root、Zygisk/LSPosed 模块、WAuxiliary 是否注入微信、微信版本、插件目录、App/插件是否已安装、页大小/ABI。全部 PASS 后再执行安装。

目标设备连接 adb 后，可运行：

```bash
bash tools/install_on_target.sh     # 默认安装 dist/WeChatAI-App-1.1.1-debug.apk 并推送插件
```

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

### 5.1 图片 / 表情包消息（Phase B：插件 v1.1.2 + App 1.1.1）

| 消息 | 是否触发 | Phase B 行为 |
|---|---|---|
| 私聊图片 | 按私聊触发规则 | 插件读取微信已解密的本地缩略图 → `image_b64` 上报 → App 写私有缓存得到 `media_path` → 视觉已启用+同意则先识别画面，否则占位提示词；最终都由主模型文字回复 |
| 私聊表情包 | 按私聊触发规则 | 仍只占位：`msg_type=emoji`、文本 `[表情包]`，**无图片字段**（WA 不提供表情画面），视觉模型不参与 |
| 群聊图片/表情包 | 仅 @我 | 微信图片消息本身无法携带 @，因此群图片实际基本不会触发；未 @ 时静默丢弃 |
| 语音/文件/视频 | 不触发 | 本阶段只识别打标，保持原有过滤行为；留待 Phase C（ASR/文件文本） |
| `/ai ...` 命令 | 仅文本 | 自己发出的图片/表情包不会触发命令 |

- **插件不下载图片**：不调用 WA `downloadImg`（BeanShell 多线程下会永久阻塞/死锁）。图片消息时插件只提取 `image_md5`、`image_url`（bigImgUrl→midImgUrl 兜底）、`image_key` 字符串；然后在唯一 worker 线程内把 `getImgPath()` 返回的虚拟路径 `THUMBNAIL_DIRPATH://th_<hash>` 解析为微信进程内已解密的缩略图文件（`/data/data/com.tencent.mm/MicroMsg/<账号hash>/image2/<hash前2位>/<hash第3-4位>/th_<hash>`，枚举账号目录、最多 6 次×250ms 重试），流式读取（≤900KB）、校验 JPEG/PNG/GIF 魔数后 Base64 上报 `image_b64`/`image_mime`。找不到/失败则不带该字段，App 回落占位。
- **App 侧缓存**：解码 Base64 → 魔数校验 → ≤1.2MB → 原子写入 `<cacheDir>/media/img_<md5或eventId>.<ext>` → trim（≤40 文件且 ≤32MB）→ `media_path`；失败记 WARN 并回落占位。媒体不落库（DB 仍 schema v1）。
- **视觉两段式**：图片消息且视觉已配置（启用+同意+provider 完整）时，App 读本地图片 → 视觉模型生成客观描述（提示词要求只描述看到的、不确定就说不确定）→ 描述注入主模型系统提示词；主模型仍用原 provider 与人格回复。任何失败（未配置/文件缺失/HTTP 错误/空描述）回落 Phase A 占位提示词（"看不到画面/不要编造"文案不变）。
- **触发后仍受静默时段、限频、会话静音、去重约束**；表情包只是占位，不进入 L1 记忆提取。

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
- **App 后台被杀**：允许自启动、关闭电池优化、锁定后台；App 重启后会自动恢复桥接与服务。
- **没有回应但插件日志有错误**：查看 App「设置 → 运行日志」，或在微信插件设置中查看最近错误。
- **图片消息 AI 只回一句、不描述画面**：先确认 App「模型」页视觉模型区已同时打开「启用视觉」+「同意上传图片」并保存、且 provider（BaseURL/Key/模型）完整；再确认插件日志有 `图片本地命中`、App 调试状态 `/v1/debug/state.media.last_ok=true`。视觉未配置/识别失败/图片未缓存都会按设计回落占位，不报错。
- **视觉接口报错或返回空 content**：`deepseek-chat` 不支持图片，请改用 `deepseek-flash` 等视觉模型；`deepseek-flash` 有 reasoning，`maxTokens` 建议 ≥900（默认 900），过小可能只返回推理、content 为空。
- **图片没有缓存成功（media_path 为空）**：常见原因是微信尚未把该聊天图片的缩略图写入本地缓存（可先打开该图片再重发）、聊天记录被清理、或缩略图文件超过 900KB 上限。插件 trace（`wcai_trace_enabled=true`）会记录 `[IMG]` 与 `图片本地未找到` 原因；App 侧会记 WARN `图片缓存失败（回落占位）`。
- **历史消息里的图片仍显示占位**：Phase B 媒体不落库（DB v1），只有当前轮处理的图片会进入视觉识别；历史图片消息仍以 `[图片]` 占位参与上下文，这是已知限制（见 `docs/07-limitations.md` §4.1）。
- **图片/视觉相关费用**：视觉请求会计入你配置的视觉 API 账单；单张图约 1~5 秒（deepseek-flash 有 reasoning），可在 App 中关闭「启用视觉」随时回到占位模式。
