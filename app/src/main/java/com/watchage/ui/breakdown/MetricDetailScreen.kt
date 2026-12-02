package com.watchage.ui.breakdown

import com.watchage.ui.components.LocalBottomBarPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.watchage.Evidence
import com.watchage.engine.AgeResult
import com.watchage.engine.MetricSeriesBuilder
import com.watchage.ui.components.HauntedCard
import com.watchage.ui.components.MetricCatalog
import com.watchage.ui.components.MetricLineChart
import com.watchage.ui.components.StateChip
import com.watchage.ui.components.formatYears
import com.watchage.ui.theme.MetricState
import com.watchage.ui.theme.Premium
import com.watchage.ui.theme.PremiumType

private const val DETAIL_DAYS = 30

/** One metric: value, years, a 30-day chart with the target line, and what data it used. */
@Composable
fun MetricDetailScreen(
    metricKey: String,
    onBack: () -> Unit,
    viewModel: BreakdownViewModel = hiltViewModel()
) {
    val ui by viewModel.ui.collectAsState()
    val info = MetricCatalog.of(metricKey)

    Column(
        Modifier
            .fillMaxSize()
            .background(Premium.Void)
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            // Room for the floating glass bar
            .padding(LocalBottomBarPadding.current),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Premium.TextPrimary)
            }
            Text(info?.name ?: "Metric", style = PremiumType.Title)
        }
        if (info == null) {
            Text("This metric is not known.", style = PremiumType.Body)
            return@Column
        }

        val value = remember(ui.snapshots, ui.age, metricKey) { MetricSeriesBuilder.current(metricKey, ui.snapshots, ui.age) }
        val series = remember(ui.snapshots, metricKey) { MetricSeriesBuilder.series(metricKey, ui.snapshots, DETAIL_DAYS) }
        val years = (ui.result as? AgeResult.Computed)?.perMetricYears?.get(metricKey)
        val state = years?.let { MetricState.forYears(it) }
        val target = info.target(ui.age)

        HauntedCard(Modifier.fillMaxWidth(), state = state) {
            Text(info.room.uppercase(), style = PremiumType.Section)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(info.format(value.value), style = PremiumType.Hero)
                    if (value.value != null && info.unit.isNotEmpty()) {
                        Spacer(Modifier.width(6.dp))
                        Text(info.unit, style = PremiumType.Small, modifier = Modifier.padding(bottom = 8.dp))
                    }
                }
                if (years != null && state != null) {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(formatYears(years), style = PremiumType.Number.copy(color = state.color))
                        StateChip(state)
                    }
                }
            }
            if (value.value != null) {
                Spacer(Modifier.height(12.dp))
                MetricBar(info, value.value!!, ui.age)
            }
            MetricNotes(value)
            Spacer(Modifier.height(10.dp))
            Text(info.explanation, style = PremiumType.Body)
        }

        HauntedCard(Modifier.fillMaxWidth()) {
            Text("LAST $DETAIL_DAYS DAYS", style = PremiumType.Section)
            Spacer(Modifier.height(10.dp))
            if (series.hasData) {
                MetricLineChart(
                    points = series.points,
                    sparse = series.sparse,
                    target = target,
                    color = state?.color ?: Premium.Lamp,
                    format = { info.format(it) },
                    unit = info.unit
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Dashed line: target (${info.format(target)}${if (info.unit.isNotEmpty()) " ${info.unit}" else ""}). " +
                        "${series.available.size} of ${series.points.size} days have a reading.",
                    style = PremiumType.Small
                )
            } else {
                Text(
                    "Not enough history yet. Hauntspan has no daily readings for this metric so far. " +
                        "It fills in as the watch syncs.",
                    style = PremiumType.Body
                )
            }
        }

        HauntedCard(Modifier.fillMaxWidth()) {
            Text("WHAT DATA IT USED", style = PremiumType.Section)
            Spacer(Modifier.height(6.dp))
            Text(info.dataUsed, style = PremiumType.Body)
            if (value.estimated) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "There were fewer than ${Evidence.VO2MAX_MIN_RUN_READINGS} outdoor runs in the last ${Evidence.DISPLAY_VO2_DAYS} days, " +
                        "so this number is estimated from resting heart rate and activity, and counts for less.",
                    style = PremiumType.Body
                )
            }
        }
    }
}
