package com.watchage.ui.trends.ghosts

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.watchage.ghosts.Ghost
import com.watchage.ghosts.GhostModel
import com.watchage.ghosts.GhostScene
import com.watchage.ghosts.GhostText
import com.watchage.requiem.DemoNight
import com.watchage.ui.components.HauntedCard
import com.watchage.ui.theme.Premium
import com.watchage.ui.theme.PremiumType
import java.time.ZoneId

/** What a tapped ghost says (spec bedroom-ghosts BG-3.6). */
@Composable
fun GhostCard(
    g: Ghost,
    of: Int,
    busy: Boolean,
    playing: Boolean,
    onPlay: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val zone = remember { ZoneId.systemDefault() }
    HauntedCard(modifier.fillMaxWidth()) {
        Text("Ghost ${g.number} of $of", style = PremiumType.Section)
        Text(GhostText.line(g, zone), style = PremiumType.CardTitle)
        Spacer(Modifier.height(8.dp))
        Text("${GhostText.date(g, zone)}, at ${GhostText.spikeTime(g, zone)}", style = PremiumType.Body)
        Text(GhostText.peakVsBaseline(g), style = PremiumType.Body)
        Text("Lasted ${GhostText.duration(g)}", style = PremiumType.Body)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onPlay, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Premium.Lamp, contentColor = Premium.Void)
            ) { Text(if (busy) "Tuning the organ…" else if (playing) "Play it again" else "Play this night's Requiem") }
            OutlinedButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text("Close", color = Premium.TextPrimary) }
        }
    }
}

/**
 * The tapped ghost's card over the AR camera (user update 3 Dec): frosted glass, the same lines, no Requiem button, and a close
 * button in the top right corner. The camera is drawn on its own surface, which Compose cannot blur, so the glass is a frosted tint
 * with a light edge and a top highlight rather than a live blur of the room.
 */
@Composable
fun GhostGlassCard(g: Ghost, of: Int, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val zone = remember { ZoneId.systemDefault() }
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp)
    androidx.compose.foundation.layout.Box(
        modifier.fillMaxWidth()
            .clip(shape)
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(androidx.compose.ui.graphics.Color(0x52FFFFFF), androidx.compose.ui.graphics.Color(0x33B79CFF), androidx.compose.ui.graphics.Color(0x4D1B1021))))
            .background(androidx.compose.ui.graphics.Color(0x33140C1C))
            .border(1.dp, androidx.compose.ui.graphics.Brush.verticalGradient(listOf(androidx.compose.ui.graphics.Color(0x99FFFFFF), androidx.compose.ui.graphics.Color(0x26FFFFFF))), shape)
    ) {
        androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth().padding(start = 18.dp, top = 16.dp, end = 56.dp, bottom = 18.dp)) {
            Text("Ghost ${g.number} of $of", style = PremiumType.Section.copy(color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.85f)))
            Text(GhostText.line(g, zone), style = PremiumType.CardTitle.copy(color = androidx.compose.ui.graphics.Color.White))
            Spacer(Modifier.height(8.dp))
            val body = PremiumType.Body.copy(color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.92f))
            Text("${GhostText.date(g, zone)}, at ${GhostText.spikeTime(g, zone)}", style = body)
            Text(GhostText.peakVsBaseline(g), style = body)
            Text("Lasted ${GhostText.duration(g)}", style = body)
        }
        androidx.compose.material3.IconButton(
            onClick = onClose,
            modifier = Modifier.align(androidx.compose.ui.Alignment.TopEnd).padding(4.dp).size(48.dp)
        ) {
            androidx.compose.foundation.layout.Box(
                Modifier.size(32.dp).clip(androidx.compose.foundation.shape.CircleShape).background(androidx.compose.ui.graphics.Color(0x40FFFFFF))
                    .border(1.dp, androidx.compose.ui.graphics.Color(0x66FFFFFF), androidx.compose.foundation.shape.CircleShape),
                contentAlignment = androidx.compose.ui.Alignment.Center
            ) {
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Close, contentDescription = "Close", tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/** The same ghosts as a plain list: the TalkBack-friendly alternative to tapping in the scene (BG-6.4). */
@Composable
fun GhostList(scene: GhostScene, onPick: (Ghost) -> Unit, modifier: Modifier = Modifier) {
    val zone = remember { ZoneId.systemDefault() }
    androidx.compose.foundation.layout.Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (scene) {
            GhostScene.Friendly -> Text(GhostText.FRIENDLY, style = PremiumType.CardTitle)
            is GhostScene.Haunted -> scene.ghosts.forEach { g ->
                HauntedCard(Modifier.fillMaxWidth(), onClick = { onPick(g) }) {
                    Text(GhostText.describe(g, scene.ghosts.size, zone), style = PremiumType.Body.copy(color = Premium.TextPrimary))
                }
            }
        }
    }
}

@Preview(name = "Ghost card", widthDp = 380, heightDp = 360)
@Composable
private fun PreviewCard() {
    val g = (GhostModel.scene(DemoNight.ghostNights) as GhostScene.Haunted).ghosts[0]
    androidx.compose.foundation.layout.Column(Modifier.background(androidx.compose.ui.graphics.Color(0xFF1B1021))) { GhostCard(g, 3, busy = false, playing = false, onPlay = {}, onClose = {}) }
}
