package com.watchage.ui.trends.requiem

import android.os.PowerManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.watchage.core.night.Genre
import com.watchage.core.night.HeartMusic
import com.watchage.requiem.DemoNight
import com.watchage.requiem.NightReader
import com.watchage.requiem.RequiemText
import com.watchage.requiem.v2.EndInfo
import com.watchage.requiem.v2.SceneInput
import com.watchage.requiem.v2.SpinState
import com.watchage.requiem.v2.drawRequiemScene
import com.watchage.ui.components.HauntedCard
import com.watchage.ui.theme.LabNotes
import com.watchage.ui.theme.MonsterDisplay
import com.watchage.ui.theme.Premium
import com.watchage.ui.theme.PremiumType
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.roundToInt

/** Tabular figures, so changing numbers never move their neighbours. */
internal val Tabular = TextStyle(fontFeatureSettings = "tnum")

/** Fixed height of the Trends doorway card (RQ-1.1). */
val DOORWAY_HEIGHT = 72.dp
/** Fixed heights so nothing shifts between states (RP-7.7). */
private val PLAYER_HEIGHT = 168.dp
private val EXPORT_HEIGHT = 64.dp

/** The Heartbeat Requiem doorway on Trends: fixed height, phonograph glyph, title, last night's resting bpm, chevron. */
@Composable
fun RequiemDoorway(onOpen: () -> Unit, vm: RequiemDoorwayViewModel = hiltViewModel()) {
    val bpm by vm.restingBpm.collectAsState()
    LaunchedEffect(Unit) { vm.refresh() }
    RequiemDoorwayContent(bpm, onOpen)
}

@Composable
fun RequiemDoorwayContent(restingBpm: Int?, onOpen: () -> Unit) {
    HauntedCard(Modifier.fillMaxWidth().height(DOORWAY_HEIGHT).testTag("requiem_doorway"), onClick = onOpen) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(32.dp)) { phonographGlyph() }
            Spacer(Modifier.width(12.dp))
            Text("Heartbeat Requiem", style = PremiumType.CardTitle.copy(fontFamily = MonsterDisplay, fontSize = 20.sp), modifier = Modifier.weight(1f), maxLines = 1)
            Box(Modifier.width(72.dp), contentAlignment = Alignment.CenterEnd) {
                Text("${restingBpm?.toString() ?: "--"} bpm", style = PremiumType.Body.merge(Tabular).copy(color = Premium.TextPrimary), maxLines = 1)
            }
            Text("\u203A", style = PremiumType.NumberSmall.copy(color = Premium.TextMuted), modifier = Modifier.padding(start = 8.dp))
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.phonographGlyph() {
    val w = size.width; val h = size.height
    val brass = Color(0xFFC9A24A)
    drawRoundRect(Color(0xFF5A3A24), Offset(w * 0.1f, h * 0.68f), Size(w * 0.8f, h * 0.24f), CornerRadius(4f))
    drawOval(Color(0xFF111116), Offset(w * 0.18f, h * 0.58f), Size(w * 0.5f, h * 0.14f))
    val horn = androidx.compose.ui.graphics.Path().apply {
        moveTo(w * 0.5f, h * 0.62f); lineTo(w * 0.62f, h * 0.38f); lineTo(w * 0.95f, h * 0.08f); lineTo(w * 0.98f, h * 0.42f); lineTo(w * 0.66f, h * 0.46f); close()
    }
    drawPath(horn, brass)
    drawLine(brass, Offset(w * 0.5f, h * 0.62f), Offset(w * 0.6f, h * 0.44f), 2.5f)
}

/** What the screen reads once per frame (RP-8): a plain holder, never Compose state written per audio chunk. */
class PlayerClock(val position: () -> Double, val buffered: () -> Double, val pulse: () -> Float, val spin: () -> Float)

/**
 * The Heartbeat Requiem screen (spec requiem-player-fixes). The player lives in RequiemHub, so leaving pauses and
 * coming back resumes from the same spot.
 */
