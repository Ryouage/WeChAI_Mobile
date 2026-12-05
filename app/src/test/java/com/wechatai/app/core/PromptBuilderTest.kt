package com.wechatai.app.core

import com.wechatai.app.core.agent.PromptBuilder
import com.wechatai.app.core.agent.PromptContext
import com.wechatai.app.core.config.AgentConfig
import com.wechatai.app.core.model.MemoryItem
import com.wechatai.app.core.model.PersonaState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase A：图片/表情包只有占位标记，系统提示词必须约束模型不要编造画面细节 */
class PromptBuilderTest {

    private fun system(msgType: String): String = PromptBuilder.buildSystem(
        config = AgentConfig(agentName = "小满"),
        agentName = "小满",
        persona = PersonaState(),
        attitude = null,
        summary = null,
        memories = emptyList(),
        toolDocs = "（无可用工具）",
        now = 1_700_000_000_000L,
        ctx = PromptContext(contactName = "张三", isGroup = false, msgType = msgType),
        maxToolRounds = 2,
    )

    @Test
    fun imageMessageAddsPlaceholderAndAntiFabricationRules() {
        val prompt = system("image")
        assertTrue(prompt.contains("[图片]"))
        assertTrue(prompt.contains("看不到"))
        assertTrue(prompt.contains("不要编造"))
    }

    @Test
    fun emojiMessageAddsPlaceholderRules() {
        val prompt = system("emoji")
        assertTrue(prompt.contains("[表情包]"))
        assertTrue(prompt.contains("不要编造"))
    }

    @Test
    fun imageWithVisionDescriptionUsesDescriptionInsteadOfPlaceholder() {
        val prompt = PromptBuilder.buildSystem(
            config = AgentConfig(agentName = "小满"),
            agentName = "小满",
            persona = PersonaState(),
            attitude = null,
            summary = null,
            memories = emptyList(),
            toolDocs = "（无可用工具）",
            now = 1_700_000_000_000L,
            ctx = PromptContext(contactName = "张三", isGroup = false, msgType = "image", imageDescription = "一只橘猫趴在窗台上"),
            maxToolRounds = 2,
        )
        assertTrue("视觉可用时应注入识别结果", prompt.contains("一只橘猫趴在窗台上"))
        assertTrue("应说明视觉模型", prompt.contains("视觉模型"))
        assertFalse("视觉可用时不再说看不到画面", prompt.contains("看不到画面"))
    }

    @Test
    fun textMessageHasNoMediaSection() {
        val prompt = system("text")
        assertFalse(prompt.contains("本条消息的媒体说明"))
    }

    private fun systemWithDesc(msgType: String, desc: String?): String = PromptBuilder.buildSystem(
        config = AgentConfig(agentName = "小满"),
        agentName = "小满",
        persona = PersonaState(),
        attitude = null,
        summary = null,
        memories = emptyList(),
        toolDocs = "（无可用工具）",
        now = 1_700_000_000_000L,
        ctx = PromptContext(contactName = "张三", isGroup = false, msgType = msgType, imageDescription = desc),
        maxToolRounds = 2,
    )

    // ---------- 语音 ASR（2026-11-29 V1）：voice 两态 ----------

    private fun systemWithVoice(transcript: String?): String = PromptBuilder.buildSystem(
        config = AgentConfig(agentName = "小满"),
        agentName = "小满",
        persona = PersonaState(),
        attitude = null,
        summary = null,
        memories = emptyList(),
        toolDocs = "（无可用工具）",
        now = 1_700_000_000_000L,
        ctx = PromptContext(contactName = "张三", isGroup = false, msgType = "voice", hasVoiceTranscript = !transcript.isNullOrBlank()),
        maxToolRounds = 2,
    )

    @Test
    fun voiceWithTranscriptUsesAsrBranch() {
        val prompt = systemWithVoice("明天下午三点开会")
        assertTrue("应有语音的媒体说明", prompt.contains("语音"))
        assertTrue("应说明 ASR 已转写", prompt.contains("语音识别") || prompt.contains("ASR"))
        assertFalse("系统提示词不得包含转写原文", prompt.contains("明天下午三点开会"))
        assertFalse("有转写时不应说听不到", prompt.contains("听不到语音内容"))
    }

    @Test
    fun voiceWithoutTranscriptKeepsPlaceholderRules() {
        val prompt = systemWithVoice(null)
        assertTrue("无转写时应说明没能转写", prompt.contains("没能转写"))
        assertTrue("无转写时禁止编造", prompt.contains("不要编造语音内容"))
        assertFalse("无转写时不应出现 ASR 转写结果说明", prompt.contains("转写出了内容"))
    }

    @Test
    fun emojiWithVisionDescriptionUsesDedicatedBranch() {
        val prompt = systemWithDesc("emoji", "一只柴犬咧着嘴笑")
        assertTrue("应有表情包的媒体说明", prompt.contains("表情包"))
        assertTrue("应说明视觉模型已看到图案", prompt.contains("视觉模型"))
        assertTrue("应注入识别结果", prompt.contains("一只柴犬咧着嘴笑"))
        assertTrue("应允许自然体现表情含义/氛围", prompt.contains("含义") || prompt.contains("氛围"))
        assertFalse("有识别结果时不再说无法读取", prompt.contains("无法读取"))
        assertFalse("有识别结果时不应再套用图片占位", prompt.contains("看不到画面"))
    }

