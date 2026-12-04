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
     * Sends a weekly summary to the Ghost Doctor Worker (HTTPS, with the app token).
     * Returns the creepy narration string from Gemini, or the rich dynamic offline template:
     * plain when no Worker is set up, with the "lost signal" line when the call fails.
     */
    fun fetchNarration(
        result: AgeResult.Computed,
        url: String = BuildConfig.GHOST_DOCTOR_URL.trim(),
        token: String = BuildConfig.GHOST_DOCTOR_TOKEN.trim()
    ): String {
        if (!isUsable(url)) {
            logD("GHOST_DOCTOR_URL is blank or not https, using offline template")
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
                .header(TOKEN_HEADER, token)
                .post(body)
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    logW("Ghost Doctor returned HTTP ${response.code}")
                    return lostSignal(offlineFallback(result))
                }
                val responseBody = response.body?.string() ?: return lostSignal(offlineFallback(result))
                val parsed = gson.fromJson(responseBody, GhostDoctorResponse::class.java)
                parsed.message?.ifBlank { null } ?: lostSignal(offlineFallback(result))
            }
        } catch (e: Exception) {
            logW("Ghost Doctor network call failed: ${e.message}", e)
            lostSignal(offlineFallback(result))
        }
    }

    /**
     * Q&A chat: sends the question, recent messages and the computed summary JSON
     * to the Lambda chat action. Returns a short template reply on error or offline.
     */
    fun askGhostDoctor(
        question: String,
        history: List<ChatTurn>,
        result: AgeResult.Computed,
        url: String = BuildConfig.GHOST_DOCTOR_URL.trim(),
        token: String = BuildConfig.GHOST_DOCTOR_TOKEN.trim()
    ): String {
        if (!isUsable(url)) return chatFallback(result)
        val t0 = System.currentTimeMillis()
        return try {
            val body = gson.toJson(buildGhostChatRequest(question, history, result)).toRequestBody(json)
            val request = Request.Builder().url(url).header(TOKEN_HEADER, token).post(body).build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    logW("Ghost chat returned HTTP ${response.code} after ${elapsed(t0)}${triesNote(response.body?.string())}")
                    return chatLostSignal(result)
                }
                val text = response.body?.string() ?: return chatLostSignal(result)
                gson.fromJson(text, GhostDoctorResponse::class.java).message?.ifBlank { null }
                    ?: chatLostSignal(result)
            }
        } catch (e: Exception) {
            logW("Ghost chat call failed after ${elapsed(t0)}: ${e.javaClass.simpleName}", e)
            chatLostSignal(result)
        }
    }

    /** True when a Worker URL is set up (https). */
    fun hasWorker(url: String = BuildConfig.GHOST_DOCTOR_URL.trim()): Boolean = isUsable(url)

    /**
     * One function-calling turn (spec ghost-doctor-tools GDT-1.2): sends the contents (text,
     * functionCall and functionResponse parts), the tool declarations and the calling mode to the
     * Worker's "tools" action, and returns the model's content object unchanged, or null on failure.
     */
    fun toolTurn(
        contents: com.google.gson.JsonArray,
        declarations: com.google.gson.JsonArray,
        mode: String,
        url: String = BuildConfig.GHOST_DOCTOR_URL.trim(),
        token: String = BuildConfig.GHOST_DOCTOR_TOKEN.trim()
    ): com.google.gson.JsonObject? {
        if (!isUsable(url)) return null
        val body = com.google.gson.JsonObject().apply {
            addProperty("action", "tools")
            add("contents", contents)
            add("tools", com.google.gson.JsonArray().apply {
                add(com.google.gson.JsonObject().apply { add("functionDeclarations", declarations) })
            })
            add("toolConfig", com.google.gson.JsonObject().apply {
                add("functionCallingConfig", com.google.gson.JsonObject().apply { addProperty("mode", mode) })
            })
        }
        val t0 = System.currentTimeMillis()
        return try {
            val request = Request.Builder().url(url).header(TOKEN_HEADER, token).post(body.toString().toRequestBody(json)).build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    logW("Ghost tools returned HTTP ${response.code} after ${elapsed(t0)}${triesNote(response.body?.string())}")
                    return null
                }
                val text = response.body?.string() ?: return null
                logD("Ghost tools answered in ${elapsed(t0)} (mode $mode)")
                com.google.gson.JsonParser.parseString(text).asJsonObject.getAsJsonObject("content")
            }
        } catch (e: Exception) {
            logW("Ghost tools call failed after ${elapsed(t0)}: ${e.javaClass.simpleName}")
            null
        }
    }

    private fun elapsed(t0: Long): String = "%.1f s".format((System.currentTimeMillis() - t0) / 1000.0)

    /**
     * The Worker's 502 `tries` list (model, ms, error kind) as one short log note, e.g.
     * " [primary 0.1s 429 | fallback 25.0s timeout]". Only those three fields are read: no text, no key.
     */
    internal fun triesNote(body: String?): String = try {
        val tries = com.google.gson.JsonParser.parseString(body ?: "").asJsonObject.getAsJsonArray("tries")
        if (tries == null || tries.size() == 0) "" else tries.joinToString(" | ", " [", "]") {
            val t = it.asJsonObject
            "${t.get("model")?.asString} ${"%.1f".format((t.get("ms")?.asLong ?: 0L) / 1000.0)}s ${t.get("error")?.asString}"
        }
    } catch (_: Exception) { "" }

    /**
     * A single-use Gemini Live ephemeral token from the Worker (spec future-self-call FS-5.1), or null.
     * The token is never logged or stored.
     */
    fun liveToken(
        url: String = BuildConfig.GHOST_DOCTOR_URL.trim(),
        token: String = BuildConfig.GHOST_DOCTOR_TOKEN.trim(),
        /** "TEXT" for the realistic call's brain (spec future-self-realistic FR-B.2), else audio. */
        modality: String = "AUDIO",
        /** True: a token locked to the older Live model, for the one retry (spec gemini-4-live-upgrade GL-2). */
        fallback: Boolean = false
    ): String? {
        if (!isUsable(url)) return null
        return try {
            val extra = if (fallback) ""","fallback":true""" else ""
            val body = (if (modality == "TEXT") """{"action":"live_token","modality":"TEXT"$extra}""" else """{"action":"live_token"$extra}""").toRequestBody(json)
            val request = Request.Builder().url(url).header(TOKEN_HEADER, token).post(body).build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) { logW("Live token returned HTTP ${response.code}"); return null }
                val text = response.body?.string() ?: return null
                com.google.gson.JsonParser.parseString(text).asJsonObject.get("token")?.asString?.ifBlank { null }
            }
        } catch (e: Exception) {
            logW("Live token call failed: ${e.javaClass.simpleName}")
            null
        }
    }

    /** The shared HTTP client, for the Live WebSocket. */
    val http: OkHttpClient get() = httpClient

    /** Only an https URL is used: the Worker is HTTPS, and cleartext traffic is off in the manifest. */
    private fun isUsable(url: String) = url.startsWith("https://")

    /** The template reply when the Worker could not be reached, with the lost-signal line first. */
    fun lostSignal(template: String): String = "$LOST_SIGNAL\n\n$template"

    /** Chat reply when the Worker could not be reached. */
    fun chatLostSignal(result: AgeResult.Computed): String = "$LOST_SIGNAL ${chatFallback(result)}"

    /** Short offline reply for the chat. Uses only the computed numbers. */
    fun chatFallback(result: AgeResult.Computed): String =
        "👻 The spirits are quiet right now, mortal. My last reading: age " +
            "${result.weeklyAge.format(1)} (likely ${result.rangeLow.format(1)}–${result.rangeHigh.format(1)}), " +
            "pace ${result.paceOfAging.format(2)}×. Ask me again in a moment."

    /** Chat reply while the user is still calibrating. */
    fun chatCalibrating(daysAvailable: Int): String =
        "👻 The mist is thick, mortal. I have $daysAvailable of ${com.watchage.Evidence.MIN_DATA_DAYS} days of data, so I cannot answer yet. " +
            "Wear your watch daily and ask again."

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

    companion object {
        /** Header the Worker checks against its APP_TOKEN secret (spec ghost-doctor-worker GDW-1.4). */
        const val TOKEN_HEADER = "X-App-Token"
        const val LOST_SIGNAL = "The spirits lost signal. Your data never left your phone."
    }
}
