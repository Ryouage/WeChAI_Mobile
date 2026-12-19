# 测试验收归档：2026-11（Phase A–C4 / §7–§18.9）

> 冷归档：自原 `docs/06-testing.md` 第 270–1319 行无损迁出，仅保留历史验收与实验记录（如 C2 0 号实验 §15）。
> 仅在明确溯源时阅读。[返回测试运行手册](../../06-testing.md) · [2026-12 验收归档](2026-12-acceptance.md)

## 7. 检查点状态

- 2026-11-23 23:58：`bash resume.sh` 已验证通过（构建/单测/插件打包/工作区干净）。
- 2026-11-24：targetSdk 恢复 34；插件 mock 模式 22/22；E2E 补齐插件↔App 联调后 33/33；targetSdk 34 构建与单测通过。
- 2026-11-25：Phase A（§10）与 Phase B（§11）真机验收通过；App 单测 63/63、插件 harness 54/54；交付 App 1.1.1 / 插件 1.1.2。
- 2026-11-26：Phase C1（§12）表情包语义真机验收通过；App 单测 **83/83**、插件 harness **59/59**；交付 App 1.2.0 / 插件 1.2.3。
- 2026-11-26（深夜）：Phase C3（§13）AI 主动重发媒体（最近图片/表情）真机验收通过；App 单测 **97/97**、插件 harness **67/67**；交付 App 1.3.0 / 插件 1.3.2。
- 2026-11-27：Phase C4.1（§14）视觉描述缓存 + C4.3 成本/延迟统计完成并真机验证（mock 视觉调用次数 4 次请求→2 次 API、重启后 0 次 API）；App 单测 **112/112**、插件 harness **67/67**；交付 App 1.4.0 / 插件 1.3.2（未改）。C2 0 号实验（§15）结论：原图仅在用户点开大图时落盘、事件处理时不可得，**C2 暂停**。
- 2026-11-27（下午）：Phase C4.2（§16）媒体落库 DB v2（真机 v1 库 99 条消息迁移后 12 列、数据不丢）+ C4.4 历史媒体重识别（history/reanalyze 接口、force 强制刷新、重启持久化）真机验收通过；App 单测 **124/124**、插件 harness **67/67**；交付 App 1.5.0 / 插件 1.3.2（未改）。
- 2026-11-27（晚）：代码审查 P1/P2 修复（§17）：P1-1/P1-2/P1-4、P2-1/P2-2/P2-5/P2-6/P2-7 + P3-9/P3-13 + 文档同步；App 单测 **124 → 169**、插件 harness **67/67（零改动）**；交付 App **1.5.1**（versionCode 9）/ 插件 1.3.2（未改）；**未部署、未真机复跑**。
- 待目标设备执行：§5 完整回归清单（新版本部署后复跑；B2/C1 真实视觉、C3 真实主模型需用户临时提供 API Key，填入设备、不写文件）。

## 9. 目标设备部署实测记录（2026-11-24，OnePlus PJZ110 / Android 17 / KernelSU+Zygisk LSPosed / 微信 8.0.65 / WAuxiliary 1.2.7）

### 已打通

1. 安装 debug APK，Android 17 上 FGS 正常（曾用 specialUse；为兼容 ColorOS 改为 dataSync，targetSdk 34 不触发 Android 15 的 6 小时限制）。
2. 插件部署到 `/sdcard/Android/media/com.tencent.mm/WAuxiliary/Plugin/WeChatAI`；WAuxiliary「插件」页能识别。
3. **WAuxiliary「插件总开关」默认关闭**，必须在 微信→设置→WAuxiliary→插件→插件设置 打开，并单独启用 WeChatAI（否则插件不会加载）。
4. 插件加载后成功连接 App：trace 证据显示 ping 200 → /v1/plugin/config 200 → /v1/heartbeat 200；App 侧 `plugin_last_seen_at` 更新；插件目录 config.prop 被同步重写（keyword 触发、owner wxid 等）。
5. App 保持后台存活：ColorOS 设置「完全允许后台行为」后，退到后台 80 秒以上仍可响应桥接（未设置时会被 `do_freezer_trap` 冻结）。

### 关键修复（部署过程中发现并解决）

- **BeanShell 兼容**：WA 运行时的 BeanShell 对 `byte[]`/数组参数存在 ClassCastException（"Cannot cast primitive value to object type [B"）；已将插件 HTTP 客户端重写为纯文本逐字符读写，不再使用 byte[]/char[] 数组参数。
- **后台冻结**：ColorOS 应用速冻无法用广播/startService 唤醒（实测无效）；正确解法是系统电池设置「完全允许后台行为」；同时保留插件的异步唤醒广播（限时 1.2s，不阻塞）作为兜底。
- **WakeReceiver/WakeService**：App 增加导出唤醒接收器/服务；广播在部分 ROM 上可能挂起，插件侧已放入独立线程限时等待。

### 待完成

- 真实微信消息自动回复验收：**已通过（2026-11-24 19:54）**。第二账号发送「小满测试 finale」，App 记录事件并调用 Mock LLM，微信聊天中出现回复「你好呀，我是小满，刚看到消息。」（截图 reports/target_reply_success_chat.png）。
- **部署坑（已解决）**：WAuxiliary 会缓存已编译插件脚本，仅修改 src 文件不生效；需提升插件版本 + 修改 main.java + 整目录重推 + 重启微信，才会加载新代码（v1.0.2 实测生效）。
- 下一步：多轮消息触发记忆巩固/摘要、人格反思、App 重启持久化、群聊 @ 测试。
### 多轮记忆 / 人格 / 重启持久化验收（2026-11-24 20:15，Mock LLM）

- 多轮消息：messages 9→37；回复正常；记忆 8 条（咖啡/猫/爬山/考试等），摘要随新内容更新；态度 affinity 0.90、trust 0.74、stance「亲近的朋友」；人格 v1→v3（warmth 0.55→0.61、empathy 0.60→0.70，单步≤0.05 有界），narrative/style 生成。
- 反思：mock reflections=3；新对话不足时手动 reflect 返回 evolved=false（证据门槛生效）。
- 重启持久化：force-stop 后重启，messages/memories/summary/persona/attitude 完整保留；FGS 正常；微信重启后插件自动重连并心跳。
- **已知限制**：极短时间内连发多条消息（约 1 秒 4 条）时 WA 回调可能只触发部分消息（实测 3/4），且插件串行处理带来延迟；单条或间隔发送正常。后续可在插件侧增加批量/回调补漏处理。
- 插件 v1.0.3：trace 文件写入改为可配置（默认关闭），减少 sdcard I/O。
### 真实 DeepSeek + 后台延迟修复 + 干净记忆测试（2026-11-24 23:15）

- **真实模型**：DeepSeek（OpenAI 兼容，deepseek-chat）。真实微信消息自动回复验证通过。
- **延迟问题**：曾出现回复延迟数十秒；根因是 ColorOS 在等待窗口冻结微信进程。修复：
  1. 微信应用耗电管理设为「完全允许后台行为」；
  2. 插件 v1.0.4 在"收到消息→等待 App 回复→发送回复"期间持有 PARTIAL_WAKE_LOCK（最长 180s）。
  实测息屏后台场景：消息入库到回复入库约 2 秒。
- **记忆巩固提示词修复（C 阶段）**：
  - 摘要只描述对方（用户）的信息、关系与未完成话题，不记录 AI 自述；
  - 记忆提取仅使用对方消息（代码层过滤 isSelf），明确不提取 AI 自我介绍/寒暄；
  - 新增单测 `extractPromptOnlyUsesPeerMessages`。
- **干净记忆测试**：清空数据后，用真实微信说"养了猫叫糯米 / 喜欢冰美式 / 下周三去杭州出差"。结果：
  - L1 记忆仅 2 条：糯米、冰美式（无 AI 自述噪声）；
  - 摘要干净，包含杭州出差与糯米照看话题；
  - DeepSeek 在后续回复中自然引用"糯米"（"糯米怎么办，找人帮忙照看吗？"），证明真实记忆被使用；
  - 小问题：杭州出差未写入 L1 记忆（摘要已包含），后续可调提取阈值/提示。

## 10. Phase A 图片/表情包真机验收记录（2026-11-25）

**环境**：OnePlus PJZ110 / Android 17（SDK 37）/ KernelSU + Zygisk LSPosed / 微信 8.0.65 / WAuxiliary 1.2.7.r1499.4dcd678；App **1.0.1**（versionCode 2，debug）；插件 **1.0.8**；Mock LLM（`tools/mock_llm.py 19090`，adb reverse）。

**步骤与结果**：

1. 插件加载（plugin.log）：`WeChatAI 微信智能体 v1.0.8 已加载 · 构建 media-b · 桥接 127.0.0.1:18765 · 登录 wxid_43xuohs6jj0t22`，随后 `WeChatAI 已从 App 同步配置`；
2. 第二账号（wxid_lj6mn43zqmhi29）私聊依次发送图片 / 表情包 / 文本，插件日志：

```
18:33:15 WeChatAI 收到图片消息，已入队: wxid_lj6mn43zqmhi29 · msgId=10149792
18:33:17 WeChatAI 已回复 渚 · 1 段 · 633ms
18:33:23 WeChatAI 收到表情包消息，已入队: wxid_lj6mn43zqmhi29 · msgId=10149794
18:33:25 WeChatAI 已回复 渚 · 1 段 · 595ms
18:33:32 WeChatAI 已回复 渚 · 1 段 · 605ms   ← 文本消息
```

3. App 侧（`/v1/ping` + SQLite）：`replies_today=4`、`messages=8`；messages 表包含 `[图片]` → AI 回复、`[表情包]` → AI 回复、`文本回归测试` → AI 回复；
4. 微信聊天窗口实际收到对应文字回复（用户确认）。

**结论**：Phase A 通过。图片/表情包以占位标记走完整链路并正常文字回复；文本链路不回归；群聊未 @ 的媒体不触发（设计如此）。

**本轮发现并修复的问题**：

- WAuxiliary 会**按插件 version 缓存已编译脚本**：只改 `main.java`/`src` 不升 version，微信重启后仍运行旧代码（两轮现象完全一致，v1.0.5→1.0.6 升版后强制重编译才验证通过，后续 1.0.7/1.0.8 同理）；
- WA `downloadImg` 与 BeanShell 多线程不兼容：后台线程调用会卡在解释器锁（ANR trace：`Thread-6 Blocked waiting to lock held by Thread-5`），worker 被拖死 → 最终改为「只占位、不下载」，`media_path` 预留 Phase B；
- v1.0.4 起存在的 scheduler 线程与 worker 争抢 BeanShell 解释器锁问题：scheduler 在 `Thread.sleep(60000)` 期间持锁，worker 随机被阻塞（实测表情包/文本延迟超过 1 分钟）。v1.0.8 改为**单线程 worker + 队列 poll(60s) 空闲 tick** 后，本次实测三条消息均在 700ms 内回复。

## 11. Phase B 图片传输 + 视觉模型真机验收记录（2026-11-25）

**环境**：OnePlus PJZ110 / Android 17（SDK 37）/ KernelSU + Zygisk LSPosed / 微信 8.0.65 / WAuxiliary 1.2.7.r1499.4dcd678；App **1.1.1**（versionCode 4，debug）；插件 **1.1.2**（加载构建标记 `image-b1c`）；桥接 127.0.0.1:18765；Mock LLM（`tools/mock_llm.py 19090`，adb reverse）。B2 阶段临时使用用户提供的真实 DeepSeek 官方 API Key（`sk-***`，仅会话内填入设备，不写入仓库/文档/日志）。

**自动化基线（2026-11-25 全绿）**：

- App：`./gradlew :app:testDebugUnitTest --no-daemon` → **63/63**（Phase A 33 → Phase B 63，新增 MediaCacheTest 9 / LlmMultimodalTest 7 / VisionDescriberTest 6 及既有测试扩展）；
- 插件：`bash test/plugin-harness/run.sh mock` → **54/54**（Phase A 37 + Phase B 17）。

### 11.1 B1：图片传输真机验收（2026-11-25 21:26 探针 + 21:44 验收）

1. **探针结论**（真机，第二账号 wxid_lj6mn43zqmhi29 发图）：
   - 图片消息 XML 的 `cdnbigimgurl`/`cdnmidimgurl` 是新版 CDN **key**（形如 `305f0201...`），不是 http URL；`getBigImgUrl()`/`getMidImgUrl()` 返回该 key；
   - `ImageMsg.getKey()` 返回 32 hex AES key（本阶段未用于解密，仅保存备用）；
   - `msgInfoBean.getImgPath()` 返回虚拟路径 `THUMBNAIL_DIRPATH://th_<hash>`；
   - 微信原图 `<md5>.jpg` 实测为 wxgf 私有 HEVC 格式（38 字节头 + 标准 HEVC Annex-B：VPS/SPS/PPS/IDR），本阶段不解码；
   - 缩略图 `th_<hash>` 是已解密 JPEG（约 120~180px），可作视觉输入。
2. **插件 v1.1.2 方案**（不调用 WA `downloadImg`、不联网、不新增线程）：图片消息时提取 `image_md5`/`image_url`（big→mid 兜底）/`image_key`；在唯一 worker 线程内把 `THUMBNAIL_DIRPATH://th_<hash>` 解析为 `/data/data/com.tencent.mm/MicroMsg/<账号hash>/image2/<hash前2位>/<hash第3-4位>/th_<hash>`（枚举 MicroMsg 下账号目录，最多 6 次×250ms 重试），流式读取（≤900KB）、校验 JPEG/PNG/GIF 魔数后 base64，作为可选字段 `image_b64` + `image_mime` 上报；找不到/失败则不带，App 回落占位。
3. **App 1.1.1 方案**：BridgeJson 解析可选字段（空串→null；`image_b64` >1,600,000 字符 / `image_url` >4096 / md5/key >128 丢弃）→ Base64 解码 → 魔数校验（JPEG/PNG/GIF/WEBP）→ 解码后 >1.2MB 丢弃 → 原子写 `<cacheDir>/media/img_<md5或eventId>.<ext>`（`.part`→rename）→ trim（≤40 文件且 ≤32MB）→ `ChatEvent.mediaPath`；失败记 WARN 并回落占位。DB 仍 schema v1，媒体不落库。
4. **新增调试接口（仅 debug 构建）**：`GET /v1/debug/logs?limit=`（默认 100，范围 1..500）返回内存运行日志；`/v1/debug/state` 新增 `media{last_at,last_path,last_bytes,last_ok}`。
5. **验收证据（2026-11-25 21:44，真实微信图片消息经真实桥接）**：

```text
插件日志:
WeChatAI 图片本地命中: /data/data/com.tencent.mm/MicroMsg/e3d77943.../image2/e4/1d/th_e41d15... · b64Len=9768

App 日志:
图片缓存成功: /data/user/0/com.wechatai.app/cache/media/img_f62beb4ca19a5f9ed696592951707aa5.jpg · 7324B · jpg

/v1/debug/state:
media.last_ok=true

微信侧:
图片消息 → AI 文本回复 635ms；随后文本消息回归 652ms
```

6. **结论**：B1 通过。插件不下载原图、App 私有缓存正确（缓存文件与微信缩略图 sha256 一致）；失败/缺失路径均由单测与 harness 覆盖并回落占位。

### 11.2 B2：视觉模型真机验收（2026-11-25）

- **配置**：App「模型」页视觉模型区开启「启用视觉」+「同意上传图片」，接口类型 OpenAI 兼容，Base URL/模型指向 DeepSeek 官方 API 的 `deepseek-flash`，`maxTokens=900`；主模型使用用户真实 Key（Key 仅存在于设备 shared_prefs，测试结束未写入任何文件）。
- **注入方式**：合成图片事件经真实桥接 `127.0.0.1:18765` 注入（不改插件、不依赖微信发图），验证完整 App 链路：BridgeJson → MediaCache → 视觉 API → PromptBuilder → 主模型。
- **结果**：

```text
App 日志:
视觉识别成功: 这张图片的客观描述如下：主体：一位Q版（Chibi）风格的二次元女孩…蓝色长发…女仆头饰…尾鳍…

主模型回复:
这个小蓝毛女仆好可爱，敬礼的姿势加上围裙上的小鲸鱼，有点戳到我。你是刷到觉得可爱，还是最近在补番解压呀？

engine:
provider=DeepSeek model=deepseek-flash latency=1482ms（端到端 4.76s）
```

- **说明**：回复准确描述了画面（Q 版蓝发女仆、敬礼、围裙小鲸鱼），没有编造识别结果之外的细节；主模型仍是原 provider + 原人格提示词。
- **Mock 视觉服务验证请求格式**（不消耗真实 API）：视觉请求体含 `data:image/jpeg;base64,`（OpenAI `image_url`），主模型提示词含视觉描述；`/__stats` 的 `vision` 计数递增。
- **真实微信图片验收（第二账号发图，2026-11-25 22:06，发现并修复 1 个问题）**：
  - 链路：插件日志 `收到图片消息` + `图片本地命中: …/image2/6b/be/th_6bbeaa965dbce6893211f7916c310685 · b64Len=6560` → App `图片缓存成功: /data/user/0/com.wechatai.app/cache/media/img_9cb50d6a94922bff9fcdb04ba2117ea8.jpg · 4919B` → `视觉识别成功: 图片主体是前景中盛开的白色花枝与枝条，背景是层叠的深色连绵山脉…`；缓存文件与微信缩略图 sha256 一致（`f734efcc…`，4919B，68×120 JPEG）。
  - **首次回复跑偏**：用户连发多张图时，主模型回复「这次三张图好像没加载出来，我这边显示空白…」。根因：历史对话中积累多条 `[图片]` 占位文本，主模型把历史占位与本条图片混淆，忽略了系统提示词里的视觉描述。
  - **修复**：① 视觉识别结果同时附在**当前用户消息文本**（`[图片]（图片内容：<识别结果>）`）；② 提示词明确「你确实已经看到图片，禁止说看不到/没加载出来/显示空白，也不要让对方重发」，并说明「历史里的 [图片]/[表情包] 只是旧消息占位，与本条图片无关」。
  - **修复后复测**（同一张真实图片字节 + 真实 DeepSeek API，经真实桥接）：`视觉识别成功: 图片主体是前景中盛开的白色花枝与枝条，背景是层叠的深色连绵山脉…`；主模型回复「这张舒服，白花配着后面的山，虽然有点糊但很有那种山里的安静劲儿。是你爬山路上拍的？」；端到端 4.54s，无编造。
