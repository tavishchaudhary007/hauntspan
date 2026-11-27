package com.watchage.engine

import com.watchage.Evidence
import com.watchage.data.db.HealthSnapshot
import java.time.LocalDate

/** The nine metric keys, same strings as `AgeResult.Computed.perMetricYears`. */
object MetricKeys {
    const val SLEEP_DURATION = "sleep_duration"
    const val SLEEP_CONSISTENCY = "sleep_consistency"
    const val STEPS = "steps"
    const val HR_ZONES_LOW = "hr_zones_low"
    const val HR_ZONES_HIGH = "hr_zones_high"
    const val STRENGTH = "strength"
    const val VO2MAX = "vo2max"
    const val RESTING_HR = "resting_hr"
    const val LEAN_MASS = "lean_mass"

    val ALL = listOf(
        SLEEP_DURATION, SLEEP_CONSISTENCY, STEPS, HR_ZONES_LOW, HR_ZONES_HIGH,
        STRENGTH, VO2MAX, RESTING_HR, LEAN_MASS
    )
}

data class SeriesPoint(val date: LocalDate, val value: Double?)

/**
 * One chartable history: one value per day or night. [sparse] metrics (VO2max from runs, lean mass
 * from body scans) only have values on the days they were measured.
 */
data class MetricSeries(val key: String, val points: List<SeriesPoint>, val sparse: Boolean) {
    val available: List<SeriesPoint> get() = points.filter { it.value != null }
    val hasData: Boolean get() = available.isNotEmpty()
}

/**
 * The value a card shows. [estimated]: no recent runs, so the VO2max is an estimate.
 * [fromModelWindow]: no per-day history yet, so this is the age model's window value.
 */
data class MetricValue(
    val value: Double?,
    val estimated: Boolean = false,
    val readings: Int = 0,
    val fromModelWindow: Boolean = false
)

/** Builds per-day chart series and card values from stored snapshots. Pure Kotlin. */
object MetricSeriesBuilder {

    private val SPARSE = setOf(MetricKeys.VO2MAX, MetricKeys.LEAN_MASS)
    private const val PERCENT = 100.0

    /** The last [days] days of the metric. Rolling metrics are computed over the full history first. */
    fun series(key: String, snapshots: List<HealthSnapshot>, days: Int): MetricSeries {
        val sorted = snapshots.sortedBy { it.date }
        val all: List<SeriesPoint> = when (key) {
            MetricKeys.SLEEP_DURATION -> daily(sorted) { it.sleepNightHours }
            MetricKeys.SLEEP_CONSISTENCY -> daily(sorted) { it.sriRolling14 }
            MetricKeys.STEPS -> daily(sorted) { it.stepsPerDay }
            MetricKeys.RESTING_HR -> daily(sorted) { it.sleepRhrBpm }
            MetricKeys.HR_ZONES_LOW -> rolling(sorted) { it.zonesLowMinDay }
            MetricKeys.HR_ZONES_HIGH -> rolling(sorted) { it.zonesHighMinDay }
            MetricKeys.STRENGTH -> rolling(sorted) { it.strengthMinDay }
            MetricKeys.VO2MAX -> daily(sorted) { it.vo2RunDay }
            MetricKeys.LEAN_MASS -> daily(sorted) { it.leanMassDay?.times(PERCENT) }
            else -> emptyList()
        }
        return MetricSeries(key, all.takeLast(days), key in SPARSE)
    }

    private fun daily(sorted: List<HealthSnapshot>, pick: (HealthSnapshot) -> Double?): List<SeriesPoint> =
        sorted.map { SeriesPoint(LocalDate.parse(it.date), pick(it)) }

    /** Rolling total of the last [Evidence.ROLLING_MINUTES_DAYS] days. Null when none of those days has data. */
    private fun rolling(sorted: List<HealthSnapshot>, pick: (HealthSnapshot) -> Double?): List<SeriesPoint> =
        sorted.indices.map { i ->
            val window = sorted.subList(maxOf(0, i - Evidence.ROLLING_MINUTES_DAYS + 1), i + 1)
            val values = window.mapNotNull(pick)
            SeriesPoint(LocalDate.parse(sorted[i].date), if (values.isEmpty()) null else values.sum())
        }

