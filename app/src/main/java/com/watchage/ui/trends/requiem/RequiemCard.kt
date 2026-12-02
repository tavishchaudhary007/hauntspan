package com.watchage.ui.trends.requiem

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.withFrameNanos
import androidx.health.connect.client.PermissionController
import androidx.hilt.navigation.compose.hiltViewModel
import com.watchage.core.night.NightAnalysis
import com.watchage.core.night.SleepStageKind
import com.watchage.requiem.DemoNight
import com.watchage.requiem.NightReader
import com.watchage.requiem.RequiemConstants
import com.watchage.requiem.RequiemShape
import com.watchage.requiem.RequiemText
import com.watchage.ui.components.HauntedCard
import com.watchage.ui.theme.Premium
import com.watchage.ui.theme.PremiumType
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.time.ZoneId

private val GhostGreen = Color(0xFF7CFFB2)
private val GhostCyan = Color(0xFF4FE3FF)
private val DeepBand = Color(0xFF6C4BD8)
private val RemBand = Color(0xFF4FE3FF)
private val AwakeBand = Color(0xFFFFB547)
private const val CURVE_POINTS = 160

/** The "Heartbeat Requiem" card on Trends, below the Stitched Monster (spec heartbeat-requiem HR-3). */
@Composable
fun RequiemCard(viewModel: RequiemViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val ui by viewModel.ui.collectAsState()
    val playing by viewModel.playing.collectAsState()
    val busy by viewModel.busy.collectAsState()
    val note by viewModel.note.collectAsState()
    val still = rememberRequiemStill()
    val progress = remember { mutableFloatStateOf(0f) }
    val grant = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        // Health Connect answered; ask Samsung Health next (it reads again afterwards).
        (context as? android.app.Activity)?.let { viewModel.requestSamsung(it) } ?: viewModel.refresh()
    }

    LaunchedEffect(Unit) { viewModel.refresh() }
    // The music stops when the card leaves the screen.
    DisposableEffect(Unit) { onDispose { viewModel.pause() } }
    // One frame clock for the playhead. Under reduced motion it steps once a second instead.
    LaunchedEffect(playing, still) {
        while (playing && isActive) {
            progress.floatValue = viewModel.progress()
            if (still) delay(1000) else withFrameNanos { }
        }
        progress.floatValue = viewModel.progress()
    }

    RequiemContent(
        ui = ui, playing = playing, busy = busy, note = note, still = still,
        progress = { progress.floatValue },
        onPlay = { viewModel.togglePlay() },
        onRestart = { viewModel.restart(); progress.floatValue = 0f },
        onSave = { viewModel.save() },
        onShare = { viewModel.share { context.startActivity(it) } },
        onGrant = {
            if (androidx.health.connect.client.HealthConnectClient.getSdkStatus(context) == androidx.health.connect.client.HealthConnectClient.SDK_AVAILABLE) {
                grant.launch(NightReader.PERMISSIONS)
            } else {
                (context as? android.app.Activity)?.let { viewModel.requestSamsung(it) }
            }
        }
    )
}

/** The stateless card, so every state has a preview (HR-6.3). [progress] is read while drawing. */
@Composable
fun RequiemContent(
    ui: RequiemUi,
    playing: Boolean,
    busy: Boolean,
    note: String?,
    still: Boolean,
    progress: () -> Float,
    onPlay: () -> Unit,
    onRestart: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onGrant: () -> Unit
) {
    HauntedCard(Modifier.fillMaxWidth()) {
        Text("Heartbeat Requiem", style = PremiumType.CardTitle)
        Text(RequiemText.SUBTITLE, style = PremiumType.Caption)
        Spacer(Modifier.height(10.dp))
        when (ui) {
            RequiemUi.Loading -> Text("Listening for last night…", style = PremiumType.Body)
            RequiemUi.Unavailable -> Text("Neither Samsung Health nor Health Connect is on this phone, so the organ has nothing to play.", style = PremiumType.Body)
            RequiemUi.Empty -> Text(RequiemText.EMPTY, style = PremiumType.Body)
            RequiemUi.NeedsAccess -> {
                Text(
                    "The organ needs to read last night's sleep and heart rate from Samsung Health or Health Connect. Nothing leaves your phone.",
                    style = PremiumType.Body
                )
                Spacer(Modifier.height(10.dp))
                Button(onClick = onGrant, colors = lampColors()) { Text("Let the organ listen") }
            }
            is RequiemUi.Ready -> ReadyBody(ui.analysis, playing, busy, note, still, progress, onPlay, onRestart, onSave, onShare)
        }
    }
}

