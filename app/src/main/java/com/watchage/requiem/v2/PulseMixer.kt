package com.watchage.requiem.v2

import com.watchage.core.night.HeartMusic
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The heart pulse layer (spec requiem-screen-cls RQ-2.1, RQ-2.6): a soft lub-dub made on the phone, mixed into
 * 48 kHz stereo 16-bit PCM. Always on, in every genre and in the fallback. Not thread-safe: one mixer per
 * stream, used from the audio thread only. No allocation per chunk.
 */
class PulseMixer(private val beats: DoubleArray, haunt: Boolean, private val rate: Int = 48_000) {
    private val gain = HeartMusic.PULSE_PEAK * (if (haunt) HeartMusic.HAUNT_DUCK else 1.0)
    private val shape: FloatArray = lubDub(rate)
    /** Frames (per channel) mixed so far. */
    private var frame = 0L
    private var next = 0           // first beat that may still sound

    /** Adds the pulse to [pcm] (interleaved stereo, little-endian 16-bit) for the next [len] bytes. */
    fun mix(pcm: ByteArray, len: Int = pcm.size) {
        val frames = len / 4
        val start = frame; val end = frame + frames
        // Skip beats that have fully sounded.
        while (next < beats.size && (beats[next] * rate).toLong() + shape.size <= start) next++
        var i = 0
        while (i < frames) {
            val f = start + i
            var p = 0.0
            var b = next
            while (b < beats.size) {
                val s = (beats[b] * rate).toLong()
                if (s > f) break
                val k = (f - s).toInt()
                if (k < shape.size) p += shape[k]
                b++
            }
            val o = i * 4
            for (ch in 0..1) {
                val idx = o + ch * 2
                val m = ((pcm[idx].toInt() and 0xFF) or (pcm[idx + 1].toInt() shl 8)).toShort() / 32768.0
                val v = (m * HeartMusic.MUSIC_GAIN + p * gain).coerceIn(-1.0, 1.0)
                val q = (v * 32767.0).roundToInt()
                pcm[idx] = (q and 0xFF).toByte(); pcm[idx + 1] = ((q shr 8) and 0xFF).toByte()
            }
            i++
        }
        frame = end
    }

    /** Piece seconds mixed so far. */
    fun positionSec(): Double = frame.toDouble() / rate

    companion object {
        /** The fallback organ (mono float): adds the same lub-dub at [beats] (seconds) in place. */
        fun mixMono(samples: FloatArray, rate: Int, beats: DoubleArray, haunt: Boolean) {
            val shape = lubDub(rate)
            val g = (HeartMusic.PULSE_PEAK * (if (haunt) HeartMusic.HAUNT_DUCK else 1.0)).toFloat()
            for (k in samples.indices) samples[k] *= HeartMusic.MUSIC_GAIN.toFloat()
            for (b in beats) {
                val s = (b * rate).toInt()
                for (k in shape.indices) { val i = s + k; if (i >= samples.size) break; samples[i] = (samples[i] + shape[k] * g).coerceIn(-1f, 1f) }
            }
        }
        /** Two damped low thumps: "lub" (55 Hz, 70 ms) and "dub" 180 ms later (48 Hz, 60 ms, 0.6x). Peak 1. */
        fun lubDub(rate: Int): FloatArray {
            val n = (rate * 0.32).toInt()
            val out = FloatArray(n)
            fun thump(at: Double, hz: Double, len: Double, amp: Double) {
                val s = (at * rate).toInt(); val m = (len * 3 * rate).toInt()
                for (k in 0 until m) {
                    val idx = s + k; if (idx >= n) break
                    val t = k.toDouble() / rate
                    val attack = (t / 0.004).coerceAtMost(1.0)
                    out[idx] += (amp * attack * exp(-t / len) * sin(2 * PI * hz * t)).toFloat()
                }
            }
            thump(0.0, 55.0, 0.07, 1.0)
            thump(0.18, 48.0, 0.06, 0.6)
            var peak = 0f; for (v in out) peak = maxOf(peak, kotlin.math.abs(v))
            if (peak > 0f) for (k in out.indices) out[k] /= peak
            return out
        }
    }
}

/** Beat state for the visuals (RQ-2.7): a plain holder read once per frame, never Compose state. */
class BeatClock(val beats: DoubleArray, private val position: () -> Double) {
    fun positionSec(): Double = position()

    /** 0..1 pulse strength: 1 at a beat, fading over 220 ms. Binary search, no allocation. */
    fun pulse(at: Double = positionSec()): Float {
        if (beats.isEmpty()) return 0f
        var lo = 0; var hi = beats.size - 1
        if (at < beats[0]) return 0f
        while (lo < hi) { val mid = (lo + hi + 1) ushr 1; if (beats[mid] <= at) lo = mid else hi = mid - 1 }
        val age = at - beats[lo]
        return if (age > 0.22) 0f else (1.0 - age / 0.22).toFloat()
    }
}
