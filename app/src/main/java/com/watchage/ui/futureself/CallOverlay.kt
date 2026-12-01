package com.watchage.ui.futureself

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchage.BuildConfig
import com.watchage.R
import com.watchage.futureself.LivePrompts
import com.watchage.futureself.Timeline
import com.watchage.futureself.TimelineLook
import com.watchage.ui.theme.LabNotes
import com.watchage.ui.theme.MonsterDisplay
import com.watchage.ui.theme.Premium
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val Panel = Color(0xFF1E1E1F)
private val Ring = Color(0xFF3A3A3C)
private val TextShadow = Shadow(Color.Black, Offset(0f, 2f), 10f)
private const val SELF_W = 104
private const val SELF_H = 140
private const val MARGIN = 16

/** The last bit of a caption, so two lines always show the newest words. */
internal fun captionTail(text: String, max: Int = 110): String =
    if (text.length <= max) text else "\u2026" + text.takeLast(max).substringAfter(' ', text.takeLast(max))

/**
 * The call controls, shared by the on-device call and the lab call (spec future-self-v2 FSV2-6): a
 * familiar video-call layout. Name "You · 70" in Metal Mania, the caption under it, the info line and
 * the timer; the A <-> B pill. Bottom: live captions (Special Elite, two lines), chips, the wellness or
 * likeness line, then Mute, Captions, Switch and the bat-wing End. A tap hides or shows the controls.
 * The self-view starts bottom right and can be dragged to any corner.
 */
@Composable
internal fun CallOverlay(
    name: String,
    look: TimelineLook?,
    looks: Map<Timeline, TimelineLook>,
    timeline: Timeline,
    available: List<Timeline>,
    timerLabel: String,
    captions: List<Caption>,
    captionsOn: Boolean,
    notice: String?,
    noticeRetry: (() -> Unit)?,
    smallNote: String?,
    disclaimer: String,
    barUi: FutureUi,
    cameraOn: Boolean,
    selfView: @Composable () -> Unit,
    actions: CallActions
) {
    var controls by remember { mutableStateOf(true) }
    var bottomPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    BoxWithConstraints(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { controls = !controls } }) {
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { maxHeight.toPx() }
        val selfW = with(density) { SELF_W.dp.toPx() }
        val selfH = with(density) { SELF_H.dp.toPx() }
        val m = with(density) { MARGIN.dp.toPx() }
        val topInset = WindowInsets.statusBars.getTop(density) + with(density) { 150.dp.toPx() }

        // Top: name, caption, info line, timer, then the A <-> B pill.
        Column(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 12.dp, start = 64.dp, end = 64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(name, color = Color.White, fontFamily = MonsterDisplay, fontSize = 28.sp, style = TextStyle(shadow = TextShadow))
            look?.let { Text(it.caption, color = Color.White.copy(alpha = 0.9f), fontFamily = LabNotes, fontSize = 13.sp, textAlign = TextAlign.Center, style = TextStyle(shadow = TextShadow)) }
            Text("An illustration, not a diagnosis.", color = Color.White.copy(alpha = 0.6f), fontSize = 10.sp, style = TextStyle(shadow = TextShadow))
            Text(timerLabel, color = Color.White.copy(alpha = 0.85f), fontFamily = LabNotes, fontSize = 13.sp, style = TextStyle(shadow = TextShadow))
            SwitchPill(looks, timeline, available, actions.onSwitch, Modifier.padding(top = 8.dp))
        }
        AnimatedVisibility(controls, Modifier.align(Alignment.TopStart).statusBarsPadding().padding(12.dp)) {
            RoundButton(R.drawable.ic_call_pip, "Picture in picture", on = false, onClick = actions.onPip, size = 44)
        }
        AnimatedVisibility(controls, Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp)) { MoreMenu(barUi, actions) }

        // Bottom: captions (two lines), chips, the notice line, then the bar.
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { bottomPx = it.height }
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                .navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            notice?.let { e ->
                Text(e, color = Premium.Okay, fontFamily = LabNotes, fontSize = 15.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (noticeRetry != null) OutlinedButton(onClick = noticeRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text("Try again", color = Premium.TextPrimary) }
            }
            smallNote?.let { Text(it, color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp) }
            // Captions: the future self's live transcript, on by default.
            val last = captions.lastOrNull { !it.fromUser } ?: captions.lastOrNull()
            if (captionsOn && last != null) {
                Text(
                    captionTail(last.text), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, lineHeight = 22.sp,
                    color = if (last.fromUser) Color.White.copy(alpha = 0.7f) else Color.White, fontSize = 16.sp, fontFamily = LabNotes,
                    style = TextStyle(shadow = TextShadow), modifier = Modifier.fillMaxWidth()
                )
            }
            AnimatedVisibility(controls) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LivePrompts.CHIPS.forEach { q ->
                        Text(q, color = Premium.TextPrimary, fontSize = 13.sp, modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(Panel).border(1.dp, Ring, RoundedCornerShape(20.dp))
                            .clickable { actions.onChip(q) }.heightIn(min = 40.dp).padding(horizontal = 14.dp, vertical = 10.dp))
                    }
                }
            }
            Text(disclaimer, color = Color.White.copy(alpha = 0.75f), fontSize = 11.sp, textAlign = TextAlign.Center,
                style = TextStyle(shadow = TextShadow), modifier = Modifier.fillMaxWidth())
            AnimatedVisibility(controls) { CallBar(barUi, available.size > 1, actions) }
        }

        // Self-view: bottom right to start, drag it to any of the four corners.
        if (cameraOn) {
            var corner by remember { mutableIntStateOf(3) } // 0 top left, 1 top right, 2 bottom left, 3 bottom right
            val anim = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
            var placed by remember { mutableStateOf(false) }
            var dragging by remember { mutableStateOf(false) }
            fun spot(c: Int) = Offset(
                if (c % 2 == 1) wPx - selfW - m else m,
                if (c >= 2) hPx - bottomPx - selfH - m else topInset + m
            )
            val target = spot(corner)
            LaunchedEffect(target, wPx, hPx) {
                if (dragging) return@LaunchedEffect
                if (!placed) { anim.snapTo(target); placed = true } else anim.animateTo(target)
            }
            Box(
                Modifier.offset { IntOffset(anim.value.x.roundToInt(), anim.value.y.roundToInt()) }
                    .size(SELF_W.dp, SELF_H.dp).clip(RoundedCornerShape(16.dp)).border(1.dp, Ring, RoundedCornerShape(16.dp))
                    .pointerInput(wPx, hPx, bottomPx) {
                        detectDragGestures(
                            onDragStart = { dragging = true },
                            onDrag = { change, delta -> change.consume(); scope.launch { anim.snapTo(anim.value + delta) } },
                            onDragEnd = {
                                val cx = anim.value.x + selfW / 2; val cy = anim.value.y + selfH / 2
                                corner = (if (cx > wPx / 2) 1 else 0) + (if (cy > (topInset + hPx - bottomPx) / 2) 2 else 0)
                                dragging = false
                                scope.launch { anim.animateTo(spot(corner)) }
                            },
                            onDragCancel = { dragging = false }
                        )
                    }
            ) { selfView() }
        }
    }
}

