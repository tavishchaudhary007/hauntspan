package com.watchage.futureself.lab

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.watchage.BuildConfig
import com.watchage.dataStore
import kotlinx.coroutines.flow.first
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.source
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit

/** What setup sends (FR-C.1). Files stay in app-private storage until uploaded, then are deleted. */
/** v2 (FSV2-4): [scriptVideo] is filmed while the voice script is read; the lab takes the voice from its sound. */
class LabUpload(val photo: File, val scriptVideo: File, val consentClip: File, val ages: Map<String, Double>, val chronological: Double, val declining: String = "as_is")

/** The lab refused the face as under 18 (FSV2-8.5). */
class UnderAgeException : IOException("under_18")

data class SetupStatus(val stage: String, val progress: Double, val done: Boolean, val error: String?, val clips: Map<String, Map<String, String>>)

data class SpokenLine(val index: Int, val text: String, val url: String?, val lipsync: Boolean)

/**
 * The lab, reached only through the Worker's /lab routes (FR-B.1): the phone sends its app token and never
 * sees the lab URL or lab token. No logging of anything sent or received.
 */
class LabClient(base: OkHttpClient, workerUrl: String = BuildConfig.GHOST_DOCTOR_URL.trim(), private val appToken: String = BuildConfig.GHOST_DOCTOR_TOKEN.trim()) {
    private val root: String? = runCatching {
        val u = URI(workerUrl)
        if (u.scheme != "https" || u.host.isNullOrBlank()) null else "https://${u.host}${if (u.port > 0) ":${u.port}" else ""}/lab"
    }.getOrNull()
    private val http = base.newBuilder().readTimeout(150, TimeUnit.SECONDS).writeTimeout(150, TimeUnit.SECONDS).build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    val configured: Boolean get() = root != null && appToken.isNotBlank()

    /** Full URL of a lab path such as "/clips/abc/x.mp4" (for the player, with [headers]). */
    fun url(path: String): String = (root ?: "") + path
    val headers: Map<String, String> get() = mapOf(TOKEN_HEADER to appToken)

    private fun req(path: String) = Request.Builder().url(url(path)).header(TOKEN_HEADER, appToken)

    fun healthy(): Boolean = configured && runCatching {
        http.newBuilder().callTimeout(6, TimeUnit.SECONDS).build().newCall(req("/health").get().build()).execute().use { r ->
            r.isSuccessful && JsonParser.parseString(r.body?.string() ?: "{}").asJsonObject.get("ready")?.asBoolean == true
        }
    }.getOrDefault(false)

    /** Uploads with byte progress (0..1); returns the session id. */
    fun setup(u: LabUpload, onProgress: (Double) -> Unit): String {
        val parts = listOf(u.photo to "image/jpeg", u.scriptVideo to "video/mp4", u.consentClip to "audio/wav")
        val total = parts.sumOf { it.first.length() }.coerceAtLeast(1)
        var sent = 0L
        fun part(f: File, type: String) = object : RequestBody() {
            override fun contentType() = type.toMediaType()
            override fun contentLength() = f.length()
            override fun writeTo(sink: BufferedSink) {
                f.source().use { src ->
                    val buf = okio.Buffer()
                    while (true) {
                        val n = src.read(buf, 64 * 1024)
                        if (n < 0) break
                        sink.write(buf, n)
                        sent += n
                        onProgress(sent.toDouble() / total)
                    }
                }
            }
        }
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("photo", "photo.jpg", part(u.photo, "image/jpeg"))
            .addFormDataPart("script_video", "script.mp4", part(u.scriptVideo, "video/mp4"))
            .addFormDataPart("consent_clip", "consent.wav", part(u.consentClip, "audio/wav"))
            .addFormDataPart("chronological", "%.1f".format(java.util.Locale.US, u.chronological))
            .addFormDataPart("declining", u.declining)
            .apply { LabConstants.TIMELINES.forEach { addFormDataPart(it, "%.1f".format(java.util.Locale.US, u.ages.getValue(it))) } }
            .build()
        http.newCall(req("/setup").post(body).build()).execute().use { r ->
            if (r.code == 422) throw UnderAgeException()
            if (!r.isSuccessful) throw IOException("setup HTTP ${r.code}")
            return JsonParser.parseString(r.body!!.string()).asJsonObject.get("session_id").asString
        }
    }

