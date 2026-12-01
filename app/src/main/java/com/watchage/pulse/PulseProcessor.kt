package com.watchage.pulse

import com.watchage.pulse.PulseConstants as C
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** One camera frame's value: [tMs] its own timestamp, [value] the mean red of the centre region. */
data class PulseSample(val tMs: Long, val value: Double)

enum class Confidence(val label: String) { GOOD("Good"), FAIR("Fair"), POOR("Poor") }

/** [bpm] is null when the confidence is Poor. The two estimates are kept for tests and logs. */
data class PulseResult(
    val bpm: Int?, val confidence: Confidence, val peakBpm: Double?, val fftBpm: Double?,
    val spectralShare: Double = 0.0, val validShare: Double = 0.0, val spread: Double = 1.0
)

/**
 * Fingertip PPG signal processing (spec heart-in-a-jar HJ-3.3 to HJ-3.5). Pure Kotlin, no Android:
 * drop the warm-up, resample to an even grid over the real timestamps, detrend, zero-phase bandpass
 * 0.7-3.5 Hz, then estimate the rate from peak intervals and from the strongest FFT frequency.
 */
object PulseProcessor {

    private val POOR = PulseResult(null, Confidence.POOR, null, null)

    fun process(samples: List<PulseSample>): PulseResult {
        if (samples.size < 8) return POOR
        val sorted = samples.sortedBy { it.tMs }
        val start = sorted.first().tMs + C.WARMUP_MS
        val kept = sorted.filter { it.tMs >= start }
        if (kept.size < 8 || kept.last().tMs - kept.first().tMs < C.MIN_ANALYSED_MS) return POOR
        val fs = C.RESAMPLE_HZ
        val x = resample(kept, fs)
        detrend(x, (C.DETREND_WINDOW_S * fs).roundToInt())
        val y = bandpass(x, fs)
        // Trim 1 s at each end, where the filters settle.
        val trim = fs.toInt()
        if (y.size <= 2 * trim + 16) return POOR
        val s = y.copyOfRange(trim, y.size - trim)
        if (rms(s) < 1e-6) return POOR

        val (fftHz, share) = dominantFrequency(s, fs)
        if (fftHz == null) return POOR
        val fftBpm = fftHz * 60.0
        val minGapS = max(60.0 / C.MAX_BPM, 0.6 / fftHz)
        val peaks = peakTimes(s, fs, minGapS)
        val intervals = DoubleArray(max(0, peaks.size - 1)) { peaks[it + 1] - peaks[it] }
            .filter { 60.0 / it in C.MIN_BPM..C.MAX_BPM }
        if (intervals.size < 4) return PulseResult(null, Confidence.POOR, null, fftBpm)
        val med = median(intervals)
        val valid = intervals.filter { abs(it - med) <= C.INTERVAL_OUTLIER * med }
        if (valid.size < 4) return PulseResult(null, Confidence.POOR, null, fftBpm)
        val total = max(intervals.size, ((peaks.last() - peaks.first()) / med).roundToInt())
        val validShare = valid.size.toDouble() / max(1, total)
        val vMed = median(valid)
        val spread = median(valid.map { abs(it - vMed) }) / vMed
        val peakBpm = 60.0 / vMed

        val agree = abs(peakBpm - fftBpm) <= C.AGREE_BPM
        val confidence = when {
            !agree || share < C.MIN_SPECTRAL_SHARE -> Confidence.POOR
            validShare >= C.GOOD_VALID_SHARE && spread <= C.GOOD_SPREAD -> Confidence.GOOD
            validShare >= C.FAIR_VALID_SHARE && spread <= C.FAIR_SPREAD -> Confidence.FAIR
            else -> Confidence.POOR
        }
        val bpm = if (confidence == Confidence.POOR) null else peakBpm.roundToInt()
        return PulseResult(bpm, confidence, peakBpm, fftBpm, share, validShare, spread)
    }

    /** Linear interpolation onto an even [fs] grid between the first and last timestamps. */
    internal fun resample(s: List<PulseSample>, fs: Double): DoubleArray {
        val t0 = s.first().tMs; val spanS = (s.last().tMs - t0) / 1000.0
        val n = floor(spanS * fs).toInt() + 1
        val out = DoubleArray(n)
        var j = 0
        for (i in 0 until n) {
            val t = t0 + i * 1000.0 / fs
            while (j < s.size - 2 && s[j + 1].tMs < t) j++
            val a = s[j]; val b = s[min(j + 1, s.size - 1)]
            val span = (b.tMs - a.tMs).toDouble()
            val f = if (span <= 0.0) 0.0 else ((t - a.tMs) / span).coerceIn(0.0, 1.0)
            out[i] = a.value + (b.value - a.value) * f
        }
        return out
    }

    /** Subtracts a centred moving average of [w] samples, in place. */
    internal fun detrend(x: DoubleArray, w: Int) {
        val n = x.size; if (n == 0) return
        val half = max(1, w / 2)
        val prefix = DoubleArray(n + 1)
        for (i in 0 until n) prefix[i + 1] = prefix[i] + x[i]
        val ma = DoubleArray(n) { i ->
            val a = max(0, i - half); val b = min(n, i + half + 1)
            (prefix[b] - prefix[a]) / (b - a)
        }
        for (i in 0 until n) x[i] -= ma[i]
    }

