package com.watchage.ui.futureself

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview as CameraPreview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.alpha
import com.watchage.futureself.AgingConstants
import com.watchage.futureself.gl.PackedVideoRenderer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.watchage.futureself.LivePrompts
import com.watchage.futureself.Timeline
import com.watchage.futureself.lab.LabConstants
import com.watchage.futureself.lab.LabPlayer
import com.watchage.ui.theme.LabNotes
import com.watchage.ui.theme.Premium
import com.watchage.ui.theme.PremiumType
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.sin

private val Night = Color(0xFF0E0A12)
private val Panel = Color(0xFF1E1E1F)
private val Ring = Color(0xFF3A3A3C)
private val Muted = Color(0xFFB4BEC8)

// ---------------------------------------------------------------- setup (FR-C.1)

/** One-time setup for the realistic call: consent line, voice script, 10 s video, photo, upload. */
@Composable
fun LabSetupFlow(ui: LabUi, c: LabController, still: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    var mic by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { mic = it }
    when (ui.step) {
        LabStep.INTRO, LabStep.CONSENT_LINE -> RecordStep(
            title = "Your voice, your consent",
            body = "Type your name, then read this line aloud. It is kept with your lab session as the record that you agreed.",
            lines = listOf(LabConstants.consentLine(ui.name)), ui = ui, nameField = true, onName = c::setName,
            minSeconds = 3, onStart = { if (mic) c.startRecording(true) else askMic.launch(Manifest.permission.RECORD_AUDIO) },
            onStop = { c.stopRecording(true) }, onBack = onBack
        )
        LabStep.SCRIPT -> ScriptVideoStep(ui, c, onBack)
        LabStep.VIDEO -> VideoStep(ui, c, onBack)
        LabStep.PHOTO -> CaptureScreen(onCaptured = { c.photoDone(it) }, onBack = onBack)
        LabStep.UPLOAD, LabStep.BREWING -> BrewingContent(ui, still)
        LabStep.DONE -> Done(ui, onBack)
        LabStep.FAILED -> Centre(ui.message ?: "The brew failed.", onBack, action = "Try again" to { c.upload() })
    }
}

@Composable
private fun RecordStep(title: String, body: String, lines: List<String>, ui: LabUi, nameField: Boolean, onName: (String) -> Unit,
                       minSeconds: Int, onStart: () -> Unit, onStop: () -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = PremiumType.Title)
        Text(body, color = Muted, fontSize = 14.sp, lineHeight = 20.sp)
        if (nameField) {
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).border(1.dp, Ring, RoundedCornerShape(14.dp)).padding(14.dp)) {
                if (ui.name.isEmpty()) Text("Your name", color = Muted)
                BasicTextField(ui.name, onName, singleLine = true, textStyle = TextStyle(color = Premium.TextPrimary, fontSize = 16.sp), cursorBrush = SolidColor(Premium.Lamp),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Your name" })
            }
        }
        Column(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel).verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            lines.forEach { Text(it, color = Premium.TextPrimary, fontFamily = LabNotes, fontSize = 18.sp, lineHeight = 27.sp) }
        }
        LinearProgressIndicator(progress = { ui.level }, modifier = Modifier.fillMaxWidth(), color = Premium.Good, trackColor = Panel)
        Text(String.format(Locale.US, "%.0f s", ui.seconds) + if (ui.recording && ui.seconds < minSeconds) "  (at least $minSeconds s)" else "", color = Muted, fontSize = 13.sp)
        ui.message?.let { Text(it, color = Premium.Okay, fontFamily = LabNotes, fontSize = 15.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!ui.recording) Button(onClick = onStart, enabled = !nameField || ui.name.isNotBlank(), colors = lamp(), modifier = Modifier.heightIn(min = 48.dp)) { Text("Start reading") }
            else Button(onClick = onStop, colors = lamp(), modifier = Modifier.heightIn(min = 48.dp)) { Text("Done") }
            OutlinedButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) { Text("Not now", color = Premium.TextPrimary) }
        }
    }
}

