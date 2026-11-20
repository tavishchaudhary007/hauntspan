package com.watchage

/**
 * Evidence.kt — single source of truth for every numeric coefficient in Watch Age.
 *
 * Rules:
 *   • Single source of truth: no numeric coefficients outside Evidence.kt.
 *   • Every constant carries a citation from SPEC.pdf or an explicit design choice tag.
 *   • Citations follow [Author Year Journal] or [Organization Year] format.
 */
object Evidence {

    // ── Age Model & Clamping ──────────────────────────────────────────────────

    /**
     * Scaling factor: risk rises ~10% per year of age -> years = 10 * ln(HR).
     * [WHOOP Healthspan White Paper Sept 2025, SPEC Sec 7.3]
     */
    const val YEARS_PER_LN_HR: Double = 10.0

    /**
     * Legacy alias for backward compatibility.
     * [WHOOP Healthspan White Paper Sept 2025, SPEC Sec 7.3]
     */
    const val FORMULA_SCALAR: Double = 10.0

    /**
     * Clamp: result is pinned to ±10 years from chronological age.
     * [Levine et al. 2018 PhenoAge; SPEC Sec 3.4]
     */
    const val CLAMP_YEARS: Double = 10.0

    // ── Data Gates & Windows ──────────────────────────────────────────────────

    /**
     * Minimum valid days required before biological age is computed (gate).
     * [SPEC Sec 3.6, 7.5, 8.3]
     */
    const val MIN_DATA_DAYS: Int = 21

    /**
     * Number of days for full calibration banner.
     * [SPEC Sec 7.5, 8.3]
     */
    const val FULL_CALIBRATION_DAYS: Int = 90

    /**
     * Minimum distinct metrics required to open the gate.
     * [SPEC Sec 3.6, 8.3]
     */
    const val MIN_METRICS_PRESENT: Int = 4

    /**
     * Total history window for Watch Age (last 6 months).
     * [SPEC Sec 7.5]
     */
    const val TOTAL_HISTORY_DAYS: Int = 180

    /**
     * Rolling window for activity metrics (steps, zones, strength): 4 weeks (28 days).
     * [SPEC Sec 4]
     */
    const val ACTIVITY_WINDOW_DAYS: Int = 28

    /**
     * Rolling window for sleep and RHR metrics: 14 days.
     * [SPEC Sec 4]
     */
    const val SLEEP_RHR_WINDOW_DAYS: Int = 14

    /**
     * Rolling window for VO2max readings: 90 days.
     * [SPEC Sec 4, 8.1]
     */
    const val VO2MAX_WINDOW_DAYS: Int = 90

    /**
     * Staleness threshold for outdoor run VO2max: 60 days.
     * [SPEC Sec 8.1]
     */
    const val VO2MAX_STALE_DAYS: Int = 60

    /**
     * Minimum outdoor run VO2max readings needed in the 90-day window.
     * [SPEC Sec 4, 8.1]
     */
    const val MIN_VO2MAX_READINGS: Int = 2

    /**
     * Minimum valid nights needed in 14 days for resting heart rate.
     * [SPEC Sec 4]
     */
    const val MIN_RHR_VALID_NIGHTS: Int = 7

    /**
     * Minimum nights needed in 14 days for Sleep Regularity Index.
     * [SPEC Sec 2.6, 8.1]
     */
    const val MIN_SRI_NIGHTS: Int = 10

    /**
     * Minimum daily watch wear time (hours) for steps/zones to count.
     * [SPEC Sec 2.3, 4]
     */
    const val MIN_DAILY_HR_WEAR_HOURS: Double = 10.0

    /**
     * Minimum sleep session length (hours) to count for sleep duration.
     * [SPEC Sec 4]
     */
    const val MIN_SLEEP_SESSION_HOURS: Double = 3.0

    // ── Monte Carlo Uncertainty ───────────────────────────────────────────────

    /**
     * Number of Monte Carlo draws for the 10th-90th percentile uncertainty range.
     * [SPEC Sec 3.5, 8.3]
     */
    const val MONTE_CARLO_SAMPLES: Int = 1000

    /**
     * 10th percentile for likely range low bound.
     * [SPEC Sec 3.5, 8.3]
     */
    const val MONTE_CARLO_PERCENTILE_LOW: Double = 0.10

