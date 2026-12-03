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
import com.watchage.futureself.BoxBlur
import com.watchage.futureself.CameraLook
import com.watchage.futureself.ColorTransfer
import com.watchage.futureself.Handheld
import com.watchage.futureself.Lab
import com.watchage.futureself.LabStats
import com.watchage.futureself.LightWrap
import com.watchage.futureself.gl.PackedVideoRenderer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.offset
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.translate
import com.watchage.futureself.EdgeCleanup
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
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.sin

private val Night = Color(0xFF0E0A12)
private val Panel = Color(0xFF1E1E1F)
private val Ring = Color(0xFF3A3A3C)
private val Muted = Color(0xFFB4BEC8)

// ---------------------------------------------------------------- setup (FR-C.1)

/** One-time setup for the realistic call: consent line, voice script, 10 s video, photo, upload. */
@Composable
fun LabSetupFlow(ui: LabUi, c: LabController, still: Boolean, onBack: () -> Unit, onLeave: () -> Unit = onBack) {
    val context = LocalContext.current
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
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
        LabStep.UPLOAD, LabStep.BREWING -> BrewingContent(ui, still, onBackground = {
            // BP-13: the notification needs the permission on Android 13+; the job runs either way.
            if (android.os.Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
            c.continueInBackground(); onLeave()
        })
        LabStep.DONE -> Done(ui, onBack)
        LabStep.FAILED -> Centre(ui.message ?: "The brew failed.", onBack, action = "Try again" to { c.upload() })
        // BP-8: a lost session is never rebuilt on its own; only "Try again" starts a new build.
        LabStep.EXPIRED -> Centre("Your future self faded before the ritual ended. Summon again?", null, action = "Try again" to { c.summonAgain() },
            second = "Not now" to { c.notNow(); onBack() })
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
fun BrewingContent(ui: LabUi, still: Boolean, onBackground: (() -> Unit)? = null) {
    val line = when {
        ui.step == LabStep.UPLOAD -> "Sending your photo, video and voice to the lab\u2026"
        ui.statusLine.isNotBlank() -> ui.statusLine
        else -> stageText(ui.stage)
    }
    // BP-1: the outlined "Continue in background" button under the progress line (placement A, agreed with the user).
    CalmLoop(line, ui.progress.toFloat(), still, bottomSlot = onBackground?.let { go -> {
        OutlinedButton(onClick = go, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), border = BorderStroke(1.dp, Premium.Lamp.copy(alpha = 0.6f))) {
            Text("Continue in background", color = Premium.TextPrimary)
        }
    } })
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

/** Previews: the fitted picture's rect, so the three screen ratios show where the person lands (RC-5). */
@Composable
private fun PersonPlaceholder(rect: FloatArray) {
    val d = androidx.compose.ui.platform.LocalDensity.current
    with(d) {
        FacePlaceholder(Modifier.offset { androidx.compose.ui.unit.IntOffset(rect[0].toInt(), rect[1].toInt()) }
            .size(rect[2].toDp(), rect[3].toDp()), "lab video")
    }
}

/** One packed-alpha video layer: the person only, unpacked in a shader over the app's backdrop. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun PackedVideo(player: LabPlayer, rect: FloatArray, scale: Float, look: RealLook?, modifier: Modifier) {
    if (LocalInspectionMode.current) { PersonPlaceholder(rect); return }
    val renderer = remember(player) { PackedVideoRenderer { surface -> runCatching { player.player.setVideoSurface(surface) } } }
    renderer.rect = rect
    // RR-3: the Lab colour transfer and the blurred backdrop for the light wrap (both null until the stats are ready).
    renderer.grade = look?.grade
    renderer.blur = look?.blur
    // Bilinear always; a light sharpen only when the picture is drawn above 1.0x (RC-2 user update).
    renderer.sharpen = if (scale > 1.01f) com.watchage.futureself.CallFraming.UPSCALE_SHARPEN else 0f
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
    person: com.watchage.futureself.Box? = null,
    captionTrack: com.watchage.futureself.CaptionTrack? = null,
    captionClock: () -> Long = { 0L },
    realAge: Double? = null,
    equivalentAge: Double? = null,
    volumeZero: () -> Boolean = { false },
    sourceHeight: Float = 1280f,
    personStats: com.watchage.futureself.LabStats? = RealCallStats.person,
    onTestLab: suspend () -> List<String> = { emptyList() },
    onCloseDebug: () -> Unit = {}
) {
    val since = rememberSwitchClock(fui.switchedAt, still)
    // RR-3.5, 3.6: handheld drift and grain frames; static under reduced motion or battery saver.
    val saver = rememberPowerSave()
    val clock = rememberLookClock(still || saver)
    val inspection = LocalInspectionMode.current
    val soft = remember { if (android.os.Build.VERSION.SDK_INT >= 31 && !inspection) androidx.compose.ui.graphics.BlurEffect(CameraLook.SOFT_PX, CameraLook.SOFT_PX, androidx.compose.ui.graphics.TileMode.Clamp) else null }
    var look by remember { mutableStateOf<RealLook?>(null) }
    val aOn by animateFloatAsState(if (ui.timeline == Timeline.AS_IS) 1f else 0f, tween(if (still) 0 else AgingConstants.CROSSFADE_MS.toInt()), label = "a")
    // RC-1.6: check the media volume once a second while the call is on screen.
    var quiet by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { while (true) { quiet = volumeZero(); kotlinx.coroutines.delay(1000) } }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().background(Night)) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val wPx = with(density) { maxWidth.toPx() }; val hPx = with(density) { maxHeight.toPx() }
        // RC-2: the person fitted above the controls' reserved height (a fixed 168 dp over the navigation bar, so the
        // layout never waits for a measurement), never cropped, never above 1.0x.
        // Picture in picture: the window is tiny and shows no controls, bars or status line. Reserving 168 dp there pushed the
        // call area above the window's top, so the person was drawn off screen (user report 4 Dec). In PiP the whole window is
        // the call area.
        val nav = if (inPip) 0f else androidx.compose.foundation.layout.WindowInsets.navigationBars.getBottom(density).toFloat()
        val controlsTop = if (inPip) hPx else hPx - nav - with(density) { CONTROLS_DP.dp.toPx() }
        val fit = remember(person, wPx, hPx, controlsTop, sourceHeight) { com.watchage.futureself.CallFraming.labPerson(wPx, hPx, controlsTop, person, sourceH = sourceHeight) }
        val screenPerson = person?.let { fit.box(it) }
        // Spec real-call-framing (3 Dec): the person is drawn bigger and higher (one fit for every clip of the call, set before the
        // first frame). The pumpkin seat, the backdrop crop and the colour grade keep using [fit] above, so they do not move or change.
        val statusTop = if (inPip) 0f else androidx.compose.foundation.layout.WindowInsets.statusBars.getTop(density).toFloat()
        val faceFit = remember(fit, person, wPx, hPx, controlsTop, sourceHeight, statusTop, inPip) {
            with(density) {
                // In PiP there is no age or timer above the head, so only a small margin is kept.
                val headTop = statusTop + (if (inPip) 4.dp else FACE_HEAD_TOP_DP.dp).toPx()
                com.watchage.futureself.CallFraming.labFace(fit, wPx, hPx, controlsTop, person, headTopPx = headTop,
                    edgeMarginPx = com.watchage.futureself.Handheld.MAX_PX + 4.dp.toPx(), sourceH = sourceHeight).also {
                    if (!inspection) android.util.Log.i("LabCall", "framing: scale ${"%.2f".format(fit.scale)} -> ${"%.2f".format(it.fit.scale)}, face centre ${(it.faceCenterY / controlsTop * 100).toInt()}% of the call area, ${it.limit}")
                }.fit
            }
        }
        // RC-3: one backdrop transform for the porch and the pumpkin; the crop shifts, or the pumpkin moves to the
        // corner, when the person would cover it. Layers: backdrop, pumpkin, person, captions, controls.
        val context = androidx.compose.ui.platform.LocalContext.current
        val seat = remember { loadSeat(context) }
        val scene = remember(screenPerson, wPx, hPx, seat) {
            with(density) { com.watchage.futureself.CallFraming.labScene(wPx, hPx, seat, screenPerson, 16.dp.toPx(), 64.dp.toPx()) }
        }
        // RR-3.1, 3.2: once per call (and when the scene moves), off the main thread: the backdrop stats around the person,
        // the colour-transfer coefficients and the blurred backdrop.
        if (!LocalInspectionMode.current) {
            LaunchedEffect(personStats, scene, screenPerson, wPx, hPx, seat) {
                look = if (personStats == null || screenPerson == null) null else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    runCatching { computeLook(context, personStats, scene, seat, screenPerson, wPx, hPx) }.getOrNull()
                }
            }
        }
        val rect = floatArrayOf(faceFit.left, faceFit.top, faceFit.picW * faceFit.scale, faceFit.picH * faceFit.scale)
        val driftScale = if (still || saver) 1f else Handheld.coverScale(wPx)
        // RR-3.5: ONE layer moves the backdrop and the person together (never separately); RR-3.4: a 0.5 px softness on it (API 31+).
        Box(Modifier.fillMaxSize().graphicsLayer {
            translationX = clock.tx; translationY = clock.ty; scaleX = driftScale; scaleY = driftScale
            renderEffect = soft
        }) {
            PaintedBackdrop(fui.looks, ui.timeline, still, scene = scene)
            Box(Modifier.fillMaxSize()) {
                if (ui.candlelight || (playerA == null && playerB == null)) {
                    if (LocalInspectionMode.current && !ui.candlelight) PersonPlaceholder(rect) else candlelightFace()
                } else {
                    playerA?.let { PackedVideo(it, rect, faceFit.scale, look, Modifier.fillMaxSize().alpha(aOn)) }
                    playerB?.let { PackedVideo(it, rect, faceFit.scale, look, Modifier.fillMaxSize().alpha(1f - aOn)) }
                }
            }
        }
        CameraUnity(clock)
        if (inPip) return@BoxWithConstraints
        val look = fui.looks[ui.timeline]
        CallOverlay(
            name = look?.let { "Age ${Math.round(it.age)} (looks ${it.looksInt})" } ?: "Age 70", look = look, looks = fui.looks, timeline = ui.timeline, available = ui.available,
            timerLabel = when (ui.callState) {
                com.watchage.futureself.LiveState.CONNECTING -> "Dialling the future\u2026"
                com.watchage.futureself.LiveState.ENDED -> "Call ended"
                else -> callClock(ui.elapsedMs)
            },
            captions = ui.captions, captionsOn = ui.captionsOn, notice = ui.notice, noticeRetry = null, smallNote = null,
            disclaimer = LabConstants.LIKENESS, barUi = fui, cameraOn = ui.cameraOn, selfView = selfView, actions = actions,
            captionTrack = captionTrack, captionClock = captionClock, captionsStill = still,
            switchLabels = com.watchage.futureself.SwitchLabels.of(equivalentAge, realAge),
            hint = if (quiet) "Turn up volume" else null
        )
        if (ui.debugOpen) LabDebugPanel(onTestLab, onCloseDebug)
        // Spec modal-lab MODAL-3.4: which lab this call runs on, in the corner (fixed size, so nothing moves).
        if (ui.modal) Text(
            "Modal", color = Color.White, fontSize = 11.sp,
            modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 8.dp, end = 12.dp)
                .background(Color(0x99000000), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp)
                .semantics { contentDescription = "This call uses the Modal lab" }
        )
    }
}

/**
 * Debug builds only (spec lab-call-stuck-filler LS-6): the last 20 LabCall lines and a "Test lab" button that checks
 * /health and one short /speak ("Hello."), stage by stage. Tokens are masked in every line.
 */
@Composable
private fun LabDebugPanel(onTestLab: suspend () -> List<String>, onClose: () -> Unit) {
    var lines by remember { mutableStateOf(com.watchage.futureself.lab.LabLog.lines()) }
    var report by remember { mutableStateOf<List<String>>(emptyList()) }
    var testing by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(Unit) { while (true) { lines = com.watchage.futureself.lab.LabLog.lines(); delay(1000) } }
    Box(Modifier.fillMaxSize().background(Color(0xE6000000)).statusBarsPadding().navigationBarsPadding().padding(16.dp)) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Lab debug", color = Color.White, fontSize = 18.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = {
                    if (!testing) { testing = true; report = listOf("testing\u2026"); scope.launch { report = runCatching { onTestLab() }.getOrElse { listOf("test failed: ${it.javaClass.simpleName}") }; testing = false } }
                }, enabled = !testing, modifier = Modifier.heightIn(min = 48.dp)) { Text("Test lab") }
                OutlinedButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text("Close", color = Color.White) }
            }
            report.forEach { Text(it, color = Premium.Lamp, fontSize = 13.sp) }
            Text("Last ${com.watchage.futureself.lab.LabLog.KEEP} LabCall lines", color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
            lines.forEach { Text(it, color = Color.White, fontSize = 11.sp) }
        }
    }
}

