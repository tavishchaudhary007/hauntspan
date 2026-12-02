package com.watchage.ui.components

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow

/**
 * Pure maths for the haunted charts (spec haunted-cards-charts HC-3, HC-4, HC-5.2). No Android types, so it
 * is unit tested on the JVM.
 */
object HauntedChartMath {
    /**
     * Heart-rate zone 1..5 from the share of heart-rate reserve, (hr - rest) / max(20, hrMax - rest).
     * The app's own cutoffs are 40% (zones 1-3 start) and 80% (zones 4-5 start, ExerciseReader); the
     * five zones keep both and split the rest evenly. Below 40% counts as zone 1.
     */
    val ZONE_STARTS = doubleArrayOf(0.0, 0.5333, 0.6667, 0.80, 0.90)

    fun reserveShare(hr: Double, rest: Double, hrMax: Double): Double = (hr - rest) / max(20.0, hrMax - rest)

    fun zone(hr: Double, rest: Double, hrMax: Double): Int {
        val s = reserveShare(hr, rest, hrMax)
        var z = 1
        for (i in 1 until ZONE_STARTS.size) if (s >= ZONE_STARTS[i]) z = i + 1
        return z
    }

    /** Tanaka 2001, the same HRmax the app uses (Evidence). */
    fun tanakaMax(age: Double): Double = 208.0 - 0.7 * age

    /** Indices of the [n] highest values, highest first; ties keep the earliest. Nulls are skipped. */
    fun topPeaks(values: List<Double?>, n: Int = 3): List<Int> =
        values.withIndex().filter { it.value != null }
            .sortedWith(compareByDescending<IndexedValue<Double?>> { it.value!! }.thenBy { it.index })
            .take(n).map { it.index }

    /** Index of the point whose x is nearest [x], skipping points with no value. -1 when none. */
    fun nearestIndex(x: Float, xs: List<Float>, has: (Int) -> Boolean = { true }): Int {
        var best = -1
        var bestD = Float.MAX_VALUE
        for (i in xs.indices) {
            if (!has(i)) continue
            val d = abs(xs[i] - x)
            if (d < bestD) { bestD = d; best = i }
        }
        return best
    }

    /**
     * Left edge of a tooltip [tipW] wide for a point at [anchorX] in a chart [chartW] wide: to the right of the
     * point with a [gap], flipped to the left when it would run past the edge, and always inside the chart.
     */
    fun tooltipLeft(anchorX: Float, tipW: Float, chartW: Float, gap: Float): Float {
        val right = anchorX + gap
        val left = if (right + tipW <= chartW) right else anchorX - gap - tipW
        return left.coerceIn(0f, max(0f, chartW - tipW))
    }

    /** WCAG relative luminance of an sRGB colour (0xRRGGBB). */
    fun luminance(rgb: Int): Double {
        fun ch(c: Int): Double { val s = c / 255.0; return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * ch((rgb shr 16) and 0xFF) + 0.7152 * ch((rgb shr 8) and 0xFF) + 0.0722 * ch(rgb and 0xFF)
    }

    fun contrast(a: Int, b: Int): Double {
        val la = luminance(a); val lb = luminance(b)
        return (max(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    /** Which buckets of [n] equal slices over [start, end) a time range touches. */
    fun bucketsTouched(fromMs: Long, toMs: Long, start: Long, end: Long, n: Int): IntRange {
        if (end <= start || n <= 0) return IntRange.EMPTY
        val span = (end - start).toDouble()
        val a = (((fromMs - start) / span) * n).toInt().coerceIn(0, n - 1)
        val b = (((toMs - start) / span) * n).toInt().coerceIn(0, n - 1)
        return a..b
    }
}
