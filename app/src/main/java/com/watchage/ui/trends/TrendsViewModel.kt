package com.watchage.ui.trends

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watchage.Evidence
import com.watchage.data.HealthRepository
import com.watchage.data.db.HealthSnapshot
import com.watchage.engine.AgeModel
import com.watchage.engine.AgeResult
import com.watchage.ui.components.AgePoint
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import javax.inject.Inject

/** What the Trends page draws: the age history with its range, the latest pace, and the stored days. */
data class TrendsUi(
    val agePoints: List<AgePoint> = emptyList(),
    val pace: Double? = null,
    val snapshots: List<HealthSnapshot> = emptyList(),
    val age: Double = 0.0
)

@HiltViewModel
class TrendsViewModel @Inject constructor(
    repository: HealthRepository
) : ViewModel() {

    val ui: StateFlow<TrendsUi> = repository
        .observeRecent(Evidence.TRENDS_MAX_DAYS)
        .map { snapshots ->
            val sorted = snapshots.sortedBy { it.date }
            var latestPace: Double? = null
            val points = sorted.mapIndexed { idx, s ->
                val slice = sorted.take(idx + 1)
                val computed = if (slice.size >= Evidence.MIN_DATA_DAYS) {
                    AgeModel.compute(slice, s.chronologicalAge ?: DEFAULT_AGE) as? AgeResult.Computed
                } else null
                if (computed != null) latestPace = computed.paceOfAging
                AgePoint(
                    date = LocalDate.parse(s.date),
                    age = s.computedWeeklyAge ?: computed?.weeklyAge,
                    low = computed?.rangeLow,
                    high = computed?.rangeHigh
                )
            }
            TrendsUi(points, latestPace, sorted, sorted.lastOrNull()?.chronologicalAge ?: DEFAULT_AGE)
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TrendsUi())

    private companion object {
        /** Same fallback the age model screens always used when no age is stored. */
        const val DEFAULT_AGE = 35.0
    }
}
