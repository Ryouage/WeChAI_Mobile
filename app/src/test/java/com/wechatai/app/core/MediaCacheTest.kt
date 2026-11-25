package com.wechatai.app.core

import com.wechatai.app.core.media.MediaCache
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Base64

/** Phase B1：图片 base64 → 私有缓存落盘（纯 JVM） */
class MediaCacheTest {

    private lateinit var root: File
    private lateinit var cacheDir: File
    private lateinit var cache: MediaCache

    @Before
    fun setUp() {
        root = Files.createTempDirectory("wcai-media-test").toFile()
        cacheDir = File(root, "media")
        cache = MediaCache(cacheDir)
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun jpegBytes(size: Int = 64): ByteArray {
        val b = ByteArray(size)
        b[0] = 0xFF.toByte()
        b[1] = 0xD8.toByte()
        b[2] = 0xFF.toByte()
        return b
    }

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    private fun files(): List<File> = cacheDir.listFiles()?.filter { it.isFile } ?: emptyList()

    @Test
    fun storeJpegBase64WritesFileWithJpegMagic() {
        val stored = cache.storeBase64(b64(jpegBytes(64)), "image/jpeg", "abc123")
        assertNotNull(stored)
        val file = File(stored!!.path)
        assertTrue(file.isFile)
        assertEquals(64, stored.bytes)
        assertEquals("jpg", stored.ext)
        assertEquals(cacheDir.absolutePath, file.parentFile!!.absolutePath)
        assertEquals("img_abc123.jpg", file.name)
        val head = file.readBytes()
        assertEquals(0xFF, head[0].toInt() and 0xFF)
        assertEquals(0xD8, head[1].toInt() and 0xFF)
        assertEquals(0xFF, head[2].toInt() and 0xFF)
    }

    @Test
    fun sniffMagicRecognizesPngGifAndWebp() {
        val png = byteArrayOf(
            0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(),
            0x0D, 0x0A, 0x1A, 0x0A,
        ) + ByteArray(16)
        assertEquals("png", MediaCache.sniffMagic(png))
        val pngStored = cache.storeBase64(b64(png), "image/png", "png1")
        assertNotNull(pngStored)
        assertEquals("png", pngStored!!.ext)
        assertTrue(File(pngStored.path).isFile)

        val gif = "GIF89a".toByteArray() + ByteArray(16)
        assertEquals("gif", MediaCache.sniffMagic(gif))
        val gifStored = cache.storeBase64(b64(gif), "image/gif", "gif1")
        assertNotNull(gifStored)
        assertEquals("gif", gifStored!!.ext)

        val webp = "RIFF".toByteArray() + ByteArray(4) + "WEBP".toByteArray() + ByteArray(8)
        assertEquals("webp", MediaCache.sniffMagic(webp))
        val webpStored = cache.storeBase64(b64(webp), "image/webp", "webp1")
        assertNotNull(webpStored)
        assertEquals("webp", webpStored!!.ext)

        assertNull(MediaCache.sniffMagic(ByteArray(0)))
        assertNull(MediaCache.sniffMagic("hello".toByteArray()))
    }

    @Test
    fun storeRejectsInvalidBase64() {
        assertNull(cache.storeBase64("@@@not-base64@@@", "image/jpeg", "bad"))
        assertNull(cache.storeBase64("A", "image/jpeg", "bad"))
        assertTrue(files().isEmpty())
    }

    @Test
    fun storeRejectsNonImageBytes() {
        assertNull(cache.storeBase64(b64("hello world, not an image".toByteArray()), "image/jpeg", "text"))
        assertNull(cache.storeBase64(b64(ByteArray(32)), null, "zeros"))
        assertTrue(files().isEmpty())
    }

    @Test
    fun storeRejectsNullOrBlankInput() {
        assertNull(cache.storeBase64(null, null, "x"))
        assertNull(cache.storeBase64("", "image/jpeg", "x"))
        assertNull(cache.storeBase64("   \n  ", "image/jpeg", "x"))
    }

    @Test
    fun storeRejectsOversizedPayload() {
        // 协议上限：1,600,001 个字符（长度也不是合法 base64）
        assertNull(cache.storeBase64("A".repeat(1_600_001), "image/jpeg", "big"))
        // 合法 base64 但解码后字节数超过 1.2MB
        val huge = ByteArray(MediaCache.MAX_BYTES + 1)
        huge[0] = 0xFF.toByte()
        huge[1] = 0xD8.toByte()
        huge[2] = 0xFF.toByte()
        assertNull(cache.storeBase64(b64(huge), "image/jpeg", "big2"))
        assertTrue(files().isEmpty())
    }

    @Test
    fun storeOverwritesSameNameHint() {
        val first = cache.storeBase64(b64(jpegBytes(32)), "image/jpeg", "same")
        assertNotNull(first)
        val second = cache.storeBase64(b64(jpegBytes(80)), "image/jpeg", "same")
        assertNotNull(second)
        assertEquals(first!!.path, second!!.path)
        assertEquals(80, second.bytes)
        assertEquals(80L, File(second.path).length())
        assertEquals(1, files().count { it.name == "img_same.jpg" })
        assertEquals(0, files().count { it.name.endsWith(".part") })
    }

    @Test
    fun trimKeepsAtMostFortyFiles() {
        assertTrue(cacheDir.mkdirs())
        val bytes = jpegBytes(16)
        for (i in 0 until 45) {
            File(cacheDir, "img_" + i + ".jpg").writeBytes(bytes)
        }
        assertEquals(45, files().size)
        cache.trim()
        assertTrue("files=" + files().size, files().size <= MediaCache.MAX_FILES)
    }

    @Test
    fun storeSanitizesNameHint() {
        val stored = cache.storeBase64(b64(jpegBytes()), "image/jpeg", "../evil*?name")
        assertNotNull(stored)
        assertEquals("img_evilname.jpg", File(stored!!.path).name)
        assertEquals(cacheDir.absolutePath, File(stored.path).parentFile!!.absolutePath)

        // 清洗后为空 → 用 UUID 命名（img_ + 32 hex + .jpg）
        val uuidStored = cache.storeBase64(b64(jpegBytes()), "image/jpeg", "///")
        assertNotNull(uuidStored)
        val uuidName = File(uuidStored!!.path).name
        assertTrue("name=" + uuidName, uuidName.startsWith("img_") && uuidName.endsWith(".jpg"))
        assertEquals(40, uuidName.length)
    }
}
