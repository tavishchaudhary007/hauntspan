package com.watchage.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val DarkColorScheme = darkColorScheme(
    primary = AmberAccent,
    onPrimary = HauntedBlack,
    primaryContainer = HauntedGray,
    onPrimaryContainer = AmberLight,
    secondary = MutedGreen,
    onSecondary = HauntedBlack,
    secondaryContainer = HauntedDarkGray,
    onSecondaryContainer = MutedGreenLight,
    background = HauntedBlack,
    onBackground = GhostWhite,
    surface = HauntedDarkGray,
    onSurface = GhostWhite,
    surfaceVariant = HauntedGray,
    onSurfaceVariant = MutedWhite,
    error = DangerRed,
    onError = Color.White
)

@Composable
fun WatchAgeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColorScheme,
        typography = WatchAgeTypography,
        content = content
    )
}
