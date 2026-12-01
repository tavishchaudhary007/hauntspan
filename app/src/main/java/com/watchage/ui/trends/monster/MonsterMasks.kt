package com.watchage.ui.trends.monster

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Exact part masks (spec stitched-monster v5, SM-13 to SM-15). Pure Kotlin: the alpha bytes of each
 * part's mask, hit testing on them, the rim-glow ring maths and the stitch points along a mask edge.
 * All numbers are canvas pixels (the 831 x 1296 art canvas).
 */

/** The JSON name of a part's mask (`part_masks` in monster_anchors.json). */
fun BodyPart.maskKey(): String = when (this) {
    BodyPart.BRAIN -> "brain"
    BodyPart.EYES -> "eyes"
    BodyPart.HEART -> "heart"
    BodyPart.LUNGS -> "lungs"
    BodyPart.NECK_BOLTS -> "neck_bolts"
    BodyPart.VEINS -> "wrist_veins"
    BodyPart.ARMS -> "arms"
    BodyPart.BELLY -> "belly"
    BodyPart.LEGS -> "legs"
}

/**
 * One mask's alpha (0..255), stored only inside its box: [alpha] is [width] x [height] bytes whose
 * top-left corner sits at canvas pixel ([left], [top]).
 */
class MaskGrid(val left: Int, val top: Int, val width: Int, val height: Int, val alpha: ByteArray) {
    fun coverage(x: Int, y: Int): Int {
        val cx = x - left
        val cy = y - top
        if (cx < 0 || cy < 0 || cx >= width || cy >= height) return 0
        return alpha[cy * width + cx].toInt() and 0xFF
    }

    fun covers(x: Int, y: Int): Boolean = coverage(x, y) > MonsterMasks.HIT_ALPHA

    /** Squared distance from ([x], [y]) to the nearest covered pixel within [radius], or -1 when none. */
    fun nearestDistSq(x: Float, y: Float, radius: Float): Float {
        val x0 = max(left, (x - radius).toInt()); val x1 = min(left + width - 1, (x + radius).toInt() + 1)
        val y0 = max(top, (y - radius).toInt()); val y1 = min(top + height - 1, (y + radius).toInt() + 1)
        var best = -1f
        for (yy in y0..y1) for (xx in x0..x1) {
            if (!covers(xx, yy)) continue
            val dx = xx - x; val dy = yy - y
            val d = dx * dx + dy * dy
            if (best < 0f || d < best) best = d
        }
        return best
    }
}

/** The nine masks together. */
class MonsterMasks(val grids: Map<BodyPart, MaskGrid>) {

    /**
     * The part at canvas point ([x], [y]). A part whose mask alpha is above 50% there wins, in
     * [PRIORITY] order. Otherwise a small part ([SMALL]) within [minRadius] pixels of its mask wins
     * (the nearest; ties go to the earlier in priority), which gives a 48 dp target. Null if none.
     */
    fun hitTest(x: Float, y: Float, minRadius: Float): BodyPart? {
        val xi = x.roundToInt(); val yi = y.roundToInt()
        for (p in PRIORITY) if (grids[p]?.covers(xi, yi) == true) return p
        var best: BodyPart? = null
        var bestD = Float.MAX_VALUE
        val r2 = minRadius * minRadius
        for (p in PRIORITY) {
            if (p !in SMALL) continue
            val d = grids[p]?.nearestDistSq(x, y, minRadius) ?: continue
            if (d >= 0f && d <= r2 && d < bestD) { bestD = d; best = p }
        }
        return best
    }

