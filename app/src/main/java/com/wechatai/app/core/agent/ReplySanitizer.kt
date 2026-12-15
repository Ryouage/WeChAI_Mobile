package com.wechatai.app.core.agent

/** 把模型输出消毒成适合微信发送的自然文本/多条文本 */
object ReplySanitizer {
    private val markdownPrefix = Regex("^(#{1,6}\\s+|[-*+]\\s+|>\\s+)")
    private val markdownLink = Regex("""\[([^\]\n]{1,120})]\((https?://[^)\s]+)\)""")
    private val citationTag = Regex("""\[\s*citation\s*:\s*[^\]]+\]""", RegexOption.IGNORE_CASE)
    private val bracketSourceTag = Regex("""【\d+†[^】]{0,60}】""")

    fun sanitize(raw: String, maxChars: Int, maxParts: Int): List<String> {
        var text = raw.trim()
        if (text.isEmpty()) return emptyList()
        val fence = "\u0060\u0060\u0060"
        while (text.contains(fence)) {
            val i = text.indexOf(fence)
            if (i >= 0) text = text.removeRange(i, minOf(text.length, i + 3)) else break
        }
        text = text.replace("**", "").replace("__", "")
        text = text.replace(Regex("\\*([^*\\n]+)\\*"), "$1")
        text = text.replace("\u0060", "")
        text = markdownLink.replace(text, "$1")
        text = citationTag.replace(text, "")
        text = bracketSourceTag.replace(text, "")
        val explicitParts = if (text.contains("|||")) {
            text.split("|||").map { it.trim() }.filter { it.isNotEmpty() }
        } else {
            listOf(text)
        }
        val out = ArrayList<String>()
        for (part in explicitParts) {
            var p = part
            p = p.lines().joinToString("\n") { line -> line.replace(markdownPrefix, "").trimEnd() }.trim()
            while (p.length > maxChars) {
                val cut = findCut(p, maxChars)
                val head = p.substring(0, cut).trim()
                if (head.isNotEmpty()) out.add(head)
                p = p.substring(cut).trim()
            }
            if (p.isNotEmpty()) out.add(p)
        }
        if (out.isEmpty()) return emptyList()
        val safeMaxParts = maxParts.coerceAtLeast(1)
        val limited = out.take(safeMaxParts).toMutableList()
        if (out.size > safeMaxParts && limited.isNotEmpty()) {
            val last = limited[limited.size - 1]
            limited[limited.size - 1] = if (last.length + 1 <= maxChars) last + "…" else last
        }
        return limited.map { clean(it) }.filter { it.isNotEmpty() }
    }

    private fun clean(s: String): String {
        var t = s.trim()
        if (t.length >= 2 && ((t.startsWith("\"") && t.endsWith("\"")) || (t.startsWith("「") && t.endsWith("」")))) {
            t = t.substring(1, t.length - 1).trim()
        }
        t = t.replace(Regex("\\n{3,}"), "\n\n")
        if (t.length > 2000) t = t.take(2000)
        return t
    }

    private fun findCut(s: String, maxChars: Int): Int {
        val end = minOf(s.length, maxChars)
        val punctuation = listOf('。', '！', '？', '.', '!', '?', '；', ';', '\n', '，', ',')
        for (i in end - 1 downTo maxOf(0, end - 30)) {
            if (s[i] in punctuation) return i + 1
        }
        return end
    }
}