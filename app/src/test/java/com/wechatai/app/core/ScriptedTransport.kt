package com.wechatai.app.core

import com.wechatai.app.core.llm.HttpResponse
import com.wechatai.app.core.llm.LlmTransport

/** 测试用传输层：按请求内容返回预设响应，并记录请求 */
class ScriptedTransport : LlmTransport {
    fun interface Responder {
        fun respond(url: String, body: String): HttpResponse
    }

    var responder: Responder = Responder { _, _ -> HttpResponse(200, "{}") }
    val requests = ArrayList<String>()

    override fun post(url: String, headers: Map<String, String>, body: String, connectTimeoutMs: Long, readTimeoutMs: Long): HttpResponse {
        requests.add(body)
        return responder.respond(url, body)
    }

    override fun get(url: String, headers: Map<String, String>, connectTimeoutMs: Long, readTimeoutMs: Long): HttpResponse {
        requests.add(url)
        return HttpResponse(200, "{}")
    }

    companion object {
        fun openAiText(text: String): HttpResponse {
            val content = text.replace("\\", "\\\\").replace("\"", "\\\"")
            return HttpResponse(
                200,
                "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"" + content + "\"}}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5}}"
            )
        }
    }
}