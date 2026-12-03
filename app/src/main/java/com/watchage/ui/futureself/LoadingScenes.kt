package com.watchage.ui.futureself

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchage.futureself.AgingMath
import com.watchage.futureself.Timeline
import com.watchage.futureself.TimelineLook
import com.watchage.ui.theme.LabNotes
import com.watchage.ui.theme.MonsterDisplay
import com.watchage.ui.theme.Premium
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** The lines The Reckoning works out, in order (FSV2-5.1). All from the engine. */
internal fun reckoningLines(real: Double?, equivalent: Double?, looks: Map<Timeline, TimelineLook>): List<String> {
    fun f(v: Double) = String.format(Locale.US, "%.1f", v)
    val out = ArrayList<String>()
    if (real != null) out += "Real age ${f(real)}"
    if (equivalent != null) out += "Equivalent age ${f(equivalent)}"
    if (real != null && equivalent != null) out += "Pace ${String.format(Locale.US, "%.2f", AgingMath.pace(equivalent, real))}"
    looks[Timeline.AS_IS]?.let { out += "At ${Math.round(it.age)}" }
    looks[Timeline.AS_IS]?.let { out += "Looks A: ${it.looksInt}" }
    looks[Timeline.FIXED]?.let { out += "Looks B: ${it.looksInt}" }
    return out
}

private const val LINE_MS = 1300L

/**
 * Stage 1 (FSV2-5.1): "The Reckoning". A skeleton at a desk writes the real numbers one by one with a
 * quill. Vector shapes only. Skip at any time; it calls [onDone] when the last line is written.
 */
@Composable
internal fun ReckoningScene(lines: List<String>, still: Boolean, onDone: () -> Unit) {
    var t by remember { mutableFloatStateOf(if (still) 1e6f else 0f) }
    val done by rememberUpdatedState(onDone)
    LaunchedEffect(still, lines) {
        if (still) return@LaunchedEffect
        val start = withFrameNanos { it }
        while (t < lines.size * LINE_MS + 900) withFrameNanos { t = (it - start) / 1e6f }
        done()
    }
    val measurer = rememberTextMeasurer()
    Box(Modifier.fillMaxSize().background(Color(0xFF0B0810))) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height
            drawDesk(w, h)
            val shown = if (still) lines.size else (t / LINE_MS).toInt().coerceAtMost(lines.size)
            val writing = if (still) 0f else ((t % LINE_MS) / LINE_MS).coerceIn(0f, 1f)
            drawSkeleton(w, h, if (still) 0f else t / 1000f, writing)
            // Parchment with the numbers.
            val px = w * 0.18f; val py = h * 0.56f
            drawRoundRect(Color(0xFFE9DDC0), topLeft = Offset(px, py), size = Size(w * 0.64f, h * 0.3f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(12f))
            lines.take(shown).forEachIndexed { i, line ->
                val alpha = if (i == shown - 1 && !still) writing.coerceIn(0.2f, 1f) else 1f
                drawText(measurer, line, Offset(px + w * 0.05f, py + h * 0.025f + i * h * 0.043f),
                    TextStyle(color = Color(0xFF2A1A10).copy(alpha = alpha), fontFamily = LabNotes, fontSize = 17.sp))
            }
        }
        Column(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("The Reckoning", color = Color.White, fontFamily = MonsterDisplay, fontSize = 30.sp)
            Text("Working out your two futures from your real numbers", color = Color.White.copy(alpha = 0.7f), fontFamily = LabNotes, fontSize = 13.sp)
        }
        OutlinedButton(onClick = onDone, modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(18.dp).heightIn(min = 48.dp)) {
            Text("Skip", color = Premium.TextPrimary)
        }
    }
}

