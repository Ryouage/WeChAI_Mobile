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

构建会同步插件 assets，APK 输出到 `app/build/outputs/apk/debug/`。需要强制复跑时可加 `--rerun-tasks`。`bash resume.sh` 用于主动重建，会尝试清除 ADB 转发并可能覆盖 `dist/`。其操作范围见 [交接启动清单](../HANDOVER_NEXT.md#9-新会话启动检查清单)。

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
> App 1.5.0 支持 Phase B（图片消息本地缩略图 Base64 上报、私有媒体缓存、视觉两段式识别与失败降级）、**Phase C1「表情包语义」**（插件从原始 XML 解析表情 `md5`/`cdnurl` 上报，App 仅对白名单腾讯 CDN 下载表情图片 → 私有缓存 → 视觉模型识别图案含义 → 主模型自然回应；下载/识别失败回落占位；插件全程不下载、不联网、不调用 WA `downloadImg`）与 **Phase C3「AI 主动重发媒体」**：用户明确要求「再发一遍/重发刚才那张图或表情」时，App 把本会话最近一次缓存的图片/表情随回复 `reply.media` 下发给插件，插件写缓存后调用 WA `sendImage` 再发一次（一次最多 1 张、源文件 ≤500KB；失败只记日志、不影响文字回复）。App 1.4.0 另新增 **Phase C4.1「视觉描述缓存」与 C4.3「成本/延迟统计」**：按 `image_md5`（缺失时用本地文件内容 SHA-256）把视觉识别结果缓存到 DB `kv`（key `vision_desc_*`，含 provider/model/耗时/token/时间；换 provider/model/BaseURL 自动失效；命中不调视觉 API、失败不缓存），并在 `/v1/debug/state.vision` 暴露 requests/cache_hits/api_calls/failures/latency/tokens 统计；**DB 仍为 v1，插件零改动**。App 1.5.0 再新增 **Phase C4.2「媒体落库（DB v2）」与 C4.4「历史媒体重识别」**：messages 表增加 `msg_type/media_path/media_md5`（`onUpgrade` v1→v2 只做 ADD COLUMN，旧数据默认 `text`/NULL，不丢数据；**降级说明**：≤1.4.0 旧版 App 遇到 v2 数据库会因版本降级抛错，需清除 App 数据才能回退；1.5.0 起新增 `onDowngrade` 保留数据，未来回退到 ≥1.5.0 可安全共存）；带媒体的历史消息可按需通过 debug 接口 `POST /v1/debug/media/reanalyze`（body `{"talker":"可选","limit":5,"force":false}`，仅 debug）重跑视觉链路、刷新 C4.1 描述缓存（`force=true` 强制重新识别），`GET /v1/debug/media/history` 可查看已落库媒体。
> Phase A/B/C1 的早期产物与测试记录见 Git 历史及 `docs/06-testing.md` §10–§12。当前保留的产物见下表。

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
# 或使用交付物：
adb install -r dist/WeChatAI-App-1.8.2-debug.apk
```

### 2.1 交付物与 sha256 校验

| 交付物 | sha256 | 说明 |
|---|---|---|
| `dist/WeChatAI-App-1.8.2-debug.apk` | `264e5636d671a87c636cf0f20b8667fe854204f53b4aeac707567431c4d40d2f` | **当前交付（12-17 原签名，10,377,846 B）**，包含 12-17 代码审查（`d444658`）24 项全量修复、遗留账号绑定确认 UI / `POST /v1/debug/pair` 与 12-16 L1/L2 确定主语，内置插件 1.4.12 / `20261217a`，DB v4（已在 PJZ110 覆盖安装验收） |
| `dist/WeChatAI-Plugin-1.4.12.zip` | `3772686264eac7af5a5bd1005d745922b09d74e20ef6f43b6374f3cca542844a` | **当前插件（12-17，37,487 B）**，支持登录态实时校验与代次防倒退、群展示名私密备注防御、`127.0.0.1`/`::1` 回环强制、`/ai test` 改走对话回复与严格 DOM 卡片解析，构建 `20261217a`，与当前 1.8.2 APK 内置 9 个文件及源码逐字节一致 |
| `dist/WeChatAI-Plugin-1.4.11.zip` | `122acd9d48de271c8831ce55b910bc0ca103670b8582ed30bd7a2edadd0b4280` | **历史插件（12-15）**，支持微信链接卡片解析、移除后台 `notify()` 崩溃并增加 worker 异常兜底，构建 `20261215b` |
| `dist/WeChatAI-Plugin-1.4.9.zip` | `7d05ffad6f22b8ac9417dc18220675dbd7ce79272c3137a8202398cd98767895` | **历史插件（12-14）**，支持手动通讯录同步，构建 20261214a |
| `dist/WeChatAI-Plugin-1.4.8.zip` | `346bc161065b7a5d9bf45329dd11729daa4aa47b6cf6ec592ca34f4608805f49` | **历史插件（12-13）**，含分段计时，构建 20261213a |
| `dist/WeChatAI-App-1.8.1-debug.apk` | `0530802e6f08f2a288dc806c63e01eac35d1116bebaaf969d65ca564acfe18fb` | **历史交付（12-12 原签名）**，内置插件 1.4.7/20261207c，DB v3，含插件在线状态优化 |
| `dist/WeChatAI-Plugin-1.4.7.zip` | `12232e7f5be7b1a2488f10a5481bce54c2449830075bea9f11911644733da134` | **历史插件（12-08）**，与 12-12 APK 内置副本逐字节一致 |
| `dist/WeChatAI-Plugin-1.4.6.zip` | `e5192aee93c16bf15040c96cd862f78cb6928e16a82cefc4f221b8f5bbb5276e` | 12-07 历史交付插件（P2-B/P2-E） |
| `dist/WeChatAI-Plugin-1.4.3.zip` | `e41dd73a3d197601eeebbb0986504e8db4b07ce484bc0a20b80c9bd0996948f7` | 12-04 历史交付插件（机主设备仍在用，停用态） |
| `dist/WeChatAI-App-1.7.12-debug.apk` | `8ad1ab951b7169995b6c4e3278e59ddf2b7961a4a1143ccf056ac0a191ab665b` | 历史交付，内置插件 1.3.4 |
| `dist/WeChatAI-Plugin-1.4.2.zip` | `5cf82e2d3409ca64237e55029dac8feb01f319d8f94b20e63e1ca10b3b1db24a` | 历史交付插件 |

```bash
# Git Bash / Linux / macOS
sha256sum dist/WeChatAI-App-1.8.2-debug.apk dist/WeChatAI-Plugin-1.4.12.zip
# Windows PowerShell
Get-FileHash dist\WeChatAI-App-1.8.2-debug.apk, dist\WeChatAI-Plugin-1.4.12.zip -Algorithm SHA256
```

> 安装前核对 SHA-256。当前 12-17 真机安装包与上表 1.8.2 APK 逐字节一致，内置的 9 个文件与插件 1.4.12 ZIP 及源码完全一致，已在 PJZ110 完成覆盖安装与分身插件升级验收，详见[测试 §18.45](06-testing.md#1845-12-17-代码审查d44465824-项全量修复回归验证与真机部署验收)、[§18.43](06-testing.md#1843-12-16-初始人设省略默认名小满修复与真机覆盖安装)、[§18.42](06-testing.md#1842-12-15-deepseek-原生联网读链接微信链接卡片与真机稳定性验收) 与 [§18.41](06-testing.md#1841-12-14-跨群个人关系非好友转好友继承与私聊闭环真机验收)。
>
> **App 1.8.1 + 插件 1.4.7（2026-12-08 同步功能验收）**：**账号好友通讯录同步**——插件经 WAuxiliary `getFriendList()` 读好友（过滤群/公众号/系统账号/本人），≤200 条分批 POST `/v1/contacts`（令牌鉴权+限频+2MiB）；App DB v2→v3 新增 contacts 表（迁移只增表不丢数据，真机逐行验证），联系人列表=互动档案∪通讯录（「通讯录」徽标，备注优先）；清空数据代次护栏作废在途批次（409）；404/401 退避 1h/6h/24h。每次插件加载后首次心跳全量、同账号每 24h 一次；本地键 `wcai_contacts_sync_enabled` 默认开。真机验收见 [测试报告 §18.31](06-testing.md#1831-12-08-通讯录同步真机验收用户确认-pass) 和 [归档 §0.0-29](handover/history-2026-11-to-12.md#29-12-08-通讯录同步真机验收-pass用户确认-dist-刷新--合并-master)，离线交付见 [归档 §0.0-28](handover/history-2026-11-to-12.md#28-12-07-账号好友通讯录同步featcontact-sync-20261207离线交付真机验收已于-00-29-完成)。
>
> **App 1.8.0 + 插件 1.4.1（2026-11-29 历史验收）**：**语音 ASR**——语音消息自动转写：插件读微信 voice2 SILK（bufid 定位）→ WA silkToMp3 转 mp3 → voice_b64 上报 → App 落盘 → AsrClient（OpenAI 兼容 audio/transcriptions）转写 → 注入提示词（两段式；未配置/失败回落占位）。协议 v1 新增可选字段 voice_b64/voice_ms；模型页新增「语音识别（ASR）」卡片与编辑页；SettingsRedaction 第六组掩码。单测 307/307、harness 96/96；**真机实测（真实 SiliconFlow Key + 用户真实语音消息）完整端到端 PASS**：插件回退定位 voice2 最新 .amr → 转码上报 → App MediaCodec 解码 WAV（WA silkToMp3 产物为坏流，SiliconFlow/Android 解码器均拒绝，故改传 WAV）→ 真实转写 → 主模型回应内容。详见 docs/06 §18.8。**注意：整目录重推插件后 config.prop 会丢失（需恢复桥接 token）——本轮已踩坑，脚本重推后需从 App 同步或备份恢复。**
> **App 1.7.12（2026-11-29，上一交付）**：**「设为使用/使用中」按钮固定宽度对齐**——语言模型列表各行的操作按钮宽度随内容收缩（4 字 vs 3 字不一致），加 `widthIn(min=92dp)` 统一最小宽度；真机实测两行按钮容器均 242px、右缘对齐。单行 UI 改动；单测不变 289。详见 docs/06 §18.6。
> **App 1.7.11（2026-11-29，上一交付）**：**「启用视觉」改标准开关**——视觉卡片第一级的启用项由胶囊按钮改为 SwitchRow 标准开关（左标签+右 Material Switch，绿轨道=开），onCheckedChange 直调 setVisionEnabled（合并开关唯一写入口/双开红线零改动）；单文件 UI 改动；单测不变 289。详见 docs/06 §18.5。
> **App 1.7.10（2026-11-29，上一交付）**：**选项按钮排版修复**——选中态按钮原用「● 」文字前缀表示，选中时文字变长在窄按钮里换行甩字（如 thinking 三选项 disabled 尾字符甩到第二行）；新增 `OptionButton` 组件，选中态改用颜色表达（绿底深字 SemiBold、未选中=透明底边框），文字恒定单行（`maxLines=1+ellipsis` 兜底）；effort 六快选项由硬塞一行改 `FlowRow` 按内容宽度自然排列、放不下整按钮换行。共替换 8 处「● 前缀」（两编辑页格式三选、thinking 三选、记忆权限三选、视觉启用开关、配置列表使用中）。纯 Compose UI 层，引擎/协议/DB 零改动；单测不变 289。详见 `docs/06-testing.md` §18.4。
>
> **App 1.7.9（2026-11-28，上一交付）**：**Typography 固定颜色清理**——`AppTypography` 各文本样式不再固定 `color`（headlineSmall/titleLarge/titleMedium/bodyMedium 固定 WcaiText、bodySmall/labelSmall 固定 WcaiMuted 是 Snackbar 白字白底事故根因）；颜色改为调用处显式给色或经 LocalContentColor 继承（onBackground/onSurface=WcaiText）。33 处灰色提示文本（bodySmall/labelSmall 无显式色）显式补 `WcaiMuted`、对话框 1 处 bodyMedium 补 `WcaiText`，真机核对首页/模型页/视觉编辑页/人格页/设置页外观与 1.7.8 一致、Snackbar 白底黑字不变；组件颜色链路（PrimaryButton labelLarge/TextField label/NavigationBarItem）不受影响。无功能/协议/DB 变更；单测不变 289。
> **App 1.7.8（2026-11-28）**：**Snackbar 提示可读性修复**——保存配置等操作弹出的底部白色横幅上文字为白色不可读（默认容器 inverseSurface 为浅色 + 全局 Typography 把 bodyMedium 颜色固定为浅色 WcaiText，Snackbar 内部 Text 的样式色盖过 contentColor）；改为自定义 content 的 Snackbar，显式白底黑字（AppRoot 唯一 SnackbarHost 处修复，全 App toast 生效）。无功能/协议/DB 变更；单测不变 289。
> **App 1.7.7（2026-11-28）**：**视觉模型配置 UI 改版**——「启用视觉」与「同意上传图片」合并为单个开关（内部 enabled/consent 双字段同步置位，隐私红线不变：双开才上传）；第一级视觉卡片保留配置摘要行（点击进入编辑）+「启用视觉」开关+「复用语言模型配置」按钮；新增「编辑视觉模型」二级页，复用语言模型编辑页 UI（接口与密钥/获取模型列表单选勾选/视觉最大 Tokens/DeepSeek Flash 预设/测试视觉），原平铺表单移除；视觉数据模型（VisionConfig/协议/DB）零改动；单测 283→289（VisionConfigTest 6 项：合并开关同步置位/旧数据两字段不一致兼容/isConfigured 双开红线回归）。详见 `docs/06-testing.md` §18.3。
> **App 1.7.6（2026-11-28）**：**thinking 参数加 disabled 选项**——thinking 参数取值由 enabled 扩展为 enabled/disabled 三态可选（不添加/enabled/disabled），原样直传；真机验证 thinking=disabled + effort=low 同时进请求体；单测 282→283。无协议/DB 变更。
> **App 1.7.5（2026-11-28）**：**思考参数自主配置（撤销探测/档位体系）**——模型修改窗口改为两个用户自控开关：①添加 `thinking` 参数（值固定 enabled）；②添加 `reasoning_effort` 参数（取值快选 off/low/medium/high/xhigh/max 或手输任意值）；两参数原样直传（OpenAI 兼容端点），默认都不添加 → 请求体与无思考参数一致；旧 thinkingLevel 档位字段自动迁移；单测 292→282。无协议/DB 变更。
> **App 1.7.4（2026-11-28）**：**档位探测对照组修正**——部分供应商对未识别的档位值静默忽略（全部 2xx），HTTP 探测会虚报全档有效；1.7.4 先发对照组假档位 `__wcai_probe_invalid__`：被 4xx 拒=供应商校验档位值（逐档结果可信）；也 2xx=静默忽略（无法枚举，UI 回落全档+明确提示「按模型实际规格选择」）；单测 291→292。无协议/DB 变更。
> **App 1.7.3（2026-11-28）**：**思考档位探测**——勾选模型/打开修改窗口时对 5 个非 off 档位并行发最小请求（maxTokens=512/超时 20s/串行 Mutex/会话内缓存），按 HTTP 结果分类有效档位（2xx=支持；4xx 除 401·403·429=不支持；401/403/429/网络=未知），检测中列表小字与修改窗口显示「检测中…」，完成后修改窗口只渲染有效档位（未确认档位隐藏并提示；全未知=检测失败回落全档）；mock 按 effort 返回 400 便于联调；单测 284→291。无协议/DB 变更。
> **App 1.7.2（2026-11-28）**：**思考档位直传（移除家族表）**——OpenAI 兼容端点把选中档位原样放进 `reasoning_effort`（off/空不发送，无家族改写/收敛）；Anthropic/Gemini 原生端点不注入；修改窗口对全部模型统一渲染六档（关/低/中/高/超高/最大），供应商兼容性由「测试连接」验证；单测 301→284（删家族档位表测试）。无协议/DB 变更。
> **App 1.7.1（2026-11-28）**：**DeepSeek 思考家族修正**——按用户确认，deepseek* 家族从「模型级不发参数」改为发 `reasoning_effort`，档位集 关/低/高/最大（无中，v4.1 混合思考即此配置）；真机验证 reasoning_effort 序列 [low, max]。单测 300→301。无协议/DB 变更。
> **App 1.7.0（2026-11-28）**：**思考档位接入请求链路**——枚举扩展为 关/低/中/高/超高/最大；`ReasoningTiers` 按模型家族映射支持档位与请求参数（OpenAI `reasoning_effort`、Anthropic `thinking.budget_tokens`、Gemini `thinkingConfig.thinkingBudget`、GLM `thinking.type`、Qwen `enable_thinking`+`thinking_budget`、DeepSeek 模型级不发参数）；默认 off/空请求体与改造前完全一致（红线有单测锁定）；修改窗口只渲染该模型支持档位；单测 277→300。无协议/DB 变更。
> **App 1.6.1（2026-11-28）**：**模型元数据预填接聚合源**——供应商列表接口不返回上下文/思考元数据，改为并行拉取 OpenRouter 公开目录（免 Key、内存缓存、失败静默降级）按模型名匹配 `context_length` 与推理能力；上下文降级链=供应商真值(Gemini inputTokenLimit)>聚合>预置表（已校正 deepseek 128K/gpt-4.1 1M）；单测 257→277。无协议/DB 变更。
> **App 1.6.0（2026-11-28）**：**模型页改版（语言模型配置库）**——「语言模型」第一级仅保留已保存配置（`供应商备注_模型备注`）＋添加/编辑；添加/编辑页含接口格式选项框 / API Key / Base URL / 供应商备注 / 获取模型列表（按 Key+URL 从供应商拉取，OpenAI/Anthropic/Gemini 三格式），勾选模型进入配置，上下文与思考等级由预置数据预填并可在修改窗口调整；「设为使用」把该模型切换为当前对话使用（同步写入 provider，引擎零改动）。新增 `AppSettings.modelProfiles`（settings_json 可选字段，旧数据兼容）；`/v1/debug/state` 对 `modelProfiles[].apiKey` 掩码。**无协议/DB 变更**；单测 233→257。详见 `docs/06-testing.md` §18。
> **App 1.5.6（2026-11-28）**：**审查遗留补齐**——修复 P3-8：插件部署的 VERSION 文件与「导出插件包」zip 文件名改为读取 assets 内置插件副本的 `info.prop` 实际版本（此前硬编码 1.0.0 失真；读不到回退 `unknown`）；同轮补齐测试缺口（桥接并发/慢客户端、DB onDowngrade 仿真、e2e C3/C4 debug 路由、harness >700KB 解码拒绝，计数 App 231→233 / harness 80→82 / e2e 33→36 口径）。**无协议/DB 变更**；从 1.5.5 直接覆盖安装。详见 `docs/06-testing.md` §17.15。
>
> **App 1.5.1（2026-11-27）**：仅修复 2026-11-27 代码审查的 P1/P2 问题（debug state 第 4 个密钥掩码、表情包下载重定向重新过白名单、kv 清理、去重前移、提示词截断、413、定长 token 比较、唤醒 action 校验），**不改协议、不改 DB schema（仍 v2）、插件零改动**；从 1.5.0 升级可直接覆盖安装（无数据迁移动作）。详见 `docs/06-testing.md` §17。
>
> **App 1.5.2（2026-11-27）**：测试加固迭代，**无功能/协议/DB 变更**——把建表 DDL 抽到 `DbSchema`（与运行时同源，供真实 SQLite 迁移测试使用）、把限频抽为纯 JVM `RateLimiter`（`AppContainer.allowRate` 委托，行为一致），并补齐测试缺口 3/4/8 与插件 harness 大响应回归；单测 190、harness 71。从 1.5.1 直接覆盖安装即可。详见 `docs/06-testing.md` §17.6/§17.7。
>
> **App 1.5.5（2026-11-28）**：**P2-8 慢请求保护**——视觉识别读超时**只收紧到 30s**（配置更大时按 30s、配置更小时尊重配置），超时按既有路径回落占位，文字照常回复；主模型超时不受影响。真机实测：慢视觉服务需 35s 返回，App 在 **30.2s** 即放弃并正常回文字。详见 `docs/06-testing.md` §17.12。
>
> **App 1.5.4（2026-11-28）→ 12-17 统一加固**：`memory_save` 全局默认 **off**；在「联系人档案 → 记忆权限」把某个会话设为「禁止写入（`memory_policy_<talker>=1`）」时，该会话将**统一阻止 `memory_save`、`note_add`、`persona_note` 及自动巩固**（读取策略异常同样按拒写 fail-closed），且仅在当前配对账号下生效。详见 `docs/06-testing.md` §17.11。
>
> **App 1.5.3（2026-11-27）**：**P1-3 备份加固**，无功能/协议/DB 变更。保留 `allowBackup=true`，但新增两套备份排除规则（Android 12+ 的 `dataExtractionRules` 与 Android 11 及以下的 `fullBackupContent`），把**含 4 类密钥的 settings prefs**、数据库与缓存排除在云备份与设备迁移之外。**这不是 release 打包**（release/签名/关闭 debug 接口仍暂缓）；从 1.5.2 直接覆盖安装即可。详见 `docs/06-testing.md` §17.8。源码补齐的旁路文件排除及 OEM 验证状态见 §18.18。
>
> App 一键部署和导出插件包均使用当前安装 APK 的 assets。12-04 的 App 1.8.1 APK 所含 9 个插件文件与 `dist/WeChatAI-Plugin-1.4.3.zip` 逐字节一致。部署写出的 `VERSION` 和导出包文件名取自内置 `info.prop`。
> **数据库升级提示**：从 App ≤1.4.0 升级到 1.5.0 时，首次启动会自动把 DB 从 v1 迁移到 v2（只加列、不丢数据）；已升级到 v2 后如临时回装旧版 App（≤1.4.0），旧版按显式列名读写仍可用（v2 多余列有默认值），但不要再回写不兼容的数据结构。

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

使用分身时按[多用户部署说明](#40-应用分身多用户部署)核对目标用户和端口。机主和分身都可能启动前台服务，自动回复仍由各自的暂停状态和插件开关控制。实测结果及限制见[测试报告 §18.32](06-testing.md#1832-12-12-分身后台恢复与真实消息冷启动)。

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

12-13 核对的 App 为 **1.8.2**。机主 user 0 的插件 **1.4.3** 保持停用、自动回复暂停。分身 user 999 使用 **1.4.8 / 20261213a**，自动回复启用，自动 ASR 关闭。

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