    /** What a card shows for [key], using the windows in Evidence (display only). */
    fun current(
        key: String,
        snapshots: List<HealthSnapshot>,
        chronologicalAge: Double
    ): MetricValue {
        val sorted = snapshots.sortedBy { it.date }
        fun last(days: Int) = series(key, sorted, days).available.mapNotNull { it.value }

        val fromHistory: MetricValue? = when (key) {
            MetricKeys.SLEEP_DURATION -> last(Evidence.DISPLAY_SLEEP_NIGHTS).takeIf { it.isNotEmpty() }
                ?.let { MetricValue(it.average(), readings = it.size) }
            MetricKeys.RESTING_HR -> last(Evidence.DISPLAY_RHR_NIGHTS).takeIf { it.isNotEmpty() }
                ?.let { MetricValue(median(it), readings = it.size) }
            MetricKeys.STEPS -> last(Evidence.DISPLAY_STEPS_DAYS).takeIf { it.isNotEmpty() }
                ?.let { MetricValue(it.average(), readings = it.size) }
            MetricKeys.SLEEP_CONSISTENCY, MetricKeys.HR_ZONES_LOW, MetricKeys.HR_ZONES_HIGH, MetricKeys.STRENGTH ->
                series(key, sorted, Evidence.TRENDS_MAX_DAYS).available.lastOrNull()?.value?.let { MetricValue(it, readings = 1) }
            MetricKeys.LEAN_MASS -> last(Evidence.DISPLAY_LEAN_DAYS).takeIf { it.isNotEmpty() }
                ?.let { MetricValue(median(it), readings = it.size) }
            MetricKeys.VO2MAX -> {
                val runs = last(Evidence.DISPLAY_VO2_DAYS)
                if (runs.size >= Evidence.VO2MAX_MIN_RUN_READINGS) MetricValue(median(runs), readings = runs.size) else null
            }
            else -> null
        }
        if (fromHistory != null) return fromHistory

        if (key == MetricKeys.VO2MAX) return estimatedVo2(sorted, chronologicalAge)

        val legacy: Double? = sorted.lastOrNull { legacyValue(key, it) != null }?.let { legacyValue(key, it) }
        return MetricValue(legacy, fromModelWindow = legacy != null)
    }

    /** No recent runs: estimate with the engine's Jurca model (same reduced-weight estimate the age model uses). */
    private fun estimatedVo2(sorted: List<HealthSnapshot>, age: Double): MetricValue {
        val rhr = current(MetricKeys.RESTING_HR, sorted, age).value
            ?: sorted.lastOrNull { it.restingHrBpm != null }?.restingHrBpm
        val low = current(MetricKeys.HR_ZONES_LOW, sorted, age).value ?: 0.0
        val high = current(MetricKeys.HR_ZONES_HIGH, sorted, age).value ?: 0.0
        val estimate = rhr?.let { jurcaVo2maxEstimate(restingHr = it, chronologicalAge = age, aerobicMinutesPerWeek = low + high) }
        return MetricValue(estimate, estimated = estimate != null)
    }

    private fun legacyValue(key: String, s: HealthSnapshot): Double? = when (key) {
        MetricKeys.SLEEP_DURATION -> s.sleepDurationHours
        MetricKeys.SLEEP_CONSISTENCY -> s.sleepRegularityIndex
        MetricKeys.STEPS -> s.stepsPerDay
        MetricKeys.HR_ZONES_LOW -> s.hrZonesLowMinPerWeek
        MetricKeys.HR_ZONES_HIGH -> s.hrZonesHighMinPerWeek
        MetricKeys.STRENGTH -> s.strengthMinPerWeek
        MetricKeys.RESTING_HR -> s.restingHrBpm
        MetricKeys.LEAN_MASS -> s.leanMassFraction?.times(PERCENT)
        else -> null
    }

    private fun median(values: List<Double>): Double {
        val s = values.sorted()
        val m = s.size / 2
        return if (s.size % 2 == 0) (s[m - 1] + s[m]) / 2.0 else s[m]
    }
}
