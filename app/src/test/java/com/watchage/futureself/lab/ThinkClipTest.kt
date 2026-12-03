package com.watchage.futureself.lab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec lab-call-speed task 11: silent thinking clips play after the two fillers, never instead of them, and an answer cuts them. */
class ThinkClipTest {
    private val idle = Clip.Idle("idle")
    private val fillers = listOf(Clip.Filler("f1"), Clip.Filler("f2"), Clip.Filler("f3"))
    private val thinks = listOf(Clip.Think("t0"), Clip.Think("t1"), Clip.Think("t2"))

    @Test fun thinking_clips_follow_the_two_fillers_and_then_stop_after_three() {
        val p = PlaybackPlanner(idle, fillers, thinks)
        assertEquals(Clip.Filler("f1"), p.userStopped())
        assertEquals(Clip.Filler("f2"), p.ended())
        assertEquals(Clip.Think("t0"), p.ended())
        assertEquals(Clip.Think("t1"), p.ended())
        assertEquals(Clip.Think("t2"), p.ended())
        assertEquals(idle, p.ended())                                // never a loop of thinking clips
        assertEquals(PlaybackPlanner.MAX_FILLERS, p.fillersSinceAnswer)   // the filler limit is unchanged
    }

    @Test fun without_thinking_clips_it_is_exactly_today() {
        val p = PlaybackPlanner(idle, fillers)
        p.userStopped(); assertEquals(Clip.Filler("f2"), p.ended()); assertEquals(idle, p.ended())
    }

    @Test fun an_answer_cuts_from_a_thinking_clip_at_once() {
        val p = PlaybackPlanner(idle, fillers, thinks)
        p.userStopped(); p.ended(); assertEquals(Clip.Think("t0"), p.ended())
        assertTrue(p.isThink("t0"))
        p.answer(0, "a0")
        assertEquals(Clip.Answer(0, "a0"), p.current)
        assertEquals(0, p.fillersSinceAnswer)
    }

    @Test fun no_thinking_after_the_answer_is_complete_and_a_new_turn_gets_new_ones() {
        val p = PlaybackPlanner(idle, fillers, thinks)
        p.userStopped(); p.ended(); p.ended(); p.answer(0, "a0"); p.answerComplete()
        assertEquals(idle, p.ended())
        p.userStopped(); p.ended()
        assertEquals(Clip.Think("t0").javaClass, p.ended().javaClass)    // counted again per turn
    }

    @Test fun barge_in_goes_back_to_idle() {
        val p = PlaybackPlanner(idle, fillers, thinks)
        p.userStopped(); p.ended(); p.ended()
        assertEquals(idle, p.cancel())
    }
}
