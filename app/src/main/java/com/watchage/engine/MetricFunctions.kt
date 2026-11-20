package com.watchage.engine

import com.watchage.Evidence
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * MetricFunctions.kt — nine pure top-level metric functions.
 *
 * Rules:
 *   • No Android imports.
 *   • Single source of truth: every coefficient, target, and risk curve anchor is in Evidence.kt.
 *   • Each metric computes ln(HR) relative to health targets (SPEC Sec 7.1, 8.1).
 *   • delta_years = Evidence.YEARS_PER_LN_HR * ln(HR) (SPEC Sec 7.3).
 *   • Missing metrics return 0.0 (SPEC Sec 8.2).
 */

// ── 1. Sleep Duration ─────────────────────────────────────────────────────────

/**
 * Computes ln(HR) for sleep duration.
 * Per SPEC Sec 7.1 & 8.1 (Cappuccio 2010):
 *   Target: 7–9 h (shift = 0).
 *   < 7 h adds risk (up to RR 1.12 at <= 5 h).
 *   7–9 h small reduction (optimal).
 *   > 9 h no penalty (don't penalize long sleep).
 */
fun sleepDurationLnHr(avgHoursPerNight: Double?): Double {
    if (avgHoursPerNight == null || avgHoursPerNight < Evidence.SLEEP_DURATION_MIN_HOURS) {
        return 0.0
    }
    return when {
        avgHoursPerNight < Evidence.SLEEP_DURATION_TARGET_LOW -> {
            val range = Evidence.SLEEP_DURATION_TARGET_LOW - Evidence.SLEEP_DURATION_SHORT_CAP
            val deficit = (Evidence.SLEEP_DURATION_TARGET_LOW - avgHoursPerNight).coerceIn(0.0, range)
            val ratio = deficit / range
            ratio * ln(Evidence.SLEEP_SHORT_RR)
        }
        avgHoursPerNight <= Evidence.SLEEP_DURATION_TARGET_HIGH -> {
            ln(Evidence.SLEEP_OPTIMAL_RR)
        }
        else -> {
            // > 9h: no penalty per SPEC Sec 7.1
            ln(Evidence.SLEEP_OPTIMAL_RR)
        }
    }
}

fun sleepDurationDelta(avgHoursPerNight: Double?): Double =
    Evidence.YEARS_PER_LN_HR * sleepDurationLnHr(avgHoursPerNight)

// ── 2. Sleep Regularity Index (SRI) ───────────────────────────────────────────

/**
 * Computes ln(HR) for Sleep Regularity Index.
 * Per SPEC Sec 8.1 & 2.6 (Windred 2024 SLEEP, Phillips 2017):
 *   Target SRI: 70.0.
 *   +1 SD (10.7 points) -> HR 0.813.
 *   ln(HR) = ln(0.813) * (SRI - 70) / 10.7, clamped to ±2 SD.
 */
fun sleepConsistencyLnHr(sri: Double?): Double {
    if (sri == null) return 0.0
    val safeSri = sri.coerceIn(Evidence.SRI_MIN, Evidence.SRI_PERFECT)
    val sdDelta = ((safeSri - Evidence.SRI_TARGET) / Evidence.SRI_SD)
        .coerceIn(-Evidence.SRI_CAP_SD, Evidence.SRI_CAP_SD)
    return ln(Evidence.SRI_RR_PER_SD) * sdDelta
}

fun sleepConsistencyDelta(sri: Double?): Double =
    Evidence.YEARS_PER_LN_HR * sleepConsistencyLnHr(sri)

// ── 3. Daily Steps ────────────────────────────────────────────────────────────

/**
 * Computes ln(HR) for daily steps.
 * Per SPEC Sec 2.3, 7.1, 7.6, 8.1 (Paluch 2022, del Pozo Cruz 2022):
 *   Target: 8,000 steps/day (<60) or 5,600 (60+).
 *   ln(HR) = ln(0.915) * (min(steps, 10000) - target) / 1000.
 *   Adults 60+ have stronger effect multiplier.
 */
fun stepsLnHr(avgStepsPerDay: Double?, chronologicalAge: Double = 30.0): Double {
    if (avgStepsPerDay == null || avgStepsPerDay <= 0.0) return 0.0
    val targetSteps = if (chronologicalAge >= Evidence.AGE_THRESHOLD_OLDER) {
        Evidence.STEPS_TARGET_OLDER
    } else {
        Evidence.STEPS_TARGET_YOUNG
    }
    val effectiveSteps = min(avgStepsPerDay, Evidence.STEPS_PLATEAU)
    val ageMultiplier = if (chronologicalAge >= Evidence.AGE_THRESHOLD_OLDER) {
        Evidence.STEPS_OLDER_MULTIPLIER
    } else {
        1.0
    }
    val stepDeltaThousands = (effectiveSteps - targetSteps) / Evidence.STEPS_DIVISOR
    return ln(Evidence.STEPS_RR_PER_1000) * stepDeltaThousands * ageMultiplier
}

