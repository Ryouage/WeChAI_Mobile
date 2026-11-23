package com.wechatai.app.core.util

import org.json.JSONArray
import org.json.JSONObject

/** 容错的 JSON 工具（org.json 在 Android 与 JVM 单元测试均可用） */
object Json {
    fun obj(s: String?): JSONObject? = try {
        if (s.isNullOrBlank()) null else JSONObject(s)
    } catch (e: Exception) {
        null
    }

    fun arr(s: String?): JSONArray? = try {
        if (s.isNullOrBlank()) null else JSONArray(s)
    } catch (e: Exception) {
        null
    }

    fun strList(a: JSONArray?): List<String> {
        if (a == null) return emptyList()
        val out = ArrayList<String>(a.length())
        for (i in 0 until a.length()) {
            val v = a.opt(i)
            if (v != null && v != JSONObject.NULL) out.add(v.toString())
        }
        return out
    }

    fun strList(o: JSONObject, key: String): List<String> = strList(o.optJSONArray(key))

    /** 从模型输出中提取第一个 JSON 对象（容忍 markdown 代码块/多余文本） */
    fun extractObject(text: String?): JSONObject? {
        if (text.isNullOrBlank()) return null
        var s = text.trim()
        if (s.startsWith("\u0060\u0060\u0060")) {
            s = s.removePrefix("\u0060\u0060\u0060json").removePrefix("\u0060\u0060\u0060").trim()
            if (s.endsWith("\u0060\u0060\u0060")) s = s.substring(0, s.length - 3).trim()
        }
        val start = s.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inStr = false
        var escape = false
        for (i in start until s.length) {
            val c = s[i]
            if (inStr) {
                when {
                    escape -> escape = false
                    c == '\\' -> escape = true
                    c == '"' -> inStr = false
                }
            } else {
                when (c) {
                    '"' -> inStr = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            return try {
                                JSONObject(s.substring(start, i + 1))
                            } catch (e: Exception) {
                                null
                            }
                        }
                    }
                }
            }
        }
        return null
    }

    fun clampInt(v: Int, min: Int, max: Int): Int = if (v < min) min else if (v > max) max else v
    fun clampDouble(v: Double, min: Double, max: Double): Double = if (v < min) min else if (v > max) max else v
}
