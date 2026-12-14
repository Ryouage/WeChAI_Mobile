package com.wechatai.app.core

import com.wechatai.app.core.agent.AgentEngine
import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.config.Relationships
import com.wechatai.app.core.memory.InMemoryAgentStore
import com.wechatai.app.core.model.ChatEvent
import com.wechatai.app.core.persona.PersonaEngine
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RelationshipsTest {
    private val rules = Relationships(owner = "self", contact = "alice", binding = "1", label = "挚友")
    private val base = PersonaEngine.initialAttitude("alice", "好友", 1)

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
}
