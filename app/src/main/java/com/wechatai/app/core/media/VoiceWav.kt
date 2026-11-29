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
 * 纯 JVM 可测部分：[pcmToWav]（RIFF/WAVE 头 + 16-bit PCM）。
 * MediaCodec 解码（[decodeMp3ToPcm]）仅真机可用，失败抛异常由调用方回落。
 */
object VoiceWav {
    private const val CODE_EOS = 0
    private const val CODE_ERROR = 1

    /** 临时诊断（2026-11-29）：最近一次 decode 的回调统计（验证后移除） */
    @Volatile
    var lastDiag: String = ""
        private set

    /** mp3 文件 → PCM 字节（16-bit）；返回 (pcm, sampleRate, channels)。真机/模拟器专用（async callback 模式，Android 12+ 可靠）。 */
    fun decodeMp3ToPcm(mp3File: File, decoderName: String? = null): Triple<ByteArray, Int, Int>? {
        val size = mp3File.length()
        if (size <= 0 || size > 2_000_000L) return null
        val extractor = android.media.MediaExtractor()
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
            val codec = if (decoderName != null) {
                android.util.Log.i("VoiceWav", "trying decoder: " + decoderName)
                android.media.MediaCodec.createByCodecName(decoderName)
            } else {
                android.media.MediaCodec.createDecoderByType(mime)
            }
            val out = ByteArrayOutputStream()
            var sampleRate = format.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT)
            val outputs = java.util.concurrent.LinkedBlockingQueue<Int>()
            val errorRef = java.util.concurrent.atomic.AtomicReference<Throwable?>()
            val eosOut = java.util.concurrent.atomic.AtomicBoolean(false)
            // 回调线程隔离：IO 线程无 Looper 时 MediaCodec 会回退主 Looper（阻塞主线程）
            val handlerThread = android.os.HandlerThread("VoiceWavDecode")
            handlerThread.start()
            val closed = java.util.concurrent.atomic.AtomicBoolean(false)
            val callback = object : android.media.MediaCodec.Callback() {
                override fun onInputBufferAvailable(codec: android.media.MediaCodec, index: Int) {
                    if (closed.get()) return
                    try {
                        val ibuf = codec.getInputBuffer(index) ?: return
                        ibuf.clear()
                        val sampleSize = extractor.readSampleData(ibuf, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(index, 0, 0, 0, android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        } else {
                            codec.queueInputBuffer(index, 0, sampleSize, extractor.sampleTime, 0)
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

            var deadline = System.currentTimeMillis() + 10_000L
            while (!eosOut.get() && System.currentTimeMillis() < deadline) {
                when (outputs.poll(500L, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                    CODE_EOS -> {}
                    CODE_ERROR -> break
                    null -> continue
                }
            }
            closed.set(true)
            try { codec.stop() } catch (_: Throwable) {}
            try { codec.release() } catch (_: Throwable) {}
            handlerThread.quitSafely()
            val err = errorRef.get()
            lastDiag = (decoderName ?: "auto") + " sr=" + sampleRate + " ch=" + channels + " pcm=" + out.size() + "B err=" + (err?.toString() ?: "none")
            if (err != null) {
                android.util.Log.e("VoiceWav", "decode failed: " + err)
                return null
            }
            val pcm = out.toByteArray()
            if (pcm.isEmpty()) {
                lastDiag = lastDiag + " pcm_empty"
                return null
            }
            Triple(pcm, sampleRate, channels)
        } catch (t: Throwable) {
            android.util.Log.e("VoiceWav", "decode failed: " + t)
            null
        } finally {
            try { extractor.release() } catch (_: Throwable) {}
        }
    }

    /** mp3 文件 → WAV 字节（16-bit PCM）；解码失败返回 null。按设备可用解码器逐一尝试。 */
    fun decodeMp3ToWav(mp3File: File): ByteArray? {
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
            val r = decodeMp3ToPcm(mp3File, name)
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
