# 新会话接力提示词（可选复制）

> 支持自动加载 `AGENTS.md` / `CLAUDE.md` 的 Agent 通常无需粘贴；若客户端不支持自动加载，请直接复制下方内容作为首条消息。

```text
请在当前 WeChatAI 仓库根目录继续推进。

1. 先读 AGENTS.md 和 HANDOVER_NEXT.md（唯一实时交接看板）。
2. 执行只读 Git 现场检查（git log --oneline -5、git --no-optional-locks status --short --branch、git diff --stat），保留已有改动与未跟踪文件。
3. 按 HANDOVER_NEXT.md §5 路由表按需只读本次任务相关的专题文档和源码入口，不要遍历 .gradle/、research/、toolchain/、dist/、reports/ 或 docs/archive/。
4. 遵守 docs/00-invariants.md 与真机保护约束（user 0 暂停停用、user 999 自动 ASR 关闭、禁止在真机跑 connectedDebugAndroidTest/卸载/清数据）。
5. 完成后原地刷新 HANDOVER_NEXT.md（保持 ≤130 行），并将本轮测试结果与证据位置简要汇总给我。
```
