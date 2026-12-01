package com.watchage.ui.chat

import com.watchage.ui.components.LocalBottomBarPadding
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import com.watchage.R
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TextButton
import androidx.compose.ui.graphics.Brush
import java.util.Locale
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.watchage.Evidence
import com.watchage.network.ChatTurn
import com.watchage.ui.theme.LabNotes
import com.watchage.ui.theme.Premium
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// Spec ghost-doctor-tools GDT-4.2: each chip also has an offline tool (LabChips).
private val SUGGESTED_QUESTIONS = com.watchage.network.tools.LabChips.ALL

// Messenger look (user reference, 28 Nov): dark grey page, round buttons, soft pill bubbles.
private val ChatBg = Color(0xFF1E1E1F)
private val Ring = Color(0xFF3A3A3C)
private val GhostBubble = Color(0xFF2C2C2E)
private val UserBubble = Color(0xFFF5F5F5)
private val UserText = Color(0xFF111111)
private val TimeOnDark = Color(0xFF8E8E93)
private val TimeOnLight = Color(0xFF6B6B70)
private val InputBg = Color(0xFF2A2A2C)
private val Placeholder = Color(0xFF7C7C80)

private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
private fun clock(ms: Long): String = timeFormat.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

/** "Ask the Ghost Doctor" Q&A chat. Reached from the House screen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GhostChatScreen(
    onBack: () -> Unit = {},
    onCallFuture: () -> Unit = {},
    viewModel: GhostChatViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val greetTime = remember { System.currentTimeMillis() }
    var sheetFor by remember { mutableStateOf<ChatMessage?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var confirmBurn by remember { mutableStateOf(false) }
    val still = rememberChatStill()
    sheetFor?.let { m -> ProvenanceSheet(m.traces, onDismiss = { sheetFor = null }) }
    if (confirmBurn) {
        AlertDialog(
            onDismissRequest = { confirmBurn = false },
            title = { Text("Burn the records?") },
            text = { Text("This deletes every consultation, note and piece of advice on this phone. It cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmBurn = false
                    if (still) viewModel.burn() else viewModel.burnAnimationStart()
                }) { Text("Burn them") }
            },
            dismissButton = { TextButton(onClick = { confirmBurn = false }) { Text("Keep them") } }
        )
    }
    if (state.burning) BurnOverlay(onDone = { viewModel.burn() })

    LaunchedEffect(state.messages.size, state.isTyping, state.pendingVisitStart) {
        val extra = (if (state.isTyping) 1 else 0) + (if (state.pendingVisitStart != null) 1 else 0)
        val last = state.messages.size + extra   // +1 for the greeting at the top
        if (last >= 0) listState.animateScrollToItem(last)
    }

    // Keyboard up or down: keep the newest message in view (user request).
    val imeUp = WindowInsets.isImeVisible
    LaunchedEffect(imeUp) {
        kotlinx.coroutines.delay(120) // let the list resize first
        val last = state.messages.size + (if (state.isTyping) 1 else 0)
        listState.scrollToItem(last, scrollOffset = Int.MAX_VALUE)
    }

    fun send(text: String) {
        if (viewModel.ask(text)) input = ""
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ChatBg)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        // The top bar stays put; only the chat below moves up with the keyboard.
        TopBar(onBack, onCallFuture)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.clip(RoundedCornerShape(16.dp)).border(1.dp, Ring, RoundedCornerShape(16.dp))
                    .clickable(enabled = !state.isTyping) { viewModel.newConsultation() }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Add, null, tint = Premium.TextPrimary, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("New consultation", color = Premium.TextPrimary, fontSize = 12.sp, fontFamily = LabNotes)
            }
            Spacer(Modifier.weight(1f))
            Box {
                Box(
                    Modifier.size(36.dp).clip(CircleShape).clickable { menuOpen = true }.semantics { contentDescription = "Menu" },
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Default.MoreVert, null, tint = Premium.TextPrimary, modifier = Modifier.size(20.dp)) }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(if (state.remembers) "Doctor remembers me: on" else "Doctor remembers me: off") },
                        onClick = { viewModel.setRemembers(!state.remembers); menuOpen = false }
                    )
                    DropdownMenuItem(text = { Text("Burn the records") }, onClick = { menuOpen = false; confirmBurn = true })
                }
            }
        }
        Text(
            "Spooky advice from your summary numbers. Not medical advice.",
            color = TimeOnDark,
            fontSize = 11.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp, bottom = 6.dp)
        )

        val keyboardUp = WindowInsets.isImeVisible
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                // Keyboard up: sit just above it. Down: stay above the floating glass bar.
                .then(if (keyboardUp) Modifier.imePadding() else Modifier.padding(LocalBottomBarPadding.current))
        ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (state.hasOlder) {
                        Text(
                            "Older consultations", color = TimeOnDark, fontSize = 12.sp, fontFamily = LabNotes,
                            modifier = Modifier.align(Alignment.CenterHorizontally).clip(RoundedCornerShape(14.dp))
                                .clickable { viewModel.loadOlder() }.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                    if (state.cured.isNotEmpty()) CuredStamps(state.cured)
                    Bubble("What can I do for you, mortal?", isUser = false, timeMs = greetTime)
                }
            }
            itemsIndexed(state.messages) { i, msg ->
                if (i == 0 || state.messages[i - 1].visitStart != msg.visitStart) VisitHeader(msg.visitStart)
                if (msg.labCard) {
                    LabResultCard(msg.turn.text, onOpen = { sheetFor = msg })
                } else {
                    // A reply that used tools gets a small "i" in its top right corner (user request),
                    // instead of the "Calculated in the lab" line under it. It opens the same sheet.
                    Bubble(msg.turn.text, isUser = msg.turn.role == ChatTurn.ROLE_USER, timeMs = msg.timeMs, notice = msg.isNotice,
                        onInfo = if (msg.traces.isNotEmpty()) ({ sheetFor = msg }) else null)
                }
            }
            state.pendingVisitStart?.let { item { VisitHeader(it) } }
            if (state.isTyping) {
                item { if (state.toolsRunning) CauldronLine(still) else TypingBubble() }
            }
        }

        Spacer(Modifier.height(8.dp))

        // Suggested questions, as soft pills in one scrolling row. Hidden while the keyboard is up
        // (user request), so the chat keeps the room.
        if (!keyboardUp) Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SUGGESTED_QUESTIONS.forEach { q ->
                Text(
                    q,
                    color = Premium.TextPrimary,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(GhostBubble)
                        .border(1.dp, Ring, RoundedCornerShape(20.dp))
                        .clickable(enabled = !state.isTyping) { send(q) }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }
        }

        InputPill(
            value = input,
            onValueChange = { input = it.take(Evidence.GHOST_CHAT_MAX_QUESTION_CHARS) },
            canSend = input.isNotBlank() && !state.isTyping,
            onSend = { send(input) },
            expanded = keyboardUp
        )
        if (state.showPrivacyLine) {
            Text(
                "Chats stay on this phone. Short notes go to Gemini to answer you.", color = TimeOnDark, fontSize = 11.sp,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp)
            )
        }
        }
    }
}

private val headerFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

/** "Consultation · 1 Dec 2026" in Special Elite (GDM-1.3). */
@Composable
private fun VisitHeader(startMs: Long) {
    Text(
        "Consultation \u00B7 " + headerFormat.format(Instant.ofEpochMilli(startMs).atZone(ZoneId.systemDefault())),
        color = TimeOnDark, fontSize = 12.sp, fontFamily = LabNotes,
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center
    )
}

