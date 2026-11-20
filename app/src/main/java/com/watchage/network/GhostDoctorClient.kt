package com.watchage.network

import android.util.Log
import com.google.gson.Gson
import com.watchage.BuildConfig
import com.watchage.engine.AgeResult
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

data class GhostDoctorResponse(val message: String?)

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
     * Sends a weekly summary to the Ghost Doctor Lambda or local proxy.
     * Returns the creepy narration string from Gemini via the proxy,
     * or falls back to the rich dynamic offline template when unreachable.
     */
    fun fetchNarration(result: AgeResult.Computed): String {
        val url = BuildConfig.GHOST_DOCTOR_URL.trim()
        if (url.isBlank() || !url.startsWith("http")) {
            logD("GHOST_DOCTOR_URL is blank or not http ($url), using offline template")
            return offlineFallback(result)
        }

        val payload = GhostDoctorPayload(
            age = result.weeklyAge,
            range = "${result.rangeLow.format(1)}–${result.rangeHigh.format(1)}",
            pace = result.paceOfAging,
            perMetricYears = result.perMetricYears,
            notableEvents = result.notableEvents
        )

        return try {
            val body = gson.toJson(payload).toRequestBody(json)
            val request = Request.Builder()
                .url(url)
                .post(body)
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    logW("Ghost Doctor proxy returned HTTP ${response.code}")
                    return offlineFallback(result)
                }
                val responseBody = response.body?.string() ?: return offlineFallback(result)
                val parsed = gson.fromJson(responseBody, GhostDoctorResponse::class.java)
                parsed.message?.ifBlank { null } ?: offlineFallback(result)
            }
        } catch (e: Exception) {
            logW("Ghost Doctor network call failed ($url): ${e.message}", e)
            offlineFallback(result)
        }
    }

    /**
     * Spectral narration when the user is still calibrating (< 21 days of data).
     */
    fun fetchNarrationForInsufficient(result: AgeResult.Insufficient): String {
        return buildString {
            append("👻 The Ghost Doctor peers through the swirling fog:\n\n")
            append("\"Your manor is still undergoing calibration, mortal (${result.daysAvailable} of 21 required days recorded). The spirits cannot yet divine your biological age from the ether.\n\n")
            append("Walk the stones daily, rest when night falls, and wear your timepiece continuously. When 21 days have been inscribed in the Book of Ages, return for your full spectral consultation.\"\n\n")
            append("🕯 Tip: Toggle Demo Mode in the top bar to preview a fully calibrated reading.")
        }
    }

    /**
     * Rich dynamic offline template: narrates ONLY the computed numbers,
     * in an atmospheric, creepy-but-useful persona without diagnosing or inventing numbers.
     * Complies strictly with SPEC Section 8.4 and Section 5.
     */
    fun offlineFallback(result: AgeResult.Computed): String {
        val sortedMetrics = result.perMetricYears.entries.sortedBy { it.value }
        val bestMetric = sortedMetrics.firstOrNull { it.value < 0.0 }
        val worstMetric = sortedMetrics.lastOrNull { it.value > 0.0 }

        val bestDesc = if (bestMetric != null) {
            val key = bestMetric.key.lowercase()
            when {
                key.contains("rhr") || key.contains("heart") ->
                    "Your resting pulse beats as deep and calm as a crypt pendulum (-${(-bestMetric.value).format(1)} years)."
                key.contains("lean") || key.contains("mass") ->
                    "Your muscular mantle holds firm against time's decay, preserving ${(-bestMetric.value).format(1)} years of vitality."
                key.contains("vo2") || key.contains("fitness") ->
                    "Your aerobic lung capacity breathes youthful fire into the halls (-${(-bestMetric.value).format(1)} years)."
                key.contains("step") ->
                    "Your relentless stride across the grounds fends off the specters (-${(-bestMetric.value).format(1)} years)."
                key.contains("strength") ->
                    "Your iron-wrought sinews cast an unyielding shield (-${(-bestMetric.value).format(1)} years)."
                else ->
                    "Vigor lingers in your ${bestMetric.key} (-${(-bestMetric.value).format(1)} years)."
            }
        } else {
            "A faint pulse whispers through the darkened chambers."
        }

        val worstDesc = if (worstMetric != null) {
            val key = worstMetric.key.lowercase()
            when {
                key.contains("duration") ->
                    "Yet shadows lengthen in your bedchamber — deficient sleep burdens your frame with +${worstMetric.value.format(1)} years."
                key.contains("consistency") || key.contains("regularity") ->
                    "Erratic sleeping hours flicker like dying candles, taxing your vessel (+${worstMetric.value.format(1)} years)."
                key.contains("step") ->
                    "Your footsteps fall too infrequently upon the stones (+${worstMetric.value.format(1)} years)."
                key.contains("zone") ->
                    "The cardiovascular forge burns too cold in your hearth (+${worstMetric.value.format(1)} years)."
                else ->
                    "Take heed of your ${worstMetric.key}, which adds +${worstMetric.value.format(1)} years to your toll."
            }
        } else {
            "No dark afflictions weigh heavy upon your ledger today."
        }

        val paceDesc = when {
            result.paceOfAging > 1.10 -> "At an aging pace of ${result.paceOfAging.format(2)}×, the hourglass drains faster than the mortal calendar."
            result.paceOfAging < 0.90 -> "At a deliberate pace of ${result.paceOfAging.format(2)}×, you outpace the grim reaper's relentless scythe."
            else -> "Your temporal pace flows steady at ${result.paceOfAging.format(2)}×."
        }

        val notableStr = if (result.notableEvents.isNotEmpty()) {
            "\n\nOmens observed: " + result.notableEvents.joinToString("; ") + "."
        } else ""

        val tip = if (worstMetric != null) {
            val key = worstMetric.key.lowercase()
            when {
                key.contains("sleep") || key.contains("duration") ->
                    "Spectral Prescription: Retire to the crypt at a regular twilight hour to reclaim your stolen slumber."
                key.contains("step") ->
                    "Spectral Prescription: Haunt the corridors for at least 8,000 paces before the midnight chime."
                key.contains("zone") || key.contains("fitness") ->
                    "Spectral Prescription: Quicken your heart in the yard for 20 minutes to stir the vital embers."
                else ->
                    "Spectral Prescription: Guard your nightly resting heart rate to keep the spirits at bay."
            }
        } else {
            "Spectral Prescription: Tend to the embers of your daily discipline to keep the manor illuminated."
        }

        return buildString {
            append("👻 The Ghost Doctor peers through the spectral mist:\n\n")
            append("\"I have inspected your vital ledger, mortal. Your biological age measures ${result.weeklyAge.format(1)} years (range ${result.rangeLow.format(1)}–${result.rangeHigh.format(1)}). $paceDesc\n\n")
            append("$bestDesc $worstDesc\"$notableStr\n\n")
            append("🕯 $tip")
        }
    }

    private fun logD(msg: String) {
        runCatching { Log.d("GhostDoctorClient", msg) }
    }

    private fun logW(msg: String, e: Throwable? = null) {
        runCatching { Log.w("GhostDoctorClient", msg, e) }
    }

    private fun Double.format(decimals: Int) = "%.${decimals}f".format(this)
}
