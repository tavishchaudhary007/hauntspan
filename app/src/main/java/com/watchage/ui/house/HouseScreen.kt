package com.watchage.ui.house

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.watchage.engine.AgeResult
import com.watchage.ui.theme.*
import kotlin.math.abs

@Composable
fun HouseScreen(
    onNavigateToProbe: () -> Unit = {},
    viewModel: HouseViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()

    // Sunrise background transition when a good workout occurred (SPEC Sec 8.4)
    val backgroundBrush = if (state.hasGoodWorkoutToday) {
        Brush.verticalGradient(
            colors = listOf(
                Color(0xFF2C1608), // dawn amber glow
                Color(0xFF1E1018), // twilight purple
                HauntedBlack
            )
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(
                HauntedDarkGray,
                HauntedBlack
            )
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundBrush)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState())
        ) {
            // Header Bar: Manor Title + Diagnostic / Probe shortcut
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "🏰 Haunted Manor",
                        style = MaterialTheme.typography.titleLarge.copy(
                            color = AmberAccent,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (state.isSyncing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(32.dp).padding(4.dp),
                            color = AmberAccent,
                            strokeWidth = 2.dp
                        )
                    } else {
                        IconButton(onClick = { viewModel.syncHealthData() }) {
                            Icon(
                                Icons.Default.Sync,
                                contentDescription = "Sync Samsung Health",
                                tint = AmberAccent.copy(alpha = 0.8f)
                            )
                        }
                    }
                    IconButton(onClick = onNavigateToProbe) {
                        Icon(
                            Icons.Default.BugReport,
                            contentDescription = "Sensor Probe & JSON Export",
                            tint = AmberAccent.copy(alpha = 0.8f)
                        )
                    }
                }
            }

            if (state.hasGoodWorkoutToday) {
                Text(
                    "🌅 Sunrise over the manor: workout target achieved",
                    color = AmberLight,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(Modifier.height(12.dp))

            when (val result = state.ageResult) {
                null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = AmberAccent)
                    }
                }

                is AgeResult.Insufficient -> {
                    InsufficientCard(
                        result = result,
                        isSyncing = state.isSyncing,
                        onSyncClick = { viewModel.syncHealthData() }
                    )
                }

                is AgeResult.Computed -> {
                    // Headline Biological Age + Range + Pace
                    AgeHeadlineCard(result, hasElevatedRhr = state.hasElevatedSleepingRhr)

                    Spacer(Modifier.height(16.dp))

                    Text(
                        "Nine Rooms of the Body Manor",
                        color = GhostWhite,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "Flickering lights = sleep disruption • Ghosts = pulse spikes",
                        color = MutedWhite,
                        fontSize = 11.sp
                    )

                    Spacer(Modifier.height(8.dp))

                    // 3x3 Grid of Haunted Manor Rooms
                    RoomsGrid(result.perMetricYears)

                    Spacer(Modifier.height(16.dp))

                    // Ghost Doctor Button
                    Button(
                        onClick = { viewModel.fetchGhostDoctor() },
                        colors = ButtonDefaults.buttonColors(containerColor = HauntedDarkGray),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, AmberAccent.copy(alpha = 0.4f), RoundedCornerShape(8.dp)),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = AmberAccent)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Consult the Ghost Doctor",
                            color = GhostWhite,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Spacer(Modifier.height(24.dp))
                }
            }
        }

        // Ghost Doctor modal dialog
        state.ghostDoctorMessage?.let { msg ->
            GhostDoctorBubble(msg, onDismiss = { viewModel.dismissGhostDoctor() })
        }

        if (state.isLoadingGhost) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.5f)),
                contentAlignment = Alignment.Center
            ) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = HauntedDarkGray),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(
                        Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(color = AmberAccent)
                        Spacer(Modifier.height(12.dp))
                        Text("Summoning Ghost Doctor…", color = GhostWhite, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun InsufficientCard(
    result: AgeResult.Insufficient,
    isSyncing: Boolean,
    onSyncClick: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = HauntedDarkGray),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp)
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("🕯 Calibrating Manor", color = AmberLight, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                result.message,
                color = GhostWhite,
                fontSize = 14.sp
            )
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { (result.daysAvailable / 21f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(6.dp),
                color = AmberAccent,
                trackColor = HauntedGray
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Requires at least 21 days of data and 4 distinct metrics before revealing your biological age.",
                color = MutedWhite,
                fontSize = 12.sp
            )

            Spacer(Modifier.height(16.dp))
            Button(
                onClick = onSyncClick,
                enabled = !isSyncing,
                colors = ButtonDefaults.buttonColors(containerColor = AmberAccent),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp)
            ) {
                if (isSyncing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = HauntedBlack,
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Reading Samsung Health...", color = HauntedBlack, fontWeight = FontWeight.Bold)
                } else {
                    Icon(Icons.Default.Sync, contentDescription = null, tint = HauntedBlack)
                    Spacer(Modifier.width(8.dp))
                    Text("Sync Samsung Health Now", color = HauntedBlack, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(Modifier.height(8.dp))
            Text(
                "Tip: Toggle Demo Mode in the top bar to preview the full manor experience with bundled data.",
                color = AmberLight.copy(alpha = 0.8f),
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun AgeHeadlineCard(result: AgeResult.Computed, hasElevatedRhr: Boolean) {
    // Floating ghost animation when sleeping RHR is high or notable spike (SPEC Sec 8.4)
    val infiniteTransition = rememberInfiniteTransition(label = "ghostFloat")
    val ghostOffsetY by infiniteTransition.animateFloat(
        initialValue = -4f,
        targetValue = 4f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ghostY"
    )

    Card(
        colors = CardDefaults.cardColors(containerColor = HauntedDarkGray),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, HauntedGray, RoundedCornerShape(16.dp))
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("ESTIMATED EQUIVALENT AGE", color = MutedWhite, fontSize = 11.sp, fontWeight = FontWeight.Bold)

                if (result.isFullyCalibrated) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MutedGreenLight, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Fully Calibrated (90d)", color = MutedGreenLight, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    Text("Calibrated (21d)", color = AmberLight, fontSize = 10.sp)
                }
            }

            Spacer(Modifier.height(4.dp))

            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Text(
                        text = "%.0f".format(result.weeklyAge),
                        fontSize = 58.sp,
                        fontWeight = FontWeight.Black,
                        color = AmberAccent
                    )
                    Text(
                        text = "Likely range: %.0f to %.0f".format(result.rangeLow, result.rangeHigh),
                        fontSize = 14.sp,
                        color = GhostWhite,
                        fontWeight = FontWeight.Medium
                    )
                }

                // If ghosts present: show floating ghost indicator
                if (hasElevatedRhr || (result.perMetricYears["resting_hr"] ?: 0.0) > 0.5) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.offset(y = ghostOffsetY.dp)
                    ) {
                        Text("👻", fontSize = 28.sp)
                        Text("Night Pulse Spikes", color = DangerRedLight, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = HauntedGray, thickness = 0.5.dp)
            Spacer(Modifier.height(8.dp))

            // Pace of aging
            val paceLabel = when {
                result.paceOfAging < 0.95 -> "Decelerating (Rejuvenating)"
                result.paceOfAging > 1.05 -> "Accelerating"
                else -> "Steady (1.0× Calendar Pace)"
            }
            val paceColor = when {
                result.paceOfAging < 0.95 -> MutedGreenLight
                result.paceOfAging > 1.05 -> DangerRedLight
                else -> GhostWhite
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Pace of Aging:", color = MutedWhite, fontSize = 12.sp)
                Text("%.2f×  ($paceLabel)".format(result.paceOfAging), color = paceColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

private data class RoomInfo(
    val key: String,
    val roomName: String,
    val icon: String,
    val isSleepRoom: Boolean = false
)

@Composable
private fun RoomsGrid(perMetricYears: Map<String, Double>) {
    val rooms = listOf(
        RoomInfo("sleep_duration", "Bed Chamber", "🛏", isSleepRoom = true),
        RoomInfo("sleep_consistency", "Clock Tower", "🕰", isSleepRoom = true),
        RoomInfo("steps", "Grounds", "👟"),
        RoomInfo("hr_zones_low", "Furnace", "🫁"),
        RoomInfo("hr_zones_high", "Fire Spire", "🔥"),
        RoomInfo("strength", "Armory", "⚔️"),
        RoomInfo("vo2max", "Sanctum", "❤️"),
        RoomInfo("resting_hr", "Pulse Crypt", "🩺"),
        RoomInfo("lean_mass", "Crucible", "⚖️")
    )

    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.height(300.dp)
    ) {
        items(rooms) { room ->
            val delta = perMetricYears[room.key] ?: 0.0
            RoomTile(room, delta)
        }
    }
}

@Composable
private fun RoomTile(room: RoomInfo, delta: Double) {
    // Bad sleep flicker animation (SPEC Sec 8.4: Bad sleep night -> flickering lights)
    val isBadSleep = room.isSleepRoom && delta > 0.3
    val infiniteTransition = rememberInfiniteTransition(label = "lightFlicker")
    val flickerAlpha by if (isBadSleep) {
        infiniteTransition.animateFloat(
            initialValue = 0.35f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(250, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "flicker"
        )
    } else {
        remember { mutableFloatStateOf(1.0f) }
    }

    val (bg, border) = when {
        delta > 1.0 -> DangerRed.copy(alpha = 0.4f) to DangerRedLight
        delta > 0.1 -> AmberAccent.copy(alpha = 0.25f) to AmberAccent
        delta < -0.1 -> MutedGreen.copy(alpha = 0.25f) to MutedGreenLight
        else -> HauntedDarkGray to HauntedGray
    }

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .alpha(flickerAlpha)
            .background(bg, RoundedCornerShape(10.dp))
            .border(1.dp, border, RoundedCornerShape(10.dp))
            .padding(6.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(room.icon, fontSize = 22.sp)
            Spacer(Modifier.height(2.dp))
            Text(
                room.roomName,
                fontSize = 10.sp,
                color = GhostWhite,
                fontWeight = FontWeight.Medium
            )
            val sign = if (delta > 0) "+" else if (delta < 0) "" else "±"
            Text(
                "$sign%.1f".format(delta),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = if (delta > 0.05) DangerRedLight else if (delta < -0.05) MutedGreenLight else MutedWhite
            )
        }
    }
}

@Composable
private fun GhostDoctorBubble(message: String, onDismiss: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.75f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = HauntedDarkGray),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .padding(24.dp)
                .border(1.dp, AmberAccent.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                .clickable(enabled = false) {} // consume click
        ) {
            Column(Modifier.padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("👻", fontSize = 24.sp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "The Ghost Doctor Whispers…",
                        color = AmberAccent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = message,
                    color = GhostWhite,
                    lineHeight = 22.sp,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = AmberAccent),
                    modifier = Modifier.align(Alignment.End),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("Depart, Spirit", color = HauntedBlack, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
