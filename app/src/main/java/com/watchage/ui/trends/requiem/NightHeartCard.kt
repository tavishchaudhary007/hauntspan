package com.watchage.ui.trends.requiem

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.Canvas
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.watchage.core.night.NightAnalysis
import com.watchage.ui.components.HauntedCard
import com.watchage.ui.components.HauntedChartMath
import com.watchage.ui.components.HauntedPalette
import com.watchage.ui.components.HauntedRangeChart
import com.watchage.ui.components.RangeBar
import com.watchage.ui.theme.PremiumType
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val BARS = 18
private val clock = DateTimeFormatter.ofPattern("h:mm a", Locale.US)

/** Last night's heart rate as zone-coloured range bars (spec haunted-cards-charts HC-3), from the Requiem night. */
object NightBars {
    fun time(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        clock.format(Instant.ofEpochMilli(ms).atZone(zone)).lowercase(Locale.US)

    /** Rest is the night's 10th-percentile heart rate (as Requiem uses); max is Tanaka for [age]. */
    fun build(a: NightAnalysis, age: Double, n: Int = BARS, zone: ZoneId = ZoneId.systemDefault()): List<RangeBar> {
        val s = a.night.samples
        if (s.isEmpty() || a.night.endMs <= a.night.startMs) return emptyList()
        val sorted = s.map { it.bpm }.sorted()
        val rest = sorted[(sorted.size * 0.1).toInt().coerceIn(0, sorted.size - 1)]
        val hrMax = HauntedChartMath.tanakaMax(age.takeIf { it > 0 } ?: 35.0)
        val start = a.night.startMs; val end = a.night.endMs
        val span = (end - start).toDouble()
        val spikeBuckets = a.spikes.flatMap { HauntedChartMath.bucketsTouched(it.startMs, it.endMs, start, end, n) }.toSet()
        val groups = s.groupBy { ((it.timeMs - start) / span * n).toInt().coerceIn(0, n - 1) }
        return (0 until n).mapNotNull { i ->
            val g = groups[i] ?: return@mapNotNull null
            val mx = g.maxOf { it.bpm }
            RangeBar(g.minOf { it.bpm }, mx, HauntedChartMath.zone(mx, rest, hrMax), time(g.first().timeMs, zone), i in spikeBuckets)
        }
    }
}

@Composable
fun NightHeartCard(age: Double, vm: RequiemV2ViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsState()
    val a = (ui as? RequiemUi.Ready)?.analysis ?: return
    val bars = remember(a, age) { NightBars.build(a, age) }
    if (bars.isEmpty()) return
    HauntedCard(Modifier.fillMaxWidth()) {
        Text("LAST NIGHT'S HEART", style = PremiumType.Section)
        Spacer(Modifier.height(8.dp))
        HauntedRangeChart(bars, "Last night's heart rate in ${bars.size} bars, from ${bars.first().time} to ${bars.last().time}. Drag to read each one.")
        Spacer(Modifier.height(8.dp))
        Text("Flames: the three highest moments. Ghosts: spikes.", style = PremiumType.Small)
    }
}
