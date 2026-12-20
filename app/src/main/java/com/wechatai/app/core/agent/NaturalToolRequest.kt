package com.wechatai.app.core.agent

import org.json.JSONObject

/** 明确的中文请求只缩小候选范围，不授予权限。写入正文取自当前消息，不能由模型补写。 */
internal data class NaturalToolRequest(val tool: String, val note: String? = null, val limit: Int? = null) {
    fun args(): JSONObject = JSONObject().apply {
        if (note != null) put("text", note)
        if (limit != null) put("limit", limit)
    }

    fun response(ok: Boolean, output: String): String = when (tool) {
        "note_add" -> if (ok) "笔记已保存。" else "这次没有保存笔记。"
        "note_list" -> if (ok) output else "这次无法读取笔记。"
        else -> if (ok) output else "这次没能查到时间。"
    }

    companion object {
        private const val PREFIX = """(?:麻烦|请|能不能|可以)?(?:帮我|给我)?"""
        private const val END = """[了呀呢吗吧？?。！!]*"""
        private val add = Regex("""${PREFIX}(?:记(?:一条|个|一下)?笔记|写(?:一条|个)笔记|添加(?:一条)?笔记|记一条备忘录)[：:\s]+(.+)""")
        private val saveAs = Regex("""${PREFIX}把(.+?)(?:记在|记到|写进|存到|保存到)(?:我的)?笔记(?:里|中)?$END""")
        private val list = Regex(
            """${PREFIX}(?:(?:看看|查看|列出|读一下|查一下|显示|翻一下)(?:我的?|最近的|之前的)?笔记""" +
                """(?:[，,]刚才记了什么)?|我的笔记(?:里)?(?:有|都记了)(?:哪些|什么))$END"""
        )
        private const val WHEN = """(?:现在|当前|今天)?(?:几点(?:了|钟)?|星期几|周几|几月几号|几号)"""
        private val time = Regex(
            """${PREFIX}(?:查一?下|看看|查查|告诉我|报一下)?(?:$WHEN|(?:现在|当前)(?:的)?时间)""" +
                """(?:[，,、 ]*(?:是)?$WHEN)?$END"""
        )
        private val negated = Regex("别|不要|不用|不必|禁止|无需")
        private val more = Regex("""${PREFIX}再(?:帮我)?(?:记|加|写)一条[：:\s]+(.+)""")
        private val recall = Regex("""(?:刚才记了什么|还有哪些笔记|(?:把)?(?:刚才|最近)的?(?:两|几|2)条(?:笔记)?都?(?:列出来|发给我|读一下))$END""")

        fun detect(text: String, previous: String?): NaturalToolRequest? {
            val input = text.trim()
            val write = add.matchEntire(input) ?: saveAs.matchEntire(input)?.takeUnless { negated.containsMatchIn(input) }
            if (write != null) return NaturalToolRequest("note_add", write.groupValues[1].trim())
            if (list.matches(input)) return NaturalToolRequest("note_list")
            if (time.matches(input)) return NaturalToolRequest("time_now")

            val prior = previous?.trim() ?: return null
            if (!add.matches(prior) && !saveAs.matches(prior) && !list.matches(prior) && !more.matches(prior)) return null
            more.matchEntire(input)?.let { return NaturalToolRequest("note_add", it.groupValues[1].trim()) }
            if (!recall.matches(input)) return null
            val limit = if ("两条" in input || "2条" in input) 2 else null
            return NaturalToolRequest("note_list", limit = limit)
        }
    }
}
