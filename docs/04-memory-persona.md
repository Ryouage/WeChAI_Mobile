# 分层记忆与人格演化

## 1. 为什么要分层

单靠"最近 N 条聊天记录"无法支撑长期关系：上下文会超限、旧事会遗忘、人格不会成长。WeChatAI 把记忆拆成 4+1 层，分别负责"当前对话 / 长期事实 / 关系脉络 / 自我与态度 / 成长记录"。

## 2. 各层定义

### L0 工作记忆（Working Memory）
- 表：`messages`，保留每个会话最近 120 条，同时只取最近 N 条进入提示词（默认 16）。
- 每条消息记录：talker、sender、是否自己、文本、时间、事件 ID；DB v2（C4.2）起另记 `msg_type`（text/image/emoji）、`media_path`（私有媒体缓存路径）、`media_md5`（媒体内容标识），**不含图片字节**。
- 入站消息写 L0；AI 回复也写 L0（多段回复各记一条），保证上下文连续。
- 图片/表情包消息仍以占位文本（`[图片]` / `[表情包]`）写入 L0；**DB v2（C4.2）起同时记录媒体元信息**：`msg_type=image|emoji`、`media_path`（App 私有 `cache/media/` 路径）、`media_md5`（图片/表情内容标识）。媒体**字节仍不落库**（只在缓存目录），`text` 仍是占位文本，视觉描述不写入 L0 的 `text`（避免把模型描述当成"用户说过的话"）。Phase C3 为支持重发，额外在 DB `kv` 表保存每个会话的**最近媒体指针** `media_last_<talker>`（路径/kind/mime/md5/时间，不含字节）；C4.1 另在 `kv` 保存视觉描述缓存 `vision_desc_*`。
- 因此：当前轮图片/表情包若视觉识别成功，模型"看得到"画面/图案；带了 `media_path` 的历史消息可在媒体文件仍在时按需重新识别（C4.4，debug 接口，不自动触发）；历史记录本身仍不把视觉描述当作聊天文本回放。

### L1 情景记忆（Episodic Memory）
- 表：`memories`，字段：contact_id、kind（fact/preference/event/promise/relation/other）、text、importance(1-10)、tags、source、confidence、created_at、last_access_at、access_count。
- 由"巩固任务"从对话中抽取；也允许 AI 在聊天中通过 `memory_save` 主动写入。
- **媒体消息一律不参与 L1 提取**（P2-3，2026-11-28 落地）：判定用 DB v2 的 `msg_type`（`msgType != "text"` 即媒体），**不看占位文案**——不论有没有 `media_path`、有没有视觉描述。旧库迁移上来的行 `msg_type` 由 `readMessage` 兜底为 `text`，不会被误判。它们仍进入对话上下文（L0）与摘要（L2）。
- 另保留「纯占位文本」兜底判定：对方**手工打出**字面量 `[图片]`/`[表情包]`/`[语音]`/`[文件]` 的纯文本消息同样跳过（方向保守）。
- 视觉描述目前只用于当轮提示词，**从不写入 L0.text**，因此不存在「模型描述被固化成事实」的通道；后续如需可改为受控写入（需另行设计来源标记/置信度/条数上限）。

### L2 摘要记忆（Semantic Summary）
- 表：`summaries`（每个联系人一条）：关系摘要、常聊话题、消息计数、更新时间。
- 巩固时把"旧摘要 + 新对话"交给 LLM 重写为 ≤300 字摘要，保留关系氛围、重要事实、约定与未完成话题。
- **媒体占位与 L2（2026-11-28）**：L2 与 L1 口径不同——摘要的输入是**未过滤的全量消息**，媒体消息会以 `[图片]`/`[表情包]`/`[语音]`/`[文件]` 占位形式出现在提示词里（保留对话节奏）。**已加显式约束**：提示词声明这些占位「只是占位标记」、模型看不到内容、**禁止描述或猜测画面**、也不得把「对方发了图片」写成具体事实（与 L1「媒体不进」同口径，避免臆测被固化成事实）。占位标记统一来自 `Consolidator.MEDIA_PLACEHOLDERS`。

### L3 人格与关系状态
- 表：`persona`（单例）：
  - self_narrative：第一人称自我认知（随反思更新）
  - traits：8 维性格向量（warmth/curiosity/humor/empathy/assertiveness/honesty/playfulness/energy，0~1）
  - style：表达风格
  - values / boundaries：价值观与安全边界（**不可被 LLM 改写**）
  - version / updated_at
