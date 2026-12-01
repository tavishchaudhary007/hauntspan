package com.watchage.engine

import com.watchage.Evidence
import com.watchage.data.db.HealthSnapshot
import java.util.Random
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Output of the age model. */
sealed class AgeResult {
    /**
     * Insufficient data — fewer than MIN_DATA_DAYS (21) snapshots or fewer than 4 metrics present.
     * Keeps backward-compatible primary constructor.
     */
    data class Insufficient(
        val daysAvailable: Int,
        val metricsCount: Int = 0,
        val message: String = "Calibrating: needs 21 days of data"
    ) : AgeResult()

    /** Computed result. */
    data class Computed(
        /** Biological weekly age in years = real age + clamped shift. */
        val weeklyAge: Double,
        /** 10th percentile of Monte Carlo range. */
        val rangeLow: Double,
        /** 90th percentile of Monte Carlo range. */
        val rangeHigh: Double,
        /** Pace of aging: projected age delta over 0.5 yr. 1.0 = normal steady aging. */
        val paceOfAging: Double,
        /** Per-metric delta years map, keyed by metric name (SPEC Sec 5 UI Breakdown). */
        val perMetricYears: Map<String, Double>,
        /** Human-readable notable events (extremes, night spikes, strong habits). */
        val notableEvents: List<String>,
        /** Whether >= 90 days of data are available. */
        val isFullyCalibrated: Boolean = false
    ) : AgeResult()
}

/** Window averages of the nine habits, in the units [AgeModel] uses. Null = no data. */
data class HabitAverages(
    val sleepDurationHours: Double? = null,
    val sleepRegularityIndex: Double? = null,
    val stepsPerDay: Double? = null,
    val zonesLowMinPerWeek: Double? = null,
    val zonesHighMinPerWeek: Double? = null,
    val strengthMinPerWeek: Double? = null,
    val vo2MaxMlKgMin: Double? = null,
    val restingHrBpm: Double? = null,
    val leanMassFraction: Double? = null
)

/** [AgeModel.pointEstimate]: equivalent age, the clamped shift, and years per metric key. */
data class PointEstimate(val equivalentAge: Double, val shiftYears: Double, val perMetricYears: Map<String, Double>)

/**
 * AgeModel — implements the evidence-based mortality risk hazard aggregation model.
 *
 * Rules (SPEC Sec 3, 7, 8):
 *   1. Nine metrics mapped to ln(HR).
 *   2. Group into 3 clusters: Fitness {VO2max, RHR, lean_mass},
 *      Activity {steps, zones low, zones high, strength}, Sleep {consistency, duration}.
 *   3. Within cluster: sort by |ln(HR)| descending; total = largest + 0.5 * rest.
 *   4. Total hazard: sum cluster totals.
 *   5. Age shift: years = Evidence.YEARS_PER_LN_HR * totalLnHr (WHOOP: risk ~10% per year).
 *   6. Clamp to ±10 years.
 *   7. Monte Carlo: 1,000 draws over study 95% CIs (log-normal) + VO2max input noise.
 *   8. Gate: require >= 21 days of data and >= 4 metrics present; "calibrating" before.
 *   9. Pace of aging: 30-day projection held for 6 months, clamped [-1.0x, 3.0x].
 */
object AgeModel {