- **降级路径**：视觉未配置/未同意/文件缺失/HTTP 错误/空描述均回落 Phase A 占位提示词（原有"看不到画面/不要编造"文案不变），单测逐条覆盖；真机先 mock 后真实 API，未出现崩溃或阻塞。
- **结论**：B2 通过。

### 11.3 本轮发现与处理

- **WA `downloadImg` 仍不可用**：Phase B 坚持不调用；图片通道改为读取微信本地已解密缩略图（B1），不联网、不新增线程。
- **image_url 不是 URL**：新版微信 CDN key，App 无法直接 HTTP 下载；AES 解密（AES-128-ECB/PKCS7，key=32hex aeskey）本阶段未走通（无可用密文样本），App 仅解析保存备用。原图 wxgf/HEVC 本阶段不解码。
- **BeanShell 兼容**：图片读取使用 `java.io.File`/`FileInputStream`/`ByteArrayOutputStream`；`byte[]` 只作局部变量，不能作脚本方法参数/返回值；不使用 `java.nio.file.Paths.get`（插件环境不可用）；所有图片处理在单 worker 内完成。
- **缩略图依赖**：必须微信已缓存缩略图；找不到时插件静默降级、App 回落占位，已在 harness 用真实 JPEG 夹具与虚拟路径失败用例覆盖。
- **历史占位干扰当前视觉（真实发图时发现）**：用户连发多图时，历史里的多条 `[图片]` 占位会让主模型误判「三张图没加载出来」并忽略视觉描述。已通过「识别结果附带当前消息文本 + 提示词禁止说看不到 + 历史占位与本条无关」修复并真机复测（详见 §11.2）。
- **测试计数**：App 单测 Phase A 33 → Phase B 63；插件 harness 37 → 54（+17）。
- **文档口径修复**：§4 的 E2E 32/32 与 33 矛盾统一为 **33/33**（34 个 `check()` 调用点含 1 个异常兜底）。

## 12. Phase C1 表情包语义真机验收记录（2026-11-26）

**环境**：OnePlus PJZ110 / Android 17（SDK 37）/ KernelSU + Zygisk LSPosed / 微信 8.0.65 / WAuxiliary 1.2.7.r1499.4dcd678；App **1.2.0**（versionCode 5，debug）；插件 **1.2.3**（构建标记 `emoji-c1`）；桥接 127.0.0.1:18765；Mock LLM（`tools/mock_llm.py 19090`，adb reverse，视觉模式返回固定描述）。真实视觉 API 已复测通过（2026-11-26，用户临时提供 DeepSeek Key，测试后已从设备清除）：视觉准确识别表情包（中老年男性、黑络腮胡、白色圆环头箍、紫色外衣），主模型回复「这是好事啊——所以是什么好事，说来听听？」，端到端 5.35s。

**自动化基线（2026-11-26 全绿）**：

- App：`./gradlew :app:testDebugUnitTest --no-daemon` → **83/83**（Phase B 63 + C1 新增 20）；
- 插件：`bash test/plugin-harness/run.sh mock` → **59/59**（Phase B 54 + C1 新增 5）。

### 12.1 真机探针：表情包消息 XML（2026-11-26）

第二账号 wxid_lj6mn43zqmhi29 发表情包，插件日志/探针确认：

- `msg_type=emoji` 原始 XML 含 `md5` 与 `cdnurl`；
- `cdnurl` 是 **http 明文直链**（形如 `http*#*//vweixinf.tc.qq.com/110/20401/stodownload?m=<md5>&filekey=...`，XML 里 `*#*` 是 `:` 的转义），**免鉴权可直接下载**，返回明文 PNG/JPEG/GIF：同一样本实测 PNG 300×287 138KB，另一枚返回 JPEG 64854B；
- 本地 `/data/data/com.tencent.mm/MicroMsg/<账号>/emoji/<md5>` 缓存文件是**加密的（文件头随机）**，本阶段不使用；
- 与图片消息不同：图片消息的 `image_url` 是 CDN key（非 URL），表情包的 `image_url` 才是可下载直链。

### 12.2 验收步骤与结果

1. 插件加载：`WeChatAI 微信智能体 v1.2.3 已加载 · 构建 emoji-c1 · 桥接 127.0.0.1:18765`；
2. 第二账号私聊发送表情包，插件日志：

```text
[EMOJI] rawLen=1764 md5=78c34c56324a85f32a983c9a3a12074b urlLen=324 urlHost=vweixinf.tc.qq.com
WeChatAI 收到表情包消息，已入队: wxid_lj6mn43zqmhi29 · msgId=...
WeChatAI 已回复 渚 · 1 段 · 1496ms
```

3. App 侧日志（`/v1/debug/logs`）：

```text
表情包缓存成功: /data/user/0/com.wechatai.app/cache/media/img_78c34c56324a85f32a983c9a3a12074b.jpg · 64854B · jpg
视觉识别成功: ...
```

4. `/v1/debug/state.media.last_ok=true`；Mock LLM 请求日志确认视觉请求体含 `data:image/...;base64,`（OpenAI `image_url`），主模型请求随后正常回复；
5. 微信侧实际收到 AI 文字回复（用户确认）；随后文本消息回归正常。

**结论**：Phase C1 通过。表情包消息从"仅占位"升级为"可下载图案 + 视觉识别 + 主模型自然回应"；失败路径全部回落 Phase A 占位文案，不阻塞、不崩溃；图片消息的 CDN key 仍不下载。

### 12.3 本轮发现

- **cdnurl 直链可用**：表情包 CDN 直链免鉴权、http 明文，可直接下载；无需 AES 解密、无需 WA `downloadImg`。
- **本地 emoji 缓存加密**：`MicroMsg/<账号>/emoji/<md5>` 文件头随机、非明文图片，本阶段未使用。
- **GIF/动图限制**：动图表情以原始字节交视觉 API，部分 provider 可能不支持 → 按失败降级；静态 PNG/JPEG 已实测（PNG 300×287、JPEG 64854B）。
- **SSRF 白名单**：App 仅下载 `.qq.com/.qpic.cn/.weixin.qq.com/.wechat.com/.gtimg.cn/.tencent.com` 后缀域名；非白名单域名的合法表情包主机会降级，属已知取舍（见 `docs/07-limitations.md` §4.2）。
- **真实视觉 API 复测通过（2026-11-26）**：用户临时提供 DeepSeek Key（不写入仓库/文档，测试后已从设备清除）。合成表情事件（真实表情包 PNG 138KB，image_b64 注入）→ App `表情包缓存成功 … img_041e65dd….png · 138429B` → `视觉识别成功: 主体：中老年男性特写…黑色络腮胡…白色圆环状头箍…紫色外衣…` → 主模型回复「这是好事啊——所以是什么好事，说来听听？」（engine=DeepSeek/deepseek-flash，端到端 5.35s，无编造）。
- **测试计数**：App 单测 Phase B 63 → C1 83（+20）；插件 harness 54 → 59（+5）。

## 13. Phase C3 AI 主动重发媒体真机验收记录（2026-11-26）

**环境**：OnePlus PJZ110 / Android 17（SDK 37）/ KernelSU + Zygisk LSPosed / 微信 8.0.65 / WAuxiliary 1.2.7.r1499.4dcd678；App **1.3.0**（versionCode 6，debug）；插件 **1.3.2**（构建标记 `c3-media2`）；桥接 127.0.0.1:18765；Mock LLM（`tools/mock_llm.py 19090`，adb reverse）；真实主模型 DeepSeek（临时 Key，`sk-***`，仅会话内填入设备，测试后已清除）。

**自动化基线（2026-11-26 全绿）**：

- App：`./gradlew :app:testDebugUnitTest --no-daemon` → **97/97**（Phase C1 83 + C3 新增 14）；
- 插件：`bash test/plugin-harness/run.sh mock` → **80/80**（Phase B 54 + C1 5 + C3 8 + §17.6 大响应回归 4 + §17.13 文件名清洗 5 + §17.14 过期媒体清理 4）。

### 13.1 实现要点

1. **App 记忆最近媒体**：`MediaCache` 成功缓存后，`AppContainer.rememberLastMedia` 把 `CachedMedia(path,kind,mime,md5,at)` 写入 DB `kv` 的 `media_last_<talker>`（kind=image|emoji；文件仍在私有 `cache/media/`，DB 不含字节）。
2. **提示词**：`PromptContext.hasCachedMedia=true` 时系统提示词新增「## 重发媒体（可选；用户明确要求时必须执行）」段，要求模型在 reply JSON 输出 `resend_last_media:true`，含示例、禁止只在文字里答应、用户再要就再发。
3. **App 附加媒体**：`ToolProtocol` 解析 `resend_last_media`；命中且本地缓存文件有效（`isFile`、0<size≤500KB）时重新读取文件并 Base64 编入 `reply.media`（最多 1 项）。模型漏标记但用户文本含「再发/重发/复读/再来一次/再来一张」时兜底附加，日志 `命中重发意图（模型未加标记，兜底附加媒体）`。
4. **桥接响应**：`BridgeJson.replyResponse` 在 `action=reply` 且 media 非空时输出 `reply.media:[{kind,mime,md5,b64}]`（b64 不截断）；普通文本回复不带该字段。
5. **插件发送（1.3.2）**：`wcaiHandleAppResponse` 解析 `reply.media` → Base64 解码（限 b64≤900,000 字符、解码后≤700,000 字节）→ 写插件 `cacheDir/wcai_send_<md5>.<ext>` → 调用 WA `sendImage(talker, path)`；一次最多发 1 张；文字与媒体之间间隔 300ms；失败仅记日志、不影响文字回复。
6. **大响应 bug 修复（验收中发现，重要）**：插件 `Http.java` 原实现用「逐字符解释执行」读取 HTTP 响应，响应体含媒体 base64（约 188KB）时会卡死 worker，导致 App 的文字和媒体回复都收不到（真实微信侧表现为完全不回复）。修复为**分块读取字节（局部 `byte[16KB]`）+ 一次性 UTF-8 解码**，4MB 上限不变；修复后 188,439 字节响应约 90ms 读完。该修复对今后所有大响应都有效。

### 13.2 真机 E2E 证据

1. **Mock 视觉/主模型 E2E（23:09）**：用户在微信发送「再发一遍刚才那个表情」→ 插件 trace 与插件日志：

```text
POST /v1/event
resp bytes=188310（约 90ms）
resp media n=1
sendText ok
media decoded len=138429
media file=…/Cache/wcai_send_041e65dd….png exists=true len=138429
media sendImage ok

WeChatAI 已回复 渚 · 1 段 · 93ms
WeChatAI 已重发媒体: wcai_send_041e65dd….png · 138429B · kind=emoji
```

发送文件 sha256 与源表情包完全一致（`87cf8c54…`）。

2. **真实 DeepSeek 主模型 + 真实微信 E2E（23:15）**：用户再次发送同一句 → App 日志与插件 trace/日志：

```text
App:
已附加重发媒体: emoji 138429B
回复(DeepSeek/deepseek-flash, 1484ms)（2 段：「好，再发一次～」「这是最后一遍啦，再点我要收费了（开玩笑）」）

插件 trace:
resp bytes=188439
resp media n=1
sendText ok 0/1
media sendImage ok

插件日志:
WeChatAI 已回复 渚 · 2 段 · 1534ms
WeChatAI 已重发媒体: … · 138429B
```

3. **真实 API 合成事件（兜底路径）**：模型未输出 `resend_last_media` 时，App 命中意图兜底并附加媒体（`media_count=1`），日志 `命中重发意图（模型未加标记，兜底附加媒体）`，验证「用户明确要求时一定发」。
4. **取证说明**：本次未收集截图、未做用户确认；插件 trace 与插件/App 日志为验收证据。测试结束后已恢复 Mock 配置、关闭 trace、清除临时 Key。

**结论**：Phase C3 通过。用户明确要求重发时，AI 能把本会话最近一次缓存的图片/表情真正再发一次；文字回复不受媒体链路影响；失败/超限/旧插件均安全降级为纯文字；插件大响应读取修复同时消除了「含媒体回复卡死」的严重缺陷。

**限制（详见 `docs/07-limitations.md` §4.3）**：一次最多 1 张；源文件 ≤500KB（插件 b64≤900,000 字符、解码后≤700,000 字节）；只重发本会话最近一次缓存媒体，trim/系统清理后回落纯文字；意图兜底为关键词匹配，可能在其它语义下误触发；不重发未缓存/更早历史媒体；插件发送失败只记日志、不重试。

## 14. Phase C4.1 视觉描述缓存 + C4.3 成本/延迟统计验收记录（2026-11-27）

**环境**：OnePlus PJZ110 / Android 17（SDK 37）/ KernelSU + Zygisk LSPosed / 微信 8.0.65 / WAuxiliary 1.2.7.r1499.4dcd678；App **1.4.0（versionCode 7，debug）**；插件 **1.3.2**（C4 未改插件，仍为「构建 c3-media2」）；桥接 127.0.0.1:18765；Mock LLM（`tools/mock_llm.py 19090` + `adb reverse`），主模型与视觉均指向 mock。

**自动化基线（2026-11-27）**：

- App：`./gradlew :app:testDebugUnitTest --no-daemon` → **112/112**（Phase C3 97 + C4 新增 15：`VisionDescCacheTest` 8、`AgentEngineTest` +6、`VisionDescriberTest` +1）；
- 插件：`bash test/plugin-harness/run.sh mock` → **67/67**（C4 未改插件，与 C3 一致）。

### 14.1 实现要点

1. **缓存存储（不迁移 DB）**：复用 DB `kv` 表，key = `vision_desc_<图片内容标识>`，value = `{desc, provider_type, provider_base_url, model, latency_ms, prompt_tokens, completion_tokens, at}` JSON；**C4.1 阶段 DB 仍为 schema v1**（实测 `PRAGMA user_version=1`），不新增表/列（C4.2 起 DB 升 v2，见 §16）。
2. **缓存 key**：优先插件上报的 `image_md5`（表情包为资源 md5，跨消息稳定）；缺失时用本地媒体文件内容 SHA-256 前 32 hex（内容寻址）；两者都不可得则不缓存。
3. **失效维度**：命中要求 provider 类型 + BaseURL（去尾斜杠）+ model 与当前视觉配置完全一致；换模型/换服务商/换 BaseURL 视为 miss，成功后覆盖为新值。
4. **命中路径**：`AgentEngine.resolveImageDescription` 先查缓存，命中直接返回描述（日志 `视觉描述缓存命中: …`），**不调用视觉 API**；失败/空描述不写缓存（`视觉识别失败（回落占位）` 行为不变）。
5. **统计（C4.3）**：`VisionOutcome(hit|miss|fail, latencyMs, promptTokens, completionTokens, descChars)` 回调 → `AppContainer.EngineState` 累计；`/v1/debug/state.vision` 输出 `requests/cache_hits/api_calls/failures/latency_ms_total/prompt_tokens/completion_tokens/last_at/last_latency_ms/cache_enabled`。token 用量来自 `LlmResponse.usage`（OpenAI `prompt_tokens/completion_tokens`、Anthropic `input_tokens/output_tokens`、Gemini `usageMetadata`），**只累计真实 API 调用**，缓存命中不计入耗时/token。
6. **单测覆盖**：缓存 JSON 往返/损坏 JSON/空描述/空 key/换 provider/换 model/换 BaseURL/存储异常/覆盖写；引擎命中不调 describer、miss 写缓存且二次命中、失败不缓存、换模型失效、无 md5 用文件哈希、旧式 `ImageDescriber` lambda 仍可缓存；`LlmVisionDescriber.describeDetailed` 返回 usage/latency 且 `describe` 兼容委托。

### 14.2 真机验证（合成事件经真实桥接，Mock 视觉）

1. **调用次数对比（首次运行）**：4 个媒体事件（图片同 md5 ×2、表情包同 md5 ×2）→ `mock /__stats.vision` 增量 **2**（只有 2 次真实视觉调用），App `/v1/debug/state.vision`：

```json
{"requests":4,"cache_hits":2,"api_calls":2,"failures":0,"latency_ms_total":22,"prompt_tokens":200,"completion_tokens":100,"cache_enabled":true}
```

App 日志：第 1 张 `视觉识别成功: …`、第 2 张 `视觉描述缓存命中: …`；表情包同样。
2. **DB 持久化**：拉取 `databases/wechatai.db` 校验 `PRAGMA user_version=1`；`kv` 中 `vision_desc_*` 共 2 条，含 `desc/model/latency_ms/prompt_tokens/completion_tokens/at`。
3. **跨进程有效**：`am force-stop com.wechatai.app` → 重新启动 → 注入同 md5 图片/表情事件 → `mock /__stats.vision` 增量 **0**；`state.vision = {"requests":2,"cache_hits":2,"api_calls":0,...}`。
4. **1.4.0 合成事件回归**：文本消息正常回复；新图片（新 md5）调用视觉、同图第二次命中（mock vision 增量 2 = 新图片 + 新表情）；表情包正常；C3 重发文本返回 `reply.media` 1 项（kind=emoji、mime=image/png、b64 非空），`state.media.last_ok=true`。
5. **真实微信回归（2026-11-27 13:16–13:17，第二账号 wxid_lj6mn43zqmhi29，Mock LLM/视觉，插件 1.3.2 未改）**：
   - 文本「在吗」→ App 日志 `收到消息` → `回复(Mock LLM/mock-model, 18ms)`；插件日志 `WeChatAI 已回复 渚 · 1 段`；
   - 图片 → 插件 `图片本地命中: …/image2/f7/a1/th_f7a1234b…` → App `图片缓存成功` + `视觉识别成功` → 回复（71ms）；DB 新增 `vision_desc_4e4fca753d7af9e4311a1b3b9816eeb6`（latency 42ms、prompt/completion=100/50）；
   - 表情包 → 插件 `[EMOJI] rawLen=1764 md5=d15bfd82dee962dde42d4f8a19404124 urlLen=324 urlHost=vweixinf.tc.qq.com` → App `表情包缓存成功`（GIF 61,723B）+ `视觉识别成功` → 回复（377ms）；DB 新增 `vision_desc_d15bfd82dee962dde42d4f8a19404124`（latency 50ms）；
   - 「再发一遍刚才那个表情」→ App `已附加重发媒体: emoji 61723B` → 插件 `WeChatAI 已重发媒体: wcai_send_d15bfd82….gif · 61723B · kind=emoji`（13:17:36 文字、13:17:37 媒体），微信侧收到同一表情；
   - 统计：本次真实回归 `state.vision` 增量 requests=2、api_calls=2、cache_hits=0（均为新内容）；累计 `{"requests":5,"cache_hits":1,"api_calls":4,"failures":0,"latency_ms_total":100,"prompt_tokens":400,"completion_tokens":200}`；App 无 ERROR、插件无发送失败。
