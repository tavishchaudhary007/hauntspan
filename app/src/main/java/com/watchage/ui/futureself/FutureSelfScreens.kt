package com.watchage.ui.futureself

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.opengl.GLSurfaceView
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview as CameraPreview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import com.watchage.R
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import com.watchage.futureself.FaceGuidance
import com.watchage.futureself.LiveFaceGuide
import com.watchage.futureself.LivePrompts
import com.watchage.futureself.LiveState
import com.watchage.futureself.Timeline
import com.watchage.futureself.TimelineLook
import com.watchage.futureself.gl.AgingRenderer
import com.watchage.ui.components.LocalBottomBarPadding
import com.watchage.ui.theme.LabNotes
import com.watchage.ui.theme.Premium
import com.watchage.ui.theme.PremiumType
import java.util.Locale
import java.util.concurrent.Executors

private val Night = Color(0xFF0E0A12)
private val Panel = Color(0xFF1E1E1F)
private val Ring = Color(0xFF3A3A3C)
private val Muted = Color(0xFFB4BEC8)

// ---------------------------------------------------------------- entry point

/** The future-self call (spec future-self-call). Reached from the Ghost Doctor screen. */
@Composable
fun FutureSelfScreen(onBack: () -> Unit, vm: FutureSelfViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsState()
    val context = LocalContext.current
    val still = rememberFutureStill()
    // start() only acts from LOADING, so a rotation or recomposition never restarts anything (FSV2-1.2).
    LaunchedEffect(Unit) { vm.start() }
    LaunchedEffect(still) { vm.setStill(still) }
    // No endCall on dispose: a rotation disposes this composable but keeps the ViewModel and its call.
    // Leaving the screen clears the ViewModel, which ends the call (onCleared).
    val inPip = rememberInPip()
    AutoEnterPip(context, enabled = (ui.phase == Phase.CALL || ui.phase == Phase.LAB_CALL) && ui.callState != LiveState.ENDED)

    var mic by remember { mutableStateOf(granted(context, Manifest.permission.RECORD_AUDIO)) }
    var pendingModal by remember { mutableStateOf(false) }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> mic = ok; vm.callBest(ok, pendingModal) }
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun startCall(modal: Boolean = false) { if (mic) vm.callBest(true, modal) else { pendingModal = modal; askMic.launch(Manifest.permission.RECORD_AUDIO) } }
    val labUi by vm.lab.ui.collectAsState()
    // Spec future-self-background-preparation BP-23: the app tells the announce rule where the user is.
    val onCandle = ui.phase == Phase.LOADING || ui.phase == Phase.PREPARING ||
        (ui.phase == Phase.LAB_SETUP && (labUi.step == LabStep.UPLOAD || labUi.step == LabStep.BREWING))
    val inCall = ui.phase == Phase.CALL || ui.phase == Phase.LAB_CALL
    LaunchedEffect(onCandle, inCall) { com.watchage.futureself.lab.prepare.AppPresence.update { it.copy(onCandleScreen = onCandle, inCall = inCall) } }
    DisposableEffect(Unit) { onDispose { com.watchage.futureself.lab.prepare.AppPresence.update { it.copy(onCandleScreen = false, inCall = false) } } }
    // BP-21, BP-30: a tap on the ready capsule starts the call (the user's tap is the action) once the reveal shows.
    val pendingCall by com.watchage.futureself.lab.prepare.PendingCall.request.collectAsState()
    LaunchedEffect(pendingCall, ui.phase) {
        val modal = pendingCall
        if (modal != null && ui.phase == Phase.REVEAL) { com.watchage.futureself.lab.prepare.PendingCall.request.value = null; startCall(modal) }
    }
    val actions = CallActions(
        onChip = { vm.chip(it) },
        onSwitch = { vm.switchFuture() },
        onMute = { vm.toggleMute() },
        onSpeaker = { vm.toggleSpeaker() },
        onCamera = { vm.toggleCamera() },
        onCaptions = { vm.toggleCaptions() },
        onEnd = { vm.hangUp() },
        onDeletePhoto = { vm.deleteFutureSelf() },
        onRetry = { val m = vm.lab.lab.isModal; vm.endCall(); startCall(m) },
        onPip = { enterPip(context, true) },
        onToggleDemo = { vm.toggleDemo() },
        onSaveDemo = { vm.saveDemo() },
        onLabDebug = { vm.lab.toggleDebug() }
    )

    Box(Modifier.fillMaxSize().background(Night)) {
        when (ui.phase) {
            Phase.LOADING -> CalmLoop("Lighting a candle\u2026", null, still)
            Phase.PREPARING ->
                if (ui.reckoning) ReckoningScene(reckoningLines(vm.realAge, vm.equivalentAge, ui.looks), still) { vm.reckoningDone() }
                else CalmLoop(if (ui.cached) "Waking them up\u2026" else "Ageing your face\u2026", null, still)
            Phase.END_CARD -> EndCardContent(
                looks = ui.looks,
                faceA = { EndFace(vm, ui.endedLab, Timeline.AS_IS, ui.looks[Timeline.AS_IS], if (ui.looks[Timeline.AS_IS] != null) vm.revealRenderer else null) },
                faceB = { EndFace(vm, ui.endedLab, Timeline.FIXED, ui.looks[Timeline.FIXED], vm.otherRenderer) },
                action = vm.endAction(),
                reminderSet = ui.reminderSet,
                onRemind = vm.endAction()?.let { text -> {
                    if (android.os.Build.VERSION.SDK_INT >= 33 && !granted(context, Manifest.permission.POST_NOTIFICATIONS)) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
                    vm.remind(text)
                } },
                onClose = { vm.closeEndCard() }
            )
            Phase.CONSENT -> ConsentContent(onAgree = { vm.agree() }, onNotNow = onBack)
            Phase.CAPTURE -> CaptureScreen(onCaptured = { vm.captured(it) }, onBack = onBack)
            Phase.CALIBRATING -> Centre("The engine needs more days of data before it can show your future. Wear your watch and come back soon.", onBack)
            Phase.NO_FACE -> Centre("I couldn't find your face in that photo. Let's take another.", onBack, action = "Retake" to { vm.retake() })
            Phase.REVEAL -> RevealContent(
                original = vm.original,
                look = ui.looks[Timeline.AS_IS],
                aged = { GlFace(vm.revealRenderer, Modifier.fillMaxSize()) },
                onCall = { startCall() },
                onCallModal = if (vm.labConfigured) ({ startCall(modal = true) }) else null,
                onBack = onBack,
                onMakeReal = if (vm.labConfigured && !labUi.setupDone) ({ vm.openLabSetup() }) else null,
                onDelete = { vm.deleteFaceAndVoice() },
                onRecordAgain = if (vm.labConfigured && labUi.savedRecording) ({ vm.recordAgain() }) else null
            )
            Phase.LAB_SETUP -> LabSetupFlow(labUi, vm.lab, still, onBack = { vm.closeLab() }, onLeave = onBack)
            Phase.LAB_CALL -> LabCallContent(
                ui = labUi,
                fui = ui.copy(timeline = labUi.timeline, muted = labUi.muted, speakerOn = labUi.speakerOn, cameraOn = labUi.cameraOn, captionsOn = labUi.captionsOn),
                playerA = vm.lab.playerFor(Timeline.AS_IS),
                playerB = vm.lab.playerFor(Timeline.FIXED),
                candlelightFace = { GlFace(vm.renderer, Modifier.fillMaxSize()) },
                selfView = { SelfView(Modifier.fillMaxSize()) },
                actions = actions,
                still = still,
                inPip = inPip,
                person = vm.lab.personBox,
                captionTrack = vm.lab.captionTrack,
                captionClock = { vm.lab.captionClock() },
                realAge = vm.realAge,
                equivalentAge = vm.equivalentAge,
                volumeZero = { vm.lab.mediaVolumeZero() },
                sourceHeight = vm.lab.sourceHeight,
                onTestLab = { vm.lab.testLab() },
                onCloseDebug = { vm.lab.toggleDebug() }
            )
            Phase.CALL -> CallContent(
                ui = ui,
                face = { GlFace(vm.renderer, Modifier.fillMaxSize()) },
                selfView = { SelfView(Modifier.fillMaxSize()) },
                actions = actions,
                still = still,
                inPip = inPip,
                faceOf = { w, h -> vm.faceBox(w, h) },
                letterbox = vm.letterbox?.asImageBitmap(),
                captionTrack = vm.captionTrack,
                captionClock = { vm.captionClock() },
                realAge = vm.realAge,
                equivalentAge = vm.equivalentAge
            )
        }
    }
}

