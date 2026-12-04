package com.watchage.engine

import com.watchage.Evidence
import com.watchage.data.db.HealthSnapshot
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.double
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Property-based tests of the age engine (Kotest Property). Each property comes from a rule written in
 * [AgeModel]'s header and in docs/SPEC.pdf: the shift is clamped to +-10 years, pace to [-1, 3], fewer than
 * 21 days is "calibrating", a missing metric adds 0 years, the window is an average (so day order does not
 * change the age), and more steps, more regular sleep, more moderate minutes or a lower resting heart rate
 * never cost years. Fixed seeds, so any failure always reproduces.
 */
class AgeModelPropertyTest {

    private fun cfg(iterations: Int, seed: Long = 20261204L) = PropTestConfig(seed = seed, iterations = iterations)

    /** Any value a sensor or a bad row could give, including extremes and nulls. */
    private val wild = Arb.double(-1e6, 1e6, includeNonFiniteEdgeCases = false).orNull(0.3)

    private val habits = arbitrary {
        HabitAverages(
            sleepDurationHours = wild.bind(), sleepRegularityIndex = wild.bind(), stepsPerDay = wild.bind(),
            zonesLowMinPerWeek = wild.bind(), zonesHighMinPerWeek = wild.bind(), strengthMinPerWeek = wild.bind(),
            vo2MaxMlKgMin = wild.bind(), restingHrBpm = wild.bind(), leanMassFraction = wild.bind()
        )
    }

    private val age = Arb.double(18.0, 100.0)

    /** A plausible day of watch data; each metric may be missing. */
    private fun day(i: Int, rnd: io.kotest.property.RandomSource): HealthSnapshot {
        val r = rnd.random
        fun maybe(v: Double) = if (r.nextDouble() < 0.15) null else v
        return HealthSnapshot(
            date = LocalDate.of(2026, 1, 1).plusDays(i.toLong()).toString(),
            sleepDurationHours = maybe(3.0 + r.nextDouble() * 8.0),
            sleepRegularityIndex = maybe(20.0 + r.nextDouble() * 80.0),
            stepsPerDay = maybe(r.nextDouble() * 20000.0),
            hrZonesLowMinPerWeek = maybe(r.nextDouble() * 600.0),
            hrZonesHighMinPerWeek = maybe(r.nextDouble() * 300.0),
            strengthMinPerWeek = maybe(r.nextDouble() * 300.0),
            vo2MaxMlKgMin = maybe(20.0 + r.nextDouble() * 45.0),
            restingHrBpm = maybe(45.0 + r.nextDouble() * 45.0),
            leanMassFraction = maybe(0.5 + r.nextDouble() * 0.4),
            computedWeeklyAge = null,
            chronologicalAge = null,
            jurcaInputRestingHr = null
        )
    }

    private fun history(days: IntRange) = arbitrary { rs -> List(Arb.int(days).bind()) { day(it, rs) } }

    @Test
    fun `point estimate stays within the 10-year clamp and is finite for any input`() = runBlocking<Unit> {
        checkAll(cfg(2000), habits, age, Arb.boolean()) { h, a, male ->
            val p = AgeModel.pointEstimate(h, a, male)
            assertTrue("shift ${p.shiftYears}", p.shiftYears in -Evidence.CLAMP_YEARS..Evidence.CLAMP_YEARS)
            assertTrue(p.equivalentAge.isFinite())
            assertEquals(a + p.shiftYears, p.equivalentAge, 1e-9)
            p.perMetricYears.values.forEach { assertTrue("per-metric $it", it.isFinite()) }
        }
    }

    @Test
    fun `missing metrics add no years`() = runBlocking<Unit> {
        checkAll(cfg(200), age, Arb.boolean()) { a, male ->
            val p = AgeModel.pointEstimate(HabitAverages(), a, male)
            assertEquals(a, p.equivalentAge, 1e-9)
            p.perMetricYears.values.forEach { assertEquals(0.0, it, 1e-12) }
        }
    }

    @Test
    fun `identical inputs give identical results`() = runBlocking<Unit> {
        checkAll(cfg(40), history(21..60), age) { days, a ->
            assertEquals(AgeModel.compute(days, a), AgeModel.compute(days.map { it.copy() }, a))
        }
    }

    @Test
    fun `fewer than the minimum days is calibrating, never a number`() = runBlocking<Unit> {
        checkAll(cfg(200), history(0 until Evidence.MIN_DATA_DAYS), age) { days, a ->
            assertTrue(AgeModel.compute(days, a) is AgeResult.Insufficient)
        }
    }