- 表：`attitudes`（每个联系人一条）：
  - affinity/trust/familiarity/patience（0~1）
  - stance（一句话关系立场）、narrative（关系描述）
  - interaction_count（互动次数，familiarity 主要由它决定）

### L4 演化历史
- 表：`evolutions`：target（persona 或 attitude:<wxid>）、版本、变化前/后摘要、理由、时间。
- App「人格」页与「联系人档案」页可查看，便于解释"为什么性格/态度变了"。

## 3. 巩固（Consolidation）

触发：每次回复后异步检查；若某会话新增消息 ≥ `consolidationEveryMessages`（默认 8）条，则执行。

1. **摘要**：LLM 输出 `{"summary","topics"}`，与旧摘要合并落库；
2. **记忆提取**：LLM 输出 `{"memories":[{kind,text,importance,tags}]}`，最多 8 条，逐条去重/合并/入库；
3. **态度更新**：LLM 输出 `{"affinity_delta","trust_delta","patience_delta","stance","narrative","reason"}`，交给有界应用器；
4. 计数 +1，达到反思阈值时进入反思。

任一步 JSON 解析或网络失败时跳过该步。每个会话同时只运行一个巩固任务。有效结果和游标在同一事务内提交，相关的删除或权限变化会使在途结果失效。

## 4. 反思与人格演化（可选功能）

触发：每 `reflectionEveryTurns`（默认 20）次巩固，或 App 中手动「立即反思」。

反思读取当前性格、用户初始人设和近期高重要性的共享 L1 记忆（`contactId == null`）。自动触发仍由巩固次数决定。模型只提交已知性格维度的数值增量。

```json
{
  "traits_delta": {"empathy": 0.05, "warmth": 0.03}
}
```

旧版人格叙事、风格和演化记录保留在本地。反思和聊天提示词只使用结构化性格和用户设定的人设，已授权的 debug 接口仍可查看历史。

### 有界演化（代码强制，不依赖模型自觉）

| 约束 | 实现 |
|---|---|
| 单次性格变化 | `MAX_TRAIT_DELTA = 0.05 * evolutionRate`，逐项裁剪 |
| 单次态度变化 | `MAX_ATTITUDE_DELTA = 0.08 * evolutionRate`，逐项裁剪 |
| 证据门槛 | 性格变化需 ≥3 次巩固（`MIN_EVIDENCE`）；态度需 ≥2 条新消息 |
| 熟悉度 | 由互动次数决定：`min(0.95, 0.2 + 0.03*interactions)`，模型无法直接拉满 |
| 价值观/边界 | 只读锚点，演化代码不会修改 |
| 变化可追溯 | 人格演化写入 `evolutions`，记录性格变化前后快照与固定理由 |
| 可关闭 | 「人格 → 演化设置」关闭后人格完全固定 |
| 可降速 | 演化速率滑块 0~2 倍 |

### 设计意图

- 初始人设可以非常轻（甚至留空），AI 通过真实互动逐渐形成偏好、说话方式与对不同人的态度；
- 但"成长"是**缓慢、有证据、有上限**的，避免一次对话就把人格刷成另一个样子；
- 安全边界和价值观不参与演化，保证长期使用不"学坏"。

## 5. 提示词组装

系统提示词包含（按固定顺序）：
1. 身份说明 + 自我认知（L3）
2. 用户初始人设（优先级更高）
3. 当前对话对象（昵称/群/人数）
4. 对 TA 的态度数值与关系描述（L3）
5. 关系摘要（L2）
6. 相关记忆（L1，带日期/类型）
7. 工具列表与输出协议
8. **本条消息的媒体说明**（仅当本条是图片/表情包；Phase B + C1 四态）：
   - 图片且视觉识别成功：附视觉模型的客观描述（**同一份识别结果也会附在当前这条 user 消息文本里**：`[图片]（图片内容：…）`），并约束"只能依据识别结果，不要编造识别结果之外的细节，看不清就坦率说看不清"；同时明确"你确实已经看到图片，禁止说看不到/没加载出来/显示空白"，并说明"历史消息里的 [图片]/[表情包] 只是旧消息占位，与本条图片无关"（避免多条历史占位干扰当前图片）；
   - 图片且无描述（视觉未配置/未同意/图片未缓存/识别失败）：只有占位标记、看不到画面、禁止编造画面细节，可自然回应或请对方用文字说说；
   - 表情包且视觉识别成功（Phase C1）：附表情包图案的视觉描述（**同一份识别结果也会附在当前这条 user 消息文本里**：`[表情包]（图片内容：…）`），说明"对方刚发来一个微信表情包，你通过视觉模型看到了图案内容，可以在回应里体现含义/氛围，但只能依据识别结果、不要编造"；同时禁止说"看不到/表情包是空的/没加载出来"，并说明历史 `[图片]`/`[表情包]` 是旧占位、与本条无关；
   - 表情包且无描述（视觉未配置/未同意/下载失败/识别失败）：保持 Phase A 占位文案不变——只有占位标记、无法读取表情包的画面与含义、禁止编造。
