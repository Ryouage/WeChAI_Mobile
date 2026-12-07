package com.wechatai.app.core.media

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * VoiceWav 真机 instrumented 测试（P1-N3，2026-12-04；审查报告测试缺口第 2 条）。
 *
 * MediaCodec 解码路径（decodeMp3ToPcm/decodeMp3ToWav）只能在真实设备/模拟器上验证：
 * JVM 单测只覆盖 pcmToWav（见 AsrTest.kt 的 VoiceWavTest）。
 *
 * 夹具策略：
 * - 合成静音 mp3（MPEG-1 Layer III 44.1kHz mono 128kbps，零填充帧）现场生成，自包含、时长可控，
 *   用于验证成功路径、EOS、字节预算与异常回退；
 * - 真实微信语音转码产物（WA silkToMp3 的 MPEG-2 低采样率 mp3）从 /data/local/tmp 读取，
 *   **不入仓库**（真人语音，隐私红线）；缺失时相关用例 Assume 跳过。
 *   推送方式：adb push <mp3> /data/local/tmp/wcai_voicewav_test.mp3
 */
class VoiceWavInstrumentedTest {

    @get:Rule
    val temp = TemporaryFolder()

    private companion object {
        /** MPEG-1 Layer III / 44100Hz / 128kbps / mono / 无 CRC 的帧头（业界通用的静音帧构造） */
        val SILENT_FRAME_HEADER = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0xC4.toByte())
        const val FRAME_SIZE = 417          // 144 * 128000 / 44100
        const val FRAME_SAMPLES = 1152      // Layer III 每帧样本数
        const val SAMPLE_RATE = 44100
        /** 真实夹具文件名（放 App filesDir，App 身份可读；/data/local/tmp 因 SELinux 对 App 不可读） */
        const val REAL_FIXTURE_NAME = "wcai_voicewav_test.mp3"
    }

    private val seq = AtomicInteger()

    /** 生成 frames 帧静音 mp3（时长 = frames * 1152 / 44100 秒）；文件名全局唯一（TemporaryFolder 不允许重名） */
    private fun silentMp3(frames: Int): File {
        val f = temp.newFile("silent_${frames}_${seq.incrementAndGet()}.mp3")
        f.outputStream().use { out ->
            val frame = ByteArray(FRAME_SIZE)
            SILENT_FRAME_HEADER.copyInto(frame)
            repeat(frames) { out.write(frame) }
        }
        return f
    }

    /** 真实夹具：App filesDir（instrumentation targetContext 即被测 App，App 身份可读） */
    private fun realFixture(): File? {
        val f = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, REAL_FIXTURE_NAME)
        return f.takeIf { it.isFile && it.length() > 0 }
    }

    @Test
    fun 合成静音mp3解码成功且格式合法() {
        val frames = 10 // ≈0.26s
        val r = VoiceWav.decodeMp3ToPcm(silentMp3(frames))
        assertNotNull("静音 mp3 应解码成功（EOS 到达）: " + VoiceWav.lastDiag, r)
        val (pcm, sr, ch) = r!!
        assertEquals(SAMPLE_RATE, sr)
        assertEquals(1, ch)
        assertTrue("PCM 非空", pcm.isNotEmpty())
        assertEquals("16-bit 块对齐", 0, pcm.size % (ch * 2))
        val expected = frames * FRAME_SAMPLES * ch * 2
        assertTrue(
            "PCM 长度应≈帧数换算值（expected=$expected actual=${pcm.size} diag=${VoiceWav.lastDiag}）",
            pcm.size in (expected * 0.85).toInt()..(expected * 1.15).toInt()
        )
    }

    @Test
    fun 解码产物经pcmToWav后RIFF头一致() {
        val r = VoiceWav.decodeMp3ToPcm(silentMp3(5))
        assertNotNull(r)
        val wav = VoiceWav.decodeMp3ToWav(silentMp3(5))
        assertNotNull("decodeMp3ToWav 应成功: " + VoiceWav.lastDiag, wav)
        assertEquals(44 + r!!.first.size, wav!!.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
    }

    @Test
    fun 预算超限拒绝截断输出() {
        // 50 帧 ≈1.30s；maxSeconds=1 → 字节预算 = 44100*1*2 = 88200B，实际输出 ≈92k → 必须判失败
        val r = VoiceWav.decodeMp3ToPcm(silentMp3(50), maxSeconds = 1)
        assertNull("超预算必须返回 null（不得上传截断音频）: diag=" + VoiceWav.lastDiag, r)
        assertTrue("diag 应标记 over_budget: " + VoiceWav.lastDiag, VoiceWav.lastDiag.contains("over_budget"))
    }

    @Test
    fun 预算内的真实时长正常通过() {
        // 同样 50 帧，maxSeconds=2（预算 176400B）→ 应成功
        val r = VoiceWav.decodeMp3ToPcm(silentMp3(50), maxSeconds = 2)
        assertNotNull("预算足够时应成功: " + VoiceWav.lastDiag, r)
    }

    @Test
    fun 非法文件返回null不抛异常() {
        val junk = temp.newFile("junk.mp3")
        junk.writeBytes(ByteArray(4096) { (it % 251).toByte() })
        assertNull(VoiceWav.decodeMp3ToPcm(junk))
        assertNull(VoiceWav.decodeMp3ToWav(junk))
    }

    @Test
    fun 空文件与不存在文件返回null() {
        assertNull(VoiceWav.decodeMp3ToPcm(temp.newFile("empty.mp3")))
        assertNull(VoiceWav.decodeMp3ToPcm(File(temp.root, "missing.mp3")))
    }

    @Test
    fun 非法解码器名走异常回退不泄漏() {
        // createByCodecName 抛 IllegalArgumentException → catch + finally 统一释放
        val r = VoiceWav.decodeMp3ToPcm(silentMp3(5), decoderName = "c2.wcai.nonexistent")
        assertNull(r)
    }

    @Test
    fun 连续多次解码成功且诊断更新() {
        // 资源释放回归：连续 5 次解码全部成功（若 codec/线程泄漏，后续解码会因资源耗尽失败或超时）
        repeat(5) { i ->
            val r = VoiceWav.decodeMp3ToPcm(silentMp3(5))
            assertNotNull("第 ${i + 1} 次解码失败: " + VoiceWav.lastDiag, r)
        }
        assertTrue(VoiceWav.lastDiag.contains("eos=true"))
    }

    @Test
    fun 同一静音夹具连续快速解码三次() {
        val fixture = silentMp3(5)
        repeat(3) { i ->
            val result = VoiceWav.decodeMp3ToPcm(fixture)
            assertNotNull("第 ${i + 1} 次解码应成功: " + VoiceWav.lastDiag, result)
        }
    }

    @Test
    fun 真实微信语音转码产物解码成功() {
        val fixture = realFixture()
        assumeTrue("缺少真实语音夹具（adb push <mp3> /data/local/tmp/wcai_voicewav_test.mp3），跳过", fixture != null)
        val r = VoiceWav.decodeMp3ToPcm(fixture!!, maxSeconds = 60)
        assertNotNull("真实 silkToMp3 产物（MPEG-2 低采样率）应解码成功: " + VoiceWav.lastDiag, r)
        val (pcm, sr, ch) = r!!
        assertTrue("采样率合法: $sr", sr in 4000..48000)
        assertTrue("声道合法: $ch", ch in 1..2)
        assertEquals("块对齐", 0, pcm.size % (ch * 2))
        val durationMs = pcm.size * 1000L / (sr * ch * 2)
        assertTrue("时长合理（0<${durationMs}ms<=60s）", durationMs in 1..60_000)
    }
}
