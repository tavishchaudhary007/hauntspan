package com.watchage.ui.trends.requiem

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watchage.DEMO_MODE_KEY
import com.watchage.core.night.HeartMusic
import com.watchage.dataStore
import com.watchage.requiem.DemoNight
import com.watchage.requiem.NightReader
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

/** The resting heart rate on the Trends doorway (RQ-1.1), from the same source the Requiem plays. No player here. */
@HiltViewModel
class RequiemDoorwayViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val reader: NightReader
) : ViewModel() {
    private val _resting = MutableStateFlow<Int?>(null)
    val restingBpm: StateFlow<Int?> = _resting.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            val prefs = context.dataStore.data.first()
            val age = prefs[com.watchage.CHRONOLOGICAL_AGE_KEY] ?: 35.0
            val raw = if (prefs[DEMO_MODE_KEY] == true) DemoNight.spiky.night.samples else withContext(Dispatchers.IO) {
                if (reader.access() != NightReader.Access.GRANTED) return@withContext emptyList()
                // The latest recorded sleep, like the player (spec requiem-player-fixes RP-1).
                RequiemSource.pick(runCatching { reader.latestNights() }.getOrDefault(emptyList()))?.night?.samples.orEmpty()
            }
            val series = HeartMusic.downsample(raw)
            _resting.value = if (series.isEmpty()) null else HeartMusic.stats(series, age).resting.toInt()
        }
    }
}
