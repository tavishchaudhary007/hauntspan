package com.watchage.engine

import com.watchage.Evidence
import kotlin.math.ln

/**
 * MetricFunctions.kt — nine pure top-level functions.
 *
 * Rules:
 *   • No Android imports.
 *   • No magic numbers — every coefficient is imported from Evidence.
 *   • Each function returns delta years (positive = biologically older than referent).
 *
 * Formula: delta_years = FORMULA_SCALAR × ln(metric / referent)
 *   "Worse" metrics map to a ratio > 1 → positive delta (older).
 *   "Better" metrics map to a ratio < 1 → negative delta (younger).
 *   Direction is handled by which way the ratio is constructed.
 */

// ── 1. Sleep duration ──────────────────────────────────────────────────────

/**
 * @param avgHoursPerNight average sleep duration (h). Null → missing-metric (0 delta).
 * @return delta years; negative = getting younger, positive = older.
 */
fun sleepDurationDelta(avgHoursPerNight: Double?): Double {
    if (avgHoursPerNight == null || avgHoursPerNight < Evidence.SLEEP_DURATION_MIN_HOURS) return 0.0
    // Less sleep → higher ratio → older. Referent is best.
    // delta = 10 × ln(referent / actual)  →  positive when actual < referent
    return Evidence.FORMULA_SCALAR * ln(Evidence.SLEEP_DURATION_REFERENT_HOURS / avgHoursPerNight)
}

// ── 2. Sleep Regularity Index ──────────────────────────────────────────────

/**
 * @param sri Sleep Regularity Index [0–100]. Null or < 0 → 0 delta (conservative).
 * @return delta years; perfect SRI (100) → 0; lower SRI → positive (older).
 */
fun sleepConsistencyDelta(sri: Double?): Double {
    if (sri == null) return 0.0
    val safeSri = sri.coerceIn(Evidence.SRI_MIN, Evidence.SRI_PERFECT)
    if (safeSri == Evidence.SRI_PERFECT) return 0.0
    // ratio = referent / actual; perfect SRI = ratio of 1; worse SRI → ratio > 1
    // Add 1 to avoid ln(0) when SRI = 0; shift both by 1.
    val ratio = (Evidence.SRI_REFERENT + 1.0) / (safeSri + 1.0)
    return Evidence.FORMULA_SCALAR * ln(ratio)
}

// ── 3. Daily steps ──────────────────────────────────────────────────────────

/**
 * @param avgStepsPerDay average daily step count over the window.
 * @return delta years; 10 000 steps/day → 0.
 */
fun stepsDelta(avgStepsPerDay: Double?): Double {
    if (avgStepsPerDay == null || avgStepsPerDay <= 0.0) return 0.0
    return Evidence.FORMULA_SCALAR * ln(Evidence.STEPS_REFERENT_PER_DAY / avgStepsPerDay)
}

// ── 4. HR zones 1–3 (moderate aerobic) ────────────────────────────────────

/**
 * @param minutesPerWeek moderate aerobic minutes (HR zones 1–3) per week.
 * @return delta years; 150 min/week → 0.
 */
fun hrZonesLowDelta(minutesPerWeek: Double?): Double {
    if (minutesPerWeek == null || minutesPerWeek <= 0.0) return 0.0
    return Evidence.FORMULA_SCALAR * ln(Evidence.HR_ZONES_LOW_REFERENT_MIN_PER_WEEK / minutesPerWeek)
}

// ── 5. HR zones 4–5 (vigorous aerobic) with HRmax rule ────────────────────

/**
 * HRmax rule: cap the input at HR_ZONES_HIGH_MAX_MULTIPLIER × referent to prevent
 * extreme athletes from gaining unlimited negative delta (younger).
 *
 * @param minutesPerWeek vigorous aerobic minutes (HR zones 4–5) per week.
 * @return delta years; 75 min/week → 0; capped above.
 */
