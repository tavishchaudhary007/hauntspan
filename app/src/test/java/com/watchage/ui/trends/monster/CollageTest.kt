package com.watchage.ui.trends.monster

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** Spec collage-monster-backdrop: layout, outline radius, contact shadow. */
class CollageTest {
    private val a = MonsterAnchors.parse(File("src/main/assets/monster_anchors.json").readText())

    private fun check(w: Float, h: Float) {
        val r = CollageLayout.compute(w, h, a)
        // ground_y on the 83% line of the drawn background, feet centred on the background's middle.
        assertEquals(r.bgTop + 0.83f * r.bgHeight, r.originY + a.groundY * r.scale, 0.01f)
        val feetMid = (a.feetX[0] + a.feetX[1]) / 2f
        assertEquals(r.bgLeft + r.bgWidth / 2f, r.originX + feetMid * r.scale, 0.01f)
        // The whole body stays inside the box with a little headroom.
        assertTrue("head cropped", r.originY + a.bodyBox[1] * r.scale >= 0f)
        assertTrue("left cropped", r.originX + a.bodyBox[0] * r.scale >= 0f)
        assertTrue("right cropped", r.originX + a.bodyBox[2] * r.scale <= w)
    }

    @Test fun groundLineAndCentreFor9x16() = check(1080f, 1920f)
    @Test fun groundLineAndCentreFor9x20() = check(1080f, 2400f)
    @Test fun groundLineAndCentreFor3x4() = check(1536f, 2048f)

    @Test fun shortScreenScalesDownInsteadOfCropping() {
        val tall = CollageLayout.compute(1080f, 1920f, a)
        val short = CollageLayout.compute(1080f, 900f, a)
        assertTrue(short.scale < tall.scale)
        assertTrue(short.originY + a.bodyBox[1] * short.scale >= 0f)
    }

    @Test fun backgroundCoversTheBoxAndIsCentred() {
        val r = CollageLayout.compute(1000f, 1000f, a)
        assertTrue(r.bgWidth >= 999.99f && r.bgHeight >= 999.99f)
        assertEquals(500f, r.bgLeft + r.bgWidth / 2f, 0.01f)
        assertEquals(500f, r.bgTop + r.bgHeight / 2f, 0.01f)
    }

    @Test fun outlineRadiusScalesWithDrawnWidth() {
        assertEquals(831f * 0.0055f, StickerOutline.radiusPx(831f), 1e-4f)
        assertEquals(2f * StickerOutline.radiusPx(400f), StickerOutline.radiusPx(800f), 1e-4f)
        assertTrue(StickerOutline.radiusPx(831f) in 4f..5f)
    }

    @Test fun outlineIsCreamNextToTheSilhouetteAndClearBeyondTheRim() {
        val w = 40; val h = 40
        val alpha = ByteArray(w * h)
        for (y in 15 until 25) for (x in 15 until 25) alpha[y * w + x] = 255.toByte()
        val r = StickerOutline.build(alpha, w, h, 4f)
        fun px(x: Int, y: Int) = r.argb[(y + r.pad) * r.width + x + r.pad]
        val next = px(13, 20)                                   // 2 px outside the square, inside the rim
        assertEquals(0xFF, next ushr 24)
        assertEquals(0xF2E8D5, next and 0xFFFFFF)
        assertEquals(0, px(5, 20) ushr 24)                      // 10 px away
        val line = px(10, 20)                                   // 5 px away: the faint dark line
        assertTrue((line ushr 24) in 1..80)
    }

    @Test fun outlineFillsTheGapBetweenTwoShapes() {
        val w = 40; val h = 20
        val alpha = ByteArray(w * h)
        for (y in 5 until 15) for (x in 5 until 15) alpha[y * w + x] = 255.toByte()
        for (y in 5 until 15) for (x in 20 until 30) alpha[y * w + x] = 255.toByte()
        val r = StickerOutline.build(alpha, w, h, 4f)
        assertEquals(0xFF, r.argb[(10 + r.pad) * r.width + 17 + r.pad] ushr 24)
    }

    @Test fun contactShadowTopsTouchTheSolesAndBootsAreWider() {
        val e = ContactShadow.ellipses(a.feetX[0], a.feetX[1], a.groundY, 1f)
        assertEquals(3, e.size)
        e.forEach { assertEquals(a.groundY, it.cy - it.ry, 0.01f) }
        e.take(2).forEach { assertEquals(0.18f, it.ry / it.rx, 1e-4f) }
        assertTrue(e[2].rx > e[0].rx && e[2].rx > e[1].rx)
        assertTrue(e[2].alphaFactor < 1f)
    }

    @Test fun contactShadowShiftIsCappedAtTwoDp() {
        assertEquals(2f * 3f, ContactShadow.shiftPx(99f, 3f), 0f)
        assertEquals(-6f, ContactShadow.shiftPx(-99f, 3f), 0f)
        assertEquals(0f, ContactShadow.shiftPx(0f, 3f), 0f)
        assertTrue(abs(ContactShadow.shiftPx(MonsterMotion.HEAD_MAX_DP, 1f)) <= 2f)
    }
}
