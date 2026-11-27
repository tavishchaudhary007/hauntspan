package com.watchage.ui.breakdown

import android.content.Context
import androidx.lifecycle.ViewModel
import com.watchage.CHRONOLOGICAL_AGE_KEY
import com.watchage.dataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import androidx.lifecycle.viewModelScope
import com.watchage.data.HealthRepository
import com.watchage.data.db.HealthSnapshot
import com.watchage.engine.AgeResult
import com.watchage.engine.NightSignals
import com.watchage.portrait.PortraitStage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Everything the Breakdown list and the metric detail need. */
data class BreakdownUi(
    val result: AgeResult? = null,
    val snapshots: List<HealthSnapshot> = emptyList(),
    val age: Double = 0.0
) {
    /** Same signal as Home's stage lamp: the portrait's pumpkin glow flickers after a bad night (PR-14.3). */
    val badSleep: Boolean
        get() = NightSignals.isBadSleep(snapshots.lastOrNull())

    /** "Hauntspan age: <age>" on the frame's nameplate; "-" while calibrating (PR-15.1). */
    val nameplateAge: String
        get() = (result as? AgeResult.Computed)?.let { "%.0f".format(it.weeklyAge) } ?: "-"

    /** The Portrait's stage from the age gap (spec portrait PR-7.1); calibrating counts as gap 0. */
    val portraitStage: Int
        get() = PortraitStage.forGapOrDefault((result as? AgeResult.Computed)?.let { it.weeklyAge - age })
}

@HiltViewModel
class BreakdownViewModel @Inject constructor(
    private val repository: HealthRepository,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val _ui = MutableStateFlow(BreakdownUi())
    val ui: StateFlow<BreakdownUi> = _ui

    init {
        viewModelScope.launch {
            // Same real age as Home (the one saved in settings), so the portrait's nameplate and
            // stage match the age on Home and follow it when it changes.
            val savedAge = context.dataStore.data.map { it[CHRONOLOGICAL_AGE_KEY] }
            combine(repository.observeAll(), savedAge) { snapshots, saved -> snapshots to saved }.collect { (snapshots, saved) ->
                val age = saved ?: HOME_DEFAULT_AGE
                _ui.value = BreakdownUi(
                    result = repository.computeAgeResult(age),
                    snapshots = snapshots.sortedBy { it.date },
                    age = age
                )
            }
        }
    }
}

/** Home's fallback real age when none is saved yet (HouseViewModel uses the same). */
private const val HOME_DEFAULT_AGE = 19.0
