package com.watchage.futureself.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.watchage.futureself.LipSync
import java.io.File
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import kotlin.math.sqrt

/**
 * The microphone for a call (spec future-self-call FS-5.3): 16 kHz mono PCM16, voice-communication
 * source with echo cancellation and noise suppression. Calls [onChunk] with 20 ms of audio and
 * [onSpeaking] when the user's voice level crosses a threshold (for the listening nod).
 */
class MicStream(private val onChunk: (ShortArray, Int) -> Unit, private val onSpeaking: (Boolean) -> Unit) {
    private var record: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    @Volatile private var running = false
    private var thread: Thread? = null

    @SuppressLint("MissingPermission")   // the screen checks RECORD_AUDIO before starting
    fun start(rate: Int = 16_000): Boolean {
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return false
        val r = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate / 5 * 2))
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); return false }
        if (AcousticEchoCanceler.isAvailable()) aec = AcousticEchoCanceler.create(r.audioSessionId)?.apply { enabled = true }
        if (NoiseSuppressor.isAvailable()) ns = NoiseSuppressor.create(r.audioSessionId)?.apply { enabled = true }
        record = r
        running = true
        r.startRecording()
        thread = Thread({
            val buf = ShortArray(rate / 50)
            var speaking = false
            while (running) {
                val n = r.read(buf, 0, buf.size)
                if (n <= 0) continue
                onChunk(buf, n)
                var s = 0.0
                for (i in 0 until n) { val v = buf[i] / 32768.0; s += v * v }
                val loud = sqrt(s / n) > 0.03
                if (loud != speaking) { speaking = loud; onSpeaking(loud) }
            }
        }, "future-self-mic").apply { start() }
        return true
    }

    fun stop() {
        running = false
        thread?.join(300); thread = null
        record?.let { runCatching { it.stop() }; it.release() }; record = null
        aec?.release(); aec = null; ns?.release(); ns = null
    }
}

/**
 * Plays PCM16 mono through AudioTrack and feeds the same buffers to [lipSync] as they are written
 * (FS-4.1, FS-5.3). [flush] drops queued audio when the user barges in.
 */
class PcmPlayer(private val rate: Int, val lipSync: LipSync, media: Boolean = false) {
    private val queue = LinkedBlockingQueue<ShortArray>()
    private val track: AudioTrack
    @Volatile private var running = true
    private val thread: Thread
    /** True while audio is queued or playing. */
    @Volatile var speaking = false
        private set