private fun granted(c: Context, p: String) = ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED

@Composable
internal fun Centre(text: String, onBack: (() -> Unit)? = null, action: Pair<String, () -> Unit>? = null, second: Pair<String, () -> Unit>? = null) {
    Column(Modifier.fillMaxSize().padding(28.dp).padding(LocalBottomBarPadding.current), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, color = Premium.TextPrimary, fontFamily = LabNotes, fontSize = 16.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        action?.let { (label, go) -> Button(onClick = go, colors = lamp()) { Text(label) } }
        second?.let { (label, go) -> OutlinedButton(onClick = go) { Text(label, color = Premium.TextPrimary) } }
        onBack?.let { OutlinedButton(onClick = it) { Text("Back", color = Premium.TextPrimary) } }
    }
}

@Composable internal fun lamp() = ButtonDefaults.buttonColors(containerColor = Premium.Lamp, contentColor = Premium.Void)

/** The GL face, or a stand-in in previews (no GL there). */
@Composable
internal fun GlFace(renderer: AgingRenderer?, modifier: Modifier) {
    if (renderer == null || LocalInspectionMode.current) { FacePlaceholder(modifier, "aged face"); return }
    GlLayer(renderer, modifier.semantics { contentDescription = "Your face, aged on this phone" })
}

