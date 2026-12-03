package com.watchage.futureself.lab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fix 3 Dec: a newer reply (waiting or cutting in) plays after the clip on screen, from its own first sentence. */
class CutInTest {
    private val idle = Clip.Idle("idle")
    private val fillers = listOf(Clip.Filler("f1"), Clip.Filler("f2"))

    @Test fun a_new_answer_while_the_old_one_plays_queues_from_its_first_sentence() {
        val p = PlaybackPlanner(idle, fillers)
        p.userStopped(); p.answer(0, "old0"); p.answer(1, "old1")          // old answer: clip 0 on screen, clip 1 queued
        assertEquals(Clip.Answer(0, "old0"), p.ended())                     // the filler ends, the old answer's first clip plays
        p.nextAnswer()                                                      // the newer reply starts
        assertTrue(p.upcoming.isEmpty())                                    // the old answer's queued rest is dropped
        p.answer(0, "new0"); p.answer(1, "new1")
        assertEquals(listOf(Clip.Answer(0, "new0"), Clip.Answer(1, "new1")), p.upcoming)
        assertEquals(Clip.Answer(0, "old0"), p.current)                     // the clip on screen plays on
        assertEquals(Clip.Answer(0, "new0"), p.ended())
        assertEquals(Clip.Answer(1, "new1"), p.ended())
        p.answerComplete()
        assertEquals(idle, p.ended())
    }

    @Test fun without_next_answer_the_new_clips_would_never_queue() {
        val p = PlaybackPlanner(idle, fillers)
        p.userStopped(); p.answer(0, "old0"); p.answer(1, "old1")
        p.answer(0, "new0")                                                 // the old bug: index 0 was already used
        assertTrue(p.upcoming.none { it.url == "new0" })
    }
}