/** Speaker, camera, delete, and (debug builds) demo mode. */
@Composable
private fun MoreMenu(ui: FutureUi, a: CallActions) {
    var open by remember { mutableStateOf(false) }
    Box {
        RoundButton(R.drawable.ic_call_more, "More options", on = false, onClick = { open = true }, size = 44)
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(if (ui.speakerOn) "Use the earpiece" else "Use the loudspeaker") }, onClick = { open = false; a.onSpeaker() })
            DropdownMenuItem(text = { Text(if (ui.cameraOn) "Hide your camera" else "Show your camera") }, onClick = { open = false; a.onCamera() })
            DropdownMenuItem(text = { Text("Delete my future self") }, onClick = { open = false; a.onDeletePhoto() })
            if (BuildConfig.DEBUG) {
                DropdownMenuItem(text = { Text(if (ui.demo) "Demo mode: on" else "Demo mode: off") }, onClick = { open = false; a.onToggleDemo() })
                DropdownMenuItem(text = { Text("Save this lab call as the demo") }, onClick = { open = false; a.onSaveDemo() })
            }
        }
    }
}

/** Mute, Captions, Switch, End (FSV2-6). White means on. */
@Composable
internal fun CallBar(ui: FutureUi, canSwitch: Boolean, a: CallActions) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(Color(0xE014181C)).border(1.dp, Color(0xFF2A3036), RoundedCornerShape(50)).padding(8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        RoundButton(if (ui.muted) R.drawable.ic_call_mic_off else R.drawable.ic_call_mic, if (ui.muted) "Unmute" else "Mute", on = !ui.muted, onClick = a.onMute, enabled = !ui.offline)
        Box(Modifier.size(56.dp).clip(androidx.compose.foundation.shape.CircleShape).background(if (ui.captionsOn) Color.White else Color(0xFF1F2529)).clickable(onClick = a.onCaptions),
            contentAlignment = Alignment.Center) {
            Text("CC", color = if (ui.captionsOn) Color(0xFF14181C) else Color.White, fontFamily = LabNotes, fontSize = 16.sp)
        }
        Box(Modifier.size(56.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Color(0xFF1F2529)).clickable(enabled = canSwitch, onClick = a.onSwitch),
            contentAlignment = Alignment.Center) {
            Text("A\u21C4B", color = Color.White.copy(alpha = if (canSwitch) 1f else 0.4f), fontFamily = LabNotes, fontSize = 13.sp)
        }
        BatWingEnd(a.onEnd, size = 52)
    }
}