fun stepsDelta(avgStepsPerDay: Double?, chronologicalAge: Double = 30.0): Double =
    Evidence.YEARS_PER_LN_HR * stepsLnHr(avgStepsPerDay, chronologicalAge)

// ── 4. HR Zones 1–3 (Moderate Aerobic) ────────────────────────────────────────

/**
 * Computes Lee 2022 moderate dose-response raw HR.
 * 0m -> 1.00; 150m -> 0.80; 300m -> 0.74; >=600m -> 0.74.
 */
private fun leeModerateRawHr(minutes: Double): Double {
    val m = minutes.coerceIn(0.0, Evidence.LEE_MOD_MAX_MINUTES)
    return when {
        m <= Evidence.LEE_MOD_M1 -> {
            1.0 + (m / Evidence.LEE_MOD_M1) * (Evidence.LEE_MOD_HR1 - 1.0)
        }
        m <= Evidence.LEE_MOD_M2 -> {
            val progress = (m - Evidence.LEE_MOD_M1) / (Evidence.LEE_MOD_M2 - Evidence.LEE_MOD_M1)
            Evidence.LEE_MOD_HR1 + progress * (Evidence.LEE_MOD_HR2 - Evidence.LEE_MOD_HR1)
        }
        else -> Evidence.LEE_MOD_HR2
    }
}

/**
 * Computes ln(HR) for HR zones 1–3.
 * Per SPEC Sec 2.4, 7.1, 7.2 (Lee 2022 Circulation):
 *   Target: >=100 min/wk young (<60), >=75 min/wk older (60+).
 *   ln(HR) = ln(rawHR(minutes)) - ln(rawHR(target)).
 */
fun hrZonesLowLnHr(minutesPerWeek: Double?, chronologicalAge: Double = 30.0): Double {
    if (minutesPerWeek == null || minutesPerWeek < 0.0) return 0.0
    val target = if (chronologicalAge >= Evidence.AGE_THRESHOLD_OLDER) {
        Evidence.ZONES_LOW_TARGET_MIN_WEEK_OLDER
    } else {
        Evidence.ZONES_LOW_TARGET_MIN_WEEK
    }
    val targetHr = leeModerateRawHr(target)
    val actualHr = leeModerateRawHr(minutesPerWeek)
    return ln(actualHr) - ln(targetHr)
}

fun hrZonesLowDelta(minutesPerWeek: Double?, chronologicalAge: Double = 30.0): Double =
    Evidence.YEARS_PER_LN_HR * hrZonesLowLnHr(minutesPerWeek, chronologicalAge)

// ── 5. HR Zones 4–5 (Vigorous Aerobic) ────────────────────────────────────────

/**
 * Computes Lee 2022 vigorous dose-response raw HR.
 * 0m -> 1.00; 75m -> 0.80; 150m -> 0.74; >=300m -> 0.74.
 */
private fun leeVigorousRawHr(minutes: Double): Double {
    val m = minutes.coerceIn(0.0, Evidence.LEE_VIG_MAX_MINUTES)
    return when {
        m <= Evidence.LEE_VIG_M1 -> {
            1.0 + (m / Evidence.LEE_VIG_M1) * (Evidence.LEE_VIG_HR1 - 1.0)
        }
        m <= Evidence.LEE_VIG_M2 -> {
            val progress = (m - Evidence.LEE_VIG_M1) / (Evidence.LEE_VIG_M2 - Evidence.LEE_VIG_M1)
            Evidence.LEE_VIG_HR1 + progress * (Evidence.LEE_VIG_HR2 - Evidence.LEE_VIG_HR1)
        }
        else -> Evidence.LEE_VIG_HR2
    }
}

/**
 * Computes ln(HR) for HR zones 4–5.
 * Per SPEC Sec 2.4, 7.1, 7.2 (Lee 2022 Circulation):
 *   Target: >=10 min/wk young (<60), >=7.5 min/wk older (60+).
 *   ln(HR) = ln(rawHR(minutes)) - ln(rawHR(target)).
 */
