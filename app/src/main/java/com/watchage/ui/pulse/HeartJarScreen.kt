package com.watchage.ui.pulse

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.health.connect.client.PermissionController
import com.watchage.pulse.CameraReading
import com.watchage.pulse.Confidence
import com.watchage.pulse.HealthConnectWriter
import com.watchage.pulse.PulseCamera
import com.watchage.pulse.PulseComment
import com.watchage.pulse.PulseProblem
import com.watchage.pulse.PulseResult
import com.watchage.pulse.PulseState
import com.watchage.ui.theme.LabNotes
import com.watchage.ui.theme.Premium
import com.watchage.ui.theme.PremiumType
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

private const val RATIONALE = "The lab needs your camera to see blood move. Nothing is recorded or sent anywhere."
private const val INSTRUCTIONS = "Rest a fingertip over the back camera and flash. Keep still. Don't press hard."
private const val DISCLAIMER = "Not a medical device. For wellness only."
private const val WARM = "Your phone is warm. Let it cool a little before another reading."
private val TraceGreen = Color(0xFF7CFFB2)
private val Liquid = Color(0xFFB0121B)
private val LiquidTop = Color(0xFFE53935)
private val HeartFlesh = Color(0xFFD9363E)
private val HeartDark = Color(0xFF7A1018)
private val Thread = Color(0xFFF3E3C8)

/** The Heart in a Jar ritual screen (spec heart-in-a-jar HJ-2 to HJ-7). */
@Composable
fun HeartJarScreen(onBack: () -> Unit, viewModel: HeartJarViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val ui by viewModel.ui.collectAsState()
    val latest by viewModel.latest.collectAsState()
    val haptics by viewModel.hapticsOn.collectAsState()
    val confirmedFor by viewModel.confirmedFor.collectAsState()
    val traceVersion by viewModel.traceVersion.collectAsState()
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var denied by remember { mutableStateOf(false) }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> granted = ok; denied = !ok }

    // The camera lives as long as this screen; leaving it turns the torch off and releases it (HJ-3.7).
    val camera = remember(granted) {
        if (!granted) null else PulseCamera(context, owner, onFrame = { s, t -> viewModel.onFrame(s, t) }, onProblem = { viewModel.onProblem(it) })
    }
    DisposableEffect(camera) {
        camera?.bind()
        onDispose { viewModel.cancel(); camera?.release() }
    }
    // A beat: haptic tick (unless turned off).
    LaunchedEffect(ui.beats) { if (ui.beats > 0 && haptics) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }

    val hcAvailable = remember { HealthConnectWriter.available(context) }
    val askHc = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { got ->
        if (HealthConnectWriter.PERMISSION in got) ui.saved?.let { viewModel.saveToHealthConnect(it) }
    }

    HeartJarContent(
        ui = ui,
        latest = latest,
        hapticsOn = haptics,
        restingConfirmed = latest != null && confirmedFor == latest?.timeMs,
        granted = granted,
        denied = denied,
        still = rememberStill(),
        trace = viewModel.trace, traceCount = viewModel.traceCount, traceVersion = traceVersion,
        hcAvailable = hcAvailable,
        onBack = onBack,
        onAskCamera = { askCamera.launch(Manifest.permission.CAMERA) },
        onOpenSettings = {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        },
        onBegin = { camera?.let { viewModel.begin(it) } },
        onCancel = { viewModel.cancel() },
        onHaptics = { viewModel.setHaptics(it) },
        onConfirmResting = { r, yes -> viewModel.confirmResting(r, yes) },
        onSaveHc = { r ->
            scope.launch {
                if (HealthConnectWriter.hasPermission(context)) viewModel.saveToHealthConnect(r) else askHc.launch(setOf(HealthConnectWriter.PERMISSION))
            }
        }
    )
}

