package com.watchage.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.watchage.ui.trends.monster.rememberMonsterStill
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.watchage.Evidence
import com.watchage.engine.SeriesPoint
import com.watchage.ui.theme.MetricState
import com.watchage.ui.theme.Premium
import com.watchage.ui.theme.PremiumType
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val dayFormat = DateTimeFormatter.ofPattern("d MMM")
private const val LINE_WIDTH = 3f
private const val DOT_RADIUS = 5f
private const val TARGET_DASH = 12f
private const val PAD = 12f

/** One point of the weekly age history, with its likely range. */
data class AgePoint(val date: LocalDate, val age: Double?, val low: Double?, val high: Double?)

private fun DrawScope.xAt(index: Int, count: Int): Float =
    if (count <= 1) size.width / 2f else PAD + (size.width - 2 * PAD) * index / (count - 1)

private fun DrawScope.yAt(v: Double, lo: Double, hi: Double): Float {
    val span = (hi - lo).takeIf { it > 0.0 } ?: 1.0
    return size.height - PAD - ((v - lo) / span).toFloat() * (size.height - 2 * PAD)
}

/** Line chart of one value per day. Gaps stay gaps. Sparse series are dots. Cobweb grid, scrub and TalkBack points (HC-3/4/5). */
@Composable
fun MetricLineChart(
    points: List<SeriesPoint>,
    sparse: Boolean,
    target: Double?,
    color: Color,
    format: (Double) -> String,
    modifier: Modifier = Modifier,
    unit: String = ""
) {
    val values = points.mapNotNull { it.value }
    val lo = (values + listOfNotNull(target)).minOrNull() ?: 0.0
    val hi = (values + listOfNotNull(target)).maxOrNull() ?: 1.0
    val pad = ((hi - lo) * 0.1).takeIf { it > 0.0 } ?: 1.0
    val axisLo = lo - pad
    val axisHi = hi + pad
    val desc = "Chart over ${points.size} days, from ${format(values.firstOrNull() ?: 0.0)} to ${format(values.lastOrNull() ?: 0.0)}"
    val still = rememberMonsterStill()
    val scrub = rememberScrubState()
    var widthPx by remember { mutableFloatStateOf(0f) }
    val n = points.size
    val unitText = if (unit.isBlank()) "" else " ${unit.trim()}"
    val labels = remember(points, unitText) { points.map { p -> "${p.date.format(dayFormat)}, ${p.value?.let { format(it) + unitText } ?: "no data"}" } }

    Column(modifier) {
        Box(
            Modifier.fillMaxWidth().height(160.dp)
                .onSizeChanged { widthPx = it.width.toFloat() }
                .chartSemantics(desc, labels) { scrub.index = it }
                .scrubbable(scrub, { List(n) { xAtW(it, n, widthPx) } }, { points.getOrNull(it)?.value != null }, still)
        ) {
            Canvas(Modifier.fillMaxSize()) {
                cobwebGrid(4, PAD, size.width - PAD, PAD, size.height - PAD)
                val sel = scrub.index
                val a = scrub.alpha.value
                val dim = if (sel >= 0) 1f - (1f - HauntedPalette.DIM) * a else 1f
                if (target != null) {
                    val y = yAt(target, axisLo, axisHi)
                    drawLine(
                        Premium.TextMuted.copy(alpha = 0.6f * dim), Offset(PAD, y), Offset(size.width - PAD, y),
                        strokeWidth = 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(TARGET_DASH, TARGET_DASH))
                    )
                }
                if (!sparse) {
                    var path: Path? = null
                    fun flush() { path?.let { drawPath(it, color.copy(alpha = 0.16f * dim), style = Stroke(LINE_WIDTH * 3.5f, cap = StrokeCap.Round)); drawPath(it, color.copy(alpha = dim), style = Stroke(LINE_WIDTH, cap = StrokeCap.Round)) } }
                    points.forEachIndexed { i, p ->
                        val v = p.value
                        if (v == null) { flush(); path = null } else {
                            val x = xAt(i, n); val y = yAt(v, axisLo, axisHi)
                            if (path == null) path = Path().apply { moveTo(x, y) } else path!!.lineTo(x, y)
                        }
                    }
                    flush()
                }
                var prev: Offset? = null
                points.forEachIndexed { i, p ->
                    val v = p.value ?: return@forEachIndexed
                    val o = Offset(xAt(i, n), yAt(v, axisLo, axisHi))
                    if (sparse) {
                        prev?.let { drawLine(color.copy(alpha = 0.35f * dim), it, o, strokeWidth = 2f) }
                        drawCircle(color.copy(alpha = dim), DOT_RADIUS, o)
                        prev = o
                    }
                }
                points.indexOfLast { it.value != null }.takeIf { it >= 0 }?.let { i ->
                    drawCircle(color.copy(alpha = 0.22f * dim), DOT_RADIUS + 7f, Offset(xAt(i, n), yAt(points[i].value!!, axisLo, axisHi)))
                    drawCircle(color.copy(alpha = dim), DOT_RADIUS + 2f, Offset(xAt(i, n), yAt(points[i].value!!, axisLo, axisHi)))
                }
                val sp = points.getOrNull(sel)
                if (sp?.value != null) {
                    val x = xAt(sel, n); val y = yAt(sp.value, axisLo, axisHi)
                    lantern(x, PAD, size.height - PAD, a)
                    drawCircle(color.copy(alpha = a), DOT_RADIUS + 3f, Offset(x, y))
                    tooltip(listOf(sp.date.format(dayFormat), format(sp.value) + unitText), x, PAD, a, 12.dp.toPx())
                }
            }
            Text(format(hi), style = PremiumType.ChartLabel, modifier = Modifier.align(Alignment.TopStart))
            Text(format(lo), style = PremiumType.ChartLabel, modifier = Modifier.align(Alignment.BottomStart))
        }
        DateRow(points.firstOrNull()?.date, points.lastOrNull()?.date)
    }
}

