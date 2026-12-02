package com.watchage.ui.trends.requiem

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.watchage.BuildConfig
import com.watchage.DEMO_MODE_KEY
import com.watchage.R
import com.watchage.core.night.Genre
import com.watchage.core.night.HeartMusic
import com.watchage.core.night.NightAnalysis
import com.watchage.core.night.NightResult
import com.watchage.core.night.NightSpikeDetector
import com.watchage.dataStore
import com.watchage.network.GhostDoctorClient
import com.watchage.network.tools.GhostToolLoop
import com.watchage.network.tools.ToolRegistry
import com.watchage.requiem.DemoNight
import com.watchage.requiem.NightReader
import com.watchage.requiem.v2.BeatClock
import com.watchage.requiem.v2.EndInfo
import com.watchage.requiem.v2.PcmPlayer
import com.watchage.requiem.v2.PieceSpec
import com.watchage.requiem.v2.RequiemExportWorker
import com.watchage.requiem.v2.RequiemHub
import com.watchage.requiem.v2.RequiemMedia
import com.watchage.requiem.v2.RequiemSceneModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import javax.inject.Inject

enum class V2Mode { IDLE, CONNECTING, LIVE, REPLAY, FALLBACK }

private val GENRE_KEY = stringPreferencesKey("requiem_genre")
private val HAUNT_KEY = booleanPreferencesKey("requiem_haunt")

/** The export area (RP-5): one stage label and one number 0..100, or null when nothing exports. */
data class ExportUi(val stage: String, val percent: Int, val offline: Boolean)

/**
 * The Requiem player (spec requiem-player-fixes): last night only, one raw PCM cache per night + genre + haunt
 * with the pulse mixed in, played through the shared [RequiemHub] so a play during an export reads the growing
 * cache and the position survives leaving the screen. Export works at any time.
 */
