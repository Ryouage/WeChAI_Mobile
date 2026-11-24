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
- LSPosed / WAuxiliary 需要 root 环境；微信版本适配以 WAuxiliary 说明为准。
- 一切数据都保存在本机，不会上传到除你配置的大模型接口以外的服务。
## 故障排查

- **微信 WAuxiliary 的「插件总开关」默认关闭**：必须到 微信→设置→WAuxiliary→插件→插件设置 打开，并单独启用 WeChatAI。
- **ColorOS/OnePlus 后台冻结**：系统设置→应用→WeChatAI→耗电管理→「完全允许后台行为」，否则 App 会被速冻导致桥接超时。
- **插件不回复**：查看 `plugin.log`（插件目录）与 App「运行日志」；确认桥接地址/令牌、App 后台服务、关键词触发规则。
