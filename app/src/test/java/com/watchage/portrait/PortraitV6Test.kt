package com.watchage.portrait

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** v6: background stage, glow strength and the mask feather (spec portrait PR-13, PR-14). */
class PortraitV6Test {

    @Test fun backgroundIsOneStageBehindAndStopsAtThree() {
        assertEquals(0f, ParlourArt.stageFor(0f), 0f)
        assertEquals(0f, ParlourArt.stageFor(1f), 0f)
        assertEquals(1f, ParlourArt.stageFor(2f), 0f)
        assertEquals(2f, ParlourArt.stageFor(3f), 0f)
        assertEquals(3f, ParlourArt.stageFor(4f), 0f)
        assertEquals(1.5f, ParlourArt.stageFor(2.5f), 1e-6f)
    }

    @Test fun glowWeakerAtStageThree() {
        assertEquals(1f, ParlourArt.glowFactor(0f), 0f)
        assertEquals(1f, ParlourArt.glowFactor(1f), 0f)
        assertTrue(ParlourArt.glowFactor(3f) < ParlourArt.glowFactor(2f))
        assertEquals(0.65f, ParlourArt.glowFactor(3f), 1e-6f)
    }

    @Test fun nameplateText() {
        assertEquals("Hauntspan age: 34", FrameArt.nameplateText("34"))
    }

    @Test fun featherIsSoftAndKeepsTheInside() {
        val w = 64
        val h = 64
        // A person square in the middle, hard edged.
        val conf = FloatArray(w * h) { i -> if (i % w in 16..47 && i / w in 16..47) 1f else 0f }
        val a = MaskMath.feather(conf, w, h, radius = 2)
        assertTrue("inside stays solid", a[32 * w + 32] > 0.99f)
        assertTrue("outside stays clear", a[2 * w + 2] < 0.01f)
        val edge = a[32 * w + 16]
        assertTrue("edge is soft, $edge", edge in 0.2f..0.8f)
        // Monotonic across the edge.
        var last = -1f
        for (x in 8..24) { val v = a[32 * w + x]; assertTrue(v >= last - 1e-5f); last = v }
    }

    @Test fun smoothstepEnds() {
        assertEquals(0f, MaskMath.smooth(0.2f), 0f)
        assertEquals(1f, MaskMath.smooth(0.9f), 0f)
        assertEquals(0.5f, MaskMath.smooth((MaskMath.LOW + MaskMath.HIGH) / 2f), 1e-5f)
    }
}
