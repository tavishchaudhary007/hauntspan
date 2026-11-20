package com.watchage.data.health.readers

import com.samsung.android.sdk.health.data.HealthDataStore
import com.samsung.android.sdk.health.data.data.HealthDataPoint
import com.samsung.android.sdk.health.data.request.DataType
import com.samsung.android.sdk.health.data.request.DataTypes
import com.samsung.android.sdk.health.data.request.InstantTimeFilter
import com.samsung.android.sdk.health.data.request.Ordering
import com.samsung.android.sdk.health.data.response.DataResponse
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.max
import kotlin.math.min

data class SleepData(
    val avgDurationHours: Double? = null,
    val sleepRegularityIndex: Double? = null,
    val validNightsCount: Int = 0
)

internal data class InternalSleepStage(
    val startTime: Instant,
    val endTime: Instant,
    val isAwake: Boolean
)

internal data class InternalSleepSession(
    val startTime: Instant,
    val endTime: Instant,
    val durationMillis: Long,
    val stages: List<InternalSleepStage>
)

/**
 * Reads sleep data and computes sleep duration (excluding AWAKE stages) and
 * Sleep Regularity Index (SRI) using Samsung Health Data SDK v1.1.0.
 */
class SleepReader(private val store: HealthDataStore) {

    suspend fun read(windowDays: Int = 14): SleepData {
        return try {
            val now = Instant.now()
            val startInstant = now.minus(windowDays.toLong(), ChronoUnit.DAYS).truncatedTo(ChronoUnit.DAYS)
            val request = DataTypes.SLEEP.readDataRequestBuilder
                .setInstantTimeFilter(InstantTimeFilter.of(startInstant, now))
                .setOrdering(Ordering.DESC)
                .build()

            val response: DataResponse<HealthDataPoint> = store.readData(request)
            val internalSessions = mutableListOf<InternalSleepSession>()

            for (point in response.dataList) {
                val sessions = runCatching { point.getValue(DataType.SleepType.SESSIONS) }.getOrNull()
                if (!sessions.isNullOrEmpty()) {
                    for (session in sessions) {
                        val sStart = session.startTime ?: continue
                        val sEnd = session.endTime ?: sStart
                        val sessionStages = session.stages
                        val internalStages = if (!sessionStages.isNullOrEmpty()) {
                            sessionStages.mapNotNull { stage ->
                                val stStart = stage.startTime ?: return@mapNotNull null
                                val stEnd = stage.endTime ?: return@mapNotNull null
                                InternalSleepStage(
                                    startTime = stStart,
                                    endTime = stEnd,
                                    isAwake = stage.stage == DataType.SleepType.StageType.AWAKE
                                )
                            }
                        } else emptyList()

                        val durationMs = session.duration?.toMillis() ?: Duration.between(sStart, sEnd).toMillis()

                        internalSessions.add(
                            InternalSleepSession(
                                startTime = sStart,
                                endTime = sEnd,
                                durationMillis = durationMs,
                                stages = internalStages
                            )
                        )
                    }
                } else {
                    val sStart = point.startTime ?: continue
                    val sEnd = point.endTime ?: sStart
                    val duration = Duration.between(sStart, sEnd).toMillis()
                    internalSessions.add(
                        InternalSleepSession(
                            startTime = sStart,
                            endTime = sEnd,
                            durationMillis = duration,
                            stages = emptyList()
                        )
                    )
                }
            }

            if (internalSessions.isEmpty()) {
                return SleepData()
            }

            // Duration calculation: asleep time per night, excluding AWAKE stages.
            // Data quality rule (SPEC Sec 4): ignore sessions < 3 h for duration.
            val sessionDurations = internalSessions.mapNotNull { session ->
                val asleepMillis = if (session.stages.isNotEmpty()) {
                    session.stages.filter { !it.isAwake }
                        .sumOf { Duration.between(it.startTime, it.endTime).toMillis() }
                } else {
                    session.durationMillis
                }
                val hours = asleepMillis / 3600000.0
                if (hours >= 3.0) hours else null
            }

            val medianDurationHours = if (sessionDurations.isNotEmpty()) {
                val sorted = sessionDurations.sorted()
                val mid = sorted.size / 2
                if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2.0 else sorted[mid]
            } else null

            // SRI calculation (SPEC Sec 2.6 & 8.1):
            val sri = computeSri(internalSessions, startInstant, windowDays)

            SleepData(
                avgDurationHours = medianDurationHours,
                sleepRegularityIndex = sri,
                validNightsCount = sessionDurations.size
            )
        } catch (e: Exception) {
            SleepData()
        }
    }

