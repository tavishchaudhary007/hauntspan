package com.watchage.ui.trends.ghosts

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.watchage.R
import com.watchage.ui.theme.LabNotes
import com.watchage.ui.theme.Premium

/** "Haunt my bedroom" on Trends, below the Heartbeat Requiem card (spec bedroom-ghosts BG-2.1). */
@Composable
fun HauntButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(onClick = onClick, modifier = modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            // The ghost is decorative; the button text carries the meaning.
            Image(painterResource(R.drawable.ghost_spike), contentDescription = null, modifier = Modifier.size(width = 14.dp, height = 26.dp))
            Spacer(Modifier.width(10.dp))
            Text("Haunt my bedroom", color = Premium.TextPrimary, fontFamily = LabNotes)
        }
    }
}
