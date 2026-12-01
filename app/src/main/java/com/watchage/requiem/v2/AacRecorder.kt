package com.watchage.requiem.v2

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File

/** Records 48 kHz stereo 16-bit PCM into an AAC .m4a (spec heartbeat-requiem-v2 HRV2-4). */
class AacRecorder(private val file: File) {
    companion object { const val RATE = 48_000; const val CHANNELS = 2 }

    private val codec: MediaCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    private val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private var track = -1
    private var muxing = false
    private var ptsUs = 0L
    private val info = MediaCodec.BufferInfo()

    init {
        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, CHANNELS).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 65_536)
        }
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
    }

    fun write(pcm: ByteArray) {
        var off = 0
        while (off < pcm.size) {
            val i = codec.dequeueInputBuffer(10_000)
            if (i >= 0) {
                val buf = codec.getInputBuffer(i) ?: break
                buf.clear()
                val n = minOf(buf.remaining(), pcm.size - off)
                buf.put(pcm, off, n)
                codec.queueInputBuffer(i, 0, n, ptsUs, 0)
                ptsUs += n / (2L * CHANNELS) * 1_000_000L / RATE
                off += n
            }
            drain(false)
        }
    }

    /** Ends the stream and closes the file. */
    fun finish() {
        var tries = 0
        while (tries++ < 100) {
            val i = codec.dequeueInputBuffer(10_000)
            if (i >= 0) { codec.queueInputBuffer(i, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM); break }
            drain(false)
        }
        drain(true)
        runCatching { codec.stop() }; codec.release()
        runCatching { if (muxing) muxer.stop() }; runCatching { muxer.release() }
    }

    /** Stops without keeping the file. */
    fun abort() {
        runCatching { codec.stop() }; runCatching { codec.release() }
        runCatching { muxer.release() }
        file.delete()
    }

    private fun drain(untilEnd: Boolean) {
        var idle = 0
        while (true) {
            val o = codec.dequeueOutputBuffer(info, if (untilEnd) 10_000 else 0)
            when {
                o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { track = muxer.addTrack(codec.outputFormat); muxer.start(); muxing = true }
                o >= 0 -> {
                    val b = codec.getOutputBuffer(o)
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (b != null && info.size > 0 && muxing) {
                        b.position(info.offset); b.limit(info.offset + info.size)
                        muxer.writeSampleData(track, b, info)
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
                o == MediaCodec.INFO_TRY_AGAIN_LATER -> { if (!untilEnd || ++idle > 200) return }
            }
        }
    }
}
