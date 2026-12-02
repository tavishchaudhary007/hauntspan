package com.watchage.futureself.lab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Spec lab-call-stuck-filler LS-7. */
class LabStuckFillerTest {

    @Test fun timeout_is_retried_once_then_falls_back_to_the_device_call() {
        val f = LabRecovery.classify(SpeakTimeoutException(0, SpeakDeadlines.ms()))
        assertEquals(LabFailure.TIMEOUT, f)
        assertEquals(LabAction.RETRY, LabRecovery.next(f, retriesUsed = 0, canResetup = true))
        assertEquals(LabAction.FALLBACK_TO_DEVICE, LabRecovery.next(f, retriesUsed = 1, canResetup = true))
        // OkHttp's own socket timeout counts the same.
        assertEquals(LabFailure.TIMEOUT, LabRecovery.classify(java.net.SocketTimeoutException("read")))
    }

    @Test fun unknown_session_sets_up_again_then_retries_once() {
        val f = LabRecovery.classify(SpeakHttpException(404, "{\"detail\":\"unknown session\"}"))
        assertEquals(LabFailure.SESSION_GONE, f)
        assertEquals(LabAction.RESETUP_THEN_RETRY, LabRecovery.next(f, 0, canResetup = true))
        // Without a saved recording there is nothing to set up from.
        assertEquals(LabAction.FALLBACK_TO_DEVICE, LabRecovery.next(f, 0, canResetup = false))
        // The retry after the re-setup is the only one.
        assertEquals(LabAction.FALLBACK_TO_DEVICE, LabRecovery.next(LabFailure.SESSION_GONE, 1, canResetup = true))
        assertEquals(LabAction.FALLBACK_TO_DEVICE, LabRecovery.next(LabFailure.TIMEOUT, 1, canResetup = true))
    }

    @Test fun empty_script_is_an_error_state() {
        assertEquals(LabAction.ERROR_STATE, LabRecovery.next(LabFailure.EMPTY_SCRIPT, 0, canResetup = true))
        assertEquals(LabAction.ERROR_STATE, LabRecovery.next(LabFailure.EMPTY_SCRIPT, 1, canResetup = true))
    }

    @Test fun wrong_token_and_other_failures() {
        assertEquals(LabFailure.AUTH, LabRecovery.classify(SpeakHttpException(401, "")))
        assertEquals(LabFailure.AUTH, LabRecovery.classify(SpeakHttpException(403, "")))
        assertEquals(LabAction.FALLBACK_TO_DEVICE, LabRecovery.next(LabFailure.AUTH, 0, true))
        assertEquals(LabFailure.SERVER, LabRecovery.classify(SpeakStageException("lipsync", "CUDA out of memory")))
        assertEquals(LabFailure.SERVER, LabRecovery.classify(SpeakHttpException(500, "")))
        assertEquals(LabFailure.NETWORK, LabRecovery.classify(IOException("unexpected end of stream")))
        assertEquals(LabAction.RETRY, LabRecovery.next(LabFailure.SERVER, 0, true))
    }

    /** Spec lab-call-no-answer NA-2: the app waits the lab's fallback + 15 s for every sentence, never less. */
    @Test fun deadline_is_the_lab_fallback_plus_15_s() {
        assertEquals(105_000L, SpeakDeadlines.forLine(0, 90.0))      // the lab answers by about 97 s: the app is still waiting
        assertEquals(105_000L, SpeakDeadlines.forLine(1, 90.0))
        assertEquals(105_000L, SpeakDeadlines.forLine(3))            // no value from /health: the lab's 90 s default
        assertEquals(45_000L, SpeakDeadlines.ms(30.0))               // follows the lab's value, nothing is copied
        assertEquals(105_000L, SpeakDeadlines.ms(0.0))               // a bad value is ignored
        assertTrue(SpeakDeadlines.ms(90.0) > 97_900L)                // longer than the slowest fallback answer in the 3 Dec log
    }

    private fun planner() = PlaybackPlanner(Clip.Idle("idle.mp4"), LabConstants.FILLERS.map { Clip.Filler("$it.mp4") })

    @Test fun filler_never_plays_more_than_twice() {
        val p = planner()
        var fillers = 0
        fun count(c: Clip?) { if (c is Clip.Filler) fillers++ }
        // The old echo loop: the user stops, the filler plays, the mic hears it, the turn is cancelled, the user
        // "stops" again... over and over, with no answer ever arriving.
        repeat(20) {
            count(p.userStopped())
            count(p.ended())
            count(p.ended())
            p.cancel()
        }
        assertEquals(PlaybackPlanner.MAX_FILLERS, fillers)
        assertNull(p.userStopped())
    }

    @Test fun waiting_plays_a_second_filler_then_idles() {
        val p = planner()
        assertTrue(p.userStopped() is Clip.Filler)
        assertTrue(p.ended() is Clip.Filler)        // still waiting: one more
        assertTrue(p.ended() is Clip.Idle)          // then the idle loop, never a third
        assertTrue(p.ended() is Clip.Idle)
    }

    @Test fun an_answer_resets_the_filler_count() {
        val p = planner()
        p.userStopped(); p.ended()
        p.answer(0, "a0.mp4")
        p.answerComplete()
        assertTrue(p.ended() is Clip.Answer || p.current is Clip.Answer)
        assertEquals(0, p.fillersSinceAnswer)
        p.ended()
        assertTrue(p.userStopped() is Clip.Filler)
    }

    @Test fun echo_of_the_filler_is_not_the_user_talking() {
        val g = EchoGuard()
        g.playback(true, 0)
        // The filler from the speaker reaches the mic at a normal speaking level.
        for (t in 0L..2000L step 20) assertNull(g.level(0.08f, t))
        assertFalse(g.pass(1000))
        g.playback(false, 2000)
        assertFalse(g.pass(2200))                    // the tail still guards
        assertTrue(g.pass(2500))
        // A real barge-in over the speaker: loud and sustained.
        g.playback(true, 3000)
        var edge: Boolean? = null
        for (t in 3000L..3400L step 20) g.level(0.2f, t)?.let { edge = it }
        assertEquals(true, edge)
    }

    @Test fun tokens_are_masked_in_log_lines() {
        val token = "a".repeat(10) + "B9_-x".repeat(8)
        val line = LabLog.mask("POST https://worker.example/lab/speak token=$token")
        assertFalse(line.contains(token))
        assertTrue(line.contains("(masked)"))
    }
}
