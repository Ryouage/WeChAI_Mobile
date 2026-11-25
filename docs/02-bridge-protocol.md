# 桥接协议 v1（App ⇄ WAuxiliary 插件）

- 监听：`127.0.0.1:<port>`，默认端口 **18765**（App 设置可改）
- 编码：UTF-8 JSON
- 鉴权：请求头 `X-WCAI-Token: <token>`（App 首次启动生成；可在设置中关闭鉴权）
- 超时：插件连接 5s、读 180s（LLM 可能慢）；App 侧 LLM 超时默认 60s
- 重试：插件失败不重试发送，只记录；对于 `/v1/ping` 可重试 2 次
- 版本：协议 **v1**；当前交付 App **1.1.1**（versionCode 4，debug）/ 插件 **1.1.2**。Phase B 新增的图片字段全部可选，`protocol` 仍为 **1**，新旧 App/插件可互相兼容（兼容矩阵见 §3.1）。

## 1. GET /v1/ping

响应：

```json
{
  "ok": true,
  "name": "WeChatAI",
  "version": "1.1.1",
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
- Phase B 未新增插件 config 键；视觉模型配置只存在于 App 设置，插件不感知。

## 3. POST /v1/event （核心）

请求：

```json
{
  "protocol": 1,
  "event_id": "evt-1763900000123-8891",
  "plugin_version": "1.1.2",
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

### 3.1 图片 / 表情包消息（Phase B，可选字段，向后兼容）

插件 **v1.1.x** 起，图片与表情包也会作为事件上报；如拿到图片字节，会附带 Base64 缩略图。`message` 增加以下**全部可选**的字段（缺失/空白时 App 按 null 处理）：

| 字段 | 类型 / 上限 | 说明 |
|---|---|---|
| `msg_type` | string | `text`（默认，缺省视为文本）/ `image` / `emoji`；未知值 App 一律按 `text` 处理 |
| `image_md5` | string ≤128 | 微信图片文件 MD5（32 位 hex）；取不到则为空 |
| `image_url` | string ≤4096 | 微信 CDN **key**：`getBigImgUrl()` 优先，空则 `getMidImgUrl()` 兜底。**注意这是新版 CDN key（形如 `305f0201...`），不是 http URL**，App 无法直接下载，本阶段只做解析保存备用 |
| `image_key` | string ≤128 | 微信图片 AES key（`ImageMsg.getKey()`，32 位 hex）。本阶段 App 只解析保存，未用于解密（无可用密文样本） |
| `image_b64` | string ≤1,600,000 字符 | 微信本地**已解密的缩略图**字节的 Base64（无换行）；插件在 worker 线程内直接读微信进程私有目录，**不联网、不调用 WA `downloadImg`**。找不到/读取失败/文件 >900KB/魔数不合法时**不带该字段** |
| `image_mime` | string | `image_b64` 的 MIME 提示（插件当前固定上报 `image/jpeg`；App 落盘扩展名以解码后的字节魔数为准） |
| `media_path` | string | **App 侧产物，插件不上报**：App 解析 `image_b64` 写入自身私有缓存后，在内部 `ChatEvent.mediaPath` 中记录的本地绝对路径。协议保留该字段仅为兼容旧版本解析 |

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

App 侧处理规则（B1）：

- 解析可选字段：空串 → null；`image_b64` 超过 **1,600,000 字符**丢弃、`image_url` 超过 **4096** 丢弃、`image_md5`/`image_key` 超过 **128** 丢弃。
- `image_b64` → Base64 解码 → 魔数校验（JPEG/PNG/GIF/WEBP，其他丢弃）→ 解码后超过 **1,200,000 字节**丢弃 → 原子写 `<cacheDir>/media/img_<md5或eventId>.<ext>`（先写 `.part` 再 rename）→ trim（最多 40 个文件且总量 ≤32MB）→ 写入 `ChatEvent.mediaPath`。
- 字段缺失时静默回落；带 `image_b64` 但解码/校验/落盘失败时保持 `mediaPath=null` 并记 WARN 日志。两种情况都回落 Phase A 占位提示词，不阻塞、不崩溃。
- 媒体**不落库**：DB 仍为 schema v1，媒体不进 SQLite；历史图片消息仍只有占位文本。
- 表情包不上报图片字段（WA 无读取表情画面的接口），只有 `msg_type=emoji` + 占位文本 `[表情包]`。
- `history` 中的图片/表情同样归一化为 `[图片]`/`[表情包]`，不会出现微信原始 XML；语音/文件等历史直接跳过。
- 图片是否交给视觉模型由 App 设置决定（`VisionConfig.enabled && consent && provider.isConfigured()`）；插件不调用视觉 API、不上传图片。
- 触发规则与 Phase A 相同：私聊按触发规则、群聊仅 @我；`/ai` 命令只对文本生效；表情包只是占位，不参与视觉。

规则与兼容性：

- `text` 仍是必填字段：图片固定为 `[图片]`、表情包固定为 `[表情包]`，App 把它当作普通消息文本走完整链路（L0/记忆/人格/提示词）。
- 表情包没有可读取画面内容的接口，事件里**只有占位标记**，不伪造内容。
- 不下载原图：插件不调用 WA `downloadImg`（BeanShell 多线程下会阻塞/死锁，Phase A 已实测）；`image_url`/`image_key` 仅字符串备用。
- `protocol` 仍为 **1**；后续只做向后兼容的字段扩展。

兼容矩阵：

| 组合 | 行为 |
|---|---|
| 新 App（1.1.x）+ 旧插件（1.0.x） | 旧插件不带图片字节，App 按 Phase A 占位提示词回复，不报错 |
| 旧 App（1.0.x）+ 新插件（1.1.2） | 旧 App 忽略未知的 `image_*` 字段；`text` 占位仍满足必填校验，按占位链路回复 |
| 新 App + 新插件（图片缓存成功） | 视觉已配置 → 先视觉识别、再把描述注入主模型提示词；视觉未配置/失败 → 占位提示词 |
| 新 App + 新插件（缓存失败） | App 记 WARN 并保持 `mediaPath=null`，回落占位，不阻塞回复 |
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

插件每 10 分钟上报一次：`{"login_wxid":"...","plugin_version":"1.1.2","host_ver":"8.0.71","last_event_at":...}`，用于 App 展示"插件在线"。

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
- Phase B 只新增可选字段，未改变既有字段含义；旧 App/旧插件组合见 §3.1 兼容矩阵。