// ---------------------------------------------------------------- light and colour match (spec real-call-realism RR-3)

/** What the shader needs, computed once: Lab gain and offset (null: identity) and the blurred backdrop (null: no wrap). */
private class RealLook(val grade: FloatArray?, val blur: android.graphics.Bitmap?)

/** Lab stats of the pixels of [bmp] in the pixel rect [l], [t], [r], [b], sampling about 160 columns. */
private fun bitmapStats(bmp: android.graphics.Bitmap, l: Int, t: Int, r: Int, b: Int): LabStats? {
    val acc = LabStats.Accumulator()
    val step = maxOf(1, (r - l) / 160)
    var y = t
    while (y < b) {
        var x = l
        while (x < r) {
            val p = bmp.getPixel(x, y)
            acc.add((p shr 16 and 255) / 255f, (p shr 8 and 255) / 255f, (p and 255) / 255f)
            x += step
        }
        y += step
    }
    return acc.stats()
}

/**
 * RR-3.1, 3.2 (background thread): the backdrop's Lab stats in a region 20% larger than the person's screen box (through the
 * scene's backdrop transform), the transfer coefficients at 50%, and the backdrop drawn at 1/4 size with the same transform,
 * box-blurred to 2% of the view width.
 */
private fun computeLook(
    context: android.content.Context, person: LabStats, scene: com.watchage.futureself.CallFraming.LabScene,
    seat: com.watchage.futureself.CallFraming.Seat, screenPerson: com.watchage.futureself.Box, vw: Float, vh: Float
): RealLook {
    val opts = android.graphics.BitmapFactory.Options().apply { inScaled = false }
    val src = android.graphics.BitmapFactory.decodeResource(context.resources, com.watchage.R.drawable.future_call_backdrop, opts) ?: return RealLook(null, null)
    try {
        val b = scene.backdrop
        val k = b.scale * seat.imageW / src.width                    // screen px per bitmap px
        val mw = screenPerson.width * 0.1f; val mh = screenPerson.height * 0.1f
        val l = (((screenPerson.left - mw).coerceAtLeast(0f) - b.left) / k).toInt().coerceIn(0, src.width - 2)
        val t = (((screenPerson.top - mh).coerceAtLeast(0f) - b.top) / k).toInt().coerceIn(0, src.height - 2)
        val r = (((screenPerson.right + mw).coerceAtMost(vw) - b.left) / k).toInt().coerceIn(l + 1, src.width)
        val bt = (((screenPerson.bottom + mh).coerceAtMost(vh) - b.top) / k).toInt().coerceIn(t + 1, src.height)
        val dst = bitmapStats(src, l, t, r, bt)
        val grade = dst?.let { ColorTransfer.coefficients(person, it).toArray() }
        val sw = (vw / 4f).toInt().coerceAtLeast(8); val sh = (vh / 4f).toInt().coerceAtLeast(8)
        val small = android.graphics.Bitmap.createBitmap(sw, sh, android.graphics.Bitmap.Config.ARGB_8888)
        val m = android.graphics.Matrix().apply { setScale(k / 4f, k / 4f); postTranslate(b.left / 4f, b.top / 4f) }
        android.graphics.Canvas(small).apply { drawColor(android.graphics.Color.BLACK); drawBitmap(src, m, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)) }
        val px = IntArray(sw * sh); small.getPixels(px, 0, sw, 0, 0, sw, sh)
        BoxBlur.blur(px, sw, sh, maxOf(1, Math.round(LightWrap.BLUR_WIDTH * sw)))
        small.setPixels(px, 0, sw, 0, 0, sw, sh)
        return RealLook(grade, small)
    } finally { src.recycle() }
}

