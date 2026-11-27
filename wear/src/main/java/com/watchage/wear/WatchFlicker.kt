package com.watchage.wear

import kotlin.random.Random

/**
 * Candle flicker for the watch app, 0..1 brightness over time (spec wear WR-3.2). The same feel as
 * the phone's lamp flicker: steady after good sleep, irregular after a bad night, with dips and brief
 * near-blackouts at uneven gaps. Unlike the phone, every dark or bright moment lasts at least
 * [MIN_SEGMENT_MS], so a dip and its recovery take at least 340 ms: at most 3 flashes a second.
 * Pure Kotlin, unit tested.
 */
class WatchFlicker(seed: Long, private val unsteady: Boolean) {

    private val rng = Random(seed)
    private var segmentEnd = 0L
    private var segmentStart = 0L
    private var level = STEADY
    private var lastWasDark = false

    fun levelAt(timeMs: Long): Float {
        if (!unsteady) return STEADY
        if (timeMs < segmentStart) { segmentStart = timeMs; segmentEnd = timeMs }
        while (timeMs >= segmentEnd) next()
        return level
    }

    private fun next() {
        segmentStart = segmentEnd
        if (lastWasDark) {
            // Always recover to bright after a dark moment.
            level = between(BRIGHT_MIN, STEADY)
            segmentEnd = segmentStart + range(MIN_SEGMENT_MS, BRIGHT_MAX_MS)
            lastWasDark = false
            return
        }
        val roll = rng.nextFloat()
        if (roll < STEADY_CHANCE) {
            level = between(BRIGHT_MIN, STEADY)
            segmentEnd = segmentStart + range(MIN_SEGMENT_MS, BRIGHT_MAX_MS)
        } else {
            level = if (roll < STEADY_CHANCE + DIP_CHANCE) between(DIP_MIN, DIP_MAX) else between(DARK_MIN, DARK_MAX)
            segmentEnd = segmentStart + range(MIN_SEGMENT_MS, DARK_MAX_MS)
            lastWasDark = true
        }
    }

    private fun between(lo: Float, hi: Float) = lo + rng.nextFloat() * (hi - lo)
    private fun range(lo: Long, hi: Long) = lo + (rng.nextFloat() * (hi - lo)).toLong()

    companion object {
        const val STEADY = 1f
        const val MIN_SEGMENT_MS = 170L
        const val DARK_LEVEL = 0.6f            // below this a moment counts as a flash (tests)
        private const val BRIGHT_MIN = 0.82f
        private const val DIP_MIN = 0.4f
        private const val DIP_MAX = 0.6f
        private const val DARK_MIN = 0.12f
        private const val DARK_MAX = 0.3f
        private const val STEADY_CHANCE = 0.55f
        private const val DIP_CHANCE = 0.3f
        private const val BRIGHT_MAX_MS = 2200L
        private const val DARK_MAX_MS = 320L
    }
}
