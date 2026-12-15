package com.wechatai.app.core

import com.wechatai.app.core.memory.InMemoryAgentStore
import com.wechatai.app.core.memory.KvRetention
import com.wechatai.app.core.memory.MemoryPolicy
import com.wechatai.app.core.tools.MemorySaveTool
import com.wechatai.app.core.tools.NoteAddTool
import com.wechatai.app.core.tools.PersonaNoteTool
import com.wechatai.app.core.tools.ToolContext
import com.wechatai.app.core.tools.ToolRegistry
import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.config.ToolPermissions
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P2-4：`memory_save` 默认 off + 按会话（联系人/群）单独控制记忆写入。
 *
 * 覆盖：默认关闭、会话级三态覆盖、工具被拦、清空联系人时一并清理开关键。
 */
class MemoryPolicyTest {

    @Test
    fun memorySaveDefaultsToOff() {
        // 用户确认（2026-11-28）：全局默认 off，防记忆投毒；memory_search 仍 auto
        assertEquals(ToolPermissions.MODE_OFF, ToolPermissions().modeOf("memory_save"))
        assertEquals(ToolPermissions.MODE_AUTO, ToolPermissions().modeOf("memory_search"))
        assertFalse("默认不允许主动写记忆", ToolPermissions().isAllowed("memory_save"))
    }

    @Test
    fun inheritFollowsGlobal() {
        assertTrue(MemoryPolicy.writingAllowed(true, null))
        assertFalse(MemoryPolicy.writingAllowed(false, null))
        assertTrue("空串也视为跟随全局", MemoryPolicy.writingAllowed(true, "  "))
        assertEquals(MemoryPolicy.STATE_INHERIT, MemoryPolicy.stateOf(null))
        assertEquals(MemoryPolicy.STATE_INHERIT, MemoryPolicy.stateOf("weird-value"))
    }

    @Test
    fun perContactStateOverridesGlobal() {
        // 显式关闭：即使全局开了也不写
        assertFalse(MemoryPolicy.writingAllowed(true, "1"))
        // 显式开启：即使全局关了也写（用户明确为该会话放行）
        assertTrue(MemoryPolicy.writingAllowed(false, "0"))
        assertEquals(MemoryPolicy.STATE_OFF, MemoryPolicy.stateOf("1"))
        assertEquals(MemoryPolicy.STATE_ON, MemoryPolicy.stateOf("0"))
    }

    @Test
    fun stateValueRoundTrip() {
        assertNull("inherit 表示删除该键", MemoryPolicy.valueFor(MemoryPolicy.STATE_INHERIT))
        assertEquals("1", MemoryPolicy.valueFor(MemoryPolicy.STATE_OFF))
        assertEquals("0", MemoryPolicy.valueFor(MemoryPolicy.STATE_ON))
        assertEquals(MemoryPolicy.STATE_OFF, MemoryPolicy.stateOf(MemoryPolicy.valueFor(MemoryPolicy.STATE_OFF)))
        assertEquals(MemoryPolicy.STATE_ON, MemoryPolicy.stateOf(MemoryPolicy.valueFor(MemoryPolicy.STATE_ON)))
        assertEquals("memory_policy_wxid_x", MemoryPolicy.keyFor("wxid_x"))
    }

    @Test
    fun groupIsTreatedAsItsOwnConversation() {
        val group = "123@chatroom"
        assertEquals("memory_policy_123@chatroom", MemoryPolicy.keyFor(group))
        // 群与私聊互不影响
        assertFalse(MemoryPolicy.writingAllowed(true, "1"))
        assertEquals(
            "群单独设置不影响其它 talker 的键",
            MemoryPolicy.keyFor("wxid_friend"),
            MemoryPolicy.KEY_PREFIX + "wxid_friend",
        )
        assertTrue(MemoryPolicy.keyFor(group) != MemoryPolicy.keyFor("wxid_friend"))
    }

    @Test
    fun memorySaveToolIsBlockedWhenConversationDisabled() {
        val store = InMemoryAgentStore()
        val registry = ToolRegistry(store)
        val ctx = context(store, memoryWriteAllowed = false)
        val result = registry.execute(
            MemorySaveTool.NAME,
            JSONObject().put("text", "对方喜欢喝咖啡").put("kind", "preference").put("importance", 8),
            ToolPermissions().withMode(MemorySaveTool.NAME, ToolPermissions.MODE_AUTO),
            ctx,
        )
        assertFalse("会话关闭时工具应失败", result.ok)
        assertTrue("应提示可在联系人档案打开", result.output.contains("联系人档案"))
        assertTrue("不应写入任何记忆", store.memoriesFor("wxid_x", 10).isEmpty())
        // 审计仍应记录这次拒绝
        assertTrue(store.listToolAudit(10).isNotEmpty())
    }

    @Test
    fun memorySaveToolWorksWhenConversationEnabled() {
        val store = InMemoryAgentStore()
        val registry = ToolRegistry(store)
        val ctx = context(store, memoryWriteAllowed = true)
        val result = registry.execute(
            MemorySaveTool.NAME,
            JSONObject().put("text", "对方喜欢喝咖啡").put("kind", "preference").put("importance", 8),
            ToolPermissions().withMode(MemorySaveTool.NAME, ToolPermissions.MODE_AUTO),
            ctx,
        )
        assertTrue("允许时工具应成功", result.ok)
        assertEquals(1, store.memoriesFor("wxid_x", 10).size)
    }

