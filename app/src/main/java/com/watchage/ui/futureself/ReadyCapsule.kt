package com.watchage.ui.futureself

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchage.R
import com.watchage.futureself.lab.LabStore
import com.watchage.futureself.lab.prepare.Announce
import com.watchage.futureself.lab.prepare.AnnounceRule
import com.watchage.futureself.lab.prepare.Announced
import com.watchage.futureself.lab.prepare.AppPresence
import com.watchage.futureself.lab.prepare.PendingCall
import com.watchage.futureself.lab.prepare.PendingRoute
import com.watchage.futureself.lab.prepare.PreparePhase
import com.watchage.futureself.lab.prepare.PrepareStore
import com.watchage.ui.theme.LabNotes
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.sin

private val CapsuleBg = Color(0xFF120A1C).copy(alpha = 0.96f)
private val CapsulePurple = Color(0xFF8B5CF6)
private val CapsuleButton = Color(0xFF6D28D9)
private const val EXPANDED_MS = 8_000L

/**
 * Spec future-self-background-preparation BP-20 to BP-25: the in-app ready capsule. One overlay in the app root, drawn above the
 * NavHost, so it floats over every screen and moves nothing. It only reads the stored preparation state and the app's presence:
 * no request, no job, no GPU work. A tap opens the connecting call screen (the user's tap is the action); finishing never calls.
 */
@Composable
fun ReadyCapsuleHost() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by PrepareStore.flow(context).collectAsState(initial = com.watchage.futureself.lab.prepare.PrepareState())
    val presence by AppPresence.state.collectAsState()

    // The one announcement: the capsule when the app is open on another screen (BP-23). Never together with the notification.
    LaunchedEffect(state.phase, state.announced, presence) {
        if (AnnounceRule.decide(state, true, AppPresence.now(context)) == Announce.CAPSULE) PrepareStore.claimAnnounce(context, Announced.CAPSULE)
    }
    val show = state.phase == PreparePhase.READY && state.announced == Announced.CAPSULE && !state.capsuleClosed &&
        presence.foreground && !presence.onCandleScreen && !presence.inCall

    if (!show) return
    ReadyCapsule(
        still = rememberFutureStill(),
        onTap = {
            scope.launch {
                val s = PrepareStore.read(context)
                PrepareStore.update(context) { it.copy(capsuleClosed = true) }
                if (AnnounceRule.stillCallable(s.modal, s.readyAt, System.currentTimeMillis())) PendingCall.request.value = s.modal
                else {
                    // BP-24: the lab has dropped the session. The screen asks "Summon again?" and starts nothing.
                    LabStore.setSession(context, null)
                    PrepareStore.update(context) { it.copy(phase = PreparePhase.EXPIRED, error = "expired") }
                }
                PendingRoute.route.value = PendingRoute.REVEAL
            }
        },
        onDismiss = { scope.launch { PrepareStore.update(context) { it.copy(capsuleClosed = true) } } }
    )
}

/** The capsule itself: appears as a dot, grows to the compact pill, expands, and shrinks back to the pill after 8 s (BP-20). */
@Composable
fun ReadyCapsule(still: Boolean, onTap: () -> Unit, onDismiss: () -> Unit, startExpanded: Boolean = false) {
    val appear = remember { Animatable(0f) }
    var expanded by remember { mutableStateOf(startExpanded) }
    var leaving by remember { mutableStateOf(false) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        appear.animateTo(1f, tween(220, easing = FastOutSlowInEasing))      // still: a fade only (scale stays 1)
        expanded = true
        delay(EXPANDED_MS); expanded = false
    }
    LaunchedEffect(leaving) {
        if (leaving) { fade.animateTo(0f, tween(180)); onDismiss() }
    }
    val widthMax = minOf(360, LocalConfiguration.current.screenWidthDp - 32).dp
    val h by animateDpAsState(if (expanded) 64.dp else 36.dp, if (still) tween(0) else spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow), label = "capsule-h")
    val grow = if (still) 1f else 0.6f + 0.4f * appear.value
    val dismissScale = if (still || !leaving) 1f else 0.5f + 0.5f * fade.value
    val shape = RoundedCornerShape(32.dp)
    // A full-screen layer that takes no touches of its own: only the capsule reacts, so every screen below behaves as before.
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)).padding(top = 8.dp), contentAlignment = Alignment.TopCenter) {
        Row(
            Modifier
                .alpha(appear.value * fade.value)
                .scale(grow * dismissScale)
                .widthIn(max = widthMax).height(h)
                .shadow(12.dp, shape, ambientColor = CapsulePurple, spotColor = CapsulePurple)
                .clip(shape).background(CapsuleBg).border(1.dp, CapsulePurple.copy(alpha = 0.35f), shape)
                .pointerInput(Unit) { detectVerticalDragGestures { _, dy -> if (dy < -12f) leaving = true } }
                .clickable(onClick = onTap)
                .semantics { contentDescription = "Your future self is ready. The ritual is complete. Tap to call."; role = Role.Button
                    customActions = listOf(androidx.compose.ui.semantics.CustomAccessibilityAction("Dismiss") { leaving = true; true }) }
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CapsuleCandle(still)
            AnimatedVisibility(expanded, enter = fadeIn(tween(if (still) 0 else 200)) + expandHorizontally(), exit = fadeOut(tween(if (still) 0 else 120)) + shrinkHorizontally()) {
                // shortcut: 13 sp and no close mark so the title fits one line at 360 dp in Special Elite; swipe up (or the TalkBack action) dismisses.
                Column {
                    Text("Your future self is ready.", color = Color.White, fontFamily = LabNotes, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("The ritual is complete.", color = Color.White.copy(alpha = 0.7f), fontFamily = LabNotes, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Box(Modifier.size(if (expanded) 32.dp else 24.dp).clip(CircleShape).background(CapsuleButton), contentAlignment = Alignment.Center) {
                Image(painterResource(R.drawable.ic_rotary_phone), contentDescription = null, colorFilter = ColorFilter.tint(Color.White), modifier = Modifier.size(if (expanded) 18.dp else 14.dp))
            }
        }
    }
}

/** The candle of the loading screen, small, with its flame flickering (still: a steady flame). */
@Composable
private fun CapsuleCandle(still: Boolean) {
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(still) { if (!still) { val s = withFrameNanos { it }; while (true) withFrameNanos { t = (it - s) / 1e9f } } }
    Canvas(Modifier.size(24.dp)) {
        val w = size.width; val h = size.height
        drawRect(Color(0xFFEDE3C8), topLeft = Offset(w * 0.36f, h * 0.5f), size = Size(w * 0.28f, h * 0.42f))
        val flick = 1f + 0.12f * sin(t * 9f) + 0.06f * sin(t * 17f + 1f)
        val sway = sin(t * 3.1f) * w * 0.02f
        drawOval(Color(0xFFFFC46B), topLeft = Offset(w * 0.38f + sway, h * 0.5f - h * 0.28f * flick), size = Size(w * 0.24f, h * 0.28f * flick))
        drawOval(Color(0xFFFFF1C2), topLeft = Offset(w * 0.44f + sway, h * 0.5f - h * 0.18f * flick), size = Size(w * 0.12f, h * 0.17f * flick))
    }
}

@Preview(name = "Ready capsule, expanded", backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun PreviewCapsule() = ReadyCapsule(still = true, onTap = {}, onDismiss = {}, startExpanded = true)