    /**
     * 90th percentile for likely range high bound.
     * [SPEC Sec 3.5, 8.3]
     */
    const val MONTE_CARLO_PERCENTILE_HIGH: Double = 0.90

    /**
     * Wearable VO2max measurement noise standard deviation: 5.0 ml/kg/min.
     * [Molina-Garcia et al. 2022 INTERLIVE Sports Med; SPEC Sec 3.5]
     */
    const val VO2MAX_NOISE_SD: Double = 5.0

    /**
     * Standard error of estimate (SEE) for Jurca 2005 non-exercise model: 5.0 ml/kg/min.
     * [Jurca et al. 2005 Am J Prev Med; SPEC Sec 8.1]
     */
    const val JURCA_VO2MAX_NOISE_SD: Double = 5.0

    /**
     * Standard normal critical value for 95% confidence intervals (1.96).
     * [Standard statistical formulation]
     */
    const val CI_95_Z: Double = 1.96

    // ── Clustering & Pace of Aging ────────────────────────────────────────────

    /**
     * Within each cluster: total = largest + 0.5 * rest.
     * [SPEC Sec 3.2, 7.4]
     */
    const val CLUSTER_SECONDARY_WEIGHT: Double = 0.5

    /**
     * Minimum metrics in same direction to trigger legacy dampening.
     * [Design choice, SPEC Sec 3.2]
     */
    const val CLUSTER_MIN_SIZE: Int = 2
    const val CLUSTER_OVERLAP_DAMPEN: Double = 0.10

    /**
     * Pace of aging baseline (1.0 = aging at calendar rate).
     * [SPEC Sec 7.5]
     */
    const val PACE_STEADY: Double = 1.0

    /**
     * Pace of aging clamp minimum: -1.0x.
     * [SPEC Sec 7.5]
     */
    const val PACE_MIN: Double = -1.0

    /**
     * Pace of aging clamp maximum: 3.0x.
     * [SPEC Sec 7.5]
     */
    const val PACE_MAX: Double = 3.0

    /**
     * Pace projection horizon in years (6 months = 0.5 yr).
     * [SPEC Sec 7.5]
     */
    const val PACE_HORIZON_YEARS: Double = 0.5

    /**
     * Number of days in recent average for pace projection: 30 days.
     * [SPEC Sec 7.5]
     */
    const val PACE_RECENT_DAYS: Int = 30

    // ── Metric 1: VO2max ──────────────────────────────────────────────────────

    /**
     * Kodama 2009 JAMA meta-analysis: each +1 MET (3.5 ml/kg/min) -> RR 0.87 (0.84-0.90).
     * [Kodama et al. 2009 JAMA 301:2024; SPEC Sec 2.1]
     */
    const val VO2MAX_RR_PER_MET: Double = 0.87
    const val VO2MAX_RR_CI_LOW: Double = 0.84
    const val VO2MAX_RR_CI_HIGH: Double = 0.90

    /**
     * Milliliters of oxygen per kg per min in 1 MET: 3.5.
     * [Kodama et al. 2009; SPEC Sec 2.1]
     */
    const val ML_PER_MET: Double = 3.5

    /**
     * Maximum MET delta cap: ±4.0 METs.
     * [SPEC Sec 2.1]
     */
    const val VO2MAX_CAP_METS: Double = 4.0

    /**
     * Reference target VO2max for young adult male (age 20-25): 46.0 ml/kg/min.
     * [WHOOP Healthspan White Paper Sept 2025 Fig 4; SPEC Sec 7.1]
     */
    const val VO2MAX_TARGET_MALE_20_25: Double = 46.0

    /**
     * Reference target VO2max for young adult female (age 20-25): 40.0 ml/kg/min.
     * [WHOOP Healthspan White Paper Sept 2025 Fig 4; SPEC Sec 7.1]
     */
    const val VO2MAX_TARGET_FEMALE_20_25: Double = 40.0

    /**
     * Target VO2max age base: 25.0 years.
     * [WHOOP White Paper Sept 2025; SPEC Sec 7.1]
     */
    const val VO2MAX_BASE_AGE: Double = 25.0

    /**
     * Target VO2max decline rate: ~2 ml/kg/min per 5 years (= 0.4 per year).
     * [WHOOP White Paper Sept 2025; SPEC Sec 7.1]
     */
    const val VO2MAX_DECLINE_PER_YEAR: Double = 0.4

