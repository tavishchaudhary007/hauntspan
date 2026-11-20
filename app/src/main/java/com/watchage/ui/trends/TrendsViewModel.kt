package com.watchage.ui.trends

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watchage.Evidence
import com.watchage.data.HealthRepository
import com.watchage.data.db.HealthSnapshot
import com.watchage.engine.AgeModel
import com.watchage.engine.AgeResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class TrendsPoint(val date: String, val weeklyAge: Double?, val pace: Double?)

@HiltViewModel
class TrendsViewModel @Inject constructor(
    repository: HealthRepository
) : ViewModel() {

    val trendPoints: StateFlow<List<TrendsPoint>> = repository
        .observeRecent(Evidence.TRENDS_MAX_DAYS)
        .map { snapshots ->
            val sorted = snapshots.sortedBy { it.date }
            sorted.mapIndexed { idx, s ->
                val age = s.computedWeeklyAge ?: run {
                    val slice = sorted.take(idx + 1)
                    if (slice.size >= Evidence.MIN_DATA_DAYS) {
                        (AgeModel.compute(slice, s.chronologicalAge ?: 35.0) as? AgeResult.Computed)?.weeklyAge
                    } else null
                }
                TrendsPoint(
                    date = s.date,
                    weeklyAge = age,
                    pace = null
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
}