    /**
     * The model's point estimate from window averages: ln(HR) per metric, cluster combination,
     * clamp to ±10 years. [compute] uses this for its equivalent age and per-metric years, so the two
     * can never disagree. Read-only; no new maths.
     */
    fun pointEstimate(a: HabitAverages, chronologicalAge: Double, isMale: Boolean = true): PointEstimate {
        val lnHrSleepDuration = sleepDurationLnHr(a.sleepDurationHours)
        val lnHrSleepConsistency = sleepConsistencyLnHr(a.sleepRegularityIndex)
        val lnHrSteps = stepsLnHr(a.stepsPerDay, chronologicalAge)
        val lnHrZonesLow = hrZonesLowLnHr(a.zonesLowMinPerWeek, chronologicalAge)
        val lnHrZonesHigh = hrZonesHighLnHr(a.zonesHighMinPerWeek, chronologicalAge)
        val lnHrStrength = strengthLnHr(a.strengthMinPerWeek)
        val lnHrVo2 = vo2MaxLnHr(a.vo2MaxMlKgMin, restingHr = a.restingHrBpm, chronologicalAge = chronologicalAge, isMale = isMale)
        val lnHrRestingHr = restingHrLnHr(a.restingHrBpm, isMale = isMale)
        val lnHrLeanMass = leanMassLnHr(a.leanMassFraction, isMale = isMale)

        val fitnessCluster = combineCluster(listOf(lnHrVo2, lnHrRestingHr, lnHrLeanMass))
        val activityCluster = combineCluster(listOf(lnHrSteps, lnHrZonesLow, lnHrZonesHigh, lnHrStrength))
        val sleepCluster = combineCluster(listOf(lnHrSleepConsistency, lnHrSleepDuration))

        val totalLnHr = fitnessCluster + activityCluster + sleepCluster
        val rawShift = Evidence.YEARS_PER_LN_HR * totalLnHr
        val clampedShift = rawShift.coerceIn(-Evidence.CLAMP_YEARS, Evidence.CLAMP_YEARS)

        val perMetricYears = mapOf(
            "sleep_duration" to Evidence.YEARS_PER_LN_HR * lnHrSleepDuration,
            "sleep_consistency" to Evidence.YEARS_PER_LN_HR * lnHrSleepConsistency,
            "steps" to Evidence.YEARS_PER_LN_HR * lnHrSteps,
            "hr_zones_low" to Evidence.YEARS_PER_LN_HR * lnHrZonesLow,
            "hr_zones_high" to Evidence.YEARS_PER_LN_HR * lnHrZonesHigh,
            "strength" to Evidence.YEARS_PER_LN_HR * lnHrStrength,
            "vo2max" to Evidence.YEARS_PER_LN_HR * lnHrVo2,
            "resting_hr" to Evidence.YEARS_PER_LN_HR * lnHrRestingHr,
            "lean_mass" to Evidence.YEARS_PER_LN_HR * lnHrLeanMass
        )
        return PointEstimate(chronologicalAge + clampedShift, clampedShift, perMetricYears)
    }

    /** The window averages [compute] feeds the model, for read-only tools (same rule: mean of non-null days). */
    fun windowAverages(snapshots: List<HealthSnapshot>): HabitAverages {
        val window = snapshots.takeLast(Evidence.TOTAL_HISTORY_DAYS)
        return HabitAverages(
            sleepDurationHours = window.mapNotNull { it.sleepDurationHours }.averageOrNull(),
            sleepRegularityIndex = window.mapNotNull { it.sleepRegularityIndex }.averageOrNull(),
            stepsPerDay = window.mapNotNull { it.stepsPerDay }.averageOrNull(),
            zonesLowMinPerWeek = window.mapNotNull { it.hrZonesLowMinPerWeek }.averageOrNull(),
            zonesHighMinPerWeek = window.mapNotNull { it.hrZonesHighMinPerWeek }.averageOrNull(),
            strengthMinPerWeek = window.mapNotNull { it.strengthMinPerWeek }.averageOrNull(),
            vo2MaxMlKgMin = window.mapNotNull { it.vo2MaxMlKgMin }.averageOrNull(),
            restingHrBpm = window.mapNotNull { it.restingHrBpm }.averageOrNull(),
            leanMassFraction = window.mapNotNull { it.leanMassFraction }.averageOrNull()
        )
    }