/** Handheld drift and the grain frame, driven by one frame loop (RR-3.5). Static when [still]. */
private class LookClock {
    var tick by androidx.compose.runtime.mutableLongStateOf(0L)
    var tx by mutableFloatStateOf(0f)
    var ty by mutableFloatStateOf(0f)
}

@Composable
private fun rememberLookClock(still: Boolean): LookClock {
    val clock = remember { LookClock() }
    val seed = remember { (System.nanoTime() and 0xFFFF).toInt() }
    LaunchedEffect(still) {
        clock.tx = 0f; clock.ty = 0f
        if (still) return@LaunchedEffect
        val t0 = withFrameNanos { it }
        while (true) withFrameNanos { n ->
            val t = (n - t0) / 1e9f
            clock.tx = Handheld.x(t, seed); clock.ty = Handheld.y(t, seed); clock.tick = clock.tick + 1
        }
    }
    return clock
}

/** True while battery saver is on (RR-3.6). */
@Composable
private fun rememberPowerSave(): Boolean {
    val c = LocalContext.current
    val pm = remember { c.getSystemService(android.os.PowerManager::class.java) }
    var on by remember { mutableStateOf(pm?.isPowerSaveMode == true) }
    DisposableEffect(c) {
        val rc = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) { on = pm?.isPowerSaveMode == true }
        }
        ContextCompat.registerReceiver(c, rc, android.content.IntentFilter(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { runCatching { c.unregisterReceiver(rc) } }
    }
    return on
}