6. **说明**：C4.1 缓存验证 = 可控合成事件（同 md5 两次）+ 真实微信回归（真实图片/表情各写入 1 条缓存）；Mock LLM/视觉无需真实 Key；C2 已暂停（见 §15），未做原图对比。

**结论**：C4.1/C4.3 通过：同一内容（同 md5 / 同文件哈希）的重复视觉查询不再调用视觉 API，缓存跨 App 重启有效，DB 未迁移；成本/延迟可在 `/v1/debug/state.vision` 观测。插件零改动、协议不变（仍 v1）。

**限制与已知取舍（详见 `docs/07-limitations.md` §4.4）**：缓存无 TTL、条目数随图片数增长（kv 表，清数据清空）；统计为内存计数，App 重启清零；`image_md5` 稳定性取决于微信（同一图片重复发送可能产生不同 md5，此时缓存不命中——收益主要来自同一内容重复出现/表情包资源 md5 稳定）；缓存 value 中描述为明文，仅存于 App 私有 DB。

## 15. 附录：Phase C2（wxgf 原图解码）0 号实验结论（2026-11-27，C2 暂停）

**问题**：微信原图（wxgf/HEVC）能否在插件处理消息事件时读取？原任务假定路径为 `MicroMsg/<账号hash>/image2/<md5前2位>/<md5第3-4位>/<md5>.jpg`。

**方法**：第二账号（wxid_lj6mn43zqmhi29）发图 → PC 每 2s 轮询 `image2` 目录（root 只读）+ 抓 App/插件日志拿 md5/缩略图 hash；分「未查看」「点开后」两阶段记录；第三轮同时记录微信前台焦点变化以对齐点开时刻。

**结果（3 轮）**：

| 轮次 | 收图 | 未查看阶段 | 点开证据 | 原图/hd 落盘 |
|---|---|---|---|---|
| 1 | 12:47:34 | ~51s 内无原图 | 12:48:2x 点开（用户 12:48:42 反馈） | 12:48:25.71 · 39,162B wxgf |
| 2 | 12:52:51 | 12:53:03–12:55:00 无 | 实际点开较晚（CUE→落盘 138.6s） | 12:57:26.38 · 116,492B（ICC 前缀） |
| 3 | 12:58:58 | 12:59:07–13:00:26 无 | **焦点切到 `…gallery.ImageGalleryUI` 13:00:42.134** | **mtime 13:00:41.996（点开瞬间 <0.5s）** |

**关键结论**：

1. **路径修正**：原图在 `image2/<缩略图 hash>/<缩略图 hash>.jpg`（`getImgPath()` 的 `THUMBNAIL_DIRPATH://th_<hash>` 去掉 `th_` 前缀）；**不是** `<image_md5>.jpg`（3 轮 md5 路径均不存在）。
2. **时机修正**：原图/hd 只在**设备使用者点开大图**时由微信瞬时落盘（第三轮 <0.5s），未查看时不出现、不会后台自动下载。插件在收图后 <1s 即处理事件 → **事件处理时原图必然不存在**，C2「原图优先」对当前消息不可行。
3. **格式修正**：抽检 12 个 wxgf 样本（7KB~116KB），结构 = `"wxgf"` + 可变长头（实测 29/34/38/42B…及 ICC 前缀 607/613/697B）+ Annex-B；自首个 `00 00 00 01 40 01`（VPS）起为 VPS(32)/SPS(33)/PPS(34)/IDR(19)。解析器不能写死 38 字节，必须搜索 VPS 并校验序列（若未来有数据源）。
4. **附带发现**：同刻还会生成 `th_<hash>hd`（普通 JPEG，约缩略图 3× 线性尺寸，如 120×104→349×303、56×125→163×364），若未来做「原图回补」可作解码失败时的即时降级。
5. **决策**：按用户确认 **暂停 C2 主链路**（不凭假设实现），转 C4；12 个离线样本已在验证后按用户要求清理（仓库外不保留微信原图），格式/时机/路径结论保留在本文档与 HANDOVER，需要时可按本附录方法重新采集。

## 16. Phase C4.2 媒体落库（DB v2）+ C4.4 历史媒体重识别验收记录（2026-11-27）

**环境**：同 §14（OnePlus PJZ110 / Android 17 / KernelSU+Zygisk LSPosed / 微信 8.0.65 / WAuxiliary 1.2.7；App **1.5.0**（versionCode 8，debug）；插件 **1.3.2**（未改）；Mock LLM/视觉；真实桥接 127.0.0.1:18765）。

**自动化基线（2026-11-27）**：

- App：`./gradlew :app:testDebugUnitTest --no-daemon` → **124/124**（C4.1 112 + C4.2/C4.4 新增 12：`AgentEngineTest` +6、`MediaPersistenceTest` +6）；
- 插件：`bash test/plugin-harness/run.sh mock` → **67/67**（未改插件）。

### 16.1 实现要点

1. **DB v2**：messages 增加 `msg_type TEXT DEFAULT 'text'` / `media_path TEXT` / `media_md5 TEXT`；`onUpgrade` 只执行 `ALTER TABLE ADD COLUMN`（SQL 清单在 `DbMigrations`，纯 JVM 单测校验契约；无 DROP/DELETE/CREATE）；`onDowngrade` 保留数据不做破坏性回退（**1.5.0 起有效**；≤1.4.0 旧版 App 无该处理，回装会因版本降级抛错，需清数据才能回退）；`appendMessages/recentMessages/readMessage/messagesWithMedia` 读写新列；媒体**字节仍不落库**。
2. **L0 落库**：入站 image/emoji 消息写入 `msg_type/media_path/media_md5`（media_path 为解析成功后的私有缓存路径，失败为 NULL）。
3. **C4.4 重识别**：`AgentEngine.reanalyzeMedia(talker?, limit, settings, force)` 读取 `messagesWithMedia` → 文件仍存在则走视觉链路（复用 C4.1 缓存；`force` 时忽略缓存并覆盖）→ 返回 `scanned/processed/cache_hits/api_calls/failures/missing`；不触发主模型回复、不写 L1/L2；媒体文件被 trim/清理记为 `missing`。
4. **debug 接口（仅 debug 构建）**：`GET /v1/debug/media/history?limit=&talker=`（只读列出已落库媒体）、`POST /v1/debug/media/reanalyze`（body `{"talker":"可选","limit":5,"force":false}`，limit 1..20；视觉未配置返回 400）；不参与插件协议。

### 16.2 真机证据

1. **v1 → v2 迁移（真实旧库 99 条消息）**：
   - 升级前快照：`PRAGMA user_version=1`，messages 9 列，99 条（wxid_lj6mn43zqmhi29 98 + 群 1）；
   - 安装 App 1.5.0 首次启动后：`user_version=2`，12 列（新增 msg_type/media_path/media_md5），**消息数仍为 99**（旧数据保留；旧行 `msg_type` 默认 text、media_* 为 NULL）；
   - SQL 语法另用 sqlite3 对 v1 schema 模拟执行迁移 ALTER + v2 新建 schema，均通过。
2. **媒体落库**：真实桥接注入图片事件（`image_md5=feedc0de…`）与文本事件 → `GET /v1/debug/media/history` 返回 `msg_type=image、media_path=/data/user/0/com.wechatai.app/cache/media/img_feedc0de….jpg、media_md5=feedc0de…`；再注入表情事件后 history=2（image+emoji）；拉取 DB `messages` 表同样可见对应行。
3. **C4.4 重识别**：
   - 事件处理时已写 C4.1 缓存 → `POST reanalyze {"limit":5,"force":false}` → `{"scanned":1,"processed":1,"cache_hits":1,"api_calls":0,"failures":0,"missing":0}`；
   - `{"limit":1,"force":true}` → `api_calls:1`，Mock vision 计数 +1；
   - 图片+表情两条 → `{"scanned":2,"processed":2,"cache_hits":2,"api_calls":0}`。
4. **重启持久化**：`am force-stop` → 重启 App → history 仍返回相同媒体行，`reanalyze` 仍 `cache_hits=1/api_calls=0`（C4.1 缓存来自 DB kv）；ping engine=ready。
5. **回归**：1.5.0 上文本/图片/表情均正常回复；C3 重发文本返回 `reply.media` 1 项（kind=emoji、b64 非空）正常。
6. **说明**：全部使用 Mock LLM/视觉 + 合成事件（无需真实 Key）；验证用的 DB 副本与微信原图样本已在结束后删除（仓库外不保留用户数据）。

**结论**：C4.2/C4.4 通过：旧库自动迁移且不丢数据，媒体元信息随 L0 落库，历史媒体可按需重识别（优先命中 C4.1 缓存、force 可强制刷新），App 重启后数据持久；插件零改动、协议不变（debug 接口不参与插件协议）。



---

## 17. P1/P2 修复记录（2026-11-27，代码审查 2026-11-27 后续迭代）

**背景**：按 `reports/code-review-20261127.md`（当前工作区未留存）（只读审查报告，未跟踪）修复 P1 的 P1-1/P1-2/P1-4（P1-3 属发布准备期，本次不做）与 P2-1/P2-2/P2-5/P2-6/P2-7，另处理 P3-9/P3-13 与文档同步。**本次不部署、不改设备、不采集真机数据**：只改代码 + 跑 JVM 单测/harness（红线 9）。

**环境**：同 §1（JDK 17.0.12 / Gradle 8.9，命令见 §2）。基线（动手前实跑）：`git log` HEAD `4a9cccb`，工作区仅 `reports/` 与任务提示词未跟踪；`./gradlew :app:testDebugUnitTest --rerun-tasks --no-daemon` = **124/124**；`bash test/plugin-harness/run.sh mock` = **67/67**。

### 17.1 修复清单（问题编号 → 改动 → 测试证据）

| 编号 | 改动文件 | 一句话说明 | 测试证据 |
|---|---|---|---|
| **P1-1** | `BridgeController.kt`、新增 `core/config/SettingsRedaction.kt`、新增 `SettingsRedactionTest.kt` | debug state 的掩码从 3 个补到 **4 个**（`provider.apiKey`/`vision.provider.apiKey`/`search.apiKey`/`bridge.token`），掩码逻辑抽为纯 JVM 对象 | `SettingsRedactionTest` 4 项：四个字段均无明文、格式 `abcd****wxyz`、短/空 Key 回落 `***`、非密钥字段保留 |
| **P1-2** | `core/media/MediaFetcher.kt`、`MediaFetcherTest.kt` | `instanceFollowRedirects=false`；3xx 手动解析 `Location`（`URI.resolve` 处理相对地址）并**重新过白名单**，最多跟随 1 次，最终仍只接受 2xx | `MediaFetcherTest` 5 → **12** 项：302→`127.0.0.1` 返回 null 且**不发起第二次请求**、非腾讯域拒绝、白名单域跟随成功、跳数超限放弃、相对 `Location` 解析、3xx 无 Location/404/空 body 均失败 |
| **P1-4** | `AgentStore.kt`（`pruneSeenEvents`/`trimVisionDescs` 默认空实现）、`WeChatAiDb.kt`、`InMemoryAgentStore.kt`、新增 `core/memory/KvRetention.kt`、`AgentEngine.kt`、`AppContainer.kt`、新增 `KVRetentionTest.kt` | a) `clearContactData` 补删 `media_last_*`/`last_consolidated_*`/`mute_*`（键名 Kotlin 侧拼接、值走参数绑定）；b) `seen_event_*` 7 天 TTL 清理，引擎内存字段 **24h 节流**；c) `vision_desc_*` 上限 **500**，写入成功后按 rowid 近似写入顺序裁剪 | `KVRetentionTest` **7** 项 + `AgentEngineTest` **2** 项（过期键被清、未过期保留、24h 节流生效、其它前缀不受影响） |
| **P2-1** | `BridgeController.kt`、新增 `core/bridge/EventGate.kt`、新增 `EventGateTest.kt` | 去重预检前移到 `handlePluginEvent` 的 `allowRate`/`resolveMedia` **之前**（命中即 `{ok:true,action:skip,reason:duplicate}`）；引擎内仍是权威写入点 | `EventGateTest` **5** 项：同 event_id 二次投递 fetcher 调用 **0** 次、限频额度不二次扣、`media_last_<talker>` 的 at 不变；文本路径无媒体时 `mediaPath` 仍为 null |
| **P2-2** | `core/agent/PromptBuilder.kt`、`PromptBuilderTest.kt` | `buildSystem` 末尾按 `maxPromptChars`（默认 12000）整体截断（保留前 N-1 +「提示词已截断」标记；≤0 视为不限制），设置项/JSON 不变 | `PromptBuilderTest` 8 → **12** 项：超长人设、自我叙事+记忆叠加均 ≤ 上限；短提示词不截断/无标记；边界 |
| **P2-5** | `core/bridge/LocalHttpServer.kt`、新增 `LocalHttpServerTest.kt` | `content-length > 2MB` 直接 **413** `{"ok":false,"code":"payload_too_large"}`（不再截断交 router）；413 后只用 `available()` 丢弃缓冲区残留（不阻塞等待），随后正常关连接 | `LocalHttpServerTest` **8** 项（真实 ServerSocket + 客户端 socket）：413 且**不进 router**、恰好 2MB 仍 200、正常请求 body 完整、超长 header 行 16KB 截断不崩、畸形请求行 400、路由异常响应、响应后连接关闭、query 与 path 拆分 |
| **P2-6** | `BridgeController.kt`、`core/config/Config.kt`、新增 `BridgeAuthTest.kt` | token 比较改 `MessageDigest.isEqual`（任一侧空一律不等）；删除从未生效的 `BridgeConfig.allowRemote`（data class/toJson/fromJson 同步删，无其它引用） | `BridgeAuthTest` **8** 项：错误 token 401、缺/空 token 401、正确 token 200、`authEnabled=false` 放行、空配置 token 免鉴权、`toJson` 不再输出 allowRemote、旧 settings JSON（含多余键）正常解析 |
| **P2-7** | `service/WakeReceiver.kt` | `onReceive` 先校验 `intent?.action == ACTION_WAKE`（常量与 Manifest intent-filter 对齐）；**不加 permission**（插件无法签同权限）、exported 维持现状 | JVM 层无覆盖点（BroadcastReceiver 依赖 Android 运行时）；可选真机只读对比 `adb shell am broadcast` 两种 action，本次未做（不部署/不动设备） |
| **P3-9** | `core/config/Config.kt`、`ui/ModelScreen.kt`、`LlmMultimodalTest.kt` | 删除死字段 `VisionConfig.timeoutMs`（视觉实际超时来自 `provider.timeoutMs`），旧 settings 残留键自然忽略 | `LlmMultimodalTest` 既有往返用例 + 新增「旧 JSON 残留 timeoutMs 仍相等」断言 |
| **P3-13** | `AppContainer.kt` | 视觉缓存注释「DB 仍为 v1」→ v2 | 编译即验证（纯注释） |
| 文档 | `docs/02`、`docs/03`、`docs/04`、`docs/07` | 掩码口径统一为「四个密钥字段」；docs/02:181 与 docs/03 FAQ 的「DB 仍 schema v1/媒体不落库」改为「字节不落库、元信息落库（DB v2）」；下载描述改为「不自动跟随重定向、下一跳重新过白名单、最多 1 次」；`maxPromptChars` 描述与实现一致 | 与代码逐条对照 |

### 17.2 测试计数变化

- **App JVM 单测：124 → 169**（新增 `SettingsRedactionTest` 4、`KVRetentionTest` 7、`EventGateTest` 5、`LocalHttpServerTest` 8、`BridgeAuthTest` 8；扩展 `MediaFetcherTest` +7、`AgentEngineTest` +2、`PromptBuilderTest` +4）。
- **插件 harness：67 → 71**（本次**插件零改动**，仍为 1.3.2 / `c3-media2`；+4 为大响应回归，见 §17.6）。
- 命令与基线一致：`./gradlew :app:testDebugUnitTest --rerun-tasks --no-daemon`（**必须 --rerun-tasks**）、`bash test/plugin-harness/run.sh mock`。

| 测试类 | 项数 | 本次变化 |
|---|---|---|
| `AgentEngineTest` | 35 | +2（P1-4b 过期清理/节流） |
| `CoreTest` | 25 | 不变 |
| `MediaCacheTest` | 19 | 不变 |
| `PromptBuilderTest` | 12 | +4（P2-2） |
| `MediaFetcherTest` | 12 | +7（P1-2） |
| `BridgeAuthTest` | 8 | 新增（P2-6） |
| `LocalHttpServerTest` | 8 | 新增（P2-5） |
| `VisionDescCacheTest` | 8 | 不变 |
| `KVRetentionTest` | 7 | 新增（P1-4） |
| `LlmMultimodalTest` | 7 | 不变（既有用例内加断言） |
| `VisionDescriberTest` | 7 | 不变 |
| `ConsolidatorTest` | 6 | 不变 |
| `MediaPersistenceTest` | 6 | 不变 |
| `EventGateTest` | 5 | 新增（P2-1） |
| `SettingsRedactionTest` | 4 | 新增（P1-1） |

