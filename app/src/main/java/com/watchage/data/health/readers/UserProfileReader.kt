package com.watchage.data.health.readers

import com.samsung.android.sdk.health.data.HealthDataStore
import com.samsung.android.sdk.health.data.request.DataType
import com.samsung.android.sdk.health.data.request.DataTypes
import java.time.LocalDate
import java.time.Period

data class UserProfileData(
    val chronologicalAgeYears: Double? = null,
    val isMale: Boolean? = null,
    val heightCm: Float? = null,
    val weightKg: Float? = null,
    val dateOfBirth: String? = null
)

/**
 * Reads user profile from Samsung Health Data SDK v1.1.0 (read-only).
 */
class UserProfileReader(private val store: HealthDataStore) {

    suspend fun read(): UserProfileData {
        return try {
            val request = DataTypes.USER_PROFILE.readDataRequestBuilder.build()
            val response = store.readData(request)
            val point = response.dataList.firstOrNull() ?: return UserProfileData()

            val dob = runCatching { point.getValue(DataType.UserProfileDataType.DATE_OF_BIRTH) }.getOrNull()
            val gender = runCatching { point.getValue(DataType.UserProfileDataType.GENDER) }.getOrNull()
            val height = runCatching { point.getValue(DataType.UserProfileDataType.HEIGHT) }.getOrNull()
            val weight = runCatching { point.getValue(DataType.UserProfileDataType.WEIGHT) }.getOrNull()

            val isMale = when (gender) {
                DataType.UserProfileDataType.Gender.GENDER_MALE -> true
                DataType.UserProfileDataType.Gender.GENDER_FEMALE -> false
                else -> null
            }

            val ageYears = dob?.let { parseAgeFromDob(it) }

            UserProfileData(
                chronologicalAgeYears = ageYears,
                isMale = isMale,
                heightCm = height,
                weightKg = weight,
                dateOfBirth = dob
            )
        } catch (e: Exception) {
            UserProfileData()
        }
    }

    private fun parseAgeFromDob(dob: String): Double? {
        return try {
            val cleanDob = dob.trim()
            val birthDate = LocalDate.parse(cleanDob.take(10))
            val period = Period.between(birthDate, LocalDate.now())
            period.years + (period.months / 12.0) + (period.days / 365.25)
        } catch (e: Exception) {
            null
        }
    }
}
