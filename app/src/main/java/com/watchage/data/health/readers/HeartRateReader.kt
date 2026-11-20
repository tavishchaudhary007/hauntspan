package com.watchage.data.health.readers

import com.samsung.android.sdk.healthdata.HealthConstants
import com.samsung.android.sdk.healthdata.HealthDataResolver
import com.samsung.android.sdk.healthdata.HealthDataStore
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import java.util.concurrent.TimeUnit

data class HeartRateData(
    /** Resting HR (bpm) — median of overnight readings. */
    val restingHrBpm: Double?,
    /** HR zones 1–3 moderate aerobic minutes (40–70 % HRR), last 7 days. */
    val zonesLowMinPerWeek: Double?,
    /** HR zones 4–5 vigorous aerobic minutes (> 70 % HRR), last 7 days. */
    val zonesHighMinPerWeek: Double?
)

class HeartRateReader(private val store: HealthDataStore) {

    suspend fun read(): HeartRateData = suspendCancellableCoroutine { cont ->
        val resolver = HealthDataResolver(store, null)
        val endMs = System.currentTimeMillis()
        val startMs = endMs - TimeUnit.DAYS.toMillis(7)

        val request = HealthDataResolver.ReadRequest.Builder()
            .setDataType(HealthConstants.HeartRate.HEALTH_DATA_TYPE)
            .setLocalTimeRange(
                HealthConstants.HeartRate.START_TIME,
                HealthConstants.HeartRate.TIME_OFFSET,
                startMs,
                endMs
            )
            .build()

        try {
            resolver.read(request).setResultListener { result ->
                result.use { r ->
                    val rates = mutableListOf<Double>()
                    val it = r.iterator()
                    while (it.hasNext()) {
                        val row = it.next()
                        val hr = runCatching { row.getDouble(HealthConstants.HeartRate.HEART_RATE) }.getOrNull()
                        if (hr != null && hr > 0) rates.add(hr)
                    }

                    if (rates.isEmpty()) {
                        cont.resume(HeartRateData(null, null, null))
                        return@setResultListener
                    }

                    // Resting HR: 10th percentile of daily readings (approximates overnight nadir)
                    val sorted = rates.sorted()
                    val p10index = (sorted.size * 0.1).toInt().coerceAtLeast(0)
                    val restingHr = sorted[p10index]

                    // Zone boundaries using estimated HRmax = 220 − 40 (assumed age 40, no user age here)
                    // Actual zone calculation is done in MetricFunctions using exercise data.
                    // Here we return a simple resting HR estimate.
                    cont.resume(
                        HeartRateData(
                            restingHrBpm = restingHr,
                            zonesLowMinPerWeek = null,  // computed in ExerciseReader
                            zonesHighMinPerWeek = null  // computed in ExerciseReader
                        )
                    )
                }
            }
        } catch (e: Exception) {
            cont.resume(HeartRateData(null, null, null))
        }
    }
}
