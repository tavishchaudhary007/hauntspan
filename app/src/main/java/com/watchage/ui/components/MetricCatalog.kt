package com.watchage.ui.components

import com.watchage.Evidence
import com.watchage.engine.MetricKeys
import com.watchage.engine.targetVo2Max
import kotlin.math.roundToInt

/**
 * How one metric is shown. All numbers come from Evidence.kt (targets from the spec, bar ends are
 * display-only design choices).
 */
data class MetricInfo(
    val key: String,
    val name: String,
    val room: String,
    val unit: String,
    val worst: Double,
    val best: Double,
    val target: (Double) -> Double,
    val explanation: String,
    val dataUsed: String,
    val decimals: Int = 0
) {
    fun format(value: Double?): String = when {
        value == null -> "\u2014"
        decimals == 0 && value >= THOUSAND -> "%,d".format(value.roundToInt())
        decimals == 0 -> value.roundToInt().toString()
        else -> "%.${decimals}f".format(value)
    }

    /** 0 at the unhealthy end, 1 at the healthy end. */
    fun barPosition(value: Double): Float =
        ((value - worst) / (best - worst)).toFloat().coerceIn(0f, 1f)

    private companion object {
        const val THOUSAND = 1000.0
    }
}

object MetricCatalog {

    val all: List<MetricInfo> = listOf(
        MetricInfo(
            MetricKeys.SLEEP_DURATION, "Sleep", "Bed Chamber", "h",
            Evidence.BAR_SLEEP_HOURS_WORST, Evidence.BAR_SLEEP_HOURS_BEST, { Evidence.SLEEP_DURATION_TARGET_LOW },
            "Under 7 hours a night adds years. Sleeping more than 9 hours is not penalised.",
            "Hours asleep each night, awake time left out. Card shows the last 14 nights.", decimals = 1
        ),
        MetricInfo(
            MetricKeys.SLEEP_CONSISTENCY, "Sleep consistency", "Clock Tower", "",
            Evidence.BAR_SRI_WORST, Evidence.BAR_SRI_BEST, { Evidence.SRI_TARGET },
            "How regular your sleep and wake times are. A score of 70 or more is the target.",
            "Sleep Regularity Index, a rolling 14 days at the end of each day."
        ),
        MetricInfo(
            MetricKeys.STEPS, "Steps", "Grounds", "/day",
            Evidence.BAR_STEPS_WORST, Evidence.BAR_STEPS_BEST, { Evidence.STEPS_TARGET_YOUNG },
            "About 8,000 steps a day is the target for a young adult. The benefit levels off near 10,000.",
            "Steps per day. Card shows the average of the last 30 days."
        ),
        MetricInfo(
            MetricKeys.HR_ZONES_LOW, "Zone 1\u20133 minutes", "Furnace", "min/wk",
            Evidence.BAR_ZONES_LOW_WORST, Evidence.BAR_ZONES_LOW_BEST, { Evidence.ZONES_LOW_TARGET_MIN_WEEK },
            "Minutes of easy to moderate effort in logged workouts. 100 minutes a week is the target.",
            "Minutes in heart-rate zones 1\u20133 inside logged workouts, as a rolling 7-day total."
        ),
        MetricInfo(
            MetricKeys.HR_ZONES_HIGH, "Zone 4\u20135 minutes", "Fire Spire", "min/wk",
            Evidence.BAR_ZONES_HIGH_WORST, Evidence.BAR_ZONES_HIGH_BEST, { Evidence.ZONES_HIGH_TARGET_MIN_WEEK },
            "Minutes of hard effort in logged workouts. 10 minutes a week is the target.",
            "Minutes in heart-rate zones 4\u20135 inside logged workouts, as a rolling 7-day total."
        ),
        MetricInfo(
            MetricKeys.STRENGTH, "Strength", "Armory", "min/wk",
            Evidence.BAR_STRENGTH_WORST, Evidence.BAR_STRENGTH_BEST, { Evidence.STRENGTH_TARGET_MIN_WEEK },
            "Strength minutes only help. 40 a week is the target, and more than 120 adds nothing. Only logged workouts count.",
            "Minutes of logged strength sessions, as a rolling 7-day total."
        ),
        MetricInfo(
            MetricKeys.VO2MAX, "VO2max", "Sanctum", "ml/kg/min",
            Evidence.BAR_VO2_WORST, Evidence.BAR_VO2_BEST, { age -> targetVo2Max(age, isMale = true) },
            "How well your body uses oxygen. It is the strongest single sign in the model.",
            "Median of run readings in the last 90 days (at least 2). With no recent runs it is estimated from resting heart rate and activity, and counts for less.",
            decimals = 0
        ),
        MetricInfo(
            MetricKeys.RESTING_HR, "Resting heart rate", "Pulse Crypt", "bpm",
            Evidence.BAR_RHR_WORST, Evidence.BAR_RHR_BEST, { Evidence.RHR_TARGET_MALE_BPM },
            "Your lowest heart rate while asleep. Lower subtracts years.",
            "Lowest 5-minute average heart rate inside each night's sleep. Card shows the median of the last 14 nights."
        ),
        MetricInfo(
            MetricKeys.LEAN_MASS, "Lean mass", "Crucible", "%",
            Evidence.BAR_LEAN_WORST_PCT, Evidence.BAR_LEAN_BEST_PCT, { Evidence.LEAN_MASS_TARGET_MALE_PCT },
            "The share of your body that is not fat, from the watch's body scan. The scan is noisy, so a median is used.",
            "Morning body-scan readings. Card shows the median of the last 30 days.", decimals = 1
        )
    )

    private val byKey = all.associateBy { it.key }

    fun of(key: String): MetricInfo? = byKey[key]
}