    fun compute(
        snapshots: List<HealthSnapshot>,
        chronologicalAge: Double,
        isMale: Boolean = true
    ): AgeResult {
        if (snapshots.size < Evidence.MIN_DATA_DAYS) {
            val metricsCount = countPresentMetrics(snapshots)
            return AgeResult.Insufficient(
                daysAvailable = snapshots.size,
                metricsCount = metricsCount,
                message = "Calibrating: needs ${Evidence.MIN_DATA_DAYS} days of data (${snapshots.size}/${Evidence.MIN_DATA_DAYS} recorded)"
            )
        }

        // Use up to TOTAL_HISTORY_DAYS (180 days)
        val window = snapshots.takeLast(Evidence.TOTAL_HISTORY_DAYS)

        // Compute averages across window
        val avgSleepDuration = window.mapNotNull { it.sleepDurationHours }.averageOrNull()
        val avgSRI = window.mapNotNull { it.sleepRegularityIndex }.averageOrNull()
        val avgSteps = window.mapNotNull { it.stepsPerDay }.averageOrNull()
        val avgZonesLow = window.mapNotNull { it.hrZonesLowMinPerWeek }.averageOrNull()
        val avgZonesHigh = window.mapNotNull { it.hrZonesHighMinPerWeek }.averageOrNull()
        val avgStrength = window.mapNotNull { it.strengthMinPerWeek }.averageOrNull()
        val avgVo2 = window.mapNotNull { it.vo2MaxMlKgMin }.averageOrNull()
        val avgRestingHr = window.mapNotNull { it.restingHrBpm }.averageOrNull()
        val avgLeanMass = window.mapNotNull { it.leanMassFraction }.averageOrNull()

        // Check 4-metric presence gate (SPEC Sec 3.6, 8.3)
        val presentMetricsList = listOfNotNull(
            avgSleepDuration, avgSRI, avgSteps, avgZonesLow, avgZonesHigh,
            avgStrength, avgVo2 ?: avgRestingHr, avgRestingHr, avgLeanMass
        )
        if (presentMetricsList.size < Evidence.MIN_METRICS_PRESENT) {
            return AgeResult.Insufficient(
                daysAvailable = snapshots.size,
                metricsCount = presentMetricsList.size,
                message = "Calibrating: at least ${Evidence.MIN_METRICS_PRESENT} metrics required (${presentMetricsList.size} detected)"
            )
        }

        // ln(HR) per metric, clusters, clamp and per-metric years (SPEC Sec 3.2, 7.4), in one helper
        // so the Ghost Doctor's tools (spec ghost-doctor-tools) run exactly the same steps.
        val point = pointEstimate(
            HabitAverages(
                sleepDurationHours = avgSleepDuration, sleepRegularityIndex = avgSRI, stepsPerDay = avgSteps,
                zonesLowMinPerWeek = avgZonesLow, zonesHighMinPerWeek = avgZonesHigh, strengthMinPerWeek = avgStrength,
                vo2MaxMlKgMin = avgVo2, restingHrBpm = avgRestingHr, leanMassFraction = avgLeanMass
            ),
            chronologicalAge, isMale
        )
        val clampedShift = point.shiftYears
        val weeklyAge = point.equivalentAge
        val perMetricYears = point.perMetricYears

        // Monte Carlo 1,000 draws over study 95% CIs + VO2 noise (SPEC Sec 3.5, 8.3)
        val (rangeLow, rangeHigh) = monteCarloRange(
            chronologicalAge = chronologicalAge,
            isMale = isMale,
            avgSleepDuration = avgSleepDuration,
            avgSRI = avgSRI,
            avgSteps = avgSteps,
            avgZonesLow = avgZonesLow,
            avgZonesHigh = avgZonesHigh,
            avgStrength = avgStrength,
            avgVo2 = avgVo2,
            avgRestingHr = avgRestingHr,
            avgLeanMass = avgLeanMass
        )

        // Pace of aging (SPEC Sec 7.5: 30-day projection held for 6 months)
        val paceOfAging = computePaceOfAging(window, chronologicalAge, isMale, currentShift = clampedShift)

        // Notable events (SPEC Sec 8.4)
        val notable = buildNotableEvents(window, perMetricYears)

        val isFullyCalibrated = snapshots.size >= Evidence.FULL_CALIBRATION_DAYS

        return AgeResult.Computed(
            weeklyAge = weeklyAge,
            rangeLow = rangeLow,
            rangeHigh = rangeHigh,
            paceOfAging = paceOfAging,
            perMetricYears = perMetricYears,
            notableEvents = notable,
            isFullyCalibrated = isFullyCalibrated
        )
    }

