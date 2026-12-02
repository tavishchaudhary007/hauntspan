package com.watchage.ui.trends

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watchage.CHRONOLOGICAL_AGE_KEY
import com.watchage.dataStore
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
    repository: HealthRepository,
    @dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context
) : ViewModel() {

    /** The age the user set (Home's age editor), so the chart matches Home and Breakdown. */
    private val savedAge = context.dataStore.data.map { it[CHRONOLOGICAL_AGE_KEY] }

    val ui: StateFlow<TrendsUi> = kotlinx.coroutines.flow.combine(repository.observeRecent(Evidence.TRENDS_MAX_DAYS), savedAge) { s, a -> s to a }
        .map { (snapshots, saved) ->
            val sorted = snapshots.sortedBy { it.date }
            val userAge = saved ?: DEFAULT_AGE
            var latestPace: Double? = null
            val points = sorted.mapIndexed { idx, s ->
                val slice = sorted.take(idx + 1)
                val computed = if (slice.size >= Evidence.MIN_DATA_DAYS) {
                    AgeModel.compute(slice, userAge) as? AgeResult.Computed
                } else null
                if (computed != null) latestPace = computed.paceOfAging
                // A stored weekly age only counts when it was computed for the same age (demo days were baked at another).
                val stored = s.computedWeeklyAge?.takeIf { s.chronologicalAge == userAge }
                AgePoint(
                    date = LocalDate.parse(s.date),
                    age = stored ?: computed?.weeklyAge,
                    low = computed?.rangeLow,
                    high = computed?.rangeHigh
                )
            }
            TrendsUi(points, latestPace, sorted, userAge)
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TrendsUi())

    private companion object {
        /** Same fallback as Home and Breakdown when no age is stored. */
        const val DEFAULT_AGE = 19.0
    }
}