fun hrZonesHighLnHr(minutesPerWeek: Double?, chronologicalAge: Double = 30.0): Double {
    if (minutesPerWeek == null || minutesPerWeek < 0.0) return 0.0
    val target = if (chronologicalAge >= Evidence.AGE_THRESHOLD_OLDER) {
        Evidence.ZONES_HIGH_TARGET_MIN_WEEK_OLDER
    } else {
        Evidence.ZONES_HIGH_TARGET_MIN_WEEK
    }
    val targetHr = leeVigorousRawHr(target)
    val actualHr = leeVigorousRawHr(minutesPerWeek)
    return ln(actualHr) - ln(targetHr)
}

fun hrZonesHighDelta(minutesPerWeek: Double?, chronologicalAge: Double = 30.0): Double =
    Evidence.YEARS_PER_LN_HR * hrZonesHighLnHr(minutesPerWeek, chronologicalAge)

// ── 6. Strength Training ──────────────────────────────────────────────────────

/**
 * Computes ln(HR) for strength training.
 * Per SPEC Sec 8.1 (Momma 2022 BJSM):
 *   Reward-only: >=40 min/wk subtracts years, capped at 120 min/wk.
 *   0 min = 0 years (no penalty).
 */
fun strengthLnHr(minutesPerWeek: Double?): Double {
    if (minutesPerWeek == null || minutesPerWeek <= 0.0) return 0.0
    return if (minutesPerWeek >= Evidence.STRENGTH_TARGET_MIN_WEEK) {
        ln(Evidence.STRENGTH_RR_BENEFIT)
    } else {
        (minutesPerWeek / Evidence.STRENGTH_TARGET_MIN_WEEK) * ln(Evidence.STRENGTH_RR_BENEFIT)
    }
}

fun strengthDelta(minutesPerWeek: Double?): Double =
    Evidence.YEARS_PER_LN_HR * strengthLnHr(minutesPerWeek)

// ── 7. VO2max with Jurca 2005 Fallback ────────────────────────────────────────

/**
 * Target VO2max based on age and sex (SPEC Sec 7.1).
 * Male: 46 at age 20-25, falling ~2 ml/kg/min per 5 years.
 * Female: 40 at age 20-25, falling ~2 ml/kg/min per 5 years.
 */
fun targetVo2Max(chronologicalAge: Double, isMale: Boolean): Double {
    val base = if (isMale) Evidence.VO2MAX_TARGET_MALE_20_25 else Evidence.VO2MAX_TARGET_FEMALE_20_25
    val ageOverBase = max(0.0, chronologicalAge - Evidence.VO2MAX_BASE_AGE)
    return base - ageOverBase * Evidence.VO2MAX_DECLINE_PER_YEAR
}

/**
 * Jurca 2005 non-exercise VO2max model (Am J Prev Med 2005;29:185-193; SPEC Sec 8.1):
 * METs = 18.07 + 2.77*male - 0.10*age - 0.17*BMI - 0.03*RHR + PA
 * VO2max = METs * 3.5
 */
fun jurcaVo2maxEstimate(
    restingHr: Double,
    chronologicalAge: Double = 30.0,
    isMale: Boolean = true,
    bmi: Double = 23.0,
    aerobicMinutesPerWeek: Double = 0.0
): Double {
    val maleTerm = if (isMale) Evidence.JURCA_COEFF_MALE else 0.0
    val ageTerm = Evidence.JURCA_COEFF_AGE * chronologicalAge
    val bmiTerm = Evidence.JURCA_COEFF_BMI * bmi
    val rhrTerm = Evidence.JURCA_COEFF_RHR * restingHr

    val pa = when {
        aerobicMinutesPerWeek < 20.0 -> Evidence.JURCA_PA_LEVEL_1
        aerobicMinutesPerWeek < 60.0 -> Evidence.JURCA_PA_LEVEL_3
        aerobicMinutesPerWeek <= 180.0 -> Evidence.JURCA_PA_LEVEL_4
        else -> Evidence.JURCA_PA_LEVEL_5
    }

    val mets = Evidence.JURCA_INTERCEPT + maleTerm - ageTerm - bmiTerm - rhrTerm + pa
    return max(0.0, mets * Evidence.ML_PER_MET)
}

/**
 * Computes ln(HR) for VO2max.
 * Per SPEC Sec 2.1, 7.1, 8.1 (Kodama 2009 JAMA):
 *   ln(HR) = ln(0.87) * (VO2max - target) / 3.5, capped at ±4 METs.
 *   Jurca estimated VO2max receives 0.5x weight.
 */
