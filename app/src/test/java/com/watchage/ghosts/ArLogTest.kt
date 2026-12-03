package com.watchage.ghosts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec ar-solid task 1: the debug AR log counts losses, recoveries, first plane and frame rate, and is silent when off. */
class ArLogTest {
    private var now = 1000L
    private val lines = ArrayList<String>()
    private fun log(on: Boolean = true) = ArLog(on, { now }, { lines += it }, { "LIGHT" })

    @Test fun off_writes_nothing() {
        val l = log(false)
        l.open(); l.frame("TRACKING", "NONE", 1, null); l.summary("left")
        assertTrue(lines.isEmpty())
    }

    @Test fun counts_losses_and_recoveries_and_first_plane() {
        val l = log()
        l.open("test")
        l.frame("PAUSED", "INITIALIZING", 0, null); now += 40
        l.frame("TRACKING", "NONE", 0, null); now += 40
        l.frame("TRACKING", "NONE", 2, "TRACKING"); now += 40
        l.frame("PAUSED", "EXCESSIVE_MOTION", 2, "PAUSED"); now += 40
        l.frame("TRACKING", "NONE", 2, "TRACKING"); now += 40
        l.frame("PAUSED", "INSUFFICIENT_LIGHT", 2, "TRACKING")
        l.summary("left")
        val s = lines.last()
        assertTrue(s, "tracking_losses=2 recovered=1 still_lost=true" in s)
        assertTrue(s, "first_plane_ms=80" in s)          // the third frame, 80 ms after open
        assertTrue(s, "EXCESSIVE_MOTION=1" in s && "INSUFFICIENT_LIGHT=1" in s)
        assertEquals(1, lines.count { "SUMMARY" in it })
        l.summary("again")
        assertEquals(1, lines.count { "SUMMARY" in it })
    }

    @Test fun frame_rate_window_reports_fps_and_thermal() {
        val l = log()
        l.open()
        repeat(251) { l.frame("TRACKING", "NONE", 1, null); now += 20 }      // 50 fps for 5 s
        val w = lines.first { "fps" in it && "max_gap" in it }
        assertTrue(w, "fps 50." in w && "thermal LIGHT" in w)
        l.summary("left")
        assertTrue(lines.last(), "worst_thermal=LIGHT" in lines.last())
    }

    @Test fun session_failure_is_logged_with_its_stack() {
        val l = log()
        l.open()
        l.sessionFailed(IllegalStateException("camera busy"))
        l.summary("failed")
        assertTrue(lines.any { "session FAILED IllegalStateException: camera busy" in it })
        assertTrue(lines.last(), "session_failed=IllegalStateException: camera busy" in lines.last())
    }
}
