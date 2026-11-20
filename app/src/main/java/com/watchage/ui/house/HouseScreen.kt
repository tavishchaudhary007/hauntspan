package com.watchage.ui.house

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.watchage.engine.AgeResult
import com.watchage.ui.theme.*
import kotlin.math.abs

@Composable
fun HouseScreen(viewModel: HouseViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsState()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(HauntedBlack)
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            Text(
                "👻 Watch Age",
                style = MaterialTheme.typography.headlineMedium.copy(color = AmberAccent, fontWeight = FontWeight.Bold)
            )
            Spacer(Modifier.height(16.dp))

            when (val result = state.ageResult) {
                null -> CircularProgressIndicator(color = AmberAccent, modifier = Modifier.align(Alignment.CenterHorizontally))
                is AgeResult.Insufficient -> {
                    Text(
                        "🕯 Need ${21 - result.daysAvailable} more days of data to unlock your biological age.",
                        color = MutedWhite
                    )
                }
                is AgeResult.Computed -> {
                    AgeDisplay(result)
                    Spacer(Modifier.height(16.dp))
                    RoomsGrid(result.perMetricYears)
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = { viewModel.fetchGhostDoctor() },
                        colors = ButtonDefaults.buttonColors(containerColor = HauntedGray)
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = AmberAccent)
                        Spacer(Modifier.width(8.dp))
                        Text("Ask the Ghost Doctor", color = GhostWhite)
                    }
                }
            }
        }

        // Ghost Doctor dialog
        state.ghostDoctorMessage?.let { msg ->
            GhostDoctorBubble(msg, onDismiss = { viewModel.dismissGhostDoctor() })
        }
        if (state.isLoadingGhost) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = AmberAccent)
            }
        }
    }
}

@Composable
private fun AgeDisplay(result: AgeResult.Computed) {
    Card(
        colors = CardDefaults.cardColors(containerColor = HauntedDarkGray),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(20.dp)) {
            Text("Biological Age", color = MutedWhite, fontSize = 14.sp)
            Text(
                "%.1f".format(result.weeklyAge),
                fontSize = 56.sp,
                fontWeight = FontWeight.Black,
                color = AmberAccent
            )
            Text(
                "Range: %.1f – %.1f  •  Pace: %.2f×".format(
                    result.rangeLow, result.rangeHigh, result.paceOfAging
                ),
                color = MutedWhite, fontSize = 13.sp
            )
        }
    }
}

@Composable
private fun RoomsGrid(perMetricYears: Map<String, Double>) {
    val rooms = listOf(
        "sleep_duration" to "🛏 Sleep",
        "sleep_consistency" to "🌙 Rhythm",
        "steps" to "👟 Steps",
        "hr_zones_low" to "🫁 Cardio",
        "hr_zones_high" to "🔥 Intensity",
        "strength" to "💪 Strength",
        "vo2max" to "❤️ VO2",
        "resting_hr" to "🩺 Resting HR",
        "lean_mass" to "⚖️ Body Comp"
    )
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.height(300.dp)
    ) {
        items(rooms) { (key, label) ->
            RoomTile(label, perMetricYears[key] ?: 0.0)
        }
    }
}

@Composable
private fun RoomTile(label: String, delta: Double) {
    val (bg, border) = when {
        delta > 2.0 -> DangerRed to DangerRedLight
        delta > 0.5 -> AmberAccent.copy(alpha = 0.3f) to AmberAccent
        else -> MutedGreen.copy(alpha = 0.3f) to MutedGreenLight
    }

    // Flicker animation for bad sleep
    val alpha by if (delta > 2.0) {
        val inf = rememberInfiniteTransition(label = "flicker")
        inf.animateFloat(0.5f, 1.0f, infiniteRepeatable(tween(300), RepeatMode.Reverse), label = "flicker")
    } else {
        remember { mutableStateOf(1.0f) }
    }

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .alpha(alpha)
            .background(bg, RoundedCornerShape(8.dp))
            .border(1.dp, border, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, fontSize = 10.sp, color = GhostWhite)
            Text("%+.1f".format(delta), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (delta > 0) DangerRedLight else MutedGreenLight)
        }
    }
}

@Composable
private fun GhostDoctorBubble(message: String, onDismiss: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.7f)),
        contentAlignment = Alignment.Center
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = HauntedDarkGray),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.padding(24.dp)
        ) {
            Column(Modifier.padding(20.dp)) {
                Text("👻 Ghost Doctor", color = AmberAccent, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Spacer(Modifier.height(12.dp))
                Text(message, color = GhostWhite, lineHeight = 22.sp)
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = AmberAccent)
                ) {
                    Text("Depart, spirit", color = HauntedBlack)
                }
            }
        }
    }
}
