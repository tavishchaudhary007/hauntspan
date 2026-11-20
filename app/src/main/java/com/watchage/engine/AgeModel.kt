package com.watchage.engine

import com.watchage.Evidence
import com.watchage.data.db.HealthSnapshot
import kotlin.math.abs
import kotlin.random.Random

/** Output of the age model. */
sealed class AgeResult {
    /** Insufficient data — fewer than MIN_DATA_DAYS snapshots. */
    data class Insufficient(val daysAvailable: Int) : AgeResult()

    /** Computed result. */
    data class Computed(
        /** Biological weekly age in years. */
        val weeklyAge: Double,
        /** 10th percentile of Monte Carlo range. */
        val rangeLow: Double,
        /** 90th percentile of Monte Carlo range. */
        val rangeHigh: Double,
        /** Pace of aging: Δweekly_age / Δtime, in years/year. 1.0 = normal. */
        val paceOfAging: Double,
        /** Per-metric delta years map, keyed by metric name. */
        val perMetricYears: Map<String, Double>,
        /** Human-readable notable events (extremes). */
        val notableEvents: List<String>
    ) : AgeResult()
}

object AgeModel {

    /**
     * Compute the biological age result from [snapshots].
     * Uses the last [Evidence.MIN_DATA_DAYS] entries (or fewer → Insufficient).
     *
     * @param chronologicalAge chronological age in years (from user profile).
     */
    fun compute(snapshots: List<HealthSnapshot>, chronologicalAge: Double): AgeResult {
        if (snapshots.size < Evidence.MIN_DATA_DAYS) {
            return AgeResult.Insufficient(snapshots.size)
        }

        val window = snapshots.takeLast(Evidence.MIN_DATA_DAYS)

        // Average each metric over the window
        val avgSleepDuration = window.mapNotNull { it.sleepDurationHours }.averageOrNull()
        val avgSRI = window.mapNotNull { it.sleepRegularityIndex }.averageOrNull()
        val avgSteps = window.mapNotNull { it.stepsPerDay }.averageOrNull()
        val avgZonesLow = window.mapNotNull { it.hrZonesLowMinPerWeek }.averageOrNull()
        val avgZonesHigh = window.mapNotNull { it.hrZonesHighMinPerWeek }.averageOrNull()
        val avgStrength = window.mapNotNull { it.strengthMinPerWeek }.averageOrNull()
        val avgVo2 = window.mapNotNull { it.vo2MaxMlKgMin }.averageOrNull()
        val avgRestingHr = window.mapNotNull { it.restingHrBpm }.averageOrNull()
        val avgLeanMass = window.mapNotNull { it.leanMassFraction }.averageOrNull()

        // Per-metric deltas
        val deltas = mapOf(
            "sleep_duration" to sleepDurationDelta(avgSleepDuration),
            "sleep_consistency" to sleepConsistencyDelta(avgSRI),
            "steps" to stepsDelta(avgSteps),
            "hr_zones_low" to hrZonesLowDelta(avgZonesLow),
            "hr_zones_high" to hrZonesHighDelta(avgZonesHigh),
            "strength" to strengthDelta(avgStrength),
            "vo2max" to vo2MaxDelta(avgVo2, avgRestingHr),
            "resting_hr" to restingHrDelta(avgRestingHr),
            "lean_mass" to leanMassDelta(avgLeanMass)
        )

        val weights = mapOf(
            "sleep_duration" to Evidence.WEIGHT_SLEEP_DURATION,
            "sleep_consistency" to Evidence.WEIGHT_SLEEP_CONSISTENCY,
            "steps" to Evidence.WEIGHT_STEPS,
            "hr_zones_low" to Evidence.WEIGHT_HR_ZONES_LOW,
            "hr_zones_high" to Evidence.WEIGHT_HR_ZONES_HIGH,
            "strength" to Evidence.WEIGHT_STRENGTH,
            "vo2max" to Evidence.WEIGHT_VO2MAX,
            "resting_hr" to Evidence.WEIGHT_RESTING_HR,
            "lean_mass" to Evidence.WEIGHT_LEAN_MASS
        )

        // Cluster overlap rule: dampen when ≥ CLUSTER_MIN_SIZE metrics in same direction
        val positiveCount = deltas.values.count { it > 0 }
        val negativeCount = deltas.values.count { it < 0 }
        val clusterDampen = when {
            positiveCount >= Evidence.CLUSTER_MIN_SIZE -> 1.0 - Evidence.CLUSTER_OVERLAP_DAMPEN
            negativeCount >= Evidence.CLUSTER_MIN_SIZE -> 1.0 - Evidence.CLUSTER_OVERLAP_DAMPEN
            else -> 1.0
        }

        // Weighted sum
        val rawDelta = deltas.entries.sumOf { (key, delta) ->
            (weights[key] ?: 0.0) * delta
        } * clusterDampen

        // ±10-year clamp
        val clampedDelta = rawDelta.coerceIn(-Evidence.CLAMP_YEARS, Evidence.CLAMP_YEARS)
        val weeklyAge = chronologicalAge + clampedDelta

        // Monte Carlo range
        val (rangeLow, rangeHigh) = monteCarloRange(
            chronologicalAge, deltas, weights, clusterDampen
        )

        // Pace of aging (compare first and last half of window)
        val paceOfAging = computePaceOfAging(window, chronologicalAge)

        // Notable events
        val notable = buildNotableEvents(deltas)

        return AgeResult.Computed(
            weeklyAge = weeklyAge,
            rangeLow = rangeLow,
            rangeHigh = rangeHigh,
            paceOfAging = paceOfAging,
            perMetricYears = deltas,
            notableEvents = notable
        )
    }

