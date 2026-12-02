package com.watchage.requiem.v2

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import com.watchage.core.night.Genre
import com.watchage.core.night.HeartMusic
import com.watchage.core.night.NightAnalysis
import com.watchage.core.night.RequiemCacheKey
import com.watchage.core.night.ScoreUpdate
import com.watchage.requiem.RequiemConstants
import com.watchage.requiem.RequiemSynth
import okhttp3.OkHttpClient
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** What one piece is made from (spec requiem-player-fixes RP-1): last night, a genre and the haunt toggle. */
class PieceSpec(val night: NightAnalysis, val genre: Genre, val haunt: Boolean, val age: Double) {
    val series = HeartMusic.downsample(night.night.samples)
    val stats = HeartMusic.stats(series, age)
    val beats: DoubleArray = HeartMusic.beats(series)
    val key: String = "hb2_" + RequiemCacheKey.of(night.night.endMs, genre, haunt)
    fun updates(): List<ScoreUpdate> = HeartMusic.updates(series, stats, genre, haunt, age, night)
}

/** The cache files of one piece: raw PCM for the player (pulse mixed in), AAC for the video. */
class PieceFiles(dir: File, key: String) {
    val pcm = File(dir, "$key.pcm")
    val part = File(dir, "$key.pcm.part")
    val m4a = File(dir, "$key.m4a")
    private val m4aTmp = File(dir, "$key.m4a.tmp")
    val complete: Boolean get() = pcm.exists() && m4a.exists() && pcm.length() >= Piece.TOTAL_BYTES
    internal fun aacTemp() = m4aTmp
}

object Piece {
    const val RATE = AacRecorder.RATE
    const val BYTES_PER_SEC = RATE * AacRecorder.CHANNELS * 2
    const val TOTAL_BYTES = BYTES_PER_SEC.toLong() * HeartMusic.PIECE_SECONDS
}

/**
 * Makes one piece into the cache (RP-4): Lyria through the Worker with no speaker, the pulse mixed into every chunk,
 * written as raw PCM (growing `.part`) and AAC. No audio within 10 s, or a failure: the offline organ with the
 * pulse instead ([offline] true). Runs on its own thread.
 */
