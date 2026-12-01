package com.watchage.ui.trends

import com.watchage.ui.components.LocalBottomBarPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.watchage.Evidence
import com.watchage.engine.MetricKeys
import com.watchage.engine.MetricSeriesBuilder
import com.watchage.engine.NightSignals
import com.watchage.ui.components.AgeBandChart
import com.watchage.ui.components.GlassCard
import com.watchage.ui.components.MetricCatalog
import com.watchage.ui.components.MetricLineChart
import com.watchage.ui.components.NightMarkerStrip
import com.watchage.ui.components.PaceGauge
import com.watchage.ui.components.rayBackdrop
import com.watchage.ui.trends.monster.StitchedMonsterSection
import com.watchage.ui.trends.requiem.RequiemV2Card
import com.watchage.ui.theme.Premium
import com.watchage.ui.theme.PremiumType

private val RANGES = listOf(7, 30, 90)

/** Age over time with its range, the pace dial, and a chart per metric with ghost and flicker nights marked. */
@Composable
fun TrendsScreen(onOpenMetric: (String) -> Unit = {}, onHaunt: () -> Unit = {}, viewModel: TrendsViewModel = hiltViewModel()) {
    val ui by viewModel.ui.collectAsState()
    var metricKey by remember { mutableStateOf(MetricKeys.SLEEP_DURATION) }
    var days by remember { mutableIntStateOf(RANGES[1]) }

    Column(
        Modifier
            .fillMaxSize()
            // Pumpkin-stage purple over the whole page (spec stitched-monster v6), fixed behind the scroll.
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(com.watchage.ui.house.stage.StageBackdrop, androidx.compose.ui.graphics.Color(0xFF1B1021))))
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            // Room for the floating glass bar
            .padding(LocalBottomBarPadding.current),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Trends", style = PremiumType.Title)

        // Stitched Monster at the top, above the age chart (spec stitched-monster).
        StitchedMonsterSection(onOpenMetric = onOpenMetric)

        // Heartbeat Requiem: last night as music, below the monster (spec heartbeat-requiem).
        RequiemV2Card()
        com.watchage.ui.trends.ghosts.HauntButton(onClick = onHaunt)

        GlassCard(Modifier.fillMaxWidth()) {
            Text("EQUIVALENT AGE", style = PremiumType.Section)
            Spacer(Modifier.height(8.dp))
            if (ui.agePoints.count { it.age != null } >= 2) {
                AgeBandChart(ui.agePoints)
                Spacer(Modifier.height(8.dp))
                Text("Line: your age each day. Soft band: the likely range.", style = PremiumType.Small)
            } else {
                Text(
                    "The line starts after ${Evidence.MIN_DATA_DAYS} days of data.",
                    style = PremiumType.Body
                )
            }
        }

        GlassCard(Modifier.fillMaxWidth()) {
            Text("PACE OF AGEING", style = PremiumType.Section)
            PaceGauge(ui.pace)
            Text(
                "Above 1.0 means your habits age you faster than the calendar. Below 1.0 means slower.",
                style = PremiumType.Small
            )
        }

        GlassCard(Modifier.fillMaxWidth()) {
            Text("METRIC HISTORY", style = PremiumType.Section)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricCatalog.all.forEach { info ->
                    SelectChip(info.name, metricKey == info.key) { metricKey = info.key }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RANGES.forEach { r -> SelectChip("$r days", days == r) { days = r } }
            }
            Spacer(Modifier.height(12.dp))

            val info = MetricCatalog.of(metricKey)
            val series = remember(ui.snapshots, metricKey, days) { MetricSeriesBuilder.series(metricKey, ui.snapshots, days) }
            if (info != null && series.hasData) {
                MetricLineChart(
                    points = series.points,
                    sparse = series.sparse,
                    target = info.target(ui.age),
                    color = Premium.Lamp,
                    format = { info.format(it) }
                )
            } else {
                Text(
                    "Not enough history yet for this metric. It fills in as the watch syncs.",
                    style = PremiumType.Body
                )
            }

            // Nights with flickering lights or ghosts, lined up under the chart.
            val window = remember(ui.snapshots, days) { ui.snapshots.takeLast(days) }
            val dates = remember(window) { window.map { java.time.LocalDate.parse(it.date) } }
            val flicker = remember(window) { window.filter { NightSignals.isBadSleep(it) }.map { java.time.LocalDate.parse(it.date) }.toSet() }
            val ghosts = remember(window) { window.filter { NightSignals.isGhostNight(it) }.map { java.time.LocalDate.parse(it.date) }.toSet() }
            Spacer(Modifier.height(6.dp))
            NightMarkerStrip(dates, flicker, ghosts)
            Text(
                "Amber bulb: a night with flickering lights (bad sleep). Pale ghost: a night with ghosts " +
                    "(heart-rate spikes or a high sleeping heart rate). Ghost nights are only stored for recent nights.",
                style = PremiumType.Small
            )
        }
    }
}

@Composable
private fun SelectChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Text(
        text,
        style = PremiumType.Small.copy(color = if (selected) Premium.Void else Premium.TextSecondary),
        modifier = Modifier
            .clip(shape)
            .background(if (selected) Premium.Lamp else Premium.Card)
            .border(1.dp, if (selected) Premium.Lamp else Premium.CardEdge, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    )
}
