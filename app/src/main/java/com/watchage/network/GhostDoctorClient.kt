package com.watchage.network

import com.google.gson.Gson
import com.watchage.BuildConfig
import com.watchage.engine.AgeResult
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

data class GhostDoctorResponse(val message: String)

data class GhostDoctorPayload(
    val age: Double,
    val range: String,
    val pace: Double,
    val perMetricYears: Map<String, Double>,
    val notableEvents: List<String>
)

@Singleton
class GhostDoctorClient @Inject constructor(
    private val httpClient: OkHttpClient
) {
    private val gson = Gson()
    private val json = "application/json; charset=utf-8".toMediaType()

    /**
     * Sends a weekly summary to the Ghost Doctor Lambda.
     * Returns the creepy narration string, or null on network failure.
     * Falls back to the offline template when the endpoint is unreachable.
     */
    fun fetchNarration(result: AgeResult.Computed): String? {
        if (BuildConfig.GHOST_DOCTOR_URL.isBlank()) {
            return offlineFallback()
        }
        val payload = GhostDoctorPayload(
            age = result.weeklyAge,
            range = "${result.rangeLow.format(1)}–${result.rangeHigh.format(1)}",
            pace = result.paceOfAging,
            perMetricYears = result.perMetricYears,
            notableEvents = result.notableEvents
        )
        val body = gson.toJson(payload).toRequestBody(json)
        val request = Request.Builder()
            .url(BuildConfig.GHOST_DOCTOR_URL)
            .post(body)
            .build()

        return try {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return offlineFallback()
                val responseBody = response.body?.string() ?: return offlineFallback()
                gson.fromJson(responseBody, GhostDoctorResponse::class.java).message
            }
        } catch (e: Exception) {
            offlineFallback()
        }
    }

    private fun offlineFallback(): String =
        "👻 The ghost-doctor's signal is lost in the mist… " +
        "Your data has been recorded in the Book of Ages. " +
        "Return when the veil lifts for a full reading."

    private fun Double.format(decimals: Int) = "%.${decimals}f".format(this)
}