/** The 10 s selfie video with timed prompts (nod, look left and right, smile, talk). */
@Composable
private fun VideoStep(ui: LabUi, c: LabController, onBack: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var recording by remember { mutableStateOf<Recording?>(null) }
    var second by remember { mutableIntStateOf(-1) }
    val capture = remember { VideoCapture.withOutput(Recorder.Builder().setQualitySelector(QualitySelector.from(Quality.HD)).build()) }
    LaunchedEffect(recording) {
        if (recording == null) return@LaunchedEffect
        for (s in 0 until LabConstants.DRIVING_VIDEO_S) { second = s; delay(1000) }
        recording?.stop(); recording = null; second = -1
    }
    DisposableEffect(Unit) { onDispose { recording?.stop(); runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() } } }
    val prompt = LabConstants.VIDEO_PROMPTS.lastOrNull { second >= it.first }?.second
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Ten seconds of you", style = PremiumType.Title)
        Text("The lab copies how your head moves from this clip. Follow the prompts.", color = Muted, fontSize = 14.sp)
        Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(24.dp)).border(2.dp, if (recording != null) Premium.Good else Ring, RoundedCornerShape(24.dp))) {
            if (LocalInspectionMode.current) FacePlaceholder(Modifier.fillMaxSize(), "front camera")
            else AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx ->
                val pv = PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
                val f = ProcessCameraProvider.getInstance(ctx)
                f.addListener({
                    val provider = f.get()
                    val preview = CameraPreview.Builder().build().also { it.setSurfaceProvider(pv.surfaceProvider) }
                    provider.unbindAll()
                    provider.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, preview, capture)
                }, ContextCompat.getMainExecutor(ctx))
                pv
            })
            if (prompt != null) Text(prompt, color = Color.White, fontFamily = LabNotes, fontSize = 22.sp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(18.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xAA000000)).padding(horizontal = 16.dp, vertical = 8.dp))
        }
        ui.message?.let { Text(it, color = Premium.Okay, fontFamily = LabNotes, fontSize = 15.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = {
                c.videoFile.delete()
                recording = capture.output.prepareRecording(context, FileOutputOptions.Builder(c.videoFile).build())
                    .start(ContextCompat.getMainExecutor(context)) { e -> if (e is VideoRecordEvent.Finalize) c.videoDone(!e.hasError()) }
            }, enabled = recording == null, colors = lamp(), modifier = Modifier.heightIn(min = 48.dp)) { Text(if (recording == null) "Record 10 seconds" else "Recording\u2026") }
            OutlinedButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) { Text("Not now", color = Premium.TextPrimary) }
        }
    }
}

/**
 * v2 (FSV2-4): read the script to the front camera for 30 to 60 s. The clip's sound teaches the lab
 * your voice, and its natural head movement drives future you (no more fixed nod-left-right-smile).
 */
@Composable
private fun ScriptVideoStep(ui: LabUi, c: LabController, onBack: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var recording by remember { mutableStateOf<Recording?>(null) }
    var seconds by remember { mutableIntStateOf(0) }
    val capture = remember { VideoCapture.withOutput(Recorder.Builder().setQualitySelector(QualitySelector.from(Quality.HD)).build()) }
    LaunchedEffect(recording) {
        if (recording == null) return@LaunchedEffect
        seconds = 0
        while (recording != null && seconds < LabConstants.VOICE_SAMPLE_MAX_S) { delay(1000); seconds++ }
        recording?.stop(); recording = null
    }
    DisposableEffect(Unit) { onDispose { recording?.stop(); runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() } } }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Read to the lab", style = PremiumType.Title)
        Text("Look at the camera and read slowly, for 30 to 60 seconds. Move naturally. The lab learns your voice and how you move from this.",
            color = Muted, fontSize = 14.sp, lineHeight = 20.sp)
        Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(24.dp)).border(2.dp, if (recording != null) Premium.Good else Ring, RoundedCornerShape(24.dp))) {
            if (LocalInspectionMode.current) FacePlaceholder(Modifier.fillMaxSize(), "front camera")
            else AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx ->
                val pv = PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
                val f = ProcessCameraProvider.getInstance(ctx)
                f.addListener({
                    val provider = f.get()
                    val preview = CameraPreview.Builder().build().also { it.setSurfaceProvider(pv.surfaceProvider) }
                    provider.unbindAll()
                    provider.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, preview, capture)
                }, ContextCompat.getMainExecutor(ctx))
                pv
            })
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = 220.dp).background(Color(0xB0000000))
                .verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LabConstants.voiceScript(ui.name).forEach { Text(it, color = Color.White, fontFamily = LabNotes, fontSize = 17.sp, lineHeight = 25.sp) }
            }
        }
        Text("$seconds s" + if (recording != null && seconds < LabConstants.VOICE_SAMPLE_MIN_S) "  (at least ${LabConstants.VOICE_SAMPLE_MIN_S} s)" else "", color = Muted, fontSize = 13.sp)
        ui.message?.let { Text(it, color = Premium.Okay, fontFamily = LabNotes, fontSize = 15.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (recording == null) Button(onClick = {
                c.videoFile.delete()
                val started = System.currentTimeMillis()
                @Suppress("MissingPermission")
                val rec = capture.output.prepareRecording(context, FileOutputOptions.Builder(c.videoFile).build()).withAudioEnabled()
                recording = rec.start(ContextCompat.getMainExecutor(context)) { e ->
                    if (e is VideoRecordEvent.Finalize) c.scriptDone(!e.hasError(), (System.currentTimeMillis() - started) / 1000.0)
                }
            }, colors = lamp(), modifier = Modifier.heightIn(min = 48.dp)) { Text("Start reading") }
            else Button(onClick = { recording?.stop(); recording = null }, colors = lamp(), modifier = Modifier.heightIn(min = 48.dp)) { Text("Done") }
            OutlinedButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) { Text("Not now", color = Premium.TextPrimary) }
        }
    }
}

