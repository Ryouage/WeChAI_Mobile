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

> 当前交付版本：**App 1.0.1（versionCode 2）/ 插件 1.0.8**。插件 1.0.8 起支持图片/表情包消息（占位标记，见 §5.1）；App 1.0.1 负责在提示词中约束"看不到画面、不要编造"。1.0.8 同时修复了定时线程与消息 worker 争抢 BeanShell 解释器锁导致的消息延迟/卡死。

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
# 或使用交付物：
adb install -r dist/WeChatAI-App-1.0.1-debug.apk
```

首次打开 App 后：

1. 授予通知权限（Android 13+），并在系统设置中允许自启动 / 后台运行 / 电池不优化，否则后台服务可能被杀。
2. 「模型」页：选择预设或填写 Base URL、API Key、模型名，点「测试连接」。
3. 「人格」页：可选，写一两句初始人设；建议保持「允许人格演化」开启。
4. 「设置 → 后台与通知」：确认后台服务已启动，通知栏出现 WeChatAI 常驻通知。
5. **重要（ColorOS/OnePlus 等）**：系统设置 → 应用 → WeChatAI → 耗电管理 → 选择「完全允许后台行为」并确认。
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
# 生成 dist/WeChatAI-Plugin-1.0.8.zip，解压后得到 WeChatAI/ 目录
```

## 4. 启用插件

> **更新插件时注意**：WAuxiliary 会缓存已编译脚本。只改 `src/*.java` 不会生效；必须同时提升 `info.prop` 的 version、改一行 `main.java`（强制重编译）、**整目录重推**、强制停止并重启微信，最后在 `plugin.log` 里确认出现新版本号与心跳。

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
bash tools/install_on_target.sh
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

### 5.1 图片 / 表情包消息（插件 v1.0.8，Phase A）

| 消息 | 是否触发 | 说明 |
|---|---|---|
| 私聊图片 | 按私聊触发规则 | 白名单/全部模式会触发；关键词/前缀模式因占位文本不匹配关键词，不触发（文本规则不受影响） |
| 私聊表情包 | 按私聊触发规则 | 同上；事件带 `msg_type=emoji`、文本占位 `[表情包]`，无画面内容 |
| 群聊图片/表情包 | 仅 @我 | 微信图片消息本身无法携带 @，因此群图片实际基本不会触发；未 @ 时静默丢弃 |
| 语音/文件/视频 | 不触发 | 本阶段只识别打标，保持原有过滤行为；留待 Phase C（ASR/文件文本） |
| `/ai ...` 命令 | 仅文本 | 自己发出的图片/表情包不会触发命令 |

- **Phase A 不下载图片**：WA 的 `downloadImg` 在 BeanShell 多线程环境下会永久阻塞（实测拖死消息队列并触发 ANR），所以只上报 `msg_type` 与占位文本；`media_path` 字段保留给 Phase B（计划改为插件上报 md5/URL/key，由 App 侧下载解密）。
- 模型看不到图片/表情画面，提示词会明确"只有占位标记、不要编造画面细节"；纯占位消息不进入 L1 记忆提取。
- 触发后仍受静默时段、限频、会话静音、去重约束。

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