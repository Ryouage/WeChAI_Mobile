package com.wechatai.app.core.agent

import com.wechatai.app.core.util.Json
import org.json.JSONObject

sealed class ParsedOutput {
    data class Reply(val text: String, val resendLastMedia: Boolean = false) : ParsedOutput()
    data class ToolCall(val tool: String, val args: JSONObject) : ParsedOutput()
    data class Raw(val text: String) : ParsedOutput()
}

/** 解析模型输出的工具/回复协议，容错：解析失败时按纯文本回复处理 */
object ToolProtocol {
    fun parse(text: String?): ParsedOutput {
        val raw = text?.trim().orEmpty()
        if (raw.isEmpty()) return ParsedOutput.Raw("")
        val obj = Json.extractObject(raw) ?: return ParsedOutput.Raw(stripFence(raw))
        val type = obj.optString("type", "").trim().lowercase()
        if (type == "tool") {
            val tool = obj.optString("tool", "").trim()
            if (tool.isNotBlank()) {
                val args = obj.optJSONObject("args") ?: JSONObject()
                return ParsedOutput.ToolCall(tool, args)
            }
        }
        if (type == "reply") {
            val text = obj.optString("text", "")
            if (text.isNotBlank()) return ParsedOutput.Reply(text, obj.optBoolean("resend_last_media", false))
        }
        val directText = obj.optString("text", "")
        if (directText.isNotBlank()) return ParsedOutput.Reply(directText, obj.optBoolean("resend_last_media", false))
        return ParsedOutput.Raw(stripFence(raw))
    }

    private fun stripFence(s: String): String {
        var t = s.trim()
        val fence = "\u0060\u0060\u0060"
        if (t.startsWith(fence)) {
            t = t.removePrefix(fence + "json").removePrefix(fence).trim()
            if (t.endsWith(fence)) t = t.substring(0, t.length - 3).trim()
        }
        return t
    }
}
