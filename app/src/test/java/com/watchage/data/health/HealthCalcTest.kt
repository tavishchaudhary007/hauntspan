package com.watchage.data.health

import com.watchage.data.health.source.HealthCalc
import com.watchage.data.health.source.HealthCalc.Body
import com.watchage.data.health.source.HealthCalc.Hr
import com.watchage.data.health.source.HealthCalc.Kind
import com.watchage.data.health.source.HealthCalc.Reading
import com.watchage.data.health.source.HealthCalc.Sleep
import com.watchage.data.health.source.HealthCalc.Stage
import com.watchage.data.health.source.HealthCalc.Workout
import com.watchage.data.health.source.HealthSourceChooser
import com.watchage.data.health.source.HealthSourceChooser.Choice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/** Spec health-connect-source HC-2/HC-5: Health Connect records give the numbers by the Samsung readers' rules. */
class HealthCalcTest {
    private val z = ZoneOffset.UTC
    private val day0 = LocalDate.of(2026, 11, 1)
    private fun at(d: Int, h: Int, m: Int = 0) = day0.plusDays(d.toLong()).atTime(h, m).toInstant(z)

    /** A night from 23:00 to 07:00 (8 h), 30 min of it awake. */
    private fun night(d: Int) = Sleep(at(d, 23), at(d + 1, 7), listOf(
        Stage(at(d, 23), at(d + 1, 3), awake = false), Stage(at(d + 1, 3), at(d + 1, 3, 30), awake = true), Stage(at(d + 1, 3, 30), at(d + 1, 7), awake = false)))

    @Test fun samsung_first_then_health_connect_then_none() {
        assertEquals(Choice.SAMSUNG, HealthSourceChooser.choose(true, true, true))
        assertEquals(Choice.HEALTH_CONNECT, HealthSourceChooser.choose(false, true, true))
        assertEquals(Choice.NONE, HealthSourceChooser.choose(false, true, false))
        assertEquals(Choice.NONE, HealthSourceChooser.choose(false, false, true))
    }

    @Test fun sleep_hours_leave_out_awake_stages_and_short_nights() {
        val nights = (0 until 14).map { night(it) } + Sleep(at(20, 13), at(20, 14))       // a 1 h nap: not a night
        val s = HealthCalc.sleep(nights, at(0, 0), 21)
        assertEquals(7.5, s.avgDurationHours!!, 1e-9)
        assertEquals(14, s.validNightsCount)
        assertEquals(7.5, HealthCalc.dailySleep(listOf(night(0)), z)[day0]!!, 1e-9)
        assertEquals(1.0, HealthCalc.dailySleep(listOf(Sleep(at(20, 13), at(20, 14))), z)[day0.plusDays(20)]!!, 1e-9)
    }

    @Test fun a_perfectly_regular_sleeper_has_a_high_sri_and_no_data_none() {
        val sri = HealthCalc.sri((0 until 14).map { night(it) }, at(0, 0), 14)!!
        assertTrue("regular nights: $sri", sri > 90.0)
        assertEquals(null, HealthCalc.sleep(emptyList(), at(0, 0), 14).sleepRegularityIndex)
    }

    @Test fun resting_hr_uses_the_resting_readings_else_the_night_rule() {
        val now = at(14, 12)
        val samples = (0 until 100).map { Hr(at(13, 2).plusSeconds(it * 60L), 50.0 + it % 10) } + Hr(at(13, 14), 120.0)
        assertEquals(58.0, HealthCalc.heartRate(samples, listOf(Reading(at(12, 8), 58.0), Reading(at(13, 8), 58.0)), now, z).restingHrBpm!!, 1e-9)
        assertEquals(51.0, HealthCalc.heartRate(samples, emptyList(), now, z).restingHrBpm!!, 1e-9)     // 10th percentile of 01:00-05:59
        assertNull(HealthCalc.heartRate(emptyList(), emptyList(), now, z).restingHrBpm)
    }

