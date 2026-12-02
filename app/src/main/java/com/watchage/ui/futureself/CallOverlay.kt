package com.watchage.ui.futureself

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.layout.navigationBars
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
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Save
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
    actions: CallActions,
    /** Word-timed captions and the playback clock they follow (spec future-self-live-captions). */
    captionTrack: com.watchage.futureself.CaptionTrack? = null,
    captionClock: () -> Long = { 0L },
    captionsStill: Boolean = false,
    /** The real call's Stay/Change or Keep/Slip (spec real-call-fixes RC-4); null keeps As is / Fixed. */
    switchLabels: com.watchage.futureself.SwitchLabels? = null,
    /** A short hint over the call, e.g. "Turn up volume" (RC-1.6). */
    hint: String? = null
) {
    var controls by remember { mutableStateOf(true) }
    var menuOpen by remember { mutableStateOf(false) }
    var menuWasOpen by remember { mutableStateOf(false) }
    var bottomPx by remember { mutableIntStateOf(0) }
    var barH by remember { mutableFloatStateOf(0f) }
    var lastBarH by remember { mutableFloatStateOf(0f) }
    var corner by remember { mutableIntStateOf(3) } // your video: 0 top left, 1 top right, 2 bottom left, 3 bottom right
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    BoxWithConstraints(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { if (menuOpen) menuOpen = false else controls = !controls } }) {
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { maxHeight.toPx() }
        val selfW = with(density) { SELF_W.dp.toPx() }
        val selfH = with(density) { SELF_H.dp.toPx() }
        val m = with(density) { MARGIN.dp.toPx() }
        // Your video's corners (user request): the top ones just below the picture-in-picture button and the pumpkin
        // (12 dp + 44 dp + 8 dp from the top), the bottom ones 8 dp above the call controls.
        val topY = with(density) { 64.dp.toPx() }
        val navBottom = WindowInsets.navigationBars.getBottom(density).toFloat()
        // The controls' height follows the tap at once (not after the slide ends); your video then glides to its new
        // spot in one smooth move (below).
        if (barH > 0f) lastBarH = barH
        val barHSmooth = if (controls || menuOpen) lastBarH else 0f
        val barTop = hPx - navBottom - with(density) { 12.dp.toPx() } - barHSmooth
        val bottomY = barTop - with(density) { 8.dp.toPx() } - selfH
        val videoBottom = cameraOn && corner >= 2
        // "As is <-> Fixed": under the timer while your video is at the bottom, above the controls while it is at the
        // top. It fades out in one place, then in at the other; both places keep their room, so nothing moves.
        val pillTop by animateFloatAsState(if (videoBottom) 1f else 0f, tween(200, delayMillis = if (videoBottom) 200 else 0), label = "pill_top")
        // The bottom spot also hides while the three-dots menu is open (user request).
        val pillBottom by animateFloatAsState(if (videoBottom || menuOpen) 0f else 1f, tween(200, delayMillis = if (videoBottom || menuOpen) 0 else 200), label = "pill_bottom")

        // Top: name, the timer, and the switch when your video is at the bottom.
        Column(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 12.dp, start = 64.dp, end = 64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(name, color = Color.White, fontFamily = MonsterDisplay, fontSize = 24.sp, style = TextStyle(shadow = TextShadow))
            Text(timerLabel, color = Color.White.copy(alpha = 0.85f), fontFamily = LabNotes, fontSize = 13.sp, style = TextStyle(shadow = TextShadow))
            if (pillTop > 0f) SwitchPill(looks, timeline, available, actions.onSwitch, Modifier.padding(top = 8.dp).alpha(pillTop), switchLabels)
        }
        AnimatedVisibility(controls, Modifier.align(Alignment.TopStart).statusBarsPadding().padding(12.dp)) {
            RoundButton(R.drawable.ic_call_pip, "Picture in picture", on = false, onClick = actions.onPip, size = 44)
        }
        // RC-1.6: floats over the call (takes no layout room), so nothing moves when it shows or hides.
        AnimatedVisibility(hint != null, Modifier.align(Alignment.Center), enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut()) {
            Text(hint ?: "", color = Color.White, fontFamily = LabNotes, fontSize = 16.sp,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0xCC000000)).padding(horizontal = 18.dp, vertical = 10.dp))
        }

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
            // Captions: the future self's words as they are heard (spec future-self-live-captions), in a fixed
            // two-line area so nothing shifts; the old whole-line caption only when there is no word track.
            if (captionsOn && captionTrack != null) {
                // With your video at the bottom, captions take the rest of the width beside it, never under it.
                val side = if (videoBottom) (SELF_W + MARGIN - 16 + 8).dp else 0.dp
                LiveCaptionView(captionTrack, captionClock, captionsStill,
                    Modifier.padding(start = if (videoBottom && corner == 2) side else 0.dp, end = if (videoBottom && corner == 3) side else 0.dp))
            } else {
            val last = captions.lastOrNull { !it.fromUser } ?: captions.lastOrNull()
            if (captionsOn && last != null) {
                Text(
                    captionTail(last.text), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, lineHeight = 22.sp,
                    color = if (last.fromUser) Color.White.copy(alpha = 0.7f) else Color.White, fontSize = 16.sp, fontFamily = LabNotes,
                    style = TextStyle(shadow = TextShadow), modifier = Modifier.fillMaxWidth()
                )
            }
            }
            // The As is / Fixed switch sits just above the call controls while your video is at the top (user request).
            SwitchPill(looks, timeline, available, if (pillBottom > 0.5f) actions.onSwitch else ({}), Modifier.align(Alignment.CenterHorizontally).alpha(pillBottom), switchLabels)
            // Three dots (user request): the call controls slide down and out, then the menu slides up in their place;
            // closing reverses it.
            Box(Modifier.fillMaxWidth().onSizeChanged { barH = it.height.toFloat() }) {
            ControlsSwap(
                showBar = controls && !menuOpen, showMenu = menuOpen, barDelay = if (menuWasOpen) 180 else 0,
                bar = {
                    // The bar keeps its place; the likeness line sits just below it in the bottom margin, taking no
                    // layout height, so nothing above moves (user request).
                    Box {
                        CallBar(barUi, available.size > 1, actions, onMore = { menuOpen = true; menuWasOpen = true })
                        Text(disclaimer, color = Color.White.copy(alpha = 0.75f), fontSize = 11.sp, textAlign = TextAlign.Center,
                            style = TextStyle(shadow = TextShadow), maxLines = 1,
                            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().layout { m, c ->
                                val p = m.measure(c.copy(minHeight = 0))
                                layout(p.width, 0) { p.place(0, with(density) { 4.dp.roundToPx() }) }
                            })
                    }
                },
                menu = { MorePanel(barUi, actions, onClose = { menuOpen = false }) }
            )
            }
        }

        // Self-view: bottom right to start, drag it to any of the four corners.
        if (cameraOn) {
            val anim = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
            var placed by remember { mutableStateOf(false) }
            var dragging by remember { mutableStateOf(false) }
            fun spot(c: Int) = Offset(
                if (c % 2 == 1) wPx - selfW - m else m,
                if (c >= 2) bottomY else topY
            )
            val target = spot(corner)
            LaunchedEffect(target, wPx, hPx) {
                if (dragging) return@LaunchedEffect
                // One smooth glide to the new spot when the controls hide or show (user request: not violent).
                if (!placed) { anim.snapTo(target); placed = true }
                else anim.animateTo(target, tween(360, easing = androidx.compose.animation.core.FastOutSlowInEasing))
            }
            Box(
                Modifier.offset { IntOffset(anim.value.x.roundToInt(), anim.value.y.roundToInt()) }
                    .size(SELF_W.dp, SELF_H.dp).clip(RoundedCornerShape(16.dp)).border(1.dp, Ring, RoundedCornerShape(16.dp))
                    .pointerInput(wPx, hPx, bottomY, topY) {
                        detectDragGestures(
                            onDragStart = { dragging = true },
                            onDrag = { change, delta -> change.consume(); scope.launch { anim.snapTo(anim.value + delta) } },
                            onDragEnd = {
                                val cx = anim.value.x + selfW / 2; val cy = anim.value.y + selfH / 2
                                corner = (if (cx > wPx / 2) 1 else 0) + (if (cy > (topY + bottomY + selfH) / 2) 2 else 0)
                                dragging = false
                                scope.launch { anim.animateTo(spot(corner), tween(360, easing = androidx.compose.animation.core.FastOutSlowInEasing)) }
                            },
                            onDragCancel = { dragging = false }
                        )
                    }
            ) { selfView() }
        }
    }
}

