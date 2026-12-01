package com.watchage.ui.trends.requiem

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.media.MediaPlayer
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watchage.BuildConfig
import com.watchage.DEMO_MODE_KEY
import com.watchage.R
import com.watchage.core.night.Genre
import com.watchage.core.night.NightAnalysis
import com.watchage.core.night.NightResult
import com.watchage.core.night.NightScoreMapper
import com.watchage.core.night.NightSpikeDetector
import com.watchage.core.night.RequiemCacheKey
import com.watchage.core.night.RequiemV2
import com.watchage.core.night.SessionGuard
import com.watchage.dataStore
import com.watchage.network.GhostDoctorClient
import com.watchage.network.tools.GhostToolLoop
import com.watchage.network.tools.ToolRegistry
import com.watchage.requiem.DemoNight
import com.watchage.requiem.NightReader
import com.watchage.requiem.RequiemConstants
import com.watchage.requiem.RequiemPlayer
import com.watchage.requiem.RequiemSynth
import com.watchage.requiem.RequiemWav
import com.watchage.requiem.v2.EndInfo
import com.watchage.requiem.v2.LivePhase
import com.watchage.requiem.v2.LiveRequiem
import com.watchage.requiem.v2.RequiemSceneModel
import com.watchage.requiem.v2.VideoExporter
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import javax.inject.Inject

enum class V2Mode { IDLE, CONNECTING, LIVE, REPLAY, FALLBACK }

private val GENRE_KEY = stringPreferencesKey("requiem_genre")
private val HAUNT_KEY = booleanPreferencesKey("requiem_haunt")
private val HAPTICS_KEY = booleanPreferencesKey("requiem_haptics")

