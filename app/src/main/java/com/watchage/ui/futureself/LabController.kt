package com.watchage.ui.futureself

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.watchage.engine.AgeResult
import com.watchage.futureself.EndReason
import com.watchage.futureself.FutureSelfStore
import com.watchage.futureself.LiveEvents
import com.watchage.futureself.LivePrompts
import com.watchage.futureself.LiveSession
import com.watchage.futureself.LiveState
import com.watchage.futureself.OfflineLines
import com.watchage.futureself.OkHttpLiveConnector
import com.watchage.futureself.Timeline
import com.watchage.futureself.TimelineLook
import com.watchage.futureself.audio.MicStream
import com.watchage.futureself.audio.OfflineVoice
import com.watchage.futureself.gl.AgingRenderer
import com.watchage.futureself.lab.Clip
import com.watchage.futureself.lab.MicLevel
import com.watchage.futureself.lab.ClipKey
import com.watchage.futureself.lab.FallbackPolicy
import com.watchage.futureself.lab.LabClient
import com.watchage.futureself.lab.LabConstants
import com.watchage.futureself.lab.LabAction
import com.watchage.futureself.lab.LabLog
import com.watchage.futureself.lab.LabRecovery
import com.watchage.futureself.lab.LabRetry
import com.watchage.futureself.lab.EchoGuard
import com.watchage.futureself.lab.GreetingLine
import com.watchage.futureself.lab.LabCache
import com.watchage.futureself.lab.EmptyTurn
import com.watchage.futureself.lab.SpeakInFlight
import com.watchage.futureself.lab.SpeakStageException
import com.watchage.futureself.lab.LabPlayer
import com.watchage.futureself.lab.LabSentences
import com.watchage.futureself.lab.LabStore
import com.watchage.futureself.lab.LabUpload
import com.watchage.futureself.lab.PlaybackPlanner
import com.watchage.futureself.lab.WavRecorder
import com.watchage.futureself.lab.prepare.Prepare
import com.watchage.futureself.lab.prepare.PrepareMachine
import com.watchage.futureself.lab.prepare.PreparePhase
import com.watchage.futureself.lab.prepare.PrepareState
import com.watchage.futureself.lab.prepare.PrepareStore
import com.watchage.futureself.lab.retrying
import com.watchage.network.GhostDoctorClient
import com.watchage.network.tools.ToolRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** EXPIRED: the lab lost the session before the ritual ended; the app asks before building again (BP-8). */
enum class LabStep { INTRO, CONSENT_LINE, SCRIPT, VIDEO, PHOTO, UPLOAD, BREWING, DONE, FAILED, EXPIRED }

/** Spec lab-call-stuck-filler LS-4: a re-setup during a call gives up after this long. */
private const val RESETUP_MAX_MS = 8 * 60_000L

data class LabUi(
    /** Spec modal-lab MODAL-3.4: this call runs on the Modal lab (the "Modal" tag in the call corner). */
    val modal: Boolean = false,
    val step: LabStep = LabStep.INTRO,
    val name: String = "",
    val recording: Boolean = false,
    val seconds: Double = 0.0,
    val level: Float = 0f,
    val progress: Double = 0.0,
    val stage: String = "",
    val message: String? = null,
    val setupDone: Boolean = false,
    val prerendering: Boolean = false,
    // The call
    val calling: Boolean = false,
    val callState: LiveState? = null,
    val timeline: Timeline = Timeline.AS_IS,
    val elapsedMs: Long = 0,
    val captions: List<Caption> = emptyList(),
    val muted: Boolean = false,
    val speakerOn: Boolean = true,
    val cameraOn: Boolean = true,
    val captionsOn: Boolean = false,      // captions start off (user request)
    /** True while a turn is answered by candlelight (on-device face and voice). */
    val candlelight: Boolean = false,
    val notice: String? = null,
    /** The futures that rendered; with only one the switch pill hides (FSV2-8.1). */
    val available: List<Timeline> = Timeline.entries.toList(),
    /** Honest loading line from /lab/status (FSV2-5.2). */
    val statusLine: String = "",
    /** Debug builds: the lab debug panel is open (spec lab-call-stuck-filler LS-6). */
    val debugOpen: Boolean = false,
    /** A complete take and a valid consent record are saved (spec future-self-reuse-recording); shows "Record again". */
    val savedRecording: Boolean = false
)

/** RU-2.1: with a valid saved take the consent and recording screens are skipped and setup goes straight to the upload. */
object SetupEntry {
    fun firstStep(reusable: Boolean): LabStep = if (reusable) LabStep.UPLOAD else LabStep.CONSENT_LINE
}

/**
 * The realistic future-self flow (spec future-self-realistic FR-C): one-time setup with the lab, the
 * call with Gemini Live (text) as the brain and the lab's clips on a gapless playlist, chip prerender,
 * candlelight fallback per turn, and "Delete my face and voice". Owned by [FutureSelfViewModel], which
 * supplies the engine, the looks and the on-device renderer.
 */
