# WeChatAI 交接文档（App 1.8.1 / 插件 1.4.7）

> **更新于 2026-12-10**｜App **1.8.1**（versionCode 31）/ 协议 v1 / **DB v3**（contacts 通讯录表，迁移只增表，真机验证不丢数据）
> 当前分支为 `master`，HEAD 以 `git log -1` 为准。12-10 通讯录搜索、排序与隔离真机验收见 §0.0-30。设备操作约束见 §0.0-9。
> **12-10 真机验收通过 5 项**：分身 user 999 的临时独立包完成 4 项同步集成测试和 1 项界面测试，验后已移除临时包。12-08 正式安装的真实好友同步和 DB v3 迁移验收见 §0.0-29。
> **当前交付 APK 为 12-10 原签名构建**（`6f050666…`），已在真机覆盖安装并使用分身现有联系人复核搜索和排序。插件交付仍为 1.4.7（`12232e7f…`）。
> **12-10 分身语音复核**见 §0.0-31。连续两条均完成转写和回复，第二条数字不符。ASR HTTP 503 占位回退通过。随后单独复测 6382，记录了原始转写和分身回复。两轮原配置均已恢复。
> **账号切换及 OEM 迁移真机验收暂缓**，阻塞原因与恢复条件见 §0.0-32。
> 新会话先读 §0.0-9 与 §0.0-17~32，再按任务定点查看源码。续做项目直接复制 §9.1 的提示词，完整代码审查入口见 §10。
> `reports/code-review-20261206.md` 是 12-06 完整审查报告（基线 75264a6；**P1-A/B、P2-A/B/C/D/E、P3-A/B 均已修**，P1-R1/C2/release 按用户决定暂缓）；12-07 修复证据在 `.gradle/review-user/p2bce-p3-20261207/`；**通讯录同步开发证据在 `.gradle/review-user/contact-sync-20261207/`、真机验收证据在 `.gradle/review-user/contact-sync-device-20261208/`**；`reports/code-review-20261203.md` 为更早一轮。`.gradle/review-user/` 只在需要核查本机日志或构建证据时定点读取。

---

## 0.0 近期会话记录（2026-11-29 ~ 12-10）

**前两件事（§1~§4，11-29~12-03）已提交并真机验证；§5~§6（12-03/04）为代码审查 P1 修复与真机部署验证：**

### 1. 应用分身（多用户 user 999）已跑通 —— 新增能力

ColorOS 应用分身里跑**第二套** App + 插件 + 分身微信，与主用户互不干扰。三个关键点（踩过坑，务必先读 `docs/03-installation.md` §4.0）：

| 问题 | 结论 |
|---|---|
| **回环端口在 user 间共享** | 两实例必须不同端口：**user0=18765 / user999=18766**。否则后启动者抢占，先启动者绑不上 |
| **插件硬编码微信号路径** | 原 4 处 `/data/data/com.tencent.mm/MicroMsg` 在分身下必然 `Permission denied`（分身数据在 `/data/user/999/...`）。已改为 `wcaiMicroMsgRoot()` 按 `hostContext.getFilesDir()` 父目录动态解析 |
| **WAuxiliary 双开关** | 分身侧「插件总开关」打开后**必须先重启微信**，单项开关才可用；两者都开 + 重启后 `plugin.log` 才出现 `v1.4.2 已加载 · 桥接 127.0.0.1:18766` |
| **分身白名单语义** | 比对的是消息 **sender**，应填「给分身发消息的人」（主账号 `wxid_43xuohs6jj0t22`）。填成分身自己则真机等于不工作 |

### 2. 修掉一个 P1 真机回归（严重，会影响主用户）

ASR 提交 `c7d6f2c` 误将 voice2 代码块插入 `wcaiResolveOriginalByMd5` / `wcaiResolveImageFileOnce`，引用**不存在的变量 `bufid`**。

- **BeanShell 特性（重要）**：未定义变量抛出的 `EvaluationError` **不会被脚本层 `catch(Throwable)` 捕获**，会冒到 `wcaiWorker` 兜底 → **该条图片消息整条不回复**。
- harness 长期漏检的原因：JVM 上 `/data/data/...` 不存在 → `listFiles()` 返回 null → 循环体根本不执行。
- 已修 + 新增 2 项 harness 护栏，**并用变异测试验证护栏有效**（注入原 bug → 2 项 FAIL；恢复 → 全绿）。

### 3. 修掉「只说一句却说发了两声」

**用户报障的现象与真因不同**，值得记住这个排查路径：

- 插件日志 / App 日志 / DB `messages` **三处都只有 1 条**消息 → **消息没重复，是模型读错了上下文**；
- 真因是我注入的测试数据残留在同一会话历史里（上一轮 AI 回了「收到收到…」），模型把它算进了用户本轮发言。

顺带修了两个真实缺陷（这才是本轮代码价值）：

1. **时间戳单位无防御** → 新增 `normalizeTimestampMs`（<1e11 视为秒 ×1000），在 `BridgeJson.parseEvent` 的 message/history 统一归一化。否则秒/毫秒混用会让 `recentMessages` 排序错乱、`mergeHistory` 的 `<2000` 去重失效。
2. **`mergeHistory` 当前消息去重不可靠** → 原实现 `removeAll{... out.indexOf(it) > out.size-3}` 在遍历中改集合且条件脆弱；主流程「先落库再读 recentMessages」使 stored 必含当前消息 → 当前消息同时进 history 与末尾，模型看到重复一轮。改为 `isCurrentMessage()`（优先 msgId 判等，退化到「同文本 + <2s」），双源过滤。

**基线**：App 单测 **315/315**、插件 harness **98/98**（本轮之前是 307/96）。**2026-12-03/04 审查修复后为 322/113（见 §5）。**

### 4. 已核实但**未改代码**的观察（留给下一轮判断）

- **AI↔AI 循环风险真实存在**：`isSend` 只挡「本机发出的消息」，A 的 AI 回复对 B 是「别人发来的」→ 若两边都开 AI 且白名单互相包含，会无限对话，`rate_limit=60` 只降速不停。**代码里没有任何熔断**（2026-12-04 用户明确决定本轮不修，见 §0.0-5 第 5 条）。当前配置安全仅因主账号 `paused=true` + 插件 `enabled=false`（双重关闭）。**修复批次 2 进行中（见 §5 尾）。**
- **桥接服务可能静默不启动**：强制停止/重启 App 后出现过「App 进程在、18766 无监听」。插件端只报 `ECONNREFUSED`，消息静默丢弃。用户明确表示**本轮不修**。
- **人格 vs 记忆强度失衡**：`basePersona` 为空时人格完全由模型自我叙事主导（`takeLast` 追加式自我强化）；`consolidationEveryMessages=99` 导致记忆几乎不积累，而 `reflectionEveryTurns=2` 让反思每 2 轮跑一次 → **性格在漂、记性不好**。
- **提示词尾部截断风险**：`truncateToBudget` 从尾部截断，被截掉的恰是「不要提自己是 AI」禁令与时间。记忆+摘要填满时（约 5100+ 字）加工具说明易贴近 `maxPromptChars=8000`。
- **`agentName` 没有 UI 入口**（`grep ui/ agentName` 为空），只能改代码或走 debug 接口；但**人格提示词里写名字会覆盖它**（实测模型答「阿蓝」，因 `PromptBuilder.kt:69` 标注「优先级高于上面的自我叙事」）。改名需同时清该会话历史，否则旧名从历史里复活。

### 5. 代码审查 P1 修复（2026-12-03，本轮）

依据 `reports/code-review-20261203.md`，修复三项 P1「发布门槛」，**已提交**（修复批次 1）：

1. **P1-N1 语音跨会话错配**（插件 **1.4.3**，build 20261203a）：删除「全库扫最近 60 秒 .amr」的危险回退（可能把**其他会话的私密语音**上传转写）。现在只接受 bufid 精确推导的 voice2 路径，且多账号目录出现同名文件（歧义）时也拒绝，回落 `[语音]` 占位、不带 `voice_b64`。
   - **⚠️ 副作用（已知、用户已确认接受）**：真机语音 content 实测不含 XML（rawLen=4）→ bufid 拿不到 → **真机 ASR 暂时失效**（只有占位）。harness 113/113 是仿真注入 XML 的精确路径，不代表真机可用。
   - 此处为 1.4.3 历史状态。后续在分身验收了 `getImgPath()` 的消息绑定路径和真实 ASR 闭环，见 §0.0-10/11。缺少可靠绑定时保持占位。
2. **P1-N2 桥接 media_path 信任边界**（App）：`BridgeJson` 不再采信事件里的 `media_path`（保持协议 v1 解析兼容）；`EventGate` 强制先置 null 再只接受 App 解析器产物；新增 `MediaCache.readableFile()`（realPath + 目录包含校验），视觉/ASR/历史重识别/重发四条读取路径全部过闸，**旧 DB 脏路径也被拦**。
3. **P1-N4 全局记忆检索**（App）：`memory_search` 工具服务端固定 `contactId=ctx.talker`，忽略模型传的 `scope:global`；显式共享记忆（contactId=null）仍可查；操作者/debug 入口不变。

**验证**：App 单测 **319/319**（+4，本机独立强制重跑确认）、插件 harness **113/113**（+15 语音归属断言）。dist 插件 zip 已重打包为 1.4.3（见 §3）；真机部署流程 = 逐文件 push（不碰 config.prop）+ 重启微信（**若 App 数据被清过，注意 token 已变，需同步插件 config.prop，见 §0.1 事故教训 ⑤**）。

**修复批次 2（2026-12-04，已提交）**：
4. **P1-N3 VoiceWav MediaCodec 加固**（App-only，插件零改动）：`VoiceWav.decodeMp3ToPcm` 重写——① codec/HandlerThread/extractor 统一由 `finally` 按序释放（closed 置位 → stop → release → quitSafely + 限时 join 2s → extractor.release），configure/start 抛错不再泄漏 codec 与回调线程；② 单一单调总期限（`System.nanoTime`，默认 20s；`decodeMp3ToWav` 多解码器回退**共享同一期限**，且超期不再尝试下一个）；③ **只有收到 EOS 才算成功**——旧实现超时后把截断的部分 PCM 当成功上传，现在超时判定失败回落占位；④ 新增输出校验：实际 PCM 编码必须 16-bit（`KEY_PCM_ENCODING`，WAV 头固定 PCM16）、采样率/声道合法、PCM 块对齐；⑤ 解码输出字节预算 = min(maxSeconds 换算, 32MB 硬上限)，`onOutputFormatChanged` 时按新采样率/声道重算，超限立即失败——旧实现解码后累计字节无上限。`AsrTranscriber.transcribe` 增加 `maxSeconds` 参数（引擎从 `settings.asr.maxSeconds` 透传）。新增 `VoiceWavTest` 3 项（pcmToWav 头字段/双声道块对齐/空 PCM）。
5. **P1-R1 双账号互回熔断——用户明确决定本轮不做**（2026-12-04）。当前防线仍是操作措施：主账号 `paused=true` + 插件 `enabled=false` 双重关闭。**红线：不要在两侧同时开启 AI 且白名单互相包含**（会无限对话，代码里无熔断）。若未来要做，方案见 `reports/code-review-20261203.md` §3 P1-R1（真实送信前按对端消耗有限额度 N=3、持久化、人工复位）。

**批次 2 验证**：App 单测 **322/322**（+3 VoiceWavTest）、插件 harness **113/113**（插件零改动）。

### 6. 真机部署与 VoiceWav instrumented 验证（2026-12-04）

**已完成**：
- App（含批次 1+2 代码）重装到 user0 与 user999；插件 **1.4.3** 逐文件推到两个 user 的插件目录（**config.prop 未触碰**，token 保留）；`dist/WeChatAI-Plugin-1.4.3.zip` 已重建。
- **新增 `VoiceWavInstrumentedTest`（项目首个 androidTest，审查报告测试缺口第 2 条已补）**：真机 **9/9 PASS**。覆盖：合成静音 mp3（自包含夹具，441B/帧 MPEG-1 L3）成功解码+格式断言、WAV RIFF 头、**预算超限拒绝截断输出**（over_budget）、预算内通过、非法/空/缺失文件、非法解码器名回退、连续 5 次解码（资源泄漏回归）、**真实微信语音转码产物（good.mp3，MPEG-2 低采样率）解码成功**——证明 P1-N3 重写没有误杀真实链路。
- gradle 新增 `testInstrumentationRunner` + 3 个 androidTest 依赖（JVM 单测不受影响，仍 322/322）。

**⚠️ 重大事故（本轮引入，Key 已丢失，需用户手工重填）**：验证时误用 `./gradlew :app:connectedDebugAndroidTest`——该任务**跑完自动卸载 App**，把 **user0 与 user999 两侧 App 数据全部清空**：DeepSeek/视觉/ASR 的 **apiKey、modelProfiles（2 条）、会话历史与记忆 DB 全部丢失，无法恢复**（Key 只存在于设备上）。已被清空后恢复的：bridge.token（App 自动生成新值）、provider model/baseUrl、user999 端口 18766/whitelist/白名单主账号（root 写回 settings_json，已逐字段 diff 核对只有预期 3 处改动）。
- **设备数据保护**：现有手机严禁运行 `connectedDebugAndroidTest`、卸载应用或清空数据。确需执行分身 Android 用例时，先用 `assembleDebugAndroidTest` 构建并核对签名，仅同签名覆盖分身测试 APK，使用 `am instrument --user 999` 和独立夹具。需要恢复旧测试 APK 时也只做同签名覆盖。
- 其他真机环境事实：App 重装后 uid 会变（user0 现在是 **u0_a291**，文档旧值 u0_a181/u999_a181 已过时；root 改私有文件前先 `dumpsys package | grep appId` 确认）；`run-as` 的 `--user` 参数要放在包名后（`run-as com.wechatai.app --user 999`）；App 进程读不了 `/data/local/tmp`（SELinux），给 App 送夹具要走 root 拷进私有目录并 chown 对应 uid；`connectedDebugAndroidTest` 期间 App 被卸载会导致 `/sdcard/Android/data/<pkg>` 下 root 建的文件 App 读不了（FUSE）。
- **当前设备状态（2026-12-04 验证完成，含真实账号验证 PASS）**：用户已重填 user999 的语言模型（DeepSeek `deepseek-flash`）与视觉配置（双开）；ASR 仍为空（可接受，真机 ASR 本就受 P1-N1 限制走占位）。**token 不匹配已修复**：数据清空后 App 重新生成了 bridge token，与插件 config.prop 里的旧 token 不一致 → 插件持续 401；已用 root 把 App 新 token 写回插件 config.prop（脚本比对通过，未回显），重启分身微信后插件 **v1.4.3 加载成功 + 「已从 App 同步配置」**。桥接 18766 LISTEN、`/v1/ping` = ok/ready。**合成事件端到端 PASS**：文本（真实 DeepSeek 1113ms，人格正常）；图片（视觉 API 真实调用 1 次 2755ms/751 tokens，媒体缓存成功，主模型回复正确描述图片内容，端到端 3.8s）。**真实账号验证 PASS（用户确认，2026-12-04）**：主账号→分身「渚」真实微信消息全链路（插件采集→桥接→模型→sendText）验证通过。`plugin_last_seen_at=0` 是 App 重启清零内存态 + 微信后台心跳 tick 未轮到，插件→App 通道已由「配置同步成功」证实。验证结束后设备已从 adb 断开。
- **本轮踩坑补充**：① ColorOS 会冻结分身 App（`do_freezer_trap`→端口消失），force-stop + `am start` 拉前台即恢复；② `adb exec-out run-as cat` 取二进制会被截断（4714B→85B），要 su 拷到 /sdcard 再 pull；③ 分身 App 数据清空后 cache/media 目录整个消失，属预期；④ App 的 settings XML 里 token 是 `&quot;` 转义形态，设备端 grep 要用 `&quot;token&quot;:&quot;` 模式。

---

### 7. 12-04 审查遗留修复（离线工作区）

以 `c1af236` 为基线处理 12-03 审查的未修复事项。四项 P1-N 已由前批修复，P1-R1 由用户排除。

- 桥接按规范会话身份串行准入，再去重、限频和解析媒体。接入有总读取期限、有限队列，模型和维护请求各有处理池，停机关闭活动及排队连接。事件自接受连接起最多 150 秒。
- 历史按正消息 ID 和当前落库事件标识匹配。缺 ID 的比较考虑发送者、角色、文本和时间。旧库在截窗、裁剪和取最后消息时间之前统一秒/毫秒，DB 仍为 v2。
- 媒体和视觉描述按完整内容 SHA-256 标识，新媒体原子发布。视觉统计区分缓存命中和 API 尝试。表情下载逐跳验证域名与公网地址，连接已校验的地址并校验 HTTPS 证书。语音控制原始 MP3 和事件体积，转写只进入当前用户消息。
- 巩固每个会话同时只运行一项，结果事务提交。关闭写入、删除联系人和清空数据会作废相关在途结果。提示词预算覆盖系统正文、当前消息、历史和工具结果。
- 记忆巩固、反思、联系人清理和权限开关使用统一入口。手动巩固按结果提示完成、取消、跳过或失败。SQLite 和内存实现统一清理键语义，原生 SQLite 验证了精确删除行数。
- 桥接鉴权在读取正文前执行，敏感调试操作强制鉴权。遗留 `WakeService` 收为非导出，保留插件广播入口并限制唤醒频率。后续真机验收补修本机 Host 校验，允许 ADB 转发使用与设备不同的端口，继续拒绝非回环主机名。
- ASR、文本和视觉调用共用事件剩余时间预算和各自响应体积边界。ASR 限制 multipart、禁止自动重定向并关闭连接。模型及插件错误日志收口到分类或状态，语音转写正文只供当前用户消息使用。备份规则补排除设置备份文件和 SQLite WAL、SHM、journal；真实 OEM 迁移仍待验证。
- 插件源码 1.4.4 继续使用一个消息 worker，队列最多 64 条，排队满 60 秒丢弃。媒体标识与 XML 属性严格校验，微信目录只依据当前宿主 Context。真实 CDN 和 ColorOS 验收见 §0.0-8，后续真实语音归属见 §0.0-10/11。
- `tools/e2e_test.py` 要求显式指定隔离用户、设备与端口，拒绝已有用户数据，使用独立 ADB 映射。离线验证及边界见 `docs/06-testing.md` §18.10。

### 8. 12-05 审查遗留修复真机回归

- 同签名覆盖安装 App 1.8.1 和分身测试 APK。安装前后两套 Android 用户的 App 设置、桥接令牌、插件配置摘要及原数据库状态一致。分身插件 1.4.4 的九个文件均与源码一致，机主插件仍为 1.4.3。分身插件在运行时同步并写回了配置文件，地址、端口、令牌和 16 项下发设置经复核一致。
- 当时 App JVM 343 项通过，插件仿真 134 项通过，分身 Android 整套回归 16 项通过、1 项缺样本跳过。后续补做语音专项测试，9 项全部通过，含此前缺样本项，见 §0.0-10。合成文本和图片走已配置的真实模型，重复投递被跳过，重复图片复用视觉缓存。手机本地 TCP 测试确认截断请求返回 400，业务路由未执行。
- 分身插件在 12:39 成功同步配置，配置复核通过。手机本地独立探针确认，切回微信后 ColorOS 冻结 App，桥接停止响应，发出测试广播后仍然冻结。将同一 App 进程带回前台可恢复。电脑端同期存在 ADB 超时，用户确认线缆未断开。P1-R1 保持排除。详见 `docs/06-testing.md` §18.11。
- 12-05 晚间用户在两个分身界面同时可见时完成真实文本、表情、图片和语音收发，四条均收到自动回复。表情和图片的视觉识别成功，语音按未启用 ASR 路径回复。用户将系统列表唯一显示的 WeChatAI 设为「完全允许后台行为」后，补测分身微信全屏时的真实自动回复，确认通过且体感基本无等待。该项是否覆盖分身尚未核实。同晚 Windows 两种 USB 后端均曾复现在线但数据交换停滞，后续 42 次探测通过，既往故障根因仍待定位。详见 `docs/06-testing.md` §18.12。

### 9. 接续范围与保留现场

- 继续前在同一工作区用 `git status --short --branch`、`git diff`、`git diff --cached` 和 `git ls-files --others --exclude-standard` 核对现场。逐项清单与下一批任务见 §0.0-13，保留现有未提交及未跟踪改动。
- 语音探针只记录字段是否存在、长度和匹配结论。无法证明精确归属时使用 `[语音]` 占位，禁止按近期文件猜测。既有授权只覆盖已验收的专用录音。任何新样本发往 ASR 服务，并将转写交给主模型之前，先征得用户同意。
- 设备侧优先使用分身 user 999。应用及插件真机试验保留用户数据，不在现有设备执行 `connectedDebugAndroidTest`、卸载 App 或清空数据。Android 测试仅覆盖安装匹配签名的测试 APK，使用 `am instrument --user 999` 和隔离夹具。需要录音、发送测试消息或更改手机界面设置时，直接请用户操作。
- P1-R1 继续排除，C2 和 release 打包暂缓。真实 ASR 单样本和自动回复闭环已验收。12-10 连续语音、ASR 失败占位和 6382 单条复测见 §0.0-31。最新账号切换护栏真机验证、独立目标的 OEM 迁移和历史 ADB 超时根因仍待验证。历史 ADB 证据见 `docs/06-testing.md` §18.11/12 和本机 `.gradle/review-user/`。

### 10. 12-05 分身语音精确归属

- 真机 user 999 使用主账号发来的一条专用语音。WAuxiliary 在收信回调和长按同一消息的回调中均提供 26 字符的 `getImgPath()`，以同一正消息 ID 核对两次结果。该标识在当前微信进程唯一打开的消息库所在账号下精确命中同一份 2,775 字节语音，音频文件头有效。同一系统用户的其他账号目录没有该精确候选。`getVoiceMsg()` 未暴露，消息正文和消息来源中均未发现 `bufid`。
- 工作区插件接入该字段。单 worker 检查入队时的登录账号、活动消息库归属、标识一致性和精确文件唯一性。缺失、冲突、归属不明或转码失败时继续使用 `[语音]`。该阶段插件 JVM 仿真 **140 通过、0 失败**。单样本由独立探针验证，随后在 §0.0-11 部署常驻插件。
- 本机证据在 `.gradle/review-user/voice-ownership-999/`。`device-match.log` 仅含字段是否存在、长度及匹配结论，`plugin-harness-updated.log` 为改动后插件仿真结果。转写单独验收，详见 `docs/06-testing.md` §18.13。P1-R1 仍排除，release 暂缓。
- 分身 `VoiceWavInstrumentedTest` 使用同一条录音转出的 MP3，**9 项通过、0 跳过**。用户保存服务配置并关闭自动转写后，按授权用配置的 ASR 服务对同一录音执行一次真实转写，返回内容与预期测试短语一致。匹配签名的原测试 APK 已恢复，App 包与安装前一致，临时探针及音频缓存已清理。ASR 服务配置保留，自动转写保持关闭。证据为 `asr-single-sample.log` 和 `asr-cleanup.log`。

### 11. 12-05 分身真实语音自动回复闭环

- 备份分身 user 999 常驻插件的九个文件，只覆盖与工作区有差异的入口和 `Service.java`，复核九个文件均与工作区一致。配置文件和 App 设置在覆盖前后相同。分身 WAuxiliary 加载 `20261205-voice-owner` 并成功同步。机主插件代码保留原版本。
- 验收前发现机主插件已停用，机主 App 的自动回复仍开启。用户暂停机主 App，复核机主 App 暂停、插件停用后才开始测试。使用分身白名单内的主账号发送一条专用语音。分身记录一条语音事件、一次精确匹配、一次成功 ASR 和一段发送，用户确认原会话只收到一条预期数字回复。ASR 耗时 1,077 ms，App 回复耗时 1,805 ms，插件桥接耗时 1,828 ms。未记录转写正文。
- 分身更新版插件保留，验收后自动 ASR 已关闭，服务配置保留。机主 App 保持暂停，机主插件保持停用。本轮插件仿真 **140 项通过、0 失败**，覆盖归属不明、缺失、冲突和账号间歧义的占位回退。真机闭环未发现转写、桥接或发送失败。P1-R1 继续排除，release 暂缓。
- 证据及可恢复的分身原插件在 `.gradle/review-user/voice-auto-reply-999/`。`deployment.log` 记录覆盖核对，`device-closed-loop.json` 记录脱敏的阶段计数、长度和耗时，`final-state.json` 记录用户确认与开关状态，原文件备份在 `plugin-before/`。详见 `docs/06-testing.md` §18.14。

### 12. 12-05 App 审查改动分批提交

