package com.watchage.pulse

import com.watchage.data.db.HealthSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.PI
import kotlin.math.sin

/** Spec heart-in-a-jar HJ-8.3: finger detection, error states, torch shutdown, and the HJ-5.3 fallback. */
class PulseSessionTest {

    private class FakeTorch : Torch {
        var ons = 0; var offs = 0
        val lit get() = ons > offs
        override fun on() { ons++ }
        override fun off() { offs++ }
    }

    private val finger = FrameStats(red = 200.0, luma = 90.0, spread = 6.0)
    private fun pulse(tMs: Long, bpm: Double = 72.0) = finger.copy(red = 200.0 - 1.5 * sin(2 * PI * bpm / 60.0 * tMs / 1000.0))

    // ---- finger detection

    @Test fun fingerDetection() {
        assertEquals(FingerIssue.NONE, FingerCheck.classify(finger))
        assertEquals(FingerIssue.NO_FINGER, FingerCheck.classify(FrameStats(20.0, 18.0, 4.0)))        // dark
        assertEquals(FingerIssue.NO_FINGER, FingerCheck.classify(FrameStats(120.0, 115.0, 20.0)))     // the room, not red
        assertEquals(FingerIssue.TOO_BRIGHT, FingerCheck.classify(FrameStats(235.0, 225.0, 10.0)))    // light leaking
        assertEquals(FingerIssue.TOO_BRIGHT, FingerCheck.classify(FrameStats(200.0, 90.0, 45.0)))     // uneven cover
    }

    @Test fun motionIsABigJumpBetweenFrames() {
        val f = FingerCheck()
        assertEquals(FingerIssue.NONE, f.check(finger))
        assertEquals(FingerIssue.MOTION, f.check(finger.copy(red = 230.0)))
    }

    @Test fun pressingTooHardIsSaturatedAndFlat() {
        val f = FingerCheck()
        var last = FingerIssue.NONE
        repeat(FingerCheck.RING + 1) { last = f.check(FrameStats(253.0, 120.0, 2.0)) }
        assertEquals(FingerIssue.TOO_HARD, last)
    }

    // ---- error states

    @Test fun waitingShowsWhatToFix() {
        val s = PulseSession(FakeTorch())
        s.start(0)
        s.onFrame(FrameStats(20.0, 18.0, 4.0), 0, 0)
        assertEquals(PulseState.Waiting(PulseProblem.NO_FINGER), s.state)
        s.onFrame(FrameStats(235.0, 225.0, 10.0), 33, 33)
        assertEquals(PulseState.Waiting(PulseProblem.TOO_BRIGHT), s.state)
        assertEquals("Too much moonlight. Cover the lens completely.", PulseProblem.TOO_BRIGHT.message)
    }

    @Test fun motionAfterWarmUpRestartsTheCapture() {
        val s = PulseSession(FakeTorch())
        s.start(0)
        var t = 0L
        while (t < 5_000) { s.onFrame(pulse(t), t, t); t += 33 }
        assertTrue(s.state is PulseState.Measuring)
        s.onFrame(finger.copy(red = 240.0), t, t)
        assertEquals(PulseState.Waiting(PulseProblem.MOTION), s.state)
    }

    @Test fun lostFingerForMoreThanASecondRestarts() {
        val s = PulseSession(FakeTorch())
        s.start(0)
        var t = 0L
        while (t < 4_000) { s.onFrame(pulse(t), t, t); t += 33 }
        val dark = FrameStats(20.0, 18.0, 4.0)
        while (t < 4_500) { s.onFrame(dark, t, t); t += 33 }
        assertTrue("a short gap is tolerated", s.state is PulseState.Measuring)
        while (t < 5_300) { s.onFrame(dark, t, t); t += 33 }
        assertEquals(PulseState.Waiting(PulseProblem.NO_FINGER), s.state)
    }

    @Test fun aFullCaptureGivesAReadingAndCountsDown() {
        val torch = FakeTorch()
        val s = PulseSession(torch)
        s.start(0)
        var t = 0L
        while (s.running) {
            s.onFrame(pulse(t), t, t)
            if (t == 15_015L) assertEquals(10, (s.state as PulseState.Measuring).secondsLeft)
            t += 33
        }
        val done = s.state as PulseState.Done
        assertEquals(72.0, done.result.bpm!!.toDouble(), 3.0)
        assertFalse(torch.lit)
    }

    @Test fun poorSignalAtTheEndFails() {
        val s = PulseSession(FakeTorch()) { PulseResult(null, Confidence.POOR, null, null) }
        s.start(0)
        var t = 0L
        while (s.running) { s.onFrame(pulse(t), t, t); t += 33 }
        assertEquals(PulseState.Failed(PulseProblem.POOR_SIGNAL), s.state)
    }

