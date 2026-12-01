package com.watchage.requiem

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack

/**
 * Plays the rendered piece with an [AudioTrack] holding the whole buffer (spec heartbeat-requiem HR-4.1).
 * Media usage; asks for audio focus and pauses if it is lost; pauses when headphones are unplugged.
 * Call from the main thread.
 */
class RequiemPlayer(private val context: Context, private val onPausedByTheSystem: () -> Unit) {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()
    private var track: AudioTrack? = null
    private var frames = 0
    private var focus: AudioFocusRequest? = null
    private var noisyRegistered = false

    var playing = false
        private set

    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) { pause(); onPausedByTheSystem() }
        }
    }

    fun load(pcm: ShortArray) {
        release()
        frames = pcm.size
        val t = AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(
                AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RequiemConstants.SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
            )
            .setBufferSizeInBytes(pcm.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        t.write(pcm, 0, pcm.size)
        track = t
    }

    val loaded: Boolean get() = track != null

    fun play() {
        val t = track ?: return
        if (!takeFocus()) return
        t.play()
        playing = true
        registerNoisy()
    }

    fun pause() {
        track?.pause()
        playing = false
        unregisterNoisy()
        dropFocus()
    }

    /** Starts again from the beginning. */
    fun restart() {
        val t = track ?: return
        runCatching { t.stop() }
        t.reloadStaticData()
        play()
    }

    /** Seconds played so far. When the end is reached the player stops itself and returns to the start. */
    fun positionSeconds(): Double {
        val t = track ?: return 0.0
        val pos = t.playbackHeadPosition
        if (playing && pos >= frames - 64) {
            runCatching { t.stop() }
            t.reloadStaticData()
            playing = false
            unregisterNoisy()
            dropFocus()
            return 0.0
        }
        return pos.toDouble() / RequiemConstants.SAMPLE_RATE
    }

    fun release() {
        playing = false
        unregisterNoisy()
        dropFocus()
        track?.let { runCatching { it.stop() }; it.release() }
        track = null
    }

    private fun takeFocus(): Boolean {
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    pause(); onPausedByTheSystem()
                }
            }
            .build()
        val ok = audio.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (ok) focus = req
        return ok
    }

    private fun dropFocus() {
        focus?.let { audio.abandonAudioFocusRequest(it) }
        focus = null
    }

    private fun registerNoisy() {
        if (noisyRegistered) return
        context.registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        noisyRegistered = true
    }

    private fun unregisterNoisy() {
        if (!noisyRegistered) return
        runCatching { context.unregisterReceiver(noisy) }
        noisyRegistered = false
    }
}