    /**
     * Reads daily sleep durations for each date over the last [windowDays].
     */
    suspend fun readDailySleepRange(windowDays: Int = 60): Map<LocalDate, Double> {
        return try {
            val now = Instant.now()
            val startInstant = now.minus(windowDays.toLong(), ChronoUnit.DAYS).truncatedTo(ChronoUnit.DAYS)
            val request = DataTypes.SLEEP.readDataRequestBuilder
                .setInstantTimeFilter(InstantTimeFilter.of(startInstant, now))
                .setOrdering(Ordering.DESC)
                .build()

            val response: DataResponse<HealthDataPoint> = store.readData(request)
            val dailyMap = mutableMapOf<LocalDate, Double>()

            for (point in response.dataList) {
                val sessions = runCatching { point.getValue(DataType.SleepType.SESSIONS) }.getOrNull()
                if (!sessions.isNullOrEmpty()) {
                    for (session in sessions) {
                        val sStart = session.startTime ?: continue
                        val sEnd = session.endTime ?: sStart
                        val date = sStart.atZone(ZoneId.systemDefault()).toLocalDate()
                        val sessionStages = session.stages
                        val asleepMillis = if (!sessionStages.isNullOrEmpty()) {
                            sessionStages.filter { it.stage != DataType.SleepType.StageType.AWAKE }
                                .sumOf {
                                    val stStart = it.startTime ?: return@sumOf 0L
                                    val stEnd = it.endTime ?: return@sumOf 0L
                                    Duration.between(stStart, stEnd).toMillis()
                                }
                        } else {
                            session.duration?.toMillis() ?: Duration.between(sStart, sEnd).toMillis()
                        }
                        val hours = asleepMillis / 3600000.0
                        if (hours >= 1.0) {
                            dailyMap[date] = (dailyMap[date] ?: 0.0) + hours
                        }
                    }
                } else {
                    val sStart = point.startTime ?: continue
                    val sEnd = point.endTime ?: sStart
                    val date = sStart.atZone(ZoneId.systemDefault()).toLocalDate()
                    val duration = Duration.between(sStart, sEnd).toMillis()
                    val hours = duration / 3600000.0
                    if (hours >= 1.0) {
                        dailyMap[date] = (dailyMap[date] ?: 0.0) + hours
                    }
                }
            }
            dailyMap
        } catch (e: Exception) {
            emptyMap()
        }
    }

    private fun computeSri(sessions: List<InternalSleepSession>, startInstant: Instant, windowDays: Int): Double? {
        val totalMinutes = windowDays * 24 * 60
        val sleepMinutes = BooleanArray(totalMinutes)

        for (session in sessions) {
            if (session.stages.isNotEmpty()) {
                for (stage in session.stages) {
                    if (!stage.isAwake) {
                        val startMin = ChronoUnit.MINUTES.between(startInstant, stage.startTime).toInt()
                        val endMin = ChronoUnit.MINUTES.between(startInstant, stage.endTime).toInt()
                        val clampedStart = max(0, min(totalMinutes, startMin))
                        val clampedEnd = max(0, min(totalMinutes, endMin))
                        for (m in clampedStart until clampedEnd) {
                            sleepMinutes[m] = true
                        }
                    }
                }
            } else {
                val startMin = ChronoUnit.MINUTES.between(startInstant, session.startTime).toInt()
                val endMin = ChronoUnit.MINUTES.between(startInstant, session.endTime).toInt()
                val clampedStart = max(0, min(totalMinutes, startMin))
                val clampedEnd = max(0, min(totalMinutes, endMin))
                for (m in clampedStart until clampedEnd) {
                    sleepMinutes[m] = true
                }
            }
        }

        val minutesInDay = 24 * 60
        val totalPairs = totalMinutes - minutesInDay
        if (totalPairs <= 0) return null

        var matches = 0
        for (t in 0 until totalPairs) {
            if (sleepMinutes[t] == sleepMinutes[t + minutesInDay]) {
                matches++
            }
        }

        val p = matches.toDouble() / totalPairs.toDouble()
        val rawSri = 200.0 * p - 100.0
        return rawSri.coerceIn(0.0, 100.0)
    }
}