- `5e7e80d` 桥接、鉴权和唤醒入口。独立提交快照 App JVM 328 项通过，包含鉴权 9 项和 HTTP 桥接 15 项。
- `c6235a1` 媒体缓存、CDN 下载与 ASR/模型 HTTP 传输。独立提交快照 App JVM 335 项通过，Android 测试 APK 构建成功。
- `85f5aa8` 事件准入、历史一致性及记忆写入。累计快照 App JVM 343 项通过，Android 测试 APK 构建成功。完整工作区的插件仿真复跑 143 项通过。本轮无测试失败或跳过，未在设备运行 Android 用例。
- 验收记录见 `docs/06-testing.md` §18.16。日志和结构化计数见 `.gradle/review-user/split/`。插件传输与队列、备份规则、E2E 工具及相关文档仍留在工作区。本轮未操作设备。继续排除 P1-R1，release 暂缓。

### 13. 12-05 新对话接续快照

交接时 `master` 的 HEAD 为 `85f5aa8`，暂存区为空。用 `git status --short --branch`、`git diff`、`git diff --cached` 和 `git ls-files --others --exclude-standard` 核对了工作区，共 18 个已跟踪文件修改和 1 个未跟踪文件，详见下表。本节记录改动及其验收状态，未提交内容继续保存在同一工作区。

| 已提交批次 | 进度与证据 |
| --- | --- |
| `92a0ab3` 微信语音的当前账号归属 | 分身已实测 `getImgPath()` 精确绑定、单样本 ASR 和真实自动回复。额外的转码期间账号切换护栏仅经离线仿真。语音专用提交快照插件仿真 123 项通过。见 §0.0-10/11 和 `docs/06-testing.md` §18.13–18.15 |
| `5e7e80d` 桥接、鉴权、请求资源与唤醒入口 | 独立 App JVM 328 项通过，其中鉴权 9 项、HTTP 桥接 15 项 |
| `c6235a1` 媒体缓存、CDN 下载及 ASR／模型传输 | 独立 App JVM 335 项通过，debug Android 测试 APK 构建成功 |
| `85f5aa8` 事件准入、历史一致性与记忆写入 | 累计独立 App JVM 343 项通过，0 失败、0 跳过。debug Android 测试 APK 构建成功。App 三批记录见 `docs/06-testing.md` §18.16，证据在 `.gradle/review-user/split/` |

| 工作区剩余范围 | 文件及改动 |
| --- | --- |
| 插件源码与元数据（5 个已跟踪） | `plugin/WeChatAI/info.prop`、`plugin/WeChatAI/main.java`、`plugin/WeChatAI/src/Bridge.java`、`plugin/WeChatAI/src/Http.java`、`plugin/WeChatAI/src/Service.java`。包括 1.4.4 元数据、历史可选 `msg_id`、2 MiB UTF-8 事件上限与去附件降级、HTTP 读取总期限、有界队列和过期、停用后的发送守卫、唤醒线程去重、宿主媒体路径与 XML 校验、转码上限和临时文件清理。`main.java` 剩余差异为文件末尾换行 |
| 插件仿真（3 个已跟踪及 1 个未跟踪） | `test/plugin-harness/run.sh`、`test/plugin-harness/src/harness/Harness.java`、`test/plugin-harness/src/harness/MockHost.java`，以及未跟踪的 `test/plugin-harness/src/android/content/Intent.java`。新增配置令牌输入、分身路径夹具、队列／停用／唤醒与事件字节预算断言。完整工作区仿真 143 项通过，见 `.gradle/review-user/split/plugin-harness.log` |
| 备份排除（3 个已跟踪） | `app/src/main/AndroidManifest.xml` 的备份说明和 `app/src/main/res/xml/backup_rules.xml`、`app/src/main/res/xml/data_extraction_rules.xml`。补排除设置备份文件与数据库 WAL、SHM、journal。实际 OEM 迁移须用独立设备或测试环境 |
| 隔离 E2E 工具（2 个已跟踪） | `tools/e2e_test.py`、`tools/mock_llm.py`。显式选择设备、独立用户和双侧端口，拒绝已有资料，独占 ADB 映射，mock 绑定回环且请求日志落临时目录。现有机主和常用分身均不用于脚本清空或整体替换设置 |
| 文档（5 个已跟踪） | `HANDOVER_NEXT.md`、`docs/02-bridge-protocol.md`、`docs/03-installation.md`、`docs/06-testing.md`、`docs/07-limitations.md`。包括协议字段及体积口径、安装说明、历史设备验收和限制。协议和版本说明应随对应插件、备份或 E2E 提交核对 |

1. 优先以 `85f5aa8` 为 App 基线，在独立快照上整理插件源码、仿真桩和对应协议文档。核对事件字节上限、读超时与发送次数、队列满／过期、停用后在途回复，以及超限语音仍发送 `[语音]` 占位。通过后单独提交插件批次。
2. 按依赖分别整理备份规则和隔离 E2E。先跑离线检查。实际迁移和 E2E 另用不含现有资料的测试环境。
3. 仅在用户明确计划日常启用 ASR 时，安排分身部署与连续两条真实语音、一次 ASR 失败占位的验收。分身 ASR 和机主自动回复沿用最近一次验收后的关闭状态。P1-R1 继续排除，C2 和 release 打包暂缓。


### 14. 12-06 插件桥接批次离线验证及提交

- `6f44ccb` 单独提交 WAuxiliary 插件 1.4.4、JVM 仿真、Intent 桩及桥接协议。用 `85f5aa8` 导出独立快照。测试夹具移除后，快照内全部 103 个 App 已跟踪文件与该基线的导出内容一致。App JVM **343 项通过**、插件仿真 **150 项通过**、插件到已提交 App HTTP 服务与 JSON 编解码器的回环夹具 **1 项通过**。
- 回环测试覆盖恰好 2,097,152 个 UTF-8 字节、插件拒绝多 1 字节的 POST、1,600,000 字符语音附件、去附件后 App 仍解析出 `[语音]`、语音时长和可选历史消息 ID。仿真覆盖慢速分块响应的读取总期限、POST 次数、回复分段上限、本地队列 64 项和等待满 60 秒丢弃、超限或归属不明时发送语音占位。
- 初跑 143 项通过。新增用例复现了关闭后立即开启会让旧回复继续发送。修复后，停用会作废旧队列和等待中的发送，重新启用后接受新事件。已交给微信宿主的文字无法撤回，后续媒体仍会被取消。
- 本轮全程离线，无真机接入、部署、Android instrumented 测试或 E2E。分身 ASR 关闭、机主 App 暂停和机主插件停用沿用上次确认状态。证据见 `.gradle/review-user/plugin-20261206/` 及 `docs/06-testing.md` §18.17。
- 下一批按依赖先做备份排除的离线回归，再整理隔离 E2E；OEM 迁移与设备 E2E 使用独立目标。语音真机后续沿用 §0.0-13 第 3 项。P1-R1 继续排除，C2 和 release 打包暂缓。


### 15. 12-06 备份排除及隔离 E2E 分批提交

- `c92c029` 补齐设置 `.bak` 与 SQLite WAL、SHM、journal 的备份排除。App JVM 343 项通过（含备份规则 7 项），debug APK 构建通过，AAPT2 确认旧版规则、云备份、设备迁移各有 9 项排除。临时去掉迁移段的 WAL 排除后，对应用例按预期失败，测试后恢复。
- `c41e687` 加固隔离 E2E。目标须为无微信、预装 debug App 的独立 Android 用户。脚本在写入前核对配置、空库和令牌鉴权，使用不覆盖现有条目的 ADB 映射，mock 就绪后才分配反向端口。主机回归 14 项通过，含真实本机 mock 的绑定冲突和失败清理。
- 首次备份快照构建漏带 APK 需要的插件目录，打包版本守护用例失败。补齐 `6f44ccb` 的已提交插件文件后全绿。备份离线验证只证明 APK 中的规则与路径，尚未核实 OEM 传输和还原实际数据。E2E 离线验证只覆盖主机控制流与本机 mock，设备业务流程未运行。
- 本轮无设备操作。两批证据见 `.gradle/review-user/backup-e2e-20261206/`，复跑口径见 `docs/06-testing.md` §18.18–18.19。下一步需独立 Android 设备或支持次用户的模拟器运行 E2E。OEM 备份迁移另需具备可核验备份与还原数据的测试目标。现有手机的机主及分身继续执行已有保护约束。


### 16. 12-06 离线收尾与版本核对

- 将 14 项隔离 E2E 主机回归纳入 `test/e2e-host/`。在仓库根目录执行 `python -m unittest discover -s test/e2e-host -v`。ADB 和 App HTTP 使用模拟，另以真实本机回环 mock 验证就绪和端口独占。移除鉴权守卫及反向映射清理的两份临时副本均触发对应测试失败。
- 离线重算 `dist/` 四个历史产物的 SHA-256，并确认 App 1.8.1 APK 的内置插件和 1.4.3 ZIP 的 9 个文件逐字节一致。安装说明分别记录源码、历史产物及最后一次真机部署。未重新打包或接入设备。
- 证据见 `.gradle/review-user/offline-closeout-20261206/`，运行说明见 `docs/06-testing.md` §18.20。设备 E2E 和 OEM 备份还原等待独立环境。可用前继续采用离线回归。P1-R1、C2 和 release 继续暂缓。

### 17. 12-06 审查修复 P1-A、P1-B、P2-A

- P1-A 所有 debug 路由强制令牌鉴权，覆盖日志、状态、设置、重置、巩固、反思、媒体历史和重识别。E2E 的 debug 请求均携带令牌。
- P1-B 全局反思只读取空联系人归属的共享 L1，输出只接受有界的性格增量。历史叙事、风格及演化记录留存本地，聊天和反思请求均停止使用历史自由文本。联系人删除仍会阻止在途反思提交。反思阈值和反思轮数计数沿用现有逻辑。
- P2-A 插件在自动回复发送前重新检查静默时段，覆盖文字首段、后续分段及图片。源码版本更新至 1.4.5，设备部署与发行包留待后续。
- 离线验收见 `docs/06-testing.md` §18.21。P2-B/C/D/E、P3-A/B、P1-R1、C2 与 release 继续暂缓。

### 18. 12-06 加固终态与分身真机部署验收

- 加固轮 H-1~H-4（mock 对抗探针、parseEvolution 拒绝路径单测、静默解除恢复断言、updateTime 同步）后独立复跑：App JVM **349/0/0**、插件仿真 **154/0**、E2E 主机 **14 OK**。审查建议3（sharedMemories SQLite instrumented 用例）已补并真机 PASS。
- 原设备接入，同签名覆盖安装 App 与测试 APK（证书核对一致），双用户设置 SHA-256 与 DB 尺寸安装前后不变。分身 instrumented 20 项：18 过/0 败/2 假设跳过；VoiceWav 以已授权专用录音的既有转码产物补夹具后 **9/9 通过**，临时夹具已清理。
- 分身插件逐文件部署 **1.4.5**（build 20261206a，Service.java 构建串同步修正），config.prop 未触碰，9 文件 md5 与工作区一致；重启后加载+配置同步成功，18766 LISTEN、ping ready。机主 App 暂停、机主插件 1.4.3 停用，双关红线保持。
- 证据见 `docs/06-testing.md` §18.22 与 `.gradle/review-user/device-999-20261206/`（含可恢复的分身原插件备份 `plugin-999-before/`）。设备 E2E 与 OEM 迁移仍待独立目标。

### 19. 12-06 真实消息闭环通过与账号切换护栏部分验证

- **真实消息闭环 PASS（用户确认）**：主账号→分身真实文本两条，插件 17:14 回复「樱尾羽希」1 段 989ms / 867ms，App replies_today=2。1.4.5 全链路（采集→桥接→模型→sendText）真机验证通过。
- **账号切换护栏——登出分支真机佐证**：用户尝试切换账号，新账号因微信版本限制登录失败，但原账号已登出（17:18:40 插件重载日志登录 wxid 为空）。此登出态下 `wcaiSameVoiceAccount` 要求入队账号==当前登录账号，任何在途语音必然不匹配→回落占位（fail-closed，代码级确认+日志佐证）。
- **账号替换分支仍仅仿真覆盖**：完整"转码期间活动消息库换账号"场景需另一账号成功登录，本次未发生。不绕过微信版本限制强行登录（风控风险）。留待自然场景观察或维持仿真。
- **观察（非缺陷）**：同进程重新登录不触发 onLoad，插件 worker 心跳一度停滞约 5 分钟；重启分身微信后 17:24:07 恢复正常（登录 wxid_lj6mn43zqmhi29 + 配置同步 + 心跳）。期间 App 曾被 ColorOS 冻结，拉前台恢复。
- 证据：`plugin-closed-loop.log`、`plugin-account-switch-episode.log`（device-999-20261206/）。分身自动回复沿用启用，ASR 仍关闭，机主双关保持。

### 20. 12-06 模拟器设备 E2E 首次完整跑通

- 用户启用 WHPX 后搭建模拟器：emulator 37.3.10 + android-34 google_apis x86_64，AVD `wcai_e2e_test`，accel-check 确认 WHPX 可用，引导约 40s。
- **设备 E2E 终跑 30 通过/0 失败（exit 0）**：隔离用户 12（无微信、空资料），覆盖鉴权/回复/工具/去重/记忆/人格/暂停/心跳/媒体边界 + 插件↔App 真实桥接联调。此前两跑业务断言亦全过，仅 Windows GBK 控制台编码崩溃（`-X utf8` 解决）。
- 测试用户 10/11/12 已删除，模拟器仅剩 Owner；bmgr 已启用 LocalTransport，**OEM 备份/还原测试具备执行条件**（待安排）。
- 复跑要点：次用户须 `am switch-user` 切前台；POST_NOTIFICATIONS 须预授权；每轮须全新空白用户；Windows 用 `python -X utf8`。详见 `docs/06-testing.md` §18.24，证据 `.gradle/review-user/emulator-feasibility-20261206/`。
- 模拟器与手机互不影响；手机侧状态沿用 §0.0-19。设备 E2E 缺口已补，OEM 迁移与护栏账号替换分支仍待后续。

### 21. 12-06 OEM 备份/还原哨兵测试通过

- 模拟器隔离用户 13 + bmgr LocalTransport：植入哨兵（settings 含哨兵 Key、.bak、DB 哨兵行、WAL/SHM、cache/media）+ 阳性对照（files/sentinel_keep.txt、shared_prefs/sentinel_prefs.xml）→ backupnow Success → 删除哨兵 → restore 成功。
- **判定：全部排除项还原后 ABSENT（settings/.bak/DB/WAL/SHM/cache 均未带出），阳性对照 md5 与备份前一致（机制正常）**。隐私排除规则在真实 Android 14 FullBackup 管线生效。
- 踩坑：次用户须 user_setup_complete=1；App 非 stopped 态才允许备份；每用户独立 bmgr enable/activate/transport。.bak/WAL/SHM 会被 App 启动覆盖/清理，验证前需重新注入。
- 局限：LocalTransport 验证 FullBackup 排除引擎；OEM 云传输与 device-transfer 真实迁移的传输层行为仍需相应环境（排除规则同一引擎执行）。
- 用户 13 已清理。详见 `docs/06-testing.md` §18.25，证据 `.gradle/review-user/oem-backup-sentinel-20261206/`。

### 22. 12-06 P2-D 媒体/视觉描述按会话复制（用户批准的产品语义变更）

- **方案（用户拍板）**：同一图片跨会话命中时复制媒体文件与视觉描述各一份（按会话标识区分），视觉识别仍只跑一次；删除联系人连本会话文件+描述一起删，无需引用计数。
- 实现：媒体文件 `own_<owner>_<内容SHA-256>.<ext>`（MediaOwner 安全编码，wxid 可读、特殊 ID 哈希后缀防大小写/截断别名）；描述键 `vision_desc_<owner>_<内容哈希>`；命中顺序=本会话键→donor 复制（provider 三维匹配、上限 500）→API；`clearContactData` 删本 owner 文件+描述（精确前缀，相似 owner 不误删），`clearAll` 连媒体目录全清。
- 兼容：legacy `sha256_*` 文件与无归属描述保留作 donor、不迁移不删；协议 v1/插件/DB schema 零改动；重发指针指向新文件。
- 验证：App JVM 356/0/0（+7）、插件仿真 154/0（零改动）、E2E 主机 14 OK；变异证据 2 用例 FAIL→恢复全绿（`.gradle/p2-d-verification/`）。**表述更正（§0.0-23 F1）**：post-p2d 的 JVM 日志为 UP-TO-DATE 未真实执行，"独立复跑"已由 `--rerun-tasks` 强制真跑补正（`p2d-rerun-verified/`，25 tasks executed）。此前各轮"子智能体审查"为**同模型独立上下文**审查（未满足跨模型要求），真正跨模型复审见 §0.0-23。新增 instrumented 用例（容器级全链路）待下次设备复跑。
- 证据：`.gradle/review-user/orchestration-20261206/post-p2d/`。审查非阻断观察：删除失败静默（语义满足、缺日志）、donor 理论别名（现实不可达）留后续顺手修。

### 23. 12-06 跨模型复审（glm-5.4）与 C1 返工闭合

- **审查模型更正**：此前子智能体审查继承会话模型（qwen4-max），非用户要求的独立模型。用户已在客户端创建 `code-reviewer` 子智能体（固定 **glm-5.4**、档位高），对 20bac6f+8b8809b 做真正跨模型复审。
- **复审发现 2 阻断项（总指挥亲自核验属实）**：① C1——`note_add` 写 contactId=null 笔记进共享 L1 被反思读取（note_add 默认 OFF 但可开启），`note_list` 跨会话读笔记；② F1——post-p2d JVM 复跑 UP-TO-DATE 未真实执行。
- **F1 修正**：`--rerun-tasks` 强制真跑 356/0/0（25 executed），证据 `p2d-rerun-verified/`。**教训：此后所有复跑一律 --rerun-tasks，UP-TO-DATE 不算独立验证。**
- **C1 返工（返工 1/3，已闭合）**：note_add 写 ctx.contactId（会话归属）；note_list 只读本会话；sharedMemories/memoriesFor 读时排除 legacy note 行（`source IS NOT 'note'`，内存/SQLite 同口径，NULL source 保留），数据不删。新笔记随清空联系人删除（归属自然结果）。
- **返工验证**：JVM **359/0/0**（+3，含真实 SQLite 排除用例）、仿真 154/0、E2E 14 OK，全部 --rerun-tasks 真实执行（`post-c1/`）；变异 contactId 改回 null→FAIL→恢复全绿（`rework-c1-20261206/`）；glm-5.4 复审返工增量 **C1 闭合、零阻断**。
- 复审建议项留后续：删除窗口（A1）、删除失败日志（A2）、trim 指针悬挂（E1）、donor 延迟元信息（E2）、接线层 instrumented 待设备（F2）、路径变体集成测试（F3）；note_list 先限 200 再过滤的上限问题（旧有）。
- 文档同步：docs/05 note_add/note_list 行已更正。

### 24. 12-07 旧分支合并清理（仓库整理，无代码变更）

- 核实 `review-backlog-fill`（`f297514`，11-28 审查遗留批次）与 `review/20261206-full-audit`（`82136e9`）**均为 master 祖先**（`git merge-base --is-ancestor` 确认），历史内容早已全部包含在 master；`git merge` 两分支均返回 Already up to date，无内容变化。
- 移除遗留 worktree `D:/GLM/.zcode/worktrees/5761/WeChatAI_Mobile`（移除前核对其工作区干净、无未提交/未跟踪内容），随后 `git branch -d` 安全删除两分支（非强制）。
- **仓库现仅 `master` 一个分支、一个 worktree**，HEAD `46819ab`，工作区干净。本次仅更新交接文档，源码/测试零改动，不需要复跑基线。未推送远程。

### 25. 12-07 P2-B/C/E 与 P3-A/B 修复 + 复审非阻断建议收口（已合并 master）

**流程**：总指挥写任务书 → Codex CLI（gpt-6.2-sol）改码 → 总指挥核验真实 diff + 独立 `--rerun-tasks` 复跑 + 变异验证 → glm-5.4 code-reviewer 跨模型审查 → 返工闭合 → 分批提交合并。全程离线，无设备操作，未推送远程。

**修复批次（分支 fix/p2bce-p3-20261207，已 ff 合入 master）**：
- `3089c81` **P2-B**：插件 Http.java 改 SocketChannel 非阻塞 4KiB 分块写，建连/写/读共用单一单调总期限（对端停读时 2MiB POST 实测 1501ms 退出，worker 随后正常）；**P2-E**：语音定位仅接受宿主 getImgPath() 精确标识，XML bufid 只作一致性校验，缺标识一律 [语音] 占位（入队/worker/解析器三层守卫）。插件 **1.4.6**。harness +15 → **169/0**。
- `efc110f` **P3-A**：提示词正预算地板 600（引擎总下限 680=600+当前正文 80），compact 分支完整保留 JSON 合同/身份/时间；视觉描述入 `<vision_data>` 数据围栏+标签转义防注入。**P3-B**：VoiceWav finally 改 closed→quitSafely+join(2s)→stop/release→extractor.release，回调内触碰 extractor 前复查 closed（收窄竞态，超时路径残余风险已注释）。JVM 363/0/0。
- `58191ce` **P2-C**：debug/settings 可选 expect_revision（服务端 CAS）+ require_empty_data（同锁空库准入），冲突 409 零写入；debug/state 输出 settings_revision；debug/reset 可选 body.settings 显式恢复（默认仍只清资料）；e2e_test.py 首写带 CAS、退出恢复原设置+清本次资料（可复跑合同）、--keep-data 留档、拒绝 user 999、恢复失败计退出码。SettingsCasTest +7、主机测试 14→**22 OK**。JVM 370/0/0。
- `7cc6889`+`ad02654` **返工 1**（审查 4 条 P2 收口）：引擎级预算地板测试、用户消息侧视觉描述共用正则转义（属性/空白/大小写变体）、mutation-manifest.md 变异归因清单、docs/06 §18.27 待设备验证清单；顺手 P3：join 中断位恢复、worker 语音跳过 trace、CAS 类型错误 400 测试×3。插件构建串 **20261207b**（main.java 与 onLoad 一致）。JVM **377/0/0**。

**建议批次（分支 fix/review-suggestions-20261207，独立 worktree 并行开发，merge `9a17a70`）**：
- `2b65bad` **A1** 删除窗口：clearContactData 文件删除入 memoryWorkLock 临界区（锁序 memoryWorkLock→FILE_LOCK 无反向）；**A2** 删除失败 WARN（可注入 seam，仅文件名）；**E1** trim 悬挂 media_last_* 指针随 24h 节流事务内清理（metaKeysWithPrefix，SQLite instr 字面前缀/内存同口径）；**E2** 复制条目 copied_from=owner|legacy 来源标记（不存真实 wxid，donor latency/tokens 保留）；**note_list** 新增 notesFor 先滤后截（修复 200 条混合记忆淹没旧笔记）。JVM 377/0/0。
- `10e0616` 批次 4 审查返工：P2-1 作业作废先于文件删除（防抛异常跳过作废）+ copied_from 链式语义注释 + 非法值解析测试。JVM **378/0/0**。

**审查结论（glm-5.4，三轮）**：批次 1-3 通过零阻断（4 条 P2 建议合并前修→返工 1 全闭合）；批次 4 通过零阻断（P2-1 顺手修）；返工增量复审通过（P2/P3 全闭合，正则绕过面独立探针验证无逃逸）。遗留 P3 观察：escapeVisionData 标签名前 \t/  变体未覆盖（固有局限）、debug/settings 空库检查占读线程（可考虑进维护池）、isCacheDirectory 失败静默、容器级 instrumented 待设备。

**合并后终验（master `9a17a70`，全部独立 --rerun-tasks/全新编译）**：App JVM **385/0/0**、插件仿真 **169/0**、E2E 主机 **22 OK**。合并冲突仅 AgentEngineTest import 区（两侧用例全保留，JSONObject import 去重）。

**待设备验证（docs/06 §18.27）**：① P2-B 真机 SocketChannel 写行为；② P3-B 厂商 codec 收尾 + VoiceWavInstrumentedTest 新用例（连续快速解码×3）；③ 设备 E2E 复跑（模拟器空白次用户，新 CAS/恢复合同）；④ 插件 1.4.6 部署（升版本+整目录重推+重启微信，保留 config.prop）。（以上四项已在 §0.0-26/27 全部完成；dist 已刷新。）P1-R1/C2/release 继续暂缓。

### 26. 12-07 真机设备验证（§18.27 项 1/2/4 完成，真实闭环用户确认 PASS）