### 17.3 行为变化与红线核对

- 文本链路：字段解析/限频/去重语义未变；去重只是**提前判定**（引擎内的权威写入保留，幂等），重复事件不再二次扣限频、重复下载、后移重发指针。
- SSRF：白名单本身**未放宽**，只收紧了重定向目标；「白名单域 302 → 非白名单」现在会被拒并回落占位（预期取舍）。
- 协议：未新增/修改任何桥接字段，`protocol` 仍为 1；插件零改动；2MB/900KB 等上限未放宽。
- DB：schema 仍为 v2，**无迁移 SQL 变化**；只新增清理路径（DELETE 精确键 / 过期 seen_event / 超限 vision_desc），不改表结构、不删业务数据。
- C4.1/C4.4 语义：只缓存成功且非空描述、失败不缓存、换 provider/model/BaseURL 失效、`force` 才绕缓存等边界均未改动。
- 插件红线：单 worker + `poll(60s)`、不调 `downloadImg`、`Http.java` 分块字节读取均未触碰。
- 未做（按决策点/范围）：P2-4（memory_save 默认值）、P2-8（慢请求保护）、插件 P3-1/P3-2。P1-3 已落地（§17.8）、P2-3 已落地（§17.9）；EncryptedSharedPreferences 仍属 release 准备期。

### 17.4 交付物

- App **1.5.1**（versionCode 9，debug）：`./gradlew :app:assembleDebug` 产物重建为 `dist/WeChatAI-App-1.5.1-debug.apk`（当前工作区未留存）（1.5.0 及更早保留在 `dist/`），sha256 见 `docs/03` §2.1。
- 插件 **1.3.2** 未变（`dist/WeChatAI-Plugin-1.3.2.zip`（当前工作区未留存） sha256 不变）。
- 真机复跑已完成（2026-11-27 23:03–23:22），逐项证据见 §17.5（含 413/401/唤醒 action/表情包真实下载链路/C4.4/C3 与 E2E 33/33）。

### 17.5 真机复跑（2026-11-27 23:03–23:22，App 1.5.1 / 插件 1.3.2，未重推插件）

**环境**：OnePlus PJZ110 / Android 17 / 微信 8.0.65 / WAuxiliary 1.2.7.r1499.4dcd678；Mock LLM+视觉（`tools/mock_llm.py 19090` + `adb reverse`）；桥接 `adb forward tcp:18765`；触发白名单仍仅 `wxid_lj6mn43zqmhi29`。

**安装与数据**：`adb install -r dist/WeChatAI-App-1.5.1-debug.apk` 覆盖 1.5.0 成功；`dumpsys` 显示 versionCode 9 / versionName 1.5.1；`/v1/ping` 返回 `1.5.1`；升级前 107 条消息 / 6 条记忆 / kv 72 键保持不变（覆盖安装不做 DB 动作，`user_version` 仍 2、messages 12 列）。

| 项 | 真机证据 | 结论 |
|---|---|---|
| **1.5.1 升级** | versionCode 9/versionName 1.5.1；ping `version=1.5.1`；数据/DB 结构不变 | 通过 |
| **P2-6 鉴权** | 正确 token → 200；错误 token → 401 `unauthorized`；无 header → 401；空 header → 401；POST /v1/event 错误 token 亦 401 | 通过 |
| **P2-5 413** | `Content-Length: 2097153` → `HTTP/1.1 413 Payload Too Large` + `{"code":"payload_too_large"}`，**未进入 router**（无 request_id）；恰好 2MB（2,097,139B）→ 仍 200 | 通过 |
| **P1-1 掩码** | 临时写入假 Key `tvly-FAKEKEY-…` → `/v1/debug/state` 仅返回 `tvly****cdef`，明文不出现在响应；provider/vision/search/bridge 四字段均掩码；`bridge.allowRemote` 与 `vision.timeoutMs` 已不在输出中 | 通过（随后已还原设置） |
| **P2-1 去重** | 同 event_id 连投两次：首次正常处理（表情包缓存 67B），二次 `{"ok":true,"action":"skip","reason":"duplicate"}`；`media.last_at` 未后移；日志`收到消息`/`表情包缓存成功`各 1 条 | 通过 |
| **P2-7 唤醒** | App 运行中：`am broadcast -a NOT_WAKE -p com.wechatai.app` → 无日志；`-n com.wechatai.app/.service.WakeReceiver`（无 action）→ 无日志；`-a com.wechatai.app.action.WAKE` → `收到唤醒广播: com.wechatai.app.action.WAKE` | 通过 |
| **P1-4 kv** | 真实 DB（v2，kv 77 键）副本上执行实现同款 SQL：7 天 TTL 删过期/留新（合成探针验证）；500 上限裁剪 18 条后=500；`clearContactData` 精确键删 3 个且不误删 `media_last_wxid_other` | 通过（SQL 契约在真实 schema 上成立） |
| **P1-2 表情包真实链路** | 第二账号发表情包 → 插件 `[EMOJI] rawLen=2073 md5=724955b5… urlLen=284 urlHost=wxapp.tc.qq.com` → App `表情包缓存成功: …/img_724955b5….gif · 9850B · gif` → `state.media.last_ok=true` → 视觉 mock 计数 0→1 → 微信侧 `已回复 渚 · 1 段 · 347ms`；**无** `表情包缓存失败（回落占位）` | 通过（收紧重定向未破坏成功路径） |
| **CDN 重定向旁证** | 对 `wxapp.tc.qq.com`/`vweixinf.tc.qq.com` 根路径探测：均为 404 且无 `Location`（无 30x），与真机直连 200 一致 | 佐证 |
| **C4.2 落库** | 真实 emoji 行：`msg_type=emoji`、`media_path=…/img_724955b5….gif`、`media_md5=724955b5…`；`messages` 12 列、`user_version=2`；media_path/md5 最大长度 82/32（无字节入库） | 通过 |
| **C4.4 重识别** | `GET /v1/debug/media/history?limit=5` → 2 条（真实 emoji + 合成 image）；`reanalyze {"limit":3,"force":false}` → `scanned:2 processed:2 cache_hits:1 api_calls:1`；`{"limit":1,"force":true}` → `outcome=api`、mock vision 计数 +1 | 通过 |
| **C3 重发** | 文本「再发一遍刚才那个表情」→ `action=reply` 且 `reply.media` 1 项（kind=emoji、mime=image/png、b64 非空） | 通过 |
| **文本链路回归** | 普通文本、图片占位、表情包后续文本均正常回复；`/v1/debug/consolidate` 正常（摘要/记忆/态度） | 通过 |
| **App E2E** | `python tools/e2e_test.py` → **33/33** | 通过 |
| **自动化基线** | `./gradlew :app:testDebugUnitTest --rerun-tasks` = **169/169**（补缺口后 175/175，见 §17.6）；`bash test/plugin-harness/run.sh mock` = **67/67**（补缺口后 71/71） | 通过 |

**A/B 对照（重要）**：首次跑 e2e 出现 2 个失败（`摘要内容落库`/`记忆内容落库`，均断言「火锅」）。用 `adb install -r -d` 回装 1.5.0 基线复跑，**同样 31/33 且失败项完全相同** → 与本次 P1/P2 改动无关。根因是 `tools/mock_llm.py` 的 `detect_facts` **变量遮蔽**：`for kw, kind, text, tags in rules` 覆盖了函数参数 `text`，判断退化为「关键词是否出现在规则自身文本里」→ 15 条规则恒命中，「火锅」默认分支不可达。已修复（循环变量改名），并同步把 e2e 两条断言改为验证「本会话对话内容（考试）被巩固落库」，修复后 33/33。详见 commit `0cedb24`。

**遗留（非阻塞）**：本轮为缺陷修复迭代，未做真实视觉 API / 真实主模型复测（沿用 Mock）；未重推插件（零改动，仍 1.3.2 / `c3-media2`）。

**说明**：复跑过程中曾把 debug state 中**已掩码**的 token 误回写设置（存储变成 `1239****b467`），已用开测前的原始 settings 备份完整还原 32 位真实 token，并校验 `len=32`、全 hex、`/v1/ping` 正常、插件心跳恢复；无残留影响。
### 17.6 测试缺口补齐（2026-11-27 晚，纯 JVM，无行为变更）

针对审查报告 §4「测试缺口清单」的第 1、3、6① 项补齐两处真实执行证据。

**缺口 3：DB 迁移只有 SQL 契约单测 → 补真实 SQLite 执行**

- 技术选型：新增测试依赖 `org.xerial:sqlite-jdbc:3.46.1.3`（约 14MB），在**真实 SQLite** 上执行迁移 SQL；未引入 Robolectric（其 `android-all` 预置包 151MB，而本项只需 SQLite 引擎，不需要 Android 运行时）。
- 防漂移改造：把建表/建索引 DDL 从 `WeChatAiDb.onCreate` 抽到 `DbSchema`（生产代码行为完全不变，`onCreate` 改为遍历 `DbSchema.CREATE_ALL`）；测试与运行时共用同一份 SQL，不存在两套 DDL。
- 新增 `DbMigrationSqliteTest`（**6 项**）：
  1. `v1ToV2MigrationKeepsAllOldRowsAndAddsColumns`：构造真实 v1 库（messages 9 列 + 99 条旧消息）→ 执行 `DbMigrations.sqlFor(1,2)` → 断言 user_version=2、12 列、**99 条一条不丢**、旧行 `msg_type` 默认 `text` 且 `media_*` 为 NULL；
  2. `migrationIsAdditiveAndDoesNotTouchExistingColumns`：迁移前后逐列比对 9 个旧列的值完全一致；
  3. `migrationSqlIsIdempotentWhenReappliedOrAlreadyV2`：`sqlFor(2,2)` 为空；重复执行同一批 ALTER 被 SQLite 拒绝（证明必须靠版本号避免重复执行）；
  4. `freshV2DatabaseMatchesMigratedSchema`：新建库（onCreate）与「v1 迁移上来的库」messages/kv 列与版本号完全一致；
  5. `newColumnsAcceptMediaMetadataForNewRows`：迁移后新行可写 `msg_type/media_path/media_md5`，与旧行共存；
  6. `productionDdlMatchesDeclaredColumns`：生产建表语句与声明的列清单一致（防两边漂移）。
- **变异验证（证明测试非空转）**：把 `V1_TO_V2` 中一条 ALTER 临时改成 `DROP COLUMN event_id`，5 项立即 FAIL；还原后全绿（`git diff` 确认 `DbMigrations.kt` 无残留改动）。

**缺口 6①：插件 harness 缺大响应回归 → 补 >1MB 响应用例**

- `MockHost` 新增 `replyMode="media-large"`：响应体 >1MB 且含 1,400,000 字符 base64（对应 v1.3.2 修过的「逐字符读响应卡死 worker」的真实场景）。
- `Harness` 新增 4 项（**67 → 71**）：>1MB 响应仍能读完并回复、处理未卡死 worker（≤15s）、超过 b64 上限时不调用 `sendImage`、大响应之后文本链路立刻恢复。
- 红线核对：仅新增测试夹具，**未改 `Http.java`**（分块 `byte[16KB]` + 一次性 UTF-8 解码保持原样），未放宽任何协议上限。

**计数**：App JVM 单测 **169 → 175**（`DbMigrationSqliteTest` +6）；插件 harness **67 → 71**（大响应 +4）。命令同 §2/§3，均**真实执行通过**（`--rerun-tasks`）。

### 17.7 测试缺口补齐（第二批：缺口 4 / 8，2026-11-27 晚）

继续补审查报告 §4「测试缺口清单」的第 4、8 项。均为纯 JVM、无行为变更（一处内部重构，语义不变）。

**缺口 4：`visionCacheKey` 边界（`AgentEngineTest` +4 → 39）**

- `visionCacheKeyRejectsTooShortOrTooLongMd5AndFallsBackToFileHash`：md5 长度 7（<8）与 65（>64）被拒并退化为文件 SHA-256；**严格边界 8 与 64 都应接受**（走 md5 分支）。
- `visionCacheKeyLowercasesAndTrimsMd5`：大写 + 首尾空白归一化为小写后作 key；同一内容换大小写再发 → 命中缓存、不再调 API。
- `visionCacheKeySkipsHashingForOversizedFile`：文件 > 1.5MB（`MAX_VISION_HASH_BYTES`）且无 md5 → **不缓存但照常识别**（用 RecordingCache 断言零写入）。
- `visionCacheKeyIgnoresNonHexMd5ButStillUsesItAsKey`：显式锁定现状语义（key 只校验长度 8..64、不校验字符集），避免未来改动无意改变命中范围。

**缺口 8：限频/并发（新增 `RateLimiterTest` 7 项 + `ConsolidatorTest` +4 → 10）**

- 重构：把 `AppContainer.allowRate` 的滑动窗口实现抽为纯 JVM `RateLimiter`（`@Synchronized` + 每会话队列），`AppContainer.allowRate` 委托给它，**行为完全一致**；额外提供 `countInWindow`/pruneIdle（后者对应审查 P3-10「按 talker 无限增长」的清理入口）。
- `RateLimiterTest`：
  1. 窗口内达上限即拒绝且**不计数**；2. 窗口翻转后恢复；3. 滑动窗口按**逐时间戳**而非固定桶（三条消息跨窗口验证）；4. 不同会话互不影响；5. `maxPerMin<=0` 不限制且不计数；6. **8 线程 × 50 次并发**竞争同一会话额度 → 放行数必须恰好等于上限；7. `pruneIdle` 只清理已滑空的会话。
- `ConsolidatorTest`：`shouldReflect` 此前 **0 覆盖**，补 4 项——关闭人格演化不反思、阈值下限 `coerceAtLeast(3)`（配 1/2 时按 3 生效）、`shouldConsolidate` 下限为 2、只统计 `last_consolidated_*` 游标之后的消息。
- **变异验证（证明测试非空转）**：去掉 `RateLimiter.allow` 的 `@Synchronized`/队列锁 → 只有 `concurrentCallsNeverExceedLimit` 失败（精确命中目标用例），还原后全绿、`git diff` 无残留。

**计数**：App JVM 单测 **175 → 190**；插件 harness **71/71 未变**。均 `--rerun-tasks` 真实执行通过。

#### 17.7.1 收尾：1.5.2 重建与 e2e 脚本修复

- **1.5.2 重建**：本轮有生产代码改动（新增 `DbSchema`、新增 `RateLimiter` 并让 `AppContainer.allowRate` 委托），原 `dist/` 的 1.5.1 APK 已不对应源码，故升 `versionCode 9→10` / `versionName 1.5.1→1.5.2` 并重建 `dist/WeChatAI-App-1.5.2-debug.apk`（当前工作区未留存）（sha256 `d01e2a7fb854ce670dfa591b5653fc4645e4cf8db7b236d80ca3fc349807d24a`，AAPT 校验 versionCode=10 / versionName=1.5.2）；1.5.1 产物保留。
- **行为一致性验证（真机）**：1.5.2 覆盖安装后 `tools/e2e_test.py` = **33/33**（鉴权、回复、工具、巩固、反思、暂停、去重、心跳、插件联调全部通过），证明 `DbSchema`/`RateLimiter` 重构未改变行为。
- **e2e 脚本缺陷修复（国区 Windows）**：`tools/e2e_test.py` 的 `run()` 用 `text=True` 但未指定编码，中文 Windows 下按 GBK 解码 adb 输出的 UTF-8 中文会触发解码失败 → 捕获线程崩溃 → `stdout` 变成 `None` → `read_token()` 抛 `TypeError`，脚本直接不可用。改为显式 `encoding="utf-8", errors="replace"`，并对 `r.stdout` 兜底空串。修复后 `read_token()` 正常读到 32 位 token。
- **未完成**：本轮想在真机上再验一次「`rate_limit_per_min` 调低 → 第 N+1 条 `rate_limited`」的端到端行为，脚本中途把 debug state 里已掩码的 token 回写导致鉴权失败，该用例已放弃（限频逻辑由 `RateLimiterTest` 的 7 项纯 JVM 用例覆盖，含 8 线程并发）；设备设置已用开测前备份完整还原（token 32 位、白名单、rate=20、视觉双开）。

### 17.8 P1-3 备份加固（2026-11-27 晚，**未启动 release 流程**）

审查 P1-3：`allowBackup=true` + `settings_json` 明文含 4 类密钥（provider/vision/search 的 apiKey + bridge.token），备份会把密钥带出设备。本轮只做**加固**，不做 release 打包/签名（用户明确暂缓）。

**做法（保留 allowBackup=true）**：换机/重装仍可迁移人格与记忆，但用两套排除规则把含密钥的 `wechatai_settings.xml`、数据库与缓存排除在云备份/设备迁移之外：

| 文件 | 适用版本 | manifest 属性 |
|---|---|---|
| `res/xml/data_extraction_rules.xml` | Android 12+ | `android:dataExtractionRules` |
| `res/xml/backup_rules.xml` | Android 11 及以下 | `android:fullBackupContent` |

两套口径一致，各 5 条 exclude：`sharedpref/wechatai_settings.xml`、`database/wechatai.db`、`root/cache`、`root/code_cache`、`file/media`（云备份与设备迁移两段都排除，避免漏一个出口）。

**过程中修正的真实缺陷**：初版把缓存写成 `domain="file" path="cache"`——但 `cacheDir` 位于应用私有目录**根下**（`root` 域），不是 `files/`。写错域会让该条规则静默失效。已改为 `root/cache`（`code_cache` 同理），并在测试中锁定「cache 必须用 root 域、不得写成 file 域」。

**守护测试 `BackupRulesTest`（7 项）**：manifest 声明两套规则且 allowBackup=true、两份规则都排除 settings/db、data-extraction 的 cloud-backup 与 device-transfer 两段都排除、规则用 exclude 而非 include 白名单、**所有 domain 都是 AOSP 允许值**、cache/code_cache 归属 root 域、规则与 manifest 中无密钥字面量。

**变异验证**：删掉 `device-transfer` 段里的 settings 排除 → 恰好 `dataExtractionRulesCoverCloudBackupAndDeviceTransfer` 失败；还原后全绿。

