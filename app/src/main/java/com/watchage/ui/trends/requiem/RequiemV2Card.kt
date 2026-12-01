package com.watchage.ui.trends.requiem

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.hilt.navigation.compose.hiltViewModel
import com.watchage.core.night.Genre
import com.watchage.core.night.NightAnalysis
import com.watchage.core.night.RequiemV2
import com.watchage.requiem.DemoNight
import com.watchage.requiem.NightReader
import com.watchage.requiem.RequiemText
import com.watchage.requiem.v2.EndInfo
import com.watchage.requiem.v2.RequiemSceneModel
import com.watchage.requiem.v2.SceneInput
import com.watchage.requiem.v2.drawRequiemScene
import com.watchage.ui.components.GlassCard
import com.watchage.ui.theme.LabNotes
import com.watchage.ui.theme.MonsterDisplay
import com.watchage.ui.theme.Premium
import com.watchage.ui.theme.PremiumType
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.time.ZoneId

/** The v2 "Heartbeat Requiem" card on Trends (spec heartbeat-requiem-v2). Replaces the v1 card; v1's synth is the offline fallback. */
@Composable
fun RequiemV2Card(vm: RequiemV2ViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val ui by vm.ui.collectAsState()
    val mode by vm.mode.collectAsState()
    val genre by vm.genre.collectAsState()
    val haunt by vm.haunt.collectAsState()
    val haptics by vm.haptics.collectAsState()
    val note by vm.note.collectAsState()
    val exporting by vm.exporting.collectAsState()
    val ended by vm.ended.collectAsState()
    val doctor by vm.doctorLine.collectAsState()
    val still = rememberRequiemStill()
    val progress = remember { mutableFloatStateOf(0f) }
    val timeSec = remember { mutableFloatStateOf(0f) }
    val grant = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        (context as? android.app.Activity)?.let { vm.requestSamsung(it) } ?: vm.refresh()
    }

    LaunchedEffect(Unit) { vm.refresh() }
    // The session stops when the card leaves the screen (HRV2-4).
    DisposableEffect(Unit) { onDispose { vm.stop() } }

    val active = mode != V2Mode.IDLE
    // Frame clock: smooth normally, once a second under reduced motion.
    LaunchedEffect(active, still) {
        while (active && isActive) {
            progress.floatValue = vm.progress()
            timeSec.floatValue += if (still) 1f else 0.016f
            if (still) delay(1000) else withFrameNanos { }
        }
        progress.floatValue = vm.progress()
    }
    // Phone haptics: a soft double tick at the night's heart rate. Off under reduced motion (HRV2-5).
    LaunchedEffect(active, haptics, still) {
        if (!active || !haptics || still || mode == V2Mode.CONNECTING) return@LaunchedEffect
        val vib = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return@LaunchedEffect
        while (isActive) {
            val hr = vm.hrAt(progress.floatValue).coerceIn(40.0, 140.0)
            runCatching { vib.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 18, 70, 12), intArrayOf(0, 90, 0, 60), -1)) }
            delay((60_000 / hr).toLong())
        }
    }

    val (labelFont, titleFont) = remember { vm.fonts() }
    RequiemV2Content(
        ui = ui, mode = mode, genre = genre, haunt = haunt, haptics = haptics, note = note, exporting = exporting,
        still = still, progress = { progress.floatValue }, timeSec = { timeSec.floatValue },
        end = if (ended) vm.endInfo()?.copy(doctor = doctor) else null,
        labelFont = labelFont, titleFont = titleFont,
        onToggle = { vm.toggle() },
        onGenre = { vm.setGenre(it) }, onHaunt = { vm.setHaunt(it) }, onHaptics = { vm.setHaptics(it) },
        onShareAudio = { vm.shareAudio { context.startActivity(it) } },
        onShareVideo = { vm.shareVideo { context.startActivity(it) } },
        onGrant = {
            if (HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE) grant.launch(NightReader.PERMISSIONS)
            else (context as? android.app.Activity)?.let { vm.requestSamsung(it) }
        }
    )
}

/** The stateless card, so every state has a preview (HRV2-8). */
@Composable
fun RequiemV2Content(
    ui: RequiemUi,
    mode: V2Mode,
    genre: Genre,
    haunt: Boolean,
    haptics: Boolean,
    note: String?,
    exporting: Float?,
    still: Boolean,
    progress: () -> Float,
    timeSec: () -> Float,
    end: EndInfo?,
    labelFont: android.graphics.Typeface?,
    titleFont: android.graphics.Typeface?,
    onToggle: () -> Unit,
    onGenre: (Genre) -> Unit,
    onHaunt: (Boolean) -> Unit,
    onHaptics: (Boolean) -> Unit,
    onShareAudio: () -> Unit,
    onShareVideo: () -> Unit,
    onGrant: () -> Unit
) {
    GlassCard(Modifier.fillMaxWidth()) {
        Text("Heartbeat Requiem", style = PremiumType.CardTitle.copy(fontFamily = MonsterDisplay, fontSize = 24.sp))
        Text(RequiemText.SUBTITLE, style = PremiumType.Caption)
        Spacer(Modifier.height(10.dp))
        when (ui) {
            RequiemUi.Loading -> Text("Listening for last night\u2026", style = PremiumType.Body)
            RequiemUi.Unavailable -> Text("Neither Samsung Health nor Health Connect is on this phone, so there is nothing to play.", style = PremiumType.Body)
            RequiemUi.Empty -> Text(RequiemText.EMPTY, style = PremiumType.Body)
            RequiemUi.NeedsAccess -> {
                Text("To score last night I need to read your sleep and heart rate from Samsung Health or Health Connect. Nothing leaves your phone but short music prompts.", style = PremiumType.Body)
                Spacer(Modifier.height(10.dp))
                Button(onClick = onGrant) { Text("Let it listen") }
            }
            is RequiemUi.Ready -> ReadyV2(
                ui.analysis, mode, genre, haunt, haptics, note, exporting, still, progress, timeSec, end, labelFont, titleFont,
                onToggle, onGenre, onHaunt, onHaptics, onShareAudio, onShareVideo
            )
        }
    }
}

