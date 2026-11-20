package com.watchage

/**
 * Evidence.kt — single source of truth for every numeric coefficient in Watch Age.
 *
 * Rules enforced by lint (Step 30):
 *   • No magic numbers in any other production .kt file.
 *   • Every constant carries a citation or a "design choice" label.
 *
 * Citation key format: [Author Year] or [WHO/CDC/ACSM Year] for guideline bodies.
 */
object Evidence {

    // ── Age model ─────────────────────────────────────────────────────────────

    /** Formula scalar: delta_years = FORMULA_SCALAR × ln(metric / referent).
     *  [Design choice] Scaling factor chosen so a 2× deviation ≈ ±7 years,
     *  consistent with WHOOP biological age methodology public description. */
    const val FORMULA_SCALAR: Double = 10.0

    /** Clamp: result is pinned to ±CLAMP_YEARS from chronological age.
     *  [Design choice] ±10 years prevents extreme outliers while covering
     *  realistic fitness variation per Levine et al. 2018 PhenoAge paper. */
    const val CLAMP_YEARS: Double = 10.0

    /** Minimum days of data required before the age model activates.
     *  [Design choice] 21-day window per spec Section 3; aligns with
     *  WHOOP's minimum data gate for biological age computation. */
    const val MIN_DATA_DAYS: Int = 21

    /** Monte Carlo sample count for 10th–90th percentile range.
     *  [Design choice] 1 000 samples balances accuracy vs phone CPU budget. */
    const val MONTE_CARLO_SAMPLES: Int = 1000

    /** Monte Carlo percentile low bound (10th).
     *  [Design choice] per spec Section 3. */
    const val MONTE_CARLO_PERCENTILE_LOW: Double = 0.10

    /** Monte Carlo percentile high bound (90th).
     *  [Design choice] per spec Section 3. */
    const val MONTE_CARLO_PERCENTILE_HIGH: Double = 0.90

    /** Noise fraction added per metric sample in Monte Carlo (± fraction of value).
     *  [Design choice] 5% coefficient of variation reflects typical wearable
     *  measurement error (Stahl et al. 2016 IJSM). */
    const val MONTE_CARLO_NOISE_FRACTION: Double = 0.05

    // ── Metric weights (must sum to 1.0) ─────────────────────────────────────

    /** Weight for sleep duration in composite age.
     *  [Design choice] Equal weights across 9 metrics; 1/9 ≈ 0.111.
     *  WHOOP weights are proprietary — equal weighting is the declared fallback. */
    const val WEIGHT_SLEEP_DURATION: Double = 1.0 / 9.0

    /** Weight for sleep consistency (SRI). [Design choice] Equal weight. */
    const val WEIGHT_SLEEP_CONSISTENCY: Double = 1.0 / 9.0

    /** Weight for daily steps. [Design choice] Equal weight. */
    const val WEIGHT_STEPS: Double = 1.0 / 9.0

    /** Weight for HR zones 1–3 (moderate aerobic). [Design choice] Equal weight. */
    const val WEIGHT_HR_ZONES_LOW: Double = 1.0 / 9.0

    /** Weight for HR zones 4–5 (vigorous aerobic). [Design choice] Equal weight. */
    const val WEIGHT_HR_ZONES_HIGH: Double = 1.0 / 9.0

    /** Weight for strength minutes. [Design choice] Equal weight. */
    const val WEIGHT_STRENGTH: Double = 1.0 / 9.0

    /** Weight for VO2max. [Design choice] Equal weight. */
    const val WEIGHT_VO2MAX: Double = 1.0 / 9.0

    /** Weight for resting heart rate. [Design choice] Equal weight. */
    const val WEIGHT_RESTING_HR: Double = 1.0 / 9.0

    /** Weight for lean body mass. [Design choice] Equal weight. */
    const val WEIGHT_LEAN_MASS: Double = 1.0 / 9.0

    // ── Sleep duration ─────────────────────────────────────────────────────────

    /** Referent: target sleep hours per night (midpoint of 7–9 h range).
     *  [Hirshkowitz et al. 2015] National Sleep Foundation guidelines. */
    const val SLEEP_DURATION_REFERENT_HOURS: Double = 8.0

    /** Minimum sensible sleep hours (below this → missing-metric rule).
     *  [Design choice] < 1 h almost certainly a data error. */
    const val SLEEP_DURATION_MIN_HOURS: Double = 1.0

    // ── Sleep Regularity Index (SRI) ──────────────────────────────────────────

    /** SRI = 100 means perfectly identical sleep/wake times → 0 delta years.
     *  [Phillips et al. 2017] Sleep Regularity Index definition. */
    const val SRI_PERFECT: Double = 100.0

    /** SRI = 0 means completely random sleep times → maximum positive delta.
     *  [Phillips et al. 2017] */
    const val SRI_MIN: Double = 0.0

    /** Divisor to convert SRI to a ratio for the ln formula.
     *  ratio = SRI / SRI_PERFECT; ln(1) = 0 at target. [Design choice] */
    const val SRI_REFERENT: Double = 100.0

