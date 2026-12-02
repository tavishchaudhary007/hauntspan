package com.watchage.futureself

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec future-self-live-captions LC-4. */
class LiveCaptionsTest {

    @Test fun rangeStartMapsToWords() {
        val text = "Sit down, mortal. We talk."
        // TTS gives (start char, end char, ms) per range; "mortal." and "talk." share no range here.
        val ranges = listOf(Triple(0, 3, 0L), Triple(4, 9, 300L), Triple(18, 20, 1200L))
        val w = WordTimings.fromRanges(text, ranges, durationMs = 2000)
        assertEquals(listOf("Sit", "down,", "mortal.", "We", "talk."), w.map { it.text })
        assertEquals(0L, w[0].startMs); assertEquals(300L, w[1].startMs); assertEquals(1200L, w[3].startMs)
        assertTrue(w[2].startMs in 301..1199)          // spread between its neighbours
        assertTrue(w[4].startMs in 1201..1999)
        for (i in 1 until w.size) assertTrue(w[i].startMs >= w[i - 1].startMs)
        assertEquals(2000L, w.last().endMs)
    }

    @Test fun whisperTimesWithTheScriptsSpelling() {
        val json = """[{"word":" Hi","start":0,"end":200},{"word":" Raaj,","start":250,"end":600},{"word":" sleep","start":900,"end":1300},{"word":" more.","start":1350,"end":1700}]"""
        val whisper = WordTimings.parseCaptionsJson(json)
        assertEquals(4, whisper.size)
        val w = WordTimings.align("Hi Raj, sleep more.", whisper, 1800)
        assertEquals(listOf("Hi", "Raj,", "sleep", "more."), w.map { it.text })       // the name stays as written
        assertEquals(250L, w[1].startMs); assertEquals(900L, w[2].startMs); assertEquals(1700L, w[3].endMs)
        // A word Whisper missed gets a time between its neighbours.
        val gap = WordTimings.align("Hi Raj, you sleep more.", whisper, 1800)
        assertTrue(gap[2].startMs in 251..899)
        // The {"words": [...]} file form parses too.
        assertEquals(4, WordTimings.parseCaptionsJson("""{"words":$json}""").size)
    }

    @Test fun estimateFillsTheClip() {
        val text = "Mostly sleep, it added years. Fix it tonight."
        val w = WordTimings.estimate(text, durationMs = 3200, offsetMs = 500)
        assertEquals(8, w.size)
        assertEquals(500L, w.first().startMs)
        assertEquals(3700L, w.last().endMs)
        for (i in 1 until w.size) assertTrue(w[i].startMs >= w[i - 1].endMs)
        // Pauses after the comma and the full stop.
        assertTrue(w[2].startMs - w[1].endMs >= 100)
        assertTrue(w[5].startMs - w[4].endMs >= 200)
        // Longer words take longer.
        assertTrue(w[1].endMs - w[1].startMs < w[7].endMs - w[7].startMs)
    }

    @Test fun estimateSnapsToSilence() {
        // 1 s of sound, a 100 ms gap at 400-500 ms, then sound.
        val env = FloatArray(50) { i -> if (i in 20..24) 0.01f else 0.5f }
        val w = WordTimings.estimate("aa bb", 1000, envelope = env, stepMs = 20)
        assertTrue("second word starts in the gap: ${w[1].startMs}", w[1].startMs in 400..520)
    }

    @Test fun linesBreakAndRollUp() {
        val widths = FloatArray(9) { 50f }
        val lineOf = IntArray(9)
        val lines = CaptionLines.breakLines(widths, 5f, 160f, lineOf)       // three words a line
        assertEquals(3, lines)
        assertEquals(listOf(0, 0, 0, 1, 1, 1, 2, 2, 2), lineOf.toList())
        assertEquals(1, CaptionLines.firstVisible(lines))                  // two lines on screen
        assertEquals(0, CaptionLines.firstVisible(2))
        assertEquals(0f, CaptionLines.roll(1000, 1000, false), 0f)
        assertEquals(1f, CaptionLines.roll(1150, 1000, false), 0f)
        assertEquals(1f, CaptionLines.roll(1000, 1000, true), 0f)          // reduced motion: no slide
        // A word wider than a line gets its own line.
        val long = IntArray(3)
        assertEquals(3, CaptionLines.breakLines(floatArrayOf(50f, 400f, 50f), 5f, 160f, long))
    }

    private fun track(): CaptionTrack = CaptionTrack().apply {
        set(listOf(
            CaptionWord("One", 0, 300), CaptionWord("two.", 300, 600),
            CaptionWord("Three", 700, 1000), CaptionWord("four", 1000, 1300),
            CaptionWord("five", 3000, 3300)                      // after a pause over 1.2 s
        ))
    }

    @Test fun seekAndPauseShowTheRightWords() {
        val t = track()
        assertTrue(t.window(-10).empty)
        assertEquals(0, t.lastStarted(0))
        assertEquals(CaptionWindow(0, 1, 1f), t.window(450))
        // After a sentence end the next word starts a fresh line.
        assertEquals(2, t.window(800).from)
        // Seek backwards: the earlier words again.
        assertEquals(CaptionWindow(0, 0, 1f), t.window(100))
        // Paused at 1200: the same words stay (the clock does not move).
        assertEquals(t.window(1200), t.window(1200))
        // Within 2 s of the last word, the line stays; the next run after a long pause starts on its own line.
        assertEquals(CaptionWindow(2, 3, 1f), t.window(2900))
        assertEquals(4, t.window(3050).from)
        // Long after the last word, nothing shows.
        assertTrue(t.window(3300 + CaptionWindow.PAUSE_BREAK_MS + CaptionWindow.HOLD_MS + 10).empty)
        // Captions fade after speech stops.
        assertTrue(t.window(3300 + CaptionWindow.HOLD_MS + 150).alpha in 0.01f..0.99f)
        assertTrue(t.runEnded(1, 600))
        assertEquals("One two.", t.runText(0, 1))
    }

    @Test fun popInIs80ms() {
        assertEquals(0f, CaptionLines.pop(1000, 1000, false), 0f)
        assertEquals(1f, CaptionLines.pop(1080, 1000, false), 0f)
        assertEquals(1f, CaptionLines.pop(1000, 1000, true), 0f)
    }
}