/** The stateless screen, so every state has a preview (HJ-8.4). */
@Composable
fun HeartJarContent(
    ui: JarUi,
    latest: CameraReading?,
    hapticsOn: Boolean,
    restingConfirmed: Boolean,
    granted: Boolean,
    denied: Boolean,
    still: Boolean,
    trace: FloatArray,
    traceCount: Int,
    traceVersion: Int,
    hcAvailable: Boolean,
    onBack: () -> Unit,
    onAskCamera: () -> Unit,
    onOpenSettings: () -> Unit,
    onBegin: () -> Unit,
    onCancel: () -> Unit,
    onHaptics: (Boolean) -> Unit,
    onConfirmResting: (CameraReading, Boolean) -> Unit,
    onSaveHc: (CameraReading) -> Unit
) {
    val st = ui.state
    Column(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF29182E), Color(0xFF0B0610))))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).background(Premium.Card, CircleShape).border(1.dp, Premium.CardEdge, CircleShape)
                    .clickable { onCancel(); onBack() }
                    .semantics { contentDescription = "Back" },
                contentAlignment = Alignment.Center
            ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = Premium.TextPrimary) }
            Spacer(Modifier.width(12.dp))
            Text("Heart in a Jar", style = PremiumType.Title, modifier = Modifier.semantics { heading() })
        }
        Text(INSTRUCTIONS, style = PremiumType.Caption.copy(color = Premium.TextPrimary, fontFamily = LabNotes), modifier = Modifier.fillMaxWidth())

        // The jar (no camera preview, HJ-2.3).
        val progress = (st as? PulseState.Measuring)?.progress ?: if (st is PulseState.Done) 1f else 0f
        Jar(progress, ui.beats, still, trace, traceCount, traceVersion, live = st is PulseState.Measuring, modifier = Modifier.fillMaxWidth().height(300.dp))
        if (still && st is PulseState.Measuring) {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = LiquidTop, trackColor = Premium.CardEdge)
        }

        when {
            !granted -> PermissionCard(denied, onAskCamera, onOpenSettings)
            st is PulseState.Idle -> {
                Button(onClick = onBegin, colors = ButtonDefaults.buttonColors(containerColor = Premium.Lamp, contentColor = Premium.Void)) { Text("Begin the ritual") }
            }
            st is PulseState.Waiting -> StatusLine(st.problem.message, Premium.Okay, spoken = st.problem.message)
            st is PulseState.Measuring -> {
                Text("${st.secondsLeft}", style = PremiumType.Hero.copy(fontSize = 56.sp), modifier = Modifier.clearAndSetSemantics { })
                // TalkBack hears it every 5 s, not every second.
                val spokenLeft = ((st.secondsLeft + 4) / 5) * 5
                StatusLine("Hold still. The heart is waking.", Premium.TextSecondary, spoken = "Measuring, $spokenLeft seconds left")
                OutlinedButton(onClick = onCancel) { Text("Cancel", color = Premium.TextSecondary) }
            }
            st is PulseState.Done -> ResultCard(st.result, ui.saved, restingConfirmed, hcAvailable, ui.hcSaved, onBegin, onBack, onConfirmResting, onSaveHc)
            st is PulseState.Failed -> FailedCard(st.problem, onBegin, onBack)
        }

        if (ui.warm) StatusLine(WARM, Premium.Bad, spoken = WARM)

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Haptic tick on each beat", style = PremiumType.Body)
            Switch(checked = hapticsOn, onCheckedChange = onHaptics, colors = SwitchDefaults.colors(checkedTrackColor = Premium.Lamp))
        }
        latest?.let { r ->
            val whenText = SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date(r.timeMs))
            Text("Last reading: ${r.bpm} bpm, ${r.confidence.label}, $whenText (estimated from camera)", style = PremiumType.Small, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun StatusLine(text: String, color: Color, spoken: String) {
    Text(
        text, style = PremiumType.Body.copy(color = color, fontFamily = LabNotes), textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite; contentDescription = spoken }
    )
}

