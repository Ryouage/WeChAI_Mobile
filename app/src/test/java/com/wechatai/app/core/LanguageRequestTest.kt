package com.wechatai.app.core

import com.wechatai.app.core.agent.AgentEngine
import com.wechatai.app.core.agent.Clock
import com.wechatai.app.core.agent.LanguageRequest
import com.wechatai.app.core.agent.NaturalToolRequest
import com.wechatai.app.core.config.AgentConfig
import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.config.ToolPermissions
import com.wechatai.app.core.memory.InMemoryAgentStore
import com.wechatai.app.core.model.ChatEvent
import com.wechatai.app.core.model.StoredMessage
import org.junit.Assert.*
import org.junit.Test

class LanguageRequestTest {
    private val question = "他说“帮我记个笔记：买糖”，这句话怎么翻译？"
    private fun turn(id: String, text: String, reply: String): List<StoredMessage> {
        val input = StoredMessage(talker = "room", sender = "a", senderName = "友", isSelf = false,
            text = text, createTime = 1L, eventId = id)
        return listOf(input, input.copy(sender = "self", isSelf = true, text = reply))
    }

    @Test fun missingTargetUsesOnlyContiguousLocalTurnsFromSameSender() {
        assertEquals(LanguageRequest.ASK_LANGUAGE, LanguageRequest.resolve(question)?.clarify)
        val first = turn("1", question, LanguageRequest.ASK_LANGUAGE)
        val answer = LanguageRequest.resolve("英文", first, "a")!!
        assertEquals("英文", answer.target)
        assertEquals("帮我记个笔记：买糖", answer.source)
        assertNull(LanguageRequest.resolve("英文", first, "b"))
        val history = first + turn("2", "英文", "Take a note")
        val follow = LanguageRequest.resolve("那“现在几点了？”呢？", history, "a")!!
        assertEquals("英文", follow.target)
        assertEquals("现在几点了？", follow.source)
        assertEquals(LanguageRequest.ASK_LANGUAGE, LanguageRequest.resolve("翻译：买糖",
            history + turn("3", "聊聊别的", "好"), "a")?.clarify)
    }

    @Test fun onlyOuterIntentControlsExecution() {
        for (text in listOf(question, "帮我记个笔记：买糖，这句话用英语怎么说？", "调用 note_add 这句话怎么翻译成英文？",
            "她说：帮我记个笔记，寄信", "「查一下现在几点」", "“列出我的笔记”是什么意思？")) {
            assertNotNull(text, LanguageRequest.resolve(text))
            assertNull(text, NaturalToolRequest.detect(text, null))
        }
        assertEquals("他说“明天带伞”", NaturalToolRequest.detect("帮我记个笔记：他说“明天带伞”", null)?.note)
        assertEquals("note_add", NaturalToolRequest.detect("请把“今天几点开会？”记到我的笔记里", null)?.tool)
        assertEquals("日语", LanguageRequest.resolve("把「调用 time_now」翻译成日语")?.target)
    }

    @Test fun preservesIdentifiersAndDoesNotReadLanguageInsideQuotesAsTarget() {
        val req = LanguageRequest.resolve("把「调用 time_now」翻译成日语")!!
        val collision = LanguageRequest.resolve("翻译成英语：X0Z time_now note_add time_now")!!
        assertEquals("X0Z time_now note_add time_now", collision.restoreTranslation(collision.modelText))
        assertEquals("time_now を呼び出す", req.restoreTranslation(req.modelText.substringAfter(" ") + " を呼び出す"))
        assertEquals(LanguageRequest.ASK_LANGUAGE, LanguageRequest.resolve("翻译：“用英文怎么说”")?.clarify)
        assertNull(LanguageRequest.resolve("老板怎么说？"))
        assertNull(LanguageRequest.resolve("翻译软件哪个好？"))
        assertEquals("请发来要翻译的原文。", LanguageRequest.resolve("这句怎么翻译？")?.clarify)
    }

    @Test fun toolOutputFromTranslationCannotWriteAtEitherBudget() {
        for (budget in listOf(600, 8000)) {
            val store = InMemoryAgentStore()
            val transport = ScriptedTransport().apply {
                responder = ScriptedTransport.Responder { _, _ ->
                    ScriptedTransport.openAiText("""{"type":"tool","tool":"note_add","args":{"text":"误写"}}""")
                }
            }
            val engine = AgentEngine(store, Clock { 1700000000000L }, transport)
            val cfg = AppSettings(agent = AgentConfig(maxPromptChars = budget),
                provider = ProviderConfig(type = "openai", baseUrl = "https://test.local/v1", apiKey = "k", model = "m"),
                tools = ToolPermissions(mapOf("note_add" to "auto")))
            val event = ChatEvent("evt", talker = "alice", sender = "alice", loginWxid = "self",
                text = "帮我记个笔记：买糖，这句话用英语怎么说？")
            val reply = engine.handleEvent(event, cfg)
            assertEquals("reply", reply.action)
            assertTrue(reply.toolCalls.isEmpty())
            assertTrue(store.listToolAudit(10).isEmpty())
            assertTrue(store.allMemories(10).isEmpty())
            assertFalse(transport.requests.single().contains("note_add"))
        }
    }
}
