package com.wechatai.app.core

import com.wechatai.app.core.agent.ReplySanitizer
import com.wechatai.app.core.agent.ToolProtocol
import com.wechatai.app.core.agent.ParsedOutput
import com.wechatai.app.core.bridge.BridgeJson
import com.wechatai.app.core.config.AgentConfig
import com.wechatai.app.core.media.CachedMedia
import com.wechatai.app.core.memory.InMemoryAgentStore
import com.wechatai.app.core.memory.MemoryRetrieval
import com.wechatai.app.core.model.AgentReply
import com.wechatai.app.core.model.MemoryItem
import com.wechatai.app.core.model.normalizeTimestampMs
import com.wechatai.app.core.model.PersonaEvolution
import com.wechatai.app.core.model.PersonaState
import com.wechatai.app.core.model.ReplyMedia
import com.wechatai.app.core.model.AttitudeDelta
import com.wechatai.app.core.model.ContactAttitude
import com.wechatai.app.core.model.TraitVector
import com.wechatai.app.core.persona.PersonaEngine
import com.wechatai.app.core.util.Json
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreTest {

    @Test
    fun smartClosingQuoteRecoversTextButCannotAuthorizeActions() {
        val raw = """{"type":"reply","resend_last_media":true,"text":"喜欢猫！”}"""
        assertEquals(ParsedOutput.Reply("喜欢猫！"), ToolProtocol.parse("```json\n$raw\n```"))
        assertTrue(ToolProtocol.parse("""{"type":"tool","tool":"note_add”}""") is ParsedOutput.Raw)
        assertEquals(ParsedOutput.Reply("“喜欢”"), ToolProtocol.parse("""{"type":"reply","text":"“喜欢”"}"""))
    }

    @Test
    fun parseReplyJson() {
        val p = ToolProtocol.parse("{\"type\":\"reply\",\"text\":\"你好\"}")
        assertTrue(p is ParsedOutput.Reply)
        assertEquals("你好", (p as ParsedOutput.Reply).text)
    }

    @Test
    fun parseToolJsonInCodeFence() {
        val p = ToolProtocol.parse("\u0060\u0060\u0060json\n{\"type\":\"tool\",\"tool\":\"time_now\",\"args\":{}}\n\u0060\u0060\u0060")
        assertTrue(p is ParsedOutput.ToolCall)
        assertEquals("time_now", (p as ParsedOutput.ToolCall).tool)
    }

    @Test
    fun parsePlainTextAsRaw() {
        val p = ToolProtocol.parse("在的，周末有空")
        assertTrue(p is ParsedOutput.Raw)
        assertEquals("在的，周末有空", (p as ParsedOutput.Raw).text)
    }

    @Test
    fun sanitizerSplitsAndCleans() {
        val parts = ReplySanitizer.sanitize("**你好**呀|||今天有空吗", 100, 2)
        assertEquals(2, parts.size)
        assertEquals("你好呀", parts[0])
        assertEquals("今天有空吗", parts[1])
    }

    @Test
    fun sanitizerRespectsMaxChars() {
        val long = "这是一句很长的话。".repeat(30)
        val parts = ReplySanitizer.sanitize(long, 50, 3)
        assertTrue(parts.isNotEmpty())
        parts.forEach { assertTrue("part too long: " + it.length, it.length <= 50) }
    }

    @Test
    fun retrievalRanksRelevantMemoryHigher() {
        val store = InMemoryAgentStore()
        store.insertMemory(MemoryItem(contactId = "c1", text = "对方养了一只叫豆豆的猫", importance = 6, createdAt = 1000))
        store.insertMemory(MemoryItem(contactId = "c1", text = "对方周末喜欢去爬山", importance = 6, createdAt = 1000))
        val list = MemoryRetrieval.retrieve(store, "c1", "豆豆 最近怎么样", 2, 2000)
        assertTrue(list.isNotEmpty())
        assertTrue(list[0].text.contains("豆豆"))
    }

    @Test
    fun personaEvolutionIsBounded() {
        val cur = PersonaState()
        val evo = PersonaEvolution(
            traitDeltas = mapOf("warmth" to 1.0, "humor" to -1.0),
        )
        val next = PersonaEngine.applyEvolution(cur, evo, 123, rate = 1.0, evidence = 5)
        assertEquals(2, next.version)
        assertEquals(cur.traits.get("warmth") + PersonaEngine.MAX_TRAIT_DELTA, next.traits.get("warmth"), 1e-9)
        assertEquals(cur.traits.get("humor") - PersonaEngine.MAX_TRAIT_DELTA, next.traits.get("humor"), 1e-9)
        assertEquals(cur.values, next.values)
        assertEquals(cur.boundaries, next.boundaries)
    }

    @Test
    fun personaEvolutionRequiresEvidence() {
        val cur = PersonaState()
        val evo = PersonaEvolution(traitDeltas = mapOf("warmth" to 0.05))
        val next = PersonaEngine.applyEvolution(cur, evo, 1, rate = 1.0, evidence = 1)
        assertEquals(1, next.version)
    }

    @Test
    fun parseEvolutionRejectsUnusableDeltas() {
        val cases = listOf(
            "numeric string" to """{"traits_delta":{"warmth":"0.25"}}""",
            "object" to """{"traits_delta":{"warmth":{"value":0.25}}}""",
            "unknown trait" to """{"traits_delta":{"unknown_trait":0.25}}""",
            "empty deltas" to """{"traits_delta":{}}""",
            "missing deltas" to """{"self_narrative":"unexpected narrative"}""",
            "overflowing decimal" to """{"traits_delta":{"warmth":1e400}}""",
        )
        cases.forEach { (label, json) ->
            assertNull(label, PersonaEngine.parseEvolution(JSONObject(json)))
        }
    }

    @Test
    fun parseEvolutionRejectsNonFiniteNumbers() {
        for (value in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            // JSONObject.put rejects non-finite doubles before the parser can inspect them.
            val deltas = object : JSONObject() {
                override fun opt(key: String): Any? = if (key == "warmth") value else super.opt(key)
            }
            assertNull(value.toString(), PersonaEngine.parseEvolution(JSONObject().put("traits_delta", deltas)))
        }
    }

    @Test
    fun parseEvolutionClampsFiniteDeltas() {
        val input = JSONObject(
            """{"traits_delta":{"warmth":2.5,"humor":-2,"empathy":0.25,"unknown_trait":0.5}}""",
        )
        assertEquals(
            PersonaEvolution(traitDeltas = mapOf("warmth" to 1.0, "humor" to -1.0, "empathy" to 0.25)),
            PersonaEngine.parseEvolution(input),
        )
    }

    @Test
    fun attitudeDeltaIsBounded() {
        val cur = ContactAttitude(contactId = "c1")
        val delta = AttitudeDelta(affinity = 1.0, trust = -1.0, patience = 0.0)
        val next = PersonaEngine.applyAttitudeDelta(cur, delta, 5, evidence = 10, rate = 1.0)
        assertTrue(next.affinity <= cur.affinity + PersonaEngine.MAX_ATTITUDE_DELTA + 1e-9)
        assertTrue(next.trust >= cur.trust - PersonaEngine.MAX_ATTITUDE_DELTA - 1e-9)
        assertTrue(next.interactionCount == cur.interactionCount + 1)
    }

    @Test
    fun jsonExtractHandlesGarbage() {
        val o = Json.extractObject("好的，这是结果：{\"a\": 1} 希望有帮助")
        assertNotNull(o)
        assertEquals(1, o!!.optInt("a"))
        assertEquals(null, Json.extractObject("没有 json"))
    }

    @Test
    fun traitVectorWithDeltaClampsRange() {
        val t = TraitVector(mapOf("warmth" to 0.97))
        val next = t.withDelta(mapOf("warmth" to 1.0), maxAbs = 0.5)
        assertEquals(0.98, next.get("warmth"), 1e-9)
    }

    // ---------- 桥接协议 v1 可选字段（Phase A：图片/表情包消息） ----------

    private fun mediaEvent(messageExtras: JSONObject.() -> Unit): com.wechatai.app.core.model.ChatEvent {
        val message = JSONObject()
            .put("msg_id", 101)
            .put("talker", "wxid_friend")
            .put("sender", "wxid_friend")
            .put("sender_name", "张三")
            .put("is_group", false)
            .put("is_at_me", false)
            .put("create_time", 1_700_000_000_000L)
        message.messageExtras()
        val root = JSONObject()
            .put("protocol", 1)
            .put("event_id", "evt-1")
            .put("plugin_version", "1.0.5")
            .put("message", message)
        return BridgeJson.parseEvent(root.toString())
    }

    @Test
    fun parseLegacyTextEventWithoutMediaFields() {
        val ev = mediaEvent { put("text", "在吗") }
        assertEquals("text", ev.msgType)
        assertEquals(null, ev.mediaPath)
        assertEquals("在吗", ev.text)
        assertTrue(!ev.isMediaMessage)
    }

    @Test
    fun parseImageEventWithOptionalFields() {
        val ev = mediaEvent {
            put("text", "[图片]")
            put("msg_type", "image")
            put("media_path", "/data/x/wcai_img_a.jpg")
        }
        assertEquals("image", ev.msgType)
        assertEquals(null, ev.mediaPath)
        assertEquals("[图片]", ev.text)
        assertTrue(ev.isMediaMessage)
    }

    @Test
    fun parseEmojiEventAndBlankTextFallback() {
        val ev = mediaEvent { put("msg_type", "emoji") }
        assertEquals("emoji", ev.msgType)
        assertEquals("[表情包]", ev.text)
        assertEquals(null, ev.mediaPath)
    }

    @Test
    fun parseUnknownMsgTypeFallsBackToText() {
        val ev = mediaEvent {
            put("text", "你好")
            put("msg_type", "video")
        }
        assertEquals("text", ev.msgType)
        assertEquals("你好", ev.text)
    }

    // ---------- Phase B1：图片载荷字段（image_b64 / image_mime 等，全部可选） ----------

    @Test
    fun parseImageEventCapturesImagePayloadFields() {
        val b64 = java.util.Base64.getEncoder()
            .encodeToString(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0x01))
        val ev = mediaEvent {
            put("text", "[图片]")
            put("msg_type", "image")
            put("image_md5", "0123456789abcdef0123456789abcdef")
            put("image_url", "https://cdn.example.com/img/a.jpg")
            put("image_key", "aes-key-xxx")
            put("image_b64", b64)
            put("image_mime", "image/jpeg")
        }
        assertEquals("image", ev.msgType)
        assertEquals("0123456789abcdef0123456789abcdef", ev.imageMd5)
        assertEquals("https://cdn.example.com/img/a.jpg", ev.imageUrl)
        assertEquals("aes-key-xxx", ev.imageKey)
        assertEquals(b64, ev.imageB64)
        assertEquals("image/jpeg", ev.imageMime)
        assertEquals(null, ev.mediaPath)
    }

    @Test
    fun parseImageEventMissingPayloadFieldsAreNull() {
        val ev = mediaEvent {
            put("text", "[图片]")
            put("msg_type", "image")
        }
        assertNull(ev.imageMd5)
        assertNull(ev.imageUrl)
        assertNull(ev.imageKey)
        assertNull(ev.imageB64)
        assertNull(ev.imageMime)

        // 空白串同样视为缺失
        val blank = mediaEvent {
            put("text", "[图片]")
            put("msg_type", "image")
            put("image_md5", "   ")
            put("image_b64", "")
            put("image_mime", "  ")
        }
        assertNull(blank.imageMd5)
        assertNull(blank.imageB64)
        assertNull(blank.imageMime)
    }

    // ---------- 语音 ASR（2026-11-29 V1）：voice 载荷字段（voice_b64 / voice_ms，全部可选） ----------

    @Test
    fun parseVoiceEventCapturesVoicePayloadFields() {
        val b64 = java.util.Base64.getEncoder()
            .encodeToString(byteArrayOf(0xFF.toByte(), 0xF3.toByte(), 0x01))
        val ev = mediaEvent {
            put("text", "[语音]")
            put("msg_type", "voice")
            put("voice_b64", b64)
            put("voice_ms", 3200L)
        }
        assertEquals("voice", ev.msgType)
        assertEquals("[语音]", ev.text)
        assertEquals(b64, ev.voiceB64)
        assertEquals(3200L, ev.voiceMs)
        assertEquals(null, ev.mediaPath)
    }

    @Test
    fun parseVoiceEventMissingPayloadFieldsAreNull() {
        val ev = mediaEvent {
            put("text", "[语音]")
            put("msg_type", "voice")
        }
        assertNull(ev.voiceB64)
        assertEquals(0L, ev.voiceMs)

        // 空白 voice_b64 视为缺失；非法 voice_ms（<=0 或超大）归零
        val blank = mediaEvent {
            put("text", "[语音]")
            put("msg_type", "voice")
            put("voice_b64", "   ")
            put("voice_ms", -5L)
        }
        assertNull(blank.voiceB64)
        assertEquals(0L, blank.voiceMs)
    }

    @Test
    fun parseVoiceEventBlankTextFallsBackToPlaceholder() {
        val ev = mediaEvent {
            put("text", "")
            put("msg_type", "voice")
        }
        assertEquals("[语音]", ev.text)
    }

    @Test
    fun parseUnknownMsgTypeStillNormalizesToText() {
        val ev = mediaEvent {
            put("text", "hi")
            put("msg_type", "sticker")
        }
        assertEquals("text", ev.msgType)
    }

    @Test
    fun parseLegacyEventWithoutImagePayloadStillParses() {
        val root = JSONObject()
            .put("protocol", 1)
            .put("event_id", "evt-legacy")
            .put(
                "message", JSONObject()
                    .put("msg_id", 7)
                    .put("talker", "wxid_old")
                    .put("sender", "wxid_old")
                    .put("text", "旧插件消息")
                    .put("create_time", 1_700_000_000_000L)
            )
        val ev = BridgeJson.parseEvent(root.toString())
        assertEquals("旧插件消息", ev.text)
        assertEquals("text", ev.msgType)
        assertNull(ev.imageB64)
        assertNull(ev.imageMd5)
    }

    @Test
    fun parseOversizedImagePayloadFieldsAreDropped() {
        val ev = mediaEvent {
            put("text", "[图片]")
            put("msg_type", "image")
            put("image_b64", "A".repeat(1_600_001))
            put("image_md5", "f".repeat(129))
            put("image_key", "k".repeat(129))
            put("image_url", "u".repeat(4097))
        }
        assertNull(ev.imageB64)
        assertNull(ev.imageMd5)
        assertNull(ev.imageKey)
        assertNull(ev.imageUrl)

        // 恰好在上限内则保留
        val atLimit = mediaEvent {
            put("text", "[图片]")
            put("msg_type", "image")
            put("image_b64", "A".repeat(1_600_000))
        }
        assertNotNull(atLimit.imageB64)
        assertEquals(1_600_000, atLimit.imageB64!!.length)
    }

    // ---------- Phase C3：AI 主动发图/表情（重发最近媒体） ----------

    @Test
    fun parseReplyWithResendLastMediaFlag() {
        val p = ToolProtocol.parse("{\"type\":\"reply\",\"text\":\"好，再发一次～\",\"resend_last_media\":true}")
        assertTrue(p is ParsedOutput.Reply)
        val r = p as ParsedOutput.Reply
        assertEquals("好，再发一次～", r.text)
        assertTrue(r.resendLastMedia)

        // 无 type 的直接回复分支同样解析该字段
        val direct = ToolProtocol.parse("{\"text\":\"再发一次\",\"resend_last_media\":true}")
        assertTrue(direct is ParsedOutput.Reply)
        assertTrue((direct as ParsedOutput.Reply).resendLastMedia)
    }

    @Test
    fun parseReplyWithoutResendFlagDefaultsFalse() {
        val p = ToolProtocol.parse("{\"type\":\"reply\",\"text\":\"你好\"}")
        assertTrue(p is ParsedOutput.Reply)
        assertFalse((p as ParsedOutput.Reply).resendLastMedia)

        // 工具调用不带该标记
        val tool = ToolProtocol.parse("{\"type\":\"tool\",\"tool\":\"time_now\",\"args\":{}}")
        assertTrue(tool is ParsedOutput.ToolCall)
    }

    @Test
    fun bridgeReplyResponseIncludesResendMedia() {
        val reply = AgentReply(
            requestId = "req-media",
            action = "reply",
            parts = listOf("好，再发一次～"),
            delayMs = 300L,
            media = listOf(
                ReplyMedia(kind = "image", mime = "image/jpeg", md5 = "0123456789abcdef", b64 = "QUJD")
            ),
        )
        val replyObj = BridgeJson.replyResponse(reply).getJSONObject("reply")
        assertEquals("好，再发一次～", replyObj.getString("text"))
        val media = replyObj.getJSONArray("media")
        assertEquals(1, media.length())
        val item = media.getJSONObject(0)
        assertEquals("image", item.getString("kind"))
        assertEquals("image/jpeg", item.getString("mime"))
        assertEquals("0123456789abcdef", item.getString("md5"))
        assertEquals("QUJD", item.getString("b64"))
    }

    @Test
    fun bridgeReplyResponseOmitsMediaWhenEmpty() {
        val reply = AgentReply(requestId = "req-plain", action = "reply", parts = listOf("普通回复"))
        val replyObj = BridgeJson.replyResponse(reply).getJSONObject("reply")
        assertFalse("无媒体时不应输出 media 字段", replyObj.has("media"))
        assertEquals("普通回复", replyObj.getString("text"))
    }

    @Test
    fun cachedMediaJsonRoundTrip() {
        val image = CachedMedia(
            path = "/data/local/tmp/wcai/media/img_a.jpg",
            kind = "image",
            mime = "image/jpeg",
            md5 = "0123456789abcdef0123456789abcdef",
            at = 1_700_000_000_000L,
        )
        assertEquals(image, CachedMedia.fromJson(image.toJson().toString()))

        val emoji = CachedMedia(path = "/data/local/tmp/wcai/media/img_b.png", kind = "emoji", mime = "image/png")
        assertEquals(emoji, CachedMedia.fromJson(emoji.toJson().toString()))
    }

    @Test
    fun cachedMediaJsonInvalidReturnsNull() {
        assertNull(CachedMedia.fromJson(null))
        assertNull(CachedMedia.fromJson(""))
        assertNull(CachedMedia.fromJson("   "))
        assertNull(CachedMedia.fromJson("不是 json"))
        assertNull("缺 path 视为非法", CachedMedia.fromJson("{\"kind\":\"image\"}"))
    }

    // ===== 时间戳单位归一化（秒/毫秒混用会让排序与去重失效） =====

    @Test
    fun normalizeTimestampMsKeepsMilliseconds() {
        val ms = 1_795_965_776_000L
        assertEquals(ms, normalizeTimestampMs(ms))
    }

    @Test
    fun normalizeTimestampMsConvertsSeconds() {
        // 10 位秒级 → 13 位毫秒：换算后与同一时刻的毫秒值相等
        assertEquals(1_795_965_776_000L, normalizeTimestampMs(1_795_965_776L))
    }

    @Test
    fun normalizeTimestampMsLeavesUnknown() {
        assertEquals(0L, normalizeTimestampMs(0L))
        assertEquals(-1L, normalizeTimestampMs(-1L))
    }

    @Test
    fun parseEventNormalizesSecondsToMillis() {
        val body = """
            {"protocol":1,"event_id":"evt-1",
             "host":{"login_wxid":"wxid_a"},
             "message":{"msg_id":1,"talker":"wxid_a","sender":"wxid_a","text":"你好",
                        "create_time":1795965776},
             "history":[{"sender":"wxid_a","text":"上一条","create_time":1795965700}],
             "extra":{}}
        """.trimIndent()
        val ev = BridgeJson.parseEvent(body)
        assertEquals("消息时间应归一化为毫秒", 1_795_965_776_000L, ev.createTime)
        assertEquals("历史时间应归一化为毫秒", 1_795_965_700_000L, ev.history[0].createTime)
    }

    @Test
    fun parseEventKeepsMillisUnchanged() {
        val body = """
            {"protocol":1,"event_id":"evt-2",
             "host":{"login_wxid":"wxid_a"},
             "message":{"msg_id":1,"talker":"wxid_a","sender":"wxid_a","text":"你好",
                        "create_time":1795965776000},
             "history":[],"extra":{}}
        """.trimIndent()
        val ev = BridgeJson.parseEvent(body)
        assertEquals(1_795_965_776_000L, ev.createTime)
    }

    @Test
    fun sanitizerAndAgentConfigHandleExtremeAndNegativeBoundsSafely() {
        val fences = "\u0060\u0060\u0060\n".repeat(400) + "你好呀" + "\n\u0060\u0060\u0060"
        assertEquals(listOf("你"), ReplySanitizer.sanitize(fences, maxChars = 0, maxParts = 0))
        assertEquals(listOf("你"), ReplySanitizer.sanitize("你好世界", maxChars = -5, maxParts = -2))
        val clipped = ReplySanitizer.sanitize("一|||二|||三|||四", maxChars = 1, maxParts = 1)
        assertEquals(1, clipped.size)
        assertEquals(1, clipped.single().length)

        val clamped = AgentConfig.fromJson(
            JSONObject("""{"maxReplyChars":-10,"maxReplyParts":-3,"memoryTopK":-7,"maxHistoryMessages":-1}""")
        )
        assertEquals(1, clamped.maxReplyChars)
        assertEquals(1, clamped.maxReplyParts)
        assertEquals(0, clamped.memoryTopK)
        assertEquals(0, clamped.maxHistoryMessages)
    }
}
