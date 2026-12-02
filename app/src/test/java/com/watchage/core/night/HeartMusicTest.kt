package com.watchage.core.night

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class HeartMusicTest {
    private fun series(vararg bpm: Double) = bpm.mapIndexed { i, v -> HrPoint(i * 10_000L, v) }

    @Test fun downsampleBucketsAndCarriesGaps() {
        val raw = listOf(HrPoint(0, 60.0), HrPoint(4_000, 70.0), HrPoint(25_000, 90.0))
        val d = HeartMusic.downsample(raw)
        assertEquals(3, d.size)
        assertEquals(65.0, d[0].bpm, 1e-9)
        assertEquals(65.0, d[1].bpm, 1e-9)      // empty bucket: carried forward
        assertEquals(90.0, d[2].bpm, 1e-9)
    }

    /** Every beat interval equals 60 / hr at that beat, so the beat times match the series within 20 ms. */
    @Test fun beatsFollowTheSeries() {
        val s = series(60.0, 60.0, 120.0, 150.0, 90.0, 70.0)
        val beats = HeartMusic.beats(s)
        assertEquals(0.0, beats[0], 0.0)
        for (i in 1 until beats.size) {
            val want = beats[i - 1] + 60.0 / HeartMusic.hrAt(s, beats[i - 1])
            assertTrue("beat $i off by ${abs(beats[i] - want)}", abs(beats[i] - want) <= 0.020)
        }
        assertTrue(beats.last() < HeartMusic.PIECE_SECONDS)
        // A flat 60 bpm series gives one beat per second for the whole piece.
        assertEquals(HeartMusic.PIECE_SECONDS, HeartMusic.beats(series(60.0, 60.0)).size)
    }

    @Test fun faster_heart_means_more_beats() {
        assertTrue(HeartMusic.beats(series(120.0, 120.0)).size > HeartMusic.beats(series(60.0, 60.0)).size * 1.9)
    }

    @Test fun bpmClamped() {
        assertEquals(60, HeartMusic.clampBpm(48.0))
        assertEquals(140, HeartMusic.clampBpm(170.0))
        assertEquals(64, HeartMusic.clampBpm(64.2))
        assertEquals(60, HeartMusic.clampBpm(Double.NaN))
    }

    @Test fun statsRestingPeakAndZone() {
        val s = series(*DoubleArray(90) { 60.0 }, *DoubleArray(10) { 170.0 })
        val st = HeartMusic.stats(s, age = 30.0)
        assertEquals(60.0, st.resting, 1e-9)
        assertEquals(170.0, st.peak, 1e-9)
        assertEquals(0.10, st.zone45Share, 1e-9)    // threshold 60 + 0.8 x (187 - 60) = 161.6
        assertEquals(60, st.bpm)
    }

    @Test fun higherHeartRateRaisesDensityAndBrightness() {
        val calm = HeartMusic.updates(series(60.0, 60.0), HeartMusic.stats(series(60.0, 60.0), 30.0), Genre.PIANO, false, 30.0)
        val s = series(60.0, 60.0, 60.0, 60.0, 60.0, 60.0, 60.0, 60.0, 60.0, 96.0)
        val busy = HeartMusic.updates(s, HeartMusic.stats(s, 30.0), Genre.PIANO, false, 30.0)
        assertEquals(HeartMusic.WINDOWS, busy.size)
        assertEquals(0.2, calm.last().density, 1e-9)
        assertTrue(busy.last().density > calm.last().density)
        assertTrue(busy.last().brightness > calm.last().brightness)
        busy.forEach { u -> assertEquals(60, u.bpm); assertTrue(u.prompts.any { it.text.contains("heartbeat") }) }
        assertEquals(0.0, busy.first().sendAtSec, 0.0)
        assertEquals(HeartMusic.WINDOW_SECONDS - HeartMusic.LEAD_SECONDS, busy[1].sendAtSec, 1e-9)
    }

    @Test fun zoneFourFiveAddsTension() {
        val s = series(60.0, 60.0, 175.0, 175.0)
        val u = HeartMusic.updates(s, HeartMusic.stats(s, 30.0), Genre.SYNTH, true, 30.0)
        val tense = u.flatMap { it.prompts }.filter { it.text == HeartMusic.TENSION_TEXT }
        assertTrue(tense.isNotEmpty())
        tense.forEach { assertTrue(it.weight in 0.2..0.6) }
        assertTrue(u.first().prompts.none { it.text == HeartMusic.TENSION_TEXT })
    }

    @Test fun lowHrvDarkens() {
        val s = series(60.0, 60.0)
        val dark = HeartMusic.updates(s, HeartMusic.stats(s, 30.0, hrv = 10.0), Genre.LOFI, false, 30.0)
        val none = HeartMusic.updates(s, HeartMusic.stats(s, 30.0, hrv = null), Genre.LOFI, false, 30.0)
        assertTrue(dark.all { u -> u.prompts.any { it.text == HeartMusic.DARK_TEXT } })
        assertTrue(none.none { u -> u.prompts.any { it.text == HeartMusic.DARK_TEXT } })
    }
}