@Composable
fun RequiemScreen(onBack: () -> Unit, vm: RequiemV2ViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val ui by vm.ui.collectAsState()
    val mode by vm.mode.collectAsState()
    val genre by vm.genre.collectAsState()
    val haunt by vm.haunt.collectAsState()
    val note by vm.note.collectAsState()
    val export by vm.export.collectAsState()
    val ended by vm.ended.collectAsState()
    val doctor by vm.doctorLine.collectAsState()
    val caption by vm.caption.collectAsState()
    val still = rememberRequiemStill()
    val grant = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        (context as? android.app.Activity)?.let { vm.requestSamsung(it) } ?: vm.refresh()
    }
    LaunchedEffect(Unit) { vm.refresh() }
    DisposableEffect(Unit) { onDispose { vm.onLeave() } }

    // One frame clock (RP-8): a single long state read only in draw, 60 fps (30 on battery saver), only while resumed.
    val frame = remember { mutableLongStateOf(0L) }
    val spin = remember { SpinState() }
    val owner = LocalLifecycleOwner.current
    val playing = mode != V2Mode.IDLE
    val power = remember { context.getSystemService(PowerManager::class.java) }
    LaunchedEffect(playing, still) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var last = 0L; var quiet = 0
            while (isActive) {
                val saver = power?.isPowerSaveMode == true
                if (still) { delay(500); frame.longValue = System.nanoTime(); continue }
                val step = if (saver) 33_000_000L else 16_000_000L
                withFrameNanos { now ->
                    if (now - last >= step) { last = now; spin.step(now, playing, still || saver); frame.longValue = now }
                }
                // Paused and the spin has stopped: slow down to a few frames a second.
                if (!playing) { if (++quiet > 30) delay(250) } else quiet = 0
            }
        }
    }

    val (labelFont, titleFont) = remember { vm.fonts() }
    val clock = remember(vm) { PlayerClock({ vm.positionSec() }, { vm.bufferedSec() }, { vm.beatClock?.pulse() ?: 0f }, { spin.angle }) }
    RequiemScreenContent(
        ui = ui, mode = mode, genre = genre, haunt = haunt, note = note, export = export, still = still,
        caption = caption, frame = { frame.longValue }, clock = clock,
        end = if (ended) vm.endInfo()?.copy(doctor = doctor) else null,
        labelFont = labelFont, titleFont = titleFont,
        onBack = { vm.onLeave(); onBack() },
        onToggle = { vm.toggle() }, onSeek = { vm.seekTo(it) }, onSkip = { vm.skip(it) },
        onGenre = { vm.setGenre(it) }, onHaunt = { vm.setHaunt(it) },
        onExport = { vm.exportVideo { context.startActivity(it) } },
        onDemo = { vm.useDemoNight() },
        onGrant = {
            if (HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE) grant.launch(NightReader.PERMISSIONS)
            else (context as? android.app.Activity)?.let { vm.requestSamsung(it) }
        }
    )
}

