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
import okhttp3.RequestBody.Companion.asRequestBody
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

/** [words]: the lab's Whisper word times for the clip as a JSON array (spec future-self-live-captions LC-1.2), or null.
 *  [error]: "stage: message" when the lab could not render this sentence (spec lab-call-stuck-filler LS-3). */
data class SpokenLine(val index: Int, val text: String, val url: String?, val lipsync: Boolean, val words: String? = null, val error: String? = null)

/**
 * The lab, reached only through the Worker's /lab routes (FR-B.1): the phone sends its app token and never
 * sees the lab URL or lab token. No logging of anything sent or received.
 */
class LabClient(
    base: OkHttpClient,
    private val workerUrl: String = BuildConfig.GHOST_DOCTOR_URL.trim(),
    private val appToken: String = BuildConfig.GHOST_DOCTOR_TOKEN.trim(),
    /** Spec modal-lab MODAL-3: "/lab" is the Colab lab, "/lab-modal" the Modal lab; the same API behind both. */
    val prefix: String = LabEndpoint.COLAB,
    /** Sent as X-Device-Id (the Worker's per-device limits for the Modal lab); null for Colab, as before. */
    private val deviceId: String? = null,
) {
    private val root: String? = runCatching {
        val u = URI(workerUrl)
        if (u.scheme != "https" || u.host.isNullOrBlank()) null else "https://${u.host}${if (u.port > 0) ":${u.port}" else ""}$prefix"
    }.getOrNull()
    private val http = base.newBuilder().readTimeout(150, TimeUnit.SECONDS).writeTimeout(150, TimeUnit.SECONDS).build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    val configured: Boolean get() = root != null && appToken.isNotBlank()

    /** Full URL of a lab path such as "/clips/abc/x.mp4" (for the player, with [headers]). */
    fun url(path: String): String = (root ?: "") + path
    val headers: Map<String, String> get() = mapOf(TOKEN_HEADER to appToken) + (deviceId?.let { mapOf(DEVICE_HEADER to it) } ?: emptyMap())

    private fun req(path: String) = Request.Builder().url(url(path)).header(TOKEN_HEADER, appToken)
        .apply { deviceId?.let { header(DEVICE_HEADER, it) } }

    /** True for the Modal lab (the "Modal" tag in the call corner, the warm-up ping). */
    val isModal: Boolean get() = prefix == LabEndpoint.MODAL

    /**
     * Spec modal-lab MODAL-3.2: starts the Modal container and its models while the user reads the Future Self screen. Fire and
     * forget; the answer is not needed. Modal only.
     */
    fun warm(): Boolean = isModal && configured && runCatching {
        http.newBuilder().callTimeout(300, TimeUnit.SECONDS).build().newCall(req("/warm").get().build()).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    /** The lab's fallback time per sentence in seconds, from the last /health that carried it (spec lab-call-no-answer NA-2). */
    @Volatile var speakFallbackS: Double? = null
        private set

    private fun readFallback(o: com.google.gson.JsonObject) {
        o.get("speak_fallback_s")?.takeIf { it.isJsonPrimitive }?.asDouble?.takeIf { it > 0 }?.let { speakFallbackS = it }
    }

    fun healthy(): Boolean = configured && runCatching {
        http.newBuilder().callTimeout(if (isModal) 60 else 12, TimeUnit.SECONDS).build().newCall(req("/health").get().build()).execute().use { r ->
            if (!r.isSuccessful) {
                // Say why (fix 3 Dec): 401 = app token, 503 = LAB_URL/LAB_TOKEN missing in the Worker, 502 = Worker cannot reach the
                // tunnel, 530 = Cloudflare cannot reach the tunnel, a lab 401 comes back as 401 with the lab's own body.
                LabLog.i("call", "health: HTTP ${r.code} ${r.body?.string()?.take(120)?.replace(Regex("\\s+"), " ") ?: ""}")
                return@use false
            }
            val o = JsonParser.parseString(r.body?.string() ?: "{}").asJsonObject
            readFallback(o)
            o.get("ready")?.asBoolean == true
        }
    }.onFailure { lastHealthTimedOut = it is java.io.InterruptedIOException; LabLog.i("call", "health: ${it.javaClass.simpleName} ${it.message?.take(120) ?: ""}") }
        .onSuccess { lastHealthTimedOut = false }.getOrDefault(false)

    /**
     * Spec modal-lab: the last health check ran out of time (no answer yet) rather than failing. On Modal that is a cold start
     * (container plus model load, minutes), so the call keeps the candle screen instead of falling back.
     */
    @Volatile var lastHealthTimedOut = false
        private set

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

    // ---------------------------------------------------------------- the phone cache (spec lab-call-phone-cache)

    /** The lab's model versions per cached item kind (from /health), or null when it does not answer. */
    fun versions(): Map<String, String>? = runCatching {
        http.newBuilder().callTimeout(10, TimeUnit.SECONDS).build().newCall(req("/health").get().build()).execute().use { r ->
            if (!r.isSuccessful) return null
            val o = JsonParser.parseString(r.body?.string() ?: "{}").asJsonObject
            readFallback(o)
            o.getAsJsonObject("versions")
                ?.entrySet()?.associate { (k, v) -> k to v.asString }
        }
    }.getOrNull()

    /**
     * Task 11: one Gemini-written line for a chip question, from the Worker's `/script` route. Null on any failure (429 rate limit,
     * 502, no network): the caller then skips this chip silently and the on-device lines are used as before.
     */
    fun script(body: com.google.gson.JsonObject): String? = runCatching {
        body.addProperty("action", "script")
        val url = workerUrl.takeIf { it.startsWith("https://") } ?: return null
        val rq = Request.Builder().url(url).header(TOKEN_HEADER, appToken).post(bytesBody(body.toString().toByteArray(), "application/json; charset=utf-8")).build()
        http.newBuilder().callTimeout(20, TimeUnit.SECONDS).build().newCall(rq).execute().use { r ->
            if (!r.isSuccessful) return null
            JsonParser.parseString(r.body?.string() ?: "{}").asJsonObject.get("text")?.asString?.trim()?.takeIf { it.isNotBlank() && it.length <= 400 }
        }
    }.getOrNull()

    data class Opened(val sessionId: String, val buckets: Map<String, Int>, val missing: List<String>)

    private fun fileBody(f: File, type: String) = f.asRequestBody(type.toMediaType())
    private fun bytesBody(b: ByteArray, type: String) = b.toRequestBody(type.toMediaType())
    private fun ages(b: MultipartBody.Builder, chronological: Double, ages: Map<String, Double>, declining: String) = b
        .addFormDataPart("chronological", "%.1f".format(java.util.Locale.US, chronological))
        .addFormDataPart("declining", declining)
        .apply { LabConstants.TIMELINES.forEach { addFormDataPart(it, "%.1f".format(java.util.Locale.US, ages.getValue(it))) } }

    private fun missing(o: com.google.gson.JsonObject) = o.getAsJsonArray("missing")?.map { it.asString } ?: emptyList()

    /** PC-6: raw multipart; voice_conds and the consent clip. */
    fun openSession(consent: File, voiceConds: ByteArray?, chronological: Double, ages: Map<String, Double>, declining: String): Opened {
        val b = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("consent_clip", "consent.wav", fileBody(consent, "audio/wav"))
        voiceConds?.let { b.addFormDataPart("voice_conds", "voice_conds.safetensors", bytesBody(it, "application/octet-stream")) }
        ages(b, chronological, ages, declining)
        http.newCall(req("/session/open").post(b.build()).build()).execute().use { r ->
            if (!r.isSuccessful) throw SpeakHttpException(r.code, r.body?.string().orEmpty())
            val o = JsonParser.parseString(r.body!!.string()).asJsonObject
            val buckets = o.getAsJsonObject("buckets").entrySet().associate { (k, v) -> k to v.asInt }
            return Opened(o.get("session_id").asString, buckets, missing(o))
        }
    }

    /** PC-6: one bucket set per request (retried alone by the caller); returns what the lab still misses. */
    fun uploadBucket(session: String, timeline: String, bucket: Int, face: ByteArray?, idle: ByteArray?, takes: Map<String, ByteArray>,
                     clips: Map<String, ByteArray> = emptyMap(), fillerAge: Double? = null): List<String> {
        val b = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("session_id", session).addFormDataPart("timeline", timeline).addFormDataPart("bucket", bucket.toString())
        face?.let { b.addFormDataPart("face", "face.png", bytesBody(it, "image/png")) }
        idle?.let { b.addFormDataPart("idle", "idle.mp4", bytesBody(it, "video/mp4")) }
        takes.forEach { (name, bytes) -> b.addFormDataPart("takes", "take_$name.wav", bytesBody(bytes, "audio/wav")) }
        // PC-9.1: rendered filler clips; a voiced one is for exactly [fillerAge] and the lab refuses it for another age.
        clips.forEach { (name, bytes) -> b.addFormDataPart("clips", "filler_clip_$name.mp4", bytesBody(bytes, "video/mp4")) }
        fillerAge?.let { b.addFormDataPart("filler_age", LabCache.age1(it)) }
        http.newCall(req("/session/bucket").post(b.build()).build()).execute().use { r ->
            if (!r.isSuccessful) throw SpeakHttpException(r.code, r.body?.string().orEmpty())
            return missing(JsonParser.parseString(r.body!!.string()).asJsonObject)
        }
    }

    /** PC-6: builds what is missing; [photo] and [scriptVideo] only when voice_conds or a face is missing. */
    fun build(session: String, photo: File?, scriptVideo: File?): List<String> {
        val b = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("session_id", session)
        photo?.let { b.addFormDataPart("photo", "photo.jpg", fileBody(it, "image/jpeg")) }
        scriptVideo?.let { b.addFormDataPart("script_video", "script.mp4", fileBody(it, "video/mp4")) }
        http.newCall(req("/build").post(b.build()).build()).execute().use { r ->
            if (r.code == 422) throw UnderAgeException()
            if (!r.isSuccessful) throw SpeakHttpException(r.code, r.body?.string().orEmpty())
            return missing(JsonParser.parseString(r.body!!.string()).asJsonObject)
        }
    }

    data class Built(val status: SetupStatus, val items: Map<String, String>)

    fun buildStatus(session: String): Built? = runCatching {
        http.newCall(req("/build/$session").get().build()).execute().use { r ->
            if (!r.isSuccessful) return null
            val o = JsonParser.parseString(r.body!!.string()).asJsonObject
            val clips = o.getAsJsonObject("clips")?.entrySet()?.associate { (tl, v) -> tl to v.asJsonObject.entrySet().associate { (k, u) -> k to u.asString } } ?: emptyMap()
            val items = o.getAsJsonObject("items")?.entrySet()?.associate { (k, u) -> k to u.asString } ?: emptyMap()
            Built(SetupStatus(o.get("stage").asString, o.get("progress").asDouble, o.get("done").asBoolean,
                o.get("error")?.takeIf { !it.isJsonNull }?.asString, clips), items)
        }
    }.getOrNull()

    /** PC-6: everything of the session goes now. */
    fun closeSession(session: String): Boolean = runCatching {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("session_id", session).build()
        http.newCall(req("/session/close").post(body).build()).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    /** True only when the lab answers that it has never heard of [session] (404): a new Colab run, or wiped after 2 h. */
    fun gone(session: String): Boolean = configured && runCatching {
        http.newCall(req("/setup/$session").get().build()).execute().use { it.code == 404 }
    }.getOrDefault(false)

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
    /**
     * Spec lab-call-stuck-filler LS-1, LS-4: each step logged (no token, no words), the first sentence gets
     * [SpeakDeadlines.ms] (the lab fallback + 15 s) and each later one the same (a watchdog cancels the call), an HTTP error
     * is thrown with its code and body, and a line that carries {stage, error} is handed on with [SpokenLine.error].
     */
    fun speak(session: String, timeline: String, sentences: List<String>, requestId: String = "", onCall: (okhttp3.Call) -> Unit = {}, onLine: (SpokenLine) -> Unit) {
        val fb = speakFallbackS
        val body = JsonObject().apply {
            addProperty("session_id", session); addProperty("timeline", timeline)
            if (requestId.isNotBlank()) addProperty("request_id", requestId)
            add("sentences", JsonArray().apply { sentences.forEach { add(it) } })
        }.toString().toRequestBody(jsonType)
        LabLog.i("speak", "POST ${LabLog.mask(url("/speak"))} token=${if (appToken.isBlank()) "missing" else "set(masked)"} session=${session.take(6)}\u2026 req=$requestId timeline=$timeline sentences=${sentences.size} chars=${sentences.sumOf { it.length }}")
        val call = http.newBuilder().readTimeout(SpeakDeadlines.ms(fb), TimeUnit.MILLISECONDS).build().newCall(req("/speak").post(body).build())
        val rq = if (requestId.isBlank()) "" else " req=$requestId"
        onCall(call)
        // The watchdog: the next line must arrive before its deadline, else the call is cancelled.
        val waitingFor = java.util.concurrent.atomic.AtomicInteger(0)
        val deadline = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis() + SpeakDeadlines.ms(fb))
        val timedOut = java.util.concurrent.atomic.AtomicBoolean(false)
        val dog = Thread({
            try {
                while (true) {
                    Thread.sleep(500)
                    if (System.currentTimeMillis() > deadline.get()) { timedOut.set(true); call.cancel(); break }
                }
            } catch (_: InterruptedException) { }
        }, "lab-speak-watchdog").apply { isDaemon = true; start() }
        try {
            call.execute().use { r ->
                if (!r.isSuccessful) {
                    val text = runCatching { r.body?.string().orEmpty() }.getOrDefault("")
                    LabLog.i("speak", "HTTP ${r.code} body=${text.take(160)}$rq")
                    throw SpeakHttpException(r.code, text)
                }
                LabLog.i("speak", "HTTP ${r.code}, streaming$rq")
                val src = r.body!!.source()
                while (!src.exhausted()) {
                    val line = src.readUtf8Line() ?: break
                    if (line.isBlank()) continue
                    val o = JsonParser.parseString(line).asJsonObject
                    if (o.get("done")?.asBoolean == true) { LabLog.i("speak", "done$rq"); break }
                    val i = o.get("index").asInt
                    val err = o.getAsJsonObject("error")
                    val spoken = SpokenLine(i, o.get("text").asString, o.get("url")?.takeIf { !it.isJsonNull }?.asString, o.get("lipsync").asBoolean,
                        o.get("words")?.takeIf { it.isJsonArray }?.toString(),
                        err?.let { "${it.get("stage")?.asString ?: "unknown"}: ${it.get("error")?.asString ?: ""}" })
                    LabLog.i("speak", "line $i$rq: url=${if (spoken.url != null) "yes" else "none"} lipsync=${spoken.lipsync}" + (spoken.error?.let { " error=$it" } ?: ""))
                    waitingFor.set(i + 1)
                    deadline.set(System.currentTimeMillis() + SpeakDeadlines.ms(fb))
                    onLine(spoken)
                }
            }
        } catch (e: IOException) {
            if (timedOut.get()) {
                val i = waitingFor.get()
                LabLog.i("speak", "timeout waiting for sentence $i after ${SpeakDeadlines.ms(fb) / 1000} s$rq")
                throw SpeakTimeoutException(i, SpeakDeadlines.ms(fb))
            }
            if (e !is SpeakHttpException) LabLog.i("speak", "failed: ${e.javaClass.simpleName} ${e.message?.take(120) ?: ""}$rq")
            throw e
        } finally {
            dog.interrupt()
        }
    }

    /**
     * Spec lab-call-no-answer NA-1: tells the lab to stop rendering [requestId] (or all of the session's requests when
     * null) between stages. Best effort: a short timeout, never throws. Call it off the main thread.
     */
    fun cancelSpeak(session: String, requestId: String?) {
        runCatching {
            val body = JsonObject().apply {
                addProperty("session_id", session)
                requestId?.takeIf { it.isNotBlank() }?.let { addProperty("request_id", it) }
            }.toString().toRequestBody(jsonType)
            http.newBuilder().callTimeout(6, TimeUnit.SECONDS).build().newCall(req("/speak/cancel").post(body).build()).execute().use { r ->
                LabLog.i("speak", "cancel req=${requestId ?: "all"}: HTTP ${r.code}")
            }
        }.onFailure { LabLog.i("speak", "cancel req=${requestId ?: "all"} not sent: ${it.javaClass.simpleName}") }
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

    /** Spec lab-call-speed task 8: [items] as above, and per sentence whether it is a real lip-synced clip (a voice-over fallback is not). */
    data class Prerendered(val done: Boolean, val items: Map<String, List<String>>, val synced: Map<String, List<Boolean>>)

    fun prerenderStatusFull(job: String): Prerendered =
        http.newCall(req("/prerender/$job").get().build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("prerender status HTTP ${r.code}")
            val o = JsonParser.parseString(r.body!!.string()).asJsonObject
            Prerendered(
                o.get("done").asBoolean,
                o.getAsJsonObject("items").entrySet().associate { (k, v) -> k to v.asJsonArray.map { it.asString } },
                o.getAsJsonObject("synced")?.entrySet()?.associate { (k, v) -> k to v.asJsonArray.map { it.asBoolean } } ?: emptyMap(),
            )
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

    companion object { const val TOKEN_HEADER = "X-App-Token"; const val DEVICE_HEADER = "X-Device-Id" }
}

/** Spec modal-lab: the two labs behind the Worker. */
object LabEndpoint {
    const val COLAB = "/lab"
    const val MODAL = "/lab-modal"
}

/** Spec modal-lab MODAL-3.2: the warm-up ping goes out at most once every [EVERY_MS]. Pure, so it is unit-tested. */
class ModalWarmGate(private val everyMs: Long = EVERY_MS) {
    private var last = Long.MIN_VALUE / 2
    @Synchronized fun take(nowMs: Long): Boolean = if (nowMs - last >= everyMs) { last = nowMs; true } else false
    companion object {
        const val EVERY_MS = 5 * 60_000L
        /** One gate for the whole app process, so reopening the screen does not ping again within 5 min. */
        val shared = ModalWarmGate()
    }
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
        // Spec future-self-background-preparation BP-12: the background job and its server work stop first.
        com.watchage.futureself.lab.prepare.Prepare.cancelAndClear(context)
        session(context)?.let { client.delete(it) }
        client.deleteData()
        setSession(context, null)
        cache(context).clear()
        work(context).deleteRecursively()
    }
}
