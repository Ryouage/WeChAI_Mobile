# 桥接协议 v1（App ⇄ WAuxiliary 插件）

- 监听：`127.0.0.1:<port>`，默认端口 **18765**（App 设置可改）
- 编码：UTF-8 JSON
- App 首次启动生成 `X-WCAI-Token` 请求头所需的非空令牌。**所有 App 桥接路由强制验证令牌**（不可关闭，空白或错误令牌一律返回 401）；debug 构建的 `/v1/debug/` 路由在 release 构建中返回 404。插件 `1.4.12` 起所有 HTTP 请求在建连前强制校验目标主机必须为数值回环（`127.0.0.1` 或 `::1`）且端口为 `1..65535`。
- 插件 1.4.6 起，建连、分块写请求与分块读响应共用一次请求的总期限，事件请求为 180 秒。建连最多用 5 秒，且受总期限的剩余时间约束。App 读取请求最多 5 秒，事件排队及处理自接受连接起合计最多 150 秒。
- 每个入队事件最多发出一次 `POST /v1/event`，失败也不重试。唤醒探测最多请求三次 `GET /v1/ping`。
- 当前协议为 **v1**。交付版本与工作区修订见 `HANDOVER_NEXT.md`。Phase B 的图片字段、Phase C1 的表情包语义字段与 Phase C3 的回复媒体 `reply.media` 全部可选，`protocol` 仍为 **1**，新旧 App/插件可互相兼容（兼容矩阵见 §3.1 / §3.2）。**Phase C4.1/C4.3（视觉描述缓存/成本统计）与 C4.2/C4.4（媒体落库 DB v2 / 历史媒体重识别）均为 App 内部改动，未新增任何协议字段**（C4.2/C4.4 的调试接口仅 debug 构建、不参与插件协议）。

### 调试设置与恢复（仅 debug 构建）

| 路由 | 约定 |
| --- | --- |
| `GET /v1/debug/state` | 返回整数 `settings_revision`，从 1 开始，每次保存递增，App 进程重启后重新计数。响应中的设置仍对凭证做掩码。 |
| `POST /v1/debug/settings` | 完整设置 JSON 可附带同级字段 `expect_revision`（整数）和 `require_empty_data`（布尔值，默认 `false`）。修订号不匹配返回 409 `settings_conflict`，要求空库时若消息、记忆或联系人数非零则返回 409 `data_not_empty`。两种拒绝均保留当前设置。省略两个字段时直接保存。 |
| `POST /v1/debug/reset` | 显式调用时清空资料。可在请求体提供 `{"settings": {...}}`，清空后保存该完整设置。成功响应包含 `settings_restored`，只清空资料时值为 `false`。空请求体或无 `settings` 字段的对象沿用只清空资料的行为。 |

其他调试路由包括 `GET /v1/debug/logs?limit=`（默认 100 条，范围 1–500）、`POST /v1/debug/consolidate`（巩固）和 `POST /v1/debug/reflect`（反思）。`GET /v1/debug/media/history` 查询有媒体元信息的历史消息，支持 `limit` 和可选 `talker`。`POST /v1/debug/media/reanalyze` 按需重识别，例如 `{"limit":5,"force":false}`，可选 `talker`。一次最多 20 条，视觉未配置返回 400。重识别不触发回复、不写 L1/L2，原文件缺失计入 `missing`。`GET /` 和 `GET /health` 提供 HTML 状态页。

## 1. GET /v1/ping

响应：

```json
{
  "ok": true,
  "name": "WeChatAI",
  "version": "1.8.2",
  "protocol": 1,
  "engine": "ready",
  "paused": false,
  "token_required": true,
  "server_time": 1763900000000,
  "stats": {"replies_today": 12, "memories": 240, "last_event_at": 1763899999000, "plugin_last_seen_at": 0}
}
```

`engine`: `ready` | `paused`（用户暂停自动回复）| `error`（LLM 未配置等）。
`version` 取 App 的 `BuildConfig.VERSION_NAME`。插件用它做"测试连接"和状态展示。

## 2. GET /v1/plugin/config

返回给插件缓存的**行为配置**（App 是唯一事实来源，插件本地也保存一份 fallback）：

```json
{
  "ok": true,
  "config": {
    "enabled": true,
    "trigger_mode": "all",
    "keyword": "",
    "prefix": "",
    "group_enabled": false,
    "group_trigger_mode": "at_me",
    "whitelist_users": ["wxid_a"],
    "blacklist_users": [],
    "whitelist_groups": [],
    "blacklist_groups": [],
    "rate_limit_per_min": 8,
    "quiet_hours": "23:30-07:30",
    "reply_prefix": "",
    "max_reply_parts": 2,
    "typing_hint": false,
    "owner_wxid": "wxid_me"
  }
}
```