    companion object {
        /** Alpha above this (50%) counts as the part (SM-15.1). */
        const val HIT_ALPHA = 127

        /** Front to back: eyes, neck_bolts, wrist_veins, heart, lungs, belly, brain, arms, legs. */
        val PRIORITY = listOf(
            BodyPart.EYES, BodyPart.NECK_BOLTS, BodyPart.VEINS, BodyPart.HEART, BodyPart.LUNGS,
            BodyPart.BELLY, BodyPart.BRAIN, BodyPart.ARMS, BodyPart.LEGS
        )

        /** Parts too small to tap exactly: they get the 48 dp hit area. */
        val SMALL = setOf(BodyPart.EYES, BodyPart.NECK_BOLTS, BodyPart.VEINS)

        /**
         * The rim ring (SM-14.1): blur the mask, subtract the original, keep what is outside it.
         * [alpha] is [w] x [h] bytes with a margin of at least [radius] pixels around the mask so the
         * ring has room. [gain] brightens the thin ring. Returns the ring as alpha bytes.
         */
        fun ring(alpha: ByteArray, w: Int, h: Int, radius: Int, gain: Float): ByteArray {
            val blurred = blur(blur(alpha, w, h, radius), w, h, max(1, radius / 2))
            val out = ByteArray(w * h)
            for (i in out.indices) {
                val d = (blurred[i].toInt() and 0xFF) - (alpha[i].toInt() and 0xFF)
                out[i] = (d * gain).roundToInt().coerceIn(0, 255).toByte()
            }
            return out
        }

        /** A box blur of radius [r] along both axes; pixels outside count as empty. */
        fun blur(src: ByteArray, w: Int, h: Int, r: Int): ByteArray {
            val tmp = ByteArray(w * h)
            val span = 2 * r + 1
            for (y in 0 until h) {
                var sum = 0
                for (x in -r..r) if (x in 0 until w) sum += src[y * w + x].toInt() and 0xFF
                for (x in 0 until w) {
                    tmp[y * w + x] = (sum / span).toByte()
                    val out = x - r; val inn = x + r + 1
                    if (out >= 0) sum -= src[y * w + out].toInt() and 0xFF
                    if (inn < w) sum += src[y * w + inn].toInt() and 0xFF
                }
            }
            val dst = ByteArray(w * h)
            for (x in 0 until w) {
                var sum = 0
                for (y in -r..r) if (y in 0 until h) sum += tmp[y * w + x].toInt() and 0xFF
                for (y in 0 until h) {
                    dst[y * w + x] = (sum / span).toByte()
                    val out = y - r; val inn = y + r + 1
                    if (out >= 0) sum -= tmp[out * w + x].toInt() and 0xFF
                    if (inn < h) sum += tmp[inn * w + x].toInt() and 0xFF
                }
            }
            return dst
        }

        /**
         * Points along a mask's edge, at most one per [spacing] x [spacing] cell, as
         * (x, y, tx, ty) in canvas pixels with (tx, ty) the unit direction along the edge. Used for
         * the stitch marks, the dashed no-data outline and the sparks. Deterministic.
         */
        fun edgeSamples(g: MaskGrid, spacing: Int): FloatArray {
            val cols = g.width / spacing + 1
            val rows = g.height / spacing + 1
            val used = BooleanArray(cols * rows)
            val out = ArrayList<Float>()
            for (cy in 0 until g.height) for (cx in 0 until g.width) {
                val x = g.left + cx; val y = g.top + cy
                if (!g.covers(x, y)) continue
                if (g.covers(x - 1, y) && g.covers(x + 1, y) && g.covers(x, y - 1) && g.covers(x, y + 1)) continue
                val cell = (cy / spacing) * cols + (cx / spacing)
                if (used[cell]) continue
                used[cell] = true
                val gx = (g.coverage(x + 2, y) - g.coverage(x - 2, y)).toFloat()
                val gy = (g.coverage(x, y + 2) - g.coverage(x, y - 2)).toFloat()
                val len = hypot(gx, gy)
                out += x.toFloat(); out += y.toFloat()
                if (len < 1e-3f) { out += 1f; out += 0f } else { out += -gy / len; out += gx / len }
            }
            return out.toFloatArray()
        }
    }
}