class Generation internal constructor(
    val spec: PieceSpec, val files: PieceFiles, private val http: OkHttpClient?, private val url: String?, private val token: String?,
    private val onEnd: (Generation) -> Unit
) {
    @Volatile var bytes = 0L; private set
    @Volatile var finished = false; private set
    @Volatile var failed = false; private set
    @Volatile var offline = false; private set
    private var client: LyriaClient? = null
    private var out: FileOutputStream? = null
    private var aac: AacRecorder? = null
    private var mixer = PulseMixer(spec.beats, spec.haunt)
    private val updates = spec.updates()
    private var nextUpdate = 1
    @Volatile private var gotAudio = false
    @Volatile private var stopped = false
    private val exec = Executors.newSingleThreadScheduledExecutor()

    /** Seconds of the piece already in the cache. */
    val bufferedSec: Double get() = if (finished) HeartMusic.PIECE_SECONDS.toDouble() else bytes.toDouble() / Piece.BYTES_PER_SEC

    internal fun start() {
        exec.execute {
            files.part.parentFile?.mkdirs(); files.part.delete()
            out = FileOutputStream(files.part)
            aac = AacRecorder(files.aacTemp())
            if (http == null || url == null || token.isNullOrEmpty() || updates.isEmpty()) { offlinePiece(); return@execute }
            val c = LyriaClient(http, url, token).also { client = it }
            c.connect(object : LyriaClient.Listener {
                override fun onReady() { c.sendUpdate(updates[0]); c.play() }
                override fun onAudio(pcm: ByteArray) { exec.execute { chunk(pcm) } }
                override fun onFailed() { exec.execute { if (!finished && !stopped) { client?.close(); restartOffline() } } }
            })
            exec.schedule({ if (!gotAudio && !finished && !stopped) { client?.close(); restartOffline() } }, 10, TimeUnit.SECONDS)
        }
    }

    private fun chunk(pcm: ByteArray) {
        if (finished || stopped || offline) return
        gotAudio = true
        val n = minOf(pcm.size.toLong(), Piece.TOTAL_BYTES - bytes).toInt() and 3.inv()
        if (n <= 0) return
        mixer.mix(pcm, n)
        val slice = if (n == pcm.size) pcm else pcm.copyOf(n)
        out?.write(slice); aac?.write(slice)
        bytes += n
        // Updates follow the generated position (no speaker here).
        val sec = bytes.toDouble() / Piece.BYTES_PER_SEC
        while (nextUpdate < updates.size && sec >= updates[nextUpdate].sendAtSec) client?.sendUpdate(updates[nextUpdate++])
        if (bytes >= Piece.TOTAL_BYTES) complete()
    }

    private fun restartOffline() {
        // Start again from silence: the files are rewritten from the organ.
        runCatching { out?.close() }; runCatching { aac?.abort() }
        files.part.delete()
        bytes = 0; mixer = PulseMixer(spec.beats, spec.haunt)
        out = FileOutputStream(files.part); aac = AacRecorder(files.aacTemp())
        offlinePiece()
    }

    /** The offline organ (44.1 kHz mono), the pulse mixed in, then 48 kHz stereo into both files. */
    private fun offlinePiece() {
        offline = true
        val organ = RequiemSynth.render(spec.night)
        PulseMixer.mixMono(organ, RequiemConstants.SAMPLE_RATE, HeartMusic.beats(spec.series, RequiemConstants.DURATION_S.toDouble()), spec.haunt)
        val frames = (Piece.TOTAL_BYTES / 4).toInt()
        val buf = ByteArray(4 * 4800)
        var f = 0
        while (f < frames && !stopped) {
            val n = minOf(4800, frames - f)
            for (i in 0 until n) {
                val src = (f + i).toDouble() * RequiemConstants.SAMPLE_RATE / Piece.RATE
                val k = src.toInt().coerceAtMost(organ.size - 2).coerceAtLeast(0)
                val v = organ[k] + (organ[k + 1] - organ[k]) * (src - k).toFloat()
                val q = (v.coerceIn(-1f, 1f) * 32767f).toInt()
                val o = i * 4
                buf[o] = q.toByte(); buf[o + 1] = (q shr 8).toByte(); buf[o + 2] = q.toByte(); buf[o + 3] = (q shr 8).toByte()
            }
            val slice = if (n == 4800) buf else buf.copyOf(n * 4)
            out?.write(slice); aac?.write(slice)
            bytes += n * 4L; f += n
        }
        if (!stopped) complete()
    }

    private fun complete() {
        if (finished) return
        runCatching { client?.close() }
        runCatching { out?.close() }
        val ok = runCatching { aac?.finish(); files.m4a.delete(); files.aacTemp().renameTo(files.m4a) }.getOrDefault(false) &&
            runCatching { files.pcm.delete(); files.part.renameTo(files.pcm) }.getOrDefault(false)
        failed = !ok
        finished = true
        exec.shutdown()
        onEnd(this)
    }

    /** Stops and throws the partial files away. */
    fun cancel() {
        if (finished) return
        stopped = true
        exec.execute {
            runCatching { client?.close() }; runCatching { out?.close() }; runCatching { aac?.abort() }
            files.part.delete(); files.aacTemp().delete()
            failed = true; finished = true
            exec.shutdown(); onEnd(this)
        }
    }
}

/**
 * Plays a cached or growing PCM file through a streaming AudioTrack on its own thread (RP-7). Seeking is a file
 * offset; [bufferedSec] is what exists so far. The pulse is in the audio, so the scene follows [positionSec].
 */
