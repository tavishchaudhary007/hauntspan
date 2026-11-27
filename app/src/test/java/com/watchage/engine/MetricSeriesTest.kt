package com.watchage.engine

import com.google.gson.Gson
import com.watchage.data.db.HealthSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MetricSeriesTest {

    private val demo: List<HealthSnapshot> by lazy {
        val json = File("src/main/assets/demo_data.json").readText()
        Gson().fromJson(json, Array<HealthSnapshot>::class.java).toList().sortedBy { it.date }
    }

    private fun snap(date: String, block: (HealthSnapshot) -> HealthSnapshot = { it }) = block(
        HealthSnapshot(
            date = date, sleepDurationHours = null, sleepRegularityIndex = null, stepsPerDay = null,
            hrZonesLowMinPerWeek = null, hrZonesHighMinPerWeek = null, strengthMinPerWeek = null,
            vo2MaxMlKgMin = null, restingHrBpm = null, leanMassFraction = null, computedWeeklyAge = null,
            chronologicalAge = 35.0, jurcaInputRestingHr = null
        )
    )

    @Test
    fun `demo has 90 days`() {
        assertEquals(90, demo.size)
    }

    @Test
    fun `per-day series are not flat`() {
        listOf(
            MetricKeys.SLEEP_DURATION, MetricKeys.RESTING_HR, MetricKeys.STEPS, MetricKeys.SLEEP_CONSISTENCY,
            MetricKeys.HR_ZONES_LOW, MetricKeys.HR_ZONES_HIGH, MetricKeys.STRENGTH
        ).forEach { key ->
            val values = MetricSeriesBuilder.series(key, demo, 30).available.mapNotNull { it.value }
            assertEquals("$key should have 30 points", 30, values.size)
            assertTrue("$key must vary day to day", values.toSet().size > 5)
        }
    }

    @Test
    fun `rolling zone minutes add up the last seven days`() {
        val series = MetricSeriesBuilder.series(MetricKeys.HR_ZONES_LOW, demo, 30).points
        val expected = demo.takeLast(7).sumOf { it.zonesLowMinDay!! }
        assertEquals(expected, series.last().value!!, 0.001)
    }

    @Test
    fun `window length is respected`() {
        assertEquals(7, MetricSeriesBuilder.series(MetricKeys.STEPS, demo, 7).points.size)
        assertEquals(90, MetricSeriesBuilder.series(MetricKeys.STEPS, demo, 90).points.size)
    }

    @Test
    fun `vo2 and lean mass are sparse and keep only measured days`() {
        val vo2 = MetricSeriesBuilder.series(MetricKeys.VO2MAX, demo, 90)
        assertTrue(vo2.sparse)
        assertTrue(vo2.available.size in 2 until 90)
        val lean = MetricSeriesBuilder.series(MetricKeys.LEAN_MASS, demo, 90)
        assertTrue(lean.available.all { it.value!! in 50.0..100.0 }) // percent
    }

    @Test
    fun `vo2 with enough run readings is a measurement, not an estimate`() {
        val v = MetricSeriesBuilder.current(MetricKeys.VO2MAX, demo, 35.0)
        assertFalse(v.estimated)
        assertNotNull(v.value)
    }

    @Test
    fun `vo2 without recent runs is marked estimated`() {
        val noRuns = demo.map { it.copy(vo2RunDay = null) }
        val v = MetricSeriesBuilder.current(MetricKeys.VO2MAX, noRuns, 35.0)
        assertTrue(v.estimated)
        assertNotNull(v.value)
    }

    @Test
    fun `missing data stays missing, old rows fall back to the model window value`() {
        val old = listOf(snap("2026-10-01") { it.copy(sleepDurationHours = 7.2, restingHrBpm = 61.0) })
        val sleep = MetricSeriesBuilder.series(MetricKeys.SLEEP_DURATION, old, 30)
        assertFalse(sleep.hasData)
        val v = MetricSeriesBuilder.current(MetricKeys.SLEEP_DURATION, old, 35.0)
        assertEquals(7.2, v.value!!, 0.001)
        assertTrue(v.fromModelWindow)
        assertNull(MetricSeriesBuilder.current(MetricKeys.STEPS, old, 35.0).value)
    }

    @Test
    fun `ghost nights follow the same rule as the ghosts`() {
        val flagged = demo.takeLast(7).count { NightSignals.isGhostNight(it) }
        assertEquals(5, flagged)
    }
}