**真机验证的边界（如实记录，未把它当作证据）**：
- `adb backup`（已废弃）**不遵守** manifest 的备份配置——实测即使 `allowBackup=false`，它仍把 `sp/wechatai_settings.xml`（2430B）与 `db/wechatai.db`（73728B）原样导出。因此不能拿 `adb backup` 验证排除规则。
- 改用真实备份框架（`bmgr` + `com.android.localtransport`）：`backupnow` 报 Success、logcat 可见 `Calling doFullBackup() on com.wechatai.app` 且**无规则解析错误**，但该 ColorOS 设备的 transport 未落盘该包的数据块（`backing-up/` 下为空、`@pm@` 仅含包名元数据），**无法从数据侧判定排除是否生效**。
- 结论：规则已正确编译进 APK（`aapt2 dump xmltree` 可见 5 条 exclude 与正确 domain）、manifest 属性生效（`aapt2 dump xmltree AndroidManifest.xml` 见 `allowBackup=true` / `fullBackupContent` / `dataExtractionRules`）、domain 取值经 AOSP 允许集校验；**真机端到端备份演练不做结论**，记为待有可落盘 transport 的设备时复验。

**产物**：升 `versionCode 10→11` / `versionName 1.5.2→1.5.3`，重建 `dist/WeChatAI-App-1.5.3-debug.apk`（当前工作区未留存）（sha256 `dd36d15ea49198b9aa30548222f3bbbd6ed1189720c7fb3884d5dd3e44921bba`，AAPT 校验 versionCode=11 / versionName=1.5.3）；1.5.0/1.5.1/1.5.2 保留。

**验证**：单测 **190 → 197**（`BackupRulesTest` +7）；harness **71/71** 未变；1.5.3 真机 `tools/e2e_test.py` = **33/33**。

### 17.9 P2-3 媒体消息不进 L1 + L2 路径实测（2026-11-28）

**决策**：用户确认「媒体消息不进 L1」边界不变，采用比审查原方案更严格的写法——**媒体消息（`msgType != text`）一律不进 L1，不论有没有 `mediaPath`、有没有视觉描述**。

**改动**（`Consolidator.kt`）：
```kotlin
// 之前：只看文本是否精确等于占位串
val peerMsgs = msgs.filter { !it.isSelf && !isMediaPlaceholderOnly(it.text) }
// 之后：类型维度 + 文本兜底
val peerMsgs = msgs.filter { !it.isSelf && !isMediaMessage(it) && !isMediaPlaceholderOnly(it.text) }
```
- `isMediaMessage(m) = m.msgType != "text"`（用 DB v2 的 `msg_type`）；`WeChatAiDb.readMessage` 已把 NULL 兜底为 `"text"`，**v1 旧数据不会被误判成媒体**。
- 保留 `isMediaPlaceholderOnly` 作文本兜底：手工打出字面量 `[图片]` 的纯文本消息仍跳过（方向保守）。

**修掉的真实漏洞**：旧逻辑只认「文本精确等于四个占位串」。一旦插件文案漂移（`"[图片] "` 带尾随空格、新增 `[视频]`），媒体消息会被当成正常文本喂进 L1 提取器——正是这条规则要防的事。

**新增测试 `ConsolidatorTest` +7（10 → 17）**：
1. 媒体消息**无 `mediaPath`** 时也不进 L1；2. 文案漂移（`"[图片] "`、`[视频]`）仍被 `msg_type` 拦下；3. 手工字面量 `[图片]` 仍按文本兜底跳过；4. 旧数据（`msg_type=text`）照常提取不被误判；5. 只有媒体消息时不调用提取器；6. **L2 路径测量**：确认摘要提示词**含** `[图片]`/`[表情包]` 占位、且**不含**视觉描述；7. L1 提示词不含占位。

**变异验证**：把过滤条件改回「只按文本判定」→ 只有第 2 项（文案漂移）失败，还原后全绿。

**L2 实测结论（回答「L2 那条可能记下图片的路径是否真的发生」）**：

- **设备真实数据：无样本可判定。** 当前库 `summaries` 仅 1 条（`wxid_e2e_friend`），且该会话**摘要更新前媒体消息 0 条**（媒体消息都在摘要之后）；其余两个会话无摘要。所以「已发生/未发生」在这台设备的现有数据上**无法证明**。
- **但代码级已确定两个必要条件都成立**：
  1. 摘要提示词走的是**未过滤的全量消息**（`buildSummaryPrompt(previous, msgs, ...)`，`msgs` 没有 `isMediaPlaceholderOnly` 也没有 `msgType` 过滤），而 `transcript()` 只读 `m.text`，媒体消息的 `text` 就是占位串 → **L2 输入里确实有 `[图片]`/`[表情包]`**；
  2. `buildSummaryPrompt` 里**没有任何**关于图片/媒体的约束（源码检索：0 处提及）→ 模型没被要求忽略占位。
- **因此判定**：L2「可能记下图片」的通道**真实存在且未被任何约束阻断**，只是本次样本未触发；Mock LLM 不看占位内容，用 Mock 也无法验证，需要真实模型才能给出发生率。
- **未做（等决策）**：是否在 `buildSummaryPrompt` 加一句「`[图片]`/`[表情包]` 只是占位，不要描述图片内容」的约束。这是**行为变更**（会改变摘要内容），留给用户决定；已记录为待办。

**计数**：App 单测 **197 → 204**；harness **71/71** 未变。

### 17.10 L2 摘要提示词加「媒体占位无内容」约束（2026-11-28，用户确认「加」）

**背景**：§17.9 已确认 L2 有两个必要条件——摘要输入含 `[图片]`/`[表情包]` 占位，且提示词**没有任何**媒体约束 → 模型可能把「对方发过图片」写进 300 字摘要（甚至臆测画面）。用户确认收紧。

**改动**（`Consolidator.buildSummaryPrompt`）：
```
注意：记录中的 [图片]、[表情包]、[语音]、[文件] 只是占位标记，
你看不到图片/表情/语音/文件的任何内容；不要描述或猜测它们的画面与内容，
也不要把「对方发了图片」写成具体事实。
```
- 占位标记统一收敛为 `Consolidator.MEDIA_PLACEHOLDERS`（`[图片]`/`[表情包]`/`[语音]`/`[文件]`），L1 过滤与 L2 提示词共用同一份，避免两处漂移。
- 保留占位进入摘要输入：**不**过滤掉媒体消息，只约束模型如何对待它们（保留「对方发过图片」的对话节奏线索，同时禁止臆测内容）。

**测试**：原「记录现状」的用例改名为 `l2SummaryPromptCarriesMediaPlaceholdersWithExplicitNoDescriptionRule`，断言：占位仍进输入、四个占位标记都被点名、提示词含「只是占位标记」/「不要描述或猜测」/「具体事实」、且**不含**视觉描述（描述从不落库）。

**变异验证**：删掉这两行约束 → 恰好该用例失败；还原后全绿（`Consolidator.kt` 无残留改动）。

**未改**：L1 的「媒体一律不进」边界（§17.9）不变；视觉描述仍只用于当轮提示词、从不写 L0/L1/L2。

**计数**：App 单测仍 **204/204**（用例改造而非新增）；harness **71/71**。

### 17.11 P2-4 记忆写入默认关闭 + 按会话单独控制（2026-11-28，用户确认）

**决策**：`memory_save` 全局默认 **off**（防记忆投毒/被对话诱导固化），并按用户要求做成**可在 UI 按联系人或群单独设置**；关闭采用方案 B——**该会话的全部记忆写入都停**（`memory_save` 工具 + 自动巩固），对话本身照常回复；群聊按会话（`xxx@chatroom`）独立成一个条目。

**实现**：

| 层级 | 位置 | 行为 |
|---|---|---|
| 全局 | `ToolPermissions.DEFAULT_MODES` | `memory_save` → `MODE_OFF`（`memory_search` 仍 `auto`，检索不受影响） |
| 会话级 | `kv` 键 `memory_policy_<talker>` | `"1"`=禁止、`"0"`=显式允许、键不存在=跟随全局 |
| 判定 | `MemoryPolicy.writingAllowed(全局, kv值)`（纯 JVM） | 显式禁止 > 全局；显式允许 > 全局（用户为该会话放行） |
| 工具 | `MemorySaveTool.run` + `ToolContext.memoryWriteAllowed` | 关闭时返回「该会话未开启记忆写入（可在联系人档案里打开）」并记审计 |
| 自动巩固 | `AppContainer.scheduleConsolidation` | 关闭时**跳过巩固**（否则「我关了记忆它还自己记」） |
| 手动巩固 | `POST /v1/debug/consolidate` | 关闭时返回 `{"ok":false,"code":"memory_disabled"}`（防止绕过） |
| 清理 | `KvRetention.contactKeys` | 清空联系人时一并删 `memory_policy_*`（4 个键） |

**UI**：
- 「联系人档案」新增**记忆权限**卡片：跟随全局 / 允许 / 禁止 三态按钮 + 说明（关闭后不写记忆、不更新摘要，已存记忆保留，聊天照常）。
- 「记忆」页联系人列表行内显示红色「记忆已关闭」标记。
- 「工具权限」页补充说明：写入记忆默认关闭，打开后仍可按联系人单独禁止。

**新增 `AgentStore.deleteMeta(key)`**（默认实现 + `WeChatAiDb`/内存实现）：`inherit` 语义要求**删除键**而不是写空串，否则 `stateOf("")` 与「键不存在」虽同为 inherit，但会污染 kv。

**测试**：
- 新增 `MemoryPolicyTest` **10 项**：默认 off、inherit 跟随全局、显式覆盖、状态值往返、群与私聊隔离、工具被拦/放行、全局 off 时授权层先拒、清空联系人删键、`deleteMeta` 真删。
- `AgentEngineTest` **+3**：全局默认 off 判定、会话级覆盖、群独立；另 +1「全局开时巩固能正常写摘要/记忆」。
- `KVRetentionTest` 同步为 4 个联系人键。
- **共 219/219**（原 204 + 15）。

**变异验证**：① 把 `memory_save` 默认改回 `auto` → 3 项立即失败；② 删掉 `AppContainer` 的巩固守卫 → **测试未能捕获**（该守卫在 Android 层，无容器级测试），已在源码注释中标注该缺口，并把契约固定在 `memoryWritingAllowed` 的 3 项引擎测试上。

**真机验证（1.5.4）**：
- 设备 `settings.tools = {}`（未落显式权限）→ 走默认 off。
- `POST /v1/debug/consolidate`（全局 off）→ `{"ok":false,"code":"memory_disabled","message":"该会话已关闭记忆写入"}`。
- 显式下发 `memory_save=auto` → 同一接口返回 `{"ok":true,"summarized":true,...}`，说明开关双向有效。
- 设备无 `sqlite3` 命令，**会话级开关未能在真机上直接注入验证**（需经 UI 点击）；其判定由 10+3 项单测覆盖，UI 路径待下次人工点检。

**e2e 脚本同步**：`base_settings` 的 `tools` 从 `{}` 改为显式 `{"memory_save":"auto",...}`——脚本要验证「巩固产生摘要/记忆」，必须显式打开；否则会得到 `memory_disabled`（这正是新默认生效的证明）。改后 `tools/e2e_test.py` = **33/33**。

**产物**：升 `versionCode 11→12` / `versionName 1.5.3→1.5.4`，重建 `dist/WeChatAI-App-1.5.4-debug.apk`（当前工作区未留存）（sha256 `35fb37184b8a8ebcc601f7d435f7070327f7c66f0e269916a07f7f9cf9b4fc69`）；1.5.0~1.5.3 保留。

### 17.12 P2-8 慢请求保护：视觉超时只收紧到 30s（2026-11-28，用户确认）

**背景**：一条媒体事件端到端 = 视觉识别 + 主模型两段。视觉超时取自 `settings.vision.provider.timeoutMs`（默认 60s，可被用户配到更大），叠加主模型 60s，极端情况单条事件可占用约 2 分钟；插件单 worker 同步等待、App HTTP 池仅 4 线程，连环发图会互相排队。

**设计边界（刻意保守）**：

| 原则 | 说明 |
|---|---|
| **只收紧视觉，不动主模型** | 主模型慢是模型特性，收紧会误伤正常长回复；本次只给视觉加硬上限 |
| **只能收紧，不能放宽** | 实际值 = `min(配置值, 30s)`；配置本就小于 30s 时尊重配置 |
| **失败即降级** | 超时走既有失败路径 → `视觉识别失败（回落占位）`，文字照常回复，不影响主链路 |
| **防御异常配置** | 配置为 0/负数按 30s 处理；过小值抬到 3s 下限（避免必然失败） |

实现：`SlowRequestGuard.effectiveVisionTimeoutMs()`（纯 JVM）；`LlmVisionDescriber` 在构造 client 前用它替换 `provider.timeoutMs`，仅在需要收紧时才 copy 出新的 provider。

**测试 `SlowRequestGuardTest` 8 项（219 → 227）**：
- 纯函数 4 项：120s/60s → 30s、恰好 30s 不变、小于上限时**不得被放大**（10s/5s 保持）、0/负数与过小值兜底、`isVisionTimeoutCapped` 诊断。
- 真实调用路径 4 项（注入 `RecordingTransport` 记录实际 `readTimeout`）：**配置 120s 时实际按 30s 发起**、配置 8s 时保持 8s、失败返回 null 不抛异常且同样走 30s、双开关未开时**不发起任何请求**。

**变异验证**：把 `effectiveVisionTimeoutMs` 换成直传 `config.provider.timeoutMs` → 2 项调用路径用例失败；还原后全绿。

**真机验证（1.5.5，决定性证据）**：
- 架一个 `sleep 35s` 的慢视觉服务，把视觉 BaseURL 指向它、`timeoutMs` 设 120s，注入表情包事件。
- 结果：**事件耗时 30.2s**（服务要 35s 才返回）→ 证明 30s 上限在真机生效，若按 120s 配置会等到 35s 才失败。
- App 日志完整链路：`表情包缓存成功 … 70B · png` → `视觉识别失败（回落占位）` → `回复(Mock LLM, 30092ms)`，**文字照常回复**，降级无损。
- 设置读写路径亦验证：下发 120s 后回读为 120000（配置层），实际使用值由守卫收紧（已还原）。

**未做**：未加「事件级整体 deadline」（比视觉+主模型两段的联合上限），因为它需要跨调用计时且会改变主模型行为；本次只解决视觉这一段最不可控的部分。

**产物**：升 `versionCode 12→13` / `versionName 1.5.4→1.5.5`，重建 `dist/WeChatAI-App-1.5.5-debug.apk`（当前工作区未留存）（sha256 `20c81f34bbd1a88485c589a093f1d8d9b332ba83d9d41a7abc15f20609b088ce`）。

### 17.13 P3-1 插件媒体文件名清洗 + 插件 1.3.3 升版本（2026-11-28，真机验收）

**问题**（审查 P3-1）：`wcaiSendAppMedia` 把桥接响应里的 `md5` 直接拼进文件名 `wcai_send_<md5>.<ext>`。md5 是外部输入（App 下发），含 `../` 时可让写入路径逃出插件缓存目录。App 侧 `MediaCache.sanitizeHint` 早已按白名单清洗，插件侧缺失。

**改动**（`plugin/WeChatAI/src/Bridge.java`，唯一改动的插件文件）：
```java
// 之前
String name = "wcai_send_" + ((md5 != null && md5.length() > 0) ? md5 : String.valueOf(System.currentTimeMillis())) + "." + ext;
// 之后
String hint = wcaiSafeFileHint(md5);
if (hint.length() == 0) hint = String.valueOf(System.currentTimeMillis());
String name = "wcai_send_" + hint + "." + ext;
```
新增 `wcaiSafeFileHint()`：只保留 `[0-9a-zA-Z_-]`、最多 64 字符、清洗后为空则回退时间戳。**用字符循环而非正则**，规避 BeanShell 解释器兼容问题（插件脚本禁忌项）。

**插件升版本（红线流程，三项全做）**：
| 项 | 改动 |
|---|---|
| `info.prop` | `version 1.3.2 → 1.3.3`、`updateTime 20261125 → 20261128`（WA 按 version 缓存已编译插件，不升则不生效） |
| `main.java` | 构建注释 `build 20261126g → 20261128a` |
| `Service.java` | 加载日志构建标记 `c3-media2 → p31-sanitize` |

**harness（67 → 76，+5 项；另 +4 为 §17.6 大响应）**：MockHost 新增可控 `mediaMd5`，注入恶意值 `../../evil dir/a b\\c:d*e?.png` 后断言：恶意 md5 仍能发送、文件名只含安全字符、无目录穿越、**文件仍在 `cacheDir` 内**、清洗后的片段出现在文件名里。

**变异验证**：把 `wcaiSafeFileHint(md5)` 换回直传 `md5` → 「P3-1 恶意 md5 仍能发送」失败（路径穿越导致写文件直接失败）；还原后 76/76。

**真机验收（决定性对照）**：
1. **正常 md5 无副作用**：真实表情包 → `[EMOJI] md5=724955b5… urlHost=wxapp.tc.qq.com` → `wcai_send_724955b5d83037f3322680f5be1711ec.gif · 9850B`，hex md5 清洗后原样保留，微信收到重发。
2. **恶意 md5 被清洗**：App 下发 `md5="../../../evil-p31-probe"` → 插件实际写出 `wcai_send_evil-p31-probe.png · 70B`，日志 `已重发媒体: wcai_send_evil-p31-probe.png`。
3. **未逃逸**：全盘 `find … -name '*evil*'` **只有 1 处**（就在 `Cache/` 内）；`WAuxiliary/` 与上级目录结构完好。若未清洗，文件名会是 `wcai_send_../../../evil-p31-probe.png`，写入点将落在缓存目录之外。
4. 测试残留文件已清理。

**插件加载确认**：强制停止并重启微信后，`plugin.log` 出现 `WeChatAI 微信智能体 v1.3.3 已加载 · 构建 p31-sanitize` —— 版本缓存坑已绕过（未升版本时 WA 会继续跑旧脚本）。

