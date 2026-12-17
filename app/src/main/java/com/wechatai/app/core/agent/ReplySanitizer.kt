package com.wechatai.app.core.agent

/** 把模型输出消毒成适合微信发送的自然文本/多条文本 */
object ReplySanitizer {
    private val markdownPrefix = Regex("^(#{1,6}\\s+|[-*+]\\s+|>\\s+)")
    private val markdownLink = Regex("""\[([^\]\n]{1,120})]\((https?://[^)\s]+)\)""")
    private val citationTag = Regex("""\[\s*citation\s*:\s*[^\]]+\]""", RegexOption.IGNORE_CASE)
    private val bracketSourceTag = Regex("""【\d+†[^】]{0,60}】""")

    fun sanitize(raw: String, maxChars: Int, maxParts: Int): List<String> {
        val safeMaxChars = maxChars.coerceAtLeast(1)
        val safeMaxParts = maxParts.coerceAtLeast(1)
        var text = raw.trim()
        if (text.isEmpty()) return emptyList()
        text = text.replace("\u0060\u0060\u0060", "")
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
        var truncated = false
        for (part in explicitParts) {
            if (out.size >= safeMaxParts) {
                truncated = true
                break
            }
            var p = part.lines().joinToString("\n") { line -> line.replace(markdownPrefix, "").trimEnd() }.trim()
            while (p.length > safeMaxChars) {
                if (out.size >= safeMaxParts) {
                    truncated = true
                    break
                }
                val cut = findCut(p, safeMaxChars).coerceAtLeast(1)
                val head = p.substring(0, cut).trim()
                if (head.isNotEmpty()) out.add(head)
                p = p.substring(cut).trim()
            }
            if (truncated) break
            if (p.isNotEmpty()) {
                if (out.size >= safeMaxParts) {
                    truncated = true
                    break
                }
                out.add(p)
            }
        }
        if (out.isEmpty()) return emptyList()
        if (truncated) {
            val last = out[out.size - 1]
            out[out.size - 1] = if (last.length + 1 <= safeMaxChars) last + "…" else last
        }
        return out.map { clean(it, safeMaxChars) }.filter { it.isNotEmpty() }
    }

    private fun clean(s: String, maxChars: Int): String {
        var t = s.trim()
        if (t.length >= 2 && ((t.startsWith("\"") && t.endsWith("\"")) || (t.startsWith("「") && t.endsWith("」")))) {
            t = t.substring(1, t.length - 1).trim()
        }
        t = t.replace(Regex("\\n{3,}"), "\n\n")
        val limit = minOf(2000, maxChars.coerceAtLeast(1))
        if (t.length > limit) t = t.take(limit)
        return t
    }

    private fun findCut(s: String, maxChars: Int): Int {
        val end = minOf(s.length, maxChars).coerceAtLeast(1)
        val punctuation = listOf('。', '！', '？', '.', '!', '?', '；', ';', '\n', '，', ',')
        for (i in end - 1 downTo maxOf(0, end - 30)) {
            if (s[i] in punctuation) return (i + 1).coerceAtLeast(1)
        }
        return end
    }
}
