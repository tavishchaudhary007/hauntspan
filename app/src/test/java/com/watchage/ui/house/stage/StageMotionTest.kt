package com.watchage.ui.house.stage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class StageMotionTest {

    private val frameMs = 33L

    private fun samples(lamp: LampFlicker, seconds: Int): List<Float> =
        (0L until seconds * 1000L step frameMs).map { lamp.levelAt(it) }

    @Test
    fun `steady lamp stays at full brightness`() {
        assertTrue(samples(LampFlicker(1, unsteady = false), 30).all { it == LampFlicker.STEADY })
    }

    @Test
    fun `unsteady lamp has near-blackouts and bright moments`() {
        val s = samples(LampFlicker(11, unsteady = true), 60)
        assertTrue(s.any { it <= LampFlicker.BLACKOUT_MAX })
        assertTrue(s.any { it >= 0.78f })
    }

    @Test
    fun `unsteady flicker is uneven, not a regular blink`() {
        val s = samples(LampFlicker(11, unsteady = true), 60)
        // Length of each run of "dark" frames (below 0.7). A regular blink would repeat one length.
        val runs = mutableListOf<Int>()
        var run = 0
        for (v in s) {
            if (v < 0.7f) run++ else if (run > 0) { runs.add(run); run = 0 }
        }
        assertTrue("need several dark runs", runs.size >= 5)
        val gaps = mutableListOf<Int>()
        var bright = 0
        var seenDark = false
        for (v in s) {
            if (v < 0.7f) { if (seenDark && bright > 0) gaps.add(bright); bright = 0; seenDark = true } else bright++
        }
        assertTrue("bright gaps must vary", gaps.toSet().size >= 4)
    }

    @Test
    fun `two lamps flicker out of sync`() {
        val a = samples(LampFlicker(11, unsteady = true), 30)
        val b = samples(LampFlicker(29, unsteady = true), 30)
        val differing = a.indices.count { kotlin.math.abs(a[it] - b[it]) > 0.2f }
        assertTrue(differing > a.size / 10)
    }

    @Test
    fun `ghost stays on screen, freezes completely, then darts`() {
        val g = GhostMotion(101)
        var frozenFrames = 0
        var longestFreezeStill = true
        var maxDartJump = 0f
        var prevX = g.x
        var prevY = g.y
        var sawDrift = false
        var prevPhase = g.phase
        repeat((120_000L / frameMs).toInt()) {
            g.step(frameMs)
            assertTrue(g.x in GhostMotion.MIN_X..GhostMotion.MAX_X)
            assertTrue(g.y in GhostMotion.MIN_Y..GhostMotion.MAX_Y)
            val moved = hypot(g.x - prevX, g.y - prevY)
            when (g.phase) {
                GhostMotion.Phase.FROZEN -> {
                    frozenFrames++
                    // Judge only frames that began frozen (the first one still holds the last drift step).
                    if (prevPhase == GhostMotion.Phase.FROZEN && moved > 0f) longestFreezeStill = false
                }
                GhostMotion.Phase.DART -> maxDartJump = maxOf(maxDartJump, moved)
                GhostMotion.Phase.DRIFT -> sawDrift = true
            }
            prevPhase = g.phase
            prevX = g.x
            prevY = g.y
        }
        assertTrue(sawDrift)
        assertTrue("ghost should freeze", frozenFrames > 0)
        assertTrue("frozen ghost must not move at all", longestFreezeStill)
        // A dart covers a lot of ground in one frame compared with slow drifting.
        assertTrue("dart should be fast", maxDartJump > 0.02f)
    }

    @Test
    fun `different ghosts take different paths`() {
        val a = GhostMotion(101)
        val b = GhostMotion(138)
        repeat(300) { a.step(frameMs); b.step(frameMs) }
        assertTrue(hypot(a.x - b.x, a.y - b.y) > 0.01f)
        assertEquals(GhostMotion.Phase.values().size, 3)
    }
}