**产物**：`dist/WeChatAI-Plugin-1.3.3.zip`（当前工作区未留存）（9 files，25,189B；1.3.2 保留为历史）。**App 无需改动**（本次只在插件侧），App 仍为 1.5.5。

**红线核对**：未新增脚本线程/定时器；未调用 `downloadImg`；`Http.java` 分块字节读取未动；协议 `protocol=1` 未变、未新增字段；2MB/900KB 上限未放宽；插件仍单 worker + `poll(60s)`。

### 17.14 P3-2 插件清理过期重发媒体 + 插件 1.3.4（2026-11-28，真机验收）

**问题**（审查 P3-2）：C3 重发把待发媒体写成 `cacheDir/wcai_send_<md5>.<ext>`，**发送后从不删除**，长期使用无上限累积（每文件 ≤700KB）。审查当时的顾虑是「`sendImage` 是否异步引用文件未验证，立即删可能导致发送失败」，因此保守起见只记录在案。

**方案（按用户确认的「延迟一段时间 / 下次发送前清理旧的」）**：不做「发完立即删」，改为**下次发送前清理 + 时间窗 + 数量上限**。

| 设计点 | 说明 |
|---|---|
| **不立即删** | 规避 `sendImage` 异步引用未验证的风险：刚发出的文件绝不会被删 |
| **保留窗口 24h** | 只删 `mtime` 早于 24 小时的 `wcai_send_*`；跨轮验证过「上一轮刚发的下次清理时仍在」 |
| **数量上限 20** | 即使都很新也只保留最近 20 个（约 ≤14MB），防刷屏式重发撑爆目录 |
| **原地清理** | 在既有 `wcaiSendAppMedia`（worker 线程）内同步执行，**不新增线程/定时器**（插件红线） |
| **异常静默** | 清理失败只写 trace，绝不影响本条媒体发送 |

实现：`Bridge.java` 新增 `wcaiPruneOldSentMedia()`（遍历 cacheDir → 过滤 `wcai_send_` 前缀 → 按 mtime 插入排序 → 删过期或超量的）；常量用脚本级变量 `WCAI_SENT_MEDIA_KEEP_MS`（24h）/ `WCAI_SENT_MEDIA_MAX_FILES`（20），规避 BeanShell 静态字段限制。

**harness（76 → 80，+4 项）**：
- P3-2 清理后仍能发送媒体；过期 `wcai_send_*` 已被清理；不误删其它缓存文件（`wcai_trace.log` 保留）；**上一轮刚发的文件在下次清理时未被删除**（跨轮验证保留窗口）。

**变异验证（两次，第二次暴露了测试盲区）**：
1. 去掉 `wcaiPruneOldSentMedia()` 调用 → 「过期 wcai_send_* 已被清理」失败；
2. 把保留窗口改成 0 → **首版测试没抓住**。原因：清理发生在写文件**之前**，我最初断言的「刚发出的文件未被删除」恒为真（它根本不在待删列表里）。改为**跨轮断言**（发 A → 再发 B → 验 A 仍在）后，该变异被精确捕获。这条修正本身说明「保守不删新文件」的边界现在被测试锁住了。

**真机验收（1.3.4）**：
- 预置一个 mtime=2026-10-28 的 `wcai_send_expiredprobe.png`（模拟历史残留）。
- 真实表情包 + 「再发一遍」触发清理后：

| 文件 | mtime | 结果 |
|---|---|---|
| `wcai_send_expiredprobe.png`（构造） | 10-28 | **已删除** |
| `wcai_send_041e65dd….png` | 11-26 23:15（超 24h） | **已删除** |
| `wcai_send_d15bfd82….gif` | 11-27 13:17（超 24h） | **已删除** |
| `wcai_send_724955b5….gif` | 当日 03:09（未满 24h） | 保留 |
| `wcai_send_345e2435….gif`（本轮新发） | 12:18 | 正常发出 · 296,324B |

- `Cache/` 从 4 个 `wcai_send_*` 降到 **3 个**、总大小 1.6M；重发本身正常（日志 `已重发媒体: … · 296324B`）。

**插件升版本（三项全做）**：`info.prop 1.3.3 → 1.3.4`、`main.java build 20261128a → 20261128b`、`Service.java` 构建标记 `p31-sanitize → p32-prune`。重启微信后日志确认 `v1.3.4 已加载 · 构建 p32-prune`。

**产物**：`dist/WeChatAI-Plugin-1.3.4.zip`（当前工作区未留存）（9 files，sha256 `787fb647ec6cc5346953a636ee046a674ac22054c7bf50a3c232b55b4023d493`）；1.3.2/1.3.3 保留为历史。**App 零改动**（仍 1.5.5）。

**红线核对**：未新增线程/定时器（清理在既有 worker 线程内）；未调 `downloadImg`；`Http.java` 分块读未动；协议未变、未新增字段；2MB/900KB 上限未放宽。

### 17.15 审查遗留补齐记录（2026-11-28，测试缺口 5 项 + 文档不一致 2 项，App 1.5.6）

**来源**：`reports/code-review-20261127.md`（当前工作区未留存） §4「测试缺口清单」与 §5「文档不一致清单」的**残留项**（P1/P2/P3 主体修复见 §17.1~§17.14）。本轮共 6 项（G1~G6），逐项独立 commit；除 G6（P3-8，改 App 生产代码并升版 1.5.6，**已获用户确认**）外均为纯测试/脚本改动，无行为变更。

| 项 | 审查编号 | 改动 | 测试证据 |
|---|---|---|---|
| G1 | 缺口 7 | `tools/e2e_test.py`：#13 心跳后新增 3 个 check——`GET /v1/debug/media/history?limit=5`（200+ok+`media` 数组）、`POST /v1/debug/media/reanalyze`（e2e 下发的 settings **不含 vision 配置** → 断言 400 + `code=vision_not_configured`，即 C4.4「未配置视觉 400」边界；200+六字段分支由 AgentEngineTest C4.4 单测覆盖）、`GET /v1/debug/media/history?talker=wxid_e2e_friend&limit=1`（参数容错）。check() 调用点 34→37、有效断言 33→36，§4 口径说明同步 | **真机复跑通过**（2026-11-28 设备 8d70e509 上线后补跑：**e2e 36/36 全绿**，3 项新 check 逐一 PASS：`code=200 total=0` / `400 vision_not_configured` / `code=200 total=0`；e2e 安装的 APK 即本轮 1.5.6，覆盖安装） |
| G2 | 文档不一致 #9 | e2e `plugin_version` 抽为脚本顶部常量 `PLUGIN_VERSION = "1.3.4"`，事件载荷与心跳两处引用（原失真为 1.0.0，与 `plugin/WeChatAI/info.prop` 一致） | 协议字段可选、向后兼容；语法校验通过 |
| G3 | 缺口 6③ | harness：`MockHost` 新增 `replyMode="media-too-big"`（解码后 700,001 字节的真实形状载荷）+ `Harness` 2 个 check（文字仍发送 / 不调 `sendImage` 且 worker 存活）；与 `media-large`（1.4M 字符占位串触发字符上限）是不同语义载荷，未合并 | **harness 80→82**；变异验证：把 `Bridge.java` 的 900,000 字符门与 700,000 字节门同时关掉 → 新 check FAIL（sendImage 被调用）→ 还原全绿 |
| G4 | 缺口 1 剩余 | `LocalHttpServerTest` 新增 2 项：①并发 4 连接（与服务端 `newFixedThreadPool(4)` 等规模，4 个不同长度 body 并发，各自响应回显自己的长度=不串包，router 恰收 4 个请求）；②慢客户端（只发半个请求行挂起）不阻塞其它连接（完整请求 <5s 拿到 200，远小于 soTimeout 15s） | **App 227→229**；变异验证：服务端池临时改 1 → 慢客户端用例 FAIL（请求排在 15s 挂起连接之后、客户端 10s 超时）→ 还原 |
| G5 | 缺口 3 剩余 | `DbMigrationSqliteTest` 新增 2 项：①真实 SQLite 模拟「v2 库被旧版 App 打开」——onDowngrade 等价动作（空实现 + 框架置 `user_version=1`）后断言 101 行（99 旧+2 媒体）不丢、12 列仍在、媒体元信息逐字段保留、旧版按显式列名读旧行正常；②`WeChatAiDb.onDowngrade` 源码契约——片段内不得出现 drop/delete/alter/execSQL/rebuild（含注释） | **App 229→231**；变异验证：onDowngrade 里加 `DROP TABLE messages` 注释 → 契约用例 FAIL → 还原 |
| G6 | P3-8 / 文档不一致 #10 | `PluginDeployer` 删硬编码 `VERSION="1.0.0"`；新增纯函数 `parseVersion(infoPropText)`（按首个 `=` 精确匹配 `version` 键，空值→null）与 `bundledVersion(context)`（读 `assets/waplugin/WeChatAI/info.prop`，preBuild 从真插件目录同步；读不到回退 `"unknown"`，不回退旧版本号）；`deploy()` 写出的 VERSION 文件与 `exportZip()` 的 zip 名都改用它 | **App 231→233**（+2：assets 副本与仓库 `plugin/WeChatAI/info.prop` 版本一致性防漂移契约 + `parseVersion` 边界；比任务预估的 +1 多 1 项，因防漂移契约单独成测） |

**G3 附带发现（数学事实，已写入夹具注释）**：`Bridge.java:467` 的「解码 >700,000 字节」分支对**合法 base64 输入不可达**——900,000 字符上限内最多解出 675,000 字节；而 700,001 字节必然编码为 933,336 字符（>900,000，先被字符门拦截）。该分支属防御性深一层；夹具锁定的是用户可见结果（>700KB 媒体绝不被发送、文字照发、worker 不崩），若未来字符上限放宽超过 933,336，同一夹具自动落到字节门。本轮**未改插件源码**（插件保持 1.3.4）。

**计数变化**：App 单测 **227 → 233**（G4 +2、G5 +2、G6 +2）；harness **80 → 82**（G3 +2）；e2e check() 调用点 **34 → 37**（有效断言 **33 → 36，2026-11-28 真机复跑 36/36**，见 G1 行）。

**行为变更（仅 G6）**：App 内「一键部署」写出的 VERSION 文件内容、「导出插件包」的 zip 文件名从 `1.0.0` 修正为内置插件实际版本（当前 1.3.4）。WAuxiliary 按 `info.prop` 的 version 缓存编译产物，VERSION 文件仅记录用途，无兼容性影响。随本项升版 **App 1.5.6（versionCode 14）**，APK `dist/WeChatAI-App-1.5.6-debug.apk`（当前工作区未留存） sha256 `ccf3cffb59d26bfaae156aadad22d1598e34b19081cf4825949b8aba3dad55b0`（AAPT 校验 versionCode=14/versionName=1.5.6），`docs/03` §2.1 表与 `tools/install_on_target.sh` 默认 APK 已同步。

**红线核对**：插件零改动（G3 只改 harness 夹具，未触发升版本流程）；协议/DB schema 未变；2MB/900KB/700KB 上限未放宽；`onDowngrade` 空实现语义未动（仅测试）；触发白名单未动；无 Key/token 落仓库；`reports/` 保持未跟踪未提交。

**审查报告条目 → 状态登记**（原报告在 `reports/`，未修改；登记于此）：
- 缺口 1（LocalHttpServer 并发/soTimeout）→ **已解决**（G4；解析/413/超长 header 等已在 §17.6 前 P2-5 覆盖）
- 缺口 3（onDowngrade 2→1）→ **已解决**（G5；onUpgrade 真实 SQLite 已在 §17.6）
- 缺口 6③（解码 >700,000 字节拒绝）→ **已解决**（G3；并确认该分支为防御性深一层、对合法 base64 不可达）
- 缺口 7（e2e 未覆盖 C3/C4 debug 路由）→ **已解决**（G1，真机复跑 36/36）
- 文档不一致 #9（e2e plugin_version 失真）→ **已解决**（G2）
- 文档不一致 #10 = P3-8（导出 zip/VERSION 版本失真）→ **已解决**（G6，App 1.5.6）

### 18 模型页改版：语言模型配置库 UI（2026-11-28，App 1.6.0）

**需求**（用户任务 1，UI 与操作逻辑修改第一项）：语言模型第一级仅保留已保存配置项 + 添加/编辑；添加/编辑页含接口格式选项框、API Key、Base URL、供应商名称备注、获取模型列表按键；模型列表按 Key+URL 自动获取、勾选进入配置；上下文与思考等级预填预置数据且保留修改窗口；保存后列表显示 `供应商备注_模型备注`。

**实现**（App-only，插件/协议/DB 零改动）：

| 模块 | 内容 |
|---|---|
| 数据 | `ModelProfiles.kt` 新增 `ModelProviderProfile`/`ModelProfileEntry`/`ThinkingLevel`/`ModelPresets`；`AppSettings.modelProfiles`（settings_json 可选字段，旧 JSON→空列表）；`provider` 仍为「当前使用」权威配置（引擎零改动），「设为使用」时拷贝（name=供应商备注_模型备注，temperature/maxTokens/timeoutMs 保留现值） |
| 拉列表 | `core/llm/ModelListClient.kt`：OpenAI `GET {base}/models`(Bearer)、Anthropic `GET {base}/v1/models`(x-api-key+version)、Gemini `GET {base}/v1beta/models?key=`（去 `models/` 前缀、仅 generateContent）；非对话模型过滤（embedding/dall-e/whisper/tts/moderation/sora/davinci/babbage/curie）；失败以 error 返回不抛异常 |
| 预置 | `ModelPresets`：按模型名启发式（deepseek 64K、claude 200K、gemini 1M、kimi/moonshot 按档位、qwen-long 10M、glm-4-long 1M、gpt-5 400K、o 系列 200K…未命中 128K）；思考等级 reasoner/r1/o1-o3-o4/qwq→高、thinking/glm-4.5+/qwen3→中，其余关闭；全部可改 |
| UI | `ModelScreen.kt` 第一级重写（配置列表行=标题+格式·上下文·思考副标题+设为使用/●使用中；＋添加配置；生成参数卡片保留为全局、视觉卡片不动）；`ModelEditScreen.kt` 新增二级页（格式/Key/URL/备注/获取列表/勾选/修改窗口 AlertDialog：备注+上下文 K+思考等级四选；保存校验 URL+≥1 模型；已有配置可删除，确认弹窗说明「当前使用不受影响」）；`AppRoot` 加 `model_edit` 路由与标题 |
| 安全 | `SettingsRedaction` 新增第 5 组掩码 `modelProfiles[].apiKey`（debug state 不泄露） |
| 工具 | `tools/mock_llm.py` 新增 `GET /v1/models`（mock-chat/mock-reasoner/text-embedding-mock，后者用于真机验证客户端过滤）；`test/plugin-harness` `ScriptedTransport` 记录 GET headers（+`getHeaders`，向后兼容） |

**自动化**：App 单测 **233→257→277→300**（+24：`ModelProfilesTest` 12 = 预置上下文/思考/格式化/JSON 往返/旧 JSON 兼容/坏 JSON；`ModelListClientTest` 11 = 三格式 URL+鉴权头+解析+过滤+7 类错误语义；`SettingsRedactionTest` +1 = 配置库 Key 掩码）；harness **82/82**（插件零改动复跑）；e2e **36/36**（App 1.6.0 覆盖安装后复跑）。

**真机验证（2026-11-28，设备 8d70e509，App 1.6.0 versionCode 15，Mock LLM+`adb reverse`）**：

| 步骤 | 结果 |
|---|---|
| 第一级 | 空状态提示＋添加按钮→保存后列表显示 **Mock_mock-chat / Mock_infer**（副标题 OpenAI 兼容·128K·思考:关闭/高）；生成参数、视觉卡片保留 |
| 添加页 | 格式选项框（●OpenAI 兼容/Anthropic/Gemini）、Key（掩码圆点）、URL、备注、「获取模型列表」、保存/测试连接 |
| 拉列表 | App→Mock `GET /v1/models` 成功返回 mock-chat/mock-reasoner（**text-embedding-mock 被客户端过滤**）；断连时显示 `获取失败: Failed to connect to /127.0.0.1:19090`（错误路径验证） |
| 勾选+预填 | 勾选后行内显示预填（mock-chat: 备注=模型名·128K·思考:关闭；mock-reasoner: 128K·**思考:高**） |
| 修改窗口 | AlertDialog（备注/上下文 K/思考等级四选，高预选）；备注改 "infer" 确定后行内回显 `备注:infer · 128K · 思考:高` |
| 保存 | 持久化验证（settings_json：id/apiFormat/note/baseUrl/apiKey/models 逐字段，contextTokens=131072、thinkingLevel=off/high）；Snackbar「模型配置已保存」；自动回列表 |
| 设为使用 | provider 同步：name=**Mock_infer**、type/baseUrl/model=mock-reasoner、生成参数保留；debug state 中 provider.apiKey 与 modelProfiles[].apiKey 均 `***` |
| 链路 | 注入真实 `/v1/event` 文本事件 → `action=reply`，engine.provider=Mock_infer、model=mock-reasoner、9ms |
| 编辑/删除 | 回编辑页完整回显（勾选/备注/预置）、「删除配置」确认弹窗（文案含「当前使用中的模型不受影响」）→ 删除后 modelProfiles=0、provider 不变 |
| 环境恢复 | 验证后恢复：provider=MockLLM/mock-model、whitelist=[wxid_lj6mn43zqmhi29]、owner_wxid=''、IME（搜狗/百度）重新启用、验证配置已删除 |

**已知操作注意**（非缺陷）：`input text`/连发 DEL 在中文 IME 下不可靠（拼音联想/丢键），真机 UI 自动化建议先禁用 IME 或人工输入；uiautomator dump 在该 ColorOS 上可能返回陈旧层级，以截屏为准。

**红线核对**：插件零改动（1.3.4 未重推未重启微信）；协议/DB schema 未变；白名单/触发未动；无 Key/token 落仓库（验证用 test-key 为 Mock 约定值）；`reports/` 截图仅本地证据。


### 18.1 模型元数据预填接聚合源（2026-11-28，App 1.6.1）