    init {
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        track = AudioTrack.Builder()
            // The lab call plays as media (spec real-call-fixes RC-1.2); the on-device call stays a voice call.
            .setAudioAttributes(AudioAttributes.Builder().setUsage(if (media) AudioAttributes.USAGE_MEDIA else AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(min, rate / 10 * 2))   // about 100 ms, so the mouth stays close to the sound
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track.play()
        thread = Thread({
            while (running) {
                val chunk = runCatching { queue.poll(60, java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrNull()
                if (chunk == null) { if (speaking) { speaking = false }; lipSync.silence(); continue }
                speaking = true
                // Write in 20 ms slices so the analyser moves with playback.
                val slice = rate / 50
                var off = 0
                while (off < chunk.size && running) {
                    val n = minOf(slice, chunk.size - off)
                    track.write(chunk, off, n)
                    lipSync.feed(chunk, off, n)
                    off += n
                }
            }
        }, "future-self-player").apply { start() }
    }

    fun enqueue(pcm: ShortArray) { enqueuedFrames += pcm.size; queue.offer(pcm) }

    /** Frames handed to this player since the last [flush]: where the next chunk will sound on the clock. */
    @Volatile var enqueuedFrames = 0L
        private set

    /** The playback clock in ms (frames actually played since the last flush), for word-timed captions. */
    fun playedMs(): Long = runCatching { (track.playbackHeadPosition.toLong() and 0xFFFFFFFFL) * 1000L / rate }.getOrDefault(0L)

    fun enqueuedMs(): Long = enqueuedFrames * 1000L / rate

    fun flush() {
        queue.clear()
        enqueuedFrames = 0
        runCatching { track.pause(); track.flush(); track.play() }
        lipSync.silence()
    }

    fun release() {
        running = false
        thread.join(300)
        queue.clear()
        runCatching { track.stop() }
        track.release()
    }
}

/**
 * Offline voice (FS-7.1): Android TextToSpeech renders the line to a WAV in the cache, which then plays
 * through a [PcmPlayer] so the same lip sync moves the mouth. Pitch about 0.85, rate about 0.9.
 */
class OfflineVoice(context: Context, private val media: Boolean = false, private val onReady: (Boolean) -> Unit) {
    private val cache = File(context.cacheDir, "future_self_tts.wav")
    private var ready = false
    private var player: PcmPlayer? = null
    var lipSync: LipSync? = null
        private set
    private val tts: TextToSpeech = TextToSpeech(context) { status ->
        ready = status == TextToSpeech.SUCCESS
        if (ready) { tts.language = Locale.getDefault(); tts.setPitch(0.85f); tts.setSpeechRate(0.9f) }
        onReady(ready)
    }

    fun speak(text: String, onLipSync: (LipSync) -> Unit) = speak(text, onLipSync) { }

    /**
     * Speaks [text]; [onWords] gets each word's time in the clip (spec future-self-live-captions LC-1.1) from the
     * engine's onRangeStart frames, or the estimate when the engine gives none. Times follow [positionMs].
     */
    fun speak(text: String, onLipSync: (LipSync) -> Unit, onWords: (List<com.watchage.futureself.CaptionWord>) -> Unit) {
        if (!ready) return
        val ranges = java.util.Collections.synchronizedList(ArrayList<Triple<Int, Int, Long>>())
        var rangeRate = 0
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onBeginSynthesis(id: String?, sampleRateInHz: Int, audioFormat: Int, channelCount: Int) { rangeRate = sampleRateInHz }
            override fun onRangeStart(id: String?, start: Int, end: Int, frame: Int) {
                val r = if (rangeRate > 0) rangeRate else 22_050
                ranges += Triple(start, end, frame * 1000L / r)
            }
            @Deprecated("old API") override fun onError(id: String?) {}
            override fun onDone(id: String?) {
                val (rate, pcm) = readWav(cache) ?: return
                player?.release()
                val ls = LipSync(sampleRate = rate)
                lipSync = ls
                onLipSync(ls)
                val dur = pcm.size * 1000L / rate
                val words = if (ranges.isNotEmpty()) com.watchage.futureself.WordTimings.fromRanges(text, ranges.toList(), dur)
                    else com.watchage.futureself.WordTimings.estimate(text, dur, envelope = com.watchage.futureself.WordTimings.envelope(pcm, rate))
                player = PcmPlayer(rate, ls, media).also { it.enqueue(pcm) }
                onWords(words)
            }
        })
        tts.synthesizeToFile(text, Bundle(), cache, "line")
    }

    /** The current line's playback clock in ms. */
    fun positionMs(): Long = player?.playedMs() ?: 0L

    /** Stops speaking now (hang-up stops audio before anything is released). */
    fun stop() { player?.flush(); runCatching { tts.stop() } }

    fun release() {
        player?.release(); player = null
        tts.stop(); tts.shutdown()
        cache.delete()
    }

    companion object {
        /** A PCM16 mono WAV: (sample rate, samples), or null. */
        fun readWav(f: File): Pair<Int, ShortArray>? = runCatching {
            val b = f.readBytes()
            fun i32(o: Int) = (b[o].toInt() and 255) or ((b[o + 1].toInt() and 255) shl 8) or ((b[o + 2].toInt() and 255) shl 16) or ((b[o + 3].toInt() and 255) shl 24)
            fun i16(o: Int) = (b[o].toInt() and 255) or ((b[o + 1].toInt() and 255) shl 8)
            var pos = 12; var rate = 0; var channels = 1; var data: ShortArray? = null
            while (pos + 8 <= b.size) {
                val id = String(b, pos, 4); val len = i32(pos + 4)
                if (id == "fmt ") { channels = i16(pos + 10); rate = i32(pos + 12) }
                if (id == "data") {
                    val n = minOf(len, b.size - pos - 8) / 2 / channels
                    data = ShortArray(n) { k -> i16(pos + 8 + k * 2 * channels).toShort() }
                    break
                }
                pos += 8 + len + (len and 1)
            }
            if (rate <= 0 || data == null) null else rate to data
        }.getOrNull()
    }
}
