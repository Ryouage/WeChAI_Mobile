package com.wechatai.app.core.agent

import com.wechatai.app.core.model.StoredMessage
import org.json.JSONObject

/** 明确的中文请求只缩小候选范围，不授予权限。写入正文取自当前消息，不能由模型补写。 */
internal data class NaturalToolRequest(val tool: String, val note: String? = null, val limit: Int? = null, val offset: Int = 0) {
    fun args(): JSONObject = JSONObject().apply {
        if (note != null) put("text", note)
        if (offset > 0) put("offset", offset)
        if (limit != null) put("limit", limit)
    }

    fun response(ok: Boolean, output: String): String = when (tool) {
        "note_add" -> if (ok) SAVED else "这次没有保存笔记。"
        "note_list" -> if (ok) output else READ_FAILED
        else -> if (ok) output else "这次没能查到时间。"
    }

    companion object {
        private const val SAVED = "笔记已保存。"
        private const val READ_FAILED = "这次无法读取笔记。"
        private const val PREFIX = """(?:麻烦|请|能不能|可以)?(?:帮我|给我)?"""
        private const val END = """[了呀呢吗吧啦呗啊嘛？?。！!]*"""
        private const val ADD = """(?:记(?:一条|个|一下)?笔记|写(?:一条|个)笔记|添加(?:一条)?笔记|记一条备忘录)"""
        private const val MORE = """再(?:帮我)?(?:记|加|写|来)一条"""
        private const val BODY = """[：:，,\s]+(.+)"""
        private val add = Regex("$PREFIX$ADD$BODY")
        private val more = Regex("$PREFIX$MORE$BODY")
        private val saveAs = Regex("""${PREFIX}把(.+?)(?:记在|记到|写进|存到|保存到)(?:我的)?笔记(?:里|中)?$END""")
        private val list = Regex(
            """${PREFIX}(?:(?:看看|瞅瞅|查看|列出|列一下|读一下|查一下|显示|翻一下)(?:我的?|最近的|之前的)?笔记""" +
                """(?:[，,]刚才记了什么)?|(?:我的)?笔记(?:里)?(?:都?有|都记了)(?:哪些|什么|啥))$END"""
        )
        private const val WHEN = """(?:现在|这会儿?|当前|今天)?(?:几点(?:了|钟)?|星期几|周几|几月几号|几号)"""
        private val time = Regex(
            """${PREFIX}(?:查一?下|看看|查查|告诉我|报一下)?(?:$WHEN|(?:现在|当前)(?:的)?时间)""" +
                """(?:[，,、 ]*(?:是)?$WHEN)?$END"""
        )
        private val cancel = Regex("""(?:算了(?=$|[吧，。！,! ])|(?:取消|撤回)(?:这条|记录|保存|笔记|操作)?[吧了。！!]*$|(?:别|不要|不用|不必|先不|无需)(?:再|帮我|给我)?(?:记(?!得)|存|保存|写))""")
        private val decline = Regex(
            """(?:请)?(?:别|不要|不用|不必|先不|无需)(?:再|帮我|给我)?""" +
                """(?:把.{1,80}?(?:记到|记在|写进|存到|保存到)(?:我的)?笔记(?:里|中)?|(?:记|存|保存|写)(?:这条|这个|这句话|下来)?(?:笔记)?)$END"""
        )
        private val capability = Regex("""(?:你|你们)?(?:能不能|能|可以|会)(?:帮我)?(?:记|写|保存)笔记$END""")
        private val meetingQuestion = Regex(
            """(?:(?:不用|别|不要)查(?:当前)?时间[，, ]*)?(?:我问的是)?(?:我们)?(?:今天|明天|后天|下午|上午|晚上)?""" +
                """(?:几点(?:钟)?开会|(?:的)?(?:会|会议)几点(?:开始)?)$END"""
        )
        private val meetingTime = Regex("""(?:[0-9一二三四五六七八九十两]+[点时]|[0-9]{1,2}[:：][0-9]{2})""")

        /** 本地时钟不能证明会议安排。没有相关上下文时，不能让模型猜一个时间。 */
        fun missingMeetingTime(text: String, context: Sequence<String>): Boolean =
            meetingQuestion.matches(text.trim()) && context.none {
                ("开会" in it || "会议" in it || "会" in it && "约" in it) && meetingTime.containsMatchIn(it)
            }

        private val quotedNote = Regex("""[“「『"‘][^”」』"’\n]*笔记[^”」』"’\n]*[”」』"’]""")
        private val savedClaim = Regex("""(?:记下来了?|记好了|已(?:经)?(?:为你|帮你)?(?:记下|保存|记录)|保存好了|存好了)""")

        fun quotedRequest(text: String): Boolean = quotedNote.containsMatchIn(text) &&
            ("翻译" in text || "怎么说" in text || "什么意思" in text || "他说" in text || "她说" in text)

        fun checkQuotedReply(text: String, reply: String): String {
            if (!savedClaim.containsMatchIn(reply)) return reply
            return if ("翻译" in text || "怎么说" in text) "你想把引号里的话翻成哪种语言？"
                else "这是在请人做笔记。我没有把这句转述保存为笔记。"
        }

        private val missing = Regex("""${PREFIX}(?:$ADD|$MORE|记一下|记下来|把(?:这|那)(?:个|条|句话)记一下)[：:，,\s]*$END""")
        private val vague = Regex("""(?:(?:这|那)(?:个|条|句话|件事|些)|刚才(?:的|那条)|上面(?:的|那条)|[：:，,。？！…]+)$END""")
        private val recall = Regex("""(?:刚才记了什么|还有哪些笔记|(?:把)?(?:刚才|最近)的?(?:两|几|2)条(?:笔记)?都?(?:列出来|发给我|读一下)|全(?:部|都)(?:给我)?(?:看看|瞅瞅|列出来))$END""")
        private val latest = Regex("""(?:刚刚|刚才|最近|最后)(?:的)?(?:那|一)条(?:笔记)?(?:是啥|是什么|写了啥)?(?:来着)?$END""")
        private val earlier = Regex("""(?:那)?(?:前|上)一条(?:笔记)?(?:是啥|是什么)?$END""")

        private fun body(input: String): String? =
            (add.matchEntire(input) ?: saveAs.matchEntire(input) ?: more.matchEntire(input))
                ?.groupValues?.get(1)?.trim()

        private fun isWrite(input: String) = add.matches(input) || saveAs.matches(input) || more.matches(input)
        private fun isFollowUp(input: String) = recall.matches(input) || latest.matches(input) || earlier.matches(input)

        /** 追问只使用当前会话最近一次已回复的笔记操作，插件历史不作为操作凭据。 */
        fun priorNote(rows: List<StoredMessage>, sender: String, currentId: String): String? {
            // 单独一句“前一条呢”可能在聊别的。连续追问必须能回溯到保存成功或明确查询。
            var recent: String? = null
            val replies = rows.filter { it.isSelf }.associateBy { it.eventId }
            for (row in rows.asReversed()) {
                if (row.isSelf || row.eventId == currentId) continue
                if (row.sender != sender || row.eventId.isBlank()) return null
                val answer = replies[row.eventId]?.text ?: return null
                val input = row.text.trim()
                if (recent == null) recent = input
                if (isWrite(input)) return recent.takeIf { answer == SAVED }
                if (answer == READ_FAILED) return null
                if (list.matches(input)) return recent
                if (!isFollowUp(input)) return null
            }
            return null
        }

        fun detect(text: String, previous: String?): NaturalToolRequest? {
            val input = text.trim()
            if (quotedRequest(input)) return null
            val inNotes = previous != null && (isWrite(previous) || list.matches(previous) || isFollowUp(previous))
            val note = body(input)
            if (note != null && !cancel.containsMatchIn(input) && !vague.matches(note) &&
                (!more.matches(input) || inNotes)) {
                return NaturalToolRequest("note_add", note)
            }
            if (list.matches(input)) return NaturalToolRequest("note_list")
            if (time.matches(input)) return NaturalToolRequest("time_now")
            if (!inNotes) return null
            if (latest.matches(input)) return NaturalToolRequest("note_list", limit = 1)
            if (earlier.matches(input)) return NaturalToolRequest("note_list", limit = 1, offset = 1)
            if (!recall.matches(input)) return null
            val limit = if ("两条" in input || "2条" in input) 2 else null
            return NaturalToolRequest("note_list", limit = limit)
        }

        fun clarification(text: String, canTakeNote: () -> Boolean): String? {
            val input = text.trim()
            if (decline.matches(input) || (isWrite(input) && cancel.containsMatchIn(input))) {
                return "好的，这条没有保存。"
            }
            if (capability.matches(input)) {
                return if (canTakeNote()) "可以。想记什么？请把笔记内容发给我。" else "这个会话目前不能保存笔记。"
            }
            if (missing.matches(input) || body(input)?.let { vague.matches(it) } == true)
                return "想记下什么内容？请把要保存的原文发给我。"
            if (more.matches(input)) return "你是想追加一条笔记吗？请说明要记录的内容。"
            return null
        }
    }
}
