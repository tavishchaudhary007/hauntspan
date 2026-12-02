package com.watchage.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.watchage.engine.MetricKeys
import com.watchage.engine.SeriesPoint
import com.watchage.ui.theme.MetricState
import com.watchage.ui.theme.Premium
import com.watchage.ui.theme.PremiumType
import java.time.LocalDate

// Previews (spec haunted-cards-charts HC-7): each piece in Alive, Patched and Failing, reduced motion, and scrubbing.

@Composable
private fun Frame(content: @Composable () -> Unit) =
    Column(Modifier.background(Premium.Floor).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }

@Composable
private fun SampleCard(state: MetricState, key: String, label: String, value: String, still: Boolean) {
    HauntedCard(Modifier.fillMaxWidth(), state = state) {
        androidx.compose.foundation.layout.Row {
            Icon(HauntedGlyphs.forMetric(key), null, tint = state.color, modifier = Modifier.padding(end = 10.dp))
            Column {
                Text(label, style = PremiumType.Section.copy(color = state.color))
                Text("Last 14 nights", style = PremiumType.Body)
            }
        }
        Text(value, style = PremiumType.Number.copy(shadow = androidx.compose.ui.graphics.Shadow(HauntedStyle.Ember.copy(alpha = HauntedStyle.EMBER_ALPHA), Offset.Zero, 8f)))
        PotionBar(when (state) { MetricState.GOOD -> 0.85f; MetricState.OKAY -> 0.5f; MetricState.BAD -> 0.15f }, 0.7f, key.hashCode(), still, "preview")
    }
}

@Preview(name = "Cards: Alive, Patched, Failing", widthDp = 360)
@Composable
private fun PreviewCards() = Frame {
    SampleCard(MetricState.GOOD, MetricKeys.RESTING_HR, "REST", "54", still = false)
    SampleCard(MetricState.OKAY, MetricKeys.SLEEP_CONSISTENCY, "CLOCK TOWER", "66", still = false)
    SampleCard(MetricState.BAD, MetricKeys.SLEEP_DURATION, "BED CHAMBER", "5.4", still = false)
}

@Preview(name = "Cards: reduced motion", widthDp = 360)
@Composable
private fun PreviewCardsStill() = Frame {
    SampleCard(MetricState.GOOD, MetricKeys.STEPS, "GROUNDS", "9,120", still = true)
    SampleCard(MetricState.BAD, MetricKeys.STRENGTH, "ARMOURY", "20", still = true)
}

private val sampleBars = List(18) { i ->
    val mx = 58.0 + (i % 5) * 6 + if (i == 9) 70 else 0
    RangeBar(52.0 + i % 3, mx, HauntedChartMath.zone(mx, 52.0, 180.0), "${(11 + i / 2) % 12 + 1}:${if (i % 2 == 0) "00" else "30"} am", i == 9)
}

@Preview(name = "Range chart", widthDp = 360)
@Composable
private fun PreviewRange() = Frame { HauntedCard { HauntedRangeChart(sampleBars, "preview") } }

@Preview(name = "Line chart", widthDp = 360)
@Composable
private fun PreviewLine() = Frame {
    val pts = List(30) { SeriesPoint(LocalDate.of(2026, 11, 1).plusDays(it.toLong()), 6.0 + (it % 7) * 0.3) }
    HauntedCard { MetricLineChart(pts, sparse = false, target = 7.0, color = Premium.Lamp, format = { "%.1f".format(it) }, unit = "h") }
}

/** The scrubbing state, drawn directly so the preview shows the lantern, dimming and tooltip. */
@Preview(name = "Scrubbing with tooltip", widthDp = 360)
@Composable
private fun PreviewScrub() = Frame {
    HauntedCard {
        Canvas(Modifier.fillMaxWidth().height(180.dp)) {
            cobwebGrid(4, 34f, size.width - 8f, 26f, size.height - 8f)
            val n = sampleBars.size
            sampleBars.forEachIndexed { i, b ->
                val x = 34f + (size.width - 42f) * (i + 0.5f) / n
                val yTop = size.height - 8f - ((b.max - 45) / 100).toFloat() * (size.height - 34f)
                drawRoundRect(HauntedPalette.zoneColor(b.zone).copy(alpha = if (i == 9) 0.9f else 0.36f), Offset(x - 6f, yTop), androidx.compose.ui.geometry.Size(12f, 40f), androidx.compose.ui.geometry.CornerRadius(6f))
                if (i == 9) {
                    lantern(x, 26f, size.height - 8f, 1f)
                    tooltip(listOf(b.time, "${b.min.toInt()}\u2013${b.max.toInt()} bpm", "Zone ${b.zone}"), x, 26f, 1f, 12.dp.toPx())
                }
            }
        }
    }
}