9. **重发媒体说明（Phase C3，仅当本会话存在最近缓存媒体时追加，即 `hasCachedMedia=true`）**：明确告知模型"本会话里你最近收到过一张图片/表情包，系统已缓存"，要求用户明确要求重发时**必须在 reply JSON 输出 `"resend_last_media": true`**（只加文字不会真的发图，用户会一直收不到），并约束：一次最多重发一张、用户没要求时绝不要主动重发或反复复读、即使历史里已经重发过只要用户再次明确要求仍要输出该字段，并附 JSON 示例（`{"type":"reply","text":"好，再发一次～","resend_last_media":true}`）。无缓存媒体时该段完全不出现。
10. 回复风格要求（简短、口语化、不暴露 AI、拒绝越界请求）
11. 当前时间

语音识别结果以带标签的转写文本加入当前用户消息。系统提示词解释来源和占位降级。总字符预算覆盖系统提示词、历史、当前消息及工具内容，优先保留回复格式、隐私约束、时间与当前输入。

历史消息作为对话消息传入（群聊带发送者昵称），再附当前消息；历史中的图片/表情包同样以占位文本出现。当前图片/表情包的二进制/Base64 **不会**直接放进主模型请求（主模型只接收视觉模型产出的文字描述），只有配置了视觉模型时才会发起单独的一次视觉请求（图片来自 `image_b64`；表情包来自 `image_b64` 或通过白名单下载的 `cdnurl`）。

Phase C3 的重发媒体不改动上述顺序：只有当用户明确要求重发、且本会话存在最近缓存媒体时，App 才在**回复阶段**（而不是提示词阶段）把最近一张图片/表情的字节塞进给插件的 `reply.media`；提示词只多一段「可以重发」的说明。重发成功与否都不影响本轮文字回复，也不写 L0/L1。

## 6. 数据管理

- App「记忆」页：搜索/筛选记忆、查看摘要、查看联系人档案、删除条目；
- 联系人档案页：清空单个联系人全部数据；
- 「设置 → 插件与数据」：清空全部数据（不可恢复）；
- 数据库位置：App 私有目录 `databases/wechatai.db`；可通过 adb 备份：
  ```bash
  adb shell run-as com.wechatai.app cat databases/wechatai.db > wechatai.db
  ```
- **媒体缓存目录**：`cache/media/`（App 私有缓存，媒体**字节**不入库、不备份；DB v2 的 messages 表只保存 `media_path/media_md5` 元信息，C3 另在 `kv` 保存 `media_last_<talker>` 指针）：
  - 文件命名 `img_<md5或eventId>.<jpg|png|gif|webp>`（先写 `.part` 再原子 rename）；
  - 自动清理：超过 **40 个文件**或总量超过 **32MB** 时，按修改时间从旧到新删除；
  - 系统"清除缓存"、卸载 App、内存不足时系统回收都会删除该目录，属正常现象（图片/表情包消息会回落占位）；
  - 手动清理：`adb shell run-as com.wechatai.app rm -rf cache/media`（不影响 SQLite 中的聊天/记忆文本）；
  - 媒体**字节**不进数据库（DB 只存路径/标识等元信息），因此清空数据库≠清空媒体缓存，两者独立；清空数据会丢失重发指针与历史媒体元信息（重发/历史重识别失效），但缓存文件可能仍在。
  - 历史媒体重识别（C4.4）依赖 `messages.media_path` 指向的文件仍存在；被 trim（40 文件/32MB）或系统清理后，该历史消息重识别返回 `missing`，不会报错。