/** The call controls and the three-dots menu take turns in one place: one slides down and out, then the other slides up. */
@Composable
private fun ControlsSwap(showBar: Boolean, showMenu: Boolean, barDelay: Int, bar: @Composable () -> Unit, menu: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(
            showBar,
            enter = slideInVertically(tween(220, delayMillis = barDelay)) { it } + fadeIn(tween(220, delayMillis = barDelay)),
            exit = slideOutVertically(tween(200)) { it } + fadeOut(tween(200))
        ) { bar() }
        AnimatedVisibility(
            showMenu,
            enter = slideInVertically(tween(240, delayMillis = 180)) { it } + fadeIn(tween(240, delayMillis = 180)),
            exit = slideOutVertically(tween(180)) { it } + fadeOut(tween(180))
        ) { menu() }
    }
}

/**
 * The three-dots menu (user request, like a messaging app's call menu), shown in place of the call controls: a
 * rounded pill of questions you scroll sideways (where the reactions sit), and under it a rounded card of options
 * with round icons and a captions switch.
 */
@Composable
private fun MorePanel(ui: FutureUi, a: CallActions, onClose: () -> Unit) {
    val sheet = Color(0xFF161B1F)
    // Taps inside the panel stay in it (the screen's tap closes the menu).
    Column(Modifier.fillMaxWidth().pointerInput(Unit) { detectTapGestures { } }, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // The questions, where the emoji reactions sit.
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(sheet)
                .horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LivePrompts.CHIPS.forEach { q ->
                Text(q, color = Color.White, fontSize = 14.sp, maxLines = 1,
                    modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(Color(0xFF262D33))
                        .clickable { onClose(); a.onChip(q) }.heightIn(min = 40.dp).padding(horizontal = 14.dp, vertical = 10.dp))
            }
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(sheet).padding(vertical = 8.dp)) {
            MenuRow(androidx.compose.material.icons.Icons.Filled.ClosedCaption, "Captions", switch = ui.captionsOn) { a.onCaptions() }
            MenuRow(androidx.compose.material.icons.Icons.Filled.DeleteOutline, "Delete my future self") { onClose(); a.onDeletePhoto() }
            if (BuildConfig.DEBUG) {
                MenuRow(androidx.compose.material.icons.Icons.Filled.Movie, "Demo mode", switch = ui.demo) { a.onToggleDemo() }
                MenuRow(androidx.compose.material.icons.Icons.Filled.Save, "Save this lab call as the demo") { onClose(); a.onSaveDemo() }
                MenuRow(androidx.compose.material.icons.Icons.Filled.Save, "Lab debug") { onClose(); a.onLabDebug() }
            }
        }
    }
}

