package com.wechatai.app.core

import com.wechatai.app.core.bridge.EventGate
import com.wechatai.app.core.memory.InMemoryAgentStore
import com.wechatai.app.core.model.ChatEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P2-1：同一 event_id 二次投递时，去重预检必须在「扣限频」与「媒体解析（下载/写缓存）」之前短路，
 * 且不消耗限频额度、不触发 fetcher、不后移 media_last_<talker> 指针。
 */
class EventGateTest {

    private fun emojiEvent(eventId: String = "evt-emoji-1"): ChatEvent = ChatEvent(
        eventId = eventId,
        msgId = 501,
        talker = "wxid_friend",
        sender = "wxid_friend",
        senderName = "张三",
        isGroup = false,
        isAtMe = false,
        text = "[表情包]",
        createTime = 1_700_000_000_000L,
        msgType = ChatEvent.MSG_TYPE_EMOJI,
    )

    @Test
    fun dedupeKeysAreScopedAndCannotBeReadAsLegacyKeys() {
        val first = ChatEvent(eventId = "same", talker = "contact_a", text = "一")
        val second = first.copy(talker = "contact_b")
        val store = InMemoryAgentStore()
        store.setMeta(EventGate.dedupeKey(first), "1700000000000")
        assertTrue(EventGate.isDuplicate(store, first))
        assertFalse(EventGate.isDuplicate(store, second))
        assertFalse(EventGate.isDuplicate(store, EventGate.dedupeKey(first).removePrefix("seen_event_")))
    }

    @Test
    fun duplicateSkipsBeforeRateLimitAndMediaResolution() {
        val store = InMemoryAgentStore()
        val resolverCalls = ArrayList<String>()
        var rateCalls = 0

        fun admitOnce(id: String): EventGate.Admission {
            val ev = emojiEvent(id)
            return EventGate.admit(
                event = ev,
                muted = false,
                isDuplicate = EventGate.isDuplicate(store, ev.eventId),
                allowRate = {
                    rateCalls++
                    true
                },
                resolveMedia = { e ->
                    resolverCalls.add(e.eventId)
                    store.setMeta("media_last_" + e.talker, "{\"at\":1}")
                    "/tmp/img.png"
                },
            )
        }

        val first = admitOnce("evt-emoji-1")
        assertTrue("首次投递应放行", first is EventGate.Admission.Proceed)
        assertEquals("首次投递解析媒体 1 次", 1, resolverCalls.size)
        assertEquals("首次投递扣 1 次限频", 1, rateCalls)
        // 引擎（权威写入点）在成功处理后写入去重键
        store.setMeta(EventGate.dedupeKey("evt-emoji-1"), "1700000000000")
        store.setMeta("media_last_wxid_friend", "{\"at\":1700000000000}")

        val second = admitOnce("evt-emoji-1")
        assertTrue(second is EventGate.Admission.Skip)
        assertEquals("重复事件 skip reason=duplicate", EventGate.SKIP_DUPLICATE, (second as EventGate.Admission.Skip).reason)
        assertEquals("重复事件不得二次调用媒体解析（fetcher 调用 0）", 1, resolverCalls.size)
        assertEquals("重复事件不得二次扣限频额度", 1, rateCalls)
        assertEquals(
            "重复事件不得后移 media_last_<talker> 指针",
            "{\"at\":1700000000000}",
            store.meta("media_last_wxid_friend"),
        )
    }

    @Test
    fun mutedContactSkipsBeforeAnythingElse() {
        var rateCalls = 0
        var resolverCalls = 0
        val admission = EventGate.admit(
            event = emojiEvent(),
            muted = true,
            isDuplicate = false,
            allowRate = { rateCalls++; true },
            resolveMedia = { resolverCalls++; "/tmp/x.png" },
        )
        assertEquals(EventGate.SKIP_CONTACT_MUTED, (admission as EventGate.Admission.Skip).reason)
        assertEquals("静默联系人不扣限频", 0, rateCalls)
        assertEquals("静默联系人不解析媒体", 0, resolverCalls)
    }

    @Test
    fun rateLimitedEventDoesNotResolveMedia() {
        var resolverCalls = 0
        val admission = EventGate.admit(
            event = emojiEvent(),
            muted = false,
            isDuplicate = false,
            allowRate = { false },
            resolveMedia = { resolverCalls++; "/tmp/x.png" },
        )
        assertEquals(EventGate.SKIP_RATE_LIMITED, (admission as EventGate.Admission.Skip).reason)
        assertEquals("限频拒绝时不得下载媒体", 0, resolverCalls)
    }

    @Test
    fun blankEventIdIsNeverConsideredDuplicate() {
        val store = InMemoryAgentStore()
        assertFalse("空 event_id 不去重（与引擎一致）", EventGate.isDuplicate(store, ""))
        assertFalse(EventGate.isDuplicate(store, "   "))
        store.setMeta(EventGate.dedupeKey("evt-1"), "1")
        assertTrue(EventGate.isDuplicate(store, "evt-1"))
        assertEquals("去重键与引擎一致", "seen_event_evt-1", EventGate.dedupeKey("evt-1"))
    }

    @Test
    fun proceedUsesOnlyResolverPathAndPreservesText() {
        val media = EventGate.admit(
            event = emojiEvent().copy(mediaPath = "/inbound/ignored.png"),
            muted = false,
            isDuplicate = false,
            allowRate = { true },
            resolveMedia = {
                assertNull(it.mediaPath)
                "/tmp/img.png"
            },
        ) as EventGate.Admission.Proceed
        assertEquals("解析成功时把本地路径交给引擎", "/tmp/img.png", media.event.mediaPath)

        val textOnly = EventGate.admit(
            event = emojiEvent().copy(msgType = ChatEvent.MSG_TYPE_TEXT, text = "在吗"),
            muted = false,
            isDuplicate = false,
            allowRate = { true },
            resolveMedia = { null },
        ) as EventGate.Admission.Proceed
        assertNull("无媒体载荷时 mediaPath 保持 null（文本链路不变）", textOnly.event.mediaPath)
        assertEquals("在吗", textOnly.event.text)
    }

    @Test
    fun resolverMissDiscardsInboundImageAndVoicePaths() {
        for (type in listOf(ChatEvent.MSG_TYPE_EMOJI, ChatEvent.MSG_TYPE_VOICE)) {
            var resolverCalls = 0
            val resolve: (ChatEvent) -> String? = {
                resolverCalls++
                assertNull(it.mediaPath)
                null
            }
            val admission = EventGate.admit(
                event = emojiEvent().copy(msgType = type, mediaPath = "/inbound/ignored"),
                muted = false,
                isDuplicate = false,
                allowRate = { true },
                resolveMedia = resolve,
                resolveVoice = resolve,
            ) as EventGate.Admission.Proceed
            assertEquals(1, resolverCalls)
            assertNull(admission.event.mediaPath)
        }
    }
}
