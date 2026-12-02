package com.watchage.ui.futureself

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchage.futureself.CaptionLines
import com.watchage.futureself.CaptionTrack
import com.watchage.futureself.CaptionWindow
import com.watchage.futureself.CaptionWord
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** Text and box style (LC-2.5): system sans 16 sp (follows font scale), white on black at 60%, 4 dp corners. */
private val CaptionStyle = TextStyle(color = Color.White, fontSize = 16.sp, fontFamily = FontFamily.SansSerif, lineHeight = 22.sp)
private val CaptionBox = Color.Black.copy(alpha = 0.6f)

/**
 * YouTube-style live captions (spec future-self-live-captions LC-2): each word appears when it is heard (an 80 ms
 * pop), at most two lines, the top line rolls up and out when a third starts, a fresh line after a sentence end
 * or a long pause, a fade 2 s after speech stops. The position comes from the playback clock [clockMs], read once
 * per frame in the draw phase; the words are measured once each. Fixed two-line height, so nothing shifts.
 */
@Composable
fun LiveCaptionView(track: CaptionTrack, clockMs: () -> Long, still: Boolean, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val density = LocalDensity.current
    val lineH = with(density) { (CaptionStyle.lineHeight.toPx() * 1f) }
    val padX = with(density) { 6.dp.toPx() }; val padY = with(density) { 2.dp.toPx() }
    val gap = with(density) { 4.dp.toPx() }
    val height = with(density) { (2 * (lineH + 2 * padY) + gap).toDp() }
    val frame = remember { mutableLongStateOf(0L) }
    LaunchedEffect(still) { while (isActive) withFrameNanos { frame.longValue = it } }
    // Measured words, cached by text (the same word string measures the same).
    val cache = remember(track) { HashMap<String, TextLayoutResult>() }
    var spoken by remember { mutableStateOf("") }
    // TalkBack: the whole sentence once, when it ends (LC-2.7). Checked a few times a second, not per frame.
    LaunchedEffect(track) {
        var lastTo = -1
        while (isActive) {
            val pos = clockMs(); val w = track.window(pos)
            if (!w.empty && w.to != lastTo && track.runEnded(w.to, pos)) { lastTo = w.to; spoken = track.runText(w.from, w.to) }
            delay(250)
        }
    }
    Box(modifier.fillMaxWidth().height(height).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = spoken }) {
        Canvas(Modifier.fillMaxWidth().height(height)) {
            frame.longValue
            val pos = clockMs()
            val win = track.window(pos)
            if (win.empty) return@Canvas
            val n = win.to - win.from + 1
            val words = arrayOfNulls<TextLayoutResult>(n)
            val widths = FloatArray(n)
            for (k in 0 until n) {
                val w = track.word(win.from + k)
                val r = cache.getOrPut(w.text) { measurer.measure(w.text, CaptionStyle, density = Density(density.density, density.fontScale)) }
                words[k] = r; widths[k] = r.size.width.toFloat()
            }
            val space = (cache.getOrPut(" ") { measurer.measure("a a", CaptionStyle) }.size.width - cache.getOrPut("a") { measurer.measure("a", CaptionStyle) }.size.width * 2).toFloat()
            val lineOf = IntArray(n)
            val lines = CaptionLines.breakLines(widths, space, size.width - 2 * padX, lineOf)
            val first = CaptionLines.firstVisible(lines)
            // The roll-up: the newest line slides in from below over 150 ms while the old top line slides out.
            val newestStart = (0 until n).firstOrNull { lineOf[it] == lines - 1 }?.let { track.word(win.from + it).startMs } ?: pos
            val roll = if (lines > 2) CaptionLines.roll(pos, newestStart, still) else 1f
            val rowH = lineH + 2 * padY + gap
            val baseFirst = if (lines > 2 && roll < 1f) first - 1 else first
            clipRect {
            for (line in baseFirst until lines) {
                val slot = line - first                    // 0 = top, 1 = bottom; -1 = rolling out
                val y = size.height - (2 - slot) * rowH + (1f - roll) * rowH * (if (lines > 2) 1 else 0)
                val lineAlpha = win.alpha * (if (slot < 0) (1f - roll) else 1f)
                if (lineAlpha <= 0f) continue
                var lineW = 0f; var cnt = 0
                for (k in 0 until n) if (lineOf[k] == line && track.word(win.from + k).startMs <= pos) { lineW += widths[k] + if (cnt > 0) space else 0f; cnt++ }
                if (cnt == 0) continue
                val x0 = (size.width - lineW) / 2f
                drawRoundRect(CaptionBox, Offset(x0 - padX, y), Size(lineW + 2 * padX, lineH + 2 * padY), CornerRadius(4.dp.toPx()), alpha = lineAlpha)
                var x = x0; cnt = 0
                for (k in 0 until n) {
                    if (lineOf[k] != line) continue
                    val w = track.word(win.from + k)
                    if (w.startMs > pos) continue
                    if (cnt > 0) x += space
                    drawText(words[k]!!, topLeft = Offset(x, y + padY), alpha = lineAlpha * CaptionLines.pop(pos, w.startMs, still))
                    x += widths[k]; cnt++
                }
            }
            }
        }
    }
}

// ---------------------------------------------------------------- previews (LC-4)

private fun previewTrack(): CaptionTrack = CaptionTrack().apply {
    var t = 0L
    set("So you finally called. Sit down, we need to talk about your sleep, because it added years to us both.".split(' ').map { w ->
        val d = 120L + w.length * 45L; CaptionWord(w, t, t + d).also { t += d + 40 }
    })
}

@Composable private fun CaptionPreview(atMs: Long, still: Boolean = false) {
    val track = remember { previewTrack() }
    LiveCaptionView(track, { atMs }, still)
}

@Preview(name = "Captions: first word", widthDp = 360, showBackground = true, backgroundColor = 0xFF3A3630)
@Composable private fun PreviewFirst() = CaptionPreview(60)

@Preview(name = "Captions: two lines", widthDp = 360, showBackground = true, backgroundColor = 0xFF3A3630)
@Composable private fun PreviewTwoLines() = CaptionPreview(2600)

@Preview(name = "Captions: roll-up", widthDp = 360, showBackground = true, backgroundColor = 0xFF3A3630)
@Composable private fun PreviewRoll() = CaptionPreview(4300)

@Preview(name = "Captions: long word", widthDp = 200, showBackground = true, backgroundColor = 0xFF3A3630)
@Composable private fun PreviewLongWord() {
    val track = remember { CaptionTrack().apply { set(listOf(CaptionWord("Supercalifragilisticexpialidocious", 0, 900), CaptionWord("indeed.", 950, 1300))) } }
    LiveCaptionView(track, { 1200 }, false)
}

@Preview(name = "Captions: large font", widthDp = 360, fontScale = 1.6f, showBackground = true, backgroundColor = 0xFF3A3630)
@Composable private fun PreviewLarge() = CaptionPreview(2600)

@Preview(name = "Captions: reduced motion", widthDp = 360, showBackground = true, backgroundColor = 0xFF3A3630)
@Composable private fun PreviewStill() = CaptionPreview(2600, still = true)
