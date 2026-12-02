package com.watchage.futureself

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The real (lab) call's light and colour match (spec real-call-realism RR-3), pure Kotlin so it is unit-tested.
 * The shader in PackedVideoRenderer repeats the same maths on the GPU.
 */

/** sRGB (0..1) <-> CIE Lab, D65 (RR-3.1). L is 0..100. */
object Lab {
    private const val XN = 0.95047; private const val ZN = 1.08883
    private const val EPS = 216.0 / 24389.0; private const val KAPPA = 24389.0 / 27.0

    private fun lin(c: Double) = if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    private fun gamma(c: Double) = if (c <= 0.0031308) 12.92 * c else 1.055 * c.pow(1.0 / 2.4) - 0.055
    private fun f(t: Double) = if (t > EPS) cbrt(t) else (KAPPA * t + 16.0) / 116.0
    private fun finv(f: Double): Double { val c = f * f * f; return if (c > EPS) c else (116.0 * f - 16.0) / KAPPA }

    /** Writes L, a, b of the sRGB colour into [out] (3 floats). */
    fun fromSrgb(r: Float, g: Float, b: Float, out: FloatArray) {
        val lr = lin(r.toDouble()); val lg = lin(g.toDouble()); val lb = lin(b.toDouble())
        val x = (0.4124564 * lr + 0.3575761 * lg + 0.1804375 * lb) / XN
        val y = 0.2126729 * lr + 0.7151522 * lg + 0.0721750 * lb
        val z = (0.0193339 * lr + 0.1191920 * lg + 0.9503041 * lb) / ZN
        val fx = f(x); val fy = f(y); val fz = f(z)
        out[0] = (116.0 * fy - 16.0).toFloat(); out[1] = (500.0 * (fx - fy)).toFloat(); out[2] = (200.0 * (fy - fz)).toFloat()
    }

    /** Writes the sRGB colour (clamped to 0..1) of L, a, b into [out] (3 floats). */
    fun toSrgb(l: Float, a: Float, b: Float, out: FloatArray) {
        val fy = (l + 16.0) / 116.0; val fx = fy + a / 500.0; val fz = fy - b / 200.0
        val x = finv(fx) * XN; val y = finv(fy); val z = finv(fz) * ZN
        val r = 3.2404542 * x - 1.5371385 * y - 0.4985314 * z
        val g = -0.9692660 * x + 1.8760108 * y + 0.0415560 * z
        val bl = 0.0556434 * x - 0.2040259 * y + 1.0572252 * z
        out[0] = gamma(r.coerceIn(0.0, 1.0)).toFloat(); out[1] = gamma(g.coerceIn(0.0, 1.0)).toFloat(); out[2] = gamma(bl.coerceIn(0.0, 1.0)).toFloat()
    }
}

/** Per-channel mean and standard deviation in Lab. */
class LabStats(val mean: FloatArray, val sd: FloatArray) {
    companion object {
        /**
         * Stats of [rgb] (r, g, b per pixel, 0..1). A pixel counts when its [weights] entry is above [threshold]
         * (all count when [weights] is null). Null when nothing counts.
         */
        fun of(rgb: FloatArray, weights: FloatArray? = null, threshold: Float = 0.5f): LabStats? {
            val acc = Accumulator()
            for (i in 0 until rgb.size / 3) {
                if (weights != null && weights[i] <= threshold) continue
                acc.add(rgb[3 * i], rgb[3 * i + 1], rgb[3 * i + 2])
            }
            return acc.stats()
        }
    }

    /** Streams pixels in, so a caller need not hold them all. */
    class Accumulator {
        private val sum = DoubleArray(3); private val sq = DoubleArray(3); private var n = 0
        private val lab = FloatArray(3)
        fun add(r: Float, g: Float, b: Float) {
            Lab.fromSrgb(r, g, b, lab)
            for (c in 0..2) { sum[c] += lab[c]; sq[c] += lab[c].toDouble() * lab[c] }
            n++
        }
        fun stats(): LabStats? {
            if (n == 0) return null
            val m = FloatArray(3) { (sum[it] / n).toFloat() }
            val s = FloatArray(3) { sqrt(maxOf(sq[it] / n - (sum[it] / n) * (sum[it] / n), 0.0)).toFloat() }
            return LabStats(m, s)
        }
    }
}

/** Reinhard colour transfer in Lab, partial strength (RR-3.1). */
object ColorTransfer {
    const val STRENGTH = 0.5f
    /** Keeps a flat sample (sd near 0) from blowing the gain up. */
    const val MIN_RATIO = 0.25f
    const val MAX_RATIO = 4f

    /** Output Lab = gain x Lab + offset, per channel. */
    class Coefficients(val gain: FloatArray, val offset: FloatArray) {
        fun apply(lab: FloatArray, out: FloatArray) { for (c in 0..2) out[c] = lab[c] * gain[c] + offset[c] }
        /** gain then offset, six floats, for the shader. */
        fun toArray() = floatArrayOf(gain[0], gain[1], gain[2], offset[0], offset[1], offset[2])
        companion object { val IDENTITY = Coefficients(floatArrayOf(1f, 1f, 1f), floatArrayOf(0f, 0f, 0f)) }
    }