@HiltViewModel
class RequiemV2ViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val reader: NightReader,
    private val http: OkHttpClient,
    private val doctor: GhostDoctorClient
) : ViewModel() {

    private val _ui = MutableStateFlow<RequiemUi>(RequiemUi.Loading)
    val ui: StateFlow<RequiemUi> = _ui.asStateFlow()
    private val _mode = MutableStateFlow(V2Mode.IDLE)
    /** IDLE (paused or stopped), CONNECTING (waiting for the first audio), LIVE (generating while playing), REPLAY. */
    val mode: StateFlow<V2Mode> = _mode.asStateFlow()
    private val _genre = MutableStateFlow(Genre.LOFI)
    val genre: StateFlow<Genre> = _genre.asStateFlow()
    private val _haunt = MutableStateFlow(true)
    val haunt: StateFlow<Boolean> = _haunt.asStateFlow()
    private val _note = MutableStateFlow<String?>(null)
    val note: StateFlow<String?> = _note.asStateFlow()
    private val _export = MutableStateFlow<ExportUi?>(null)
    val export: StateFlow<ExportUi?> = _export.asStateFlow()
    private val _ended = MutableStateFlow(false)
    val ended: StateFlow<Boolean> = _ended.asStateFlow()
    private val _doctorLine = MutableStateFlow<String?>(null)
    val doctorLine: StateFlow<String?> = _doctorLine.asStateFlow()
    private val _caption = MutableStateFlow<String?>(null)
    val caption: StateFlow<String?> = _caption.asStateFlow()

    private var spec: PieceSpec? = null
    private var age = 35.0
    private val analysis: NightAnalysis? get() = (_ui.value as? RequiemUi.Ready)?.analysis
    /** The visuals read the beat from this, once per frame. */
    @Volatile var beatClock: BeatClock? = null
        private set
    private val player: PcmPlayer? get() = spec?.let { s -> RequiemHub.player?.takeIf { RequiemHub.playerKey == s.key } }
    private var media: RequiemMedia? = null

    init {
        viewModelScope.launch {
            val p = context.dataStore.data.first()
            _genre.value = Genre.of(p[GENRE_KEY]); _haunt.value = p[HAUNT_KEY] ?: true
            age = p[com.watchage.CHRONOLOGICAL_AGE_KEY] ?: 35.0
        }
    }

    fun requestSamsung(activity: android.app.Activity) { viewModelScope.launch { reader.requestSamsung(activity); refresh() } }

    /** Last night only (RP-1). */
    fun refresh() {
        viewModelScope.launch {
            val prefs = context.dataStore.data.first()
            age = prefs[com.watchage.CHRONOLOGICAL_AGE_KEY] ?: 35.0
            if (prefs[DEMO_MODE_KEY] == true) { ready(DemoNight.spiky); return@launch }
            when (reader.access()) {
                NightReader.Access.UNAVAILABLE -> reset(RequiemUi.Unavailable)
                NightReader.Access.NEEDS_PERMISSION -> reset(RequiemUi.NeedsAccess)
                NightReader.Access.GRANTED -> {
                    val nights = withContext(Dispatchers.IO) { reader.latestNights() }
                    when (val r = RequiemSource.pick(nights)) {
                        null -> reset(RequiemUi.Empty)
                        else -> ready(r)
                    }
                }
            }
        }
    }

    /** "No night recorded yet": turns demo mode on so the demo night plays (RP-1.3). */
    fun useDemoNight() { viewModelScope.launch { context.dataStore.edit { it[DEMO_MODE_KEY] = true }; refresh() } }

    private fun ready(a: NightAnalysis) {
        if (analysis == a && spec != null) return
        _ui.value = RequiemUi.Ready(a)
        rebuildSpec()
    }

    private fun reset(next: RequiemUi) { pause(); _doctorLine.value = null; spec = null; _ui.value = next }

    private fun rebuildSpec() {
        val a = analysis ?: return
        val s = PieceSpec(a, _genre.value, _haunt.value, age)
        spec = s
        _caption.value = "Tempo follows your heart: ${s.stats.resting.toInt()} bpm resting, peaked at ${s.stats.peak.toInt()}"
        beatClock = BeatClock(s.beats) { player?.positionSec() ?: 0.0 }
        // A player already open for this piece resumes from its spot (RP-7.5).
        _mode.value = if (RequiemHub.player != null && RequiemHub.playerKey == s.key && RequiemHub.player?.playing == true) V2Mode.REPLAY else V2Mode.IDLE
        val (label, title) = fonts()
        media?.setPiece(a, s.genre.title, label, title)
    }

    fun setGenre(g: Genre) {
        if (g == _genre.value) return
        pause(); RequiemHub.releasePlayer()
        _genre.value = g; _ended.value = false
        viewModelScope.launch { context.dataStore.edit { it[GENRE_KEY] = g.id } }
        rebuildSpec()
    }

    fun setHaunt(on: Boolean) {
        if (on == _haunt.value) return
        pause(); RequiemHub.releasePlayer()
        _haunt.value = on; _ended.value = false
        viewModelScope.launch { context.dataStore.edit { it[HAUNT_KEY] = on } }
        rebuildSpec()
    }

    /** Play or pause. Starts making the piece when it is not cached; plays while it fills. */
    fun toggle() { if (player?.playing == true) pause() else play() }

    fun play() {
        val s = spec ?: return
        _note.value = null
        if (_ended.value) { _ended.value = false; player?.seek(0.0) }
        val files = RequiemHub.files(context.filesDir, s.key)
        if (!files.complete) {
            if (RequiemHub.busyWithOther(s.key)) { _note.value = "Another piece is being made. Try again when it is done."; return }
            val url = BuildConfig.GHOST_DOCTOR_URL.trim().takeIf { it.startsWith("https://") }?.trimEnd('/')?.plus("/music")
            RequiemHub.generate(context.filesDir, s, http, url, BuildConfig.GHOST_DOCTOR_TOKEN.trim())
        }
        val p = RequiemHub.playerFor(context.filesDir, s.key) { viewModelScope.launch { _mode.value = V2Mode.IDLE; _ended.value = true; media?.update(false, HeartMusic.PIECE_SECONDS.toDouble()) } }
        p.play()
        ensureMedia()
        _mode.value = if (files.complete) V2Mode.REPLAY else V2Mode.CONNECTING
        watch()
        analysis?.let { fetchDoctorLine(it) }
    }

    fun pause() {
        player?.pause()
        if (_mode.value != V2Mode.IDLE) _mode.value = V2Mode.IDLE
        media?.update(false, positionSec())
    }

    /** Seeks within what is buffered (RP-7.3). */
    fun seekTo(sec: Double) {
        val p = player ?: run {
            // Nothing opened yet: open the cached piece paused at that spot.
            val s = spec ?: return
            if (!RequiemHub.files(context.filesDir, s.key).complete) return
            RequiemHub.playerFor(context.filesDir, s.key) { viewModelScope.launch { _mode.value = V2Mode.IDLE; _ended.value = true } }
        }
        _ended.value = false
        p.seek(sec)
        media?.update(p.playing, sec)
    }

    fun skip(by: Double) = seekTo((positionSec() + by).coerceIn(0.0, bufferedSec()))

    fun positionSec(): Double = player?.positionSec() ?: if (_ended.value) HeartMusic.PIECE_SECONDS.toDouble() else 0.0

    /** Seconds the player may seek within: all of a cached piece, or what has been made so far. */
    fun bufferedSec(): Double {
        val s = spec ?: return 0.0
        RequiemHub.generation?.takeIf { it.spec.key == s.key && !it.finished }?.let { return it.bufferedSec }
        return if (RequiemHub.files(context.filesDir, s.key).complete) HeartMusic.PIECE_SECONDS.toDouble() else 0.0
    }

    fun progress(): Float = (positionSec() / HeartMusic.PIECE_SECONDS).toFloat().coerceIn(0f, 1f)

    /** While making the piece: switch CONNECTING to LIVE on the first audio, note the offline organ, keep the media state. */
    private fun watch() {
        viewModelScope.launch {
            var tick = 0
            while (isActive && _mode.value != V2Mode.IDLE) {
                val s = spec ?: break
                val g = RequiemHub.generation?.takeIf { it.spec.key == s.key }
                if (_mode.value == V2Mode.CONNECTING && (g == null || g.bufferedSec > 0.2)) _mode.value = if (g == null || g.finished) V2Mode.REPLAY else V2Mode.LIVE
                if (g != null && g.offline && _note.value == null) _note.value = "The music maker did not answer in 10 s, so the offline organ plays with your heartbeat."
                if (_mode.value == V2Mode.LIVE && (g == null || g.finished)) _mode.value = V2Mode.REPLAY
                if (++tick % 4 == 0) media?.update(player?.playing == true, positionSec())
                delay(250)
            }
        }
    }

    private fun ensureMedia() {
        if (media != null) return
        media = runCatching { RequiemMedia(context, onPlay = { viewModelScope.launch { play() } }, onPause = { viewModelScope.launch { pause() } }, onSeek = { viewModelScope.launch { seekTo(it) } }) }.getOrNull()
        val a = analysis; val s = spec
        if (a != null && s != null) { val (l, t) = fonts(); media?.setPiece(a, s.genre.title, l, t) }
    }

    /** Leaving the screen pauses; the player keeps its position in the hub (RP-7.5). */
    fun onLeave() { pause() }

    /** Builds the share video at any time (RP-4): from the cache, or after making the piece in the job. */
    fun exportVideo(open: (Intent) -> Unit) {
        val s = spec ?: return
        val a = analysis ?: return
        if (_export.value != null) return
        val cached = RequiemHub.files(context.filesDir, s.key).complete
        _export.value = ExportUi(if (cached) "Mixing heartbeat" else "Composing music", if (cached) 60 else 0, false)
        if (!cached) _note.value = RequiemExportWorker.SHEET_TEXT
        val out = File(File(context.filesDir, "requiem"), s.key + ".mp4")
        val req = OneTimeWorkRequestBuilder<RequiemExportWorker>()
            .setInputData(RequiemExportWorker.input(context, s, RequiemSceneModel.worst(a), _doctorLine.value, out))
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        val wm = WorkManager.getInstance(context)
        wm.enqueueUniqueWork("requiem_export", ExistingWorkPolicy.KEEP, req)
        viewModelScope.launch {
            var handled = false
            wm.getWorkInfoByIdFlow(req.id).collect { info ->
                if (info == null || handled) return@collect
                val pct = info.progress.getInt(RequiemExportWorker.KEY_PERCENT, -1)
                val cur = _export.value
                if (pct >= 0 && cur != null && pct >= cur.percent) {
                    _export.value = ExportUi(info.progress.getString(RequiemExportWorker.KEY_STAGE) ?: cur.stage, pct, info.progress.getBoolean(RequiemExportWorker.KEY_OFFLINE, false))
                }
                if (info.state.isFinished) {
                    handled = true
                    _export.value = null
                    if (info.state == WorkInfo.State.SUCCEEDED && out.exists()) { _note.value = null; open(shareIntent(out, "video/mp4")) }
                    else _note.value = "The video could not be made."
                }
            }
        }
    }

    /** One Ghost Doctor line for the end frame. Skipped offline. */
    private fun fetchDoctorLine(a: NightAnalysis) {
        if (_doctorLine.value != null || !doctor.hasWorker()) return
        viewModelScope.launch(Dispatchers.IO) {
            val q = "In one short spooky sentence, comment on this night: baseline ${a.baselineBpm.toInt()} bpm, ${a.spikes.size} heart-rate spikes. " +
                "Do not invent numbers."
            val line = runCatching {
                doctor.toolTurn(GhostToolLoop.contents(emptyList(), q), ToolRegistry.declarations(), "NONE")?.let { GhostToolLoop.textOf(it) }
            }.getOrNull()?.takeIf { it.isNotBlank() }?.take(160)
            _doctorLine.value = line
        }
    }

    fun endInfo(): EndInfo? {
        val a = analysis ?: return null
        return EndInfo(_genre.value.title, RequiemSceneModel.worst(a), _doctorLine.value)
    }

    fun fonts(): Pair<Typeface?, Typeface?> =
        ResourcesCompat.getFont(context, R.font.specialelite_regular) to ResourcesCompat.getFont(context, R.font.metalmania_regular)

    private fun shareIntent(f: File, mime: String): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.requiem", f)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "Share the Requiem").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    override fun onCleared() { pause(); media?.release(); media = null }
}

/** Which night the Requiem plays (RP-1): the latest recorded sleep that has enough heart data, however old. */
object RequiemSource {
    fun pick(night: com.watchage.core.night.NightRecord?): NightAnalysis? =
        (NightSpikeDetector.analyse(night) as? NightResult.Ok)?.analysis

    /** [nights] newest first: the first one that analyses. */
    fun pick(nights: List<com.watchage.core.night.NightRecord>): NightAnalysis? =
        nights.sortedByDescending { it.endMs }.firstNotNullOfOrNull { pick(it) }
}
