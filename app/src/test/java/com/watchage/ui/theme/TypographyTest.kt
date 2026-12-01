package com.watchage.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.watchage.ui.components.RayMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/** Spec spooky-typography: roles map to the right families; contrast; sizes; licences. */
class TypographyTest {
    private val t = WatchAgeTypography

    @Test fun displayAndLargeHeadlinesUseMonsterDisplay() {
        listOf(t.displayLarge, t.displayMedium, t.headlineLarge, t.headlineMedium).forEach {
            assertEquals(MonsterDisplay, it.fontFamily)
        }
    }

    @Test fun smallHeadlineAndTitlesUseLabNotes() {
        listOf(t.headlineSmall, t.titleLarge, t.titleMedium).forEach { assertEquals(LabNotes, it.fontFamily) }
    }

    @Test fun bodyLabelAndTheRestKeepTheDefaultFont() {
        listOf(t.titleSmall, t.bodyLarge, t.bodyMedium, t.bodySmall, t.labelLarge, t.labelMedium, t.labelSmall)
            .forEach { assertNotEquals(MonsterDisplay, it.fontFamily); assertNotEquals(LabNotes, it.fontFamily) }
        assertNotEquals(MonsterDisplay, LabNotes)
    }

    @Test fun letterSpacingAndLineHeightAreTuned() {
        assertEquals(0.5f, t.displayLarge.letterSpacing.value, 0f)
        assertEquals(0.5f, t.headlineMedium.letterSpacing.value, 0f)
        assertEquals(0f, t.titleLarge.letterSpacing.value, 0f)
        // Line height at least 1.2 x the font size so descenders do not clip.
        listOf(t.displayLarge, t.displayMedium, t.headlineLarge, t.headlineMedium, t.headlineSmall, t.titleLarge, t.titleMedium)
            .forEach { assertTrue(it.lineHeight.value >= it.fontSize.value * 1.2f) }
    }

    @Test fun screenTitlesAreLargeAndNeverAllCapsByCode() {
        assertEquals(MonsterDisplay, PremiumType.Title.fontFamily)
        assertTrue(PremiumType.Title.fontSize.value >= 28f)
        assertTrue(PremiumType.Title.fontSize.value >= MONSTER_DISPLAY_MIN_SP)
        listOf(t.displayLarge, t.displayMedium, t.headlineLarge, t.headlineMedium).forEach { assertTrue(it.fontSize.value >= 28f) }
        // No MonsterDisplay text is upper-cased in code: the screen titles are plain strings.
        File("src/main/java/com/watchage/ui").walkTopDown().filter { it.extension == "kt" }.forEach { f ->
            f.readLines().forEach { line ->
                if (line.contains("PremiumType.Title")) assertTrue("${f.name}: $line", !line.contains("uppercase()"))
            }
        }
    }

    @Test fun labNotesStylesUseTheSpookySecondaryFont() {
        listOf(PremiumType.Section, PremiumType.CardTitle, PremiumType.Caption, PremiumType.ChartLabel)
            .forEach { assertEquals(LabNotes, it.fontFamily) }
        // Numbers, body and buttons stay on the default font.
        listOf(PremiumType.Number, PremiumType.NumberSmall, PremiumType.Body, PremiumType.Small, PremiumType.Hero)
            .forEach { assertNotEquals(LabNotes, it.fontFamily); assertNotEquals(MonsterDisplay, it.fontFamily) }
    }

    // ---------------- Contrast ----------------

    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble(); val lb = b.luminance().toDouble()
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    @Test fun contrastOnEveryBackground() {
        val rng = Random(11)
        val backgrounds = ArrayList<Color>()
        backgrounds += Premium.Void
        repeat(3000) {
            // The brightest the ray backdrop can be at any height (after its per-pixel cap and scrim).
            val rgb = floatArrayOf(rng.nextFloat() * 3f, rng.nextFloat() * 3f, rng.nextFloat() * 3f)
            val o = RayMath.capAndScrim(rgb, RayMath.scrim(rng.nextFloat()))
            backgrounds += Color(o[0].coerceIn(0f, 1f), o[1].coerceIn(0f, 1f), o[2].coerceIn(0f, 1f))
        }
        for (bg in backgrounds) {
            // LabNotes text: 4.5:1. Large MonsterDisplay titles: 3:1.
            for (s in listOf(PremiumType.Section, PremiumType.Caption, PremiumType.ChartLabel)) assertTrue(contrast(s.color, bg) >= 4.5)
            assertTrue(contrast(PremiumType.Title.color, bg) >= 3.0)
        }
    }

    // ---------------- Assets and licences ----------------

    @Test fun fontsAndLicencesAreBundled() {
        assertTrue(File("src/main/res/font/metalmania_regular.ttf").length() > 10_000)
        assertTrue(File("src/main/res/font/specialelite_regular.ttf").length() > 10_000)
        assertTrue(File("../third_party/fonts/MetalMania-OFL.txt").exists())
        assertTrue(File("../third_party/fonts/SpecialElite-LICENSE.txt").exists())
        assertEquals("Metal Mania by Open Window (SIL OFL 1.1). Special Elite by Astigmatic (Apache 2.0).", com.watchage.ui.about.FONT_CREDITS)
    }

    @Test fun noDownloadableFontsOrNetworkCode() {
        val files = File("src/main/java/com/watchage/ui/theme").listFiles { f -> f.extension == "kt" }.orEmpty()
        files.forEach { f ->
            val text = f.readText()
            assertTrue(f.name, !text.contains("GoogleFont") && !text.contains("okhttp") && !text.contains("HttpURLConnection"))
        }
        assertTrue(!File("src/main/res/font").listFiles().orEmpty().any { it.extension == "xml" })
    }
}
