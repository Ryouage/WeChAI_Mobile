# WeChatAI 审查遗留补齐任务（测试缺口 5 项 + 文档不一致 2 项 + P3-8）

> 用法：把本文件全文作为新对话的第一条用户消息发送。本任务是「2026-11-27 代码审查」的**收尾补齐**，主体修复已完成并真机验收，只剩下列**残留项**。
> 审查报告：`reports/code-review-20261127.md`（存在于磁盘、**未跟踪**，本次仍然不要提交它）。

你是资深 Android/Kotlin 工程师，接手 WeChatAI 项目（Android App「大脑」+ WAuxiliary 微信插件「双手」）。工作区：`D:/WeChatAI_Mobile`（Windows + Git Bash/MSYS，命令里的绝对设备路径前加 `MSYS_NO_PATHCONV=1`）。

## 0. 必读入口（按顺序，不要跳过）

1. 完整读 `HANDOVER_NEXT.md`（约 700 行：项目地图/架构/协议/DB/红线/验收、§17 各轮修复记录）；
2. 完整读 `reports/code-review-20261127.md` 的 **§4「测试缺口清单」与 §5「文档与实现不一致清单」**（其余章节可略读）；
3. `docs/06-testing.md` 的 **§2/§3（测试计数）与 §17.14 末尾**（了解已做到哪、测试怎么加）；
4. 其余文件按本提示词给出的 `文件:行号` 定点读（`read offset/limit`），不要遍历仓库；不读 `app/build/`、`.gradle/`、`.kotlin/`、`toolchain/`、`reports/` 历史截图、`research/`、`dist/` 旧 APK、旧日志。

**不要相信文档描述，动手前回源码确认行号仍成立。**

## 1. 基线（动手前实跑确认）

当前基线（2026-11-28 交付）：**App 1.5.5（versionCode 13）/ 插件 1.3.4**，HEAD 应为 `5192962`，工作区应干净（仅 `reports/` 未跟踪）。

```bash
cd D:/WeChatAI_Mobile
export JAVA_HOME='C:/Program Files/HBuilderX.4.76.2025082103/HBuilderX/plugins/amazon-corretto'
export ANDROID_HOME='D:/WeChatAI_Mobile/toolchain/android-sdk'
git log --oneline -3 && git status --short
./gradlew :app:testDebugUnitTest --rerun-tasks --no-daemon   # 应 227/227（必须 --rerun-tasks）
bash test/plugin-harness/run.sh mock                          # 应 80/80
D:/Python/python.exe tools/e2e_test.py                        # 应 33/33（需设备在线；可选）
```

若测试数不是 227/80，先报告差异，不要继续。

## 2. 任务范围（共 8 项，按顺序做，每项独立 commit）

### 第一组：纯测试/脚本，无行为变更（先做，风险最低）

**G1 `tools/e2e_test.py` 的 C3/C4 debug 路由未覆盖（审查缺口 7）**
- 现状：`grep -n 'reanalyze|media/history' tools/e2e_test.py` = 0 处；脚本 36 个 `check()` 调用点（文档口径 33 项有效断言）。
- 要做：在「#13 心跳」之后、`#14 插件联调` 之前，加 3 个 check：
  1. `GET /v1/debug/media/history?limit=5` → `code==200 and body.get("ok")` 且含 `media` 数组（可为空）；
  2. `POST /v1/debug/media/reanalyze` body `{"limit":5,"force":false}` → 视觉已配置时应 `code==200` 且返回 `scanned/processed/cache_hits/api_calls/failures/missing` 六字段；**注意**：e2e 下发的 settings 里 vision 默认未配置，若未配置应断言 `code==400` 且 `code字段=="vision_not_configured"`（两者选其一，按你实际下发的配置断言，并在注释里写明）;
  3. `GET /v1/debug/media/history?talker=wxid_e2e_friend&limit=1` → `code==200`（验证 talker/limit 参数不崩）。
- 验证：`D:/Python/python.exe tools/e2e_test.py` → 通过数应为 **33 + 3 = 36**；同步更新 `docs/06-testing.md` §4 的口径说明（含 `check()` 调用点总数变化）。

**G2 e2e 的 `plugin_version` 失真（文档不一致 #9）**
- 现状：`tools/e2e_test.py:173` `"plugin_version": "1.0.0"`、`:307` heartbeat 也写 `"1.0.0"`。
- 要做：改为当前插件版本 `1.3.4`（与 `plugin/WeChatAI/info.prop` 一致）。协议向后兼容，纯字段值更新，无行为变更。
- 建议顺手把版本抽成脚本顶部常量 `PLUGIN_VERSION = "1.3.4"`，两处引用它（避免下次再漂移）。
- 验证：e2e 仍 36/36（G1 后）。