/**
 * RR-3.4: fine film grain from one precomputed noise tile (shifted each frame, no allocation) and a faint vignette,
 * over backdrop and person and under the call overlay. Draw only: it takes no touches.
 */
@Composable
private fun CameraUnity(clock: LookClock) {
    val grain = remember {
        val n = CameraLook.GRAIN_SIZE
        val bmp = android.graphics.Bitmap.createBitmap(n, n, android.graphics.Bitmap.Config.ARGB_8888)
        bmp.setPixels(CameraLook.grain(), 0, n, 0, 0, n, n)
        androidx.compose.ui.graphics.ShaderBrush(androidx.compose.ui.graphics.ImageShader(bmp.asImageBitmap(), androidx.compose.ui.graphics.TileMode.Repeated, androidx.compose.ui.graphics.TileMode.Repeated))
    }
    Box(Modifier.fillMaxSize().drawWithCache {
        val vignette = Brush.radialGradient(
            0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = CameraLook.VIGNETTE_ALPHA),
            center = Offset(size.width / 2f, size.height / 2f), radius = kotlin.math.hypot(size.width, size.height) / 2f
        )
        onDrawBehind {
            drawRect(vignette)
            val dx = CameraLook.grainX(clock.tick).toFloat(); val dy = CameraLook.grainY(clock.tick).toFloat()
            translate(dx, dy) { drawRect(grain, topLeft = Offset(-dx, -dy), size = size, alpha = CameraLook.GRAIN_ALPHA) }
        }
    })
}

