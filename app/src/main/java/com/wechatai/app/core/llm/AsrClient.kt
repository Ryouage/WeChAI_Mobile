package com.wechatai.app.core.llm

import com.wechatai.app.core.config.ProviderConfig

/**
 * 语音 ASR 客户端（2026-11-29 语音 ASR Phase V1）：
 * OpenAI 兼容 `POST {base}/audio/transcriptions`（multipart/form-data：file=voice.mp3 + model + language=zh）。
 * 兼容 OpenAI Whisper / Groq whisper-large-v3 / SiliconFlow Fun-ASR / Deepgram 等兼容端点。
 *
 * 纯 HttpURLConnection 实现（Android/JVM 通用，单测可用 MockTransport 注入）。
 * 传输抽象：AsrTransport（默认 URLConnection 实现，测试注入假实现）。
 */
interface AsrTransport {
    /** 返回状态码和成功正文，传输失败返回 0 和空正文。 */
    fun postMultipart(url: String, headers: Map<String, String>, fields: Map<String, String>, fileField: String, fileName: String, fileBytes: ByteArray, fileMime: String): Pair<Int, String>
}

/** 基于 HttpURLConnection 的默认传输 */
class UrlConnectionAsrTransport(private val timeoutMs: Long = 30_000) : AsrTransport {
    override fun postMultipart(
        url: String,
        headers: Map<String, String>,
        fields: Map<String, String>,
        fileField: String,
        fileName: String,
        fileBytes: ByteArray,
        fileMime: String,
    ): Pair<Int, String> {
        if (fileBytes.isEmpty() || fileBytes.size > MAX_AUDIO_BYTES) return 0 to ""
        val boundary = "----WeChatAI" + java.util.UUID.randomUUID()
        val prefix = buildString {
            for ((key, value) in fields) {
                append("--$boundary\r\nContent-Disposition: form-data; name=\"$key\"\r\n\r\n$value\r\n")
            }
            append("--$boundary\r\nContent-Disposition: form-data; name=\"$fileField\"; filename=\"$fileName\"\r\n")
            append("Content-Type: $fileMime\r\n\r\n")
        }.toByteArray(Charsets.UTF_8)
        if (prefix.size > 16_384) return 0 to ""
        val suffix = "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)
        return try {
            RequestBudget.limit(timeoutMs) { budget ->
                withHttpConnection(url, budget, 10_000, timeoutMs) { connection ->
                    connection.requestMethod = "POST"
                    connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                    headers.forEach { (key, value) -> connection.setRequestProperty(key, value) }
                    connection.doOutput = true
                    connection.setFixedLengthStreamingMode(prefix.size.toLong() + fileBytes.size + suffix.size)
                    connection.outputStream.use { out ->
                        out.write(prefix)
                        var offset = 0
                        while (offset < fileBytes.size) {
                            budget.remainingMillis()
                            val size = minOf(fileBytes.size - offset, 16_384)
                            out.write(fileBytes, offset, size)
                            offset += size
                        }
                        out.write(suffix)
                    }
                    val status = connection.responseCode
                    if (status !in 200..299) return@withHttpConnection status to ""
                    if (connection.contentLengthLong > MAX_RESPONSE_BYTES) return@withHttpConnection 0 to ""
                    val response = connection.inputStream.use { it.readBounded(MAX_RESPONSE_BYTES, budget) }
                        ?: return@withHttpConnection 0 to ""
                    status to String(response, Charsets.UTF_8)
                }
            }
        } catch (_: Exception) {
            0 to ""
        }
    }

    companion object {
        private const val MAX_AUDIO_BYTES = 32 * 1024 * 1024 + 44
        private const val MAX_RESPONSE_BYTES = 256 * 1024
    }
}

class AsrClient(
    private val provider: ProviderConfig,
    private val transport: AsrTransport = UrlConnectionAsrTransport(provider.timeoutMs.takeIf { it > 0 }?.coerceAtMost(30_000) ?: 30_000),
) {
    data class AsrResult(val text: String)

    /** 转写音频字节（mp3 或 wav；失败返回 null——调用方回落占位） */
    fun transcribe(audioBytes: ByteArray, language: String = "zh", fileName: String = "voice.mp3", fileMime: String = "audio/mpeg"): AsrResult? {
        if (!provider.isConfigured()) return null
        if (audioBytes.isEmpty()) return null
        val base = provider.baseUrl.trim().trimEnd('/')
        // 标准端点：{base}/audio/transcriptions（base 通常已含 /v1）
        val url = base + "/audio/transcriptions"
        if (!EndpointPolicy.isAllowedEndpointUrl(url)) return null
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
            if (text.isEmpty()) null else AsrResult(text)
        } catch (t: Throwable) {
            null
        }
    }
}
