package com.watchage.engine

import com.watchage.Evidence
import com.watchage.data.db.HealthSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgeModelTest {

    private fun makeSnapshot(
        date: String,
        sleepH: Double? = 8.0,
        sri: Double? = 70.0,
        steps: Double? = 8000.0,
        zonesLow: Double? = 100.0,
        zonesHigh: Double? = 10.0,
        strength: Double? = 40.0,
        vo2: Double? = 40.0,
        restingHr: Double? = 60.0,
        leanMass: Double? = 0.80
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

    private fun targetSnapshots(count: Int = 21): List<HealthSnapshot> =
        (1..count).map { makeSnapshot("2026-10-%02d".format(it)) }

    @Test
    fun `insufficient data with fewer than 21 days returns Insufficient`() {
        val result = AgeModel.compute(
            snapshots = (1..10).map { makeSnapshot("2026-10-%02d".format(it)) },
            chronologicalAge = 40.0
        )
        assertTrue(result is AgeResult.Insufficient)
        assertEquals(10, (result as AgeResult.Insufficient).daysAvailable)
    }

    @Test
    fun `insufficient data with fewer than 4 metrics returns Insufficient`() {
        val sparse = (1..25).map {
            HealthSnapshot(
                date = "2026-10-%02d".format(it),
                sleepDurationHours = 8.0,
                sleepRegularityIndex = null,
                stepsPerDay = 5000.0,
                hrZonesLowMinPerWeek = null,
                hrZonesHighMinPerWeek = null,
                strengthMinPerWeek = null,
                vo2MaxMlKgMin = null,
                restingHrBpm = null,
                leanMassFraction = null,
                computedWeeklyAge = null,
                chronologicalAge = 40.0,
                jurcaInputRestingHr = null
            )
        }
        val result = AgeModel.compute(sparse, 40.0)
        assertTrue("Expected Insufficient due to < 4 metrics, got $result", result is AgeResult.Insufficient)
    }

    @Test
    fun `metrics at health targets return age close to chronological`() {
        val result = AgeModel.compute(targetSnapshots(), 40.0) as AgeResult.Computed
        // Meeting targets (including strength training reward and optimal sleep) yields ~37.8 years (-2.17 years)
        assertEquals(37.83, result.weeklyAge, 0.5)
        assertTrue(result.weeklyAge < 40.0)
    }

    @Test
    fun `baseline without strength reward yields age very close to chronological`() {
        val baselineSnapshots = (1..21).map {
            makeSnapshot(
                date = "2026-10-%02d".format(it),
                sleepH = 7.0,
                sri = 70.0,
                steps = 8000.0,
                zonesLow = 100.0,
                zonesHigh = 10.0,
                strength = 0.0, // 0 min = 0 years (no reward, no penalty)
                vo2 = 40.0,
                restingHr = 60.0,
                leanMass = 0.80
            )
        }
        val result = AgeModel.compute(baselineSnapshots, 40.0) as AgeResult.Computed
        assertEquals(40.0, result.weeklyAge, 0.5)
    }

    @Test
    fun `clamp at plus 10 years`() {
        // Very bad metrics -> delta pushes far positive; must be clamped at +10
        val bad = (1..21).map {
            makeSnapshot(
                date = "2026-10-%02d".format(it),
                sleepH = 3.0,
                sri = 20.0,
                steps = 500.0,
                zonesLow = 0.0,
                zonesHigh = 0.0,
                strength = 0.0,
                vo2 = 15.0,
                restingHr = 105.0,
                leanMass = 0.40
            )
        }
        val result = AgeModel.compute(bad, 40.0) as AgeResult.Computed
        assertTrue("weeklyAge should not exceed 40 + 10 = 50; got ${result.weeklyAge}",
            result.weeklyAge <= 50.0 + 0.001)
        assertEquals(50.0, result.weeklyAge, 0.001)
    }

    @Test
    fun `clamp at minus 10 years`() {
        // Very good metrics -> delta pushes far negative; must be clamped at -10
        val great = (1..21).map {
            makeSnapshot(
                date = "2026-10-%02d".format(it),
                sleepH = 8.0,
                sri = 95.0,
                steps = 15000.0,
                zonesLow = 400.0,
                zonesHigh = 200.0,
                strength = 120.0,
                vo2 = 65.0,
                restingHr = 45.0,
                leanMass = 0.90
            )
        }
        val result = AgeModel.compute(great, 40.0) as AgeResult.Computed
        assertTrue("weeklyAge should not go below 40 - 10 = 30; got ${result.weeklyAge}",
            result.weeklyAge >= 30.0 - 0.001)
        assertEquals(30.0, result.weeklyAge, 0.001)
    }

    @Test
    fun `cluster combination follows largest plus half rest rule`() {
        // cluster with ln(HR) deltas: largest is -0.3, rest are -0.2 and 0.1
        val cluster = listOf(-0.3, -0.2, 0.1)
        val combined = AgeModel.combineCluster(cluster)
        val expected = -0.3 + 0.5 * (-0.2 + 0.1)
        assertEquals(expected, combined, 0.001)
    }

    @Test
    fun `Monte Carlo range is ordered (low le high)`() {
        val result = AgeModel.compute(targetSnapshots(), 40.0) as AgeResult.Computed
        assertTrue("rangeLow (${result.rangeLow}) must be ≤ rangeHigh (${result.rangeHigh})",
            result.rangeLow <= result.rangeHigh)
    }

    @Test
    fun `perMetricYears contains all nine metrics`() {
        val result = AgeModel.compute(targetSnapshots(), 40.0) as AgeResult.Computed
        val expected = setOf(
            "sleep_duration", "sleep_consistency", "steps",
            "hr_zones_low", "hr_zones_high", "strength",
            "vo2max", "resting_hr", "lean_mass"
        )
        assertEquals(expected, result.perMetricYears.keys)
    }

    @Test
    fun `notable events list is non-empty`() {
        val result = AgeModel.compute(targetSnapshots(), 40.0) as AgeResult.Computed
        assertNotNull(result.notableEvents)
        assertTrue(result.notableEvents.isNotEmpty())
    }

    @Test
    fun `isFullyCalibrated is true for 90 or more days and false for under 90 days`() {
        val result21 = AgeModel.compute(targetSnapshots(21), 40.0) as AgeResult.Computed
        assertEquals(false, result21.isFullyCalibrated)

        val result90 = AgeModel.compute(targetSnapshots(90), 40.0) as AgeResult.Computed
        assertEquals(true, result90.isFullyCalibrated)
    }

    @Test
    fun `pace of aging is steady 1_0 when habits are consistent`() {
        val result = AgeModel.compute(targetSnapshots(30), 40.0) as AgeResult.Computed
        assertEquals(1.0, result.paceOfAging, 0.1)
    }
}