    /**
     * Legacy sex-averaged referent VO2max for 40-year-old.
     * [Jurca et al. 2005 MSSE; SPEC Sec 2.1]
     */
    const val VO2MAX_REFERENT: Double = 35.0

    /**
     * Jurca 2005 non-exercise model coefficients:
     * METs = 18.07 + 2.77*male - 0.10*age - 0.17*BMI - 0.03*RHR + PA
     * [Jurca et al. 2005 Am J Prev Med 29(3):185-193; SPEC Sec 8.1]
     */
    const val JURCA_INTERCEPT: Double = 18.07
    const val JURCA_COEFF_MALE: Double = 2.77
    const val JURCA_COEFF_AGE: Double = 0.10
    const val JURCA_COEFF_BMI: Double = 0.17
    const val JURCA_COEFF_RHR: Double = 0.03

    // Jurca PA levels: 1 (little) -> 0.0, 2 (some recreation) -> 0.32, 3 (20-60m) -> 1.06, 4 (1-3h) -> 1.76, 5 (>3h) -> 3.03
    const val JURCA_PA_LEVEL_1: Double = 0.0
    const val JURCA_PA_LEVEL_2: Double = 0.32
    const val JURCA_PA_LEVEL_3: Double = 1.06
    const val JURCA_PA_LEVEL_4: Double = 1.76
    const val JURCA_PA_LEVEL_5: Double = 3.03

    /**
     * Jurca estimated VO2max weighting multiplier (0.5x).
     * [Design choice; SPEC Sec 8.1]
     */
    const val JURCA_ESTIMATED_VO2MAX_WEIGHT: Double = 0.5

    // Legacy Jurca A and B
    const val JURCA_A: Double = 76.3
    const val JURCA_B: Double = 0.6
    const val JURCA_C: Double = 0.0

    // ── Metric 2: Resting Heart Rate ──────────────────────────────────────────

    /**
     * Zhang 2016 CMAJ meta-analysis: per +10 bpm RR 1.09 (1.07-1.12).
     * [Zhang et al. 2016 CMAJ 188:E53; SPEC Sec 2.2]
     */
    const val RHR_RR_PER_10BPM: Double = 1.09
    const val RHR_RR_CI_LOW: Double = 1.07
    const val RHR_RR_CI_HIGH: Double = 1.12
    const val RHR_DIVISOR_BPM: Double = 10.0

    /**
     * Target sleeping resting heart rate: 60 bpm male, 64 bpm female.
     * [WHOOP Healthspan White Paper Sept 2025; SPEC Sec 7.1]
     */
    const val RHR_TARGET_MALE_BPM: Double = 60.0
    const val RHR_TARGET_FEMALE_BPM: Double = 64.0
    const val RESTING_HR_REFERENT_BPM: Double = 60.0

    const val RHR_MIN_PLAUSIBLE_BPM: Double = 28.0
    const val RHR_MAX_PLAUSIBLE_BPM: Double = 120.0
    const val RESTING_HR_MIN_BPM: Double = 28.0
    const val RESTING_HR_MAX_BPM: Double = 120.0

    // ── Metric 3: Daily Steps ──────────────────────────────────────────────────

    /**
     * del Pozo Cruz 2022 / Paluch 2022 Lancet: ~8.5% lower risk per +1000 steps -> RR 0.915 (0.88-0.95).
     * [Paluch et al. 2022 Lancet Public Health 7:e219; del Pozo Cruz et al. 2022; SPEC Sec 2.3]
     */
    const val STEPS_RR_PER_1000: Double = 0.915
    const val STEPS_RR_CI_LOW: Double = 0.88
    const val STEPS_RR_CI_HIGH: Double = 0.95
    const val STEPS_DIVISOR: Double = 1000.0
    const val STEPS_PLATEAU: Double = 10000.0

    /**
     * Target steps per day: 8,000 young adult (<60), 5,600 older (60+).
     * [SPEC Sec 7.1]
     */
    const val STEPS_TARGET_YOUNG: Double = 8000.0
    const val STEPS_TARGET_OLDER: Double = 5600.0
    const val STEPS_REFERENT_PER_DAY: Double = 8000.0