private fun DrawScope.drawDesk(w: Float, h: Float) {
    // Desk top and legs.
    drawRect(Color(0xFF3B2617), topLeft = Offset(w * 0.08f, h * 0.53f), size = Size(w * 0.84f, h * 0.035f))
    drawRect(Color(0xFF2A1B10), topLeft = Offset(w * 0.12f, h * 0.565f), size = Size(w * 0.04f, h * 0.35f))
    drawRect(Color(0xFF2A1B10), topLeft = Offset(w * 0.84f, h * 0.565f), size = Size(w * 0.04f, h * 0.35f))
    // Candle on the desk.
    drawRect(Color(0xFFEDE3C8), topLeft = Offset(w * 0.8f, h * 0.47f), size = Size(w * 0.035f, h * 0.06f))
    drawCircle(Brush.radialGradient(listOf(Color(0x66FFB04A), Color.Transparent), center = Offset(w * 0.817f, h * 0.46f), radius = w * 0.25f), radius = w * 0.25f, center = Offset(w * 0.817f, h * 0.46f))
    drawOval(Color(0xFFFFC46B), topLeft = Offset(w * 0.808f, h * 0.44f), size = Size(w * 0.018f, h * 0.028f))
}

/** A simple skeleton: skull, jaw, ribs, spine and a writing arm with a quill. */
private fun DrawScope.drawSkeleton(w: Float, h: Float, ts: Float, writing: Float) {
    val bone = Color(0xFFE8E2D0)
    val cx = w * 0.42f; val headY = h * 0.3f + sin(ts * 1.2f) * h * 0.004f
    // Skull and jaw.
    drawCircle(bone, radius = w * 0.075f, center = Offset(cx, headY))
    drawCircle(Color(0xFF0B0810), radius = w * 0.018f, center = Offset(cx - w * 0.027f, headY - w * 0.005f))
    drawCircle(Color(0xFF0B0810), radius = w * 0.018f, center = Offset(cx + w * 0.027f, headY - w * 0.005f))
    drawRoundRect(bone, topLeft = Offset(cx - w * 0.04f, headY + w * 0.05f + sin(ts * 5f) * 2f), size = Size(w * 0.08f, w * 0.03f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f))
    // Spine and ribs.
    drawLine(bone, Offset(cx, headY + w * 0.09f), Offset(cx, h * 0.52f), strokeWidth = 6f)
    for (i in 0 until 4) {
        val y = headY + w * 0.14f + i * h * 0.025f
        drawArc(bone, 200f, 140f, false, topLeft = Offset(cx - w * 0.07f, y), size = Size(w * 0.14f, h * 0.03f), style = Stroke(4f))
    }
    // Writing arm: shoulder -> elbow -> hand, the hand moving across the parchment.
    val shoulder = Offset(cx + w * 0.06f, headY + w * 0.13f)
    val hand = Offset(w * (0.35f + 0.25f * writing), h * 0.6f + sin(writing * 18f) * h * 0.004f)
    val elbow = Offset((shoulder.x + hand.x) / 2 + w * 0.05f, (shoulder.y + hand.y) / 2 + h * 0.03f)
    drawLine(bone, shoulder, elbow, strokeWidth = 5f, cap = StrokeCap.Round)
    drawLine(bone, elbow, hand, strokeWidth = 5f, cap = StrokeCap.Round)
    // Quill.
    val quill = Path().apply {
        moveTo(hand.x, hand.y); lineTo(hand.x + w * 0.05f, hand.y - h * 0.07f); lineTo(hand.x + w * 0.065f, hand.y - h * 0.065f); close()
    }
    drawPath(quill, Color(0xFFBFC7D6))
}

/** Space under the progress line for the "Continue in background" button (48 dp button + 20 dp gap). */
private val SLOT_RESERVE = 68.dp

/**
 * Stage 2 (FSV2-5.2): a calm loop (candle with drifting embers, slow fog, a soft hum at about six
 * breaths a minute) with honest progress lines from the lab. Still: a static frame with the text.
 */