**背景**：§18 交付后用户反馈「获取的模型上下文与思考等级是错误的」。根因：供应商模型列表接口（OpenAI/Anthropic）只返回 id 列表，不返回上下文/思考元数据，1.6.0 用本地预置表按模型名猜（静态、过时：deepseek 已到 v4.1 1M 而表写 64K、gpt-4.1 实为 1M 而表写 128K、kimi-k2 表写 256K 实为 131072）。

**实现**（App-only，插件/协议/DB 零改动）：

| 模块 | 内容 |
|---|---|
| `ModelMetaClient` | OpenRouter 公开目录 `GET https://openrouter.ai/api/v1/models`（免 Key）；解析 `context_length` + `supported_parameters`（`reasoning`/`include_reasoning`/`thinking` → 支持推理）；跳过 `~` 限速变体、剥离 `:batch` 变体后去重；内存缓存 6h（失败保留旧缓存）；连接 5s/读 8s；**任何失败静默降级（空目录），不阻塞获取列表主流程；不出站任何 Key/用户数据** |
| `ModelMetaResolver` | 纯 JVM 匹配合并：目录 id 末段精确(100)>前缀(80，剩余段须 `.` `-` `_`/数字开头，防 `gpt-4`→`gpt-4o` 误配)>后缀(70)；同分取 id 字典序最小；上下文降级链=**供应商真值(Gemini `inputTokenLimit`)>聚合 `context_length`>预置表**；思考=名字启发式（高/中保持）→目录标记推理且启发式关闭→中 |
| `ModelListClient` | `Result` 携带 `FetchedModel(id, contextTokens)`；Gemini 读 `inputTokenLimit`（1.7.5 起 FetchedModel 不再携带思考档位——思考参数由用户自主配置） |
| ViewModel/UI | 「获取模型列表」并行拉取供应商列表+聚合目录后合并（async/await）；勾选预填上下文回落 `ModelPresets`；`AppContainer` 持有 `modelMetaClient` 单例 |
| 预置表校正 | deepseek 64K→128K、gpt-4.1 128K→1M（作为聚合不可达时的兜底） |

**自动化**：App 单测 **257→277**（`ModelMetaTest` +20：目录解析/变体过滤/软失败/缓存、匹配精确/版本前缀/松前缀拒绝/后缀/确定性 tie-break、合并降级链/思考提升/顺序保持；`ModelListClientTest` 改断言 +Gemini inputTokenLimit）；harness 82/82（插件零改动）；e2e 36/36（1.6.1 覆盖安装后复跑）。

**真机验证（设备 8d70e509，App 1.6.1，Mock 返回真实模型名）**：
- `deepseek-chat` → **160K**·关闭（聚合精确命中 `deepseek/deepseek-chat` ctx=163840；1.6.0 会错填 128K）
- `kimi-k2` → **128K**·关闭（聚合精确命中 `moonshotai/kimi-k2` ctx=131072；1.6.0 预置表错填 256K）
- `deepseek-reasoner` → 128K·高（目录无精确条目 → 预置表回落 + 名字启发式；降级路径 ✓）
- `text-embedding-mock` 被过滤 ✓
- **真实供应商交叉验证**：用户本人随后在设备上以百度千帆（qianfan.baidubce.com v2 兼容端点）拉取并保存 `deepseek-v4.1-flash`，预填上下文 **1048576（1M）** 与 OpenRouter 目录一致（`deepseek-v4.1-flash` 前缀命中 `-1017` 变体）——聚合链路对真实第三方端点生效；该配置为用户数据，保留未动。

**e2e 副作用实录（重要规程）**：`tools/e2e_test.py` 经 `/v1/debug/settings` **整体替换** settings_json——会一并清掉 `modelProfiles`（含用户配置）并改写 triggers。本轮（App 1.6.1）复跑 e2e 36/36 后已恢复 whitelist/owner_wxid/provider，但**用户本人添加的千帆配置被清除且无法复原**（debug state 中 apiKey 仅掩码）。该流程已在 12-04 改为拒绝有用户数据的环境，只面向隔离测试用户，见 §18.10。

**红线核对**：插件零改动；协议/DB schema 未变；聚合源只 GET 公开目录、不带 Key/用户数据；失败静默降级不阻塞主流程；无 Key/token 落仓库。


### 18.2 思考档位接入请求链路（2026-11-28，App 1.7.0）

**背景**：§18.1 后思考等级仍只是配置元信息（不随请求发送）；且聚合目录只返回「是否支持思考」布尔，不区分 low/medium/high/xhigh/max 档位。用户确认做完整方案（枚举+档位表+接入请求）。

**实现**（App-only，插件/协议/DB 零改动）：