@Composable
private fun PermissionCard(denied: Boolean, onAsk: () -> Unit, onSettings: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(Premium.Card, RoundedCornerShape(16.dp)).border(1.dp, Premium.CardEdge, RoundedCornerShape(16.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(RATIONALE, style = PremiumType.Body.copy(color = Premium.TextPrimary))
        if (denied) {
            Text("Camera access is off for Hauntspan.", style = PremiumType.Small)
            Button(onClick = onSettings, colors = ButtonDefaults.buttonColors(containerColor = Premium.Lamp, contentColor = Premium.Void)) { Text("Open settings") }
        } else {
            Button(onClick = onAsk, colors = ButtonDefaults.buttonColors(containerColor = Premium.Lamp, contentColor = Premium.Void)) { Text("Let the lab see") }
        }
    }
}

@Composable
private fun ResultCard(
    r: PulseResult, saved: CameraReading?, restingConfirmed: Boolean, hcAvailable: Boolean, hcSaved: Boolean,
    onAgain: () -> Unit, onDone: () -> Unit, onConfirmResting: (CameraReading, Boolean) -> Unit, onSaveHc: (CameraReading) -> Unit
) {
    val bpm = r.bpm ?: return
    val confColor = when (r.confidence) { Confidence.GOOD -> Premium.Good; Confidence.FAIR -> Premium.Okay; Confidence.POOR -> Premium.Bad }
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite; contentDescription = PulseComment.spoken(r) },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text("$bpm", style = PremiumType.Hero.copy(fontSize = 72.sp, color = Premium.TextPrimary))
            Spacer(Modifier.width(6.dp))
            Text("bpm", style = PremiumType.Body, modifier = Modifier.padding(bottom = 14.dp))
        }
        Text("${r.confidence.label} confidence", style = PremiumType.Body.copy(color = confColor, fontFamily = LabNotes))
        Text(PulseComment.forBpm(bpm), style = PremiumType.CardTitle, textAlign = TextAlign.Center)
        Text(DISCLAIMER, style = PremiumType.Small)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(onClick = onAgain, colors = ButtonDefaults.buttonColors(containerColor = Premium.Lamp, contentColor = Premium.Void)) { Text("Measure again") }
        OutlinedButton(onClick = onDone) { Text("Done", color = Premium.TextPrimary) }
    }
    if (saved != null) {
        // HJ-5.3: only with this confirmation can the reading stand in for a missing watch resting rate.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text("I sat still for 5 minutes", style = PremiumType.Body.copy(color = Premium.TextPrimary))
                Text("Then, if your watch has no resting heart rate for 7 days, this is used instead, marked \"estimated from camera\".", style = PremiumType.Small)
            }
            Switch(checked = restingConfirmed, onCheckedChange = { onConfirmResting(saved, it) }, colors = SwitchDefaults.colors(checkedTrackColor = Premium.Lamp))
        }
        if (hcAvailable) {
            OutlinedButton(onClick = { onSaveHc(saved) }, enabled = !hcSaved) {
                Text(if (hcSaved) "Saved to Health Connect" else "Save to Health Connect", color = Premium.TextPrimary)
            }
        }
    }
}

@Composable
private fun FailedCard(p: PulseProblem, onAgain: () -> Unit, onClose: () -> Unit) {
    StatusLine(p.message, Premium.Bad, spoken = p.message)
    if (p == PulseProblem.NO_FLASH) {
        Button(onClick = onClose, colors = ButtonDefaults.buttonColors(containerColor = Premium.Lamp, contentColor = Premium.Void)) { Text("Close") }
    } else {
        Button(onClick = onAgain, colors = ButtonDefaults.buttonColors(containerColor = Premium.Lamp, contentColor = Premium.Void)) { Text("Measure again") }
    }
}

// ---------------------------------------------------------------- The jar

/**
 * A glass jar holding a stitched heart. Red liquid rises with [progress]; the heart swells on each
 * beat ([beats] changes); the green trace runs along the bottom while [live]. Still: no wave, no
 * beat swell.
 */
