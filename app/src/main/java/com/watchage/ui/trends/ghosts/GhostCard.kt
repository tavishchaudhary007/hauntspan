package com.watchage.ui.trends.ghosts

import androidx.compose.foundation.background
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
