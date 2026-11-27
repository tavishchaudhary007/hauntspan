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
import androidx.compose.foundation.lazy.items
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
import com.watchage.ui.theme.Premium
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val SUGGESTED_QUESTIONS = listOf(
    "Why did my age go up?",
    "What should I fix first?",
    "Why are there ghosts this week?",
    "Which room is my strongest?"
)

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
    viewModel: GhostChatViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val greetTime = remember { System.currentTimeMillis() }

    LaunchedEffect(state.messages.size, state.isTyping) {
        val extra = if (state.isTyping) 1 else 0
        val last = state.messages.size + extra   // +1 for the greeting at the top
        if (last >= 0) listState.animateScrollToItem(last)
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
        TopBar(onBack)
        Text(
            "Spooky advice from your summary numbers. Not medical advice.",
            color = TimeOnDark,
            fontSize = 11.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp, bottom = 8.dp)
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
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item { Bubble("What can I do for you, mortal?", isUser = false, timeMs = greetTime) }
            items(state.messages) { msg ->
                Bubble(msg.turn.text, isUser = msg.turn.role == ChatTurn.ROLE_USER, timeMs = msg.timeMs, notice = msg.isNotice)
            }
            if (state.isTyping) {
                item { TypingBubble() }
            }
        }

        Spacer(Modifier.height(8.dp))

        // Suggested questions, as soft pills in one scrolling row.
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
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

        Spacer(Modifier.height(10.dp))

        InputPill(
            value = input,
            onValueChange = { input = it.take(Evidence.GHOST_CHAT_MAX_QUESTION_CHARS) },
            canSend = input.isNotBlank() && !state.isTyping,
            onSend = { send(input) },
            expanded = keyboardUp
        )
        }
    }
}

/** Round back button and a centred name pill with the ghost's glowing orb. */
@Composable
private fun TopBar(onBack: () -> Unit) {
    Box(Modifier.fillMaxWidth()) {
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
            Text("Ghost Doctor", color = Premium.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** One message: ghost on the left in dark grey, you on the right in white, time inside. */
@Composable
private fun Bubble(text: String, isUser: Boolean, timeMs: Long, notice: Boolean = false) {
    Box(Modifier.fillMaxWidth(), contentAlignment = if (isUser) Alignment.CenterEnd else Alignment.CenterStart) {
        Row(
            Modifier
                .widthIn(max = 300.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(if (isUser) UserBubble else GhostBubble)
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            Text(
                text,
                color = if (isUser) UserText else if (notice) Premium.Okay else Premium.TextPrimary,
                fontSize = 16.sp,
                lineHeight = 22.sp
            )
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
