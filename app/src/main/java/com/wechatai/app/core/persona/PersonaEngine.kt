package com.wechatai.app.core.persona

import com.wechatai.app.core.model.AttitudeDelta
import com.wechatai.app.core.model.ContactAttitude
import com.wechatai.app.core.model.PersonaEvolution
import com.wechatai.app.core.model.PersonaState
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
    const val MAX_NARRATIVE = 1500
    const val MAX_STYLE = 600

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
        val narrative = evo.selfNarrative.trim()
        val mergedNarrative = when {
            narrative.isEmpty() -> current.selfNarrative
            current.selfNarrative.isEmpty() -> narrative.take(MAX_NARRATIVE)
            else -> (current.selfNarrative + "\n" + narrative).takeLast(MAX_NARRATIVE)
        }
        val style = if (evo.style.isNotBlank() && evo.style.length <= MAX_STYLE) evo.style.trim() else current.style
        return current.copy(
            selfNarrative = mergedNarrative,
            traits = nextTraits,
            style = style,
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
        val famTarget = familiarityTarget(interactions)
        val familiarity = (current.familiarity + (famTarget - current.familiarity) * 0.35)
            .coerceIn(0.02, 0.98)
        return current.copy(
            affinity = (current.affinity + delta.affinity.coerceIn(-m, m)).coerceIn(0.02, 0.98),
            trust = (current.trust + delta.trust.coerceIn(-m, m)).coerceIn(0.02, 0.98),
            familiarity = familiarity,
            patience = (current.patience + delta.patience.coerceIn(-m, m)).coerceIn(0.02, 0.98),
            stance = delta.stance.trim().take(60).ifBlank { current.stance },
            narrative = delta.narrative.trim().take(800).ifBlank { current.narrative },
            interactionCount = interactions,
            updatedAt = now,
        )
    }

    fun familiarityTarget(interactions: Int): Double = (0.2 + 0.03 * interactions.coerceAtMost(25)).coerceIn(0.2, 0.95)

    fun initialAttitude(contactId: String, displayName: String, now: Long): ContactAttitude =
        ContactAttitude(contactId = contactId, displayName = displayName, updatedAt = now)

    /** 把模型返回的 JSON 解析为有界增量对象；无法解析时返回 null */
    fun parseEvolution(obj: org.json.JSONObject): PersonaEvolution? {
        return try {
            val deltas = LinkedHashMap<String, Double>()
            val d = obj.optJSONObject("traits_delta")
            if (d != null) {
                val keys = d.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (com.wechatai.app.core.model.TraitVector.TRAIT_LABELS.containsKey(k)) {
                        deltas[k] = Json.clampDouble(d.optDouble(k, 0.0), -1.0, 1.0)
                    }
                }
            }
            PersonaEvolution(
                selfNarrative = obj.optString("self_narrative", ""),
                traitDeltas = deltas,
                style = obj.optString("style", ""),
                reason = obj.optString("reason", ""),
            )
        } catch (e: Exception) {
            null
        }
    }

    fun parseAttitudeDelta(obj: org.json.JSONObject): AttitudeDelta? {
        return try {
            AttitudeDelta(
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