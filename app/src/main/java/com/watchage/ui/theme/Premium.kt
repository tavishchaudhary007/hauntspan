package com.watchage.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.watchage.Evidence

/**
 * Premium look: near-black with cold cyan in the shadows and warm orange from the lamps.
 * Text colours were picked for contrast on [Card] (all above 4.5:1; primary above 12:1).
 */
object Premium {
    val Void = Color(0xFF000000)
    val Floor = Color(0xFF0A1016)
    val Card = Color(0xFF111A22)
    val CardWarm = Color(0xFF17161A)
    val CardEdge = Color(0xFF223140)
    val ColdGlow = Color(0xFF1E4D5C)
    val Lamp = Color(0xFFE29A52)

    val TextPrimary = Color(0xFFEDEFF2)
    val TextSecondary = Color(0xFFB4BEC8)
    val TextMuted = Color(0xFF8D99A6)

    val Good = Color(0xFF4FD1C5)
    val Okay = Color(0xFFE6B450)
    val Bad = Color(0xFFFF6B4A)
}

/** Colour state of a metric. Always shown with its [label], never colour alone. */
enum class MetricState(val label: String, val color: Color) {
    GOOD("On target", Premium.Good),
    OKAY("Watch it", Premium.Okay),
    BAD("Costing years", Premium.Bad);

    companion object {
        fun forYears(years: Double): MetricState = when {
            years <= Evidence.STATE_GOOD_MAX_YEARS -> GOOD
            years > Evidence.STATE_BAD_MIN_YEARS -> BAD
            else -> OKAY
        }
    }
}

/** Thin, clean type from the system sans-serif. No brand fonts. */
object PremiumType {
    private val sans = FontFamily.SansSerif

    val Hero = TextStyle(fontFamily = sans, fontWeight = FontWeight.Thin, fontSize = 40.sp, color = Premium.TextPrimary)
    val Title = TextStyle(fontFamily = sans, fontWeight = FontWeight.Light, fontSize = 26.sp, color = Premium.TextPrimary)
    val Section = TextStyle(fontFamily = sans, fontWeight = FontWeight.Normal, fontSize = 12.sp, letterSpacing = 1.6.sp, color = Premium.TextMuted)
    val Number = TextStyle(fontFamily = sans, fontWeight = FontWeight.Bold, fontSize = 28.sp, color = Premium.TextPrimary)
    val NumberSmall = TextStyle(fontFamily = sans, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = Premium.TextPrimary)
    val Body = TextStyle(fontFamily = sans, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp, color = Premium.TextSecondary)
    val Small = TextStyle(fontFamily = sans, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp, color = Premium.TextMuted)
}
