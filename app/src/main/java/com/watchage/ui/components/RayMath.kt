package com.watchage.ui.components

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Pure maths for the light-ray backdrop (spec ray-backdrop): the ray table, the time phases, the
 * colour wheel and the brightness cap. Shared by the AGSL shader (same numbers, passed as
 * uniforms), the older-Android fallback and the unit tests.
 *
 * Time is elapsed milliseconds as a Long from one start, never reset. Each motion takes it modulo
 * its own period and turns that into an angle used only inside sin/cos, so the wrap is invisible:
 * no seam at 360 degrees and no restart.
 */
object RayMath {

    const val RAYS = 16
    const val WHEEL_PERIOD_MS = 20_000L
    const val RAY_PERIOD_MS = 90_000L

    /** Source: horizontally centred, 35% down the screen (RB-1.2). */
    const val SOURCE_Y = 0.35f

    /** Scrim: 50% black at the top to 80% at the bottom (RB-4.1). */
    // v4: back to the v1 scrim exactly.
    const val SCRIM_TOP = 0.5f
    const val SCRIM_BOTTOM = 0.8f

    /**
     * Brightness cap: the linear luminance any pixel may have after the scrim. 0.06 (v1, restored)
     * keeps body text (Premium.TextSecondary) at 4.5:1 or better on top of it (unit tested).
     */
    const val LUM_CAP = 0.06f

    /** Ray strength and reach: v1 exactly (user: the first version, not covering the whole page). */
    const val RAY_GAIN = 0.9f
    const val RAY_REACH = 0.16f
    /** Falloff curve: v1 1.5. */
    const val RAY_FALLOFF = 1.5f
    /** No colour wash over the page (v1). */
    const val AMBIENT = 0f
    /** Core and streak strength (v1, restored). */
    const val CORE_GAIN = 0.8f
    const val STREAK_GAIN = 0.7f

    /** Palette stops (RB-1.5): gold, magenta, violet, cyan; the wheel closes back to gold. */
    val GOLD = floatArrayOf(1f, 0xB3 / 255f, 0x47 / 255f)
    val PALETTE = arrayOf(
        GOLD,
        floatArrayOf(0xE0 / 255f, 0x40 / 255f, 0xA0 / 255f),
        floatArrayOf(0x7B / 255f, 0x4D / 255f, 1f),
        floatArrayOf(0x2F / 255f, 0xE0 / 255f, 0xE0 / 255f)
    )

    // Ray table, seeded so the look is the same on every run.
    val angle = FloatArray(RAYS)
    val sharp = FloatArray(RAYS)
    val amp = FloatArray(RAYS)
    val breathPeriodMs = LongArray(RAYS)
    val breathPhase = FloatArray(RAYS)

    init {
        val rng = Random(1795)
        for (i in 0 until RAYS) {
            angle[i] = ((i + rng.nextFloat() * 0.6f - 0.3f) / RAYS * 2.0 * PI).toFloat()
            // Wider and narrower beams: larger = narrower.
            sharp[i] = 6f + rng.nextFloat() * 34f
            amp[i] = 0.45f + rng.nextFloat() * 0.55f
            // 4 to 9 s per breath: at most 0.25 pulses a second (limit 3).
            breathPeriodMs[i] = 4_000L + (rng.nextFloat() * 5_000f).toLong()
            breathPhase[i] = rng.nextFloat() * 2f * PI.toFloat()
        }
    }

    /** An angle 0..2pi for [tMs] on a [periodMs] cycle; exact, because the wrap is done on the Long. */
    fun phase(tMs: Long, periodMs: Long): Float = ((tMs % periodMs).toDouble() / periodMs * 2.0 * PI).toFloat()

    fun wheelPhase(tMs: Long) = phase(tMs, WHEEL_PERIOD_MS)
    fun rayPhase(tMs: Long) = phase(tMs, RAY_PERIOD_MS)

    /** Ray [i]'s breathing, 0.7..1.0, on its own slow rhythm. */
    fun breath(i: Int, tMs: Long): Float = 0.85f + 0.15f * sin(phase(tMs, breathPeriodMs[i]) + breathPhase[i])

    fun breaths(tMs: Long, out: FloatArray) { for (i in 0 until RAYS) out[i] = breath(i, tMs) }

    /** The ray field at angle [a] (radians, clockwise on screen) for the rays' turn [rayPhase]. */
    fun rays(a: Float, rayPhase: Float, breaths: FloatArray): Float {
        var sum = 0f
        for (i in 0 until RAYS) sum += amp[i] * breaths[i] * exp(-(1f - cos(a - angle[i] - rayPhase)) * sharp[i])
        return sum
    }

    /** The colour wheel at angle [a] for the wheel's turn [wheelPhase]: smooth and periodic. */
    fun palette(a: Float, wheelPhase: Float): FloatArray {
        var u = ((a - wheelPhase) / (2f * PI.toFloat())) % 1f
        if (u < 0f) u += 1f
        val x = u * 4f
        val k = x.toInt().coerceIn(0, 3)
        var f = x - k
        f = f * f * (3f - 2f * f)
        val c0 = PALETTE[k]
        val c1 = PALETTE[(k + 1) % 4]
        return floatArrayOf(c0[0] + (c1[0] - c0[0]) * f, c0[1] + (c1[1] - c0[1]) * f, c0[2] + (c1[2] - c0[2]) * f)
    }

    /** Scrim strength at height [yFrac] (0 top .. 1 bottom). */
    fun scrim(yFrac: Float): Float = SCRIM_TOP + (SCRIM_BOTTOM - SCRIM_TOP) * yFrac.coerceIn(0f, 1f)

    /**
     * Caps [rgb] (sRGB 0..1, before the scrim) so that after a scrim of [scrim] its luminance is at
     * most [LUM_CAP]; returns the colour after the scrim. The shader does the same sums.
     */
    fun capAndScrim(rgb: FloatArray, scrim: Float): FloatArray {
        val s = 1f - scrim
        val l = lum(rgb)
        val maxL = LUM_CAP / s.pow(2.2f)
        val k = if (l > maxL) (maxL / l).pow(1f / 2.2f) else 1f
        return floatArrayOf(rgb[0] * k * s, rgb[1] * k * s, rgb[2] * k * s)
    }

    /** Linear luminance with a 2.2 gamma (the shader's approximation). */
    fun lum(rgb: FloatArray): Float =
        0.2126f * rgb[0].pow(2.2f) + 0.7152f * rgb[1].pow(2.2f) + 0.0722f * rgb[2].pow(2.2f)

    // ---------------- Older Android fallback (RB-3.2) ----------------

    /** Peak alphas of the fallback layers; their sum stays under [FALLBACK_TOTAL] (tested). */
    const val FALLBACK_RAYS = 0.30f
    const val FALLBACK_CORE = 0.15f
    const val FALLBACK_STREAK = 0.10f

    /** The most the fallback may add at one pixel (as white) and still keep 4.5:1 at the top scrim. */
    fun fallbackTotalAllowed(): Float = (LUM_CAP.pow(1f / 2.2f)) / (1f - SCRIM_TOP)

    /** Breathing for the fallback's 4 ray groups (rays i with i % 4 == g share group g). */
    fun groupBreath(g: Int, tMs: Long): Float = breath(g, tMs)
}