/** Stage 2 of loading (FSV2-5.2): the calm loop with the lab's honest progress line. */
@Composable
fun BrewingContent(ui: LabUi, still: Boolean) {
    val line = when {
        ui.step == LabStep.UPLOAD -> "Sending your photo, video and voice to the lab\u2026"
        ui.statusLine.isNotBlank() -> ui.statusLine
        else -> stageText(ui.stage)
    }
    CalmLoop(line, ui.progress.toFloat(), still)
}

private fun stageText(stage: String): String = when {
    stage.startsWith("voice") -> "Learning your voice"
    stage.startsWith("aging") -> "Aging your face (${stage.substringAfter('_').replace('_', ' ')})"
    stage.startsWith("motion") -> "Teaching it to move like you"
    stage.startsWith("idle") -> "Seating you in the study"
    stage.startsWith("fillers") -> "Rehearsing a few sighs"
    stage == "ready" -> "Ready"
    else -> "Waiting for the lab"
}

@Composable
private fun Done(ui: LabUi, onBack: () -> Unit) =
    Centre("Future you is ready." + if (ui.prerendering) " The lab is still rehearsing the suggested questions in the background." else "", onBack)

// ---------------------------------------------------------------- the realistic call (FSV2-2, FSV2-3, FSV2-6)

/** One packed-alpha video layer: the person only, unpacked in a shader over the app's backdrop. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun PackedVideo(player: LabPlayer, modifier: Modifier) {
    if (LocalInspectionMode.current) { FacePlaceholder(modifier, "lab video"); return }
    val renderer = remember(player) { PackedVideoRenderer { surface -> runCatching { player.player.setVideoSurface(surface) } } }
    DisposableEffect(player) { onDispose { runCatching { player.player.clearVideoSurface() }; renderer.release() } }
    GlLayer(renderer, modifier)
}

/**
 * The lab call: backdrop and grade, pumpkin, both futures' players (the speaking one on top, a 400 ms
 * crossfade on a switch), the vignette, then the call controls. A candlelight turn shows the
 * on-device face instead.
 */
