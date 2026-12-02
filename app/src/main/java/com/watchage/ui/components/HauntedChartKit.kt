package com.watchage.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import com.watchage.ui.theme.Premium
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.sin

/** Colours for the haunted charts (HC-3.1). Zone 1 grey-blue, 2 cyan, 3 green, 4 amber, 5 red. */
object HauntedPalette {
    val Zone = listOf(Color(0xFF7D8FA8), Color(0xFF4FD1C5), Color(0xFF6FD36B), Color(0xFFE6B450), Color(0xFFFF6B4A))
    fun zoneColor(zone: Int): Color = Zone[(zone - 1).coerceIn(0, Zone.size - 1)]
    val Web = Color(0xFFC9C4CF)
    const val WEB_ALPHA = 0.15f
    val LanternGlow = Color(0xFFFFC46B)
    val TipBg = Color(0xFF1B1024)
    val TipText = Premium.TextPrimary
    val Flame = Color(0xFFFFB347)
    val FlameCore = Color(0xFFFFF1C4)
    const val DIM = 0.4f
}

/** The scrub state shared by a chart's gesture, drawing and fade (HC-4). */
class ScrubState {
    var index by mutableIntStateOf(-1)
    val alpha = Animatable(0f)
    val active: Boolean get() = index >= 0
}

@Composable
fun rememberScrubState(): ScrubState = remember { ScrubState() }

/**
 * Drag, or long-press then drag, to scrub (HC-4.1, HC-4.6). The gesture is only claimed after a mostly
 * horizontal move past touch slop or a long-press, so vertical scrolling still works. [xs] are the
 * points' x positions; [has] says which have a value. A haptic tick fires only when the snapped point changes.
 */
@Composable
fun Modifier.scrubbable(state: ScrubState, xs: () -> List<Float>, has: (Int) -> Boolean, still: Boolean): Modifier {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val latestXs by rememberUpdatedState(xs)
    val latestHas by rememberUpdatedState(has)
    val latestStill by rememberUpdatedState(still)
    return this.pointerInput(state) {
        fun snap(x: Float) {
            val i = HauntedChartMath.nearestIndex(x, latestXs(), latestHas)
            if (i >= 0 && i != state.index) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                state.index = i
            }
        }
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val slop = viewConfiguration.touchSlop
            // 1 = horizontal drag claimed, 0 = let it go (vertical or lifted), null = long-press timeout.
            val start = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                var dx = 0f; var dy = 0f
                while (true) {
                    val ev = awaitPointerEvent()
                    val c = ev.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull 0
                    if (!c.pressed) return@withTimeoutOrNull 0
                    val d = c.positionChange(); dx += d.x; dy += d.y
                    if (abs(dx) > slop && abs(dx) > abs(dy)) { c.consume(); return@withTimeoutOrNull 1 }
                    if (abs(dy) > slop) return@withTimeoutOrNull 0
                }
                @Suppress("UNREACHABLE_CODE") 0
            }
            if (start == 0) return@awaitEachGesture
            scope.launch { state.alpha.snapTo(1f) }
            snap(down.position.x)
            while (true) {
                val ev = awaitPointerEvent()
                val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                if (!c.pressed) break
                c.consume()
                snap(c.position.x)
            }
            scope.launch {
                if (latestStill) state.alpha.snapTo(0f) else state.alpha.animateTo(0f, tween(200))
                state.index = -1
            }
        }
    }
}

/** TalkBack (HC-5.1): the summary plus one custom action per point, read e.g. "7:42 am, 132 beats per minute, zone 4". */
fun Modifier.chartSemantics(summary: String, labels: List<String>, onPick: (Int) -> Unit): Modifier = semantics {
    contentDescription = summary
    customActions = labels.mapIndexed { i, l -> CustomAccessibilityAction(l) { onPick(i); true } }
}

/** Faint cobweb gridlines (HC-3.3): dashed lines with a slight sag between ticks, 15% opacity. */
fun DrawScope.cobwebGrid(rows: Int, left: Float, right: Float, top: Float, bottom: Float, ticks: Int = 6) {
    if (rows < 1) return
    val sag = (bottom - top) / rows * 0.08f
    val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
    val color = HauntedPalette.Web.copy(alpha = HauntedPalette.WEB_ALPHA)
    for (r in 0..rows) {
        val y = top + (bottom - top) * r / rows
        val p = Path().apply { moveTo(left, y) }
        val step = (right - left) / ticks
        for (t in 0 until ticks) {
            val x0 = left + step * t
            p.quadraticBezierTo(x0 + step / 2f, y + sag, x0 + step, y)
        }
        drawPath(p, color, style = Stroke(1f, pathEffect = dash))
    }
}

