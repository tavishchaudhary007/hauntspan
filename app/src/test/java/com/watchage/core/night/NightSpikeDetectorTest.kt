package com.watchage.core.night

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Spec heartbeat-requiem HR-6.1: property tests over made-up nights. */
class NightSpikeDetectorTest {
    private val minute = 60_000L
    private val start = 1_700_000_000_000L

    /** A night of one sample a minute at [base] bpm with +-3 noise; [spikes] are (startMinute, minutes, extraBpm). */
    private fun night(base: Double, minutes: Int, rnd: Random, spikes: List<Triple<Int, Int, Double>> = emptyList()): NightRecord {
        val line = NightSpikeDetector.threshold(base)
        val pts = (0..minutes).map { m ->
            val inSpike = spikes.firstOrNull { m >= it.first && m <= it.first + it.second }
            val bpm = if (inSpike != null) line + inSpike.third + rnd.nextDouble(-1.0, 1.0) else base + rnd.nextDouble(-3.0, 3.0)
            HrPoint(start + m * minute, bpm)
        }
        return NightRecord(start, start + minutes * minute, pts)
    }

    private fun ok(n: NightRecord): NightAnalysis = (NightSpikeDetector.analyse(n) as NightResult.Ok).analysis

    @Test fun flatNightHasNoSpikes() {
        val rnd = Random(1)
        repeat(60) {
            val a = ok(night(rnd.nextDouble(45.0, 85.0), rnd.nextInt(180, 600), rnd))
            assertTrue(a.spikes.isEmpty())
        }
    }

    @Test fun injectedSpikeIsFoundAtTheRightTime() {
        val rnd = Random(2)
        repeat(200) {
            val base = rnd.nextDouble(45.0, 85.0)
            val minutes = rnd.nextInt(240, 600)
            val len = rnd.nextInt(2, 25)
            val at = rnd.nextInt(10, minutes - len - 10)
            val extra = rnd.nextDouble(6.0, 40.0)
            val a = ok(night(base, minutes, rnd, listOf(Triple(at, len, extra))))
            assertEquals(1, a.spikes.size)
            val s = a.spikes[0]
            assertEquals(start + at * minute, s.startMs)
            assertEquals(start + (at + len) * minute, s.endMs)
            assertTrue(s.severity in 0.0..1.0)
            assertTrue(s.peakBpm >= NightSpikeDetector.threshold(a.baselineBpm))
        }
    }

    @Test fun twoSeparateSpikesAreBothFound() {
        val rnd = Random(3)
        val a = ok(night(58.0, 480, rnd, listOf(Triple(100, 5, 12.0), Triple(300, 8, 25.0))))
        assertEquals(2, a.spikes.size)
        assertTrue(a.spikes[1].severity > a.spikes[0].severity)
    }

    @Test fun spikesAreNeverShorterThanTheMinimum() {
        val rnd = Random(4)
        repeat(200) {
            // a high stretch of 0 or 1 minute is too short to count
            val len = rnd.nextInt(0, 2)
            val at = rnd.nextInt(10, 300)
            val a = ok(night(rnd.nextDouble(45.0, 85.0), 400, rnd, listOf(Triple(at, len, 15.0))))
            assertTrue(a.spikes.isEmpty())
            // and whatever is found in a random night respects the minimum
            val b = ok(night(60.0, 400, rnd, listOf(Triple(at, rnd.nextInt(0, 6), 10.0))))
            b.spikes.forEach { assertTrue(it.endMs - it.startMs >= NightConstants.SPIKE_MIN_DURATION_MS) }
        }
    }

    @Test fun thresholdIsTheLargerOfFifteenBpmAndTwentyFivePercent() {
        assertEquals(75.0, NightSpikeDetector.threshold(60.0), 1e-9)     // 15 bpm wins
        assertEquals(100.0, NightSpikeDetector.threshold(80.0), 1e-9)    // 25% (20 bpm) wins
    }

    @Test fun states() {
        assertEquals(NightResult.NoSleep, NightSpikeDetector.analyse(null))
        val few = NightRecord(start, start + 60 * minute, (0 until 29).map { HrPoint(start + it * minute, 60.0) })
        assertEquals(NightResult.TooFewSamples(29), NightSpikeDetector.analyse(few))
        val enough = NightRecord(start, start + 60 * minute, (0 until 30).map { HrPoint(start + it * minute, 60.0) })
        assertTrue(NightSpikeDetector.analyse(enough) is NightResult.Ok)
    }

    @Test fun samplesOutsideTheSessionAreIgnored() {
        val inside = (0 until 40).map { HrPoint(start + it * minute, 60.0) }
        val outside = (1..50).map { HrPoint(start - it * minute, 140.0) }
        val a = ok(NightRecord(start, start + 40 * minute, inside + outside))
        assertEquals(60.0, a.baselineBpm, 1e-9)
        assertTrue(a.spikes.isEmpty())
    }

    @Test fun scanKeepsTheLast14NightsAndOnlySpikyOnes() {
        val rnd = Random(5)
        val day = 24 * 60 * minute
        val nights = (0 until 20).map { d ->
            val n = night(60.0, 300, rnd, if (d % 2 == 0) listOf(Triple(100, 6, 15.0)) else emptyList())
            val shift = -d * day
            NightRecord(n.startMs + shift, n.endMs + shift, n.samples.map { it.copy(timeMs = it.timeMs + shift) })
        }
        val found = NightSpikeDetector.scanNights(nights.shuffled(rnd))
        assertEquals(7, found.size)                                   // days 0..13, the even ones
        assertTrue(found.zipWithNext().all { (a, b) -> a.night.endMs > b.night.endMs })
    }
}
