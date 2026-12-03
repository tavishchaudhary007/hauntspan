package com.watchage.ui.house

import com.watchage.ui.components.LocalBottomBarPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.watchage.Evidence
import com.watchage.engine.AgeResult
import com.watchage.engine.MetricFreshness
import com.watchage.engine.MetricKeys
import com.watchage.engine.MetricSeriesBuilder
import com.watchage.engine.MetricValue
import com.watchage.engine.NightSignals
import com.watchage.ui.AppControls
import com.watchage.ui.components.GlassCard
import com.watchage.ui.components.MetricCatalog
import com.watchage.ui.components.MetricInfo
import com.watchage.ui.components.StateChip
import com.watchage.ui.components.TagChip
import com.watchage.ui.components.formatYears
import com.watchage.ui.house.stage.HauntedStage
import com.watchage.ui.theme.MetricState
import com.watchage.ui.theme.Premium
import com.watchage.ui.theme.PremiumType
import kotlin.math.roundToInt
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.runtime.mutableIntStateOf

private const val EM_DASH = "\u2014"

/** How much of the stage stays visible once the pumpkin has shrunk and pinned (share of its full height). */
private const val STAGE_MIN_SHARE = 0.42f

/**
 * Home. Top half: the stage (3D age on a plinth, lamps, ghosts). Bottom half: the ghost doctor
 * and one card per metric. Before anything is connected: an empty stage with two buttons.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HouseScreen(
    controls: AppControls,
    onNavigateToGhostChat: () -> Unit = {},
    onOpenMetric: (String) -> Unit = {},
    onOpenHeartJar: () -> Unit = {},
    onCallFuture: () -> Unit = {},
    viewModel: HouseViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val pullToRefreshState = rememberPullToRefreshState()

    if (pullToRefreshState.isRefreshing) {
        LaunchedEffect(true) { viewModel.syncHealthData() }
    }
    LaunchedEffect(state.isSyncing) {
        if (state.isSyncing) pullToRefreshState.startRefresh() else pullToRefreshState.endRefresh()
    }

    val firstRun = controls.isFirstRun
    val result = state.ageResult
    val ageText: String? = when {
        firstRun -> EM_DASH
        result == null -> null
        result is AgeResult.Computed -> result.weeklyAge.roundToInt().toString()
        else -> EM_DASH
    }

    // Heartbeat on open: once per app launch, at last night's sleeping resting heart rate.
    val context = androidx.compose.ui.platform.LocalContext.current
    val sleepRhr = state.snapshots.sortedBy { it.date }.lastOrNull { it.sleepRhrBpm != null }?.sleepRhrBpm
    LaunchedEffect(sleepRhr, ageText, firstRun) {
        if (!firstRun && sleepRhr != null && ageText != null && Heartbeat.claimThisLaunch()) Heartbeat.play(context, sleepRhr)
    }

    // Cobwebs on the age numbers: more stale rooms, bigger webs.
    val webLevel = remember(state.snapshots, controls.isDemoMode, firstRun) {
        if (firstRun) 0f else {
            val today = MetricFreshness.today(state.snapshots, controls.isDemoMode)
            MetricFreshness.stageLevel(MetricFreshness.staleRooms(state.snapshots, today))
        }
    }

    // One scroll for the whole page (user request): the stage, its floor and light reflection all go up.
    // The pumpkin shrinks on the way; once it reaches the top the stage pins there at STAGE_MIN_SHARE of
    // its height, and the Ghost Doctor card, then the rooms, slide under it and are cut off by it.
    // Everything is read at draw/layout time, so scrolling never recomposes.
    val pageScroll = rememberScrollState()
    var pageH by remember { mutableIntStateOf(0) }
    val stageH = { (pageH * 0.5f).roundToInt() }
    val shiftMax = { (stageH() * (1f - STAGE_MIN_SHARE)).roundToInt().coerceAtLeast(1) }
    val shiftOf = { pageScroll.value.coerceAtMost(shiftMax()) }
    val collapseOf: () -> Float = { shiftOf().toFloat() / shiftMax() }

    Box(
        Modifier
            .fillMaxSize()
            .background(Premium.Void)
            .onSizeChanged { pageH = it.height }
            .nestedScroll(pullToRefreshState.nestedScrollConnection)
    ) {
        // User update 3 Dec: while the Ghost Doctor's reply (or its wait) is open, the page behind it is blurred, so the reply reads
        // on frosted glass (Android 12+; older phones keep the dark scrim).
        val overlay = state.ghostDoctorMessage != null || state.isLoadingGhost
        Column(Modifier.fillMaxSize().then(if (overlay) Modifier.blur(20.dp) else Modifier).verticalScroll(pageScroll)) {
            HauntedStage(
                signals = if (firstRun) com.watchage.ui.house.stage.StageSignals() else state.stageSignals,
                ageText = ageText,
                isDemo = controls.isDemoMode,
                webLevel = webLevel,
                collapse = collapseOf,
                pinTop = { shiftOf().toFloat() },
                modifier = Modifier
                    .fillMaxWidth()
                    .layout { m, c ->
                        val h = stageH().coerceAtLeast(1)
                        val p = m.measure(androidx.compose.ui.unit.Constraints.fixed(c.maxWidth, h))
                        layout(p.width, h) { p.place(0, 0) }
                    }
                    // Drawn above the rooms, so they pass under it.
                    .zIndex(1f)
                    // Past the pin point, hold the stage in place: its bottom stays at STAGE_MIN_SHARE.
                    .graphicsLayer { translationY = (pageScroll.value - shiftMax()).coerceAtLeast(0).toFloat() }
            ) {
                when {
                    firstRun -> FirstRunButtons(controls)
                    result is AgeResult.Computed -> Text(
                        "likely ${result.rangeLow.roundToInt()} to ${result.rangeHigh.roundToInt()}" +
                            "  \u00B7  pace ${"%.2f".format(result.paceOfAging)}\u00D7",
                        style = PremiumType.Body
                    )
                    result is AgeResult.Insufficient -> Text(
                        "calibrating  \u00B7  ${result.daysAvailable} of ${Evidence.MIN_DATA_DAYS} days",
                        style = PremiumType.Body
                    )
                    else -> Unit
                }
            }

            Column(
                Modifier
                    .fillMaxWidth()
                    // At least the rest of the page, so the pumpkin can always reach its pinned size.
                    .heightIn(min = with(androidx.compose.ui.platform.LocalDensity.current) { (pageH - stageH() * STAGE_MIN_SHARE).coerceAtLeast(0f).toDp() })
                    // The rooms sit on a gradient from the stage's purple down to black.
                    .background(Brush.verticalGradient(listOf(com.watchage.ui.house.stage.StageBackdrop, Color.Black)))
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    // Room for the floating glass bar
                    .padding(LocalBottomBarPadding.current),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (firstRun) {
                    FirstRunNote()
                } else {
                    GhostDoctorCard(
                        line = ghostLine(result),
                        onConsult = { viewModel.fetchGhostDoctor() },
                        onAsk = onNavigateToGhostChat
                    )
                    MetricGrid(state.snapshots, result, state.chronologicalAge, onOpenMetric)
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Your age: ${state.chronologicalAge.roundToInt()}", style = PremiumType.Small)
                        TextButton(onClick = { viewModel.openAgeEditDialog() }) {
                            Text("Edit", color = Premium.Lamp)
                        }
                    }
                }
            }
        }

        state.ghostDoctorMessage?.let { msg ->
            GhostDoctorBubble(msg, onDismiss = { viewModel.dismissGhostDoctor() })
        }
        if (state.isLoadingGhost) {
            androidx.activity.compose.BackHandler { viewModel.dismissGhostDoctor() }
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center
            ) {
                GlassCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(color = Premium.Lamp, modifier = Modifier.width(24.dp).height(24.dp))
                        Spacer(Modifier.width(12.dp))
                        Text("The ghost doctor is listening\u2026", style = PremiumType.Body)
                    }
                }
            }
        }
        if (state.showAgeEditDialog) {
            AgeEditDialog(
                currentAge = state.chronologicalAge,
                onConfirm = { viewModel.setChronologicalAge(it) },
                onDismiss = { viewModel.dismissAgeEditDialog() }
            )
        }
        PullToRefreshContainer(
            state = pullToRefreshState,
            modifier = Modifier.align(Alignment.TopCenter),
            containerColor = Premium.Card,
            contentColor = Premium.Lamp
        )
        // Heart in a Jar entry point (spec heart-in-a-jar HJ-1), top right, above the stage.
        com.watchage.ui.pulse.JarIconButton(
            onClick = onOpenHeartJar,
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 4.dp)
        )
        // Future Self Call entry (spec future-self-call FS-1.1, user request): top left, above the stage.
        com.watchage.ui.futureself.FutureCallIcon(
            onClick = onCallFuture,
            modifier = Modifier.align(Alignment.TopStart).padding(top = 4.dp, start = 4.dp)
        )
    }
}

@Composable
private fun FirstRunButtons(controls: AppControls) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(
            onClick = controls.onGrantAccess,
            colors = ButtonDefaults.buttonColors(containerColor = Premium.Lamp, contentColor = Premium.Void)
        ) { Text("Grant Access") }
        OutlinedButton(
            onClick = { controls.onSetDemoMode(true) },
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Premium.TextPrimary)
        ) { Text("Try demo mode") }
    }
}

@Composable
private fun FirstRunNote() {
    GlassCard {
        Text("WELCOME", style = PremiumType.Section)
        Spacer(Modifier.height(8.dp))
        Text(
            "Hauntspan reads sleep, heart rate, steps and workouts from Samsung Health on this phone. " +
                "Only summary numbers ever leave it, and only to the ghost doctor. " +
                "No watch yet? Try demo mode to look around.",
            style = PremiumType.Body
        )
    }
}

/** One short line for the ghost doctor card: the top notable event. Same events the ghosts show. */
private fun ghostLine(result: AgeResult?): String = when (result) {
    is AgeResult.Computed ->
        result.notableEvents.firstOrNull { NightSignals.isNightEvent(it) }
            ?: result.notableEvents.firstOrNull()
            ?: "All quiet in the manor."
    is AgeResult.Insufficient -> "Still collecting: ${result.daysAvailable} of ${Evidence.MIN_DATA_DAYS} days so far."
    null -> "The ghost doctor is waking up\u2026"
}

