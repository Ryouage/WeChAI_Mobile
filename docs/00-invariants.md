# 静态工程红线与避坑清单（SSOT）

> 本文件汇总全仓库**长期不变**的硬约束、不可回退契约与已否决路线。
> 修改对应模块时按需查阅相关小节；动态进度与当前版本见 [HANDOVER_NEXT.md](../HANDOVER_NEXT.md)。

## 1. 插件侧（WAuxiliary / BeanShell）

- **单 worker 线程 + 容量 64 队列（`poll(60s)`）**：除 `Bridge.java` 发送唤醒广播时限时 ≤1.2s 的单次辅助线程（`wcaiWakeThread`）外，禁止新增脚本线程或定时器。配置刷新、心跳及通讯录同步均在同一 worker 中执行。
- **BeanShell 兼容性红线**：方法参数不能用 `final`；`byte[]` 只能作局部变量；不用 `java.nio.file.Paths.get`；涉及 `try` 内提前返回和 `finally` 时须经插件仿真验证清理与返回值（求值异常可能越过脚本内 catch）。
- **严禁调用 WA `downloadImg`（任何线程）**：真机与 BeanShell 多线程不兼容，会导致解释器死锁并拖死消息队列。
- **HTTP 响应分块读取不可回退**：`plugin/WeChatAI/src/Http.java` 必须保持局部 `byte[16KB]` 分块读取 + 一次性 UTF-8 解码及 **4MB 响应上限**，禁止回退逐字符解释执行（大响应会卡死 worker）。
- **宿主账号与媒体目录**：微信媒体目录必须由 `wcaiMicroMsgRoot()` 从宿主 Context 私有目录定位；队列/语音转码/HTTP 投递/多段发送间须实时校验会话与 `login_generation` 代次，防跨账号串发。
- **改插件四步铁律**（WA 按 `version` 缓存脚本）：① 升 `plugin/WeChatAI/info.prop` 的 `version`；② 改 `main.java` 一行；③ 整目录重推并**保留已有 `config.prop`**（先备份）；④ 重启对应用户微信并在 `plugin.log` 确认新版本、构建标记与配置同步。

## 2. 桥接、安全与隐私

- **协议 v1 兼容**：`protocol` 保持 `1`，新增字段必须可选，文本链路不得回归。
- **强制鉴权不可关闭**：App 所有桥接路由强制要求非空 `X-WCAI-Token`（定长比较），禁止关闭或置空。
- **请求体上限（P2-5）**：超过 **2MB** 必须显式返回 HTTP `413 payload_too_large`，不得截断后交路由解析。
- **端点与回环限制**：插件侧仅允许连接数值回环（`127.0.0.1` / `::1`）与合法端口（`1..65535`）；App 所有远端 LLM/视觉/ASR/搜索/模型列表接口强制 **HTTPS**（仅 `127.0.0.1`/`localhost`/`::1` 允许 HTTP）。
- **密钥与日志脱敏**：任何 API Key/token、完整 `cdnurl`/`filekey`/`image_key`、图片 base64 均不得进入仓库/文档/日志/截图/提交信息。`SettingsRedaction` 采用白名单构造并清洗 URL 凭据与查询段；新增密钥字段必须登记；上游报错只保留安全类别白名单。
- **触发白名单默认保护**：保持仅 `wxid_lj6mn43zqmhi29`（除非用户明确要求修改）。
- **后台命令反馈**：自动错误路径禁止后台 `notify()`/`toast()`；`/ai test` 等命令走 `sendText` 回复。
- **已知未修风险（AI↔AI 循环）**：`isSend` 只过滤本机消息，双账号同时启用 AI 且白名单互含时会无限对话。若未来启用双账号，必须先在插件加「连续 N 轮无人类输入熔断」或确保白名单互斥。

## 3. 媒体与多模态（Phase A / B / C1 / C3 / C4 / ASR）