@Composable
private fun lampColors() = ButtonDefaults.buttonColors(containerColor = Premium.Lamp, contentColor = Premium.Void)

@Composable
private fun ReadyBody(
    a: NightAnalysis,
    playing: Boolean,
    busy: Boolean,
    note: String?,
    still: Boolean,
    progress: () -> Float,
    onPlay: () -> Unit,
    onRestart: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit
) {
    val zone = remember { ZoneId.systemDefault() }
    val description = remember(a) { RequiemText.describe(a, zone) }
    Player(a, still, progress, Modifier.semantics { contentDescription = description })
    Spacer(Modifier.height(10.dp))
    Text("${RequiemText.day(a, zone)}  ·  ${RequiemText.duration(a.durationMs)}", style = PremiumType.Body)
    Text("Baseline ${a.baselineBpm.toInt()} bpm  ·  ${a.spikes.size} ${if (a.spikes.size == 1) "spike" else "spikes"}", style = PremiumType.Body)
    Spacer(Modifier.height(8.dp))
    Text(RequiemText.comment(a, zone), style = PremiumType.CardTitle.copy(fontSize = PremiumType.Caption.fontSize, lineHeight = PremiumType.Caption.lineHeight))
    Spacer(Modifier.height(12.dp))
    if (busy) {
        Text("Tuning the organ…", style = PremiumType.Body)
        Spacer(Modifier.height(8.dp))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onPlay, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp), colors = lampColors()) {
            Text(if (playing) "Pause" else "Play")
        }
        OutlinedButton(onClick = onRestart, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("Restart", color = Premium.TextPrimary)
        }
    }
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onSave, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text("Save", color = Premium.TextPrimary) }
        OutlinedButton(onClick = onShare, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text("Share", color = Premium.TextPrimary) }
    }
    if (note != null) {
        Spacer(Modifier.height(6.dp))
        Text(note, style = PremiumType.Small)
    }
}

/**
 * The night's heart rate as a ghostly green line over faint stage bands, with a playhead and a ghost
 * at each spike that flares as its stab plays (HR-3.2). The line, bands and ghosts are built once per
 * size; each frame only reads the playhead, so nothing is allocated while drawing.
 */