@Composable
internal fun CalmLoop(line: String, progress: Float?, still: Boolean, bottomSlot: (@Composable BoxScope.() -> Unit)? = null) {
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(still) { if (!still) { val s = withFrameNanos { it }; while (true) withFrameNanos { t = (it - s) / 1e9f } } }
    if (!still && !LocalInspectionMode.current) Hum()
    val embers = remember { List(26) { Triple(Random(it).nextFloat(), Random(it + 50).nextFloat(), Random(it + 99).nextFloat()) } }
    Box(Modifier.fillMaxSize().background(Color(0xFF07050A))) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height
            val breath = 0.5f + 0.5f * sin(2 * PI.toFloat() * t / 10f)      // 6 breaths a minute
            // Slow fog bands.
            for (k in 0 until 3) {
                val y = h * (0.62f + 0.08f * k) + sin(t * 0.07f + k) * h * 0.01f
                drawOval(Color(0xFF8A8FA0).copy(alpha = 0.06f), topLeft = Offset(-w * 0.2f + sin(t * 0.05f + k * 2) * w * 0.1f, y), size = Size(w * 1.4f, h * 0.08f))
            }
            // Candle.
            val cx = w / 2; val top = h * 0.5f
            drawCircle(Brush.radialGradient(listOf(Color(0xFFFFA54A).copy(alpha = 0.18f + 0.08f * breath), Color.Transparent), center = Offset(cx, top), radius = w * 0.55f),
                radius = w * 0.55f, center = Offset(cx, top))
            drawRect(Color(0xFFEDE3C8), topLeft = Offset(cx - w * 0.04f, top), size = Size(w * 0.08f, h * 0.18f))
            val sway = sin(t * 3.1f) * w * 0.004f
            drawOval(Color(0xFFFFC46B), topLeft = Offset(cx - w * 0.018f + sway, top - h * 0.045f), size = Size(w * 0.036f, h * 0.045f))
            drawOval(Color(0xFFFFF1C2), topLeft = Offset(cx - w * 0.008f + sway, top - h * 0.03f), size = Size(w * 0.016f, h * 0.025f))
            // Embers drifting up.
            embers.forEach { (x0, phase, speed) ->
                val life = ((t * (0.05f + 0.06f * speed) + phase) % 1f)
                val x = cx + (x0 - 0.5f) * w * 0.25f + sin((t + phase * 9) * 0.8f) * w * 0.02f
                val y = top - life * h * 0.45f
                drawCircle(Color(0xFFFF9A3C).copy(alpha = (1f - life) * 0.8f), radius = 2.5f + 2f * (1 - life), center = Offset(x, y))
            }
        }
        // BP-1: with a bottom slot (the "Continue in background" button) its space is reserved from the first frame, so nothing
        // moves when it is there; the candle, its animation and the progress bar itself are unchanged.
        val reserve = if (bottomSlot != null) SLOT_RESERVE else 0.dp
        Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(28.dp).padding(bottom = reserve).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(line, color = Color.White, fontFamily = LabNotes, fontSize = 18.sp)
            if (progress != null) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = Premium.Lamp, trackColor = Color(0xFF1E1E1F))
        }
        if (bottomSlot != null) Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(horizontal = 28.dp).padding(bottom = 20.dp).fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) { bottomSlot() }
    }
}

/** A soft low hum that swells at about six breaths a minute. Stops when the screen leaves. */
@Composable
private fun Hum() {
    DisposableEffect(Unit) {
        val on = java.util.concurrent.atomic.AtomicBoolean(true)
        val rate = 22050
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(rate).build()
        }.getOrNull()
        val thread = Thread {
            val t = track ?: return@Thread
            t.play()
            val buf = ShortArray(1024); var n = 0L
            while (on.get()) {
                for (i in buf.indices) {
                    val s = (n + i).toDouble() / rate
                    val swell = 0.35 + 0.65 * (0.5 + 0.5 * sin(2 * PI * s / 10.0))
                    buf[i] = (1400 * swell * (sin(2 * PI * 110 * s) + 0.4 * sin(2 * PI * 165 * s)) ).toInt().toShort()
                }
                n += buf.size
                t.write(buf, 0, buf.size)
            }
        }.apply { isDaemon = true; start() }
        onDispose { on.set(false); runCatching { thread.join(300) }; runCatching { track?.stop(); track?.release() } }
    }
}