    /** `g = 1 + k (sd_d / sd_s - 1)`, `b = k (mu_d - mu_s sd_d / sd_s)`: the source moves [strength] of the way. */
    fun coefficients(src: LabStats, dst: LabStats, strength: Float = STRENGTH): Coefficients {
        val g = FloatArray(3); val b = FloatArray(3)
        for (c in 0..2) {
            val r = if (src.sd[c] < 1e-4f) 1f else (dst.sd[c] / src.sd[c]).coerceIn(MIN_RATIO, MAX_RATIO)
            g[c] = 1f + strength * (r - 1f)
            b[c] = strength * (dst.mean[c] - src.mean[c] * r)
        }
        return Coefficients(g, b)
    }
}

/** Light wrap: the blurred backdrop bleeds into the person's soft edge only (RR-3.2). */
object LightWrap {
    const val ALPHA_LO = 0.05f
    const val ALPHA_HI = 0.6f
    const val PEAK = 0.35f
    /** Blur radius as a share of the view width. */
    const val BLUR_WIDTH = 0.02f

    /** 0 outside [ALPHA_LO]..[ALPHA_HI], a smooth bump (sin squared) inside, peaking at [PEAK]. */
    fun weight(alpha: Float): Float {
        if (alpha <= ALPHA_LO || alpha >= ALPHA_HI) return 0f
        val s = sin(PI * (alpha - ALPHA_LO) / (ALPHA_HI - ALPHA_LO)).toFloat()
        return PEAK * s * s
    }
}

/** Matte clean-up in picture px (RR-3.3). */
object EdgeCleanup {
    const val ERODE_PX = 1f
    const val FEATHER_PX = 1.5f
}

/** Slow handheld drift, one offset for the backdrop and the person together (RR-3.5). */
object Handheld {
    const val MAX_PX = 3f
    private const val TAU = 2.0 * PI
    private val weights = floatArrayOf(0.5f, 0.3f, 0.2f)       // sum 1, so |offset| <= MAX_PX

    /** A hash of (seed, channel, k) in 0..1. */
    private fun h(seed: Int, c: Int, k: Int): Double {
        var x = seed * 374761393 + c * 668265263 + k * 1274126177
        x = (x xor (x ushr 13)) * 1274126177
        x = x xor (x ushr 16)
        return (x and 0xFFFF) / 65535.0
    }

    private fun channel(t: Double, seed: Int, c: Int): Float {
        var v = 0.0
        for (k in 0..2) {
            val f = 0.08 + 0.35 * h(seed, c, k) + 0.15 * k       // 0.08..0.73 Hz: slow
            v += weights[k] * sin(TAU * f * t + TAU * h(seed, c, k + 10))
        }
        return (MAX_PX * v).toFloat()
    }

    fun x(tSeconds: Float, seed: Int): Float = channel(tSeconds.toDouble(), seed, 0)
    fun y(tSeconds: Float, seed: Int): Float = channel(tSeconds.toDouble(), seed, 1)
    fun offset(tSeconds: Float, seed: Int): Pair<Float, Float> = x(tSeconds, seed) to y(tSeconds, seed)

    /** The view is scaled by this much while drifting so the moved edge never shows. */
    fun coverScale(widthPx: Float): Float = 1f + 2f * MAX_PX / maxOf(widthPx, 1f)
}

/** Camera unity: film grain, vignette and softness over backdrop and person (RR-3.4). */
object CameraLook {
    const val GRAIN_ALPHA = 0.05f
    const val GRAIN_SIZE = 128
    const val GRAIN_FPS_SAVER = 30
    const val VIGNETTE_ALPHA = 0.28f
    /** Blur radius in px on API 31+. */
    const val SOFT_PX = 0.5f

    /** One tile of grain as ARGB: black or white with a random strength, so it averages to no tint. */
    fun grain(size: Int = GRAIN_SIZE, seed: Int = 7): IntArray {
        val rnd = java.util.Random(seed.toLong())
        return IntArray(size * size) {
            val v = rnd.nextInt(256)
            val a = abs(v - 128) * 2 - (if (v >= 128) 1 else 0)
            val c = if (v >= 128) 255 else 0
            (a.coerceIn(0, 255) shl 24) or (c shl 16) or (c shl 8) or c
        }
    }

    /** The tile offset (px) for grain frame [n], jumping around so the tiling never shows. */
    fun grainX(n: Long): Int = ((n * 53) % GRAIN_SIZE).toInt()
    fun grainY(n: Long): Int = ((n * 97) % GRAIN_SIZE).toInt()
}

/** Separable box blur on ARGB pixels (alpha ignored, written opaque), edges clamped. */
object BoxBlur {
    fun blur(px: IntArray, w: Int, h: Int, radius: Int, passes: Int = 2) {
        if (radius < 1) return
        val tmp = IntArray(px.size)
        repeat(passes) { line(px, tmp, w, h, radius, true); line(tmp, px, w, h, radius, false) }
    }

    private fun line(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val len = if (horizontal) w else h; val lines = if (horizontal) h else w
        val win = 2 * r + 1
        for (l in 0 until lines) {
            fun at(i: Int) = src[if (horizontal) l * w + i.coerceIn(0, len - 1) else i.coerceIn(0, len - 1) * w + l]
            var sr = 0; var sg = 0; var sb = 0
            for (i in -r..r) { val p = at(i); sr += p shr 16 and 255; sg += p shr 8 and 255; sb += p and 255 }
            for (i in 0 until len) {
                dst[if (horizontal) l * w + i else i * w + l] = (255 shl 24) or ((sr / win) shl 16) or ((sg / win) shl 8) or (sb / win)
                val o = at(i - r); val n = at(i + r + 1)
                sr += (n shr 16 and 255) - (o shr 16 and 255); sg += (n shr 8 and 255) - (o shr 8 and 255); sb += (n and 255) - (o and 255)
            }
        }
    }
}
