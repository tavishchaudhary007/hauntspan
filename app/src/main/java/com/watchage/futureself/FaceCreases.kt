package com.watchage.futureself

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Procedural creases anchored to MediaPipe landmarks (FSV2-9). [lm] holds x,y pairs for the 468 face
 * points in pixels, recomputed every frame, so creases follow the mouth. Every aging effect is multiplied
 * by [weight], which is exactly 0 inside the lips, eyes and nostrils and feathers to 1 outside.
 */
class FaceCreases(private val lm: FloatArray, private val featherPx: Float = 3f) {

    enum class Kind { NASOLABIAL, MARIONETTE, CROWS_FEET, FOREHEAD }
    class Crease(val kind: Kind, val points: List<Pair<Float, Float>>)

    private fun x(i: Int) = lm[2 * i]
    private fun y(i: Int) = lm[2 * i + 1]
    private fun loop(ids: IntArray) = FloatArray(ids.size * 2) { if (it % 2 == 0) x(ids[it / 2]) else y(ids[it / 2]) }

    /** The loops nothing may be drawn on. */
    val exclusions: List<FloatArray> by lazy { listOf(loop(OUTER_LIPS), loop(LEFT_EYE), loop(RIGHT_EYE), loop(NOSTRILS)) }
    val lips: FloatArray by lazy { loop(OUTER_LIPS) }

    /** Face height in pixels (forehead top to chin). */
    val faceHeight: Float get() = hypot(x(10) - x(152), y(10) - y(152))

    /** 0 on or inside an excluded loop, rising to 1 over [featherPx] outside it. */
    fun mask(px: Float, py: Float): Float {
        var m = 1f
        for (poly in exclusions) {
            val d = signedDistance(poly, px, py)          // negative inside
            val v = if (d <= 0f) 0f else min(1f, d / featherPx)
            if (v < m) m = v
        }
        return m
    }

    /** The strength of aging at a pixel: [strength] (0..1, from the looks age) times the mask. */
    fun weight(px: Float, py: Float, strength: Float): Float = strength.coerceIn(0f, 1f) * mask(px, py)

    /** Crease strength from the looks age. */
    fun strength(looksAge: Double): Float = AgingMath.intensity(looksAge).toFloat()

    fun creases(): List<Crease> {
        val out = ArrayList<Crease>()
        val fh = faceHeight
        // Nasolabial folds: from the nose wing to just outside each mouth corner.
        for ((wing, corner) in listOf(129 to 61, 358 to 291)) {
            val dx = x(corner) - x(wing); val dy = y(corner) - y(wing)
            val ox = if (x(corner) < x(1)) -1f else 1f           // outside the corner
            out += Crease(Kind.NASOLABIAL, listOf(
                x(wing) to y(wing),
                (x(wing) + dx * 0.6f + ox * fh * 0.01f) to (y(wing) + dy * 0.6f),
                (x(corner) + ox * fh * 0.025f) to (y(corner) - fh * 0.005f)))
        }
        // Marionette lines: from the mouth corners downward.
        for (corner in intArrayOf(61, 291)) {
            val ox = if (x(corner) < x(1)) -1f else 1f
            out += Crease(Kind.MARIONETTE, listOf(
                (x(corner) + ox * fh * 0.01f) to (y(corner) + fh * 0.02f),
                (x(corner) + ox * fh * 0.02f) to (y(corner) + fh * 0.07f),
                (x(corner) + ox * fh * 0.015f) to (y(corner) + fh * 0.12f)))
        }
        // Crow's feet: three short lines fanning out from each outer eye corner.
        for (c in intArrayOf(33, 263)) {
            val ox = if (x(c) < x(1)) -1f else 1f
            for (k in -1..1) out += Crease(Kind.CROWS_FEET, listOf(
                (x(c) + ox * fh * 0.015f) to y(c),
                (x(c) + ox * fh * 0.055f) to (y(c) + k * fh * 0.025f)))
        }
        // Forehead lines: between the brows and the hairline.
        val bx = x(9); val by = y(9); val tx = x(10); val ty = y(10)
        val half = abs(x(336) - x(107)) * 0.9f
        for (i in 1..3) {
            val t = i / 4f
            val cx = bx + (tx - bx) * t; val cy = by + (ty - by) * t
            out += Crease(Kind.FOREHEAD, listOf((cx - half) to cy, (cx) to (cy - fh * 0.004f), (cx + half) to cy))
        }
        return out
    }

    companion object {
        /** MediaPipe face mesh outer lip loop. */
        val OUTER_LIPS = intArrayOf(61, 185, 40, 39, 37, 0, 267, 269, 270, 409, 291, 375, 321, 405, 314, 17, 84, 181, 91, 146)
        val LEFT_EYE = intArrayOf(33, 7, 163, 144, 145, 153, 154, 155, 133, 173, 157, 158, 159, 160, 161, 246)
        val RIGHT_EYE = intArrayOf(362, 382, 381, 380, 374, 373, 390, 249, 263, 466, 388, 387, 386, 385, 384, 398)
        /** The nose base around both nostrils: alar wings, columella and nostril floor. */
        val NOSTRILS = intArrayOf(129, 64, 98, 97, 2, 326, 327, 294, 358)

        /** Distance from a point to a closed polygon: negative inside, positive outside. */
        fun signedDistance(poly: FloatArray, px: Float, py: Float): Float {
            val n = poly.size / 2
            var inside = false
            var best = Float.MAX_VALUE
            var j = n - 1
            for (i in 0 until n) {
                val xi = poly[2 * i]; val yi = poly[2 * i + 1]
                val xj = poly[2 * j]; val yj = poly[2 * j + 1]
                if ((yi > py) != (yj > py) && px < (xj - xi) * (py - yi) / (yj - yi) + xi) inside = !inside
                best = min(best, segDist(px, py, xi, yi, xj, yj))
                j = i
            }
            return if (inside) -best else best
        }

        private fun segDist(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
            val vx = bx - ax; val vy = by - ay
            val l2 = vx * vx + vy * vy
            val t = if (l2 == 0f) 0f else max(0f, min(1f, ((px - ax) * vx + (py - ay) * vy) / l2))
            return sqrt((px - (ax + t * vx)).let { it * it } + (py - (ay + t * vy)).let { it * it })
        }
    }
}