- `trigger_mode`（私聊）：`all` | `whitelist` | `keyword` | `prefix`
- `group_trigger_mode`：`at_me` | `all` | `keyword` | `prefix`
- 插件在 `onLoad` 与每 30 分钟异步刷新；离线时使用 config.prop 缓存。
- Phase B/C1/C3 均未新增插件 config 键；视觉模型配置只存在于 App 设置，插件不感知（表情包字段随事件上报；C3 的待重发媒体随回复 JSON 下发，均不走 config）。
- `config.prop` 中的 `wcai_bridge_host`、`wcai_bridge_port`、`wcai_bridge_token` 配置桥接连接。启用 `wcai_sync_from_app` 时，App 下发的行为设置会更新本地缓存，包括启停、触发模式、关键词、前缀、用户及群聊黑白名单和限频。`wcai_trace_enabled` 与 `wcai_selftest_send` 是默认关闭的本地选项。

## 3. POST /v1/event （核心）

请求：

```json
{
  "protocol": 1,
  "event_id": "evt-1763900000123-8891",
  "request_id": "req-12345678-aaaa-bbbb-cccc-1234567890ab",
  "plugin_version": "1.4.1",
  "host": {
    "ver_name": "8.0.71",
    "ver_code": 3080,
    "login_wxid": "wxid_me",
    "login_generation": 1,
    "device": "EBG-AN10"
  },
  "message": {
    "msg_id": 8891,
    "talker": "wxid_friend",
    "sender": "wxid_friend",
    "sender_name": "张三",
    "is_group": false,
    "is_at_me": false,
    "text": "在吗？周末有空吃饭吗",
    "create_time": 1763900000000
  },
  "history": [
    {"sender": "wxid_friend", "sender_name": "张三", "is_self": false, "text": "上次那家店不错", "create_time": 1763800000000},
    {"sender": "wxid_me", "sender_name": "我", "is_self": true, "text": "是的，下次再去", "create_time": 1763800060000}
  ],
  "extra": {"group_name": "产品群", "member_count": 42}
}
```

桥接请求体上限为 2 MiB（2,097,152 字节，按 UTF-8 编码后计算）。非法或重复长度及未读满的正文返回 400，超限为 413，读取超时为 408，App 事件队列已满为 503。

插件单 worker 的本地队列最多 64 项（含配置同步），满时丢弃新事件。事件等待满 60 秒后丢弃。停用插件自动回复会作废先前排队和等待发送的自动回复，即使随后重新启用。已交给微信宿主的内容无法撤回。每条桥接回复最多按插件配置发送指定段数的文本，另只尝试发送第一个附带媒体。

`history[].msg_id` 可选，表示正消息 ID。旧插件可省略该字段。

`request_id` 可选。插件在入队时生成 `req-<小写 UUID>`，App 在有效事件响应里回传同一 ID。旧插件省略字段或值格式无效时，App 生成自己的 ID。`event_id` 仍用于事件去重。

诊断日志以 `reply_timing` 开头，包含请求 ID、阶段和单调时钟计算的毫秒数。多轮模型调用附带轮次，失败只记错误类别。用同一 ID 对照插件日志与 App 的 `/v1/debug/logs`。App 的准入、引擎及模型总耗时包含各自子阶段，不能相加。`model_http_send` 覆盖打开输出流并写请求的耗时，建连、TLS 和等响应头的具体边界取决于 HTTP 实现。`model_http_headers` 截止于拿到 HTTP 响应码，`model_http_body` 从读取正文到读完为止。插件桥接耗时包含 App 处理，发送前等待单独记录。App 日志仅保留本进程最近的记录。

App 采用**固定单账号配对**（`paired_login_wxid`）：空库首次收到有效 `host.login_wxid` 时自动绑定；若存在历史数据但尚未配对则返回 `skip/account_unpaired`（`LEGACY_UNBOUND`）；缺账号返回 `account_missing`、切换账号返回 `account_mismatch`、低于已记录代次的 `host.login_generation` 返回 `stale_login_generation`。插件侧在入队、语音转码、桥接请求和分段发送之间复核当前登录账号与代次，切号即中止旧任务。

### 3.1 图片 / 表情包消息（Phase B 起；Phase C1 补表情包语义；可选字段，向后兼容；Phase C4.1/C4.3 无协议变化）

