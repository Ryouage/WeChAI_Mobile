package com.wechatai.app.core

import com.wechatai.app.ContactsSync
import com.wechatai.app.core.agent.AgentEngine
import com.wechatai.app.core.agent.Clock
import com.wechatai.app.core.agent.PromptBuilder
import com.wechatai.app.core.agent.PromptContext
import com.wechatai.app.core.config.AgentConfig
import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.bridge.AccountPairing
import com.wechatai.app.core.memory.ContactBio
import com.wechatai.app.core.memory.InMemoryAgentStore
import com.wechatai.app.core.memory.KvRetention
import com.wechatai.app.core.model.ChatEvent
import com.wechatai.app.core.model.ContactAttitude
import com.wechatai.app.core.model.ContactSummary
import com.wechatai.app.core.model.ContactsBatch
import com.wechatai.app.core.model.DirectoryContact
import com.wechatai.app.core.model.PersonaState
import com.wechatai.app.core.model.mergeContacts
import com.wechatai.app.core.persona.PersonaEngine
import com.wechatai.app.data.DbSchema
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.sql.DriverManager

class ContactBioTest {

    @Test
    fun deletingBioRevokesSharingAndRecreationStartsPrivate() {
        val store = InMemoryAgentStore()
        val id = "friend"
        val room = "team@chatroom"
        ContactBio.save(store, room, "群规")
        for (vis in listOf(ContactBio.VIS_ALL_GROUPS, ContactBio.VIS_SELECTED_GROUPS)) {
            ContactBio.save(store, id, "原简介")
            ContactBio.saveVisibility(store, id, vis, listOf(room))
            ContactBio.save(store, id, "修订")
            assertEquals("修订", ContactBio.readForContext(store, id, room, true))
            ContactBio.save(store, id, "  ")
            assertEquals(ContactBio.VIS_PRIVATE, ContactBio.readVisibility(store, id))
            assertTrue(ContactBio.readAllowedGroups(store, id).isEmpty())
            assertEquals(ContactBio.VIS_PRIVATE, ContactBio.saveVisibility(store, id, vis, listOf(room)))
            store.setMeta(ContactBio.visibilityKeyFor(id), vis)
            store.setMeta(ContactBio.groupsKeyFor(id), room)
            ContactBio.save(store, id, "新简介")
            assertEquals("", ContactBio.readForContext(store, id, room, true))
            assertEquals("新简介", ContactBio.readForContext(store, id, id, false))
            assertEquals("群规", ContactBio.read(store, room))
        }
    }

    @Test
    fun ordinaryFriendWithoutBioCannotClaimOwnerEvenWithOwnerPersona() {
        for (budget in listOf(600, 8000)) {
            for (relation in listOf(null, PersonaEngine.initialAttitude("friend", "小李", 100L))) {
                val prompt = PromptBuilder.buildSystem(
                    config = AgentConfig(maxPromptChars = budget),
                    agentName = "小满",
                    persona = PersonaState(initialPrompt = "叫对方主人"),
                    attitude = relation, summary = null, memories = emptyList(),
                    toolDocs = "", now = 1700000000000L,
                    ctx = PromptContext(contactName = "小李", isGroup = false),
                    maxToolRounds = 2,
                )
                assertTrue(prompt.contains("普通联系人"))
                assertTrue(prompt.contains("禁叫主人") || prompt.contains("不要称呼对方为「主人」"))
                assertFalse(prompt.contains("contact_bio"))
            }
        }
    }


    @Test
    fun normalizeAndSaveHandlesTrimMultilineCapAndBlankDeletion() {
        val store = InMemoryAgentStore()
        assertEquals("", ContactBio.save(store, "", "ignored"))
        assertEquals("", ContactBio.read(store, ""))

        val multiline = "  第一行背景\n第二行偏好  "
        val saved = ContactBio.save(store, "wxid_a", multiline)
        assertEquals("第一行背景\n第二行偏好", saved)
        assertEquals(saved, ContactBio.read(store, "wxid_a"))

        val oversized = "字".repeat(ContactBio.MAX_CHARS + 50)
        val capped = ContactBio.save(store, "wxid_a", oversized)
        assertEquals(ContactBio.MAX_CHARS, capped.length)
        assertEquals(capped, ContactBio.read(store, "wxid_a"))

        assertEquals("", ContactBio.save(store, "wxid_a", "   \n  "))
        assertNull(store.meta(ContactBio.keyFor("wxid_a")))
        assertEquals("", ContactBio.read(store, "wxid_a"))
    }

