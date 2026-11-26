# 桥接协议 v1（App ⇄ WAuxiliary 插件）

- 监听：`127.0.0.1:<port>`，默认端口 **18765**（App 设置可改）
- 编码：UTF-8 JSON
- 鉴权：请求头 `X-WCAI-Token: <token>`（App 首次启动生成；可在设置中关闭鉴权）
- 超时：插件连接 5s、读 180s（LLM 可能慢）；App 侧 LLM 超时默认 60s
- 重试：插件失败不重试发送，只记录；对于 `/v1/ping` 可重试 2 次
- 版本：协议 **v1**；当前交付 App **1.2.0**（versionCode 5，debug）/ 插件 **1.2.3**。Phase B 的图片字段与 Phase C1 的表情包语义字段全部可选，`protocol` 仍为 **1**，新旧 App/插件可互相兼容（兼容矩阵见 §3.1）。

## 1. GET /v1/ping

响应：

```json
{
  "ok": true,
  "name": "WeChatAI",
  "version": "1.2.0",
  "protocol": 1,
  "engine": "ready",
  "paused": false,
  "token_required": true,
  "server_time": 1763900000000,
  "stats": {"replies_today": 12, "memories": 240, "last_event_at": 1763899999000}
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
- Phase B/C1 未新增插件 config 键；视觉模型配置只存在于 App 设置，插件不感知（表情包字段随事件上报，不走 config）。

## 3. POST /v1/event （核心）

请求：

```json
{
  "protocol": 1,
  "event_id": "evt-1763900000123-8891",
  "plugin_version": "1.2.3",
  "host": {
    "ver_name": "8.0.71",
    "ver_code": 3080,
    "login_wxid": "wxid_me",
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

### 3.1 图片 / 表情包消息（Phase B 起；Phase C1 补表情包语义；可选字段，向后兼容）

插件 **v1.1.x** 起，图片与表情包也会作为事件上报；图片消息如拿到本地已解密的缩略图字节，会附带 Base64。**插件 v1.2.3（Phase C1）** 起，表情包消息额外从原始 XML 提取表情 `md5` 与可直接下载的 `cdnurl`，复用同一组可选字段上报，使 App 能下载表情图片并交给视觉模型识别图案含义。

`message` 增加以下**全部可选**的字段（缺失/空白时 App 按 null 处理）：

| 字段 | 类型 / 上限 | 说明 |
|---|---|---|
| `msg_type` | string | `text`（默认，缺省视为文本）/ `image` / `emoji`；未知值 App 一律按 `text` 处理 |
| `image_md5` | string ≤128 | **随 `msg_type` 含义不同**：图片消息 = 微信图片文件 MD5；表情包消息 = 表情资源 md5（32 位 hex）。取不到则为空 |
| `image_url` | string ≤4096 | **随 `msg_type` 含义不同，务必区分**：<br>① 图片消息（image）：微信 CDN **key**（`getBigImgUrl()` 优先、`getMidImgUrl()` 兜底，形如 `305f0201...`），**不是 http URL，App 永不下载**，仅解析保存备用；<br>② 表情包消息（emoji）：从原始 XML 提取并清洗后的 `cdnurl`——**http 明文直链**（形如 `http://vweixinf.tc.qq.com/...&m=<md5>&filekey=...`），免鉴权可直接下载，返回明文 PNG/JPEG/GIF，App 按 SSRF 白名单下载 |
| `image_key` | string ≤128 | 微信图片 AES key（`ImageMsg.getKey()`，32 位 hex），仅图片消息有；本阶段 App 只解析保存，未用于解密 |
| `image_b64` | string ≤1,600,000 字符 | 微信本地**已解密的缩略图**字节的 Base64（无换行），仅图片消息（B1）；插件在 worker 线程内直接读微信进程私有目录，**不联网、不调用 WA `downloadImg`**。表情包消息当前不从本地加密 emoji 缓存取字节，一般**不带**该字段。找不到/读取失败/文件 >900KB/魔数不合法时不带 |
| `image_mime` | string | `image_b64` 的 MIME 提示（插件当前固定上报 `image/jpeg`；App 落盘扩展名以解码后的字节魔数为准） |
| `media_path` | string | **App 侧产物，插件不上报**：App 解析/下载并写入自身私有缓存后，在内部 `ChatEvent.mediaPath` 中记录的本地绝对路径。协议保留该字段仅为兼容旧版本解析 |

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
- **图片消息（image）**：只接受 `image_b64` → Base64 解码 → 魔数校验（JPEG/PNG/GIF/WEBP，其他丢弃）→ 解码后超过 **1,200,000 字节**丢弃 → 原子写 `<cacheDir>/media/img_<md5或eventId>.<ext>`（先写 `.part` 再 rename）→ trim（最多 40 个文件且总量 ≤32MB）→ 写入 `ChatEvent.mediaPath`。**`image_url` 是 CDN key，绝不 HTTP 下载。**
- **表情包消息（emoji）**：优先 `image_b64`（若有）；没有则校验 `image_url` 通过 **SSRF 白名单**后下载，再走与图片相同的 `storeBytes` 落盘（魔数校验、原子写、trim）：
  - 仅 `http`/`https`；URL ≤ **4096**；host 必须以下列腾讯后缀之一结尾（含前导点）：`.qq.com` / `.qpic.cn` / `.weixin.qq.com` / `.wechat.com` / `.gtimg.cn` / `.tencent.com`；拒绝 `localhost`、IP 字面量（IPv4/IPv6）、`file://` 等其他协议与白名单外域名；
  - `HttpURLConnection`：建连超时 **4s**、读超时 **6s**、跟随重定向、微信 UA、仅接受 **2xx**、分块读取超过 **1,200,000 字节**立即放弃；
  - 任一失败（非法 URL/非 2xx/超时/超限/非图片/落盘失败）返回 `mediaPath=null`，记 WARN `表情包缓存失败（回落占位）`；成功记 INFO `表情包缓存成功: <path> · <N>B · <ext>`。
- 字段缺失时静默回落；带媒体载荷但解码/校验/下载/落盘失败时保持 `mediaPath=null` 并记 WARN 日志。图片与表情包失败都回落 Phase A 占位提示词，不阻塞、不崩溃。
- 媒体**不落库**：DB 仍为 schema v1，媒体不进 SQLite；历史图片/表情包消息仍只有占位文本。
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
| 新 App（1.2.x）+ 旧插件（1.1.2/1.0.x） | 旧插件不带 C1 表情字段，emoji 按 Phase A 占位处理；图片链路照旧（新 App 仍接受 B1 的 `image_b64`） |
| 旧 App（1.1.x 及更早）+ 新插件（1.2.3） | 旧 App 忽略 emoji 的 `image_md5`/`image_url`（`image_url` 对旧 App 无意义，不会误下载）；`text` 占位仍满足必填校验，按占位链路回复 |
| 新 App + 新插件（表情包下载成功且视觉已配置） | App 下载 → 私有缓存 → 视觉识别图案含义 → 描述注入系统提示词与当前消息文本 → 主模型自然回应 |
| 新 App + 新插件（表情包无 url/下载失败/白名单拒绝/视觉未配置或失败） | App 记 WARN 并保持 `mediaPath=null`，回落 Phase A 占位提示词，不阻塞回复 |
| 新 App + 新插件（图片缓存成功） | 沿用 Phase B：视觉已配置 → 先视觉识别、再把描述注入主模型提示词；视觉未配置/失败 → 占位提示词 |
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
- `action=skip`：不发送。
- `action=error`/`ok=false`：记录插件日志；首次错误可 `notify` 提醒；若配置了 `error_reply` 且开启则发送兜底文案。
- 任何情况下都不得因为桥接异常而阻塞微信 UI。

## 4. POST /v1/heartbeat（可选）

插件每 10 分钟上报一次：`{"login_wxid":"...","plugin_version":"1.2.3","host_ver":"8.0.65","last_event_at":...}`，用于 App 展示"插件在线"。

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
- Phase B 只新增可选字段，未改变既有字段含义；Phase C1 对表情包复用 `image_md5`/`image_url`（旧 App 会忽略 emoji 事件里的这两个字段，不会误用），均为向后兼容扩展。旧 App/旧插件组合见 §3.1 兼容矩阵。