@Composable
private fun Jar(progress: Float, beats: Int, still: Boolean, trace: FloatArray, traceCount: Int, traceVersion: Int, live: Boolean, modifier: Modifier) {
    val swell = remember { Animatable(0f) }
    LaunchedEffect(beats) {
        if (beats > 0 && !still) { swell.snapTo(1f); swell.animateTo(0f, tween(420)) }
    }
    var tMs by remember { mutableLongStateOf(0L) }
    if (!still) LaunchedEffect(Unit) { val start = withInfiniteAnimationFrameMillis { it }; while (true) withInfiniteAnimationFrameMillis { tMs = it - start } }
    val heart = remember { Path() }
    val wave = remember { Path() }
    val line = remember { Path() }
    val jar = remember { Path() }
    Canvas(modifier.semantics { contentDescription = "A heart in a glass jar, ${(progress * 100).toInt()} percent full" }) {
        traceVersion // read: redraw on each frame's trace
        val w = size.width; val h = size.height
        val jw = minOf(w * 0.62f, h * 0.7f); val left = (w - jw) / 2f; val right = left + jw
        val top = h * 0.12f; val bottom = h * 0.97f
        jar.reset()
        jar.addRoundRect(androidx.compose.ui.geometry.RoundRect(left, top, right, bottom, CornerRadius(jw * 0.18f)))
        // Liquid, clipped to the jar.
        clipPath(jar) {
            drawRect(Color(0x2255E0FF), Offset(left, top), Size(jw, bottom - top))
            if (progress > 0f) {
                val level = bottom - (bottom - top) * progress
                wave.reset(); wave.moveTo(left, bottom); wave.lineTo(left, level)
                val amp = if (still) 0f else 4.dp.toPx()
                var x = left
                while (x <= right) { wave.lineTo(x, level + amp * sin((x / jw) * 2f * PI.toFloat() * 1.5f + tMs / 400f)); x += 6f }
                wave.lineTo(right, bottom); wave.close()
                drawPath(wave, Brush.verticalGradient(listOf(LiquidTop.copy(alpha = 0.9f), Liquid), startY = level, endY = bottom))
            }
            // Heart, floating in the middle.
            val cx = w / 2f; val cy = top + (bottom - top) * 0.48f
            val s = 1f + 0.12f * swell.value
            scale(s, s, Offset(cx, cy)) { drawHeart(heart, cx, cy, jw * 0.30f) }
            // Ghostly pulse trace along the bottom.
            if (live && traceCount > 4) {
                var mn = Float.MAX_VALUE; var mx = -Float.MAX_VALUE
                for (i in 0 until traceCount) { mn = minOf(mn, trace[i]); mx = maxOf(mx, trace[i]) }
                val span = (mx - mn).coerceAtLeast(0.5f)
                val baseY = bottom - (bottom - top) * 0.10f; val band = (bottom - top) * 0.12f
                line.reset()
                for (i in 0 until traceCount) {
                    val x = left + jw * 0.06f + jw * 0.88f * i / (traceCount - 1)
                    val y = baseY - band * ((trace[i] - mn) / span - 0.5f)
                    if (i == 0) line.moveTo(x, y) else line.lineTo(x, y)
                }
                drawPath(line, TraceGreen.copy(alpha = 0.25f), style = Stroke(6.dp.toPx(), cap = StrokeCap.Round))
                drawPath(line, TraceGreen, style = Stroke(1.6f.dp.toPx(), cap = StrokeCap.Round))
            }
        }
        // Glass rim, shine and lid.
        drawPath(jar, Color(0xFFB4D6E0).copy(alpha = 0.7f), style = Stroke(2.dp.toPx()))
        drawLine(Color.White.copy(alpha = 0.25f), Offset(left + jw * 0.1f, top + (bottom - top) * 0.15f), Offset(left + jw * 0.1f, top + (bottom - top) * 0.6f), 3.dp.toPx(), StrokeCap.Round)
        drawRoundRect(Color(0xFF5B4A3A), Offset(left - jw * 0.04f, top - h * 0.07f), Size(jw * 1.08f, h * 0.07f), CornerRadius(6.dp.toPx()))
        var sx = left; while (sx < right) { drawLine(Thread, Offset(sx, top - h * 0.05f), Offset(sx + 6.dp.toPx(), top - h * 0.02f), 1.2f.dp.toPx()); sx += 12.dp.toPx() }
    }
}