    /**
     * Combines metrics within a single cluster:
     * Sort by |ln(HR)| descending: total = largest + 0.5 * sum(rest).
     * [SPEC Sec 3.2, 7.4]
     */
    fun combineCluster(lnHrs: List<Double>): Double {
        val nonZero = lnHrs.filter { it != 0.0 }
        if (nonZero.isEmpty()) return 0.0
        val sorted = nonZero.sortedByDescending { abs(it) }
        val largest = sorted.first()
        val rest = sorted.drop(1)
        return largest + Evidence.CLUSTER_SECONDARY_WEIGHT * rest.sum()
    }

    /**
     * 1,000 draws sampling each study coefficient from log-normal 95% CI
     * plus VO2max input noise (SD = 5.0 ml/kg/min).
     * [SPEC Sec 3.5, 8.3]
     */
    private fun monteCarloRange(
        chronologicalAge: Double,
        isMale: Boolean,
        avgSleepDuration: Double?,
        avgSRI: Double?,
        avgSteps: Double?,
        avgZonesLow: Double?,
        avgZonesHigh: Double?,
        avgStrength: Double?,
        avgVo2: Double?,
        avgRestingHr: Double?,
        avgLeanMass: Double?,
        rng: Random = Random(42)
    ): Pair<Double, Double> {
        // Compute standard errors from 95% CIs: SE = (ln(upper) - ln(lower)) / (2 * 1.96)
        val seVo2 = (ln(Evidence.VO2MAX_RR_CI_HIGH) - ln(Evidence.VO2MAX_RR_CI_LOW)) / (2.0 * Evidence.CI_95_Z)
        val seRhr = (ln(Evidence.RHR_RR_CI_HIGH) - ln(Evidence.RHR_RR_CI_LOW)) / (2.0 * Evidence.CI_95_Z)
        val seSteps = (ln(Evidence.STEPS_RR_CI_HIGH) - ln(Evidence.STEPS_RR_CI_LOW)) / (2.0 * Evidence.CI_95_Z)
        val seStrength = (ln(Evidence.STRENGTH_RR_CI_HIGH) - ln(Evidence.STRENGTH_RR_CI_LOW)) / (2.0 * Evidence.CI_95_Z)
        val seSri = (ln(Evidence.SRI_RR_CI_HIGH) - ln(Evidence.SRI_RR_CI_LOW)) / (2.0 * Evidence.CI_95_Z)
        val seSleep = (ln(Evidence.SLEEP_SHORT_CI_HIGH) - ln(Evidence.SLEEP_SHORT_CI_LOW)) / (2.0 * Evidence.CI_95_Z)
        val seLean = (ln(Evidence.LEAN_MASS_CI_HIGH) - ln(Evidence.LEAN_MASS_CI_LOW)) / (2.0 * Evidence.CI_95_Z)

        val samples = DoubleArray(Evidence.MONTE_CARLO_SAMPLES) {
            val zVo2 = rng.nextGaussian()
            val zRhr = rng.nextGaussian()
            val zSteps = rng.nextGaussian()
            val zStrength = rng.nextGaussian()
            val zSri = rng.nextGaussian()
            val zSleep = rng.nextGaussian()
            val zLean = rng.nextGaussian()
            val zVo2Noise = rng.nextGaussian()

            // Sampled RR values
            val sampledRrVo2 = exp(ln(Evidence.VO2MAX_RR_PER_MET) + zVo2 * seVo2)
            val sampledRrRhr = exp(ln(Evidence.RHR_RR_PER_10BPM) + zRhr * seRhr)
            val sampledRrSteps = exp(ln(Evidence.STEPS_RR_PER_1000) + zSteps * seSteps)
            val sampledRrStrength = exp(ln(Evidence.STRENGTH_RR_BENEFIT) + zStrength * seStrength)
            val sampledRrSri = exp(ln(Evidence.SRI_RR_PER_SD) + zSri * seSri)
            val sampledRrSleep = exp(ln(Evidence.SLEEP_SHORT_RR) + zSleep * seSleep)
            val sampledRrLean = exp(ln(Evidence.LEAN_MASS_RR_PER_10PCT_FAT) + zLean * seLean)

            // 1. Sleep duration
            val drawSleepDur = if (avgSleepDuration != null && avgSleepDuration >= Evidence.SLEEP_DURATION_MIN_HOURS) {
                if (avgSleepDuration < Evidence.SLEEP_DURATION_TARGET_LOW) {
                    val range = Evidence.SLEEP_DURATION_TARGET_LOW - Evidence.SLEEP_DURATION_SHORT_CAP
                    val deficit = (Evidence.SLEEP_DURATION_TARGET_LOW - avgSleepDuration).coerceIn(0.0, range)
                    (deficit / range) * ln(sampledRrSleep)
                } else {
                    ln(Evidence.SLEEP_OPTIMAL_RR)
                }
            } else 0.0

            // 2. SRI
            val drawSri = if (avgSRI != null) {
                val safeSri = avgSRI.coerceIn(Evidence.SRI_MIN, Evidence.SRI_PERFECT)
                val sdDelta = ((safeSri - Evidence.SRI_TARGET) / Evidence.SRI_SD).coerceIn(-Evidence.SRI_CAP_SD, Evidence.SRI_CAP_SD)
                ln(sampledRrSri) * sdDelta
            } else 0.0

            // 3. Steps
            val drawSteps = if (avgSteps != null && avgSteps > 0.0) {
                val targetSteps = if (chronologicalAge >= Evidence.AGE_THRESHOLD_OLDER) Evidence.STEPS_TARGET_OLDER else Evidence.STEPS_TARGET_YOUNG
                val effectiveSteps = min(avgSteps, Evidence.STEPS_PLATEAU)
                val ageMult = if (chronologicalAge >= Evidence.AGE_THRESHOLD_OLDER) Evidence.STEPS_OLDER_MULTIPLIER else 1.0
                ln(sampledRrSteps) * ((effectiveSteps - targetSteps) / Evidence.STEPS_DIVISOR) * ageMult
            } else 0.0

            // 4. Zones Low
            val drawZonesLow = hrZonesLowLnHr(avgZonesLow, chronologicalAge)

            // 5. Zones High
            val drawZonesHigh = hrZonesHighLnHr(avgZonesHigh, chronologicalAge)

            // 6. Strength
            val drawStrength = if (avgStrength != null && avgStrength > 0.0) {
                if (avgStrength >= Evidence.STRENGTH_TARGET_MIN_WEEK) {
                    ln(sampledRrStrength)
                } else {
                    (avgStrength / Evidence.STRENGTH_TARGET_MIN_WEEK) * ln(sampledRrStrength)
                }
            } else 0.0

            // 7. VO2max with noise (SD = 5.0 ml/kg/min)
            val targetVo2 = targetVo2Max(chronologicalAge, isMale)
            val drawVo2 = when {
                avgVo2 != null && avgVo2 > 0.0 -> {
                    val noisyVo2 = max(0.0, avgVo2 + zVo2Noise * Evidence.VO2MAX_NOISE_SD)
                    val metDelta = ((noisyVo2 - targetVo2) / Evidence.ML_PER_MET).coerceIn(-Evidence.VO2MAX_CAP_METS, Evidence.VO2MAX_CAP_METS)
                    ln(sampledRrVo2) * metDelta
                }
                avgRestingHr != null && avgRestingHr in Evidence.RHR_MIN_PLAUSIBLE_BPM..Evidence.RHR_MAX_PLAUSIBLE_BPM -> {
                    val est = jurcaVo2maxEstimate(restingHr = avgRestingHr, chronologicalAge = chronologicalAge, isMale = isMale)
                    val noisyEst = max(0.0, est + zVo2Noise * Evidence.JURCA_VO2MAX_NOISE_SD)
                    val metDelta = ((noisyEst - targetVo2) / Evidence.ML_PER_MET).coerceIn(-Evidence.VO2MAX_CAP_METS, Evidence.VO2MAX_CAP_METS)
                    ln(sampledRrVo2) * metDelta * Evidence.JURCA_ESTIMATED_VO2MAX_WEIGHT
                }
                else -> 0.0
            }

            // 8. RHR
            val targetRhr = if (isMale) Evidence.RHR_TARGET_MALE_BPM else Evidence.RHR_TARGET_FEMALE_BPM
            val drawRhr = if (avgRestingHr != null && avgRestingHr in Evidence.RHR_MIN_PLAUSIBLE_BPM..Evidence.RHR_MAX_PLAUSIBLE_BPM) {
                ln(sampledRrRhr) * ((avgRestingHr - targetRhr) / Evidence.RHR_DIVISOR_BPM)
            } else 0.0

            // 9. Lean mass
            val drawLean = if (avgLeanMass != null && avgLeanMass > 0.0) {
                val leanPct = if (avgLeanMass <= 1.0) avgLeanMass * 100.0 else avgLeanMass
                val targetPct = if (isMale) Evidence.LEAN_MASS_TARGET_MALE_PCT else Evidence.LEAN_MASS_TARGET_FEMALE_PCT
                if (leanPct < targetPct) {
                    val deficit = (targetPct - leanPct).coerceAtMost(Evidence.LEAN_MASS_MAX_DEFICIT_PCT)
                    ln(sampledRrLean) * (deficit / Evidence.LEAN_MASS_DIVISOR_PCT)
                } else {
                    val bonus = (leanPct - targetPct).coerceAtMost(Evidence.LEAN_MASS_MAX_BONUS_PCT)
                    -ln(sampledRrLean) * (bonus / Evidence.LEAN_MASS_DIVISOR_PCT)
                }
            } else 0.0

            // Cluster & sum
            val fitClust = combineCluster(listOf(drawVo2, drawRhr, drawLean))
            val actClust = combineCluster(listOf(drawSteps, drawZonesLow, drawZonesHigh, drawStrength))
            val slpClust = combineCluster(listOf(drawSri, drawSleepDur))

            val totLnHr = fitClust + actClust + slpClust
            val sampleShift = (Evidence.YEARS_PER_LN_HR * totLnHr).coerceIn(-Evidence.CLAMP_YEARS, Evidence.CLAMP_YEARS)
            chronologicalAge + sampleShift
        }

        samples.sort()
        val lowIdx = (Evidence.MONTE_CARLO_SAMPLES * Evidence.MONTE_CARLO_PERCENTILE_LOW).toInt()
        val highIdx = (Evidence.MONTE_CARLO_SAMPLES * Evidence.MONTE_CARLO_PERCENTILE_HIGH).toInt()
        return Pair(samples[lowIdx], samples[highIdx])
    }

