package com.watchage.ui.components

import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.material3.Text
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.watchage.ui.theme.PremiumType
import com.watchage.ui.trends.monster.rememberMonsterStill
import kotlin.math.roundToInt

/** One bar of the range chart: min to max, the zone of its max, and labels for the tooltip and TalkBack. */
data class RangeBar(val min: Double, val max: Double, val zone: Int, val time: String, val spike: Boolean)

/** True while this element is on screen (HC-2.2, HC-6.5): used to pause animation clocks when scrolled away. */
class OnScreen { var visible by mutableStateOf(true) }

@Composable
fun rememberOnScreen(): OnScreen = remember { OnScreen() }

@Composable
fun Modifier.trackOnScreen(s: OnScreen): Modifier {
    val view = LocalView.current
    return this.onGloballyPositioned { c ->
        val b = c.boundsInWindow()
        s.visible = b.height > 0f && b.bottom > 0f && b.top < view.height
    }
}

/**
 * A ~30 fps clock in ms that runs only while the screen is resumed, the element is on screen and motion is
 * allowed. Returns 0 when still.
 */
@Composable
fun rememberHauntClock(still: Boolean, onScreen: OnScreen): Long {
    var t by remember { mutableLongStateOf(0L) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val run = !still && onScreen.visible
    LaunchedEffect(lifecycle, run) {
        if (!run) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // Let the page settle and scroll first; all bars starting at once on return made scrolling stall.
            kotlinx.coroutines.delay(500)
            var last = 0L
            while (true) withInfiniteAnimationFrameMillis { now -> if (now - last >= 50L) { last = now; t = now } }
        }
    }
    return if (still) 0L else t
}

/**
 * Heart-rate range bars (one colour, no zones), candle flames on the top 3 peaks, ghost markers over spikes, a cobweb
 * grid, scrubbing and one TalkBack action per bar (HC-3, HC-4, HC-5).
 */
@Composable
fun HauntedRangeChart(bars: List<RangeBar>, summary: String, modifier: Modifier = Modifier) {
    val still = rememberMonsterStill()
    val onScreen = rememberOnScreen()
    val t = rememberHauntClock(still, onScreen)
    val scrub = rememberScrubState()
    var widthPx by remember { mutableFloatStateOf(0f) }
    val n = bars.size
    val lo = ((bars.minOfOrNull { it.min } ?: 40.0) - 5.0).coerceAtLeast(0.0)
    val hi = (bars.maxOfOrNull { it.max } ?: 120.0) + 12.0
    val peaks = remember(bars) { HauntedChartMath.topPeaks(bars.map { it.max }).toSet() }
    val labels = remember(bars) { bars.map { "${it.time}, ${it.min.roundToInt()} to ${it.max.roundToInt()} beats per minute" + if (it.spike) ", spike" else "" } }
    val padL = 34f; val padR = 8f; val padT = 26f; val padB = 8f
    fun xc(i: Int, w: Float): Float = padL + (w - padL - padR) * (i + 0.5f) / n.coerceAtLeast(1)

    Box(
        modifier.fillMaxWidth().height(180.dp)
            .trackOnScreen(onScreen)
            .onSizeChanged { widthPx = it.width.toFloat() }
            .chartSemantics(summary, labels) { scrub.index = it }
            .scrubbable(scrub, { List(n) { xc(it, widthPx) } }, { true }, still)
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val top = padT; val bottom = size.height - padB
            fun y(v: Double) = bottom - ((v - lo) / (hi - lo)).toFloat() * (bottom - top)
            cobwebGrid(4, padL, size.width - padR, top, bottom)
            val sel = scrub.index
            val a = scrub.alpha.value
            val slot = (size.width - padL - padR) / n.coerceAtLeast(1)
            val bw = (slot * 0.56f).coerceAtMost(14.dp.toPx())
            bars.forEachIndexed { i, b ->
                val dim = if (sel >= 0 && i != sel) 1f - (1f - HauntedPalette.DIM) * a else 1f
                val x = xc(i, size.width)
                val yTop = y(b.max); val yBot = y(b.min).coerceAtLeast(yTop + 3f)
                val c = HauntedPalette.zoneColor(2)
                drawRoundRect(c.copy(alpha = 0.9f * dim), Offset(x - bw / 2f, yTop), Size(bw, yBot - yTop), CornerRadius(bw / 2f))
                if (i in peaks) {
                    val f = Offset(x, yTop - 1f)
                    if (dim < 1f) drawContext.canvas.saveLayer(androidx.compose.ui.geometry.Rect(x - bw, yTop - 20.dp.toPx(), x + bw, yTop), androidx.compose.ui.graphics.Paint().apply { alpha = dim })
                    flame(f, 11.dp.toPx(), t)
                    if (dim < 1f) drawContext.canvas.restore()
                }
                if (b.spike) ghostMarker(Offset(x, yTop - (if (i in peaks) 20.dp else 9.dp).toPx()), 5.dp.toPx(), dim)
            }
            val sb = bars.getOrNull(sel)
            if (sb != null) {
                val x = xc(sel, size.width)
                lantern(x, top, bottom, a)
                tooltip(listOf(sb.time, "${sb.min.roundToInt()}\u2013${sb.max.roundToInt()} bpm"), x, top, a, 12.dp.toPx())
            }
        }
        Text("${hi.roundToInt()}", style = PremiumType.ChartLabel, modifier = Modifier.align(Alignment.TopStart))
        Text("${lo.roundToInt()}", style = PremiumType.ChartLabel, modifier = Modifier.align(Alignment.BottomStart))
    }
}