- **同签名覆盖安装**新 App APK + androidTest APK（证书与已装一致），安装前后双用户 settings SHA/DB 尺寸完全一致；`am instrument --user 999` 全套 **22 项：20 过/0 败/2 假设跳过**（真实语音夹具已按隐私红线清理、公网 CDN 用例条件跳过）。**P3-B 新用例（连续快速解码×3）厂商 codec 真机 PASS**。
- **分身插件 1.4.6（build 20261207b）已部署**：设备侧 cp 备份（md5 8/8 核对；`su cat` 文本模式破坏字节，备份必须 cp+pull）、5 文件覆盖、config.prop 未碰、9/9 md5 与工作区一致；root 显式 `--user 999` 重启分身微信后加载成功。**机主插件仍 1.4.3 停用，双关红线保持**。
- **P2-B 新写路径真机业务验证**：心跳经 SocketChannel 成功；**真实文本闭环 PASS（用户确认收到预期回复且仅一条）**——3 字文本→真实模型 914ms→插件 1 段 947ms，replies_today=1。
- **观察（既有 ColorOS 行为，非缺陷）**：分身 App 冻结→18766 消失，拉前台恢复；微信退 h-background 后 worker tick 延迟（线程栈证实 worker 存活），回前台心跳即达。
- 证据：`docs/06-testing.md` §18.28 与 `.gradle/review-user/device-20261207/`（含可恢复分身原插件 `plugin-999-before-bin/`）。临时 forward 与设备临时备份已清理。
- **仍待项已全部在 §0.0-27 完成**（设备 E2E 新合同 30/0、停读真机复现 PASS、语音夹具 10/10、dist 刷新）。

### 27. 12-07 待办全量收口（dist 刷新 / 停读真机复现 / 设备 E2E 新合同 / 语音夹具）

- **dist 已刷新**：App 1.8.1 APK 重构建（sha256 `134495ca…`，内置插件 1.4.6/20261207b）+ `WeChatAI-Plugin-1.4.6.zip`（`e5192aee…`），9 文件逐字节一致；历史产物保留。
- **P2-B 停读最坏情形真机复现 PASS**：设备侧停读服务器 + 临时探针插件（worker 内一次性执行），2MiB POST **1574ms 按期限退出**，随后真实桥接 **59ms 恢复**；验后设备恢复净 1.4.6（8/8 md5），config.prop/探针/临时文件全清理。证据 `stall-probe/VERDICT.md`。
- **设备 E2E 新合同复跑 30/0**：模拟器全新 user 10，首写 CAS+空库准入、业务全过（含插件联调 169 项）、**退出恢复=成功**（用户回空白态，可复跑合同生效）；user 10 已删、模拟器已关。
- **语音夹具 instrumented 10/10（0 跳过）**：用户授权专用录音→1.4.6 精确匹配转码（P2-E 真机语音回归通过）→转码 mp3 作夹具跑 VoiceWav 全套；夹具验后删除（未发 ASR/主模型）。
- **§18.27 待设备验证四项全部完成**。踩坑：模拟器次用户先 `am start-user -w` 再 switch；停读探针时序须 epoch 对齐归因。详见 docs/06 §18.29。
- 剩余遗留：OEM 云传输/真实迁移（需环境）、护栏账号替换分支（待自然场景）、P3 观察项、ASR 日常启用决策（需用户拍板）。

### 28. 12-07 账号好友通讯录同步（feat/contact-sync-20261207，离线交付；真机验收已于 §0.0-29 完成）

**需求**：用户要求"读取账号联系人"——此前联系人=attitudes 行，仅收到消息才建档。本轮插件经 WAuxiliary `getFriendList()`（官方文档 PluginContactMethod.md:63，SettingsUi 白名单选择器已在用）读当前登录账号好友通讯录，同步到 App，未聊过天的好友也出现在联系人列表。

**流程**：总指挥任务书 → Codex CLI（gpt-6.2-sol，workspace-write 沙箱）实现 → 总指挥核验真实 diff + 独立 --rerun-tasks 复跑 + 变异验证 → glm-5.4 code-reviewer 两轮跨模型审查（均通过零阻断）→ 返工 R1（P2×2 收口）/R2（N-1~N-6 顺手收口）→ 分批提交（代码 `904b072` + 文档 `bf6e80d`）。全程离线，无设备操作，未推送远程，dist 未刷新（仍 1.4.6，与设备一致）。

**实现要点**：
- **插件 1.4.7（build 20261207c）**：单 worker 心跳流程触发；每次加载后首次心跳全量、同账号运行期内每 24h 一次（wcai_contacts_synced_at 持久化）；本地键 wcai_contacts_sync_enabled 默认 true（App 下发不覆盖）；过滤群/公众号 gh_/系统账号/本人 wxid；≤200 条分批 POST /v1/contacts（8s 期限，仅 127.0.0.1）；停用/登出/换账号（发送前后双核对）fail-closed；404/401 退避 1h→6h→24h 封顶（内存态，重载清零）；409 stale_generation 停止本轮；日志只计数不含昵称备注。
- **App DB v2→v3**：新增 contacts 表（wxid PK/nickname/remark/synced_at/owner_wxid），迁移只 CREATE TABLE IF NOT EXISTS（幂等，旧数据零触碰）；attitudes 语义零改动（人格/巩固/反思/工具不动）。联系人列表=attitudes ∪ contacts 合并视图（仅通讯录条目带「通讯录」徽标，显示名 remark>nickname>wxid，互动名优先只补空）；首页计数=UNION 去重；clearContactData/clearAll/debugDataIsEmpty 均覆盖新表。
- **新路由 POST /v1/contacts**（常开+令牌鉴权，与 /v1/event 同准入/读取期限/2MiB）：限频 60 批/分；complete&&offset=0 快照重建，owner 切换清旧（fail-closed）；**代次护栏**（ContactsSync 组件，清理与 generation++ 同临界区）：offset>0 批携带 sync_generation 不符→409 零写入；首批响应带 generation；旧插件不带代次仍接受（兼容窗口文档注明）。debug/state 新增 contacts_sync{last_sync_at,owner_wxid,stored,last_batch_accepted}。
- **协议 v1 不变**；旧 App+新插件=404 退避放弃，消息链路零影响；新 App+旧插件=行为不变。docs/02 §4.1 已更新。

**验证（全部独立 --rerun-tasks/全新编译，总指挥亲自执行）**：App JVM **406/0/0**（+21）、插件仿真 **199/0**（+30）、E2E 主机 **22 OK**。变异 4 处全部捕获后恢复全绿：M1 插件发送前账号核对禁用→4 harness FAIL；M2 startsSnapshot=false→2 JVM FAIL；M3 generation++ 禁用→2 竞态用例 FAIL；M4 CLEAR_ALL_TABLES 去 contacts→1 契约用例 FAIL。证据 `.gradle/review-user/contact-sync-20261207/`（task-brief/rework-r1/r2-brief、codex 三轮日志与终报、supervisor-*/final-* 复跑日志、mutation-manifest.md）。

**审查（glm-5.4 两轮）**：第 1 轮通过零阻断（P2-1 接线/真实 SQLite 测试缺口、P2-2 清空竞态→R1 闭合）；第 2 轮增量复审通过零阻断（N-1~N-6 文档/一致性→R2 闭合）。已接受观察：清空后通讯录最迟下次心跳恢复（文案已注明）；旧插件无代次窗口；contacts 生产适配层（事务包装）仅 Android 可跑，instrumented 待设备；暂停自动回复会联动停同步（符合任务书 D4③）；排序/搜索 UI 与 refresh 缓存优化留后续。

**待真机验收（下次设备窗口）**：① getFriendList() 真机行为专项（本人是否出现、昵称/备注字段、大列表 worker 耗时 cost=）；② 插件 1.4.7 部署（升版本+整目录重推+重启微信，保留 config.prop）+ App v3 覆盖安装（迁移真机验证）；③ 真实同步闭环（分身 user 999，联系人列表出现未聊天好友）；④ contacts instrumented 用例（可选补）。dist 刷新与 App versionCode 决策随真机验收一并安排。**（①②③已在 §0.0-29 全部完成，用户确认 PASS；④已在 §0.0-30 补齐并通过真机验证。dist 已于 12-08 刷新。）**

### 29. 12-08 通讯录同步真机验收 PASS（用户确认）+ dist 刷新 + 合并 master

- **App v2→v3 迁移真机 PASS**：新 APK（内置插件 1.4.7/20261207c）签名与已装一致（`a49d3249…`），`install -r` 后双用户 settings SHA 不变；拉起 App 触发迁移，**双库 user_version=3 + contacts 表**，8 张旧表行数相等且 messages/memories/kv/attitudes **逐行内容一致**（安装前 DB 已 cp+pull 备份）。
- **分身插件 1.4.7 部署 PASS**：cp 备份 10 文件（含 config.prop）→6 差异文件覆盖→**9/9 md5 与工作区一致**，config.prop 未碰；root force-stop + 显式 `am start --user 999 com.tencent.mm/.ui.LauncherUI` 后 **v1.4.7 已加载 · 构建 20261207c** + 配置同步成功。
- **getFriendList() 真机专项 + 同步闭环 PASS（用户确认）**：加载后 1 秒首条 `联系人同步: n=3 batches=1 ok=1 cost=111`（111ms，0 WARN）；DB contacts 3 行（昵称 3/3、真实备注 1/3、owner=分身、本人/gh_/系统账号均过滤）；**attitudes 仍 2、messages 仍 36（人格零污染）**；接口 stats.contacts=4=UNION 去重；**UI 联系人页 4 行=2 互动档案+2「通讯录」徽标好友**（其一显示备注名），用户确认符合预期。
- **红线保持**：机主 paused=true + 插件 1.4.3 wcai_enabled=false（双关复核）；分身 ASR 关闭；无卸载/清数据/connectedTest；临时 forward 与设备临时文件已清理。
- **dist 已刷新（12-08）**：`WeChatAI-App-1.8.1-debug.apk` sha256 `c358a7b6…`（内置插件 1.4.7）+ `WeChatAI-Plugin-1.4.7.zip` sha256 `12232e7f…`，9 文件逐字节一致；**源码/设备/dist 三者一致**。历史产物（1.7.12/1.4.2/1.4.3/1.4.6）保留。App versionCode 仍 31（同签名覆盖无需变更）。
- **踩坑**：Activity 实为 `.ui.MainActivity`（`.MainActivity` 报 Error type 3）；`monkey --user 999` 会拉起 user0 微信，分身必须显式 `am start --user 999`；ADB 两次瞬时 offline，`adb reconnect offline` 即恢复；ColorOS 冻结分身 App 致插件 ConnectException 数分钟，拉前台即恢复（既有行为）。
- 证据：`.gradle/review-user/contact-sync-device-20261208/`（VERDICT.md、pre/post/sync DB 副本、可恢复原插件 plugin-999-before/、UI dump、md5 清单）。
- **分支已 ff 合并 master**（代码 `904b072` + 文档 `bf6e80d` + 交接 `a27625a` + 收尾）。Android 集成测试、排序和搜索见 §0.0-30。联系人刷新缓存优化仍是可选项。

### 30. 12-10 通讯录搜索、稳定排序与真机验收

- **联系人页**（记忆 → 联系人）支持按微信备注、昵称或当前显示名做部分匹配。查询忽略首尾空白，英文字母匹配忽略大小写。有互动档案的联系人仍可搜到通讯录中的备注和昵称。列表按显示名使用简体中文排序规则，同名用联系人 ID 决定顺序。从档案返回保留搜索词。
- **自动化回归**：App JVM **408 通过、0 失败、0 跳过**，含 2 项搜索与排序单测。Android 34 模拟器通过 `ReviewRegressionInstrumentedTest` 的 4 项通讯录集成测试。测试使用真实 `BridgeController`、`AppContainer` 和隔离的 Android SQLite 数据库。
- **真机同步 4/4**（OnePlus PJZ110，user 999）：205 位合成好友按 200 + 5 分批入库并核对完整清单；重复同步更新字段、移除名单里已删除的好友，重试尾批不产生重复记录；清空全部数据后旧尾批返回 `409 stale_generation`，新代次可完成同步；单联系人清理后旧尾批同样返回 409，其他好友条目保留。
- **真机界面 1/1**：以合成联系人验证显示名顺序、按备注和昵称搜索，以及打开联系人档案再返回后保留搜索词和过滤结果。界面专项脚本为临时验收代码，仓库保留 4 项 Android 集成测试和 2 项 JVM 单测。
- **首轮隔离验收**：使用独立应用 ID `com.wechatai.app.contactscheck`、配套测试包与合成数据，通过 `am instrument --user 999` 执行。验后移除这两个临时包。
- **正式覆盖安装与分身复核**：随后以源码提交 `76d03ca` 重构建，沿用签名证书 SHA-256 `a49d3249…`，更新 `dist/` 并在 OnePlus PJZ110 执行保留数据的覆盖安装。机主和分身的设置文件哈希、DB v3 逻辑内容在安装前后均一致。用分身已有联系人验证备注搜索、昵称搜索、清除搜索及显示名顺序，界面 1/1 通过。验后移除临时测试包，复核两用户设置哈希仍与安装前一致。APK 内置的 9 个插件文件与 1.4.7 ZIP 逐字节一致，设备插件未重部署。

### 31. 12-10 分身连续语音、ASR 503 回退与 6382 复测

- **环境与范围**。OnePlus PJZ110，分身 user 999，App 1.8.1、插件 1.4.7。用户分别授权本轮专用样本，从现有白名单账号发送。验收期间临时启用分身 ASR，关闭群聊触发，机主 App 保持暂停、机主插件保持停用。
- **连续两条语音部分通过**。首次尝试发现 ASR 开关未持久化，语音走了占位路径。确认开关已落盘后重新发送两条，目标回复依次为 `2714` 和 `6382`。两条均成功转写，耗时分别为 **587 ms / 440 ms**，App 分别在 **1038 ms / 834 ms** 生成一段回复。用户确认收到两条，会话记录显示第一条匹配 `2714`，第二条未匹配 `6382`。该轮只记录转写长度和耗时，无法回溯第二条偏差来自 ASR 还是主模型。
- **ASR 503 占位回退通过**。仅将分身的 ASR 临时指向本机失败桩。失败桩收到一条测试请求并返回 **HTTP 503**，App 记录「语音转写失败（回落占位）」耗时 **114 ms**，以 `[语音]` 占位生成一段回复，耗时 **871 ms**。用户确认收到提示听不到或请打字的回复。该条音频只到达本机失败桩。
- **6382 单条复测**。经用户单独授权，以一次性本机转接原样返回原 ASR 服务的响应（HTTP 200）。同一事件的原始转写与分身回复如下。本次数字识别正确，ASR 将「只」识别成「止」。分身回了正确数字并附加一句说明，未满足只回复数字的要求。上一次连续验收中第二条数字不符的原因仍无法确定。

  - **ASR 原始转写**：「请止回复数字6382。」
  - **分身回复**：「好，那6382，不过我还是没听清语音内容啦。」

- **原配置已恢复**。两轮验收结束后均核对机主和分身的 App 设置 XML 与各自验收前逐字节一致，插件配置项也与原值一致（同步时间字段除外）。分身 ASR 恢复为关闭，原 ASR 服务配置与群聊触发设置已恢复。临时测试包、ADB 转发、本机失败桩和转接均已清理，原始转写和回复的临时取证副本已删除。交接文档仅保留用户要求记录的这条专用测试转写与回复。

### 32. 12-10 账号切换与 OEM 迁移暂缓验收

- **第 3 项，真实账号切换护栏**。当前可运行 WAuxiliary 的微信版本无法登录另一个账号，WAuxiliary 尚未适配新版微信。登出分支已有真机佐证，转码期间切换活动账号仍只有仿真覆盖。恢复条件是有一套兼容的微信和 WAuxiliary 环境，能成功登录并切换两个测试账号，且 WAuxiliary 能正常加载插件。届时复核转码期间切换账号后，旧账号的在途语音及处理结果不会进入新账号。历史验证见 §0.0-19 和 `docs/06-testing.md` §18.23。
- **第 4 项，OEM 云备份与设备迁移**。当前没有独立测试设备。模拟器 LocalTransport 已验证备份排除规则，厂商云备份与还原、真实设备迁移仍待真机验证。恢复条件是有独立测试设备，以及对应的 OEM 云备份与还原环境或真实迁移所需的源端和目标端。届时用专用测试数据核对设置与凭据、数据库及 WAL、SHM 等排除项。模拟器验证见 §0.0-21 和 `docs/06-testing.md` §18.25。

---

## 0. 一句话现状

已交付：Android App（大脑）+ WAuxiliary 插件（双手）的个人微信 AI 智能体。链路 = 微信消息 → 插件 → 本机 HTTP 桥(127.0.0.1:18765) → App → 大模型 → 回复 → 插件 → 微信。

**Phase A（已完成）**：图片/表情包消息不再被插件过滤；插件以 `msg_type=image|emoji` + 占位文本上报，App 走完整链路并在提示词中禁止编造，L1 不提取纯占位消息。

**Phase B（已完成，2026-11-25 真机验收）**：
1. **B1 图片传输**：插件在图片消息时读取微信**进程内已解密的缩略图 JPEG**（`THUMBNAIL_DIRPATH://th_<hash>`），流式读取 ≤900KB、校验魔数后 Base64 作为可选字段 `image_b64`/`image_mime` 上报；**不调用 WA `downloadImg`、不联网、不新增线程**。App 解码 → 魔数/大小校验 → 原子写入私有 `cache/media/` → `media_path`；失败回落占位。
2. **B2 视觉模型**：`LlmMessage` 扩展为多模态；新增 `VisionConfig`（**双开关**：启用 + 同意上传图片）；图片消息且视觉已配置时走**两段式**（视觉模型生成客观描述 → 描述注入主模型系统提示词 → 主模型用原 provider/人格回复）；任何失败回落 Phase A 占位。OpenAI 兼容（DeepSeek `deepseek-flash` 实测）、Anthropic、Gemini 均支持。

**Phase C1（已完成，2026-11-26 真机验收）**：表情包语义。
1. **插件 1.2.3**：emoji 消息时读取原始 XML，提取表情 `md5` 与 `cdnurl`，清洗后复用可选字段 `image_md5`/`image_url` 上报；**不下载、不联网、不调用 `downloadImg`、不读本地加密 emoji 缓存**。
2. **App 1.2.0**：新增 `MediaFetcher`（`HttpURLConnection` + **SSRF 白名单**，仅腾讯系域名、建连 4s/读 6s、≤1.2MB）与 `MediaCache.storeBytes`；表情包优先 `image_b64`，无则按 `image_url` 下载 → 私有缓存 → 视觉识别图案 → 描述注入系统提示词与当前消息文本；**图片消息的 `image_url`（CDN key）永不下载**。
3. **提示词**：新增表情包有/无视觉描述两态（+图片两态 = 四态）；任何失败回落 Phase A 占位文案。

**Phase C3（本次已完成，2026-11-26 真机验收）**：AI 主动发图/表情（重发最近媒体）。用户明确要求「再发一遍/重发刚才那张图或表情」时：
1. **App 记忆与提示词**：成功缓存图片/表情后把 `CachedMedia(path,kind,mime,md5,at)` 写入 DB `kv` 的 `media_last_<talker>`；`hasCachedMedia=true` 时系统提示词新增「## 重发媒体（可选；用户明确要求时必须执行）」段，要求模型在 reply JSON 输出 `resend_last_media:true`；模型漏标记但用户文本含「再发/重发/复读/再来一次/再来一张」时兜底附加（日志 `命中重发意图（模型未加标记，兜底附加媒体）`）。
2. **App → 插件**：本地缓存文件有效（`isFile`、0<size≤500KB）时把文件 Base64 编入 `reply.media:[{kind,mime,md5,b64}]`（最多 1 项）；普通文本回复不带该字段。
3. **插件 1.3.2**：解析 `reply.media` → 解码写插件 `cacheDir/wcai_send_<md5>.<ext>` → WA `sendImage`；文字先发、300ms 后发媒体；失败只记日志、不影响文字。
4. **重要修复**：插件 `Http.java` 原逐字符解释执行读响应，含媒体 base64 的大响应（约 188KB）会卡死 worker（微信侧表现为完全不回复）；改为分块字节读取（局部 `byte[16KB]`）+ 一次性 UTF-8 解码，188,439B 约 90ms 读完，4MB 上限不变。

**Phase C4.1/C4.3（本次已完成，2026-11-27 真机验证）**：视觉描述缓存 + 成本/延迟统计（App-only，插件零改动）。
1. **C4.1 描述缓存**：视觉识别成功后按 `image_md5`（缺失时用本地媒体文件 SHA-256 前 32 hex）写入 DB `kv` 的 `vision_desc_<key>`（desc/provider 类型/BaseURL/model/耗时/prompt+completion tokens/时间）；命中直接复用描述、**不调用视觉 API**（日志 `视觉描述缓存命中: …`）；换 provider/model/BaseURL 自动失效；失败/空描述不缓存；**DB 仍为 v1**（不新增表）。
2. **C4.3 成本统计**：`VisionOutcome(hit|miss|fail, latencyMs, promptTokens, completionTokens)` 汇总到 `EngineState`；`/v1/debug/state.vision` 输出 requests/cache_hits/api_calls/failures/latency_ms_total/prompt_tokens/completion_tokens/last_at/last_latency_ms/cache_enabled；只统计真实 API 调用耗时/token，缓存命中不计入，App 重启清零、缓存仍保留。
3. **C2 暂停（0 号实验，3 轮真机）**：原图只在**设备使用者点开大图**时由微信瞬时落盘（第三轮焦点切到 ImageGalleryUI 与文件 mtime 相差 <0.5s）；插件收图后 <1s 即处理事件，**此时原图必然不存在**。路径修正为 `image2/<缩略图 hash>/<缩略图 hash>.jpg`（不是 `<image_md5>.jpg`）。按用户确认暂停 C2 主链路，证据/格式结论见 §5.7 与 `docs/06-testing.md` §15。

**Phase C4.2/C4.4（本次已完成，2026-11-27 真机验收）**：媒体落库（DB v2）+ 历史媒体重识别（App-only，插件零改动）。
1. **C4.2 DB v2**：messages 增加 `msg_type TEXT DEFAULT 'text'` / `media_path TEXT` / `media_md5 TEXT`；`onUpgrade` 只执行 `ALTER TABLE ADD COLUMN`（SQL 在 `DbMigrations`，单测校验契约），`onDowngrade` 保留数据（1.5.0 起有效；≤1.4.0 旧版无该处理，回装会因版本降级抛错，需清数据回退）；入站 image/emoji 的媒体元信息随 L0 落库；**媒体字节仍不落库**（仍在 `cache/media/`）；旧 v1 数据默认 text/NULL。
2. **C4.4 历史媒体重识别**：`AgentEngine.reanalyzeMedia(talker?, limit, settings, force)` 读取 `messagesWithMedia` → 文件仍在则走视觉链路（复用 C4.1 缓存；force 时强制重识别并覆盖）→ 返回 scanned/processed/cache_hits/api_calls/failures/missing；不触发主模型回复、不写 L1/L2。debug 路由：`GET /v1/debug/media/history`、`POST /v1/debug/media/reanalyze`（仅 debug）。
3. **C2 暂停**（同上，结论见 §5.7）。

**模型页改版（2026-11-28，任务 1）**：语言模型第一级=已保存配置列表（`供应商备注_模型备注`）+添加/编辑；二级页=接口格式选项框/API Key/Base URL/供应商备注/获取模型列表（OpenAI/Anthropic/Gemini 三格式按 Key+URL 拉取）+勾选+上下文与思考等级预填预置数据（可改，修改窗口）；「设为使用」同步写入 `settings.provider`（引擎零改动）；`/v1/debug/state` 新增掩码 `modelProfiles[].apiKey`。详见 docs/06 §18。

**视觉改版（本次已完成，2026-11-28 真机验证）**：视觉配置「启用视觉」与「同意上传图片」合并为单开关（`VisionConfig.withMergedSwitch`：开=enabled/consent 同步置 true，数据模型/`isConfigured()`/引擎零改动，隐私红线「双开才上传」不变）；第一级视觉卡片=配置摘要行（点击进二级页）+「启用视觉」+「复用语言模型配置」；新增「编辑视觉模型」二级页 `VisionEditScreen`（复用语言模型编辑页结构：接口与密钥/获取模型列表单选勾选/视觉最大 Tokens/DeepSeek Flash 预设/测试视觉；只保存 provider/maxTokens 不触碰开关）；单测 283→289（VisionConfigTest 6 项）。详见 docs/06 §18.3。

**UI 修复与清理（2026-11-28 晚，App 1.7.8/1.7.9）**：① 用户反馈保存配置的白色横幅（Snackbar）白字不可读 → AppRoot 唯一 `SnackbarHost` 改为自定义 content 显式白底黑字（根因 = 默认容器 inverseSurface 浅色 + Typography 固定样式色盖过 contentColor，两层都修）；② 按用户要求 `AppTypography` 移除全部固定 `color`（33 处灰提示显式补 `WcaiMuted`、对话框 1 处补 `WcaiText`，外观 1:1 保持，首页/模型/视觉编辑/人格/设置五页真机截图核对）；③ dist 历史产物与历史提示词清理（详见 §3/§8）。

