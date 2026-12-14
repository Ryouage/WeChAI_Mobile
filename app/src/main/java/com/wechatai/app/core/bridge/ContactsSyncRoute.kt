package com.wechatai.app.core.bridge

import com.wechatai.app.core.model.ContactsBatch
import com.wechatai.app.core.model.DirectoryContact
import com.wechatai.app.core.model.StoredContactsBatch
import com.wechatai.app.core.util.Json
import org.json.JSONObject

internal class ContactsSyncRoute(
    private val authorize: (HttpRequest) -> HttpResponseData?,
    private val allowBatch: () -> Boolean,
    private val storeBatch: (ContactsBatch) -> StoredContactsBatch?,
) : HttpRouter {
    override fun preflight(request: HttpRequest): HttpResponseData? = authorize(request)

    override fun handle(request: HttpRequest): HttpResponseData {
        preflight(request)?.let { return it }
        if (!matches(request)) {
            return HttpResponseData(404, BridgeJson.errorResponse("not_found", "未知接口").toString())
        }
        val batch = Json.obj(request.body)?.let(::parseBatch)
            ?: return HttpResponseData(400, BridgeJson.errorResponse("bad_request", "invalid contacts batch").toString())
        if (!allowBatch()) {
            return HttpResponseData(429, BridgeJson.errorResponse("rate_limited", "通讯录批次过于频繁").toString())
        }
        val stored = storeBatch(batch)
            ?: return HttpResponseData(409, """{"ok":false,"error":"stale_generation"}""")
        val response = JSONObject()
            .put("ok", true)
            .put("accepted", batch.contacts.size)
            .put("total_stored", stored.totalStored)
        if (batch.offset == 0) response.put("generation", stored.generation)
        return HttpResponseData(200, response.toString())
    }

    private fun parseBatch(body: JSONObject): ContactsBatch? {
        if (body.opt("protocol") != 1) return null
        val owner = (body.opt("login_wxid") as? String)?.takeUnless { it.isBlank() } ?: return null
        if (body.has("plugin_version") && body.opt("plugin_version") !is String) return null
        val complete = body.opt("complete") as? Boolean ?: return null
        val offset = body.opt("offset") as? Int ?: return null
        val total = body.opt("total") as? Int ?: return null
        val generation = when (val value = body.opt("sync_generation")) {
            null -> null
            is Int -> value.toLong()
            is Long -> value
            else -> return null
        }
        val array = body.optJSONArray("contacts") ?: return null
        if (offset < 0 || total < offset || array.length() > MAX_BATCH || array.length() > total - offset) return null
        val contacts = linkedMapOf<String, DirectoryContact>()
        for (index in 0 until array.length()) {
            val contact = array.optJSONObject(index) ?: return null
            val wxid = (contact.opt("wxid") as? String)?.takeUnless { it.isBlank() } ?: return null
            val nickname = optionalName(contact, "nickname") ?: return null
            val remark = optionalName(contact, "remark") ?: return null
            val id = wxid.clip(128)
            contacts[id] = DirectoryContact(id, nickname.clip(256), remark.clip(256))
        }
        val manualId = body.opt("manual_id")
        if (manualId != null && (manualId !is String || manualId.length !in 1..64)) return null
        return ContactsBatch(owner.clip(128), complete, offset, contacts.values.toList(), generation,
            manualId as? String, total)
    }

    private fun optionalName(contact: JSONObject, key: String): String? =
        if (contact.has(key)) contact.opt(key) as? String else ""

    private fun String.clip(limit: Int): String {
        if (length <= limit) return this
        val end = if (this[limit - 1].isHighSurrogate() && this[limit].isLowSurrogate()) limit - 1 else limit
        return take(end)
    }

    companion object {
        const val PATH = "/v1/contacts"
        const val BATCHES_PER_MINUTE = 60
        private const val MAX_BATCH = 200

        fun matches(request: HttpRequest): Boolean = request.method == "POST" && request.path == PATH
    }
}