fun hrZonesHighDelta(minutesPerWeek: Double?): Double {
    if (minutesPerWeek == null || minutesPerWeek <= 0.0) return 0.0
    val capped = minutesPerWeek.coerceAtMost(
        Evidence.HR_ZONES_HIGH_REFERENT_MIN_PER_WEEK * Evidence.HR_ZONES_HIGH_MAX_MULTIPLIER
    )
    return Evidence.FORMULA_SCALAR * ln(Evidence.HR_ZONES_HIGH_REFERENT_MIN_PER_WEEK / capped)
}

// ── 6. Strength minutes ────────────────────────────────────────────────────

/**
 * @param minutesPerWeek muscle-strengthening minutes per week.
 * @return delta years; 150 min/week → 0.
 */
fun strengthDelta(minutesPerWeek: Double?): Double {
    if (minutesPerWeek == null || minutesPerWeek <= 0.0) return 0.0
    return Evidence.FORMULA_SCALAR * ln(Evidence.STRENGTH_REFERENT_MIN_PER_WEEK / minutesPerWeek)
}

// ── 7. VO2max with Jurca fallback ──────────────────────────────────────────

/**
 * If [vo2max] is null, Jurca fallback is used: VO2max ≈ JURCA_A − JURCA_B × restingHr.
 * Missing lean mass → missing-metric: 0 delta (see lean mass function).
 *
 * @param vo2max VO2max in mL/kg/min; null triggers Jurca fallback.
 * @param restingHr resting HR (bpm) for Jurca fallback.
 * @return delta years; VO2max_referent → 0.
 */
fun vo2MaxDelta(vo2max: Double?, restingHr: Double? = null): Double {
    val effectiveVo2 = when {
        vo2max != null && vo2max > 0.0 -> vo2max
        restingHr != null && restingHr > 0.0 -> jurcaVo2maxEstimate(restingHr)
        else -> return 0.0  // no data, no crash
    }
    if (effectiveVo2 <= 0.0) return 0.0
    // Higher VO2max → younger. So referent/actual < 1 when above target → negative delta.
    return Evidence.FORMULA_SCALAR * ln(Evidence.VO2MAX_REFERENT / effectiveVo2)
}

/** Jurca VO2max fallback equation. [Jurca et al. 2005] */
fun jurcaVo2maxEstimate(restingHr: Double): Double =
    Evidence.JURCA_A - Evidence.JURCA_B * restingHr

// ── 8. Resting heart rate ──────────────────────────────────────────────────

/**
 * @param restingHrBpm resting HR in bpm. Must be in [RESTING_HR_MIN_BPM, RESTING_HR_MAX_BPM].
 * @return delta years; 60 bpm → 0; higher → positive (older).
 */
fun restingHrDelta(restingHrBpm: Double?): Double {
    if (restingHrBpm == null) return 0.0
    if (restingHrBpm < Evidence.RESTING_HR_MIN_BPM || restingHrBpm > Evidence.RESTING_HR_MAX_BPM) return 0.0
    // Higher HR → older. referent/actual < 1 when below referent → negative delta (younger).
    return Evidence.FORMULA_SCALAR * ln(restingHrBpm / Evidence.RESTING_HR_REFERENT_BPM)
}

// ── 9. Lean body mass with missing-metric rule ────────────────────────────

/**
 * Missing-metric rule: if lean mass is unavailable, return LEAN_MASS_MISSING_PENALTY_YEARS
 * as a small positive penalty (acknowledges unknown state).
 *
 * @param leanMassFraction lean mass as a fraction of body weight [0–1]. Null → penalty.
 * @return delta years; LEAN_MASS_REFERENT_FRACTION → 0.
 */
fun leanMassDelta(leanMassFraction: Double?): Double {
    if (leanMassFraction == null) return Evidence.LEAN_MASS_MISSING_PENALTY_YEARS
    val safe = leanMassFraction.coerceIn(0.01, 1.0)
    // Higher lean fraction → younger. referent/actual < 1 when above referent → negative.
    return Evidence.FORMULA_SCALAR * ln(Evidence.LEAN_MASS_REFERENT_FRACTION / safe)
}