**「重启微信」功能已撤销（2026-11-29，按用户决定；不要重复尝试）**：曾实现首页「重启微信」按钮（App 1.7.13，su 强停微信 + LAUNCHER 拉起，WeChatRestarter + 7 项单测），真机排查后确认**本设备两条路径均不可达**：① root 方案（KernelSU allow_su 授权 + sepolicy 全量放行后）：设备 SuSFS 安全设计**按调用 uid（≥10000）隐藏其他应用进程**——App 内 root 会话（uid=0 但源自 App fork）`pidof`/`/proc` 看不到微信 pid、kill 报 bad pid、`am`/`app_process` exec 被 SELinux 拒（补 sepolicy 亦不通，dmesg 无对应 AVC=拒绝在 DAC/内核 ksu 处理层）；② 普通 API `ActivityManager.killBackgroundProcesses`（KILL_BACKGROUND_PROCESSES normal 权限已声明授予）被 ColorOS 拒杀微信（微信被系统保护）。按用户确认撤销：git revert 三个 commit（代码/文档/dist，1.7.12 基线恢复 289/289）、真机降级装回 1.7.12（`adb install -r -d` 允许 debug 降级）、**设备侧 KernelSU profile 已恢复原状（allow_su=false + use_default、sepolicy 清空，App 内 su 实测已失效）**。若未来重启微信需求再现，可行方向仅剩：微信内插件自身触发（无下行命令通道）、或 root 后由外部（adb/PC）执行——不要在 App 内重试 root kill 路线。

**按钮宽度对齐（2026-11-29，App 1.7.12）**：语言模型列表「设为使用/使用中」按钮加 `widthIn(min=92dp)` 统一宽度（4 字宽），真机实测两行按钮容器均 242px、右缘对齐 1006px。详见 docs/06 §18.6。

**语音 ASR（2026-11-29，App 1.8.0 + 插件 1.4.0，docs/06 §18.8）**：插件读 voice2 SILK（bufid 定位）→ WA silkToMp3 → voice_b64/voice_ms 上报；App 落盘（MediaCache 新增 MP3 魔数）→ AsrClient（OpenAI 兼容 audio/transcriptions）→ 转写两段式注入（AsrConfig 双开红线 + 模型页 ASR 卡片/asr_edit 页 + SettingsRedaction 第六组掩码）。真机全链路验证（mock ASR + **真实 SiliconFlow**）：**① 真实服务实测**——SiliconFlow SenseVoiceSmall 转写真实微信语音 mp3 成功（探针产物转写「别管了。」9.6s；mock 14ms）；**② 关键修复**——WA `silkToMp3` 产物（MPEG-2 L3 低采样率）被 SiliconFlow 服务端解码 500（Android 自家解码器也判 CORRUPTED），App 侧新增 `VoiceWav`（MediaCodec async 解码 mp3→PCM→WAV 16-bit）后改传 WAV 解决；MediaCodec 必须用「extractor.readSampleData 帧对齐喂入 + async callback + HandlerThread 隔离」（手工切块喂入会被 C2 判 CORRUPTED、同步模式触发 Android 14 "Pending dequeue" 已知 bug、LinkedBlockingQueue.offer(null) 会 NPE——三个坑都已记录）。单测 307/307、harness 96/96。**遗留：真实语音消息端到端（用户用「渚」发语音）待验证**。

**视觉启用开关（2026-11-29，App 1.7.11）**：「启用视觉」胶囊按钮改 `SwitchRow` 标准开关（左标签+右 Material Switch，绿轨道=开）；`onCheckedChange` 直调 `setVisionEnabled`（合并开关唯一写入口、双开红线零改动）；真机验证关→双 false / 开→双 true 联动正确。详见 docs/06 §18.5。

**UI 排版修复（2026-11-29，App 1.7.10）**：用户反馈两类排版问题——① thinking 三选项等窄按钮文字甩到第二行；② 选中态「● 」前缀使文字变长导致换行。修复：新增 `OptionButton`（选中态用**颜色**表达：绿底深字 SemiBold；未选中=透明底边框；`maxLines=1+ellipsis+softWrap=false`），替换 8 处「● 前缀」（两编辑页格式三选、thinking 三选、记忆权限三选、视觉启用开关、ProfileRow 使用中）；effort 六快选项改 `FlowRow` 自然换行。纯 Compose UI 层，引擎/数据模型/协议/DB 零改动。详见 docs/06 §18.4。

**验收**：App JVM 单测 **289/289**、插件 harness **82/82**（插件零改动）、真机 1.7.10 覆盖安装配置全保留 + uiautomator 结构核验 + 视觉模型子代理（GLM-5.3-Flash）逐图审查 9 张截图确认排版 PASS（视觉链路 e2e 36/36 为 1.6.1 基线复跑，本轮未改桥接/引擎行为面，不需复跑）。

**应用分身（多用户 user 999）部署（2026-11-29，插件 1.4.2）**：App 与插件已在 ColorOS MultiApp 的 **user 999** 独立跑通并真机验证。三处关键改动与结论：
1. **回环端口在 user 间共享**（同一网络命名空间）——两实例必须用不同端口，否则后启动者抢占。现约定 **user0=18765 / user999=18766**，实测两者可同时 LISTEN。
2. **插件去硬编码**：原 4 处 `/data/data/com.tencent.mm/MicroMsg` 在分身下必然 `Permission denied`（分身微信数据在 `/data/user/999/...`）。新增 `wcaiMicroMsgRoot()` 按 `hostContext.getFilesDir()` 父目录动态解析（无 Context 时仅测试夹具可注入根目录）。
3. **修掉一个真机 P1 回归**：ASR 提交 `c7d6f2c` 误将 voice2 代码块插入 `wcaiResolveOriginalByMd5` 与 `wcaiResolveImageFileOnce`，引用未定义变量 `bufid`；**BeanShell 的 `EvaluationError` 不被脚本层 `catch(Throwable)` 捕获**，会让真机图片消息整条不回复。harness 因 JVM 上目录不存在（`listFiles()` 返回 null、循环体不执行）而长期漏检。已修，并新增 2 项 harness 护栏（含变异测试验证有效）。
4. **分身 WAuxiliary 必须手工开双开关**：总开关打开后需先重启分身微信，单项开关才可用；两者都开 + 重启后 `plugin.log` 才出现 `v1.4.2 已加载 · 桥接 127.0.0.1:18766`。
5. **分身侧白名单语义**：比对的是**消息 sender**，应填「给分身发消息的人」（主账号 `wxid_43xuohs6jj0t22`），填成分身自己（`wxid_lj6mn43zqmhi29`）则真机等于不工作。

**验证**：插件 harness **98/98**（+2 分身回归护栏）、App 单测 **315/315**（分身适配时 307，本轮修复后 315）；分身 `/v1/ping` = `1.8.1/ready`、`plugin_last_seen_at` 非 0；合成事件经 18766 走**真实 DeepSeek** 回复成功（1432ms）。分身配置从 user0 复制（Key 完好 35/35/51 位），触发开关按用户要求**保持关闭**，白名单已改主账号。详见 `docs/03-installation.md` §4.0。

**当前消息重复问题修复（2026-11-29，App 1.8.1）**：用户反馈分身「只说了一句，AI 却说发了两声」。取证结论：插件/App 日志与 DB 均只有 **1 条**消息（消息未重复），直接原因是测试期间注入的同会话历史残留（上一轮 AI 回了「收到收到…」）导致模型误读。借此发现并修复两个真实缺陷：
1. **时间戳单位无防御**：新增 `normalizeTimestampMs`（<1e11 视为秒 ×1000），在 `BridgeJson.parseEvent` 的 message/history 统一归一化——否则秒/毫秒混用会让 `recentMessages` 排序错乱且 `mergeHistory` 的 `<2000` 去重失效。
2. **`mergeHistory` 当前消息去重不可靠**：原实现 `removeAll{...out.indexOf(it) > out.size-3}` 在遍历中改集合且条件脆弱；主流程「先落库再读 recentMessages」使 stored 必含当前消息，插件 `getMsgId()==0` 时也会漏排 → 当前消息同时进 history 与末尾，模型看到重复一轮。改为 `isCurrentMessage`（优先 msgId 判等，退化到「同文本+<2s」），对 stored 与 pluginHistory 双源过滤，排序用归一化时间。
单测 **315/315**（+8）；变异测试确认新用例非空转（删除过滤后 2 项 FAIL）。真机 App 1.8.1 复测：干净会话「你好」不再误判，同会话二次「你好」仍正常（真实 DeepSeek 1107ms / 964ms）。详见 `docs/06-testing.md` §18.9。

**12-04 历史交付版本**：App **1.8.1**（versionCode 31，debug，minSdk 26 / targetSdk 34；**语音 ASR（1.8.0）+ 按钮宽度对齐（1.7.12）+「启用视觉」标准开关（1.7.11）+ 选项按钮排版修复（OptionButton 颜色化选中态 + effort FlowRow）** + Typography 固定颜色清理 + Snackbar 白底黑字修复 + 视觉模型配置 UI 改版 + 模型页改版 + 聚合元数据预填 + 思考参数自主配置 + 审查遗留补齐 + **2026-12-04 审查修复批次 1/2（media_path 信任边界 + 记忆范围固定 + VoiceWav 加固，见 §0.0-5/6）**，协议/DB schema 未变）/ 插件 **1.4.3**（构建标记 `p32-prune`、`build 20261203a`；语音 ASR + 多用户 MicroMsg 根目录动态解析 + **P1-N1 语音只按 bufid 精确定位（删除全局最近文件回退）**；协议 voice_b64/voice_ms 仍为可选字段）/ 桥接协议 **v1**（Phase B/C1/C3 新增字段全部可选，C4 系列与语音 ASR 新增字段均向后兼容；**media_path 字段 App 已不再采信桥接来源值**）。

### 0.1 交接速览

- **12-10 源码进度**：联系人搜索、排序和 Android 集成测试已完成，隔离真机分身 **5/5 通过**（§0.0-30）。后续候选为联系人刷新性能和 ASR 日常启用。真实账号切换、OEM 云备份和设备迁移验收暂缓，恢复条件见 §0.0-32。
- **12-10 分身语音验收**（§0.0-31）：连续两条均转写并回复，第二条数字不符。HTTP 503 占位回退通过，6382 单条复测识别到正确数字，但回复附加说明。原配置已恢复，自动 ASR 保持关闭。
- 版本保持协议 v1、**DB v3**。**App JVM 最新 408 项通过**，插件仿真 **199 项**、E2E 主机检查 **22 项**沿用 12-07 基线。当前交付 APK 为 12-10 原签名构建，已覆盖安装，分身真实联系人界面复核通过（§0.0-30）。
- 12-08 正式部署复核中，机主 user 0 的桥接端口为 18765，App 自动回复暂停，插件停用（1.4.3）。分身 user 999 的端口为 18766，插件为 **1.4.7 `20261207c`**（12-08 部署，通讯录同步闭环用户确认通过，§0.0-29），ASR 服务配置保留且自动转写关闭，自动回复启用。历史事故和兼容性说明见 §0.0-6、§0.0-8，当前设备约束见 §0.0-9。模拟器（emulator-5554，AVD wcai_e2e_test）可用且干净，E2E/OEM 哨兵已跑通（§0.0-20/21）。
- 保留 `config.prop`、App 设置、DB 和微信数据。`/v1/debug/settings` 整体替换设置，只用于隔离环境。凭据不写入仓库、文档、日志、截图或提交。媒体字节保存在 App 私有缓存，数据库只记媒体元信息。
- 语音以消息标识和账号目录进行精确归属，没有可靠关联时保留 `[语音]`。图片继续使用现有宿主缓存解析，调试剩余插件改动时保持单个消息 worker。

---

## 1. 仓库地图与必读文件

工作区：`D:/WeChatAI_Mobile`（Windows + Git Bash/MSYS；命令里的绝对设备路径前加 `MSYS_NO_PATHCONV=1`）。

### 1.1 目录职责

