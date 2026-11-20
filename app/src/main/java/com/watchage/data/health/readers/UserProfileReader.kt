package com.watchage.data.health.readers

import com.samsung.android.sdk.healthdata.HealthConstants
import com.samsung.android.sdk.healthdata.HealthDataResolver
import com.samsung.android.sdk.healthdata.HealthDataStore
import java.time.LocalDate
import java.time.Period
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

data class UserProfileData(
    val chronologicalAgeYears: Double?,
    val heightCm: Double?,
    val weightKg: Double?
)

class UserProfileReader(private val store: HealthDataStore) {

    suspend fun read(): UserProfileData = suspendCancellableCoroutine { cont ->
        val resolver = HealthDataResolver(store, null)
        val request = HealthDataResolver.ReadRequest.Builder()
            .setDataType(HealthConstants.UserProfile.HEALTH_DATA_TYPE)
            .build()

        var age: Double? = null
        var height: Double? = null
        var weight: Double? = null

        try {
            resolver.read(request).setResultListener { result ->
                result.use { r ->
                    if (r.count > 0) {
                        val it = r.iterator()
                        if (it.hasNext()) {
                            val row = it.next()
                            val birthDateStr = runCatching {
                                row.getString(HealthConstants.UserProfile.DATE_OF_BIRTH)
                            }.getOrNull()
                            if (birthDateStr != null) {
                                age = runCatching {
                                    val birth = LocalDate.parse(birthDateStr)
                                    Period.between(birth, LocalDate.now()).years.toDouble()
                                }.getOrNull()
                            }
                            height = runCatching {
                                row.getDouble(HealthConstants.UserProfile.HEIGHT).takeIf { it > 0 }
                            }.getOrNull()
                            weight = runCatching {
                                row.getDouble(HealthConstants.UserProfile.WEIGHT).takeIf { it > 0 }
                            }.getOrNull()
                        }
                    }
                }
                cont.resume(UserProfileData(age, height, weight))
            }
        } catch (e: Exception) {
            cont.resume(UserProfileData(null, null, null))
        }
    }
}
