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
import com.watchage.ui.components.GlassCard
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
                GlassCard(Modifier.fillMaxWidth()) {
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
    GlassCard(Modifier.fillMaxWidth(), onClick = onClick) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(info.room.uppercase(), style = PremiumType.Section)
                Text(info.name, style = PremiumType.Body.copy(color = Premium.TextPrimary))
            }
            years?.let { StateChip(MetricState.forYears(it)) }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(info.format(value.value), style = PremiumType.Number)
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
    Canvas(
        modifier
            .fillMaxWidth()
            .height(16.dp)
            .semantics { contentDescription = "${info.name} sits ${(position * PERCENT).toInt()} percent of the way from unhealthy to healthy" }
    ) {
        val barH = 8.dp.toPx()
        val top = (size.height - barH) / 2f
        drawRoundRect(
            Brush.horizontalGradient(listOf(Premium.Bad, Premium.Okay, Premium.Good)),
            Offset(0f, top), Size(size.width, barH), CornerRadius(barH / 2f), alpha = 0.55f
        )
        val tx = size.width * target
        drawLine(Premium.TextPrimary.copy(alpha = 0.7f), Offset(tx, top - 3f), Offset(tx, top + barH + 3f), strokeWidth = 2f)
        drawCircle(Premium.TextPrimary, 7.dp.toPx() / 2f + 2f, Offset(size.width * position, size.height / 2f))
        drawCircle(Premium.Void, 7.dp.toPx() / 2f - 1f, Offset(size.width * position, size.height / 2f))
    }
}

private const val PERCENT = 100