/**
 * A see-through GL layer (FSV2-3): the backdrop and pumpkin show around the person. Stop/start, not
 * pause/resume: in picture in picture the activity is paused but still visible.
 */
@Composable
internal fun GlLayer(renderer: android.opengl.GLSurfaceView.Renderer, modifier: Modifier) {
    val owner = LocalLifecycleOwner.current
    var view by remember { mutableStateOf<com.watchage.futureself.gl.GlTextureView?>(null) }
    DisposableEffect(owner, view) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP) view?.onPause()
            if (e == androidx.lifecycle.Lifecycle.Event.ON_START) view?.onResume()
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    AndroidView(
        factory = { c -> com.watchage.futureself.gl.GlTextureView(c, renderer).also { view = it } },
        modifier = modifier
    )
}

@Composable
internal fun FacePlaceholder(modifier: Modifier, label: String) {
    Box(modifier.background(Brush.verticalGradient(listOf(Color(0xFF3A2A44), Color(0xFF15101A)))), contentAlignment = Alignment.Center) {
        Text(label, color = Muted, fontFamily = LabNotes)
    }
}

// ---------------------------------------------------------------- consent (FS-1.2)

@Composable
fun ConsentContent(onAgree: () -> Unit, onNotNow: () -> Unit) {
    Box(Modifier.fillMaxSize()) {
    // Room for the floating glass bar, so Agree stays above it.
    Column(Modifier.fillMaxSize().padding(20.dp).padding(LocalBottomBarPadding.current), verticalArrangement = Arrangement.Bottom) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Panel).border(1.dp, Ring, RoundedCornerShape(24.dp)).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Before you call", color = Premium.TextPrimary, fontFamily = LabNotes, fontSize = 20.sp)
            Bullet("Your photo never leaves this phone. It is aged here, and you can delete it any time.")
            Bullet("During a call, your voice and short text summaries of your habits go to Google's Gemini Live.")
            Bullet("On the free tier, Google may use them to improve its products.")
            Bullet("No raw health data is sent. No photo is sent.")
            Spacer(Modifier.height(6.dp))
            Button(onClick = onAgree, colors = lamp(), modifier = Modifier.heightIn(min = 48.dp)) { Text("Agree") }
        }
    }
    // Back, top left, instead of "Not now" (user request).
    androidx.compose.material3.IconButton(
        onClick = onNotNow,
        modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(8.dp).size(48.dp)
    ) {
        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Premium.TextPrimary)
    }
    }
}

@Composable
private fun Bullet(text: String) = Text("\u2022 $text", color = Premium.TextPrimary, fontSize = 14.sp, lineHeight = 20.sp)

// ---------------------------------------------------------------- capture (FS-2)

