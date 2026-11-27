package com.watchage.engine

import com.watchage.data.db.HealthSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class MetricFreshnessTest {

    private val today = LocalDate.of(2026, 10, 21)

    private fun snap(date: String, steps: Double? = null, strength: Double? = null, vo2: Double? = null) = HealthSnapshot(
        date = date, sleepDurationHours = null, sleepRegularityIndex = null, stepsPerDay = steps,
        hrZonesLowMinPerWeek = null, hrZonesHighMinPerWeek = null, strengthMinPerWeek = null,
        vo2MaxMlKgMin = null, restingHrBpm = null, leanMassFraction = null, computedWeeklyAge = null,
        chronologicalAge = 35.0, jurcaInputRestingHr = null, strengthMinDay = strength, vo2RunDay = vo2
    )

    @Test
    fun gapCountsFromNewestRealReading() {
        val s = listOf(snap("2026-10-16", steps = 9000.0), snap("2026-10-17"), snap("2026-10-21"))
        assertEquals(5, MetricFreshness.daysSinceData(MetricKeys.STEPS, s, today))
    }

    @Test
    fun neverHadData_isNotStale() {
        val s = listOf(snap("2026-10-21"))
        assertNull(MetricFreshness.daysSinceData(MetricKeys.STEPS, s, today))
        assertFalse(MetricFreshness.isStale(MetricKeys.STEPS, s, today))
    }

    @Test
    fun staleFromThreeDays() {
        assertFalse(MetricFreshness.isStale(MetricKeys.STEPS, listOf(snap("2026-10-19", steps = 1.0)), today))
        assertTrue(MetricFreshness.isStale(MetricKeys.STEPS, listOf(snap("2026-10-18", steps = 1.0)), today))
    }

    @Test
    fun zeroIsARealReading() {
        val s = listOf(snap("2026-10-21", strength = 0.0))
        assertEquals(0, MetricFreshness.daysSinceData(MetricKeys.STRENGTH, s, today))
    }

    @Test
    fun slowMetricsWaitFourteenDays() {
        assertFalse(MetricFreshness.isStale(MetricKeys.VO2MAX, listOf(snap("2026-10-11", vo2 = 40.0)), today))
        assertTrue(MetricFreshness.isStale(MetricKeys.VO2MAX, listOf(snap("2026-10-07", vo2 = 40.0)), today))
    }

    @Test
    fun staleRoomsAreCounted() {
        val s = listOf(snap("2026-10-10", steps = 1.0, strength = 5.0), snap("2026-10-21"))
        assertEquals(2, MetricFreshness.staleRooms(s, today))
    }

    @Test
    fun stageLevelGrowsWithStaleRooms() {
        assertEquals(0f, MetricFreshness.stageLevel(0), 0f)
        assertEquals(MetricFreshness.MIN_LEVEL, MetricFreshness.stageLevel(1), 0f)
        assertEquals(0.5f, MetricFreshness.stageLevel(2), 0f)
        assertEquals(1f, MetricFreshness.stageLevel(4), 0f)
        assertEquals(1f, MetricFreshness.stageLevel(9), 0f)
    }

    @Test
    fun demoUsesNewestSampleDayAsToday() {
        val s = listOf(snap("2026-10-01"), snap("2026-10-21"))
        assertEquals(today, MetricFreshness.today(s, isDemo = true))
    }
}
