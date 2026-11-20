package com.watchage.ui.about

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchage.Evidence
import com.watchage.ui.theme.*

@Composable
fun AboutScreen() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HauntedBlack)
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Text("ℹ️ About Watch Age", style = MaterialTheme.typography.headlineMedium.copy(color = AmberAccent, fontWeight = FontWeight.Bold))
        Spacer(Modifier.height(16.dp))

        Section("Nine Metrics") {
            listOf(
                "🛏 Sleep Duration" to "Target: ${Evidence.SLEEP_DURATION_REFERENT_HOURS} h/night. Less sleep → biologically older.",
                "🌙 Sleep Consistency (SRI)" to "Sleep Regularity Index [0–100]. SRI = 100 (identical times) = no age cost.",
                "👟 Daily Steps" to "Target: ${Evidence.STEPS_REFERENT_PER_DAY.toLong()} steps/day.",
                "🫁 Moderate Cardio (HR zones 1–3)" to "Target: ${Evidence.HR_ZONES_LOW_REFERENT_MIN_PER_WEEK.toInt()} min/week.",
                "🔥 Vigorous Cardio (HR zones 4–5)" to "Target: ${Evidence.HR_ZONES_HIGH_REFERENT_MIN_PER_WEEK.toInt()} min/week. Capped at 4× to prevent overflow.",
                "💪 Strength" to "Target: ${Evidence.STRENGTH_REFERENT_MIN_PER_WEEK.toInt()} min/week.",
                "❤️ VO2max" to "Referent: ${Evidence.VO2MAX_REFERENT} mL/kg/min. Jurca fallback used when unavailable.",
                "🩺 Resting HR" to "Target: ≤ ${Evidence.RESTING_HR_REFERENT_BPM.toInt()} bpm. Lower is better.",
                "⚖️ Lean Body Mass" to "Referent: ${(Evidence.LEAN_MASS_REFERENT_FRACTION * 100).toInt()}% of body weight. Missing → +${Evidence.LEAN_MASS_MISSING_PENALTY_YEARS} year penalty."
            ).forEach { (title, desc) ->
                MetricRow(title, desc)
            }
        }

        Spacer(Modifier.height(16.dp))
        Section("Age Formula") {
            Text(
                "delta_years = ${Evidence.FORMULA_SCALAR.toInt()} × ln(metric / referent)\n" +
                "weeklyAge = chronologicalAge + Σ(weight × delta)",
                color = AmberLight, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = 13.sp
            )
            Spacer(Modifier.height(8.dp))
            Text("Each metric contributes equally (1/9 weight). Cluster overlap dampens correlated metrics by ${(Evidence.CLUSTER_OVERLAP_DAMPEN * 100).toInt()}%.", color = MutedWhite, fontSize = 13.sp)
        }

        Spacer(Modifier.height(16.dp))
        Section("±${Evidence.CLAMP_YEARS.toInt()}-Year Clamp") {
            Text("Results are pinned within ±${Evidence.CLAMP_YEARS.toInt()} years of your chronological age to prevent extreme outliers.", color = MutedWhite, fontSize = 13.sp)
        }

        Spacer(Modifier.height(16.dp))
        Section("21-Day Gate") {
            Text("The model activates only after ${Evidence.MIN_DATA_DAYS} days of data. It needs a full window to compute a stable result.", color = MutedWhite, fontSize = 13.sp)
        }

        Spacer(Modifier.height(16.dp))
        Section("Monte Carlo Range") {
            Text(
                "The range (${(Evidence.MONTE_CARLO_PERCENTILE_LOW * 100).toInt()}th–${(Evidence.MONTE_CARLO_PERCENTILE_HIGH * 100).toInt()}th percentile) is estimated from ${Evidence.MONTE_CARLO_SAMPLES} simulations " +
                "with ±${(Evidence.MONTE_CARLO_NOISE_FRACTION * 100).toInt()}% measurement noise per metric.",
                color = MutedWhite, fontSize = 13.sp
            )
        }

        Spacer(Modifier.height(16.dp))
        Section("Caveats") {
            Text(
                "Watch Age is for entertainment and self-reflection, not medical diagnosis. " +
                "All numbers are estimates with significant uncertainty. " +
                "Consult a qualified healthcare professional for medical advice.",
                color = DangerRedLight, fontSize = 13.sp
            )
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title, color = AmberAccent, fontWeight = FontWeight.Bold, fontSize = 16.sp)
    Spacer(Modifier.height(8.dp))
    Column { content() }
}

@Composable
private fun MetricRow(title: String, description: String) {
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Text(title, color = GhostWhite, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        Text(description, color = MutedWhite, fontSize = 12.sp)
    }
}