private fun xAtW(index: Int, count: Int, width: Float): Float =
    if (count <= 1) width / 2f else PAD + (width - 2 * PAD) * index / (count - 1)

@Composable
private fun DateRow(start: LocalDate?, end: LocalDate?) {
    if (start == null || end == null) return
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(start.format(dayFormat), style = PremiumType.ChartLabel)
        Text(end.format(dayFormat), style = PremiumType.ChartLabel)
    }
}

/** Weekly age line with the likely range as a soft band. Cobweb grid, scrub and TalkBack points (HC-3/4/5). */
@Composable
fun AgeBandChart(points: List<AgePoint>, modifier: Modifier = Modifier) {
    val ages = points.mapNotNull { it.age }
    val all = ages + points.mapNotNull { it.low } + points.mapNotNull { it.high }
    val lo = (all.minOrNull() ?: 0.0) - 1.0
    val hi = (all.maxOrNull() ?: 1.0) + 1.0
    val desc = "Weekly age over ${points.size} days, now ${"%.0f".format(ages.lastOrNull() ?: 0.0)}"
    val still = rememberMonsterStill()
    val scrub = rememberScrubState()
    var widthPx by remember { mutableFloatStateOf(0f) }
    val n = points.size
    fun rangeText(p: AgePoint) = if (p.low != null && p.high != null) "likely ${"%.0f".format(p.low)} to ${"%.0f".format(p.high)}" else ""
    val labels = remember(points) {
        points.map { p -> "${p.date.format(dayFormat)}, " + (p.age?.let { "age ${"%.1f".format(it)}" + rangeText(p).let { r -> if (r.isEmpty()) "" else ", $r" } } ?: "no data") }
    }

    Column(modifier) {
        Box(
            Modifier.fillMaxWidth().height(180.dp)
                .onSizeChanged { widthPx = it.width.toFloat() }
                .chartSemantics(desc, labels) { scrub.index = it }
                .scrubbable(scrub, { List(n) { xAtW(it, n, widthPx) } }, { points.getOrNull(it)?.age != null }, still)
        ) {
            Canvas(Modifier.fillMaxSize()) {
                cobwebGrid(4, PAD, size.width - PAD, PAD, size.height - PAD)
                val sel = scrub.index
                val a = scrub.alpha.value
                val dim = if (sel >= 0) 1f - (1f - HauntedPalette.DIM) * a else 1f
                val band = Path()
                val withRange = points.withIndex().filter { it.value.low != null && it.value.high != null }
                if (withRange.size >= 2) {
                    withRange.forEachIndexed { k, (i, p) ->
                        val x = xAt(i, n)
                        if (k == 0) band.moveTo(x, yAt(p.high!!, lo, hi)) else band.lineTo(x, yAt(p.high!!, lo, hi))
                    }
                    withRange.reversed().forEach { (i, p) -> band.lineTo(xAt(i, n), yAt(p.low!!, lo, hi)) }
                    band.close()
                    drawPath(band, Brush.verticalGradient(listOf(Premium.Lamp.copy(alpha = 0.28f * dim), Premium.Lamp.copy(alpha = 0.08f * dim))))
                }
                val line = Path()
                var started = false
                points.forEachIndexed { i, p ->
                    val v = p.age ?: return@forEachIndexed
                    val o = Offset(xAt(i, n), yAt(v, lo, hi))
                    if (!started) { line.moveTo(o.x, o.y); started = true } else line.lineTo(o.x, o.y)
                }
                if (started) {
                    drawPath(line, Premium.Lamp.copy(alpha = 0.16f * dim), style = Stroke(LINE_WIDTH * 3.5f, cap = StrokeCap.Round))
                    drawPath(line, Premium.Lamp.copy(alpha = dim), style = Stroke(LINE_WIDTH, cap = StrokeCap.Round))
                }
                points.indexOfLast { it.age != null }.takeIf { it >= 0 }?.let { i ->
                    drawCircle(Premium.TextPrimary.copy(alpha = dim), DOT_RADIUS + 2f, Offset(xAt(i, n), yAt(points[i].age!!, lo, hi)))
                }
                val sp = points.getOrNull(sel)
                if (sp?.age != null) {
                    val x = xAt(sel, n)
                    lantern(x, PAD, size.height - PAD, a)
                    drawCircle(Premium.Lamp.copy(alpha = a), DOT_RADIUS + 3f, Offset(x, yAt(sp.age, lo, hi)))
                    tooltip(listOfNotNull(sp.date.format(dayFormat), "Age ${"%.1f".format(sp.age)}", rangeText(sp).ifEmpty { null }), x, PAD, a, 12.dp.toPx())
                }
            }
            Text("%.0f".format(hi), style = PremiumType.ChartLabel, modifier = Modifier.align(Alignment.TopStart))
            Text("%.0f".format(lo), style = PremiumType.ChartLabel, modifier = Modifier.align(Alignment.BottomStart))
        }
        DateRow(points.firstOrNull()?.date, points.lastOrNull()?.date)
    }
}