| 路径 | 职责 | 何时读 |
|---|---|---|
| `HANDOVER_NEXT.md` | 本文 | 必读 |
| `app/` | Android App（Kotlin/Compose） | 必读关键文件见下 |
| `app/src/main/java/com/wechatai/app/core/media/` | **Phase B/C1/C3/C4**：图片缓存/解析/视觉描述 + `MediaFetcher`（表情包 URL 下载/SSRF 白名单）+ `LastMedia`（最近媒体指针/重发）+ `VisionDescCache`（C4.1 描述缓存） | 改图片/表情包/重发/视觉链路时必读 |
| `plugin/WeChatAI/` | WAuxiliary 插件（BeanShell：main.java + src/*.java） | 必读 |
| `test/plugin-harness/` | 插件 JVM 仿真测试（BeanShell + MockHost，完整工作区 **199 项通过**） | 改插件时读 |
| `tools/` | 构建/部署/测试脚本、Mock LLM（含视觉模式） | 用到时读 |
| `docs/` | 01 架构、02 桥接协议、03 安装、04 记忆人格、05 工具安全、06 测试、07 限制 | 选读（细节权威文档） |
| `dist/` | 交付物：App 1.8.1 APK（12-08 重构建，内置插件 1.4.7）+ 插件 1.4.7 zip（历史 1.7.12 / 1.4.2 / 1.4.3 / 1.4.6 保留） | 发布时更新 |
| `reports/` | 真机验收截图证据（gitignored） | 只看证据，不要读 |
| `resume.sh` | 一键构建+单测+插件打包 | 必读命令 |

### 1.2 必读文件（按阅读顺序）

1. `app/build.gradle.kts`（版本 1.5.0/versionCode 8、SDK、依赖、preBuild 同步插件 assets）
2. `app/src/main/AndroidManifest.xml`（FGS、权限、WakeReceiver/WakeService、BootReceiver）
3. `app/src/main/java/com/wechatai/app/core/model/Models.kt`（**ChatEvent 的 msgType/mediaPath/imageMd5/imageUrl/imageKey/imageB64/imageMime；ReplyMedia 与 AgentReply.media（C3）；StoredMessage 的 msgType/mediaPath/mediaMd5（C4.2 DB v2）**）
4. `app/src/main/java/com/wechatai/app/core/bridge/BridgeJson.kt`（**协议解析：Phase B/C1 媒体可选字段与长度上限；C3 `replyResponse` 输出 `reply.media`**）
5. `app/src/main/java/com/wechatai/app/core/media/MediaCache.kt`（**B1：base64→魔数→大小→.part→rename→trim 40 文件/32MB；C1：`storeBytes` 字节落盘入口**）
6. `app/src/main/java/com/wechatai/app/core/media/LastMedia.kt`（**C3 新增：`CachedMedia(path,kind,mime,md5,at)` + JSON 往返/容错；DB kv `media_last_<talker>` 的载体**）
7. `app/src/main/java/com/wechatai/app/core/media/ImageMediaResolver.kt`（事件→缓存；**C1：image 只用 b64、emoji 优先 b64 否则白名单 URL 下载**）
8. `app/src/main/java/com/wechatai/app/core/media/MediaFetcher.kt`（**C1 新增：`MediaFetcher`/`HttpMediaFetcher` + `isAllowedUrl` SSRF 白名单**）
9. `app/src/main/java/com/wechatai/app/core/media/ImageDescriber.kt`（**B2：LlmVisionDescriber，视觉提示词与失败返回 null**）
10. `app/src/main/java/com/wechatai/app/core/agent/ToolProtocol.kt`（**C3：解析 reply JSON 的 `resend_last_media` 标记（缺省 false）**）
11. `app/src/main/java/com/wechatai/app/core/agent/AgentEngine.kt`（**事件处理主流程 + resolveImageDescription（C4.1 缓存/C4.3 统计）+ 当前消息文本附带识别结果；C3：lastMediaProvider / hasCachedMedia / 意图兜底 / `buildResendMedia`（≤500KB）；C4.2：L0 媒体元信息落库；C4.4：`reanalyzeMedia`**）
12. `app/src/main/java/com/wechatai/app/core/agent/PromptBuilder.kt`（**媒体说明 Phase B/C1 四态 + C3「重发媒体」条件段（`hasCachedMedia`）**）
13. `app/src/main/java/com/wechatai/app/AppContainer.kt`（**mediaCache/mediaResolver(HttpMediaFetcher)/视觉 describer 注入、resolveMedia；C3：`rememberLastMedia`/`lastMedia` kv 持久化**）
14. `app/src/main/java/com/wechatai/app/BridgeController.kt`（HTTP 路由/鉴权；**debug/logs、debug/state.media、debug/state.vision、debug/media/history、debug/media/reanalyze、apiKey/token 掩码**）
15. `app/src/main/java/com/wechatai/app/core/llm/Llm.kt`（**多模态：LlmImage/LlmMessage.images，OpenAI/Anthropic/Gemini 序列化**）
16. `app/src/main/java/com/wechatai/app/core/config/Config.kt`（**VisionConfig(enabled/consent/provider/maxTokens)** + AppSettings；**SettingsRedaction 掩码六组凭证**、KvRetention 清理契约见 §4.2）
17. `app/src/main/java/com/wechatai/app/core/agent/Consolidator.kt`（L1 提取跳过纯占位消息）
18. `app/src/main/java/com/wechatai/app/data/WeChatAiDb.kt`（SQLite schema **v2**（C4.2）：messages 含 msg_type/media_path/media_md5，onUpgrade v1→v2 只 ADD COLUMN、onDowngrade 保留数据；媒体字节不落库，仅 `kv` 存 `media_last_*`/`vision_desc_*`）
19. `plugin/WeChatAI/main.java`（入口回调 + 构建注释行，配合版本强制重编译；当前 build 20261207c，version 1.4.7）
20. `plugin/WeChatAI/src/Service.java`（**消息入口/非文本分流/单 worker/B1 缩略图解析与 base64/C1 表情 XML md5+cdnurl 解析/语音 bufid 精确定位（P1-N1，无全局回退）/定时 tick**）
21. `plugin/WeChatAI/src/Bridge.java`（事件组装：**image_md5/image_url/image_key/image_b64/image_mime 可选字段**（C1 中 image_md5/image_url 复用为表情语义）、HTTP、回复处理、history 归一化；**C3：`wcaiSendAppMedia` 解析 reply.media → 写文件 → sendImage**）
22. `plugin/WeChatAI/src/Config.java`（插件 config.prop 键；Phase B/C1/C3 未新增键；`wcai_trace_enabled` 默认 false）
23. `plugin/WeChatAI/src/Http.java`（**v1.3.2 重写响应读取：分块 byte[16KB] + 一次性 UTF-8 解码；4MB 上限；不得回退逐字符读**）
24. `test/plugin-harness/src/harness/MockMsg.java`（测试用消息对象：text/image/emoji/**imgPath/imageMsgNull**；C1 表情用例直接用 `content` 传入原始 XML）
25. `test/plugin-harness/src/harness/MockHost.java`（**C3：`sentImages`、`MOCK_MEDIA_BYTES`、`replyMode=media/media-bad`**）
26. `test/plugin-harness/src/harness/Harness.java`（插件仿真测试入口/**199 项断言**，Phase B 用例在 #12 附近、C1 表情 XML 用例在其后、C3 媒体回复用例在 #14、通讯录同步用例在尾部）
27. `test/plugin-harness/src/android/os/PowerManager.java`（JVM stub；缺它 harness 会 loadJava 失败）
28. `app/src/test/java/com/wechatai/app/core/MediaFetcherTest.kt`（**C1 新增：SSRF 白名单 + HttpMediaFetcher 失败语义，纯 JVM 不联网**）
29. `tools/install_on_target.sh`（内置默认 APK 已指向 `dist/WeChatAI-App-1.8.1-debug.apk`）、`tools/build_plugin.py`、`tools/check_target.sh`、`tools/mock_llm.py`（**视觉模式 + C3 重发意图 mock**）
30. `app/src/main/java/com/wechatai/app/core/media/VisionDescCache.kt`（**C4.1 新增：`CachedVisionDesc`/`VisionDescStore`/`VisionDescCache`；key=`vision_desc_*`，provider/model/BaseURL 维度失效，读写异常静默**）
31. `app/src/main/java/com/wechatai/app/core/media/ImageDescriber.kt`（**C4.3 增强：`VisionDescResult(description, latencyMs, promptTokens, completionTokens)` + `DetailedImageDescriber`；`LlmVisionDescriber` 实现它，旧 `ImageDescriber` lambda 仍兼容**）
32. `app/src/test/java/com/wechatai/app/core/VisionDescCacheTest.kt`（**C4.1 新增：8 项缓存单测**）
33. `app/src/test/java/com/wechatai/app/core/AgentEngineTest.kt`（**C4.1 新增 6 项 + C4.4 新增 6 项**）；`BridgeController.debugState` 新增 `vision` 统计块
34. `app/src/main/java/com/wechatai/app/data/DbMigrations.kt`（**C4.2 新增：DB 版本 + v1→v2 迁移 SQL 清单（纯 JVM 契约）**）
35. `app/src/test/java/com/wechatai/app/core/MediaPersistenceTest.kt`（**C4.2 新增：6 项——StoredMessage 默认/内存 store 往返/messagesWithMedia 过滤排序/limit/迁移 SQL 契约/幂等**）
36. `app/src/main/java/com/wechatai/app/core/memory/AgentStore.kt` + `InMemoryAgentStore.kt`（**C4.2：`messagesWithMedia(talker?, limit)` 查询（接口默认空实现，SQLite/内存均实现）**）
37. `app/src/main/java/com/wechatai/app/core/config/ModelProfiles.kt`（**2026-11-28 模型页改版新增：ModelProviderProfile/ModelProfileEntry/ThinkingLevel/ModelPresets（预置上下文与思考等级启发式）；`AppSettings.modelProfiles` 存储**）
38. `app/src/main/java/com/wechatai/app/core/llm/ModelListClient.kt`（**模型页改版新增：三接口格式拉模型列表 + 非对话模型过滤；1.6.1 起 Result 携带 FetchedModel、Gemini 读 inputTokenLimit**）
39. `app/src/main/java/com/wechatai/app/ui/ModelScreen.kt`（**模型页改版重写第一级：配置列表（供应商备注_模型备注）+设为使用+添加；生成参数卡片保留；视觉改版后视觉卡片=摘要行+合并开关+复用按钮（平铺表单移除）**）
40. `app/src/main/java/com/wechatai/app/ui/ModelEditScreen.kt`（**模型页改版新增二级页：格式/Key/URL/备注/获取模型列表/勾选/修改窗口/删除**）
40a. `app/src/main/java/com/wechatai/app/ui/VisionEditScreen.kt`（**视觉改版新增：视觉编辑二级页（复用 ModelEditScreen 结构：接口与密钥/模型列表单选/视觉参数/DeepSeek Flash 预设/测试视觉）；只保存 provider/maxTokens 不触碰开关**）
40b. `app/src/test/java/com/wechatai/app/core/VisionConfigTest.kt`（**视觉改版新增 6 项：合并开关同步置位/不改 provider/旧数据两字段不一致兼容/isConfigured 双开红线/JSON 往返**）
41a. `app/src/main/java/com/wechatai/app/core/llm/ModelMetaClient.kt`（**聚合目录源（OpenRouter 公开目录，免 Key，内存缓存 6h，失败静默降级）**）
41b. `app/src/main/java/com/wechatai/app/core/llm/ModelMetaResolver.kt`（**匹配算法：目录 id 末段精确>前缀（剩余段须 `.-_`/数字）>后缀；上下文降级链=供应商真值>聚合>预置表；思考=供应商侧>名字启发式>目录推理标志，按接口格式/家族收敛**）
41. `app/src/main/java/com/wechatai/app/core/config/SettingsRedaction.kt`（**六组密钥掩码：provider.apiKey / vision.provider.apiKey / asr.provider.apiKey / search.apiKey / modelProfiles[].apiKey / bridge.token**）
42. `docs/prompts/code-review.md`（**完整代码审查提示词（新对话入口，见 §10）**）
43. `app/src/main/java/com/wechatai/app/core/media/VoiceWav.kt`（**语音 ASR：mp3→PCM(MediaCodec async)→WAV；P1-N3 加固——codec/线程/extractor 统一 finally 释放、单一单调总期限(20s)、仅 EOS 算成功、PCM 编码/块对齐校验、字节预算 min(maxSeconds,32MB)；纯 JVM 可测部分仅 pcmToWav**）
44. `app/src/main/java/com/wechatai/app/core/media/MediaCache.kt`（**B1 base64 落盘 + C1 storeBytes；P1-N2 新增 `readableFile(path)`：realPath + 目录包含校验，只放行 cache/media 内真实文件——视觉/ASR/重识别/重发读取统一入口**）
45. `app/src/androidTest/java/com/wechatai/app/core/media/VoiceWavInstrumentedTest.kt`（**项目首个 instrumented 测试，真机 9/9；合成静音 mp3 自包含夹具 + 真实 silkToMp3 产物；跑法严禁 `connectedDebugAndroidTest`（会卸载清数据），见 §0.0-6**）

### 1.3 App 其余文件的职责（无需全读）

- `core/agent/ToolProtocol.kt` / `ReplySanitizer.kt`：工具协议解析、回复消毒分段
- `core/persona/PersonaEngine.kt`：人格/态度有界演化（单步上限）
- `core/memory/*`：AgentStore 接口、SQLite 实现、检索
- `core/tools/Tools.kt`：工具注册/权限/限频/审计
- `service/AgentService.kt`：FGS（类型 dataSync，targetSdk 34）
- `service/WakeReceiver.kt / WakeService.kt`：被插件唤醒（兜底）
- `data/SettingsRepository.kt`：设置持久化（token、provider、**vision** 等）
- `ui/ModelScreen.kt`：**视觉模型配置 UI**（启用/同意/BaseURL/Key/模型/maxTokens/复用/预设/测试视觉）
- `ui/MainViewModel.kt`：设置更新、**测试视觉连接**（内联 PNG）
- `ui/*` 其他：Compose 界面（改功能通常不需要动）
- `deploy/PluginDeployer.kt`：App 内一键部署插件/导出 zip

---

## 2. 运行架构与协议

```
微信(WeChat 8.0.65, 进程内 LSPosed+WAuxiliary)
  └─ 插件 main.java onHandleMsg(MSG) → Service.wcaiOnHandleMsg
       ├─ 文本：命令(/ai) / 触发过滤 / 去重 / 限频 / 入队
       ├─ 图片：isImage() → msg_type=image，占位 [图片]
       │    ├─ 提取 image_md5 / image_url(big→mid，CDN key) / image_key
       │    ├─ getImgPath() 虚拟路径 THUMBNAIL_DIRPATH://th_<hash>
       │    └─ worker 内解析微信私有目录 th_<hash> → 读 ≤900KB → 魔数 → image_b64/image_mime
       ├─ 表情包：isEmoji() → msg_type=emoji，占位 [表情包]
       │    └─ C1：读原始 XML → md5 + cdnurl → 清洗 → image_md5/image_url（不下载、不读加密 emoji 缓存）
       ├─ 语音/文件/视频：只识别、不触发
       └─ 放入 LinkedBlockingQueue → 单 worker 线程（poll 60s 空闲 tick 做心跳/同步）
            └─ Bridge.wcaiDispatchToApp：ensure 唤醒 App → 唤醒锁 → 组装事件 JSON
                 → HTTP POST 127.0.0.1:18765/v1/event（Header X-WCAI-Token）
App(com.wechatai.app, FGS 常驻)
  └─ LocalHttpServer → BridgeController（鉴权/限频）
       → BridgeJson.eventFromRoot（Phase B/C1 媒体字段）
       → AppContainer.resolveMedia：ImageMediaResolver
            ├─ image：只用 image_b64 → MediaCache.storeBase64 → mediaPath
            └─ emoji：优先 image_b64，否则 SSRF 白名单 → HttpMediaFetcher（4s/6s/≤1.2MB）→ MediaCache.storeBytes → mediaPath
       → Phase C3：AppContainer.rememberLastMedia → DB kv `media_last_<talker>`（只存路径/kind/mime/md5/时间，不含字节）
       → AgentEngine.handleEvent：去重→存 L0→检索记忆/摘要/态度
            ├─ 视觉未配置：PromptBuilder 占位提示词（看不到画面/不要编造）
            ├─ 视觉已配置（image/emoji）：ImageDescriber 调视觉 API → 描述注入系统提示词 + 当前消息文本
            ├─ C3：lastMediaProvider 取该会话最近媒体 → PromptBuilder 追加「重发媒体」段（hasCachedMedia=true 时）
            └─ PromptBuilder 四态（图片有/无描述、表情包有/无描述）→ 主模型
       → LLM(OpenAI/Anthropic/Gemini) → 回复 → JSON action=reply（C3：可能带 reply.media[]）
       → 插件解析 reply → sendText(talker, text) → 微信
            └─ C3：reply.media 非空 → 解码写 cacheDir/wcai_send_<md5>.<ext> → sendImage(talker, path)
```

### 2.1 HTTP 协议（v1）

- 地址：`http://127.0.0.1:18765`，Header：`X-WCAI-Token: <App 设置里的 bridge.token>`（插件 config.prop 的 `wcai_bridge_token`）。
- 路由：`GET /v1/ping`、`GET /v1/plugin/config`、`POST /v1/event`、`POST /v1/heartbeat`、`GET /` / `/health`；仅 debug 构建：`POST /v1/debug/settings`、`GET /v1/debug/state`、`GET /v1/debug/logs?limit=`、`POST /v1/debug/consolidate`、`POST /v1/debug/reflect`、`POST /v1/debug/reset`、**C4.4：`GET /v1/debug/media/history?limit=&talker=`、`POST /v1/debug/media/reanalyze`（body `{"talker":"可选","limit":5,"force":false}`；视觉未配置返回 400）**。
- 事件 JSON（插件端组装在 `Bridge.wcaiBuildEvent`）：

```json
{"protocol":1,"event_id":"evt-<msgId>-<createTime>","plugin_version":"1.3.2",
 "host":{"ver_name":"8.0.65","ver_code":"2940","login_wxid":"...","device":"..."},
 "message":{"msg_id":123,"talker":"wxid_xxx","sender":"wxid_xxx","sender_name":"昵称",
            "is_group":false,"is_at_me":false,"text":"[图片]","msg_type":"image",
            "image_md5":"f62beb4c...","image_url":"305f0201...（图片消息：CDN key，非 URL，永不下载）",
            "image_key":"<32hex>","image_b64":"<缩略图 JPEG base64>","image_mime":"image/jpeg",
            "create_time":1795...},
 "history":[{"...":"可选历史，图片/表情已归一化为占位"}],
 "extra":{}}
```

表情包事件（C1；同一组字段，`image_url` 语义不同）：

```json
{"protocol":1,"event_id":"evt-124-1795...","plugin_version":"1.3.2",
 "message":{"msg_id":124,"talker":"wxid_xxx","sender":"wxid_xxx","sender_name":"昵称",
            "is_group":false,"is_at_me":false,"text":"[表情包]","msg_type":"emoji",
            "image_md5":"78c34c56324a85f32a983c9a3a12074b",
            "image_url":"http://vweixinf.tc.qq.com/110/20401/stodownload?m=78c34c...&filekey=...",
            "create_time":1795...}}
```

- **Phase B/C1 可选字段**（协议 v1 向后兼容；详见 `docs/02-bridge-protocol.md` §3.1）：
  - `image_md5`（≤128）：图片消息 = 微信图片 MD5；**表情包消息 = 表情资源 md5**
  - `image_url`（≤4096）：图片消息 = **新版 CDN key（不是 http URL，App 永不下载）**；**表情包消息 = 清洗后的 cdnurl http 直链（App 按白名单下载）**
  - `image_key`（≤128，AES key，仅图片消息、仅保存备用）/ `image_b64`（≤1,600,000 字符，图片缩略图 base64；表情包一般不带）/ `image_mime`（当前固定 image/jpeg，App 以魔数为准）
  - `media_path`：**App 侧产物，插件不上报**；插件事件中不出现（仅 App 内部 ChatEvent 使用）
- 兼容矩阵：新 App+旧插件=占位（旧插件同时忽略 `reply.media`，只发文字）；旧 App+新插件=忽略未知字段（emoji 的 image_url 不会被旧 App 下载）按占位（旧 App 无 `reply.media`）；新 App+新插件（emoji）=下载/可选视觉；新 App+新插件（image）=b64 缓存+可选视觉；新 App+新插件（C3）= `reply.media` → 插件 `sendImage`，失败只记日志；`protocol` 仍为 1。
- 回复 JSON：`{"ok":true,"action":"reply|skip|error","reply":{"text":"...","parts":["..."],"delay_ms":600},"engine":{...}}`；`skip` 带 `reason`（duplicate/paused/rate_limited…）。
- **C3 回复媒体**：`action=reply` 且重发命中时 `reply` 多一个可选数组 `media`（最多 1 项）：`{"media":[{"kind":"emoji","mime":"image/png","md5":"<32hex>","b64":"<base64>"}]}`；无媒体时不输出。插件 v1.3.2 解码写 `cacheDir/wcai_send_<md5>.<ext>` 并 `sendImage`，失败只记日志；旧插件忽略该字段。触发：模型输出 `resend_last_media:true`，或用户文本含「再发/重发/复读/再来一次/再来一张」的 App 兜底。
- **兼容性原则**：新增字段必须可选；旧 App 忽略未知字段，旧插件不带字段时 App 按文本处理；不要破坏文本链路。

### 2.2 插件配置（config.prop）

键：`wcai_bridge_host/port/token`、`wcai_enabled`、`wcai_trigger_mode`（all/keyword/whitelist/prefix）、`wcai_whitelist_users`、`wcai_keyword`、`wcai_group_enabled`、`wcai_group_trigger_mode`（at_me/all…）、`wcai_rate_limit`、`wcai_blacklist_*`、`wcai_sync_from_app`、`wcai_trace_enabled`（默认 false）、`wcai_selftest_send` 等；App 设置里的 triggers 会通过 `/v1/plugin/config` 同步覆盖（除 trace/selftest 等本地键）。**Phase B/C1/C3 未新增 config 键**（视觉配置只在 App 设置里，插件不感知；表情包字段随事件上报；C3 媒体随回复 JSON 下发；`wcai_trace_enabled` 仍默认 false）。

### 2.3 App 数据库与媒体缓存

表：`messages`（_id,msg_id,talker,sender,sender_name,is_self,text,create_time,event_id,**msg_type,media_path,media_md5（C4.2 DB v2）**）、`memories`、`summaries`、`persona`、`evolutions`、`attitudes`、**`contacts`（§0.0-28 DB v3：wxid PK/nickname/remark/synced_at/owner_wxid，通讯录同步专用，与 attitudes 分表）**、`tool_audit`、`kv`。**schema = v3**：`onUpgrade` v1→v2 只执行 3 条 `ALTER TABLE ADD COLUMN`（旧数据 msg_type 默认 text、media_* NULL，不丢数据），v2→v3 只 `CREATE TABLE IF NOT EXISTS contacts`（SQL 在 `DbMigrations`，有纯 JVM 契约单测），`onDowngrade` 保留数据（**1.5.0 起**；≤1.4.0 旧版无该处理，回装会因版本降级抛错，需清数据回退；旧版打开 v3 库忽略多出的 contacts 表）。媒体**字节不落库**：messages 只存元信息（media_path 指向私有 `cache/media/`）。**C3 起 `kv` 保存 `media_last_<talker>` 重发指针；C4.1 起 `kv` 保存 `vision_desc_<内容标识>` 视觉描述缓存**（均不含图片字节）。

媒体缓存（不入库）：`<cacheDir>/media/img_<md5或eventId>.<jpg|png|gif|webp>`（`/data/user/0/com.wechatai.app/cache/media/`）；先写 `.part` 再 rename；trim：最多 40 个文件且总量 ≤32MB，按修改时间删旧；系统清缓存/卸载会删除。C1 起表情包下载的字节也走 `MediaCache.storeBytes`（同一套魔数校验/原子写/trim），文件名优先用表情 md5。**C3 重发直接读取该目录中最近一张缓存文件**（不复制、不重新下载），文件被 trim/清理后重发失效。

---

## 3. 环境与命令（直接复制可用）

- JDK：`C:/Program Files/HBuilderX.4.76.2025082103/HBuilderX/plugins/amazon-corretto`
- Android SDK：`D:/WeChatAI_Mobile/toolchain/android-sdk`
- Python：`D:/Python/python.exe`（或 `python`）
- adb 已加入 PATH；目标设备序列号 `8d70e509`（USB；**设备有锁屏密码，真机操作前确认已解锁**）
- 目标机：OnePlus PJZ110 / Android 17 (SDK 37) / KernelSU + Zygisk LSPosed / 微信 8.0.65 / WAuxiliary 1.2.7.r1499.4dcd678
- App 包名：`com.wechatai.app`；**App 1.8.1（versionCode 31，targetSdk 34，minSdk 26，debug；DB v3）**；**同时装在 user0 与 user999**
- 12-10 隔离验收与正式安装后的分身界面复核见 §0.0-30，12-08 插件和 DB 迁移验收见 §0.0-29。机主 user 0 使用 1.4.3（停用），插件目录为 `/sdcard/Android/media/com.tencent.mm/WAuxiliary/Plugin/WeChatAI/`。分身 user 999 使用 **1.4.7 `20261207c`**，目录为 `/storage/emulated/999/Android/media/com.tencent.mm/WAuxiliary/Plugin/WeChatAI/`。分身自动 ASR 关闭，机主 App 暂停且插件停用。获批更新时先备份，逐文件覆盖并保留 `config.prop`。
- 交付物与 sha256：
  - `dist/WeChatAI-App-1.8.1-debug.apk` = `6f0506662bdd7858de8cac9264a1411e8484138c45216eb445cb1ad3accbaa1d`（**当前交付，2026-12-10 原签名重构建**：含通讯录同步及搜索排序，内置插件 1.4.7/20261207c，DB v3，versionCode 31。12-08 构建 `c358a7b6…` 可从 Git 历史回溯）
  - `dist/WeChatAI-App-1.7.12-debug.apk` = `8ad1ab951b7169995b6c4e3278e59ddf2b7961a4a1143ccf056ac0a191ab665b`（历史交付，保留）
  - `dist/WeChatAI-Plugin-1.4.7.zip` = `12232e7f5be7b1a2488f10a5481bce54c2449830075bea9f11911644733da134`（**当前交付，2026-12-08**：通讯录同步 + 代次护栏 + 退避，build 20261207c）
  - `dist/WeChatAI-Plugin-1.4.6.zip` = `e5192aee93c16bf15040c96cd862f78cb6928e16a82cefc4f221b8f5bbb5276e`（上一交付，保留）
  - `dist/WeChatAI-Plugin-1.4.3.zip` = `e41dd73a3d197601eeebbb0986504e8db4b07ce484bc0a20b80c9bd0996948f7`（历史交付，机主插件仍在用，保留）
  - `dist/WeChatAI-Plugin-1.4.2.zip` = `5cf82e2d3409ca64237e55029dac8feb01f319d8f94b20e63e1ca10b3b1db24a`（历史交付，保留）
  - 历史产物已清理（2026-11-28，git 历史可回溯；Phase A/B/C1/C3/C4.1/C4.3 验收记录见 `docs/06-testing.md` §10/§11/§12/§13/§14）
  - 插件的 1.2.1 / 1.2.2（C1）、1.3.0 / 1.3.1（C3）为开发中间版本（未保留独立 zip）；**当前交付为 App 1.8.1（12-10 原签名重构建）+ 插件 1.4.7**，App 1.8.1 APK 的 assets 内置插件副本为 **1.4.7**（与 `dist/WeChatAI-Plugin-1.4.7.zip` 逐字节一致；P3-8 起插件部署的 VERSION 文件与导出 zip 名都读取该副本的 info.prop，读不到回退 `unknown`）

构建 + 单测 + 打包（等价 resume.sh）：
```bash
cd D:/WeChatAI_Mobile
export JAVA_HOME='C:/Program Files/HBuilderX.4.76.2025082103/HBuilderX/plugins/amazon-corretto'
export ANDROID_HOME='D:/WeChatAI_Mobile/toolchain/android-sdk'
./gradlew :app:testDebugUnitTest :app:assembleDebug --no-daemon   # App 单测 408 项应全绿（构建会 preBuild 同步插件 assets；独立验证加 --rerun-tasks）
python tools/build_plugin.py                                      # 生成 dist/WeChatAI-Plugin-<version>.zip
```

插件仿真测试（改插件必跑，当前 **199/199**）：
```bash
bash test/plugin-harness/run.sh mock                  # BeanShell JVM 仿真（199 项断言）
bash test/plugin-harness/run.sh real 18765 <token>    # 真实 App 桥接（可选）
```

真机部署：
```bash
bash tools/check_target.sh        # 只读检查（PASS/WARN/FAIL）
bash tools/install_on_target.sh   # 安装 App 1.8.1 + 推送插件（脚本默认 APK 已指向 dist/WeChatAI-App-1.8.1-debug.apk；失败按 docs/03 手动；**注意：脚本内 MSYS_NO_PATHCONV=1 会吞路径转换，Windows 下用 APK="D:/..." 绝对路径传参**）
```

**插件更新（关键坑，实测多次踩中）**：
WAuxiliary **按 `info.prop` 的 version 缓存已编译插件**。只改 `src/*.java` 或 `main.java` 不升版本，重启微信后仍运行旧代码。必须：
1) 升 `info.prop` 的 version；2) 改 `main.java`（加/改一行注释即可，当前 build 20261207b）；3) 整目录重推（或 `tools/install_on_target.sh`）；4) 强制停止并重启微信；5) 确认 plugin.log 出现新版本号与心跳/配置同步。

微信侧还需：微信→设置→WAuxiliary→插件→插件设置，打开「插件总开关」，再单独启用 WeChatAI，重启微信。

App 调试接口（本机 PC）：
```bash
adb forward tcp:18765 tcp:18765
# token 在 App shared_prefs 的 settings_json 里：
MSYS_NO_PATHCONV=1 adb shell run-as com.wechatai.app cat /data/data/com.wechatai.app/shared_prefs/wechatai_settings.xml
curl -H "X-WCAI-Token: <TOKEN>" http://127.0.0.1:18765/v1/ping
curl -H "X-WCAI-Token: <TOKEN>" http://127.0.0.1:18765/v1/debug/state     # 含 media{last_*} / vision{requests,cache_hits,...}
curl -H "X-WCAI-Token: <TOKEN>" "http://127.0.0.1:18765/v1/debug/logs?limit=50"
# C4.4（仅 debug）：历史媒体列表 / 按需历史媒体重识别
curl -H "X-WCAI-Token: <TOKEN>" "http://127.0.0.1:18765/v1/debug/media/history?limit=10"
curl -H "X-WCAI-Token: <TOKEN>" -H "Content-Type: application/json" -X POST \
  -d '{"limit":5,"force":false}' http://127.0.0.1:18765/v1/debug/media/reanalyze
```
`/v1/debug/state` 对主模型、视觉、搜索、桥接、模型配置库及 ASR 六组凭证做掩码。debug 改设置和清数据需要桥接令牌。

外部 Mock LLM（PC 上；需要时启动）：
```bash
python tools/mock_llm.py 19090        # OpenAI 兼容 mock：工具/巩固/反思 + 视觉模式（C1 复用）+ C3 重发意图
adb reverse tcp:19090 tcp:19090
# 然后 POST /v1/debug/settings 把 provider 指向 http://127.0.0.1:19090/v1
# 视觉模式：请求含 OpenAI image_url / Anthropic image / Gemini inline_data 时返回固定描述；
# C3：用户文本含「再发/重发/复读/再来一次/再来一张」时返回带 resend_last_media:true 的回复；
# GET http://127.0.0.1:19090/__stats 可看 requests/tool_calls/consolidations/reflections/vision
```
隔离 Android E2E 需要无微信的独立次用户，且已安装 debug App、桥接已开启令牌鉴权。脚本写入测试设置并产生测试数据。现有机主和常用分身均禁止运行。脚本申请并清理本次 ADB 映射，启动本机回环 mock。参数示例中的端口应按测试环境替换。

```bash
python tools/e2e_test.py --serial TEST_SERIAL --user 110 \
  --device-bridge-port 18776 --host-bridge-port 28776 \
  --device-llm-port 19091 --host-llm-port 29091
```

日志：
- 插件日志：`/sdcard/Android/media/com.tencent.mm/WAuxiliary/Plugin/WeChatAI/plugin.log`（WA 写，可能延迟刷盘）
- 插件 trace：`.../WAuxiliary/Cache/wcai_trace.log`（需 config.prop `wcai_trace_enabled=true`，默认关闭；`[IMG]` 诊断在此）
- 表情包诊断（C1）：插件 `plugin.log` 一行 `[EMOJI] rawLen=... md5=... urlLen=... urlHost=...`（不打印完整 URL）；App 日志 `表情包缓存成功: path · N B · ext` / WARN `表情包缓存失败（回落占位）`
- 重发媒体诊断（C3）：App 日志 `已附加重发媒体: <kind> <N>B`、`命中重发意图（模型未加标记，兜底附加媒体）`、`重发媒体失败或缺失（忽略）`；插件 `plugin.log` `已重发媒体: wcai_send_<md5>.<ext> · N B · kind=…` / `重发媒体失败…`；trace（默认关）含 `resp media n=…`、`media decoded len=…`、`media file=…`、`media sendImage ok`
- App 日志：App 内「运行日志」；debug 接口 `GET /v1/debug/logs?limit=`（默认 100，1..500）
- DB：`adb exec-out run-as com.wechatai.app cat databases/wechatai.db > wechatai.db`（注意 `adb shell cat` 会被 CRLF 破坏二进制）
- 线程栈：`kill -3` 抓 `/data/anr/trace_*`

---

## 4. 现有关键实现细节（改代码前必读）

### 4.1 插件侧（BeanShell）

- 入口：`main.java onHandleMsg(Object msgInfoBean)` → `Service.wcaiOnHandleMsg`。
- **非文本分流**（Service.wcaiOnHandleMsg）：
  - `m.isText()` → 原文本逻辑（命令/触发/去重/限频/入队）；
  - `m.isImage()` → `msg_type=image`、content=`[图片]`，并提取图片字符串字段（见 B1）；`m.isEmoji()` → `msg_type=emoji`、content=`[表情包]`，并解析 XML 的 md5/cdnurl（见 C1）；
  - 其他（voice/file/video）→ 只 trace 打标、不触发；
  - 触发规则：非文本走 `wcaiShouldTrigger(..., isMedia=true)`：私聊沿用 whitelist/all；群聊**仅 @我**（微信图片消息本身无法携带 @，实际基本不触发）；`/ai` 命令仍只对文本生效；自己发出的媒体直接忽略。
- **单线程 worker（v1.0.8 起）**：onLoad 只启动一个 worker 线程；worker 用 `LinkedBlockingQueue.poll(60s)` 取任务，空闲 tick 时执行心跳/配置同步（`wcaiRunPeriodicTick`）。**不要新增第二个脚本线程/定时器**——BeanShell 解释器锁在脚本方法执行期间持有，多线程会互相永久阻塞（v1.0.4~1.0.7 实测 scheduler sleep 60s 持锁导致 worker 卡死/延迟）。C1 表情 XML 解析、C3 回复媒体写文件与 `sendImage` 都在既有回调/worker 路径内完成，未新增线程。
- **B1 图片通道（v1.1.2，worker 内完成）**：
  1. 事件入队前（onHandleMsg 内）提取 `imageMd5=getImageMsg().getMd5()`、`imageUrl=bigImgUrl 空则 midImgUrl`、`imageKey=getKey()`、`imageLocalPath=getImgPath()`；`ImageMsg=null` 或异常时字段留空；
  2. worker 中 `wcaiResolveImageFile(localPath, md5)`：`THUMBNAIL_DIRPATH://th_<hash>` → 枚举 `/data/data/com.tencent.mm/MicroMsg/*/image2` 账号目录，拼 `<hash前2>/<hash3-4>/th_<hash>`，最多 **6 次 × 250ms** 重试；找不到再用 `md5` 找原图 `<md5>.jpg`（原图多为 wxgf，会被魔数拒绝）；
  3. `wcaiReadImageBase64(path)`：文件 ≤**900KB**，流式读取，校验 JPEG（FF D8 FF）/PNG/GIF 魔数，Base64 NO_WRAP 返回；
  4. 事件带 `image_b64`+`image_mime=image/jpeg`（无则不带）；`media_path` 恒为空；诊断走 trace 不污染 plugin.log。
- **C1 表情包通道（v1.2.3，回调/worker 线程内完成）**：
  1. `m.isEmoji()` 时 `msgType=emoji`、content=`[表情包]`；
  2. 读取 `m.getContent()` 原始 XML，`wcaiExtractXmlAttr(xml, "md5")` / `wcaiExtractXmlAttr(xml, "cdnurl")`（简单扫描，容忍 `name = "value"` 两侧空格，不依赖正则）；
  3. `wcaiNormalizeCdnUrl(url)`：`*#*`→`:`、`&amp;`→`&`，仅接受 `http(s)://` 且长度 12~4000，否则置空；
  4. 复用事件可选字段上报：`image_md5`=表情 md5、`image_url`=清洗后 cdnurl；不带 `image_key`/`image_b64`/`media_path`；
  5. 诊断日志一行 `[EMOJI] rawLen=... md5=... urlLen=... urlHost=...`（`wcaiUrlHost` 只取 host 且 ≤80 字符，**绝不打印完整 URL/filekey**）；
  6. **不读取/不解密** `/data/data/com.tencent.mm/MicroMsg/<账号>/emoji/<md5>`（真机确认文件头随机、加密），**不联网、不调用 `downloadImg`**；下载与视觉识别全部在 App 侧。
