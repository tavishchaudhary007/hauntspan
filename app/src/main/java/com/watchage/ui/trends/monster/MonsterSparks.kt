package com.watchage.ui.trends.monster

/**
 * Where the neck sparks start (spec requiem-screen-cls RQ-4): 5 canvas px behind each bolt tip, toward the neck's
 * centre line, so the origin sits inside the opaque body. The spark layer draws below the base, so only the part
 * of each spark that clears the silhouette shows.
 */
object MonsterSparks {
    /** Canvas px from each tip toward the neck centre (4 to 6 px asked; 5 used). */
    const val BEHIND_PX = 5f

    /** (leftX, leftY, rightX, rightY) in canvas px. */
    fun origins(a: MonsterAnchors): FloatArray {
        val l = a.boltLeftTip; val r = a.boltRightTip
        val cx = (l[0] + r[0]) / 2f
        fun toward(x: Float) = if (x < cx) x + BEHIND_PX else x - BEHIND_PX
        return floatArrayOf(toward(l[0]), l[1], toward(r[0]), r[1])
    }

    /** +1 when sparks on that side fly to the right, -1 to the left: always away from the neck. */
    fun outward(a: MonsterAnchors, left: Boolean): Float {
        val cx = (a.boltLeftTip[0] + a.boltRightTip[0]) / 2f
        val x = if (left) a.boltLeftTip[0] else a.boltRightTip[0]
        return if (x < cx) -1f else 1f
    }
}
