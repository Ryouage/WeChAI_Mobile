package com.wechatai.app.core.media

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 语音 ASR（2026-11-29）：mp3 → PCM（Android MediaCodec）→ WAV 字节。
 *
 * 背景：WA silkToMp3 产出 MPEG-2 低采样率 mp3，部分 ASR 服务（实测 SiliconFlow）
 * 服务端解码该类 mp3 返回空 500，但 WAV 均正常。Android MediaCodec 原生支持 mp3 解码，
 * 因此在上传前统一转 WAV（16-bit PCM），与具体 ASR 服务解耦。
 *
 * codec/extractor/回调线程统一由 finally 释放（顺序：
 * closed 置位 → quitSafely → 限时 join → stop → release → extractor.release）；
 * 使用单一单调总期限（多解码器回退共享，[decodeMp3ToWav] 计算一次）；只有收到 EOS 才算成功
 * （超时的部分输出不再当作可用结果）；校验实际 PCM 编码（仅接受 16-bit）与块对齐，
 * 并按 maxSeconds 与硬字节预算 [MAX_PCM_BYTES] 限制解码输出（超限即失败回落占位）。
 *
 * 纯 JVM 可测部分：[pcmToWav]（RIFF/WAVE 头 + 16-bit PCM）。
 * MediaCodec 解码（[decodeMp3ToPcm]）仅真机可用，失败返回 null 由调用方回落。
 */
object VoiceWav {
    private const val CODE_EOS = 0
    private const val CODE_ERROR = 1

    /** PCM 总字节硬上限（约 32MB；16kHz/单声道/16-bit 约 17 分钟），防止解码输出无界增长 */
    private const val MAX_PCM_BYTES = 32_000_000L

    /** 单次转码总期限（毫秒）；[decodeMp3ToWav] 的多个解码器回退共享同一期限 */
    private const val TOTAL_TIMEOUT_MS = 20_000L

    /** MediaFormat.KEY_PCM_ENCODING 的 16-bit 取值（android.media.AudioFormat.ENCODING_PCM_16BIT） */
    private const val ENCODING_PCM_16BIT = 2

    /** 临时诊断（2026-11-29）：最近一次 decode 的回调统计（验证后移除） */
    @Volatile
    var lastDiag: String = ""
        private set

    /** 单调时钟（毫秒），不受系统时间调整影响，用于总期限计算 */
    private fun monoNow(): Long = System.nanoTime() / 1_000_000L

