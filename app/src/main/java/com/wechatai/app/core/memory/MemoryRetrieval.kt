package com.wechatai.app.core.memory

import com.wechatai.app.core.model.MemoryItem
import kotlin.math.exp
import kotlin.math.ln

/** 记忆检索打分：关键词相关 + 时间衰减 + 重要性 + 关系相关 */
object MemoryRetrieval {

    private val asciiWord = Regex("[a-zA-Z0-9_]+")
    private val cjk = Regex("[\\u4e00-\\u9fff]")
    private val NON_MERGEABLE_SOURCES = setOf("note", "persona_note")
    private val NEGATION_MARKERS = listOf("不再", "从不", "不会", "不能", "不是", "没有", "讨厌", "戒掉", "不喜欢", "不爱", "未", "别", "不")

    /** 粗粒度分词：ASCII 单词 + 中文单字/二元组 */
    fun tokenize(text: String): Set<String> {
        val out = HashSet<String>()
        val lower = text.lowercase()
        asciiWord.findAll(lower).forEach { out.add(it.value) }
        val chars = ArrayList<String>()
        cjk.findAll(text).forEach { chars.add(it.value) }
        for (c in chars) out.add(c)
        for (i in 0 until chars.size - 1) out.add(chars[i] + chars[i + 1])
        return out
    }

    fun similarity(a: String, b: String): Double {
        val ta = tokenize(a)
        val tb = tokenize(b)
        if (ta.isEmpty() || tb.isEmpty()) return 0.0
        val inter = ta.count { tb.contains(it) }
        val union = ta.size + tb.size - inter
        return if (union <= 0) 0.0 else inter.toDouble() / union
    }

    fun keywordScore(memoryText: String, queryTokens: Set<String>): Double {
        if (queryTokens.isEmpty()) return 0.0
        val mt = tokenize(memoryText)
        if (mt.isEmpty()) return 0.0
        val inter = queryTokens.count { mt.contains(it) }
        return (inter.toDouble() / queryTokens.size).coerceIn(0.0, 1.0)
    }

    fun recencyScore(createdAt: Long, now: Long, halfLifeDays: Double = 30.0): Double {
        if (createdAt <= 0) return 0.0
        val days = ((now - createdAt).coerceAtLeast(0L)) / 86_400_000.0
        return exp(-days * ln(2.0) / halfLifeDays)
    }

    fun score(memory: MemoryItem, queryTokens: Set<String>, contactId: String?, now: Long): Double {
        val kw = keywordScore(memory.text + " " + memory.tags.joinToString(" "), queryTokens)
        val rec = recencyScore(memory.createdAt, now)
        val imp = (memory.importance.coerceIn(1, 10)) / 10.0
        val rel = if (contactId != null && memory.contactId == contactId) 1.0 else if (memory.contactId == null) 0.5 else 0.0
        return 0.45 * kw + 0.25 * rec + 0.20 * imp + 0.10 * rel
    }

    fun retrieve(
        store: AgentStore,
        contactId: String?,
        query: String,
        topK: Int,
        now: Long,
    ): List<MemoryItem> {
        val safeTopK = topK.coerceAtLeast(0)
        if (safeTopK == 0) return emptyList()
        val candidates = store.memoriesFor(contactId, 500)
        if (candidates.isEmpty()) return emptyList()
        val qTokens = tokenize(query)
        val scored = candidates
            .map { it to score(it, qTokens, contactId, now) }
            .sortedByDescending { it.second }
            .take(safeTopK)
        val picked = scored.map { it.first }
        if (picked.isNotEmpty()) store.touchMemories(picked.map { it.id }, now)
        return picked
    }

    private fun hasNegation(text: String): Boolean = NEGATION_MARKERS.any { text.contains(it) }

    fun dedupe(
        existing: List<MemoryItem>,
        incoming: MemoryItem,
        allowLegacyVagueUpgrade: Boolean = (incoming.contactId != null && !incoming.contactId.endsWith("@chatroom")),
    ): MemoryItem? {
        if (incoming.source in NON_MERGEABLE_SOURCES) return null
        val incomingSubject = MemorySubject.subjectKey(incoming)
        val incomingVague = MemorySubject.hasVagueSubject(incoming.text)
        val incomingNeg = hasNegation(incoming.text)
        for (e in existing) {
            if (e.contactId != incoming.contactId) continue
            if (e.kind != incoming.kind) continue
            if (e.source in NON_MERGEABLE_SOURCES) continue
            val existingSubject = MemorySubject.subjectKey(e)
            if (existingSubject != null && incomingSubject != null && existingSubject != incomingSubject) continue
            if (existingSubject == null && incomingSubject != null && !allowLegacyVagueUpgrade) continue
            if (hasNegation(e.text) != incomingNeg) continue
            if (similarity(e.text, incoming.text) >= 0.62) {
                val existingVague = MemorySubject.hasVagueSubject(e.text)
                val upgradeVague = existingVague && !incomingVague && (allowLegacyVagueUpgrade || (existingSubject != null && existingSubject == incomingSubject))
                val preferIncoming = when {
                    incomingVague && !existingVague -> false
                    upgradeVague -> true
                    else -> incoming.text.length > e.text.length
                }
                val mergedTags = (e.tags + incoming.tags).distinct().take(8)
                return e.copy(
                    importance = maxOf(e.importance, incoming.importance),
                    text = if (preferIncoming) incoming.text else e.text,
                    tags = mergedTags,
                    confidence = maxOf(e.confidence, incoming.confidence),
                )
            }
        }
        return null
    }
}
