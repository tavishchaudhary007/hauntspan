package com.watchage.ui.about

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
        Text(
            "ℹ️ About Watch Age",
            style = MaterialTheme.typography.headlineMedium.copy(color = AmberAccent, fontWeight = FontWeight.Bold)
        )
        Text(
            "Evidence-based mortality risk aggregation for Samsung Galaxy Watch",
            color = MutedWhite,
            fontSize = 12.sp
        )
        Spacer(Modifier.height(16.dp))

        Section("Core Philosophy: Health Targets, Not Averages") {
            Text(
                "Following the WHOOP biological age method, Watch Age anchors every metric on healthy, health-optimized targets rather than population averages. " +
                "Meeting every target yields an age shift of exactly 0. Better habits subtract years; deficiencies add years.",
                color = GhostWhite,
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
        }

        Spacer(Modifier.height(16.dp))
        Section("Nine Evidence-Based Metrics") {
            listOf(
                "❤️ Cardiorespiratory Fitness (VO2max)" to
                    "Kodama et al. 2009 JAMA (33 studies, 102k people): each +1 MET (+3.5 mL/kg/min) confers RR 0.87 (0.84–0.90). Target is 40–46 mL/kg/min for young adults, declining ~2 mL/kg/min per 5 years. If no outdoor runs exist in 60 days, estimated via Jurca 2005 non-exercise model at 0.5× weight.",
                "🩺 Sleeping Resting Heart Rate" to
                    "Zhang et al. 2016 CMAJ (46 cohorts, 1.25M people): each +10 bpm above target confers RR 1.09 (1.07–1.12). Lowest rolling 5-minute mean during sleep. Target: 60 bpm (male), 64 bpm (female). Lower subtracts years.",
                "⚖️ Lean Body Mass %" to
                    "Jayedi et al. 2022 Int J Obes: HR +11% per +10% body fat. Target is ≥80% lean mass for males, ≥67% for females. Missing data carries 0 penalty.",
                "👟 Daily Steps" to
                    "Paluch et al. 2022 Lancet Public Health (15 cohorts, 47k people) & del Pozo Cruz 2022: ~8.5% lower mortality hazard per +1,000 steps up to a 10,000 plateau. Target: 8,000 steps/day (<60) or 5,600 (60+).",
                "🫁 Moderate Aerobic Activity (HR Zones 1–3)" to
                    "Lee et al. 2022 Circulation (116k adults): dose-response curve from 40–59% HRR in logged workouts. Target: ≥100 min/week (<60) or ≥75 min/week (60+). Benefit scales up to 600 min/week.",
                "🔥 Vigorous Aerobic Activity (HR Zones 4–5)" to
                    "Lee et al. 2022 Circulation: ≥60% HRR workouts provide double the potency of moderate exercise. Target: ≥10 min/week (<60) or ≥7.5 min/week (60+). Capped at 300 min/week.",
                "💪 Muscle Strengthening" to
                    "Momma et al. 2022 Br J Sports Med (16 cohorts): reward-only metric. Logging ≥40 min/week of resistance, bodyweight, or circuit workouts subtracts ~1.9 years (RR 0.83). 0 min = 0 penalty.",
                "🌙 Sleep Regularity Index (SRI)" to
                    "Windred et al. 2024 SLEEP (61k UK Biobank participants) & Phillips 2017: +1 SD (10.7 points) sleep regularity confers 18.7% lower hazard (HR 0.813). Target SRI is 70.",
                "🛏 Sleep Duration" to
                    "Cappuccio et al. 2010 SLEEP (16 studies, 1.38M people): short sleep (<7h) adds risk (up to RR 1.12 at ≤5h). Target: 7–9 hours. Long sleep (>9h) is not penalized."
            ).forEach { (title, desc) ->
                MetricRow(title, desc)
            }
        }

        Spacer(Modifier.height(16.dp))
        Section("Cluster Correlation Correction") {
            Text(
                "Because fitness habits overlap (fit people walk more and have lower RHR), summing independent studies overcounts risk. " +
                "Metrics are grouped into 3 clusters:\n" +
                "  • Fitness: VO2max, Resting HR, Lean Mass\n" +
                "  • Activity: Steps, Moderate Cardio, Vigorous Cardio, Strength\n" +
                "  • Sleep: Sleep Regularity, Sleep Duration\n\n" +
                "Within each cluster, metrics are sorted by |ln(HR)|. The cluster total equals the largest hazard plus 50% of the rest. Cluster totals are then summed.",
                color = GhostWhite, fontSize = 13.sp, lineHeight = 18.sp
            )
        }

        Spacer(Modifier.height(16.dp))
        Section("Gompertz-WHOOP Age Conversion") {
            Card(
                colors = CardDefaults.cardColors(containerColor = HauntedDarkGray),
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(
                        "years = 10.0 × ln(HR_total)\nbiological_age = chronological_age + clamp(years, -10, +10)",
                        color = AmberLight,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        fontSize = 12.sp
                    )
                }
            }
            Text(
                "Mortality risk rises ~10% per year of age in adult humans. The final age shift is clamped to ±10 years.",
                color = MutedWhite, fontSize = 12.sp
            )
        }

        Spacer(Modifier.height(16.dp))
        Section("Monte Carlo Uncertainty (1,000 Draws)") {
            Text(
                "Single numbers are misleading. We perform 1,000 Monte Carlo draws sampling each study's published 95% confidence interval log-normally, " +
                "combined with sensor noise (VO2max SD = 5.0 mL/kg/min). The 10th to 90th percentiles define your likely age range.",
                color = GhostWhite, fontSize = 13.sp, lineHeight = 18.sp
            )
        }

        Spacer(Modifier.height(16.dp))
        Section("Data Gate & Calibration") {
            Text(
                "• Calibrating: Requires ≥21 valid days (out of 31) and at least 4 metrics before unlocking.\n" +
                "• Full Calibration: Achieved after 90 days of continuous recording.\n" +
                "• Pace of Aging: Compares your last-30-day projection held for 6 months against your baseline. 1.0× is steady; <1.0× is decelerating aging.",
                color = GhostWhite, fontSize = 13.sp, lineHeight = 18.sp
            )
        }

        Spacer(Modifier.height(16.dp))
        Card(
            colors = CardDefaults.cardColors(containerColor = HauntedDarkGray),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp)) {
                Text("⚠️ Important Caveat for Younger Adults", color = AmberAccent, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Epidemiological hazard ratios derive mostly from middle-aged and older cohorts, where Gompertz exponential mortality holds. " +
                    "For adults under ~30, read this number as 'the long-term risk profile your current habits carry', not literal biological degradation.",
                    color = GhostWhite, fontSize = 12.sp, lineHeight = 17.sp
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Watch Age is designed for wellness self-reflection and entertainment. It is not medical software and does not provide diagnosis.",
                    color = DangerRedLight, fontSize = 11.sp
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title, color = AmberAccent, fontWeight = FontWeight.Bold, fontSize = 15.sp)
    Spacer(Modifier.height(6.dp))
    Column { content() }
}

@Composable
private fun MetricRow(title: String, description: String) {
    Column(modifier = Modifier.padding(vertical = 5.dp)) {
        Text(title, color = GhostWhite, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Text(description, color = MutedWhite, fontSize = 12.sp, lineHeight = 16.sp)
    }
}
