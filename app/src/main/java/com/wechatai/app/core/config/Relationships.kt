package com.wechatai.app.core.config

import com.wechatai.app.core.model.ContactAttitude
import org.json.JSONObject

data class RelationScores(
    val affinity: Int = 15, val trust: Int = 20, val familiarity: Int = 5,
    val patience: Int = 50, val loyalty: Int = 0,
) {
    fun toJson() = JSONObject().put("affinity", affinity).put("trust", trust)
        .put("familiarity", familiarity).put("patience", patience).put("loyalty", loyalty)

    fun read(o: JSONObject?): RelationScores {
        fun score(key: String, fallback: Int) = (o?.optInt(key, fallback) ?: fallback).coerceIn(0, 100)
        return RelationScores(score("affinity", affinity), score("trust", trust),
            score("familiarity", familiarity), score("patience", patience), score("loyalty", loyalty))
    }

    fun applyTo(a: ContactAttitude, floor: Boolean = false): ContactAttitude {
        fun value(current: Double, percent: Int) = if (floor) maxOf(current, percent / 100.0) else percent / 100.0
        return a.copy(affinity = value(a.affinity, affinity), trust = value(a.trust, trust),
            familiarity = value(a.familiarity, familiarity), patience = value(a.patience, patience),
            loyalty = value(a.loyalty, loyalty))
    }
}

data class Relationships(
    val owner: String = "",
    val contact: String = "",
    val label: String = "重要的人",
    val binding: String = "",
    val protect: Boolean = true,
    val special: RelationScores = RelationScores(95, 95, 85, 95, 98),
    val minimum: RelationScores = RelationScores(70, 65, 80, 60, 90),
    val ordinary: RelationScores = RelationScores(),
) {
    fun matches(login: String?, id: String) =
        !id.endsWith("@chatroom") && binding.isNotBlank() &&
            owner.isNotBlank() && owner == login && contact.isNotBlank() && contact == id && contact != owner

    fun toJson() = JSONObject().put("owner", owner).put("contact", contact).put("label", label)
        .put("binding", binding).put("protect", protect).put("special", special.toJson())
        .put("minimum", minimum.toJson()).put("ordinary", ordinary.toJson())

    companion object {
        fun fromJson(o: JSONObject): Relationships {
            val defaults = Relationships()
            return Relationships(o.optString("owner"), o.optString("contact"),
                o.optString("label", defaults.label).take(24), o.optString("binding"),
                o.optBoolean("protect", true), defaults.special.read(o.optJSONObject("special")),
                defaults.minimum.read(o.optJSONObject("minimum")), defaults.ordinary.read(o.optJSONObject("ordinary")))
        }
    }

    // 普通档案保持独立。换绑后旧快照即使仍在数据库中，也不能用于新绑定。
    fun effective(base: ContactAttitude, login: String?): ContactAttitude {
        if (!matches(login, base.contactId)) return base
        val current = base.specialState.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching {
                val saved = JSONObject(raw)
                if (saved.optString("binding") != binding) return@runCatching null
                fun score(key: String) = saved.getDouble(key).also { require(it in 0.0..1.0) }
                base.copy(
                    affinity = score("affinity"), trust = score("trust"),
                    familiarity = score("familiarity"), patience = score("patience"),
                    loyalty = score("loyalty"), interactionCount = saved.getInt("count"),
                    stance = saved.optString("stance"), narrative = saved.optString("narrative"),
                )
            }.getOrNull()
        } ?: special.applyTo(base)
        return (if (protect) minimum.applyTo(current, floor = true) else current)
            .copy(specialLabel = label.ifBlank { "重要的人" })
    }

    fun persist(base: ContactAttitude, next: ContactAttitude): ContactAttitude {
        if (next.specialLabel.isBlank()) return next
        val snapshot = JSONObject().put("binding", binding).put("affinity", next.affinity)
            .put("trust", next.trust).put("patience", next.patience).put("loyalty", next.loyalty)
            .put("familiarity", next.familiarity).put("count", next.interactionCount)
            .put("stance", next.stance).put("narrative", next.narrative)
        return base.copy(specialState = snapshot.toString(), updatedAt = next.updatedAt)
    }
}