- **C3 回复媒体发送（v1.3.2，worker 内完成）**：
  1. `Bridge.wcaiHandleAppResponse` 解析成功回复后，先按 `parts`/`text` 发送文字（与原逻辑一致）；若 `reply.media` 非空，`Thread.sleep(300)` 后调 `wcaiSendAppMedia(talker, mediaArr.optJSONObject(0))`（**只取第 1 项**）；
  2. 校验 `b64` 非空且 ≤**900,000** 字符 → `android.util.Base64.decode` → 校验解码后非空且 ≤**700,000** 字节；
  3. 按 `mime` 推断扩展名（png/gif/webp，默认 jpg），文件名 `wcai_send_<md5>.<ext>`（md5 为空时用时间戳），写入插件 `cacheDir`；
  4. 确认文件存在且长度 >0 后调用 WA `sendImage(talker, f.getAbsolutePath())`；成功日志 `已重发媒体: <name> · <N>B · kind=…`；任何异常只 trace/log，**不重试、不影响已发文字**；
  5. 全部动作在发送回复的既有 worker 线程内完成，**不新增线程/定时器**；`reply.media` 最多 1 项，第 2 项起忽略。
- **WA `downloadImg` 不可用（禁止项）**：同步调用会永久阻塞（图片文件写入 WA Cache 但调用不返回）；后台线程调用会卡在 BeanShell 解释器锁（ANR trace：`Thread-6 Blocked waiting to lock held by Thread-5`），拖死 worker 甚至微信。**任何线程都不要调用它**。
- **wxgf 发现（B1 探针，2026-11-25 21:26）**：图片消息 XML 的 `cdnbigimgurl/cdnmidimgurl` 是新版 CDN **key**（形如 `305f0201...`），不是 http URL；`getKey()` 返回 32hex AES key；`getImgPath()` 返回 `THUMBNAIL_DIRPATH://th_<hash>`；微信原图 `<md5>.jpg` 是 wxgf 私有 HEVC（38 字节头 + 标准 HEVC Annex-B：VPS/SPS/PPS/IDR），本阶段不解码；缩略图 `th_<hash>` 是已解密 JPEG（约 120~180px）。
- **BeanShell 兼容禁忌（踩过坑）**：方法参数不能加 `final`；不要用 `try { return ...; } finally {}`；**不要用 `byte[]`/`char[]` 作为脚本方法参数/返回值**（ClassCastException，`byte[]` 只能作局部变量，方法间传 base64 `String`）；**不要用 `java.nio.file.Paths.get`**（插件环境不可用，统一 `java.io.File`）；`hostContext.sendBroadcast` 可能卡住，需异步 + 限时 join；HTTP 请求仍用 UTF-8 字符串拼接发送，**响应读取必须用分块字节读取（局部 `byte[16KB]`）+ 一次性 UTF-8 解码**（v1.3.2 修复：逐字符解释执行读含媒体 base64 的大响应会卡死 worker）。
- `cacheDir` 是 WA 插件缓存目录（`/sdcard/Android/media/com.tencent.mm/WAuxiliary/Cache`）；B1/C1 不使用，**C3 把待重发媒体写成 `wcai_send_<md5>.<ext>`**（发送后未主动删除，量小可手动清理）；历史遗留的 `wcai_img_*.jpg` 可清理。
- **C1 代码清理项（已处理）**：`Service.java` 的重复 `wcaiExtractXmlAttr` 定义与未使用探针 helper 已在 `564234d` 清理；当前仅保留一份定义，**不要动 `wcaiNormalizeCdnUrl`/`wcaiUrlHost`**。

### 4.2 App 侧

- `BridgeJson.eventFromRoot` 解析 `message.*` 到 `ChatEvent`：`msgType`（text/image/emoji，非法回落 text）、`mediaPath`（可选）、媒体可选字段（空串→null；`image_b64` >1,600,000 字符 / `image_url` >4096 / md5/key >128 丢弃）；媒体消息若 `text` 为空用占位兜底。**`image_url` 语义随 `msgType` 变化（image=CDN key；emoji=可下载直链），解析层只透传、不下载。**
- `BridgeJson.replyResponse`（C3 扩展）：`action=reply` 且 `reply.media` 非空时输出 `reply.media:[{kind,mime,md5,b64}]`（b64 不截断）；无媒体时**不输出**该字段，普通文本回复结构不变。
- `MediaFetcher.kt`（C1 新增）：`fun interface MediaFetcher.fetch(url, maxBytes): ByteArray?` + `HttpMediaFetcher`。`MediaFetcher.isAllowedUrl` 做 **SSRF 白名单**：仅 http/https、URL ≤4096、host 以 `.qq.com`/`.qpic.cn`/`.weixin.qq.com`/`.wechat.com`/`.gtimg.cn`/`.tencent.com` 结尾（含前导点），拒绝 localhost、IPv4/IPv6 字面量、file/ftp 等协议与超长 URL。`HttpMediaFetcher`：connect **4s** / read **6s**、最多手动重定向一跳、逐跳校验并使用已确认的公网地址、微信 UA、仅 2xx、分块读取 >`maxBytes` 放弃、任何异常返回 null；**非法 URL 直接返回 null，不发起网络请求**。
- `ImageMediaResolver.kt`（C1 扩展）：`image` 事件**只用 `image_b64`** → `storeBase64`（`image_url` 是 CDN key，绝不下载）；`emoji` 事件优先 `image_b64`，否则 `isAllowedUrl(image_url)` 通过后 `fetcher.fetch(url, MediaCache.MAX_BYTES)` → `cache.storeBytes(bytes, imageMd5 ?: eventId)`；任一步失败/异常返回 null。
- `MediaCache.storeBytes`（C1 新增）：非空、≤`MAX_BYTES`（1,200,000）、魔数校验（JPEG/PNG/GIF/WEBP）、原子写 `.part`→rename、trim 40 文件/32MB；`storeBase64` 解码后委托 `storeBytes`（单一落盘路径）。
- `LastMedia.kt`（C3 新增）：`data class CachedMedia(path, kind, mime, md5, at)` + `toJson/fromJson`（空白/非法 JSON/缺 path 返回 null，不抛异常）；只存指针元信息，**不含媒体字节**。
- `AppContainer.resolveMedia`（在 `BridgeController.handleEventBody` 里、送 engine 之前）：`ImageMediaResolver` 处理 image/emoji → 更新 debug state `media.last_*` 并记日志：image 成功 INFO `图片缓存成功: path · N B · ext`、失败 WARN `图片缓存失败（回落占位）`；**emoji 成功 INFO `表情包缓存成功: path · N B · ext`、失败 WARN `表情包缓存失败（回落占位）`** → 用 `event.copy(mediaPath=...)` 交给引擎。**C3：成功时 `rememberLastMedia` 把 `CachedMedia` 写入 DB kv `media_last_<talker>`；`lastMedia(talker)` 供引擎读取（文件失效时返回 null）。**
- `AgentEngine.handleEvent`：paused/configured/dedupe → 存 L0（占位文本及媒体元信息，DB v2）→ 检索 memory/summary/attitude → **`resolveImageDescription`**（C4.1/C4.3 扩展）：**image 或 emoji** + vision.isConfigured + mediaPath 非空 + describer 存在时，先查描述缓存（key=`image_md5` 或本地文件 SHA-256，provider/model/BaseURL 一致才命中）→ 命中直接复用（日志 `视觉描述缓存命中: <前100字>`，不调视觉 API）→ 未命中调视觉（`DetailedImageDescriber.describeDetailed` 返回 usage/耗时；旧 `ImageDescriber` 退化为计时+0 用量）→ 成功记 INFO `视觉识别成功: <前100字>`、写缓存、回调 `VisionOutcome(miss)`；失败/null 记 `视觉识别失败（回落占位）`、不写缓存、回调 `VisionOutcome(fail)` → **当前消息文本附带识别结果**（`event.text + "（图片内容：" + desc.take(800) + "）"`，emoji 即 `[表情包]（图片内容：…）`）→ `PromptBuilder.buildSystem` → LLM → 存回复。
- **C3：`AgentEngine` 重发媒体**：构造提示词前 `lastMediaProvider(talker)` 取最近媒体，`hasCachedMedia` 传入 `PromptBuilder`；循环中 `ToolProtocol` 解析每次模型输出的 `resend_last_media`，命中记 `pendingResend=true`；最终回复前若未命中但用户文本含「再发/重发/复读/再来一次/再来一张」，`autoResend=true` 并记 `命中重发意图（模型未加标记，兜底附加媒体）` → `buildResendMedia` 校验 `isFile`、`0<size≤MAX_RESEND_BYTES=500_000`，读文件 Base64 成 `ReplyMedia(kind,mime=按扩展名,md5,b64)`（最多 1 项）；失败记 `重发媒体失败或缺失（忽略）`、文字照发。
- `PromptBuilder` 四态：image+有描述 →「通过视觉模型看到了画面内容：<描述>」+「只能依据识别结果，不要编造」；image+无描述 → 原占位文案（看不到画面/不要编造/可请对方文字说明）；**emoji+有描述（C1）** →「对方刚发来一个微信表情包，你通过视觉模型看到了图案内容…可以在回应里体现含义/氛围，但只能依据识别结果、不要编造」+ 禁说「看不到/表情包是空的/没加载出来」+ 历史占位与本条无关；**emoji+无描述** → Phase A 占位文案（无法读取表情包画面与含义/禁止编造）。文本消息不插入媒体段。
- **C3：`PromptContext.hasCachedMedia`** 为 true 时追加「## 重发媒体（可选；用户明确要求时必须执行）」段：说明本会话有最近缓存媒体、用户明确要求重发时**必须**在 reply JSON 输出 `"resend_last_media": true`（否则系统不会发图）、一次最多一张、用户没要求不得主动重发、历史重发过仍要响应再次要求，并给示例；无缓存媒体时该段完全不出现。
- `Llm.kt`：`LlmImage(base64, mime)`、`LlmMessage(role, content, images=emptyList())`；**无图时请求体与改造前完全一致**（OpenAI content 仍是 String）；有图时 OpenAI `content:[{type:"text"},{type:"image_url",image_url:{url:"data:<mime>;base64,..."}}]`、Anthropic `{type:"image",source:{type:"base64",media_type,data}}`、Gemini `inline_data:{mime_type,data}`；Anthropic/Gemini 原有 role 合并逻辑保留并拼接 images。
- `VisionConfig`（AppSettings.vision）：`enabled=false`、`consent=false`、`provider`、`maxTokens=900`（P3-9 已删除死字段 `timeoutMs`，视觉超时实际用 `provider.timeoutMs`）；`isConfigured() = enabled && consent && provider.isConfigured()`（双开关，隐私同意必须显式打开）。UI 在「模型」页视觉区（启用/同意/BaseURL/Key/模型/maxTokens/复用上方配置/DeepSeek Flash 预设/测试视觉-内联 PNG）。
- `ImageDescriber.kt`：`fun interface ImageDescriber.describe(path, config): String?`（旧接口，测试 lambda 可直接用）；**C4.3 新增** `data class VisionDescResult(description, latencyMs, promptTokens, completionTokens)` + `interface DetailedImageDescriber : ImageDescriber { fun describeDetailed(...): VisionDescResult? }`，`LlmVisionDescriber` 实现 detailed（`describe` 委托），返回 `LlmResponse.usage` 与耗时。提示词/文件 >2MB/非图片/HTTP 错误/空文本 → null。**任何失败都回落占位**。
- debug：`GET /v1/debug/logs?limit=` 返回内存日志；`/v1/debug/state` 含 `media{last_at,last_path,last_bytes,last_ok}`、**C4.3 `vision{requests,cache_hits,api_calls,failures,latency_ms_total,prompt_tokens,completion_tokens,last_at,last_latency_ms,cache_enabled}`**，并对六组凭证掩码（`SettingsRedaction`）。
- `VisionDescCache.kt`（C4.1 新增）：`CachedVisionDesc(desc,providerType,providerBaseUrl,model,latencyMs,promptTokens,completionTokens,at)` + `VisionDescStore`（kv 抽象）+ `VisionDescCache`（key=`vision_desc_<content key>`；BaseURL 去尾斜杠；provider/model/BaseURL 不一致 miss；空描述不写；读写异常静默）。AppContainer 用 WeChatAiDb kv 实现 store，`EngineState` 累计 `VisionOutcome`。
- `WeChatAiDb`：schema **v2**（C4.2），`onUpgrade` v1→v2 只执行 `DbMigrations.V1_TO_V2` 的 3 条 `ALTER TABLE messages ADD COLUMN`（msg_type/media_path/media_md5），`onDowngrade` 保留数据；`appendMessages/recentMessages/readMessage/messagesWithMedia` 读写新列。媒体**字节不落库**（messages 只存路径/标识；C3 `kv` 存 `media_last_*`、C4.1 `kv` 存 `vision_desc_*`）。
- C4.4 `AgentEngine.reanalyzeMedia`：读取 `store.messagesWithMedia(talker?, limit)` → 文件仍在则构造 `ChatEvent` 走 `resolveImageDescription`（复用 C4.1 缓存；force 时 `ignoreCache=true` 强制重新识别并覆盖缓存）→ 汇总 `MediaReanalysisReport(scanned/processed/cachedHits/apiCalls/failures/missing/items)`；不触发主模型回复、不写 L1/L2。BridgeController debug 路由 `POST /v1/debug/media/reanalyze` 与 `GET /v1/debug/media/history` 使用它。

### 4.3 触发/安全现状态

- 触发模式：**whitelist**，仅 `wxid_lj6mn43zqmhi29`（用户第二账号，昵称「渚」）。测试账号由用户控制，**不要改成 all**。
- 插件已启用：WA 插件总开关 + WeChatAI 单插件开关。
- 后台存活：ColorOS 需把 **微信** 和 **WeChatAI App** 的耗电管理都设为「完全允许后台行为」（已设置，勿取消）。
- 模型配置：设备当前配置以 `/v1/debug/state` 为准；**不要把任何 API Key/token 写入仓库/文档/日志/截图/提交信息**（文档一律用 `sk-***` 占位）。B2 真机验收时曾临时在设备填入用户真实 DeepSeek Key（含 `deepseek-flash` 视觉配置），后续新会话先检查/清理，不要把 Key 带出设备。
- 视觉隐私：必须 enabled+consent 双开才会上传图片/表情包；插件不联网、不调用视觉 API。
- **下载边界（C1）**：只有 `msg_type=emoji` 允许 App 按 `image_url` 下载，且必须过 `MediaFetcher.isAllowedUrl`（腾讯系域名白名单）；图片消息的 `image_url` **永不下载**；不打印完整 `cdnurl`（含 filekey）或 `image_key`。
- **重发边界（C3）**：只重发本会话 `media_last_<talker>` 指向的最近一张缓存媒体（源文件 ≤500KB、插件 b64≤900,000 字符/解码≤700KB）；不重发未缓存/更早历史媒体、不跨会话；`reply.media` 一次最多 1 项；插件发送失败只记日志、不重试；不新增插件 config 键。
- **测试账号**：仅 `wxid_lj6mn43zqmhi29`；C1 真机验收 2026-11-26 18:49 使用该账号发表情包；C3 真机验收 2026-11-26 23:09/23:15 同一账号发送「再发一遍刚才那个表情」。

### 4.4 Phase C3 链路速查（重发媒体）

1. 服务端**只存指针**：`media_last_<talker>` 在 DB kv，值 = `CachedMedia` JSON（path/kind/mime/md5/at）；文件在私有 `cache/media/`。
2. 提示词：`hasCachedMedia=true` → 追加「重发媒体」段；`resend_last_media:true` 是模型→App 的内部标记，**不出现在桥接协议**。
3. 回复：`AgentEngine` 命中标记或意图兜底 → `buildResendMedia`（文件 ≤500KB）→ `reply.media`（1 项）；无媒体不输出字段。
4. 插件：`reply.media[0]` → 解码（b64≤900,000 字符、解码≤700KB）→ `cacheDir/wcai_send_<md5>.<ext>` → `sendImage`；文字先发、300ms 后发媒体；失败只记录；trace 埋点保留但**默认关闭**（`wcai_trace_enabled=false`，开启会增加 sdcard I/O）。
5. 兼容：旧插件忽略 `reply.media`；旧 App 不产生 `reply.media`；`protocol` 仍为 1；不新增插件 config 键。
6. 回归红线：不能回退「逐字符读 HTTP 响应」（v1.3.2 已修）；不能在插件新增线程；不能因为重发失败影响文字回复。

---

## 5. Phase B/C1/C3/C4 真机验收证据（2026-11-25 / 11-26 / 11-27）

自动化基线：Phase B 时 App **63/63**、插件 **54/54**；Phase C1 后 App **83/83**、插件 **59/59**；Phase C3 后 App **97/97**、插件 **67/67**；Phase C4.1/C4.3 后 App 112/112；**Phase C4.2/C4.4 后 App 124/124、插件 67/67**；**P1/P2 修复后 App 169/169、插件 67/67（插件零改动）**；补测试缺口第一批后 App 175/175、插件 71/71（§17.6）；第二批后 App 190/190、插件 71/71（§17.7）；P1-3 备份加固后 App 197/197、插件 71/71（§17.8）；P2-3 媒体边界后 App 204/204、插件 71/71（§17.9）；P2-4 记忆开关后 App 219/219、插件 71/71（§17.11）；P2-8 慢请求保护后 App 227/227、插件 71/71（§17.12）；P3-1 文件名清洗后 App 227/227、插件 76/76（§17.13）；P3-2 过期媒体清理后 App 227/227、插件 80/80（§17.14）；审查遗留补齐后 App 233/233、插件 82/82、e2e 36/36（§17.15，2026-11-28）；**模型页改版后 App 257/257（§18）→ 聚合元数据补充后 App 277/277（§18.1，App 1.6.1）→ 思考档位接入请求 App 300/300（App 1.7.0）→ 家族修正 App 301/301（App 1.7.1）→ **直传简化 App 284/284（App 1.7.2）→ 档位探测/对照组 App 292/292（App 1.7.3/1.7.4）→ **思考参数自主配置 App 282/282（App 1.7.5）→ thinking 加 disabled 选项 App 283/283（§18.2，App 1.7.6）→ 视觉 UI 改版 App 289/289（§18.3，App 1.7.7）**、插件 82/82、e2e 36/36（2026-11-28 真机验证）→ **语音 ASR App 307/307、插件 96/96（1.8.0）→ 分身适配+当前消息去重 App 315/315、插件 98/98（1.8.1/1.4.2）→ 审查修复批次1 App 319/319、插件 113/113（1.4.3）→ 批次2 App 322/322、VoiceWav instrumented 9/9 真机（§0.0-5/6，2026-12-04）→ 12-05/06 分批提交 App 343/插件 150（§0.0-12~16）→ **12-06 审查修复+加固 App 349/插件 154（§0.0-17/18）→ P2-D 按会话媒体 App 356/插件 154/E2E 主机 14（§0.0-22，当前基线）**（详见 `docs/06-testing.md` §2/§3/§12/§13/§14/§16/§17/§18；12-06 验收见 §18.21–18.25）。

### 5.1 B1 图片传输（2026-11-25 21:26 探针 + 21:44 验收）

真机（OnePlus PJZ110 / Android 17 / 微信 8.0.65 / WAuxiliary 1.2.7.r1499.4dcd678），App 1.1.1 + 插件 1.1.2，第二账号 wxid_lj6mn43zqmhi29 发图：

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

补充：缓存文件与微信缩略图 sha256 一致；探针确认为新版 CDN key + wxgf(HEVC) 原图 + th_<hash> 已解密 JPEG（详见 §4.1）。

### 5.2 B2 视觉模型（2026-11-25）

配置：App「模型」页视觉区开启「启用视觉」+「同意上传图片」，OpenAI 兼容，DeepSeek 官方 API `deepseek-flash`，maxTokens=900（Key 为会话内临时配置，未写入任何文件）。合成图片事件经真实桥接 127.0.0.1:18765 注入，验证完整 App 链路：

```text
App 日志:
视觉识别成功: 这张图片的客观描述如下：主体：一位Q版（Chibi）风格的二次元女孩…蓝色长发…女仆头饰…尾鳍…

主模型回复:
这个小蓝毛女仆好可爱，敬礼的姿势加上围裙上的小鲸鱼，有点戳到我。你是刷到觉得可爱，还是最近在补番解压呀？

engine:
provider=DeepSeek model=deepseek-flash latency=1482ms（端到端 4.76s）
```

Mock 视觉服务另验：视觉请求体含 `data:image/jpeg;base64,`（OpenAI image_url），主模型提示词含视觉描述；`/__stats.vision` 递增。失败降级（未配置/未同意/文件缺失/HTTP 错误/空描述）由单测覆盖。

**真实微信图片验收（2026-11-25 22:06，第二账号 wxid_lj6mn43zqmhi29 发图）**：插件 `图片本地命中: …/image2/6b/be/th_6bbeaa… · b64Len=6560` → App `图片缓存成功: …/cache/media/img_9cb50d6a94922bff9fcdb04ba2117ea8.jpg · 4919B` → 视觉识别出「前景盛开的白色花枝 + 背景层叠深色山脉」，主模型回复「这张舒服，白花配着后面的山，虽然有点糊但很有那种山里的安静劲儿。是你爬山路上拍的？」（端到端 4.54s，无编造）；缓存文件与微信缩略图 sha256 一致（`f734efcc…`，4919B，68×120 JPEG）。

**发现的坑（已修，重要）**：用户连发多图时，历史里累积的多条 `[图片]` 占位会让主模型误判「三张图没加载出来」并忽略视觉描述。修复：① 视觉识别结果同时附在当前 user 消息文本（`[图片]（图片内容：…）`）；② 提示词明确禁止说「看不到/没加载出来/显示空白」，并说明历史里的 `[图片]/[表情包]` 只是旧消息占位、与本条图片无关。修复后真机复测通过（见 docs/06 §11.2）。

### 5.3 Phase C1 表情包语义（2026-11-26 18:49）

真机（同 §5.1 设备），App 1.2.0 + 插件 1.2.3（`构建 emoji-c1`），第二账号 wxid_lj6mn43zqmhi29 发表情包：

```text
插件日志:
[EMOJI] rawLen=1764 md5=78c34c56324a85f32a983c9a3a12074b urlLen=324 urlHost=vweixinf.tc.qq.com
WeChatAI 收到表情包消息，已入队: wxid_lj6mn43zqmhi29 · msgId=...
WeChatAI 已回复 渚 · 1 段 · 1496ms

App 日志:
表情包缓存成功: /data/user/0/com.wechatai.app/cache/media/img_78c34c56324a85f32a983c9a3a12074b.jpg · 64854B · jpg
视觉识别成功: ...（本次为 Mock 视觉，返回固定描述）

/v1/debug/state:
media.last_ok=true
```

- 探针事实：表情 XML 含 `md5` 与 `cdnurl`；`cdnurl` 是 http 明文直链（`*#*`→`:` 清洗后可直接下载、免鉴权），返回明文 PNG/JPEG/GIF（同一样本实测 PNG 300×287 138KB，另一枚返回 JPEG 64854B）；本地 `MicroMsg/<账号>/emoji/<md5>` 是加密文件，本阶段不用。
- App 链路：BridgeJson → ImageMediaResolver（emoji 分支）→ 白名单下载 → MediaCache.storeBytes → mediaPath → 视觉（Mock，请求体含 `data:image/...;base64,`）→ PromptBuilder 表情包有描述态 → 主模型正常回复。
- 降级路径（视觉未配置/下载失败/白名单拒绝/GIF 不被 provider 支持）由单测与 harness 覆盖，回落 Phase A 占位文案。
- **真实视觉 API 复测通过（2026-11-26）**：用户临时提供 DeepSeek Key（不写入仓库/文件，测试后已从设备清除）；合成表情事件（真实表情包 PNG）→ 视觉准确识别「中老年男性、黑络腮胡、白色圆环头箍、紫色外衣」→ 主模型回复「这是好事啊——所以是什么好事，说来听听？」，端到端 5.35s。

### 5.4 Phase C3 AI 主动重发最近媒体（2026-11-26 23:09 / 23:15）

真机（同 §5.1 设备），App 1.3.0 + 插件 1.3.2（`构建 c3-media2`），第二账号先发表情包（App 缓存成功），再发「再发一遍刚才那个表情」：

```text
插件 trace / 插件日志（Mock 视觉+主模型，23:09）:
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

真实 DeepSeek 主模型 + 真实微信（23:15）：

```text
App:
已附加重发媒体: emoji 138429B
回复(DeepSeek/deepseek-flash, 1484ms)（2 段：好，再发一次～ / 这是最后一遍啦…）

插件 trace:
resp bytes=188439
resp media n=1
sendText ok 0/1
media sendImage ok

