package com.watchage.futureself

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Spec real-call-realism RR-3 and RR-5. */
class RealCallLookTest {
    @Test fun labRoundTripWithin1e3() {
        val lab = FloatArray(3); val back = FloatArray(3)
        for (r in 0..10) for (g in 0..10) for (b in 0..10) {
            val c = floatArrayOf(r / 10f, g / 10f, b / 10f)
            Lab.fromSrgb(c[0], c[1], c[2], lab); Lab.toSrgb(lab[0], lab[1], lab[2], back)
            for (i in 0..2) assertEquals(c[i], back[i], 1e-3f)
        }
    }

    @Test fun labKnownColours() {
        val lab = FloatArray(3)
        Lab.fromSrgb(1f, 1f, 1f, lab); assertEquals(100f, lab[0], 0.1f)
        Lab.fromSrgb(0f, 0f, 0f, lab); assertEquals(0f, lab[0], 0.1f)
    }

    private fun stats(mean: Float, sd: Float) = LabStats(floatArrayOf(mean, mean / 2, -mean / 4), floatArrayOf(sd, sd / 2, sd / 3))

    @Test fun coefficientsMatchFormula() {
        val s = LabStats(floatArrayOf(60f, 10f, 15f), floatArrayOf(20f, 8f, 6f))
        val d = LabStats(floatArrayOf(40f, -5f, 5f), floatArrayOf(30f, 10f, 9f))
        val k = 0.5f
        val c = ColorTransfer.coefficients(s, d, k)
        for (i in 0..2) {
            val r = d.sd[i] / s.sd[i]
            assertEquals(1f + k * (r - 1f), c.gain[i], 1e-5f)
            assertEquals(k * (d.mean[i] - s.mean[i] * r), c.offset[i], 1e-4f)
        }
    }

    @Test fun halfwayAtHalfStrength() {
        val s = LabStats(floatArrayOf(60f, 10f, 15f), floatArrayOf(20f, 8f, 6f))
        val d = LabStats(floatArrayOf(40f, -5f, 5f), floatArrayOf(30f, 10f, 9f))
        val c = ColorTransfer.coefficients(s, d)
        val out = FloatArray(3)
        c.apply(s.mean, out)
        for (i in 0..2) assertEquals((s.mean[i] + d.mean[i]) / 2f, out[i], 1e-3f)
    }

    @Test fun identityWhenStatsEqual() {
        val s = stats(50f, 12f)
        val c = ColorTransfer.coefficients(s, stats(50f, 12f))
        for (i in 0..2) { assertEquals(1f, c.gain[i], 1e-6f); assertEquals(0f, c.offset[i], 1e-4f) }
    }

    @Test fun statsFromPixelsHonourWeights() {
        // Two pixels count (weight above 0.5), one white pixel with weight 0 does not.
        val rgb = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 1f, 1f, 1f)
        val st = LabStats.of(rgb, floatArrayOf(1f, 1f, 0f))
        assertNotNull(st)
        assertEquals(0f, st!!.mean[0], 0.1f)
        assertEquals(0f, st.sd[0], 0.1f)
        assertEquals(null, LabStats.of(rgb, floatArrayOf(0f, 0f, 0f)))
    }

    @Test fun lightWrapOnlyOnEdgeAlpha() {
        assertEquals(0f, LightWrap.weight(0f), 0f)
        assertEquals(0f, LightWrap.weight(0.04f), 0f)
        assertEquals(0f, LightWrap.weight(0.61f), 0f)
        assertEquals(0f, LightWrap.weight(1f), 0f)
        assertTrue(LightWrap.weight(0.1f) > 0f)
        assertTrue(LightWrap.weight(0.55f) > 0f)
        var max = 0f
        for (i in 0..1000) max = maxOf(max, LightWrap.weight(i / 1000f))
        assertEquals(0.35f, max, 1e-3f)
        assertTrue(max <= 0.35f + 1e-6f)
    }

    @Test fun handheldBoundedSmoothAndDeterministic() {
        for (seed in intArrayOf(1, 42, -7)) {
            var px = Handheld.x(0f, seed); var py = Handheld.y(0f, seed)
            for (i in 1..10_000) {
                val t = i * 0.016f
                val x = Handheld.x(t, seed); val y = Handheld.y(t, seed)
                assertTrue(abs(x) <= 3f && abs(y) <= 3f)
                assertTrue(abs(x - px) < 0.5f && abs(y - py) < 0.5f)
                px = x; py = y
            }
        }
        assertEquals(Handheld.offset(12.3f, 5), Handheld.offset(12.3f, 5))
        assertTrue(Handheld.offset(12.3f, 5) != Handheld.offset(12.3f, 6))
    }

    @Test fun boxBlurKeepsFlatAndSpreadsEdge() {
        val w = 8; val h = 8
        val flat = IntArray(w * h) { 0xFF336699.toInt() }
        BoxBlur.blur(flat, w, h, 2)
        assertTrue(flat.all { it == 0xFF336699.toInt() })
        val edge = IntArray(w * h) { if (it % w < 4) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        BoxBlur.blur(edge, w, h, 2)
        val mid = edge[3] and 255
        assertTrue(mid in 1..254)
    }
}
