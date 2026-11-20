package com.watchage.engine

import com.watchage.Evidence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Unit tests for all nine MetricFunctions.
 * Verifies exact evidence-based behavior from SPEC.pdf.
 */
class MetricFunctionsTest {

    private fun assertNearZero(value: Double, epsilon: Double = 0.01) {
        assertTrue("Expected ≈ 0, got $value", abs(value) < epsilon)
    }

    // ── 1. Sleep Duration (Cappuccio 2010, SPEC Sec 7.1) ──────────────────────

    @Test
    fun `sleep duration 7 to 9h yields optimal small reduction or near zero`() {
        val delta7h = sleepDurationDelta(7.5)
        assertTrue("Expected small negative delta or <= 0, got $delta7h", delta7h <= 0.0)
    }

    @Test
    fun `sleep duration under 7h adds positive delta years (older)`() {
        val delta = sleepDurationDelta(5.0)
        assertTrue("Expected positive delta, got $delta", delta > 0.0)
    }

    @Test
    fun `sleep duration over 9h does not penalize (matches optimal)`() {
        val delta9h = sleepDurationDelta(8.0)
        val delta10h = sleepDurationDelta(10.0)
        assertEquals(delta9h, delta10h, 0.001)
    }

    @Test
    fun `sleep duration null or below min returns zero delta`() {
        assertNearZero(sleepDurationDelta(null))
        assertNearZero(sleepDurationDelta(0.5))
    }

    // ── 2. Sleep Consistency SRI (Windred 2024, SPEC Sec 8.1) ─────────────────

    @Test
    fun `SRI at target 70 returns zero delta`() {
        assertNearZero(sleepConsistencyDelta(Evidence.SRI_TARGET))
    }

    @Test
    fun `SRI above target returns negative delta (younger)`() {
        val delta = sleepConsistencyDelta(80.7) // +1 SD
        assertTrue("Expected negative delta for SRI 80.7, got $delta", delta < 0.0)
    }

    @Test
    fun `SRI below target returns positive delta (older)`() {
        val delta = sleepConsistencyDelta(50.0)
        assertTrue("Expected positive delta for SRI 50, got $delta", delta > 0.0)
    }

    @Test
    fun `SRI capped at plus minus 2 SD`() {
        val atCap = sleepConsistencyDelta(Evidence.SRI_TARGET + 2 * Evidence.SRI_SD)
        val beyondCap = sleepConsistencyDelta(Evidence.SRI_TARGET + 3 * Evidence.SRI_SD)
        assertEquals(atCap, beyondCap, 0.001)
    }

    @Test
    fun `SRI null returns zero delta`() {
        assertNearZero(sleepConsistencyDelta(null))
    }

    // ── 3. Daily Steps (Paluch 2022, del Pozo Cruz 2022, SPEC Sec 7.1) ────────

    @Test
    fun `steps at target 8000 young adult returns zero delta`() {
        assertNearZero(stepsDelta(Evidence.STEPS_TARGET_YOUNG, chronologicalAge = 25.0))
    }

    @Test
    fun `steps at target 5600 older adult 60+ returns zero delta`() {
        assertNearZero(stepsDelta(Evidence.STEPS_TARGET_OLDER, chronologicalAge = 65.0))
    }

    @Test
    fun `steps below target yields positive delta (older)`() {
        assertTrue(stepsDelta(4000.0, chronologicalAge = 30.0) > 0.0)
    }

    @Test
    fun `steps above target yields negative delta (younger)`() {
        assertTrue(stepsDelta(10000.0, chronologicalAge = 30.0) < 0.0)
    }

    @Test
    fun `steps plateau at 10000`() {
        val at10k = stepsDelta(10000.0, chronologicalAge = 30.0)
        val at15k = stepsDelta(15000.0, chronologicalAge = 30.0)
        assertEquals(at10k, at15k, 0.001)
    }

    @Test
    fun `steps null returns zero delta`() {
        assertNearZero(stepsDelta(null))
    }

    // ── 4. HR Zones 1–3 Moderate Aerobic (Lee 2022, SPEC Sec 7.1, 7.2) ────────

    @Test
    fun `hr zones low at target 100 min returns zero delta`() {
        assertNearZero(hrZonesLowDelta(Evidence.ZONES_LOW_TARGET_MIN_WEEK, chronologicalAge = 30.0))
    }

    @Test
    fun `hr zones low 0 min yields positive delta (older)`() {
        assertTrue(hrZonesLowDelta(0.0, chronologicalAge = 30.0) > 0.0)
    }

    @Test
    fun `hr zones low 300 min yields negative delta (younger)`() {
        assertTrue(hrZonesLowDelta(300.0, chronologicalAge = 30.0) < 0.0)
    }

    @Test
    fun `hr zones low null returns zero delta`() {
        assertNearZero(hrZonesLowDelta(null))
    }

