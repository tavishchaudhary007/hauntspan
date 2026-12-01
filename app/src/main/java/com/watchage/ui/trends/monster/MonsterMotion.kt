package com.watchage.ui.trends.monster

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * The monster's motion as pure functions of one shared clock [t] in ms (spec stitched-monster v3).
 * Nothing here allocates per call except the build-time tables, so the draw loop can call it every
 * frame. Pure Kotlin, unit tested. Still frame: every function at `still = true` gives the calm
 * pose (no beat, no breath, eyes open, no idle motion, no lightning).
 */
object MonsterMotion {

    // ---------------- Heart (lub-dub) ----------------

    const val BPM_MIN = 40.0
    const val BPM_MAX = 120.0
    const val BPM_DEFAULT = 60.0

    /** Beats per minute from the user's resting heart rate, clamped to 40-120. */
    fun bpm(restingHr: Double?): Double = (restingHr ?: BPM_DEFAULT).coerceIn(BPM_MIN, BPM_MAX)

    fun beatPeriodMs(bpm: Double): Long = (60_000.0 / bpm).toLong()

    /** Lub at 6% of the beat, dub (smaller) at 22%, then rest. 0..1. */
    fun lubDub(phase: Float): Float {
        fun bump(c: Float, w: Float) = exp(-((phase - c) / w) * ((phase - c) / w))
        return (bump(0.06f, 0.035f) + 0.55f * bump(0.22f, 0.035f)).coerceAtMost(1f)
    }

    /**
     * Heart pulse 0..1 at [t]. Failing: an irregular stutter (some beats early, some missed) from the
     * beat number, so it is deterministic.
     */
    fun heartPulse(t: Long, bpm: Double, state: PartState, still: Boolean): Float {
        if (still || state == PartState.NO_DATA) return 0f
        val period = beatPeriodMs(bpm)
        val n = t / period
        var p = (t % period).toFloat() / period
        if (state == PartState.FAILING) {
            when (((mix(n) ushr 1) % 5L).toInt()) {
                0 -> return 0f                                  // a missed beat
                1 -> p = (p * 1.6f) % 1f                         // an early, hurried beat
            }
        }
        return lubDub(p)
    }

    /** Heart scale around its pivot: 1.00 to 1.08 alive, smaller when patched or failing. */
    fun heartScale(pulse: Float, state: PartState): Float = 1f + pulse * when (state) {
        PartState.ALIVE -> 0.08f
        PartState.PATCHED -> 0.06f
        PartState.FAILING -> 0.035f
        PartState.NO_DATA -> 0f
    }

    /** Glow strength behind the heart, pulsing with the beat; dimmer when failing. */
    fun heartGlow(pulse: Float, state: PartState): Float = when (state) {
        PartState.ALIVE -> 0.25f + 0.5f * pulse
        PartState.PATCHED -> 0.18f + 0.35f * pulse
        PartState.FAILING -> 0.06f + 0.18f * pulse
        PartState.NO_DATA -> 0f
    }

    // ---------------- Lungs ----------------

    /** Breaths per minute and size change per state. */
    fun breathsPerMinute(state: PartState): Double = when (state) {
        PartState.ALIVE -> 14.0
        PartState.PATCHED -> 10.0
        PartState.FAILING -> 8.0
        PartState.NO_DATA -> 10.0
    }

    fun breathAmplitude(state: PartState): Float = when (state) {
        PartState.ALIVE -> 0.06f
        PartState.PATCHED -> 0.03f
        PartState.FAILING -> 0.015f
        PartState.NO_DATA -> 0.02f
    }

    /** Inhale 0..1 on a smooth sine (0 = fully out). */
    fun inhale(t: Long, state: PartState, still: Boolean): Float {
        if (still) return 0f
        val period = (60_000.0 / breathsPerMinute(state)).toLong()
        val p = (t % period).toFloat() / period
        return 0.5f - 0.5f * cos(2f * PI.toFloat() * p)
    }

    /** The reaching arm (spec v6): lifts a little on each inhale, with a slow drift. Degrees, clockwise; 0 when still. */
    const val ARM_LIFT_DEG = 2.2f
    const val ARM_DRIFT_DEG = 0.9f
    fun armAngle(t: Long, inhale: Float, still: Boolean): Float =
        if (still) 0f else ARM_LIFT_DEG * inhale + ARM_DRIFT_DEG * sin(2f * PI.toFloat() * (t % 9100L) / 9100f)

    /** Lungs scale: only upward from 1.00, so the art underneath never shows. */
    fun lungsScale(inhale: Float, state: PartState): Float = 1f + breathAmplitude(state) * inhale

    /** A slight brightness lift on each inhale. */
    fun lungsLift(inhale: Float, state: PartState): Float = if (state == PartState.FAILING) 0f else 0.06f * inhale

    // ---------------- Blinks ----------------

    private const val BLINKS = 64
    /** Blink start times (ms) over one cycle; intervals 3-7 s, about one in five a double blink. */
    val blinkStarts: LongArray
    val blinkCycleMs: Long

