# 桥接协议 v1（App ⇄ WAuxiliary 插件）

- 监听：`127.0.0.1:<port>`，默认端口 **18765**（App 设置可改）
- 编码：UTF-8 JSON
- 鉴权：请求头 `X-WCAI-Token: <token>`（App 首次启动生成；可在设置中关闭鉴权）
- 超时：插件连接 5s、读 180s（LLM 可能慢）；App 侧 LLM 超时默认 60s
- 重试：插件失败不重试发送，只记录；对于 `/v1/ping` 可重试 2 次

## 1. GET /v1/ping

响应：

```json
{
  "ok": true,
  "name": "WeChatAI",
  "version": "1.0.1",
  "protocol": 1,
  "engine": "ready",
  "paused": false,
  "token_required": true,
  "server_time": 1763900000000,
  "stats": {"replies_today": 12, "memories": 240, "last_event_at": 1763899999000}
}
```

`engine`: `ready` | `paused`（用户暂停自动回复）| `error`（LLM 未配置等）。
插件用它做"测试连接"和状态展示。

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

## 3. POST /v1/event （核心）

请求：

```json
{
  "protocol": 1,
  "event_id": "evt-1763900000123-8891",
  "plugin_version": "1.0.8",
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

### 3.1 图片 / 表情包消息（可选字段，向后兼容）

插件 **v1.0.8** 起，图片与表情包也会作为事件上报。`message` 增加两个**可选**字段（Phase A 当前只发送 `msg_type`，`media_path` 暂不产生，见下）：

| 字段 | 类型 | 说明 |
|---|---|---|
| `msg_type` | string | `text`（默认，缺省视为文本）| `image` | `emoji`；未知值 App 一律按 `text` 处理 |
| `media_path` | string | 预留给以后的图片传输（Phase B）；**Phase A 插件不下载图片，因此暂不会出现该字段**，App 解析为可选 |

图片消息示例：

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
    "media_path": "/data/user/0/com.tencent.mm/cache/wcai_img_<md5>.jpg",
    "create_time": 1763900000000
  }
}
```

规则与兼容性：

- `text` 仍是必填字段：图片固定为 `[图片]`、表情包固定为 `[表情包]`，App 把它当作普通消息文本走完整链路（L0/记忆/人格/提示词）。
- 表情包没有可读取画面内容的接口，事件里**只有占位标记**，不伪造内容。
- **Phase A 不下载图片**：WA 的 `downloadImg` 在 BeanShell 多线程环境下会永久阻塞（后台线程会卡在解释器锁上，worker 被拖死，甚至触发 ANR），因此 v1.0.8 只上报类型/占位；Phase B 将改用「插件上报 md5/bigImgUrl/key 字符串 → App 侧下载 + AES 解密」等不经过 WA 下载 API 的方案。
- `history` 中的图片/表情包同样归一化为 `[图片]` / `[表情包]`，不会出现微信原始 XML；语音/文件等历史直接跳过。
- 旧 App 会忽略 `msg_type`/`media_path`，且占位文本天然满足 `text required` 校验；旧插件不带 `msg_type` 时新 App 按 `text` 处理；`protocol` 仍为 **1**。
- Phase A 不传图片二进制、不做多模态；Phase B（视觉模型）再扩展 `LlmMessage` 与 `ProviderConfig`。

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

插件每 10 分钟上报一次：`{"login_wxid":"...","plugin_version":"1.0.8","host_ver":"8.0.71","last_event_at":...}`，用于 App 展示"插件在线"。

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
