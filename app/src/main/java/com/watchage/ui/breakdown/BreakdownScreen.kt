package com.watchage.ui.breakdown

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
        Text(
            "📊 Age Impact Breakdown",
            style = MaterialTheme.typography.headlineMedium.copy(color = AmberAccent, fontWeight = FontWeight.Bold)
        )
        Text(
            "Mortality hazard shifts relative to WHOOP-aligned health targets",
            color = MutedWhite,
            fontSize = 12.sp
        )
        Spacer(Modifier.height(16.dp))

        when (val r = result) {
            null -> CircularProgressIndicator(color = AmberAccent, modifier = Modifier.align(Alignment.CenterHorizontally))
            is AgeResult.Insufficient -> {
                Card(
                    colors = CardDefaults.cardColors(containerColor = HauntedDarkGray),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text("🕯 Insufficient Data", color = AmberLight, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Need ${21 - r.daysAvailable} more days of data to compute individual metric contributions.",
                            color = MutedWhite,
                            fontSize = 13.sp
                        )
                    }
                }
            }
            is AgeResult.Computed -> BreakdownBars(r.perMetricYears)
        }
    }
}

private data class MetricMeta(
    val name: String,
    val target: String,
    val citation: String,
    val cluster: String
)

@Composable
private fun BreakdownBars(perMetricYears: Map<String, Double>) {
    val meta = mapOf(
        "vo2max" to MetricMeta("Cardiorespiratory (VO2max)", "Target: 40-46 mL/kg/min", "Kodama 2009 JAMA", "Fitness"),
        "resting_hr" to MetricMeta("Sleeping Resting HR", "Target: 60 bpm (M) / 64 bpm (F)", "Zhang 2016 CMAJ", "Fitness"),
        "lean_mass" to MetricMeta("Lean Body Mass %", "Target: ≥80% (M) / ≥67% (F)", "Jayedi 2022 Int J Obes", "Fitness"),
        "steps" to MetricMeta("Daily Steps", "Target: 8,000 / day (5,600 if 60+)", "Paluch 2022 Lancet", "Activity"),
        "hr_zones_low" to MetricMeta("Moderate Aerobic (Z1-3)", "Target: ≥100 min/wk", "Lee 2022 Circulation", "Activity"),
        "hr_zones_high" to MetricMeta("Vigorous Aerobic (Z4-5)", "Target: ≥10 min/wk", "Lee 2022 Circulation", "Activity"),
        "strength" to MetricMeta("Strength Training", "Target: ≥40 min/wk (reward-only)", "Momma 2022 BJSM", "Activity"),
        "sleep_consistency" to MetricMeta("Sleep Regularity Index", "Target: SRI ≥ 70", "Windred 2024 SLEEP", "Sleep"),
        "sleep_duration" to MetricMeta("Sleep Duration", "Target: 7–9 h/night", "Cappuccio 2010 SLEEP", "Sleep")
    )

    val maxAbs = perMetricYears.values.maxOfOrNull { abs(it) }?.coerceAtLeast(1.0) ?: 1.0

    // Group by cluster
    listOf("Fitness", "Activity", "Sleep").forEach { clusterName ->
        Text(
            text = "⚡ $clusterName Cluster",
            color = AmberLight,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)
        )

        val clusterKeys = meta.filter { it.value.cluster == clusterName }.keys
        clusterKeys.forEach { key ->
            val delta = perMetricYears[key] ?: 0.0
            val info = meta[key] ?: MetricMeta(key, "", "", "")
            val fraction = (abs(delta) / maxAbs).toFloat().coerceIn(0f, 1f)
            val barColor = if (delta > 0.05) DangerRedLight else if (delta < -0.05) MutedGreenLight else MutedWhite

            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(info.name, color = GhostWhite, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text("${info.target} • ${info.citation}", color = MutedWhite, fontSize = 11.sp)
                    }
                    val sign = if (delta > 0) "+" else if (delta < 0) "" else "±"
                    Text(
                        "$sign%.1f yrs".format(delta),
                        color = barColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .background(HauntedGray, RoundedCornerShape(4.dp))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(fraction)
                            .background(barColor, RoundedCornerShape(4.dp))
                    )
                }
            }
            HorizontalDivider(color = HauntedGray.copy(alpha = 0.5f), thickness = 0.5.dp)
        }
    }
}
