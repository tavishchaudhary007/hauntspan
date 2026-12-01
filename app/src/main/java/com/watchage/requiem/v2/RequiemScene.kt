package com.watchage.requiem.v2

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import com.watchage.core.night.NightAnalysis
import com.watchage.core.night.NightScoreMapper
import com.watchage.core.night.SleepStageKind
import com.watchage.requiem.RequiemConstants
import com.watchage.requiem.RequiemShape
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

/** What the end frame says (HRV2-5). [doctor] is null offline. */
data class EndInfo(val genre: String, val worst: String, val doctor: String?)

/** Everything the scene needs for one frame. The same scene is drawn on screen and into the exported video. */
data class SceneInput(
    val analysis: NightAnalysis,
    /** 0..1 through the 90 s piece. */
    val progress: Float,
    /** Seconds, for slow motion (record spin, moon glow). Ignored when [reduced]. */
    val timeSec: Float,
    val reduced: Boolean,
    val labelFont: Typeface? = null,
    val titleFont: Typeface? = null,
    val end: EndInfo? = null,
    /** "Hauntspan · music by Lyria (AI)" in the video export. */
    val tag: String? = null
)

object RequiemSceneModel {
    private val SKY_DEEP = Color(0xFF1B1646)
    private val SKY_LIGHT = Color(0xFF141A3A)
    private val SKY_REM = Color(0xFF3B1F6B)
    private val SKY_AWAKE = Color(0xFF2B3A33)

    fun sky(stage: SleepStageKind): Color = when (stage) {
        SleepStageKind.DEEP -> SKY_DEEP
        SleepStageKind.LIGHT -> SKY_LIGHT
        SleepStageKind.REM -> SKY_REM
        SleepStageKind.AWAKE -> SKY_AWAKE
    }

    /** The sleep stage at [progress] (0..1 of the night): real stages if present, else inferred from the heart rate. */
    fun stageAt(a: NightAnalysis, progress: Float): SleepStageKind {
        val t = a.night.startMs + (a.durationMs * progress.toDouble()).toLong()
        a.night.stages.firstOrNull { t >= it.startMs && t < it.endMs }?.let { return it.kind }
        val s = a.night.samples.minByOrNull { kotlin.math.abs(it.timeMs - t) } ?: return SleepStageKind.LIGHT
        return NightScoreMapper.inferStage(s.bpm, a.baselineBpm)
    }

    /** "3:12 am · 94 bpm" for each spike. */
    fun ghostLabels(a: NightAnalysis, zone: ZoneId = ZoneId.systemDefault()): List<String> {
        val f = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
        return a.spikes.map { f.format(Instant.ofEpochMilli(it.startMs).atZone(zone)).lowercase() + " \u00B7 " + it.peakBpm.toInt() + " bpm" }
    }

    /** The worst moment, for the end frame. */
    fun worst(a: NightAnalysis, zone: ZoneId = ZoneId.systemDefault()): String {
        val i = a.spikes.indices.maxByOrNull { a.spikes[it].peakBpm } ?: return "No spikes. A quiet night."
        return "Worst moment: " + ghostLabels(a, zone)[i]
    }
}

private const val WINDOW = 0.3f          // share of the night visible while scrolling
private const val GHOST_SPAN = 0.06f     // how long a ghost stays, as a share of the night