插件 **v1.1.x** 起，图片与表情包也会作为事件上报；图片消息如拿到本地已解密的缩略图字节，会附带 Base64。**插件 v1.2.3（Phase C1）** 起，表情包消息额外从原始 XML 提取表情 `md5` 与可直接下载的 `cdnurl`，复用同一组可选字段上报，使 App 能下载表情图片并交给视觉模型识别图案含义。**Phase C3 未新增事件字段**：C3 的媒体是反方向 `reply.media`（见 §3.2），事件字段与 C1 相同。

`message` 增加以下**全部可选**的字段（缺失/空白时 App 按 null 处理）：

| 字段 | 类型 / 上限 | 说明 |
|---|---|---|
| `msg_type` | string | `text`（默认，缺省视为文本）/ `image` / `emoji` / `voice`（语音 ASR，2026-11-29）；未知值 App 一律按 `text` 处理 |
| `image_md5` | string ≤128 | **随 `msg_type` 含义不同**：图片消息 = 微信图片文件 MD5；表情包消息 = 表情资源 md5（32 位 hex）。取不到则为空 |
| `image_url` | string ≤4096 | **随 `msg_type` 含义不同，务必区分**：<br>① 图片消息（image）：微信 CDN **key**（`getBigImgUrl()` 优先、`getMidImgUrl()` 兜底，形如 `305f0201...`），**不是 http URL，App 永不下载**，仅解析保存备用；<br>② 表情包消息（emoji）：从原始 XML 提取并清洗后的 `cdnurl`——**http 明文直链**（形如 `http://vweixinf.tc.qq.com/...&m=<md5>&filekey=...`），免鉴权可直接下载，返回明文 PNG/JPEG/GIF，App 按 SSRF 白名单下载 |
| `image_key` | string ≤128 | 微信图片 AES key（`ImageMsg.getKey()`，32 位 hex），仅图片消息有；本阶段 App 只解析保存，未用于解密 |
| `image_b64` | string ≤1,600,000 字符 | 微信本地**已解密的缩略图**字节的 Base64（无换行），仅图片消息（B1）；插件在 worker 线程内直接读微信进程私有目录，**不联网、不调用 WA `downloadImg`**。表情包消息当前不从本地加密 emoji 缓存取字节，一般**不带**该字段。找不到/读取失败/文件 >900KB/魔数不合法时不带 |
| `image_mime` | string | `image_b64` 的 MIME 提示（插件当前固定上报 `image/jpeg`；App 落盘扩展名以解码后的字节魔数为准） |
| `voice_b64` | string ≤1,600,000 字符 | 语音 MP3 的 Base64。插件 1.4.6 起，必须从宿主消息的 `getImgPath()` 取得语音标识，按其精确定位当前账号的 `voice2/<MD5(id)前2位>/<接下来2位>/msg_<id>.amr`，再调用 WA `silkToMp3`。XML 如有 `bufid`，它必须与规范化后的宿主标识一致。宿主标识缺失、无效或冲突、文件归属不唯一、转码期间切换账号、源文件超过 2,000,000 字节、转码产物超过 1,200,000 字节或附带音频使事件超限时，保留 `[语音]` 占位及可用时长。 |
| `voice_ms` | long | 语音时长毫秒（`voicemsg` XML 的 `voicelength`，1..600,000；非法/超上限 App 侧归零） |
| `media_path` | string | **App 侧产物，插件不上报**：App 解析/下载并写入自身私有缓存后，在内部 `ChatEvent.mediaPath` 中记录的本地绝对路径。接收端忽略事件携带的该字段，视觉、ASR 和重发只读取 App 私有媒体目录 |

语音与图片、表情包一样走媒体触发规则。插件随 `msg_type=voice` 发送 `[语音]`，仅在精确定位并成功转码后附带 `voice_b64`。App 只在已启用 ASR、同意转写上传且服务配置完整时调用 ASR，成功的转写只供当前消息使用。缺音频、ASR 关闭或转写失败时保留 `[语音]`，通过触发规则的事件仍可收到文字回复。文件和视频不触发自动回复。

图片事件示例（插件侧，不含 `media_path`）：

```json
{
  "message": {
    "msg_id": 8892,
    "talker": "wxid_friend",
    "sender": "wxid_friend",
    "sender_name": "张三",
    "is_group": false,
    "is_at_me": false,
    "text": "[图片]",
    "msg_type": "image",
    "image_md5": "f62beb4ca19a5f9ed696592951707aa5",
    "image_url": "305f0201...（新版 CDN key，非 http URL）",
    "image_key": "<32 位十六进制 AES key>",
    "image_b64": "<缩略图 JPEG 的 Base64，约 10KB 量级>",
    "image_mime": "image/jpeg",
    "create_time": 1763900000000
  }
}
```

App 内部 `media_path` 示例（只在 App 进程/日志里出现，插件不产生）：

