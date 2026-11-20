package com.watchage.ui.breakdown

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.watchage.engine.AgeResult
import com.watchage.ui.theme.*
import kotlin.math.abs

@Composable
fun BreakdownScreen(viewModel: BreakdownViewModel = hiltViewModel()) {
    val result by viewModel.result.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HauntedBlack)
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Text("📊 Age Breakdown", style = MaterialTheme.typography.headlineMedium.copy(color = AmberAccent, fontWeight = FontWeight.Bold))
        Spacer(Modifier.height(16.dp))

        when (val r = result) {
            null -> CircularProgressIndicator(color = AmberAccent, modifier = Modifier.align(Alignment.CenterHorizontally))
            is AgeResult.Insufficient -> Text("Need ${21 - r.daysAvailable} more days of data.", color = MutedWhite)
            is AgeResult.Computed -> BreakdownBars(r.perMetricYears)
        }
    }
}

@Composable
private fun BreakdownBars(perMetricYears: Map<String, Double>) {
    val labels = mapOf(
        "sleep_duration" to "Sleep Duration",
        "sleep_consistency" to "Sleep Rhythm",
        "steps" to "Steps",
        "hr_zones_low" to "Moderate Cardio",
        "hr_zones_high" to "Vigorous Cardio",
        "strength" to "Strength",
        "vo2max" to "VO2max",
        "resting_hr" to "Resting HR",
        "lean_mass" to "Lean Mass"
    )

    val maxAbs = perMetricYears.values.maxOfOrNull { abs(it) }?.coerceAtLeast(1.0) ?: 1.0

    perMetricYears.forEach { (key, delta) ->
        val label = labels[key] ?: key
        val fraction = (abs(delta) / maxAbs).toFloat().coerceIn(0f, 1f)
        val barColor = if (delta > 0) DangerRedLight else MutedGreenLight

        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(label, color = GhostWhite, fontSize = 13.sp)
                Text("%+.2f yrs".format(delta), color = barColor, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(4.dp))
            Box(modifier = Modifier.fillMaxWidth().height(10.dp).background(HauntedGray)) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(fraction)
                        .background(barColor)
                )
            }
        }
        Divider(color = HauntedGray.copy(alpha = 0.5f))
    }
}