    @Test
    fun clearContactDataPreservesBioWhileClearAllRemovesIt() {
        val store = InMemoryAgentStore()
        val sync = ContactsSync(store, store::clearAll, {})
        val id = "wxid_friend"

        ContactBio.save(store, id, "老同学，住杭州")
        store.saveAttitude(PersonaEngine.initialAttitude(id, "张三", 100L))
        store.upsertSummary(ContactSummary(id, "张三", "聊过工作"))
        store.setMeta(KvRetention.MUTE_PREFIX + id, "1")
        sync.storeBatch(ContactsBatch("owner", complete = true, offset = 0, contacts = listOf(DirectoryContact(id, "张三", ownerWxid = "owner"))))
        assertEquals("老同学，住杭州", ContactBio.read(store, id))

        sync.clearContactData(id)
        assertNull(store.getAttitude(id))
        assertNull(store.getSummary(id))
        assertNull(store.meta(KvRetention.MUTE_PREFIX + id))
        assertTrue(store.listContacts().isEmpty())
        assertEquals("老同学，住杭州", ContactBio.read(store, id))

        // 通讯录再次同步也不得覆盖手写简介
        sync.storeBatch(ContactsBatch("owner", complete = true, offset = 0, contacts = listOf(DirectoryContact(id, "张三改名", ownerWxid = "owner"))))
        assertEquals("老同学，住杭州", ContactBio.read(store, id))

        sync.clearAll()
        assertEquals("", ContactBio.read(store, id))
    }

    @Test
    fun mergeContactsAttachesBiosAndRetainsBioOnlyEntriesWithoutBindEligibility() {
        val attitudes = listOf(
            PersonaEngine.initialAttitude("wxid_att", "聊过的好友", 10L),
            PersonaEngine.initialAttitude("room_1@chatroom", "项目群", 20L),
        )
        val directory = listOf(
            DirectoryContact("wxid_att", "聊过的好友", ownerWxid = "me"),
            DirectoryContact("wxid_dir", "通讯录好友", ownerWxid = "me"),
        )
        val bios = mapOf(
            "wxid_att" to "  咖啡重度爱好者  ",
            "wxid_dir" to "还没聊过的新同事",
            "room_1@chatroom" to "只讨论前端需求",
            "wxid_cleared" to "清空档案后仍保留的手写简介",
            "wxid_blank" to "   ",
        )

        val entries = mergeContacts(attitudes, directory, setOf("wxid_cleared"), bios)
        val byId = entries.associateBy { it.contactId }

        assertEquals("咖啡重度爱好者", byId.getValue("wxid_att").userBio)
        assertEquals("还没聊过的新同事", byId.getValue("wxid_dir").userBio)
        assertNull(byId.getValue("wxid_dir").attitude)
        assertEquals("只讨论前端需求", byId.getValue("room_1@chatroom").userBio)

        val clearedOnly = byId.getValue("wxid_cleared")
        assertEquals("清空档案后仍保留的手写简介", clearedOnly.userBio)
        assertTrue(clearedOnly.memoryDisabled)
        assertNull(clearedOnly.attitude)
        assertNull(clearedOnly.directory)
        assertFalse(clearedOnly.canBindRelationship("me"))
        assertFalse(byId.containsKey("wxid_blank"))
    }

