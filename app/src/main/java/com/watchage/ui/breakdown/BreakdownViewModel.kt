package com.watchage.ui.breakdown

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watchage.data.HealthRepository
import com.watchage.engine.AgeResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class BreakdownViewModel @Inject constructor(
    private val repository: HealthRepository
) : ViewModel() {

    private val _result = MutableStateFlow<AgeResult?>(null)
    val result: StateFlow<AgeResult?> = _result

    init {
        viewModelScope.launch {
            repository.observeAll().collect { snapshots ->
                val age = snapshots.lastOrNull()?.chronologicalAge ?: 35.0
                _result.value = repository.computeAgeResult(age)
            }
        }
    }
}