@Composable
internal fun CaptureScreen(onCaptured: (Bitmap) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    var cam by remember { mutableStateOf(granted(context, Manifest.permission.CAMERA)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { cam = it }
    LaunchedEffect(Unit) { if (!cam) ask.launch(Manifest.permission.CAMERA) }
    if (!cam) { Centre("The lab needs your front camera for one photo. It stays on this phone.", onBack, action = "Allow the camera" to { ask.launch(Manifest.permission.CAMERA) }); return }

    var verdict by remember { mutableStateOf(FaceGuidance.Verdict.NO_FACE) }
    val lastGood = remember { arrayOfNulls<Bitmap>(1) }
    CaptureContent(
        verdict = verdict,
        camera = { GuidedCamera(Modifier.fillMaxSize(), onVerdict = { v, frame -> verdict = v; if (v == FaceGuidance.Verdict.OK) lastGood[0] = frame }) },
        onCapture = { lastGood[0]?.let { onCaptured(it.copy(Bitmap.Config.ARGB_8888, false)) } },
        onBack = onBack
    )
}

@Composable
fun CaptureContent(verdict: FaceGuidance.Verdict, camera: @Composable () -> Unit, onCapture: () -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(16.dp).padding(LocalBottomBarPadding.current), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("One photo for the lab", style = PremiumType.Title)
        // The call shows the whole photo, so ask for a little room around the head (user request).
        Text("Hold the phone at arm's length, so your whole head and shoulders fit.", color = Premium.TextSecondary, fontFamily = LabNotes, fontSize = 14.sp)
        Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(28.dp)).border(2.dp, if (verdict == FaceGuidance.Verdict.OK) Premium.Good else Ring, RoundedCornerShape(28.dp))) { camera() }
        // Fixed two-line height, so the camera frame above never resizes when the message changes.
        androidx.compose.animation.Crossfade(verdict, label = "guidance", modifier = Modifier.fillMaxWidth().height(48.dp)) { v ->
            Text(v.message, color = if (v == FaceGuidance.Verdict.OK) Premium.Good else Premium.TextPrimary, fontFamily = LabNotes, fontSize = 16.sp,
                lineHeight = 22.sp, maxLines = 2, modifier = Modifier.fillMaxWidth().wrapContentHeight(Alignment.CenterVertically), textAlign = TextAlign.Center)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = onCapture, enabled = verdict == FaceGuidance.Verdict.OK, colors = lamp(), modifier = Modifier.heightIn(min = 48.dp)) { Text("Capture") }
            OutlinedButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) { Text("Back", color = Premium.TextPrimary) }
        }
    }
}

/** Front camera preview plus live landmark guidance at about 8 frames a second. */
@Composable
private fun GuidedCamera(modifier: Modifier, onVerdict: (FaceGuidance.Verdict, Bitmap) -> Unit) {
    if (LocalInspectionMode.current) { FacePlaceholder(modifier, "front camera"); return }
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val exec = remember { Executors.newSingleThreadExecutor() }
    val latest = remember { arrayOfNulls<Bitmap>(1) }
    val luma = remember { DoubleArray(1) }
    val guide = remember {
        LiveFaceGuide(context) { faces, _, _ ->
            val f = latest[0] ?: return@LiveFaceGuide
            val v = FaceGuidance.check(faces, luma[0])
            androidx.core.os.HandlerCompat.createAsync(android.os.Looper.getMainLooper()).post { onVerdict(v, f) }
        }
    }
    DisposableEffect(Unit) { onDispose { runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() }; guide.close(); exec.shutdown() } }
    AndroidView(modifier = modifier, factory = { c ->
        val pv = PreviewView(c).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
        val future = ProcessCameraProvider.getInstance(c)
        future.addListener({
            val provider = future.get()
            val preview = CameraPreview.Builder().build().also { it.setSurfaceProvider(pv.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            var lastMs = 0L
            analysis.setAnalyzer(exec) { img ->
                val now = SystemClock.uptimeMillis()
                if (now - lastMs >= 120) {
                    lastMs = now
                    val raw = img.toBitmap()
                    val rot = img.imageInfo.rotationDegrees
                    val frame = if (rot == 0) raw else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(rot.toFloat()) }, true)
                    luma[0] = meanLuma(frame)
                    latest[0] = frame
                    runCatching { guide.detect(frame, now) }
                }
                img.close()
            }
            provider.unbindAll()
            provider.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, preview, analysis)
        }, ContextCompat.getMainExecutor(c))
        pv
    })
}

private fun meanLuma(b: Bitmap): Double {
    var s = 0.0; var n = 0
    val stepX = maxOf(1, b.width / 32); val stepY = maxOf(1, b.height / 32)
    var y = 0
    while (y < b.height) {
        var x = 0
        while (x < b.width) {
            val c = b.getPixel(x, y)
            s += 0.299 * ((c shr 16) and 255) + 0.587 * ((c shr 8) and 255) + 0.114 * (c and 255); n++
            x += stepX
        }
        y += stepY
    }
    return if (n == 0) 0.0 else s / n
}

