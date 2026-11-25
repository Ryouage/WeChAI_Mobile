package com.wechatai.app.core.media

import com.wechatai.app.core.config.VisionConfig
import com.wechatai.app.core.llm.LlmClientFactory
import com.wechatai.app.core.llm.LlmImage
import com.wechatai.app.core.llm.LlmMessage
import com.wechatai.app.core.llm.LlmRequest
import com.wechatai.app.core.llm.LlmTransport
import com.wechatai.app.core.llm.UrlConnectionTransport
import java.io.File
import java.util.Base64

/** 视觉模型图片描述器：把本地图片交给配置的视觉 API，返回文字描述；失败返回 null（调用方回落占位） */
fun interface ImageDescriber {
    fun describe(imagePath: String, config: VisionConfig): String?
}

/** 基于 OpenAI 兼容 / Anthropic / Gemini 视觉 API 的默认实现（复用 LlmClient 多模态序列化） */
class LlmVisionDescriber(
    private val transport: LlmTransport = UrlConnectionTransport(),
) : ImageDescriber {

    override fun describe(imagePath: String, config: VisionConfig): String? {
        if (!config.isConfigured()) return null
        return try {
            val file = File(imagePath)
            if (!file.isFile) return null
            if (file.length() <= 0L || file.length() > MAX_IMAGE_BYTES) return null
            val bytes = file.readBytes()
            val mime = mimeOf(bytes) ?: return null
            val base64 = Base64.getEncoder().encodeToString(bytes)
            val client = LlmClientFactory.create(config.provider, transport)
            val resp = client.chat(
                LlmRequest(
                    messages = listOf(LlmMessage(LlmMessage.USER, PROMPT, listOf(LlmImage(base64 = base64, mime = mime)))),
                    system = "",
                    temperature = 0.2,
                    maxTokens = config.maxTokens,
                )
            )
            val text = resp.text.trim()
            if (text.isEmpty()) null else text.take(MAX_DESC_CHARS)
        } catch (e: Exception) {
            null
        }
    }

    companion object {
        /** 视觉识别提示词：只描述看到的，禁止编造 */
        const val PROMPT =
            "请用中文客观、简洁地描述这张图片：主体、场景、颜色与风格、图中文字（如有）。" +
                "只描述你确实看到的；看不清或不确定就说明不确定，不要编造。"
        /** 单张图片字节上限（缩略图远小于该值；原图过大时跳过，避免上传过大 payload） */
        const val MAX_IMAGE_BYTES = 2_000_000L
        private const val MAX_DESC_CHARS = 800

        /** 依据魔数判定 MIME（与 MediaCache 保持一致） */
        fun mimeOf(bytes: ByteArray): String? {
            if (bytes.size < 12) return null
            if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) return "image/jpeg"
            if (bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() &&
                bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte()
            ) return "image/png"
            if (bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte()) return "image/gif"
            if (bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
                bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
                bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
                bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
            ) return "image/webp"
            return null
        }
    }
}