- **Phase A 占位底线保留**：无视觉/ASR 或识别失败时必须回落占位，提示词中「看不到画面/不要编造」文案不得删除。
- **C1 表情包下载边界**：**图片消息的 `image_url` 永不下载**；仅表情包允许从腾讯系域名白名单下载，且每次重定向重新过 SSRF 白名单校验。落盘必须走 `MediaCache.storeBytes`（魔数校验/原子写/trim），仅写 App 私有 `cacheDir`，读取校验真实路径。
- **C3 重发媒体边界**：仅限本会话最近一次成功缓存的媒体（按 `ownerWxid` 分区）。必须保留 `PromptContext.hasCachedMedia` 提示词段、`ToolProtocol` 标记解析与关键词意图兜底；单次最多 1 张、≤700KB（插件解码上限）；发送失败仅记日志，不影响文字回复。
- **C4.1 描述缓存与 C4.3 统计边界**：按会话与媒体字节完整 SHA-256 保存成功且非空的视觉描述（不以微信 `image_md5` 作匹配键）；跨会话复用须写独立副本，删除联系人仅清理其归属缓存。视觉上传必须满足 `enabled + consent` 双开，读超时只收紧不放宽（≤30s）。详见 [已知限制 §4.4](07-limitations.md#44-视觉描述缓存与成本统计phase-c41c43-现状与限制)。
- **C4.4 历史媒体重识别**：仅限 debug 按需调用，只处理 `messagesWithMedia` 且文件存在者；不触发主模型回复、不写 L1/L2；`force=true` 才绕过 C4.1 缓存；单次 `limit ≤ 20`；视觉未配置返回 400；文件缺失计 `missing` 不报错。
- **语音 ASR**：因 WA `silkToMp3` 产物为坏流，App 经 `MediaCodec` 解码为 WAV 后上报；新真实语音样本上传 ASR 或将转写交给主模型前必须先征得用户同意。

## 4. 记忆、人格、数据库与 UI 锁定契约

- **数据库（DB v4）增量迁移与降级**：保持 `DbSchema` 与运行时同源；v1→v2（幂等探测列）→v3（`contacts`）→v4（`loyalty`/`special_state`/`last_private_owner`）只做增量迁移，保留旧数据；`onDowngrade` 不得执行破坏性删表。清理契约以 `KvRetention` 为准。
- **账号配对隔离**：`AccountPairing` 固定绑定当前账号；空库首次接入自动绑定，旧库未配对返回 `LEGACY_UNBOUND` 需显式确认绑定；缺账号、切号或旧代次一律拒绝。通讯录、去重、别名、群成员展示名（退化 `"成员<6hex>"`）全部按账号分区。
- **时间戳与历史合并**：插件上报 `create_time` 单位不受协议保证，任何入口必经 `normalizeTimestampMs()` 归一化为毫秒后再落库/比较/排序；`mergeHistory` 必用 `isCurrentMessage()`（优先 msgId 判等）排除当前消息。
- **记忆写入权限统一守卫**：`memory_save` 全局默认 `off`；会话关闭记忆写入（`memory_policy_<talker>=1`）时必须统一阻断 `memory_save`、`note_add`、`persona_note` 与自动巩固，策略读取异常按 fail-closed 拒写。`persona_note` 仅限当前会话，不进全局 `reflect()`。巩固须排除媒体消息与纯占位文本，采用单调 `_id` 游标与 `member_clear_gen_` 竞态守卫。
- **提示词与身份边界**：不可信外部字段统一包裹 `<data>` 标签；个人简介默认仅私聊 `private` 可见（可选 `selected_groups`/`all_groups`）；非特殊关系普通联系人默认非主人；当初始人设非空时省略默认名「小满」。
- **视觉配置 UI 锁定契约**：合并开关必须经 `VisionConfig.withMergedSwitch` 同步写 `enabled` 和 `consent`；`isConfigured()` 仍要求双开且 provider 完整；二级页保存不改双开关；「复用语言模型配置」只拷接口四字段；`VisionConfig` JSON 字段不得删改。
- **模型页 UI 锁定契约**：`AppSettings.provider` 仍是引擎唯一消费点（「设为使用」=拷贝 profile→provider）；保存校验（Base URL 非空 + ≥1 勾选模型）不得放宽；`thinking`/`reasoning_effort` 两参数原样直传（默认不添加，Anthropic/Gemini 原生端点不注入）；OpenRouter 聚合只 GET 公开目录（不带 Key/用户数据），失败静默降级。

## 5. 已否决 / 暂缓路线（勿重复尝试）

- **「重启微信」功能已撤销（2026-11-29，按用户决定）**：真机实测两条路线均不可达——① root 方案受 KernelSU/SuSFS 按调用 uid（≥10000）隐藏其他应用进程限制，`pidof`/`/proc` 看不到微信 pid、`am`/`app_process` exec 被拒；② `ActivityManager.killBackgroundProcesses` 被 ColorOS 拒杀。已回滚并恢复设备 KernelSU profile，不要在 App 内重试 root kill 路线。
- **C2 原图解码路线（暂停）**：2026-11-27 0 号实验证实原图仅在设备使用者点开大图后才落盘，事件处理时不可得。未完成「原图回补」通道设计并获用户确认前，不得按旧路径假设实现。实验见 [测试归档 §15](archive/testing/2026-11-phase-a-to-c4.md#15-附录phase-c2wxgf-原图解码0-号实验结论2026-11-27c2-暂停)。
- **P1-R1 排除**：按用户决定持续排除。
- **Release 打包 / 签名加固暂缓**：用户明确暂不启动，仅记录风险（如关闭 `/v1/debug/*`、签名方案、隐私政策）。