**G3 插件 harness 缺 `>700,000 字节解码拒绝` 用例（审查缺口 6③）**
- 现状：`Bridge.java:467` 有 `if (data == null || data.length == 0 || data.length > 700000)` 的拒绝逻辑，但 harness **没有**对应夹具（`grep 700000 test/plugin-harness/` = 0）。
- 要做：`MockHost` 增加 `replyMode = "media-too-big"`：下发一段 base64，其**字符数 ≤900,000（b64 上限内）但解码后 >700,000 字节**（例如 `Base64(MOCK_MEDIA_BYTES 填充到 700,001 字节)`）；`Harness` 加 2 个 check：
  1. 文字仍正常发送；
  2. **不调用 `sendImage`**（`host.sentImages` 数量不变），且不崩溃。
- 注意：这与现有 `media-large`（1.4M 字符 b64，触发 900,000 字符上限）是**两条不同的拒绝路径**，不要合并。
- 验证：harness 80 → **82**。

**G4 `LocalHttpServer` 并发与 soTimeout 未覆盖（审查缺口 1 的剩余部分）**
- 现状：`LocalHttpServerTest` 已有 8 项（413/200/超长 header/畸形请求/连接关闭/query 拆分），但**没有**并发连接与超时用例。
- 要做：加 2 项：
  1. **并发 4 连接**：起 4 个线程同时各发一个正常 GET，断言 4 个响应都是 200 且 body 正确（验证 `Executors.newFixedThreadPool(4)` 不串包）；
  2. **慢客户端不阻塞其它连接**：开一个连接只发一半请求行后挂起（不发 `\r\n\r\n`），同时另一个连接发完整请求，断言后者仍能在合理时间内拿到 200（验证 `soTimeout` 与多线程隔离）。
- 验证：`LocalHttpServerTest` 8 → **10**；App 单测 227 → **229**。

### 第二组：DB 降级测试（无行为变更）

**G5 `onDowngrade(2→1)` 未测试（审查缺口 3 的剩余部分）**
- 现状：`WeChatAiDb.kt:43-46` 的 `onDowngrade` 是**空实现**（刻意保留数据、不做破坏性回退）；`DbMigrationSqliteTest` 只测了 `onUpgrade(1→2)`，**`grep onDowngrade` = 0**。
- 要做：在 `DbMigrationSqliteTest` 加 1 项，在真实 SQLite 上模拟「v2 库被旧版 App 打开」：
  1. 建 v2 库（`DbSchema.CREATE_ALL` + `PRAGMA user_version=2`）并插入若干条含媒体元信息的行；
  2. 执行 `onDowngrade` 的等价动作（当前实现 = **什么都不做**，仅把 `user_version` 设为 1）；
  3. 断言：**数据一行不丢**、12 列仍在（旧版按显式列名读，多余列有默认值）、`PRAGMA user_version=1`。
- 同时建议加一条「契约断言」：`WeChatAiDb.onDowngrade` 不得包含 `DROP`/`DELETE`/重建逻辑（可用源码断言，参考 `DbMigrationSqliteTest.productionDdlMatchesDeclaredColumns` 的读源码方式）。
- 验证：`DbMigrationSqliteTest` 6 → **8**；App 单测 229 → **231**。

### 第三组：P3-8（**会改 App 行为，需先确认再动**）

**G6 `PluginDeployer.VERSION = "1.0.0"` 硬编码（审查 P3-8 / 文档不一致 #10）**
- 现状：`app/src/main/java/com/wechatai/app/deploy/PluginDeployer.kt:16` `private const val VERSION = "1.0.0"`，用于：
  - `:56` 部署时写 `File(target, "VERSION").writeText(VERSION)`；
  - `:66` 导出 zip 命名 `"WeChatAI-Plugin-" + VERSION + ".zip"`（产物名失真为 1.0.0，而实际插件是 1.3.4）。
- 要做（推荐方案）：删除硬编码，改为**从 assets 里读 `info.prop` 的 `version`**（`ASSET_ROOT = "waplugin/WeChatAI"`，preBuild 已同步真插件目录，assets 内就是 1.3.4）：
  - 新增 `fun bundledVersion(context: Context): String`：读 `assets/waplugin/WeChatAI/info.prop`，解析 `version = x.y.z`；读不到时回退 `"unknown"`（不要回退到硬编码旧版本）；
  - `deploy()` 与 `exportZip()` 都用它。
- **先确认再动**：此项改变 App 内「导出插件」的文件名与部署目录里的 VERSION 文件内容，属于行为变更。**开工前先在聊天里说明方案并等待用户确认**（与其余 5 项不同）。
- 验证：加 1 项 JVM 单测（可从 classpath 读 `src/main/assets/waplugin/WeChatAI/info.prop` 断言解析逻辑，或把解析抽成可测的纯函数 `parseVersion(infoPropText: String)`）；App 单测 231 → **232**。

## 3. 明确不在本次范围

