package com.watchage.pulse

import com.watchage.pulse.PulseConstants as C
import kotlin.math.abs

/** One frame's centre-region numbers, all 0-255: mean red, mean luma (Y), and the red spread. */
data class FrameStats(val red: Double, val luma: Double, val spread: Double)

/** What is wrong with the finger right now (spec heart-in-a-jar HJ-3.6, HJ-4). */
enum class FingerIssue { NONE, NO_FINGER, TOO_BRIGHT, TOO_HARD, MOTION }

/**
 * Per-frame finger check. Keeps only the previous frame and a short ring of red values, so it can
 * spot motion (a big jump between frames) and pressing too hard (red pinned at the top with no
 * pulse ripple). Pure Kotlin.
 */
class FingerCheck {
    private var prevRed = Double.NaN
    private val ring = DoubleArray(RING)
    private var count = 0
    private var head = 0

    fun reset() { prevRed = Double.NaN; count = 0; head = 0 }

    fun check(f: FrameStats): FingerIssue {
        val jump = if (prevRed.isNaN()) 0.0 else abs(f.red - prevRed)
        prevRed = f.red
        val issue = classify(f)
        if (issue != FingerIssue.NONE) { count = 0; return issue }
        ring[head] = f.red; head = (head + 1) % RING; if (count < RING) count++
        if (jump > C.MOTION_JUMP) { count = 0; return FingerIssue.MOTION }
        if (count == RING) {
            var lo = Double.MAX_VALUE; var hi = -Double.MAX_VALUE; var sum = 0.0
            for (v in ring) { lo = minOf(lo, v); hi = maxOf(hi, v); sum += v }
            if (sum / RING >= C.SATURATED_RED && hi - lo < C.FLAT_RIPPLE) return FingerIssue.TOO_HARD
        }
        return FingerIssue.NONE
    }

    companion object {
        /** About 2 s at 30 fps. */
        const val RING = 60

        /** The single-frame part of the check: coverage and light. */
        fun classify(f: FrameStats): FingerIssue {
            val redDominant = f.luma <= 0.0 || f.red / f.luma >= C.RED_DOMINANCE
            return when {
                f.red < C.MIN_RED -> FingerIssue.NO_FINGER
                !redDominant && f.luma >= C.BRIGHT_LUMA -> FingerIssue.TOO_BRIGHT
                !redDominant -> FingerIssue.NO_FINGER
                f.spread > C.MAX_SPREAD -> FingerIssue.TOO_BRIGHT     // uneven: the lens is not fully covered
                else -> FingerIssue.NONE
            }
        }
    }
}
