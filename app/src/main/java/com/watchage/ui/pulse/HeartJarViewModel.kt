package com.watchage.ui.pulse

import android.app.Application
import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.watchage.pulse.CameraReading
import com.watchage.pulse.Confidence
import com.watchage.pulse.FrameStats
import com.watchage.pulse.HealthConnectWriter
import com.watchage.pulse.LiveBeats
import com.watchage.pulse.PulseProblem
import com.watchage.pulse.PulseSession
import com.watchage.pulse.PulseState
import com.watchage.pulse.PulseStore
import com.watchage.pulse.Torch
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What the ritual screen shows. [beats] counts detected beats (the heart and haptic follow it). */
data class JarUi(
    val state: PulseState = PulseState.Idle,
    val beats: Int = 0,
    val warm: Boolean = false,
    val saved: CameraReading? = null,
    val hcSaved: Boolean = false
)

/**
 * Runs the Heart in a Jar ritual (spec heart-in-a-jar): owns the [PulseSession], feeds it camera
 * frames, ticks the hard cap, saves Good and Fair readings on the phone, and keeps the live trace.
 * The camera itself is bound by the screen (it needs the screen's lifecycle) and handed in as the
 * session's [Torch].
 */
@HiltViewModel
class HeartJarViewModel @Inject constructor(
    app: Application,
    private val store: PulseStore
) : AndroidViewModel(app) {

    private val _ui = MutableStateFlow(JarUi())
    val ui: StateFlow<JarUi> = _ui.asStateFlow()

    val latest: StateFlow<CameraReading?> = store.latest.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val hapticsOn: StateFlow<Boolean> = store.hapticsOn.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val confirmedFor: StateFlow<Long> = store.confirmedFor.stateIn(viewModelScope, SharingStarted.Eagerly, 0L)

    /** The live trace (oldest first) and how many points are valid; [traceVersion] bumps per frame. */
    val trace = FloatArray(LiveBeats.N)
    var traceCount = 0
        private set
    val traceVersion = MutableStateFlow(0)

    private var session: PulseSession? = null
    private var ticker: Job? = null

    /** Starts (or restarts) a ritual with [torch] (the bound camera). */
    fun begin(torch: Torch) {
        val s = PulseSession(torch)
        session?.stop()
        session = s
        s.start(SystemClock.elapsedRealtime())
        _ui.value = _ui.value.copy(state = s.state, beats = 0, saved = null, hcSaved = false)
        ticker?.cancel()
        ticker = viewModelScope.launch {
            while (isActive && s.running) {
                s.tick(SystemClock.elapsedRealtime())
                val warm = isWarm()
                if (s.state != _ui.value.state || warm != _ui.value.warm) settle(s, warm)
                delay(250)
            }
            settle(s, isWarm())
        }
    }

    fun onFrame(stats: FrameStats, frameMs: Long) {
        val s = session ?: return
        if (!s.running) return
        val beat = s.onFrame(stats, frameMs, SystemClock.elapsedRealtime())
        traceCount = s.trace(trace)
        traceVersion.value++
        val st = s.state
        if (beat || st != _ui.value.state) {
            _ui.value = _ui.value.copy(state = st, beats = _ui.value.beats + if (beat) 1 else 0)
            if (st is PulseState.Done) settle(s, _ui.value.warm)
        }
    }

    fun onProblem(p: PulseProblem) { session?.fail(p); session?.let { settle(it, _ui.value.warm) } }

    /** Cancel, leave the screen: torch off. */
    fun cancel() { ticker?.cancel(); session?.stop(); _ui.value = _ui.value.copy(state = PulseState.Idle) }

    fun setHaptics(on: Boolean) = viewModelScope.launch { store.setHaptics(on) }

    fun confirmResting(r: CameraReading, yes: Boolean) = viewModelScope.launch { store.confirmResting(if (yes) r.timeMs else 0L) }

    fun saveToHealthConnect(r: CameraReading) = viewModelScope.launch {
        val ok = HealthConnectWriter.write(getApplication(), r)
        _ui.value = _ui.value.copy(hcSaved = ok)
    }

    private fun settle(s: PulseSession, warm: Boolean) {
        val st = s.state
        var saved = _ui.value.saved
        if (st is PulseState.Done && saved == null) {
            val bpm = st.result.bpm
            if (bpm != null && st.result.confidence != Confidence.POOR) {
                val r = CameraReading(System.currentTimeMillis(), bpm, st.result.confidence)
                saved = r
                viewModelScope.launch { store.save(r) }
            }
        }
        _ui.value = _ui.value.copy(state = st, warm = warm, saved = saved)
    }

    private fun isWarm(): Boolean {
        val pm = getApplication<Application>().getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE
    }

    override fun onCleared() { cancel() }
}
