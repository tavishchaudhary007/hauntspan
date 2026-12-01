package com.watchage.ui.trends.ghosts

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watchage.DEMO_MODE_KEY
import com.watchage.core.night.NightAnalysis
import com.watchage.dataStore
import com.watchage.ghosts.ArAvailability
import com.watchage.ghosts.ArCheck
import com.watchage.ghosts.Ghost
import com.watchage.ghosts.GhostModel
import com.watchage.ghosts.GhostScene
import com.watchage.requiem.DemoNight
import com.watchage.requiem.NightReader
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

sealed interface GhostsUi {
    data object Loading : GhostsUi
    data object NeedsAccess : GhostsUi
    data object Unavailable : GhostsUi
    /** [nights] maps a ghost's night end time to its analysis, for "play that night's Requiem". */
    data class Ready(val scene: GhostScene, val nights: Map<Long, NightAnalysis>) : GhostsUi
}

@HiltViewModel
class GhostsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val reader: NightReader
) : ViewModel() {

    private val _ui = MutableStateFlow<GhostsUi>(GhostsUi.Loading)
    val ui: StateFlow<GhostsUi> = _ui.asStateFlow()
    private val _ar = MutableStateFlow<ArAvailability?>(null)
    /** Null until ARCore has answered. */
    val ar: StateFlow<ArAvailability?> = _ar.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _playingNight = MutableStateFlow<Long?>(null)
    val playingNight: StateFlow<Long?> = _playingNight.asStateFlow()

    private var player: RequiemPlayer? = null

    fun refresh() {
        viewModelScope.launch {
            _ar.value = ArCheck.availability(context)
            val demo = context.dataStore.data.first()[DEMO_MODE_KEY] ?: false
            if (demo) { show(DemoNight.ghostNights); return@launch }
            when (reader.access()) {
                NightReader.Access.UNAVAILABLE -> _ui.value = GhostsUi.Unavailable
                NightReader.Access.NEEDS_PERMISSION -> _ui.value = GhostsUi.NeedsAccess
                NightReader.Access.GRANTED -> show(withContext(Dispatchers.IO) { reader.scanSpikeNights() })
            }
        }
    }

    private fun show(nights: List<NightAnalysis>) {
        _ui.value = GhostsUi.Ready(GhostModel.scene(nights), nights.associateBy { it.night.endMs })
    }

    /** Plays the Requiem of the night this ghost came from (BG-3.6). Renders first (about a second). */
    fun playRequiem(g: Ghost) {
        val a = (_ui.value as? GhostsUi.Ready)?.nights?.get(g.nightEndMs) ?: return
        viewModelScope.launch {
            stopMusic()
            _busy.value = true
            val pcm = withContext(Dispatchers.Default) { RequiemWav.toPcm16(RequiemSynth.render(a)) }
            _busy.value = false
            val p = RequiemPlayer(context) { _playingNight.value = null }
            p.load(pcm); p.play()
            player = p
            _playingNight.value = if (p.playing) g.nightEndMs else null
        }
    }

    fun stopMusic() {
        player?.release(); player = null
        _playingNight.value = null
    }

    /** Asks for Samsung Health access, then reads again (Health Connect is asked from the Requiem card). */
    fun requestAccess(activity: android.app.Activity) {
        viewModelScope.launch { reader.requestSamsung(activity); refresh() }
    }

    override fun onCleared() { stopMusic() }
}
