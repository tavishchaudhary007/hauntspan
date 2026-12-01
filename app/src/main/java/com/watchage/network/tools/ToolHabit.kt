package com.watchage.network.tools

import com.watchage.data.db.HealthSnapshot
import com.watchage.engine.HabitAverages
import com.watchage.engine.MetricKeys

/**
 * Every Ghost Doctor tool limit in one place (spec ghost-doctor-tools GDT-2). Realistic ranges clamp
 * what_if values; one improvement step per habit drives best_next_step.
 */
object ToolConstants {
    /** At most this many tool calls per user message (GDT-1.4). */
    const val MAX_TOOL_CALLS = 5
    /** Model turns per user message, a safety stop for the loop. */
    const val MAX_ROUNDS = 7
    const val HISTORY_MAX_DAYS = 90
    const val HISTORY_MIN_DAYS = 7
    /** Weeks further back than this are refused by compare_weeks. */
    const val COMPARE_MAX_DAYS_BACK = 180
    /** A weekly trend smaller than this share of the mean is "flat". */
    const val FLAT_TREND_SHARE = 0.02
}

/**
 * The nine habits as the tools name them, with the engine key, unit, realistic range and one
 * improvement step (GDT-2.2, GDT-2.4). [lowerIsBetter]: the step goes down (resting HR, body fat).
 */
enum class ToolHabit(
    val id: String,
    val metricKey: String,
    val label: String,
    val unit: String,
    val min: Double,
    val max: Double,
    val step: Double,
    val lowerIsBetter: Boolean = false
) {
    SLEEP_DURATION("sleep_duration", MetricKeys.SLEEP_DURATION, "Sleep duration", "h", 3.0, 12.0, 0.5),
    SLEEP_CONSISTENCY("sleep_consistency", MetricKeys.SLEEP_CONSISTENCY, "Sleep consistency", "SRI", 0.0, 100.0, 5.0),
    RESTING_HR("resting_hr", MetricKeys.RESTING_HR, "Resting heart rate", "bpm", 35.0, 110.0, 3.0, lowerIsBetter = true),
    VO2MAX("vo2max", MetricKeys.VO2MAX, "VO2max", "ml/kg/min", 15.0, 80.0, 2.0),
    ZONE45_MINUTES("zone45_minutes", MetricKeys.HR_ZONES_HIGH, "Zone 4 to 5 minutes", "min/week", 0.0, 300.0, 20.0),
    ZONE13_MINUTES("zone13_minutes", MetricKeys.HR_ZONES_LOW, "Zone 1 to 3 minutes", "min/week", 0.0, 1000.0, 30.0),
    STRENGTH("strength", MetricKeys.STRENGTH, "Strength", "min/week", 0.0, 600.0, 30.0),
    BODY_FAT("body_fat", MetricKeys.LEAN_MASS, "Body fat", "%", 4.0, 60.0, 2.0, lowerIsBetter = true),
    STEPS("steps", MetricKeys.STEPS, "Steps", "steps/day", 0.0, 40000.0, 2000.0);

    /** The step in words: "+30 min sleep", "-3 bpm resting heart rate". */
    val stepText: String
        get() = (if (lowerIsBetter) "-" else "+") + fmt(step) + " " + unit + " " + label.lowercase()

    /** The value in this habit's own unit, from the engine's averages. Body fat = 100 - lean %. */
    fun read(a: HabitAverages): Double? = when (this) {
        SLEEP_DURATION -> a.sleepDurationHours
        SLEEP_CONSISTENCY -> a.sleepRegularityIndex
        RESTING_HR -> a.restingHrBpm
        VO2MAX -> a.vo2MaxMlKgMin
        ZONE45_MINUTES -> a.zonesHighMinPerWeek
        ZONE13_MINUTES -> a.zonesLowMinPerWeek
        STRENGTH -> a.strengthMinPerWeek
        BODY_FAT -> a.leanMassFraction?.let { 100.0 - leanPct(it) }
        STEPS -> a.stepsPerDay
    }

    /** [a] with this habit set to [v] (own unit). Body fat is stored as a lean fraction. */
    fun write(a: HabitAverages, v: Double): HabitAverages = when (this) {
        SLEEP_DURATION -> a.copy(sleepDurationHours = v)
        SLEEP_CONSISTENCY -> a.copy(sleepRegularityIndex = v)
        RESTING_HR -> a.copy(restingHrBpm = v)
        VO2MAX -> a.copy(vo2MaxMlKgMin = v)
        ZONE45_MINUTES -> a.copy(zonesHighMinPerWeek = v)
        ZONE13_MINUTES -> a.copy(zonesLowMinPerWeek = v)
        STRENGTH -> a.copy(strengthMinPerWeek = v)
        BODY_FAT -> a.copy(leanMassFraction = 1.0 - v / 100.0)
        STEPS -> a.copy(stepsPerDay = v)
    }

    /** One day's value for weekly averages: the per-day field, else the stored window value. */
    fun day(s: HealthSnapshot): Double? = when (this) {
        SLEEP_DURATION -> s.sleepNightHours ?: s.sleepDurationHours
        SLEEP_CONSISTENCY -> s.sriRolling14 ?: s.sleepRegularityIndex
        RESTING_HR -> s.sleepRhrBpm ?: s.restingHrBpm
        VO2MAX -> s.vo2RunDay ?: s.vo2MaxMlKgMin
        BODY_FAT -> (s.leanMassDay ?: s.leanMassFraction)?.let { 100.0 - leanPct(it) }
        STEPS -> s.stepsPerDay
        // Minute habits are weekly totals; see [weekly].
        ZONE45_MINUTES -> s.zonesHighMinDay
        ZONE13_MINUTES -> s.zonesLowMinDay
        STRENGTH -> s.strengthMinDay
    }

    private val isWeeklyMinutes: Boolean get() = this == ZONE45_MINUTES || this == ZONE13_MINUTES || this == STRENGTH

    /**
     * The habit over one week of snapshots, in its own unit, or null when the week has no data for it.
     * Minute habits: the sum of the day minutes, else the mean of the stored weekly value.
     */
    fun weekly(week: List<HealthSnapshot>): Double? {
        if (isWeeklyMinutes) {
            val days = week.mapNotNull { day(it) }
            if (days.isNotEmpty()) return days.sum()
            val stored = week.mapNotNull {
                when (this) {
                    ZONE45_MINUTES -> it.hrZonesHighMinPerWeek
                    ZONE13_MINUTES -> it.hrZonesLowMinPerWeek
                    else -> it.strengthMinPerWeek
                }
            }
            return if (stored.isEmpty()) null else stored.average()
        }
        val values = week.mapNotNull { day(it) }
        return if (values.isEmpty()) null else values.average()
    }

    fun clamp(v: Double): Double = v.coerceIn(min, max)

    companion object {
        val IDS: List<String> = entries.map { it.id }
        fun of(id: String?): ToolHabit? = entries.firstOrNull { it.id == id }
        fun forMetric(key: String): ToolHabit? = entries.firstOrNull { it.metricKey == key }
        /** Lean mass may be stored as a fraction (0.82) or a percentage (82). */
        fun leanPct(v: Double): Double = if (v <= 1.0) v * 100.0 else v
        fun fmt(v: Double): String =
            if (v == Math.rint(v)) String.format(java.util.Locale.US, "%,d", v.toLong()) else String.format(java.util.Locale.US, "%.1f", v)
    }
}
