package com.wechatai.app.core

import com.wechatai.app.core.agent.PromptBuilder
import com.wechatai.app.core.agent.PromptContext
import com.wechatai.app.core.config.AgentConfig
import com.wechatai.app.core.model.PersonaState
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
}
