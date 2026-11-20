package com.watchage.data.health.readers

import android.util.Log
import com.samsung.android.sdk.health.data.HealthDataStore
import com.samsung.android.sdk.health.data.request.DataType
import com.samsung.android.sdk.health.data.request.DataTypes
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.ZoneId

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
            val point = response.dataList.firstOrNull() ?: run {
                Log.d("UserProfileReader", "USER_PROFILE response empty")
                return UserProfileData()
            }

            val dob = runCatching { point.getValue(DataType.UserProfileDataType.DATE_OF_BIRTH) }.getOrNull()
            val gender = runCatching { point.getValue(DataType.UserProfileDataType.GENDER) }.getOrNull()
            val height = runCatching { point.getValue(DataType.UserProfileDataType.HEIGHT) }.getOrNull()
            val weight = runCatching { point.getValue(DataType.UserProfileDataType.WEIGHT) }.getOrNull()

            Log.d("UserProfileReader", "Raw Samsung Health profile: dob='$dob', gender=$gender, height=$height, weight=$weight")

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
            Log.e("UserProfileReader", "Failed to read user profile", e)
            UserProfileData()
        }
    }

    private fun parseAgeFromDob(dob: String): Double? {
        return try {
            val clean = dob.trim().replace("/", "-").replace(".", "-")
            val birthDate = when {
                // ISO format: YYYY-MM-DD
                clean.contains("-") -> {
                    val parts = clean.split("-")
                    if (parts.size >= 3) {
                        if (parts[0].length == 4) {
                            LocalDate.of(parts[0].toInt(), parts[1].toInt(), parts[2].take(2).toInt())
                        } else {
                            LocalDate.of(parts[2].take(4).toInt(), parts[1].toInt(), parts[0].toInt())
                        }
                    } else LocalDate.parse(clean.take(10))
                }
                // Compact format: YYYYMMDD
                clean.length == 8 && clean.all { it.isDigit() } ->
                    LocalDate.of(clean.take(4).toInt(), clean.substring(4, 6).toInt(), clean.substring(6, 8).toInt())
                // Unix epoch millis or seconds
                clean.toLongOrNull() != null -> {
                    val ms = clean.toLong()
                    val instant = if (ms > 100_000_000_000L) Instant.ofEpochMilli(ms) else Instant.ofEpochSecond(ms)
                    instant.atZone(ZoneId.systemDefault()).toLocalDate()
                }
                else -> null
            } ?: return null

            val period = Period.between(birthDate, LocalDate.now())
            val age = period.years + (period.months / 12.0) + (period.days / 365.25)
            if (age in 5.0..120.0) age else null
        } catch (e: Exception) {
            Log.w("UserProfileReader", "Could not parse dob '$dob'", e)
            null
        }
    }
}