fun DrawScope.drawRequiemScene(s: SceneInput) {
    val w = size.width
    val h = size.height
    val a = s.analysis
    val stage = RequiemSceneModel.stageAt(a, s.progress)
    val sky = RequiemSceneModel.sky(stage)

    // sky and moon
    drawRect(Brush.verticalGradient(listOf(sky, Color(0xFF07060E)), startY = 0f, endY = h * 0.75f))
    val glow = if (s.reduced) 0.5f else 0.45f + 0.1f * sin(s.timeSec * 0.6f)
    drawCircle(Color(0xFFE8E4FF).copy(alpha = 0.10f * glow), radius = w * 0.2f, center = Offset(w * 0.8f, h * 0.12f))
    drawCircle(Color(0xFFF2EFFF), radius = w * 0.06f, center = Offset(w * 0.8f, h * 0.12f))

    val horizon = h * 0.62f
    val needleX = if (s.reduced) w * 0.5f else w * 0.4f
    // map a night fraction to x: scrolling window, or the whole night when reduced
    fun xOf(f: Float): Float = if (s.reduced) f * w else needleX + (f - s.progress) / WINDOW * w

    // graveyard: far stones scroll slower than the curve
    val stoneColor = Color(0xFF0C0A16)
    val par = if (s.reduced) 0f else s.progress * w * 0.8f
    for (i in 0 until 14) {
        val x = ((i * 0.083f * w * 1.3f - par) % (w * 1.2f) + w * 1.2f) % (w * 1.2f) - w * 0.1f
        val sh = h * (0.05f + 0.03f * ((i * 7) % 4))
        drawRoundRect(stoneColor, Offset(x, horizon - sh), Size(w * 0.045f, sh), CornerRadius(w * 0.02f))
        if (i % 3 == 0) { // a cross
            drawRect(stoneColor, Offset(x + w * 0.018f, horizon - sh - h * 0.03f), Size(w * 0.009f, h * 0.035f))
            drawRect(stoneColor, Offset(x + w * 0.006f, horizon - sh - h * 0.02f), Size(w * 0.033f, h * 0.008f))
        }
    }
    drawRect(Color(0xFF07060E), Offset(0f, horizon), Size(w, h - horizon))

    // the night's heart rate, a ghostly line; the past is bright, the future dim
    val pts = 200
    val curve = RequiemShape.curve(a, pts)
    val top = h * 0.30f
    val bottom = horizon - h * 0.04f
    val path = Path()
    val done = Path()
    var started = false
    var doneStarted = false
    for (k in 0 until pts) {
        val f = k / (pts - 1f)
        val x = xOf(f)
        if (x < -20f || x > w + 20f) continue
        val y = bottom - curve[k] * (bottom - top)
        if (!started) { path.moveTo(x, y); started = true } else path.lineTo(x, y)
        if (f <= s.progress) { if (!doneStarted) { done.moveTo(x, y); doneStarted = true } else done.lineTo(x, y) }
    }
    drawPath(path, Color(0xFF7CFFB2).copy(alpha = 0.25f), style = Stroke(width = 3f, cap = StrokeCap.Round))
    drawPath(done, Color(0xFF7CFFB2), style = Stroke(width = 5f, cap = StrokeCap.Round))

    // time ticks along the horizon: every hour of the night
    val zone = ZoneId.systemDefault()
    val hourFmt = DateTimeFormatter.ofPattern("h a", Locale.ENGLISH)
    val first = Instant.ofEpochMilli(a.night.startMs).atZone(zone).withMinute(0).withSecond(0).withNano(0).plusHours(1)
    var tick = first
    val label = paint(s.labelFont, h * 0.018f, Color(0xFF9AA0C8))
    while (tick.toInstant().toEpochMilli() < a.night.endMs) {
        val f = ((tick.toInstant().toEpochMilli() - a.night.startMs) / a.durationMs.toDouble()).toFloat()
        val x = xOf(f)
        if (x in 0f..w) {
            drawLine(Color(0xFF9AA0C8).copy(alpha = 0.6f), Offset(x, horizon), Offset(x, horizon + h * 0.012f), 2f)
            text(hourFmt.format(tick).lowercase(), x, horizon + h * 0.035f, label, centre = true)
        }
        tick = tick.plusHours(1)
    }

    // ghosts: one rises from a grave at each spike
    if (!s.reduced) {
        val labels = RequiemSceneModel.ghostLabels(a, zone)
        val marks = RequiemShape.markers(a)
        marks.forEachIndexed { i, m ->
            val t = (s.progress - m) / GHOST_SPAN
            if (t in 0f..1f) {
                val x = xOf(m)
                val rise = h * 0.14f * t
                val alpha = (1f - t).coerceIn(0f, 1f)
                drawGhost(x, horizon - h * 0.02f - rise, w * 0.05f, alpha)
                text(labels[i], x, horizon - h * 0.02f - rise - w * 0.07f, paint(s.labelFont, h * 0.02f, Color(0xFFE8E4FF).copy(alpha = alpha)), centre = true)
            }
        }
    }

    drawPhonograph(s, w, h, horizon)

    // progress bar (the only thing that moves when motion is reduced)
    val barY = h * 0.955f
    drawRoundRect(Color.White.copy(alpha = 0.15f), Offset(w * 0.1f, barY), Size(w * 0.8f, h * 0.006f), CornerRadius(8f))
    drawRoundRect(Color(0xFF7CFFB2), Offset(w * 0.1f, barY), Size(w * 0.8f * s.progress, h * 0.006f), CornerRadius(8f))
    drawCircle(Color(0xFF7CFFB2), h * 0.008f, Offset(w * 0.1f + w * 0.8f * s.progress, barY + h * 0.003f))

    s.tag?.let { text(it, w * 0.5f, h * 0.985f, paint(s.labelFont, h * 0.016f, Color(0xFFBFC3E8)), centre = true) }

    s.end?.let { drawEnd(s, it, w, h) }
}

private fun DrawScope.drawGhost(cx: Float, cy: Float, r: Float, alpha: Float) {
    val p = Path().apply {
        moveTo(cx - r, cy + r * 1.4f)
        lineTo(cx - r, cy)
        cubicTo(cx - r, cy - r * 1.5f, cx + r, cy - r * 1.5f, cx + r, cy)
        lineTo(cx + r, cy + r * 1.4f)
        lineTo(cx + r * 0.5f, cy + r * 1.1f); lineTo(cx, cy + r * 1.4f); lineTo(cx - r * 0.5f, cy + r * 1.1f)
        close()
    }
    drawPath(p, Color(0xFFEFF3FF).copy(alpha = 0.85f * alpha))
    drawCircle(Color(0xFF0C0A16).copy(alpha = alpha), r * 0.14f, Offset(cx - r * 0.4f, cy - r * 0.2f))
    drawCircle(Color(0xFF0C0A16).copy(alpha = alpha), r * 0.14f, Offset(cx + r * 0.4f, cy - r * 0.2f))
}

