package com.watchage.futureself

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Where the pumpkin sits in the call (FSV2-11). Pure maths; the drawing reuses the Home pumpkin art. */
object PumpkinPlacement {
    /** The pumpkin is about this share of the screen height (its diameter). */
    const val HEIGHT_SHARE = 0.35f
    /** It is lifted onto an implied shelf by this share of the screen height. */
    const val SHELF_LIFT = 0.02f

    data class Spot(val cx: Float, val cy: Float, val radius: Float, val lowerCorner: Boolean) {
        val box: Box get() = Box(cx - radius, cy - radius, cx + radius, cy + radius)
    }

    /** A guess for the face box from the person box: the top 40%, the middle half. */
    fun faceBoxOf(person: Box): Box {
        val cx = (person.left + person.right) / 2f
        val fw = person.width * 0.5f
        return Box(cx - fw / 2f, person.top, cx + fw / 2f, person.top + person.height * 0.4f)
    }

    /**
     * Behind the shoulder, on the side with more empty room, never inside the face box. When the person
     * fills the frame, or no spot clears the face, it drops into the lower corner on the roomier side.
     */
    fun place(person: Box, screenW: Float, screenH: Float, face: Box = faceBoxOf(person)): Spot {
        val r = HEIGHT_SHARE * screenH / 2f
        val leftRoom = person.left
        val rightRoom = screenW - person.right
        val right = rightRoom >= leftRoom
        val margin = r * 0.1f
        val cy = (person.top + person.height * 0.5f - SHELF_LIFT * screenH).coerceIn(r, screenH - r)
        val cx = if (right) face.right + margin + r else face.left - margin - r
        val spot = Spot(cx.coerceIn(r, screenW - r), cy, r, false)
        val roomy = max(leftRoom, rightRoom)
        if (roomy >= r * 0.6f && !spot.box.intersects(face)) return spot
        val corner = Spot(if (right) screenW - r else r, screenH - r * 1.1f, r, true)
        return corner
    }
}

/** The pumpkin's look between fresh (healthy future) and rotten (declining future). */
data class PumpkinLook(
    val saturation: Float,
    val edgeDarkening: Float,
    /** Vertical scale: 1 = fresh, 0.96 = drooped. */
    val squashY: Float,
    val flickerDepth: Float,
    /** 0 = steady, 1 = irregular. */
    val flickerIrregular: Float,
    val fogAlpha: Float
) {
    companion object {
        val FRESH = PumpkinLook(1f, 0f, 1f, 0.04f, 0f, 0f)
        val ROTTEN = PumpkinLook(0.55f, 0.35f, 0.96f, 0.18f, 1f, 0.35f)

        fun of(declining: Boolean) = if (declining) ROTTEN else FRESH

        /** [t] 0 = [a], 1 = [b]. */
        fun blend(a: PumpkinLook, b: PumpkinLook, t: Float): PumpkinLook {
            val k = t.coerceIn(0f, 1f)
            fun l(x: Float, y: Float) = x + (y - x) * k
            return PumpkinLook(l(a.saturation, b.saturation), l(a.edgeDarkening, b.edgeDarkening), l(a.squashY, b.squashY),
                l(a.flickerDepth, b.flickerDepth), l(a.flickerIrregular, b.flickerIrregular), l(a.fogAlpha, b.fogAlpha))
        }
    }
}

/**
 * The carved number on a switch (FSV2-11.7): the candle goes out, the old number is gone, the new one
 * is lit. 600 ms in total, so it ends after the 400 ms face crossfade.
 */
object PumpkinNumber {
    const val TOTAL_MS = 600L
    private const val OUT_END = 250L
    private const val DARK_END = 350L

    /** True once the new age should be carved (the swap happens in the dark gap). */
    fun showNew(tMs: Long): Boolean = tMs >= (OUT_END + DARK_END) / 2

    /** The glow of the number, 0..1. With [reducedMotion] the swap is instant at full glow. */
    fun level(tMs: Long, reducedMotion: Boolean = false): Float {
        if (reducedMotion) return 1f
        return when {
            tMs <= 0 -> 1f
            tMs < OUT_END -> 1f - tMs / OUT_END.toFloat()
            tMs < DARK_END -> 0f
            tMs < TOTAL_MS -> (tMs - DARK_END) / (TOTAL_MS - DARK_END).toFloat()
            else -> 1f
        }
    }

    /** The age to carve at [tMs]. Reduced motion swaps at once. */
    fun age(tMs: Long, from: Int, to: Int, reducedMotion: Boolean = false): Int =
        if (reducedMotion || showNew(tMs)) to else from
}
