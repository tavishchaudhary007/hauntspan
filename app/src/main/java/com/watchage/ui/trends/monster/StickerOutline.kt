package com.watchage.ui.trends.monster

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The cream sticker rim and its faint dark line (spec collage-monster-backdrop CB-4 to CB-7).
 * Pure maths on an alpha array; the caller turns the result into a bitmap and caches it.
 */
object StickerOutline {
    /** Rim radius as a share of the monster's drawn width (about 4.5 px at 831 wide). */
    const val RADIUS_FRACTION = 0.0055f
    const val CREAM = 0xF2E8D5
    const val LINE = 0x2A1630
    const val LINE_ALPHA = 0.25f

    fun radiusPx(drawnWidth: Float): Float = drawnWidth * RADIUS_FRACTION
    fun padPx(radius: Float): Int = ceil(radius).toInt() + 3

    /** [argb] is non-premultiplied, (w + 2 pad) x (h + 2 pad). Draw it at (-pad, -pad) from the source. */
    class Result(val argb: IntArray, val width: Int, val height: Int, val pad: Int)

    fun build(alpha: ByteArray, w: Int, h: Int, radius: Float): Result {
        val pad = padPx(radius)
        val ow = w + 2 * pad
        val oh = h + 2 * pad
        val inside = BooleanArray(ow * oh)
        val src = FloatArray(ow * oh)
        for (y in 0 until h) for (x in 0 until w) {
            val a = alpha[y * w + x].toInt() and 0xFF
            val i = (y + pad) * ow + x + pad
            src[i] = a / 255f
            inside[i] = a >= 128
        }
        val dist = distance(inside, ow, oh)
        val out = IntArray(ow * oh)
        val cr = (CREAM shr 16) and 0xFF; val cg = (CREAM shr 8) and 0xFF; val cb = CREAM and 0xFF
        val lr = (LINE shr 16) and 0xFF; val lg = (LINE shr 8) and 0xFF; val lb = LINE and 0xFF
        for (i in out.indices) {
            val d = dist[i]
            val rim = max(src[i], clamp01(radius + 0.5f - d))
            val line = LINE_ALPHA * clamp01(radius + 1.5f - d)
            val a = rim + line * (1f - rim)
            if (a <= 0.002f) continue
            val wc = rim / a
            val wl = line * (1f - rim) / a
            val r = (cr * wc + lr * wl).toInt().coerceIn(0, 255)
            val g = (cg * wc + lg * wl).toInt().coerceIn(0, 255)
            val b = (cb * wc + lb * wl).toInt().coerceIn(0, 255)
            out[i] = ((a * 255f + 0.5f).toInt().coerceIn(0, 255) shl 24) or (r shl 16) or (g shl 8) or b
        }
        return Result(out, ow, oh, pad)
    }

    private fun clamp01(v: Float) = min(1f, max(0f, v))

    /** Euclidean distance from each pixel to the nearest inside pixel (0 inside). Felzenszwalb's two-pass transform. */
    fun distance(inside: BooleanArray, w: Int, h: Int): FloatArray {
        val inf = 1e20
        val f = DoubleArray(w * h) { if (inside[it]) 0.0 else inf }
        val n = max(w, h)
        val col = DoubleArray(n); val d = DoubleArray(n); val v = IntArray(n); val z = DoubleArray(n + 1)
        for (x in 0 until w) {
            for (y in 0 until h) col[y] = f[y * w + x]
            dt1d(col, h, d, v, z)
            for (y in 0 until h) f[y * w + x] = d[y]
        }
        for (y in 0 until h) {
            for (x in 0 until w) col[x] = f[y * w + x]
            dt1d(col, w, d, v, z)
            for (x in 0 until w) f[y * w + x] = d[x]
        }
        return FloatArray(w * h) { sqrt(min(f[it], 1e12)).toFloat() }
    }

    private fun dt1d(f: DoubleArray, n: Int, d: DoubleArray, v: IntArray, z: DoubleArray) {
        var k = 0
        v[0] = 0; z[0] = -1e30; z[1] = 1e30
        for (q in 1 until n) {
            var s: Double
            while (true) {
                val p = v[k]
                s = ((f[q] + q.toDouble() * q) - (f[p] + p.toDouble() * p)) / (2.0 * q - 2.0 * p)
                if (s <= z[k] && k > 0) k-- else break
            }
            k++
            v[k] = q; z[k] = s; z[k + 1] = 1e30
        }
        k = 0
        for (q in 0 until n) {
            while (z[k + 1] < q) k++
            val p = v[k]
            d[q] = (q - p).toDouble() * (q - p) + f[p]
        }
    }
}

/** The tight contact shadow under the boots (spec CB-8 to CB-10). */
object ContactShadow {
    const val BOOT_SCALE = 1.3f
    const val HEIGHT_RATIO = 0.18f
    const val CENTRE_ALPHA = 0.55f
    const val WIDE_ALPHA_FACTOR = 0.4f
    const val COLOUR = 0xFF1A0D20.toInt()
    const val MAX_SHIFT_DP = 2f

    // Boot extents as shares of the feet span, measured on the base layer's alpha 35 px above the soles.
    private val LEFT_BOOT = floatArrayOf(0f, 0.236f)
    private val RIGHT_BOOT = floatArrayOf(0.669f, 1f)

    /** [cy] is the centre; the top edge (cy - ry) sits on the soles at ground_y. */
    class Ellipse(val cx: Float, val cy: Float, val rx: Float, val ry: Float, val alphaFactor: Float)

    /** Left boot, right boot, then the wide one that joins them. Canvas pixels times [k]. */
    fun ellipses(feetX0: Float, feetX1: Float, groundY: Float, k: Float): List<Ellipse> {
        val span = feetX1 - feetX0
        fun boot(r: FloatArray, factor: Float): Ellipse {
            val bootW = (r[1] - r[0]) * span
            val w = bootW * BOOT_SCALE
            val h = w * HEIGHT_RATIO
            return Ellipse((feetX0 + (r[0] + r[1]) / 2f * span) * k, (groundY + h / 2f) * k, w / 2f * k, h / 2f * k, factor)
        }
        val wideW = span * 1.2f
        val wideH = wideW * HEIGHT_RATIO
        val wide = Ellipse((feetX0 + feetX1) / 2f * k, (groundY + wideH / 2f) * k, wideW / 2f * k, wideH / 2f * k, WIDE_ALPHA_FACTOR)
        return listOf(boot(LEFT_BOOT, 1f), boot(RIGHT_BOOT, 1f), wide)
    }

    /** Sideways shift that follows the weight shift, never more than 2 dp. */
    fun shiftPx(headDriftDp: Float, density: Float): Float = headDriftDp.coerceIn(-MAX_SHIFT_DP, MAX_SHIFT_DP) * density
}
