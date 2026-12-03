package com.watchage.ui.futureself

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watchage.DEMO_MODE_KEY
import com.watchage.core.night.NightResult
import com.watchage.core.night.NightSpikeDetector
import com.watchage.data.HealthRepository
import com.watchage.dataStore
import com.watchage.engine.AgeResult
import com.watchage.futureself.CallBackend
import com.watchage.futureself.CallController
import com.watchage.futureself.CallState
import com.watchage.futureself.EndReason
import com.watchage.futureself.FaceMesh
import com.watchage.futureself.FaceStill
import com.watchage.futureself.FaceStillAnalyzer
import com.watchage.futureself.FutureAges
import com.watchage.futureself.FutureSelfStore
import com.watchage.futureself.LiveConstants
import com.watchage.futureself.LiveEvents
import com.watchage.futureself.LivePrompts
import com.watchage.futureself.LiveSession
import com.watchage.futureself.LiveState
import com.watchage.futureself.LipSync
import com.watchage.futureself.OfflineLines
import com.watchage.futureself.OkHttpLiveConnector
import com.watchage.futureself.Timeline
import com.watchage.futureself.TimelineLook
import com.watchage.futureself.audio.MicStream
import com.watchage.futureself.audio.OfflineVoice
import com.watchage.futureself.audio.PcmPlayer
import com.watchage.futureself.gl.AgingRenderer
import com.watchage.futureself.lab.LabStore
import com.watchage.network.GhostDoctorClient
import com.watchage.network.tools.ToolContext
import com.watchage.network.tools.ToolRegistry
import com.watchage.requiem.DemoNight
import com.watchage.requiem.NightReader
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import javax.inject.Inject

enum class Phase { LOADING, CONSENT, CAPTURE, PREPARING, REVEAL, CALL, CALIBRATING, NO_FACE, LAB_SETUP, LAB_CALL, END_CARD }

data class Caption(val fromUser: Boolean, val text: String)

data class FutureUi(
    val phase: Phase = Phase.LOADING,
    val looks: Map<Timeline, TimelineLook> = emptyMap(),
    val timeline: Timeline = Timeline.AS_IS,
    /** The timeline before the last switch, for the pumpkin's state blend and number relight. */
    val previous: Timeline = Timeline.AS_IS,
    /** uptimeMillis of the last switch, 0 when none. */
    val switchedAt: Long = 0L,
    val callState: LiveState? = null,
    val elapsedMs: Long = 0,
    val captions: List<Caption> = emptyList(),
    val captionsOn: Boolean = false,      // captions start off (user request)
    val muted: Boolean = false,
    /** Loudspeaker (on) or earpiece (off). */
    val speakerOn: Boolean = true,
    /** The small self-view in the corner. */
    val cameraOn: Boolean = true,
    val offline: Boolean = false,
    val error: String? = null,
    val ended: EndReason? = null,
    /** Loading: true while "The Reckoning" plays (skippable), then the calm loop (FSV2-5). */
    val reckoning: Boolean = false,
    /** The prepared futures are cached for this photo, so loading is a short loop only. */
    val cached: Boolean = false,
    /** Which call the end card closes, so Close returns to the right place. */
    val endedLab: Boolean = false,
    /** Spec lab-call-stuck-filler LS-5: "Lab unavailable, using on-device call" after the lab path ended mid-call. */
    val labNote: String? = null,
    val reminderSet: Boolean = false,
    /** Debug only: play the saved demo call from local files (FSV2-8.4). */
    val demo: Boolean = false
)

