package com.watchage.requiem.v2

import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.watchage.core.night.NightAnalysis
import java.io.File
import java.nio.ByteBuffer

/**
 * Exports the cached piece as a 1080x1920 MP4 (spec heartbeat-requiem-v2 HRV2-6): H.264 video drawn from the same
 * scene code into a MediaCodec input surface, with the cached AAC copied in unchanged and muxed by MediaMuxer.
 * Frames are posted at 30 fps in real time, because a surface frame takes the time it is posted as its timestamp,
 * so the export takes about as long as the piece (90 s). Call from a background thread.
 */
object VideoExporter {
    const val WIDTH = 1080
    const val HEIGHT = 1920
    const val FPS = 30
    const val TAG = "Hauntspan \u00B7 music by Lyria (AI)"

    fun export(
        analysis: NightAnalysis,
        audio: File,
        out: File,
        end: EndInfo,
        labelFont: Typeface?,
        titleFont: Typeface?,
        pieceSeconds: Int,
        beats: DoubleArray = DoubleArray(0),
        onProgress: (Float) -> Unit = {}
    ): Boolean {
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        val extractor = MediaExtractor()
        return try {
            out.parentFile?.mkdirs(); out.delete()
            extractor.setDataSource(audio.path)
            val aIdx = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            extractor.selectTrack(aIdx)

            val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, WIDTH, HEIGHT).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, 6_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).also { encoder = it }
            enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = enc.createInputSurface()
            enc.start()
            val mux = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also { muxer = it }
            val audioTrack = mux.addTrack(extractor.getTrackFormat(aIdx))
            var videoTrack = -1
            var muxing = false
            var firstPts = -1L
            val info = MediaCodec.BufferInfo()

            fun drain(untilEnd: Boolean) {
                var idle = 0
                while (true) {
                    val o = enc.dequeueOutputBuffer(info, if (untilEnd) 10_000 else 0)
                    when {
                        o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { videoTrack = mux.addTrack(enc.outputFormat); mux.start(); muxing = true }
                        o >= 0 -> {
                            val b = enc.getOutputBuffer(o)
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                            if (b != null && info.size > 0 && muxing) {
                                if (firstPts < 0) firstPts = info.presentationTimeUs
                                info.presentationTimeUs -= firstPts
                                b.position(info.offset); b.limit(info.offset + info.size)
                                mux.writeSampleData(videoTrack, b, info)
                            }
                            enc.releaseOutputBuffer(o, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                        }
                        o == MediaCodec.INFO_TRY_AGAIN_LATER -> { if (!untilEnd || ++idle > 300) return }
                    }
                }
            }

            val drawScope = CanvasDrawScope()
            val frames = pieceSeconds * FPS
            val clock = BeatClock(beats) { 0.0 }
            val t0 = SystemClock.elapsedRealtime()
            for (i in 0 until frames) {
                val wait = t0 + i * 1000L / FPS - SystemClock.elapsedRealtime()
                if (wait > 0) Thread.sleep(wait)
                val canvas = surface.lockHardwareCanvas()
                try {
                    val sec = i / FPS.toFloat()
                    val input = SceneInput(
                        analysis = analysis, progress = i / (frames - 1f), timeSec = sec, reduced = false,
                        labelFont = labelFont, titleFont = titleFont, tag = TAG,
                        end = if (i >= frames - 3 * FPS) end else null,
                        pulse = clock.pulse(sec.toDouble()), spinDeg = (sec * SpinState.SPEED) % 360f
                    )
                    drawScope.draw(Density(1f), LayoutDirection.Ltr, Canvas(canvas), Size(WIDTH.toFloat(), HEIGHT.toFloat())) { drawRequiemScene(input) }
                } finally { surface.unlockCanvasAndPost(canvas) }
                drain(false)
                if (i % FPS == 0) onProgress(i / frames.toFloat())
            }
            enc.signalEndOfInputStream()
            drain(true)

            // the cached AAC goes in unchanged
            val buf = ByteBuffer.allocate(256 * 1024)
            val ai = MediaCodec.BufferInfo()
            while (true) {
                buf.clear()
                val n = extractor.readSampleData(buf, 0)
                if (n < 0) break
                ai.set(0, n, extractor.sampleTime, if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                mux.writeSampleData(audioTrack, buf, ai)
                extractor.advance()
            }
            surface.release()
            onProgress(1f)
            true
        } catch (_: Exception) {
            out.delete(); false
        } finally {
            runCatching { encoder?.stop() }; runCatching { encoder?.release() }
            runCatching { muxer?.stop() }; runCatching { muxer?.release() }
            extractor.release()
        }
    }
}