```text
/data/user/0/com.wechatai.app/cache/media/img_f62beb4ca19a5f9ed696592951707aa5.jpg
```

#### 表情包语义（Phase C1）

插件在 emoji 消息时只解析 XML 字符串（`md5`/`cdnurl`），不读本地加密缓存、不联网、不下载；App 侧按下面的下载语义决定是否真正取图：

- **仅 `msg_type=emoji` 允许 App 按 `image_url` 下载**；`msg_type=image` 的 `image_url` 是 CDN key，**永远不下载**。
- 表情包 `image_url` 在插件侧已清洗：`*#*` → `:`、`&amp;` → `&`，属性解析容忍 `name = "value"` 两侧空格；仅接受 `http(s)://` 且长度 12~4000。
- App 下载仅允许腾讯系域名（SSRF 白名单，见下方处理规则）；**插件本身不下载、不联网、不调用 WA `downloadImg`**。
- 表情包事件诊断日志（插件）：`[EMOJI] rawLen=... md5=... urlLen=... urlHost=...`，只打印 host 与长度，**不打印完整 URL（含 filekey）**。
- 表情包是否真正"被看到"取决于 App 下载与视觉配置；失败一律回落占位，不伪造内容。

表情包事件示例（Phase C1，插件侧；注意 `image_url` 是 http 直链、无 `image_key`/`image_b64`）：

```json
{
  "message": {
    "msg_id": 8894,
    "talker": "wxid_friend",
    "sender": "wxid_friend",
    "sender_name": "张三",
    "is_group": false,
    "is_at_me": false,
    "text": "[表情包]",
    "msg_type": "emoji",
    "image_md5": "78c34c56324a85f32a983c9a3a12074b",
    "image_url": "http://vweixinf.tc.qq.com/110/20401/stodownload?m=78c34c56324a85f32a983c9a3a12074b&filekey=<filekey>",
    "create_time": 1763900180000
  }
}
```

App 侧处理规则（B1 + C1）：

