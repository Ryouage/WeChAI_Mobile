# 测试与验证运行手册

> **动态基线**：当前版本号、最新测试通过数与真机状态统一维护在 [HANDOVER_NEXT.md](../HANDOVER_NEXT.md)。
> **冷归档**：历次真机验收流水已拆出，见下方 [§5 历史验收记录索引](#5-历史验收记录索引冷归档)。新增真机验收请按月追加至 `docs/archive/testing/YYYY-MM-acceptance.md`。

## 1. 测试环境

| 项目 | 值 |
|---|---|
| 目标设备（部署对象） | OnePlus PJZ110，Android 17（SDK 37），KernelSU + Zygisk LSPosed，微信 8.0.65，WAuxiliary 1.2.7 |
| 构建目标 | `targetSdk 34` / `compileSdk 34` / `minSdk 26`（JDK 17、Gradle 8.9、platform-34 / build-tools 34.0.0） |
| Mock LLM | `tools/mock_llm.py`（OpenAI 兼容，支持视觉模式、重发意图、tool call、巩固/反思 JSON、`/__stats` 统计） |
| 隔离设备 E2E | `wcai_e2e_test` 模拟器全新空白次用户（**禁止**在现有手机机主或常用分身上运行设备 E2E 或 `connectedDebugAndroidTest`） |

## 2. 自动化测试命令

### 2.1 App JVM 单元测试

```bash
./gradlew :app:testDebugUnitTest --no-daemon
# 需要强制复跑时加 --rerun-tasks
```

覆盖：`core/`（LLM、记忆、检索、人格演化、工具权限、提示词、媒体缓存与 SSRF、视觉缓存、ASR WAV、账号配对隔离、脱敏与端点安全、限频、HTTP 服务与鉴权）、`data/`（真实 SQLite 增量迁移 v1→v2→v3→v4 与 `onDowngrade`）、`deploy/`（内置插件版本一致）及 `BackupRulesTest`。

### 2.2 插件 JVM 仿真测试

```bash
bash test/plugin-harness/run.sh mock                               # 内置 Mock WA API + Mock 桥接
bash test/plugin-harness/run.sh real 18765 "$WCAI_TEST_TOKEN"      # 连接已获批的真实 App 桥接
```

基于 BeanShell 2.0b5 + MockHost 加载真实 `plugin/WeChatAI/main.java` 与 `src/*.java`，验证消息触发、去重、群聊 @我、命令、静默、图片/表情包/语音/链接卡片解析、C3 媒体重发与 >700KB 拒绝、通讯录同步、账号切换代次守卫与回环限制。

> 编写仿真断言注意事项：媒体和路径护栏夹具须真实进入分支（例如准备仿真用 `MicroMsg` 目录）；BeanShell 未定义变量等求值异常可能越过脚本内 catch 在 worker 外层结束当前任务；新增护栏建议做变异对照确认断言可失败。

### 2.3 主机 E2E 回归与构建校验

```bash
python3 -m unittest discover -s test/e2e-host -v          # 隔离 E2E 主机回归（本机回环 mock）
./gradlew :app:assembleDebug --no-daemon                  # 构建 Debug APK（自动同步插件 assets）
./gradlew :app:compileDebugAndroidTestKotlin --no-daemon  # 编译 Android 集成测试源码
```

## 6. 自动化资产

| 文件 | 用途 |
|---|---|
| `app/src/test/java/com/wechatai/app/` | App JVM 单元测试套件 |
| `test/plugin-harness/` | 插件 JVM 仿真（BeanShell + MockHost + Mock 桥接） |
| `test/e2e-host/` | 隔离 E2E 主机回归（模拟 ADB 与 App，真实本机回环 mock） |
| `tools/e2e_test.py` | App 隔离设备 E2E（独立 Android 次用户，参数示例见 [2026-12 归档 §18.10](archive/testing/2026-12-acceptance.md#1810-2026-12-04-审查遗留修复离线验证)） |
| `tools/mock_llm.py` | OpenAI 兼容 Mock LLM（支持视觉、`resend_last_media`、`/__stats`） |
| `tools/build_plugin.py` | 插件 zip 打包（读取 `info.prop` 版本号） |
| `tools/check_target.sh` | 目标设备只读环境检查 |

### 日常联调与取证命令

- **隔离设备 E2E 准备**：每轮创建全新空白次用户，先 `am start-user -w <id>` 再 `am switch-user <id>`，预授权 `POST_NOTIFICATIONS` 并初始化桥接（Windows 用 `python -X utf8`）。详情见 [2026-12 归档 §18.24](archive/testing/2026-12-acceptance.md#1824-12-06-模拟器设备-e2e-首次完整跑通) 与 [§18.29](archive/testing/2026-12-acceptance.md#1829-12-07-待办全量收口dist-刷新--p2-b-停读真机复现--设备-e2e-新合同--语音夹具)。
- **Mock LLM 回环联调**：
  ```bash
  WCAI_MOCK_BIND=127.0.0.1 python3 tools/mock_llm.py 19090
  # 用本轮专用 adb reverse 让测试 App 访问 http://127.0.0.1:19090/v1；结束时仅清除本轮映射
  ```
- **日志与调试状态取证**（仅已获批的调试实例，禁止打印真实 Key/token 或原始聊天内容）：
  - 插件日志：目标 Android 用户的 `WAuxiliary/Plugin/WeChatAI/plugin.log`；临时开启 `wcai_trace_enabled` 才有 `WAuxiliary/Cache/wcai_trace.log`（测后还原）。
  - App debug 接口：
    ```bash
    adb forward tcp:18765 tcp:18765
    TOKEN=$(MSYS_NO_PATHCONV=1 adb shell run-as com.wechatai.app cat /data/data/com.wechatai.app/shared_prefs/wechatai_settings.xml | grep -o '"token":"[^"]*"' | cut -d'"' -f4)
    curl -s -H "X-WCAI-Token: $TOKEN" "http://127.0.0.1:18765/v1/debug/logs?limit=50"
    curl -s -H "X-WCAI-Token: $TOKEN" "http://127.0.0.1:18765/v1/debug/state"
    ```
  - 二进制 SQLite 快照使用 `adb exec-out`（避免经交互 shell 破坏字节），详见 [04-memory-persona.md §6](04-memory-persona.md#6-数据管理)。

## 3. Android 14+/15+/17 兼容要点

- **前台服务类型**：API 34+ 改用 `specialUse`（规避 Android 15+ 对 `dataSync` 24h 内 6h 时长限制），API 29~33 用 `dataSync`；manifest 声明 `dataSync|specialUse` 及 `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`。
- **通知与开机恢复**：Android 13+ 请求 `POST_NOTIFICATIONS`；Android 15+ 限制 `BOOT_COMPLETED` 启动前台服务，`BootReceiver` 捕获异常后发「点按恢复」通知。
- **设备侧保护**：ColorOS 须允许 WeChatAI 系统自启动与「完全允许后台行为」，见 [03-installation.md §2.2](03-installation.md#22-后台服务与系统自启动)。

## 4. 目标设备真机插件验收清单与模板

> 执行前须先遵守 [交接首页约束](../HANDOVER_NEXT.md#4-真机现场与操作硬约束) 与 [归档 §0.0-9](handover/history-2026-11-to-12.md#9-接续范围与保留现场)。机主与常用分身禁止跑设备 E2E。

### 4.1 必查清单

1. **环境核对**：机型 / Android / root+Zygisk / LSPosed / 微信 / WAuxiliary 版本；插件 `plugin.log` 确认版本号、构建标记与「已从 App 同步配置」。
2. **鉴权与配对**：无令牌请求 `/v1/ping` 返回 `401`；带令牌返回 `200`；旧库升级若显示 `LEGACY_UNBOUND`，确认绑定后 `account_mismatch=false`。
3. **私聊 / 群聊 / 触发**：私聊按规则回复；群聊默认仅 `@我` 回复；白名单、静默时段、限频（`rate_limited`）、`/ai mute` 与 `/ai off` 生效；`/ai test` 走对话回复（后台无 `toast()`）。
4. **记忆与人格**：多轮后巩固生成摘要与 L1 记忆；禁写会话（`memory_policy=1`）统一阻断 `memory_save`/`note_add`/`persona_note`/巩固；反思更新有界且写入演化记录。
5. **媒体与降级**：图片缩略图缓存、表情包白名单下载与视觉注入、链接卡片 DOM 解析、C3 重发媒体（文字先发、失败不影响文字）；未配置或失败时回落占位且不编造；图片 `image_url` 永不下载。
6. **C4 缓存与重识别**：同会话同字节 SHA-256 命中 `cache_hits` 不增 `api_calls`；`reanalyze` 仅按需运行且不回复不写 L1/L2。
7. **语音 ASR（需用户同意）**：定位当前账号语音并解码 WAV 转写；失败或关闭时回落占位。
8. **保留数据与恢复**：安装前后对比设置 SHA-256、DB 各业务表行数与内容哈希、`config.prop` 键值；确认重启/休眠后服务与插件自动恢复。

### 4.2 验收记录模板

```text
日期/执行人：
目标设备：机型 / Android / root方案+Zygisk / LSPosed版本
微信版本： / WAuxiliary版本：
App构建：targetSdk 34, versionName 1.8.2 (versionCode 32, DB v4) / 插件 1.4.12（构建 20261217a）
结果：通过 X / 失败 Y
失败项与日志（App 运行日志 / WAuxiliary plugin.log / logcat，禁止含密钥与隐私原文）：
备注：
```

## 5. 历史验收记录索引（冷归档）

| 时间段 | 归档文件 | 关键章节 |
|---|---|---|
| **2026-12（§18.10–§18.45）** | [docs/archive/testing/2026-12-acceptance.md](archive/testing/2026-12-acceptance.md) | `§18.45` 12-17 审查 24 项全量修复部署 · `§18.44` L1/L2 主语 · `§18.43` 省略默认名 · `§18.42` DeepSeek 原生联网 · `§18.41` 跨群个人关系 · `§18.38–40` 暮光 UI 与初始人格 · `§18.35–36` 通讯录审查与交付 · `§18.34` 插件在线状态 · `§18.32–33` 后台恢复与深度休眠 · `§18.31` 通讯录真机验收 · `§18.24/29` 隔离模拟器 E2E 30/0 |
| **2026-11（§7–§18.9）** | [docs/archive/testing/2026-11-phase-a-to-c4.md](archive/testing/2026-11-phase-a-to-c4.md) | `§10–14` Phase A/B/C1/C3/C4.1/C4.3 · **`§15` C2 原图 0 号实验结论（暂停依据）** · `§16` DB v2 落库与 C4.4 · `§17` 11-27/28 审查修复 · `§18–18.6` 模型库/思考参数/视觉 UI · `§18.8` 语音 ASR · `§18.9` 应用分身适配 |
| **2026-11 ~ 12 交接历史** | [docs/handover/history-2026-11-to-12.md](handover/history-2026-11-to-12.md) · [history-2026-12-mid.md](handover/history-2026-12-mid.md) | `§0.0-9` 真机保护约束 · `§0.0-29~32` 通讯录/语音/暂缓项 · `§5` 早期验收证据 |
