package com.wechatai.app.core.agent

/** 把模型输出消毒成适合微信发送的自然文本/多条文本 */
object ReplySanitizer {
    private val markdownPrefix = Regex("^(#{1,6}\\s+|[-*+]\\s+|>\\s+)")
    private val markdownLink = Regex("""\[([^\]\n]{1,120})]\((https?://[^)\s]+)\)""")
    private val citationTag = Regex("""\[\s*citation\s*:\s*[^\]]+\]""", RegexOption.IGNORE_CASE)
    private val bracketSourceTag = Regex("""【\d+†[^】]{0,60}】""")

    // 只匹配直接称呼或肯定绑定的句式，保留否认、第三方归属和普通话题。
    private const val SEPARATOR = """[\p{P}\p{S}\n]"""
    private val ownerAddress = Regex(
        """(?:^|$SEPARATOR)(?:好的?|嗯嗯?|是的?|收到|遵命|你好|亲爱的|我的|尊敬的)?小?主人(?:大人)?""" +
            """(?=$|$SEPARATOR|[呀啊呢哦哟您你]|好(?:$|[呀啊哇]|$SEPARATOR)|早[安啊呀]|晚安)"""
    )
    private val ownerClaim = Regex(
        """(?:^|$SEPARATOR)我(?:叫|称呼)[你您]为?主人(?=$|[。！!，,～~])|""" +
        """[你您](?:就是|才是|当然是|确实是|是)我的(?:主人(?!公)|创建者)|""" +
            """(?:以后|那我|我会|我就|我愿意)(?:就|会|一直|还是)?(?:叫|称呼)[你您]为?主人(?!公)"""
    )
    private val addressFormatting = Regex("""[ \t　“”「」『』"]""")

    // “不过主人你遇到猫…”可以保留原回答，只去掉夹在连词和代词之间的称呼。
    private val redundantAddress = Regex("""(^|$SEPARATOR)(不过|但是|如果|那|所以|其实)小?主人(?=[你您])""")

    internal fun removeRedundantAddress(text: String): String =
        redundantAddress.replace(text) { it.groupValues[1] + it.groupValues[2] }

    internal fun violatesOwnerBoundary(parts: List<String>): Boolean {
        if (parts.none { '主' in it || '创' in it }) return false
        val text = parts.joinToString("\n").replace(addressFormatting, "")
        val joined = text.replace("\n", "")
        return ownerAddress.containsMatchIn(text) || ownerAddress.containsMatchIn(joined) ||
            ownerClaim.containsMatchIn(joined)
    }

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