/** Small "cured" stamps for advice that was kept (GDM-4.3). */
@Composable
private fun CuredStamps(habits: Set<String>) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        habits.forEach { h ->
            Text(
                "CURED \u00B7 ${h.replace('_', ' ')}", color = Premium.Okay, fontSize = 10.sp, fontFamily = LabNotes,
                modifier = Modifier.graphicsLayer { rotationZ = -3f }
                    .border(1.dp, Premium.Okay, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}

/** A short burning-paper wipe from the bottom (static colour under reduced motion is skipped by the caller). */
@Composable
private fun BurnOverlay(onDone: () -> Unit) {
    val p = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) {
        p.animateTo(1f, tween(900))
        onDone()
    }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = {},
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = false, dismissOnClickOutside = false)
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val h = size.height * p.value
            drawRect(
                Brush.verticalGradient(listOf(Color.Transparent, Color(0xFFFF9A3C), Color(0xFFB3261E), Color(0xFF1A0E08)), startY = size.height - h, endY = size.height),
                topLeft = Offset(0f, size.height - h), size = androidx.compose.ui.geometry.Size(size.width, h)
            )
        }
    }
}

/** Round back button and a centred name pill with the ghost's glowing orb. */
@Composable
private fun TopBar(onBack: () -> Unit, onCallFuture: () -> Unit = {}) {
    Box(Modifier.fillMaxWidth()) {
        // Future Self Call entry (spec future-self-call FS-1.1, user request): top right.
        com.watchage.ui.futureself.FutureCallIcon(onClick = onCallFuture, modifier = Modifier.align(Alignment.CenterEnd))
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .size(44.dp)
                .clip(CircleShape)
                .border(1.dp, Ring, CircleShape)
                .clickable(onClick = onBack)
                .semantics { contentDescription = "Back" },
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = Premium.TextPrimary, modifier = Modifier.size(20.dp))
        }
        Row(
            Modifier
                .align(Alignment.Center)
                .clip(RoundedCornerShape(24.dp))
                .border(1.dp, Ring, RoundedCornerShape(24.dp))
                .padding(start = 5.dp, end = 14.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // The app's ghost logo, in a round badge.
            Image(
                painter = painterResource(R.drawable.ic_launcher),
                contentDescription = null,
                modifier = Modifier.size(30.dp).clip(CircleShape).border(1.dp, Ring, CircleShape)
            )
            Spacer(Modifier.width(9.dp))
            Text("Ghost Doctor", color = Premium.TextPrimary, fontSize = 15.sp, fontFamily = LabNotes)
        }
    }
}

