# WeChatAI P1/P2 修复任务（源自 2026-11-27 代码审查）

> 用法：把本文件全文作为新对话的第一条用户消息发送。任务：按已完成的只读审查报告，修复其中的 P1（高风险）与部分 P2 问题。审查报告位置：`reports/code-review-20261127.md`（存在于磁盘、目前未跟踪，.gitignore 只忽略 reports/*.png；修复提交时默认不要把它带进 git）。

你是资深 Android/Kotlin 工程师，接手 WeChatAI 项目（Android App「大脑」+ WAuxiliary 微信插件「双手」）的一次**小范围修复迭代**。工作区：`D:/WeChatAI_Mobile`（Windows + Git Bash/MSYS，命令里的绝对设备路径前加 `MSYS_NO_PATHCONV=1`）。

## 0. 必读入口（按顺序，不要跳过）

1. 完整读 `HANDOVER_NEXT.md`（约 680 行：项目地图/架构/协议/DB/红线/验收）；
2. 完整读 `reports/code-review-20261127.md`（约 250 行：P0~P3 问题清单，含 文件:行号/证据/修复建议/验证方法，本任务的**事实来源**）；
3. 其余文件按报告给出的 `文件:行号` 定点读（`read offset/limit`），不要遍历仓库；不读 `app/build/`、`.gradle/`、`.kotlin/`、`toolchain/`、`reports/` 历史截图、`research/`、`dist/`、旧日志。
4. 不要把 HANDOVER/docs 的描述当代码事实；动手前回源码确认报告中的行号仍成立（基线 HEAD 应为 `4a9cccb`，工作区应干净；若有他人未提交改动，先报告，不要覆盖）。

## 1. 基线（动手前实跑确认）

```bash
cd D:/WeChatAI_Mobile
export JAVA_HOME='C:/Program Files/HBuilderX.4.76.2025082103/HBuilderX/plugins/amazon-corretto'
export ANDROID_HOME='D:/WeChatAI_Mobile/toolchain/android-sdk'
git log --oneline -3 && git status --short
./gradlew :app:testDebugUnitTest --rerun-tasks --no-daemon   # 应 124/124（必须 --rerun-tasks；UP-TO-DATE 不算跑过）
bash test/plugin-harness/run.sh mock                          # 应 67/67
```

## 2. 修复范围与顺序（每项独立 commit，小步提交）

### 第一批 P1（必做）

**P1-1 `/v1/debug/state` 漏掩码 `search.apiKey`**
- 位置：`app/src/main/java/com/wechatai/app/BridgeController.kt:198-205`（debugState，现只掩码 provider.apiKey / bridge.token / vision.provider.apiKey 三个）。
- 修复：补第 4 个：`settingsJson.put("search", cfg.search.toJson().also { it.put("apiKey", maskKey(cfg.search.apiKey)) })`；顺带核对 `AppSettings.toJson()` 输出里是否还有其他密钥类字段，一并掩码。
- 验证：新增/扩展测试断言 debugState 的序列化结果不含明文 search key（掩码格式与现有一致 `abcd****wxyz`）。

**P1-2 SSRF 白名单不校验重定向目标（`HttpMediaFetcher`）**
- 位置：`app/src/main/java/com/wechatai/app/core/media/MediaFetcher.kt:72`（`instanceFollowRedirects = true`，30x 后目标不再过白名单）。
- 修复：改为 `false`；对 3xx 手动解析 `Location`（用 `URI.resolve` 处理相对地址），重新走 `MediaFetcher.isAllowedUrl` 校验，通过才发起第二次请求，**最多跟随 1 次**，最终仍只接受 2xx。建议把「给定 (原 URL, Location) 计算下一跳是否允许」提炼为纯函数便于单测。真机 cdnurl 实测为直连 200，严格化不破坏现有成功路径。
- 验证：`MediaFetcherTest` 新增：① 302 → `http://127.0.0.1/x`（白名单外）返回 null 且不发起第二次请求；② 纯函数层断言「302 → 白名单域 Location 通过」「相对 Location 正确解析」。不做真实联网用例。

**P1-4 DB `kv` 无限增长 + `clearContactData` 不清 kv 指针**
- 位置：`WeChatAiDb.kt:531-538`（clearContactData 只删 5 张表）；`AgentEngine.kt:125-129`（`seen_event_*` 只写不删）；`AppContainer.kt:83-97`（visionDescStore.put 无上限）。
- 修复三件：
  a) `WeChatAiDb.clearContactData` 增加 kv 精确键删除：`media_last_<id>`、`last_consolidated_<id>`、`mute_<id>`（键名在 Kotlin 侧拼好、值走参数绑定，防注入）；
  b) `seen_event_*` 过期清理：`AgentStore` 增加默认空实现 `fun pruneSeenEvents(now: Long)`，`WeChatAiDb` 实现为 `DELETE FROM kv WHERE key LIKE 'seen_event_%' AND value < ?`（value 为 13 位毫秒时间戳字符串，等宽字符串比较成立）；在 `AgentEngine.handleEvent` 写去重键处调用，用引擎**内存字段节流**（如 24h 一次），避免每事件全表扫；
  c) `vision_desc_*` 条数上限（默认 500）：在 `AppContainer` 的 `visionDescStore.put` 成功写入后触发 db 侧 trim：`DELETE FROM kv WHERE key LIKE 'vision_desc_%' AND key NOT IN (SELECT key FROM kv WHERE key LIKE 'vision_desc_%' ORDER BY rowid DESC LIMIT 500)`（kv 是 rowid 表、REPLACE 会刷新 rowid，rowid 近似写入时间；报告中 P1-4 有说明）。
- 验证：`MediaPersistenceTest` 扩展或新增 `KVRetentionTest`（可用内存 store/直接测 SQL 字符串契约）：清空联系人后 `media_last_` 消失；过期 `seen_event_` 被删；超 500 条 `vision_desc_` 触发 trim。

### 第二批 P2（应做；与第一批分开提交）

**P2-1 重复事件在去重前已扣限频/执行媒体解析**
- 位置：`BridgeController.kt:107-114`（muted → allowRate → parseEvent → resolveMedia → engine 内部才去重）。
- 修复：把 `seen_event_*` 预检上移到 `handlePluginEvent`（在 allowRate 与 resolveMedia **之前**：查到即返回 `{ok:true,action:skip,reason:duplicate}`；查不到继续走原流程）。engine 内去重逻辑保留不动（仍是权威写入点，幂等）。除「重复事件不再二次扣限频/重复下载/指针后移」外，文本链路行为不得有任何变化。
- 验证：新增用例：同 event_id 二次投递时 mock fetcher 调用数为 0、`media_last_<talker>.at` 不变。

**P2-2 `maxPromptChars` 死配置接线**
- 位置：`PromptBuilder.kt`（buildSystem 已收 `config: AgentConfig`，含 maxPromptChars=12000，但从未使用；docs/07 §4 却声明「超长历史会被截断」）。
- 修复：buildSystem 末尾整体截断到 `config.maxPromptChars`（对齐文档语义；简单截断即可，不做智能切割）；设置项与 JSON 序列化不变。
- 验证：`PromptBuilderTest` 新增超长场景（长 basePersona/自我叙事/记忆叠加触发）断言最终长度 ≤ maxPromptChars。

**P2-5 2MB 请求体超限应显式 413**
- 位置：`core/bridge/LocalHttpServer.kt:107-115`（现按 `coerceIn(0,2MB)` 截断后交 router，多半在 JSON 解析处变 400）。
- 修复：`contentLength > 2*1024*1024` 时直接返回 413（`{"ok":false,"code":"payload_too_large"}`），不再截断交 router；其余行为不变。
- 验证：新增 `LocalHttpServerTest`（纯 JVM，真实 ServerSocket + 客户端 socket）：413 路径、正常请求 200、超长 header 行 16KB 截断不崩、连接正常关闭。

**P2-6 token 常量时间比较 + 死配置清理**
- 位置：`BridgeController.kt:18-22`。
- 修复：token 比较改 `java.security.MessageDigest.isEqual(a.toByteArray(), b.toByteArray())`；按决策点 3 删除 `BridgeConfig.allowRemote` 死字段（`Config.kt` data class/toJson/fromJson 及 UI 引用同步删；旧 settings JSON 多余键 fromJson 自然忽略，无迁移问题）。`authEnabled=false` 的 UI 警示文案仅在顺手时可加。
- 验证：新增鉴权用例（错误 token 401、空 token 401、正确 token 200），可挂在新的 LocalHttpServerTest 上。

**P2-7 WakeReceiver 不校验 action**
- 位置：`service/WakeReceiver.kt:16-27`。
- 修复：`if (intent?.action != "com.wechatai.app.action.WAKE") return`；**不要**给组件加 permission（微信进程内的插件无法签同权限，会断唤醒链路）；exported 维持现状（ColorOS 速冻妥协，文档已说明）。
- 验证：可选真机只读对比（`adb shell am broadcast` 两种 action）；JVM 层无直接覆盖点可不测。

### 顺路小项（可选，与相关文件同 commit）

- P3-13 注释陈旧：`AppContainer.kt:82`「DB 仍为 v1」→ v2。
- P3-9 `VisionConfig.timeoutMs` 死字段：默认**删除**（同步 Config/ModelScreen UI/文档）；若你选择接线则改为传给 describer——二选一，默认删。
- 文档同步（必做）：`docs/02-bridge-protocol.md:181`「DB 仍为 schema v1，媒体不落库」为陈旧描述 → 改「媒体**字节**不落库、元信息落库（DB v2）」；HANDOVER/docs 中「三个密钥字段掩码」统一改「四个」（P1-1 落地后）。

### 明确不在本次范围（不要做）

- **P1-3**（allowBackup=false / 备份排除规则 / EncryptedSharedPreferences）：release 准备期处理；
- **P2-3**（Consolidator 改按 msg_type 判定）、**P2-4**（memory_save 默认值）：产品决策，见决策点 1/2，未确认不改；
- **P2-8**（事件链路慢请求保护/视觉超时收紧）：默认不做；
- **插件 `plugin/WeChatAI` 零改动**（P3-1 文件名清洗 / P3-2 wcai_send_* 清理等需走升版本流程：info.prop 升 version + main.java 改一行 + 整目录重推 + 重启微信，本次一律不碰）；
- 触发白名单、协议字段、DB 迁移 SQL、`Http.java` 分块读、插件单 worker 结构等一律不动。

## 3. 决策点（发送本提示词前填写；未填按【默认】执行，不得自行改变产品行为）

1. `memory_save` 默认 auto→off（防记忆投毒）：【默认：不改，仅在 docs/07 记录风险】
2. Consolidator 跳过 L1 的判定升级为 msg_type 维度：【默认：不改】
3. 删除 `BridgeConfig.allowRemote` 死字段：【默认：是】
4. `vision_desc_*` 上限 500 条、`seen_event_*` 保留 7 天：【默认：是】
5. 版本号 `versionName 1.5.0→1.5.1`、`versionCode 8→9`：【默认：是】
6. 修复完成后 `./gradlew :app:assembleDebug` 重建 `dist/WeChatAI-App-1.5.1-debug.apk` 并更新 docs/03 §2.1 sha256 表及版本引用：【默认：是】
7. P2-8 慢请求保护：【默认：不做】

## 4. 红线（违反任何一条即回滚；摘自 HANDOVER §7.3 + 本任务特有）

1. 插件**单 worker 线程 + 队列 poll(60s)**：禁新增脚本线程/定时器；**禁止调用 WA `downloadImg`**；`Http.java` 保持分块字节读取（局部 byte[16KB]）+ 一次性 UTF-8 解码 + 4MB 上限，不得回退逐字符读。
2. 协议 v1：新增字段必须可选、`protocol` 保持 1、文本链路不回归；插件侧 2MB 请求体/900KB 图片等上限不得放宽。
3. DB v2：迁移只允许 `ALTER TABLE ADD COLUMN`，不得 DROP/重建/删旧数据；媒体字节不入 DB；C4.1 缓存「成功才缓存、失败不缓存、换 provider/model/BaseURL 失效」语义不变。
4. C4.4 debug 重识别边界不变（不触发回复、不写 L1/L2、force 才绕缓存、limit≤20、未配置视觉 400）。
5. 触发白名单保持仅 `wxid_lj6mn43zqmhi29`。
6. 任何 API Key/token 不进仓库/文档/日志/提交信息；视觉上传保持 enabled+consent 双开关。
7. App 媒体缓存只写私有 `cacheDir`；SSRF 白名单只能收紧不能放宽（P1-2 属收紧，合法表情 cdnurl 若未来出现「白名单域 302 → 非白名单」会被拒并回落占位，属预期取舍）。
8. 已交付 B1/B2/C1/C3/C4 行为不可回退（图片消息 `image_url` 永不下载、仅 emoji 白名单下载、C3 发送失败不影响文字）。
9. **本次不部署**：不 adb 安装/推送、不重启 App/微信、不改设备任何配置、不采集真机数据；只改代码 + 跑 JVM 测试/harness。

## 5. 工作流程与完成标准

1. 顺序：读两份入口文档 → 实跑基线 124/67 → 按 §2 逐项修复（每项独立 commit，格式参考 `fix(security): mask search apiKey in debug state` / `fix(media): revalidate redirect target against allowlist`）→ 每完成一批复跑 `--rerun-tasks` 全量单测 + harness 67。
2. 新增/修改的测试必须真实执行通过，禁止只写不跑；测试计数变化要如实记录（124 → 124+n）。
3. 全部完成后：
   - 决策点 5/6 为是：升版本 → `./gradlew :app:assembleDebug` → 重建 dist（旧产物保留）→ 更新 docs/03 §2.1 sha256 表与版本引用；
   - `docs/06-testing.md` 追加 §17「P1/P2 修复记录」（每项：问题编号/改动文件/测试证据/测试计数）；
   - 同步 HANDOVER_NEXT.md：版本、测试计数、「四个掩码字段」口径、AppContainer 注释等陈旧点。
4. 最终输出：修复清单（对应报告编号）、commit 列表、测试结果（124+n / 67）、未处理项及原因（P2-3/P2-4/P1-3/P2-8/插件项按决策点状态列出）。
5. 任何测试变红：修复或回滚该 commit，不要带病继续。

## 6. 汇报口径

聊天最后给出：改动文件清单（含新增测试文件）、每项一句话说明、测试计数、遗留清单。`reports/code-review-20261127.md` 保持未跟踪（默认不提交）。不要输出任何 Key/token/完整 cdnurl/图片 base64。