    @Test fun zones_and_strength_per_week_over_28_days_with_the_karvonen_rule() {
        val now = at(27, 12)
        // age 40 -> HRmax 180, resting 60 -> reserve 120: mean 150 is 75 % (moderate), 160 is 83 % (vigorous)
        val ws = listOf(
            Workout(at(20, 8), at(20, 9), Kind.OTHER, "Run", 150.0, 165.0),
            Workout(at(21, 8), at(21, 8, 30), Kind.OTHER, null, 160.0, 170.0),
            Workout(at(22, 8), at(22, 8, 40), Kind.STRENGTH, null, null, null),
            Workout(at(23, 8), at(23, 8, 20), Kind.OTHER, "Gym session", 90.0, 100.0),
        )
        val e = HealthCalc.exercise(ws, emptyList(), now, 40.0, 60.0)
        assertEquals(60.0 / 4, e.zonesLowMinPerWeek!!, 1e-9)
        assertEquals(30.0 / 4, e.zonesHighMinPerWeek!!, 1e-9)
        assertEquals(60.0 / 4, e.strengthMinPerWeek!!, 1e-9)            // 40 min strength + 20 min "gym" by title
        assertEquals(180.0, e.hrMaxBpm!!, 1e-9)
        val daily = HealthCalc.dailyExercise(ws, emptyList(), 40.0, 60.0, z)
        assertEquals(60.0, daily.getValue(day0.plusDays(20)).zonesLowMin, 1e-9)
        assertEquals(40.0, daily.getValue(day0.plusDays(22)).strengthMin, 1e-9)
    }

    @Test fun vo2max_needs_two_readings_in_90_days_and_flags_stale_after_60() {
        val now = at(100, 12)
        assertNull(HealthCalc.exercise(emptyList(), listOf(Reading(at(90, 8), 44.0)), now, 40.0, 60.0).vo2MaxMlKgMin)
        val two = HealthCalc.exercise(emptyList(), listOf(Reading(at(90, 8), 44.0), Reading(at(95, 8), 46.0)), now, 40.0, 60.0)
        assertEquals(45.0, two.vo2MaxMlKgMin!!, 1e-9)
        assertEquals(false, two.isVo2MaxStale)
        assertEquals(true, HealthCalc.exercise(emptyList(), listOf(Reading(at(20, 8), 44.0), Reading(at(25, 8), 46.0)), now, 40.0, 60.0).isVo2MaxStale)
    }

    @Test fun lean_mass_from_body_fat_or_lean_kg_with_the_same_days_weight() {
        val body = HealthCalc.pairBody(
            bodyFat = listOf(Reading(at(1, 7), 20.0)),
            lean = listOf(Reading(at(2, 7), 60.0)),
            weight = listOf(Reading(at(2, 7, 5), 75.0), Reading(at(5, 7), 90.0)), zone = z)
        val fractions = body.mapNotNull { HealthCalc.leanFraction(it) }
        assertEquals(listOf(0.80, 0.80), fractions.map { Math.round(it * 100) / 100.0 })
        assertEquals(0.80, HealthCalc.body(body).leanMassFraction!!, 1e-9)
        assertEquals(setOf(day0.plusDays(1), day0.plusDays(2)), HealthCalc.dailyBody(body, z).keys)
        assertNull(HealthCalc.body(listOf(Body(at(3, 7), leanKg = 60.0))).leanMassFraction)        // no weight that day: no fraction
    }

    @Test fun a_workouts_heart_rate_comes_from_the_samples_inside_it() {
        val samples = listOf(Hr(at(0, 7, 59), 200.0), Hr(at(0, 8, 10), 140.0), Hr(at(0, 8, 20), 160.0), Hr(at(0, 9, 1), 200.0))
        val w = HealthCalc.withHeartRate(at(0, 8), at(0, 9), Kind.RUN, null, samples)
        assertEquals(150.0, w.meanHr!!, 1e-9); assertEquals(160.0, w.maxHr!!, 1e-9)
        assertNull(HealthCalc.withHeartRate(at(0, 8), at(0, 9), Kind.RUN, null, emptyList()).meanHr)
        assertTrue(ChronoUnit.MINUTES.between(w.start, w.end) == 60L)
    }

    @Test fun no_records_give_the_same_empty_results_as_samsung() {
        val now = Instant.parse("2026-12-03T12:00:00Z")
        assertEquals(null, HealthCalc.exercise(emptyList(), emptyList(), now, 40.0, 60.0).zonesLowMinPerWeek)
        assertEquals(emptyMap<LocalDate, Any>(), HealthCalc.dailyExercise(emptyList(), emptyList(), 40.0, 60.0, z))
        assertEquals(null, HealthCalc.body(emptyList()).leanMassFraction)
        assertEquals(emptyMap<LocalDate, Double>(), HealthCalc.dailyBody(emptyList(), z))
    }
}
