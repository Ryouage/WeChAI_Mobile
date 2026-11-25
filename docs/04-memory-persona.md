# 分层记忆与人格演化

## 1. 为什么要分层

单靠"最近 N 条聊天记录"无法支撑长期关系：上下文会超限、旧事会遗忘、人格不会成长。WeChatAI 把记忆拆成 4+1 层，分别负责"当前对话 / 长期事实 / 关系脉络 / 自我与态度 / 成长记录"。

## 2. 各层定义

### L0 工作记忆（Working Memory）
- 表：`messages`，保留每个会话最近 120 条，同时只取最近 N 条进入提示词（默认 16）。
- 每条消息记录：talker、sender、是否自己、文本、时间、事件 ID。
- 入站消息写 L0；AI 回复也写 L0（多段回复各记一条），保证上下文连续。
- 图片/表情包消息以占位文本（`[图片]` / `[表情包]`）写入 L0，`media_path` 不落库（schema v1 不变）；模型只能看到占位标记，看不到画面。

### L1 情景记忆（Episodic Memory）
- 表：`memories`，字段：contact_id、kind（fact/preference/event/promise/relation/other）、text、importance(1-10)、tags、source、confidence、created_at、last_access_at、access_count。
- 由"巩固任务"从对话中抽取；也允许 AI 在聊天中通过 `memory_save` 主动写入。
- 纯占位消息（文本只有 `[图片]` / `[表情包]` 等）**不参与 L1 记忆提取**，避免把占位或编造的画面当成长期事实；它们仍进入对话上下文。
- 检索打分：
  ```
  score = 0.45 * 关键词相关(中文单字+二元组/英文单词 Jaccard)
        + 0.25 * 时间衰减(半衰期 30 天)
        + 0.20 * 重要性
        + 0.10 * 关系相关(本联系人记忆 > 全局记忆)
  ```
- 取 top-K（默认 8，受提示词字符预算约束）加入系统提示词，并更新访问计数。
- 相似记忆（Jaccard ≥ 0.62）自动合并，避免重复。

### L2 摘要记忆（Semantic Summary）
- 表：`summaries`（每个联系人一条）：关系摘要、常聊话题、消息计数、更新时间。
- 巩固时把"旧摘要 + 新对话"交给 LLM 重写为 ≤300 字摘要，保留关系氛围、重要事实、约定与未完成话题。

### L3 人格与关系状态
- 表：`persona`（单例）：
  - self_narrative：第一人称自我认知（随反思更新）
  - traits：8 维性格向量（warmth/curiosity/humor/empathy/assertiveness/honesty/playfulness/energy，0~1）
  - style：表达风格
  - values / boundaries：价值观与安全边界（**不可被 LLM 改写**）
  - version / updated_at
- 表：`attitudes`（每个联系人一条）：
  - affinity/trust/familiarity/patience（0~1）
  - stance（一句话关系立场）、narrative（关系描述）
  - interaction_count（互动次数，familiarity 主要由它决定）

### L4 演化历史
- 表：`evolutions`：target（persona 或 attitude:<wxid>）、版本、变化前/后摘要、理由、时间。
- App「人格」页与「联系人档案」页可查看，便于解释"为什么性格/态度变了"。

## 3. 巩固（Consolidation）

触发：每次回复后异步检查；若某会话新增消息 ≥ `consolidationEveryMessages`（默认 8）条，则执行。

1. **摘要**：LLM 输出 `{"summary","topics"}`，与旧摘要合并落库；
2. **记忆提取**：LLM 输出 `{"memories":[{kind,text,importance,tags}]}`，最多 8 条，逐条去重/合并/入库；
3. **态度更新**：LLM 输出 `{"affinity_delta","trust_delta","patience_delta","stance","narrative","reason"}`，交给有界应用器；
4. 计数 +1，达到反思阈值时进入反思。

失败策略：任一步 JSON 解析失败/网络失败只记录错误并跳过该步，不破坏已有数据。