    // ── 5. HR Zones 4–5 Vigorous Aerobic (Lee 2022, SPEC Sec 7.1, 7.2) ────────

    @Test
    fun `hr zones high at target 10 min returns zero delta`() {
        assertNearZero(hrZonesHighDelta(Evidence.ZONES_HIGH_TARGET_MIN_WEEK, chronologicalAge = 30.0))
    }

    @Test
    fun `hr zones high 0 min yields positive delta`() {
        assertTrue(hrZonesHighDelta(0.0, chronologicalAge = 30.0) > 0.0)
    }

    @Test
    fun `hr zones high 75 min yields negative delta (younger)`() {
        assertTrue(hrZonesHighDelta(75.0, chronologicalAge = 30.0) < 0.0)
    }

    @Test
    fun `hr zones high null returns zero delta`() {
        assertNearZero(hrZonesHighDelta(null))
    }

    // ── 6. Strength Training (Momma 2022, SPEC Sec 8.1 reward-only) ───────────

    @Test
    fun `strength 0 min returns zero delta (no penalty)`() {
        assertNearZero(strengthDelta(0.0))
        assertNearZero(strengthDelta(null))
    }

    @Test
    fun `strength 40 min returns negative delta (younger)`() {
        val delta = strengthDelta(40.0)
        assertTrue("Expected negative delta, got $delta", delta < 0.0)
    }

    @Test
    fun `strength capped at 120 min returns same benefit as 40 min`() {
        val delta40 = strengthDelta(40.0)
        val delta120 = strengthDelta(120.0)
        assertEquals(delta40, delta120, 0.001)
    }

    // ── 7. VO2max (Kodama 2009, Jurca 2005, SPEC Sec 8.1) ─────────────────────

    @Test
    fun `vo2max at target returns zero delta`() {
        val target = targetVo2Max(chronologicalAge = 25.0, isMale = true)
        assertEquals(Evidence.VO2MAX_TARGET_MALE_20_25, target, 0.001)
        assertNearZero(vo2MaxDelta(target, chronologicalAge = 25.0, isMale = true))
    }

    @Test
    fun `vo2max above target returns negative delta (younger)`() {
        val target = targetVo2Max(chronologicalAge = 25.0, isMale = true)
        val delta = vo2MaxDelta(target + 3.5, chronologicalAge = 25.0, isMale = true)
        assertTrue("Expected negative delta, got $delta", delta < 0.0)
    }

    @Test
    fun `vo2max null with resting HR triggers Jurca 2005 fallback with reduced weight`() {
        val jurcaEst = jurcaVo2maxEstimate(restingHr = 60.0, chronologicalAge = 30.0, isMale = true)
        assertTrue(jurcaEst > 20.0)
        val delta = vo2MaxDelta(null, restingHr = 60.0, chronologicalAge = 30.0, isMale = true)
        assertTrue(delta.isFinite())
    }

    @Test
    fun `vo2max null and resting HR null returns zero`() {
        assertNearZero(vo2MaxDelta(null, restingHr = null))
    }

    // ── 8. Resting HR (Zhang 2016, SPEC Sec 7.1) ──────────────────────────────

    @Test
    fun `resting hr at target 60 bpm male returns zero delta`() {
        assertNearZero(restingHrDelta(Evidence.RHR_TARGET_MALE_BPM, isMale = true))
    }

    @Test
    fun `resting hr at target 64 bpm female returns zero delta`() {
        assertNearZero(restingHrDelta(Evidence.RHR_TARGET_FEMALE_BPM, isMale = false))
    }

    @Test
    fun `resting hr above target yields positive delta (older)`() {
        assertTrue(restingHrDelta(75.0, isMale = true) > 0.0)
    }

    @Test
    fun `resting hr below target yields negative delta (younger)`() {
        assertTrue(restingHrDelta(50.0, isMale = true) < 0.0)
    }

    @Test
    fun `resting hr out of bounds returns zero`() {
        assertNearZero(restingHrDelta(20.0)) // below min
        assertNearZero(restingHrDelta(150.0)) // above max
        assertNearZero(restingHrDelta(null))
    }

    // ── 9. Lean Body Mass (Jayedi 2022, SPEC Sec 7.1, 8.1, 8.2) ───────────────

    @Test
    fun `lean mass at target 80 percent male returns zero delta`() {
        assertNearZero(leanMassDelta(0.80, isMale = true))
        assertNearZero(leanMassDelta(80.0, isMale = true))
    }

    @Test
    fun `lean mass below target yields positive delta (older)`() {
        assertTrue(leanMassDelta(0.70, isMale = true) > 0.0)
    }

    @Test
    fun `lean mass missing returns zero delta (SPEC Sec 8_2)`() {
        assertNearZero(leanMassDelta(null))
    }
}
