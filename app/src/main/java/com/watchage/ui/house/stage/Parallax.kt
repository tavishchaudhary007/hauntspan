package com.watchage.ui.house.stage

import kotlin.math.abs
import kotlin.math.exp

/**
 * Very slow parallax from phone tilt. Raw accelerometer values are low-pass filtered, measured
 * against a much slower baseline (so how you hold the phone does not matter), given a small dead
 * zone, and eased with a spring so small hand shakes never move the stage.
 * x and y are in -1..1.
 */
internal class Parallax {
    var x = 0f
        private set
    var y = 0f
        private set

    private var fastX = 0f
    private var fastY = 0f
    private var slowX = 0f
    private var slowY = 0f
    private var primed = false
    private var targetX = 0f
    private var targetY = 0f

    fun onSensor(ax: Float, ay: Float) {
        if (!primed) {
            fastX = ax; fastY = ay; slowX = ax; slowY = ay
            primed = true
        }
        fastX += FAST_ALPHA * (ax - fastX)
        fastY += FAST_ALPHA * (ay - fastY)
        slowX += SLOW_ALPHA * (ax - slowX)
        slowY += SLOW_ALPHA * (ay - slowY)
        targetX = shape(-(fastX - slowX) / TILT_RANGE)
        targetY = shape((fastY - slowY) / TILT_RANGE)
    }

    /** Ease toward the target. Call once per frame. */
    fun step(dtMs: Long) {
        val k = 1f - exp(-dtMs / SPRING_MS)
        x += (targetX - x) * k
        y += (targetY - y) * k
    }

    fun reset() {
        x = 0f; y = 0f; targetX = 0f; targetY = 0f; primed = false
    }

    private fun shape(v: Float): Float {
        val a = abs(v)
        if (a < DEAD_ZONE) return 0f
        return (v / abs(v)) * (a - DEAD_ZONE).coerceAtMost(1f)
    }

    private companion object {
        const val FAST_ALPHA = 0.06f
        const val SLOW_ALPHA = 0.003f
        const val TILT_RANGE = 3.5f   // m/s^2 of tilt that counts as full parallax
        const val DEAD_ZONE = 0.04f
        const val SPRING_MS = 240f
    }
}