/** The stateless screen, so every state has a preview (RP-9). */
@Composable
fun RequiemScreenContent(
    ui: RequiemUi, mode: V2Mode, genre: Genre, haunt: Boolean, note: String?, export: ExportUi?, still: Boolean,
    caption: String?, frame: () -> Long, clock: PlayerClock,
    end: EndInfo?, labelFont: android.graphics.Typeface?, titleFont: android.graphics.Typeface?,
    onBack: () -> Unit, onToggle: () -> Unit, onSeek: (Double) -> Unit, onSkip: (Double) -> Unit,
    onGenre: (Genre) -> Unit, onHaunt: (Boolean) -> Unit, onExport: () -> Unit, onDemo: () -> Unit, onGrant: () -> Unit,
    dragPreview: Double? = null
) {
    val total = HeartMusic.PIECE_SECONDS.toDouble()
    Column(
        Modifier.fillMaxSize().background(Color(0xFF0B0812)).verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
            // Room for the floating bar and the system navigation, so the notes under the export never hide behind them.
            .navigationBarsPadding()
            .padding(com.watchage.ui.components.LocalBottomBarPadding.current),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.semantics { contentDescription = "Back" }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Premium.TextPrimary)
            }
            Text("Heartbeat Requiem", style = PremiumType.CardTitle.copy(fontFamily = MonsterDisplay, fontSize = 24.sp))
        }
        // The one graph (RP-2): phonograph, graveyard and the needle line, which pulses on each lub-dub. Fixed aspect.
        val sceneMod = Modifier.fillMaxWidth().aspectRatio(0.9f).clip(RoundedCornerShape(16.dp)).testTag("requiem_scene")
        val a = (ui as? RequiemUi.Ready)?.analysis
        if (a != null) {
            val input = remember(a) { SceneInput(a, 0f, 0f, still, labelFont, titleFont, showProgress = false) }
            Canvas(sceneMod.semantics { contentDescription = RequiemText.describe(a, java.time.ZoneId.systemDefault()) }) {
                val now = frame()
                input.progress = (clock.position() / total).toFloat().coerceIn(0f, 1f)
                input.timeSec = (now / 1_000_000_000.0).toFloat() % 3600f
                input.reduced = still; input.end = end
                input.pulse = if (still) 0f else clock.pulse()
                input.spinDeg = clock.spin()
                drawRequiemScene(input)
            }
        } else {
            Box(sceneMod.background(Color(0xFF141022)), contentAlignment = Alignment.Center) {
                when (ui) {
                    RequiemUi.Loading -> Text("Listening for last night\u2026", style = PremiumType.Body)
                    RequiemUi.Unavailable -> Text("Neither Samsung Health nor Health Connect is on this phone, so there is nothing to play.", style = PremiumType.Body, modifier = Modifier.padding(16.dp))
                    RequiemUi.Empty -> Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("No night recorded yet", style = PremiumType.Body.copy(color = Premium.TextPrimary))
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(onClick = onDemo, modifier = Modifier.heightIn(min = 48.dp)) { Text("Try the demo night", color = Premium.TextPrimary) }
                    }
                    RequiemUi.NeedsAccess -> Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("To score last night I need to read heart rate and sleep from Samsung Health or Health Connect.", style = PremiumType.Body)
                        Spacer(Modifier.height(10.dp))
                        Button(onClick = onGrant) { Text("Let it listen") }
                    }
                    else -> Unit
                }
            }
        }
        Text(
            if (mode == V2Mode.CONNECTING) "Tuning the night\u2026" else caption ?: " ",
            style = PremiumType.Caption.merge(Tabular), maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().height(20.dp)
        )
        PlayerBar(enabled = ui is RequiemUi.Ready, playing = mode != V2Mode.IDLE, total = total, frame = frame, clock = clock,
            onToggle = onToggle, onSeek = onSeek, onSkip = onSkip, dragPreview = dragPreview)
        // Genre chips: the name only (RP-3).
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Genre.entries.forEach { g ->
                val sel = g == genre
                Box(
                    Modifier.clip(RoundedCornerShape(14.dp))
                        .background(if (sel) Premium.Lamp.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.06f))
                        .border(1.dp, if (sel) Premium.Lamp else Color.White.copy(alpha = 0.15f), RoundedCornerShape(14.dp))
                        .clickable { onGenre(g) }.semantics { role = Role.RadioButton }
                        .height(48.dp).padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center
                ) { Text(g.title, color = Premium.TextPrimary, fontSize = 13.sp, fontFamily = LabNotes) }
            }
        }
        Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Haunt layer", style = PremiumType.Body)
            Switch(checked = haunt, onCheckedChange = onHaunt)
        }
        ExportArea(export, enabled = ui is RequiemUi.Ready, onExport = onExport)
        // A fixed two-line slot for notes, so they never push anything down.
        Text(note ?: " ", style = PremiumType.Small, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().height(36.dp))
        Text("Music generated by Google Lyria RealTime (experimental). AI music is watermarked. The heartbeat is made on this phone.", style = PremiumType.Small)
        Spacer(Modifier.height(8.dp))
    }
}

