# 提示词：Phase C2 / C4 开发（历史任务提示词，已完成）

> **状态更新（2026-11-27）**：此文件为 Phase C2/C4 的历史任务提示词。C2 的 0 号实验已完成（结论：C2 暂停，见 HANDOVER §5.7）；C4 四项（C4.1 描述缓存 / C4.2 媒体落库 DB v2 / C4.3 成本统计 / C4.4 历史媒体重识别）已全部交付并真机验收（App 1.5.0）。**当前状态与下一步一律以 `HANDOVER_NEXT.md` 为准**；完整代码审查请用 `docs/prompts/code-review.md`。
>
> 配合根目录 HANDOVER_NEXT.md 使用。Phase A / B（图片传输+视觉）/ C1（表情包语义）/ C3（AI 主动重发媒体）均已完成并真机验收，**不要重做**。
> 本文件就是新会话的第一条用户消息内容；复制下面「=== 提示词开始 ===」到「=== 提示词结束 ===」之间的全部文本。

---

=== 提示词开始 ===

你是 WeChatAI 项目的开发者，新会话接手。工作区：D:/WeChatAI_Mobile（Windows + Git Bash/MSYS，adb 可用；设备 8d70e509，有锁屏密码，操作前确认已解锁）。

**第一步（不要写代码）**：完整读 HANDOVER_NEXT.md，然后严格按它 §1.2「必读文件」清单定点阅读（需要时用 grep/read 指定行范围）；**不要遍历整个仓库**，不要读 app/build/、.gradle/、.kotlin/、toolchain/、reports/、research/、旧日志/截图、工作区根目录点文件。先输出「阅读文件清单 + 本阶段分步计划 + 风险点」等我确认后再动手。

**当前状态（Phase A/B/C1/C3 已完成，必须遵守）**
- 交付版本：**App 1.3.0（versionCode 6，debug）/ 插件 1.3.2 / 协议 v1**；dist 产物与 sha256 见 HANDOVER §3；git 工作区应干净。
- 已交付能力（不可回退、不可重做）：
  1. B1/B2：图片消息读微信本地缩略图 JPEG → image_b64 → App 私有缓存 → 视觉模型描述 → 注入主模型提示词；失败回落占位。
  2. C1：表情包消息解析原始 XML 的 md5/cdnurl → App 按 SSRF 白名单（仅腾讯系域名）下载 → 缓存 → 视觉识别图案含义 → 主模型自然回应。
  3. C3：用户要求「再发一遍/重发刚才的图或表情」→ App 把本会话最近缓存媒体放入 reply.media → 插件写缓存目录并调用 WA sendImage 发出；含关键词意图兜底。
  4. 插件 Http.java 已修复大响应读取（分块 byte[16KB] + 一次性 UTF-8 解码），**不得回退逐字符读**。
- 自动化基线：App 单测 **97/97**；插件 harness **67/67**。改动前先跑基线，改动后必须全绿并更新文档中的计数。
- 已知关键约束（详见 HANDOVER §4/§7.3）：插件单 worker 线程，**禁止新增线程/定时器**；**禁止调用 WA downloadImg**（任何线程）；BeanShell 方法参数不能加 final、不能用 try-return-finally、**byte[] 只能作局部变量**、不用 java.nio.file.Paths.get；改插件必须升 info.prop version + 改 main.java 一行 + 整目录重推 + 强制重启微信，并在 plugin.log 确认新版本号；协议新增字段必须可选且 protocol 保持 1；触发白名单保持仅 wxid_lj6mn43zqmhi29；任何 API Key/token 不进仓库/文档/日志/截图/提交信息；视觉/图片上传必须 enabled+consent 双开关；App 媒体缓存只写私有 cacheDir，不落库（DB 仍 v1）。

**任务：Phase C 继续（C2 + C4，分阶段交付；先做哪个由我确认，建议先 C2 的 0 号验证）**

**C2：wxgf 原图解码（提升视觉清晰度）**
0. **先做「原图获取时机」验证实验（不改功能，只观察）**：第二账号发一张图片 → PC 脚本每 2 秒检查设备路径 /data/data/com.tencent.mm/MicroMsg/<账号hash>/image2/<md5前2位>/<md5第3-4位>/<md5>.jpg（md5 来自插件事件/日志）；分别在「未查看」「用户点开图片后」两个阶段记录：文件是否出现、出现耗时、大小、文件头（期望 wxgf：偏移 0 为 "wxgf"，之后有 HEVC Annex-B 起始码 00 00 00 01 + VPS/SPS/PPS/IDR）。结论写入 docs/06 附录或 HANDOVER。**若始终不出现，记录证据并暂停 C2（可转做 C4），不要凭假设实现。**
1. 若原图可得：App 侧新增 WxgfDecoder（**不要放进插件线程**）：
   - 解析：识别 wxgf 头（38 字节，实测），从首个 00 00 00 01 起取 HEVC Annex-B；解析器逻辑写纯 JVM 单测；
   - 解码：Android MediaCodec("video/hevc") 解码首帧 → YUV_420_888 → NV21 → android.graphics.YuvImage 压 JPEG → 得到原图 Bitmap/JPEG（注意颜色/宽高转换，失败必须回落）；
   - 调试验证：新增仅 debug 路由（如 GET /v1/debug/wxgf?src=...，只接受 App 私有目录路径）用于真机解码验证；用离线 wxgf 样本先在真机跑通再接入主链路。