/**
 * Heartbeat Requiem v2 (spec heartbeat-requiem-v2). Plays the night live from Lyria, records it to a cache keyed by
 * night + genre + haunt, replays from the cache, and falls back to the offline synth when Lyria does not answer in 10 s.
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
    val mode: StateFlow<V2Mode> = _mode.asStateFlow()
    private val _genre = MutableStateFlow(Genre.LOFI)
    val genre: StateFlow<Genre> = _genre.asStateFlow()
    private val _haunt = MutableStateFlow(true)
    val haunt: StateFlow<Boolean> = _haunt.asStateFlow()
    private val _haptics = MutableStateFlow(true)
    val haptics: StateFlow<Boolean> = _haptics.asStateFlow()
    private val _note = MutableStateFlow<String?>(null)
    val note: StateFlow<String?> = _note.asStateFlow()
    /** 0..1 while the video is exporting, else null. */
    private val _exporting = MutableStateFlow<Float?>(null)
    val exporting: StateFlow<Float?> = _exporting.asStateFlow()
    private val _ended = MutableStateFlow(false)
    /** True once a piece has played to the end: the end frame shows. */
    val ended: StateFlow<Boolean> = _ended.asStateFlow()
    private val _doctorLine = MutableStateFlow<String?>(null)
    val doctorLine: StateFlow<String?> = _doctorLine.asStateFlow()

    private val guard = SessionGuard()
    private var live: LiveRequiem? = null
    private var replay: MediaPlayer? = null
    private var fallback: RequiemPlayer? = null
    private val analysis: NightAnalysis? get() = (_ui.value as? RequiemUi.Ready)?.analysis

    init {
        viewModelScope.launch {
            val p = context.dataStore.data.first()
            _genre.value = Genre.of(p[GENRE_KEY]); _haunt.value = p[HAUNT_KEY] ?: true; _haptics.value = p[HAPTICS_KEY] ?: true
        }
    }

    fun requestSamsung(activity: android.app.Activity) { viewModelScope.launch { reader.requestSamsung(activity); refresh() } }

    fun refresh() {
        viewModelScope.launch {
            val demo = context.dataStore.data.first()[DEMO_MODE_KEY] ?: false
            if (demo) { ready(DemoNight.spiky); return@launch }
            when (reader.access()) {
                NightReader.Access.UNAVAILABLE -> reset(RequiemUi.Unavailable)
                NightReader.Access.NEEDS_PERMISSION -> reset(RequiemUi.NeedsAccess)
                NightReader.Access.GRANTED -> {
                    val night = withContext(Dispatchers.IO) { reader.lastNight() }
                    when (val r = NightSpikeDetector.analyse(night)) {
                        is NightResult.Ok -> ready(r.analysis)
                        else -> reset(RequiemUi.Empty)
                    }
                }
            }
        }
    }

    private fun ready(a: NightAnalysis) { if (analysis != a) reset(RequiemUi.Ready(a)) }
    private fun reset(next: RequiemUi) { stop(); _doctorLine.value = null; _ui.value = next }

    fun setGenre(g: Genre) {
        if (_mode.value != V2Mode.IDLE) stop()
        _genre.value = g; _ended.value = false
        viewModelScope.launch { context.dataStore.edit { it[GENRE_KEY] = g.id } }
    }
    fun setHaunt(on: Boolean) {
        if (_mode.value != V2Mode.IDLE) stop()
        _haunt.value = on; _ended.value = false
        viewModelScope.launch { context.dataStore.edit { it[HAUNT_KEY] = on } }
    }
    fun setHaptics(on: Boolean) {
        _haptics.value = on
        viewModelScope.launch { context.dataStore.edit { it[HAPTICS_KEY] = on } }
    }

    private fun cacheFile(a: NightAnalysis) =
        File(File(context.filesDir, "requiem").apply { mkdirs() }, RequiemCacheKey.of(a.night.endMs, _genre.value, _haunt.value) + ".m4a")

    /** Play or stop. The cache first, then Lyria live, then the offline synth. */
    fun toggle() {
        val a = analysis ?: return
        if (_mode.value != V2Mode.IDLE) { stop(); return }
        _note.value = null; _ended.value = false
        val cached = cacheFile(a)
        if (cached.exists() && cached.length() > 0) return playCache(cached)
        val url = BuildConfig.GHOST_DOCTOR_URL.trim()
        if (!url.startsWith("https://")) return playFallback(a, "No connection to the music maker, so the offline organ plays.")
        startLive(a, url, cached)
    }

    private fun startLive(a: NightAnalysis, baseUrl: String, out: File) {
        val resting = a.night.samples.map { it.bpm }.sorted().let { if (it.isEmpty()) a.baselineBpm else it[(it.size * 0.1).toInt()] }
        val updates = NightScoreMapper.map(a, _genre.value, _haunt.value, resting)
        val session = LiveRequiem(http, baseUrl.trimEnd('/') + "/music", BuildConfig.GHOST_DOCTOR_TOKEN.trim(), updates, out, guard) { phase ->
            viewModelScope.launch {
                when (phase) {
                    LivePhase.CONNECTING -> _mode.value = V2Mode.CONNECTING
                    LivePhase.LIVE -> { _mode.value = V2Mode.LIVE; fetchDoctorLine(a) }
                    LivePhase.FINISHED -> { live = null; _mode.value = V2Mode.IDLE; _ended.value = true }
                    LivePhase.FAILED -> { live = null; playFallback(a, "Tuning the night took too long, so the offline organ plays.") }
                }
            }
        }
        live = session
        if (!session.start()) live = null
    }

    private fun playCache(f: File) {
        val mp = MediaPlayer()
        try {
            mp.setDataSource(f.path); mp.prepare(); mp.setOnCompletionListener { stop(); _ended.value = true }; mp.start()
            replay = mp; _mode.value = V2Mode.REPLAY
            analysis?.let { fetchDoctorLine(it) }
        } catch (_: Exception) { mp.release(); f.delete(); _note.value = "The saved piece was damaged, so it was removed. Play again." }
    }

    private fun playFallback(a: NightAnalysis, why: String) {
        _note.value = why
        viewModelScope.launch {
            val pcm = withContext(Dispatchers.Default) { RequiemWav.toPcm16(RequiemSynth.render(a)) }
            val p = RequiemPlayer(context) { _mode.value = V2Mode.IDLE }
            p.load(pcm); p.play()
            fallback?.release(); fallback = p; _mode.value = V2Mode.FALLBACK
        }
    }

    /** Stops whatever plays. One session only. */
    fun stop() {
        live?.stop(); live = null
        replay?.let { runCatching { it.stop() }; it.release() }; replay = null
        fallback?.release(); fallback = null
        _mode.value = V2Mode.IDLE
    }

    /** 0..1 through the piece. */
    fun progress(): Float {
        val s = when (_mode.value) {
            V2Mode.LIVE -> live?.elapsedSec() ?: 0.0
            V2Mode.REPLAY -> (replay?.currentPosition ?: 0) / 1000.0
            V2Mode.FALLBACK -> fallback?.positionSeconds() ?: 0.0
            else -> if (_ended.value) RequiemV2.PIECE_SECONDS.toDouble() else 0.0
        }
        val total = if (_mode.value == V2Mode.FALLBACK) RequiemConstants.DURATION_S else RequiemV2.PIECE_SECONDS
        if (_mode.value == V2Mode.FALLBACK && fallback?.playing == false) { _mode.value = V2Mode.IDLE; _ended.value = true }
        return (s / total).toFloat().coerceIn(0f, 1f)
    }

    /** The night's heart rate at [progress], for the haptics. */
    fun hrAt(progress: Float): Double {
        val a = analysis ?: return 60.0
        val t = a.night.startMs + (a.durationMs * progress.toDouble()).toLong()
        return a.night.samples.minByOrNull { kotlin.math.abs(it.timeMs - t) }?.bpm ?: a.baselineBpm
    }

    /** One Ghost Doctor line for the end frame. Skipped offline (HRV2-5). */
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

    /** Shares the cached m4a. Needs one finished play first. */
    fun shareAudio(open: (Intent) -> Unit) {
        val a = analysis ?: return
        val f = cacheFile(a)
        if (!f.exists()) { _note.value = "Play the piece through once first, then share."; return }
        open(shareIntent(f, "audio/mp4"))
    }

    /** Exports the 1080x1920 MP4 from the cache, then opens the share sheet. Takes about as long as the piece. */
    fun shareVideo(open: (Intent) -> Unit) {
        val a = analysis ?: return
        val src = cacheFile(a)
        if (!src.exists()) { _note.value = "Play the piece through once first, then make the video."; return }
        if (_exporting.value != null) return
        _exporting.value = 0f
        val (label, title) = fonts()
        viewModelScope.launch {
            val out = File(File(context.filesDir, "requiem"), src.nameWithoutExtension + ".mp4")
            val end = EndInfo(_genre.value.title, RequiemSceneModel.worst(a), _doctorLine.value)
            val ok = withContext(Dispatchers.IO) {
                VideoExporter.export(a, src, out, end, label, title, RequiemV2.PIECE_SECONDS) { _exporting.value = it }
            }
            _exporting.value = null
            if (ok) open(shareIntent(out, "video/mp4")) else _note.value = "The video could not be made."
        }
    }

    private fun shareIntent(f: File, mime: String): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.requiem", f)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "Share the Requiem").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    override fun onCleared() { stop() }
}
