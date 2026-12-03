package com.watchage.wear

import com.watchage.data.db.HealthSnapshot
import com.watchage.engine.AgeResult
import com.watchage.engine.MetricSeriesBuilder
import com.watchage.ui.components.MetricCatalog
import com.watchage.ui.components.formatYears
import com.watchage.ui.theme.MetricState
import com.watchage.wear.shared.WatchRoom

/**
 * The nine rooms for the watch (spec wear, rooms list): the same values and years the Home room cards show, already formatted, so the
 * watch computes nothing. Same order as the phone. "Calibrating" when the engine has no years for a room yet.
 */
object WatchRooms {
    const val CALIBRATING = "Calibrating"

    fun build(snapshots: List<HealthSnapshot>, result: AgeResult.Computed, chronologicalAge: Double): List<WatchRoom> =
        MetricCatalog.all.map { info ->
            val v = MetricSeriesBuilder.current(info.key, snapshots, chronologicalAge)
            val years = result.perMetricYears[info.key]
            val value = info.format(v.value) + if (v.value != null && info.unit.isNotEmpty()) " ${info.unit}" else ""
            WatchRoom(
                room = info.room,
                name = info.name,
                value = value,
                change = years?.let { formatYears(it) } ?: CALIBRATING,
                state = years?.let { MetricState.forYears(it).ordinal } ?: 1
            )
        }
}