## 4. 反思与人格演化（可选功能）

触发：每 `reflectionEveryTurns`（默认 20）次巩固，或 App 中手动「立即反思」。

输入：当前人格、近期高重要性记忆、各联系人摘要、用户初始人设、最近互动量。
输出 JSON：
```json
{
  "self_narrative": "第一人称的新增觉察（<=200字）",
  "traits_delta": {"empathy": 0.05, "warmth": 0.03},
  "style": "更具体的表达风格",
  "reason": "变化依据"
}
```

### 有界演化（代码强制，不依赖模型自觉）

| 约束 | 实现 |
|---|---|
| 单次性格变化 | `MAX_TRAIT_DELTA = 0.05 * evolutionRate`，逐项裁剪 |
| 单次态度变化 | `MAX_ATTITUDE_DELTA = 0.08 * evolutionRate`，逐项裁剪 |
| 证据门槛 | 性格变化需 ≥3 次巩固（`MIN_EVIDENCE`）；态度需 ≥2 条新消息 |
| 熟悉度 | 由互动次数决定：`min(0.95, 0.2 + 0.03*interactions)`，模型无法直接拉满 |
| 价值观/边界 | 只读锚点，演化代码不会修改 |
| 变化可追溯 | 每次演化写入 `evolutions`，记录理由与前后快照 |
| 可关闭 | 「人格 → 演化设置」关闭后人格完全固定 |
| 可降速 | 演化速率滑块 0~2 倍 |

### 设计意图

- 初始人设可以非常轻（甚至留空），AI 通过真实互动逐渐形成偏好、说话方式与对不同人的态度；
- 但"成长"是**缓慢、有证据、有上限**的，避免一次对话就把人格刷成另一个样子；
- 安全边界和价值观不参与演化，保证长期使用不"学坏"。

## 5. 提示词组装

系统提示词包含（按固定顺序）：
1. 身份说明 + 自我认知（L3）
2. 用户初始人设（优先级更高）
3. 当前对话对象（昵称/群/人数）
4. 对 TA 的态度数值与关系描述（L3）
5. 关系摘要（L2）
6. 相关记忆（L1，带日期/类型）
7. 工具列表与输出协议
8. **本条消息的媒体说明**（仅当本条是图片/表情包：系统只有占位标记、看不到画面、禁止编造细节）
9. 回复风格要求（简短、口语化、不暴露 AI、拒绝越界请求）
10. 当前时间

历史消息作为对话消息传入（群聊带发送者昵称），再附当前消息；历史中的图片/表情包同样以占位文本出现。

## 6. 数据管理

- App「记忆」页：搜索/筛选记忆、查看摘要、查看联系人档案、删除条目；
- 联系人档案页：清空单个联系人全部数据；
- 「设置 → 插件与数据」：清空全部数据（不可恢复）；
- 数据库位置：App 私有目录 `databases/wechatai.db`；可通过 adb 备份：
  ```bash
  adb shell run-as com.wechatai.app cat databases/wechatai.db > wechatai.db
  ```

## 7. 多模态（Phase B，未实现）

Phase A 只把图片/表情包标记成占位文本，模型看不到画面，也**不下载图片**（WA `downloadImg` 与 BeanShell 多线程不兼容）。Phase B 计划：
1. 插件只上报图片的 md5/bigImgUrl/key 等字符串（不调用 WA 下载 API）；
2. App 侧用这些信息自行下载图片并做 AES 解密，得到可用的图片字节；
3. 把图片交给**用户提供的视觉模型**（OpenAI 兼容 `image_url` / Anthropic / Gemini），扩展 `LlmMessage` 为多模态内容，`ProviderConfig` 增加视觉 Provider 或独立视觉模型配置。

DeepSeek `deepseek-chat` 不支持图片。Phase B 需要用户明确提供视觉 API 并同意图片上传，未实现前不会上传任何图片到第三方。
