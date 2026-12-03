package com.watchage.wear

import com.watchage.wear.shared.WatchRoom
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

    private val rooms = (1..9).map { WatchRoom("Room $it", "Metric $it", "$it h", "+0.$it yr", it % 3) }

    @Test
    fun `the nine rooms survive the round trip and a summary without rooms still reads`() {
        val withRooms = s.copy(rooms = rooms)
        assertEquals(withRooms, WatchSummary.fromMap(withRooms.toMap()))
        assertEquals(9, WatchSummary.fromMap(withRooms.toMap())!!.rooms.size)
        assertFalse(s.toMap().containsKey(WatchSummary.KEY_ROOMS))           // an old phone app sends none
        assertEquals(emptyList<WatchRoom>(), WatchSummary.fromMap(s.toMap())!!.rooms)
    }

    @Test
    fun `a broken room list rejects the whole summary and text cannot break the format`() {
        val m = s.copy(rooms = rooms).toMap()
        assertNull(WatchSummary.fromMap(m + (WatchSummary.KEY_ROOMS to "only\tthree\tfields")))
        assertNull(WatchSummary.fromMap(m + (WatchSummary.KEY_ROOMS to "a\tb\tc\td\t7")))          // state out of range
        assertNull(WatchSummary.fromMap(m + (WatchSummary.KEY_ROOMS to 5)))                         // wrong type
        val tricky = WatchRoom("Bed\tChamber", "Sleep\nnow", "7 h", "+0.1 yr", 0)
        val back = WatchRoom.decode(WatchRoom.encode(listOf(tricky)))
        assertEquals(listOf(WatchRoom("Bed Chamber", "Sleep now", "7 h", "+0.1 yr", 0)), back)
        assertEquals(9, WatchRoom.decode(WatchRoom.encode(rooms + rooms)).size)                      // never more than nine
    }

    @Test
    fun `a new room list counts as a change for the phone's send rule`() {
        assertFalse(s.sameAs(s.copy(rooms = rooms)))
        assertTrue(s.copy(rooms = rooms).sameAs(s.copy(rooms = rooms, updatedAtMs = 9)))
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
