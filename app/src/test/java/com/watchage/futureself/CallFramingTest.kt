package com.watchage.futureself

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallFramingTest {
    private val vw = 1080f; private val vh = 2340f

    /** A head about a third of the photo wide, upper middle. */
    private fun head(pw: Float, ph: Float, cx: Float = 0.5f, top: Float = 0.12f, h: Float = 0.45f) =
        Box(pw * (cx - 0.18f), ph * top, pw * (cx + 0.18f), ph * (top + h))

    /** The photo always fills the screen (no bars, no blur) and the head stays on screen sideways (user request). */
    private fun assertFills(pw: Float, ph: Float, hb: Box) {
        val f = CallFraming.fallback(pw, ph, vw, vh, hb)
        assertFalse("bars for ${pw}x$ph", f.hasBars(pw, ph, vw, vh))
        assertEquals(maxOf(vw / pw, vh / ph), f.scale, 1e-6f)
        val on = f.box(hb)
        if (hb.width * f.scale <= vw) assertTrue("head cut sideways for ${pw}x$ph", on.left >= -1f && on.right <= vw + 1f)
    }

    @Test fun portraitPhoto() {
        assertFills(1080f, 1440f, head(1080f, 1440f))
        assertFills(1440f, 1920f, head(1440f, 1920f))
        assertFills(2160f, 4680f, head(2160f, 4680f))
    }

    @Test fun landscapePhoto() {
        assertFills(1920f, 1080f, head(1920f, 1080f))
        assertFills(1920f, 1080f, head(1920f, 1080f, cx = 0.2f))
    }

    @Test fun smallPhotoStillFills() = assertFills(480f, 640f, head(480f, 640f))

    @Test fun headTopAtTheMarginWhenThePhotoIsTallEnough() {
        val pw = 1080f; val ph = 2700f                                   // taller than the screen once filled
        val f = CallFraming.fallback(pw, ph, vw, vh, head(pw, ph, top = 0.2f))
        assertEquals(CallFraming.HEAD_MARGIN * vh, f.box(head(pw, ph, top = 0.2f)).top, 1f)
    }

    @Test fun cornerPumpkinOnTheNameLine() {
        val lineTop = 120f; val lineH = 80f; val size = 120f
        val p = CallFraming.cornerPumpkin(vw, lineTop, lineH, 48f, size)
        assertEquals(vw - 48f, p.right, 1e-3f)                            // top right
        assertEquals(lineTop + lineH / 2f, (p.top + p.bottom) / 2f, 1e-3f) // centred on the "Age 70" line
        assertEquals(size, p.width, 1e-3f)
    }

    private val seat = CallFraming.Seat(768f, 1376f, 0.749f, 0.772f, 0.26f)

    @Test fun seatedPumpkinBottomOnTheSeat() {
        for ((w, h) in listOf(1080f to 1920f, 1080f to 2400f, 1200f to 1600f)) {
            val b = CallFraming.backdrop(w, h, seat)
            val imgH = seat.imageH * b.scale
            assertEquals("bottom on the seat for ${w}x$h", b.top + seat.topY * imgH, b.pumpkin.bottom, 0.5f)
            assertTrue("pumpkin on screen for ${w}x$h", b.pumpkin.left >= -0.5f && b.pumpkin.right <= w + 0.5f)
            assertTrue(b.left <= 0f && b.left + seat.imageW * b.scale >= w - 0.5f)    // full-bleed
            assertEquals(seat.width * seat.imageW * b.scale, b.pumpkin.width, 0.5f)
        }
    }

    @Test fun personSlidesAwayFromThePumpkin() {
        val pumpkin = Box(700f, 1500f, 980f, 1780f)
        assertEquals(0f, CallFraming.personShift(Box(100f, 300f, 600f, 900f), pumpkin, vw), 0f)
        val face = Box(500f, 1300f, 900f, 1700f)
        val dx = CallFraming.personShift(face, pumpkin, vw)
        assertFalse(Box(face.left + dx, face.top, face.right + dx, face.bottom).intersects(pumpkin))
    }
}
