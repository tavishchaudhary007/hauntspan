package com.watchage.engine

import com.watchage.Evidence
import com.watchage.data.db.HealthSnapshot
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** How stale each room's data is, for the cobweb on its card. Pure Kotlin. Display only: the age model never reads it. */
object MetricFreshness {

    private val SLOW = setOf(MetricKeys.VO2MAX, MetricKeys.LEAN_MASS)

    /** The raw reading for one day (not a rolling total), so a 7-day total does not hide a gap. */
    private fun raw(key: String, s: HealthSnapshot): Double? = when (key) {
        MetricKeys.SLEEP_DURATION -> s.sleepNightHours
        MetricKeys.SLEEP_CONSISTENCY -> s.sriRolling14
        MetricKeys.STEPS -> s.stepsPerDay
        MetricKeys.RESTING_HR -> s.sleepRhrBpm
        MetricKeys.HR_ZONES_LOW -> s.zonesLowMinDay
        MetricKeys.HR_ZONES_HIGH -> s.zonesHighMinDay
        MetricKeys.STRENGTH -> s.strengthMinDay
        MetricKeys.VO2MAX -> s.vo2RunDay
        MetricKeys.LEAN_MASS -> s.leanMassDay
        else -> null
    }

    /** Whole days from the newest real reading of [key] to [today]. Null when it never had one. */
    fun daysSinceData(key: String, snapshots: List<HealthSnapshot>, today: LocalDate): Int? {
        val newest = snapshots.filter { raw(key, it) != null }.maxOfOrNull { it.date } ?: return null
        val days = ChronoUnit.DAYS.between(LocalDate.parse(newest), today).toInt()
        return days.coerceAtLeast(0)
    }

    /** Days a metric may go without data before its card grows a web. */
    fun threshold(key: String): Int = if (key in SLOW) Evidence.COBWEB_AFTER_DAYS_SPARSE else Evidence.COBWEB_AFTER_DAYS

    /** True when [key] has had readings before, but none for at least its threshold in days. */
    fun isStale(key: String, snapshots: List<HealthSnapshot>, today: LocalDate): Boolean {
        val gap = daysSinceData(key, snapshots, today) ?: return false
        return gap >= threshold(key)
    }

    /** How many of the nine rooms are stale. */
    fun staleRooms(snapshots: List<HealthSnapshot>, today: LocalDate): Int =
        MetricKeys.ALL.count { isStale(it, snapshots, today) }

    /**
     * Cobweb level for the age numbers, 0 to 1. 0 when no room is stale. One stale room gives a small web,
     * and [Evidence.COBWEB_FULL_AT_ROOMS] or more give the full web.
     */
    fun stageLevel(staleRooms: Int): Float =
        if (staleRooms <= 0) 0f else (staleRooms.toFloat() / Evidence.COBWEB_FULL_AT_ROOMS).coerceIn(MIN_LEVEL, 1f)

    const val MIN_LEVEL = 0.25f

    /** "Today" for the gap: the phone's date, or the newest sample day in demo mode (the sample data is fixed in time). */
    fun today(snapshots: List<HealthSnapshot>, isDemo: Boolean): LocalDate =
        if (isDemo) snapshots.maxOfOrNull { it.date }?.let { LocalDate.parse(it) } ?: LocalDate.now() else LocalDate.now()
}
