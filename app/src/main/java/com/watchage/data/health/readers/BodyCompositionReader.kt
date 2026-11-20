package com.watchage.data.health.readers

import com.samsung.android.sdk.healthdata.HealthConstants
import com.samsung.android.sdk.healthdata.HealthDataResolver
import com.samsung.android.sdk.healthdata.HealthDataStore
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

data class BodyCompositionData(
    /** Body weight in kg. */
    val weightKg: Double?,
    /** Fat mass in kg. */
    val fatMassKg: Double?,
    /** Lean mass fraction (lean/total weight), range [0, 1]. */
    val leanMassFraction: Double?
)

class BodyCompositionReader(private val store: HealthDataStore) {

    suspend fun read(): BodyCompositionData = suspendCancellableCoroutine { cont ->
        val resolver = HealthDataResolver(store, null)
        val request = HealthDataResolver.ReadRequest.Builder()
            .setDataType(HealthConstants.BodyFatMass.HEALTH_DATA_TYPE)
            .setSort(HealthConstants.BodyFatMass.START_TIME, HealthDataResolver.SortOrder.DESC)
            .setResultCount(1)
            .build()

        try {
            resolver.read(request).setResultListener { result ->
                result.use { r ->
                    if (r.count == 0) {
                        cont.resume(BodyCompositionData(null, null, null))
                        return@setResultListener
                    }
                    val it = r.iterator()
                    val row = it.next()
                    val fatMass = runCatching { row.getDouble(HealthConstants.BodyFatMass.FAT_MASS) }.getOrNull()
                    val weight = runCatching { row.getDouble(HealthConstants.BodyFatMass.BODY_WEIGHT) }.getOrNull()
                    val fraction = if (fatMass != null && weight != null && weight > 0) {
                        ((weight - fatMass) / weight).coerceIn(0.0, 1.0)
                    } else null
                    cont.resume(BodyCompositionData(weight, fatMass, fraction))
                }
            }
        } catch (e: Exception) {
            cont.resume(BodyCompositionData(null, null, null))
        }
    }
}