2. 插件：仅当原图文件存在时上报（新增**可选**字段，如 image_orig_b64/image_orig_mime 或约定扩展；保持 protocol v1；插件不下载、不解码、不联网、不新增线程；大小上限遵守桥接 2MB 请求体）。原图缺失时行为与现在完全一致（缩略图）。
3. App：图片媒体优先使用「原图解码后的全分辨率 JPEG」作为 media_path 与视觉输入；原图缺失/解码失败 → 回落现有缩略图链路（Phase B 行为不变）。表情包 C1 链路不受影响。
4. 测试与验收：解析器单测 + 解码失败/缺失降级单测 + harness（原图字段上报/缺失回归）+ 真机对比「同一张图：缩略图描述 vs 原图描述」，结论写入 docs/06 新章节。

**C4：工程化（可与 C2 并行或先做）**
1. **视觉描述缓存**：按 image_md5 缓存识别结果到 DB kv（如 vision_desc_<md5>，含 provider/model/耗时/时间）；命中则不调视觉 API（省钱、降延迟），失败不缓存；单测 + 真机用 mock /__stats 对比调用次数。
2. **媒体落库（DB v2，评估后再做）**：messages 表增加 media_path/msg_type 等列，写 onUpgrade 迁移（DB_VERSION 1→2）、AgentStore/recentMessages 读写与 trim 兼容；用于历史图片/表情重识别。注意迁移风险与旧数据兼容。
3. **成本/延迟统计**：记录视觉调用耗时/用量，暴露到 /v1/debug/state 或新 debug 接口；便于控制费用。
4. **历史图片/表情重识别（依赖 2）**：对历史媒体按需重新走视觉链路。
5. 以上改动均不得破坏 97/67 基线；新增单测覆盖边界与失败路径。

**基线命令（清理后首次构建会重新生成 assets/app/build，正常）**
    cd D:/WeChatAI_Mobile
    export JAVA_HOME='C:/Program Files/HBuilderX.4.76.2025082103/HBuilderX/plugins/amazon-corretto'
    export ANDROID_HOME='D:/WeChatAI_Mobile/toolchain/android-sdk'
    ./gradlew :app:testDebugUnitTest :app:assembleDebug --no-daemon    # App 单测 97 项应全绿
    bash test/plugin-harness/run.sh mock                               # 插件 harness 67/67
    python tools/build_plugin.py                                       # dist 插件 zip

**环境准备**
    adb devices                                   # 看到 8d70e509；锁屏需请我解锁
    adb forward tcp:18765 tcp:18765               # 桥接
    python tools/mock_llm.py 19090                # PC 上另开终端（Mock LLM：工具/巩固/视觉/重发意图）
    adb reverse tcp:19090 tcp:19090
    然后 curl -H "X-WCAI-Token: <TOKEN>" http://127.0.0.1:18765/v1/ping   # token 见 HANDOVER §3
    bash tools/install_on_target.sh               # 默认已指向 dist/WeChatAI-App-1.3.0-debug.apk

**交付物**
1. 代码 + 单元测试（App：解码器解析/缓存/DB 迁移/降级；插件：新增可选字段与 harness 用例；全部全绿）；
2. 真机验证记录：C2 原图可用性实验结论、原图视觉 vs 缩略图对比（如实施）；C4 描述缓存命中/成本对比；文本/图片/表情包/重发回归；
3. 更新 docs/02（若新增协议字段）、docs/03（版本/sha256）、docs/04、docs/06（新验收记录）、docs/07（限制）、HANDOVER_NEXT.md；更新 dist/ 并给出 sha256；
4. git 提交清晰（不含 Key/token/调试截图）；版本按改动升级（建议 App 1.4.0 / 插件 1.4.0，具体按实际改动定）。
5. **release 打包/签名加固暂不做**（用户明确暂不 release；此前误操作的 release 改动已清理，不要自行恢复 keystore/proguard/network-security 配置）。

**工作方式**：先输出「阅读文件清单 + 分步实施计划 + 风险点」等我确认；每完成一个阶段汇报进度、测试结果与下一步；遇到需要真实视觉 API Key、设备解锁、改系统设置时先询问我；不要一次性大改，优先小步可验证。C2 的 0 号实验可能需要我配合：用第二账号发一张图片并在微信里点开它。

=== 提示词结束 ===