    /**
     * mp3 文件 → PCM 字节（16-bit）；返回 (pcm, sampleRate, channels)。真机/模拟器专用（async callback 模式）。
     * @param deadlineAt 单调总期限（[monoNow] 时间轴）；超时且未收到 EOS 判定失败
     * @param maxSeconds 按 ASR 配置限制解码时长（换算为 PCM 字节预算，与 [MAX_PCM_BYTES] 取小）
     */
    fun decodeMp3ToPcm(
        mp3File: File,
        decoderName: String? = null,
        deadlineAt: Long = monoNow() + TOTAL_TIMEOUT_MS,
        maxSeconds: Int = 60,
    ): Triple<ByteArray, Int, Int>? {
        val size = mp3File.length()
        if (size <= 0 || size > 2_000_000L) return null
        val extractor = android.media.MediaExtractor()
        var codec: android.media.MediaCodec? = null
        var handlerThread: android.os.HandlerThread? = null
        val closed = java.util.concurrent.atomic.AtomicBoolean(false)
        return try {
            extractor.setDataSource(mp3File.absolutePath)
            var trackIndex = -1
            var format: android.media.MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if (f.getString(android.media.MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    trackIndex = i; format = f; break
                }
            }
            if (trackIndex < 0 || format == null) return null
            extractor.selectTrack(trackIndex)
            val mime = format.getString(android.media.MediaFormat.KEY_MIME)!!
            codec = if (decoderName != null) {
                android.util.Log.i("VoiceWav", "trying decoder: " + decoderName)
                android.media.MediaCodec.createByCodecName(decoderName)
            } else {
                android.media.MediaCodec.createDecoderByType(mime)
            }
            val out = ByteArrayOutputStream()
            var sampleRate = format.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT)
            // 实际 PCM 编码（缺省视为 16-bit）；非 16-bit 直接判定失败（WAV 头固定 PCM16）
            var pcmEncoding = if (format.containsKey(android.media.MediaFormat.KEY_PCM_ENCODING)) {
                format.getInteger(android.media.MediaFormat.KEY_PCM_ENCODING)
            } else {
                ENCODING_PCM_16BIT
            }
            val maxSec = maxSeconds.coerceIn(1, 600)
            // 字节预算 = min(maxSeconds 换算, 硬上限)；采样率/声道数变化时在 onOutputFormatChanged 重算
            var budget = minOf(maxSec.toLong() * sampleRate * channels * 2, MAX_PCM_BYTES)
            val outputs = java.util.concurrent.LinkedBlockingQueue<Int>()
            val errorRef = java.util.concurrent.atomic.AtomicReference<Throwable?>()
            val eosOut = java.util.concurrent.atomic.AtomicBoolean(false)
            val overBudget = java.util.concurrent.atomic.AtomicBoolean(false)
            // 回调线程隔离：IO 线程无 Looper 时 MediaCodec 会回退主 Looper（阻塞主线程）
            handlerThread = android.os.HandlerThread("VoiceWavDecode")
            handlerThread.start()
            val callback = object : android.media.MediaCodec.Callback() {
                override fun onInputBufferAvailable(codec: android.media.MediaCodec, index: Int) {
                    if (closed.get()) return
                    try {
                        val ibuf = codec.getInputBuffer(index) ?: return
                        ibuf.clear()
                        // 每次访问 extractor 前检查，收窄收尾竞态窗口。检查与原生调用仍非原子操作。
                        if (closed.get()) return
                        val sampleSize = extractor.readSampleData(ibuf, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(index, 0, 0, 0, android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        } else {
                            if (closed.get()) return
                            val sampleTime = extractor.sampleTime
                            codec.queueInputBuffer(index, 0, sampleSize, sampleTime, 0)
                            if (closed.get()) return
                            extractor.advance()
                        }
                    } catch (t: Throwable) {
                        errorRef.set(t)
                        outputs.offer(CODE_ERROR)
                    }
                }
                override fun onOutputBufferAvailable(codec: android.media.MediaCodec, index: Int, info: android.media.MediaCodec.BufferInfo) {
                    if (closed.get()) return
                    try {
                        if (info.size > 0) {
                            // P1-N3：预算校验——累计输出超限即失败（不再继续写入/解码）
                            if (out.size().toLong() + info.size > budget) {
                                overBudget.set(true)
                                try { codec.releaseOutputBuffer(index, false) } catch (_: Throwable) {}
                                outputs.offer(CODE_ERROR)
                                return
                            }
                            val obuf = codec.getOutputBuffer(index) ?: return
                            obuf.position(info.offset)
                            obuf.limit(info.offset + info.size)
                            val piece = ByteArray(info.size)
                            obuf.get(piece)
                            out.write(piece)
                        }
                        codec.releaseOutputBuffer(index, false)
                        if (info.flags and android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            eosOut.set(true)
                            outputs.offer(CODE_EOS)
                        }
                    } catch (t: Throwable) {
                        errorRef.set(t)
                        eosOut.set(true)
                        outputs.offer(CODE_ERROR)
                    }
                }
                override fun onOutputFormatChanged(codec: android.media.MediaCodec, of: android.media.MediaFormat) {
                    sampleRate = of.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE)
                    channels = of.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT)
                    pcmEncoding = if (of.containsKey(android.media.MediaFormat.KEY_PCM_ENCODING)) {
                        of.getInteger(android.media.MediaFormat.KEY_PCM_ENCODING)
                    } else {
                        ENCODING_PCM_16BIT
                    }
                    budget = minOf(maxSec.toLong() * sampleRate * channels * 2, MAX_PCM_BYTES)
                }
                override fun onError(codec: android.media.MediaCodec, e: android.media.MediaCodec.CodecException) {
                    errorRef.set(e)
                    eosOut.set(true)
                    outputs.offer(CODE_ERROR)
                }
            }
            codec.setCallback(callback, android.os.Handler(handlerThread.looper))
            codec.configure(format, null, null, 0)
            codec.start()