/** The lantern line and its warm glow at the top (HC-4.1). */
fun DrawScope.lantern(x: Float, top: Float, bottom: Float, alpha: Float) {
    if (alpha <= 0f) return
    drawLine(HauntedPalette.LanternGlow.copy(alpha = 0.8f * alpha), Offset(x, top), Offset(x, bottom), strokeWidth = 1.5f)
    drawCircle(
        Brush.radialGradient(listOf(HauntedPalette.LanternGlow.copy(alpha = 0.7f * alpha), Color.Transparent), center = Offset(x, top), radius = 18f),
        18f, Offset(x, top)
    )
    drawCircle(HauntedPalette.FlameCore.copy(alpha = alpha), 3.5f, Offset(x, top))
}

private val tipPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

/** A tooltip of one or more lines next to [anchorX], kept inside the chart and flipped near the edges (HC-4.2). */
fun DrawScope.tooltip(lines: List<String>, anchorX: Float, top: Float, alpha: Float, textPx: Float) {
    if (alpha <= 0f || lines.isEmpty()) return
    tipPaint.textSize = textPx
    val pad = textPx * 0.6f
    val lineH = textPx * 1.3f
    val w = (lines.maxOf { tipPaint.measureText(it) }) + pad * 2f
    val h = lineH * lines.size + pad * 1.4f
    val left = HauntedChartMath.tooltipLeft(anchorX, w, size.width, 10f)
    val tt = top.coerceIn(0f, (size.height - h).coerceAtLeast(0f))
    drawRoundRect(HauntedPalette.TipBg.copy(alpha = 0.94f * alpha), Offset(left, tt), Size(w, h), androidx.compose.ui.geometry.CornerRadius(10f))
    drawRoundRect(HauntedPalette.LanternGlow.copy(alpha = 0.45f * alpha), Offset(left, tt), Size(w, h), androidx.compose.ui.geometry.CornerRadius(10f), style = Stroke(1f))
    tipPaint.color = HauntedPalette.TipText.copy(alpha = alpha).toArgb()
    lines.forEachIndexed { i, s -> drawContext.canvas.nativeCanvas.drawText(s, left + pad, tt + pad + lineH * (i + 0.78f), tipPaint) }
}

/** A tiny candle flame (HC-3.2) with its base at [base]; [t] in ms drives a gentle flicker, 0 for a still frame. */
fun DrawScope.flame(base: Offset, h: Float, t: Long) {
    val f = if (t == 0L) 1f else 0.85f + 0.15f * sin(t / 90f) * sin(t / 37f + base.x)
    val fh = h * f
    val w = h * 0.42f
    val outer = Path().apply {
        moveTo(base.x, base.y)
        cubicTo(base.x - w, base.y - fh * 0.3f, base.x - w * 0.3f, base.y - fh * 0.7f, base.x, base.y - fh)
        cubicTo(base.x + w * 0.3f, base.y - fh * 0.7f, base.x + w, base.y - fh * 0.3f, base.x, base.y)
        close()
    }
    drawPath(outer, HauntedPalette.Flame.copy(alpha = 0.9f))
    drawCircle(HauntedPalette.FlameCore, w * 0.35f, Offset(base.x, base.y - fh * 0.3f))
}

/** A small ghost marker (HC-3.4) centred on [c]. */
fun DrawScope.ghostMarker(c: Offset, r: Float, alpha: Float = 1f) {
    val body = Path().apply {
        moveTo(c.x - r, c.y + r)
        lineTo(c.x - r, c.y)
        arcTo(androidx.compose.ui.geometry.Rect(c.x - r, c.y - r, c.x + r, c.y + r), 180f, 180f, false)
        lineTo(c.x + r, c.y + r)
        lineTo(c.x + r * 0.5f, c.y + r * 0.7f)
        lineTo(c.x, c.y + r)
        lineTo(c.x - r * 0.5f, c.y + r * 0.7f)
        close()
    }
    drawPath(body, Color.White.copy(alpha = 0.88f * alpha))
    drawCircle(Color(0xFF1B1024).copy(alpha = alpha), r * 0.18f, Offset(c.x - r * 0.35f, c.y - r * 0.1f))
    drawCircle(Color(0xFF1B1024).copy(alpha = alpha), r * 0.18f, Offset(c.x + r * 0.35f, c.y - r * 0.1f))
}