## 7. 多模态（Phase B 图片 + Phase C1 表情包 + Phase C3 媒体回发 + Phase C4.1/C4.3 缓存与成本统计 + Phase C4.2/C4.4 媒体落库与历史重识别，已实现）

Phase B 已实现"图片消息 + 视觉模型"两段式，Phase C1 在此基础上补齐表情包语义：

1. **图片落地（B1，不依赖视觉 API）**：插件在图片消息时读取微信本地已解密的缩略图（`THUMBNAIL_DIRPATH://th_<hash>`），以 Base64 `image_b64` 上报；App 校验魔数/大小后写入私有缓存 `cache/media/`，得到当轮 `media_path`。插件不调用 WA `downloadImg`、不联网、不新增线程。
2. **表情包语义（C1，新增）**：插件在 `msg_type=emoji` 时读取原始 XML，提取表情 `md5` 与 `cdnurl`，清洗（`*#*`→`:`、`&amp;`→`&`）后复用可选字段 `image_md5`/`image_url` 上报；**插件不下载、不联网**。App 侧优先 `image_b64`（若有），否则按 `image_url` 下载——**仅表情包允许下载**，且必须先通过 SSRF 白名单（仅腾讯系域名）、建连 4s/读 6s、≤1.2MB；下载字节经 `MediaCache.storeBytes` 魔数校验（JPEG/PNG/GIF/WEBP）后原子落盘，得到当轮 `media_path`，失败回落占位。**图片消息的 `image_url` 是 CDN key，永不下载。**
3. **视觉描述（B2 + C1）**：若视觉模型已配置（`VisionConfig.enabled && consent && provider.isConfigured()`，**双开关**：启用 + 同意上传图片——App 1.7.7 起 UI 合并为单个「启用视觉」开关，内部 enabled/consent 双字段同步置位，隐私语义不变），App 读取本地图片并调用视觉 API（OpenAI 兼容 `image_url` data URL / Anthropic image block / Gemini inline_data），提示词要求"只描述确实看到的，不确定就说不确定"；返回的文字描述注入主模型系统提示词，并同时附在当前 user 消息文本里（`[图片]（图片内容：…）` / `[表情包]（图片内容：…）`）以避免主模型把历史占位误当成"图片/表情没加载出来"。**图片与表情包都走这条视觉链路。**
4. **主模型回复**：主模型仍使用 App「模型」页配置的原 provider 与人格/记忆/工具链路，只多了"系统已经看到画面/图案"的媒体说明；模型不能直接看到图片字节。
5. **失败降级**：视觉未配置/未同意/媒体缺失/下载失败/HTTP 错误/空描述，任何一步失败都回落 Phase A 占位提示词（"看不到画面、不要编造"文案不变），不阻塞回复、不报错。动图/GIF 表情以原始字节交视觉 API，部分 provider 可能不支持 → 按失败降级。
6. **媒体回发（C3，新增）**：当用户明确要求"再发一遍/重发刚才那张图或表情"时，App 读取**本会话最近一次**成功缓存的图片/表情（`media_last_<talker>` 指针指向的私有缓存文件），把字节随回复 `reply.media` 交给插件，由插件写入自身缓存目录并调用 WA `sendImage` 发出；文字先发、约 300ms 后再发媒体，一次最多 1 张、源文件 ≤500KB。模型输出 `resend_last_media:true`，或用户文本命中「再发/重发/复读/再来一次/再来一张」的兜底判断，都会触发。重发的是**本机已缓存的原图字节**，不联网、不重新下载、不经过第三方视觉 API；不会重发未缓存或更早的历史媒体，缓存被 trim/清理后回落纯文字；失败只记日志，不影响文字回复。
7. **视觉描述缓存与成本统计（C4.1 + C4.3，新增）**：视觉识别成功后，按实际媒体文件的完整 SHA-256 把描述与元信息写入 DB `kv` 的 `vision_desc_*`（desc/provider 类型/BaseURL/model/耗时/prompt+completion tokens/时间；当前 DB 为 v2，视觉描述复用 kv 表）。**命中条件**要求 provider 类型 + BaseURL + model 与当前视觉配置一致（换模型/换服务商/换 BaseURL 自动失效）；命中直接复用描述、**不调用视觉 API**（日志 `视觉描述缓存命中: …`）；识别失败/空描述不缓存；缓存读写异常静默忽略，不影响回复与占位降级。用量与耗时通过 `VisionOutcome(hit|miss|fail, latencyMs, promptTokens, completionTokens)` 汇总到 `AppContainer.EngineState`，由 `/v1/debug/state.vision` 暴露（requests/cache_hits/api_calls/failures/latency_ms_total/prompt_tokens/completion_tokens），App 重启后计数清零、缓存仍在。

