package com.watchage.ui.futureself

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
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
import com.watchage.futureself.lab.ClipKey
import com.watchage.futureself.lab.FallbackPolicy
import com.watchage.futureself.lab.LabClient
import com.watchage.futureself.lab.LabConstants
import com.watchage.futureself.lab.LabPlayer
import com.watchage.futureself.lab.LabSentences
import com.watchage.futureself.lab.LabStore
import com.watchage.futureself.lab.LabUpload
import com.watchage.futureself.lab.PlaybackPlanner
import com.watchage.futureself.lab.WavRecorder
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

enum class LabStep { INTRO, CONSENT_LINE, SCRIPT, VIDEO, PHOTO, UPLOAD, BREWING, DONE, FAILED }

data class LabUi(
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
    val captionsOn: Boolean = true,
    /** True while a turn is answered by candlelight (on-device face and voice). */
    val candlelight: Boolean = false,
    val notice: String? = null,
    /** The futures that rendered; with only one the switch pill hides (FSV2-8.1). */
    val available: List<Timeline> = Timeline.entries.toList(),
    /** Honest loading line from /lab/status (FSV2-5.2). */
    val statusLine: String = ""
)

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
    val lab = LabClient(ghost.http)
    private val _ui = MutableStateFlow(LabUi())
    val ui: StateFlow<LabUi> = _ui.asStateFlow()
    private fun set(f: (LabUi) -> LabUi) { _ui.value = f(_ui.value) }

    init {
        // A session from an earlier setup counts as set up (the lab may still be asleep).
        scope.launch { if (hasSession()) set { it.copy(setupDone = true) } }
    }

    private val work get() = LabStore.work(context)
    private val cache get() = LabStore.cache(context)
    private val recorder = WavRecorder()
    private var meter: Job? = null

    val consentFile get() = File(work, "consent.wav")
    val voiceFile get() = File(work, "voice.wav")
    val videoFile get() = File(work, "driving.mp4")
    val photoFile get() = File(work, "photo.jpg")

    /** Lab configured, a finished session saved, and the lab answering. Off the main thread. */
    suspend fun ready(): Boolean = withContext(Dispatchers.IO) {
        val s = LabStore.session(context) ?: return@withContext false
        lab.configured && lab.healthy() && (lab.status(s)?.done == true)
    }

    suspend fun hasSession(): Boolean = LabStore.session(context) != null

    // ---------------------------------------------------------------- setup (FR-C.1)

    fun begin() = set { it.copy(step = LabStep.CONSENT_LINE, message = null) }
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

    fun upload() {
        val lk = looks(); val age = chronological() ?: return
        if (lk.isEmpty()) return
        set { it.copy(step = LabStep.UPLOAD, progress = 0.0, message = null) }
        scope.launch(Dispatchers.IO) {
            // The lab ages each face to its looks age (the number on the caption and the pumpkin).
            val declining = lk.values.firstOrNull { it.declining }?.timeline?.id ?: Timeline.AS_IS.id
            val up = LabUpload(photoFile, videoFile, consentFile,
                LabConstants.TIMELINES.associateWith { id -> lk.getValue(Timeline.entries.first { it.id == id }).looksAge.coerceIn(10.0, 110.0) },
                age.coerceIn(10.0, 110.0), declining)
            val session = runCatching {
                retrying(sleep = { delay(it) }) { lab.setup(up) { p -> set { s -> s.copy(progress = p) } } }
            }.getOrElse { e ->
                val msg = if (e is com.watchage.futureself.lab.UnderAgeException) LabConstants.UNDER_18
                    else LivePrompts.TOKEN_FAILED.replace("operator", "lab")
                set { s -> s.copy(step = LabStep.FAILED, message = msg) }
                return@launch
            }
            LabStore.setSession(context, session)
            set { it.copy(step = LabStep.BREWING, progress = 0.0, stage = "queued") }
            while (isActive) {
                val st = lab.status(session)
                if (st == null) { delay(3000); continue }
                val line = lab.progress(session)?.line ?: ""
                set { it.copy(progress = st.progress, stage = st.stage, statusLine = line) }
                if (st.error != null) { set { it.copy(step = LabStep.FAILED, message = "The brew boiled over at ${st.error}. Try again.") }; return@launch }
                if (st.done) {
                    st.clips.forEach { (tl, m) -> m.forEach { (name, url) -> runCatching { cache.put("${name}_$tl", lab.download(url)) } } }
                    // Raw recordings are no longer needed on the phone either.
                    listOf(consentFile, voiceFile, videoFile).forEach { it.delete() }
                    set { it.copy(step = LabStep.DONE, setupDone = true) }
                    prerenderChips(session)
                    return@launch
                }
                delay(3000)
            }
        }
    }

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
    private var fade: Job? = null
    private var mic: MicStream? = null
    private var voice: OfflineVoice? = null
    private var timer: Job? = null
    private var stopJob: Job? = null
    private var labSession: String? = null
    private var turn = 0
    private val reply = StringBuilder()
    private val captions = ArrayList<Caption>()

    private fun idle(tl: Timeline) = Clip.Idle(cache.file("idle_${tl.id}").path)
    private fun fillers(tl: Timeline) = LabConstants.FILLERS.map { Clip.Filler(cache.file("${it}_${tl.id}").path) }.filter { File(it.url).isFile }

    /** Starts the realistic call on the main thread. */
    /** The person's box from the idle loop's matte, as shares (0..1) of the picture (FSV2-11.4). */
    @Volatile var personBox: com.watchage.futureself.Box? = null; private set

    private fun matteBox(f: File): com.watchage.futureself.Box? = runCatching {
        val r = android.media.MediaMetadataRetriever()
        try {
            r.setDataSource(f.path)
            val frame = r.getFrameAtTime(500_000) ?: return@runCatching null
            val half = frame.width / 2
            val step = 8
            val w = half / step; val h = frame.height / step
            val a = FloatArray(w * h) { i -> (frame.getPixel(half + (i % w) * step, (i / w) * step) shr 16 and 255) / 255f }
            frame.recycle()
            val b = com.watchage.futureself.PackedAlpha.personBox(a, w, h) ?: return@runCatching null
            com.watchage.futureself.Box(b.left / w, b.top / h, b.right / w, b.bottom / h)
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
                val plan = PlaybackPlanner(idle(t), fillers(t))
                planners[t] = plan
                players[t] = LabPlayer(context, plan).also { it.player.volume = if (t == start) 1f else 0f }
            }
            voice = OfflineVoice(context) { }
            // Audio token: gemini-3.8-live refuses TEXT output; the reply comes from its transcript.
            val token = withContext(Dispatchers.IO) { ghost.liveToken() }
            if (token == null) {
                // Demo mode keeps the call: the faces idle and the chips play their saved answers.
                if (demo) { set { it.copy(callState = LiveState.LIVE, notice = "Demo call: tap a question.") }; startDemoTimer(); return@launch }
                set { it.copy(callState = LiveState.ENDED, notice = LivePrompts.TOKEN_FAILED) }; return@launch
            }
            val s = LiveSession(OkHttpLiveConnector(ghost.http, token), reg, look, events, textMode = true) { block -> scope.launch(Dispatchers.Default) { block() } }
            s.other = all.entries.firstOrNull { it.key != start && it.key in ready }?.value
            session = s
            s.start()
            mic = MicStream(onChunk = { b, n -> s.sendAudio(b, n) }, onSpeaking = { speaking -> scope.launch { onSpeaking(speaking) } }).also { it.start() }
            timer = scope.launch {
                while (isActive) { val now = SystemClock.elapsedRealtime(); s.tick(now); set { it.copy(elapsedMs = s.elapsed(now)) }; delay(500) }
            }
        }
    }

    /** User voice edges: barge-in while answering; after a short quiet, the filler starts at once. */
    private fun onSpeaking(speaking: Boolean) {
        val plan = planner ?: return
        renderer()?.listening = speaking
        stopJob?.cancel()
        if (speaking) {
            if (plan.isAnswering) { turn++; player?.show(plan.cancel()); set { it.copy(candlelight = false) } }
            return
        }
        stopJob = scope.launch {
            delay(LabConstants.END_OF_SPEECH_MS)
            plan.userStopped()?.let { player?.show(it) }
        }
    }

    private val events = object : LiveEvents {
        override fun onState(state: LiveState) = set { it.copy(callState = state) }
        override fun onCaption(fromUser: Boolean, text: String) = caption(fromUser, text)
        override fun onText(text: String) { synchronized(reply) { reply.append(text) } }
        override fun onTurnComplete() {
            val text = synchronized(reply) { reply.toString().also { reply.setLength(0) } }.trim()
            if (text.isNotEmpty()) scope.launch { answer(text) }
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

    /** One reply: sentences to the lab, clips queued as they arrive; candlelight after 20 s. */
    private fun answer(text: String) {
        val plan = planner ?: return; val sid = labSession ?: return
        caption(false, text)
        val myTurn = ++turn
        if (!plan.isAnswering) plan.userStopped()?.let { player?.show(it) }
        val sentences = LabSentences.split(text).take(4)
        val started = SystemClock.elapsedRealtime()
        var first = false
        val tl = _ui.value.timeline
        scope.launch {
            delay(LabConstants.SENTENCE_FALLBACK_MS + 50)
            if (myTurn == turn && FallbackPolicy.forTurn(FallbackPolicy.Mode.LAB, SystemClock.elapsedRealtime() - started, first) == FallbackPolicy.Mode.CANDLELIGHT) candlelight(text)
        }
        scope.launch(Dispatchers.IO) {
            runCatching {
                lab.speak(sid, tl.id, sentences) { line ->
                    val u = line.url ?: return@speak
                    val f = cache.get(ClipKey.of(sid, tl.id, line.text)) ?: cache.put(ClipKey.of(sid, tl.id, line.text), lab.download(u))
                    scope.launch {
                        if (myTurn != turn || _ui.value.candlelight) return@launch
                        first = true
                        plan.answer(line.index, f.path); player?.queued()
                    }
                }
            }
            scope.launch { if (myTurn == turn) plan.answerComplete() }
        }
    }

    /** FR-C.6: this turn by candlelight: the on-device face speaks the reply with the phone's voice. */
    private fun candlelight(text: String) {
        val plan = planner ?: return
        player?.show(plan.cancel())
        set { it.copy(candlelight = true, notice = LabConstants.CANDLELIGHT) }
        voice?.speak(text) { ls -> renderer()?.lipSync = ls }
        scope.launch {
            delay((1500 + text.length * 65L).coerceAtMost(20_000))
            set { it.copy(candlelight = false) }
        }
    }

    fun chip(text: String) {
        val plan = planner ?: return; val sid = labSession ?: return
        val r = result(); val reg = registry(); val look = looks()[_ui.value.timeline]
        if (r != null && reg != null && look != null) {
            val sentences = LabSentences.split(OfflineLines.line(text, look, r, reg))
            val files = sentences.map { cache.get(ClipKey.of(sid, _ui.value.timeline.id, it)) }
            if (sentences.isNotEmpty() && files.all { it != null }) {
                turn++
                caption(true, text); caption(false, sentences.joinToString(" "))
                plan.playNow(files.map { it!!.path })?.let { player?.show(it) }
                return
            }
        }
        // Not cached yet: ask the brain like a spoken question.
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
        turn++                                   // late clips of the old self's answer are dropped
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
            old?.player?.volume = 0f
        }
        renderer()?.setLook(look.intensity.toFloat(), instant = false)
        session?.switchTimeline(look)
    }

    fun toggleMute() { val m = !_ui.value.muted; session?.setMute(m); set { it.copy(muted = m) } }
    fun toggleCamera() = set { it.copy(cameraOn = !it.cameraOn) }
    fun toggleCaptions() = set { it.copy(captionsOn = !it.captionsOn) }
    fun toggleSpeaker(route: (Boolean) -> Unit) { val on = !_ui.value.speakerOn; route(on); set { it.copy(speakerOn = on) } }

    fun endCall() {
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
        set { it.copy(calling = false, callState = null, candlelight = false) }
    }
}