    private fun monteCarloRange(
        chronologicalAge: Double,
        deltas: Map<String, Double>,
        weights: Map<String, Double>,
        clusterDampen: Double,
        rng: Random = Random.Default
    ): Pair<Double, Double> {
        val samples = DoubleArray(Evidence.MONTE_CARLO_SAMPLES) {
            val noisyDelta = deltas.entries.sumOf { (key, delta) ->
                val noise = 1.0 + rng.nextDouble(-Evidence.MONTE_CARLO_NOISE_FRACTION, Evidence.MONTE_CARLO_NOISE_FRACTION)
                (weights[key] ?: 0.0) * delta * noise
            } * clusterDampen
            chronologicalAge + noisyDelta.coerceIn(-Evidence.CLAMP_YEARS, Evidence.CLAMP_YEARS)
        }
        samples.sort()
        val low = samples[(Evidence.MONTE_CARLO_SAMPLES * Evidence.MONTE_CARLO_PERCENTILE_LOW).toInt()]
        val high = samples[(Evidence.MONTE_CARLO_SAMPLES * Evidence.MONTE_CARLO_PERCENTILE_HIGH).toInt()]
        return low to high  // guaranteed low ≤ high because array is sorted
    }

    private fun computePaceOfAging(window: List<HealthSnapshot>, chronologicalAge: Double): Double {
        // Simplified: compare avg delta of first half vs second half of window
        if (window.size < 2) return 1.0
        val half = window.size / 2
        val first = window.take(half)
        val second = window.drop(half)

        fun avgDelta(group: List<HealthSnapshot>): Double {
            val d = mapOf(
                "sleep_duration" to sleepDurationDelta(group.mapNotNull { it.sleepDurationHours }.averageOrNull()),
                "sleep_consistency" to sleepConsistencyDelta(group.mapNotNull { it.sleepRegularityIndex }.averageOrNull()),
                "steps" to stepsDelta(group.mapNotNull { it.stepsPerDay }.averageOrNull()),
                "hr_zones_low" to hrZonesLowDelta(group.mapNotNull { it.hrZonesLowMinPerWeek }.averageOrNull()),
                "hr_zones_high" to hrZonesHighDelta(group.mapNotNull { it.hrZonesHighMinPerWeek }.averageOrNull()),
                "strength" to strengthDelta(group.mapNotNull { it.strengthMinPerWeek }.averageOrNull()),
                "vo2max" to vo2MaxDelta(group.mapNotNull { it.vo2MaxMlKgMin }.averageOrNull(), group.mapNotNull { it.restingHrBpm }.averageOrNull()),
                "resting_hr" to restingHrDelta(group.mapNotNull { it.restingHrBpm }.averageOrNull()),
                "lean_mass" to leanMassDelta(group.mapNotNull { it.leanMassFraction }.averageOrNull())
            )
            return d.values.sumOf { it } / d.size.toDouble()
        }

        val firstDelta = avgDelta(first)
        val secondDelta = avgDelta(second)
        // Pace: how much faster/slower aging in second half vs first half, normalised to 1.0
        return if (abs(firstDelta) < 0.001) 1.0
        else (1.0 + secondDelta / (chronologicalAge + 0.001))
    }

    private fun buildNotableEvents(deltas: Map<String, Double>): List<String> {
        val events = mutableListOf<String>()
        deltas.entries.sortedByDescending { abs(it.value) }.take(3).forEach { (key, delta) ->
            val dir = if (delta > 0) "adding" else "saving"
            val years = "%.1f".format(abs(delta))
            events.add("$key is $dir $years years")
        }
        return events
    }

    private fun List<Double>.averageOrNull(): Double? = if (isEmpty()) null else average()
}
