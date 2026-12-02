package com.watchage.requiem.v2

import kotlin.math.cos
import kotlin.math.sin

/**
 * The phonograph record as drawn in [drawRequiemScene] (spec requiem-player-fixes RP-6.2), measured from that code:
 * the disc oval is centred on the spindle at (0.44 w, 0.775 h), is 2 x 0.16 w wide and 0.44 x 0.16 w tall, so its
 * radius is 0.16 w, its tilt (minor / major axis) 0.22, and its major axis lies flat (in-plane angle 0).
 * The disc art never moves; only the marker and the groove shine are mapped onto it with [map].
 */
object DiscGeometry {
    const val CENTER_X = 0.44f      // share of the scene width
    const val CENTER_Y = 0.775f     // share of the scene height
    const val RADIUS = 0.16f        // share of the scene width
    const val TILT = 0.22f          // minor / major axis of the drawn disc ellipse
    const val ANGLE_DEG = 0f        // in-plane angle of the major axis

    /**
     * Flat disc space (a point [fx], [fy] in px about the spindle, on a circle of the disc radius) to the scene:
     * rotate by [spinDeg], scale Y by the tilt, rotate by the in-plane angle, translate to the spindle.
     * The same steps as the android.graphics.Matrix the scene uses.
     */
    fun map(fx: Float, fy: Float, spinDeg: Float, w: Float, h: Float, out: FloatArray) {
        val s = Math.toRadians(spinDeg.toDouble()); val a = Math.toRadians(ANGLE_DEG.toDouble())
        val x1 = (fx * cos(s) - fy * sin(s)).toFloat(); val y1 = (fx * sin(s) + fy * cos(s)).toFloat() * TILT
        out[0] = (x1 * cos(a) - y1 * sin(a)).toFloat() + CENTER_X * w
        out[1] = (x1 * sin(a) + y1 * cos(a)).toFloat() + CENTER_Y * h
    }

    /** The same transform as a Matrix: postRotate(spin), postScale(1, tilt), postRotate(angle), postTranslate(centre). */
    fun matrix(spinDeg: Float, w: Float, h: Float, m: android.graphics.Matrix) {
        m.reset()
        m.postRotate(spinDeg)
        m.postScale(1f, TILT)
        m.postRotate(ANGLE_DEG)
        m.postTranslate(CENTER_X * w, CENTER_Y * h)
    }

    /** True when (x, y) in scene px lies inside the disc ellipse. */
    fun inside(x: Float, y: Float, w: Float, h: Float): Boolean {
        val r = RADIUS * w
        val dx = x - CENTER_X * w; val dy = y - CENTER_Y * h
        return (dx * dx) / (r * r) + (dy * dy) / (r * TILT * r * TILT) <= 1.0001f
    }
}

/** The spin angle (RP-6.4): eases between 0 and [SPEED] degrees per second over 300 ms, so it stops on pause. */
class SpinState {
    var angle = 0f; private set
    private var speed = 0f
    private var lastNs = 0L

    /** Advances to [nowNs]; [playing] false (or [still]) eases the spin to a stop. Returns the angle. */
    fun step(nowNs: Long, playing: Boolean, still: Boolean): Float {
        if (still) { speed = 0f; lastNs = nowNs; return angle }
        val dt = if (lastNs == 0L) 0f else ((nowNs - lastNs) / 1e9f).coerceIn(0f, 0.1f)
        lastNs = nowNs
        val target = if (playing) SPEED else 0f
        // A linear ease: full speed to a stop (or back) in 300 ms.
        val stepV = SPEED * dt / EASE_S
        speed = if (speed < target) minOf(target, speed + stepV) else maxOf(target, speed - stepV)
        angle = (angle + speed * dt) % 360f
        return angle
    }

    companion object { const val SPEED = 120f; const val EASE_S = 0.3f }
}