    @Test
    fun `a history with no metrics at all is calibrating and does not crash`() = runBlocking<Unit> {
        checkAll(cfg(50), history(21..120), age) { days, a ->
            val empty = days.map {
                it.copy(sleepDurationHours = null, sleepRegularityIndex = null, stepsPerDay = null, hrZonesLowMinPerWeek = null,
                    hrZonesHighMinPerWeek = null, strengthMinPerWeek = null, vo2MaxMlKgMin = null, restingHrBpm = null, leanMassFraction = null)
            }
            assertTrue(AgeModel.compute(empty, a) is AgeResult.Insufficient)
        }
    }

    @Test
    fun `computed results are bounded and finite`() = runBlocking<Unit> {
        checkAll(cfg(40), history(21..200), age) { days, a ->
            val r = AgeModel.compute(days, a)
            if (r is AgeResult.Computed) {
                assertTrue(r.weeklyAge.isFinite() && r.rangeLow.isFinite() && r.rangeHigh.isFinite())
                assertTrue(r.weeklyAge - a in -Evidence.CLAMP_YEARS - 1e-9..Evidence.CLAMP_YEARS + 1e-9)
                assertTrue("range ${r.rangeLow}..${r.rangeHigh}", r.rangeLow <= r.rangeHigh)
                assertTrue("pace ${r.paceOfAging}", r.paceOfAging.isFinite() && r.paceOfAging in -1.0..3.0)
            }
        }
    }

    @Test
    fun `extreme day values never crash the engine`() = runBlocking<Unit> {
        val extreme = Arb.double(-1e9, 1e9, includeNonFiniteEdgeCases = false)
        checkAll(cfg(30), history(21..40), extreme, age) { days, x, a ->
            val wildDays = days.mapIndexed { i, d -> if (i % 3 == 0) d.copy(stepsPerDay = x, restingHrBpm = x, sleepDurationHours = x, leanMassFraction = x) else d }
            val r = AgeModel.compute(wildDays, a)
            if (r is AgeResult.Computed) assertTrue(r.weeklyAge.isFinite())
        }
    }

    @Test
    fun `day order does not change the age or its range`() = runBlocking<Unit> {
        checkAll(cfg(30), history(21..Evidence.TOTAL_HISTORY_DAYS), age, Arb.int(0..Int.MAX_VALUE)) { days, a, seed ->
            val shuffled = days.shuffled(kotlin.random.Random(seed))
            val x = AgeModel.compute(days, a)
            val y = AgeModel.compute(shuffled, a)
            if (x is AgeResult.Computed && y is AgeResult.Computed) {
                assertEquals(x.weeklyAge, y.weeklyAge, 1e-9)
                // Found by the hauntspan-quality-guardian review: the range was named but not compared.
                assertEquals(x.rangeLow, y.rangeLow, 1e-6)
                assertEquals(x.rangeHigh, y.rangeHigh, 1e-6)
                assertEquals(x.perMetricYears.keys, y.perMetricYears.keys)
                x.perMetricYears.forEach { (k, v) -> assertEquals(k, v, y.perMetricYears.getValue(k), 1e-9) }
            } else {
                assertEquals(x::class, y::class)
            }
        }
    }

    @Test
    fun `more steps never cost years`() = runBlocking<Unit> {
        checkAll(cfg(1000), Arb.double(1.0, 30000.0), Arb.double(0.0, 10000.0), age) { s, more, a ->
            assertTrue(stepsLnHr(s + more, a) <= stepsLnHr(s, a) + 1e-12)
        }
    }

    @Test
    fun `more regular sleep never costs years`() = runBlocking<Unit> {
        checkAll(cfg(1000), Arb.double(0.0, 100.0), Arb.double(0.0, 50.0)) { sri, more ->
            assertTrue(sleepConsistencyLnHr(sri + more) <= sleepConsistencyLnHr(sri) + 1e-12)
        }
    }

    @Test
    fun `more moderate minutes never cost years`() = runBlocking<Unit> {
        checkAll(cfg(1000), Arb.double(0.0, 1000.0), Arb.double(0.0, 500.0), age) { m, more, a ->
            assertTrue(hrZonesLowLnHr(m + more, a) <= hrZonesLowLnHr(m, a) + 1e-12)
        }
    }

    @Test
    fun `a lower resting heart rate never costs years within the plausible range`() = runBlocking<Unit> {
        val lo = Evidence.RHR_MIN_PLAUSIBLE_BPM
        val hi = Evidence.RHR_MAX_PLAUSIBLE_BPM
        checkAll(cfg(1000), Arb.double(lo, hi), Arb.double(lo, hi), Arb.boolean()) { x, y, male ->
            val lower = minOf(x, y)
            val higher = maxOf(x, y)
            assertTrue(restingHrLnHr(lower, male) <= restingHrLnHr(higher, male) + 1e-12)
        }
    }
}
