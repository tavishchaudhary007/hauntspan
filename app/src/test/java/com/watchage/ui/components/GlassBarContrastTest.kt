package com.watchage.ui.components

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bar labels must keep at least 4.5:1 contrast (WCAG AA) whatever page sits behind the bar. */
class GlassBarContrastTest {

    /** The bar is icon-only: the active icon keeps 4.5:1, the 70% inactive icon needs 3:1 (WCAG non-text contrast). */
    private val minimum = mapOf("selected" to 4.5, "unselected" to 3.0)
    private val labels = listOf("selected" to GlassBar.Selected, "unselected" to GlassBar.Unselected)

    private fun check(blur: Boolean, backdrops: List<Color>) {
        for ((name, label) in labels) {
            for (backdrop in backdrops) {
                val bg = barBackground(backdrop, blur)
                val ratio = contrastRatio(label, bg)
                assertTrue(
                    "$name label on ${if (blur) "blur" else "scrim"} over $backdrop is ${"%.2f".format(ratio)}:1",
                    ratio >= minimum.getValue(name)
                )
            }
        }
    }

    @Test
    fun `labels pass over the blur on the brightest page colours`() = check(blur = true, backdrops = GlassBar.WorstBackdrops)

    @Test
    fun `labels pass over the fallback scrim even on pure white`() =
        check(blur = false, backdrops = GlassBar.WorstBackdrops + Color.White)

    @Test
    fun `contrast maths matches known values`() {
        assertTrue(contrastRatio(Color.White, Color.Black) in 20.9..21.1)
        assertTrue(contrastRatio(Color.Black, Color.Black) in 0.99..1.01)
    }
}