8. **媒体落库与历史重识别（C4.2 + C4.4，新增）**：图片/表情包消息的媒体元信息（`msg_type/media_path/media_md5`）随 L0 写入 DB（**DB v1→v2 迁移**：只 ADD COLUMN，旧数据 `msg_type` 默认 `text`、`media_*` 为 NULL，不丢数据；媒体字节仍在 `cache/media/` 不入库）。历史媒体重识别为**按需 debug 能力**（`POST /v1/debug/media/reanalyze`，可用 `talker/limit/force`）：读取最近带媒体的历史消息 → 文件仍在则走视觉链路刷新 C4.1 描述缓存（`force=false` 优先命中缓存不调 API，`force=true` 强制重新识别）→ 返回 `scanned/processed/cache_hits/api_calls/failures/missing` 汇总；**不触发主模型回复**、不写 L1/L2，被 trim/清理的文件计入 `missing` 跳过。`GET /v1/debug/media/history` 可查看已落库媒体（msg_type/media_path/media_md5）。**降级说明**：≤1.4.0 旧版 App 没有 DB v2 的 onDowngrade 处理，回装旧版会因数据库版本降级抛错（需清除 App 数据才能回退）；1.5.0 起实现 onDowngrade 保留数据，未来从更高版本回退到 ≥1.5.0 可安全共存。

配置与费用：

- App「模型」页 →「视觉模型（图片理解）」区（**1.7.7 改版**）：第一级=配置摘要行（点击进入「编辑视觉模型」二级页）+「启用视觉」合并开关+「复用语言模型配置」；二级页=接口类型、Base URL、API Key、名称备注、「获取模型列表」勾选单个模型、最大 Tokens（默认 900）、「DeepSeek Flash 预设」、「保存配置」、「测试视觉」（用内联 PNG 验证请求格式）。
- **DeepSeek `deepseek-chat` 不支持图片**；视觉模型建议 `deepseek-flash`（支持 text+image，有 reasoning，`maxTokens` 建议 ≥900，否则 content 可能为空）/ Qwen-VL / GPT-4o-mini / Gemini Flash。
- **隐私**：图片/表情包会上传到你填写的视觉 API，费用与第三方隐私政策由用户承担；**表情包图片本身先从腾讯 CDN 下载到本机私有缓存（仅表情包、仅白名单域名），不经过第三方**，上传只发生在视觉双开关打开时。API Key 只保存在设备 shared_prefs，不进仓库/文档/日志；本机不打印完整 `cdnurl`/Key（插件媒体诊断只包含字段长度、类型和状态）；debug 接口 `/v1/debug/state` 对主模型、视觉、搜索、桥接、模型配置库及 ASR 六组凭证做掩码（统一由 `SettingsRedaction` 处理，P1-1）。Phase C3 的重发媒体只读取本机私有的已缓存图片/表情并交给微信发送，不新增任何上传/联网路径。
- 当前限制：图片消息只使用微信缩略图（约 120~180px），大图/文字截图识别质量受限。微信原图是 wxgf 私有 HEVC 容器，**Phase C2 经 0 号实验后暂停**（2026-11-27）：原图只在设备使用者点开大图时由微信瞬时落盘（实测点开瞬间 <0.5s），而插件收图后 <1s 就处理事件，**事件处理时原图必然不存在**；真实路径为 `image2/<缩略图 hash>/<缩略图 hash>.jpg`（不是 `<image_md5>.jpg`）。结论与 12 个离线样本见 `docs/06-testing.md` §15。表情包使用 `cdnurl` 下载的明文 PNG/JPEG/GIF（cdnurl 有时效性、失败即回落占位；GIF 是否被视觉 provider 支持取决于服务商）。图片消息的 `image_url` 是 CDN key 不是 URL，未做下载/AES 解密。详见 `docs/07-limitations.md` §4.1/§4.2。