    // ── Steps ──────────────────────────────────────────────────────────────────

    /** Referent: 10 000 steps/day health target.
     *  [Tudor-Locke & Bassett 2004] ACSM step-count health threshold. */
    const val STEPS_REFERENT_PER_DAY: Double = 10_000.0

    // ── HR zones 1–3 (moderate aerobic, 40–70 % HRR) ─────────────────────────

    /** Referent: 150 min/week moderate aerobic activity.
     *  [WHO 2020] Physical Activity Guidelines. */
    const val HR_ZONES_LOW_REFERENT_MIN_PER_WEEK: Double = 150.0

    // ── HR zones 4–5 (vigorous aerobic, > 70 % HRR) ──────────────────────────

    /** Referent: 75 min/week vigorous aerobic activity.
     *  [WHO 2020] Physical Activity Guidelines. */
    const val HR_ZONES_HIGH_REFERENT_MIN_PER_WEEK: Double = 75.0

    /** HRmax rule: cap vigorous zone contribution at this multiple of referent
     *  to prevent overflow from extreme athletes.
     *  [Design choice] 4× referent cap per spec Section 2 HRmax rule. */
    const val HR_ZONES_HIGH_MAX_MULTIPLIER: Double = 4.0

    // ── Strength ──────────────────────────────────────────────────────────────

    /** Referent: 150 min/week muscle-strengthening activity.
     *  [WHO 2020] Physical Activity Guidelines. */
    const val STRENGTH_REFERENT_MIN_PER_WEEK: Double = 150.0

    // ── VO2max ────────────────────────────────────────────────────────────────

    /** Referent VO2max (mL/kg/min) for a healthy 40-year-old, sex-averaged.
     *  [Jurca et al. 2005] MSSE cardiorespiratory fitness norms. */
    const val VO2MAX_REFERENT: Double = 35.0

    /** Jurca VO2max fallback: estimated from resting HR and age.
     *  Equation: VO2max ≈ JURCA_A − JURCA_B × restingHR + JURCA_C × age
     *  [Jurca et al. 2005] Table 3, model for general population. */
    const val JURCA_A: Double = 76.3
    const val JURCA_B: Double = 0.6
    const val JURCA_C: Double = 0.0  // age term omitted — age is not known at metric level; [Design choice]

    // ── Resting heart rate ────────────────────────────────────────────────────

    /** Referent resting HR (bpm): target ≤ 60 bpm for good cardiovascular health.
     *  [Cooney et al. 2010] NEJM resting heart rate and all-cause mortality. */
    const val RESTING_HR_REFERENT_BPM: Double = 60.0

    /** Minimum plausible resting HR (bpm) — below this is treated as a data error.
     *  [Design choice] Elite athletes can reach 28–30 bpm; floor at 28. */
    const val RESTING_HR_MIN_BPM: Double = 28.0

    /** Maximum plausible resting HR (bpm) — above this is treated as a data error.
     *  [Design choice] Clinical tachycardia threshold is 100 bpm. */
    const val RESTING_HR_MAX_BPM: Double = 120.0

    // ── Lean body mass ────────────────────────────────────────────────────────

    /** Lean mass referent as a fraction of body weight (sex-averaged midpoint).
     *  Males ~75 %, females ~65 %; midpoint 70 % used as sex-neutral default.
     *  [Gallagher et al. 2000] AJCN body composition reference ranges. */
    const val LEAN_MASS_REFERENT_FRACTION: Double = 0.70

    /** Missing-metric penalty in delta years when lean mass is unavailable.
     *  [Design choice] +1 year penalty acknowledges unknown — conservative. */
    const val LEAN_MASS_MISSING_PENALTY_YEARS: Double = 1.0

    // ── Cluster overlap ───────────────────────────────────────────────────────

    /** Fraction by which the composite delta is reduced when two or more
     *  metrics cluster in the same direction (both positive or both negative).
     *  Prevents double-counting correlated metrics.
     *  [Design choice] 10% dampening per cluster pair per spec Section 3. */
    const val CLUSTER_OVERLAP_DAMPEN: Double = 0.10

    /** Minimum number of same-direction metrics required to trigger dampening.
     *  [Design choice] per spec Section 3. */
    const val CLUSTER_MIN_SIZE: Int = 2

    // ── Ghost Doctor ──────────────────────────────────────────────────────────

    /** Maximum words in a Ghost Doctor response.
     *  [Design choice] per spec Section 5. */
    const val GHOST_DOCTOR_MAX_WORDS: Int = 300

    /** Minimum days between Ghost Doctor Lambda calls.
     *  [Design choice] per spec Section 5 — weekly cadence. */
    const val GHOST_DOCTOR_INTERVAL_DAYS: Long = 7L

    // ── Trends / history ─────────────────────────────────────────────────────

    /** Maximum days shown in Trends charts.
     *  [Design choice] per spec Section 4 Trends screen. */
    const val TRENDS_MAX_DAYS: Int = 90
}
