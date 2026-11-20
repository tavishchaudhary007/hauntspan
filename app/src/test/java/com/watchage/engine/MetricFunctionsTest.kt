package com.watchage.engine

import com.watchage.Evidence
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

/** Unit tests for all nine MetricFunctions. All inputs are synthetic boundary cases. */
class MetricFunctionsTest {

    private fun assertNearZero(value: Double, epsilon: Double = 0.001) {
        assertTrue("Expected ≈ 0, got $value", abs(value) < epsilon)
    }

    // ── 1. Sleep duration ───────────────────────────────────────────────────

    @Test fun `sleep at referent returns zero delta`() {
        assertNearZero(sleepDurationDelta(Evidence.SLEEP_DURATION_REFERENT_HOURS))
    }

    @Test fun `sleep below minimum returns zero delta`() {
        assertNearZero(sleepDurationDelta(0.5))
    }

    @Test fun `sleep null returns zero delta`() {
        assertNearZero(sleepDurationDelta(null))
    }

    @Test fun `less sleep yields positive delta (older)`() {
        assertTrue(sleepDurationDelta(5.0) > 0)
    }

    @Test fun `more sleep yields negative delta (younger)`() {
        assertTrue(sleepDurationDelta(9.0) < 0)
    }

    // ── 2. Sleep consistency (SRI) ──────────────────────────────────────────

    @Test fun `SRI 100 identical days yields zero delta`() {
        assertNearZero(sleepConsistencyDelta(100.0))
    }

    @Test fun `SRI 0 worst case yields positive delta`() {
        val delta = sleepConsistencyDelta(0.0)
        assertTrue("Expected positive delta, got $delta", delta > 0)
    }

    @Test fun `SRI null returns zero delta`() {
        assertNearZero(sleepConsistencyDelta(null))
    }

    @Test fun `SRI clamped below zero treated as zero`() {
        val atZero = sleepConsistencyDelta(0.0)
        val belowZero = sleepConsistencyDelta(-10.0)
        assertEquals(atZero, belowZero, 0.001)
    }

    // ── 3. Steps ────────────────────────────────────────────────────────────

    @Test fun `steps at referent 10000 returns zero delta`() {
        assertNearZero(stepsDelta(Evidence.STEPS_REFERENT_PER_DAY))
    }

    @Test fun `steps below referent yields positive delta`() {
        assertTrue(stepsDelta(5000.0) > 0)
    }

    @Test fun `steps above referent yields negative delta`() {
        assertTrue(stepsDelta(15000.0) < 0)
    }

    @Test fun `steps null returns zero`() {
        assertNearZero(stepsDelta(null))
    }

    // ── 4. HR zones 1–3 ────────────────────────────────────────────────────

    @Test fun `hr zones low at referent 150 min returns zero`() {
        assertNearZero(hrZonesLowDelta(Evidence.HR_ZONES_LOW_REFERENT_MIN_PER_WEEK))
    }

    @Test fun `hr zones low below referent yields positive delta`() {
        assertTrue(hrZonesLowDelta(50.0) > 0)
    }

    @Test fun `hr zones low null returns zero`() {
        assertNearZero(hrZonesLowDelta(null))
    }

    // ── 5. HR zones 4–5 with HRmax clamp ───────────────────────────────────

    @Test fun `hr zones high at referent 75 min returns zero`() {
        assertNearZero(hrZonesHighDelta(Evidence.HR_ZONES_HIGH_REFERENT_MIN_PER_WEEK))
    }

    @Test fun `hr zones high 300 min per week does not overflow`() {
        val delta = hrZonesHighDelta(300.0)
        // Should be clamped — no infinite value
        assertTrue(delta.isFinite())
        assertTrue(delta < 0) // above referent → younger
    }

    @Test fun `hr zones high capped correctly at max multiplier times referent`() {
        val cap = Evidence.HR_ZONES_HIGH_REFERENT_MIN_PER_WEEK * Evidence.HR_ZONES_HIGH_MAX_MULTIPLIER
        val atCap = hrZonesHighDelta(cap)
        val aboveCap = hrZonesHighDelta(cap * 10)
        assertEquals(atCap, aboveCap, 0.001) // capped — same result
    }

    @Test fun `hr zones high null returns zero`() {
        assertNearZero(hrZonesHighDelta(null))
    }

    // ── 6. Strength ─────────────────────────────────────────────────────────

    @Test fun `strength at referent 150 min returns zero`() {
        assertNearZero(strengthDelta(Evidence.STRENGTH_REFERENT_MIN_PER_WEEK))
    }

    @Test fun `strength null returns zero`() {
        assertNearZero(strengthDelta(null))
    }

    // ── 7. VO2max with Jurca fallback ───────────────────────────────────────

    @Test fun `vo2max at referent returns zero`() {
        assertNearZero(vo2MaxDelta(Evidence.VO2MAX_REFERENT))
    }

    @Test fun `vo2max null with resting hr triggers Jurca fallback no crash`() {
        val delta = vo2MaxDelta(null, restingHr = 60.0)
        assertTrue(delta.isFinite())
    }

    @Test fun `vo2max null without resting hr returns zero no crash`() {
        assertNearZero(vo2MaxDelta(null, restingHr = null))
    }

    @Test fun `Jurca estimate uses formula constants`() {
        val estimate = jurcaVo2maxEstimate(60.0)
        val expected = Evidence.JURCA_A - Evidence.JURCA_B * 60.0
        assertEquals(expected, estimate, 0.001)
    }

    // ── 8. Resting HR ────────────────────────────────────────────────────────

    @Test fun `resting hr at target 60 bpm returns zero`() {
        assertNearZero(restingHrDelta(Evidence.RESTING_HR_REFERENT_BPM))
    }

    @Test fun `resting hr below minimum returns zero (data error)`() {
        assertNearZero(restingHrDelta(10.0))
    }

    @Test fun `resting hr above maximum returns zero (data error)`() {
        assertNearZero(restingHrDelta(200.0))
    }

    @Test fun `resting hr above target yields positive delta (older)`() {
        assertTrue(restingHrDelta(80.0) > 0)
    }

    @Test fun `resting hr below target yields negative delta (younger)`() {
        assertTrue(restingHrDelta(50.0) < 0)
    }

    @Test fun `resting hr null returns zero`() {
        assertNearZero(restingHrDelta(null))
    }

    // ── 9. Lean body mass ────────────────────────────────────────────────────

    @Test fun `lean mass at referent fraction returns zero`() {
        assertNearZero(leanMassDelta(Evidence.LEAN_MASS_REFERENT_FRACTION))
    }

    @Test fun `lean mass null triggers missing metric penalty`() {
        val delta = leanMassDelta(null)
        assertEquals(Evidence.LEAN_MASS_MISSING_PENALTY_YEARS, delta, 0.001)
    }

    @Test fun `lean mass above referent yields negative delta (younger)`() {
        assertTrue(leanMassDelta(0.80) < 0)
    }

    @Test fun `lean mass below referent yields positive delta (older)`() {
        assertTrue(leanMassDelta(0.50) > 0)
    }
}