    /**
     * Age threshold for older adult step & zone targets: 60.0 years.
     * [Paluch et al. 2022; Martinez-Gomez 2024; SPEC Sec 7.1, 7.6]
     */
    const val AGE_THRESHOLD_OLDER: Double = 60.0

    /**
     * Effect size multiplier for adults 60+ (stronger hazard reduction).
     * [Martinez-Gomez et al. 2024 JAMA Netw Open; SPEC Sec 7.6]
     */
    const val STEPS_OLDER_MULTIPLIER: Double = 1.2

    // ── Metric 4: HR Zones 1–3 (Moderate Aerobic) ─────────────────────────────

    /**
     * Lee 2022 Circulation: 150-299 min/wk moderate -> HR 0.80 (0.77-0.83); 300-600 min/wk -> 0.74 (0.70-0.78).
     * [Lee et al. 2022 Circulation 146:523; SPEC Sec 2.4, 7.2]
     */
    const val ZONES_LOW_TARGET_MIN_WEEK: Double = 100.0
    const val ZONES_LOW_TARGET_MIN_WEEK_OLDER: Double = 75.0
    const val HR_ZONES_LOW_REFERENT_MIN_PER_WEEK: Double = 100.0

    const val LEE_MOD_M1: Double = 150.0
    const val LEE_MOD_HR1: Double = 0.80
    const val LEE_MOD_CI1_LOW: Double = 0.77
    const val LEE_MOD_CI1_HIGH: Double = 0.83

    const val LEE_MOD_M2: Double = 300.0
    const val LEE_MOD_HR2: Double = 0.74
    const val LEE_MOD_CI2_LOW: Double = 0.70
    const val LEE_MOD_CI2_HIGH: Double = 0.78

    const val LEE_MOD_MAX_MINUTES: Double = 600.0

    // ── Metric 5: HR Zones 4–5 (Vigorous Aerobic) ─────────────────────────────

    /**
     * Lee 2022 Circulation: 75-149 min/wk vigorous -> HR 0.80 (0.77-0.83); 150-300 min/wk -> 0.74 (0.70-0.78).
     * [Lee et al. 2022 Circulation 146:523; SPEC Sec 2.4, 7.2]
     */
    const val ZONES_HIGH_TARGET_MIN_WEEK: Double = 10.0
    const val ZONES_HIGH_TARGET_MIN_WEEK_OLDER: Double = 7.5
    const val HR_ZONES_HIGH_REFERENT_MIN_PER_WEEK: Double = 10.0

    const val LEE_VIG_M1: Double = 75.0
    const val LEE_VIG_HR1: Double = 0.80
    const val LEE_VIG_CI1_LOW: Double = 0.77
    const val LEE_VIG_CI1_HIGH: Double = 0.83

    const val LEE_VIG_M2: Double = 150.0
    const val LEE_VIG_HR2: Double = 0.74
    const val LEE_VIG_CI2_LOW: Double = 0.70
    const val LEE_VIG_CI2_HIGH: Double = 0.78

    const val LEE_VIG_MAX_MINUTES: Double = 300.0
    const val HR_ZONES_HIGH_MAX_MULTIPLIER: Double = 4.0

    // ── Metric 6: Strength Training ───────────────────────────────────────────

    /**
     * Momma 2022 BJSM: reward-only; >=40 min/wk subtracts years, capped at 120 min/wk. 0 min = 0 years.
     * [Momma et al. 2022 Br J Sports Med 56:755; SPEC Sec 2.5, 7.1, 8.1]
     */
    const val STRENGTH_TARGET_MIN_WEEK: Double = 40.0
    const val STRENGTH_CAP_MIN_WEEK: Double = 120.0
    const val STRENGTH_REFERENT_MIN_PER_WEEK: Double = 40.0

    const val STRENGTH_RR_BENEFIT: Double = 0.83
    const val STRENGTH_RR_CI_LOW: Double = 0.78
    const val STRENGTH_RR_CI_HIGH: Double = 0.89

    // ── Metric 7: Sleep Regularity Index (SRI) ────────────────────────────────

