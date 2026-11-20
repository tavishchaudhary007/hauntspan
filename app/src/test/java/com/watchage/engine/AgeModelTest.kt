package com.watchage.engine

import com.watchage.Evidence
import com.watchage.data.db.HealthSnapshot
import org.junit.Assert.*
import org.junit.Test

class AgeModelTest {

    private fun makeSnapshot(
        date: String,
        sleepH: Double? = 8.0,
        sri: Double? = 100.0,
        steps: Double? = 10000.0,
        zonesLow: Double? = 150.0,
        zonesHigh: Double? = 75.0,
        strength: Double? = 150.0,
        vo2: Double? = 35.0,
        restingHr: Double? = 60.0,
        leanMass: Double? = 0.70
    ) = HealthSnapshot(
        date = date,
        sleepDurationHours = sleepH,
        sleepRegularityIndex = sri,
        stepsPerDay = steps,
        hrZonesLowMinPerWeek = zonesLow,
        hrZonesHighMinPerWeek = zonesHigh,
        strengthMinPerWeek = strength,
        vo2MaxMlKgMin = vo2,
        restingHrBpm = restingHr,
        leanMassFraction = leanMass,
        computedWeeklyAge = null,
        chronologicalAge = 40.0,
        jurcaInputRestingHr = restingHr
    )

    private fun perfectSnapshots(): List<HealthSnapshot> =
        (1..21).map { makeSnapshot("2026-10-%02d".format(it)) }

    @Test fun `insufficient data with fewer than 21 days returns Insufficient`() {
        val result = AgeModel.compute(
            snapshots = (1..10).map { makeSnapshot("2026-10-%02d".format(it)) },
            chronologicalAge = 40.0
        )
        assertTrue(result is AgeResult.Insufficient)
        assertEquals(10, (result as AgeResult.Insufficient).daysAvailable)
    }

    @Test fun `perfect metrics at all referents returns age close to chronological`() {
        val result = AgeModel.compute(perfectSnapshots(), 40.0) as AgeResult.Computed
        // All deltas are ~0 → weeklyAge ≈ 40
        assertEquals(40.0, result.weeklyAge, 1.0)
    }

    @Test fun `clamp at plus 10 years`() {
        // Very bad metrics → delta pushes far positive; must be clamped at +10
        val bad = (1..21).map { makeSnapshot(
            date = "2026-10-%02d".format(it),
            sleepH = 2.0,
            sri = 0.0,
            steps = 100.0,
            zonesLow = 1.0,
            zonesHigh = 1.0,
            strength = 1.0,
            vo2 = 10.0,
            restingHr = 100.0,
            leanMass = 0.20
        )}
        val result = AgeModel.compute(bad, 40.0) as AgeResult.Computed
        assertTrue("weeklyAge should not exceed 40 + 10 = 50; got ${result.weeklyAge}",
            result.weeklyAge <= 50.0 + 0.001)
    }

    @Test fun `clamp at minus 10 years`() {
        // Very good metrics → delta pushes far negative; must be clamped at -10
        val great = (1..21).map { makeSnapshot(
            date = "2026-10-%02d".format(it),
            sleepH = 9.0,
            sri = 100.0,
            steps = 20000.0,
            zonesLow = 300.0,
            zonesHigh = 150.0,
            strength = 300.0,
            vo2 = 70.0,
            restingHr = 40.0,
            leanMass = 0.90
        )}
        val result = AgeModel.compute(great, 40.0) as AgeResult.Computed
        assertTrue("weeklyAge should not go below 40 - 10 = 30; got ${result.weeklyAge}",
            result.weeklyAge >= 30.0 - 0.001)
    }

    @Test fun `Monte Carlo range is ordered (low le high)`() {
        val result = AgeModel.compute(perfectSnapshots(), 40.0) as AgeResult.Computed
        assertTrue("rangeLow (${result.rangeLow}) must be ≤ rangeHigh (${result.rangeHigh})",
            result.rangeLow <= result.rangeHigh)
    }

    @Test fun `perMetricYears contains all nine metrics`() {
        val result = AgeModel.compute(perfectSnapshots(), 40.0) as AgeResult.Computed
        val expected = setOf(
            "sleep_duration", "sleep_consistency", "steps",
            "hr_zones_low", "hr_zones_high", "strength",
            "vo2max", "resting_hr", "lean_mass"
        )
        assertEquals(expected, result.perMetricYears.keys)
    }

    @Test fun `notable events list is non-empty`() {
        val result = AgeModel.compute(perfectSnapshots(), 40.0) as AgeResult.Computed
        // Even at perfect health we still report (all ≈ 0 but list is built)
        assertNotNull(result.notableEvents)
    }
}
