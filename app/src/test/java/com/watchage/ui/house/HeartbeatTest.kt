package com.watchage.ui.house

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeartbeatTest {

    @Test
    fun periodFollowsBpm() {
        assertEquals(1000L, Heartbeat.periodMs(60.0))
        assertEquals(1153L, Heartbeat.periodMs(52.0))
    }

    @Test
    fun bpmIsClamped() {
        assertEquals(Heartbeat.periodMs(Heartbeat.MIN_BPM), Heartbeat.periodMs(5.0))
        assertEquals(Heartbeat.periodMs(Heartbeat.MAX_BPM), Heartbeat.periodMs(400.0))
    }

    @Test
    fun beatsStartAtTheRightGap() {
        val bpm = 60.0
        val t = Heartbeat.timings(bpm)
        assertEquals(Heartbeat.BEATS * 4, t.size)
        // lub starts at 0, the next lub starts one period later
        val firstLub = t[0]
        val secondLub = t.take(4).sum() + t[4]
        assertEquals(0L, firstLub)
        assertEquals(Heartbeat.periodMs(bpm), secondLub)
    }

    @Test
    fun amplitudesMatchTimings() {
        assertEquals(Heartbeat.timings(70.0).size, Heartbeat.amplitudes().size)
        assertTrue(Heartbeat.amplitudes().first { it > 0 } > Heartbeat.amplitudes().filter { it > 0 }[1])
    }

    @Test
    fun plays_onlyOncePerLaunch() {
        Heartbeat.claimThisLaunch() // the first call may already be taken by another test in this process
        val second = Heartbeat.claimThisLaunch()
        assertFalse(second)
    }
}