/** One option: a round icon, the label, and a switch when it toggles. 56 dp tall. */
@Composable
private fun MenuRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, switch: Boolean? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(40.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Color(0xFF262D33)), contentAlignment = Alignment.Center) {
            androidx.compose.material3.Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp))
        }
        Text(label, color = Color.White, fontSize = 16.sp, modifier = Modifier.weight(1f).padding(start = 14.dp))
        if (switch != null) androidx.compose.material3.Switch(
            checked = switch, onCheckedChange = { onClick() },
            colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = Premium.Good, checkedThumbColor = Color(0xFF161B1F))
        )
    }
}

/** Three dots, speaker, video, mic, End. White means on. */
@Composable
internal fun CallBar(ui: FutureUi, canSwitch: Boolean, a: CallActions, onMore: () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(Color(0xE014181C)).border(1.dp, Color(0xFF2A3036), RoundedCornerShape(50)).padding(8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        RoundButton(R.drawable.ic_call_more, "More options", on = false, onClick = onMore, size = 44)
        RoundButton(R.drawable.ic_call_speaker, if (ui.speakerOn) "Use the earpiece" else "Use the loudspeaker", on = ui.speakerOn, onClick = a.onSpeaker)
        RoundButton(R.drawable.ic_call_video, if (ui.cameraOn) "Hide your camera" else "Show your camera", on = ui.cameraOn, onClick = a.onCamera)
        RoundButton(if (ui.muted) R.drawable.ic_call_mic_off else R.drawable.ic_call_mic, if (ui.muted) "Unmute" else "Mute", on = !ui.muted, onClick = a.onMute, enabled = !ui.offline)
        // A plain red hang-up button (user request).
        RoundButton(R.drawable.ic_call_end, "End call", on = false, onClick = a.onEnd, fill = Color(0xFFE53935), tint = Color.White)
    }
}
