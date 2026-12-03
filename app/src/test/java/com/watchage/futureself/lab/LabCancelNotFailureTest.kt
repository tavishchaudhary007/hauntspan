package com.watchage.futureself.lab

import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Spec lab-call-startup-latency P3 (fix 4 Dec): seen 01:31:13, a cut-in cancelled t5-dee2, its reset stream was counted as a
 * NETWORK failure, retried, cancelled again, and the call went on-device. A request cancelled on purpose is remembered with
 * its reason, so the speak loop ends it quietly.
 */
class LabCancelNotFailureTest {
    @Test fun a_cut_in_marks_the_turn_as_cancelled_on_purpose() {
        val f = SpeakInFlight()
        val call = mockk<okhttp3.Call>(relaxed = true)
        f.begin(5)
        f.attach(5, call, "t5-dee2")
        val taken = f.take("a newer reply cuts in")
        assertEquals("t5-dee2", taken?.second)
        assertEquals("a newer reply cuts in", f.cancelledWhy(5))
        assertFalse(f.active())
    }

    @Test fun a_cancel_before_the_connection_exists_still_counts_as_on_purpose() {
        val f = SpeakInFlight()
        f.begin(3)                                   // pending, no connection yet
        f.take("hang up")
        assertEquals("hang up", f.cancelledWhy(3))
        // The late connection is refused and cancelled by the caller, as before.
        assertFalse(f.attach(3, mockk(relaxed = true), "t3"))
    }

    @Test fun a_turn_that_ended_normally_or_failed_is_not_marked() {
        val f = SpeakInFlight()
        f.begin(1); f.finish(1)
        assertNull(f.cancelledWhy(1))
        f.begin(2)                                   // a real network failure: nobody called take()
        assertNull(f.cancelledWhy(2))
    }

    @Test fun nothing_in_flight_marks_nothing() {
        val f = SpeakInFlight()
        assertNull(f.take("barge-in"))
        assertNull(f.cancelledWhy(0))
    }

    @Test fun a_newer_turn_is_not_affected_by_an_older_cancel() {
        val f = SpeakInFlight()
        val c = mockk<okhttp3.Call>(relaxed = true)
        f.begin(7); f.attach(7, c, "t7"); f.take("a newer reply cuts in")
        f.begin(8)
        assertNull(f.cancelledWhy(8))
        verify(exactly = 0) { c.cancel() }           // take() hands the call back; the controller cancels it
    }

    @Test fun real_failures_still_classify_as_before() {
        assertEquals(LabFailure.NETWORK, LabRecovery.classify(java.io.IOException("Canceled")))
        assertEquals(LabAction.RETRY, LabRecovery.next(LabFailure.NETWORK, 0, canResetup = true))
    }
}