/** The call's small self-view (FS-6.1). Shown only on screen; never recorded or sent. */
@Composable
internal fun SelfView(modifier: Modifier) {
    if (LocalInspectionMode.current) { FacePlaceholder(modifier, "you"); return }
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    if (!granted(context, Manifest.permission.CAMERA)) return
    DisposableEffect(Unit) { onDispose { runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() } } }
    AndroidView(modifier = modifier, factory = { c ->
        val pv = PreviewView(c).apply { scaleType = PreviewView.ScaleType.FILL_CENTER; implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
        val future = ProcessCameraProvider.getInstance(c)
        future.addListener({
            val provider = future.get()
            val preview = CameraPreview.Builder().build().also { it.setSurfaceProvider(pv.surfaceProvider) }
            provider.unbindAll()
            runCatching { provider.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, preview) }
        }, ContextCompat.getMainExecutor(c))
        pv
    })
}

// ---------------------------------------------------------------- reveal (FS-3.7)

@Composable
fun RevealContent(
    original: Bitmap?, look: TimelineLook?, aged: @Composable () -> Unit, onCall: () -> Unit, onBack: () -> Unit,
    /** Opens the realistic setup (lab), when the lab is configured and not yet set up. */
    onMakeReal: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    /** Spec future-self-reuse-recording RU-3.2: shown only when a valid saved take exists. */
    onRecordAgain: (() -> Unit)? = null,
    /** Spec modal-lab MODAL-3.1: the same call on the Modal lab (a test button next to the Colab one). */
    onCallModal: (() -> Unit)? = null
) {
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(16.dp).padding(LocalBottomBarPadding.current), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Back, top left, instead of "Not now" (user request), nudged up and left into the corner.
        androidx.compose.material3.IconButton(onClick = onBack, modifier = Modifier.offset(x = (-12).dp, y = (-12).dp).size(48.dp)) {
            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Premium.TextPrimary)
        }
        Text(LivePrompts.REVEAL, color = Premium.TextPrimary, fontFamily = LabNotes, fontSize = 20.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().aspectRatio(0.75f).clip(RoundedCornerShape(18.dp))) {
                    if (original != null) Image(original.asImageBitmap(), contentDescription = "You now", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    else FacePlaceholder(Modifier.fillMaxSize(), "you now")
                }
                Text("Now", color = Muted, fontFamily = LabNotes, modifier = Modifier.padding(top = 6.dp))
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().aspectRatio(0.75f).clip(RoundedCornerShape(18.dp))) { aged() }
                Text(look?.let { "At ${String.format(Locale.US, "%.0f", it.age)} (body of ${it.looksInt})" } ?: "At 70", color = Muted, fontFamily = LabNotes, modifier = Modifier.padding(top = 6.dp))
            }
        }
        Text(LivePrompts.DISCLAIMER, color = Muted, fontSize = 12.sp)
        Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
            Button(onClick = onCall, colors = lamp(), modifier = Modifier.heightIn(min = 48.dp)
                .semantics { contentDescription = "Call your future self" }) { Text("Call your future self") }
            // Same style and size; always there when the lab is configured, so the row never changes size (no layout shift).
            onCallModal?.let {
                Button(onClick = it, colors = lamp(), modifier = Modifier.heightIn(min = 48.dp)
                    .semantics { contentDescription = "Call your future self on the Modal lab" }) { Text("Call (Modal)") }
            }
        }
        if (onMakeReal != null || onDelete != null) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            onMakeReal?.let { OutlinedButton(onClick = it, modifier = Modifier.heightIn(min = 48.dp)) { Text("Make it real (lab)", color = Premium.TextPrimary) } }
            onDelete?.let { OutlinedButton(onClick = it, modifier = Modifier.heightIn(min = 48.dp)) { Text("Delete my face and voice", color = Premium.TextPrimary) } }
        }
        onRecordAgain?.let {
            androidx.compose.material3.TextButton(onClick = it, modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp)) {
                Text("Record again", color = Muted, fontSize = 13.sp)
            }
        }
    }
}

// ---------------------------------------------------------------- the call (FS-6)

/** What the call buttons do, in one object for the screen and the previews. */
class CallActions(
    val onChip: (String) -> Unit = {},
    /** Switch to the other future (FSV2-2.6). */
    val onSwitch: () -> Unit = {},
    val onMute: () -> Unit = {},
    val onSpeaker: () -> Unit = {},
    val onCamera: () -> Unit = {},
    val onCaptions: () -> Unit = {},
    val onEnd: () -> Unit = {},
    val onDeletePhoto: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onPip: () -> Unit = {},
    val onToggleDemo: () -> Unit = {},
    val onSaveDemo: () -> Unit = {},
    /** Debug builds (spec lab-call-stuck-filler LS-6): the lab debug panel. */
    val onLabDebug: () -> Unit = {}
)

