package com.watchage.ui.probe

import com.watchage.ui.components.LocalBottomBarPadding
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.watchage.data.db.HealthSnapshot
import com.watchage.ui.theme.AmberAccent
import com.watchage.ui.theme.HauntedDarkGray
import com.watchage.ui.theme.Premium

@Composable
fun ProbeScreen(viewModel: ProbeViewModel = hiltViewModel()) {
    val snapshot by viewModel.latestSnapshot.collectAsState()
    val status by viewModel.exportStatus.collectAsState()

    CompositionLocalProvider(LocalContentColor provides Premium.TextPrimary) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()).padding(LocalBottomBarPadding.current)
    ) {
        Text("Raw Health Probe", style = MaterialTheme.typography.headlineMedium, color = AmberAccent)
        Spacer(Modifier.height(16.dp))

        if (snapshot == null) {
            Text("No snapshot data recorded yet — trigger a sync or run demo mode.")
        } else {
            snapshot?.let { ProbeTable(it) }
        }

        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = { viewModel.syncNow() },
                colors = ButtonDefaults.buttonColors(containerColor = AmberAccent)
            ) {
                Text("Sync Samsung Health")
            }
            Button(
                onClick = { viewModel.exportJson() },
                colors = ButtonDefaults.buttonColors(containerColor = HauntedDarkGray)
            ) {
                Text("Export JSON")
            }
        }
        status?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, style = MaterialTheme.typography.bodySmall)
        }
    }
    }
}

@Composable
private fun ProbeTable(s: HealthSnapshot) {
    @Composable
    fun Row(label: String, value: String) {
        androidx.compose.foundation.layout.Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = Premium.TextSecondary)
            Text(value, style = MaterialTheme.typography.bodyMedium, color = Premium.TextPrimary)
        }
        HorizontalDivider(color = Premium.CardEdge)
    }

    Row("Date", s.date)
    Row("Sleep duration (h)", s.sleepDurationHours?.format(2) ?: "—")
    Row("Sleep SRI", s.sleepRegularityIndex?.format(1) ?: "—")
    Row("Steps/day", s.stepsPerDay?.toLong()?.toString() ?: "—")
    Row("HR zones 1–3 (min/wk)", s.hrZonesLowMinPerWeek?.format(1) ?: "—")
    Row("HR zones 4–5 (min/wk)", s.hrZonesHighMinPerWeek?.format(1) ?: "—")
    Row("Strength (min/wk)", s.strengthMinPerWeek?.format(1) ?: "—")
    Row("VO2max (mL/kg/min)", s.vo2MaxMlKgMin?.format(1) ?: "—")
    Row("Resting HR (bpm)", s.restingHrBpm?.format(1) ?: "—")
    Row("Lean mass fraction", s.leanMassFraction?.format(3) ?: "—")
    Row("Chronological age", s.chronologicalAge?.format(1) ?: "—")
}

private fun Double.format(decimals: Int) = "%.${decimals}f".format(this)
