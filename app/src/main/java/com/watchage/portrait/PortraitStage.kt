package com.watchage.portrait

import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Which of the 5 portrait stages to show, and how much of each overlay part a (fractional) stage
 * has (spec portrait PR-6.2, PR-7.1). Pure Kotlin, unit tested.
 */
object PortraitStage {

    const val COUNT = 5
    const val MAX = COUNT - 1

    val NAMES = listOf("Healthy", "Tired", "Grey", "Sunken", "Decayed")

    /**
     * Upper gap (Hauntspan age minus real age, whole years) for stages 0..3; above the last one is
     * stage 4. Design choice, tunable: <= -3 -> 0, -2..0 -> 1, 1..3 -> 2, 4..6 -> 3, >= 7 -> 4.
     */
    private val UPPER_GAP = intArrayOf(-3, 0, 3, 6)

    fun forGap(gap: Double): Int {
        val g = gap.roundToInt()
        UPPER_GAP.forEachIndexed { stage, upper -> if (g <= upper) return stage }
        return MAX
    }

    /**
     * Demo slider only: an age gap (years) for a fractional stage, so the nameplate can show an age
     * that matches it. Whole stages sit inside their band (0: -5, 1: -1, 2: 2, 3: 5, 4: 8).
     */
    fun demoGap(f: Float): Float {
        val gaps = floatArrayOf(-5f, -1f, 2f, 5f, 8f)
        val c = f.coerceIn(0f, MAX.toFloat())
        val lo = floor(c).toInt().coerceAtMost(MAX - 1)
        return gaps[lo] + (gaps[lo + 1] - gaps[lo]) * (c - lo)
    }

    /** No age yet (calibrating): treated as gap 0. */
    fun forGapOrDefault(gap: Double?): Int = forGap(gap ?: 0.0)

    // Overlay amounts per whole stage 0..4 (PR-6.2); fractional stages blend between rows.
    private val FLIES = floatArrayOf(0f, 2f, 4f, 6f, 10f)
    private val SPIDERS = floatArrayOf(0f, 0f, 0f, 1f, 2f)
    private val DUST = floatArrayOf(0f, 0.5f, 0.7f, 0.85f, 1f)
    private val WEB = floatArrayOf(0f, 0f, 0.35f, 0.7f, 1f)        // web size / thickness
    private val MOULD = floatArrayOf(0f, 0f, 0.4f, 0.7f, 1f)
    private val FRAME_CRACKS = floatArrayOf(0f, 0f, 0f, 0.45f, 1f) // hairline at 3, deep at 4
    private val DRIPS = floatArrayOf(0f, 0f, 0f, 0f, 1f)
    private val LANDING = floatArrayOf(0f, 0f, 0f, 1f, 1f)         // flies may land on the portrait

    fun flies(f: Float): Float = blend(FLIES, f)
    fun spiders(f: Float, noSpiders: Boolean): Float = if (noSpiders) 0f else blend(SPIDERS, f)
    fun dust(f: Float): Float = blend(DUST, f)
    fun mould(f: Float): Float = blend(MOULD, f)
    fun frameCracks(f: Float): Float = blend(FRAME_CRACKS, f)
    fun drips(f: Float): Float = blend(DRIPS, f)
    fun landing(f: Float): Float = blend(LANDING, f)

    /** Web amount; with No spiders each missing spider becomes more web (PR-6.5). */
    fun web(f: Float, noSpiders: Boolean): Float {
        val base = blend(WEB, f)
        return if (noSpiders) (base + 0.3f * blend(SPIDERS, f)).coerceAtMost(1.6f) else base
    }

    /** Extra corner webs that replace spiders when No spiders is on. */
    fun extraWebs(f: Float, noSpiders: Boolean): Int = if (noSpiders) blend(SPIDERS, f).roundToInt() else 0

    private fun blend(row: FloatArray, f: Float): Float {
        val c = f.coerceIn(0f, MAX.toFloat())
        val lo = floor(c).toInt().coerceAtMost(MAX - 1)
        val t = c - lo
        return row[lo] + (row[lo + 1] - row[lo]) * t
    }
}
