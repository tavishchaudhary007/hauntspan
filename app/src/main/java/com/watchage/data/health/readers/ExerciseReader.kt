package com.watchage.data.health.readers

import com.samsung.android.sdk.health.data.HealthDataStore
import com.samsung.android.sdk.health.data.data.entries.ExerciseSession
import com.samsung.android.sdk.health.data.request.DataType
import com.samsung.android.sdk.health.data.request.DataTypes
import com.samsung.android.sdk.health.data.request.InstantTimeFilter
import com.samsung.android.sdk.health.data.request.Ordering
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.math.max

data class ExerciseData(
    val vo2MaxMlKgMin: Double? = null,
    val isVo2MaxStale: Boolean = false,
    val zonesLowMinPerWeek: Double? = null,
    val zonesHighMinPerWeek: Double? = null,
    val strengthMinPerWeek: Double? = null,
    val hrMaxBpm: Double? = null,
    val outdoorRunsCount: Int = 0
)

/**
 * Reads exercise sessions from Samsung Health Data SDK v1.1.0 and computes
 * VO2max, strength training minutes/week, HRmax, and Karvonen HR zones 1–3 and 4–5.
 */
class ExerciseReader(private val store: HealthDataStore) {

    suspend fun read(
        chronologicalAge: Double = 40.0,
        restingHrBpm: Double? = 60.0
    ): ExerciseData {
        return try {
            val now = Instant.now()
            // 90 days for VO2max per SPEC Sec 8.1
            val startInstant90d = now.minus(90, ChronoUnit.DAYS)
            val startInstant28d = now.minus(28, ChronoUnit.DAYS)

            val request = DataTypes.EXERCISE.readDataRequestBuilder
                .setInstantTimeFilter(InstantTimeFilter.of(startInstant90d, now))
                .setOrdering(Ordering.DESC)
                .build()

            val response = store.readData(request)
            val allSessions = mutableListOf<ExerciseSession>()

            for (point in response.dataList) {
                val sessions = runCatching { point.getValue(DataType.ExerciseType.SESSIONS) }.getOrNull()
                if (!sessions.isNullOrEmpty()) {
                    allSessions.addAll(sessions)
                }
            }

            if (allSessions.isEmpty()) {
                val tanakaHrMax = 208.0 - 0.7 * chronologicalAge
                return ExerciseData(hrMaxBpm = tanakaHrMax)
            }

            // 1. VO2max from outdoor runs in last 90 days (SPEC Sec 8.1: >=2 readings; flag stale if no run in ~60 days)
            val runTypes = setOf(
                DataType.ExerciseType.PredefinedExerciseType.RUNNING,
                DataType.ExerciseType.PredefinedExerciseType.TRACK_RUNNING
            )
            val runSessions = allSessions.filter { it.exerciseType in runTypes }
            val vo2Readings = runSessions.mapNotNull { it.vo2Max?.toDouble() }.filter { it > 10.0 && it < 90.0 }

            val medianVo2 = if (vo2Readings.size >= 2) {
                val sorted = vo2Readings.sorted()
                val mid = sorted.size / 2
                if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2.0 else sorted[mid]
            } else null

            val sixtyDaysAgo = now.minus(60, ChronoUnit.DAYS)
            val isVo2Stale = runSessions.none { it.startTime >= sixtyDaysAgo }

            // 2. HRmax = max(Tanaka 208 - 0.7*age, highest sustained workout HR) (SPEC Sec 8.1)
            val tanakaHrMax = 208.0 - 0.7 * chronologicalAge
            val highestWorkoutHr = allSessions.mapNotNull { it.maxHeartRate?.toDouble() }
                .filter { it < 230.0 }
                .maxOrNull() ?: 0.0
            val effectiveHrMax = max(tanakaHrMax, highestWorkoutHr)

            // 3. Last 4 weeks (28 days) for strength and HR zones (SPEC Sec 2.4, 2.5, 7.2)
            val sessions28d = allSessions.filter { it.startTime >= startInstant28d }

            val strengthTypes = setOf(
                DataType.ExerciseType.PredefinedExerciseType.WEIGHT_MACHINE,
                DataType.ExerciseType.PredefinedExerciseType.PUSH_UPS,
                DataType.ExerciseType.PredefinedExerciseType.PULL_UPS,
                DataType.ExerciseType.PredefinedExerciseType.SIT_UPS,
                DataType.ExerciseType.PredefinedExerciseType.CIRCUIT_TRAINING,
                DataType.ExerciseType.PredefinedExerciseType.PILATES,
                DataType.ExerciseType.PredefinedExerciseType.YOGA,
                DataType.ExerciseType.PredefinedExerciseType.STRETCHING
            )

            var totalStrengthMinutes28d = 0.0
            var totalZoneLowMinutes28d = 0.0
            var totalZoneHighMinutes28d = 0.0

            val rhr = restingHrBpm ?: 60.0
            val hrReserve = max(20.0, effectiveHrMax - rhr)

            for (session in sessions28d) {
                val durationMin = session.duration.toMinutes().toDouble()
                val title = session.customTitle?.lowercase() ?: ""

                // Strength check
                val isStrength = session.exerciseType in strengthTypes ||
                        title.contains("strength") || title.contains("weight") ||
                        title.contains("gym") || title.contains("hiit") ||
                        title.contains("squat") || title.contains("bench")

                if (isStrength) {
                    totalStrengthMinutes28d += durationMin
                }

                // HR zones from Karvonen (HRR):
                // Z1-3 (moderate, 40-80% HRR)
                // Z4-5 (vigorous, >= 80% HRR)
                val meanHr = session.meanHeartRate?.toDouble()
                if (meanHr != null && meanHr > rhr) {
                    val hrrPct = (meanHr - rhr) / hrReserve
                    when {
                        hrrPct >= 0.80 -> totalZoneHighMinutes28d += durationMin
                        hrrPct >= 0.40 -> totalZoneLowMinutes28d += durationMin
                    }
                }
            }

            // Average per week over 4 weeks
            val strengthMinPerWeek = totalStrengthMinutes28d / 4.0
            val zonesLowMinPerWeek = totalZoneLowMinutes28d / 4.0
            val zonesHighMinPerWeek = totalZoneHighMinutes28d / 4.0

            ExerciseData(
                vo2MaxMlKgMin = medianVo2,
                isVo2MaxStale = isVo2Stale,
                zonesLowMinPerWeek = zonesLowMinPerWeek,
                zonesHighMinPerWeek = zonesHighMinPerWeek,
                strengthMinPerWeek = strengthMinPerWeek,
                hrMaxBpm = effectiveHrMax,
                outdoorRunsCount = runSessions.size
            )
        } catch (e: Exception) {
            ExerciseData()
        }
    }
}