private fun clockText(sec: Double): String { val s = sec.coerceAtLeast(0.0).roundToInt(); return "%d:%02d".format(s / 60, s % 60) }

/**
 * The music-app player (RP-7): seek bar with a buffered track and a draggable thumb (bigger while dragging, with a
 * time bubble), elapsed and remaining time, back 10 s, play/pause, forward 10 s. Fixed height.
 */
@Composable
private fun PlayerBar(
    enabled: Boolean, playing: Boolean, total: Double, frame: () -> Long, clock: PlayerClock,
    onToggle: () -> Unit, onSeek: (Double) -> Unit, onSkip: (Double) -> Unit, dragPreview: Double? = null
) {
    var dragging by remember { mutableStateOf(dragPreview != null) }
    var dragSec by remember { mutableFloatStateOf(dragPreview?.toFloat() ?: 0f) }
    var times by remember { mutableStateOf(0 to 0) }      // whole seconds shown, so text recomposes once a second
    LaunchedEffect(Unit) {
        while (isActive) {
            val p = clock.position().roundToInt()
            val t = p to (total.roundToInt() - p)
            if (t != times) times = t
            delay(200)
        }
    }
    val density = LocalDensity.current
    Column(Modifier.fillMaxWidth().height(PLAYER_HEIGHT), verticalArrangement = Arrangement.Center) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(48.dp)) {
            val wPx = with(density) { maxWidth.toPx() }
            fun secAt(x: Float) = (x / wPx).coerceIn(0f, 1f) * total.toFloat()
            fun clampBuf(s: Float) = s.coerceAtMost(clock.buffered().toFloat())
            Canvas(
                Modifier.fillMaxSize().testTag("requiem_seek")
                    .semantics {
                        contentDescription = "Seek. ${clockText(clock.position())} of ${clockText(total)}"
                        progressBarRangeInfo = ProgressBarRangeInfo(clock.position().toFloat(), 0f..total.toFloat(), steps = (total / 5).toInt() - 1)
                        setProgress { v -> onSeek(clampBuf(v).toDouble()); true }
                        customActions = listOf(
                            CustomAccessibilityAction("Back 5 seconds") { onSkip(-5.0); true },
                            CustomAccessibilityAction("Forward 5 seconds") { onSkip(5.0); true }
                        )
                    }
                    .pointerInput(enabled) {
                        if (!enabled) return@pointerInput
                        detectTapGestures { o -> onSeek(clampBuf(secAt(o.x)).toDouble()) }
                    }
                    .pointerInput(enabled) {
                        if (!enabled) return@pointerInput
                        detectHorizontalDragGestures(
                            onDragStart = { o -> dragging = true; dragSec = clampBuf(secAt(o.x)) },
                            onDragEnd = { dragging = false; onSeek(dragSec.toDouble()) },
                            onDragCancel = { dragging = false },
                            onHorizontalDrag = { ch, _ -> ch.consume(); dragSec = clampBuf(secAt(ch.position.x)) }
                        )
                    }
            ) {
                frame()
                val y = size.height / 2; val h = 4.dp.toPx()
                val pos = if (dragging) dragSec / total.toFloat() else (clock.position() / total).toFloat().coerceIn(0f, 1f)
                val buf = (clock.buffered() / total).toFloat().coerceIn(0f, 1f)
                val r = CornerRadius(h / 2)
                drawRoundRect(Color.White.copy(alpha = 0.12f), Offset(0f, y - h / 2), Size(size.width, h), r)
                drawRoundRect(Color.White.copy(alpha = 0.32f), Offset(0f, y - h / 2), Size(size.width * buf, h), r)   // buffered
                drawRoundRect(Premium.Lamp, Offset(0f, y - h / 2), Size(size.width * pos, h), r)
                drawCircle(Premium.Lamp, if (dragging) 10.dp.toPx() else 6.dp.toPx(), Offset(size.width * pos, y))
            }
            if (dragging) {
                // The target time in a small bubble over the thumb.
                val x = with(density) { ((dragSec / total.toFloat()) * wPx).toDp() } - 24.dp
                Box(Modifier.offset(x = x, y = (-30).dp).width(48.dp).height(24.dp).clip(RoundedCornerShape(8.dp)).background(Premium.Lamp), contentAlignment = Alignment.Center) {
                    Text(clockText(dragSec.toDouble()), color = Premium.Void, fontSize = 12.sp, style = Tabular)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(clockText(times.first.toDouble()), style = PremiumType.Small.merge(Tabular))
            Text("-" + clockText(times.second.toDouble()), style = PremiumType.Small.merge(Tabular))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onSkip(-10.0) }, enabled = enabled, modifier = Modifier.size(56.dp).semantics { contentDescription = "Back 10 seconds" }) {
                Icon(Icons.Filled.Replay10, null, tint = Premium.TextPrimary, modifier = Modifier.size(30.dp))
            }
            Spacer(Modifier.width(20.dp))
            Box(
                Modifier.size(64.dp).clip(CircleShape).background(if (enabled) Premium.Lamp else Premium.CardEdge)
                    .clickable(enabled = enabled, onClick = onToggle).testTag("requiem_play")
                    .semantics { role = Role.Button; contentDescription = if (playing) "Pause" else "Play" },
                contentAlignment = Alignment.Center
            ) { Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, null, tint = Premium.Void, modifier = Modifier.size(36.dp)) }
            Spacer(Modifier.width(20.dp))
            IconButton(onClick = { onSkip(10.0) }, enabled = enabled, modifier = Modifier.size(56.dp).semantics { contentDescription = "Forward 10 seconds" }) {
                Icon(Icons.Filled.Forward10, null, tint = Premium.TextPrimary, modifier = Modifier.size(30.dp))
            }
        }
    }
}