@Composable
private fun ReadyV2(
    a: NightAnalysis, mode: V2Mode, genre: Genre, haunt: Boolean, haptics: Boolean, note: String?, exporting: Float?, still: Boolean,
    progress: () -> Float, timeSec: () -> Float, end: EndInfo?, labelFont: android.graphics.Typeface?, titleFont: android.graphics.Typeface?,
    onToggle: () -> Unit, onGenre: (Genre) -> Unit, onHaunt: (Boolean) -> Unit, onHaptics: (Boolean) -> Unit,
    onShareAudio: () -> Unit, onShareVideo: () -> Unit
) {
    val zone = remember { ZoneId.systemDefault() }
    val description = remember(a) { RequiemText.describe(a, zone) }
    // The scene reads progress and time while drawing, so Trends does not recompose every frame.
    Canvas(
        Modifier.fillMaxWidth().aspectRatio(0.8f).clip(RoundedCornerShape(16.dp)).semantics { contentDescription = description }
    ) {
        drawRequiemScene(SceneInput(a, progress(), timeSec(), still, labelFont, titleFont, end))
    }
    Spacer(Modifier.height(8.dp))
    if (mode == V2Mode.CONNECTING) Text("Tuning the night\u2026", style = PremiumType.Body)
    Text("${RequiemText.day(a, zone)}  \u00B7  ${RequiemText.duration(a.durationMs)}  \u00B7  baseline ${a.baselineBpm.toInt()} bpm", style = PremiumType.Caption)
    Text(RequiemText.comment(a, zone), style = PremiumType.Caption)
    Spacer(Modifier.height(10.dp))

    // genre picker
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Genre.entries.forEach { g ->
            val sel = g == genre
            Column(
                Modifier.clip(RoundedCornerShape(14.dp))
                    .background(if (sel) Premium.Lamp.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.06f))
                    .border(1.dp, if (sel) Premium.Lamp else Color.White.copy(alpha = 0.15f), RoundedCornerShape(14.dp))
                    .clickable { onGenre(g) }.padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(g.title, color = Premium.TextPrimary, fontSize = 13.sp, fontFamily = LabNotes)
                if (g.calm) Text("Wind down", color = Premium.TextSecondary, fontSize = 10.sp, fontFamily = LabNotes)
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    SwitchRow("Haunt layer", haunt, onHaunt)
    SwitchRow("Heartbeat haptics", haptics && !still, onHaptics, enabled = !still)
    Spacer(Modifier.height(8.dp))

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onToggle, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (mode == V2Mode.IDLE) "Play" else "Stop") }
        OutlinedButton(onClick = onShareAudio, modifier = Modifier.heightIn(min = 48.dp)) { Text("Share audio", color = Premium.TextPrimary) }
        OutlinedButton(onClick = onShareVideo, enabled = exporting == null, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(if (exporting == null) "Share video" else "${(exporting * 100).toInt()}%", color = Premium.TextPrimary)
        }
    }
    if (note != null) { Spacer(Modifier.height(6.dp)); Text(note, style = PremiumType.Small) }
    Spacer(Modifier.height(8.dp))
    Text("Music generated by Google Lyria RealTime (experimental). AI music is watermarked.", style = PremiumType.Small)
}

@Composable
private fun SwitchRow(label: String, on: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = PremiumType.Body)
        Switch(checked = on, onCheckedChange = onChange, enabled = enabled)
    }
}

// ----------------------------------------------------------------------------------------- previews

@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun PreviewPicker() = RequiemV2Content(
    RequiemUi.Ready(DemoNight.spiky), V2Mode.IDLE, Genre.JAZZ, true, true, null, null, false, { 0f }, { 0f }, null, null, null,
    {}, {}, {}, {}, {}, {}, {}
)

@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun PreviewPlayingDeep() = RequiemV2Content(
    RequiemUi.Ready(DemoNight.spiky), V2Mode.LIVE, Genre.LOFI, true, true, null, null, false, { 0.2f }, { 3f }, null, null, null,
    {}, {}, {}, {}, {}, {}, {}
)

@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun PreviewSpikeGhost() {
    val a = DemoNight.spiky
    val m = com.watchage.requiem.RequiemShape.markers(a).firstOrNull() ?: 0.5f
    RequiemV2Content(RequiemUi.Ready(a), V2Mode.LIVE, Genre.SYNTH, true, true, null, null, false, { m + 0.02f }, { 5f }, null, null, null, {}, {}, {}, {}, {}, {}, {})
}

@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun PreviewEndFrame() = RequiemV2Content(
    RequiemUi.Ready(DemoNight.spiky), V2Mode.IDLE, Genre.PIANO, true, true, null, null, false, { 1f }, { 0f },
    EndInfo(Genre.PIANO.title, RequiemSceneModel.worst(DemoNight.spiky), "You slept like a polite corpse. Mostly."), null, null,
    {}, {}, {}, {}, {}, {}, {}
)

@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun PreviewReducedMotion() = RequiemV2Content(
    RequiemUi.Ready(DemoNight.spiky), V2Mode.LIVE, Genre.RAAG, true, false, null, null, true, { 0.45f }, { 0f }, null, null, null,
    {}, {}, {}, {}, {}, {}, {}
)

private val unusedPiece = RequiemV2.PIECE_SECONDS
