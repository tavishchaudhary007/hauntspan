package com.watchage.wear

import com.watchage.wear.shared.WatchSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchTest {

    private val s = WatchSummary(43, 40, 46, 1.02, 3, badNight = true, demo = false, updatedAtMs = 1_000_000L)

    @Test
    fun `summary survives the Data Layer round trip`() {
        assertEquals(s, WatchSummary.fromMap(s.toMap()))
    }

    @Test
    fun `summary with a missing or wrong key is rejected`() {
        assertNull(WatchSummary.fromMap(s.toMap() - WatchSummary.KEY_AGE))
        assertNull(WatchSummary.fromMap(s.toMap() + (WatchSummary.KEY_GHOSTS to "3")))
    }

    @Test
    fun `stale after two days`() {
        assertFalse(s.isStale(s.updatedAtMs + WatchSummary.STALE_AFTER_MS))
        assertTrue(s.isStale(s.updatedAtMs + WatchSummary.STALE_AFTER_MS + 1))
    }

    @Test
    fun `ghost and range text`() {
        assertEquals("3 ghosts this week", s.ghostText())
        assertEquals("1 ghost this week", s.copy(ghostCount = 1).ghostText())
        assertEquals("no ghosts this week", s.copy(ghostCount = 0).ghostText())
        assertEquals("likely 40 to 46", s.rangeText())
    }

    @Test
    fun `same summary ignores only the time`() {
        assertTrue(s.sameAs(s.copy(updatedAtMs = 5)))
        assertFalse(s.sameAs(s.copy(age = 44)))
    }

    @Test
    fun `steady after good sleep`() {
        val f = WatchFlicker(11, unsteady = false)
        assertTrue((0L..60_000L step 16).all { f.levelAt(it) == WatchFlicker.STEADY })
    }

    @Test
    fun `bad night flickers, never more than 3 flashes a second`() {
        val f = WatchFlicker(11, unsteady = true)
        val levels = (0L..120_000L step 10).map { it to f.levelAt(it) }
        val darkStarts = levels.zipWithNext().filter { (a, b) -> a.second >= WatchFlicker.DARK_LEVEL && b.second < WatchFlicker.DARK_LEVEL }.map { it.second.first }
        assertTrue("it should flicker", darkStarts.size > 20)
        // In any 1-second window, at most 3 flashes.
        darkStarts.forEach { t -> assertTrue(darkStarts.count { it in t until t + 1000 } <= 3) }
    }
}