/** The person's box in screen pixels for the on-device face, from the selfie mask (FSV2-11.4). */
internal fun devicePersonBox(still: com.watchage.futureself.FaceStill?, viewW: Float, viewH: Float): com.watchage.futureself.Box? {
    val mask = still?.personMask ?: return null
    val w = mask.width; val h = mask.height
    val step = 4
    val sw = w / step; val sh = h / step
    val a = FloatArray(sw * sh) { i -> ((mask.getPixel((i % sw) * step, (i / sw) * step) ushr 24) and 255) / 255f }
    val box = com.watchage.futureself.PackedAlpha.personBox(a, sw, sh) ?: return null
    // Photo px to screen: the renderer covers the view, scaled 1.15x about the face centre.
    val pw = still.photo.width.toFloat(); val ph = still.photo.height.toFloat()
    val sx = pw / w; val sy = ph / h
    var fcx = 0f; var fcy = 0f
    val n = still.landmarks.size / 2
    for (i in 0 until n) { fcx += still.landmarks[2 * i]; fcy += still.landmarks[2 * i + 1] }
    fcx /= n; fcy /= n
    val s = maxOf(viewW / pw, viewH / ph) * 1.15f
    fun x(px: Float) = (px - fcx) * s + viewW / 2
    fun y(py: Float) = (py - fcy) * s + viewH / 2
    return com.watchage.futureself.Box(x(box.left * step * sx), y(box.top * step * sy), x(box.right * step * sx), y(box.bottom * step * sy))
}

/**
 * The on-device call (spec future-self-backdrops-v2 BD-1): the captured photo as it is, framed with no zoom, a
 * blurred copy of it in any letterbox bars, the steady aged face, the call controls, and on top of everything a
 * small pumpkin in the top right with the looks age. In picture in picture only the photo shows.
 */
@Composable
fun CallContent(
    ui: FutureUi,
    face: @Composable () -> Unit,
    selfView: @Composable () -> Unit,
    actions: CallActions,
    still: Boolean = false,
    inPip: Boolean = false,
    faceOf: ((Float, Float) -> com.watchage.futureself.Box?)? = null,
    letterbox: androidx.compose.ui.graphics.ImageBitmap? = null,
    captionTrack: com.watchage.futureself.CaptionTrack? = null,
    captionClock: () -> Long = { 0L },
    realAge: Double? = null,
    equivalentAge: Double? = null
) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val wPx = with(density) { maxWidth.toPx() }; val hPx = with(density) { maxHeight.toPx() }
        val faceBox = remember(wPx, hPx, faceOf) { faceOf?.invoke(wPx, hPx) }
        // The photo fills the screen (user request): no blurred fill.
        face()
        if (!inPip) {
            val look = ui.looks[ui.timeline]
            CallOverlay(
                // Age only: the corner pumpkin shows the looks age (user request).
                name = "Age ${look?.let { Math.round(it.age) } ?: 70}", look = look, looks = ui.looks, timeline = ui.timeline,
                available = ui.looks.keys.toList(), timerLabel = timerText(ui), captions = ui.captions, captionsOn = ui.captionsOn,
                notice = ui.error, noticeRetry = if (ui.error != null && !ui.offline) actions.onRetry else null,
                smallNote = if (ui.offline) "Offline: the lab reads you its notes instead." else ui.labNote,
                disclaimer = LivePrompts.DISCLAIMER, barUi = ui, cameraOn = ui.cameraOn, selfView = selfView, actions = actions,
                captionTrack = captionTrack, captionClock = captionClock, captionsStill = still,
                // Same rule as the real call (user update): Stay / Change, or Keep / Slip for a fit user.
                switchLabels = com.watchage.futureself.SwitchLabels.of(equivalentAge, realAge)
            )
            // Topmost layer: the corner pumpkin (BD-1.5), moved left when it would cover the face.
            CornerPumpkin(ui.looks, ui.timeline, faceBox, wPx)
        }
    }
}

private val BarBg = Color(0xFF14181C)
private val OffButton = Color(0xFF1F2529)

/** A round call button: white with a dark icon when [on], dark with a white icon when off. */
@Composable
internal fun RoundButton(icon: Int, label: String, on: Boolean, onClick: () -> Unit, enabled: Boolean = true, size: Int = 56, fill: Color? = null, tint: Color? = null) {
    val bg = fill ?: if (on) Color.White else OffButton
    val fg = tint ?: if (on) BarBg else Color.White
    Box(
        Modifier.size(size.dp).alpha(if (enabled) 1f else 0.4f).clip(CircleShape).background(bg)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = label; role = Role.Button },
        contentAlignment = Alignment.Center
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = fg, modifier = Modifier.size((size * 0.46f).dp))
    }
}

