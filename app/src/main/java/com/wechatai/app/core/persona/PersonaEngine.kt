package com.wechatai.app.core.persona

import com.wechatai.app.core.config.RelationScores
import com.wechatai.app.core.model.AttitudeDelta
import com.wechatai.app.core.model.ContactAttitude
import com.wechatai.app.core.model.PersonaEvolution
import com.wechatai.app.core.model.PersonaState
import com.wechatai.app.core.model.TraitVector
import com.wechatai.app.core.util.Json

/**
 * 人格/态度演化的"有界"应用器。
 *
 * 设计原则：
 * - 模型只提出增量，代码负责边界：单次性格变化 ≤ 0.05*rate，单次态度变化 ≤ 0.08*rate。
 * - values / boundaries 是安全锚点，永不被模型改写。
 * - 证据不足（互动太少/本次抽取失败）时不演化，避免噪声人格。
 * - familiarity 由互动次数决定，模型只能微调。
 */
object PersonaEngine {
    const val MAX_TRAIT_DELTA = 0.05
    const val MAX_ATTITUDE_DELTA = 0.08
    const val MIN_EVIDENCE = 3
    const val MIN_ATTITUDE_EVIDENCE = 2

    fun applyEvolution(
        current: PersonaState,
        evo: PersonaEvolution,
        now: Long,
        rate: Double = 1.0,
        evidence: Int = MIN_EVIDENCE,
    ): PersonaState {
        if (evidence < MIN_EVIDENCE) return current
        val maxDelta = MAX_TRAIT_DELTA * rate.coerceIn(0.0, 2.0)
        val nextTraits = current.traits.withDelta(evo.traitDeltas, maxDelta)
        return current.copy(
            traits = nextTraits,
            version = current.version + 1,
            updatedAt = now,
        )
    }

    fun applyAttitudeDelta(
        current: ContactAttitude,
        delta: AttitudeDelta,
        now: Long,
        evidence: Int = MIN_ATTITUDE_EVIDENCE,
        rate: Double = 1.0,
    ): ContactAttitude {
        if (evidence < MIN_ATTITUDE_EVIDENCE) return current
        val m = MAX_ATTITUDE_DELTA * rate.coerceIn(0.0, 2.0)
        val interactions = current.interactionCount + 1
        val famTarget = maxOf(current.familiarity, familiarityTarget(interactions))
        val familiarity = (current.familiarity + (famTarget - current.familiarity) * 0.35)
            .coerceIn(0.0, 1.0)
        return current.copy(
            loyalty = (current.loyalty + delta.loyalty.coerceIn(-m, m)).coerceIn(0.0, 1.0),
            affinity = (current.affinity + delta.affinity.coerceIn(-m, m)).coerceIn(0.0, 1.0),
            trust = (current.trust + delta.trust.coerceIn(-m, m)).coerceIn(0.0, 1.0),
            familiarity = familiarity,
            patience = (current.patience + delta.patience.coerceIn(-m, m)).coerceIn(0.0, 1.0),
            stance = delta.stance.trim().take(60).ifBlank { current.stance },
            narrative = delta.narrative.trim().take(800).ifBlank { current.narrative },
            interactionCount = interactions,
            updatedAt = now,
        )
    }

    fun familiarityTarget(interactions: Int): Double = (0.2 + 0.03 * interactions.coerceAtMost(25)).coerceIn(0.2, 0.95)

    fun initialAttitude(contactId: String, displayName: String, now: Long, scores: RelationScores = RelationScores()): ContactAttitude =
        scores.applyTo(ContactAttitude(contactId = contactId, displayName = displayName, updatedAt = now))

    /** 把模型返回的 JSON 解析为有界增量对象；无法解析时返回 null */
    fun parseEvolution(obj: org.json.JSONObject): PersonaEvolution? {
        val proposed = obj.optJSONObject("traits_delta") ?: return null
        val deltas = buildMap {
            for (key in TraitVector.TRAIT_LABELS.keys) {
                val value = (proposed.opt(key) as? Number)?.toDouble() ?: continue
                if (value.isFinite()) put(key, value.coerceIn(-1.0, 1.0))
            }
        }
        return if (deltas.isEmpty()) null else PersonaEvolution(deltas)
    }

    fun parseAttitudeDelta(obj: org.json.JSONObject): AttitudeDelta? {
        return try {
            AttitudeDelta(
                loyalty = Json.clampDouble(obj.optDouble("loyalty_delta", 0.0), -1.0, 1.0),
                affinity = Json.clampDouble(obj.optDouble("affinity_delta", 0.0), -1.0, 1.0),
                trust = Json.clampDouble(obj.optDouble("trust_delta", 0.0), -1.0, 1.0),
                patience = Json.clampDouble(obj.optDouble("patience_delta", 0.0), -1.0, 1.0),
                stance = obj.optString("stance", ""),
                narrative = obj.optString("narrative", ""),
                reason = obj.optString("reason", ""),
            )
        } catch (e: Exception) {
            null
        }
    }
}