    @Test
    fun emojiWithoutVisionDescriptionKeepsPhaseAPlaceholder() {
        val prompt = systemWithDesc("emoji", null)
        assertTrue("无描述时保留 Phase A 占位标记", prompt.contains("[表情包]"))
        assertTrue("无描述时应说明无法读取表情包", prompt.contains("无法读取"))
        assertFalse("无描述时不应出现视觉模型说明", prompt.contains("你已经通过视觉模型"))
    }

    // ---------- Phase C3：AI 主动发图/表情（重发最近媒体） ----------

    private fun systemWithCachedMedia(hasCachedMedia: Boolean): String = PromptBuilder.buildSystem(
        config = AgentConfig(agentName = "小满"),
        agentName = "小满",
        persona = PersonaState(),
        attitude = null,
        summary = null,
        memories = emptyList(),
        toolDocs = "（无可用工具）",
        now = 1_700_000_000_000L,
        ctx = PromptContext(contactName = "张三", isGroup = false, hasCachedMedia = hasCachedMedia),
        maxToolRounds = 2,
    )

    @Test
    fun cachedMediaAddsResendSection() {
        val prompt = systemWithCachedMedia(true)
        assertTrue("有缓存媒体时应提示可以重发", prompt.contains("重发媒体"))
        assertTrue("应给出 resend_last_media 字段名", prompt.contains("resend_last_media"))
        assertTrue("应要求仅在用户明确要求时使用", prompt.contains("明确要求"))
    }

    @Test
    fun withoutCachedMediaNoResendSection() {
        val prompt = systemWithCachedMedia(false)
        assertFalse("无缓存媒体时不应出现重发说明", prompt.contains("重发媒体"))
        assertFalse("无缓存媒体时不应出现 resend_last_media", prompt.contains("resend_last_media"))
    }

    // ---------- P2-2：maxPromptChars 接线（超长历史整体截断） ----------

    @Test
    fun oversizedPromptIsTruncatedToMaxPromptChars() {
        val maxChars = 12000
        val hugePersona = "人".repeat(20_000)
        val prompt = PromptBuilder.buildSystem(
            config = AgentConfig(agentName = "小满", basePersona = hugePersona, maxPromptChars = maxChars),
            agentName = "小满",
            persona = PersonaState(selfNarrative = "自".repeat(5_000)),
            attitude = null,
            summary = null,
            memories = emptyList(),
            toolDocs = "（无可用工具）",
            now = 1_700_000_000_000L,
            ctx = PromptContext(contactName = "张三", isGroup = false, msgType = "text"),
            maxToolRounds = 2,
        )
        assertTrue("超长场景必须真的超过上限（否则用例无效）", hugePersona.length > maxChars)
        assertTrue("最终长度必须 ≤ maxPromptChars", prompt.length <= maxChars)
        assertTrue("截断后仍保留开头的人设/身份", prompt.startsWith("你叫「小满」"))
    }

    @Test
    fun truncationKeepsPromptUnderLimitWhenMemoriesAndSelfNarrativePileUp() {
        val maxChars = 3000
        val memories = (1..40).map {
            com.wechatai.app.core.model.MemoryItem(
                id = it.toLong(),
                contactId = "wxid_friend",
                kind = "fact",
                text = "记忆条目" + it + "-" + "细".repeat(120),
                importance = 5,
                createdAt = 1_700_000_000_000L,
            )
        }
        val prompt = PromptBuilder.buildSystem(
            config = AgentConfig(agentName = "小满", basePersona = "人设".repeat(2000), maxPromptChars = maxChars),
            agentName = "小满",
            persona = PersonaState(selfNarrative = "叙事".repeat(1500)),
            attitude = null,
            summary = null,
            memories = memories,
            toolDocs = "（无可用工具）",
            now = 1_700_000_000_000L,
            ctx = PromptContext(contactName = "张三", isGroup = false, msgType = "image", imageDescription = "描述"),
            maxToolRounds = 2,
        )
        assertTrue("人设+自我叙事+记忆叠加后必须被截断", prompt.length <= maxChars)
        assertTrue("应带截断标记", prompt.contains("提示词已截断"))
    }

    @Test
    fun shortPromptIsNotTruncatedOrMarked() {
        val prompt = system("text")
        assertFalse("正常长度不截断", prompt.contains("提示词已截断"))
        assertTrue(prompt.contains("当前时间"))
    }

    @Test
    fun truncateToBudgetHandlesEdgeCases() {
        assertEquals("不超限原样返回", "abc", PromptBuilder.truncateToBudget("abc", 10))
        assertEquals("maxChars<=0 视为不限制", "abcdef", PromptBuilder.truncateToBudget("abcdef", 0))
        val cut = PromptBuilder.truncateToBudget("x".repeat(500), 100)
        assertTrue("截断结果长度 = 上限", cut.length <= 100)
        assertTrue("极小的上限也只按长度裁剪", PromptBuilder.truncateToBudget("x".repeat(500), 3).length <= 3)
    }
}

