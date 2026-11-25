package com.wechatai.app.core

import com.wechatai.app.core.agent.AgentEngine
import com.wechatai.app.core.agent.Clock
import com.wechatai.app.core.agent.Consolidator
import com.wechatai.app.core.config.AgentConfig
import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.llm.HttpResponse
import com.wechatai.app.core.memory.InMemoryAgentStore
import com.wechatai.app.core.model.ChatEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConsolidatorTest {

    private val provider = ProviderConfig(
        type = ProviderConfig.TYPE_OPENAI,
        name = "Test",
        baseUrl = "http://test.local/v1",
        apiKey = "k",
        model = "m",
    )

    private fun settings(): AppSettings = AppSettings(
        provider = provider,
        agent = AgentConfig(agentName = "小满", evolutionEnabled = true, reflectionEveryTurns = 2),
        paused = false,
        setupCompleted = true,
    )

    private fun smartTransport(): ScriptedTransport {
        val t = ScriptedTransport()
        t.responder = ScriptedTransport.Responder { _, body ->
            when {
                body.contains("关系摘要") -> ScriptedTransport.openAiText(
                    "{\"summary\":\"两人是朋友关系；对方最近在准备考试，压力较大；约定周末一起吃火锅。\",\"topics\":[\"考试\",\"火锅\"]}"
                )
                body.contains("长期记住") -> ScriptedTransport.openAiText(
                    "{\"memories\":[{\"kind\":\"preference\",\"text\":\"对方喜欢吃火锅，尤其是牛油锅底\",\"importance\":8,\"tags\":[\"饮食\"]},{\"kind\":\"event\",\"text\":\"对方下周六要参加考试\",\"importance\":9,\"tags\":[\"考试\"]}]}"
                )
                body.contains("态度应该") -> ScriptedTransport.openAiText(
                    "{\"affinity_delta\":0.05,\"trust_delta\":0.03,\"patience_delta\":0.0,\"stance\":\"亲近的朋友\",\"narrative\":\"聊到考试压力时对方愿意倾诉，关系更近了一些。\",\"reason\":\"对方主动分享压力\"}"
                )
                body.contains("自我反思") -> ScriptedTransport.openAiText(
                    "{\"self_narrative\":\"我发现自己越来越擅长在别人焦虑时先倾听，而不是急着给建议。\",\"traits_delta\":{\"empathy\":0.05,\"warmth\":0.03},\"style\":\"温和、简短、先共情再回应\",\"reason\":\"多次倾听对方考试压力\"}"
                )
                else -> ScriptedTransport.openAiText("{\"type\":\"reply\",\"text\":\"好\"}")
            }
        }
        return t
    }

    @Test
    fun extractPromptOnlyUsesPeerMessages() {
        val store = InMemoryAgentStore()
        val transport = smartTransport()
        val engine = AgentEngine(store, Clock { 1_700_000_100_000L }, transport)
        val ev = ChatEvent(
            eventId = "e2", talker = "wxid_friend", sender = "wxid_friend", senderName = "张三",
            text = "我家猫叫团团", createTime = 1_700_000_000_000L, loginWxid = "wxid_me",
        )
        engine.handleEvent(ev, settings())
        val consolidator = Consolidator(store, Clock { 1_700_000_200_000L }, transport)
        consolidator.consolidate("wxid_friend", "张三", settings())
        val extractionBodies = transport.requests.filter { it.contains("长期记忆提取器") }
        assertTrue("应调用长期记忆提取器", extractionBodies.isNotEmpty())
        val body = extractionBodies.first()
        assertTrue("提取提示应要求只提取对方信息", body.contains("只提取对方"))
        assertTrue("提取提示不应包含 AI 自己的消息（我：）", !body.contains("我："))
        assertTrue("提取提示应包含对方消息", body.contains("团团"))
    }

    @Test
    fun extractPromptSkipsMediaPlaceholders() {
        val store = InMemoryAgentStore()
        val transport = smartTransport()
        val engine = AgentEngine(store, Clock { 1_700_000_100_000L }, transport)
        engine.handleEvent(
            ChatEvent(
                eventId = "e-img", talker = "wxid_friend", sender = "wxid_friend", senderName = "张三",
                text = "[图片]", msgType = ChatEvent.MSG_TYPE_IMAGE, mediaPath = "/tmp/wcai_img_a.jpg",
                createTime = 1_700_000_000_000L, loginWxid = "wxid_me",
            ),
            settings()
        )
        engine.handleEvent(
            ChatEvent(
                eventId = "e-txt", talker = "wxid_friend", sender = "wxid_friend", senderName = "张三",
                text = "我家猫叫团团", createTime = 1_700_000_000_500L, loginWxid = "wxid_me",
            ),
            settings()
        )
        val consolidator = Consolidator(store, Clock { 1_700_000_200_000L }, transport)
        consolidator.consolidate("wxid_friend", "张三", settings())
        val extractionBodies = transport.requests.filter { it.contains("长期记忆提取器") }
        assertTrue("应调用长期记忆提取器", extractionBodies.isNotEmpty())
        val body = extractionBodies.first()
        assertTrue("提取提示应包含真实文本消息", body.contains("团团"))
        assertTrue("提取提示不应包含纯占位消息", !body.contains("[图片]"))
    }

    @Test
    fun consolidateBuildsSummaryMemoriesAndAttitude() {
        val store = InMemoryAgentStore()
        val transport = smartTransport()
        val engine = AgentEngine(store, Clock { 1_700_000_100_000L }, transport)
        val ev = ChatEvent(
            eventId = "e1", talker = "wxid_friend", sender = "wxid_friend", senderName = "张三",
            text = "我最近考试压力好大", createTime = 1_700_000_000_000L, loginWxid = "wxid_me",
        )
        engine.handleEvent(ev, settings())
        val consolidator = Consolidator(store, Clock { 1_700_000_200_000L }, transport)
        val report = consolidator.consolidate("wxid_friend", "张三", settings())
        assertTrue(report.summarized)
        assertTrue(report.memoriesAdded >= 1)
        assertTrue(report.attitudeUpdated)
        val summary = store.getSummary("wxid_friend")
        assertNotNull(summary)
        assertTrue(summary!!.summary.contains("火锅"))
        assertEquals(2, summary.topics.size)
        assertTrue(store.allMemories(10).any { it.text.contains("火锅") })
        val attitude = store.getAttitude("wxid_friend")
        assertNotNull(attitude)
        assertTrue(attitude!!.affinity > 0.5)
        assertTrue(attitude.narrative.isNotBlank())
    }

    @Test
    fun reflectionEvolvesPersonaBoundedAndLogged() {
        val store = InMemoryAgentStore()
        val transport = smartTransport()
        val consolidator = Consolidator(store, Clock { 1_700_000_200_000L }, transport)
        val before = store.getPersona()
        store.setMeta(Consolidator.KEY_TURNS, "40")
        val ok = consolidator.reflect(settings())
        assertTrue(ok)
        val after = store.getPersona()
        assertEquals(before.version + 1, after.version)
        val empathy = after.traits.get("empathy") - before.traits.get("empathy")
        assertTrue(empathy <= 0.05 + 1e-9)
        assertTrue(empathy > 0.0)
        val evolutions = store.listEvolutions("persona", 10)
        assertEquals(1, evolutions.size)
        assertTrue(evolutions[0].reason.contains("倾听"))
        assertEquals("0", store.meta(Consolidator.KEY_TURNS))
    }

    @Test
    fun consolidationFailureDoesNotCrash() {
        val store = InMemoryAgentStore()
        val transport = ScriptedTransport()
        transport.responder = ScriptedTransport.Responder { _, _ -> HttpResponse(500, "{\"error\":{\"message\":\"down\"}}") }
        val engine = AgentEngine(store, Clock { 1_700_000_100_000L }, transport)
        val ev = ChatEvent(eventId = "e2", talker = "wxid_x", sender = "wxid_x", senderName = "李四", text = "你好", createTime = 1_700_000_000_000L)
        engine.handleEvent(ev, settings())
        val consolidator = Consolidator(store, Clock { 1_700_000_200_000L }, transport)
        val report = consolidator.consolidate("wxid_x", "李四", settings())
        assertTrue(report.errors.isNotEmpty())
        assertEquals(null, store.getSummary("wxid_x"))
    }

    @Test
    fun shouldConsolidateRespectsThreshold() {
        val store = InMemoryAgentStore()
        val transport = smartTransport()
        val consolidator = Consolidator(store, Clock { 1_700_000_200_000L }, transport)
        assertTrue(!consolidator.shouldConsolidate("wxid_x", 8))
        val engine = AgentEngine(store, Clock { 1_700_000_100_000L }, transport)
        repeat(3) { i ->
            engine.handleEvent(
                ChatEvent(
                    eventId = "evt-" + i, talker = "wxid_x", sender = "wxid_x", senderName = "李四",
                    text = "消息" + i, createTime = 1_700_000_000_000L + i * 1000L, loginWxid = "wxid_me",
                ),
                settings()
            )
        }
        assertTrue(consolidator.shouldConsolidate("wxid_x", 3))
    }
}