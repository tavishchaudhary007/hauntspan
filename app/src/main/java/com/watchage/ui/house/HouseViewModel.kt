package com.watchage.ui.house

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watchage.CHRONOLOGICAL_AGE_KEY
import com.watchage.DEMO_MODE_KEY
import com.watchage.wear.WatchSync
import com.watchage.wear.shared.WatchSummary
import kotlin.math.roundToInt
import com.watchage.data.HealthRepository
import com.watchage.dataStore
import com.watchage.data.db.HealthSnapshot
import com.watchage.engine.AgeResult
import com.watchage.network.GhostDoctorClient
import com.watchage.ui.house.stage.StageSignals
import com.watchage.ui.house.stage.buildStageSignals
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

data class HouseUiState(
    val ageResult: AgeResult? = null,
    val ghostDoctorMessage: String? = null,
    val isLoadingGhost: Boolean = false,
    val isSyncing: Boolean = false,
    val chronologicalAge: Double = 19.0,
    val showAgeEditDialog: Boolean = false,
    val hasGoodWorkoutToday: Boolean = false,
    val hasElevatedSleepingRhr: Boolean = false,
    /** Lamps flicker / ghosts / sunrise for the haunted stage. Derived by the engine rules. */
    val stageSignals: StageSignals = StageSignals(),
    /** Stored history, for the metric cards. */
    val snapshots: List<HealthSnapshot> = emptyList()
)

@HiltViewModel
class HouseViewModel @Inject constructor(
    private val repository: HealthRepository,
    private val ghostDoctorClient: GhostDoctorClient,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow(HouseUiState())
    val uiState: StateFlow<HouseUiState> = _uiState

    init {
        // Collect saved age from DataStore or initialize
        viewModelScope.launch {
            val savedAge = runCatching {
                context.dataStore.data.map { it[CHRONOLOGICAL_AGE_KEY] }.first()
            }.getOrNull()

            val currentAge = savedAge ?: 19.0
            _uiState.value = _uiState.value.copy(chronologicalAge = currentAge)

            repository.observeAll().collect { snapshots ->
                val configuredAge = runCatching {
                    context.dataStore.data.map { it[CHRONOLOGICAL_AGE_KEY] }.first()
                }.getOrNull() ?: _uiState.value.chronologicalAge

                val result = repository.computeAgeResult(configuredAge)

                val latest = snapshots.sortedBy { it.date }.lastOrNull()
                val goodWorkout = (latest?.hrZonesLowMinPerWeek ?: 0.0) >= 100.0 ||
                    (latest?.hrZonesHighMinPerWeek ?: 0.0) >= 10.0 ||
                    (latest?.strengthMinPerWeek ?: 0.0) >= 40.0
                val elevatedRhr = (latest?.restingHrBpm ?: 0.0) > 68.0

                _uiState.value = _uiState.value.copy(
                    ageResult = result,
                    chronologicalAge = configuredAge,
                    hasGoodWorkoutToday = goodWorkout,
                    hasElevatedSleepingRhr = elevatedRhr,
                    stageSignals = buildStageSignals(snapshots, goodWorkout, elevatedRhr),
                    snapshots = snapshots
                )
                syncWatch(result, _uiState.value.stageSignals, snapshots, configuredAge)
            }
        }

        // Auto-sync historical data if current snapshots are below the 21-day gate
        viewModelScope.launch {
            if (repository.snapshotCount() < 21) {
                syncHealthData()
            }
        }
    }

    /** Sync step for the watch (spec wear WR-2): the summary only, after each age or night update. */
    private fun syncWatch(result: AgeResult, signals: StageSignals, snapshots: List<HealthSnapshot>, chronologicalAge: Double) {
        val r = result as? AgeResult.Computed ?: return
        viewModelScope.launch {
            val demo = runCatching { context.dataStore.data.map { it[DEMO_MODE_KEY] ?: false }.first() }.getOrDefault(false)
            WatchSync.push(
                context,
                WatchSummary(
                    age = r.weeklyAge.roundToInt(),
                    rangeLow = r.rangeLow.roundToInt(),
                    rangeHigh = r.rangeHigh.roundToInt(),
                    pace = r.paceOfAging,
                    ghostCount = signals.ghostReasons.size,
                    badNight = signals.badSleep,
                    demo = demo,
                    updatedAtMs = System.currentTimeMillis(),
                    rooms = runCatching { com.watchage.wear.WatchRooms.build(snapshots, r, chronologicalAge) }.getOrDefault(emptyList())
                )
            )
        }
    }

    fun openAgeEditDialog() {
        _uiState.value = _uiState.value.copy(showAgeEditDialog = true)
    }

    fun dismissAgeEditDialog() {
        _uiState.value = _uiState.value.copy(showAgeEditDialog = false)
    }

    fun setChronologicalAge(newAge: Double) {
        viewModelScope.launch {
            runCatching {
                context.dataStore.updateData { prefs ->
                    prefs.toMutablePreferences().also { it[CHRONOLOGICAL_AGE_KEY] = newAge }
                }
            }
            repository.updateChronologicalAge(newAge)
            val result = repository.computeAgeResult(newAge)
            _uiState.value = _uiState.value.copy(
                chronologicalAge = newAge,
                ageResult = result,
                showAgeEditDialog = false
            )
        }
    }

    fun syncHealthData() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSyncing = true)
            runCatching {
                repository.syncFromHealth(com.watchage.Evidence.TRENDS_MAX_DAYS)
            }
            _uiState.value = _uiState.value.copy(isSyncing = false)
        }
    }

    fun loadAge() {
        viewModelScope.launch {
            val result = repository.computeAgeResult(_uiState.value.chronologicalAge)
            _uiState.value = _uiState.value.copy(ageResult = result)
        }
    }

    private var ghostJob: kotlinx.coroutines.Job? = null

    fun fetchGhostDoctor() {
        val result = _uiState.value.ageResult ?: return
        ghostJob?.cancel()
        ghostJob = viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoadingGhost = true)
            val msg = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                when (result) {
                    is AgeResult.Computed -> ghostDoctorClient.fetchNarration(result)
                    is AgeResult.Insufficient -> ghostDoctorClient.fetchNarrationForInsufficient(result)
                }
            }
            _uiState.value = _uiState.value.copy(ghostDoctorMessage = msg, isLoadingGhost = false)
        }
    }

    fun dismissGhostDoctor() {
        // Back or Close (user update 3 Dec): also stops a narration still on its way, so it does not pop up later.
        ghostJob?.cancel(); ghostJob = null
        _uiState.value = _uiState.value.copy(ghostDoctorMessage = null, isLoadingGhost = false)
    }
}
