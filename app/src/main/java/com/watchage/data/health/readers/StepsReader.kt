package com.watchage.data.health.readers

import com.samsung.android.sdk.healthdata.HealthConstants
import com.samsung.android.sdk.healthdata.HealthDataResolver
import com.samsung.android.sdk.healthdata.HealthDataStore
import com.samsung.android.sdk.healthdata.HealthDataUtil
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import java.util.concurrent.TimeUnit

class StepsReader(private val store: HealthDataStore) {

    /** Returns total steps for the given calendar day (epoch-ms start, 24h window). */
    suspend fun readStepsForDay(dayStartMs: Long): Double? = suspendCancellableCoroutine { cont ->
        val resolver = HealthDataResolver(store, null)
        val endMs = dayStartMs + TimeUnit.DAYS.toMillis(1)
        val request = HealthDataResolver.AggregateRequest.Builder()
            .setDataType(HealthConstants.StepCount.HEALTH_DATA_TYPE)
            .setLocalTimeRange(
                HealthConstants.StepCount.START_TIME,
                HealthConstants.StepCount.TIME_OFFSET,
                dayStartMs,
                endMs
            )
            .addFunction(
                HealthDataResolver.AggregateRequest.AggregateFunction.SUM,
                HealthConstants.StepCount.COUNT,
                "total_steps"
            )
            .build()

        try {
            resolver.aggregate(request).setResultListener { result ->
                result.use { r ->
                    val total = if (r.count > 0) {
                        val it = r.iterator()
                        if (it.hasNext()) runCatching { it.next().getDouble("total_steps") }.getOrNull()
                        else null
                    } else null
                    cont.resume(total)
                }
            }
        } catch (e: Exception) {
            cont.resume(null)
        }
    }
}
