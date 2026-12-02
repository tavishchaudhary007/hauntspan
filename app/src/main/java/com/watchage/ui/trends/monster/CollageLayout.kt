package com.watchage.ui.trends.monster

import kotlin.math.max
import kotlin.math.min

/**
 * Where the collage background and the monster go (spec collage-monster-backdrop CB-1 to CB-3).
 * Pure maths: every number comes from the box, the background size and the anchors.
 */
object CollageLayout {
    /** Size of monster_bg_collage in pixels (941 x 1671). */
    const val BG_W = 941
    const val BG_H = 1671

    /** The painted shadow sits at this share of the background's drawn height. */
    const val SHADOW_LINE = 0.83f

    /** Feet width as a share of the background's drawn width (the painted shadow is about 70% wide). */
    const val FEET_SHARE = 0.42f

    /** Free space above the head, as a share of the box height. */
    const val HEADROOM = 0.03f

    /** No part of the body box may be wider than this share of the box. */
    const val MAX_BODY_WIDTH = 0.92f

    class Result(
        /** The background's drawn rectangle (ContentScale.Crop, centred); it may reach past the box. */
        val bgLeft: Float, val bgTop: Float, val bgWidth: Float, val bgHeight: Float,
        /** Box pixels per monster canvas pixel. */
        val scale: Float,
        /** Where the monster canvas's top-left lands in the box. */
        val originX: Float, val originY: Float
    ) {
        val shadowLineY: Float get() = bgTop + SHADOW_LINE * bgHeight
        val centreX: Float get() = bgLeft + bgWidth / 2f
    }

    fun compute(boxW: Float, boxH: Float, a: MonsterAnchors, bgW: Int = BG_W, bgH: Int = BG_H): Result {
        val cover = max(boxW / bgW, boxH / bgH)
        val dw = bgW * cover
        val dh = bgH * cover
        val left = (boxW - dw) / 2f
        val top = (boxH - dh) / 2f
        val line = top + SHADOW_LINE * dh
        val feetSpan = max(1f, a.feetX[1] - a.feetX[0])
        val feetMid = (a.feetX[0] + a.feetX[1]) / 2f
        val nominal = FEET_SHARE * dw / feetSpan
        // Scale down (never crop the head) when the screen is short or narrow.
        val bodyH = max(1f, a.groundY - a.bodyBox[1])
        val bodyW = max(1f, a.bodyBox[2] - a.bodyBox[0])
        val room = max(1f, line - HEADROOM * boxH)
        val s = min(nominal, min(room / bodyH, MAX_BODY_WIDTH * boxW / bodyW))
        val cx = left + dw / 2f
        return Result(left, top, dw, dh, s, cx - feetMid * s, line - a.groundY * s)
    }
}
