package com.watchage.data.health.readers

import com.samsung.android.sdk.health.data.HealthDataStore
import com.samsung.android.sdk.health.data.data.HealthDataPoint
import com.samsung.android.sdk.health.data.device.DeviceGroup
import com.samsung.android.sdk.health.data.request.DataType
import com.samsung.android.sdk.health.data.request.DataTypes
import com.samsung.android.sdk.health.data.request.InstantTimeFilter
import com.samsung.android.sdk.health.data.request.Ordering
import com.samsung.android.sdk.health.data.request.ReadSourceFilter
import com.samsung.android.sdk.health.data.response.DataResponse
import com.watchage.engine.HrReading
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.max

data class HeartRateData(
    val restingHrBpm: Double? = null,
    val validNightsCount: Int = 0,
    val has10hCoverageToday: Boolean = false,
    val zonesLowMinPerWeek: Double? = null,
    val zonesHighMinPerWeek: Double? = null
)

internal data class InternalHeartRate(
    val heartRate: Float,
    val startTime: Instant,
    val endTime: Instant
)

/**
 * Reads heart rate series from Samsung Health Data SDK v1.1.0, filtered to WATCH,
 * computes rolling 5-min sleeping RHR, coverage, and detects night spikes.
 */
class HeartRateReader(private val store: HealthDataStore) {

    suspend fun read(
        sleepSessions: List<Pair<Instant, Instant>> = emptyList(),
        windowDays: Int = 14,
        chronologicalAge: Double = 40.0
    ): HeartRateData {
        return try {
            val now = Instant.now()
            val startInstant = now.minus(windowDays.toLong(), ChronoUnit.DAYS).truncatedTo(ChronoUnit.DAYS)
            val todayStart = now.truncatedTo(ChronoUnit.DAYS)

            val request = DataTypes.HEART_RATE.readDataRequestBuilder
                .setInstantTimeFilter(InstantTimeFilter.of(startInstant, now))
                .setSourceFilter(ReadSourceFilter.fromDeviceType(DeviceGroup.WATCH))
                .setOrdering(Ordering.DESC)
                .build()

            val response: DataResponse<HealthDataPoint> = store.readData(request)
            val allSamples = mutableListOf<InternalHeartRate>()

            for (point in response.dataList) {
                val series = runCatching { point.getValue(DataType.HeartRateType.SERIES_DATA) }.getOrNull()
                if (!series.isNullOrEmpty()) {
                    for (item in series) {
                        val sStart = item.startTime ?: continue
                        val sEnd = item.endTime ?: sStart
                        allSamples.add(
                            InternalHeartRate(
                                heartRate = item.heartRate,
                                startTime = sStart,
                                endTime = sEnd
                            )
                        )
                    }
                } else {
                    val hr = runCatching { point.getValue(DataType.HeartRateType.HEART_RATE) }.getOrNull()
                    val pStart = point.startTime
                    val pEnd = point.endTime ?: pStart
                    if (hr != null && hr > 0f && pStart != null) {
                        allSamples.add(
                            InternalHeartRate(
                                heartRate = hr,
                                startTime = pStart,
                                endTime = pEnd
                            )
                        )
                    }
                }
            }

            if (allSamples.isEmpty()) {
                return HeartRateData()
            }

            // 1. Daily coverage for today (SPEC Sec 4: >= 10 h coverage required)
            val todaySamples = allSamples.filter { it.startTime >= todayStart }
            val todayCoverageMillis = todaySamples.sumOf {
                max(0L, Duration.between(it.startTime, it.endTime).toMillis())
            }
            val has10hCoverageToday = todayCoverageMillis >= 10L * 3600L * 1000L

            // 2. Sleeping RHR: for each night, lowest rolling 5-min mean HR inside sleep session (SPEC Sec 2.2)
            val nightRhrs = mutableListOf<Double>()

            for ((sleepStart, sleepEnd) in sleepSessions) {
                val sleepHrSamples = allSamples.filter { it.startTime >= sleepStart && it.endTime <= sleepEnd }
                    .sortedBy { it.startTime }

                if (sleepHrSamples.size >= 5) {
                    val lowest5MinMean = computeLowestRolling5MinHr(sleepHrSamples, sleepStart, sleepEnd)
                    if (lowest5MinMean != null && lowest5MinMean in 28.0..120.0) {
                        nightRhrs.add(lowest5MinMean)


                    }
                }
            }

            // Fallback: estimate from lowest nighttime samples (01:00 to 05:00)
            if (nightRhrs.isEmpty()) {
                val nightSamples = allSamples.filter { sample ->
                    val hour = sample.startTime.atZone(ZoneId.systemDefault()).hour
                    hour in 1..5 && sample.heartRate in 28f..120f
                }
                if (nightSamples.isNotEmpty()) {
                    val sortedHrs = nightSamples.map { it.heartRate.toDouble() }.sorted()
                    val p10 = sortedHrs[(sortedHrs.size * 0.10).toInt()]
                    nightRhrs.add(p10)
                }
            }

            val medianRhr = if (nightRhrs.isNotEmpty()) {
                val sorted = nightRhrs.sorted()
                val mid = sorted.size / 2
                if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2.0 else sorted[mid]
            } else null

            HeartRateData(
                restingHrBpm = medianRhr,
                validNightsCount = nightRhrs.size,
                has10hCoverageToday = has10hCoverageToday,
                zonesLowMinPerWeek = null,
                zonesHighMinPerWeek = null
            )
        } catch (e: Exception) {
            HeartRateData()
        }
    }

    /**
     * Raw readings between [start] and [end] (watch only). No analysis here: the engine
     * (NightSpikes) finds spikes and the night's lowest mean from these.
     */
    suspend fun readRange(start: Instant, end: Instant): List<HrReading> {
        return try {
            val request = DataTypes.HEART_RATE.readDataRequestBuilder
                .setInstantTimeFilter(InstantTimeFilter.of(start, end))
                .setSourceFilter(ReadSourceFilter.fromDeviceType(DeviceGroup.WATCH))
                .setOrdering(Ordering.ASC)
                .build()
            val response: DataResponse<HealthDataPoint> = store.readData(request)
            val out = mutableListOf<HrReading>()
            for (point in response.dataList) {
                val series = runCatching { point.getValue(DataType.HeartRateType.SERIES_DATA) }.getOrNull()
                if (!series.isNullOrEmpty()) {
                    for (item in series) {
                        val t = item.startTime ?: continue
                        out.add(HrReading(t, item.heartRate))
                    }
                } else {
                    val hr = runCatching { point.getValue(DataType.HeartRateType.HEART_RATE) }.getOrNull()
                    val t = point.startTime
                    if (hr != null && hr > 0f && t != null) out.add(HrReading(t, hr))
                }
            }
            out
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun computeLowestRolling5MinHr(
        samples: List<InternalHeartRate>,
        start: Instant,
        end: Instant
    ): Double? {
        val windowSeconds = 300L
        val stepSeconds = 60L
        var minMean: Double? = null
        var windowStart = start

        while (windowStart.plusSeconds(windowSeconds) <= end) {
            val windowEnd = windowStart.plusSeconds(windowSeconds)
            val inWindow = samples.filter { it.startTime >= windowStart && it.startTime < windowEnd }
            if (inWindow.isNotEmpty()) {
                val mean = inWindow.map { it.heartRate.toDouble() }.average()
                if (minMean == null || mean < minMean) {
                    minMean = mean
                }
            }
            windowStart = windowStart.plusSeconds(stepSeconds)
        }
        return minMean
    }
}
