package com.watchage.ui.house.stage

import kotlin.random.Random

/**
 * Brightness of one old lamp over time, 0..1.
 *
 * Steady lamp: always 1. Unsteady lamp (after a bad night): irregular. Mostly nearly steady for
 * a while, then dips, brief near-blackouts and quick stutter bursts at uneven gaps. Two lamps
 * with different seeds are never in step. Pure Kotlin so it can be unit tested.
 *
 * Call [levelAt] with a growing time in ms. If time goes backwards the lamp restarts.
 */
class LampFlicker(seed: Long, private val unsteady: Boolean) {

    private val rng = Random(seed)
    private var segmentStartMs = 0L
    private var segmentEndMs = 0L
    private var level = 1f
    private var burstLeft = 0
    private var burstLow = false

    fun levelAt(timeMs: Long): Float {
        if (!unsteady) return STEADY
        if (timeMs < segmentStartMs) restart(timeMs)
        while (timeMs >= segmentEndMs) nextSegment()
        return level
    }

    private fun restart(timeMs: Long) {
        segmentStartMs = timeMs
        segmentEndMs = timeMs
        burstLeft = 0
    }

    private fun nextSegment() {
        segmentStartMs = segmentEndMs
        if (burstLeft > 0) {
            // Stutter: quick low/high alternation.
            burstLeft--
            burstLow = !burstLow
            level = if (burstLow) between(BLACKOUT_MIN, DIP_MAX) else between(STEADY_MIN, STEADY)
            segmentEndMs = segmentStartMs + range(BURST_MIN_MS, BURST_MAX_MS)
            return
        }
        val roll = rng.nextFloat()
        when {
            roll < STEADY_CHANCE -> {
                level = between(STEADY_MIN, STEADY)
                segmentEndMs = segmentStartMs + range(STEADY_MIN_MS, STEADY_MAX_MS)
            }
            roll < STEADY_CHANCE + DIP_CHANCE -> {
                level = between(DIP_MIN, DIP_MAX)
                segmentEndMs = segmentStartMs + range(DIP_MIN_MS, DIP_MAX_MS)
            }
            else -> {
                level = between(BLACKOUT_MIN, BLACKOUT_MAX)
                segmentEndMs = segmentStartMs + range(BLACKOUT_MIN_MS, BLACKOUT_MAX_MS)
                burstLeft = rng.nextInt(0, MAX_BURST + 1)
                burstLow = true
            }
        }
    }

    private fun between(lo: Float, hi: Float) = lo + rng.nextFloat() * (hi - lo)
    private fun range(lo: Long, hi: Long) = lo + (rng.nextFloat() * (hi - lo)).toLong()

    companion object {
        const val STEADY = 1f
        const val BLACKOUT_MAX = 0.1f

        private const val STEADY_MIN = 0.78f
        private const val DIP_MIN = 0.35f
        private const val DIP_MAX = 0.65f
        private const val BLACKOUT_MIN = 0.02f

        private const val STEADY_CHANCE = 0.55f
        private const val DIP_CHANCE = 0.25f

        private const val STEADY_MIN_MS = 250L
        private const val STEADY_MAX_MS = 2200L
        private const val DIP_MIN_MS = 40L
        private const val DIP_MAX_MS = 160L
        private const val BLACKOUT_MIN_MS = 40L
        private const val BLACKOUT_MAX_MS = 140L
        private const val BURST_MIN_MS = 30L
        private const val BURST_MAX_MS = 90L
        private const val MAX_BURST = 4
    }
}
