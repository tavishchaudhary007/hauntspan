package com.watchage.pulse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/** Spec heart-in-a-jar HJ-8.2: property tests over synthetic fingertip signals. */
class PulseProcessorTest {

    /** A PPG-like signal: blood darkens the frame once a beat, with a second bump, drift, noise and jitter. */
    private fun synth(bpm: Double, fps: Double, noise: Double, jitter: Double, rnd: Random, durationMs: Long = 25_000L): List<PulseSample> {
        val out = ArrayList<PulseSample>()
        var t = 0.0; var phase = 0.0; var lastT = 0.0
        val f = bpm / 60.0
        val shapePhase = rnd.nextDouble(0.0, 2 * PI)
        while (t < durationMs) {
            val dt = (t - lastT) / 1000.0; lastT = t
            phase += 2 * PI * f * dt * (1 + 0.01 * (rnd.nextDouble() * 2 - 1))     // ~1% beat-to-beat variation
            val pulse = sin(phase) + 0.35 * sin(2 * phase + shapePhase)
            val drift = 3 * sin(2 * PI * 0.05 * t / 1000.0) + 0.05 * t / 1000.0
            val v = 200 - 1.5 * pulse + drift + noise * 1.5 * gauss(rnd)
            out.add(PulseSample(t.toLong(), v))
            t += 1000.0 / fps * (1 + jitter * (rnd.nextDouble() * 2 - 1))
        }
        return out
    }

    private fun gauss(r: Random): Double {
        var s = 0.0; repeat(6) { s += r.nextDouble() }; return (s - 3.0) * 1.414
    }

    @Test fun anyRate45To180WithNoiseJitterAndFrameRateIsWithin3Bpm() {
        val rnd = Random(20261129)
        repeat(150) { case ->
            val bpm = rnd.nextDouble(45.0, 180.0)
            val fps = rnd.nextDouble(15.0, 60.0)
            val noise = rnd.nextDouble(0.0, 0.3)
            val jitter = rnd.nextDouble(0.0, 0.3)
            val r = PulseProcessor.process(synth(bpm, fps, noise, jitter, rnd))
            assertNotNull("case $case: bpm=$bpm fps=$fps noise=$noise jitter=$jitter got $r", r.bpm)
            assertTrue("case $case: bpm=$bpm fps=$fps got $r", abs(r.bpm!! - bpm) <= 3.0)
        }
    }

    @Test fun flatSignalIsPoorWithNoBpm() {
        val flat = (0 until 750).map { PulseSample(it * 33L, 180.0) }
        val r = PulseProcessor.process(flat)
        assertNull(r.bpm); assertEquals(Confidence.POOR, r.confidence)
    }

    @Test fun randomSignalsArePoorWithNoBpm() {
        val rnd = Random(7)
        repeat(60) { case ->
            val fps = rnd.nextDouble(15.0, 60.0)
            val s = ArrayList<PulseSample>(); var t = 0.0
            while (t < 25_000) { s.add(PulseSample(t.toLong(), 180 + 3 * gauss(rnd))); t += 1000.0 / fps }
            val r = PulseProcessor.process(s)
            assertNull("case $case: $r", r.bpm); assertEquals(Confidence.POOR, r.confidence)
        }
    }

    @Test fun tooShortIsPoor() {
        val rnd = Random(3)
        assertNull(PulseProcessor.process(synth(70.0, 30.0, 0.0, 0.0, rnd, durationMs = 9_000L)).bpm)
    }

    @Test fun cleanSignalIsGoodConfidence() {
        val r = PulseProcessor.process(synth(72.0, 30.0, 0.05, 0.05, Random(1)))
        assertEquals(Confidence.GOOD, r.confidence); assertEquals(72.0, r.bpm!!.toDouble(), 2.0)
    }

    @Test fun commentsByRate() {
        assertEquals("Steady as a gravestone.", PulseComment.forBpm(55))
        assertEquals("Steady as a gravestone.", PulseComment.forBpm(75))
        assertEquals("Slow as a crypt door.", PulseComment.forBpm(48))
        assertEquals("A lively corpse.", PulseComment.forBpm(80))
        assertEquals("72 beats per minute, good confidence", PulseComment.spoken(PulseResult(72, Confidence.GOOD, 72.0, 72.0)))
    }
}