@Composable
private fun GhostDoctorCard(line: String, onConsult: () -> Unit, onAsk: () -> Unit) {
    GlassCard(Modifier.fillMaxWidth()) {
        Text("GHOST DOCTOR", style = PremiumType.Section)
        Spacer(Modifier.height(6.dp))
        Text(line, style = PremiumType.Body.copy(color = Premium.TextPrimary))
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onConsult,
                colors = ButtonDefaults.buttonColors(containerColor = Premium.Lamp, contentColor = Premium.Void)
            ) { Text("Consult") }
            OutlinedButton(
                onClick = onAsk,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Premium.TextPrimary)
            ) { Text("Ask a question") }
        }
    }
}

@Composable
private fun MetricGrid(
    snapshots: List<com.watchage.data.db.HealthSnapshot>,
    result: AgeResult?,
    age: Double,
    onOpen: (String) -> Unit
) {
    val values = remember(snapshots, age) {
        MetricKeys.ALL.associateWith { MetricSeriesBuilder.current(it, snapshots, age) }
    }
    val years = (result as? AgeResult.Computed)?.perMetricYears
    Text("THE NINE ROOMS", style = PremiumType.Section)
    MetricCatalog.all.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            pair.forEach { info ->
                MetricCard(
                    info = info,
                    value = values[info.key] ?: MetricValue(null),
                    years = years?.get(info.key),
                    onClick = { onOpen(info.key) },
                    modifier = Modifier.weight(1f)
                )
            }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun MetricCard(
    info: MetricInfo,
    value: MetricValue,
    years: Double?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    GlassCard(modifier = modifier, onClick = onClick) {
        Text(info.room.uppercase(), style = PremiumType.Section)
        Spacer(Modifier.height(2.dp))
        Text(info.name, style = PremiumType.Body.copy(color = Premium.TextPrimary))
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(info.format(value.value), style = PremiumType.NumberSmall)
            if (value.value != null && info.unit.isNotEmpty()) {
                Spacer(Modifier.width(4.dp))
                Text(info.unit, style = PremiumType.Small)
            }
        }
        Spacer(Modifier.height(6.dp))
        if (years != null) {
            val state = MetricState.forYears(years)
            Text(formatYears(years), style = PremiumType.Body.copy(color = state.color))
            Spacer(Modifier.height(4.dp))
            StateChip(state)
        } else {
            Text("Calibrating", style = PremiumType.Small)
        }
        if (value.estimated) {
            Spacer(Modifier.height(4.dp))
            TagChip("Estimated")
        } else if (value.value == null) {
            Spacer(Modifier.height(4.dp))
            TagChip("No data yet")
        }
    }
}

