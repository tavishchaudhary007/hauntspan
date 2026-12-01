package com.watchage.ghosts

/** Screen maths for tapping ghosts in AR: world point to pixel. Pure, no Android. */
object GhostProjection {
    /**
     * Projects a world point with the 4x4 column-major [viewProjection] matrix to pixels in [out]
     * (x, y; y grows downward). False when the point is behind the camera.
     */
    fun toScreen(viewProjection: FloatArray, x: Float, y: Float, z: Float, width: Float, height: Float, out: FloatArray): Boolean {
        val m = viewProjection
        val cx = m[0] * x + m[4] * y + m[8] * z + m[12]
        val cy = m[1] * x + m[5] * y + m[9] * z + m[13]
        val cw = m[3] * x + m[7] * y + m[11] * z + m[15]
        if (cw <= 1e-6f) return false
        out[0] = (cx / cw * 0.5f + 0.5f) * width
        out[1] = (1f - (cy / cw * 0.5f + 0.5f)) * height
        return true
    }

    /**
     * True when the tap at ([tx], [ty]) is inside a ghost drawn from ([bx], [by]) at its feet to
     * ([ux], [uy]) at its head, widened to at least [minTouch] pixels each way.
     */
    fun hits(tx: Float, ty: Float, bx: Float, by: Float, ux: Float, uy: Float, aspect: Float, minTouch: Float): Boolean {
        val h = kotlin.math.abs(by - uy)
        val halfW = maxOf(h * aspect / 2f, minTouch / 2f)
        val halfH = maxOf(h / 2f, minTouch / 2f)
        val cx = (bx + ux) / 2f
        val cy = (by + uy) / 2f
        return kotlin.math.abs(tx - cx) <= halfW && kotlin.math.abs(ty - cy) <= halfH
    }
}
