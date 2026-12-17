package com.wechatai.app.core

import com.wechatai.app.core.agent.AgentEngine
import com.wechatai.app.core.agent.Clock
import com.wechatai.app.core.bridge.AccountPairing
import com.wechatai.app.core.bridge.EventGate
import com.wechatai.app.core.config.AgentConfig
import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.media.CachedMedia
import com.wechatai.app.core.media.MediaCache
import com.wechatai.app.core.media.MediaOwner
import com.wechatai.app.core.memory.InMemoryAgentStore
import com.wechatai.app.core.model.ChatEvent
import com.wechatai.app.core.model.ContactAttitude
import com.wechatai.app.core.model.ContactsBatch
import com.wechatai.app.core.model.DirectoryContact
import com.wechatai.app.core.model.HistoryItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AgentEngineAccountIsolationTest {

    @get:Rule val temp = TemporaryFolder()

    private fun settings(): AppSettings = AppSettings(
        provider = ProviderConfig(
            type = ProviderConfig.TYPE_OPENAI,
            name = "Test",
            baseUrl = "https://test.local/v1",
            apiKey = "sk-test",
            model = "gpt-4o-mini",
        ),
        agent = AgentConfig(agentName = "小满"),
        paused = false,
        setupCompleted = true,
    )

    private fun transportOk(): ScriptedTransport = ScriptedTransport().apply {
        responder = ScriptedTransport.Responder { _, _ ->
            ScriptedTransport.openAiText("""{"type":"reply","text":"收到"}""")
        }
    }

    @Test
    fun pairingMatrixEnforcesFixedAccountAndGenerationAndLegacyUnbound() {
        val store = InMemoryAgentStore()
        val transport = transportOk()
        var now = 1_700_000_000_000L
        val engine = AgentEngine(store, Clock { now }, transport)
        val cfg = settings()

        // 空 loginWxid 拒绝
        val missingLogin = ChatEvent(
            eventId = "evt-missing", talker = "wxid_f1", sender = "wxid_f1",
            senderName = "朋友", text = "hi", createTime = now, loginWxid = "",
        )
        val missingRes = engine.handleEvent(missingLogin, cfg)
        assertEquals("skip", missingRes.action)
        assertEquals("account_missing", missingRes.reason)
        assertEquals("", AccountPairing.pairedAccount(store))

        // 空库首个有效 login_wxid 自动配对
        val a1 = ChatEvent(
            eventId = "evt-a1", talker = "wxid_f1", sender = "wxid_f1",
            senderName = "朋友", text = "hello", createTime = now, loginWxid = "wxid_A", loginGeneration = 2L,
        )
        assertEquals("reply", engine.handleEvent(a1, cfg).action)
        assertEquals("wxid_A", AccountPairing.pairedAccount(store))

        // 切号 B 被拒绝，再切回 A 恢复正常
        val b1 = a1.copy(eventId = "evt-b1", loginWxid = "wxid_B", loginGeneration = 3L)
        val bRes = engine.handleEvent(b1, cfg)
        assertEquals("skip", bRes.action)
        assertEquals("account_mismatch", bRes.reason)

        // 旧登录代次拒绝
        val staleGen = a1.copy(eventId = "evt-stale", loginGeneration = 1L)
        val staleRes = engine.handleEvent(staleGen, cfg)
        assertEquals("skip", staleRes.action)
        assertEquals("stale_login_generation", staleRes.reason)

        // 更大代次升级并放行
        val a2 = a1.copy(eventId = "evt-a2", loginGeneration = 5L)
        assertEquals("reply", engine.handleEvent(a2, cfg).action)
        assertEquals("5", store.meta(AccountPairing.KEY_PAIRED_LOGIN_GEN))

        // 非空旧库未配对返回 LEGACY_UNBOUND，禁止静默认领；confirmLegacyPairing 后解锁
        val legacyStore = InMemoryAgentStore()
        legacyStore.saveAttitude(ContactAttitude(contactId = "wxid_old", displayName = "旧友"))
        val legacyEngine = AgentEngine(legacyStore, Clock { now }, transportOk())
        val unboundRes = legacyEngine.handleEvent(a1.copy(eventId = "evt-legacy"), cfg)
        assertEquals("skip", unboundRes.action)
        assertEquals("account_unpaired", unboundRes.reason)
        assertEquals("", AccountPairing.pairedAccount(legacyStore))

        assertFalse("空白账号不得完成配对", AccountPairing.confirmLegacyPairing(legacyStore, ""))
        assertFalse("纯空白账号不得完成配对", AccountPairing.confirmLegacyPairing(legacyStore, "   "))
        assertTrue(AccountPairing.confirmLegacyPairing(legacyStore, "wxid_A"))
        assertFalse("已绑定 A 时不可绑定 B", AccountPairing.confirmLegacyPairing(legacyStore, "wxid_B"))
        assertEquals("reply", legacyEngine.handleEvent(a1.copy(eventId = "evt-legacy-ok"), cfg).action)
    }

    @Test
    fun sameEventIdAndTalkerDoNotCollideAcrossAccountsAndLegacyEventGateScoped() {
        val storeA = InMemoryAgentStore()
        val storeB = InMemoryAgentStore()
        val eventA = ChatEvent(eventId = "same-evt", talker = "same-room@chatroom", sender = "u1", isGroup = true, text = "hi", loginWxid = "wxid_A")
        val eventB = eventA.copy(loginWxid = "wxid_B")

        assertEquals(false, EventGate.isDuplicate(storeA, eventA))
        storeA.setMetaIfAbsent(EventGate.dedupeKey(eventA), "1700000000000")
        assertTrue(EventGate.isDuplicate(storeA, eventA))
        assertFalse("不同账号同 talker/eventId 去重键不得碰撞", EventGate.isDuplicate(storeA, eventB))

        // 未绑定到 B 的旧库同样不得误判 B 为重复
        assertFalse(EventGate.isDuplicate(storeB, eventB))
    }

    @Test
    fun resendMediaRejectsBlankOwnerMismatchOwnerAndUnownedCachePath() {
        val mediaDir = temp.newFolder("media-iso")
        val cache = MediaCache(mediaDir)
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0x10, 0x20)
        val ownedByA = requireNotNull(cache.storeBytes(jpeg, owner = MediaOwner.scoped("wxid_A", "wxid_friend")))
        val unowned = requireNotNull(cache.storeBytes(jpeg, owner = null))
        val outside = temp.newFile("outside.jpg").apply { writeBytes(jpeg) }

        val cases = listOf(
            CachedMedia(ownedByA.path, "image", "image/jpeg", ownerWxid = ""),
            CachedMedia(ownedByA.path, "image", "image/jpeg", ownerWxid = "wxid_B"),
            CachedMedia(unowned.path, "image", "image/jpeg", ownerWxid = "wxid_A"),
            CachedMedia(outside.absolutePath, "image", "image/jpeg", ownerWxid = "wxid_A"),
        )
        for ((idx, cached) in cases.withIndex()) {
            val store = InMemoryAgentStore()
            val transport = ScriptedTransport().apply {
                responder = ScriptedTransport.Responder { _, _ ->
                    ScriptedTransport.openAiText("""{"type":"reply","text":"好","resend_last_media":true}""")
                }
            }
            val engine = AgentEngine(
                store, Clock { 1_700_000_000_000L }, transport,
                lastMediaProvider = { cached }, mediaCache = cache,
            )
            val reply = engine.handleEvent(
                ChatEvent(
                    eventId = "evt-$idx", talker = "wxid_friend", sender = "wxid_friend",
                    senderName = "朋友", text = "再发一遍刚才那张图", loginWxid = "wxid_A",
                ),
                settings(),
            )
            assertEquals("reply", reply.action)
            assertTrue("异常归属缓存媒体不得发送: case $idx", reply.media.isEmpty())
            if (idx < 2) {
                assertFalse("账号归属校验失败时不注入重发说明: case $idx", transport.requests.last().contains("重发媒体"))
            }
        }

        // 正例：同账号同会话正确携带
        val goodStore = InMemoryAgentStore()
        val goodTransport = ScriptedTransport().apply {
            responder = ScriptedTransport.Responder { _, _ ->
                ScriptedTransport.openAiText("""{"type":"reply","text":"好","resend_last_media":true}""")
            }
        }
        val goodEngine = AgentEngine(
            goodStore, Clock { 1_700_000_000_000L }, goodTransport,
            lastMediaProvider = { CachedMedia(ownedByA.path, "image", "image/jpeg", ownerWxid = "wxid_A") },
            mediaCache = cache,
        )
        val okReply = goodEngine.handleEvent(
            ChatEvent(
                eventId = "evt-ok", talker = "wxid_friend", sender = "wxid_friend",
                senderName = "朋友", text = "再发一遍刚才那张图", loginWxid = "wxid_A",
            ),
            settings(),
        )
        assertEquals(1, okReply.media.size)
        File(ownedByA.path).delete()
    }

    @Test
    fun groupPrivateRemarkDefenseStripsLeakOnInboundAndHistoryAndIsolatesAlias() {
        val store = InMemoryAgentStore()
        AccountPairing.confirmLegacyPairing(store, "wxid_A")
        store.upsertContacts(
            ContactsBatch(
                ownerWxid = "wxid_A",
                complete = true,
                offset = 0,
                contacts = listOf(DirectoryContact("wxid_alice", nickname = "公开昵称A", remark = "私密备注小宝")),
            ),
            syncedAt = 1_700_000_000_000L,
        )
        val transport = transportOk()
        val engine = AgentEngine(store, Clock { 1_700_000_000_000L }, transport)

        // 先在群聊中出现，且故意把私密备注混入 senderName 与 history
        val groupEvent = ChatEvent(
            eventId = "grp-leak-1",
            talker = "team@chatroom",
            sender = "wxid_alice",
            senderName = "私密备注小宝",
            isGroup = true,
            isAtMe = true,
            groupName = "工作群",
            text = "大家看下文档",
            createTime = 1_700_000_001_000L,
            loginWxid = "wxid_A",
            history = listOf(
                HistoryItem(
                    msgId = 11L, sender = "wxid_alice", senderName = "私密备注小宝",
                    isSelf = false, text = "上一句", createTime = 1_700_000_000_500L,
                )
            ),
        )
        assertEquals("reply", engine.handleEvent(groupEvent, settings()).action)
        val groupBody = transport.requests.last()
        assertFalse("群聊提示词与历史不得泄露私密备注", groupBody.contains("私密备注小宝"))
        assertTrue("泄露私密备注应退化为确定性群别名", groupBody.contains("成员"))
        val aliceAttitude = requireNotNull(store.getAttitude("wxid_alice"))
        assertEquals("群内首次出现不得写入私聊展示名", "", aliceAttitude.displayName)
        assertEquals("群内首次出现不得归属私聊账号", "", aliceAttitude.lastPrivateOwner)

        // 随后在私聊出现：正常绑定当前账号，且不会继承跨账号或无效别名
        val privEvent = ChatEvent(
            eventId = "priv-alice-1",
            talker = "wxid_alice",
            sender = "wxid_alice",
            senderName = "私密备注小宝",
            isGroup = false,
            text = "私聊说件事",
            createTime = 1_700_000_002_000L,
            loginWxid = "wxid_A",
        )
        assertEquals("reply", engine.handleEvent(privEvent, settings()).action)
        val privAttitude = requireNotNull(store.getAttitude("wxid_alice"))
        assertEquals("私密备注小宝", privAttitude.displayName)
        assertEquals("wxid_A", privAttitude.lastPrivateOwner)
        val privBody = transport.requests.last()
        assertTrue(privBody.contains("公开昵称A"))
    }
}