    // ---- torch shutdown (HJ-3.7)

    @Test fun torchOffOnCancel() {
        val torch = FakeTorch(); val s = PulseSession(torch)
        s.start(0); assertTrue(torch.lit)
        s.stop(); assertFalse(torch.lit)
        s.stop(); assertEquals("off exactly once", 1, torch.offs)
        assertEquals(PulseState.Idle, s.state)
    }

    @Test fun torchOffAtTheHardCapEvenWithNoFrames() {
        val torch = FakeTorch(); val s = PulseSession(torch)
        s.start(1_000)
        s.tick(1_000 + PulseConstants.HARD_CAP_MS - 1); assertTrue(torch.lit)
        s.tick(1_000 + PulseConstants.HARD_CAP_MS); assertFalse(torch.lit)
        assertEquals(PulseState.Failed(PulseProblem.POOR_SIGNAL), s.state)
    }

    @Test fun torchOffAtTheCapWhileFramesKeepRestarting() {
        val torch = FakeTorch(); val s = PulseSession(torch)
        s.start(0)
        var t = 0L
        while (t <= PulseConstants.HARD_CAP_MS + 1_000) {
            // Wobbles every 4 s, so the capture never completes.
            val f = if ((t / 33) % 120 == 119L) finger.copy(red = 240.0) else pulse(t)
            s.onFrame(f, t, t); t += 33
        }
        assertFalse(torch.lit)
        assertTrue(s.state is PulseState.Failed)
    }

    @Test fun torchOffOnCameraError() {
        val torch = FakeTorch(); val s = PulseSession(torch)
        s.start(0); s.fail(PulseProblem.NO_FLASH)
        assertFalse(torch.lit); assertEquals(PulseState.Failed(PulseProblem.NO_FLASH), s.state)
    }

    @Test fun restartingTurnsTheOldTorchOffFirst() {
        val torch = FakeTorch(); val s = PulseSession(torch)
        s.start(0); s.start(100)
        assertEquals(2, torch.ons); assertEquals(1, torch.offs)
        s.stop(); assertFalse(torch.lit)
    }

    @Test fun monsterHeartUsesTheCameraRateLabelledWhenItIsTheFallback() {
        val m = com.watchage.ui.trends.monster.MonsterModel
        val base = m.readings(null, emptyList(), 30.0)
        assertEquals(base, m.withCameraHeart(base, null))
        val heart = m.withCameraHeart(base, 66).first { it.part == com.watchage.ui.trends.monster.BodyPart.HEART }
        assertEquals(66.0, heart.value!!, 0.0)
        assertEquals("66 bpm (estimated from camera)", heart.valueText)
    }

    // ---- fallback (HJ-5.3)

    private val zone = ZoneOffset.UTC
    private val now = LocalDate.parse("2026-11-29").atStartOfDay(zone).toInstant().toEpochMilli() + 12 * 3_600_000L
    private fun snap(date: String, rhr: Double?) = HealthSnapshot(
        date = date, sleepDurationHours = null, sleepRegularityIndex = null, stepsPerDay = null,
        hrZonesLowMinPerWeek = null, hrZonesHighMinPerWeek = null, strengthMinPerWeek = null,
        vo2MaxMlKgMin = null, restingHrBpm = rhr, leanMassFraction = null, computedWeeklyAge = null, chronologicalAge = 30.0,
        jurcaInputRestingHr = null
    )

    @Test fun fallbackOnlyWithNoWatchRestingRateAndAConfirmedRecentReading() {
        val reading = CameraReading(now - 3_600_000L, 64, Confidence.GOOD)
        val noRhr = listOf(snap("2026-11-28", null), snap("2026-11-29", null), snap("2026-11-10", 58.0))
        val used = CameraRhrFallback.apply(noRhr, reading, confirmed = true, nowMs = now, zone = zone)
        assertEquals(64.0, used.first { it.date == "2026-11-29" }.restingHrBpm!!, 0.0)
        assertNull(used.first { it.date == "2026-11-28" }.restingHrBpm)
        // Not confirmed, Poor, too old, or the watch has a recent resting rate: unchanged.
        assertNull(CameraRhrFallback.usable(noRhr, reading, false, now, zone))
        assertNull(CameraRhrFallback.usable(noRhr, reading.copy(confidence = Confidence.POOR), true, now, zone))
        assertNull(CameraRhrFallback.usable(noRhr, reading.copy(timeMs = now - 8 * 86_400_000L), true, now, zone))
        val withRhr = noRhr + snap("2026-11-25", 61.0)
        assertEquals(withRhr, CameraRhrFallback.apply(withRhr, reading, true, now, zone))
        assertNotNull(CameraRhrFallback.usable(noRhr, reading.copy(confidence = Confidence.FAIR), true, now, zone))
    }
}