/** The future-self call (specs future-self-call, future-self-realistic, future-self-v2). */
@HiltViewModel
class FutureSelfViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: HealthRepository,
    private val client: GhostDoctorClient,
    private val nightReader: NightReader
) : ViewModel() {

    private val _ui = MutableStateFlow(FutureUi())
    val ui: StateFlow<FutureUi> = _ui.asStateFlow()
    private fun set(f: (FutureUi) -> FutureUi) { _ui.value = f(_ui.value) }

    /** The original photo, for the end card and the self-view fallback. */
    var original: Bitmap? = null; private set
    /** Built once the still is analysed; reused by every view of the face. */
    var renderer: AgingRenderer? = null; private set
    var revealRenderer: AgingRenderer? = null; private set
    /** A second renderer for the end card (the other future, side by side). */
    var otherRenderer: AgingRenderer? = null; private set

    private var registry: ToolRegistry? = null
    private var result: AgeResult.Computed? = null
    private var session: LiveSession? = null
    private var player: PcmPlayer? = null
    private var mic: MicStream? = null
    private var voice: OfflineVoice? = null
    private var timer: Job? = null
    private val captions = ArrayList<Caption>()
    private var chronological: Double? = null
    private var prepared = false
    private var labMode = false
    private var micOk = false

    /** The realistic call through the lab (spec future-self-realistic). */
    val lab = LabController(context, viewModelScope, client, { registry }, { result }, { chronological }, { _ui.value.looks }, { renderer })
        .also { it.onLabUnavailable = { q -> switchToDevice(q) } }

    /**
     * Spec future-self-background-preparation BP-4: reopening Future Self while a preparation runs (or after it expired) shows the
     * candle (or the question) instead of the reveal, once; it never starts a second job.
     */
    private var resumeChecked = false
    init {
        // Fix 4 Dec: a stored running phase with no live job is recovered first, so Call never opens a preparation nobody runs.
        viewModelScope.launch { runCatching { com.watchage.futureself.lab.prepare.Prepare.reconcile(context) } }
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(_ui, lab.ui) { f, l -> f.phase to l.step }.collect { (phase, step) ->
                if (resumeChecked) return@collect
                if (phase == Phase.REVEAL && (step == LabStep.UPLOAD || step == LabStep.BREWING || step == LabStep.EXPIRED)) {
                    resumeChecked = true
                    set { it.copy(phase = Phase.LAB_SETUP) }
                } else if (phase == Phase.LAB_SETUP || phase == Phase.CALL || phase == Phase.LAB_CALL) resumeChecked = true
            }
        }
    }

    /** LS-5: the question the user asked when the lab gave up, sent to the on-device call once it is live. */
    private var pendingQuestion: String? = null

    /** LS-5: end the lab path cleanly and carry on as the on-device call with the same question. Never loops. */
    private fun switchToDevice(question: String) {
        if (!labMode || ctl.state != CallState.LIVE) return
        lab.endCall()
        labMode = false
        pendingQuestion = question.takeIf { it.isNotBlank() }
        set { it.copy(phase = Phase.CALL, labNote = com.watchage.futureself.lab.LabRecovery.LAB_UNAVAILABLE, error = null) }
        openDevice(force = true)
    }
    /** True when the lab is configured in this build (Worker URL and token present). */
    val labConfigured: Boolean get() = lab.lab.configured

    // ---------------------------------------------------------------- the one call (FSV2-1)

    private val backend: CallBackend = object : CallBackend {
        override fun prepare() { ctl.onPrepared() }          // both futures are built before the call
        override fun openSession() { if (labMode) openLab() else openDevice() }
        override fun greet() = Unit                           // LiveSession sends the one opening line itself
        override fun sendContext(to: Timeline) {
            val look = _ui.value.looks[to] ?: return
            if (labMode) lab.switchTimeline(to) else session?.switchTimeline(look)
        }
        override fun crossfade(from: Timeline, to: Timeline) {
            val look = _ui.value.looks[to] ?: return
            set { it.copy(timeline = to, previous = from, switchedAt = SystemClock.uptimeMillis()) }
            renderer?.setLook(look.intensity.toFloat(), instant = renderer?.still == true)
        }
        override fun closeSession() {
            if (labMode) lab.endCall()
            session?.end(EndReason.USER); session = null
        }
        override fun stopAudio() {
            timer?.cancel(); timer = null
            mic?.stop(); mic = null
            player?.flush()
            voice?.stop()
        }
        override fun releasePlayers() {
            player?.release(); player = null
            voice?.release(); voice = null
            renderer?.lipSync = null
            releaseRoute()
        }
        override fun showEndCard() { set { it.copy(phase = Phase.END_CARD, callState = LiveState.ENDED, endedLab = labMode) } }
        override fun pop() = Unit                             // the screen pops after Close
    }

    private var ctl: CallController = CallController(backend) { SystemClock.elapsedRealtime() }

    // ---------------------------------------------------------------- setup and loading

    fun openLabSetup() { lab.begin(); set { it.copy(phase = Phase.LAB_SETUP) } }
    /** RU-3.2: drop the saved consent and take, and record again. */
    fun recordAgain() { lab.recordAgain(); set { it.copy(phase = Phase.LAB_SETUP) } }
    fun closeLab() { lab.endCall(); set { it.copy(phase = Phase.REVEAL) } }

    /** Only from the first composition: rotation and recomposition never restart anything (FSV2-1.2). */
    fun start() {
        if (_ui.value.phase != Phase.LOADING) return
        lab.warmModal()                 // spec modal-lab MODAL-3.2: the Modal models load while the user reads (at most every 5 min)
        viewModelScope.launch {
            val next = when {
                !FutureSelfStore.consented(context) -> Phase.CONSENT
                !FutureSelfStore.hasPhoto(context) -> Phase.CAPTURE
                else -> Phase.PREPARING
            }
            set { it.copy(phase = next) }
            if (next == Phase.PREPARING) prepare()
        }
    }

    fun agree() = viewModelScope.launch {
        FutureSelfStore.setConsent(context, true)
        set { it.copy(phase = if (FutureSelfStore.hasPhoto(context)) Phase.PREPARING else Phase.CAPTURE) }
        if (_ui.value.phase == Phase.PREPARING) prepare()
    }

    fun captured(photo: Bitmap) = viewModelScope.launch {
        withContext(Dispatchers.IO) { FutureSelfStore.save(context, photo) }
        set { it.copy(phase = Phase.PREPARING) }
        prepare()
    }

    fun retake() { endCall(); clearFaces(); set { it.copy(phase = Phase.CAPTURE) } }

    fun deletePhoto() {
        endCall()
        FutureSelfStore.delete(context)
        clearFaces()
        set { it.copy(phase = Phase.CAPTURE) }
    }

    private fun clearFaces() { renderer = null; revealRenderer = null; otherRenderer = null; original = null; prepared = false }

    /** The Reckoning was skipped or finished: show the reveal once the futures are ready. */
    fun reckoningDone() {
        set { it.copy(reckoning = false) }
        if (prepared && _ui.value.phase == Phase.PREPARING) set { it.copy(phase = Phase.REVEAL) }
    }

    /** Ages from the engine, then the still analysed and both futures built. */
    private suspend fun prepare() {
        val snapshots = repository.observeAll().first()
        // The same call the background lab build uses (spec lab-call-phone-cache PC-9.1).
        val savedAge = runCatching { context.dataStore.data.first()[com.watchage.CHRONOLOGICAL_AGE_KEY] }.getOrNull()
        val today = withContext(Dispatchers.Default) { FutureAges.today(snapshots, LocalDate.now(), { lastNight() }, savedAge) }
        if (today == null) { set { it.copy(phase = Phase.CALIBRATING) }; return }
        chronological = today.chronological
        val looks = today.looks
        registry = today.registry; result = today.result
        val key = photoKey()
        val cached = key != null && context.dataStore.data.first()[PREPARED_FOR] == key
        set { it.copy(looks = looks, timeline = Timeline.AS_IS, previous = Timeline.AS_IS, reckoning = !cached, cached = cached) }
        val built = withContext(Dispatchers.Default) {
            val photo = FutureSelfStore.load(context) ?: return@withContext null
            val still = FaceStillAnalyzer.analyze(context, photo) ?: return@withContext null
            val mesh = context.assets.open("aging/canonical_face_model.obj").use { FaceMesh.parse(it.bufferedReader().readText()) }
            Triple(photo, still, mesh)
        }
        if (built == null) { set { it.copy(phase = Phase.NO_FACE) }; return }
        val (photo, still, mesh) = built
        original = photo
        stillFace = still
        fun copy() = FaceStill(still.photo, still.landmarks, still.hairMask, still.personMask)
        val textures = com.watchage.futureself.gl.AgingTextures.load(context.assets)
        renderer = AgingRenderer(still, mesh, textures)
        revealRenderer = AgingRenderer(copy(), mesh, textures)
        otherRenderer = AgingRenderer(copy(), mesh, textures)
        val a = looks.getValue(Timeline.AS_IS); val b = looks[Timeline.FIXED] ?: a
        renderer!!.setLook(a.intensity.toFloat(), instant = true)
        revealRenderer!!.setLook(a.intensity.toFloat(), instant = true)
        otherRenderer!!.setLook(b.intensity.toFloat(), instant = true)
        if (key != null) context.dataStore.edit { it[PREPARED_FOR] = key }
        prepared = true
        if (!_ui.value.reckoning) set { it.copy(phase = Phase.REVEAL) }
    }

    /** The cache key for prepared futures: the photo file's size and time (the voice lives in the lab). */
    private fun photoKey(): String? {
        val f = FutureSelfStore.photoFile(context)
        return if (f.exists()) "${f.length()}-${f.lastModified()}" else null
    }

    fun setStill(still: Boolean) { renderer?.still = still; revealRenderer?.still = still; otherRenderer?.still = still }

    private suspend fun lastNight(): NightResult? {
        val demo = context.dataStore.data.first()[DEMO_MODE_KEY] ?: false
        if (demo) return NightResult.Ok(DemoNight.spiky)
        if (nightReader.access() != NightReader.Access.GRANTED) return null
        return NightSpikeDetector.analyse(nightReader.lastNight())
    }

    private fun online(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    // ---------------------------------------------------------------- the call

    /**
     * The one entry to a call. The lab call when it is set up and awake (or demo mode), else the
     * on-device call, with the candlelight line when the lab was set up but is asleep. A second tap,
     * a rotation or a recomposition is ignored by the controller (FSV2-1.2).
     */
    fun callBest(micAllowed: Boolean, modal: Boolean = false) {
        if (ctl.state == CallState.ENDED) ctl = CallController(backend) { SystemClock.elapsedRealtime() }
        if (ctl.state != CallState.IDLE) return
        micOk = micAllowed
        viewModelScope.launch {
            // Spec modal-lab MODAL-3.1: the same call on the other lab; only the base URL changes ("Call your future self" stays Colab).
            lab.useLab(modal)
            val demo = _ui.value.demo && FutureSelfDemo.available(context)
            labMode = demo
            if (!demo && labConfigured && micAllowed) {
                // User update 3 Dec: when Colab is up, never the candlelight call. Show the candle loading screen while the lab
                // is awake but busy (up to LAB_WAIT_MS); only a lab that does not answer at all goes to the on-device call.
                set { it.copy(phase = Phase.LOADING) }
                val waitMs = if (lab.lab.isModal) MODAL_WAIT_MS else LAB_WAIT_MS
                val until = SystemClock.elapsedRealtime() + waitMs
                var r = lab.readiness()
                while (r == LabController.Readiness.WAIT && SystemClock.elapsedRealtime() < until) {
                    delay(3000)
                    r = lab.readiness()
                }
                labMode = r == LabController.Readiness.READY
                if (r == LabController.Readiness.WAIT) com.watchage.futureself.lab.LabLog.i("call", "lab awake but not ready after ${waitMs / 1000} s: candlelight call")
            }
            // Spec future-self-reuse-recording RU-2.1: the lab is awake but holds no session for this phone, and the
            // saved take is valid: generate the call from it (brewing screen) instead of falling back.
            if (!labMode && labConfigured && micAllowed && !lab.hasSession() && lab.canReuse() &&
                withContext(Dispatchers.IO) { lab.lab.healthy() }) { openLabSetup(); return@launch }
            val wasSetUp = !labMode && labConfigured && lab.hasSession()
            captions.clear()
            set { it.copy(phase = if (labMode) Phase.LAB_CALL else Phase.CALL, captions = emptyList(), ended = null, elapsedMs = 0, labNote = null,
                error = when {
                    // Spec modal-lab MODAL-3.3: the Modal button's on-device fallback says so in plain words.
                    !labMode && lab.lab.isModal && labConfigured && micAllowed && !demo -> MODAL_UNAVAILABLE
                    wasSetUp -> com.watchage.futureself.lab.LabConstants.CANDLELIGHT
                    else -> null
                }, timeline = Timeline.AS_IS, previous = Timeline.AS_IS, switchedAt = 0L) }
            if (demo) FutureSelfDemo.install(context)
            ctl.start()
        }
    }

    private fun openLab() {
        lab.startCall(_ui.value.timeline, demo = _ui.value.demo)
        // Spec real-call-fixes RC-1.2: no route(true) here. Communication mode sent the lab's media-stream clips through
        // call routing (silent or near silent on Samsung). The lab call stays in normal media mode, speaker or headphones.
        ctl.onLive()
        startTimer { lab.ui.value.elapsedMs }
    }

    private fun openDevice(force: Boolean = false) {
        if (!online() || !client.hasWorker()) {
            set { it.copy(offline = true, error = if (!online()) LivePrompts.NO_NETWORK else null) }
            voice = OfflineVoice(context) { }
            ctl.onLive()
            startTimer(null)
            return
        }
        if (!micOk) { set { it.copy(error = LivePrompts.NO_MIC) }; return }
        set { it.copy(offline = false, callState = LiveState.CONNECTING) }
        viewModelScope.launch {
            val token = withContext(Dispatchers.IO) { client.liveToken(fallback = true) }      // User 3 Dec: Gemini 4 failed setup 3 of 3 on the phone (30 s each); 3.8 only until it is stable. To go back: liveToken() and fallbackConnector
            val reg = registry
            if (token == null || reg == null) { set { it.copy(error = LivePrompts.TOKEN_FAILED, callState = LiveState.ENDED) }; return@launch }
            if (ctl.state != CallState.CONNECTING && !(force && ctl.state == CallState.LIVE)) return@launch      // hung up while the token was fetched
            route(_ui.value.speakerOn)
            val ls = LipSync(sampleRate = LiveConstants.OUTPUT_RATE)
            val pl = PcmPlayer(LiveConstants.OUTPUT_RATE, ls)
            player = pl
            renderer?.lipSync = ls
            val s = LiveSession(OkHttpLiveConnector(client.http, token), reg, current(), events,
                startModel = LiveConstants.FALLBACK_MODEL
            ) { block -> viewModelScope.launch(Dispatchers.Default) { block() } }
            s.other = _ui.value.looks.entries.firstOrNull { it.key != _ui.value.timeline }?.value
            session = s
            s.start()
            mic = MicStream(onChunk = { buf, n -> s.sendAudio(buf, n) }, onSpeaking = { renderer?.listening = it }).also {
                if (!it.start(LiveConstants.INPUT_RATE)) set { u -> u.copy(error = LivePrompts.NO_MIC) }
            }
            startTimer(null)
        }
    }

    /** One timer per call; the controller owns the start time (FSV2-1.3). The cap ends the call. */
    private fun startTimer(labElapsed: (() -> Long)?) {
        timer?.cancel()
        timer = viewModelScope.launch {
            while (isActive) {
                val now = SystemClock.elapsedRealtime()
                session?.tick(now)
                val e = ctl.elapsedMs()
                set { it.copy(elapsedMs = e) }
                if (e >= LiveConstants.CALL_MS && ctl.state == CallState.LIVE) { hangUp(); break }
                delay(500)
            }
        }
    }

    private val events = object : LiveEvents {
        override fun onModel(model: String, fallbackReason: String?) {
            // Spec gemini-4-live-upgrade GL-3: which model, and why the retry fired. Never a token or a key.
            runCatching { android.util.Log.i("GhostDoctorClient", if (fallbackReason == null) "Live model $model" else "Live fallback to $model: $fallbackReason") }
        }
        override fun onState(state: LiveState) {
            set { it.copy(callState = state) }
            if (state == LiveState.LIVE) viewModelScope.launch {
                ctl.onLive()
                pendingQuestion?.let { q -> pendingQuestion = null; session?.sendText(q) }
            }
        }
        override fun onAudio(pcm: ShortArray) { player?.enqueue(pcm) }
        override fun onInterrupted() { player?.flush(); captionTrack.clear(); captionCursorMs = 0L }
        override fun onCaption(fromUser: Boolean, text: String) = addCaption(fromUser, text, timed = true)
        override fun onEnded(reason: EndReason) {
            set { it.copy(ended = reason, error = if (reason == EndReason.FAILED) LivePrompts.TOKEN_FAILED else if (reason == EndReason.DROPPED) LivePrompts.NO_NETWORK else null) }
            if (reason == EndReason.TIME) viewModelScope.launch { hangUp() }
        }
    }

    /** Word-timed captions for the call (spec future-self-live-captions), and the playback clock they follow. */
    val captionTrack = com.watchage.futureself.CaptionTrack()
    @Volatile var captionClock: () -> Long = { player?.playedMs() ?: 0L }
        private set
    /** Where on the live audio clock the next transcript chunk's words start. */
    private var captionCursorMs = 0L

    private fun addCaption(fromUser: Boolean, text: String, timed: Boolean) {
        synchronized(captions) {
            val last = captions.lastOrNull()
            if (last != null && last.fromUser == fromUser) captions[captions.size - 1] = last.copy(text = (last.text + " " + text.trim()).trim())
            else captions += Caption(fromUser, text.trim())
            while (captions.size > 6) captions.removeAt(0)
            set { it.copy(captions = captions.toList()) }
        }
        // Gemini's transcript of its own voice: spread the chunk's words over the audio that arrived with it
        // (LC-1.4), on the audio player's clock, so they appear as they are heard.
        if (!fromUser && timed) {
            val p = player ?: return
            captionClock = { player?.playedMs() ?: 0L }
            val words = com.watchage.futureself.WordTimings.tokens(text).size
            if (words == 0) return
            val start = maxOf(captionCursorMs, p.playedMs())
            val end = maxOf(p.enqueuedMs(), start + words * 220L)
            captionTrack.append(com.watchage.futureself.WordTimings.estimate(text.trim(), end - start, offsetMs = start))
            captionCursorMs = end
        }
    }

    private fun current(): TimelineLook = _ui.value.looks.getValue(_ui.value.timeline)

    fun chip(text: String) {
        if (labMode) { lab.chip(text); return }
        val s = session
        if (s != null && s.state == LiveState.LIVE) { s.sendText(text); return }
        if (_ui.value.offline) {
            val r = result ?: return; val reg = registry ?: return
            val line = OfflineLines.line(text, current(), r, reg)
            events.onCaption(true, text); addCaption(false, line, timed = false)
            voice?.speak(line, { ls -> renderer?.lipSync = ls }) { words ->
                // Word times from the phone's voice (LC-1.1), on that line's own playback clock.
                captionTrack.set(words); captionClock = { voice?.positionMs() ?: 0L }
            }
        }
    }

    /** Switch anytime (FSV2-2.6): the controller crossfades and sends the context turn. */
    fun switchFuture() {
        val other = _ui.value.looks.keys.firstOrNull { it != _ui.value.timeline } ?: return
        if (labMode && other !in lab.ui.value.available) return
        if (!ctl.switchTo(other) && _ui.value.offline) backend.crossfade(_ui.value.timeline, other)
    }

    fun toggleMute() {
        if (labMode) { lab.toggleMute(); set { it.copy(muted = lab.ui.value.muted) }; return }
        val m = !_ui.value.muted; session?.setMute(m); set { it.copy(muted = m) }
    }
    fun toggleCaptions() { if (labMode) lab.toggleCaptions(); set { it.copy(captionsOn = !it.captionsOn) } }
    fun toggleCamera() { if (labMode) lab.toggleCamera(); set { it.copy(cameraOn = !it.cameraOn) } }
    fun toggleSpeaker() {
        // Speaker on: normal media mode. Speaker off (user update): call mode to the earpiece, voice-call stream.
        if (labMode) { lab.toggleSpeaker { on -> if (on) releaseRoute() else route(false) }; return }
        val on = !_ui.value.speakerOn; route(on); set { it.copy(speakerOn = on) }
    }
    fun toggleDemo() { set { it.copy(demo = !it.demo) } }

    /** For The Reckoning: the real numbers. */
    val realAge: Double? get() = chronological
    val equivalentAge: Double? get() = result?.weeklyAge

    /** The person's box on screen for the pumpkin placement (FSV2-11.4). */
    fun personBox(viewW: Float, viewH: Float) = devicePersonBox(stillFace, viewW, viewH)

    /** The head box on screen, framed the way the renderer frames the photo (BD-1.5). */
    fun faceBox(viewW: Float, viewH: Float): com.watchage.futureself.Box? {
        val s = stillFace ?: return null
        val pw = s.photo.width.toFloat(); val ph = s.photo.height.toFloat()
        val head = com.watchage.futureself.CallFraming.headBox(s.landmarks, pw)
        return com.watchage.futureself.CallFraming.fallback(pw, ph, viewW, viewH, head).box(head)
    }

    /** A tiny copy of the photo; drawn stretched it reads as a ~40 px blur, for the letterbox fill (BD-1.4). */
    val letterbox: android.graphics.Bitmap? by lazy {
        stillFace?.photo?.let { p -> android.graphics.Bitmap.createScaledBitmap(p, (p.width / 28).coerceAtLeast(4), (p.height / 28).coerceAtLeast(4), true) }
    }
    private var stillFace: FaceStill? = null

    /** The end card's one action from best_next_step (FSV2-7). */
    fun endAction(): String? {
        val top = registry?.steps()?.firstOrNull()?.takeIf { it.yearsSaved > 0.05 } ?: return null
        return if (top.habit == com.watchage.network.tools.ToolHabit.SLEEP_DURATION || top.habit == com.watchage.network.tools.ToolHabit.SLEEP_CONSISTENCY)
            "In bed by 11 tonight. Remind me?" else "Start with ${top.habit.stepText} tomorrow. Remind me?"
    }

    /** Debug: keep the current lab clips as the demo call. */
    fun saveDemo() = viewModelScope.launch(Dispatchers.IO) {
        val n = FutureSelfDemo.saveFromCache(context)
        set { it.copy(error = if (n > 0) "Saved $n clips as the demo call." else "No lab clips to save yet.") }
    }

    /** Hang-up: stop audio, release players, show the end card (FSV2-1.4). */
    fun hangUp() { ctl.hangUp() }

    /** The end card's Close: back to the reveal (the screen pops if the user goes back from there). */
    fun closeEndCard() {
        ctl.close()
        set { it.copy(phase = Phase.REVEAL, captions = emptyList(), error = null, reminderSet = false) }
    }

    /** The end card's one action (FSV2-7): a local reminder tonight. */
    fun remind(text: String) {
        FutureSelfReminder.schedule(context, text)
        set { it.copy(reminderSet = true) }
    }

    /** Sends call audio to the loudspeaker or the earpiece. */
    internal fun route(speaker: Boolean) {
        val am = context.getSystemService(android.media.AudioManager::class.java) ?: return
        runCatching {
            am.mode = android.media.AudioManager.MODE_IN_COMMUNICATION
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                val type = if (speaker) android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                am.availableCommunicationDevices.firstOrNull { it.type == type }?.let { am.setCommunicationDevice(it) }
            } else {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = speaker
            }
        }
    }

    internal fun releaseRoute() {
        val am = context.getSystemService(android.media.AudioManager::class.java) ?: return
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice()
            else {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = false
            }
            am.mode = android.media.AudioManager.MODE_NORMAL
        }
    }

    /** Ends without an end card (leaving the screen, deleting data). */
    fun endCall() {
        if (ctl.state != CallState.IDLE && ctl.state != CallState.ENDED) {
            backend.closeSession(); backend.stopAudio(); backend.releasePlayers()
        }
        ctl = CallController(backend) { SystemClock.elapsedRealtime() }
        set { it.copy(callState = null) }
    }

    /** "Delete my future self" (FSV2-8.3): faces, videos and voice on the phone, and the lab's data. */
    fun deleteFutureSelf() = lab.deleteAll {
        endCall()
        FutureSelfStore.delete(context)
        FutureSelfDemo.delete(context)
        clearFaces()
        viewModelScope.launch { context.dataStore.edit { it.remove(PREPARED_FOR) } }
        set { it.copy(phase = Phase.CAPTURE) }
    }

    @Deprecated("Use deleteFutureSelf", ReplaceWith("deleteFutureSelf()"))
    fun deleteFaceAndVoice() = deleteFutureSelf()

    override fun onCleared() { endCall(); lab.endCall() }

    companion object {
        private val PREPARED_FOR = stringPreferencesKey("future_self_prepared_for")
        val DEMO_FLAG = booleanPreferencesKey("future_self_demo")
        /** How long the candle loading screen waits for an awake but busy lab before the on-device call. */
        private const val LAB_WAIT_MS = 120_000L
        /** A cold Modal lab (container start plus model load) answers its first request only after a few minutes. */
        private const val MODAL_WAIT_MS = 360_000L
        /** Spec modal-lab MODAL-3.3: the note when the Modal lab does not answer and the on-device call takes over. */
        const val MODAL_UNAVAILABLE = com.watchage.futureself.lab.LabRecovery.LAB_UNAVAILABLE
    }
}
