package com.watchage.ui.house

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watchage.data.HealthRepository
import com.watchage.engine.AgeResult
import com.watchage.network.GhostDoctorClient
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class HouseUiState(
    val ageResult: AgeResult? = null,
    val ghostDoctorMessage: String? = null,
    val isLoadingGhost: Boolean = false,
    val isSyncing: Boolean = false,
    val chronologicalAge: Double = 35.0,
    val hasGoodWorkoutToday: Boolean = false,
    val hasElevatedSleepingRhr: Boolean = false
)

@HiltViewModel
class HouseViewModel @Inject constructor(
    private val repository: HealthRepository,
    private val ghostDoctorClient: GhostDoctorClient
) : ViewModel() {

    private val _uiState = MutableStateFlow(HouseUiState())
    val uiState: StateFlow<HouseUiState> = _uiState

    init {
        viewModelScope.launch {
            repository.observeAll().collect { snapshots ->
                val age = snapshots.lastOrNull()?.chronologicalAge ?: _uiState.value.chronologicalAge
                val result = repository.computeAgeResult(age)

                val latest = snapshots.sortedBy { it.date }.lastOrNull()
                val goodWorkout = (latest?.hrZonesLowMinPerWeek ?: 0.0) >= 100.0 ||
                    (latest?.hrZonesHighMinPerWeek ?: 0.0) >= 10.0 ||
                    (latest?.strengthMinPerWeek ?: 0.0) >= 40.0
                val elevatedRhr = (latest?.restingHrBpm ?: 0.0) > 68.0

                _uiState.value = _uiState.value.copy(
                    ageResult = result,
                    chronologicalAge = age,
                    hasGoodWorkoutToday = goodWorkout,
                    hasElevatedSleepingRhr = elevatedRhr
                )
            }
        }

        // Auto-sync historical data if current snapshots are below the 21-day gate
        viewModelScope.launch {
            if (repository.snapshotCount() < 21) {
                syncHealthData()
            }
        }
    }

    fun syncHealthData() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSyncing = true)
            runCatching {
                repository.syncFromHealth(60)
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

    fun fetchGhostDoctor() {
        val computed = _uiState.value.ageResult as? AgeResult.Computed ?: return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoadingGhost = true)
            val msg = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                ghostDoctorClient.fetchNarration(computed)
            }
            _uiState.value = _uiState.value.copy(ghostDoctorMessage = msg, isLoadingGhost = false)
        }
    }

    fun dismissGhostDoctor() {
        _uiState.value = _uiState.value.copy(ghostDoctorMessage = null)
    }
}
