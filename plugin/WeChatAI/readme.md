# WeChatAI 微信智能体（WAuxiliary 插件）

把微信变成一个有分层记忆、有有限工具权限、人格会随聊天慢慢变化的私人 AI 智能体。

## 组成

- 本插件（运行在微信进程内）：接收消息、过滤触发条件、把消息与最近上下文发给 **WeChatAI App** 的本地桥接服务，再把回复发送到微信。
- WeChatAI App（同一台手机）：大模型接入、分层记忆、人格与关系演化、工具权限、配置与调试界面。

**没有 App 时插件不会自己回复消息**，请先安装并启动 App 的后台服务。

## 安装

1. 手机已 root 并启用 LSPosed，安装并启用 WAuxiliary（作用域：微信）。
2. 安装 WeChatAI App，打开「插件部署」页，授予文件访问权限后点「部署插件」。
   - 也可以手动把本目录复制到：`/storage/emulated/0/Android/media/com.tencent.mm/WAuxiliary/Plugin/WeChatAI`。
3. 微信 → 设置 → WAuxiliary → 插件管理，启用 WeChatAI。
4. 打开插件设置，确认桥接地址（默认 127.0.0.1:18765）与令牌和 App 一致，点「测试连接」。

## 命令

在微信里给自己或任意聊天发送（只有本人发送的命令生效）：

- `/ai` 帮助
- `/ai status` 运行状态
- `/ai on` / `/ai off` 开关自动回复
- `/ai test` 测试与 App 的连接
- `/ai sync` 从 App 同步触发规则
- `/ai mute` / `/ai unmute` 暂停/恢复当前会话
- `/ai clear` 清理插件本地缓存

## 注意

- 默认只回复私聊与 @我 的群消息；可在 App 中调整触发规则、黑白名单、静默时段与限频。
- v1.1.x（Phase B1）起支持**图片消息与表情包消息**：事件带占位文本「[图片] / [表情包]」与类型标记（`msg_type`）；**插件不调用 WA 的 `downloadImg`**（该 API 在 BeanShell 多线程环境会阻塞/死锁，真机实测会拖死消息队列），也不联网下载。插件改为在微信进程内读取**微信本地已解密的缩略图 JPEG**（`THUMBNAIL_DIRPATH://` 虚拟路径解析），以 `image_b64`（base64）+ `image_mime` 随事件上报，同时上报 `image_md5` / `image_url`（CDN key）/ `image_key` 供后续使用；App 写入私有缓存后即可把图片交给视觉模型（或降级为占位文本，不编造画面细节）。限制：①使用缩略图（约 120-180px），清晰度有限；②微信原图是私有 `wxgf`(HEVC) 格式，本阶段不解码；③需微信已缓存缩略图（聊天会话中收到时一般已有）。语音/文件消息本阶段只识别、不触发回复。
- LSPosed / WAuxiliary 需要 root 环境；微信版本适配以 WAuxiliary 说明为准。
- 一切数据都保存在本机，不会上传到除你配置的大模型接口以外的服务。
## 故障排查

- **微信 WAuxiliary 的「插件总开关」默认关闭**：必须到 微信→设置→WAuxiliary→插件→插件设置 打开，并单独启用 WeChatAI。
- **ColorOS/OnePlus 后台冻结**：系统设置→应用→WeChatAI→耗电管理→「完全允许后台行为」，否则 App 会被速冻导致桥接超时。
- **插件不回复**：查看 `plugin.log`（插件目录）与 App「运行日志」；确认桥接地址/令牌、App 后台服务、关键词触发规则。
- v1.2.x（Phase C1）起支持**表情包语义**：表情消息从原始 XML 提取 `md5` 与可直接下载的 `cdnurl`，随事件以 `image_md5` / `image_url` 上报（不下载、不调用 downloadImg）；App 下载后会交给视觉模型识别图案含义，再交主模型自然回应。
- v1.3.0（Phase C3）起支持**AI 主动重发媒体**：当用户明确要求「再发一遍/重发刚才那张图或表情」时，App 会在回复 JSON 的 `reply.media` 里带上最近一次缓存的媒体（base64），插件写入插件缓存目录后调用 WA `sendImage` 发出；单次最多 1 张、≤700KB，失败只记日志不影响文字回复。
