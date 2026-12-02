package com.watchage.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import com.watchage.engine.MetricKeys

/**
 * Small line glyphs for the stat cards (spec haunted-cards-charts HC-1.4), 24 x 24, white strokes so they
 * take a tint. Map: sleep length = skull hourglass, sleep consistency = candle, resting heart rate = moon,
 * steps and both heart-rate zone metrics = bat, VO2 max = bat, strength and lean mass = crossed bones.
 */
object HauntedGlyphs {
    private fun glyph(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(
                fill = null, stroke = SolidColor(Color.White), strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = block
            )
        }.build()

    val SkullHourglass: ImageVector by lazy {
        glyph("SkullHourglass") {
            moveTo(6f, 3f); lineTo(18f, 3f); moveTo(6f, 21f); lineTo(18f, 21f)
            moveTo(7f, 3f); curveTo(7f, 8f, 12f, 9f, 12f, 12f); curveTo(12f, 15f, 7f, 16f, 7f, 21f)
            moveTo(17f, 3f); curveTo(17f, 8f, 12f, 9f, 12f, 12f); curveTo(12f, 15f, 17f, 16f, 17f, 21f)
            // tiny skull in the lower bulb
            moveTo(10f, 18.5f); curveTo(10f, 16f, 14f, 16f, 14f, 18.5f); lineTo(13f, 19.5f); lineTo(11f, 19.5f); close()
        }
    }
    val Candle: ImageVector by lazy {
        glyph("Candle") {
            moveTo(9f, 21f); lineTo(9f, 10f); lineTo(15f, 10f); lineTo(15f, 21f)
            moveTo(7f, 21f); lineTo(17f, 21f)
            moveTo(12f, 10f); lineTo(12f, 8f)
            moveTo(12f, 3f); curveTo(10f, 5.5f, 10.5f, 7.5f, 12f, 7.5f); curveTo(13.5f, 7.5f, 14f, 5.5f, 12f, 3f)
            moveTo(15f, 13f); curveTo(16f, 14f, 16f, 15f, 15f, 16f)
        }
    }
    val Moon: ImageVector by lazy {
        glyph("Moon") {
            moveTo(20f, 14.5f); curveTo(17.5f, 19.5f, 10.5f, 20.5f, 6.5f, 16.5f); curveTo(2.5f, 12.5f, 4f, 5.5f, 9.5f, 4f)
            curveTo(7.5f, 9f, 11.5f, 15.5f, 20f, 14.5f); close()
            moveTo(17f, 4f); lineTo(17f, 6f); moveTo(16f, 5f); lineTo(18f, 5f)
        }
    }
    val Bat: ImageVector by lazy {
        glyph("Bat") {
            moveTo(12f, 9f); curveTo(10f, 9f, 9f, 7f, 9f, 7f); curveTo(7f, 7f, 4f, 7.5f, 2f, 10f)
            curveTo(4f, 10f, 5f, 12f, 5f, 13f); curveTo(6.5f, 12f, 8f, 12.5f, 9f, 14f)
            curveTo(10f, 13f, 11f, 13.5f, 12f, 16f); curveTo(13f, 13.5f, 14f, 13f, 15f, 14f)
            curveTo(16f, 12.5f, 17.5f, 12f, 19f, 13f); curveTo(19f, 12f, 20f, 10f, 22f, 10f)
            curveTo(20f, 7.5f, 17f, 7f, 15f, 7f); curveTo(15f, 7f, 14f, 9f, 12f, 9f); close()
            moveTo(10.5f, 8f); lineTo(10.2f, 6.5f); moveTo(13.5f, 8f); lineTo(13.8f, 6.5f)
        }
    }
    val Bones: ImageVector by lazy {
        glyph("Bones") {
            moveTo(6f, 6f); lineTo(18f, 18f); moveTo(18f, 6f); lineTo(6f, 18f)
            moveTo(4f, 5f); curveTo(4f, 3.5f, 6f, 3.5f, 6f, 4.5f); curveTo(7f, 4.5f, 7f, 6.5f, 5.5f, 6.5f)
            moveTo(20f, 5f); curveTo(20f, 3.5f, 18f, 3.5f, 18f, 4.5f); curveTo(17f, 4.5f, 17f, 6.5f, 18.5f, 6.5f)
            moveTo(4f, 19f); curveTo(4f, 20.5f, 6f, 20.5f, 6f, 19.5f); curveTo(7f, 19.5f, 7f, 17.5f, 5.5f, 17.5f)
            moveTo(20f, 19f); curveTo(20f, 20.5f, 18f, 20.5f, 18f, 19.5f); curveTo(17f, 19.5f, 17f, 17.5f, 18.5f, 17.5f)
        }
    }

    /** The glyph for a metric key. */
    fun forMetric(key: String): ImageVector = when (key) {
        MetricKeys.SLEEP_DURATION -> SkullHourglass
        MetricKeys.SLEEP_CONSISTENCY -> Candle
        MetricKeys.RESTING_HR -> Moon
        MetricKeys.STRENGTH, MetricKeys.LEAN_MASS -> Bones
        else -> Bat
    }

    /** Name of the glyph for a metric key (for tests and the spec's map). */
    fun nameFor(key: String): String = forMetric(key).name
}
