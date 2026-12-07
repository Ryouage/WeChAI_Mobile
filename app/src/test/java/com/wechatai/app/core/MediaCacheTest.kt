package com.wechatai.app.core

import com.wechatai.app.core.media.ImageMediaResolver
import com.wechatai.app.core.media.MediaCache
import com.wechatai.app.core.media.MediaFetcher
import com.wechatai.app.core.model.ChatEvent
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

    private fun pngBytes(size: Int = 32): ByteArray {
        val b = ByteArray(size)
        b[0] = 0x89.toByte()
        b[1] = 'P'.code.toByte()
        b[2] = 'N'.code.toByte()
        b[3] = 'G'.code.toByte()
        b[4] = 0x0D.toByte()
        b[5] = 0x0A.toByte()
        b[6] = 0x1A.toByte()
        b[7] = 0x0A.toByte()
        return b
    }

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    private fun files(): List<File> = cacheDir.listFiles()?.filter { it.isFile } ?: emptyList()

    private fun emojiEvent(
        eventId: String = "evt-emoji-test",
        imageB64: String? = null,
        imageUrl: String? = null,
        imageMd5: String? = null,
    ): ChatEvent = ChatEvent(
        eventId = eventId,
        msgId = 3003L,
        talker = "wxid_friend",
        sender = "wxid_friend",
        senderName = "张三",
        text = "[表情包]",
        msgType = ChatEvent.MSG_TYPE_EMOJI,
        imageB64 = imageB64,
        imageUrl = imageUrl,
        imageMd5 = imageMd5,
    )

    @Test
    fun storeJpegBase64WritesFileWithJpegMagic() {
        val stored = cache.storeBase64(b64(jpegBytes(64)))
        assertNotNull(stored)
        val file = File(stored!!.path)
        assertTrue(file.isFile)
        assertEquals(64, stored.bytes)
        assertEquals("jpg", stored.ext)
        assertEquals(cacheDir.absolutePath, file.parentFile!!.absolutePath)
        assertTrue(file.name.matches(Regex("sha256_[0-9a-f]{64}\\.jpg")))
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
        val pngStored = cache.storeBase64(b64(png))
        assertNotNull(pngStored)
        assertEquals("png", pngStored!!.ext)
        assertTrue(File(pngStored.path).isFile)

        val gif = "GIF89a".toByteArray() + ByteArray(16)
        assertEquals("gif", MediaCache.sniffMagic(gif))
        val gifStored = cache.storeBase64(b64(gif))
        assertNotNull(gifStored)
        assertEquals("gif", gifStored!!.ext)

        val webp = "RIFF".toByteArray() + ByteArray(4) + "WEBP".toByteArray() + ByteArray(8)
        assertEquals("webp", MediaCache.sniffMagic(webp))
        val webpStored = cache.storeBase64(b64(webp))
        assertNotNull(webpStored)
        assertEquals("webp", webpStored!!.ext)

        assertNull(MediaCache.sniffMagic(ByteArray(0)))
        assertNull(MediaCache.sniffMagic("hello".toByteArray()))
    }

    @Test
    fun storeRejectsInvalidBase64() {
        assertNull(cache.storeBase64("@@@not-base64@@@"))
        assertNull(cache.storeBase64("A"))
        assertTrue(files().isEmpty())
    }

    @Test
    fun storeRejectsNonImageBytes() {
        assertNull(cache.storeBase64(b64("hello world, not an image".toByteArray())))
        assertNull(cache.storeBase64(b64(ByteArray(32))))
        assertTrue(files().isEmpty())
    }

    @Test
    fun storeRejectsNullOrBlankInput() {
        assertNull(cache.storeBase64(null))
        assertNull(cache.storeBase64(""))
        assertNull(cache.storeBase64("   \n  "))
    }

    @Test
    fun storeRejectsOversizedPayload() {
        // 协议上限：1,600,001 个字符（长度也不是合法 base64）
        assertNull(cache.storeBase64("A".repeat(1_600_001)))
        // 合法 base64 但解码后字节数超过 1.2MB
        val huge = ByteArray(MediaCache.MAX_BYTES + 1)
        huge[0] = 0xFF.toByte()
        huge[1] = 0xD8.toByte()
        huge[2] = 0xFF.toByte()
        assertNull(cache.storeBase64(b64(huge)))
        assertTrue(files().isEmpty())
    }

    @Test
    fun differentContentsHaveStableDistinctPaths() {
        val firstBytes = jpegBytes(32)
        val secondBytes = jpegBytes(80)
        val first = requireNotNull(cache.storeBytes(firstBytes))
        val second = requireNotNull(cache.storeBytes(secondBytes))
        assertTrue(first.path != second.path)
        assertEquals(first.path, cache.storeBytes(firstBytes)?.path)
        assertTrue(firstBytes.contentEquals(File(first.path).readBytes()))
        assertTrue(secondBytes.contentEquals(File(second.path).readBytes()))
        assertEquals(2, files().size)
    }

    @Test
    fun sameBytesAreDeduplicatedWithinOwnerWithSharedContentKey() {
        val bytes = jpegBytes()
        val legacy = requireNotNull(cache.storeBytes(bytes))
        val a = requireNotNull(cache.storeBytes(bytes, owner = "wxid_a"))
        val b = requireNotNull(cache.storeBytes(bytes, owner = "wxid_b"))
        assertTrue(File(a.path).name.matches(Regex("own_wxid_a_[0-9a-f]{64}\\.jpg")))
        assertEquals(3, setOf(a.path, b.path, legacy.path).size)
        assertEquals(a.path, cache.storeBase64(b64(bytes), owner = "wxid_a")?.path)
        assertEquals(legacy.path, cache.storeBytes(bytes, owner = null)?.path)
        assertEquals(listOf(cache.contentKey(File(legacy.path))),
            listOf(a, b).map { cache.contentKey(File(it.path)) }.distinct())
    }

    @Test
    fun sanitizingAndTruncatingOwnersDoesNotMergeTheirFiles() {
        val owners = listOf("wxid/猫", "wxid__", "a".repeat(64) + "1", "a".repeat(64) + "2", "wxid_case", "wxid_CASE")
        val paths = owners.map { requireNotNull(cache.storeBytes(jpegBytes(), owner = it)).path }
        assertEquals(owners.size, paths.toSet().size)
        assertTrue(paths.all { File(it).name.matches(Regex("own_[A-Za-z0-9_-]{1,64}_[0-9a-f]{64}\\.jpg")) })
        assertEquals(paths[0], cache.storeBytes(jpegBytes(), owner = owners[0])?.path)
    }

    @Test
    fun deletingOwnerPreservesLegacyAndOtherOwnersUntilReset() {
        val bytes = jpegBytes()
        val legacy = requireNotNull(cache.storeBytes(bytes))
        val a = requireNotNull(cache.storeBytes(bytes, owner = "wxid_a"))
        val voice = requireNotNull(cache.storeBytes("ID3".toByteArray(), voice = true, owner = "wxid_a"))
        val b = requireNotNull(cache.storeBytes(bytes, owner = "wxid_a_extra"))
        cache.deleteForOwner("wxid_a")
        assertNull(cache.readableFile(a.path))
        assertNull(cache.readableFile(voice.path))
        assertNotNull(cache.readableFile(b.path))
        assertNotNull(cache.readableFile(legacy.path))
        cache.deleteForOwner("wxid_a")
        cache.clearAll()
        assertTrue(files().isEmpty())
    }

    @Test
    fun failedOwnerDeleteLogsOneWarningAndStillDeletesOtherFiles() {
        val logs = mutableListOf<Pair<String, String>>()
        val owner = "fixture-owner"
        val blocked = File(requireNotNull(cache.storeBytes(jpegBytes(), owner = owner)).path)
        val other = File(requireNotNull(cache.storeBytes(jpegBytes(36), owner = owner)).path)
        // Inject a deterministic delete failure on every test host.
        val failingCache = MediaCache(cacheDir, { level, message -> logs.add(level to message) }) {
            it != blocked && it.delete()
        }

        failingCache.deleteForOwner(owner)

        assertTrue(blocked.isFile)
        assertTrue(!other.exists())
        assertEquals(listOf("WARN" to "媒体文件删除失败: ${blocked.name}"), logs)
    }

    @Test
    fun trimReportsOnlySuccessfulDeletionsAndWarnsAboutFailure() {
        assertTrue(cacheDir.mkdirs())
        val blocked = File(cacheDir, "oldest.jpg").apply {
            writeBytes(jpegBytes())
            assertTrue(setLastModified(1_700_000_000_000L))
        }
        val logs = mutableListOf<Pair<String, String>>()
        val trimmingCache = MediaCache(cacheDir, { level, message -> logs.add(level to message) }) {
            it != blocked && it.delete()
        }
        repeat(MediaCache.MAX_FILES) { File(cacheDir, "newer_$it.jpg").writeBytes(jpegBytes()) }
        val before = files().map { it.name }.toSet()

        val removed = trimmingCache.trim()

        assertEquals(1, removed.size)
        assertEquals(before - files().map { it.name }.toSet(), removed.toSet())
        assertTrue(blocked.isFile)
        assertEquals(listOf("WARN" to "媒体文件删除失败: ${blocked.name}"), logs)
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
    fun concurrentPublicationsReturnCompleteImmutableFiles() {
        val payloads = (24..39).map(::jpegBytes)
        val executor = java.util.concurrent.Executors.newFixedThreadPool(6)
        try {
            val jobs = (payloads + payloads).map { bytes ->
                executor.submit<Boolean> {
                    val path = requireNotNull(cache.storeBytes(bytes)).path
                    bytes.contentEquals(File(path).readBytes())
                }
            }
            assertTrue(jobs.all { it.get(5, java.util.concurrent.TimeUnit.SECONDS) })
            assertEquals(payloads.size, files().size)
            assertTrue(files().none { it.name.endsWith(".part") })
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun voicePayloadBoundaryAndMediaTypesAreEnforced() {
        val mp3 = ByteArray(MediaCache.MAX_BYTES).apply {
            this[0] = 0xFF.toByte()
            this[1] = 0xF3.toByte()
        }
        assertNull(cache.storeBase64(b64(mp3)))
        assertEquals(MediaCache.MAX_BYTES, cache.storeBase64(b64(mp3), voice = true)?.bytes)
        assertNull(cache.storeBase64(b64(mp3 + 0.toByte()), voice = true))
        assertNull(cache.storeBase64(b64(jpegBytes()), voice = true))
    }

    // ---- Phase C1：storeBytes（URL 下载后的落盘入口）----

    @Test
    fun storeBytesWritesPngAndJpeg() {
        val png = pngBytes(40)
        val storedPng = cache.storeBytes(png)
        assertNotNull(storedPng)
        assertEquals("png", storedPng!!.ext)
        assertEquals(40, storedPng.bytes)
        val pngFile = File(storedPng.path)
        assertTrue(pngFile.isFile)
        assertTrue(pngFile.name.matches(Regex("sha256_[0-9a-f]{64}\\.png")))
        assertEquals(40L, pngFile.length())

        val jpeg = jpegBytes(48)
        val storedJpg = cache.storeBytes(jpeg)
        assertNotNull(storedJpg)
        assertEquals("jpg", storedJpg!!.ext)
        assertEquals(48, storedJpg.bytes)
        assertTrue(File(storedJpg.path).isFile)
    }

    @Test
    fun storeBytesRejectsNullEmptyAndNonImage() {
        assertNull(cache.storeBytes(null))
        assertNull(cache.storeBytes(ByteArray(0)))
        assertNull(cache.storeBytes("hello world, not an image".toByteArray()))
        assertTrue(files().isEmpty())
    }

    @Test
    fun storeBytesRejectsOversizedPayload() {
        val huge = ByteArray(MediaCache.MAX_BYTES + 1)
        huge[0] = 0xFF.toByte()
        huge[1] = 0xD8.toByte()
        huge[2] = 0xFF.toByte()
        assertNull(cache.storeBytes(huge))
        assertTrue(files().isEmpty())
    }

    // ---- Phase C1：ImageMediaResolver（表情包优先 base64，其次白名单 URL 下载）----

    @Test
    fun resolverEmojiDownloadsAllowedUrlAndStores() {
        var fetchedUrl: String? = null
        var fetchedMax = -1L
        val fetcher = MediaFetcher { url, maxBytes ->
            fetchedUrl = url
            fetchedMax = maxBytes
            pngBytes(40)
        }
        val resolver = ImageMediaResolver(cache, fetcher)
        val stored = resolver.resolve(
            emojiEvent(imageUrl = "http://vweixinf.tc.qq.com/100/1/stodownload?x=1", imageMd5 = "abc123")
        )
        assertNotNull(stored)
        assertTrue(File(stored!!.path).name.matches(Regex("own_wxid_friend_[0-9a-f]{64}\\.png")))
        assertTrue(File(stored.path).isFile)
        assertEquals("http://vweixinf.tc.qq.com/100/1/stodownload?x=1", fetchedUrl)
        assertEquals(MediaCache.MAX_BYTES.toLong(), fetchedMax)
    }

    @Test
    fun resolverEmojiFetchFailureReturnsNull() {
        var calls = 0
        val resolver = ImageMediaResolver(
            cache,
            MediaFetcher { _, _ ->
                calls++
                null
            },
        )
        assertNull(resolver.resolve(emojiEvent(imageUrl = "https://mmsns.qpic.cn/mmsns/x")))
        assertEquals(1, calls)
        assertTrue(files().isEmpty())
    }

    @Test
    fun resolverEmojiInvalidUrlSkipsFetcher() {
        var calls = 0
        val resolver = ImageMediaResolver(
            cache,
            MediaFetcher { _, _ ->
                calls++
                pngBytes()
            },
        )
        assertNull(resolver.resolve(emojiEvent(imageUrl = "http://evil.example.com/x.png")))
        assertEquals("非法 URL 不应调用 fetcher", 0, calls)
        assertTrue(files().isEmpty())
    }

    @Test
    fun resolverEmojiPrefersBase64OverUrl() {
        var calls = 0
        val resolver = ImageMediaResolver(
            cache,
            MediaFetcher { _, _ ->
                calls++
                pngBytes(99)
            },
        )
        val stored = resolver.resolve(
            emojiEvent(
                imageB64 = b64(jpegBytes(64)),
                imageUrl = "http://vweixinf.tc.qq.com/x",
                imageMd5 = "b64win",
            )
        )
        assertNotNull(stored)
        assertEquals("jpg", stored!!.ext)
        assertTrue(File(stored.path).name.matches(Regex("own_wxid_friend_[0-9a-f]{64}\\.jpg")))
        assertEquals("有 image_b64 时不应下载", 0, calls)
    }

    @Test
    fun resolverImageWithHttpUrlNeverDownloads() {
        var calls = 0
        val resolver = ImageMediaResolver(
            cache,
            MediaFetcher { _, _ ->
                calls++
                pngBytes()
            },
        )
        val event = ChatEvent(
            eventId = "evt-image-url-only",
            talker = "wxid_friend",
            text = "[图片]",
            msgType = ChatEvent.MSG_TYPE_IMAGE,
            imageUrl = "http://vweixinf.tc.qq.com/cdn_key_not_direct",
            imageMd5 = "md5img",
        )
        assertNull("图片消息的 image_url 是 CDN key，绝不允许下载", resolver.resolve(event))
        assertEquals(0, calls)
        assertTrue(files().isEmpty())
    }

    @Test
    fun resolverImageStoresBase64() {
        val resolver = ImageMediaResolver(cache, MediaFetcher { _, _ -> null })
        val event = ChatEvent(
            eventId = "evt-image-b64",
            talker = "wxid_friend",
            text = "[图片]",
            msgType = ChatEvent.MSG_TYPE_IMAGE,
            imageB64 = b64(pngBytes(24)),
            imageMd5 = "md5b64",
        )
        val stored = resolver.resolve(event)
        assertNotNull(stored)
        assertTrue(File(stored!!.path).name.matches(Regex("own_wxid_friend_[0-9a-f]{64}\\.png")))
    }

    @Test
    fun resolverIgnoresTextMessage() {
        var calls = 0
        val resolver = ImageMediaResolver(
            cache,
            MediaFetcher { _, _ ->
                calls++
                pngBytes()
            },
        )
        val event = ChatEvent(
            eventId = "evt-text",
            talker = "wxid_friend",
            text = "hello",
            imageUrl = "http://vweixinf.tc.qq.com/x",
        )
        assertNull(resolver.resolve(event))
        assertEquals(0, calls)
    }
}