/** Export MP4 and its one progress number (RP-5), in a fixed-height area. */
@Composable
private fun ExportArea(export: ExportUi?, enabled: Boolean, onExport: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(EXPORT_HEIGHT), contentAlignment = Alignment.CenterStart) {
        if (export == null) {
            OutlinedButton(onClick = onExport, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp).testTag("requiem_export")) {
                Text("Export MP4", color = Premium.TextPrimary)
            }
        } else {
            Column(Modifier.fillMaxWidth().semantics { contentDescription = "${export.stage}, ${export.percent} percent" }) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(export.stage, style = PremiumType.Body.copy(color = Premium.TextPrimary))
                    Text("${export.percent}%", style = PremiumType.Body.merge(Tabular).copy(color = Premium.TextPrimary))
                }
                Spacer(Modifier.height(6.dp))
                Canvas(Modifier.fillMaxWidth().height(6.dp)) {
                    drawRoundRect(Color.White.copy(alpha = 0.12f), cornerRadius = CornerRadius(3.dp.toPx()))
                    drawRoundRect(Premium.Lamp, size = Size(size.width * export.percent / 100f, size.height), cornerRadius = CornerRadius(3.dp.toPx()))
                }
            }
        }
    }
}

// ----------------------------------------------------------------------------------------- previews

private fun previewClock(pos: Double, buf: Double = 90.0, spin: Float = 0f) = PlayerClock({ pos }, { buf }, { 0.7f }, { spin })