    fun status(session: String): SetupStatus? = runCatching {
        http.newCall(req("/setup/$session").get().build()).execute().use { r ->
            if (r.code == 404) return null
            if (!r.isSuccessful) throw IOException("status HTTP ${r.code}")
            val o = JsonParser.parseString(r.body!!.string()).asJsonObject
            val clips = o.getAsJsonObject("clips")?.entrySet()?.associate { (tl, v) -> tl to v.asJsonObject.entrySet().associate { (k, u) -> k to u.asString } } ?: emptyMap()
            SetupStatus(o.get("stage").asString, o.get("progress").asDouble, o.get("done").asBoolean, o.get("error")?.takeIf { !it.isJsonNull }?.asString, clips)
        }
    }.getOrNull()

    /** Sends the sentences and calls [onLine] for each clip as the lab streams it (NDJSON). */
    fun speak(session: String, timeline: String, sentences: List<String>, onLine: (SpokenLine) -> Unit) {
        val body = JsonObject().apply {
            addProperty("session_id", session); addProperty("timeline", timeline)
            add("sentences", JsonArray().apply { sentences.forEach { add(it) } })
        }.toString().toRequestBody(jsonType)
        http.newCall(req("/speak").post(body).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("speak HTTP ${r.code}")
            val src = r.body!!.source()
            while (!src.exhausted()) {
                val line = src.readUtf8Line() ?: break
                if (line.isBlank()) continue
                val o = JsonParser.parseString(line).asJsonObject
                if (o.get("done")?.asBoolean == true) break
                onLine(SpokenLine(o.get("index").asInt, o.get("text").asString, o.get("url")?.takeIf { !it.isJsonNull }?.asString, o.get("lipsync").asBoolean))
            }
        }
    }

    /** Starts a chip prerender; returns the job id. */
    fun prerender(session: String, timeline: String, items: Map<String, List<String>>): String {
        val body = JsonObject().apply {
            addProperty("session_id", session); addProperty("timeline", timeline)
            add("items", JsonArray().apply {
                items.forEach { (k, s) -> add(JsonObject().apply { addProperty("key", k); add("sentences", JsonArray().apply { s.forEach { add(it) } }) }) }
            })
        }.toString().toRequestBody(jsonType)
        http.newCall(req("/prerender").post(body).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("prerender HTTP ${r.code}")
            return JsonParser.parseString(r.body!!.string()).asJsonObject.get("job").asString
        }
    }

    /** (done, key -> clip paths). */
    fun prerenderStatus(job: String): Pair<Boolean, Map<String, List<String>>> =
        http.newCall(req("/prerender/$job").get().build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("prerender status HTTP ${r.code}")
            val o = JsonParser.parseString(r.body!!.string()).asJsonObject
            o.get("done").asBoolean to o.getAsJsonObject("items").entrySet().associate { (k, v) -> k to v.asJsonArray.map { it.asString } }
        }

    fun download(path: String): ByteArray = http.newCall(req(path).get().build()).execute().use { r ->
        if (!r.isSuccessful) throw IOException("clip HTTP ${r.code}")
        r.body!!.bytes()
    }

    /** Loading progress (FSV2-5.2). Null when the lab cannot be reached. */
    fun progress(session: String): LabStatus? = runCatching {
        http.newCall(req("/status?session_id=$session").get().build()).execute().use { r ->
            if (!r.isSuccessful) null else LabStatus.parse(r.body?.string())
        }
    }.getOrNull()

    /** "Delete my future self" (FSV2-8.3): wipes everything the lab holds. */
    fun deleteData(): Boolean = runCatching {
        http.newCall(req("/data").delete().build()).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    fun delete(session: String): Boolean = runCatching {
        http.newCall(req("/session/$session").delete().build()).execute().use { it.isSuccessful || it.code == 404 }
    }.getOrDefault(false)

    companion object { const val TOKEN_HEADER = "X-App-Token" }
}

/** The lab session id and the phone's clip cache (FR-C.4, FR-C.7). */
object LabStore {
    private val SESSION = stringPreferencesKey("future_self_lab_session")
    fun cache(context: Context) = LabClipCache(File(context.noBackupFilesDir, "future_self_lab/clips"))
    fun work(context: Context) = File(context.noBackupFilesDir, "future_self_lab/setup").apply { mkdirs() }
    suspend fun session(context: Context): String? = context.dataStore.data.first()[SESSION]
    suspend fun setSession(context: Context, id: String?) {
        context.dataStore.edit { if (id == null) it.remove(SESSION) else it[SESSION] = id }
    }

    /** "Delete my face and voice": the lab session, then every local clip and recording. */
    suspend fun deleteAll(context: Context, client: LabClient) {
        session(context)?.let { client.delete(it) }
        client.deleteData()
        setSession(context, null)
        cache(context).clear()
        work(context).deleteRecursively()
    }
}