    @Test
    fun globalOffStillBlocksEvenIfConversationEnabled() {
        val store = InMemoryAgentStore()
        val registry = ToolRegistry(store)
        val ctx = context(store, memoryWriteAllowed = true)
        // 全局 Tools 权限保持默认（off）→ ToolRegistry 授权层先拒
        val result = registry.execute(
            MemorySaveTool.NAME,
            JSONObject().put("text", "对方喜欢喝咖啡"),
            ToolPermissions(),
            ctx,
        )
        assertFalse(result.ok)
        assertTrue("应提示未授权", result.output.contains("未授权"))
        assertTrue(store.memoriesFor("wxid_x", 10).isEmpty())
    }

    @Test
    fun clearingContactRemovesMemoryPolicyKey() {
        val store = InMemoryAgentStore()
        store.setMeta(MemoryPolicy.keyFor("wxid_x"), "1")
        store.setMeta(MemoryPolicy.keyFor("wxid_other"), "1")
        assertTrue("清空前应有该键", KvRetention.contactKeys("wxid_x").contains(MemoryPolicy.keyFor("wxid_x")))
        store.clearContactData("wxid_x")
        assertNull("清空联系人必须一并删除记忆开关", store.meta(MemoryPolicy.keyFor("wxid_x")))
        assertEquals("其它联系人不受影响", "1", store.meta(MemoryPolicy.keyFor("wxid_other")))
    }

    @Test
    fun deleteMetaRemovesKeyEntirely() {
        val store = InMemoryAgentStore()
        store.setMeta("k", "v")
        store.deleteMeta("k")
        assertNull("deleteMeta 应真正删除键（而不是写空串）", store.meta("k"))
        assertFalse("inherit 语义依赖键不存在", MemoryPolicy.stateOf(store.meta("k")) == MemoryPolicy.STATE_OFF)
    }

    @Test
    fun memorySaveToolNormalizesSubjectForPrivateAndGroupChats() {
        val store = InMemoryAgentStore()
        val registry = ToolRegistry(store)
        val perms = ToolPermissions().withMode(MemorySaveTool.NAME, ToolPermissions.MODE_AUTO)

        val privateCtx = context(store, memoryWriteAllowed = true).copy(subjectName = "张三")
        val privateResult = registry.execute(
            MemorySaveTool.NAME,
            JSONObject().put("text", "对方喜欢喝黑咖啡").put("kind", "preference").put("importance", 8),
            perms,
            privateCtx,
        )
        assertTrue(privateResult.ok)
        assertEquals(
            "张三喜欢喝黑咖啡",
            store.memoriesFor("wxid_x", 10).single().text,
        )

        val groupCtx = ToolContext(
            requestId = "req-group",
            talker = "room_1@chatroom",
            contactId = "room_1@chatroom",
            isGroup = true,
            now = 1_700_000_000_000L,
            search = com.wechatai.app.core.config.SearchConfig(),
            transport = ScriptedTransport(),
            store = store,
            memoryWriteAllowed = true,
            subjectName = "李四",
        )
        assertTrue(
            registry.execute(
                MemorySaveTool.NAME,
                JSONObject().put("text", "对方周末去爬山"),
                perms,
                groupCtx,
            ).ok
        )
        assertTrue(
            registry.execute(
                MemorySaveTool.NAME,
                JSONObject().put("text", "王五每周五带团队打球"),
                perms,
                groupCtx,
            ).ok
        )
        val groupTexts = store.memoriesFor("room_1@chatroom", 10).map { it.text }.toSet()
        assertEquals(setOf("李四周末去爬山", "王五每周五带团队打球"), groupTexts)
    }

    @Test
    fun noteAddAndPersonaNoteNormalizeVaguePronounsWithoutForcingPrefixOnPlainNotes() {
        val store = InMemoryAgentStore()
        val registry = ToolRegistry(store)
        val perms = ToolPermissions()
            .withMode("note_add", ToolPermissions.MODE_AUTO)
            .withMode("persona_note", ToolPermissions.MODE_AUTO)
        val ctx = context(store, memoryWriteAllowed = true).copy(subjectName = "张三")

        assertTrue(registry.execute("note_add", JSONObject().put("text", "提醒对方明天带伞"), perms, ctx).ok)
        assertTrue(registry.execute("note_add", JSONObject().put("text", "周六去买咖啡豆"), perms, ctx).ok)
        assertTrue(registry.execute("persona_note", JSONObject().put("text", "TA最近说话更放松了"), perms, ctx).ok)
        assertTrue(registry.execute("persona_note", JSONObject().put("text", "自己有时回复太快了"), perms, ctx).ok)

        val stored = store.memoriesFor("wxid_x", 10).map { it.source to it.text }.toSet()
        assertEquals(
            setOf(
                "note" to "提醒张三明天带伞",
                "note" to "周六去买咖啡豆",
                "persona_note" to "张三最近说话更放松了",
                "persona_note" to "自己有时回复太快了",
            ),
            stored,
        )
    }

    private fun context(store: InMemoryAgentStore, memoryWriteAllowed: Boolean): ToolContext = ToolContext(
        requestId = "req-test",
        talker = "wxid_x",
        contactId = "wxid_x",
        isGroup = false,
        now = 1_700_000_000_000L,
        search = com.wechatai.app.core.config.SearchConfig(),
        transport = ScriptedTransport(),
        store = store,
        memoryWriteAllowed = memoryWriteAllowed,
    )
}
