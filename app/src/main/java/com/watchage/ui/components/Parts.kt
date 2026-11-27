package com.watchage.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import com.watchage.ui.theme.MetricState
import com.watchage.ui.theme.Premium
import com.watchage.ui.theme.PremiumType

/** Soft rounded card with a warm tint at the top and a cold edge. */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(20.dp)
    val base = modifier
        .clip(shape)
        .background(Brush.verticalGradient(listOf(Premium.CardWarm, Premium.Card)))
    Surface(
        modifier = if (onClick != null) base.clickable(onClick = onClick) else base,
        shape = shape,
        color = androidx.compose.ui.graphics.Color.Transparent,
        border = BorderStroke(1.dp, Premium.CardEdge)
    ) {
        Column(Modifier.padding(16.dp), content = content)
    }
}

/** Small coloured pill with the state's words. */
@Composable
fun StateChip(state: MetricState, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(state.color.copy(alpha = 0.16f))
            .padding(horizontal = 10.dp, vertical = 3.dp)
    ) {
        Text(state.label, style = PremiumType.Small.copy(color = state.color))
    }
}

/** Neutral pill, for "Estimated" and similar tags. */
@Composable
fun TagChip(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(Premium.CardEdge)
            .padding(horizontal = 10.dp, vertical = 3.dp)
    ) {
        Text(text, style = PremiumType.Small.copy(color = Premium.TextSecondary))
    }
}

/** "+0.4 yr" or "−0.2 yr" (minus sign, not a hyphen). */
fun formatYears(years: Double): String {
    val sign = if (years < 0) "\u2212" else "+"
    return "$sign${"%.1f".format(kotlin.math.abs(years))} yr"
}