/** The call controls' reserved height above the navigation bar (bar, switch pill and padding), RC-2.3. */
private const val CONTROLS_DP = 168
/** The head top stays below the age and timer at the top of the call (status bar + this). */
private const val FACE_HEAD_TOP_DP = 64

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

// Spec real-call-fixes RC-5: the fitted person, the pumpkin and the labels at 9:16, 9:19.5 and 9:21. The box is a
// head-to-waist matte (cut at the picture's bottom), the usual lab output.
private val previewBox = com.watchage.futureself.Box(0.12f, 0.28f, 0.88f, 1f)

@Composable private fun RatioPreview() = LabCallContent(
    LabUi(calling = true, callState = com.watchage.futureself.LiveState.LIVE, elapsedMs = 61_000),
    FutureUi(looks = previewLooks), null, null, { FacePlaceholder(Modifier.fillMaxSize(), "lab video") }, { FacePlaceholder(Modifier.fillMaxSize(), "you") },
    CallActions(), still = true, person = previewBox, realAge = 34.0, equivalentAge = 38.0
)

@Preview(name = "Lab call 9:16", widthDp = 360, heightDp = 640)
@Composable private fun PreviewRatio916() = RatioPreview()

@Preview(name = "Lab call 9:19.5", widthDp = 360, heightDp = 780)
@Composable private fun PreviewRatio9195() = RatioPreview()

@Preview(name = "Lab call 9:21", widthDp = 360, heightDp = 840)
@Composable private fun PreviewRatio921() = RatioPreview()

@Preview(name = "Lab: call, reduced motion (no grain animation, no drift)", widthDp = 380, heightDp = 800)
@Composable private fun PreviewLabCallStill() = LabCallContent(
    LabUi(calling = true, callState = com.watchage.futureself.LiveState.LIVE, elapsedMs = 12_000),
    FutureUi(looks = previewLooks), null, null, { FacePlaceholder(Modifier.fillMaxSize(), "lab video") }, { FacePlaceholder(Modifier.fillMaxSize(), "you") }, CallActions(), still = true
)

