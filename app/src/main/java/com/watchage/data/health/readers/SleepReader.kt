package com.watchage.data.health.readers

import com.samsung.android.sdk.healthdata.HealthConstants
import com.samsung.android.sdk.healthdata.HealthDataResolver
import com.samsung.android.sdk.healthdata.HealthDataStore
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import java.util.concurrent.TimeUnit
import kotlin.math.abs

data class SleepData(
    /** Average sleep duration in hours over the queried window. */
    val avgDurationHours: Double?,
    /** Sleep Regularity Index [0–100] over the queried window. */
    val sleepRegularityIndex: Double?
)

class SleepReader(private val store: HealthDataStore) {

    /**
     * Reads sleep sessions in the last [windowDays] days and computes:
     *   • average nightly duration
     *   • Sleep Regularity Index (SRI) = 100 × (1 − mean(|Δbedtime|/720))
     *     where Δbedtime is the difference in minutes between consecutive nights,
     *     capped at 720 min (12 h). [Phillips et al. 2017]
     */
    suspend fun read(windowDays: Int = 21): SleepData = suspendCancellableCoroutine { cont ->
        val resolver = HealthDataResolver(store, null)
        val endMs = System.currentTimeMillis()
        val startMs = endMs - TimeUnit.DAYS.toMillis(windowDays.toLong())

        val request = HealthDataResolver.ReadRequest.Builder()
            .setDataType(HealthConstants.Sleep.HEALTH_DATA_TYPE)
            .setLocalTimeRange(
                HealthConstants.Sleep.START_TIME,
                HealthConstants.Sleep.TIME_OFFSET,
                startMs,
                endMs
            )
            .build()

        try {
            resolver.read(request).setResultListener { result ->
                result.use { r ->
                    val sessions = mutableListOf<Pair<Long, Long>>() // startMs, endMs
                    val it = r.iterator()
                    while (it.hasNext()) {
                        val row = it.next()
                        val start = runCatching { row.getLong(HealthConstants.Sleep.START_TIME) }.getOrNull() ?: continue
                        val end = runCatching { row.getLong(HealthConstants.Sleep.END_TIME) }.getOrNull() ?: continue
                        if (end > start) sessions.add(start to end)
                    }

                    if (sessions.isEmpty()) {
                        cont.resume(SleepData(null, null))
                        return@setResultListener
                    }

                    val durations = sessions.map { (s, e) -> (e - s) / 3_600_000.0 }
                    val avgDuration = durations.average()

                    // SRI: compare consecutive bedtimes
                    val bedtimes = sessions.sortedBy { it.first }.map { it.first }
                    val sri = if (bedtimes.size < 2) {
                        100.0 // single night — perfectly consistent by definition
                    } else {
                        val deltas = bedtimes.zipWithNext { a, b ->
                            // Normalise to minutes within a day cycle
                            val diffMin = abs((b - a) % TimeUnit.DAYS.toMillis(1)) / 60_000.0
                            minOf(diffMin, 720.0) // cap at 12 h
                        }
                        100.0 * (1.0 - deltas.average() / 720.0)
                    }

                    cont.resume(SleepData(avgDuration.takeIf { it > 0 }, sri.coerceIn(0.0, 100.0)))
                }
            }
        } catch (e: Exception) {
            cont.resume(SleepData(null, null))
        }
    }
}
