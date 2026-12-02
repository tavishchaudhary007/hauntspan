package com.watchage.futureself.lab

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.nio.file.Files
import kotlin.random.Random

/** Spec future-self-realistic FR-D.2 and FR-D.3. */
class LabCoreTest {
    private fun planner() = PlaybackPlanner(Clip.Idle("idle"), listOf(Clip.Filler("f1"), Clip.Filler("f2")))

    // ---------------------------------------------------------------- playlist order and timing

    @Test fun idleWhileListeningThenFillerAtOnceThenAnswersInOrderThenIdle() {
        val p = planner()
        assertEquals(Clip.Idle("idle"), p.current)
        assertEquals(Clip.Filler("f1"), p.userStopped())            // the instant the user stops
        p.answer(1, "a1")                                           // arrives early: held back
        assertEquals(emptyList<Clip>(), p.upcoming)
        p.answer(0, "a0")
        assertEquals(listOf(Clip.Answer(0, "a0"), Clip.Answer(1, "a1")), p.upcoming)
        p.answerComplete()
        assertEquals(Clip.Answer(0, "a0"), p.ended())               // filler -> first sentence, no gap
        assertEquals(Clip.Answer(1, "a1"), p.ended())
        assertEquals(Clip.Idle("idle"), p.ended())                  // then back to idle
        assertEquals(false, p.isAnswering)
    }

    @Test fun answerArrivingWhileIdlePlaysImmediately() {
        val p = planner()
        // Spec lab-call-stuck-filler LS-5: a second filler while still waiting, then the idle loop.
        p.userStopped(); p.ended(); p.ended()                       // both fillers ended before any answer
        assertEquals(Clip.Idle("idle"), p.current)
        p.answer(0, "a0")
        assertEquals(Clip.Answer(0, "a0"), p.current)
    }

    @Test fun fillersRotateAndBargeInReturnsToIdle() {
        val p = planner()
        assertEquals("f1", p.userStopped()!!.url); p.answerComplete(); p.ended()
        assertEquals("f2", p.userStopped()!!.url)
        p.answer(0, "a0")
        assertEquals(Clip.Idle("idle"), p.cancel())
        assertEquals(emptyList<Clip>(), p.upcoming)
        assertEquals(false, p.isAnswering)
        p.answer(1, "late")                                         // a stale clip after the barge-in is ignored
        assertEquals(Clip.Idle("idle"), p.current)
    }

    @Test fun chipsPlayInstantlyWithoutAFiller() {
        val p = planner()
        assertEquals(Clip.Answer(0, "c0"), p.playNow(listOf("c0", "c1")))
        assertEquals(listOf(Clip.Answer(1, "c1")), p.upcoming)
        assertEquals(Clip.Answer(1, "c1"), p.ended())
        assertEquals(Clip.Idle("idle"), p.ended())
    }

    @Test fun switchingTimelineChangesTheIdleLoop() {
        val p = planner()
        p.setIdle(Clip.Idle("idle_fixed"), listOf(Clip.Filler("g1")))
        assertEquals(Clip.Idle("idle_fixed"), p.current)
        assertEquals("g1", p.userStopped()!!.url)
    }

    @Test fun randomArrivalOrderAlwaysPlaysInSentenceOrder() {
        val rnd = Random(4)
        repeat(200) {
            val p = planner()
            p.userStopped()
            val n = rnd.nextInt(1, 6)
            (0 until n).shuffled(rnd).forEach { p.answer(it, "a$it") }
            p.answerComplete()
            val played = generateSequence { p.ended().takeIf { it !is Clip.Idle } }.map { (it as Clip.Answer).index }.toList()
            assertEquals((0 until n).toList(), played)
        }
    }

    // ---------------------------------------------------------------- fallback

