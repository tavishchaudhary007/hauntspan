package com.watchage.ui.trends.requiem

import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watchage.DEMO_MODE_KEY
import com.watchage.core.night.NightAnalysis
import com.watchage.core.night.NightResult
import com.watchage.core.night.NightSpikeDetector
import com.watchage.dataStore
import com.watchage.requiem.DemoNight
import com.watchage.requiem.NightReader
import com.watchage.requiem.RequiemConstants
import com.watchage.requiem.RequiemExport
import com.watchage.requiem.RequiemPlayer
import com.watchage.requiem.RequiemSynth
import com.watchage.requiem.RequiemWav
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** What the card shows (spec heartbeat-requiem HR-3). */
sealed interface RequiemUi {
    data object Loading : RequiemUi
    /** Health Connect is not on this phone. */
    data object Unavailable : RequiemUi
    /** Read access for sleep and heart rate has not been granted. */
    data object NeedsAccess : RequiemUi
    /** No sleep session, or too few heart-rate samples. */
    data object Empty : RequiemUi
    data class Ready(val analysis: NightAnalysis) : RequiemUi
}

@HiltViewModel
class RequiemViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val reader: NightReader
) : ViewModel() {

    private val _ui = MutableStateFlow<RequiemUi>(RequiemUi.Loading)
    val ui: StateFlow<RequiemUi> = _ui.asStateFlow()
    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing.asStateFlow()
    /** True while the piece is being rendered or saved. */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _note = MutableStateFlow<String?>(null)
    val note: StateFlow<String?> = _note.asStateFlow()

    private var pcm: ShortArray? = null
    private var player: RequiemPlayer? = null
    private val analysis: NightAnalysis? get() = (_ui.value as? RequiemUi.Ready)?.analysis

    /** Asks Samsung Health for sleep and heart-rate read access, then reads again. */
    fun requestSamsung(activity: android.app.Activity) {
        viewModelScope.launch { reader.requestSamsung(activity); refresh() }
    }

    /** Reads last night again (or the demo night). Keeps the rendered audio if the night is the same. */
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

    private fun ready(a: NightAnalysis) {
        if (analysis != a) reset(RequiemUi.Ready(a))
    }

    private fun reset(next: RequiemUi) {
        player?.release(); player = null; pcm = null
        _playing.value = false
        _note.value = null
        _ui.value = next
    }

    /** Renders on the first call (a second or so), then keeps the audio until the night changes. */
    private suspend fun ensure(a: NightAnalysis): ShortArray {
        pcm?.let { return it }
        _busy.value = true
        val made = withContext(Dispatchers.Default) { RequiemWav.toPcm16(RequiemSynth.render(a)) }
        _busy.value = false
        pcm = made
        return made
    }

    private fun playerFor(data: ShortArray): RequiemPlayer =
        player ?: RequiemPlayer(context) { _playing.value = false }.also { it.load(data); player = it }

    fun togglePlay() {
        val a = analysis ?: return
        viewModelScope.launch {
            val p = playerFor(ensure(a))
            if (p.playing) p.pause() else p.play()
            _playing.value = p.playing
        }
    }

    fun restart() {
        val a = analysis ?: return
        viewModelScope.launch {
            val p = playerFor(ensure(a))
            p.restart()
            _playing.value = p.playing
        }
    }

    fun pause() {
        player?.pause()
        _playing.value = false
    }

    /** The playhead, 0 to 1. Also notices that the piece ended. */
    fun progress(): Float {
        val p = player ?: return 0f
        val s = p.positionSeconds()
        if (_playing.value && !p.playing) _playing.value = false
        return (s / RequiemConstants.DURATION_S).toFloat().coerceIn(0f, 1f)
    }

    fun save() {
        val a = analysis ?: return
        viewModelScope.launch { saved(a)?.let { _note.value = "Saved to the app's files: ${it.name}" } }
    }

    fun share(open: (Intent) -> Unit) {
        val a = analysis ?: return
        viewModelScope.launch { saved(a)?.let { open(RequiemExport.shareIntent(context, it)) } }
    }

    private suspend fun saved(a: NightAnalysis): java.io.File? {
        val data = ensure(a)
        _busy.value = true
        val f = runCatching { withContext(Dispatchers.IO) { RequiemExport.save(context, data, a) } }.getOrNull()
        _busy.value = false
        if (f == null) _note.value = "The organ could not save the file."
        return f
    }

    override fun onCleared() {
        player?.release(); player = null; pcm = null
    }
}