fun vo2MaxLnHr(
    vo2max: Double?,
    restingHr: Double? = null,
    chronologicalAge: Double = 30.0,
    isMale: Boolean = true,
    bmi: Double? = 23.0,
    aerobicMinutesPerWeek: Double? = null
): Double {
    val target = targetVo2Max(chronologicalAge, isMale)

    val (effectiveVo2, isEstimated) = when {
        vo2max != null && vo2max > 0.0 -> Pair(vo2max, false)
        restingHr != null && restingHr in Evidence.RHR_MIN_PLAUSIBLE_BPM..Evidence.RHR_MAX_PLAUSIBLE_BPM -> {
            val est = jurcaVo2maxEstimate(
                restingHr = restingHr,
                chronologicalAge = chronologicalAge,
                isMale = isMale,
                bmi = bmi ?: 23.0,
                aerobicMinutesPerWeek = aerobicMinutesPerWeek ?: 0.0
            )
            Pair(est, true)
        }
        else -> return 0.0
    }

    val metDelta = ((effectiveVo2 - target) / Evidence.ML_PER_MET)
        .coerceIn(-Evidence.VO2MAX_CAP_METS, Evidence.VO2MAX_CAP_METS)
    val weight = if (isEstimated) Evidence.JURCA_ESTIMATED_VO2MAX_WEIGHT else 1.0

    return ln(Evidence.VO2MAX_RR_PER_MET) * metDelta * weight
}

fun vo2MaxDelta(
    vo2max: Double?,
    restingHr: Double? = null,
    chronologicalAge: Double = 30.0,
    isMale: Boolean = true,
    bmi: Double? = 23.0,
    aerobicMinutesPerWeek: Double? = null
): Double = Evidence.YEARS_PER_LN_HR * vo2MaxLnHr(
    vo2max = vo2max,
    restingHr = restingHr,
    chronologicalAge = chronologicalAge,
    isMale = isMale,
    bmi = bmi,
    aerobicMinutesPerWeek = aerobicMinutesPerWeek
)

// ── 8. Resting Heart Rate ─────────────────────────────────────────────────────

/**
 * Computes ln(HR) for resting heart rate during sleep.
 * Per SPEC Sec 2.2, 7.1, 8.1 (Zhang 2016 CMAJ):
 *   Target: 60 bpm male, 64 bpm female. Lower subtracts years.
 *   ln(HR) = ln(1.09) * (RHR - target) / 10.
 */
fun restingHrLnHr(restingHrBpm: Double?, isMale: Boolean = true): Double {
    if (restingHrBpm == null || restingHrBpm < Evidence.RHR_MIN_PLAUSIBLE_BPM || restingHrBpm > Evidence.RHR_MAX_PLAUSIBLE_BPM) {
        return 0.0
    }
    val target = if (isMale) Evidence.RHR_TARGET_MALE_BPM else Evidence.RHR_TARGET_FEMALE_BPM
    val delta10Bpm = (restingHrBpm - target) / Evidence.RHR_DIVISOR_BPM
    return ln(Evidence.RHR_RR_PER_10BPM) * delta10Bpm
}

fun restingHrDelta(restingHrBpm: Double?, isMale: Boolean = true): Double =
    Evidence.YEARS_PER_LN_HR * restingHrLnHr(restingHrBpm, isMale)

// ── 9. Lean Body Mass % ───────────────────────────────────────────────────────

/**
 * Computes ln(HR) for lean body mass percentage.
 * Per SPEC Sec 7.1, 8.1 (Jayedi 2022 Int J Obes):
 *   Target: >=80% male, >=67% female.
 *   HR +11% per +10% body fat (= -10% lean mass).
 *   Missing metric = 0 years (SPEC Sec 8.2).
 */
fun leanMassLnHr(leanMassFraction: Double?, isMale: Boolean = true): Double {
    if (leanMassFraction == null || leanMassFraction <= 0.0) return 0.0
    val leanPct = if (leanMassFraction <= 1.0) leanMassFraction * 100.0 else leanMassFraction
    val targetPct = if (isMale) Evidence.LEAN_MASS_TARGET_MALE_PCT else Evidence.LEAN_MASS_TARGET_FEMALE_PCT

    return if (leanPct < targetPct) {
        val deficit = (targetPct - leanPct).coerceAtMost(Evidence.LEAN_MASS_MAX_DEFICIT_PCT)
        ln(Evidence.LEAN_MASS_RR_PER_10PCT_FAT) * (deficit / Evidence.LEAN_MASS_DIVISOR_PCT)
    } else {
        val bonus = (leanPct - targetPct).coerceAtMost(Evidence.LEAN_MASS_MAX_BONUS_PCT)
        -ln(Evidence.LEAN_MASS_RR_PER_10PCT_FAT) * (bonus / Evidence.LEAN_MASS_DIVISOR_PCT)
    }
}

fun leanMassDelta(leanMassFraction: Double?, isMale: Boolean = true): Double =
    Evidence.YEARS_PER_LN_HR * leanMassLnHr(leanMassFraction, isMale)
