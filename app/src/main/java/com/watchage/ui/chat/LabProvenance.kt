package com.watchage.ui.chat

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.JsonObject
import com.watchage.network.tools.ToolRegistry
import com.watchage.network.tools.ToolTrace
import com.watchage.ui.theme.LabNotes
import com.watchage.ui.theme.Premium

private val SheetBg = Color(0xFF1E1E1F)
private val ChipBg = Color(0xFF2C2C2E)
private val ChipRing = Color(0xFF3A3A3C)
private val Muted = Color(0xFFB4BEC8)

/** "Calculated in the lab" under a reply that used tools (spec ghost-doctor-tools GDT-4.1). */
@Composable
fun LabChip(onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(start = 8.dp)) {
        Text(
            "Calculated in the lab",
            color = Premium.Good,
            fontFamily = LabNotes,
            fontSize = 12.sp,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(16.dp))
                .clickable(onClick = onClick)
                .semantics { role = Role.Button }
                .padding(horizontal = 10.dp, vertical = 14.dp)
        )
    }
}

/**
 * A small "i" in the top right corner of a reply that used tools (user request, replaces the line
 * under the bubble). The touch target stays 40 dp; the drawn circle is 18 dp.
 */
@Composable
fun LabInfoIcon(onClick: () -> Unit) {
    Box(
        Modifier
            .size(40.dp)
            .offset(y = (-8).dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics { role = Role.Button; contentDescription = "Calculated in the lab: see where the numbers came from" },
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.size(18.dp).clip(CircleShape).border(1.dp, Premium.Good, CircleShape), contentAlignment = Alignment.Center) {
            Text("i", color = Premium.Good, fontFamily = LabNotes, fontSize = 12.sp)
        }
    }
}

/** An offline tool result: a plain card with no AI wording (GDT-4.4). */
@Composable
fun LabResultCard(text: String, onOpen: () -> Unit) {
    Column(
        Modifier
            .widthIn(max = 320.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(ChipBg)
            .border(1.dp, ChipRing, RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        // Header and the "i" on one line (user request); the "Calculated in the lab" line is gone.
        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("From the lab (offline)", color = Muted, fontFamily = LabNotes, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Box(
                Modifier.size(32.dp).clip(CircleShape).clickable(onClick = onOpen)
                    .semantics { role = Role.Button; contentDescription = "Calculated in the lab: see where the numbers came from" },
                contentAlignment = Alignment.Center
            ) {
                Box(Modifier.size(18.dp).clip(CircleShape).border(1.dp, Premium.Good, CircleShape), contentAlignment = Alignment.Center) {
                    Text("i", color = Premium.Good, fontFamily = LabNotes, fontSize = 12.sp)
                }
            }
        }
        Text(text, color = Premium.TextPrimary, fontSize = 15.sp, lineHeight = 22.sp)
    }
}

/** "Stirring the cauldron..." while tools run; static under reduced motion (GDT-4.3). */
@Composable
fun CauldronLine(still: Boolean) {
    val a = if (still) 1f else {
        val t = rememberInfiniteTransition(label = "cauldron")
        val v by t.animateFloat(0.45f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "a")
        v
    }
    Text(
        "Stirring the cauldron\u2026",
        color = Muted,
        fontFamily = LabNotes,
        fontSize = 13.sp,
        modifier = Modifier.padding(start = 8.dp).alpha(a)
    )
}

/** Where every number came from: each tool, its inputs and its result in plain words. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProvenanceSheet(traces: List<ToolTrace>, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = SheetBg) {
        ProvenanceContent(traces)
    }
}

@Composable
fun ProvenanceContent(traces: List<ToolTrace>) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Calculated in the lab", color = Premium.TextPrimary, fontFamily = LabNotes, fontSize = 18.sp)
        Text("Every number in the reply came from these runs of Hauntspan's age engine on your phone.", color = Muted, fontSize = 13.sp)
        traces.forEachIndexed { i, t ->
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(ChipBg).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text("${i + 1}. ${ToolRegistry.title(t.name)}", color = Premium.TextPrimary, fontFamily = LabNotes, fontSize = 15.sp)
                Text("Inputs: ${t.inputsText}", color = Muted, fontSize = 13.sp)
                Text("Result: ${t.resultText}", color = if (t.isError) Premium.Okay else Premium.TextPrimary, fontSize = 13.sp)
            }
        }
        Box(Modifier.padding(bottom = 24.dp))
    }
}

/** Animations off or battery saver on: no pulsing (same rule as the ray backdrop). */
@Composable
fun rememberChatStill(): Boolean {
    val context = LocalContext.current
    var still by remember { mutableStateOf(chatStill(context)) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) { still = chatStill(context) }
        }
        context.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    return still
}

private fun chatStill(context: Context): Boolean {
    val animOff = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)
    val powerSave = (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
    return animOff || powerSave
}

// ---------------------------------------------------------------- Previews (GDT-5.5)

private fun sampleTrace() = ToolTrace(
    ToolRegistry.WHAT_IF, JsonObject(), JsonObject(),
    inputsText = "Sleep duration 8 h",
    resultText = "Equivalent age 34.6 instead of 36.7: 2.1 years younger."
)

@Preview(name = "Reply with the lab chip", widthDp = 380, heightDp = 200)
@Composable
private fun PreviewReplyChip() {
    Column(Modifier.background(SheetBg).padding(16.dp)) {
        Text(
            "You'd be 2.1 years younger: 34.6 instead of 36.7. Tonight, go to bed 30 minutes earlier.",
            color = Premium.TextPrimary, fontFamily = LabNotes, fontSize = 16.sp,
            modifier = Modifier.clip(RoundedCornerShape(26.dp)).background(ChipBg).padding(16.dp)
        )
        LabChip(onClick = {})
    }
}

@Preview(name = "Provenance sheet", widthDp = 380, heightDp = 420)
@Composable
private fun PreviewSheet() {
    Box(Modifier.background(SheetBg)) {
        ProvenanceContent(listOf(sampleTrace(), sampleTrace().copy(name = ToolRegistry.GET_CURRENT_AGE, inputsText = "No inputs", resultText = "Equivalent age 36.7 (likely 35.1 to 38.0), real age 33.0.")))
    }
}

@Preview(name = "Offline result card", widthDp = 380, heightDp = 240)
@Composable
private fun PreviewOfflineCard() {
    Box(Modifier.background(SheetBg).padding(16.dp), contentAlignment = Alignment.TopStart) {
        LabResultCard("Best step: +2,000 steps/day steps, saving 0.8 years.", onOpen = {})
    }
}

/** "Call your future self" with a small rotary phone (spec future-self-call FS-1.1). */
@Composable
fun FutureCallButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.Row(
        modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(24.dp))
            .border(1.dp, ChipRing, RoundedCornerShape(24.dp))
            .clickable(onClick = onClick)
            .semantics { role = Role.Button }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        androidx.compose.foundation.Image(
            painter = androidx.compose.ui.res.painterResource(com.watchage.R.drawable.ic_rotary_phone),
            contentDescription = null,
            modifier = Modifier.padding(end = 8.dp).heightIn(max = 20.dp)
        )
        Text("Call your future self", color = Premium.TextPrimary, fontFamily = LabNotes, fontSize = 14.sp)
    }
}
