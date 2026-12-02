package com.watchage.core.night

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NightScoreMapperTest {
    private val start = 0L
    private val end = 8 * 3_600_000L
    private fun night(spikes: List<Spike> = emptyList(), stages: List<StageSpan> = emptyList(), hr: (Long) -> Double = { 58.0 }): NightAnalysis {
        val pts = (0 until 480).map { HrPoint(it * 60_000L, hr(it * 60_000L)) }
        return NightAnalysis(NightRecord(start, end, pts, stages), 58.0, spikes)
    }

    @Test fun thirtySegmentsWithTwoAndAHalfSecondLead() {
        val u = NightScoreMapper.map(night(), Genre.LOFI, true, 58.0)
        assertEquals(30, u.size)
        assertEquals(0.0, u[0].sendAtSec, 0.0)
        assertEquals(3.0, u[1].playAtSec, 0.0); assertEquals(0.5, u[1].sendAtSec, 1e-9)
        u.forEach { assertEquals(maxOf(0.0, it.playAtSec - 2.5), it.sendAtSec, 1e-9) }
    }

    @Test fun bpmClampedAndFixed() {
        assertEquals(60, NightScoreMapper.bpmFor(41.0))
        assertEquals(140, NightScoreMapper.bpmFor(190.0))
        assertEquals(60, NightScoreMapper.bpmFor(Double.NaN))
        val u = NightScoreMapper.map(night { 50.0 + (it / 60_000) % 30 }, Genre.JAZZ, true, 41.0)
        assertTrue(u.all { it.bpm == 60 })
    }

    @Test fun levelsStayInRange() {
        val u = NightScoreMapper.map(night { 40.0 + (it / 60_000) % 90 }, Genre.SYNTH, false, 70.0)
        u.forEach { assertTrue(it.density in 0.2..0.8); assertTrue(it.brightness in 0.2..0.8) }
    }

    @Test fun stageWeightsCappedAndStageTextPresent() {
        val stages = listOf(StageSpan(0, end, SleepStageKind.REM))
        val u = NightScoreMapper.map(night(stages = stages), Genre.PIANO, true, 58.0)
        u.flatMap { it.prompts }.filter { it.text != Genre.PIANO.prompt && it.text != RequiemV2.HAUNT_TEXT }
            .forEach { assertTrue(it.weight <= 0.6 + 1e-9) }
        assertEquals(0.6, u.last().prompts.first { it.text == "dreamy, floating, wide reverb" }.weight, 1e-9)
    }

    @Test fun heartbeatLayerInEverySegment() {
        val u = NightScoreMapper.map(night(), Genre.PIANO, true, 58.0)
        assertTrue(u.isNotEmpty())
        u.forEach { s -> assertTrue(s.prompts.any { it.text.contains("heartbeat") && it.weight in 0.35..0.6 }) }
    }

    @Test fun inferredStagesFromHr() {
        assertEquals(SleepStageKind.DEEP, NightScoreMapper.inferStage(52.0, 58.0))
        assertEquals(SleepStageKind.LIGHT, NightScoreMapper.inferStage(58.0, 58.0))
        assertEquals(SleepStageKind.REM, NightScoreMapper.inferStage(64.0, 58.0))
        assertEquals(SleepStageKind.AWAKE, NightScoreMapper.inferStage(80.0, 58.0))
    }

    @Test fun spikeAccentOnlyInItsSegment() {
        val at = 4 * 3_600_000L   // halfway: segment 15
        val spike = Spike(at, at + 5 * 60_000L, 94.0, 1.0)
        val u = NightScoreMapper.map(night(spikes = listOf(spike)), Genre.LOFI, true, 58.0)
        val hits = u.filter { up -> up.prompts.any { it.text == RequiemV2.SPIKE_TEXT } }
        assertEquals(listOf(15), hits.map { it.segment })
        assertEquals(0.6, hits[0].prompts.first { it.text == RequiemV2.SPIKE_TEXT }.weight, 1e-9)
    }

    @Test fun hauntToggle() {
        val on = NightScoreMapper.map(night(), Genre.LOFI, true, 58.0)[0].prompts
        val off = NightScoreMapper.map(night(), Genre.LOFI, false, 58.0)[0].prompts
        assertEquals(0.2, on.first { it.text == RequiemV2.HAUNT_TEXT }.weight, 0.0)
        assertFalse(off.any { it.text == RequiemV2.HAUNT_TEXT })
        assertEquals(1.0, on.first().weight, 0.0)
    }

    @Test fun cacheKeyAndGenres() {
        assertEquals("requiem_5_lofi_h1", RequiemCacheKey.of(5, Genre.LOFI, true))
        assertTrue(RequiemCacheKey.of(5, Genre.LOFI, true) != RequiemCacheKey.of(5, Genre.LOFI, false))
        assertEquals(6, Genre.entries.size)
        assertEquals(Genre.LOFI, Genre.of("nope"))
    }

    @Test fun singleSessionGuard() {
        val g = SessionGuard()
        assertTrue(g.tryStart()); assertFalse(g.tryStart())
        g.stop(); assertTrue(g.tryStart())
    }

    @Test fun fallbackAfterTenSeconds() {
        val c = ConnectGate()
        c.begin(1000)
        assertFalse(c.shouldFallBack(10_999)); assertTrue(c.shouldFallBack(11_000))
        c.begin(0); c.audioArrived(); assertFalse(c.shouldFallBack(60_000))
        assertNotNull(c)
    }
}