/** A stitched heart centred on ([cx], [cy]), [r] across. */
private fun DrawScope.drawHeart(p: Path, cx: Float, cy: Float, r: Float) {
    p.reset()
    p.moveTo(cx, cy + r * 0.95f)
    p.cubicTo(cx - r * 1.35f, cy + r * 0.1f, cx - r * 1.05f, cy - r * 1.0f, cx, cy - r * 0.45f)
    p.cubicTo(cx + r * 1.05f, cy - r * 1.0f, cx + r * 1.35f, cy + r * 0.1f, cx, cy + r * 0.95f)
    p.close()
    drawPath(p, Brush.radialGradient(listOf(HeartFlesh, HeartDark), Offset(cx - r * 0.3f, cy - r * 0.3f), r * 1.4f))
    drawPath(p, HeartDark, style = Stroke(1.5f.dp.toPx()))
    // A stitched seam across the heart.
    val y = cy + r * 0.05f
    drawLine(Thread, Offset(cx - r * 0.8f, y), Offset(cx + r * 0.8f, y), 1.2f.dp.toPx())
    var x = cx - r * 0.7f
    while (x <= cx + r * 0.7f) { drawLine(Thread, Offset(x - r * 0.06f, y - r * 0.1f), Offset(x + r * 0.06f, y + r * 0.1f), 1.4f.dp.toPx(), StrokeCap.Round); x += r * 0.22f }
}

// ---------------------------------------------------------------- Previews (HJ-8.4)

@Composable
private fun PreviewWith(state: PulseState, granted: Boolean = true, denied: Boolean = false, saved: CameraReading? = null) {
    val trace = FloatArray(120) { sin(it / 120f * 2f * PI.toFloat() * 6f) + 0.3f * sin(it / 120f * 2f * PI.toFloat() * 12f) }
    HeartJarContent(
        ui = JarUi(state = state, saved = saved), latest = CameraReading(1_764_400_000_000L, 68, Confidence.GOOD),
        hapticsOn = true, restingConfirmed = false, granted = granted, denied = denied, still = true,
        trace = trace, traceCount = 120, traceVersion = 0, hcAvailable = true,
        onBack = {}, onAskCamera = {}, onOpenSettings = {}, onBegin = {}, onCancel = {}, onHaptics = {}, onConfirmResting = { _, _ -> }, onSaveHc = {}
    )
}

@Preview(name = "Idle jar", heightDp = 900) @Composable private fun PreviewIdle() = PreviewWith(PulseState.Idle)
@Preview(name = "Camera permission", heightDp = 900) @Composable private fun PreviewPermission() = PreviewWith(PulseState.Idle, granted = false)
@Preview(name = "Camera denied", heightDp = 900) @Composable private fun PreviewDenied() = PreviewWith(PulseState.Idle, granted = false, denied = true)
@Preview(name = "Measuring", heightDp = 900) @Composable private fun PreviewMeasuring() = PreviewWith(PulseState.Measuring(11_000, 14))
@Preview(name = "Result", heightDp = 1000) @Composable private fun PreviewResult() =
    PreviewWith(PulseState.Done(PulseResult(68, Confidence.GOOD, 68.2, 67.9)), saved = CameraReading(1_764_400_000_000L, 68, Confidence.GOOD))
@Preview(name = "Error: no finger", heightDp = 900) @Composable private fun PreviewNoFinger() = PreviewWith(PulseState.Waiting(PulseProblem.NO_FINGER))
@Preview(name = "Error: too much light", heightDp = 900) @Composable private fun PreviewTooBright() = PreviewWith(PulseState.Waiting(PulseProblem.TOO_BRIGHT))
@Preview(name = "Error: pressing too hard", heightDp = 900) @Composable private fun PreviewTooHard() = PreviewWith(PulseState.Waiting(PulseProblem.TOO_HARD))
@Preview(name = "Error: movement", heightDp = 900) @Composable private fun PreviewMotion() = PreviewWith(PulseState.Waiting(PulseProblem.MOTION))
@Preview(name = "Error: poor signal", heightDp = 900) @Composable private fun PreviewPoor() = PreviewWith(PulseState.Failed(PulseProblem.POOR_SIGNAL))
@Preview(name = "Error: no flash", heightDp = 900) @Composable private fun PreviewNoFlash() = PreviewWith(PulseState.Failed(PulseProblem.NO_FLASH))