| 模块 | 内容 |
|---|---|
| `ThinkingLevel` | 枚举扩展：off/low/medium/high/**xhigh/max**（中文 关/低/中/高/超高/最大）+ rank 序 |
| ~~`ReasoningTiers`~~（**1.7.2 移除**） | 1.7.0/1.7.1 的家族档位表与参数映射（EFFORT_OPENAI/DEEPSEEK_EFFORT/BUDGET_ANTHROPIC/BUDGET_GEMINI/GLM_SWITCH/QWEN_BUDGET/NONE + clamp）**按用户要求整体移除**，改为直传语义 |
| 请求链路 | `ProviderConfig.thinkingParam/reasoningEffort`（1.7.5 起激活时从勾选条目同步；thinkingParam 取值 ""/enabled/disabled，reasoningEffort "" = 不添加）→ `AgentEngine` 两处主链路 `LlmRequest.thinkingParam/reasoningEffort` → **OpenAI 兼容客户端原样注入 `thinking` 与 `reasoning_effort`（无家族改写/无探测）**；**Anthropic/Gemini 原生端点不注入**（思考参数仅对 OpenAI 兼容端点生效）；「测试连接」同样携带两参数。视觉描述/巩固/反思请求不携带（保持现状） |
| UI | 修改窗口对**全部模型统一渲染六档**（关/低/中/高/超高/最大，1.7.2 直传语义）；列表副标题中文档位 |
| 回归红线 | **两参数都未启用（默认/旧数据）时请求体与无思考参数完全一致**——`LlmReasoningTest` 逐字段锁定（无 reasoning_effort/thinking/enable_thinking/thinkingConfig，字段集合逐一断言）；档位探测机制已随 1.7.5 撤销 |

**自动化**：App 单测 **277→300→301→284→291→292→282→283**（1.7.2 删除家族档位表；1.7.5 撤销探测后 `LlmReasoningTest` 重写为参数直传断言 8 项：thinking enabled/disabled 原样注入、effort 任意取值透传、双参数独立、默认字段集回归、Anthropic+Gemini 原生端点不注入；`ModelProfilesTest` +旧字段迁移与参数摘要；`ModelMetaTest` 移除思考档位断言）；harness 82/82（插件零改动）。

**真机验证（设备 8d70e509，App 1.7.0，Mock 1.7.0 含 gemini `:generateContent` 端点与多家族模型名）**：
- provider=model=gpt-5、thinkingLevel=high → 注入真实事件 → mock 请求日志请求体含 **`"reasoning_effort": "high"`**，无 GLM/Qwen 字段（端到端：配置→激活→引擎→客户端→HTTP）
- thinkingLevel=off → 请求体 keys 仅 `max_tokens/messages/model/stream/temperature`，**无任何 reasoning 字段**（回归红线 ✓）
- **DeepSeek 家族修正（App 1.7.1）**：provider=model=deepseek-v4.1-flash → 注入事件 → mock 请求日志 **reasoning_effort 序列 ['low', 'max']**（low/max 两档端到端 ✓；off 不发送、medium→clamp high 由单测锁定）
- **直传简化（App 1.7.2）**：`glm-4.6`+超高 → 请求体 **`"reasoning_effort": "xhigh"`** 原样透传（1.7.1 会改写为 thinking.type，1.7.2 起不再改写）；`deepseek-v4.1-flash`+低 → `"reasoning_effort": "low"`；均无 thinking/enable_thinking 家族字段；off/空回归不变
- **档位探测（App 1.7.3/1.7.4）→ 已撤销（1.7.5）**：探测+对照组机制（1.7.3 逐档 HTTP 探测、1.7.4 对照组假档位防「静默忽略」虚报）按用户要求于 1.7.5 整体撤销，改为思考参数自主配置（见下）
- **思考参数自主配置（App 1.7.5；1.7.6 thinking 加 disabled）**：修改窗口 = ①`thinking` 参数三态选择（不添加/enabled/disabled，请求体 `thinking: {"type": <值>}`，对应 GLM 等）；②`reasoning_effort` 参数开关 + 取值输入（快选 off/low/medium/high/xhigh/max、可手输任意值，请求体原样直传）；两参数独立、按模型条目保存、激活同步、默认都不添加 → 请求体与无思考参数完全一致；旧字段自动迁移（thinkingLevel 非 off → reasoningEffort；thinkingEnabled=true → thinkingParam=enabled）。真机：deepseek-v4.1-flash + thinkingParam=disabled + effort=low → mock 请求体含 **`thinking: {type:disabled}` 与 `reasoning_effort: "low"`**；默认态两字段均无（回归 ✓）
- 设备现场已恢复（provider=MockLLM/mock-model、thinkingLevel 空、whitelist/owner/token 原样）

**红线核对**：插件零改动；协议/DB schema 未变；默认档请求体字节不变（单测锁定）；档位/预算映射集中在 ReasoningTiers；无 Key/token 落仓库。

### 18.3 视觉模型配置 UI 改版（2026-11-28，App 1.7.7）

**需求**：视觉配置的「启用视觉」与「同意上传图片」两开关合并为单个开关；第一级视觉卡片保留合并后的「启用视觉」+「复用语言模型配置」两个按钮；其余配置项复用语言模型编辑页（ModelEditScreen）改版后的 UI。

**改动（App-only，插件/协议/DB 零改动，引擎零改动）**：

| 文件 | 内容 |
|---|---|
| `Config.kt` | `VisionConfig` 新增 `withMergedSwitch(on)`（开=enabled/consent 同步置 true、关=同步置 false）与 `mergedSwitchOn`（显示态=`enabled && consent`）；**数据模型/JSON/`isConfigured()` 不变**——隐私红线不变（仍双开才上传） |
| `MainViewModel.kt` | 新增 `setVisionEnabled(on)`（合并开关唯一写入口，toast 提示）与 `saveVisionProvider(provider, maxTokens)`（只保存 provider/maxTokens，不触碰开关）；`testVisionConnection` 未配置文案去掉「勾选同意」措辞 |
| `ModelScreen.kt` | 视觉卡片重写：说明文字 + 配置摘要行（标题=provider.name，副标题=`格式 · 模型 · maxTokens tokens` 或「未配置 · 点击录入」，点击进入二级页）+「● 启用视觉」合并开关 +「复用语言模型配置」按钮（拷贝主模型 type/baseUrl/apiKey/model，保留视觉侧 temperature=0.2/maxTokens=900/timeout=60s，name=视觉模型）；原平铺表单（格式三选/URL/Key/模型/Tokens/保存/预设）全部移除 |
| `VisionEditScreen.kt`（新增） | 「编辑视觉模型」二级页，复用 ModelEditScreen 结构：①接口与密钥（格式三选/URL/Key/名称备注）；②模型列表（「获取模型列表」+**单选**勾选，已选项显示聚合上下文预填信息仅供参考；拉取失败时已选项仍可见）；③视觉参数（视觉最大 Tokens + DeepSeek Flash 预设 + 建议 ≥900 提示）；底部「保存配置」（校验 URL 非空+已选模型，同语言模型页）与「测试视觉」（先静默保存再测试，停留页面）；保存不改动 enabled/consent |
| `AppRoot.kt` | 新增 `vision_edit` 子页路由与标题「编辑视觉模型」；ModelScreen 增加 `onOpenVisionEdit` 回调 |
| `VisionConfigTest.kt`（新增 6 项） | 合并开/关同步置位、不改 provider/maxTokens、旧数据 enabled=true/consent=false 显示为关且打开后双 true、`isConfigured` 仍要求双开+provider 完整（红线回归）、JSON 往返仍保留双字段 |

**自动化**：App 单测 **283→289**（+VisionConfigTest 6）；harness **82/82**（插件零改动）；插件包重构建无差异（1.3.4 不变）。

**真机验证（设备 8d70e509，App 1.7.7 覆盖安装，数据保留；原截图目录 `reports/ui-177/` 当前工作区未留存）**：
1. **配置跨升级保留**：vision.enabled/consent=true、deepseek-flash @ api.deepseek.com、modelProfiles 2 条（千帆/DeepSeek，用户重填的真实 Key）完好。
2. **视觉链路回归（真实 DeepSeek API）**：注入合成「白底蓝色三角」PNG 事件（talker=wxid_e2e_friend，不经插件、不发真实微信）→ `图片缓存成功 img_bff902ee….png · 371B` → `视觉识别成功: 蓝色三角形…背景为纯白色`（准确）→ 主模型正常回复（3021ms）；`/v1/debug/state.vision`: requests=1, api_calls=1, failures=0。
3. **UI 结构**：第一级视觉卡片=摘要行（「视觉模型 · OpenAI 兼容 · deepseek-flash · 900 tokens」）+「● 启用视觉」+「复用语言模型配置」，平铺表单已移除；点摘要行进入「编辑视觉模型」二级页（三卡片齐全、已选模型预填、保存/测试视觉在底部）。
4. **合并开关联动**：点开关关 → `/v1/debug/state` vision.enabled=false **且** consent=false（同步置位）；再点开 → 双 true，按钮恢复「● 启用视觉」。

**追加修复 2（App 1.7.9，Typography 固定颜色清理）**：按用户要求移除 `AppTypography` 全部固定 `color`（6 个样式）——这是 1.7.8 Snackbar 白字事故的根因。外观 1:1 保持：33 处无显式色的 `bodySmall/labelSmall` 提示文本自动扫描后显式补 `WcaiMuted`（多行调用 1 处补丁语法错误已修），对话框 1 处 `bodyMedium` 补 `WcaiText`；白色正文类从 `LocalContentColor`（onBackground/onSurface=WcaiText）继承不变；按钮/输入框/导航栏颜色链路（labelLarge/label colors/NavigationBarItemDefaults）不经过被清理的样式，不受影响。真机核对首页（KeyValueRow/StatTile 灰标签）、模型页、视觉编辑页、人格页、设置页与 Snackbar（仍白底黑字）截图均与 1.7.8 一致（`reports/ui-177/v179_*.png`）；无功能/协议/DB 变更，单测 289/82 不变。

**追加修复（App 1.7.8）**：用户反馈保存配置时底部白色横幅（Snackbar）文字为白色、可读性极差。根因：默认 Snackbar 容器取 `inverseSurface`（浅色），且全局 `Typography` 把 `bodyMedium` 颜色固定为浅色 `WcaiText`，Snackbar 内部 `Text` 的样式色会盖过 `contentColor` 参数（`style.color.takeOrElse`）——单传 `containerColor/contentColor` 只能改背景。修复：AppRoot 唯一 `SnackbarHost` 改为自定义 content 的 Snackbar（容器显式白色 + 消息 Text 显式黑色，App 全部 toast 走此一处）。真机复验：触发「视觉已启用」toast 截图确认白底黑字清晰可读（`reports/ui-177/snackbar_toast_fixed.png`（当前工作区未留存））；无功能/协议/DB 变更，单测不变 289/82。

**红线核对**：插件零改动；协议/DB schema 未变；`isConfigured()` 双开语义不变（单测锁定）；`SettingsRedaction` 掩码面不变（未新增密钥字段）；模型页语言模型部分未触碰（ModelProfilesTest/ModelListClientTest/ModelMetaTest/LlmReasoningTest/SettingsRedactionTest 随全量基线通过）；无 Key/token 落仓库（文档一律 `sk-…` 占位）。

### 18.4 选项按钮排版修复（2026-11-29，App 1.7.10）

**需求（用户反馈）**：① 模型参数对话框中 thinking 三个选项（不添加/enabled/disabled）单行宽度不够、字符甩到按钮内第二行；② 表示选中/未选中两态的按钮在选中时因「● 」前缀使文字变长产生换行。

**根因**：选中态用 `"(if (选中) "● " else "") + label` 文字前缀实现——选中时文字变长，在 `weight(1f)` 均分的窄按钮里放不下而换行甩字；effort 六选项（off/low/medium/high/xhigh/max）硬塞一行同样溢出。

**修复（App-only，插件/协议/DB/引擎零改动）**：

| 文件 | 改动 |
|---|---|
| `Components.kt` | 新增 `OptionButton(text, selected, onClick, modifier, enabled)`：选中态用**颜色**表达（绿底 `WcaiGreen` + 深色字 + SemiBold），未选中=透明底+边框+浅色字；`maxLines=1 + ellipsis + softWrap=false` 兜底超长标签；`contentPadding` 收窄（水平 8dp/垂直 6dp）适配窄按钮 |
| `ModelEditScreen.kt` | 格式三选（OpenAI 兼容/Anthropic/Gemini）、thinking 三选改 `OptionButton`；effort 六快选项由 `Row` 改 **`FlowRow`**（按内容宽度自然排列、放不下时整按钮换行，不再硬塞一行） |
| `VisionEditScreen.kt` | 格式三选改 `OptionButton` |
| `MemoryScreen.kt` | 记忆权限三选（跟随全局/允许/禁止）改 `OptionButton` |
| `ModelScreen.kt` | 「● 启用视觉」改 `OptionButton("启用视觉", selected=mergedSwitchOn)`；ProfileRow「● 使用中/设为使用」改 `OptionButton("使用中"/"设为使用", selected=active)` |

共替换 8 处「● 前缀」选中态（grep 复核 UI 目录仅剩注释一处）。选中态语义不变：开关仍走 `setVisionEnabled`（合并开关唯一写入口）、`isConfigured()` 双开红线不动。

**自动化**：App 单测 **289/289**；harness **82/82**（插件零改动）。

**真机验证（设备 8d70e509，App 1.7.10 覆盖安装 versionCode 27，数据保留）**：
1. 覆盖安装后 `/v1/ping` version=1.7.10、engine=ready；vision.enabled/consent=true、modelProfiles 2 条、provider=deepseek-flash 全部保留。
2. uiautomator 结构核验：模型页第一级按钮文本=`设为使用`/`使用中`（无●前缀）；编辑页格式三选文本干净；参数对话框 thinking 三选 + effort 六选项（FlowRow 两行布局：off/low/medium/high 一行、xhigh/max 换行）、点击 enabled/medium 切换选中正常；视觉编辑页格式三选、记忆人详情记忆权限三选（跟随全局/允许/禁止）文本全部单行完整。
3. 截图证据 `reports/ui-fix/`（当前工作区未留存）（model_page/model_edit/params_dialog_selected/vision_edit/memory_permission_selected 等 9 张）；视觉模型子代理（GLM-5.3-Flash）逐图审查确认：全部按钮文字单行完整无换行甩字、选中态绿底清晰、无截断省略号 → **排版修复验收 PASS**。
4. 探索过程改动的 `memory_policy_wxid_e2e_friend` 已恢复（删 kv 键回到「跟随全局」），DB 属主修正回 u0_a181、user_version=2、74 条消息完整。

**红线核对**：插件零改动（harness 82/82 不变）；协议/DB schema 未变；引擎/数据模型零改动（纯 Compose UI 层）；`VisionConfig` 数据模型与 `withMergedSwitch` 语义不变；无新增密钥字段；无 Key/token 落仓库/文档（截图仅含界面结构，Key 均掩码显示）。

### 18.5 「启用视觉」改标准开关（2026-11-29，App 1.7.11）

**需求（用户指定）**：视觉卡片第一级的「启用视觉」由胶囊按钮（OptionButton 颜色化选中态）改为标准**开关（Switch）**。

**改动（App-only，单文件）**：`ModelScreen.kt` 视觉卡片——配置摘要行（provider 名称/副标题，点击进二级页）与「启用视觉」改为上下堆叠，启用项用既有 `SwitchRow`（左标签 + 右 Material Switch，绿轨道+深色滑块为开）；`onCheckedChange` 直调 `vm.setVisionEnabled(on)`（合并开关唯一写入口不变，`withMergedSwitch` 同步 enabled/consent 的语义与隐私红线零改动）。

**验证**：单测 **289/289**；真机 1.7.11 覆盖安装后——① uiautomator 结构：开关节点 `checked=true clickable=true`，与「启用视觉」标签同行右侧；② **开关联动红线复验**：切关 → `/v1/debug/state` vision.enabled=**false 且 consent=false**（双字段同步），切开 → 双 **true**（用户原配置已恢复开启）；③ 截图 `reports/ui-fix/vision_switch_off.png`（当前工作区未留存） / `vision_switch_on.png`（灰轨道/绿轨道两态）交视觉模型子代理审查确认布局正常。

**红线核对**：插件零改动；协议/DB 未变；`SwitchRow` 复用现有组件（记忆页/模型参数页同款）；`setVisionEnabled` 仍是唯一写入口；无新增密钥字段。

### 18.6 「设为使用/使用中」按钮固定宽度对齐（2026-11-29，App 1.7.12）

**需求（用户指定）**：语言模型列表各行的「设为使用」（4 字）与「使用中」（3 字）按钮宽度随内容收缩，列表各行按钮宽度不一致。

**改动（App-only，单行）**：`ModelScreen.kt` ProfileRow 的 OptionButton 加 `Modifier.widthIn(min = 92.dp)`——按 4 字宽度统一最小宽度，按钮不再随内容收缩。

**验证**：单测 **289/289**；真机 1.7.12 覆盖安装后 uiautomator 实测：两条配置行按钮容器宽度完全一致（均 242px）、右缘对齐（right_edge=1006px）；「使用中」3 字在统一宽度内居中自然。截图 `reports/ui-fix/profile_buttons_aligned.png`（当前工作区未留存）。

**红线核对**：插件零改动；协议/DB 未变；纯 UI 一行改动；无新增密钥字段。

### 18.8 语音 ASR（2026-11-29，App 1.8.0 + 插件 1.4.0）

**当时的需求（现状见 [交接 §7.2](../../../HANDOVER_NEXT.md#3-当前待办与恢复条件)）**：语音消息自动转写为文本注入主模型（同视觉两段式：语音→ASR API→转写注入提示词与当前消息文本）。

**链路（协议 v1 新增可选字段，向后兼容）**：
```
微信语音消息 → 插件 isVoice() → content XML 解析 bufid/voicelength
  → voice2/<bufid前2>/<bufid[2:4]>/msg_<bufid>.amr 读 SILK（微信进程内已解密）
  → WA 宿主 silkToMp3 转 cacheDir 临时 mp3 → base64 → 事件字段 voice_b64/voice_ms
→ App：BridgeJson 解析（≤2,000,000 字符 / voice_ms 1..600_000）
  → EventGate.resolveVoice → MediaCache.storeBytes 落盘（新增 MP3 魔数 ff Ex/ID3；≤1.2MB）
  → AgentEngine.resolveVoiceTranscript（asr.isConfigured 双开红线 + maxSeconds 超长跳过）
  → AsrClient（OpenAI 兼容 POST {base}/audio/transcriptions，multipart：file/model/language=zh）
  → 转写注入 PromptBuilder（语音两态：有转写=听到了内容；无转写=没能转写+禁止编造）+ 当前消息文本「（语音内容：…）」
```

**关键调研结论（探针验证，2026-11-29 凌晨）**：微信语音 = SILK v3（文件头 `02 23 21 53 49 4c 4b 5f 56 33`）；voice2 路径规律 `<bufid前2>/<bufid[2:4]>/msg_<bufid>.amr`；插件进程可读 voice2 文件；WA `silkToMp3` 可用（SILK 5184B→MP3 21696B 实测）；探针曾因 onLoad 主线程 HTTP 报 NetworkOnMainThreadException——正式实现全部在 worker 线程。

**实现**：
| 侧 | 文件 | 内容 |
|---|---|---|
| 插件（1.4.0） | Service.java | isVoice 分流（msgType=voice、占位 [语音]）；XML 解析 bufid/voicelength → job 字段；worker 内 wcaiResolveVoiceFile（voice2 枚举）+ wcaiConvertVoiceToMp3Base64（silkToMp3→base64，>2MB 拒、>1.5MB 拒、临时 mp3 即删）；失败回落占位（语音文件未找到/转码失败日志） |
| 插件（1.4.0） | Bridge.java | wcaiDispatchToApp/wcaiBuildEvent 加 voiceB64/voiceMs 参数；事件可选字段 voice_b64/voice_ms |
| App（1.8.0） | Models/BridgeJson/EventGate/AppContainer | ChatEvent.voiceB64/voiceMs + MSG_TYPE_VOICE；解析上限；admit 加 resolveVoice；resolveVoice 落盘（MediaCache sniffMagic 新增 MP3——**修复点：voice mp3 曾因魔数不被识别而静默拒绝**） |
| App（1.8.0） | AsrClient.kt（新增） | OpenAI 兼容 audio/transcriptions（multipart；AsrTransport 注入可测；仅 OpenAI 类型，Anthropic/Gemini 无 ASR 语义） |
| App（1.8.0） | Config.kt | AsrConfig（enabled/consent 双开红线 + provider + maxSeconds=60，withMergedSwitch 同视觉语义）；AppSettings.asr |
| App（1.8.0） | AgentEngine/PromptBuilder | resolveVoiceTranscript（超长跳过日志）；AsrTranscriber 接口注入；PromptContext.voiceTranscript；语音两态提示词 + 当前消息「（语音内容：…）」 |
| App（1.8.0） | ModelScreen/AsrEditScreen/AppRoot/MainViewModel | 模型页新增「语音识别（ASR）」卡片（摘要行+合并开关+复用按钮，同视觉卡片结构）；asr_edit 二级页（URL/Key/名称/模型/上限秒数/保存/Whisper/Groq 预设）；setAsrEnabled/saveAsrProvider |
| App（1.8.0） | SettingsRedaction | 第六组掩码 asr.provider.apiKey |
| mock | mock_llm.py | /audio/transcriptions 端点返回固定转写「明天下午三点记得开会，把材料也带上」+ stats.asr 计数 |

**自动化**：App 单测 **307/307**（+18：AsrClientTest 9——成功/端点拼接/Bearer+表单/HTTP 错误/空 text/空字节/未配置/非 OpenAI/非法 JSON；AsrConfigTest 3——合并开关/双开红线/JSON 往返；CoreTest voice 解析 4；PromptBuilderTest voice 两态 2）；插件 harness **96/96**（+14：voice XML 解析/触发回复/占位文本/voice_ms/voice_b64 转码上报+帧头校验/silkToMp3 调用/downloadImg 护栏/media_path 缺失/回落两态；MockHost 加 silkToMp3 mock、mock voice 目录经系统属性注入）。

**真机验证（设备 8d70e509，App 1.8.0 + 插件 1.4.0 覆盖安装）**：
1. 插件 v1.4.0 已加载（adb root kill + 重启微信路径）。
2. **合成语音事件（真实微信语音 mp3 21814B，经真实桥接 /v1/event）**：
   - 未配置 ASR：`语音缓存成功 img_voice_evt-…mp3 · 21814B · mp3` → 回复走占位态（「语音我这边没听清，方便打字说一下吗？」）——**降级正确**；
   - 配置 ASR → mock（127.0.0.1:19090，http://127.0.0.1:19090/v1，whisper-1）：`语音转写成功(14ms): 明天下午三点记得开会，把材料也带上` → mock stats.asr=1 → 主模型回复「收到！明天下午三点开会，材料我记着了，不会忘。」（还调了 memory_save 存记忆）——**完整链路 PASS**。
3. 验证后设备设置已从备份恢复流程验证（真实 DeepSeek Key 完好 apiKeyLen=35、vision 双开、modelProfiles 2 条）；探针 debug 路由 `/v1/debug/voice/probe` 已移除并重验 307/307；**ASR 配置已按用户提供的 SiliconFlow Key 启用（设备侧，用户实测用）**。
4. **真实 SiliconFlow ASR 实测（2026-11-29，用户提供 Key，只存设备）**：`curl` 直接验证——标准 WAV 200（纯音乐转写空文本）、截短 WAV 200、**WA silkToMp3 产物 mp3 全部 500（24k/16k/长语音三种变体一致）**；Android c2.android.mp3.decoder 同样判该流 CORRUPTED（work failed: 14）→ 结论：**WA silkToMp3 产物为坏流，与服务无关**。
   **修复（App 侧）**：新增 `VoiceWav`（MediaCodec async callback + extractor.readSampleData 帧对齐喂入 + HandlerThread 隔离 + 哨兵值队列——手工切块喂入判 CORRUPTED、同步模式触发 Android 14 "Pending dequeue" 已知 bug、`LinkedBlockingQueue.offer(null)` NPE，三个坑逐一踩过并修复）；`AsrClient.transcribe` 支持 fileName/fileMime；适配器 mp3→WAV→上传。
   **修复后真机验证**：合成语音事件（真实微信语音 mp3）→ `ASR wav 转换成功: 24236B` → SiliconFlow 真实转写成功（探针历史语音转写「别管了。」9.6s；mock 14ms）→ 主模型自然回应转写内容。最终清理版（探针路由已移除）复验通过。
5. **真实语音消息端到端（2026-11-29 13:14，用户用「渚」账号发真实语音）**：插件 `[VOICE] rawLen=4 bufid= voicelength=0`——**真机语音 content 不含 voicemsg XML**（bufid 拿不到）→ **修复（插件 1.4.1）**：① voice2 目录哈希实测修正为 `md5(bufid)` 前 4 位（`md5("34130011...")=3ca5... → voice2/3c/a5/msg_<bufid>.amr`；此前按 bufid 字符直取目录是错的）；② bufid 拿不到时**回退扫描 voice2 取 60 秒窗口内最新 .amr**（递归扫描，worker 线程内）。真机重发验证：`语音回退定位（最新文件）→ 语音本地命中转码 b64Len=63488 → App 语音缓存 47616B → ASR wav 转换成功 285740B → SiliconFlow 真实转写 3402ms：「你要的是这个金斧头还是这个银木头？」→ 主模型自然回应`——**完整端到端 PASS**。
6. UI：模型页「语音识别（ASR）」卡片与 asr_edit 页真机 uiautomator 结构核验齐全（截图 `reports/ui-fix/asr_card_real.png`（当前工作区未留存）、`asr_edit_real.png`）

**红线核对**：协议新增字段全部可选（voice_b64/voice_ms；旧 App 忽略、旧插件不带→App 占位）；`protocol` 仍 1；插件不联网不新增线程（转码在既有 worker，WA 宿主 API）；语音字节只在微信进程（读）与 App 私有 cacheDir（落盘），不落库；ASR 双开红线（enabled+consent，AsrConfig 单测锁定）；`asr.provider.apiKey` 掩码（SettingsRedaction 单测范围）；失败/超长/未配置一律回落占位，文本链路无回归（307/307 既有用例全绿）；真机设置恢复流程遵守「整体替换取值源=原始 XML」教训（真实 Key 完好）。

**本节收尾状态**。真实 SiliconFlow 转写、真实微信专用语音的端到端复测及 ASR 界面结构核对已在上文记录。截图当前工作区未留存。较新的精确归属和分身闭环分别见 [§18.13](2026-12-acceptance.md#1813-12-05-分身真实语音归属及单样本验收)、[§18.14](2026-12-acceptance.md#1814-12-05-分身真实语音自动回复闭环)，故障回退和数字单条复测见 [归档 §0.0-31](../../handover/history-2026-11-to-12.md#31-12-10-分身连续语音asr-503-回退与-6382-复测)。

### 18.9 多用户（应用分身）适配 + 当前消息重复问题修复（2026-11-29，App 1.8.1 + 插件 1.4.2）

**一、用户反馈：分身 AI「我只说了一句，它却说我发了两声」**

复盘证据（分身 user 999，走真实 DeepSeek）：
- 插件日志 `收到消息: 樱尾羽希 → 你好` **仅 1 条**；App 日志同样只有 1 条；
- DB `messages` 表「你好」**仅 1 条**（msg_id=789051）→ **消息本身没有重复，是模型读错了上下文**；
- 直接原因：测试期间注入的合成事件残留在同一会话历史里（上一轮 AI 回的是「收到收到~…」），模型把这声「收到收到」算进了用户本轮发言。

**二、由此暴露的两个真实缺陷（已修）**

1. **时间戳单位未做防御**（`AgentEngine.kt:175` 一带）：
   App 内部一律毫秒，但插件上报的 `create_time` 来自微信、协议未约定单位。一旦同会话混入秒级与毫秒级（实测合成事件为 10 位秒、真机微信为 13 位毫秒）：
   - `recentMessages` / `sortedBy { createTime }` 排序错乱（秒级数字恒小于毫秒级，旧消息会排到新消息之后）；
   - `mergeHistory` 的 `abs(t1-t2) < 2000` 去重判断失效。
   修复：新增 `com.wechatai.app.core.model.normalizeTimestampMs`（<1e11 视为秒并 ×1000，0/负数原样返回），在 `BridgeJson.parseEvent` 的 message 与 history 两处统一归一化。

2. **当前消息去重逻辑不可靠**（`mergeHistory`）：
   原实现用 `out.removeAll { … out.indexOf(it) > out.size - 3 }` —— 在遍历中修改集合且依赖 `indexOf`，条件本身脆弱。而主流程是**先落库当前消息、再读 recentMessages**，因此 stored 里必然包含当前这条；插件侧虽按 msgId 排除，但 `getMsgId()` 为 0 时会漏排。一旦漏排，当前消息会同时出现在 history 与末尾 user 消息里，模型看到重复的一轮（即用户感知的「说两声」）。
   修复：抽出 `isCurrentMessage(msgId, text, createTime)`，**优先按 msgId 判等**，退化到「相同文本 + 时间差 <2s（归一化后比较）」；对 stored 与 pluginHistory 两个来源都过滤；排序也改用归一化后的时间。

**三、测试**

| 用例 | 断言 |
|---|---|
| `normalizeTimestampMsKeepsMilliseconds` | 13 位毫秒原样返回 |
| `normalizeTimestampMsConvertsSeconds` | 10 位秒 → 毫秒，与同刻毫秒值相等 |
| `normalizeTimestampMsLeavesUnknown` | 0 / 负数原样返回 |
| `parseEventNormalizesSecondsToMillis` | message 与 history 的 create_time 均归一化 |
| `parseEventKeepsMillisUnchanged` | 毫秒值不被二次放大 |
| `currentMessageAppearsOnlyOnceInPrompt` | 干净会话下请求体中当前消息**只出现 1 次** |
| `currentMessageNotDuplicatedWhenAlsoInStoredHistory` | 同一消息再次进来时提示词不出现两次 |
| `secondsAndMillisTimestampsDoNotBreakHistoryOrder` | 混用单位时历史仍按「旧→新」入提示词 |

App 单测 **307 → 315 全绿**。

**四、变异测试（确认新用例非空转）**

把 `mergeHistory` 里对 stored 的当前消息过滤删掉（复现原缺陷）后重跑：
**315 项中 2 项 FAIL**（`currentMessageAppearsOnlyOnceInPrompt`、`currentMessageNotDuplicatedWhenAlsoInStoredHistory`）；
恢复代码后回到 315/315 全绿。

**五、真机验证（App 1.8.1，user 999，真实 DeepSeek）**

清空分身对话记录后：
- 干净会话发「你好」→ `你好呀，这么晚还没睡？`（1107ms）——**不再误判「两声」**；
- 同会话再发一次「你好」→ `你好呀～ 刚加上好友吧？我叫小满。…`（964ms）——**仍无误判**；
- 复测后已清空验证数据（messages=0），分身配置（真实 DeepSeek / 视觉 / ASR / 2 条模型配置 / 端口 18766 / 触发关闭 / 白名单主账号）全部保留。

**遗留（非阻塞）**：历史里**已经**被误判污染的会话不会被自动清洗（本次已手工清空分身的）。若其它会话出现类似误判，可用同一方式清 `messages` 表，或等历史自然滚出 `maxHistoryMessages` 窗口。