    /**
     * Pace of aging: projected age = model run on last-30-day averages, held for 6 months.
     * pace = (projected - current) / 0.5 yr. Scale clamp -1.0x to 3.0x. 1.0 = steady.
     * [SPEC Sec 7.5]
     */
    private fun computePaceOfAging(
        window: List<HealthSnapshot>,
        chronologicalAge: Double,
        isMale: Boolean,
        currentShift: Double
    ): Double {
        if (window.size < 2) return Evidence.PACE_STEADY

        val recentDaysCount = min(window.size, Evidence.PACE_RECENT_DAYS)
        val recentWindow = window.takeLast(recentDaysCount)

        val recentSleepDuration = recentWindow.mapNotNull { it.sleepDurationHours }.averageOrNull()
        val recentSRI = recentWindow.mapNotNull { it.sleepRegularityIndex }.averageOrNull()
        val recentSteps = recentWindow.mapNotNull { it.stepsPerDay }.averageOrNull()
        val recentZonesLow = recentWindow.mapNotNull { it.hrZonesLowMinPerWeek }.averageOrNull()
        val recentZonesHigh = recentWindow.mapNotNull { it.hrZonesHighMinPerWeek }.averageOrNull()
        val recentStrength = recentWindow.mapNotNull { it.strengthMinPerWeek }.averageOrNull()
        val recentVo2 = recentWindow.mapNotNull { it.vo2MaxMlKgMin }.averageOrNull()
        val recentRestingHr = recentWindow.mapNotNull { it.restingHrBpm }.averageOrNull()
        val recentLeanMass = recentWindow.mapNotNull { it.leanMassFraction }.averageOrNull()

        val lnHrSleepDuration = sleepDurationLnHr(recentSleepDuration)
        val lnHrSleepConsistency = sleepConsistencyLnHr(recentSRI)
        val lnHrSteps = stepsLnHr(recentSteps, chronologicalAge)
        val lnHrZonesLow = hrZonesLowLnHr(recentZonesLow, chronologicalAge)
        val lnHrZonesHigh = hrZonesHighLnHr(recentZonesHigh, chronologicalAge)
        val lnHrStrength = strengthLnHr(recentStrength)
        val lnHrVo2 = vo2MaxLnHr(recentVo2, restingHr = recentRestingHr, chronologicalAge = chronologicalAge, isMale = isMale)
        val lnHrRestingHr = restingHrLnHr(recentRestingHr, isMale = isMale)
        val lnHrLeanMass = leanMassLnHr(recentLeanMass, isMale = isMale)

        val fitClust = combineCluster(listOf(lnHrVo2, lnHrRestingHr, lnHrLeanMass))
        val actClust = combineCluster(listOf(lnHrSteps, lnHrZonesLow, lnHrZonesHigh, lnHrStrength))
        val slpClust = combineCluster(listOf(lnHrSleepConsistency, lnHrSleepDuration))

        val recentTotalLnHr = fitClust + actClust + slpClust
        val recentShift = (Evidence.YEARS_PER_LN_HR * recentTotalLnHr).coerceIn(-Evidence.CLAMP_YEARS, Evidence.CLAMP_YEARS)

        // Projected in 6 months (0.5 yr): chronological age + 0.5 + recentShift
        // Pace = (projected - current) / 0.5 = (0.5 + recentShift - currentShift) / 0.5
        val pace = Evidence.PACE_STEADY + (recentShift - currentShift) / Evidence.PACE_HORIZON_YEARS
        return pace.coerceIn(Evidence.PACE_MIN, Evidence.PACE_MAX)
    }