/** CPU copy of the shader's colour transfer, for the previews only. */
private fun previewTransfer(src: android.graphics.Bitmap, k: ColorTransfer.Coefficients): android.graphics.Bitmap {
    val out = src.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
    val lab = FloatArray(3); val t = FloatArray(3); val rgb = FloatArray(3)
    for (y in 0 until out.height) for (x in 0 until out.width) {
        val p = out.getPixel(x, y)
        Lab.fromSrgb((p shr 16 and 255) / 255f, (p shr 8 and 255) / 255f, (p and 255) / 255f, lab)
        k.apply(lab, t); Lab.toSrgb(t[0], t[1], t[2], rgb)
        out.setPixel(x, y, (p and 0xFF000000.toInt()) or ((rgb[0] * 255f + 0.5f).toInt() shl 16) or ((rgb[1] * 255f + 0.5f).toInt() shl 8) or (rgb[2] * 255f + 0.5f).toInt())
    }
    return out
}

/** A soft-edged oval of bright, cool skin, the stand-in person. [wrap] bleeds [bg] into its edge by the light-wrap weight. */
private fun previewOval(wrap: Boolean, bg: Triple<Float, Float, Float>): android.graphics.Bitmap {
    val w = 120; val h = 160
    val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    for (y in 0 until h) for (x in 0 until w) {
        val dx = (x - w / 2f) / (w / 2f); val dy = (y - h / 2f) / (h / 2f)
        val r = kotlin.math.sqrt(dx * dx + dy * dy)
        val a = (1f - (r - 0.8f) / 0.2f).coerceIn(0f, 1f)
        var cr = 0.93f; var cg = 0.82f; var cb = 0.78f
        if (wrap) { val lw = LightWrap.weight(a); cr += (bg.first - cr) * lw; cg += (bg.second - cg) * lw; cb += (bg.third - cb) * lw }
        bmp.setPixel(x, y, ((a * 255f).toInt() shl 24) or ((cr * 255f).toInt() shl 16) or ((cg * 255f).toInt() shl 8) or (cb * 255f).toInt())
    }
    return bmp
}

@Preview(name = "Lab: colour match before / after", widthDp = 380, heightDp = 300)
@Composable private fun PreviewColourMatch() {
    val ctx = LocalContext.current
    val backdrop = remember { android.graphics.BitmapFactory.decodeResource(ctx.resources, com.watchage.R.drawable.future_call_backdrop, android.graphics.BitmapFactory.Options().apply { inScaled = false }) }
    val before = remember { previewOval(false, Triple(0f, 0f, 0f)) }
    val after = remember(backdrop) {
        val person = LabStats.of(FloatArray(3 * 64) { if (it % 3 == 0) 0.93f else if (it % 3 == 1) 0.82f else 0.78f })
        val dst = bitmapStats(backdrop, 0, 0, backdrop.width, backdrop.height)
        if (person != null && dst != null) previewTransfer(before, ColorTransfer.coefficients(person, dst)) else before
    }
    Box(Modifier.fillMaxSize()) {
        androidx.compose.foundation.Image(backdrop.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) { androidx.compose.foundation.Image(before.asImageBitmap(), "before"); Text("before", color = Color.White) }
            Column(horizontalAlignment = Alignment.CenterHorizontally) { androidx.compose.foundation.Image(after.asImageBitmap(), "after"); Text("after (50%)", color = Color.White) }
        }
    }
}

@Preview(name = "Lab: light wrap on", widthDp = 380, heightDp = 300)
@Composable private fun PreviewLightWrap() {
    val bg = Triple(0.9f, 0.45f, 0.1f)
    val off = remember { previewOval(false, bg) }
    val on = remember { previewOval(true, bg) }
    Box(Modifier.fillMaxSize().background(Color(0xFFE6730F))) {
        Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) { androidx.compose.foundation.Image(off.asImageBitmap(), "wrap off"); Text("off", color = Color.White) }
            Column(horizontalAlignment = Alignment.CenterHorizontally) { androidx.compose.foundation.Image(on.asImageBitmap(), "wrap on"); Text("on (0.35 at the edge)", color = Color.White) }
        }
    }
}
