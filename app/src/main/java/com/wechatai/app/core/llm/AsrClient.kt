package com.wechatai.app.core.llm

import com.wechatai.app.core.config.ProviderConfig
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 语音 ASR 客户端（2026-11-29 语音 ASR Phase V1）：
 * OpenAI 兼容 `POST {base}/audio/transcriptions`（multipart/form-data：file=voice.mp3 + model + language=zh）。
 * 兼容 OpenAI Whisper / Groq whisper-large-v3 / SiliconFlow Fun-ASR / Deepgram 等兼容端点。
 *
 * 纯 HttpURLConnection 实现（Android/JVM 通用，单测可用 MockTransport 注入）。
 * 传输抽象：AsrTransport（默认 URLConnection 实现，测试注入假实现）。
 */
interface AsrTransport {
    /** 返回 (httpStatus, bodyText)；异常由实现转成 (0, 错误信息) */
    fun postMultipart(url: String, headers: Map<String, String>, fields: Map<String, String>, fileField: String, fileName: String, fileBytes: ByteArray, fileMime: String): Pair<Int, String>
}

/** 基于 HttpURLConnection 的默认传输 */
class UrlConnectionAsrTransport : AsrTransport {
    override fun postMultipart(
        url: String,
        headers: Map<String, String>,
        fields: Map<String, String>,
        fileField: String,
        fileName: String,
        fileBytes: ByteArray,
        fileMime: String,
    ): Pair<Int, String> {
        val boundary = "----WeChatAI" + System.currentTimeMillis()
        val bos = ByteArrayOutputStream()
        fun part(s: String) = bos.write(s.toByteArray(Charsets.UTF_8))
        for ((k, v) in fields) {
            part("--$boundary\r\nContent-Disposition: form-data; name=\"$k\"\r\n\r\n$v\r\n")
        }
        part("--$boundary\r\nContent-Disposition: form-data; name=\"$fileField\"; filename=\"$fileName\"\r\n")
        part("Content-Type: $fileMime\r\n\r\n")
        bos.write(fileBytes)
        part("\r\n--$boundary--\r\n")
        val body = bos.toByteArray()
        return try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
                doOutput = true
                setFixedLengthStreamingMode(body.size)
            }
            conn.outputStream.use { it.write(body) }
            val status = conn.responseCode
            val text = (if (status in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            status to text
        } catch (t: Throwable) {
            0 to (t.message ?: t.toString())
        }
    }
}

class AsrClient(
    private val provider: ProviderConfig,
    private val transport: AsrTransport = UrlConnectionAsrTransport(),
) {
    data class AsrResult(val text: String, val raw: String)

    /** 转写音频字节（mp3 或 wav；失败返回 null——调用方回落占位） */
    fun transcribe(audioBytes: ByteArray, language: String = "zh", fileName: String = "voice.mp3", fileMime: String = "audio/mpeg"): AsrResult? {
        if (!provider.isConfigured()) return null
        if (audioBytes.isEmpty()) return null
        val base = provider.baseUrl.trim().trimEnd('/')
        // 标准端点：{base}/audio/transcriptions（base 通常已含 /v1）
        val url = base + "/audio/transcriptions"
        val headers = mutableMapOf<String, String>()
        when (provider.type) {
            ProviderConfig.TYPE_OPENAI -> headers["Authorization"] = "Bearer " + provider.apiKey.trim()
            else -> return null // V1 仅支持 OpenAI 兼容端点（Anthropic/Gemini 无 ASR 语义）
        }
        val fields = linkedMapOf(
            "model" to provider.model.trim(),
            "language" to language,
            "response_format" to "json",
        )
        val (status, body) = transport.postMultipart(url, headers, fields, "file", fileName, audioBytes, fileMime)
        if (status !in 200..299) return null
        return try {
            val obj = org.json.JSONObject(body)
            val text = obj.optString("text", "").trim()
            if (text.isEmpty()) null else AsrResult(text, body.take(200))
        } catch (t: Throwable) {
            null
        }
    }
}
