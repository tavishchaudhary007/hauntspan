package com.watchage.ui.breakdown

import com.watchage.ui.components.LocalBottomBarPadding
import androidx.compose.foundation.Canvas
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.watchage.Evidence
import com.watchage.engine.AgeResult
import com.watchage.engine.MetricSeriesBuilder
import com.watchage.engine.MetricValue
import com.watchage.ui.components.HauntedCard
import com.watchage.ui.components.HauntedStyle
import com.watchage.ui.components.PotionBar
import com.watchage.ui.trends.monster.rememberMonsterStill
import com.watchage.ui.components.MetricCatalog
import com.watchage.ui.components.MetricInfo
import com.watchage.ui.components.StateChip
import com.watchage.ui.components.TagChip
import com.watchage.ui.components.formatYears
import com.watchage.ui.portrait.PortraitCard
import com.watchage.ui.components.rayBackdrop
import com.watchage.ui.theme.MetricState
import com.watchage.ui.theme.Premium
import com.watchage.ui.theme.PremiumType

/** One card per metric, the ones adding the most years first. Tap a card for its history. */
@Composable
fun BreakdownScreen(
    onOpenMetric: (String) -> Unit = {},
    onOpenPortrait: () -> Unit = {},
    onSetupPortrait: () -> Unit = {},
    viewModel: BreakdownViewModel = hiltViewModel()
) {
    val ui by viewModel.ui.collectAsState()
    val result = ui.result
    val years = (result as? AgeResult.Computed)?.perMetricYears
    val portraitStage = ui.portraitStage

    Column(
        Modifier
            .fillMaxSize()
            .background(Premium.Void)
            // Light-ray backdrop (spec ray-backdrop), before the scroll so it stays fixed.
            .rayBackdrop()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            // Room for the floating glass bar
            .padding(LocalBottomBarPadding.current),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Breakdown", style = PremiumType.Title)
        Text(
            "How each habit moves your equivalent age. Years are measured against health targets, not against other people.",
            style = PremiumType.Body
        )

        // The Portrait sits at the top, above the room cards (spec portrait PR-7.4).
        PortraitCard(
            targetStage = portraitStage, onOpen = onOpenPortrait, onSetup = onSetupPortrait,
            ageText = ui.nameplateAge, badSleep = ui.badSleep
        )

        if (result == null) {
            CircularProgressIndicator(color = Premium.Lamp, modifier = Modifier.align(Alignment.CenterHorizontally))
        } else {
            if (result is AgeResult.Insufficient) {
                HauntedCard(Modifier.fillMaxWidth()) {
                    Text("CALIBRATING", style = PremiumType.Section)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "${result.daysAvailable} of ${Evidence.MIN_DATA_DAYS} days collected. " +
                            "Years appear once there is enough data. Your readings are shown below.",
                        style = PremiumType.Body
                    )
                }
            }
            val ordered = MetricCatalog.all.sortedByDescending { years?.get(it.key) ?: Double.NEGATIVE_INFINITY }
            ordered.forEach { info ->
                val value = remember(ui.snapshots, ui.age, info.key) {
                    MetricSeriesBuilder.current(info.key, ui.snapshots, ui.age)
                }
                MetricBreakdownCard(info, value, years?.get(info.key), ui.age) { onOpenMetric(info.key) }
            }
        }
    }
}

@Composable
private fun MetricBreakdownCard(
    info: MetricInfo,
    value: MetricValue,
    years: Double?,
    age: Double,
    onClick: () -> Unit
) {
    HauntedCard(Modifier.fillMaxWidth(), onClick = onClick, state = years?.let { MetricState.forYears(it) }) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
            androidx.compose.material3.Icon(
                com.watchage.ui.components.HauntedGlyphs.forMetric(info.key), contentDescription = null,
                tint = years?.let { MetricState.forYears(it).color } ?: Premium.TextSecondary,
                modifier = Modifier.padding(top = 2.dp, end = 10.dp).width(22.dp).height(22.dp)
            )
            Column(Modifier.weight(1f)) {
                Text(info.room.uppercase(), style = PremiumType.Section.copy(color = years?.let { MetricState.forYears(it).color } ?: Premium.TextSecondary))
                Text(info.name, style = PremiumType.Body.copy(color = Premium.TextPrimary))
            }
            years?.let { StateChip(MetricState.forYears(it)) }
            Text("\u203A", style = PremiumType.NumberSmall.copy(color = Premium.TextMuted), modifier = Modifier.padding(start = 6.dp))
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(info.format(value.value), style = PremiumType.Number.copy(shadow = androidx.compose.ui.graphics.Shadow(HauntedStyle.Ember.copy(alpha = HauntedStyle.EMBER_ALPHA), Offset.Zero, 8f)))
                if (value.value != null && info.unit.isNotEmpty()) {
                    Spacer(Modifier.width(4.dp))
                    Text(info.unit, style = PremiumType.Small, modifier = Modifier.padding(bottom = 4.dp))
                }
            }
            if (years != null) {
                Text(formatYears(years), style = PremiumType.NumberSmall.copy(color = MetricState.forYears(years).color))
            }
        }
        Spacer(Modifier.height(10.dp))
        if (value.value != null) {
            MetricBar(info, value.value!!, age)
            Spacer(Modifier.height(10.dp))
        }
        Text(info.explanation, style = PremiumType.Body)
        MetricNotes(value)
    }
}

/** Marks for missing or estimated numbers. Shown on cards and in the detail view. */
@Composable
internal fun MetricNotes(value: MetricValue) {
    val note = when {
        value.value == null -> "No data yet"
        value.estimated -> "Estimated, no recent runs"
        value.fromModelWindow -> "Window average, daily history is still filling in"
        else -> null
    }
    if (note != null) {
        Spacer(Modifier.height(8.dp))
        TagChip(note)
    }
}

/** Where you sit between the unhealthy end (left) and the healthy end (right). The tick is the target. */
@Composable
internal fun MetricBar(info: MetricInfo, value: Double, age: Double, modifier: Modifier = Modifier) {
    val position = info.barPosition(value)
    val target = info.barPosition(info.target(age))
    PotionBar(
        position, target, info.key.hashCode(), rememberMonsterStill(),
        "${info.name} sits ${(position * PERCENT).toInt()} percent of the way from unhealthy to healthy",
        modifier
    )
}

private const val PERCENT = 100