/** Shrinks the call into a floating window; the face keeps talking (user request). */
private fun enterPip(context: Context, inCall: Boolean) {
    if (!inCall) return
    val activity = context.findActivity() ?: return
    runCatching { activity.enterPictureInPictureMode(pipParams(auto = true)) }
}

private fun pipParams(auto: Boolean): android.app.PictureInPictureParams =
    android.app.PictureInPictureParams.Builder().setAspectRatio(android.util.Rational(9, 16)).apply {
        if (android.os.Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(auto)
    }.build()

private fun Context.findActivity(): androidx.activity.ComponentActivity? {
    var c: Context? = this
    while (c is android.content.ContextWrapper) { if (c is androidx.activity.ComponentActivity) return c; c = c.baseContext }
    return null
}

/** True while the activity is in picture in picture. */
@Composable
private fun rememberInPip(): Boolean {
    val activity = LocalContext.current.findActivity() ?: return false
    var pip by remember { mutableStateOf(activity.isInPictureInPictureMode) }
    DisposableEffect(activity) {
        val l = androidx.core.util.Consumer<androidx.core.app.PictureInPictureModeChangedInfo> { pip = it.isInPictureInPictureMode }
        activity.addOnPictureInPictureModeChangedListener(l)
        onDispose { activity.removeOnPictureInPictureModeChangedListener(l) }
    }
    return pip
}

/** Pressing Home during a call goes to picture in picture (Android 12+); off again when the call ends. */
@Composable
private fun AutoEnterPip(context: Context, enabled: Boolean) {
    val activity = context.findActivity() ?: return
    DisposableEffect(enabled) {
        runCatching { activity.setPictureInPictureParams(pipParams(auto = enabled)) }
        onDispose { runCatching { activity.setPictureInPictureParams(pipParams(auto = false)) } }
    }
}

/** "1:23 / 3:00" (FSV2-8.2). */
internal fun callClock(ms: Long): String {
    val s = ms / 1000; val cap = com.watchage.futureself.LiveConstants.CALL_MS / 1000
    return String.format(Locale.US, "%d:%02d / %d:%02d", s / 60, s % 60, cap / 60, cap % 60)
}

internal fun timerText(ui: FutureUi): String = when {
    ui.offline -> "Offline"
    ui.callState == LiveState.CONNECTING -> "Dialling the future\u2026"
    ui.callState == LiveState.RECONNECTING -> "The line crackles\u2026"
    ui.callState == LiveState.ENDED -> "Call ended"
    else -> callClock(ui.elapsedMs)
}

@Composable
internal fun Pill(text: String) =
    Text(text, color = Premium.TextPrimary, fontFamily = LabNotes, fontSize = 13.sp, modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(Color(0x99000000)).padding(horizontal = 12.dp, vertical = 6.dp))

/** Animations off or battery saver on: mouth movement only (FS-4.3). */
@Composable
internal fun rememberFutureStill(): Boolean {
    val context = LocalContext.current
    fun read(): Boolean {
        val anim = runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
        return anim || (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
    }
    var still by remember { mutableStateOf(read()) }
    DisposableEffect(context) {
        val r = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) { still = read() } }
        context.registerReceiver(r, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        onDispose { runCatching { context.unregisterReceiver(r) } }
    }
    return still
}

// ---------------------------------------------------------------- previews (FS-8.3)

private val sampleLooks = mapOf(
    Timeline.AS_IS to TimelineLook(Timeline.AS_IS, 70.0, 77.0, 0.75, "Nothing changes", declining = true),
    Timeline.FIXED to TimelineLook(Timeline.FIXED, 70.0, 71.0, 0.6, "Fix sleep duration", "sleep duration", "+0.5 h sleep duration", false, 2.1)
)

private fun sampleUi(t: Timeline, offline: Boolean = false) = FutureUi(
    phase = Phase.CALL, looks = sampleLooks, timeline = t, callState = if (offline) null else LiveState.LIVE, elapsedMs = 83_000,
    offline = offline, error = if (offline) LivePrompts.NO_NETWORK else null,
    captions = listOf(Caption(false, "So... you finally called. Sit down, we need to talk about your sleep."), Caption(true, "What did I do wrong?"))
)

@Composable
private fun PreviewFrame(content: @Composable BoxScope.() -> Unit) = Box(Modifier.fillMaxSize().background(Night), content = content)

@Preview(name = "Consent", widthDp = 380, heightDp = 760)
@Composable private fun PreviewConsent() = PreviewFrame { ConsentContent({}, {}) }

@Preview(name = "Capture guidance", widthDp = 380, heightDp = 760)
@Composable private fun PreviewCapture() = PreviewFrame { CaptureContent(FaceGuidance.Verdict.TOO_DARK, { FacePlaceholder(Modifier.fillMaxSize(), "front camera") }, {}, {}) }

@Preview(name = "Side-by-side reveal", widthDp = 380, heightDp = 760)
@Composable private fun PreviewReveal() = PreviewFrame { RevealContent(null, sampleLooks[Timeline.AS_IS], { FacePlaceholder(Modifier.fillMaxSize(), "at 70") }, {}, {}) }

@Composable private fun CallPreview(ui: FutureUi, real: Double = 34.0, equivalent: Double = 38.0) = PreviewFrame {
    CallContent(ui, { FacePlaceholder(Modifier.fillMaxSize(), "${ui.timeline.label} face") }, { FacePlaceholder(Modifier.fillMaxSize(), "you") }, CallActions(),
        realAge = real, equivalentAge = equivalent)
}

@Composable private fun CallPreviewStill(ui: FutureUi) = PreviewFrame {
    CallContent(ui, { FacePlaceholder(Modifier.fillMaxSize(), "${ui.timeline.label} face") }, { FacePlaceholder(Modifier.fillMaxSize(), "you") }, CallActions(), still = true,
        realAge = 34.0, equivalentAge = 38.0)
}

@Preview(name = "Call, fit user (Keep / Slip)", widthDp = 380, heightDp = 800) @Composable private fun PreviewCallFit() = CallPreview(sampleUi(Timeline.AS_IS), real = 34.0, equivalent = 30.0)

@Preview(name = "Call, future A (declining)", widthDp = 380, heightDp = 800) @Composable private fun PreviewCallA() = CallPreview(sampleUi(Timeline.AS_IS))
@Preview(name = "Call, future B (healthy)", widthDp = 380, heightDp = 800) @Composable private fun PreviewCallB() = CallPreview(sampleUi(Timeline.FIXED))
@Preview(name = "Call, mid-switch", widthDp = 380, heightDp = 800) @Composable private fun PreviewCallMidSwitch() =
    CallPreview(sampleUi(Timeline.FIXED).copy(previous = Timeline.AS_IS, switchedAt = android.os.SystemClock.uptimeMillis() - 200))
@Preview(name = "Call, reduced motion", widthDp = 380, heightDp = 800) @Composable private fun PreviewCallStill() = CallPreviewStill(sampleUi(Timeline.AS_IS))
@Preview(name = "Call, offline", widthDp = 380, heightDp = 800) @Composable private fun PreviewCallOffline() = CallPreview(sampleUi(Timeline.AS_IS, offline = true))

@Preview(name = "Loading: The Reckoning", widthDp = 380, heightDp = 800)
@Composable private fun PreviewReckoning() = ReckoningScene(reckoningLines(33.0, 36.7, sampleLooks), still = true) {}

@Preview(name = "Loading: calm loop", widthDp = 380, heightDp = 800)
@Composable private fun PreviewCalm() = CalmLoop("Learning your voice\u2026", 0.42f, still = true)

@Preview(name = "End card", widthDp = 380, heightDp = 800)
@Composable private fun PreviewEndCard() = PreviewFrame {
    EndCardContent(sampleLooks, { FacePlaceholder(Modifier.fillMaxSize(), "A") }, { FacePlaceholder(Modifier.fillMaxSize(), "B") },
        "In bed by 11 tonight. Remind me?", false, {}, {})
}



/** End-card face. A lab (Modal or Colab) call first shows the on-device face, then fades to the real lab-aged face once it has loaded from the phone cache. */
@Composable
private fun EndFace(vm: FutureSelfViewModel, lab: Boolean, tl: Timeline, look: TimelineLook?, renderer: AgingRenderer?) {
    val real by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(null, lab, tl, look) {
        value = if (lab && look != null) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { vm.lab.realFace(tl, look) } else null
    }
    Box(Modifier.fillMaxSize()) {
        GlFace(renderer, Modifier.fillMaxSize())
        androidx.compose.animation.AnimatedVisibility(real != null, enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(400))) {
            real?.let { androidx.compose.foundation.Image(it.asImageBitmap(), contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        }
    }
}