    private fun buildNotableEvents(
        window: List<HealthSnapshot>,
        deltas: Map<String, Double>
    ): List<String> {
        val events = mutableListOf<String>()

        // Specific wearable health signals
        val avgRhr = window.mapNotNull { it.restingHrBpm }.averageOrNull()
        if (avgRhr != null && avgRhr > 70.0) {
            events.add("Elevated resting HR (avg %.0f bpm)".format(avgRhr))
        }

        val avgSri = window.mapNotNull { it.sleepRegularityIndex }.averageOrNull()
        if (avgSri != null && avgSri < 65.0) {
            events.add("Irregular sleep schedule (SRI %.0f)".format(avgSri))
        }

        // Night heart-rate signals: spike hours and "rested high" nights (last 7 nights)
        events.addAll(NightSignals.analyze(window).events)

        // Top 3 metric contributions
        deltas.entries.sortedByDescending { abs(it.value) }.take(3).forEach { (key, delta) ->
            if (abs(delta) >= 0.1) {
                val dir = if (delta > 0) "adding" else "saving"
                val readableName = key.replace('_', ' ')
                events.add("$readableName is $dir %.1f years".format(abs(delta)))
            }
        }

        if (events.isEmpty()) {
            events.add("All biometrics aligned with health targets")
        }

        return events
    }

    private fun countPresentMetrics(snapshots: List<HealthSnapshot>): Int {
        val hasSleepDur = snapshots.any { it.sleepDurationHours != null }
        val hasSri = snapshots.any { it.sleepRegularityIndex != null }
        val hasSteps = snapshots.any { it.stepsPerDay != null }
        val hasZonesLow = snapshots.any { it.hrZonesLowMinPerWeek != null }
        val hasZonesHigh = snapshots.any { it.hrZonesHighMinPerWeek != null }
        val hasStrength = snapshots.any { it.strengthMinPerWeek != null }
        val hasVo2OrRhr = snapshots.any { it.vo2MaxMlKgMin != null || it.restingHrBpm != null }
        val hasRhr = snapshots.any { it.restingHrBpm != null }
        val hasLean = snapshots.any { it.leanMassFraction != null }

        return listOf(hasSleepDur, hasSri, hasSteps, hasZonesLow, hasZonesHigh, hasStrength, hasVo2OrRhr, hasRhr, hasLean).count { it }
    }

    private fun List<Double>.averageOrNull(): Double? = if (isEmpty()) null else average()
}