class PcmPlayer(private val file: File, private val buffered: () -> Double, private val complete: () -> Boolean, private val onEnded: () -> Unit) {
    private val lock = Object()
    private val track: AudioTrack = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(Piece.RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
        .setBufferSizeInBytes(Piece.BYTES_PER_SEC * 2)                 // about a 2 s ring buffer
        .setTransferMode(AudioTrack.MODE_STREAM)
        .build()
    @Volatile var playing = false; private set
    @Volatile private var released = false
    @Volatile private var cursor = 0L          // bytes read from the file
    @Volatile private var baseFrames = 0L      // frames before the last flush
    private var raf: RandomAccessFile? = null
    private val thread = Thread({ loop() }, "requiem-pcm").apply { isDaemon = true; start() }

    fun bufferedSec(): Double = buffered()
    fun positionSec(): Double {
        val head = runCatching { track.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(0L)
        return ((baseFrames + head).toDouble() / Piece.RATE).coerceAtMost(HeartMusic.PIECE_SECONDS.toDouble())
    }

    fun play() { synchronized(lock) { if (released) return; playing = true; track.play(); lock.notifyAll() } }
    fun pause() { synchronized(lock) { if (released) return; playing = false; track.pause() } }

    /** Seeks within what is buffered. */
    fun seek(sec: Double) {
        synchronized(lock) {
            if (released) return
            val s = sec.coerceIn(0.0, maxOf(0.0, buffered() - 0.05))
            val frames = (s * Piece.RATE).toLong()
            track.pause(); track.flush()
            baseFrames = frames; cursor = frames * 4
            if (playing) track.play()
            lock.notifyAll()
        }
    }

    fun release() {
        synchronized(lock) { released = true; playing = false; lock.notifyAll() }
        runCatching { track.pause(); track.flush(); track.release() }
        runCatching { raf?.close() }
    }

    private fun loop() {
        val buf = ByteArray(8192)
        while (!released) {
            synchronized(lock) { while (!released && !playing) lock.wait() }
            if (released) break
            val have = (buffered() * Piece.BYTES_PER_SEC).toLong().coerceAtMost(Piece.TOTAL_BYTES) and 3L.inv()
            if (cursor >= have) {
                if (complete() && cursor >= Piece.TOTAL_BYTES - 4) {
                    // Let the last buffer play out, then report the end.
                    if (positionSec() >= HeartMusic.PIECE_SECONDS - 0.05) { synchronized(lock) { playing = false }; onEnded() }
                    else SystemClock.sleep(20)
                } else SystemClock.sleep(20)       // waiting for the generator
                continue
            }
            val r = raf ?: runCatching { RandomAccessFile(if (file.exists()) file else File(file.path.removeSuffix(".part")), "r") }.getOrNull()?.also { raf = it }
            if (r == null) { SystemClock.sleep(20); continue }
            val n: Int
            synchronized(lock) {
                val want = minOf(buf.size.toLong(), have - cursor).toInt()
                r.seek(cursor)
                n = r.read(buf, 0, want)
                if (n > 0) cursor += n
            }
            if (n > 0) track.write(buf, 0, n)
        }
    }
}

/**
 * The one Requiem engine for the whole process (RP-4.6, RP-7.5): at most one generation (one Lyria session) and one
 * player. The screen and the export job share it, so play during an export reads the same growing cache, and the
 * player survives leaving the screen.
 */
object RequiemHub {
    /** Tests switch this off so no codec or socket starts. */
    internal var autoStart = true
    @Volatile var generation: Generation? = null; private set
    @Volatile var player: PcmPlayer? = null; private set
    @Volatile var playerKey: String? = null; private set

    fun files(dir: File, key: String) = PieceFiles(File(dir, "requiem").apply { mkdirs() }, key)

    /**
     * The generation for [spec]: the running one when it is the same piece, a new one when nothing runs, or null
     * when a different piece is being made (only one Lyria session at a time) or the piece is already cached.
     */
    @Synchronized
    fun generate(dir: File, spec: PieceSpec, http: OkHttpClient?, url: String?, token: String?): Generation? {
        val g = generation
        if (g != null && !g.finished) return if (g.spec.key == spec.key) g else null
        val f = files(dir, spec.key)
        if (f.complete) return null
        return Generation(spec, f, http, url, token) { done -> synchronized(this) { if (generation === done) generation = null } }
            .also { generation = it; if (autoStart) it.start() }
    }

    /** Tests: forget the running generation. */
    internal fun resetForTest() { generation = null; player = null; playerKey = null }

    /** Whether a different piece is being made right now. */
    fun busyWithOther(key: String): Boolean = generation?.let { !it.finished && it.spec.key != key } == true

    /** The player for [key], reusing the one already open for it (resume from the same spot). */
    @Synchronized
    fun playerFor(dir: File, key: String, onEnded: () -> Unit): PcmPlayer {
        val p = player
        if (p != null && playerKey == key) return p
        p?.release()
        val f = files(dir, key)
        val gen = generation?.takeIf { it.spec.key == key && !it.finished }
        val source = if (gen != null) f.part else f.pcm
        return PcmPlayer(source,
            buffered = { val g = generation?.takeIf { it.spec.key == key && !it.finished }; g?.bufferedSec ?: if (f.pcm.exists()) f.pcm.length().toDouble() / Piece.BYTES_PER_SEC else 0.0 },
            complete = { f.complete },
            onEnded = onEnded
        ).also { player = it; playerKey = key }
    }

    @Synchronized
    fun releasePlayer() { player?.release(); player = null; playerKey = null }
}
