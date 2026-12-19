# AGENTS.md — WeChatAI 跨 Agent 协作入口

WeChatAI 是运行在安卓手机上的微信个人 AI 智能体：**`app/`**（Kotlin/Compose 大脑：LLM、SQLite 分层记忆、人格、工具、本机桥接）与 **`plugin/WeChatAI/`**（WAuxiliary BeanShell 插件：触发过滤、收发消息），通过 `127.0.0.1` HTTP 协议 v1 通信。

## 1. 30 秒冷启动协议（每次接手必做）

1. 读取 [HANDOVER_NEXT.md](HANDOVER_NEXT.md)（≤130 行实时状态看板：基线、待办、约束、路由）。
2. 执行只读 Git 现场检查，保留已有改动与未跟踪文件：
   ```bash
   git log --oneline -5
   git --no-optional-locks status --short --branch
   git diff --stat
   ```
3. 按 `HANDOVER_NEXT.md §5` 路由表**按需只读**本次任务相关的专题文档与 [docs/01-architecture.md](docs/01-architecture.md#3-模块划分) 源码入口。

## 2. 上下文禁扫规则

除非任务明确要求溯源或排查对应产物，**禁止**主动遍历、检索或全量读取：
`.gradle/`、`.kotlin/`、`app/build/`、`build/`、`dist/`、`research/`、`toolchain/`、`reports/`、`docs/archive/`、`docs/handover/`。

## 3. 核心红线速览（完整清单见 [docs/00-invariants.md](docs/00-invariants.md)）

- **真机保护**：现有手机（PJZ110 `8d70e509`）保持机主 `user 0` 暂停/停用、分身 `user 999` 启用且自动 ASR 关闭；**禁止** `connectedDebugAndroidTest`、卸载 App、清空数据或整体替换设置。设备 E2E 仅用隔离模拟器的全新次用户。
- **隐私与密钥**：禁止将 API Key、token、完整 `cdnurl`/`filekey`/`image_key` 或图片 base64 写入仓库/文档/日志/提交。上传新语音样本或将转写交主模型前必须先获用户同意。
- **插件约束**：BeanShell 单 worker + 容量 64 队列（禁新线程/定时器）；**严禁调用 WA `downloadImg`**；`Http.java` 保持 `byte[16KB]` 分块读 + 4MB 上限；改插件必升 `info.prop` version + 改 `main.java` + 保留 `config.prop` 重推 + 重启微信核对日志。
- **协议与安全**：协议保持 `v1`（新增字段可选）；强制 `X-WCAI-Token` 不可关闭；请求体 >2MB 返回 `413`；远端接口强制 HTTPS，插件仅连回环。
- **媒体与记忆**：图片 `image_url` 永不下载（仅表情包白名单）；`memory_policy_<talker>=1` 统一阻断写入且 fail-closed；`create_time` 必经 `normalizeTimestampMs()`；勿重复尝试已撤销的「重启微信」与暂停中的 C2 原图路线。

## 4. 本地常用验证命令

```bash
./gradlew :app:testDebugUnitTest --no-daemon      # App JVM 单元测试
bash test/plugin-harness/run.sh mock              # 插件 JVM 仿真测试
python3 -m unittest discover -s test/e2e-host -v  # 隔离 E2E 主机回归
./gradlew :app:assembleDebug --no-daemon          # 构建 Debug APK（同步插件 assets）
```

> 注意：`bash resume.sh` 会尝试 `adb forward/reverse --remove-all` 并可能覆盖 `dist/`，**仅在明确需要主动重建时运行**。

## 5. 跨 Agent 交接纪律（防文档复胖）

- **单点真值（SSOT）**：当前版本号、SHA-256、测试计数与待办**只维护在 `HANDOVER_NEXT.md`**，禁止在其他文档重复硬编码。
- **原地刷新 + 滚动归档**：完成任务后原地更新 `HANDOVER_NEXT.md`（保持 **≤130 行**），仅保留最近 1–2 轮变更；更早记录滚入 `docs/handover/history-YYYY-MM.md`，新真机验收按月追加到 `docs/archive/testing/YYYY-MM-acceptance.md`。
- **代码即事实**：HANDOVER 与 docs 用于导航，关键逻辑结论必须回源码核对行号。
