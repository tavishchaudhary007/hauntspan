package com.watchage.futureself.lab

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.sqrt

/**
 * Records the voice sample and the consent line as 24 kHz mono PCM16 WAV in app-private storage
 * (FR-C.1). [level] is the latest loudness (0..1) for the meter and the "speak up" check.
 */
class WavRecorder(private val rate: Int = 24_000) {
    @Volatile var level = 0f; private set
    @Volatile var seconds = 0.0; private set
    @Volatile private var running = false
    private var thread: Thread? = null
    private var loudSum = 0.0
    private var loudN = 0

    /** Mean loudness of the take (RMS of 20 ms windows). */
    val meanLevel: Double get() = if (loudN == 0) 0.0 else loudSum / loudN

    @SuppressLint("MissingPermission")   // the screen asks for RECORD_AUDIO first
    fun start(out: File): Boolean {
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return false
        val rec = AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate))
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return false }
        running = true; seconds = 0.0; loudSum = 0.0; loudN = 0
        rec.startRecording()
        thread = Thread({
            RandomAccessFile(out, "rw").use { f ->
                f.setLength(0); f.write(ByteArray(44))
                val buf = ShortArray(rate / 50)
                val bytes = ByteArray(buf.size * 2)
                var total = 0L
                while (running) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    var s = 0.0
                    for (i in 0 until n) { val v = buf[i]; s += (v / 32768.0) * (v / 32768.0); bytes[2 * i] = v.toInt().toByte(); bytes[2 * i + 1] = (v.toInt() shr 8).toByte() }
                    f.write(bytes, 0, n * 2)
                    total += n * 2
                    val rms = sqrt(s / n)
                    level = (rms * 6).toFloat().coerceIn(0f, 1f)
                    loudSum += rms; loudN++
                    seconds = total / 2.0 / rate
                }
                f.seek(0); f.write(wavHeader(total.toInt(), rate))
            }
            rec.stop(); rec.release()
        }, "lab-voice").apply { start() }
        return true
    }

    fun stop() { running = false; thread?.join(1000); thread = null; level = 0f }

    companion object {
        fun wavHeader(dataBytes: Int, rate: Int): ByteArray {
            val h = ByteArray(44)
            fun s(o: Int, t: String) { t.forEachIndexed { i, c -> h[o + i] = c.code.toByte() } }
            fun i32(o: Int, v: Int) { for (k in 0 until 4) h[o + k] = (v ushr (8 * k)).toByte() }
            fun i16(o: Int, v: Int) { h[o] = v.toByte(); h[o + 1] = (v ushr 8).toByte() }
            s(0, "RIFF"); i32(4, 36 + dataBytes); s(8, "WAVE"); s(12, "fmt "); i32(16, 16); i16(20, 1); i16(22, 1)
            i32(24, rate); i32(28, rate * 2); i16(32, 2); i16(34, 16); s(36, "data"); i32(40, dataBytes)
            return h
        }
    }
}

/**
 * Media3 ExoPlayer driven by a [PlaybackPlanner] (FR-C.3). The player's playlist mirrors the plan:
 * the current clip plus the answers queued after it, so clips follow each other gaplessly; the idle
 * loop repeats on its own. Clips are local files from [LabClipCache].
 */
class LabPlayer(context: Context, private val planner: PlaybackPlanner) {
    // Spec real-call-fixes RC-1.2: plain media (speaker or headphones), speech content. Focus is held once for the
    // whole call by LabController: two players asking for it would take it from each other and pause the voice.
    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setAudioAttributes(attributes(earpiece = false), false)
        .build().apply { volume = 1f }

    /**
     * User update: speaker off sends the voice down the voice-call stream (earpiece, or a headset); speaker on is plain
     * media. The caller switches the phone's call routing to match.
     */
    fun earpiece(on: Boolean) = player.setAudioAttributes(attributes(on), false)

    private fun attributes(earpiece: Boolean) = androidx.media3.common.AudioAttributes.Builder()
        .setUsage(if (earpiece) androidx.media3.common.C.USAGE_VOICE_COMMUNICATION else androidx.media3.common.C.USAGE_MEDIA)
        .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_SPEECH).build()
    /** Called on the main thread when an answer clip starts (index) or the turn returns to idle (-1). */
    var onClip: (Clip) -> Unit = {}

    init {
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) onClip(planner.ended())
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) show(planner.ended())
            }
        })
        show(planner.current)
    }

    private fun item(c: Clip) = MediaItem.Builder().setUri(Uri.fromFile(File(c.url))).setMediaId(c.url).build()

    /** Cuts to [c] now and lines up whatever the planner has queued after it. */
    fun show(c: Clip) {
        val items = listOf(c) + if (c is Clip.Idle) emptyList() else planner.upcoming.filter { it !is Clip.Idle }
        player.repeatMode = if (c is Clip.Idle) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        player.setMediaItems(items.map(::item))
        player.prepare(); player.play()
        onClip(c)
    }

    /** A new answer was queued: append it, or cut to it when we were idling. */
    fun queued() {
        val cur = planner.current
        if ((player.repeatMode == Player.REPEAT_MODE_ONE || planner.isThink(player.currentMediaItem?.mediaId)) && cur !is Clip.Idle && cur !is Clip.Think) { show(cur); return }
        val have = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }.toSet()
        planner.upcoming.filter { it.url !in have }.forEach { player.addMediaItem(item(it)) }
    }

    /** A new answer replaced the queued rest of the old one (PlaybackPlanner.nextAnswer): drop those items, keep the clip on screen. */
    fun dropQueued() {
        val keep = planner.upcoming.map { it.url }.toSet()
        for (i in player.mediaItemCount - 1 downTo player.currentMediaItemIndex + 1) {
            if (player.getMediaItemAt(i).mediaId !in keep) player.removeMediaItem(i)
        }
    }

    fun release() = player.release()

    /** The current clip's file and the position in it (ms), on the main thread: the lab call's caption clock. */
    fun clipUrl(): String? = player.currentMediaItem?.mediaId
    fun positionMs(): Long = player.currentPosition
    fun durationMs(): Long = player.duration.takeIf { it > 0 } ?: -1L
}