    /** Two-pole Butterworth high-pass at 0.7 Hz then low-pass at 3.5 Hz, forward and backward. */
    internal fun bandpass(x: DoubleArray, fs: Double): DoubleArray {
        val hp = Biquad.highPass(C.BAND_LOW_HZ, fs)
        val lp = Biquad.lowPass(C.BAND_HIGH_HZ, fs)
        var y = lp.run(hp.run(x))
        y.reverse(); y = lp.run(hp.run(y)); y.reverse()
        return y
    }

    /** Strongest frequency in the band (Hz, parabolic refinement) and the share of band power near it. */
    internal fun dominantFrequency(x: DoubleArray, fs: Double): Pair<Double?, Double> {
        var n = 1; while (n < max(8192, x.size * 4)) n = n shl 1
        val re = DoubleArray(n); val im = DoubleArray(n)
        for (i in x.indices) re[i] = x[i] * (0.5 - 0.5 * cos(2.0 * PI * i / (x.size - 1)))   // Hann
        fft(re, im)
        val df = fs / n
        val lo = (C.BAND_LOW_HZ / df).toInt().coerceAtLeast(1)
        val hi = (C.BAND_HIGH_HZ / df).toInt().coerceAtMost(n / 2 - 2)
        val p = DoubleArray(n / 2) { re[it] * re[it] + im[it] * im[it] }
        var best = lo; var bandPower = 0.0
        for (k in lo..hi) { bandPower += p[k]; if (p[k] > p[best]) best = k }
        if (bandPower <= 0.0) return null to 0.0
        val a = p[best - 1]; val b = p[best]; val c = p[best + 1]
        val d = a - 2 * b + c
        val off = if (d != 0.0) (0.5 * (a - c) / d).coerceIn(-0.5, 0.5) else 0.0
        val hz = (best + off) * df
        // Power within 0.1 Hz of the peak and of its first harmonic.
        val w = (0.1 / df).toInt()
        var near = 0.0
        for (k in max(lo, best - w)..min(hi, best + w)) near += p[k]
        val h = best * 2
        if (h + w <= hi) for (k in (h - w)..(h + w)) near += p[k]
        return hz to (near / bandPower)
    }

    /** Peak times in seconds (parabolic refinement), at least [minGapS] apart, above 0.3 x robust amplitude. */
    internal fun peakTimes(x: DoubleArray, fs: Double, minGapS: Double): List<Double> {
        val amp = percentile(x.map { abs(it) }, 0.95)
        val thr = C.PEAK_REL_HEIGHT * amp
        val out = ArrayList<Double>(); var lastIdx = -1; var lastVal = 0.0
        val gap = (minGapS * fs).toInt()
        for (i in 1 until x.size - 1) {
            if (x[i] <= thr || x[i] <= x[i - 1] || x[i] < x[i + 1]) continue
            val d = x[i - 1] - 2 * x[i] + x[i + 1]
            val off = if (d != 0.0) (0.5 * (x[i - 1] - x[i + 1]) / d).coerceIn(-0.5, 0.5) else 0.0
            val t = (i + off) / fs
            if (lastIdx >= 0 && i - lastIdx < gap) {
                if (x[i] > lastVal) { out[out.size - 1] = t; lastIdx = i; lastVal = x[i] }
                continue
            }
            out.add(t); lastIdx = i; lastVal = x[i]
        }
        return out
    }

    private fun rms(x: DoubleArray): Double = sqrt(x.sumOf { it * it } / max(1, x.size))
    internal fun median(v: List<Double>): Double = percentile(v, 0.5)
    private fun percentile(v: List<Double>, q: Double): Double {
        if (v.isEmpty()) return 0.0
        val s = v.sorted(); val pos = q * (s.size - 1)
        val i = pos.toInt(); val f = pos - i
        return if (i + 1 < s.size) s[i] * (1 - f) + s[i + 1] * f else s[i]
    }

    /** In-place iterative radix-2 FFT; [re].size must be a power of two. */
    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang); val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0; var ci = 0.0
                for (k in 0 until len / 2) {
                    val a = i + k; val b = a + len / 2
                    val tr = re[b] * cr - im[b] * ci; val ti = re[b] * ci + im[b] * cr
                    re[b] = re[a] - tr; im[b] = im[a] - ti; re[a] += tr; im[a] += ti
                    val nr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }

    /** RBJ biquad, Q = 1/sqrt(2) (Butterworth). */
    private class Biquad(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
        fun run(x: DoubleArray): DoubleArray {
            val y = DoubleArray(x.size)
            var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
            // Start from the first value's steady state, so the step at t = 0 rings less.
            if (x.isNotEmpty()) { x1 = x[0]; x2 = x[0]; val g = (b0 + b1 + b2) / (1 + a1 + a2); y1 = x[0] * g; y2 = y1 }
            for (i in x.indices) {
                val v = b0 * x[i] + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
                x2 = x1; x1 = x[i]; y2 = y1; y1 = v; y[i] = v
            }
            return y
        }
        companion object {
            private const val Q = 0.7071067811865476
            fun lowPass(f: Double, fs: Double): Biquad {
                val w = 2 * PI * f / fs; val c = cos(w); val al = sin(w) / (2 * Q); val a0 = 1 + al
                return Biquad((1 - c) / 2 / a0, (1 - c) / a0, (1 - c) / 2 / a0, -2 * c / a0, (1 - al) / a0)
            }
            fun highPass(f: Double, fs: Double): Biquad {
                val w = 2 * PI * f / fs; val c = cos(w); val al = sin(w) / (2 * Q); val a0 = 1 + al
                return Biquad((1 + c) / 2 / a0, -(1 + c) / a0, (1 + c) / 2 / a0, -2 * c / a0, (1 - al) / a0)
            }
        }
    }
}