    @Test
    fun sqliteContactBiosQueryUsesExactGlobPrefix() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.createStatement().use { st -> DbSchema.CREATE_ALL.forEach { st.execute(it) } }
            conn.createStatement().use { st ->
                st.execute(
                    "INSERT INTO kv VALUES " +
                        "('contact_bio_wxid_a','  个人简介  ')," +
                        "('contact_bio_room@chatroom','群简介')," +
                        "('contact_bio_empty','   ')," +
                        "('contactXbio_bad','不应匹配')," +
                        "('memory_policy_wxid_a','1')"
                )
            }
            val bios = conn.createStatement().use { st ->
                st.executeQuery(DbSchema.CONTACT_BIOS).use { rs ->
                    buildMap {
                        while (rs.next()) {
                            val id = rs.getString(1).removePrefix(ContactBio.KEY_PREFIX)
                            val bio = ContactBio.normalize(rs.getString(2))
                            if (id.isNotBlank() && bio.isNotEmpty()) put(id, bio)
                        }
                    }
                }
            }
            assertEquals(
                mapOf("wxid_a" to "个人简介", "room@chatroom" to "群简介"),
                bios,
            )
        }
    }

    @Test
    fun promptBuilderInjectsPrivateAndGroupBiosInParallelAndStaysUnchangedWhenBlank() {
        val attitude = ContactAttitude(
            contactId = "wxid_a",
            displayName = "小明",
            affinity = 0.65,
            trust = 0.70,
            familiarity = 0.50,
            patience = 0.80,
            loyalty = 0.40,
            stance = "友好互助",
            narrative = "经常一起讨论摄影器材",
        )
        val summary = ContactSummary("wxid_a", "小明", "近期在挑新镜头")

        val baseline = PromptBuilder.buildSystem(
            config = AgentConfig(agentName = "小满"),
            agentName = "小满",
            persona = PersonaState(),
            attitude = attitude,
            summary = summary,
            memories = emptyList(),
            toolDocs = "（无可用工具）",
            now = 1_700_000_000_000L,
            ctx = PromptContext(contactName = "小明", isGroup = false),
            maxToolRounds = 2,
        )
        val withBlankBio = PromptBuilder.buildSystem(
            config = AgentConfig(agentName = "小满"),
            agentName = "小满",
            persona = PersonaState(),
            attitude = attitude,
            summary = summary,
            memories = emptyList(),
            toolDocs = "（无可用工具）",
            now = 1_700_000_000_000L,
            ctx = PromptContext(contactName = "小明", isGroup = false, contactBio = "  \n ", groupBio = "   "),
            maxToolRounds = 2,
        )
        assertEquals(baseline, withBlankBio)

        val privateWithBio = PromptBuilder.buildSystem(
            config = AgentConfig(agentName = "小满"),
            agentName = "小满",
            persona = PersonaState(),
            attitude = attitude,
            summary = summary,
            memories = emptyList(),
            toolDocs = "（无可用工具）",
            now = 1_700_000_000_000L,
            ctx = PromptContext(contactName = "小明", isGroup = false, contactBio = "大学室友，不吃香菜"),
            maxToolRounds = 2,
        )
        assertTrue(privateWithBio.contains("大学室友，不吃香菜"))
        assertTrue(privateWithBio.contains("并行参考"))
        assertTrue(privateWithBio.contains("友好互助"))
        assertTrue(privateWithBio.contains("经常一起讨论摄影器材"))
        assertTrue(privateWithBio.contains("近期在挑新镜头"))

        val groupWithBios = PromptBuilder.buildSystem(
            config = AgentConfig(agentName = "小满"),
            agentName = "小满",
            persona = PersonaState(),
            attitude = attitude.forGroup(),
            summary = ContactSummary("room@chatroom", "摄影群", "每周约拍"),
            memories = emptyList(),
            toolDocs = "（无可用工具）",
            now = 1_700_000_000_000L,
            ctx = PromptContext(
                contactName = "小明",
                isGroup = true,
                groupName = "摄影群",
                contactBio = "大学室友，不吃香菜",
                groupBio = "周末外拍群，禁止发广告",
            ),
            maxToolRounds = 2,
        )
        assertTrue(groupWithBios.contains("周末外拍群，禁止发广告"))
        assertTrue(groupWithBios.contains("大学室友，不吃香菜"))
        assertTrue(groupWithBios.contains("不要主动泄露私密背景"))
        assertFalse(groupWithBios.contains("经常一起讨论摄影器材"))

        val tight = PromptBuilder.buildSystem(
            config = AgentConfig(agentName = "小满", maxPromptChars = 700),
            agentName = "小满",
            persona = PersonaState(),
            attitude = attitude,
            summary = summary,
            memories = emptyList(),
            toolDocs = "（无可用工具）",
            now = 1_700_000_000_000L,
            ctx = PromptContext(contactName = "小明", isGroup = false, contactBio = "字".repeat(800)),
            maxToolRounds = 2,
        )
        assertTrue(tight.length <= 700)
        assertTrue(tight.contains("只输出 JSON"))
    }

    @Test
    fun agentEngineInjectsBioForPreChatFriendSharesAcrossGroupsWhenVisibleAndBlocksInvalidSenders() {
        val store = InMemoryAgentStore()
        val transport = ScriptedTransport().apply {
            responder = ScriptedTransport.Responder { _, _ ->
                ScriptedTransport.openAiText("""{"type":"reply","text":"好呀"}""")
            }
        }
        var time = 1_700_000_000_000L
        val engine = AgentEngine(store, Clock { time }, transport)
        val cfg = AppSettings(
            provider = ProviderConfig(
                type = ProviderConfig.TYPE_OPENAI,
                baseUrl = "https://test.local/v1",
                apiKey = "k",
                model = "m",
            )
        )

        // 尚未聊过天的通讯录好友预设简介，不会提前产生 attitudes 记录
        AccountPairing.confirmLegacyPairing(store, "self")
        store.upsertContacts(ContactsBatch("self", complete = true, offset = 0, contacts = listOf(DirectoryContact("wxid_alice", "Alice", ownerWxid = "self"))), time)
        ContactBio.save(store, "wxid_alice", "产品经理，偏爱简洁回答")
        ContactBio.save(store, "room_a@chatroom", "产品需求评审群")
        assertNull(store.getAttitude("wxid_alice"))

        // 首次私聊触发时，立即注入个人简介
        time += 1000
        val privEvent = ChatEvent("e1", talker = "wxid_alice", sender = "wxid_alice", senderName = "Alice", loginWxid = "self", createTime = time, text = "在吗")
        assertEquals("reply", engine.handleEvent(privEvent, cfg).action)
        val privPrompt = transport.requests.last()
        assertTrue(privPrompt.contains("产品经理，偏爱简洁回答"))
        assertNotNull(store.getAttitude("wxid_alice"))

        // #08 默认可见性为 private：群聊不泄露个人简介
        time += 1000
        val groupEventDefault = ChatEvent("e2-priv", talker = "room_a@chatroom", sender = "wxid_alice", senderName = "Alice", isGroup = true, isAtMe = true, loginWxid = "self", createTime = time, text = "先看看")
        assertEquals("reply", engine.handleEvent(groupEventDefault, cfg).action)
        val defaultGroupPrompt = transport.requests.last()
        assertTrue(defaultGroupPrompt.contains("产品需求评审群"))
        assertFalse("默认仅私聊可见时，群聊不得注入个人简介", defaultGroupPrompt.contains("产品经理，偏爱简洁回答"))

        // 开启指定群授权后，授权群可见而未授权群仍不可见
        ContactBio.saveVisibility(store, "wxid_alice", ContactBio.VIS_SELECTED_GROUPS, listOf("room_a@chatroom"))
        time += 1000
        val groupEvent = ChatEvent("e2", talker = "room_a@chatroom", sender = "wxid_alice", senderName = "Alice", isGroup = true, isAtMe = true, loginWxid = "self", createTime = time, text = "看下这个需求")
        assertEquals("reply", engine.handleEvent(groupEvent, cfg).action)
        val groupPrompt = transport.requests.last()
        assertTrue(groupPrompt.contains("产品需求评审群"))
        assertTrue(groupPrompt.contains("产品经理，偏爱简洁回答"))
        assertTrue(groupPrompt.contains("不要主动泄露私密背景"))

        val debugPrompt = engine.buildDebugPrompt(groupEvent, cfg)
        assertTrue(debugPrompt.contains("产品需求评审群"))
        assertTrue(debugPrompt.contains("产品经理，偏爱简洁回答"))

        time += 1000
        val otherGroup = ChatEvent("e3-unauth", talker = "room_other@chatroom", sender = "wxid_alice", senderName = "Alice", isGroup = true, isAtMe = true, loginWxid = "self", createTime = time, text = "另一个群")
        assertEquals("reply", engine.handleEvent(otherGroup, cfg).action)
        assertFalse("未授权群不得注入个人简介", transport.requests.last().contains("产品经理，偏爱简洁回答"))

        // 无效发言者（空/群ID/本人/"null"）只带群简介，绝不带任何个人简介
        ContactBio.save(store, "self", "本人保密简介")
        ContactBio.saveVisibility(store, "self", ContactBio.VIS_ALL_GROUPS)
        ContactBio.save(store, "null", "异常ID简介")
        ContactBio.saveVisibility(store, "null", ContactBio.VIS_ALL_GROUPS)
        for ((idx, invalid) in listOf("", "room_a@chatroom", "self", "null").withIndex()) {
            time += 1000
            val bad = ChatEvent("bad-$idx", talker = "room_a@chatroom", sender = invalid, senderName = "匿名", isGroup = true, isAtMe = true, loginWxid = "self", createTime = time, text = "你好")
            assertEquals("reply", engine.handleEvent(bad, cfg).action)
            val p = transport.requests.last()
            assertTrue(p.contains("产品需求评审群"))
            assertFalse(p.contains("本人保密简介"))
            assertFalse(p.contains("异常ID简介"))
            assertFalse(p.contains("本次发言者简介"))
        }
    }

    @Test
    fun consolidationUpdatesAiImpressionIndependentlyWithoutTouchingOrReadingUserBio() {
        val store = InMemoryAgentStore()
        val transport = ScriptedTransport().apply {
            responder = ScriptedTransport.Responder { _, body ->
                ScriptedTransport.openAiText(
                    when {
                        "独立评估本群" in body -> """{"members":[{"index":0,"affinity_delta":0.05,"trust_delta":0.05}]}"""
                        "关系状态分析器" in body -> """{"affinity_delta":0.05,"stance":"幽默合拍","narrative":"经常互怼但很靠谱","reason":"聊天投缘"}"""
                        "长期记忆提取器" in body -> """{"memories":[{"kind":"fact","text":"对方喜欢黑咖啡","importance":6}]}"""
                        "微信聊天记忆管理器" in body -> """{"summary":"聊了日常与咖啡","topics":["咖啡"]}"""
                        else -> """{"type":"reply","text":"收到"}"""
                    }
                )
            }
        }
        var time = 1_700_000_000_000L
        val engine = AgentEngine(store, Clock { time }, transport)
        val cfg = AppSettings(
            provider = ProviderConfig(
                type = ProviderConfig.TYPE_OPENAI,
                baseUrl = "https://test.local/v1",
                apiKey = "k",
                model = "m",
            )
        )

        val privateBio = "USER_SECRET_BIO_PRIVATE_MARKER"
        val groupBio = "USER_SECRET_BIO_GROUP_MARKER"
        ContactBio.save(store, "wxid_bob", privateBio)
        ContactBio.save(store, "room_b@chatroom", groupBio)

        for (i in 1..2) {
            time += 10_000
            assertEquals(
                "reply",
                engine.handleEvent(
                    ChatEvent("p$i", talker = "wxid_bob", sender = "wxid_bob", senderName = "Bob", loginWxid = "self", createTime = time, text = "喝杯黑咖啡$i"),
                    cfg,
                ).action,
            )
        }
        val consolidateStart = transport.requests.size
        val privReport = engine.consolidator.consolidate("wxid_bob", "Bob", cfg, reflectAfter = false)
        assertTrue(privReport.summarized)
        assertTrue(privReport.attitudeUpdated)
        // 巩固请求的提示词不得包含用户简介；用户简介原样保留，AI 印象独立更新
        assertFalse(transport.requests.drop(consolidateStart).any { privateBio in it })
        assertEquals(privateBio, ContactBio.read(store, "wxid_bob"))
        assertEquals("幽默合拍", store.getAttitude("wxid_bob")?.stance)
        assertEquals("经常互怼但很靠谱", store.getAttitude("wxid_bob")?.narrative)
        assertEquals("聊了日常与咖啡", store.getSummary("wxid_bob")?.summary)

        // 群聊巩固同样不读取、不覆盖个人简介或群简介
        for (i in 1..2) {
            time += 10_000
            assertEquals(
                "reply",
                engine.handleEvent(
                    ChatEvent("g$i", talker = "room_b@chatroom", sender = "wxid_bob", senderName = "Bob", isGroup = true, isAtMe = true, loginWxid = "self", createTime = time, text = "群里讨论$i"),
                    cfg,
                ).action,
            )
        }
        val groupConsolidateStart = transport.requests.size
        val groupReport = engine.consolidator.consolidate("room_b@chatroom", "讨论群", cfg, reflectAfter = false)
        assertTrue(groupReport.summarized)
        assertTrue(groupReport.attitudeUpdated)
        assertFalse(transport.requests.drop(groupConsolidateStart).any { privateBio in it || groupBio in it })
        assertEquals(privateBio, ContactBio.read(store, "wxid_bob"))
        assertEquals(groupBio, ContactBio.read(store, "room_b@chatroom"))
    }
}
