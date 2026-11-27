package com.watchage.ui.house.stage

import com.watchage.Evidence
import com.watchage.data.db.HealthSnapshot
import com.watchage.engine.NightSignals

/**
 * What the haunted stage shows. Everything here is derived by the engine's rules; the UI only draws it.
 *
 * @property badSleep last night's sleep was bad (engine sleep curves): the lamps flicker.
 * @property ghostReasons one entry per ghost (at most [Evidence.GHOST_MAX_COUNT]). The text is a
 *  notable event, the same string the ghost doctor summary gets. Tapping a ghost shows it.
 * @property sunrise a good workout happened: the sunrise glow shows.
 */
data class StageSignals(
    val badSleep: Boolean = false,
    val ghostReasons: List<String> = emptyList(),
    val sunrise: Boolean = false
)

private const val LEGACY_RHR_REASON = "Heart rested high lately."

/**
 * More flagged nights (spike or high sleeping RHR) = more ghosts, up to the maximum.
 * Older snapshots with no night data fall back to the old resting-HR rule: one ghost.
 */
fun buildStageSignals(
    snapshots: List<HealthSnapshot>,
    goodWorkout: Boolean,
    legacyElevatedRhr: Boolean
): StageSignals {
    val sorted = snapshots.sortedBy { it.date }
    val nights = NightSignals.analyze(sorted)
    val count = minOf(Evidence.GHOST_MAX_COUNT, nights.flaggedNights)

    val reasons = when {
        count > 0 && nights.events.isNotEmpty() -> List(count) { nights.events[it % nights.events.size] }
        nights.nightsConsidered == 0 && legacyElevatedRhr -> listOf(LEGACY_RHR_REASON)
        else -> emptyList()
    }
    return StageSignals(
        badSleep = NightSignals.isBadSleep(sorted.lastOrNull()),
        ghostReasons = reasons,
        sunrise = goodWorkout
    )
}
