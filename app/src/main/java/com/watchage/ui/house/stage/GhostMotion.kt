package com.watchage.ui.house.stage

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * Position of one ghost on the stage, in 0..1 screen fractions.
 *
 * Slow floaty wandering (DRIFT), then it freezes completely (FROZEN), then darts quickly to a
 * new spot (DART), then drifts again. Pure Kotlin so it can be unit tested.
 */
class GhostMotion(seed: Long) {

    enum class Phase { DRIFT, FROZEN, DART }

    private val rng = Random(seed)

    var x: Float = between(MIN_X, MAX_X)
        private set
    var y: Float = between(MIN_Y, MAX_Y)
        private set
    var phase: Phase = Phase.DRIFT
        private set

    private var heading = rng.nextFloat() * TWO_PI
    private var phaseLeftMs = range(DRIFT_MIN_MS, DRIFT_MAX_MS)
    private var dartFromX = x
    private var dartFromY = y
    private var dartToX = x
    private var dartToY = y
    private var dartTotalMs = 1L

    /** Advance by [dtMs] milliseconds. */
    fun step(dtMs: Long) {
        var remaining = dtMs
        while (remaining > 0) {
            val slice = minOf(remaining, phaseLeftMs.coerceAtLeast(1L))
            advance(slice)
            remaining -= slice
        }
    }

    private fun advance(ms: Long) {
        when (phase) {
            Phase.DRIFT -> drift(ms)
            Phase.FROZEN -> Unit
            Phase.DART -> dart(ms)
        }
        phaseLeftMs -= ms
        if (phaseLeftMs <= 0L) nextPhase()
    }

    private fun drift(ms: Long) {
        val sec = ms / MS_PER_SECOND
        // Wander: the heading turns a little at random, so paths curve and loop.
        heading += (rng.nextFloat() - 0.5f) * TURN_RATE * sec
        // Turn gently back toward the middle near the edges.
        if (x < EDGE_X || x > 1f - EDGE_X || y < EDGE_Y || y > 1f - EDGE_Y) {
            val toCenter = kotlin.math.atan2(CENTER - y, CENTER - x)
            heading += angleDiff(toCenter, heading) * EDGE_PULL * sec
        }
        x = (x + cos(heading) * DRIFT_SPEED * sec).coerceIn(MIN_X, MAX_X)
        y = (y + sin(heading) * DRIFT_SPEED * sec).coerceIn(MIN_Y, MAX_Y)
    }

    private fun dart(ms: Long) {
        val elapsed = (dartTotalMs - phaseLeftMs + ms).coerceIn(0L, dartTotalMs)
        val t = elapsed.toFloat() / dartTotalMs
        val eased = t * t * (3f - 2f * t)
        x = dartFromX + (dartToX - dartFromX) * eased
        y = dartFromY + (dartToY - dartFromY) * eased
    }

    private fun nextPhase() {
        when (phase) {
            Phase.DRIFT -> {
                phase = Phase.FROZEN
                phaseLeftMs = range(FROZEN_MIN_MS, FROZEN_MAX_MS)
            }
            Phase.FROZEN -> {
                phase = Phase.DART
                pickDartTarget()
                dartTotalMs = range(DART_MIN_MS, DART_MAX_MS)
                phaseLeftMs = dartTotalMs
            }
            Phase.DART -> {
                x = dartToX
                y = dartToY
                phase = Phase.DRIFT
                heading = rng.nextFloat() * TWO_PI
                phaseLeftMs = range(DRIFT_MIN_MS, DRIFT_MAX_MS)
            }
        }
    }

    private fun pickDartTarget() {
        dartFromX = x
        dartFromY = y
        var tx = x
        var ty = y
        for (i in 0 until DART_TRIES) {
            tx = between(MIN_X, MAX_X)
            ty = between(MIN_Y, MAX_Y)
            if (hypot(tx - x, ty - y) >= DART_MIN_DISTANCE) break
        }
        dartToX = tx
        dartToY = ty
    }

    private fun angleDiff(target: Float, current: Float): Float {
        var d = (target - current) % TWO_PI
        if (d > PI) d -= TWO_PI
        if (d < -PI) d += TWO_PI
        return d
    }

    private fun between(lo: Float, hi: Float) = lo + rng.nextFloat() * (hi - lo)
    private fun range(lo: Long, hi: Long) = lo + (rng.nextFloat() * (hi - lo)).toLong()

    companion object {
        const val MIN_X = 0.08f
        const val MAX_X = 0.92f
        const val MIN_Y = 0.12f
        const val MAX_Y = 0.88f

        private const val TWO_PI = (2.0 * PI).toFloat()
        private const val CENTER = 0.5f
        private const val EDGE_X = 0.16f
        private const val EDGE_Y = 0.2f
        private const val EDGE_PULL = 2.5f
        private const val TURN_RATE = 3f
        private const val DRIFT_SPEED = 0.03f
        private const val MS_PER_SECOND = 1000f

        private const val DRIFT_MIN_MS = 4_000L
        private const val DRIFT_MAX_MS = 11_000L
        private const val FROZEN_MIN_MS = 1_200L
        private const val FROZEN_MAX_MS = 3_000L
        private const val DART_MIN_MS = 260L
        private const val DART_MAX_MS = 420L
        private const val DART_MIN_DISTANCE = 0.25f
        private const val DART_TRIES = 6
    }
}