class LabController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val ghost: GhostDoctorClient,
    private val registry: () -> ToolRegistry?,
    private val result: () -> AgeResult.Computed?,
    /** The user's real (chronological) age, from the same snapshots as the engine. */
    private val chronological: () -> Double?,
    private val looks: () -> Map<Timeline, TimelineLook>,
    private val renderer: () -> AgingRenderer?
) {
    /** The lab the next call uses: Colab ("/lab", as before) or Modal ("/lab-modal", spec modal-lab). Switched by [useLab]. */
    var lab = LabClient(ghost.http)
        private set
    /** Spec modal-lab MODAL-3.2: one warm-up ping every 5 min at most. */
    private val warmGate = com.watchage.futureself.lab.ModalWarmGate.shared
    private val modalLab by lazy {
        LabClient(ghost.http, prefix = com.watchage.futureself.lab.LabEndpoint.MODAL, deviceId = com.watchage.futureself.lab.LabDevice.id(context))
    }

    /**
     * Spec modal-lab MODAL-3.1: points the call at the Modal lab or back at Colab. Same call, same UI, same phone cache; only the
     * base URL changes. A session belongs to one lab, so switching forgets the saved session id: the next call opens one on the
     * chosen lab from the phone's cache (or the saved recording).
     */
    suspend fun useLab(modal: Boolean) {
        if (lab.isModal == modal || _ui.value.calling) return
        lab = if (modal) modalLab else LabClient(ghost.http)
        cacheSyncRef = null
        // A session belongs to one lab: it is kept when the stored preparation says it belongs to the lab we switch to.
        val mine = PrepareStore.read(context).let { it.modal == modal && it.sessionId != null && it.sessionId == LabStore.session(context) }
        if (!mine) LabStore.setSession(context, null)
        set { it.copy(setupDone = false, modal = modal) }
        com.watchage.futureself.lab.LabDevice.setLastLabModal(context, modal)
        LabLog.i("call", "lab: ${if (modal) "Modal" else "Colab"}")
    }

    /** MODAL-3.2: called when the Future Self screen opens; loads the Modal models while the user reads. Fire and forget. */
    fun warmModal() {
        if (!modalLab.configured || !warmGate.take(SystemClock.elapsedRealtime())) return
        scope.launch(Dispatchers.IO) { LabLog.i("call", "modal warm: ${if (modalLab.warm()) "ready" else "no answer"}") }
    }
    private val _ui = MutableStateFlow(LabUi())
    val ui: StateFlow<LabUi> = _ui.asStateFlow()
    private fun set(f: (LabUi) -> LabUi) { _ui.value = f(_ui.value) }

    init {
        // A session from an earlier setup counts as set up (the lab may still be asleep). If the lab is awake and has
        // forgotten it, ready() clears it so the reveal offers setup again.
        scope.launch {
            refreshSaved()
            if (hasSession()) { set { it.copy(setupDone = true) }; ready() }
        }
        // Spec future-self-background-preparation BP-3, BP-4: the screen follows the background job's stored state.
        scope.launch { PrepareStore.flow(context).collect { onPrepare(it) } }
    }

    /** The saved take (spec future-self-reuse-recording), in the folder the flow records into. */
    private val saved get() = com.watchage.futureself.lab.SavedRecording(work)

    /** Spec lab-call-phone-cache: the phone's cache of what the lab built (made again for the other lab after [useLab]). */
    private var cacheSyncRef: com.watchage.futureself.lab.LabCacheSync? = null
    private val cacheSync: com.watchage.futureself.lab.LabCacheSync
        get() = cacheSyncRef ?: com.watchage.futureself.lab.LabCacheSync(context, lab).also { cacheSyncRef = it }

    /** RU-2.2, off the main thread. */
    suspend fun canReuse(): Boolean = withContext(Dispatchers.IO) { saved.valid() }

    private suspend fun refreshSaved() { val ok = canReuse(); set { it.copy(savedRecording = ok) } }

    private val work get() = LabStore.work(context)
    private val cache get() = LabStore.cache(context)
    private val recorder = WavRecorder()
    private var meter: Job? = null

    val consentFile get() = File(work, "consent.wav")
    val voiceFile get() = File(work, "voice.wav")
    val videoFile get() = File(work, "driving.mp4")
    val photoFile get() = File(work, "photo.jpg")

    /** Why a lab call can or cannot start now (fix 3 Dec: an awake but busy lab no longer means the candlelight call). */
    enum class Readiness { READY, WAIT, GONE, NO_SESSION, ASLEEP }

    /** Lab configured, a finished session saved, and the lab answering. Off the main thread. Logs the reason when not ready. */
    suspend fun readiness(): Readiness = withContext(Dispatchers.IO) {
        // Spec modal-lab: a cold Modal lab takes minutes to answer its first request; a timeout there means "starting", not "asleep".
        if (lab.isModal) {
            if (!lab.configured) return@withContext Readiness.ASLEEP.also { LabLog.i("call", "lab not configured") }
            if (!lab.healthy()) return@withContext if (lab.lastHealthTimedOut) Readiness.WAIT.also { LabLog.i("call", "modal lab starting (cold start): waiting") }
                else Readiness.ASLEEP.also { LabLog.i("call", "modal lab not answering") }
            val s = LabStore.session(context) ?: return@withContext Readiness.NO_SESSION.also { LabLog.i("call", "modal lab awake, no session yet") }
            return@withContext if (lab.status(s)?.done == true) Readiness.READY else if (lab.gone(s)) {
                LabStore.setSession(context, null); lost = true; set { it.copy(setupDone = false) }; Readiness.GONE
            } else Readiness.WAIT
        }
        val s = LabStore.session(context) ?: return@withContext Readiness.NO_SESSION.also { LabLog.i("call", "no lab session on this phone") }
        if (!lab.configured) return@withContext Readiness.ASLEEP.also { LabLog.i("call", "lab not configured") }
        // A busy lab (a background render on the GPU) can answer /health slowly: three tries before calling it asleep.
        val awake = (1..3).any { attempt -> lab.healthy().also { if (!it) LabLog.i("call", "health check $attempt of 3 failed") } }
        if (!awake) return@withContext Readiness.ASLEEP.also { LabLog.i("call", "lab asleep: no answer to 3 health checks") }
        if (lab.status(s)?.done == true) return@withContext Readiness.READY
        // The lab is awake but no longer has this session (a new Colab run, or the 2 h wipe): forget it, so the
        // reveal offers "Make it real (lab)" again and the voice clone and ageing run once more.
        if (lab.gone(s)) {
            LabStore.setSession(context, null)
            cache.clear()
            lost = true
            set { it.copy(setupDone = false) }
            LabLog.i("call", "lab awake but the session is gone")
            return@withContext Readiness.GONE
        }
        LabLog.i("call", "lab awake, session not answering yet: waiting")
        Readiness.WAIT
    }

    /** Lab configured, a finished session saved, and the lab answering. Off the main thread. */
    suspend fun ready(): Boolean = readiness() == Readiness.READY

    suspend fun hasSession(): Boolean = LabStore.session(context) != null

    // ---------------------------------------------------------------- setup (FR-C.1)

    /** Setup: straight to the upload with a valid saved take (RU-2.1), else the consent screen as before. */
    fun begin() {
        set { it.copy(message = null) }
        scope.launch {
            val reuse = canReuse()
            set { it.copy(savedRecording = reuse) }
            // BP-8: a lost session asks first; a running job is shown as it is (BP-4).
            if (lost || PrepareStore.read(context).phase == PreparePhase.EXPIRED) { lost = true; set { it.copy(step = LabStep.EXPIRED) }; return@launch }
            if (PrepareStore.read(context).phase.running) return@launch
            if (SetupEntry.firstStep(reuse) == LabStep.UPLOAD) upload(newTake = false)
            else set { it.copy(step = LabStep.CONSENT_LINE, message = null) }
        }
    }

    /** RU-3.2 "Record again": the consent record goes now, then the consent screen; the new take replaces the files. */
    fun recordAgain() {
        scope.launch(Dispatchers.IO) { saved.forget(); com.watchage.futureself.lab.LabCacheSync.wipe(context); set { it.copy(savedRecording = false, step = LabStep.CONSENT_LINE, message = null) } }
    }
    fun setName(n: String) = set { it.copy(name = n.take(40)) }

    fun startRecording(consent: Boolean) {
        val f = if (consent) consentFile else voiceFile
        if (!recorder.start(f)) { set { it.copy(message = LivePrompts.NO_MIC) }; return }
        set { it.copy(recording = true, message = null) }
        meter = scope.launch {
            while (isActive) {
                set { it.copy(seconds = recorder.seconds, level = recorder.level) }
                if (!consent && recorder.seconds >= LabConstants.VOICE_SAMPLE_MAX_S) { stopRecording(false); break }
                delay(100)
            }
        }
    }

    /** Stops and checks the take; mischievous retakes when it's too quiet or too short. */
    fun stopRecording(consent: Boolean) {
        recorder.stop(); meter?.cancel()
        val secs = recorder.seconds
        val quiet = recorder.meanLevel < 0.01
        val msg = when {
            quiet -> "I can barely hear you from 2060. Speak up and read it again."
            consent && secs < 3 -> "Too quick, even for a ghost. Read the whole line."
            !consent && secs < LabConstants.VOICE_SAMPLE_MIN_S -> "Keep reading until at least ${LabConstants.VOICE_SAMPLE_MIN_S} seconds. The lab needs more of you."
            else -> null
        }
        set { it.copy(recording = false, seconds = secs, level = 0f, message = msg, step = if (msg != null) it.step else if (consent) LabStep.SCRIPT else LabStep.VIDEO) }
    }

    /** v2 (FSV2-4): the script is read on camera; that clip gives the lab both the voice and the motion. */
    fun scriptDone(ok: Boolean, seconds: Double) {
        val good = ok && videoFile.length() > 200_000 && seconds >= LabConstants.VOICE_SAMPLE_MIN_S
        set { it.copy(step = if (good) LabStep.PHOTO else LabStep.SCRIPT, seconds = seconds,
            message = if (good) null else "Keep reading until at least ${LabConstants.VOICE_SAMPLE_MIN_S} seconds, in good light. The lab needs more of you.") }
    }

    fun videoDone(ok: Boolean) {
        val good = ok && videoFile.length() > 50_000
        set { it.copy(step = if (good) LabStep.PHOTO else LabStep.VIDEO, message = if (good) null else "The spirits couldn't see you move. Try the video again in good light.") }
    }

    /** The photo from the guided capture: kept for the lab and as the on-device fallback's photo. */
    fun photoDone(photo: Bitmap) {
        photoFile.outputStream().use { photo.compress(Bitmap.CompressFormat.JPEG, 94, it) }
        FutureSelfStore.save(context, photo)
        upload()
    }

    /**
     * Spec future-self-background-preparation BP-2, BP-4: hands the upload, build, polling and download to the background job
     * ([Prepare]) and follows its stored state ([onPrepare]). A running job is never started twice.
     */
    fun upload(newTake: Boolean = true) {
        val lk = looks(); val age = chronological() ?: return
        if (lk.isEmpty()) return
        lost = false
        set { it.copy(step = LabStep.UPLOAD, progress = 0.0, message = null, statusLine = "") }
        scope.launch(Dispatchers.IO) {
            val running = PrepareStore.read(context)
            if (running.phase.running) { onPrepare(running); return@launch }          // BP-4: the stored job drives the screen
            // RU-1.2: a complete new take gets its consent record before it leaves the phone (a retry of the same take,
            // or a reused take, keeps the record it already has).
            if (newTake && !saved.valid()) runCatching {
                val name = _ui.value.name
                saved.save(name, LabConstants.consentLine(name), System.currentTimeMillis())
            }
            // The lab ages each face to its looks age (the number on the caption and the pumpkin).
            val declining = lk.values.firstOrNull { it.declining }?.timeline?.id ?: Timeline.AS_IS.id
            val up = LabUpload(photoFile, videoFile, consentFile,
                LabConstants.TIMELINES.associateWith { id -> lk.getValue(Timeline.entries.first { it.id == id }).looksAge.coerceIn(10.0, 110.0) },
                age.coerceIn(10.0, 110.0), declining)
            Prepare.start(context, lab.isModal, up)
        }
    }

    /** The session was lost or expired: the next setup asks first (BP-8). */
    private var lost = false
    private var firstPrepare = true
    private var prevStep = LabStep.INTRO

    /** BP-3, BP-4: the screen follows the stored state, so reopening shows the same candle, progress or result. */
    private suspend fun onPrepare(p: PrepareState) {
        val first = firstPrepare; firstPrepare = false
        val before = _ui.value.step
        when (p.phase) {
            PreparePhase.UPLOADING -> set { it.copy(step = LabStep.UPLOAD, progress = 0.0, message = null) }
            PreparePhase.BUILDING, PreparePhase.DOWNLOADING ->
                set { it.copy(step = LabStep.BREWING, progress = p.progress, stage = p.stage, statusLine = p.line, message = null) }
            PreparePhase.READY -> if (!first) {
                set { it.copy(step = LabStep.DONE, setupDone = true) }
                refreshSaved()
                if (before == LabStep.UPLOAD || before == LabStep.BREWING) {
                    // The candle screen shows the result itself: no capsule or notification for it (BP-23).
                    PrepareStore.claimAnnounce(context, com.watchage.futureself.lab.prepare.Announced.SEEN)
                    p.sessionId?.let { prerenderChips(it) }
                }
            }
            PreparePhase.FAILED -> if (!first) {
                refreshSaved()
                val msg = when (p.error) {
                    PrepareMachine.UNDER_18 -> LabConstants.UNDER_18
                    "upload" -> LivePrompts.TOKEN_FAILED.replace("operator", "lab")
                    "clips" -> "The ritual ended with missing pieces. Try again."
                    else -> "The brew boiled over at ${p.error}. Try again."
                }
                set { it.copy(step = LabStep.FAILED, message = msg) }
            }
            PreparePhase.EXPIRED -> { lost = true; set { it.copy(step = LabStep.EXPIRED, setupDone = false, message = null) } }
            PreparePhase.CANCELLED -> if (!first && (before == LabStep.UPLOAD || before == LabStep.BREWING))
                set { it.copy(step = LabStep.FAILED, message = "The ritual was cancelled.") }
            PreparePhase.IDLE -> Unit
        }
        // The session belongs to one lab: a restored job puts this screen on that lab (the saved session id is kept).
        if (first && (p.phase.running || p.phase == PreparePhase.READY) && p.modal != lab.isModal) useLab(p.modal)
    }

    /** BP-8: "Try again" is the only thing that starts a new build after a lost session. */
    fun summonAgain() { lost = false; upload(newTake = false) }

    /** BP-8: "Not now". */
    fun notNow() { lost = false; scope.launch { Prepare.dismiss(context) }; set { it.copy(step = LabStep.INTRO) } }

    /** BP-1, BP-6: "Continue in background". The job already runs apart from this screen; this only records the choice. */
    fun continueInBackground() { scope.launch { Prepare.setBackground(context) } }

    /** FR-C.4: the four chips on all three timelines, rendered in the background and cached here. */
    private fun prerenderChips(session: String) {
        val r = result() ?: return; val reg = registry() ?: return
        set { it.copy(prerendering = true) }
        scope.launch(Dispatchers.IO) {
            for (tl in Timeline.entries) {
                val look = looks()[tl] ?: continue
                val items = LivePrompts.CHIPS.mapIndexed { i, chip -> "chip_$i" to LabSentences.split(OfflineLines.line(chip, look, r, reg)) }.toMap()
                val job = runCatching { lab.prerender(session, tl.id, items) }.getOrNull() ?: continue
                var done = false
                while (!done && isActive) {
                    delay(5000)
                    val (d, got) = runCatching { lab.prerenderStatus(job) }.getOrElse { false to emptyMap() }
                    done = d
                    if (done) got.forEach { (key, urls) ->
                        val sentences = items[key] ?: return@forEach
                        urls.zip(sentences).forEach { (u, text) -> runCatching { cache.put(ClipKey.of(session, tl.id, text), lab.download(u)) } }
                    }
                }
            }
            set { it.copy(prerendering = false) }
        }
    }

    /** "Delete my face and voice" (FR-C.7): the lab session, local clips, recordings and the photo. */
    fun deleteAll(after: () -> Unit) = scope.launch(Dispatchers.IO) {
        endCall()
        LabStore.deleteAll(context, lab)
        // Spec lab-call-phone-cache PC-9: the whole phone cache goes too.
        com.watchage.futureself.lab.LabCacheSync.wipe(context)
        FutureSelfStore.delete(context)
        set { LabUi() }
        withContext(Dispatchers.Main) { after() }
    }

    // ---------------------------------------------------------------- the call (FR-C.2 to FR-C.6)

    private var session: LiveSession? = null
    /** One player per future, both prepared before the call, so a switch never waits (FSV2-2.7, 2.8). */
    private val planners = HashMap<Timeline, PlaybackPlanner>()
    private val players = HashMap<Timeline, LabPlayer>()
    private val planner: PlaybackPlanner? get() = planners[_ui.value.timeline]
    /** The speaking future's player. */
    val player: LabPlayer? get() = players[_ui.value.timeline]
    fun playerFor(t: Timeline): LabPlayer? = players[t]

    /** Word-timed captions (spec future-self-live-captions): the clip being shown, on that clip's position. */
    val captionTrack = com.watchage.futureself.CaptionTrack()
    private var captionUrl: String? = null
    private var voiceClock = false
    private val wordsByClip = HashMap<String, List<com.watchage.futureself.CaptionWord>>()

    /** Read once per frame on the main thread by the captions view. Loads a clip's words when it starts. */
    fun captionClock(): Long {
        if (voiceClock) return voice?.positionMs() ?: 0L
        val p = player ?: return 0L
        val url = p.clipUrl()
        if (url != captionUrl) {
            val words = url?.let { wordsFor(it, p.durationMs()) }
            if (url == null || words != null) { captionUrl = url; captionTrack.set(words.orEmpty()) }
        }
        return p.positionMs()
    }

    /** The clip's words: the lab's Whisper times aligned to the script, else the estimate over the clip. Null until the duration is known. */
    private fun wordsFor(url: String, durationMs: Long): List<com.watchage.futureself.CaptionWord>? {
        wordsByClip[url]?.let { return it }
        val side = File("$url.captions.json")
        if (!side.isFile) return emptyList<com.watchage.futureself.CaptionWord>().also { wordsByClip[url] = it }   // idle loop or filler: no words
        if (durationMs <= 0) return null
        val o = runCatching { com.google.gson.JsonParser.parseString(side.readText()).asJsonObject }.getOrNull() ?: return emptyList()
        val text = o.get("text")?.asString.orEmpty()
        val whisper = o.get("words")?.takeIf { it.isJsonArray }?.let { com.watchage.futureself.WordTimings.parseCaptionsJson(it.toString()) }.orEmpty()
        val words = if (whisper.isNotEmpty()) com.watchage.futureself.WordTimings.align(text, whisper, durationMs) else com.watchage.futureself.WordTimings.estimate(text, durationMs)
        wordsByClip[url] = words
        return words
    }
    private var fade: Job? = null
    private var mic: MicStream? = null
    private var voice: OfflineVoice? = null
    private var timer: Job? = null
    private var stopJob: Job? = null
    private var labSession: String? = null
    @Volatile private var turn = 0

    // Spec lab-call-no-answer NA-5: what the mic heard around each Gemini turn.
    private var geminiTurns = 0
    @Volatile private var userSpeaking = false
    @Volatile private var lastSpeechEdgeMs = 0L

    // Spec lab-call-no-answer NA-1: at most one /speak per session in flight.
    private val inflight = SpeakInFlight()

    private fun speakInFlight() = inflight.active()

    /** Stops the request in flight: closes its connection and tells the lab (it stops between stages there). */
    private fun cancelInFlight(why: String) {
        val (call, rid) = inflight.take(why) ?: return
        val sid = labSession
        LabLog.i("speak", "cancel req=${rid ?: "?"}: $why")
        call?.cancel()
        if (rid != null && sid != null) scope.launch(Dispatchers.IO) { lab.cancelSpeak(sid, rid) }
    }
    /** A new turn (a question, a barge-in, a switch, a chip): the answer in flight is no longer wanted. */
    private fun bumpTurn(why: String): Int { val t = ++turn; if (why != "new turn") pendingReply = null; cancelInFlight(why); return t }

    /** Fix 3 Dec: the newest Gemini turn that arrived while an answer was still being made (played after it). Main thread only. */
    private var pendingReply: Pair<String, Int>? = null

    /** The answer in flight is finished (played, failed or dropped): the waiting Gemini turn, if any, starts now. */
    private fun startPending() {
        val p = pendingReply ?: return
        if (inflight.active()) return
        pendingReply = null
        // P2 fix 4 Dec: an unprompted continuation that is still unprompted (no words, speech, chip or switch since) is not rendered.
        if (pendingUnprompted && !inputSinceTurn) {
            pendingUnprompted = false
            LabLog.i("turn", "gemini turn ${p.second} not rendered: unprompted, and still no input from the user (no GPU used)")
            return
        }
        pendingUnprompted = false
        answer(p.first, p.second)
    }

    private fun clearWeakNotice() {
        if (_ui.value.notice == LabRecovery.WEAK_LINE || _ui.value.notice == LabRecovery.RESETTING) set { it.copy(notice = null) }
    }
    private val reply = StringBuilder()
    private val captions = ArrayList<Caption>()

    private fun idle(tl: Timeline) = Clip.Idle(cache.file("idle_${tl.id}").path)
    private fun fillers(tl: Timeline) = LabConstants.FILLERS.map { Clip.Filler(cache.file("${it}_${tl.id}").path) }.filter { File(it.url).isFile }

    /** Task 11: the silent thinking clips the lab rendered for this future (saved as think_<n>_<future> like the fillers). */
    private fun thinks(tl: Timeline) = (0 until 3).map { Clip.Think(cache.file("think_${it}_${tl.id}").path) }.filter { File(it.url).isFile }

    /** Starts the realistic call on the main thread. */
    /** The person's box from the idle loop's matte, as shares (0..1) of the picture (FSV2-11.4). */
    /** Compose state, so the call re-fits the person once the box is known (RC-2.2). */
    var personBox: com.watchage.futureself.Box? by androidx.compose.runtime.mutableStateOf(null); private set
    /** The lab video's picture height in px (for the upscaling cap, RC-2 user update). */
    var sourceHeight: Float by androidx.compose.runtime.mutableStateOf(1280f); private set

    /**
     * RR-3.1: the person's Lab mean and sd (matte above 0.5) from the same first frames, once per call. Compose state,
     * held in [RealCallStats] so the call screen reads it without a new parameter.
     */
    var personStats: com.watchage.futureself.LabStats?
        get() = RealCallStats.person
        private set(v) { RealCallStats.person = v }

    private fun matteBox(f: File): com.watchage.futureself.Box? = runCatching {
        val r = android.media.MediaMetadataRetriever()
        val acc = com.watchage.futureself.LabStats.Accumulator()
        try {
            r.setDataSource(f.path)
            // RC-2.2: the union of the person's box over the first second, so a nod or a lean is never cut.
            var u: com.watchage.futureself.Box? = null
            for (t in longArrayOf(200_000, 600_000, 1_000_000)) {
                val frame = r.getFrameAtTime(t) ?: continue
                val half = frame.width / 2
                sourceHeight = frame.height.toFloat()
                val step = 8
                val w = half / step; val h = frame.height / step
                val a = FloatArray(w * h) { i -> (frame.getPixel(half + (i % w) * step, (i / w) * step) shr 16 and 255) / 255f }
                for (i in a.indices) if (a[i] > 0.5f) {
                    val p = frame.getPixel((i % w) * step, (i / w) * step)
                    acc.add((p shr 16 and 255) / 255f, (p shr 8 and 255) / 255f, (p and 255) / 255f)
                }
                frame.recycle()
                val b = com.watchage.futureself.PackedAlpha.personBox(a, w, h) ?: continue
                val n = com.watchage.futureself.Box(b.left / w, b.top / h, b.right / w, b.bottom / h)
                u = u?.let { o -> com.watchage.futureself.Box(minOf(o.left, n.left), minOf(o.top, n.top), maxOf(o.right, n.right), maxOf(o.bottom, n.bottom)) } ?: n
            }
            personStats = acc.stats()
            u
        } finally { r.release() }
    }.getOrNull()

    private fun startDemoTimer() {
        val t0 = SystemClock.elapsedRealtime()
        timer = scope.launch { while (isActive) { set { it.copy(elapsedMs = SystemClock.elapsedRealtime() - t0) }; delay(500) } }
    }

    fun startCall(timeline: Timeline, demo: Boolean = false) {
        // One session per call (FSV2-1): a second start while calling does nothing.
        if (_ui.value.calling) return
        set { it.copy(calling = true) }
        scope.launch {
            val sid = LabStore.session(context) ?: return@launch
            labSession = sid
            val reg = registry() ?: return@launch
            val all = looks()
            // A future whose idle loop is missing failed to render: offer only the other (FSV2-8.1).
            val ready = all.keys.filter { cache.file("idle_${it.id}").isFile }
            val start = if (timeline in ready) timeline else ready.firstOrNull() ?: timeline
            val look = all[start] ?: return@launch
            set { it.copy(callState = LiveState.CONNECTING, timeline = start, available = ready, captions = emptyList(), notice = null, candlelight = false) }
            captions.clear()
            ready.firstOrNull()?.let { t -> scope.launch(Dispatchers.IO) { personBox = matteBox(cache.file("idle_${t.id}")) } }
            for (t in ready) {
                val plan = PlaybackPlanner(idle(t), fillers(t), thinks(t))
                planners[t] = plan
                players[t] = LabPlayer(context, plan).also { it.player.volume = if (t == start) 1f else 0f; watch(it) }
            }
            requestFocus()
            voice = OfflineVoice(context, media = true) { }
            // Audio token (the model is the token's, spec gemini-4-live-upgrade): the Live model only answers in audio, so
            // the reply comes from its transcript.
            // Spec lab-call-speed SP-8: today's greeting, if it was rendered ahead for this exact looks age: played at once, and the model told.
            val greeting = withContext(Dispatchers.IO) { cachedGreeting(start, look) }
            LabLog.i("greeting", if (greeting != null) "cached greeting found (${greeting.clips.size} clips)" else "no cached greeting: Gemini opens live")
            LabLog.i("worker", "live token requested")
            // User update 3 Dec: Gemini 4 Live often needed 20-70 s or failed to set up; the call starts on 3.8 (the Worker's
            // fallback token, locked to gemini-3.8-live), with no second model to wait for.
            val token = withContext(Dispatchers.IO) { ghost.liveToken(fallback = true) }
            LabLog.i("worker", if (token == null) "live token FAILED (see GhostDoctorClient warning)" else "live token received (masked)")
            if (token == null) {
                // Demo mode keeps the call: the faces idle and the chips play their saved answers.
                if (demo) { set { it.copy(callState = LiveState.LIVE, notice = "Demo call: tap a question.") }; startDemoTimer(); return@launch }
                set { it.copy(callState = LiveState.ENDED, notice = LivePrompts.TOKEN_FAILED) }; return@launch
            }
            val s = LiveSession(OkHttpLiveConnector(ghost.http, token), reg, look, events, textMode = true,
                openingSaid = greeting?.text, startModel = com.watchage.futureself.LiveConstants.FALLBACK_MODEL,
                // P1-b: diagnostic only, debug builds, when the flag file files/gemini_minimal exists (adb run-as ... touch).
                diagnosticMinimal = com.watchage.BuildConfig.DEBUG && java.io.File(context.filesDir, "gemini_minimal").exists(),
            ) { block -> scope.launch(Dispatchers.Default) { block() } }
            LabLog.i("gemini", "connecting")
            micFirstChunk = true
            inputSinceTurn = true            // the opening greeting is asked for by the app (CONNECTED), so it is prompted
            s.other = all.entries.firstOrNull { it.key != start && it.key in ready }?.value
            session = s
            s.start()
            // LS-2: the mic goes through the echo guard, so the speaker's own filler never counts as the user talking.
            mic = MicStream(onChunk = { b, n -> micChunk(s, b, n) }, onSpeaking = { }).also { it.start() }
            greeting?.let { playGreeting(it, start, sid) }
            timer = scope.launch {
                while (isActive) { val now = SystemClock.elapsedRealtime(); s.tick(now); set { it.copy(elapsedMs = s.elapsed(now)) }; delay(500) }
            }
        }
    }

    /** Task 11: the lab's versions as read at call start (for the phone-cache lookup of a chip answer without a network call). */
    @Volatile private var chipVersions: Map<String, String>? = null

    /** The real (lab-aged) face of [tl] at its exact looks age, from the phone cache; null when not stored. For the end card (3 Dec). */
    fun realFace(tl: Timeline, look: TimelineLook): Bitmap? = runCatching {
        val hash = cacheSync.recordingHash() ?: return null
        val chron = chronological() ?: return null
        val bucket = LabCache.bucket(LabCache.exactAge(look.looksAge, chron))
        val bytes = LabCache(cacheSync.root, hash).load(LabCache.key(tl.id, bucket, "face")) ?: return null
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }.getOrNull()

    /** SP-8: today's greeting as stored: its text, its sentences and the clip of each. */
    private class CachedGreeting(val text: String, val sentences: List<String>, val clips: List<ByteArray>)

    /** The greeting stored for [look]'s future at its exact looks age, with the versions the lab reports now; null when there is none. */
    private fun cachedGreeting(tl: Timeline, look: TimelineLook): CachedGreeting? = runCatching {
        val hash = cacheSync.recordingHash() ?: return null
        val versions = lab.versions() ?: return null
        chipVersions = versions
        val chron = chronological() ?: return null
        val habit = registry()?.steps()?.firstOrNull()?.habit?.label
        val g = GreetingLine.job(tl, look.looksAge, chron, habit)
        val files = LabCache(cacheSync.root, hash).greeting(tl.id, g.bucket, g.age, g.hash, g.sentences.size, versions) ?: return null
        CachedGreeting(g.text, g.sentences, files.map { it.readBytes() })
    }.getOrNull()

    /** Task 11: the answer to chip [question] stored on the phone (rendered ahead by the lab), or null. Uses the versions read at call start. */
    private fun cachedChip(tl: Timeline, look: TimelineLook, question: String): CachedGreeting? = runCatching {
        val versions = chipVersions ?: return null
        val hash = cacheSync.recordingHash() ?: return null
        val chron = chronological() ?: return null
        val age = LabCache.exactAge(look.looksAge, chron)
        val a = LabCache(cacheSync.root, hash).chip(tl.id, LabCache.bucket(age), age, question, versions) ?: return null
        val sentences = LabSentences.split(a.text).take(4)
        if (sentences.size != a.files.size) return null
        CachedGreeting(a.text, sentences, a.files.map { it.readBytes() })
    }.getOrNull()

    /** Plays the cached greeting as the call's first answer (the chip path: clips in the session cache, then play now). */
    private suspend fun playGreeting(g: CachedGreeting, tl: Timeline, sid: String, question: String? = null) {
        val plan = planners[tl] ?: return
        val files = withContext(Dispatchers.IO) {
            g.sentences.zip(g.clips).map { (text, bytes) ->
                cache.put(ClipKey.of(sid, tl.id, text), bytes).also { f ->
                    val side = File(f.path + ".captions.json")
                    if (!side.isFile) runCatching { side.writeText(com.google.gson.JsonObject().apply { addProperty("text", text) }.toString()) }
                }
            }
        }
        if (question != null) caption(true, question)
        caption(false, g.text)
        plan.playNow(files.map { it.path })?.let { players[tl]?.show(it) }
        LabLog.i(if (question == null) "greeting" else "chip", "playing the cached ${if (question == null) "greeting" else "chip answer"} (${files.size} clips)")
    }

    private val SPEECH_WINDOW_MS = 20_000L
    @Volatile private var micPeak = 0f
    @Volatile private var micPeakAt = 0L
    private val echo = EchoGuard()
    private val silence = ShortArray(8192)

    /** On the mic thread: level -> speaking edges through [echo]; Gemini hears silence instead of the speaker's echo. */
    private fun micChunk(s: LiveSession, b: ShortArray, n: Int) {
        var sum = 0.0
        for (i in 0 until n) { val v = b[i] / 32768.0; sum += v * v }
        val now = SystemClock.elapsedRealtime()
        val rms = kotlin.math.sqrt(sum / n.coerceAtLeast(1)).toFloat()
        if (micFirstChunk) { micFirstChunk = false; LabLog.i("mic", "first chunk captured (${n} samples)") }
        // P2-a: the loudest chunk since the previous Gemini turn, read when a Gemini turn completes.
        if (rms > peakSinceTurn) peakSinceTurn = rms
        // Every 5 s: the loudest chunk (so the speech threshold can be checked on a real phone).
        if (rms > micPeak) micPeak = rms
        if (now - micPeakAt >= 5000) { if (micPeakAt != 0L) LabLog.i("mic", "peak ${"%.3f".format(micPeak)} in 5 s (speech counts above ${EchoGuard.QUIET}, over playback above ${EchoGuard.LOUD})"); micPeak = 0f; micPeakAt = now }
        echo.level(rms, now)?.let { speaking -> scope.launch { onSpeaking(speaking) } }
        if (echo.pass(now) || n > silence.size) s.sendAudio(b, n) else s.sendAudio(silence, n)
    }

    /** The player says what it shows: anything but the idle loop has sound (filler, answer). */
    private fun watch(p: LabPlayer) {
        p.onClip = { c -> if (p === player) { echo.playback(c !is Clip.Idle && c !is Clip.Think, SystemClock.elapsedRealtime()); if (c is Clip.Filler) LabLog.i("player", "filler (${planner?.fillersSinceAnswer ?: 0} of ${PlaybackPlanner.MAX_FILLERS})") else if (c is Clip.Answer) LabLog.i("player", "answer clip ${c.index} playing") } }
    }

    /** User voice edges: barge-in while answering; after a short quiet, the filler starts at once. */
    private fun onSpeaking(speaking: Boolean) {
        userSpeaking = speaking
        if (speaking) inputSinceTurn = true
        lastSpeechEdgeMs = SystemClock.elapsedRealtime()
        val plan = planner ?: return
        renderer()?.listening = speaking
        stopJob?.cancel()
        if (speaking) {
            if (plan.isAnswering) { bumpTurn("barge-in"); player?.show(plan.cancel()); set { it.copy(candlelight = false) } }
            return
        }
        stopJob = scope.launch {
            delay(LabConstants.END_OF_SPEECH_MS)
            plan.userStopped()?.let { player?.show(it) }
        }
    }

    @Volatile private var micFirstChunk = false
    /** P2: any input since the previous Gemini turn (words Gemini heard, a speech edge, a chip, a switch, the call's opening). */
    @Volatile private var inputSinceTurn = false
    /** Main thread: the waiting reply is an unprompted continuation. */
    private var pendingUnprompted = false
    /** P2-a diagnostic: the loudest mic chunk since the previous Gemini turn (RMS 0..1). */
    @Volatile private var peakSinceTurn = 0f
    /** P2-a: Gemini's transcription of the user since the last Gemini turn (characters only). */
    @Volatile private var heardChars = 0
    @Volatile private var firstTextAt = 0L
    @Volatile private var firstSentenceAt = 0L
    private val SENTENCE_END = Regex("[.!?\u2026][\"')\\]]*\\s")

    private val events = object : LiveEvents {
        override fun onModel(model: String, fallbackReason: String?) =
            LabLog.i("gemini", if (fallbackReason == null) "model $model" else "fallback to $model: $fallbackReason")
        override fun onState(state: LiveState) = set { it.copy(callState = state) }
        override fun onCaption(fromUser: Boolean, text: String) {
            if (fromUser) heardChars += text.trim().length          // P2-a: what Gemini heard of the user (a length, never the words)
            if (fromUser && text.isNotBlank()) inputSinceTurn = true
            caption(fromUser, text)
        }
        override fun onTiming(step: String, detail: String) = LabLog.i("gemini", "$step: $detail")
        override fun onText(text: String) {
            synchronized(reply) {
                val now = SystemClock.elapsedRealtime()
                if (reply.isEmpty()) firstTextAt = now
                reply.append(text)
                // Task 19: when the first sentence is complete (an end mark followed by more text or a space), which is when the
                // lab could start on it if sentences were sent as they arrive.
                if (firstSentenceAt == 0L && SENTENCE_END.containsMatchIn(reply)) firstSentenceAt = now
            }
        }
        override fun onSetupComplete(model: String, ms: Long) = LabLog.i("gemini", "setupComplete ${ms} ms after the socket opened ($model)")
        override fun onTurnComplete() {
            val text = synchronized(reply) { reply.toString().also { reply.setLength(0) } }.trim()
            // Spec lab-call-no-answer NA-5: every Gemini turn, with what the mic and the speaker were doing.
            val gturn = ++geminiTurns
            val now = SystemClock.elapsedRealtime()
            val last = lastSpeechEdgeMs
            val afterSpeech = userSpeaking || (last != 0L && now - last < SPEECH_WINDOW_MS)
            LabLog.i("gemini", "turn $gturn: ${text.length} chars, after user speech ${if (afterSpeech) "yes" else "no"}" +
                (if (last != 0L) " (last mic speech ${(now - last) / 1000.0} s ago)" else " (no mic speech yet)") +
                ", clip playing ${if (echo.playing) "yes" else "no"}, answer pending ${if (inflight.active()) "yes" else "no"}" +
                // P2-a: did Gemini hear user words before this turn, and how loud was the mic since the previous turn. Fix 4 Dec: the
                // 2 s window ended before the user's words (Gemini answers seconds later), so it read 0.000 while Gemini heard 20
                // characters; the peak since the previous turn, in dBFS too, is the real reading. Diagnostic only, it decides nothing.
                ", gemini heard $heardChars chars of the user, mic peak since the last turn ${"%.4f".format(peakSinceTurn)} " +
                "(${MicLevel.dbfs(peakSinceTurn)} dBFS), input since the last turn ${if (inputSinceTurn) "yes" else "no"}")
            heardChars = 0; peakSinceTurn = 0f
            // Fix 4 Dec (P2): a turn with no input of any kind since the previous Gemini turn (no words heard by Gemini, no speech edge,
            // no chip, no switch, and not the opening greeting) is an unprompted continuation. It never cuts in on an answer.
            val prompted = inputSinceTurn
            if (text.isNotEmpty()) inputSinceTurn = false
            // Task 19 (lab-call-speed, log only): Gemini's gap after the user stops talking, to its first text and to the whole
            // reply (the lab gets the reply only when the turn is complete). Counted only when the turn follows a speech end.
            val first = firstTextAt; firstTextAt = 0L
            val sentence = firstSentenceAt.takeIf { it != 0L } ?: now; firstSentenceAt = 0L
            if (text.isNotEmpty() && !userSpeaking && last != 0L && first >= last) {
                LabLog.i("timing", "gemini gap: first text ${first - last} ms, first sentence ${sentence - last} ms, whole reply ${now - last} ms " +
                    "after the user stopped; sending the first sentence early would save ${now - sentence} ms (turn $gturn)")
            }
            if (text.isEmpty()) { scope.launch { emptyScript() }; return }
            // Fix 3 Dec: a T4 needs 33-42 s for one sentence, and Gemini's next turn often came sooner, so each turn cancelled the
            // last and nothing ever played. Now a turn that arrives while an answer is still being made waits (only the newest),
            // and starts when that answer is done. A barge-in, a chip or a switch still cancels at once.
            scope.launch {
                if (inflight.active()) {
                    // P2 fix 4 Dec: an unprompted turn waits behind the answer (it never cancels it) and, if there is still no input when
                    // that answer is done, it is not sent to the lab (no GPU). A prompted pending reply is never replaced by an unprompted one.
                    if (!prompted) {
                        if (pendingReply == null) { pendingReply = text to gturn; pendingUnprompted = true }
                        LabLog.i("turn", "gemini turn $gturn is unprompted: it waits and does not cut in")
                        return@launch
                    }
                    pendingReply = text to gturn; pendingUnprompted = false
                    // User decision 3 Dec: once the older answer has a clip on screen, the newer reply cuts in: the sentence still being
                    // made stops and the lab starts on the new one (the clip on screen finishes). Before its first clip, it waits.
                    if (planner?.current is Clip.Answer) {
                        LabLog.i("turn", "gemini turn $gturn cuts in: the rest of the older answer is dropped")
                        cancelInFlight("a newer reply cuts in")
                    } else LabLog.i("turn", "gemini turn $gturn waits: the answer before it is still being made")
                } else answer(text, gturn)
            }
        }
        override fun onEnded(reason: EndReason) {
            set { it.copy(callState = LiveState.ENDED, notice = if (reason == EndReason.DROPPED) LivePrompts.NO_NETWORK else it.notice) }
        }
    }

    private fun caption(fromUser: Boolean, text: String) = synchronized(captions) {
        val last = captions.lastOrNull()
        if (last != null && last.fromUser == fromUser) captions[captions.size - 1] = last.copy(text = (last.text + " " + text.trim()).trim())
        else captions += Caption(fromUser, text.trim())
        while (captions.size > 6) captions.removeAt(0)
        set { it.copy(captions = captions.toList()) }
    }

    /**
     * One reply (spec lab-call-stuck-filler): sentences to the lab, clips queued as they arrive. A failure is retried
     * once ("The line is weak. Trying again..."); a forgotten session is set up again from the saved recording first;
     * after that the on-device call takes over with the same question. The filler never loops (PlaybackPlanner).
     */
    private fun answer(text: String, gturn: Int = 0) {
        val plan = planner ?: return; val sid = labSession ?: return
        caption(false, text)
        val myTurn = bumpTurn("new turn")
        val rid = "t$myTurn-" + Integer.toHexString(java.util.concurrent.ThreadLocalRandom.current().nextInt(0x1000, 0xffff))
        inflight.begin(myTurn)          // pending from now on: an empty Gemini turn must not drop it
        LabLog.turn()
        LabLog.i("turn", "script ${text.length} chars, ${LabSentences.split(text).take(4).size} sentences, gemini turn $gturn, req=$rid")
        if (!plan.isAnswering) plan.userStopped()?.let { player?.show(it) } else { plan.nextAnswer(); player?.dropQueued() }
        val sentences = LabSentences.split(text).take(4)
        val tl = _ui.value.timeline
        val question = synchronized(captions) { captions.lastOrNull { it.fromUser }?.text }
        val turnStart = SystemClock.elapsedRealtime()
        val speakJob = scope.launch(Dispatchers.IO) {
            var session = sid
            var retries = 0
            while (true) {
                if (myTurn != turn) { LabLog.i("turn", "req=$rid dropped: a newer turn replaced it"); clearWeakNotice(); return@launch }
                var got = 0
                val r = runCatching {
                    lab.speak(session, tl.id, sentences, rid, onCall = { c ->
                        if (!inflight.attach(myTurn, c, rid)) c.cancel()
                    }) { line ->
                        // P3: a line of a request cancelled on purpose is never downloaded or played later.
                        if (inflight.cancelledWhy(myTurn) != null) return@speak
                        if (line.error != null && line.url == null) throw SpeakStageException(line.error.substringBefore(':'), line.error.substringAfter(": "))
                        val u = line.url ?: return@speak
                        val t0 = SystemClock.elapsedRealtime()
                        val f = cache.get(ClipKey.of(session, tl.id, line.text)) ?: cache.put(ClipKey.of(session, tl.id, line.text), lab.download(u))
                        LabLog.i("download", "sentence ${line.index}: ${f.length()} bytes in ${SystemClock.elapsedRealtime() - t0} ms")
                        // The clip's script and word times travel with it (the demo copies them too).
                        runCatching { File(f.path + ".captions.json").writeText(com.google.gson.JsonObject().apply {
                            addProperty("text", line.text)
                            line.words?.let { add("words", com.google.gson.JsonParser.parseString(it)) }
                        }.toString()) }
                        got++
                        if (got == 1) LabLog.i("timing", "first sentence ready after ${SystemClock.elapsedRealtime() - turnStart} ms")
                        scope.launch {
                            if (myTurn != turn) return@launch
                            plan.answer(line.index, f.path); player?.queued()
                            if (_ui.value.notice == LabRecovery.WEAK_LINE || _ui.value.notice == LabRecovery.RESETTING) set { it.copy(notice = null) }
                            LabLog.i("player", "sentence ${line.index} handed to the player")
                            // A newer reply was waiting for this answer's first clip: it cuts in now (the clip plays on).
                            // P2 fix (4 Dec, seen 02:42:10): an unprompted waiting turn must not cut in here either.
                            if (pendingReply != null && !pendingUnprompted) cancelInFlight("a newer reply cuts in")
                        }
                    }
                }
                // NA-1/NA-4: a request cancelled because a newer turn started is not a failure and is not retried.
                if (got == 0 && myTurn != turn) { LabLog.i("turn", "req=$rid dropped: a newer turn replaced it"); clearWeakNotice(); return@launch }
                // Fix 4 Dec (P3): a request cancelled on purpose (a cut-in, a barge-in, a hang-up, a switch) is not a failure either,
                // even before the newer turn has its number: no retry, no failure count, no on-device fallback.
                inflight.cancelledWhy(myTurn)?.let { why ->
                    LabLog.i("turn", "req=$rid ended: cancelled on purpose ($why), not a failure; $got sentences had arrived")
                    clearWeakNotice()
                    if (got > 0) scope.launch { if (myTurn == turn) plan.answerComplete() }
                    return@launch
                }
                if (got > 0) {
                    val total = SystemClock.elapsedRealtime() - turnStart
                    LabLog.i("timing", "$got of ${sentences.size} sentences in $total ms, average ${total / got} ms per line")
                    // Some or all of the answer arrived: play what came (a retry would repeat it).
                    r.exceptionOrNull()?.let { LabLog.i("turn", "stopped after $got sentences: ${it.javaClass.simpleName}") }
                    scope.launch { if (myTurn == turn) plan.answerComplete() }
                    return@launch
                }
                val failure = LabRecovery.classify(r.exceptionOrNull() ?: SpeakStageException("unknown", "no clip"))
                val action = LabRecovery.next(failure, retries, canResetup = saved.valid())
                LabLog.i("turn", "failure $failure -> $action")
                when (action) {
                    LabAction.RETRY -> {
                        retries++
                        // NA-4: the notice shows only when a retry really starts; the old request stops first (same request id).
                        val started = LabRetry.begin(myTurn, { turn }, { lab.cancelSpeak(session, rid) },
                            { set { it.copy(notice = LabRecovery.WEAK_LINE) } }, { clearWeakNotice() })
                        if (!started) { LabLog.i("turn", "req=$rid retry dropped: a newer turn replaced it"); return@launch }
                        LabLog.i("turn", "req=$rid retry starts")
                    }
                    LabAction.RESETUP_THEN_RETRY -> {
                        retries++
                        val started = LabRetry.begin(myTurn, { turn }, { lab.cancelSpeak(session, rid) },
                            { set { it.copy(notice = LabRecovery.RESETTING) } }, { clearWeakNotice() })
                        if (!started) { LabLog.i("turn", "req=$rid retry dropped: a newer turn replaced it"); return@launch }
                        session = resetup() ?: run { labUnavailable(myTurn, question ?: text); return@launch }
                    }
                    LabAction.FALLBACK_TO_DEVICE, LabAction.ERROR_STATE -> { labUnavailable(myTurn, question ?: text); return@launch }
                }
            }
        }
        // The request is no longer in flight once the turn ends, however it ends.
        speakJob.invokeOnCompletion { inflight.finish(myTurn); scope.launch { startPending() } }
    }

    /** LS-5: an empty script from Gemini is an error state: no lab call, the filler stops, the user can ask again. */
    private fun emptyScript() {
        val plan = planner ?: return
        // Spec lab-call-no-answer NA-3 (changes LS-5): an empty turn never drops a pending lab answer.
        when (LabRecovery.emptyTurn(speakInFlight(), plan.hasAnswerClip, plan.isAnswering)) {
            EmptyTurn.IGNORE_PENDING -> { LabLog.i("gemini", "empty turn ignored: an answer is pending"); return }
            EmptyTurn.NOTHING -> return
            EmptyTurn.ERROR_STATE -> Unit
        }
        LabLog.i("gemini", "empty script: error state")
        bumpTurn("empty turn")
        player?.show(plan.cancel())
        plan.resetFillers()
        set { it.copy(notice = LabRecovery.EMPTY_SCRIPT) }
    }

    /** Called with the user's question when the lab path ends (LS-5); the view model switches to the on-device call. */
    var onLabUnavailable: (String) -> Unit = {}

    private fun labUnavailable(myTurn: Int, question: String) {
        if (myTurn != turn) return
        pendingReply = null
        LabLog.i("turn", "lab unavailable: switching to the on-device call")
        scope.launch(Dispatchers.Main) { onLabUnavailable(question) }
    }

    /** LS-4: the lab forgot the session: set it up again from the saved take; the new session id, or null. */
    private suspend fun resetup(): String? = withContext(Dispatchers.IO) {
        val lk = looks(); val age = chronological() ?: return@withContext null
        if (lk.isEmpty() || !saved.valid()) return@withContext null
        LabLog.i("setup", "re-setup from the saved recording")
        val declining = lk.values.firstOrNull { it.declining }?.timeline?.id ?: Timeline.AS_IS.id
        val up = LabUpload(photoFile, videoFile, consentFile,
            LabConstants.TIMELINES.associateWith { id -> lk.getValue(Timeline.entries.first { it.id == id }).looksAge.coerceIn(10.0, 110.0) },
            age.coerceIn(10.0, 110.0), declining)
        val sid = runCatching { cacheSync.open(up) }.getOrElse { e ->
            LabLog.i("setup", "re-setup refused: ${e.javaClass.simpleName}")
            if (e is com.watchage.futureself.lab.UnderAgeException) saved.delete()
            return@withContext null
        }
        LabStore.setSession(context, sid)
        val t0 = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - t0 < RESETUP_MAX_MS) {
            val built = lab.buildStatus(sid)
            val st = built?.status
            if (st?.error != null) { LabLog.i("setup", "re-setup failed at ${st.error}"); return@withContext null }
            if (st?.done == true) {
                cacheSync.storeBuilt(built.items)
                st.clips.forEach { (tl, m) -> m.forEach { (name, url) -> runCatching { cache.put("${name}_$tl", lab.download(url)) } } }
                labSession = sid
                LabLog.i("setup", "re-setup done in ${(SystemClock.elapsedRealtime() - t0) / 1000} s")
                return@withContext sid
            }
            delay(3000)
        }
        LabLog.i("setup", "re-setup took too long")
        null
    }

    // ---------------------------------------------------------------- debug panel (LS-6)

    fun toggleDebug() = set { it.copy(debugOpen = !it.debugOpen) }

    /** "Test lab": /health, then one short /speak ("Hello.") and its download, each stage reported. */
    suspend fun testLab(): List<String> = withContext(Dispatchers.IO) {
        val out = ArrayList<String>()
        out += "lab configured: ${lab.configured}"
        val t0 = SystemClock.elapsedRealtime()
        val healthy = lab.healthy()
        out += "health: ${if (healthy) "ok" else "FAILED"} (${SystemClock.elapsedRealtime() - t0} ms)"
        val sid = LabStore.session(context)
        if (sid == null) { out += "session: none saved"; return@withContext out }
        val st = lab.status(sid)
        out += "session ${sid.take(6)}\u2026: " + when { st == null && lab.gone(sid) -> "unknown to the lab (404)"; st == null -> "no answer"; st.done -> "ready"; else -> "stage ${st.stage}" }
        if (st?.done != true) return@withContext out
        val t1 = SystemClock.elapsedRealtime()
        runCatching {
            var n = 0
            lab.speak(sid, _ui.value.timeline.id, listOf("Hello.")) { line ->
                n++
                out += "speak line ${line.index}: " + (line.error?.let { "error $it" } ?: "clip ${if (line.url != null) "yes" else "none"}") + " (${SystemClock.elapsedRealtime() - t1} ms)"
                line.url?.let { u -> val b = lab.download(u); out += "download: ${b.size} bytes" }
            }
            if (n == 0) out += "speak: no lines"
        }.onFailure { e -> out += "speak FAILED: ${e.javaClass.simpleName} ${LabLog.mask(e.message ?: "").take(120)}" }
        out
    }

    /** FR-C.6: this turn by candlelight: the on-device face speaks the reply with the phone's voice. */
    private fun candlelight(text: String) {
        val plan = planner ?: return
        player?.show(plan.cancel())
        set { it.copy(candlelight = true, notice = LabConstants.CANDLELIGHT) }
        voice?.speak(text, { ls -> renderer()?.lipSync = ls }) { words ->
            captionTrack.set(words); voiceClock = true
        }
        scope.launch {
            delay((1500 + text.length * 65L).coerceAtMost(20_000))
            set { it.copy(candlelight = false) }
            voiceClock = false; captionUrl = null
        }
    }

    fun chip(text: String) {
        val plan = planner ?: return; val sid = labSession ?: return
        val r = result(); val reg = registry(); val look = looks()[_ui.value.timeline]
        // Task 11: an answer rendered ahead by the lab (from Gemini's text) is played first; nothing stored -> the paths below, as before.
        if (look != null) cachedChip(_ui.value.timeline, look, text)?.let { g ->
            bumpTurn("chip")
            scope.launch { playGreeting(g, _ui.value.timeline, sid, text) }
            return
        }
        if (r != null && reg != null && look != null) {
            val sentences = LabSentences.split(OfflineLines.line(text, look, r, reg))
            val files = sentences.map { cache.get(ClipKey.of(sid, _ui.value.timeline.id, it)) }
            if (sentences.isNotEmpty() && files.all { it != null }) {
                bumpTurn("chip")
                caption(true, text); caption(false, sentences.joinToString(" "))
                // Prerendered clips carry no words from the lab: give each its script for the estimate.
                sentences.zip(files).forEach { (s, f) -> val side = File(f!!.path + ".captions.json"); if (!side.isFile) runCatching { side.writeText(com.google.gson.JsonObject().apply { addProperty("text", s) }.toString()) } }
                plan.playNow(files.map { it!!.path })?.let { player?.show(it) }
                return
            }
        }
        // Not cached yet: ask the brain like a spoken question.
        inputSinceTurn = true            // a suggested question is the user's input
        session?.sendText(text)
        plan.userStopped()?.let { player?.show(it) }
    }

    /**
     * Switch at any time, also mid-sentence (FSV2-2.8): the speaking player fades out over 400 ms and
     * goes back to its idle loop, the other one fades in. The same Live session gets a context turn.
     */
    fun switchTimeline(to: Timeline) {
        val from = _ui.value.timeline
        if (to == from || to !in _ui.value.available) return
        val look = looks()[to] ?: return
        bumpTurn("switch")                        // late clips of the old self's answer are dropped
        val old = players[from]; val oldPlan = planners[from]
        val new = players[to]
        set { it.copy(timeline = to, candlelight = false) }
        fade?.cancel()
        fade = scope.launch {
            val steps = 8
            for (i in 1..steps) {
                val k = i / steps.toFloat()
                old?.player?.volume = 1f - k
                new?.player?.volume = k
                delay(com.watchage.futureself.AgingConstants.CROSSFADE_MS / steps)
            }
            oldPlan?.let { p -> old?.show(p.cancel()) }
            // RC-1.4: whatever happened mid-fade, exactly the new future is heard now.
            val v = com.watchage.futureself.LabVolumes.of(players.keys, to)
            players.forEach { (t, p) -> p.player.volume = v[t] ?: 0f }
        }
        renderer()?.setLook(look.intensity.toFloat(), instant = false)
        inputSinceTurn = true            // a switch asks the other self to speak
        session?.switchTimeline(look)
    }

    fun toggleMute() { val m = !_ui.value.muted; session?.setMute(m); set { it.copy(muted = m) } }
    fun toggleCamera() = set { it.copy(cameraOn = !it.cameraOn) }
    fun toggleCaptions() = set { it.copy(captionsOn = !it.captionsOn) }
    /**
     * Speaker on: plain media, normal routing (speaker or headphones). Speaker off (user update): the voice-call stream,
     * so the voice comes from the earpiece like a phone call. [route] sets the phone's call routing to match.
     */
    fun toggleSpeaker(route: (Boolean) -> Unit) {
        val on = !_ui.value.speakerOn
        route(on)
        players.values.forEach { runCatching { it.earpiece(!on) } }
        set { it.copy(speakerOn = on) }
    }

    fun endCall() {
        pendingReply = null
        cancelInFlight("hang up")
        session?.end(EndReason.USER); session = null
        timer?.cancel(); timer = null; stopJob?.cancel()
        mic?.stop(); mic = null
        fade?.cancel(); fade = null
        // Stop the sound first, then release (FSV2-1.4).
        players.values.forEach { runCatching { it.player.volume = 0f; it.player.stop() } }
        val toRelease = players.values.toList()
        players.clear(); planners.clear()
        scope.launch(Dispatchers.Main) { toRelease.forEach { runCatching { it.release() } } }
        voice?.release(); voice = null
        abandonFocus()
        set { it.copy(calling = false, callState = null, candlelight = false) }
        // Task 4 (4 Dec): after the call the GPU is free: today's missing greetings (and chips) are rendered in this same session, so
        // the next call opens with its greeting at once. Already stored ones are skipped; nothing is uploaded or rebuilt.
        labSession?.let { sid -> runCatching { com.watchage.futureself.lab.LabCacheWorker.enqueueForSession(context, sid) } }
    }

    /** RC-1.3: one media focus request for the whole call (the players do not ask on their own). */
    private var focus: android.media.AudioFocusRequest? = null

    private fun requestFocus() {
        val am = context.getSystemService(android.media.AudioManager::class.java) ?: return
        val r = android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setOnAudioFocusChangeListener { }
            .build()
        focus = r
        runCatching { am.requestAudioFocus(r) }
    }

    private fun abandonFocus() {
        val r = focus ?: return; focus = null
        runCatching { context.getSystemService(android.media.AudioManager::class.java)?.abandonAudioFocusRequest(r) }
    }

    /** RC-1.6: true when the stream the call is using (media, or the voice call on the earpiece) is all the way down. */
    fun mediaVolumeZero(): Boolean = runCatching {
        val stream = if (_ui.value.speakerOn) android.media.AudioManager.STREAM_MUSIC else android.media.AudioManager.STREAM_VOICE_CALL
        context.getSystemService(android.media.AudioManager::class.java)?.getStreamVolume(stream) == 0
    }.getOrDefault(false)
}

/** Compose state shared by [LabController] (writer) and the real call screen (reader), RR-3.1. Null until the stats are read. */
object RealCallStats {
    var person: com.watchage.futureself.LabStats? by androidx.compose.runtime.mutableStateOf(null)
}
