package com.watchage.ui.futureself

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.watchage.R

/**
 * "Call your future self": a round rotary-phone button, 40 dp on a 48 dp target (spec future-self-call
 * FS-1.1). Home shows it top left, the Ghost Doctor top right.
 */
@Composable
fun FutureCallIcon(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = "Call your future self"; role = Role.Button },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.size(40.dp).background(Color(0xCC1B1622), CircleShape).border(1.dp, Color(0x66F3E3C8), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Image(painterResource(R.drawable.ic_rotary_phone), contentDescription = null, modifier = Modifier.size(22.dp))
        }
    }
}

@Preview(name = "Future call icon")
@Composable
private fun PreviewFutureCallIcon() = FutureCallIcon(onClick = {})
