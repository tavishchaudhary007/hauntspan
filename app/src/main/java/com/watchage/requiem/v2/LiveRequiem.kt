package com.watchage.requiem.v2

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import com.watchage.core.night.ConnectGate
import com.watchage.core.night.RequiemV2
import com.watchage.core.night.ScoreUpdate
import com.watchage.core.night.SessionGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.Executors

enum class LivePhase { CONNECTING, LIVE, FINISHED, FAILED }

/**
 * One live Lyria session (spec heartbeat-requiem-v2 HRV2-4): streams 48 kHz stereo PCM to an [AudioTrack] while
 * recording it to [outFile] (AAC). The file only appears when all 90 s arrived. After 10 s without audio the
 * session fails so the caller can use the offline synth. [guard] makes a second start a no-op.
 */
class LiveRequiem(
    http: OkHttpClient,
    url: String,
    token: String,
    private val updates: List<ScoreUpdate>,
    private val outFile: File,
    private val guard: SessionGuard,
    /** The heart pulse mixed into every chunk before the speaker and the recorder (RQ-2.1). */
    private val pulse: PulseMixer,
    private val onPhase: (LivePhase) -> Unit
) {
    private companion object { const val BYTES_PER_SEC = AacRecorder.RATE * AacRecorder.CHANNELS * 2 }
    private val total = BYTES_PER_SEC.toLong() * com.watchage.core.night.HeartMusic.PIECE_SECONDS

    private val client = LyriaClient(http, url, token)
    private val gate = ConnectGate()
    private val io = Executors.newSingleThreadExecutor()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private var track: AudioTrack? = null
    private var recorder: AacRecorder? = null
    private val temp = File(outFile.path + ".tmp")
    @Volatile private var bytes = 0L
    @Volatile private var done = false
    @Volatile private var started = false

    /** Seconds of the piece that reached the speaker so far. */
    fun elapsedSec(): Double = bytes.toDouble() / BYTES_PER_SEC

    /** Seconds actually heard (the AudioTrack play head), for visuals that must match the beat (RQ-2.7). */
    fun heardSec(): Double {
        val t = track ?: return if (done) com.watchage.core.night.HeartMusic.PIECE_SECONDS.toDouble() else 0.0
        return runCatching { (t.playbackHeadPosition.toLong() and 0xFFFFFFFFL).toDouble() / AacRecorder.RATE }.getOrDefault(elapsedSec())
    }

    fun start(): Boolean {
        if (!guard.tryStart()) return false
        onPhase(LivePhase.CONNECTING)
        gate.begin(SystemClock.elapsedRealtime())
        scope.launch {
            while (isActive && !done) {
                if (gate.shouldFallBack(SystemClock.elapsedRealtime())) { end(LivePhase.FAILED); break }
                delay(500)
            }
        }
        client.connect(object : LyriaClient.Listener {
            override fun onReady() {
                if (updates.isEmpty()) { end(LivePhase.FAILED); return }
                client.sendUpdate(updates[0]); client.play()
            }
            override fun onAudio(pcm: ByteArray) { io.execute { audio(pcm) } }
            override fun onFailed() { end(LivePhase.FAILED) }
        })
        return true
    }

    private fun audio(pcm: ByteArray) {
        synchronized(lock) {
            if (done) return
            try {
                if (!started) {
                    started = true
                    gate.audioArrived()
                    temp.parentFile?.mkdirs()
                    recorder = AacRecorder(temp)
                    track = AudioTrack.Builder()
                        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(AacRecorder.RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                        .setBufferSizeInBytes(BYTES_PER_SEC * 2)      // about a 2 s ring buffer (RQ-3.2)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build().also { it.play() }
                    onPhase(LivePhase.LIVE)
                    scope.launch { schedule() }
                }
                val n = minOf(pcm.size.toLong(), total - bytes).toInt()
                if (n > 0) {
                    pulse.mix(pcm, n - n % 4)       // on the audio executor, never Main
                    track?.write(pcm, 0, n)
                    recorder?.write(if (n == pcm.size) pcm else pcm.copyOf(n))
                    bytes += n
                }
            } catch (_: Exception) {
                finishLocked(LivePhase.FAILED); return
            }
            if (bytes >= total) finishLocked(LivePhase.FINISHED)
        }
    }

    /** Sends each segment's update 2.5 s before it plays (the mapper already built the send times). */
    private suspend fun schedule() {
        for (u in updates.drop(1)) {
            while (scope.isActive && !done && elapsedSec() < u.sendAtSec) delay(100)
            if (done) return
            client.sendUpdate(u)
        }
    }

    private fun end(phase: LivePhase) { synchronized(lock) { finishLocked(phase) } }

    private fun finishLocked(phase: LivePhase) {
        if (done) return
        done = true
        runCatching { track?.stop() }; runCatching { track?.release() }; track = null
        val rec = recorder; recorder = null
        if (phase == LivePhase.FINISHED) {
            val ok = runCatching { rec?.finish(); outFile.delete(); temp.renameTo(outFile) }.getOrDefault(false)
            if (!ok) { temp.delete() }
            report(if (ok) LivePhase.FINISHED else LivePhase.FAILED)
        } else {
            runCatching { rec?.abort() }; temp.delete()
            report(phase)
        }
    }

    private fun report(phase: LivePhase) {
        runCatching { client.close() }
        guard.stop()
        scope.cancel(); io.shutdown()
        onPhase(phase)
    }

    /** The screen closed: stop everything without a result. */
    fun stop() {
        synchronized(lock) {
            if (done) return
            done = true
            runCatching { track?.stop() }; runCatching { track?.release() }; track = null
            runCatching { recorder?.abort() }; recorder = null; temp.delete()
            runCatching { client.close() }
            guard.stop(); scope.cancel(); io.shutdown()
        }
    }
}