@Composable
fun LabCallContent(
    ui: LabUi,
    fui: FutureUi,
    playerA: LabPlayer?,
    playerB: LabPlayer?,
    candlelightFace: @Composable () -> Unit,
    selfView: @Composable () -> Unit,
    actions: CallActions,
    still: Boolean,
    inPip: Boolean = false,
    person: com.watchage.futureself.Box? = null
) {
    val since = rememberSwitchClock(fui.switchedAt, still)
    val aOn by animateFloatAsState(if (ui.timeline == Timeline.AS_IS) 1f else 0f, tween(if (still) 0 else AgingConstants.CROSSFADE_MS.toInt()), label = "a")
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().background(Night)) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val wPx = with(density) { maxWidth.toPx() }; val hPx = with(density) { maxHeight.toPx() }
        // The picture covers the screen (9:16), so map its matte box through the same cover scale.
        val screenPerson = person?.let { p ->
            val pic = PackedVideoRenderer.PICTURE_ASPECT
            val view = wPx / hPx
            val pw = if (view > pic) wPx else hPx * pic
            val ph = if (view > pic) wPx / pic else hPx
            val ox = (wPx - pw) / 2; val oy = (hPx - ph) / 2
            com.watchage.futureself.Box(ox + p.left * pw, oy + p.top * ph, ox + p.right * pw, oy + p.bottom * ph)
        }
        CallBackdrop(decliningBlend(fui.looks, fui.timeline, fui.previous, since), still)
        CallPumpkin(fui.looks, fui.timeline, fui.previous, fui.switchedAt, still, screenPerson)
        if (ui.candlelight || (playerA == null && playerB == null)) candlelightFace()
        else {
            playerA?.let { PackedVideo(it, Modifier.fillMaxSize().alpha(aOn)) }
            playerB?.let { PackedVideo(it, Modifier.fillMaxSize().alpha(1f - aOn)) }
        }
        CandleVignette(still)
        if (inPip) return@BoxWithConstraints
        val look = fui.looks[ui.timeline]
        CallOverlay(
            name = "You \u00B7 ${look?.age?.let { Math.round(it) } ?: 70}", look = look, looks = fui.looks, timeline = ui.timeline, available = ui.available,
            timerLabel = when (ui.callState) {
                com.watchage.futureself.LiveState.CONNECTING -> "Dialling the future\u2026"
                com.watchage.futureself.LiveState.ENDED -> "Call ended"
                else -> callClock(ui.elapsedMs)
            },
            captions = ui.captions, captionsOn = ui.captionsOn, notice = ui.notice, noticeRetry = null, smallNote = null,
            disclaimer = LabConstants.LIKENESS, barUi = fui, cameraOn = ui.cameraOn, selfView = selfView, actions = actions
        )
    }
}

// ---------------------------------------------------------------- previews (FR-D, FSV2-10)

private val previewLooks = mapOf(
    Timeline.AS_IS to com.watchage.futureself.TimelineLook(Timeline.AS_IS, 70.0, 77.0, 0.75, "Nothing changes", declining = true),
    Timeline.FIXED to com.watchage.futureself.TimelineLook(Timeline.FIXED, 70.0, 71.0, 0.6, "Fix sleep duration", "sleep duration", "+0.5 h sleep duration", false, 2.1)
)

@Preview(name = "Lab: consent line", widthDp = 380, heightDp = 760)
@Composable private fun PreviewConsentLine() = Box(Modifier.background(Night)) {
    RecordStep("Your voice, your consent", "Type your name, then read this line aloud.", listOf(LabConstants.consentLine("Raj")), LabUi(name = "Raj"), true, {}, 3, {}, {}, {})
}

@Preview(name = "Lab: brewing (calm loop)", widthDp = 380, heightDp = 760)
@Composable private fun PreviewBrewing() = BrewingContent(LabUi(step = LabStep.BREWING, progress = 0.42, stage = "motion_fixed", statusLine = "Waking them up\u2026"), still = true)

@Preview(name = "Lab: call", widthDp = 380, heightDp = 800)
@Composable private fun PreviewLabCall() = LabCallContent(
    LabUi(calling = true, callState = com.watchage.futureself.LiveState.LIVE, elapsedMs = 61_000,
        captions = listOf(Caption(true, "What did I do wrong?"), Caption(false, "Mostly sleep. It added 1.4 years to us."))),
    FutureUi(looks = previewLooks), null, null, { FacePlaceholder(Modifier.fillMaxSize(), "lab video") }, { FacePlaceholder(Modifier.fillMaxSize(), "you") }, CallActions(), still = true
)

@Preview(name = "Lab: one future only", widthDp = 380, heightDp = 800)
@Composable private fun PreviewLabOne() = LabCallContent(
    LabUi(calling = true, callState = com.watchage.futureself.LiveState.LIVE, available = listOf(Timeline.FIXED), timeline = Timeline.FIXED),
    FutureUi(looks = previewLooks, timeline = Timeline.FIXED), null, null, { FacePlaceholder(Modifier.fillMaxSize(), "lab video") }, { FacePlaceholder(Modifier.fillMaxSize(), "you") }, CallActions(), still = true
)