插件日志:
WeChatAI 已回复 渚 · 2 段 · 1534ms
WeChatAI 已重发媒体: … · 138429B
```

- 发送文件 sha256 与源表情包完全一致（`87cf8c54…`）；微信侧先收到文字、随后收到同一张表情。
- **真实 API 合成事件兜底**：模型未输出 `resend_last_media` 时 App 命中意图兜底并附加媒体（media_count=1），日志 `命中重发意图（模型未加标记，兜底附加媒体）`。
- **验收中发现并修复的 bug**：插件 `Http.java` 原逐字符解释执行读取响应，188KB 含媒体响应会卡死 worker（真实微信侧完全不回复）；v1.3.2 改为分块字节读取（局部 `byte[16KB]`）+ 一次性 UTF-8 解码，188,439B 约 90ms 读完，4MB 上限不变。详见 `docs/06-testing.md` §13。
- 本次未收集截图/未做用户确认；插件 trace 与日志为证据；测试后已恢复 Mock 配置、关闭 trace、清除临时 Key。

### 5.5 回归

- 文本消息：正常回复（652ms），工具/记忆/人格链路未改动；
- 图片消息：B1 缓存 + B2 视觉不回归；`image_url`（CDN key）仍**永不下载**（`MediaFetcher` 单测 + resolver 规则覆盖）；
- 表情包：C1 后可下载+视觉识别（见 §5.3）；下载/识别失败仍回落 Phase A 占位，不阻塞文本链路；
- C3 重发：文字照发、媒体后发；旧插件忽略 `reply.media` 只发文字（兼容）；文件缺失/超限/解码失败均只记日志，不影响文字；
- 旧协议事件（无 image_* 字段）：解析为 null，按占位处理（单测覆盖）；
- 群聊媒体：仍仅 @我 触发（图片无法携带 @，实际基本不触发）。

### 5.6 Phase C4.1 视觉描述缓存 + C4.3 成本/延迟统计（2026-11-27）

真机（同 §5.1 设备），App **1.4.0**（versionCode 7）+ 插件 **1.3.2**（未改动），Mock LLM（`tools/mock_llm.py 19090` + `adb reverse`），通过真实桥接 `/v1/event` 注入合成媒体事件：

```text
4 个媒体事件（图片同 md5 ×2、表情包同 md5 ×2）
mock /__stats.vision: 3 -> 5（增量 2：只有 2 次真实视觉调用）
App /v1/debug/state.vision:
{"requests":4,"cache_hits":2,"api_calls":2,"failures":0,"latency_ms_total":22,
 "prompt_tokens":200,"completion_tokens":100,"cache_enabled":true}
App 日志: 视觉识别成功: ... / 视觉描述缓存命中: ...

重启 App（am force-stop -> am start）后再注入同 md5 图片+表情：
mock /__stats.vision 增量 0；state.vision={"requests":2,"cache_hits":2,"api_calls":0,...}

DB（拉取 databases/wechatai.db）：PRAGMA user_version=1（未迁移）；
kv 中 vision_desc_* 2 条，含 desc/model=mock-vision/latency_ms/prompt_tokens=100/completion_tokens=50/at
```

回归：
- **合成事件**：文本正常回复；新图片（新 md5）调用视觉、同图第二次命中；表情包正常；C3 重发文本返回 `reply.media` 1 项（kind=emoji、mime=image/png）。
- **真实微信（13:16–13:17，第二账号）**：文本回复 18ms；图片（`th_f7a1234b…`）→ 视觉识别 → 回复；表情包（md5 `d15bfd82…`，GIF 61,723B）→ 视觉识别 → 回复（377ms）；「再发一遍刚才那个表情」→ App 附加 61,723B → 插件 `wcai_send_d15bfd82….gif` sendImage（13:17:36 文字 / 13:17:37 媒体），微信侧收到同一表情。DB 新增真实图片/表情两条 `vision_desc_*`；App 无 ERROR、插件无发送失败。插件 harness 67/67 未变。

### 5.7 Phase C2 0 号实验：wxgf 原图获取时机（2026-11-27，C2 暂停）

3 轮真机（第二账号 wxid_lj6mn43zqmhi29 发图；PC 每 2s root 只读轮询 `image2`，第三轮同时记录前台焦点）：

| 轮次 | 收图 | 未查看阶段 | 点开证据 | 原图/hd 落盘 |
|---|---|---|---|---|
| 1 | 12:47:34 | ~51s 内无 | 12:48:2x 点开 | 12:48:25.71 · 39,162B wxgf |
| 2 | 12:52:51 | 12:53:03–12:55:00 无 | 实际点开较晚 | 12:57:26.38 · 116,492B（ICC 前缀变体） |
| 3 | 12:58:58 | 12:59:07–13:00:26 无 | **焦点 -> ImageGalleryUI 13:00:42.134** | **mtime 13:00:41.996（<0.5s）** |

结论：

- **原图/hd 只在设备使用者点开大图时由微信瞬时落盘**；未查看不出现、不后台自动下载；插件收图后 <1s 处理事件 → 事件处理时原图必然不存在，C2「原图优先」对当前消息不可行。
- **路径修正**：`image2/<缩略图 hash>/<缩略图 hash>.jpg`（`getImgPath()` 的 `THUMBNAIL_DIRPATH://th_<hash>` 去掉 `th_` 前缀），**不是** `<image_md5>.jpg`（3 轮 md5 路径均不存在）。
- **格式**：12 个离线样本（7KB~116KB）= `"wxgf"` + 可变长头（29/34/38/42B…及 ICC 607/613/697B）+ Annex-B（VPS/SPS/PPS/IDR）；解析器不能写死 38B。同刻还会生成 `th_<hash>hd` 普通 JPEG（约 3× 线性尺寸）。
- **决策**：按用户确认暂停 C2 主链路（不凭假设实现），转 C4；证据/样本见 `docs/06-testing.md` §15。若未来做「原图回补」再启用 HEVC 解码。

### 5.8 Phase C4.2 媒体落库（DB v2）+ C4.4 历史媒体重识别（2026-11-27）

真机（同 §5.1 设备），App **1.5.0**（versionCode 8，DB v2）+ 插件 **1.3.2**（未改），Mock LLM/视觉，真实桥接注入合成事件：

```text
迁移前（真实旧库）：PRAGMA user_version=1，messages 9 列，99 条
安装 1.5.0 首次启动后：user_version=2，12 列（+msg_type/media_path/media_md5），99 条不变（旧行 msg_type=text、media_* NULL）

注入图片事件（image_md5=feedc0de…）+ 文本事件：
GET /v1/debug/media/history → msg_type=image、media_path=…/img_feedc0de….jpg、media_md5=feedc0de…
POST /v1/debug/media/reanalyze {"limit":5,"force":false}
  → {"scanned":1,"processed":1,"cache_hits":1,"api_calls":0,"failures":0,"missing":0}
POST /v1/debug/media/reanalyze {"limit":1,"force":true}
  → api_calls:1（mock vision +1）
图片+表情两条 → {"scanned":2,"processed":2,"cache_hits":2,"api_calls":0}

重启 App（am force-stop -> am start）→ history 行仍在；reanalyze 仍 cache_hits=1/api_calls=0
回归：文本/图片/表情正常回复；C3 重发文本返回 reply.media 1 项（kind=emoji）
```

- 迁移 SQL 另用 sqlite3 对 v1 schema 模拟执行（旧行保留、3 列生效、v2 新库 schema 一致）；`DbMigrations` 有纯 JVM 契约单测。
- 验证用 DB 副本与微信原图样本已删除（仓库外不保留用户数据）。

### 5.9 P1/P2 修复迭代（2026-11-27，App 1.5.1；**未部署、无真机复跑**）

来源：`reports/code-review-20261127.md`（只读审查报告，未跟踪）。本轮只改 App 侧代码 + 文档，**插件零改动**、**协议/DB schema 未变**，因此未做真机验收（红线：本次不部署）。逐项证据与测试计数见 `docs/06-testing.md` §17。

- **P1-1** debug state 掩码补齐第 4 个密钥 `search.apiKey`（掩码逻辑抽为 `SettingsRedaction`，四个字段统一）。
- **P1-2** `HttpMediaFetcher` 关闭自动重定向；3xx 手动解析 `Location`（`URI.resolve`）并**重新过白名单**，最多 1 跳，最终仅 2xx。白名单未放宽。
- **P1-4** `kv` 生命周期：`clearContactData` 补删 `media_last_*`/`last_consolidated_*`/`mute_*`；`seen_event_*` 7 天 TTL + 引擎 24h 节流清理；`vision_desc_*` 上限 500（写入后按 rowid 裁剪）。契约集中在 `KvRetention`。
- **P2-1** 去重预检前移到 `handlePluginEvent`（限频/媒体解析之前），引擎内权威写入保留；重复事件不再二次扣额度/重复下载/后移指针。
- **P2-2** `PromptBuilder.buildSystem` 末尾按 `maxPromptChars` 整体截断（带「提示词已截断」标记）。
- **P2-5** `LocalHttpServer` 超 2MB 请求体直接 413 `payload_too_large`（不再截断成 400）；新增真实 socket 级 `LocalHttpServerTest`。
- **P2-6** token 比较改 `MessageDigest.isEqual`；删除死字段 `BridgeConfig.allowRemote`。
- **P2-7** `WakeReceiver` 只处理 `ACTION_WAKE`（不加 permission、exported 维持现状）。
- **顺路** P3-9 删除死字段 `VisionConfig.timeoutMs`；P3-13 注释更正；docs/02/03/04/07 与代码对齐。
- **测试**：`./gradlew :app:testDebugUnitTest --rerun-tasks` = **169/169**（124 + 45）；`bash test/plugin-harness/run.sh mock` = **67/67**。后续补测试缺口：第一批（§17.6）**175/175** 与 **71/71**，第二批（§17.7）**190/190** 与 **71/71**。
- **交付物**：`./gradlew :app:assembleDebug` → `dist/WeChatAI-App-1.5.1-debug.apk`（sha256 `bb79d17f21958ba69fbb1c2428770130eb2d91d2b340a2b9b0f3d00662310936`，AAPT 校验 versionCode 9 / versionName 1.5.1）；插件 1.3.2 未重建。（后续测试加固迭代重建为 1.5.2，P1-3 再重建为 1.5.3，P2-4 为 1.5.4，P2-8 为 1.5.5，见 docs/06 §17.7.1/§17.8/§17.11/§17.12）
- **测试缺口补齐（2026-11-27 晚，§17.6，纯 JVM 无行为变更）**：① DB 迁移从「只断言 SQL 字符串」升级为**真实 SQLite 执行**（新增 `sqlite-jdbc` 测试依赖；DDL 抽到 `DbSchema` 与运行时同源；`DbMigrationSqliteTest` 6 项：v1 库 99 条迁移后不丢、12 列、旧行默认 text/NULL、逐列不变、重复 ALTER 被拒、新建库与迁移库 schema 一致；已用变异测试证明非空转）；② 插件 harness 补 **>1MB 大响应**回归 4 项（复现 v1.3.2 卡死场景，`Http.java` 未改）。计数 169→**175** / 67→**71**。**第二批（缺口 4/8）**：补 `visionCacheKey` 边界 4 项（md5 长度 7/65、严格 8/64、大小写归一、>1.5MB 不缓存）；把 `AppContainer.allowRate` 抽为纯 JVM `RateLimiter`（行为不变）并补 7 项（窗口翻转/逐时间戳滑窗/会话隔离/**8 线程并发不超发**/空闲清理），另有 `shouldReflect` 首次覆盖 4 项；变异验证确认并发用例有效。计数 → **190** / **71**。
- **真机复跑（2026-11-27 23:03–23:22，点此已完成）**：1.5.1 覆盖安装数据不变；P2-6 鉴权 200/401×3 通过；P2-5 >2MB 413 且不进 router、恰好 2MB 仍 200；P1-1 临时假 Key 只显示 `tvly****cdef`；P2-1 二次投递 `skip/duplicate` 且 `media.last_at` 不变；P2-7 错误 action/无 action 均无反应、正确 action 才唤醒；P1-4 kv 清理 SQL 在真实 v2 库副本上成立；**P1-2 真实表情包直连 200 缓存成功（9,850B GIF）**；C4.2 落库/C4.4 重识别/C3 重发正常；`tools/e2e_test.py` **33/33**、App 单测 **169/169**、harness **67/67**。详见 `docs/06-testing.md` §17.5。

---

## 6. 限制与风险（当前）

- **图片只到缩略图（C2 已暂停，2026-11-27 实测）**：视觉输入是微信已解密的 `th_<hash>` JPEG（约 120~180px），大图/文字截图识别质量有限。**原图 wxgf/HEVC 只在设备使用者点开大图时由微信瞬时落盘（点开瞬间 <0.5s），未查看不出现、不后台自动下载；插件收图后 <1s 处理事件，因此事件处理时原图必然不存在** → C2「原图优先」不可行，已暂停主链路（如未来做「原图回补」再启用）。原图真实路径是 `image2/<缩略图 hash>/<缩略图 hash>.jpg`（去掉 `th_` 前缀），**不是** `<image_md5>.jpg`；格式为 `"wxgf"` + 可变长头（29/34/38/42B…/ICC 607/613/697B）+ HEVC Annex-B（VPS/SPS/PPS/IDR），解析器不能写死 38B。图片消息的 `image_url` 是 CDN key 不是 URL，**App 永不下载**；AES 解密未走通（无可用密文），`image_url/image_key` 仅保存备用。
- **表情包下载（C1）**：仅 `msg_type=emoji` 允许按 `cdnurl` 联网下载，且 host 必须在腾讯系白名单内；cdnurl 是 http 直链，**有时效性/可能失效**；超时 4s/6s、>1.2MB 放弃；任一失败回落占位（不重试、不阻塞）。
- **GIF/动图表情**：以原始字节交视觉 API，部分 provider 不支持 → 按失败降级；静态 PNG/JPEG 已真机实测。
- **本地 emoji 缓存不可用**：`MicroMsg/<账号>/emoji/<md5>` 是加密文件（文件头随机），C1 不使用；插件不读该目录、不调 `downloadImg`、不联网。
- **依赖微信已缓存缩略图**：聊天记录被清理、缩略图未落盘或文件 >900KB 时插件不带 b64，App 回落占位（不报错；插件最多 6 次×250ms 重试）。
- **媒体字节不落库、元信息落库（DB v2）**：messages 表存 `msg_type/media_path/media_md5`（C4.2），媒体**字节**仍在 `cache/media/`（40 文件/32MB，会被 trim/系统清理）；C3 在 `kv` 存 `media_last_*`、C4.1 存 `vision_desc_*`。历史图片/表情包 `text` 仍为占位；带 media_path 的历史消息可在文件仍在时按需重识别（C4.4 debug，不自动触发）。清数据会清空元信息与缓存键。
- **AI 重发媒体（C3）**：一次回复最多 1 张；App 源文件 ≤500KB（插件 b64≤900,000 字符、解码≤700KB，超限跳过）；只重发本会话最近一次缓存媒体，不重发未缓存/更早历史媒体、不跨会话；意图兜底为关键词匹配（再发/重发/复读/再来一次/再来一张），其它语义下可能误触发；插件发送失败只记日志、不重试、不影响文字回复；trace 默认关闭。
- **视觉描述缓存（C4.1）**：**条数上限 500**（P1-4c：写入成功后按 rowid 近似写入顺序裁剪，超出即删最旧；决策默认值），缓存 key 仍按 provider/model/BaseURL 维度失效（DB `kv`，每条约 0.5~1KB；清数据清空）；`image_md5` 由微信生成，同一图片重复发送可能不同 → 跨发送命中有限，收益主要来自同一内容重复出现与表情包资源 md5 稳定；无 md5 时用缓存文件 SHA-256 兜底；换 provider/model/BaseURL 视为 miss；统计为内存计数、App 重启清零（缓存仍在）；缓存 value 中描述为明文，仅存 App 私有 DB。
- **媒体落库/历史重识别（C4.2/C4.4）**：DB v2 迁移只 ADD COLUMN、不丢数据（真机 99 条旧库验证）；≤1.4.0 旧版回装会因版本降级抛错（需清数据），1.5.0 起 onDowngrade 保留数据；媒体**字节不落库**，仅存路径/标识，缓存被 trim/系统清理后该历史消息重识别返回 `missing`；重识别是**按需 debug 操作**（一次最多 20 条、会真实调用视觉 API 除非命中缓存、不触发回复/不写 L1/L2），`force=true` 会绕过缓存；v1 旧数据的图片/表情消息没有 media_path，无法被 C4.4 选中（预期）。
- **请求体/大小上限**：桥接请求体 2MB；插件原始图片 ≤900KB；App 解码/下载后 ≤1.2MB；`image_b64` >1,600,000 字符、`image_url` >4096、md5/key >128 丢弃；超限回落占位。
- **视觉 API 费用/延迟**：图片/表情包上传用户配置的视觉服务，费用自担；`deepseek-flash` 有 reasoning，单张约 1~5s，maxTokens 建议 ≥900；`deepseek-chat` 不支持图片。
- **隐私**：视觉必须 enabled+consent 双开；Key 只存设备 shared_prefs；debug 构建可被同机 root/调试读取，release 需关闭 `/v1/debug/*`；表情包图片由 App 直接向腾讯 CDN 取图（不经第三方），日志不打印完整 URL/Key。
- **BeanShell 雷区**：单 worker 线程不可加线程/定时器；不调用 WA `downloadImg`；插件按 version 缓存脚本，改插件必须升版本+改 main.java+整目录重推+重启微信。
- **微信风控**：仅白名单测试联系人，避免高频/群发。
- **已知历史问题**：极短时间连发多条（~1s 4 条）WA 回调可能丢个别消息；插件 log 刷盘有延迟；L1 记忆偶发漏（摘要能包含）；release 打包/签名未做；`docs/08-final-report.md` 未写。
- **交付遗留（非阻塞）**：无阻塞项（C3/C4.1/C4.3 真机验收通过；C1/C3 真实视觉/真实主模型复测均通过；临时 API Key 已从设备清除；插件 helper 重复/未使用项已清理）。`tools/install_on_target.sh` 内置默认 APK 已指向 `dist/WeChatAI-App-1.8.1-debug.apk`。C2 暂停结论与 12 个离线样本在仓库外（`D:/wcai_c2_samples/`），未来需要时再处理。
- **触发白名单未变**：仍采用既有白名单。可触发文本、图片、表情包和语音。`/ai` 只对文本生效。

---

## 7. 新功能状态与下一阶段

### 7.1 Phase B/C1/C3/C4.1/C4.3 已交付（不要重做）

- **B1**：插件读本地缩略图 → `image_b64` → App `cache/media` → `media_path`；失败降级占位。**不下载原图、不联网、不新增线程。**
- **B2**：`LlmMessage` 多模态 + `VisionConfig` 双开关 + `ImageDescriber` 视觉描述 + 主模型两段式；失败降级占位。
- **C1**：
  - 插件：emoji 原始 XML → `md5` + `cdnurl`（清洗）→ 复用 `image_md5`/`image_url` 上报；**不下载、不联网、不读加密 emoji 缓存、不调 `downloadImg`**；
  - App：`MediaFetcher`（SSRF 白名单：仅腾讯系域名、4s/6s、≤1.2MB）+ `MediaCache.storeBytes`；emoji 优先 b64、否则下载 → 私有缓存 → 视觉识别图案 → 描述注入系统提示词与当前消息文本；图片消息的 `image_url` 永不下载；
  - 提示词：图片/表情包四态（各有/无视觉描述）；失败回落 Phase A 占位文案；
  - 日志：插件 `[EMOJI] rawLen/.../urlHost`；App `表情包缓存成功/表情包缓存失败（回落占位）`。
- **C3（本次）**：
  - App：`LastMedia`/`CachedMedia` + DB kv `media_last_<talker>` 指针；`hasCachedMedia` 时提示词追加「重发媒体」段；`ToolProtocol` 解析 `resend_last_media`；模型漏标记时按「再发/重发/复读/再来一次/再来一张」兜底；`reply.media` 最多 1 项、源文件 ≤500KB；
  - 插件：`reply.media` → 解码写 `cacheDir/wcai_send_<md5>.<ext>` → WA `sendImage`；文字先发、300ms 后发媒体；失败只记日志；
  - 修复：`Http.java` 大响应分块字节读（16KB 缓冲 + 一次性 UTF-8 解码），188KB 含媒体响应约 90ms；
  - 测试：App **97**、harness **67**、Mock LLM 重发意图模式（`resend_last_media:true`）。
- **C4.1（本次）**：新增 `VisionDescCache`（DB kv `vision_desc_<key>`，key=image_md5 或文件 SHA-256；provider 类型/BaseURL/model 一致才命中；失败不缓存；读写异常静默）+ `DetailedImageDescriber`/`VisionDescResult` 返回耗时与 token；命中不调视觉 API，日志 `视觉描述缓存命中: …`；**DB 仍 v1**。
- **C4.3（本次）**：`VisionOutcome(hit|miss|fail, latencyMs, promptTokens, completionTokens)` → `EngineState`；`/v1/debug/state.vision` 输出 requests/cache_hits/api_calls/failures/latency_ms_total/prompt_tokens/completion_tokens/last_at/last_latency_ms/cache_enabled；只累计真实 API 调用，重启清零。
- **C4.2（本次）**：DB v1→v2，messages 增加 msg_type/media_path/media_md5（迁移 SQL 在 `DbMigrations`，onUpgrade 只 ADD COLUMN、onDowngrade 保留数据）；入站 image/emoji 媒体元信息随 L0 落库（字节不落库）；`AgentStore.messagesWithMedia` 查询。
- **C4.4（本次）**：`AgentEngine.reanalyzeMedia` + debug 路由 `POST /v1/debug/media/reanalyze`（talker/limit/force；只刷新 C4.1 缓存、不触发回复）与 `GET /v1/debug/media/history`（只读列表）。
- 调试：`/v1/debug/logs`、`/v1/debug/state.media`（图片/表情包共用）、**`/v1/debug/state.vision`（C4.3）**、debug state 密钥掩码。
- 测试：App **124**、harness **67**、Mock LLM 视觉模式（C1 复用）+ 重发意图模式（C3）、`MediaFetcherTest` SSRF 用例、`AgentEngineTest`/`CoreTest`/`PromptBuilderTest` C3 用例、**`VisionDescCacheTest` 8 项 + `AgentEngineTest` C4.1 6 项/C4.4 6 项 + `VisionDescriberTest` C4.3 1 项 + `MediaPersistenceTest` 6 项**。

**模型页改版（2026-11-28，用户 UI/操作逻辑任务 1，已交付）**：
- 数据：`ModelProviderProfile`/`ModelProfileEntry`（`AppSettings.modelProfiles`，settings_json 可选字段，旧 JSON 兼容）；`provider` 仍是「当前使用」权威配置，激活=拷贝（引擎/测试零改动）。
- 拉列表：`ModelListClient`（OpenAI `{base}/models` Bearer；Anthropic `{base}/v1/models` x-api-key；Gemini `{base}/v1beta/models?key=` 仅 generateContent 且读 `inputTokenLimit` 真值；非对话模型过滤；失败不抛异常）。**元数据预填（1.6.1）：并行拉取 OpenRouter 公开目录（`ModelMetaClient`，免 Key、内存缓存 6h、失败静默降级），`ModelMetaResolver` 按目录 id 末段精确>前缀（剩余段须 `.-_`/数字开头）>后缀匹配；上下文=供应商真值(Gemini)>聚合>预置表，思考=名字启发式+目录推理标志（off→中）；预置表已校正（deepseek 128K、gpt-4.1 1M）**。
- 预置：`ModelPresets` 按模型名启发式预填上下文（未命中 128K）与思考等级（reasoner/r1/o 系列/qwq→高，thinking/glm-4.5+/qwen3→中，其余关闭），修改窗口可改。
- UI：第一级=配置列表（`供应商备注_模型备注` + 格式·上下文·思考副标题 + 设为使用/●使用中）+「＋添加配置」，生成参数卡片保留为全局、视觉卡片不动；二级页=格式选项框/Key/URL/备注/获取模型列表/勾选/修改窗口 AlertDialog/保存校验（URL+≥1 模型）/删除（确认弹窗）。
- 安全：`SettingsRedaction` 五组掩码（新增 `modelProfiles[].apiKey`）。
- **思考参数自主配置（1.7.5；1.7.6 thinking 加 disabled）**：`ModelProfileEntry`/`ProviderConfig` 携带 `thinkingParam`（"" = 不添加；enabled / disabled）+ `reasoningEffort`（reasoning_effort 取值，"" = 不添加）；激活同步到 provider → `LlmRequest.thinkingParam/reasoningEffort` → OpenAI 兼容客户端**原样直传两个参数（无家族逻辑/无探测/无预填）**；Anthropic/Gemini 原生端点不注入；修改窗口 = thinking 三态选择（不添加/enabled/disabled）+ effort 开关与取值输入（快选 off/low/medium/high/xhigh/max，可手输任意值）；旧字段自动迁移（thinkingLevel 非 off → reasoningEffort；thinkingEnabled=true → thinkingParam=enabled）；默认两者都不添加 → 请求体与无思考参数完全一致。
- 测试：App 257（+24）、harness 82（插件零改动）、e2e 36/36；真机验证含断连错误路径、过滤 embedding、激活后真实事件回复、删除不影响 provider；**真机 UI 自动化注意：中文 IME 下 `input text` 不可靠、uiautomator dump 可能陈旧（docs/06 §18）**。