@Composable
private fun ScreenPreview(mode: V2Mode, pos: Double, buf: Double = 90.0, export: ExportUi? = null, note: String? = null, still: Boolean = false, drag: Double? = null, spin: Float = 0f) =
    RequiemScreenContent(
        RequiemUi.Ready(DemoNight.spiky), mode, Genre.JAZZ, true, note, export, still,
        "Tempo follows your heart: 56 bpm resting, peaked at 94", { 0L }, previewClock(pos, buf, spin),
        null, null, null, {}, {}, {}, {}, {}, {}, {}, {}, {}, dragPreview = drag
    )

@Preview(name = "Player idle", widthDp = 380, heightDp = 1000, showBackground = true, backgroundColor = 0xFF000000)
@Composable private fun PreviewIdle() = ScreenPreview(V2Mode.IDLE, 0.0)

@Preview(name = "Player playing", widthDp = 380, heightDp = 1000, showBackground = true, backgroundColor = 0xFF000000)
@Composable private fun PreviewPlaying() = ScreenPreview(V2Mode.REPLAY, 31.0, spin = 40f)

@Preview(name = "Player buffering (first play while composing)", widthDp = 380, heightDp = 1000, showBackground = true, backgroundColor = 0xFF000000)
@Composable private fun PreviewBuffering() = ScreenPreview(V2Mode.LIVE, 12.0, buf = 27.0)

@Preview(name = "Player dragging the thumb", widthDp = 380, heightDp = 1000, showBackground = true, backgroundColor = 0xFF000000)
@Composable private fun PreviewDragging() = ScreenPreview(V2Mode.REPLAY, 20.0, drag = 55.0)

@Preview(name = "Export: composing", widthDp = 380, heightDp = 1000, showBackground = true, backgroundColor = 0xFF000000)
@Composable private fun PreviewExportCompose() = ScreenPreview(V2Mode.IDLE, 0.0, export = ExportUi("Composing music", 24, false), note = "Composing your night (about 1.5 min), then building the video.")

@Preview(name = "Export: mixing", widthDp = 380, heightDp = 1000, showBackground = true, backgroundColor = 0xFF000000)
@Composable private fun PreviewExportMix() = ScreenPreview(V2Mode.IDLE, 0.0, export = ExportUi("Mixing heartbeat", 64, false))

@Preview(name = "Export: rendering", widthDp = 380, heightDp = 1000, showBackground = true, backgroundColor = 0xFF000000)
@Composable private fun PreviewExportRender() = ScreenPreview(V2Mode.IDLE, 0.0, export = ExportUi("Rendering video", 88, true))

@Preview(name = "Spin 0", widthDp = 380, heightDp = 1000, showBackground = true, backgroundColor = 0xFF000000)
@Composable private fun PreviewSpin0() = ScreenPreview(V2Mode.REPLAY, 30.0, spin = 0f)

@Preview(name = "Spin 90", widthDp = 380, heightDp = 1000, showBackground = true, backgroundColor = 0xFF000000)
@Composable private fun PreviewSpin90() = ScreenPreview(V2Mode.REPLAY, 30.0, spin = 90f)

@Preview(name = "Spin 180", widthDp = 380, heightDp = 1000, showBackground = true, backgroundColor = 0xFF000000)
@Composable private fun PreviewSpin180() = ScreenPreview(V2Mode.REPLAY, 30.0, spin = 180f)

@Preview(name = "Spin 270", widthDp = 380, heightDp = 1000, showBackground = true, backgroundColor = 0xFF000000)
@Composable private fun PreviewSpin270() = ScreenPreview(V2Mode.REPLAY, 30.0, spin = 270f)

@Preview(name = "Reduced motion", widthDp = 380, heightDp = 1000, showBackground = true, backgroundColor = 0xFF000000)
@Composable private fun PreviewReduced() = ScreenPreview(V2Mode.REPLAY, 45.0, still = true)

@Preview(name = "Trends doorway card", widthDp = 380, showBackground = true, backgroundColor = 0xFF000000)
@Composable private fun PreviewDoorway() = Box(Modifier.padding(16.dp)) { RequiemDoorwayContent(56) {} }
