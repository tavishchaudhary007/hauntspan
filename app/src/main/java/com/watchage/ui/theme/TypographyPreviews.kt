package com.watchage.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Previews of the screen headers at 100% and 200% font scale (spec spooky-typography). The app has
 * a dark theme only, so there is no light variant. Each header uses the same styles as the screen.
 */
@Composable
private fun HeaderSample(title: String, section: String, caption: String? = null) {
    WatchAgeTheme {
        Column(Modifier.fillMaxWidth().background(Premium.Void).padding(16.dp)) {
            Text(title, style = PremiumType.Title)
            Text(section, style = PremiumType.Section)
            if (caption != null) Text(caption, style = PremiumType.Caption)
        }
    }
}

@Composable private fun HomeHeader() = HeaderSample("Hauntspan", "THE NINE ROOMS")
@Composable private fun TrendsHeader() = HeaderSample("Trends", "EQUIVALENT AGE", "Tap a part to see its habit.")
@Composable private fun BreakdownHeader() = HeaderSample("Breakdown", "SLEEP")
@Composable private fun AboutHeader() = HeaderSample("About", "SETTINGS")

@Composable
private fun GhostDoctorHeader() {
    WatchAgeTheme {
        Column(Modifier.fillMaxWidth().background(Premium.Void).padding(16.dp)) {
            Text("Ghost Doctor", style = PremiumType.CardTitle)
            Text("What can I do for you, mortal?", style = PremiumType.Caption.copy(fontSize = 16.sp))
        }
    }
}

@Preview(name = "Home 100%", widthDp = 360, fontScale = 1f) @Composable private fun PHome1() = HomeHeader()
@Preview(name = "Home 200%", widthDp = 360, fontScale = 2f) @Composable private fun PHome2() = HomeHeader()
@Preview(name = "Trends 100%", widthDp = 360, fontScale = 1f) @Composable private fun PTrends1() = TrendsHeader()
@Preview(name = "Trends 200%", widthDp = 360, fontScale = 2f) @Composable private fun PTrends2() = TrendsHeader()
@Preview(name = "Breakdown 100%", widthDp = 360, fontScale = 1f) @Composable private fun PBreak1() = BreakdownHeader()
@Preview(name = "Breakdown 200%", widthDp = 360, fontScale = 2f) @Composable private fun PBreak2() = BreakdownHeader()
@Preview(name = "About 100%", widthDp = 360, fontScale = 1f) @Composable private fun PAbout1() = AboutHeader()
@Preview(name = "About 200%", widthDp = 360, fontScale = 2f) @Composable private fun PAbout2() = AboutHeader()
@Preview(name = "Ghost Doctor 100%", widthDp = 360, fontScale = 1f) @Composable private fun PGhost1() = GhostDoctorHeader()
@Preview(name = "Ghost Doctor 200%", widthDp = 360, fontScale = 2f) @Composable private fun PGhost2() = GhostDoctorHeader()