/** A haunted phonograph: a box, a spinning record, a horn and an arm whose needle rests on the record. */
private fun DrawScope.drawPhonograph(s: SceneInput, w: Float, h: Float, horizon: Float) {
    val cx = w * 0.5f
    val baseTop = h * 0.78f
    val wood = Color(0xFF2A1B14)
    drawRoundRect(wood, Offset(cx - w * 0.3f, baseTop), Size(w * 0.6f, h * 0.14f), CornerRadius(18f))
    drawRoundRect(Color(0xFF3A271C), Offset(cx - w * 0.3f, baseTop), Size(w * 0.6f, h * 0.012f), CornerRadius(8f))
    val rc = Offset(cx - w * 0.06f, baseTop - h * 0.005f)
    val rr = w * 0.16f
    // the record: a flattened disc that spins
    val spin = if (s.reduced) 0f else (s.timeSec * 120f) % 360f
    drawOval(Color(0xFF0B0B10), Offset(rc.x - rr, rc.y - rr * 0.22f), Size(rr * 2, rr * 0.44f))
    rotate(spin, rc) {
        // a groove highlight that sweeps round, so the spin shows even on a flat disc
        drawArc(Color.White.copy(alpha = 0.18f), -20f, 40f, false, Offset(rc.x - rr * 0.8f, rc.y - rr * 0.18f), Size(rr * 1.6f, rr * 0.36f), style = Stroke(3f))
    }
    drawOval(Color(0xFF7A2E1E), Offset(rc.x - rr * 0.3f, rc.y - rr * 0.07f), Size(rr * 0.6f, rr * 0.14f))
    // the horn
    val horn = Path().apply {
        moveTo(cx - w * 0.28f, baseTop)
        lineTo(cx - w * 0.43f, baseTop - h * 0.12f)
        lineTo(cx - w * 0.19f, baseTop - h * 0.11f)
        lineTo(cx - w * 0.18f, baseTop)
        close()
    }
    drawPath(horn, Color(0xFF8A6A2C))
    // the arm: its needle moves along the groove with progress
    val pivot = Offset(cx + w * 0.22f, baseTop - h * 0.02f)
    val needle = Offset(rc.x + rr * (0.75f - 0.5f * s.progress), rc.y)
    drawLine(Color(0xFFB9B4C8), pivot, needle, 6f, StrokeCap.Round)
    drawCircle(Color(0xFFE8E4FF), 7f, needle)
    drawCircle(Color(0xFF3A271C), 12f, pivot)
}

private fun DrawScope.drawEnd(s: SceneInput, e: EndInfo, w: Float, h: Float) {
    drawRect(Color(0xFF05040A).copy(alpha = 0.88f))
    text("Your night, scored", w * 0.5f, h * 0.34f, paint(s.titleFont, h * 0.05f, Color(0xFFFFB547)), centre = true)
    text(e.genre, w * 0.5f, h * 0.42f, paint(s.labelFont, h * 0.028f, Color(0xFFE8E4FF)), centre = true)
    text(e.worst, w * 0.5f, h * 0.49f, paint(s.labelFont, h * 0.024f, Color(0xFF7CFFB2)), centre = true)
    e.doctor?.let { text("\u201C$it\u201D", w * 0.5f, h * 0.58f, paint(s.labelFont, h * 0.022f, Color(0xFFBFC3E8)), centre = true, maxWidth = w * 0.8f) }
}

private fun paint(face: Typeface?, size: Float, color: Color) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    typeface = face ?: Typeface.DEFAULT
    textSize = size
    this.color = android.graphics.Color.argb((color.alpha * 255).toInt(), (color.red * 255).toInt(), (color.green * 255).toInt(), (color.blue * 255).toInt())
}

/** Draws text through the native canvas (works on screen and in the video exporter). Wraps at [maxWidth]. */
private fun DrawScope.text(t: String, x: Float, y: Float, p: Paint, centre: Boolean = false, maxWidth: Float = 0f) {
    p.textAlign = if (centre) Paint.Align.CENTER else Paint.Align.LEFT
    drawIntoCanvas { c ->
        if (maxWidth <= 0f) c.nativeCanvas.drawText(t, x, y, p)
        else {
            var line = ""; var yy = y
            for (word in t.split(' ')) {
                val next = if (line.isEmpty()) word else "$line $word"
                if (p.measureText(next) > maxWidth && line.isNotEmpty()) { c.nativeCanvas.drawText(line, x, yy, p); yy += p.textSize * 1.3f; line = word } else line = next
            }
            if (line.isNotEmpty()) c.nativeCanvas.drawText(line, x, yy, p)
        }
    }
}