    @Test fun fallbackSwitching() {
        assertEquals(FallbackPolicy.Mode.LAB, FallbackPolicy.atStart(labHealthy = true, setupDone = true))
        assertEquals(FallbackPolicy.Mode.CANDLELIGHT, FallbackPolicy.atStart(labHealthy = false, setupDone = true))
        assertEquals(FallbackPolicy.Mode.CANDLELIGHT, FallbackPolicy.atStart(labHealthy = true, setupDone = false))
        val lab = FallbackPolicy.Mode.LAB
        assertEquals(FallbackPolicy.Mode.LAB, FallbackPolicy.forTurn(lab, 19_999, firstClipArrived = false))
        assertEquals(FallbackPolicy.Mode.CANDLELIGHT, FallbackPolicy.forTurn(lab, 20_001, firstClipArrived = false))
        assertEquals(FallbackPolicy.Mode.LAB, FallbackPolicy.forTurn(lab, 60_000, firstClipArrived = true))
        assertEquals(FallbackPolicy.Mode.CANDLELIGHT, FallbackPolicy.forTurn(FallbackPolicy.Mode.CANDLELIGHT, 0, firstClipArrived = true))
        assertEquals("The lab is asleep, so future you came by candlelight instead.", LabConstants.CANDLELIGHT)
    }

    // ---------------------------------------------------------------- cache

    @Test fun cacheHitsByKey() {
        val dir = Files.createTempDirectory("labcache").toFile()
        val c = LabClipCache(dir)
        val key = c.keyFor("sess", "as_is", "You slept 6.2 hours.")
        assertNull(c.get(key))
        c.put(key, byteArrayOf(1, 2, 3))
        assertEquals(3L, c.get(c.keyFor("sess", "as_is", "You  slept 6.2 hours. "))!!.length())   // same words, same clip
        assertNull(c.get(c.keyFor("sess", "fixed", "You slept 6.2 hours.")))
        c.clear()
        assertNull(c.get(key))
        dir.deleteRecursively()
    }

    @Test fun cacheKeyMatchesTheLabServer() {
        // Same rule as lab-server/cache.py: sha256(session \x1f timeline \x1f normalised text)[:32].
        val k = ClipKey.of("a", "as_is", "Hi.")
        assertEquals(32, k.length)
        assertNotEquals(k, ClipKey.of("a", "as_is", "Hi!"))
        assertNotEquals(k, ClipKey.of("b", "as_is", "Hi."))
        assertNotEquals(k, ClipKey.of("a", "fixed", "Hi."))
    }

    @Test fun cacheKeyIsStableForTheSameInput() {
        val rnd = Random(9)
        repeat(500) {
            val text = (0 until rnd.nextInt(0, 60)).map { "ab .!?\n\t\u00e9\u2026".random(rnd) }.joinToString("")
            val k = ClipKey.of("s", "younger", text)
            assertEquals(k, ClipKey.of("s", "younger", text))
            assertEquals(k, ClipKey.of("s", "younger", "  " + text.split(Regex("\\s+")).joinToString("\n") + " "))
        }
    }

    // ---------------------------------------------------------------- sentences

    @Test fun splitterExamples() {
        assertEquals(listOf("You slept 6.2 hours.", "Start tonight!", "Was it worth it?", "Yes\u2026"), LabSentences.split("You slept 6.2 hours. Start tonight! Was it worth it? Yes\u2026"))
        assertEquals(listOf("Dr. Ghost says hi.", "Bye."), LabSentences.split("Dr. Ghost says hi. Bye."))
        assertEquals(emptyList<String>(), LabSentences.split("  \n "))
    }

    @Test fun splitterNeverLosesOrReordersText() {
        val rnd = Random(10)
        val alphabet = "abcXYZ019 .!?\u2026\"')]\n\t\u00a0\u0001-"
        repeat(2000) {
            val text = (0 until rnd.nextInt(0, 120)).map { alphabet.random(rnd) }.joinToString("")
            val parts = LabSentences.split(text)
            assertEquals(LabSentences.collapse(text), parts.joinToString(" "))
            assertTrue(parts.all { it.isNotEmpty() && !it.startsWith(" ") && !it.endsWith(" ") })
        }
    }

    // ---------------------------------------------------------------- upload retry

    @Test fun setupUploadRetriesThenSucceeds() = runBlocking {
        val pauses = ArrayList<Long>()
        var calls = 0
        val id = retrying(tries = 3, sleep = { pauses += it }) { attempt ->
            calls++
            if (attempt < 3) throw IOException("network blip") else "session-1"
        }
        assertEquals("session-1", id)
        assertEquals(3, calls)
        assertEquals(listOf(1000L, 4000L), pauses)
    }

    @Test fun setupUploadGivesUpAfterTheLastTry() = runBlocking {
        var calls = 0
        val e = runCatching { retrying(tries = 3, sleep = {}) { calls++; throw IOException("lab asleep") } }.exceptionOrNull()
        assertTrue(e is IOException)
        assertEquals(3, calls)
    }
}
