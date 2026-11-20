package com.watchage.ui.trends

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watchage.Evidence
import com.watchage.data.HealthRepository
import com.watchage.data.db.HealthSnapshot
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
            snapshots.map { s ->
                TrendsPoint(
                    date = s.date,
                    weeklyAge = s.computedWeeklyAge,
                    pace = null // pace is not stored per-snapshot; shown as running average
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
}