- **不要重做**已完成的 P1-1/P1-2/P1-3/P1-4、P2-1~P2-8、P3-1/P3-2、P3-9/P3-13（见 `docs/06-testing.md` §17）。
- **不要改插件源码**（本次 G3 只改 harness 夹具；插件保持 1.3.4 不动，否则又要走升版本+重推+重启微信流程）。
- 不要动：触发白名单（仅 `wxid_lj6mn43zqmhi29`）、协议字段、DB 迁移 SQL、`Http.java` 分块读、插件单 worker 结构。
- 其他 P3 建议项（P3-3~P3-7、P3-10~P3-12、P3-14）不在范围。

## 4. 红线（违反任何一条即回滚）

1. 插件**单 worker 线程 + 队列 poll(60s)**：禁新增脚本线程/定时器；**禁止调用 WA `downloadImg`**；`Http.java` 保持分块字节读取 + 一次性 UTF-8 解码 + 4MB 上限。
2. 协议 v1：新增字段必须可选、`protocol` 保持 1、文本链路不回归；2MB 请求体 / 900KB 图片等上限不得放宽。
3. DB v2：迁移只允许 `ALTER TABLE ADD COLUMN`；媒体**字节不落库**；C4.1 缓存「成功才缓存、失败不缓存、换 provider/model/BaseURL 失效」语义不变。
4. C4.4 debug 重识别边界不变（不触发回复、不写 L1/L2、force 才绕缓存、limit≤20、未配置视觉 400）。
5. 触发白名单保持仅 `wxid_lj6mn43zqmhi29`。
6. **任何 API Key/token 不进仓库/文档/日志/提交信息**；视觉上传保持 enabled+consent 双开关。
7. App 媒体缓存只写私有 `cacheDir`；SSRF 白名单只能收紧不能放宽。
8. 已交付 B1/B2/C1/C3/C4 行为不可回退。
9. **本次修改插件源码则必须走升版本流程**（info.prop 升 version + main.java 改一行 + 整目录重推 + 重启微信 + 确认 `plugin.log` 出现新构建标记）；**若只改 harness/测试脚本则不需要**。
10. 测试必须**真实执行通过**，禁止只写不跑；测试计数变化要如实记录（227 → 227+n / 80 → 80+n）。

## 5. 工作流程与完成标准

1. 顺序：读入口文档 → 实跑基线 227/80 → 按 §2 逐项做（**每项独立 commit**，格式参考 `test(bridge): cover concurrent connections and soTimeout` / `fix(tools): read plugin version from assets in deployer`）；
2. G6 动工前**先征求用户确认**；
3. 每完成一组复跑 `--rerun-tasks` 全量单测 + harness；改 e2e 后跑一次 e2e；
4. 全部完成后：
   - 若改动涉及 App 生产代码（仅 G6），升 `versionCode 13→14` / `versionName 1.5.5→1.5.6`，`./gradlew :app:assembleDebug` 重建 `dist/WeChatAI-App-1.5.6-debug.apk`，更新 `docs/03` §2.1 sha256 表与版本引用、`tools/install_on_target.sh` 默认 APK；
   - `docs/06-testing.md` 追加 **§17.15「审查遗留补齐记录」**（每项：对应审查编号/改动文件/测试证据/测试计数）；
   - 同步 `HANDOVER_NEXT.md`：版本、测试计数、§5 自动化基线、§9 检查清单、§10 审查口径；
   - 更新审查报告里已解决的条目状态（在 `docs/06` §17.15 里列表登记，**不要修改 `reports/` 下的原报告文件**）。
5. 任何测试变红：修复或回滚该 commit，不要带病继续。

## 6. 交付与汇报口径

最终输出：
1. **逐项对照表**：8 项审查遗留（缺口 1 剩余/缺口 3 剩余/缺口 6③/缺口 7/文档 #9/文档 #10=P3-8，以及各子项）→ 状态（已解决/未做+原因）；
2. **commit 列表**；
3. **测试结果**：App 227 → ?、harness 80 → ?、e2e 33 → ?（如实，含失败过又修好的过程）；
4. **未处理项及原因**（如有）；
5. `reports/` 保持未跟踪，**不要提交**。

不要输出任何 Key/token/完整 cdnurl/图片 base64。

## 7. 参考：本轮已完成项（避免重复劳动）

P1-1 掩码第 4 个密钥 / P1-2 重定向重校验 / P1-3 备份排除规则 / P1-4 kv 生命周期 / P2-1 去重前移 / P2-2 maxPromptChars 截断 / P2-3 媒体不进 L1 + L2 占位约束 / P2-4 memory_save 默认 off + 按会话开关 / P2-5 413 / P2-6 定长 token 比较 + 删 allowRemote / P2-7 唤醒 action 校验 / P2-8 视觉超时 30s 上限 / P3-1 插件文件名清洗（插件 1.3.3）/ P3-2 过期媒体清理（插件 1.3.4）/ P3-9 删 VisionConfig.timeoutMs / P3-13 注释更正。

详见 `docs/06-testing.md` §17.1~§17.14（含每项的测试证据、变异验证与真机证据）。