@Composable
private fun Player(a: NightAnalysis, still: Boolean, progress: () -> Float, modifier: Modifier = Modifier) {
    val curve = remember(a) { RequiemShape.curve(a, CURVE_POINTS) }
    val bands = remember(a) { RequiemShape.bands(a) }
    val markers = remember(a) { RequiemShape.markers(a) }
    val total = RequiemConstants.DURATION_S.toDouble()
    Spacer(
        modifier
            .fillMaxWidth()
            .height(140.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x66000000))
            .drawWithCache {
                val w = size.width; val h = size.height
                val pad = 10.dp.toPx()
                val top = 34.dp.toPx(); val bottom = h - 10.dp.toPx()
                val span = w - 2 * pad
                val line = Path().apply {
                    for (k in curve.indices) {
                        val x = pad + span * k / (curve.size - 1)
                        val y = bottom - (bottom - top) * curve[k]
                        if (k == 0) moveTo(x, y) else lineTo(x, y)
                    }
                }
                val r = 7.dp.toPx()
                val ghost = Path().apply {
                    moveTo(-r, 0f)
                    arcTo(Rect(-r, -r, r, r), 180f, 180f, false)
                    lineTo(r, r * 1.4f); lineTo(r * 0.5f, r * 1.1f); lineTo(0f, r * 1.4f); lineTo(-r * 0.5f, r * 1.1f); lineTo(-r, r * 1.4f)
                    close()
                }
                val glow = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val core = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val headLine = Stroke(width = 1.5.dp.toPx())
                val ghostY = 6.dp.toPx() + r
                onDrawBehind {
                    for (k in bands.indices) {
                        val b = bands[k]
                        val c = when (b.kind) {
                            SleepStageKind.DEEP -> DeepBand
                            SleepStageKind.REM -> RemBand
                            else -> AwakeBand
                        }
                        drawRect(c.copy(alpha = 0.16f), Offset(pad + span * b.from, 0f), Size(span * (b.to - b.from), h))
                    }
                    drawPath(line, GhostGreen.copy(alpha = 0.18f), style = glow)
                    drawPath(line, GhostGreen, style = core)
                    val p = progress().coerceIn(0f, 1f)
                    val seconds = p * total
                    for (m in markers.indices) {
                        val x = pad + span * markers[m]
                        val f = if (still) 0f else RequiemShape.flare(markers[m] * total, seconds)
                        if (f > 0f) {
                            drawCircle(GhostCyan.copy(alpha = 0.18f * f), r * (2.2f + 2f * f), Offset(x, ghostY))
                            drawCircle(GhostCyan.copy(alpha = 0.28f * f), r * (1.5f + 1f * f), Offset(x, ghostY))
                        }
                        scale(1f + 0.45f * f, Offset(x, ghostY)) {
                            translate(x, ghostY) {
                                drawPath(ghost, Color.White.copy(alpha = 0.55f + 0.45f * f))
                                drawCircle(Color(0xFF1B1021), r * 0.16f, Offset(-r * 0.36f, -r * 0.1f))
                                drawCircle(Color(0xFF1B1021), r * 0.16f, Offset(r * 0.36f, -r * 0.1f))
                            }
                        }
                    }
                    val hx = pad + span * p
                    drawLine(Color.White.copy(alpha = 0.9f), Offset(hx, 0f), Offset(hx, h), headLine.width)
                }
            }
    )
}

/** Same rule as the ray backdrop: animations off or battery saver on means a calm, still card. */
@Composable
internal fun rememberRequiemStill(): Boolean {
    val context = LocalContext.current
    var still by remember { mutableStateOf(requiemStill(context)) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) { still = requiemStill(context) }
        }
        context.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    return still
}

private fun requiemStill(context: Context): Boolean {
    val animOff = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)
    val powerSave = (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
    return animOff || powerSave
}

// ---------------------------------------------------------------- Previews (HR-6.3)

private val noop: () -> Unit = {}

@Composable
private fun Frame(content: @Composable () -> Unit) {
    Column(Modifier.background(Color(0xFF1B1021)).padding(16.dp)) { content() }
}

@Preview(name = "Calm night", widthDp = 380, heightDp = 560)
@Composable
private fun PreviewCalm() = Frame {
    RequiemContent(RequiemUi.Ready(DemoNight.calm), false, false, null, false, { 0.3f }, noop, noop, noop, noop, noop)
}

@Preview(name = "Spiky night", widthDp = 380, heightDp = 560)
@Composable
private fun PreviewSpiky() = Frame {
    RequiemContent(RequiemUi.Ready(DemoNight.spiky), false, false, null, false, { 0f }, noop, noop, noop, noop, noop)
}

@Preview(name = "No data", widthDp = 380, heightDp = 260)
@Composable
private fun PreviewNoData() = Frame {
    RequiemContent(RequiemUi.Empty, false, false, null, false, { 0f }, noop, noop, noop, noop, noop)
}

@Preview(name = "Needs access", widthDp = 380, heightDp = 260)
@Composable
private fun PreviewNeedsAccess() = Frame {
    RequiemContent(RequiemUi.NeedsAccess, false, false, null, false, { 0f }, noop, noop, noop, noop, noop)
}

@Preview(name = "Playing, a spike flaring", widthDp = 380, heightDp = 560)
@Composable
private fun PreviewPlaying() = Frame {
    val at = (RequiemShape.markers(DemoNight.spiky)[0] + 0.004f)
    RequiemContent(RequiemUi.Ready(DemoNight.spiky), true, false, null, false, { at }, noop, noop, noop, noop, noop)
}

@Preview(name = "Playing, reduced motion", widthDp = 380, heightDp = 560)
@Composable
private fun PreviewStill() = Frame {
    RequiemContent(RequiemUi.Ready(DemoNight.spiky), true, false, null, true, { 0.45f }, noop, noop, noop, noop, noop)
}