- 解析可选字段：空串 → null；`image_b64` 超过 **1,600,000 字符**丢弃、`image_url` 超过 **4096** 丢弃、`image_md5`/`image_key` 超过 **128** 丢弃。
- **图片消息（image）**：只接受 `image_b64` → Base64 解码 → 魔数校验（JPEG/PNG/GIF/WEBP，其他丢弃）→ 解码后超过 **1,200,000 字节**丢弃 → 原子写 `<cacheDir>/media/own_<会话标识>_<内容SHA-256>.<ext>`（先写 `.part` 再 rename）→ trim（最多 40 个文件且总量 ≤32MB）→ 写入 `ChatEvent.mediaPath`。**`image_url` 是 CDN key，绝不 HTTP 下载。**
- **表情包消息（emoji）**：优先 `image_b64`（若有）；没有则校验 `image_url` 通过 **SSRF 白名单**后下载，再走与图片相同的 `storeBytes` 落盘（魔数校验、原子写、trim）：
  - 仅 `http`/`https`；URL ≤ **4096**；host 必须以下列腾讯后缀之一结尾（含前导点）：`.qq.com` / `.qpic.cn` / `.weixin.qq.com` / `.wechat.com` / `.gtimg.cn` / `.tencent.com`；拒绝 `localhost`、IP 字面量（IPv4/IPv6）、`file://` 等其他协议与白名单外域名；
  - 下载由 `HttpMediaFetcher` 调用 `CdnHttp`。建连和读超时上限分别为 4 秒和 6 秒，DNS、建连、读取与重定向共享 10 秒总预算。正文超过 **1,200,000 字节**即放弃。重定向最多手动跟随一次，每一跳重新校验域名与 DNS 地址，最终只接受 2xx。HTTPS 校验原主机名。见 [安全说明 §7](05-tools-security.md#7-数据与隐私)。
  - 任一失败（非法 URL/非 2xx/超时/超限/非图片/落盘失败）返回 `mediaPath=null`，记 WARN `表情包缓存失败（回落占位）`；成功日志记录缓存大小和扩展名。
- 字段缺失时静默回落；带媒体载荷但解码/校验/下载/落盘失败时保持 `mediaPath=null` 并记 WARN 日志。图片与表情包失败都回落 Phase A 占位提示词，不阻塞、不崩溃。
- 媒体**字节不落库**、**元信息落库（DB v2）**：messages 表存 `msg_type`/`media_path`/`media_md5`（C4.2），图片/表情**字节**仍只在私有 `cache/media/`；历史图片/表情包消息的 `text` 仍为占位文本，但带上 `media_path` 的消息可按需重识别（C4.4 debug 接口）。
- `history` 中的图片/表情同样归一化为 `[图片]`/`[表情包]`，不会出现微信原始 XML；语音/文件等历史直接跳过。
- **视觉**：图片与表情包都可在 App 视觉配置（`VisionConfig.enabled && consent && provider.isConfigured()`，双开关）下识别；识别结果注入系统提示词，并同时附在当前消息文本（`[图片]（图片内容：…）` / `[表情包]（图片内容：…）`），避免历史占位干扰。插件不调用视觉 API、不上传任何图片。
- 触发规则与 Phase A 相同：私聊按触发规则、群聊仅 @我；`/ai` 命令只对文本生效。

规则与兼容性：

- `text` 仍是必填字段：图片固定为 `[图片]`、表情包固定为 `[表情包]`，App 把它当作普通消息文本走完整链路（L0/记忆/人格/提示词）。
- **表情包语义**：C1 只从原始 XML 取 `md5`/`cdnurl` 字符串，不读取表情画面本体（本地 emoji 缓存是加密的，本阶段未使用）；是否"看到"图案取决于 App 下载与视觉配置，失败回落占位、不伪造内容。
- 不下载原图：插件不调用 WA `downloadImg`（BeanShell 多线程下会阻塞/死锁，Phase A 已实测）；图片消息的 `image_url`/`image_key` 仅字符串备用；表情包的 `cdnurl` 由 App 下载（仅白名单腾讯域名，见上）。
- `protocol` 仍为 **1**；后续只做向后兼容的字段扩展。

兼容矩阵：

| 组合 | 行为 |
|---|---|
| 新 App（1.5.0）+ 旧插件（≤1.2.3） | 旧插件**忽略 `reply.media` 未知字段**：重发请求只发文字、不报错；事件方向按旧插件能力处理（≤1.1.2 不带 C1 表情字段、emoji 按 Phase A 占位） |
| 旧 App（≤1.2.0）+ 新插件（1.3.2） | 旧 App 不产生 `reply.media`，插件只发文字；事件方向按旧 App 能力解析，不会误用 |
| 新 App + 新插件（表情包下载成功且视觉已配置） | App 下载 → 私有缓存 → 视觉识别图案含义 → 描述注入系统提示词与当前消息文本 → 主模型自然回应 |
| 新 App + 新插件（表情包无 url/下载失败/白名单拒绝/视觉未配置或失败） | App 记 WARN 并保持 `mediaPath=null`，回落 Phase A 占位提示词，不阻塞回复 |
| 新 App + 新插件（图片缓存成功） | 沿用 Phase B：视觉已配置 → 先视觉识别、再把描述注入主模型提示词；视觉未配置/失败 → 占位提示词 |
| 新 App + 新插件（重发媒体） | App 输出 `reply.media` → 插件写 `wcai_send_<md5>.<ext>` → 调用 WA `sendImage`；文字先发、300ms 后发媒体；一次最多 1 张 |
| 新 App + 新插件（重发失败/超限/文件缺失） | App 侧文件缺失或超 500KB 时不带 media（文字照发）；插件 b64/字节超限、写文件或 `sendImage` 失败只记日志，**不重试、不影响文字** |
| 任意版本 + `protocol != 1` | 拒绝（400 `bad_request`），协议只做同版本向后兼容 |

成功响应：

```json
{
  "ok": true,
  "request_id": "req-...",
  "action": "reply",
  "reply": {
    "text": "在的，周末有空。想吃哪家？",
    "parts": ["在的，周末有空。", "想吃哪家？"],
    "delay_ms": 1200
  },
  "engine": {
    "provider": "deepseek",
    "model": "deepseek-chat",
    "latency_ms": 3210,
    "tool_calls": [{"tool": "memory_search", "ok": true}]
  }
}
```

Phase C3 起，`action=reply` 的 `reply` 对象可带**可选的 `media` 数组**（最多 1 项；无媒体时不输出该字段，旧插件忽略）。字段定义、触发条件与兼容性见 §3.2。

跳过响应（不回复）：

```json
{"ok": true, "action": "skip", "reason": "quiet_hours"}
```

错误响应（HTTP 4xx/5xx 或 200 + action=error）：

```json
{"ok": false, "action": "error", "code": "llm_not_configured", "message": "请先在 App 中配置大模型"}
```

插件行为：
- `action=reply`：按 `delay_ms` 延迟后依次发送 `parts`（若 parts 为空则发 `text`）。每部分之间间隔 400~900ms。
- `action=reply` 且 `reply.media` 非空（Phase C3）：先发完文字，再间隔 300ms 发送第 1 项媒体（定义见 §3.2）；b64 > 900,000 字符或解码后 > 700,000 字节跳过；写入/`sendImage` 失败只记插件日志，**不重试、不影响已发送文字**。
- `action=skip`：不发送。
- `action=error`/`ok=false`：记录插件日志；首次错误可 `notify` 提醒；若配置了 `error_reply` 且开启则发送兜底文案。
- 任何情况下都不得因为桥接异常而阻塞微信 UI。

### 3.2 回复媒体 reply.media（Phase C3，App → 插件，可选）

Phase C3 起，App 在 `action=reply` 的 `reply` 对象里可带**可选数组 `media`**（目前最多 **1 项**），用于「AI 主动重发本会话最近一次缓存的图片/表情包」。**无媒体时不输出该字段**；旧插件忽略它，文本链路不受影响。

字段：

| 字段 | 类型 / 上限 | 说明 |
|---|---|---|
| `kind` | string | `image` / `emoji`，标识重发的是图片还是表情包 |
| `mime` | string | `image/jpeg` / `image/png` / `image/gif` / `image/webp`；App 按缓存文件扩展名推断（扩展名来自字节魔数嗅探） |
| `md5` | string | 来源媒体 MD5；取不到时 App 用缓存文件名兜底（此时可能不是 32 位 hex）；插件只用于生成文件名/日志，不做校验 |
| `b64` | string | 媒体文件字节的标准 Base64（无换行）。App 只重发归属当前账号与会话的本地缓存文件（`ownerWxid` 校验 + `MediaOwner.scoped`，源文件 **≤500KB**）；插件侧硬上限 **b64 ≤900,000 字符且解码后 ≤700,000 字节**（按标准 Base64 编码，900,000 字符内最多解出 675,000 字节，700,000 字节上限作为深层防御），超限跳过 |

C3 由模型输出标记 + App 意图兜底共同触发：

1. **提示词与模型标记**：当该会话存在最近已缓存媒体（`PromptContext.hasCachedMedia=true`）时，App 系统提示词新增「## 重发媒体（可选；用户明确要求时必须执行）」段，要求模型在用户明确要求「再发一遍/重发刚才那张图或表情」时，于 reply JSON 输出 `"resend_last_media": true`，并明确「只在文字里答应而不加该字段，系统不会发图」。该标记只是 App 内部协议，**不传给插件**。
2. **App 附加媒体**：`ToolProtocol` 解析 reply 的 `resend_last_media`；命中且缓存文件有效（`isFile`、`0 < size ≤ 500KB`）时，App 重新读取该文件并 Base64 编码为 `reply.media`（最多 1 项）。文件缺失/为空/超限/读取异常时**不带 media、文字照发**，App 日志记 `重发媒体失败或缺失（忽略）`。
3. **意图兜底**：模型未输出标记、但用户文本含「再发 / 重发 / 复读 / 再来一次 / 再来一张」时，App 也自动附加最近媒体，日志 `命中重发意图（模型未加标记，兜底附加媒体）`，避免「只说不做」。该兜底是关键词匹配，属可接受取舍（见 `docs/07-limitations.md` §4.3）。
4. **插件发送**：插件（v1.3.2 引入）解析 `reply.media`，先按 `parts`/`text` 发送文字，再间隔 **300ms** 将第 1 项 media 的 `b64` 解码写入插件 `cacheDir/wcai_send_<md5>.<ext>`，调用 WA `sendImage(talker, path)` 发出；日志 `已重发媒体: wcai_send_….png · N B · kind=emoji`。b64/字节超限、解码失败、写文件失败、`sendImage` 异常都**只记日志，不重试、不影响已发送文字**。1.3.3 起对 md5 文件名做清洗（P3-1）、1.3.4 起发送前清理过期 `wcai_send_*`（P3-2，保留 24h/至多 20 个）。
5. **大响应读取修复**：插件 v1.3.2 同时修复 `Http.java` 的 HTTP 响应读取——原实现逐字符解释执行，遇到约 188KB 的含媒体响应会卡死 worker（真实微信侧表现为完全不回复）；改为**分块字节读取（局部 `byte[16KB]`）+ 一次性 UTF-8 解码**后，188,439 字节响应约 90ms 读完，4MB 上限不变。该修复对今后所有大响应生效。

带重发媒体的成功响应示例（与上面成功响应同结构，仅 `reply` 多一个 `media`）：

```json
{
  "ok": true,
  "request_id": "req-...",
  "action": "reply",
  "reply": {
    "text": "好，再发一次～",
    "parts": ["好，再发一次～"],
    "delay_ms": 900,
    "media": [
      {
        "kind": "emoji",
        "mime": "image/png",
        "md5": "78c34c56324a85f32a983c9a3a12074b",
        "b64": "<PNG 字节的 Base64，约 138KB 原始字节>"
      }
    ]
  },
  "engine": {"provider": "deepseek", "model": "deepseek-flash", "latency_ms": 1484}
}
```

兼容性：

- **旧插件（≤1.2.3）忽略 `reply.media` 未知字段**：只发文字，用户收不到重发媒体，但不报错、不影响回复。
- **新插件 + 旧 App（≤1.2.0）**：旧 App 不会输出 `reply.media`，插件只发文字，行为与旧版一致。
- 一次回复插件最多发 **1 张**；App 侧只重发**本会话最近一次**缓存的媒体，缓存被 trim 或系统清理后回落到纯文字。
- 插件发送失败只记日志，**不重试、不影响文字回复**；插件 trace（`wcai_trace_enabled=true`，默认关闭）会记录 `resp media n=…`、`media decoded len=…`、`media file=…`、`media sendImage ok` 等诊断行（开启会增加 sdcard I/O）。

## 4. POST /v1/heartbeat（可选）

插件通常约每 10 分钟上报心跳，加载或同步配置时也可上报。休眠可能延迟上报。插件 1.4.8 的请求示例如下。

> App 1.8.2 新增心跳响应字段 `contacts_generation`，供插件 1.4.8 校验通讯录首批。

```json
{"login_wxid":"wxid_example","plugin_version":"1.4.8","host_ver":"8.0.65","last_event_at":0,"muted_count":0}
```

- 请求体为 JSON 对象。`login_wxid`、`plugin_version`、`host_ver` 如提供须为字符串，至少一个非空白。未登录时可上报版本。`protocol` 如提供须为整数 1，`last_event_at`、`muted_count` 如提供须为数值。
- 通过鉴权后，有效心跳返回 200 并更新最近通信与心跳。无效心跳返回 400（`bad_request`），不更新状态。
- `GET /v1/ping` 的 `stats.plugin_last_seen_at` 和 `GET /v1/debug/state` 的 `state.plugin_last_seen` 仍表示当前 App 进程最后收到有效心跳的时间（毫秒，未收到为 0）。收到消息、同步通讯录均不改写这两个字段。
- App 另外记录通过鉴权且解析成功的 `POST /v1/event` 和成功入库的 `POST /v1/contacts`。消息即使因暂停等原因跳过回复，也说明插件已通信。ping、配置读取、调试请求、单独的唤醒广播及鉴权或解析失败均不刷新最近通信。见[在线状态说明](03-installation.md#23-查看插件在线状态)。

### 手动同步（插件 1.4.9 起）

分身 App 的「记忆 → 联系人 → 从当前通讯录同步」创建一次性请求，限当前登录账号。插件沿用单 worker，每分钟检查一次，向本机回环地址发送 `POST /v1/contacts/request`，携带 `login_wxid` 和 `enabled`，沿用桥接鉴权。检查不唤醒 App。无请求时不读取好友。账号匹配且已启用时返回一次性 `manual_id` 和 `contacts_generation`，允许跳过自动同步的间隔和退避。

手动批次向 `/v1/contacts` 携带相同的 `manual_id` 和代次，受固定账号配对（`paired_login_wxid`）保护，按顺序暂存，末批收齐后在单个事务替换通讯录。最多 12000 条，沿用下述限流。失败时插件向请求接口回报 `failed_id`。清除数据、切号或 150 秒超时会取消请求。联系人档案、记忆和特殊关系配置独立保留。

### 4.1 POST /v1/contacts（可选）

插件 1.4.7 起可向 `127.0.0.1` 上报当前登录账号的微信好友通讯录。该路由采用与 `/v1/event` 相同的令牌准入和请求读取规则，请求体上限为 2 MiB。通讯录使用独立的单线程执行池，最多排队 2 批，队列满返回 HTTP 503。批次串行落库，限频为每分钟 60 批，单批客户端总期限为 8 秒。

自动同步由插件单 worker 在收到成功心跳响应后发起。加载后首次符合条件的心跳同步全量，同一账号成功后间隔 24 小时。停用、登出、关闭本地开关 `wcai_contacts_sync_enabled` 或心跳失败时跳过。只有整轮成功才更新 `wcai_contacts_synced_at`。

| 上传结果 | 后续处理 |
|---|---|
| 401、404 | 依次等待 1、6、24 小时，最长 24 小时 |
| 429、5xx、超时、好友读取失败等 | 依次等待 20、40、60 分钟，最长 60 分钟 |
| 409 | 结束本轮，下一次成功心跳从首批重试 |

退避期间仍上报心跳，但不重复读好友或记录同步失败。到期后在下一次符合条件的心跳尝试。切换错误类别时重新计算阶梯，切换账号、整轮成功或插件重载后重置退避。

| 请求字段 | 类型 | 规则 |
|---|---|---|
| `protocol` | 整数 | 必填，值为 `1`。 |
| `login_wxid` | 字符串 | 必填且非空白，最多 128 个字符，超长截断。 |
| `plugin_version` | 字符串 | 可选，插件版本。 |
| `complete` | 布尔值 | 必填。值为 `true` 且 `offset=0` 时开启新快照。 |
| `offset` | 整数 | 必填，从 0 开始的批次偏移。 |
| `sync_generation` | 整数 | 可选，有符号 64 位整数。首批携带本次心跳返回的 `contacts_generation`，后续批次携带本轮首批返回的 `generation`。 |
| `total` | 整数 | 必填，本轮联系人总数。须大于等于 `offset + contacts.length`。 |
| `contacts` | 数组 | 必填，每批 0 至 200 条。空数组可用于提交空快照。 |
| `contacts[].wxid` | 字符串 | 必填且非空白，最多 128 个字符，超长截断。 |
| `contacts[].nickname` | 字符串 | 可选，缺省为空串，最多 256 个字符，超长截断。 |
| `contacts[].remark` | 字符串 | 可选，缺省为空串，最多 256 个字符，超长截断。 |

自动同步时，只有 `offset=0` 能建立本轮账号归属。完整首批在一个事务内替换旧快照，包括空快照。`complete=false` 的首批只清理其他账号的数据，再按 `wxid` 更新。后续批次须与当前进程已接受的首批同账号。各批独立提交，后续失败保留已提交的数据。通讯录与互动档案分表保存。

成功返回 HTTP 200 和 `{"ok":true,"accepted":N,"total_stored":M}`，首批附带新 `generation`。单批按截断后的 `wxid` 去重，重复项保留最后一条。`accepted` 与调试状态 `last_batch_accepted` 都按本批唯一 ID 数计，`total_stored` 是全表行数。批大小和偏移仍按原始数组校验。

App 进程启动时随机初始化 64 位代次，每次接受首批或清理全部数据、单联系人数据后递增。任一批次显式提交的代次过期、后续批次无对应首批或账号不符时，返回 HTTP 409 和 `{"ok":false,"error":"stale_generation"}`，不写库。清理后下一次新同步仍会恢复通讯录。

**兼容边界**　旧插件可省略代次，迟到的无代次首批或同账号尾批仍可能写入。旧 App 心跳未提供代次时，新插件首批省略该字段，后续批次沿用首批响应中可用的代次。首批保护需要两端都更新。

令牌无效返回 HTTP 401，协议版本错误、字段格式错误或超过 200 条返回 HTTP 400，超过批次限频返回 HTTP 429。Debug 构建的 `GET /v1/debug/state` 增加 `contacts_sync`，字段为 `last_sync_at`（毫秒）、`owner_wxid`、`stored`（当前通讯录行数）和 `last_batch_accepted`。最后一次同步的元数据为进程内状态。

| App | 插件 | 行为 |
|---|---|---|
| 支持通讯录 | 1.4.7 起 | 每次插件加载后首次心跳全量，同一账号运行期内每 24 小时一次。 |
| 旧 App | 1.4.7 起 | 收到 HTTP 404 或 401 时停止本轮通讯录上传并退避，消息继续按 v1 处理。 |
| 支持通讯录 | 旧插件 | 继续接受 v1 消息和心跳，联系人列表仍显示已有互动档案。 |

## 5. 错误码

| code | 含义 |
|---|---|
| `bad_request` | JSON/字段不合法 |
| `unauthorized` | 令牌错误 |
| `paused` | 用户暂停 |
| `rate_limited` | 服务端限频 |
| `llm_not_configured` | 未配置模型 |
| `llm_error` | 上游 LLM 错误 |
| `timeout` | LLM 超时 |
| `internal_error` | 其他异常 |

## 6. 兼容性

- `protocol` 字段必须为 1；后续协议只做向后兼容的字段扩展。
- 插件忽略未知字段；App 对缺失的可选字段给默认值。
- Phase B 只新增可选字段，未改变既有字段含义；Phase C1 对表情包复用 `image_md5`/`image_url`（旧 App 会忽略 emoji 事件里的这两个字段，不会误用）；Phase C3 只新增 App→插件的可选 `reply.media` 与模型侧内部标记 `resend_last_media`（不进插件协议）。均为向后兼容扩展，旧 App/旧插件组合见 §3.1 / §3.2 兼容性。
