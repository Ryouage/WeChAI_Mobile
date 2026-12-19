# 历史版本变更日志（App 1.4.0 ~ 1.8.1 / 2026-11 ~ 2026-12）

> 冷归档：自原 `docs/03-installation.md`（原 §2 与 §2.1）无损迁出。当前交付物校验见 [安装与配置](../03-installation.md#21-交付物与-sha256-校验)。

## Phase B / C1 / C3 / C4 早期能力演进（原 §2 说明）

App 1.5.0 支持 Phase B（图片消息本地缩略图 Base64 上报、私有媒体缓存、视觉两段式识别与失败降级）、**Phase C1「表情包语义」**（插件从原始 XML 解析表情 `md5`/`cdnurl` 上报，App 仅对白名单腾讯 CDN 下载表情图片 → 私有缓存 → 视觉模型识别图案含义 → 主模型自然回应；下载/识别失败回落占位；插件全程不下载、不联网、不调用 WA `downloadImg`）与 **Phase C3「AI 主动重发媒体」**：用户明确要求「再发一遍/重发刚才那张图或表情」时，App 把本会话最近一次缓存的图片/表情随回复 `reply.media` 下发给插件，插件写缓存后调用 WA `sendImage` 再发一次（一次最多 1 张、源文件 ≤500KB；失败只记日志、不影响文字回复）。App 1.4.0 另新增 **Phase C4.1「视觉描述缓存」与 C4.3「成本/延迟统计」**：按 `image_md5`（缺失时用本地文件内容 SHA-256）把视觉识别结果缓存到 DB `kv`（key `vision_desc_*`，含 provider/model/耗时/token/时间；换 provider/model/BaseURL 自动失效；命中不调视觉 API、失败不缓存），并在 `/v1/debug/state.vision` 暴露 requests/cache_hits/api_calls/failures/latency/tokens 统计；**DB 仍为 v1，插件零改动**。App 1.5.0 再新增 **Phase C4.2「媒体落库（DB v2）」与 C4.4「历史媒体重识别」**：messages 表增加 `msg_type/media_path/media_md5`（`onUpgrade` v1→v2 只做 ADD COLUMN，旧数据默认 `text`/NULL，不丢数据；**降级说明**：≤1.4.0 旧版 App 遇到 v2 数据库会因版本降级抛错，需清除 App 数据才能回退；1.5.0 起新增 `onDowngrade` 保留数据，未来回退到 ≥1.5.0 可安全共存）；带媒体的历史消息可按需通过 debug 接口 `POST /v1/debug/media/reanalyze`（body `{"talker":"可选","limit":5,"force":false}`，仅 debug）重跑视觉链路、刷新 C4.1 描述缓存（`force=true` 强制重新识别），`GET /v1/debug/media/history` 可查看已落库媒体。

## App 1.5.0 ~ 1.8.1 历史版本说明（原 §2.1）

> **App 1.8.1 + 插件 1.4.7（2026-12-08 同步功能验收）**：**账号好友通讯录同步**——插件经 WAuxiliary `getFriendList()` 读好友（过滤群/公众号/系统账号/本人），≤200 条分批 POST `/v1/contacts`（令牌鉴权+限频+2MiB）；App DB v2→v3 新增 contacts 表（迁移只增表不丢数据，真机逐行验证），联系人列表=互动档案∪通讯录（「通讯录」徽标，备注优先）；清空数据代次护栏作废在途批次（409）；404/401 退避 1h/6h/24h。每次插件加载后首次心跳全量、同账号每 24h 一次；本地键 `wcai_contacts_sync_enabled` 默认开。真机验收见 [测试报告 §18.31](testing/2026-12-acceptance.md#1831-12-08-通讯录同步真机验收用户确认-pass) 和 [归档 §0.0-29](../handover/history-2026-11-to-12.md#29-12-08-通讯录同步真机验收-pass用户确认-dist-刷新--合并-master)，离线交付见 [归档 §0.0-28](../handover/history-2026-11-to-12.md#28-12-07-账号好友通讯录同步featcontact-sync-20261207离线交付真机验收已于-00-29-完成)。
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

