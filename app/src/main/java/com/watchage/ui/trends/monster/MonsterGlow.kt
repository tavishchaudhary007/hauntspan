package com.watchage.ui.trends.monster

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The rim glow, the tap spotlight and the first-visit hint (spec stitched-monster v5, SM-14 to
 * SM-16). Pure Kotlin on the shared frame clock [t] (milliseconds, never reset). Nothing here
 * allocates per frame.
 */
object MonsterGlow {

    /** Rim colours by state (ARGB). Not enough data has no glow; its dashed outline is white. */
    const val CYAN = 0xFF4FE3FF.toInt()
    const val AMBER = 0xFFFFB547.toInt()
    const val RED = 0xFFFF3B3B.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()

    fun colorFor(state: PartState): Int = when (state) {
        PartState.ALIVE -> CYAN
        PartState.PATCHED -> AMBER
        PartState.FAILING -> RED
        PartState.NO_DATA -> WHITE
    }

    /** Alive glows stay at about 35% so failing parts stand out most (SM-14.3). */
    const val ALIVE_ALPHA = 0.35f
    const val FLICKER_SLOT_MS = 360L          // 2.8 changes a second at most: no strobing (SM-14.5)
    const val PATCHED_PULSE_MS = 3000L

    private fun smooth(x: Float): Float { val u = x.coerceIn(0f, 1f); return u * u * (3f - 2f * u) }

    /**
     * A part's resting glow opacity (0..1). Alive: steady with a faint slow shimmer. Patched: a slow
     * pulse every 3 s. Failing: irregular flicker, smoothly eased between slot values. Still: the
     * fixed level, no shimmer, pulse or flicker (SM-17.1). [salt] gives each part its own rhythm.
     */
    fun alpha(state: PartState, t: Long, still: Boolean, salt: Int): Float = when (state) {
        PartState.NO_DATA -> 0f
        PartState.ALIVE -> if (still) ALIVE_ALPHA
            else ALIVE_ALPHA * (1f + 0.1f * sin(2f * PI.toFloat() * (t % 6000L) / 6000f + salt))
        PartState.PATCHED -> if (still) 0.25f else {
            val u = ((t + salt * 211L) % PATCHED_PULSE_MS).toFloat() / PATCHED_PULSE_MS
            0.18f + 0.15f * (1f - cos(2f * PI.toFloat() * u)) / 2f
        }
        PartState.FAILING -> if (still) 0.48f else {
            val tt = t + salt * 137L
            val slot = tt / FLICKER_SLOT_MS
            val a = MonsterMotion.unit(MonsterMotion.mix(slot * 31L + salt))
            val b = MonsterMotion.unit(MonsterMotion.mix((slot + 1) * 31L + salt))
            val f = smooth((tt % FLICKER_SLOT_MS).toFloat() / FLICKER_SLOT_MS)
            0.33f + 0.27f * (a + (b - a) * f)
        }
    }

    // ---------------- Spotlight (SM-15.2) ----------------

    /** Everything else dims to about 40% brightness: a black veil of this strength over it. */
    const val DIM_VEIL = 0.6f
    const val FADE_MS = 250L

    /** The opacity of a glow while another part (or none) is selected, and for the selected part. */
    fun glowAlpha(base: Float, isSelected: Boolean, amount: Float): Float =
        if (isSelected) base + (1f - base) * amount else base * (1f - DIM_VEIL * amount)

    /**
     * The spotlight's fade: 0 with nothing selected, 1 fully on a part, eased over [FADE_MS]. Still:
     * instant. Call [set] each frame with the current selection; it only acts on a change.
     */
    class SelectionFade {
        private var target: BodyPart? = null
        private var startedAt = 0L
        private var startAmount = 0f

        /** The part the spotlight is on or fading from (null before any selection). */
        var shown: BodyPart? = null
            private set

        fun set(part: BodyPart?, t: Long, still: Boolean) {
            if (part == target) return
            startAmount = amount(t, still)
            startedAt = t
            target = part
            if (part != null) shown = part
        }

        fun amount(t: Long, still: Boolean): Float {
            val goal = if (target != null) 1f else 0f
            if (still) return goal
            val u = smooth((t - startedAt).toFloat() / FADE_MS)
            return startAmount + (goal - startAmount) * u
        }

        /** One bright pulse on the chosen part as it is selected (0 when still). */
        fun pulse(t: Long, still: Boolean): Float {
            if (still || target == null) return 0f
            val u = (t - startedAt).toFloat() / FADE_MS
            return if (u in 0f..1f) sin(PI.toFloat() * u) else 0f
        }
    }

    // ---------------- First-visit sweep (SM-16) ----------------

    /** Brain to legs, top of the body down. */
    val SWEEP_ORDER = listOf(
        BodyPart.BRAIN, BodyPart.EYES, BodyPart.NECK_BOLTS, BodyPart.HEART, BodyPart.LUNGS,
        BodyPart.BELLY, BodyPart.ARMS, BodyPart.VEINS, BodyPart.LEGS
    )
    const val SWEEP_STEP_MS = 120L
    const val SWEEP_PULSE_MS = 480L
    val SWEEP_TOTAL_MS = SWEEP_STEP_MS * (SWEEP_ORDER.size - 1) + SWEEP_PULSE_MS

    /** The sweep's brightness (0..1) on [part], [sinceMs] after it started. */
    fun sweep(part: BodyPart, sinceMs: Long): Float {
        val i = SWEEP_ORDER.indexOf(part)
        if (i < 0) return 0f
        val u = (sinceMs - i * SWEEP_STEP_MS).toFloat() / SWEEP_PULSE_MS
        return if (u in 0f..1f) sin(PI.toFloat() * u) else 0f
    }

    const val HINT_CAPTION = "Tap a part to see its habit."
    const val HINT_KEY = "monster_hint_seen"

    /** The hint caption shows on the first visit only; the sweep also needs motion on (SM-17.1). */
    fun showHint(seen: Boolean): Boolean = !seen
    fun playSweep(seen: Boolean, still: Boolean): Boolean = !seen && !still
}