@Composable
private fun GhostDoctorBubble(message: String, onDismiss: () -> Unit) {
    // Back closes the reply and stays on Home (user update 3 Dec: it used to leave the app).
    androidx.activity.compose.BackHandler(onBack = onDismiss)
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.padding(24.dp).clickable(enabled = false) {}
                .clip(shape)
                .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.14f), Color.White.copy(alpha = 0.06f))))
                .background(Color(0xFF0E0A14).copy(alpha = 0.55f))
                .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.32f), Color.White.copy(alpha = 0.08f))), shape)
                .padding(20.dp)
        ) {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                Text("THE GHOST DOCTOR WHISPERS", style = PremiumType.Section)
                Spacer(Modifier.height(12.dp))
                Text(message, style = PremiumType.Body.copy(color = Premium.TextPrimary))
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = Premium.Lamp, contentColor = Premium.Void),
                    modifier = Modifier.align(Alignment.End),
                    shape = RoundedCornerShape(50)
                ) { Text("Close") }
            }
        }
    }
}

@Composable
private fun AgeEditDialog(currentAge: Double, onConfirm: (Double) -> Unit, onDismiss: () -> Unit) {
    var textValue by remember { mutableStateOf("%.0f".format(currentAge)) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Premium.Card,
        title = { Text("Your age", style = PremiumType.CardTitle) },
        text = {
            Column {
                Text("Set your real age. The equivalent age and the pace are measured from it.", style = PremiumType.Body)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = textValue,
                    onValueChange = { textValue = it; errorMessage = null },
                    label = { Text("Age (years)") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Premium.TextPrimary,
                        unfocusedTextColor = Premium.TextPrimary,
                        focusedBorderColor = Premium.Lamp,
                        unfocusedBorderColor = Premium.CardEdge,
                        focusedLabelColor = Premium.Lamp,
                        unfocusedLabelColor = Premium.TextMuted
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                errorMessage?.let { Text(it, style = PremiumType.Small.copy(color = Premium.Bad), textAlign = TextAlign.Start) }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val age = textValue.toDoubleOrNull()
                    if (age != null && age in MIN_AGE..MAX_AGE) onConfirm(age)
                    else errorMessage = "Enter an age between ${MIN_AGE.roundToInt()} and ${MAX_AGE.roundToInt()}"
                },
                colors = ButtonDefaults.buttonColors(containerColor = Premium.Lamp, contentColor = Premium.Void)
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Premium.TextSecondary) } }
    )
}

private const val MIN_AGE = 10.0
private const val MAX_AGE = 110.0
