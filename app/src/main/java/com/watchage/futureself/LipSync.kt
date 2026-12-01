package com.watchage.futureself

import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Turns model audio into mouth movement (spec future-self-call FS-4.1). RMS over 20 ms windows opens
 * the jaw; the share of high-band energy (first difference) widens the lips, low-band rounds them.
 * Smoothed with a 30 ms attack and 90 ms release. Output is always within 0..1. Pure Kotlin; thread
 * safe for one writer (the audio thread) and one reader (the render thread).
 */
class LipSync(
    private val sampleRate: Int = 24_000,
    private val windowMs: Int = 20,
    private val attackMs: Double = 30.0,
    private val releaseMs: Double = 90.0,
    /** RMS (of samples in -1..1) that opens the mouth fully. */
    private val fullRms: Double = 0.22,
    /** RMS below this is silence. */
    private val gate: Double = 0.012
) {
    private val window = sampleRate * windowMs / 1000
    private val attack = 1.0 - exp(-windowMs / attackMs)
    private val release = 1.0 - exp(-windowMs / releaseMs)
    private var sumSq = 0.0
    private var sumDiffSq = 0.0
    private var count = 0
    private var last = 0.0
    private var env = 0.0
    private var widthSm = 0.5

    /** Mouth opening 0..1. */
    @Volatile var open: Float = 0f
        private set
    /** 0 = rounded ("oo"), 1 = wide ("ee"); 0.5 at rest. */
    @Volatile var width: Float = 0.5f
        private set

    /** Feeds 16-bit PCM samples. */
    fun feed(pcm: ShortArray, offset: Int = 0, length: Int = pcm.size) {
        for (i in offset until offset + length) {
            val s = pcm[i] / 32768.0
            sumSq += s * s
            val d = s - last
            sumDiffSq += d * d
            last = s
            if (++count == window) step()
        }
    }

    /** One 20 ms window of silence (for when playback stops or is interrupted). */
    fun silence() { count = window; sumSq = 0.0; sumDiffSq = 0.0; step() }

    fun reset() { sumSq = 0.0; sumDiffSq = 0.0; count = 0; last = 0.0; env = 0.0; widthSm = 0.5; open = 0f; width = 0.5f }

    private fun step() {
        val rms = sqrt(sumSq / count)
        val diff = sqrt(sumDiffSq / count)
        val target = if (rms < gate) 0.0 else ((rms - gate) / (fullRms - gate)).coerceIn(0.0, 1.0)
        env += (if (target > env) attack else release) * (target - env)
        // High band (difference) share against the whole: wide for bright sounds, round for dark ones.
        val share = if (rms < gate) 0.5 else (diff / (diff + rms + 1e-9)).coerceIn(0.0, 1.0)
        val w = (0.5 + (share - 0.35) * 2.0).coerceIn(0.0, 1.0)
        widthSm += release * (w - widthSm)
        open = env.coerceIn(0.0, 1.0).toFloat()
        width = widthSm.coerceIn(0.0, 1.0).toFloat()
        sumSq = 0.0; sumDiffSq = 0.0; count = 0
    }
}

/** Per-frame face pose for the renderer: all 0..1 except [nod] and [sway] (-1..1). */
class FacePose {
    @JvmField var intensity = 0f
    @JvmField var mouthOpen = 0f
    @JvmField var mouthWidth = 0.5f
    @JvmField var blink = 0f
    @JvmField var sway = 0f
    @JvmField var breath = 0f
    @JvmField var nod = 0f
    @JvmField var flicker = 1f
}

/**
 * Moves the 468 landmark positions (x, y in photo pixels) for the sag or lift, blinks and the jaw
 * (FS-3.4, FS-3.5, FS-4). Writes into [out]; allocates nothing per frame.
 */
class MeshWarp(private val base: FloatArray) {
    private val faceHeight: Float = run {
        val dy = base[2 * FaceRegions.BOTTOM + 1] - base[2 * FaceRegions.TOP + 1]
        val dx = base[2 * FaceRegions.BOTTOM] - base[2 * FaceRegions.TOP]
        sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
    }
    private val chin = BooleanArray(base.size / 2).also { f -> FaceRegions.CHIN.forEach { f[it] = true } }
    private val sagSet = (FaceRegions.JOWLS + FaceRegions.UNDER_EYES + FaceRegions.UPPER_LIDS + FaceRegions.MOUTH_CORNERS).distinct().toIntArray()
    private val mouthCx = (base[2 * 61] + base[2 * 291]) / 2f

    fun apply(p: FacePose, out: FloatArray) {
        System.arraycopy(base, 0, out, 0, base.size)
        val h = faceHeight
        // Sag with age.
        val sag = AgingConstants.SAG_SHARE.toFloat() * h * p.intensity
        if (sag != 0f) for (i in sagSet) out[2 * i + 1] += sag
        // Thin lips with age: outer lip edges move toward the mouth line.
        val thin = 0.004f * h * p.intensity
        for (i in FaceRegions.UPPER_LIP_OUTER) out[2 * i + 1] += thin
        for (i in FaceRegions.LOWER_LIP_OUTER) out[2 * i + 1] -= thin
        // Blink: upper lid onto the lower lid.
        if (p.blink > 0f) {
            val pairs = FaceRegions.BLINK_PAIRS
            var k = 0
            while (k < pairs.size) {
                val u = pairs[k]; val l = pairs[k + 1]
                out[2 * u] += (out[2 * l] - out[2 * u]) * p.blink
                out[2 * u + 1] += (out[2 * l + 1] - out[2 * u + 1]) * p.blink
                k += 2
            }
        }
        // Jaw: lower lip and chin down; corners in (round) or out (wide).
        if (p.mouthOpen > 0f) {
            val drop = AgingConstants.JAW_SHARE.toFloat() * h * p.mouthOpen
            for (i in FaceRegions.JAW) out[2 * i + 1] += if (chin[i]) drop * 0.75f else drop
            val spread = (p.mouthWidth - 0.5f) * 0.06f * h * p.mouthOpen
            for (i in FaceRegions.LIP_CORNERS) out[2 * i] += if (base[2 * i] < mouthCx) -spread else spread
        }
    }
}

/** Blink timing: a blink every 3 to 6 s, about 150 ms long. Deterministic for a seed. */
class BlinkClock(seed: Long = 1L) {
    private val rnd = java.util.Random(seed)
    private var nextAt = 3000L + rnd.nextInt(3000)

    /** 0 open .. 1 closed at [tMs] (a monotonic clock). */
    fun at(tMs: Long): Float {
        if (tMs >= nextAt + 160) nextAt = tMs + 3000 + rnd.nextInt(3000)
        val d = tMs - nextAt
        if (d < 0) return 0f
        val x = d / 160f
        return (if (x < 0.5f) x * 2f else (1f - x) * 2f).coerceIn(0f, 1f)
    }
}