    /**
     * Windred 2024 SLEEP: +1 SD (10.7 points) -> HR 0.813 (0.76-0.87). Target SRI 70.
     * [Windred et al. 2024 SLEEP 47:zsad253; Phillips et al. 2017 Sci Rep; SPEC Sec 2.6, 7.1, 8.1]
     */
    const val SRI_TARGET: Double = 70.0
    const val SRI_SD: Double = 10.7
    const val SRI_RR_PER_SD: Double = 0.813
    const val SRI_RR_CI_LOW: Double = 0.76
    const val SRI_RR_CI_HIGH: Double = 0.87
    const val SRI_CAP_SD: Double = 2.0
    const val SRI_MIN: Double = 0.0
    const val SRI_PERFECT: Double = 100.0
    const val SRI_REFERENT: Double = 70.0

    // ── Metric 8: Sleep Duration ──────────────────────────────────────────────

    /**
     * Cappuccio 2010 SLEEP: short sleep RR 1.12 (1.06-1.18); target 7-9h; >9h no penalty.
     * [Cappuccio et al. 2010 SLEEP 33:585; SPEC Sec 2.7, 7.1]
     */
    const val SLEEP_DURATION_TARGET_LOW: Double = 7.0
    const val SLEEP_DURATION_TARGET_HIGH: Double = 9.0
    const val SLEEP_DURATION_SHORT_CAP: Double = 5.0
    const val SLEEP_DURATION_REFERENT_HOURS: Double = 8.0
    const val SLEEP_DURATION_MIN_HOURS: Double = 1.0

    const val SLEEP_SHORT_RR: Double = 1.12
    const val SLEEP_SHORT_CI_LOW: Double = 1.06
    const val SLEEP_SHORT_CI_HIGH: Double = 1.18
    const val SLEEP_OPTIMAL_RR: Double = 0.97

    // ── Metric 9: Lean Body Mass % ────────────────────────────────────────────

    /**
     * Jayedi 2022 Int J Obes: HR +11% per +10% body fat -> RR 1.11 (1.08-1.15).
     * Target >=80% male, >=67% female. Missing = 0 years.
     * [Jayedi et al. 2022 Int J Obes; SPEC Sec 7.1, 8.1, 8.2]
     */
    const val LEAN_MASS_TARGET_MALE_PCT: Double = 80.0
    const val LEAN_MASS_TARGET_FEMALE_PCT: Double = 67.0
    const val LEAN_MASS_DIVISOR_PCT: Double = 10.0
    const val LEAN_MASS_RR_PER_10PCT_FAT: Double = 1.11
    const val LEAN_MASS_CI_LOW: Double = 1.08
    const val LEAN_MASS_CI_HIGH: Double = 1.15
    const val LEAN_MASS_MAX_DEFICIT_PCT: Double = 20.0
    const val LEAN_MASS_MAX_BONUS_PCT: Double = 5.0

    const val LEAN_MASS_REFERENT_FRACTION: Double = 0.80
    const val LEAN_MASS_MISSING_PENALTY_YEARS: Double = 0.0

    // ── Tanaka HRmax ──────────────────────────────────────────────────────────

    /**
     * Tanaka 2001 JACC: HRmax = 208 - 0.7 * age.
     * [Tanaka et al. 2001 JACC 37:153; SPEC Sec 2.4, 8.1]
     */
    const val TANAKA_BASE: Double = 208.0
    const val TANAKA_COEFF: Double = 0.7

    // ── Legacy weights ────────────────────────────────────────────────────────
    const val WEIGHT_SLEEP_DURATION: Double = 1.0 / 9.0
    const val WEIGHT_SLEEP_CONSISTENCY: Double = 1.0 / 9.0
    const val WEIGHT_STEPS: Double = 1.0 / 9.0
    const val WEIGHT_HR_ZONES_LOW: Double = 1.0 / 9.0
    const val WEIGHT_HR_ZONES_HIGH: Double = 1.0 / 9.0
    const val WEIGHT_STRENGTH: Double = 1.0 / 9.0
    const val WEIGHT_VO2MAX: Double = 1.0 / 9.0
    const val WEIGHT_RESTING_HR: Double = 1.0 / 9.0
    const val WEIGHT_LEAN_MASS: Double = 1.0 / 9.0
    const val MONTE_CARLO_NOISE_FRACTION: Double = 0.05

    // ── Ghost Doctor & Trends ─────────────────────────────────────────────────
    const val GHOST_DOCTOR_MAX_WORDS: Int = 300
    const val GHOST_DOCTOR_INTERVAL_DAYS: Long = 7L
    const val TRENDS_MAX_DAYS: Int = 90
}
