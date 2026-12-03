package com.wechatai.app.core.media

import java.io.File
import java.util.Base64
import java.util.UUID

/**
 * 图片字节的本地缓存（纯 JVM，目录由调用方注入，App 侧传 cacheDir/media）。
 *
 * 处理流程：字节/base64 → 大小限制 → 魔数校验（JPEG/PNG/GIF/WEBP）→ 写 .part → rename 原子替换 → trim。
 * 只保证「尽力缓存」：任何异常都返回 null，由调用方回落占位，不影响主流程。
 */
class MediaCache(private val dir: File) {

    data class Stored(val path: String, val bytes: Int, val ext: String)

    /** 只返回缓存目录内的真实文件，供读取（包括旧库保存的路径）。 */
    fun readableFile(path: String?): File? {
        if (path.isNullOrBlank()) return null
        val candidate = File(path)
        if (!candidate.isAbsolute) return null
        return try {
            val parent = dir.absoluteFile.parentFile ?: return null
            val expectedDir = parent.toPath().toRealPath().resolve(dir.name)
            val canonicalDir = dir.toPath().toRealPath()
            if (canonicalDir != expectedDir) return null
            val file = candidate.toPath().toRealPath()
            file.toFile().takeIf { file.startsWith(canonicalDir) && it.isFile }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * 把已拿到的图片字节直接写入缓存目录（Phase C1：表情包 URL 下载后的落盘入口）。
     * @param nameHint 文件名提示（一般为 image_md5 或 event_id），非法字符会被清洗。
     * @return 写入成功返回本地绝对路径信息；null/空/超过 MAX_BYTES/魔数不识别均返回 null。
     */
    fun storeBytes(bytes: ByteArray?, nameHint: String): Stored? {
        if (bytes == null || bytes.isEmpty()) return null
        if (bytes.size > MAX_BYTES) return null
        val ext = sniffMagic(bytes) ?: return null
        return try {
            write(bytes, ext, nameHint)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * 把 base64 图片写入缓存目录（解码后复用 [storeBytes]）。
     * @param mime 插件上报的 MIME，仅作参考；落盘扩展名一律以字节魔数为准。
     * @param nameHint 文件名提示（一般为 image_md5 或 event_id），非法字符会被清洗。
     * @return 写入成功返回本地绝对路径信息，否则 null。
     */
    fun storeBase64(base64: String?, mime: String?, nameHint: String): Stored? {
        val raw = base64?.trim()
        if (raw.isNullOrEmpty()) return null
        val bytes = try {
            Base64.getDecoder().decode(raw)
        } catch (e: IllegalArgumentException) {
            return null
        }
        return storeBytes(bytes, nameHint)
    }

    private fun write(bytes: ByteArray, ext: String, nameHint: String): Stored? {
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) return null
        val hint = sanitizeHint(nameHint)
        val target = File(dir, "img_" + hint + "." + ext)
        val part = File(dir, target.name + ".part")
        part.writeBytes(bytes)
        // Windows 的 renameTo 不能覆盖已存在文件，先删旧文件（真机为 Android/Linux）
        if (target.exists() && !target.delete()) {
            part.delete()
            return null
        }
        if (!part.renameTo(target)) {
            part.delete()
            return null
        }
        trim()
        return Stored(target.absolutePath, bytes.size, ext)
    }

    /** 清理缓存：文件数超过 40 或总字节超过 32MB 时，按 lastModified 从旧到新删除 */
    fun trim() {
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        var count = files.size
        var total = files.sumOf { it.length() }
        if (count <= MAX_FILES && total <= MAX_TOTAL_BYTES) return
        val ordered = files.sortedBy { it.lastModified() }
        for (f in ordered) {
            if (count <= MAX_FILES && total <= MAX_TOTAL_BYTES) break
            val len = f.length()
            if (f.delete()) {
                count--
                total -= len
            }
        }
    }

    /** 文件名提示只保留 [0-9a-zA-Z_-]，清洗后为空则用 UUID */
    private fun sanitizeHint(nameHint: String): String {
        val cleaned = nameHint.filter {
            it in '0'..'9' || it in 'a'..'z' || it in 'A'..'Z' || it == '_' || it == '-'
        }.take(MAX_HINT_LEN)
        return cleaned.ifEmpty { UUID.randomUUID().toString().replace("-", "") }
    }

    companion object {
        /** 单张图片字节上限（缩略图足够） */
        const val MAX_BYTES = 1_200_000
        /** 缓存文件数上限 */
        const val MAX_FILES = 40
        /** 缓存总字节上限 */
        const val MAX_TOTAL_BYTES = 32L * 1024 * 1024
        private const val MAX_HINT_LEN = 64

        /** 依据文件头魔数返回扩展名；不识别的图片返回 null */
        fun sniffMagic(bytes: ByteArray): String? {
            if (bytes.size >= 3 &&
                bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
            ) return "jpg"
            if (bytes.size >= 8 &&
                bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() &&
                bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte() &&
                bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() &&
                bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte()
            ) return "png"
            if (bytes.size >= 6 &&
                bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
                bytes[2] == 'F'.code.toByte() && bytes[3] == '8'.code.toByte() &&
                (bytes[4] == '7'.code.toByte() || bytes[4] == '9'.code.toByte()) &&
                bytes[5] == 'a'.code.toByte()
            ) return "gif"
            if (bytes.size >= 12 &&
                bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
                bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
                bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
                bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
            ) return "webp"
            // 语音 ASR（2026-11-29）：MP3 帧同步 0xFF Ex（ff f3/fb/fa/f2…）或 ID3 头
            if (bytes.size >= 3 &&
                (bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xE0) == 0xE0
            ) return "mp3"
            if (bytes.size >= 3 &&
                bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte() && bytes[2] == '3'.code.toByte()
            ) return "mp3"
            return null
        }
    }
}
