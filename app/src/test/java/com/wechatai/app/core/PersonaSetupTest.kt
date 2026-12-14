package com.wechatai.app.core

import com.wechatai.app.core.agent.Clock
import com.wechatai.app.core.agent.Consolidator
import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.memory.InMemoryAgentStore
import com.wechatai.app.core.model.PersonaState
import com.wechatai.app.core.model.TraitVector
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PersonaSetupTest {
    @Test fun saveLocksEvenBlankPromptAndResetKeepsOnlyDraft() {
        val initial = PersonaState()
        assertFalse(initial.locked(""))
        val traits = TraitVector(TraitVector.DEFAULT.values + ("warmth" to 0.0))
        val saved = initial.initialize("", "温柔", traits, 1)
        assertTrue(saved.locked(""))
        assertEquals("温柔", saved.activePrompt("旧"))
        assertThrows(IllegalStateException::class.java) { saved.initialize("", "", traits, 2) }
        val reset = saved.copy(version = 5, style = "old").reset("旧", 3)
        assertEquals(1, reset.version)
        assertEquals("", reset.style)
        assertEquals(TraitVector.DEFAULT, reset.traits)
        assertEquals("温柔", reset.initialPrompt)
        assertFalse(reset.locked("旧"))
        assertEquals("", reset.activePrompt("旧"))
        val again = reset.initialize("旧", "", TraitVector.DEFAULT, 4)
        assertTrue(again.locked(""))
        assertEquals("", again.activePrompt("旧"))
    }

    @Test fun legacyDataIsProtected() {
        val old = PersonaState()
        assertTrue(old.locked("旧人设"))
        assertTrue(old.copy(version = 2).locked(""))
        assertEquals("旧人设", old.reset("旧人设", 1).initialPrompt)
    }

    @Test fun extractionUsesOnlyPromptAndReturnsPreview() {
        val transport = ScriptedTransport()
        val store = InMemoryAgentStore()
        val engine = Consolidator(store, Clock { 1L }, transport)
        val provider = ProviderConfig(baseUrl = "https://fixture.invalid/v1", apiKey = "k", model = "m")
        val scores = JSONObject(TraitVector.TRAIT_LABELS.keys.associateWith { 50 })
            .put("warmth", 100).put("humor", 0)
        transport.responder = ScriptedTransport.Responder { _, _ -> ScriptedTransport.openAiText(scores.toString()) }
        assertNull(engine.extractTraits(provider, " "))
        assertTrue(transport.requests.isEmpty())
        val result = engine.extractTraits(provider, "活泼")!!
        assertTrue(transport.requests.single().contains("活泼"))
        assertEquals(1.0, result.get("warmth"), 0.0)
        assertEquals(0.0, result.get("humor"), 0.0)
        assertEquals(TraitVector.DEFAULT, store.getPersona().traits)
        for (bad in listOf(-1, 101, 0.1, "50", JSONObject.NULL)) {
            scores.put("energy", bad)
            assertNull(engine.extractTraits(provider, "文本"))
        }
        scores.remove("energy")
        assertNull(engine.extractTraits(provider, "文本"))
    }
}
