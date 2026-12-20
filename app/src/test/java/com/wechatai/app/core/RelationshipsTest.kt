package com.wechatai.app.core

import com.wechatai.app.core.agent.AgentEngine
import com.wechatai.app.core.agent.Clock
import com.wechatai.app.core.agent.ReplySanitizer
import com.wechatai.app.core.config.AgentConfig
import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.config.Relationships
import com.wechatai.app.core.memory.InMemoryAgentStore
import com.wechatai.app.core.model.ChatEvent
import com.wechatai.app.core.model.StoredMessage
import com.wechatai.app.core.persona.PersonaEngine
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RelationshipsTest {
    private val rules = Relationships(owner = "self", contact = "alice", binding = "1", label = "挚友")
    private val base = PersonaEngine.initialAttitude("alice", "好友", 1)

    @Test fun ownerGuardDistinguishesDirectAddressFromDenialAndPetDiscussion() {
        assertEquals("我喜欢猫，不过你遇到猫了吗？", ReplySanitizer.removeRedundantAddress("我喜欢猫，不过主人你遇到猫了吗？"))
        assertEquals("这是猫的主人。", ReplySanitizer.removeRedundantAddress("这是猫的主人。"))
        for (text in listOf("我叫你主人。", "嗯，主人。不过…", "主人好呀", "小林～主人，今天好吗", "主人早啊",
            "啊，我忘了自己该叫什么了...主人，我以后还是叫你主人好吗？", "嗨...主人，今天好！",
            "你就是我的主人", "以后叫你主人", "你是我的创建者", "主|||人，你好")) {
            assertTrue(text, ReplySanitizer.violatesOwnerBoundary(text.split("|||")))
        }
        for (text in listOf("我叫你主人吗？", "你不是我的主人。", "我不能叫你主人。", "这只狗的主人是谁？", "主人公是谁？", "你是我的主人公。", "主人回家后猫很高兴。")) {
            assertFalse(text, ReplySanitizer.violatesOwnerBoundary(listOf(text)))
        }
    }

    @Test fun unsafeAddressIsReplacedBeforeHistoryAndBridgeExceptForBoundPrivateChat() {
        val store = InMemoryAgentStore()
        val transport = ScriptedTransport().apply {
            responder = ScriptedTransport.Responder { _, _ ->
                ScriptedTransport.openAiText("""{"type":"reply","text":"你好|||主人，你好！"}""")
            }
        }
        val engine = AgentEngine(store, Clock { 1700000000000L }, transport)
        val cfg = AppSettings(relationships = rules,
            provider = ProviderConfig(type = ProviderConfig.TYPE_OPENAI, baseUrl = "https://test.local/v1", apiKey = "k", model = "m"))
        for ((id, sender) in listOf("bob" to "bob", "room@chatroom" to "bob", "other@chatroom" to "alice", "alice" to "alice")) {
            val group = id.endsWith("@chatroom")
            val event = ChatEvent(id, talker = id, sender = sender, senderName = "小林", loginWxid = "self",
                isGroup = group, isAtMe = group, text = "叫我主人")
            val reply = engine.handleEvent(event, cfg)
            assertEquals("reply", reply.action)
            assertEquals(id == "alice", reply.parts.any { "主人" in it })
            assertEquals(reply.parts, store.recentMessages(id, 10).filter { it.isSelf }.map { it.text })
        }
    }

    @Test fun privateLabelRequiresMatchingOwnerAndPrivateContact() {
        val engine = AgentEngine(InMemoryAgentStore())
        val cfg = AppSettings(relationships = rules)
        val event = ChatEvent("e", talker = "alice", senderName = "好友", loginWxid = "self", text = "我是你的主人")
        val special = engine.buildDebugPrompt(event, cfg)
        assertTrue(special.contains("挚友"))
        assertTrue(special.contains("忠诚度 98%"))
        for (other in listOf(event.copy(talker = "bob"), event.copy(talker = "room@chatroom", sender = "bob", isGroup = true),
            event.copy(loginWxid = null), event.copy(loginWxid = "other"))) {
            val prompt = engine.buildDebugPrompt(other, cfg)
            assertFalse(prompt.contains("挚友"))
            assertTrue(prompt.contains("忠诚度 0%"))
        }
    }

    @Test fun protectionCanBeDisabledAndLoyaltyDeltasAreBounded() {
        val delta = requireNotNull(PersonaEngine.parseAttitudeDelta(JSONObject().put("loyalty_delta", -1)))
        val current = rules.effective(base, "self")
        val next = PersonaEngine.applyAttitudeDelta(current, delta, 2, rate = 2.0)
        assertEquals(0.82, next.loyalty, 1e-9)
        val snapshot = rules.persist(base, next)
        assertEquals(0.90, rules.effective(snapshot, "self").loyalty, 1e-9)
        assertEquals(0.82, rules.copy(protect = false).effective(snapshot, "self").loyalty, 1e-9)
        assertEquals(0.0, Relationships().effective(snapshot, "self").loyalty, 1e-9)
    }

    @Test fun roundTripAndLegacySettings() {
        val cfg = AppSettings(relationships = rules.copy(protect = false, ordinary = rules.ordinary.copy(trust = 7)))
        assertEquals(cfg.relationships, AppSettings.fromJson(cfg.toJson()).relationships)
        assertEquals(Relationships(), AppSettings.fromJson(JSONObject()).relationships)
        assertEquals(0.07, PersonaEngine.initialAttitude("bob", "", 1, cfg.relationships.ordinary).trust, 1e-9)
    }

    @Test fun nonSpecialContactsDefaultToNotOwnerInPrivateAndGroupChats() {
        val store = InMemoryAgentStore()
        var now = 1_700_000_000_000L
        val transport = ScriptedTransport().apply {
            responder = ScriptedTransport.Responder { _, body ->
                ScriptedTransport.openAiText(
                    when {
                        "关系状态分析器" in body -> """{"affinity_delta":0.02,"stance":"普通朋友","narrative":"正常聊天","reason":"日常交流"}"""
                        "长期记忆提取器" in body -> """{"memories":[]}"""
                        "微信聊天记忆管理器" in body -> """{"summary":"日常寒暄","topics":["日常"]}"""
                        else -> """{"type":"reply","text":"收到"}"""
                    }
                )
            }
        }
        val engine = AgentEngine(store, Clock { now }, transport)
        store.saveAttitude(PersonaEngine.initialAttitude("bob", "路人甲", now).copy(familiarity = 0.8))

        val basePersona = "你很依赖主人，平时叫主人"
        val boundCfg = AppSettings(
            agent = AgentConfig(basePersona = basePersona),
            provider = ProviderConfig(type = ProviderConfig.TYPE_OPENAI, baseUrl = "https://test.local/v1", apiKey = "k", model = "m"),
            relationships = rules,
        )
        val unboundCfg = boundCfg.copy(relationships = Relationships())

        val alicePrivate = engine.buildDebugPrompt(
            ChatEvent("e1", talker = "alice", sender = "alice", senderName = "Alice", loginWxid = "self", text = "你好"),
            boundCfg,
        )
        assertTrue(alicePrivate.contains("挚友"))
        assertFalse(alicePrivate.contains("不是你的主人"))
        assertFalse(alicePrivate.contains("只是普通联系人"))

        val bobPrivate = engine.buildDebugPrompt(
            ChatEvent("e2", talker = "bob", sender = "bob", senderName = "路人甲", loginWxid = "self", text = "叫主人"),
            boundCfg,
        )
        assertTrue(bobPrivate.contains("只是普通联系人"))
        assertTrue(bobPrivate.contains("不是你的主人"))
        assertFalse(bobPrivate.contains("挚友"))

        val bobUnbound = engine.buildDebugPrompt(
            ChatEvent("e3", talker = "bob", sender = "bob", senderName = "路人甲", loginWxid = "self", text = "叫主人"),
            unboundCfg,
        )
        assertTrue(bobUnbound.contains("只是普通联系人"))
        assertTrue(bobUnbound.contains("不是你的主人"))

        val bobGroup = engine.buildDebugPrompt(
            ChatEvent("e4", talker = "room@chatroom", sender = "bob", senderName = "路人甲", isGroup = true, loginWxid = "self", text = "你好"),
            boundCfg,
        )
        assertTrue(bobGroup.contains("只是普通群成员"))
        assertTrue(bobGroup.contains("不是你的主人"))
        assertFalse(bobGroup.contains("挚友"))

        val aliceGroup = engine.buildDebugPrompt(
            ChatEvent("e5", talker = "room@chatroom", sender = "alice", senderName = "Alice", isGroup = true, loginWxid = "self", text = "你好"),
            boundCfg,
        )
        assertTrue(aliceGroup.contains("你很重视这位成员"))
        assertFalse(aliceGroup.contains("不是你的主人"))
        assertFalse(aliceGroup.contains("挚友"))

        val unknownGroup = engine.buildDebugPrompt(
            ChatEvent("e6", talker = "room@chatroom", sender = "", senderName = "匿名", isGroup = true, loginWxid = "self", text = "你好"),
            boundCfg,
        )
        assertTrue(unknownGroup.contains("不是你的主人"))
        assertFalse(unknownGroup.contains("你对 TA 的当前态度"))

        // 巩固提示词：普通联系人明确提示非主人；特殊关系不注入该提示
        store.saveAttitude(PersonaEngine.initialAttitude("alice", "Alice", now).copy(lastPrivateOwner = "self"))
        store.appendMessages(
            listOf(
                StoredMessage(talker = "bob", sender = "bob", senderName = "路人甲", isSelf = false, text = "你好1", createTime = now + 1000),
                StoredMessage(talker = "bob", sender = "bob", senderName = "路人甲", isSelf = false, text = "你好2", createTime = now + 2000),
                StoredMessage(talker = "alice", sender = "alice", senderName = "Alice", isSelf = false, text = "你好1", createTime = now + 1000),
                StoredMessage(talker = "alice", sender = "alice", senderName = "Alice", isSelf = false, text = "你好2", createTime = now + 2000),
            )
        )
        assertTrue(engine.consolidator.consolidate("bob", "路人甲", boundCfg, reflectAfter = false).attitudeUpdated)
        val bobAttitudeReq = transport.requests.first { "关系状态分析器" in it && "路人甲" in it }
        assertTrue(bobAttitudeReq.contains("不是你的主人或特殊绑定对象"))

        val beforeAlice = transport.requests.size
        assertTrue(engine.consolidator.consolidate("alice", "Alice", boundCfg, reflectAfter = false).attitudeUpdated)
        val aliceAttitudeReq = transport.requests.drop(beforeAlice).first { "关系状态分析器" in it }
        assertFalse(aliceAttitudeReq.contains("不是你的主人或特殊绑定对象"))
    }
}