**视觉改版（2026-11-28，用户 UI/操作逻辑任务 2，已交付 App 1.7.7）**：
- 开关合并：`VisionConfig.withMergedSwitch(on)` / `mergedSwitchOn`（UI 单开关；开=enabled/consent 同步置 true、关=同步置 false；数据模型/JSON/`isConfigured()`/引擎零改动——隐私红线「双开才上传」不变，旧数据两字段不一致时显示为关）。
- 第一级（`ModelScreen` 视觉卡片）：说明文字 + 配置摘要行（标题=provider.name；副标题=`格式 · 模型 · maxTokens tokens` 或「未配置」；点击进二级页）+「● 启用视觉」合并开关（`MainViewModel.setVisionEnabled` 唯一写入口）+「复用语言模型配置」（拷贝主模型 type/baseUrl/apiKey/model，保留视觉侧 temperature=0.2/maxTokens=900/timeout=60s、name=视觉模型）；原平铺表单全部移除。
- 二级页（`VisionEditScreen` 新增，路由 `vision_edit`）：接口与密钥（格式三选/URL/Key/名称备注）+ 模型列表（`fetchModelList` 复用含聚合元数据；**单选**勾选，上下文为预填参考信息不落库）+ 视觉参数（maxTokens + DeepSeek Flash 预设 + ≥900 提示）+「保存配置」（校验 URL 非空+已选模型）与「测试视觉」（先静默保存再测，停留页面）；`saveVisionProvider` 只保存 provider/maxTokens、**不改动 enabled/consent**。
- 测试：`VisionConfigTest` 6 项；App **289/289**；harness 82/82（插件零改动）；真机：配置跨升级保留、蓝三角合成图片视觉回归（api_calls=1/failures=0）、UI 三处结构、开关关/开 → state 双字段同步 false/false → true/true（截图 `reports/ui-177/`）。

### 7.2 Phase C 后续建议（按优先级）

**C4 四项（C4.1 描述缓存 / C4.2 媒体落库 DB v2 / C4.3 成本统计 / C4.4 历史媒体重识别）均已交付并真机验收；C2 暂停。** 后续方向：

1. **语音 ASR**：语音消息下载/转写（避开 downloadImg；本地 ASR 或用户提供的 ASR API，隐私需双开关）。
2. **文件文本提取**：文档/文本类文件读取并注入上下文。
3. **C2 原图路线（暂停中，可选）**：0 号实验已证明原图只在用户点开大图时落盘、事件处理时不可得（§5.7 / `docs/06-testing.md` §15），**不要按原假设直接实现**。若用户仍要提升清晰度，先设计「原图回补」：插件在处理后续事件/空闲 tick 时检查本会话最近图片的原图是否出现 → 通过**可选补充事件**上报（不触发 AI 回复、不新增线程、协议仍 v1），App 静默升级缓存/描述缓存/重发指针；届时再实现 WxgfParser + MediaCodec 解码（样本与格式结论已备好，仓库外）。
4. **release 打包/签名加固**：release 构建、签名、关闭 `/v1/debug/*`、隐私政策；**用户明确暂不 release，仅记录，不启动**。

> 备注：`Consolidator` 仍按文本精确等于占位串跳过 L1（Phase A 行为）；DB v2 后如需让历史媒体描述参与长期记忆，应改按 `msg_type` 判定并另行设计，当前**不自动写入 L1/L2**。

#### 7.2.1 附录：C2 wxgf 原图——2026-11-27 实测修正与暂停结论

- **时机修正（3 轮真机）**：原图只在**设备使用者点开大图**时由微信瞬时落盘（第三轮前台焦点切到 `…gallery.ImageGalleryUI` 与文件 mtime 相差 <0.5s）；未查看时**不会出现**、也不会后台自动下载。插件在收图后 <1s 即处理事件 → **事件处理时原图必然不存在**，C2「原图优先」对当前消息不可行 → **按用户确认暂停主链路**（不要凭假设实现）。
- **路径修正**：原图真实路径 = `MicroMsg/<账号hash>/image2/<缩略图 hash 前2>/<缩略图 hash[2:4]>/<缩略图 hash>.jpg`，其中 `<缩略图 hash>` 来自 `getImgPath()` 的 `THUMBNAIL_DIRPATH://th_<hash>`（**去掉 `th_` 前缀**）；**不是** `<image_md5>.jpg`（3 轮 md5 路径均不存在；`image2/<md5前2>/...` 目录可能因历史其它图片存在，但与本条无关）。
- **格式修正（12 个离线样本，7KB~116KB）**：`"wxgf"`(4B) + **可变长头**（实测 29/34/38/42B，以及带 ICC_PROFILE 的 607/613/697B） + 标准 HEVC Annex-B；自首个 `00 00 00 01 40 01`（VPS）起依次 VPS(32)/SPS(33)/PPS(34)/IDR(19)。**解析器不能写死 38 字节**，必须搜索 VPS 起始码并校验序列。
- **附带发现**：同刻还会生成 `th_<hash>hd`（普通 JPEG，约缩略图 3× 线性尺寸，如 120×104→349×303、56×125→163×364），若未来做「原图回补」可作 HEVC 解码失败时的即时降级。
- **未来若要重启 C2**：先实现「原图回补」数据通道（见 §7.2 第 2 条），再做 WxgfParser + `MediaCodec("video/hevc")` 首帧→YUV_420_888→NV21→YuvImage JPEG（失败回落缩略图/hd）；样本与格式结论在仓库外 `D:/wcai_c2_samples/`（12 个 wxgf + 实验记录），可直接复用。**插件侧仍只读文件字节、不解码、不联网、不新增线程。**

### 7.3 不要重新发明（硬约束）

- Phase A 占位链路**保留**：无视觉/失败时必须回落占位，提示词"看不到画面/不要编造"文案不得删除。
- 插件**单 worker 线程 + 队列 poll(60s) 空闲 tick**；不新增脚本线程/定时器。
- **禁止调用 WA `downloadImg`**（任何线程）。
- 插件按 version 缓存脚本：改插件必须升 version + 改 main.java + 整目录重推 + 重启微信。
- 桥接协议新增字段必须可选，`protocol` 保持 1，文本链路不得回归。
- **C1 下载边界**：只有 `msg_type=emoji` 允许 App 按 `image_url` 下载，且必须过 SSRF 白名单（腾讯系域名）；图片消息的 `image_url` **永不下载**；不得绕过/放宽白名单。**P1-2：重定向必须手动处理**（`instanceFollowRedirects=false`），每一跳重新过白名单、最多 1 跳、最终仅 2xx；不得恢复自动跟随。
- **事件入口顺序（P2-1）**：`handlePluginEvent` 必须保持 muted → **去重预检** → 限频 → 媒体解析 的顺序；引擎内 `seen_event_*` 写入仍是权威点（幂等），不得移除。
- **请求体上限（P2-5）**：超过 2MB 必须显式 413 `payload_too_large`，不得回退成「截断后交 router」。
- **C1 落盘边界**：表情包下载字节必须走 `MediaCache.storeBytes`（魔数校验/原子写/trim），不要另写一套缓存逻辑；不打印完整 cdnurl/filekey 或 image_key。
- **C3 重发边界**：只重发本会话最近一张已缓存媒体（`media_last_<talker>`），不跨会话、不重发未缓存/更早历史媒体；源文件 ≤500KB（插件 b64≤900,000 字符、解码≤700KB）；`reply.media` 一次最多 1 项。
- **C3 触发逻辑不可删**：`PromptContext.hasCachedMedia` 提示词段、`ToolProtocol` 的 `resend_last_media` 解析、关键词意图兜底（再发/重发/复读/再来一次/再来一张）三者保留；「模型只说不做」必须由兜底保证。
- **C3 发送失败不影响文字**：插件写文件/`sendImage` 异常只记日志、不重试；旧插件忽略 `reply.media` 属预期兼容；不新增插件 config 键。
- **HTTP 响应读取不得回退**：`Http.java` 必须保持分块字节读取（局部 `byte[16KB]`）+ 一次性 UTF-8 解码，4MB 上限不变；禁止回退逐字符解释执行（大响应会卡死 worker）；C3 发送仍在既有 worker 线程，不新增线程/定时器。
- 触发白名单保持仅 `wxid_lj6mn43zqmhi29`（除非用户明确要求）。
- **任何 Key/token 不进仓库、文档、日志、截图、提交信息**；视觉图片/表情包只在 enabled+consent 双开后上传。
- App 媒体缓存只在私有 `cacheDir`，不写外部存储、不落库。
- **C4.1 缓存边界（不可回退）**：只缓存成功且非空描述；失败/空描述不写；缓存读写异常静默、不影响回复与占位降级；换 provider 类型/BaseURL/model 必须失效；key 的内容段使用实际媒体文件完整 SHA-256；C4.2 起 DB 为 v2（只增列，禁止回退到 v1 结构）；不新增插件 config 键、不新增协议字段、插件零改动。**12-06 P2-D 用户批准演进**：存储键加会话归属（`vision_desc_<owner>_<内容SHA-256>`，媒体文件 `own_<owner>_<哈希>`），跨会话同内容命中时**复制**文件与描述（识别仍只跑一次）；删除联系人连本会话文件+描述一起删；legacy 无归属条目保留作 donor、不迁移不删。详见 §0.0-22。
- **C4.3 统计边界**：只累计真实 API 调用（缓存命中单列 `cache_hits`，不计耗时/token）；统计只在内存（App 重启清零），debug 接口不输出描述全文/Key。
- **C2 暂停约束**：不得按「原图在 `image2/<md5>/<md5>.jpg` 且事件处理时可读」的旧假设实现 C2；如需重启必须先完成「原图回补」数据通道设计并取得用户确认。
- **多用户/分身约束（2026-12-03，不可回退）**：插件**禁止**硬编码 `/data/data/com.tencent.mm/...`，必须走 `wcaiMicroMsgRoot()`（按 `hostContext.getFilesDir()` 父目录解析。无 Context 时仅支持 JVM 夹具注入）；两套实例**必须使用不同桥接端口**（回环地址在 user 间共享，同端口会互相抢占）；分身侧白名单填「给分身发消息的人」而非分身自己（比对的是 sender）。
- **BeanShell 求值错误不可捕获（重要）**：未定义变量等 `EvaluationError` **不会被脚本层 `catch (Throwable)` 捕获**，会直接冒到 `wcaiWorker` 兜底并中断整条消息处理。因此：① 改插件后必须保证 harness 用例能真正执行到真机代码路径（JVM 上目录不存在会让 `listFiles()` 返回 null、循环体不执行，从而掩盖 bug）；② 新增护栏必须做**变异测试**验证其非空转。
- **时间戳单位约束（2026-12-03）**：插件上报的 `create_time` 单位不受协议保证，**任何入口都必须经 `normalizeTimestampMs()` 归一化到毫秒**后再落库/比较/排序；`mergeHistory` 必须用 `isCurrentMessage()`（优先 msgId 判等）排除当前消息，不得回退到 `removeAll{...out.indexOf(it)>out.size-3}` 的写法。
- **AI↔AI 循环未加固（已知风险，用户明确暂不修）**：`isSend` 只挡本机发出的消息，两边都开 AI 且白名单互相包含时会无限对话。若将来启用双账号，必须在插件增加「连续 N 轮无人类输入自动熔断」，或至少保证两侧白名单不互相包含。
- **kv 生命周期约束（P1-4，不可回退）**：`clearContactData` 必须删除该联系人的 `media_last_*`/`last_consolidated_*`/`mute_*`（键名 Kotlin 侧拼接、值参数绑定）；`seen_event_*` 保留 7 天、由引擎 24h 节流清理（不得改成每事件全表扫）；`vision_desc_*` 上限 500；阈值/前缀集中在 `KvRetention`，SQLite 与内存实现同口径。
- **视觉改版约束（2026-11-28，不可回退）**：UI 合并开关必须经 `VisionConfig.withMergedSwitch` 同步写 enabled/consent（不得改成单字段/绕过 consent）；`isConfigured()` 仍要求双开+provider 完整（`VisionConfigTest` 锁定）；视觉二级页保存不得改动 enabled/consent；「复用语言模型配置」仅拷贝接口四字段、保留视觉侧默认参数；`VisionConfig` 数据模型/JSON 字段不得删改（debug state 与桥接兼容面）。
- **模型页改版约束（2026-11-28，不可回退）**：`AppSettings.provider` 仍是引擎唯一消费点（「设为使用」=拷贝 profile→provider，不得改成引擎直读 modelProfiles）；`modelProfiles[].apiKey` 必须过 `SettingsRedaction` 掩码（新增密钥字段必须登记）；图片消息 `image_url` 永不下载、SSRF 白名单等媒体红线不受本改版影响；保存校验（Base URL 非空 + ≥1 勾选模型）不得放宽；预置数据（ModelPresets）仅预填上下文、可被用户覆盖；**思考参数由用户自主配置（1.7.5；1.7.6 thinking 支持 enabled/disabled）：thinking/reasoning_effort 两参数原样直传、无任何家族/探测/档位逻辑；默认（都未启用）请求体字节不变（红线回归有单测锁定）；Anthropic/Gemini 原生端点不注入；聚合源只 GET OpenRouter 公开目录、不带任何 Key/用户数据，失败必须静默降级（不得阻塞「获取模型列表」）**。
- **DB v2 迁移约束（C4.2）**：迁移只允许 `ALTER TABLE ADD COLUMN`（SQL 清单集中在 `DbMigrations` 并有纯 JVM 契约单测）；不得 DROP/重建表/删旧数据；`onDowngrade` 保留数据（1.5.0 起；≤1.4.0 旧版回装会因版本降级抛错）；媒体**字节不得写入 DB**（messages 只存 `msg_type/media_path/media_md5`）；v1 旧数据默认 text/NULL，不得回填猜测。
- **历史重识别约束（C4.4）**：只处理 `messagesWithMedia` 且文件仍存在者；不触发主模型回复、不写 L1/L2；`force=true` 才绕过 C4.1 缓存；一次 limit ≤20；视觉未配置返回 400；文件缺失计 `missing` 不报错。

---

## 8. 交付状态与工作区

- 交付物：App **1.8.1**（debug，versionCode 31，**DB v3**，语音 ASR + 时间戳归一化 + 当前消息去重 + UI 系列修复 + 视觉/模型页改版 + 聚合元数据 + 思考参数自主配置 + 2026-12-03/04 审查修复批次 1/2 + 12-06/07 审查修复（P1-A/B、P2-A~E、P3-A/B、建议批次）+ **12-08 通讯录同步（contacts 表 + /v1/contacts 路由 + 合并视图，§0.0-28/29）**；dist APK 为 **12-10 原签名重构建**，含联系人搜索和排序（§0.0-30））/ 插件 **1.4.7**（build 20261207c：1.4.3 语音精确定位 + 1.4.4 队列/期限加固 + 1.4.5 静默复查 + 1.4.6 P2-B 写期限/P2-E 语音 fail-closed + **1.4.7 通讯录同步/代次护栏/退避**），sha256 见 §3。
- 软件版本、历史交付物和最后一次设备部署分别见 §3 与 `docs/03-installation.md`。插件、备份规则和隔离 E2E 的离线结果见 `docs/06-testing.md` §18.17–18.20。
- git：Phase C3：`95cd20c`、`84d73e0`、`23b1900`、`fe04eb5`、`4736a7c`；C4.1/C4.3：`9af4cc3`、`2bfe8eb`、`4a36bc3`；C4.2/C4.4：`c4067ab`（代码+单测）、`fe7337e`（文档+dist App 1.5.0）；交接/审查提示词：`4a9cccb`；**模型页改版（语言模型配置库 + 思考参数自主配置，App 1.7.6）：`5258e3a`（2026-11-28，26 文件 +1895/-118；中间版本 APK 1.6.0~1.7.5 已清理未保留）**；**视觉改版（合并开关 + 复用语言模型二级编辑页，App 1.7.7）：`db32150`（7 文件 +357/-79）+ `23eab31`（docs）**；**Snackbar 白底黑字修复（App 1.7.8）：`37cb027` + `ecef063`（docs）**；**Typography 固定颜色清理（App 1.7.9）：`b69e2a4`（14 文件）+ `ae47aa1`（dist）**；**弃置产物清理：见 git log**；**P1/P2 修复（2026-11-27 晚）：`961d41f`（P1-1 掩码）、`59cc599`（P1-2 重定向）、`89ce86a`（P1-4 kv）、`999e61d`（P2-1 去重前移）、`b8fa7a7`（P2-2 截断）、`dddf4d1`（P2-5 413）、`c95c85e`（P2-6 鉴权）、`ec5d5cf`（P2-7 唤醒）、`5fce868`（P3-9/P3-13）、`99abb67`（docs）、`a9af18e`（1.5.1 + dist APK）**；**审查遗留补齐（2026-11-28，§17.15）：`cf9cc80`（G1 e2e debug 路由）、`0480154`（G2 plugin_version）、`2bd9705`（G3 harness 解码超限）、`251f11b`（G4 桥接并发/慢客户端）、`d39baba`（G5 onDowngrade）、`e325638`（G6/P3-8 部署版本）+ 1.5.6/文档收尾 commit**；**2026-11-29 会话（UI 四轮 + 重启微信撤销 + 语音 ASR）**：`692f88b`（排版修复 1.7.10）→ `c491ea0`/`c6dd1d2`（docs+dist）→ `1e0e95f`（启用视觉开关 1.7.11）→ `c5b8178`/`aea8786` → `9b534c6`（按钮宽度对齐 1.7.12）→ `8a45cab`/`dfcd00a` → `b6fa7f1`/`84655d6`/`1a9feda`（撤销 1.7.13 重启微信）→ `7793c24`（撤销教训）→ `abc01bc`…（1.7.13 已撤）→ `c7d6f2c`（语音 ASR 1.8.0）→ `be83ba5`/`9fa1549` → `79b1174`（ASR 改 WAV 修复）→ `4d2bd4e`/`954822d`（回退定位 1.4.1 真实语音端到端）（见 `git log --oneline`；新会话先 `git status` 确认工作区干净）；**2026-12-03 会话（分身适配 + 两个修复）**：`6331c62`（插件 1.4.2 多用户 + bufid 回归）、`10ab413`（App 1.8.1 时间戳归一化 + 当前消息去重）、`ada0fc7`（dist）、`0ca775f`（docs）、`27b1c76`（gitignore reports/）+ 交接文档刷写；**2026-12-03/04 会话（代码审查 P1 修复）**：`ca2fd2b`（批次1：P1-N1 语音跨会话 + P1-N2 media_path 信任边界 + P1-N4 记忆范围固定，插件 1.4.3）、`163c24e`（批次2：P1-N3 VoiceWav MediaCodec 加固；P1-R1 用户决定不做）、`f8c83f3`（VoiceWavInstrumentedTest 9/9 真机 + dist 插件 1.4.3 + 数据清空事故记录）、`da86067`（真机验证收尾记录）+ 本次交接文档刷写（真实账号验证 PASS）。
- **交付遗留（非阻塞，后续处理）**：
  1. App 1.8.1 APK（12-04 重构建）的 assets 内置插件副本为 **1.4.3**（与 `dist/WeChatAI-Plugin-1.4.3.zip` 一致；一键部署 VERSION 文件与导出 zip 名读 assets info.prop）；一键部署与 zip 部署一致；
  2. `tools/install_on_target.sh` 内置默认 `APK` 已指向 `dist/WeChatAI-App-1.8.1-debug.apk`（如装旧版本用 `APK=...` 覆盖）；
  3. 36/36 为 11-28 历史真机 E2E。新版隔离流程尚待设备验证。在 Windows Git Bash 使用安装脚本时，可用 `APK="D:/..." bash tools/install_on_target.sh` 给出绝对路径。
  4. C1 的 `Service.java` 重复 helper 清理已完成（`564234d`）；C4 系列未改插件；
  5. C1/C3 真实模型/视觉 Key 复测均已完成，临时 Key 已从设备清除；C4 验收全用 Mock，无需真实 Key；
  6. 微信原图/DB 副本等验证样本已按用户要求清理（仓库外仅保留不含图片的分析脚本与实验记录；`D:/wcai_c2_samples/`）；
  7. C3/C4 验收未收集聊天截图（日志与 Debug 接口为证据，见 §5.4/§5.6/§5.8）。
- 工作区：`app/build/`、`.gradle/`、`.kotlin/`、`test/plugin-harness/out/` 属构建缓存，**不要提交**；`dist/`、`toolchain/`、`reports/`（gitignored）、`research/`（gitignored）保留。首次构建会重新生成部分目录，属正常。
- 设备：Phase C3 验收后保持可继续开发状态；测试后已恢复 Mock 配置、关闭 trace、清除临时 Key；新会话先检查配置，不要假设真实 Key 存在。

---

## 9. 新会话启动检查清单

1. 在 `D:/WeChatAI_Mobile` 核对 `git log --oneline -5`、`git status --short --branch`、`git diff`、`git diff --cached` 和 `git ls-files --others --exclude-standard`，保留现有工作区和未跟踪文件。
2. 先读 §0.0-9 和 §0.0-17–32、`docs/06-testing.md` §18.21–18.31。复盘真机语音闭环时读 §0.0-31，早期闭环见 §0.0-10/11 与测试报告 §18.13/14。
3. App JVM **408** 项通过（12-10，§0.0-30）。插件仿真 **199** 项、E2E 主机检查 **22** 项沿用 12-07 通讯录同步 R2 基线（§0.0-28）。设备 E2E 已在模拟器跑通 30/0（§18.24 旧合同；**新 CAS/恢复合同 12-07 复跑 30/0、退出恢复成功**，§18.29），OEM 备份哨兵已通过（§18.25）。
4. 设备 E2E 可用模拟器（AVD wcai_e2e_test，emulator-5554）：每轮须全新空白次用户（pm create-user + am switch-user + POST_NOTIFICATIONS 预授权 + 桥接初始化），Windows 用 `python -X utf8`。OEM 云传输/真实设备迁移仍需相应环境。需要操作手机界面、发消息或录音时，直接请用户配合。
5. 真机更新分身插件时，逐文件备份和覆盖，保留 `config.prop`，加载后核对构建标记及配置同步。真实语音样本须经用户单独授权后才发往 ASR 服务或将转写交给主模型。

### 9.1 可复制的新对话提示词

```text
请在当前 WeChatAI 工作区继续推进。先读 HANDOVER_NEXT.md §0.0-9、§0.0-17–32 和 docs/06-testing.md §18.21–18.31。核对 git status、git diff、git diff --cached 和 git ls-files --others --exclude-standard，保留现有改动。12-10 联系人搜索、稳定排序及 4 项同步集成测试已完成，分身隔离真机验收 5/5 通过（§0.0-30）。App JVM 最新 408 项通过，插件仿真 199 项、E2E 主机 22 项沿用 12-07 基线。当前 dist APK 为 12-10 原签名构建，已覆盖安装并在分身复核。

设备 E2E 可用模拟器（AVD wcai_e2e_test）：每轮全新空白次用户（先 am start-user -w 再 switch-user），复跑要点见 §18.24/§18.29。真实账号切换及 OEM 云备份、真实设备迁移验收暂缓，恢复条件见 §0.0-32。现有手机禁止 connectedDebugAndroidTest、卸载、清空数据或运行会整体替换设置的 E2E。分身 ASR 保持关闭，机主 App 自动回复暂停且插件停用。需要操作手机界面、录音或发消息时直接告诉我。上传新语音样本或将转写交给主模型前先征得我同意。P1-R1 继续排除，C2 和 release 暂缓。完成后更新交接并附结果和证据位置。
```

---

## 10. 完整代码审查（新对话入口）

对 §0.0-13 记录的工作区做一次**只读、可执行**的完整代码审查时：

1. 新开一个对话，把 **`docs/prompts/code-review.md` 的全文**作为第一条用户消息发送（文件内已包含：上下文预算规则、必读文件、12 个审查维度、可运行只读命令、报告格式与红线）。
2. 审查者会先完整读本文，再按 §1.2 定点读代码；**不会修改源码**，只写 `reports/code-review-<日期>.md`（gitignored）并在聊天里给 10 行摘要。
3. 审查重点（摘要）：插件 BeanShell 约束与单 worker 稳定性、桥接鉴权/调试路由/请求上限、Key/token/隐私、Agent 主流程与记忆注入、工具权限/SSRF、**DB v2 迁移与媒体生命周期**、**C4.1 描述缓存/C4.4 重识别成本与边界**、Android 平台组件暴露/FGS、测试缺口、文档与代码一致性。
4. 审查产出按 **P0（发布前必修）/P1（高风险）/P2（应修）/P3（建议）** 分级，每条含 `文件:行`、影响、证据、修复建议、验证方法；另给「测试缺口清单」「文档与实现不一致清单」「Top 10 风险」。release 打包本身不在当前范围，但 P0/P1 中与发布相关的必须标注。
5. 审查完成后，如需修问题，回到本文件 §9，按受影响模块复跑 §0.0-13 的现有基线并分批提交，遵循设备数据保护约束。