/** One message: ghost on the left in dark grey, you on the right in white, time inside. */
@Composable
private fun Bubble(text: String, isUser: Boolean, timeMs: Long, notice: Boolean = false, onInfo: (() -> Unit)? = null) {
    Box(Modifier.fillMaxWidth(), contentAlignment = if (isUser) Alignment.CenterEnd else Alignment.CenterStart) {
        Row(
            Modifier
                .widthIn(max = 300.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(if (isUser) UserBubble else GhostBubble)
                .padding(start = 14.dp, end = if (onInfo != null) 4.dp else 14.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.Top
        ) {
            Text(
                text,
                color = if (isUser) UserText else if (notice) Premium.Okay else Premium.TextPrimary,
                fontSize = 15.sp,
                fontFamily = LabNotes,
                lineHeight = 20.sp,
                modifier = Modifier.weight(1f, fill = false)
            )
            if (onInfo != null) LabInfoIcon(onInfo)
        }
    }
}

@Composable
private fun TypingBubble() {
    val transition = rememberInfiniteTransition(label = "typing")
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(26.dp))
            .background(GhostBubble)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        repeat(3) { i ->
            val a by transition.animateFloat(
                initialValue = 0.25f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(durationMillis = 500, delayMillis = i * 150), RepeatMode.Reverse),
                label = "dot$i"
            )
            Box(Modifier.size(7.dp).alpha(a).clip(CircleShape).background(TimeOnDark))
        }
        Text("  whispering\u2026", color = TimeOnDark, fontSize = 12.sp)
    }
}

/** Rounded input pill: "Say something…" and a white send button with an up arrow. Full width always. */
@Composable
private fun InputPill(value: String, onValueChange: (String) -> Unit, canSend: Boolean, onSend: () -> Unit, expanded: Boolean) {
    // One fixed width, keyboard up or down (user request); [expanded] no longer changes the size.
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(InputBg)
            .border(1.dp, Ring, RoundedCornerShape(28.dp))
            .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.weight(1f).padding(vertical = 6.dp)) {
            if (value.isEmpty()) Text("Say something\u2026", color = Placeholder, fontSize = 15.sp)
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                maxLines = 4,
                textStyle = TextStyle(color = Premium.TextPrimary, fontSize = 15.sp),
                cursorBrush = SolidColor(Premium.Lamp),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Message" }
            )
        }
        // Character count only near the limit.
        if (value.length > Evidence.GHOST_CHAT_MAX_QUESTION_CHARS * 8 / 10) {
            Text("${value.length}/${Evidence.GHOST_CHAT_MAX_QUESTION_CHARS}", color = TimeOnDark, fontSize = 11.sp)
            Spacer(Modifier.width(6.dp))
        }
        // White round send button, arrow pointing up; dimmed until there is something to send.
        Box(
            Modifier
                .size(38.dp)
                .alpha(if (canSend) 1f else 0.45f)
                .clip(CircleShape)
                .background(UserBubble)
                .clickable(enabled = canSend, onClick = onSend)
                .semantics { contentDescription = "Send" },
            contentAlignment = Alignment.Center
        ) {
            Canvas(Modifier.size(16.dp)) {
                val w = size.width
                val h = size.height
                val s = 2.2.dp.toPx()
                drawLine(UserText, Offset(w / 2f, h), Offset(w / 2f, 0f + s / 2f), s, StrokeCap.Round)
                drawLine(UserText, Offset(w / 2f, s / 2f), Offset(w * 0.12f, h * 0.42f), s, StrokeCap.Round)
                drawLine(UserText, Offset(w / 2f, s / 2f), Offset(w * 0.88f, h * 0.42f), s, StrokeCap.Round)
            }
        }
    }
    }
}