/** Pace of aging as a dial. 1.0x is steady; lower is slower ageing. */
@Composable
fun PaceGauge(pace: Double?, modifier: Modifier = Modifier) {
    val state = when {
        pace == null -> null
        pace <= Evidence.PACE_GOOD_MAX -> MetricState.GOOD
        pace >= Evidence.PACE_BAD_MIN -> MetricState.BAD
        else -> MetricState.OKAY
    }
    val label = when (state) {
        MetricState.GOOD -> "Ageing slower"
        MetricState.BAD -> "Ageing faster"
        MetricState.OKAY -> "Steady"
        null -> "No pace yet"
    }
    val color = state?.color ?: Premium.TextMuted
    val span = (Evidence.PACE_MAX - Evidence.PACE_MIN).toFloat()
    val fraction = pace?.let { ((it - Evidence.PACE_MIN).toFloat() / span).coerceIn(0f, 1f) } ?: 0f

    Box(
        modifier.height(150.dp).fillMaxWidth().semantics {
            contentDescription = "Pace of ageing ${pace?.let { "%.2f".format(it) } ?: "unknown"} times. $label"
        },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val diameter = minOf(size.width, size.height * 2f) - 2 * PAD
            val topLeft = Offset((size.width - diameter) / 2f, size.height - diameter / 2f - PAD)
            val arcSize = Size(diameter, diameter)
            val stroke = Stroke(width = 18f, cap = StrokeCap.Round)
            drawArc(Premium.CardEdge, 180f, 180f, false, topLeft, arcSize, style = stroke)
            // Mark where 1.0x (steady) sits.
            val steadyAngle = Math.toRadians(180.0 + 180.0 * (1.0 - Evidence.PACE_MIN) / span)
            val r = diameter / 2f
            val c = Offset(topLeft.x + r, topLeft.y + r)
            drawLine(
                Premium.TextMuted, Offset(c.x + (r - 26f) * kotlin.math.cos(steadyAngle).toFloat(), c.y + (r - 26f) * kotlin.math.sin(steadyAngle).toFloat()),
                Offset(c.x + (r + 8f) * kotlin.math.cos(steadyAngle).toFloat(), c.y + (r + 8f) * kotlin.math.sin(steadyAngle).toFloat()), strokeWidth = 3f
            )
            if (pace != null) drawArc(color, 180f, 180f * fraction, false, topLeft, arcSize, style = stroke)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(top = 40.dp)) {
            Text(pace?.let { "%.2f\u00D7".format(it) } ?: "\u2014", style = PremiumType.Number.copy(color = color))
            Text(label, style = PremiumType.ChartLabel, textAlign = TextAlign.Center)
        }
    }
}

/** A thin strip under the chart: an amber bulb for flicker nights, a pale ghost for ghost nights. */
@Composable
fun NightMarkerStrip(
    dates: List<LocalDate>,
    flickerNights: Set<LocalDate>,
    ghostNights: Set<LocalDate>,
    modifier: Modifier = Modifier
) {
    Canvas(modifier.fillMaxWidth().height(28.dp)) {
        val n = dates.size
        dates.forEachIndexed { i, d ->
            val x = xAt(i, n)
            if (d in flickerNights) {
                drawCircle(Premium.Lamp, 5f, Offset(x, size.height * 0.3f))
                for (k in 0 until 4) {
                    val a = Math.toRadians(k * 90.0 + 45.0)
                    drawLine(
                        Premium.Lamp.copy(alpha = 0.7f),
                        Offset(x + 8f * kotlin.math.cos(a).toFloat(), size.height * 0.3f + 8f * kotlin.math.sin(a).toFloat()),
                        Offset(x + 12f * kotlin.math.cos(a).toFloat(), size.height * 0.3f + 12f * kotlin.math.sin(a).toFloat()),
                        strokeWidth = 2f
                    )
                }
            }
            if (d in ghostNights) {
                val gy = size.height * 0.78f
                drawCircle(Color.White.copy(alpha = 0.8f), 5f, Offset(x, gy - 3f))
                drawRect(Color.White.copy(alpha = 0.8f), Offset(x - 5f, gy - 3f), Size(10f, 7f))
            }
        }
    }
}
