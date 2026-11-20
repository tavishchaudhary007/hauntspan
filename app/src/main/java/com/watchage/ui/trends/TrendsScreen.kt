package com.watchage.ui.trends

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.watchage.ui.theme.*

@Composable
fun TrendsScreen(viewModel: TrendsViewModel = hiltViewModel()) {
    val points by viewModel.trendPoints.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HauntedBlack)
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Text("📈 Trends", style = MaterialTheme.typography.headlineMedium.copy(color = AmberAccent, fontWeight = FontWeight.Bold))
        Spacer(Modifier.height(16.dp))

        if (points.isEmpty()) {
            Text("No trend data yet.", color = MutedWhite)
        } else {
            Text("Biological Age Over Time", color = MutedWhite, fontSize = 14.sp)
            Spacer(Modifier.height(8.dp))
            SimpleLineChart(
                values = points.mapNotNull { it.weeklyAge },
                lineColor = AmberAccent,
                modifier = Modifier.fillMaxWidth().height(160.dp)
            )
        }
    }
}

@Composable
fun SimpleLineChart(
    values: List<Double>,
    lineColor: Color,
    modifier: Modifier = Modifier
) {
    if (values.size < 2) {
        Box(modifier.background(HauntedDarkGray), contentAlignment = Alignment.Center) {
            Text("Collecting data…", color = MutedWhite, fontSize = 12.sp)
        }
        return
    }
    val min = values.min()
    val max = values.max().coerceAtLeast(min + 0.1)

    androidx.compose.foundation.Canvas(modifier = modifier.background(HauntedDarkGray)) {
        val w = size.width
        val h = size.height
        val step = w / (values.size - 1)

        val pts = values.mapIndexed { i, v ->
            Offset(i * step, h - ((v - min) / (max - min) * h).toFloat())
        }

        for (i in 0 until pts.size - 1) {
            drawLine(lineColor, pts[i], pts[i + 1], strokeWidth = 3f)
        }
        pts.forEach { p -> drawCircle(lineColor, radius = 5f, center = p) }
    }
}
