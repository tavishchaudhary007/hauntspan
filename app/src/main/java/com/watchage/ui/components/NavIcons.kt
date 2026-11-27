package com.watchage.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** Bottom bar icons: Lucide outlines (ISC licence) on a 24x24 viewport. Inactive 1.75 at 70%, active 2.25 at 100%. */
object NavIcons {
    private const val VIEWPORT = 24f
    private const val INACTIVE_STROKE = 1.75f
    private const val ACTIVE_STROKE = 2.25f
    private const val INACTIVE_ALPHA = 0.7f

    private const val HOME_DOOR = "M15 21v-8a1 1 0 0 0-1-1h-4a1 1 0 0 0-1 1v8"
    private const val HOME_HOUSE =
        "M3 10a2 2 0 0 1 .709-1.528l7-5.999a2 2 0 0 1 2.582 0l7 5.999A2 2 0 0 1 21 10v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"
    private val BREAKDOWN = listOf("M3 3v16a2 2 0 0 0 2 2h16", "M18 17V9", "M13 17V5", "M8 17v-3")
    private val TRENDS = listOf("M16 7h6v6", "m22 7-8.5 8.5-5-5L2 17")

    /** Circle cx=12 cy=12 r=10 as path data. */
    private const val INFO_CIRCLE = "M22 12a10 10 0 1 1-20 0a10 10 0 1 1 20 0z"
    private val ABOUT = listOf(INFO_CIRCLE, "M12 16v-4", "M12 8h.01")

    fun home(active: Boolean): ImageVector = build("NavHome", active, listOf(HOME_DOOR, HOME_HOUSE), fillIndex = 1)
    fun breakdown(active: Boolean): ImageVector = build("NavBreakdown", active, BREAKDOWN)
    fun trends(active: Boolean): ImageVector = build("NavTrends", active, TRENDS)
    fun about(active: Boolean): ImageVector = build("NavAbout", active, ABOUT)

    private fun build(name: String, active: Boolean, paths: List<String>, fillIndex: Int = -1): ImageVector {
        val stroke = SolidColor(Color.White.copy(alpha = if (active) 1f else INACTIVE_ALPHA))
        val builder = ImageVector.Builder(name, 24.dp, 24.dp, VIEWPORT, VIEWPORT)
        paths.forEachIndexed { i, d ->
            builder.addPath(
                pathData = PathParser().parsePathString(d).toNodes(),
                fill = if (active && i == fillIndex) SolidColor(Color.White) else null,
                stroke = stroke,
                strokeLineWidth = if (active) ACTIVE_STROKE else INACTIVE_STROKE,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            )
        }
        return builder.build()
    }
}
