package com.wechatai.app.core.media

import java.io.File
import java.util.Base64
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * 图片字节的本地缓存（纯 JVM，目录由调用方注入，App 侧传 cacheDir/media）。
 *
 * 处理流程：字节/base64 → 大小限制 → 魔数校验（JPEG/PNG/GIF/WEBP）→ 写独立临时文件 → 原子发布 → trim。
 * 只保证「尽力缓存」：任何异常都返回 null，由调用方回落占位，不影响主流程。
 */
class MediaCache internal constructor(
    private val dir: File,
    private val logger: ((String, String) -> Unit)?,
    private val deleteFile: (File) -> Boolean,
) {
    constructor(dir: File, logger: ((String, String) -> Unit)? = null) : this(dir, logger, File::delete)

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
            file.toFile().takeIf { file.startsWith(canonicalDir) && it.isFile && !it.name.endsWith(".part") }
        } catch (e: Exception) {
            null
        }
    }

    /** 字节内容决定路径。图片与语音入口分别校验允许的格式。 */
    fun storeBytes(bytes: ByteArray?, voice: Boolean = false, owner: String? = null): Stored? {
        if (bytes == null || bytes.isEmpty() || bytes.size > MAX_BYTES) return null
        val ext = sniffMagic(bytes) ?: return null
        if (voice != (ext == "mp3")) return null
        return try {
            val digest = hex(MessageDigest.getInstance("SHA-256").digest(bytes))
            val name = MediaOwner.key(owner)?.let { "own_${it}_$digest.$ext" } ?: "sha256_$digest.$ext"
            synchronized(FILE_LOCK) { write(bytes, ext, name) }
        } catch (_: Exception) {
            null
        }
    }

    fun storeBase64(base64: String?, voice: Boolean = false, owner: String? = null): Stored? {
        val raw = base64?.trim()
        if (raw.isNullOrEmpty() || raw.length > MAX_BASE64_CHARS) return null
        val bytes = try {
            Base64.getDecoder().decode(raw)
        } catch (_: IllegalArgumentException) {
            return null
        }
        return storeBytes(bytes, voice, owner)
    }

    /** 哈希也适用于升级前的缓存文件，任何桥接端提供的标签均不参与视觉缓存匹配。 */
    fun contentKey(file: File): String? {
        return try {
            if (file.length() !in 1..MAX_BYTES.toLong()) return null
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0
            file.inputStream().use { input ->
                val buffer = ByteArray(8_192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_BYTES) return null
                    digest.update(buffer, 0, count)
                }
            }
            if (total > 0) "sha256-" + hex(digest.digest()) else null
        } catch (_: Exception) {
            null
        }
    }

    private fun write(bytes: ByteArray, ext: String, name: String): Stored? {
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) return null
        if (!isCacheDirectory()) return null
        val target = File(dir, name)
        if (Files.isSymbolicLink(target.toPath())) return null
        if (!target.exists()) {
            val part = File.createTempFile("wcai_", ".part", dir)
            try {
                part.writeBytes(bytes)
                try {
                    Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(part.toPath(), target.toPath())
                }
            } finally {
                part.delete()
            }
        }
        if (readableFile(target.absolutePath) == null) return null
        target.setLastModified(System.currentTimeMillis())
        trimLocked(target)
        return Stored(target.absolutePath, bytes.size, ext)
    }

    fun trim(): List<String> = synchronized(FILE_LOCK) { trimLocked() }

    fun deleteForOwner(owner: String) {
        val owned = ownerFiles(owner) ?: return
        deleteFiles { owned.matches(it) }
    }

    internal fun isOwnedPath(path: String, owner: String): Boolean =
        ownerFiles(owner)?.matches(File(path).name) == true

    private fun ownerFiles(owner: String): Regex? = MediaOwner.key(owner)?.let {
        Regex("own_${it}_[0-9a-f]{64}\\.(jpg|png|gif|webp|mp3)")
    }

    fun clearAll() = deleteFiles { true }

    private fun deleteFiles(matches: (String) -> Boolean) = synchronized(FILE_LOCK) {
        if (!isCacheDirectory()) return@synchronized
        dir.listFiles()?.forEach { file ->
            if (matches(file.name) &&
                (file.isFile || Files.isSymbolicLink(file.toPath()))
            ) deleteCachedFile(file)
        }
        Unit
    }

    private fun deleteCachedFile(file: File): Boolean {
        val deleted = try {
            deleteFile(file)
        } catch (_: SecurityException) {
            false
        }
        if (!deleted) {
            try {
                logger?.invoke("WARN", "媒体文件删除失败: ${file.name}")
            } catch (_: Exception) {
                // 日志失败不应中断清理。
            }
        }
        return deleted
    }

    private fun isCacheDirectory(): Boolean = try {
        val parent = dir.absoluteFile.parentFile
        parent != null && dir.toPath().toRealPath() == parent.toPath().toRealPath().resolve(dir.name)
    } catch (_: Exception) {
        false
    }

    /** 临时文件只由创建者处理，刚发布的文件不参与本次淘汰。 */
    private fun trimLocked(protected: File? = null): List<String> {
        val files = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") } ?: return emptyList()
        var count = files.size
        var total = files.sumOf { it.length() }
        if (count <= MAX_FILES && total <= MAX_TOTAL_BYTES) return emptyList()
        val deleted = mutableListOf<String>()
        for (file in files.sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name })) {
            if (count <= MAX_FILES && total <= MAX_TOTAL_BYTES) break
            if (file == protected) continue
            val length = file.length()
            if (deleteCachedFile(file)) {
                deleted.add(file.name)
                count--
                total -= length
            }
        }
        return deleted
    }

    companion object {
        /** 单张图片字节上限（缩略图足够） */
        const val MAX_BYTES = 1_200_000
        /** 缓存文件数上限 */
        const val MAX_FILES = 40
        /** 缓存总字节上限 */
        const val MAX_TOTAL_BYTES = 32L * 1024 * 1024
        const val MAX_BASE64_CHARS = ((MAX_BYTES + 2) / 3) * 4
        private val FILE_LOCK = Any()
        private const val HEX = "0123456789abcdef"

        private fun hex(bytes: ByteArray): String = buildString(bytes.size * 2) {
            for (byte in bytes) {
                val value = byte.toInt() and 0xFF
                append(HEX[value ushr 4]).append(HEX[value and 0x0F])
            }
        }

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