    init {
        var s = 0x5eedL
        val starts = LongArray(BLINKS)
        var t = 2000L
        var i = 0
        while (i < BLINKS) {
            s = next(s); val gap = 3000L + (unit(s) * 4000f).toLong()
            t += gap
            starts[i++] = t
            s = next(s)
            if (unit(s) < 0.2f && i < BLINKS) { starts[i++] = t + 320L; t += 320L }
        }
        blinkStarts = starts
        blinkCycleMs = t + 3000L
    }

    /** Fade in, hold, fade out (ms) per state; failing is slow and heavy. */
    fun blinkTiming(state: PartState): LongArray = when (state) {
        PartState.FAILING -> FAILING_BLINK
        else -> NORMAL_BLINK
    }
    private val NORMAL_BLINK = longArrayOf(75L, 0L, 75L)       // about 150 ms
    private val FAILING_BLINK = longArrayOf(160L, 380L, 220L)

    /** Eyelids layer opacity 0..1 at [t]. */
    fun eyelids(t: Long, state: PartState, still: Boolean): Float {
        if (still) return 0f
        val tm = blinkTiming(state)
        val total = tm[0] + tm[1] + tm[2]
        val c = t % blinkCycleMs
        for (i in 0 until BLINKS) {
            val d = c - blinkStarts[i]
            if (d < 0L) break
            if (d < total) {
                return when {
                    d < tm[0] -> d.toFloat() / tm[0]
                    d < tm[0] + tm[1] -> 1f
                    else -> 1f - (d - tm[0] - tm[1]).toFloat() / tm[2]
                }
            }
        }
        return 0f
    }

    // ---------------- Standing idle and shadow ----------------
    // A still, GTA-style idle (spec stitched-monster v4): no rotation. The whole figure rises a hair
    // on each inhale and drifts a little sideways with its feet planted (a skew about the ground line).

    /** Breathing rise: scaleY 1.000 to 1.006 about the feet, in step with the lungs cycle. */
    const val RISE_MAX = 0.012f
    fun riseScaleY(inhale: Float): Float = 1f + RISE_MAX * inhale

    /** Slow weight shift: three unrelated sine periods summed and normalised, so it never repeats. */
    const val DRIFT_DP = 1.5f
    const val SETTLE_DP = 1.0f
    /** The most the head can ever move sideways: drift plus a settle (2.5 dp). */
    const val HEAD_MAX_DP = DRIFT_DP + SETTLE_DP
    private const val DRIFT_P1 = 7300f
    private const val DRIFT_P2 = 11900f
    private const val DRIFT_P3 = 17100f
    private const val SETTLE_IN_MS = 1200L
    private const val SETTLE_OUT_MS = 2400L

    private const val SETTLES = 64
    /** Settle start times (ms), 10-16 s apart, over one repeating cycle; the side alternates. */
    val settleStarts: LongArray
    val settleCycleMs: Long

    init {
        var s = 0x5e771eL
        val starts = LongArray(SETTLES)
        var t = 0L
        for (i in 0 until SETTLES) {
            s = next(s); t += 10_000L + (unit(s) * 6000f).toLong()
            starts[i] = t
        }
        settleStarts = starts
        settleCycleMs = t + 16_000L
    }

    private fun smooth(x: Float): Float { val u = x.coerceIn(0f, 1f); return u * u * (3f - 2f * u) }

    /** The slow weight shift, -1..1. */
    fun drift(t: Long): Float {
        val w = 2f * PI.toFloat()
        val a = sin(w * (t % 7300L) / DRIFT_P1 + 0.7f)
        val b = sin(w * (t % 11900L) / DRIFT_P2 + 2.1f)
        val c = sin(w * (t % 17100L) / DRIFT_P3 + 4.0f)
        return (a + b + c) / 3f
    }

    /** The occasional bigger shift to the other side, -1..1: eases in over 1.2 s, then settles back. */
    fun settle(t: Long): Float {
        val c = t % settleCycleMs
        for (i in 0 until SETTLES) {
            val d = c - settleStarts[i]
            if (d < 0L) break
            if (d < SETTLE_IN_MS + SETTLE_OUT_MS) {
                val k = if (d < SETTLE_IN_MS) smooth(d.toFloat() / SETTLE_IN_MS)
                else 1f - smooth((d - SETTLE_IN_MS).toFloat() / SETTLE_OUT_MS)
                return if (i % 2 == 0) k else -k
            }
        }
        return 0f
    }

    /** Sideways drift of the head in dp at [t]; 0 when still. Never beyond +-[HEAD_MAX_DP]. */
    fun headDriftDp(t: Long, still: Boolean): Float =
        if (still) 0f else (DRIFT_DP * drift(t) + SETTLE_DP * settle(t)).coerceIn(-HEAD_MAX_DP, HEAD_MAX_DP)

