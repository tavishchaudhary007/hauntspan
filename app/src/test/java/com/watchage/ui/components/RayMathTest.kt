package com.watchage.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.watchage.ui.theme.Premium
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.random.Random

/** Spec ray-backdrop: seamless, continuous, slow, readable. */
class RayMathTest {

    private val breaths = FloatArray(RayMath.RAYS) { 1f }

    @Test fun noSeamAt360Degrees() {
        val twoPi = (2 * PI).toFloat()
        for (phase in floatArrayOf(0f, 1.3f, 4.9f)) {
            val a = RayMath.rays(-PI.toFloat() + 1e-4f, phase, breaths)
            val b = RayMath.rays(PI.toFloat() - 1e-4f, phase, breaths)
            assertEquals(a, b, 1e-2f)
            val p1 = RayMath.palette(-PI.toFloat() + 1e-4f, phase)
            val p2 = RayMath.palette(PI.toFloat() - 1e-4f, phase)
            for (c in 0..2) assertEquals(p1[c], p2[c], 1e-2f)
            // A whole turn of the angle gives the same field.
            assertEquals(RayMath.rays(0.7f, phase, breaths), RayMath.rays(0.7f + twoPi, phase, breaths), 1e-3f)
        }
    }

    @Test fun motionIsContinuousAcrossEveryWrap() {
        // Frame to frame (16 ms) the picture changes only a little, including across the 20 s,
        // 90 s and breath wraps and after hours of running. No jump, no restart.
        val starts = longArrayOf(0L, 19_990L, 89_990L, 3_600_000L - 10L, 10L * 3_600_000L)
        val b0 = FloatArray(RayMath.RAYS)
        val b1 = FloatArray(RayMath.RAYS)
        for (s in starts) {
            var t = s
            repeat(120) {
                RayMath.breaths(t, b0); RayMath.breaths(t + 16, b1)
                for (a in floatArrayOf(0f, 1f, 2.5f, -2f)) {
                    val r0 = RayMath.rays(a, RayMath.rayPhase(t), b0)
                    val r1 = RayMath.rays(a, RayMath.rayPhase(t + 16), b1)
                    assertTrue("ray jump at $t", abs(r1 - r0) < 0.05f)
                    val c0 = RayMath.palette(a, RayMath.wheelPhase(t))
                    val c1 = RayMath.palette(a, RayMath.wheelPhase(t + 16))
                    for (c in 0..2) assertTrue("colour jump at $t", abs(c1[c] - c0[c]) < 0.03f)
                }
                t += 16
            }
        }
    }

    @Test fun turnsAtTheRightSpeedsClockwise() {
        assertEquals(0f, RayMath.wheelPhase(20_000L), 1e-6f)
        assertEquals((PI / 2).toFloat(), RayMath.wheelPhase(5_000L), 1e-4f)
        assertEquals((PI / 2).toFloat(), RayMath.rayPhase(22_500L), 1e-4f)
        // Pattern(a - phase): as the phase grows, a feature moves to larger angles = clockwise on screen.
        val peak0 = (0 until 3600).maxBy { RayMath.rays(it / 3600f * 6.2832f, 0f, breaths) }
        val peak1 = (0 until 3600).maxBy { RayMath.rays(it / 3600f * 6.2832f, 0.1f, breaths) }
        assertTrue(((peak1 - peak0 + 3600) % 3600) in 1..200)
    }

    @Test fun breathingIsSlowAndSoft() {
        for (i in 0 until RayMath.RAYS) {
            assertTrue(RayMath.breathPeriodMs[i] in 4_000L..9_000L)    // at most 0.25 pulses a second
            var t = 0L
            while (t < 20_000L) { assertTrue(RayMath.breath(i, t) in 0.699f..1.001f); t += 50 }
        }
        val now = (0 until RayMath.RAYS).map { RayMath.breath(it, 7_300L) }
        assertTrue("not in sync", now.max() - now.min() > 0.1f)
    }

    @Test fun textKeeps45To1OverTheBrightestRays() {
        val rng = Random(5)
        // v3: back to body-text safety (TextSecondary), as in v1.
        val texts = listOf(Premium.TextPrimary, Premium.TextSecondary)
        repeat(4000) {
            // Any colour, up to far brighter than the shader can make, at any height.
            val rgb = floatArrayOf(rng.nextFloat() * 3f, rng.nextFloat() * 3f, rng.nextFloat() * 3f)
            val out = RayMath.capAndScrim(rgb, RayMath.scrim(rng.nextFloat()))
            val bg = Color(out[0].coerceIn(0f, 1f), out[1].coerceIn(0f, 1f), out[2].coerceIn(0f, 1f))
            for (t in texts) assertTrue("contrast ${contrast(t, bg)}", contrast(t, bg) >= 4.5)
        }
    }

    @Test fun fallbackStaysReadable() {
        val total = RayMath.FALLBACK_RAYS + RayMath.FALLBACK_CORE + RayMath.FALLBACK_STREAK
        assertTrue(total <= RayMath.fallbackTotalAllowed())
        val v = total * (1f - RayMath.SCRIM_TOP)
        val bg = Color(v, v, v)
        assertTrue(contrast(Premium.TextSecondary, bg) >= 4.5)
    }

    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble()
        val lb = b.luminance().toDouble()
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }
}