            // P1-N3：单一单调总期限；EOS 是唯一的成功出口
            while (!eosOut.get()) {
                val remain = deadlineAt - monoNow()
                if (remain <= 0 || overBudget.get()) break
                when (outputs.poll(minOf(remain, 500L), java.util.concurrent.TimeUnit.MILLISECONDS)) {
                    CODE_EOS -> {}
                    CODE_ERROR -> break
                    null -> continue
                }
            }
            val err = errorRef.get()
            val blockAlign = channels * 2
            lastDiag = (decoderName ?: "auto") + " sr=" + sampleRate + " ch=" + channels +
                " enc=" + pcmEncoding + " pcm=" + out.size() + "B eos=" + eosOut.get() +
                " err=" + (err?.toString() ?: "none")
            val pcm = out.toByteArray()
            when {
                err != null -> {
                    android.util.Log.e("VoiceWav", "decode failed: " + err)
                    return null
                }
                overBudget.get() -> {
                    lastDiag += " over_budget"
                    return null
                }
                // P1-N3：超时未到 EOS 的部分输出判定失败（旧实现会把截断音频当成功上传）
                !eosOut.get() -> {
                    lastDiag += " timeout_no_eos"
                    return null
                }
                pcmEncoding != ENCODING_PCM_16BIT -> {
                    lastDiag += " bad_pcm_encoding"
                    return null
                }
                sampleRate <= 0 || channels <= 0 -> {
                    lastDiag += " bad_format"
                    return null
                }
                pcm.isEmpty() -> {
                    lastDiag += " pcm_empty"
                    return null
                }
                // 样本数完整性：16-bit 块对齐（不足一块的残缺尾巴拒绝）
                pcm.size % blockAlign != 0 -> {
                    lastDiag += " pcm_unaligned"
                    return null
                }
                else -> Triple(pcm, sampleRate, channels)
            }
        } catch (t: Throwable) {
            android.util.Log.e("VoiceWav", "decode failed: " + t)
            null
        } finally {
            // 先等待正在执行的回调退出，再释放 codec 和 extractor。设备复跑待下次真机窗口。
            closed.set(true)
            try {
                handlerThread?.quitSafely()
                // 等待上限为 2 秒。若超时或被中断，仍尽力释放，未退出的回调可能与释放并发。
                handlerThread?.join(2_000L)
            } catch (t: Throwable) {
                if (t is InterruptedException) Thread.currentThread().interrupt()
            }
            try { codec?.stop() } catch (_: Throwable) {}
            try { codec?.release() } catch (_: Throwable) {}
            try { extractor.release() } catch (_: Throwable) {}
        }
    }

    /**
     * mp3 文件 → WAV 字节（16-bit PCM）；解码失败返回 null。
     * 按设备可用解码器逐一尝试，**所有回退共享同一总期限**（P1-N3）。
     */
    fun decodeMp3ToWav(mp3File: File, maxSeconds: Int = 60, timeoutMs: Long = TOTAL_TIMEOUT_MS): ByteArray? {
        val deadlineAt = monoNow() + timeoutMs.coerceIn(1, TOTAL_TIMEOUT_MS)
        val names = mutableListOf<String>()
        try {
            val list = android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS)
            for (info in list.codecInfos) {
                if (info.isEncoder) continue
                for (t in info.supportedTypes) {
                    if (t == "audio/mpeg") { names.add(info.name); break }
                }
            }
        } catch (_: Throwable) {}
        for (name in names) {
            if (monoNow() >= deadlineAt) break
            val r = decodeMp3ToPcm(mp3File, name, deadlineAt, maxSeconds)
            if (r != null) return pcmToWav(r.first, r.second, r.third)
        }
        return null
    }

    /** 16-bit PCM → WAV 字节（RIFF 头 + fmt + data；纯 JVM，可单测）。 */
    fun pcmToWav(pcm: ByteArray, sampleRate: Int, channels: Int): ByteArray {
        val bitsPerSample = 16
        val blockAlign = channels * bitsPerSample / 8
        val byteRate = sampleRate * blockAlign
        val total = 36 + pcm.size
        val buf = ByteBuffer.allocate(44 + pcm.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(total)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)
        buf.putShort(1.toShort())               // PCM
        buf.putShort(channels.toShort())
        buf.putInt(sampleRate)
        buf.putInt(byteRate)
        buf.putShort(blockAlign.toShort())
        buf.putShort(bitsPerSample.toShort())
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(pcm.size)
        buf.put(pcm)
        return buf.array()
    }
}