    /**
     * Fills [m] (column-major 4x4, like Compose's Matrix) with the idle transform: scaleY about the
     * ground line [groundY] and a horizontal skew about it so the head moves [headDx] px while the feet stay.
     * [figureHeight] is the ground-to-head distance in px. Identity when [still].
     */
    fun idleTransform(m: FloatArray, groundY: Float, figureHeight: Float, headDx: Float, inhale: Float, still: Boolean) {
        java.util.Arrays.fill(m, 0f)
        m[0] = 1f; m[5] = 1f; m[10] = 1f; m[15] = 1f
        if (still) return
        val k = riseScaleY(inhale)
        val s = headDx / figureHeight
        m[4] = -s                       // x' = x + s * (groundY - y)
        m[12] = s * groundY
        m[5] = k                        // y' = groundY + k * (y - groundY)
        m[13] = groundY * (1f - k)
    }

    /** The contact shadow's width follows the weight shift by at most +-2%. */
    fun shadowScaleX(headDriftDp: Float): Float = 1f + 0.02f * (headDriftDp / HEAD_MAX_DP).coerceIn(-1f, 1f)
    // ---------------- Bolt lightning ----------------

    /** Midpoint displacement depth: 2^5 = 32 segments. */
    const val LIGHTNING_DEPTH = 5
    const val LIGHTNING_POINTS = (1 shl LIGHTNING_DEPTH) + 1

    private const val SLOTS = 64
    /** Regeneration slots: each 80-120 ms, over one repeating cycle. */
    val slotStarts: LongArray
    val slotCycleMs: Long

    init {
        var s = 0xb017L
        val starts = LongArray(SLOTS)
        var t = 0L
        for (i in 0 until SLOTS) {
            starts[i] = t
            s = next(s)
            t += 80L + (unit(s) * 40f).toLong()
        }
        slotStarts = starts
        slotCycleMs = t
    }

    /** The current lightning slot number (grows with time; cycles every [slotCycleMs]). */
    fun slot(t: Long): Long {
        val cycle = t / slotCycleMs
        val c = t % slotCycleMs
        var i = SLOTS - 1
        while (i > 0 && slotStarts[i] > c) i--
        return cycle * SLOTS + i
    }

    /** Whether an arc shows in [slot], and how strong (0 = none). Alive frequent, patched rare. */
    fun arcStrength(slot: Long, state: PartState, still: Boolean): Float {
        if (still) return 0f
        val r = unit(mix(slot * 2654435761L))
        return when (state) {
            PartState.ALIVE -> if (r < 0.8f) 0.75f + 0.25f * unit(mix(slot + 99L)) else 0f
            PartState.PATCHED -> if (r < 0.15f) 0.35f else 0f
            else -> 0f
        }
    }

    /** Failing: a rare dying spark (about one slot in 40). */
    fun dyingSpark(slot: Long, state: PartState, still: Boolean): Boolean =
        !still && state == PartState.FAILING && unit(mix(slot * 40503L)) < 0.025f

    /**
     * Fills [out] (x, y pairs, [LIGHTNING_POINTS] of them) with a jagged path from (ax, ay) to
     * (bx, by) by random midpoint displacement, seeded by [seed]. No allocation.
     */
    fun lightning(seed: Long, ax: Float, ay: Float, bx: Float, by: Float, roughness: Float, out: FloatArray) {
        val n = LIGHTNING_POINTS
        out[0] = ax; out[1] = ay
        out[(n - 1) * 2] = bx; out[(n - 1) * 2 + 1] = by
        var s = mix(seed)
        var step = n - 1
        var disp = roughness
        while (step > 1) {
            val half = step / 2
            var i = 0
            while (i + step < n) {
                val x0 = out[i * 2]; val y0 = out[i * 2 + 1]
                val x1 = out[(i + step) * 2]; val y1 = out[(i + step) * 2 + 1]
                s = next(s)
                val off = (unit(s) - 0.5f) * 2f * disp
                // Displace along the normal of the chord.
                val dx = x1 - x0; val dy = y1 - y0
                val len = kotlin.math.sqrt(dx * dx + dy * dy).coerceAtLeast(1e-3f)
                out[(i + half) * 2] = (x0 + x1) / 2f - dy / len * off
                out[(i + half) * 2 + 1] = (y0 + y1) / 2f + dx / len * off
                i += step
            }
            step = half
            disp *= 0.55f
        }
    }

    /** A spark direction (unit vector) and length factor for spark [k] of [slot]; writes into [out]. */
    fun spark(slot: Long, k: Int, out: FloatArray) {
        val s = mix(slot * 31L + k * 7L)
        val a = unit(s) * 2f * PI.toFloat()
        out[0] = cos(a); out[1] = sin(a); out[2] = 0.5f + 0.5f * unit(next(s))
    }

    // ---------------- Tiny seeded PRNG (no allocation) ----------------

    fun next(s: Long): Long {
        var x = if (s == 0L) 0x9e3779b97f4a7c15uL.toLong() else s
        x = x xor (x shl 13); x = x xor (x ushr 7); x = x xor (x shl 17)
        return x
    }

    fun mix(v: Long): Long {
        var z = v + 0x9e3779b97f4a7c15uL.toLong()
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return z xor (z ushr 31)
    }

    /** 0..1 from a PRNG state. */
    fun unit(s: Long): Float = ((s ushr 40).toFloat() / (1L shl 24).toFloat())
}
