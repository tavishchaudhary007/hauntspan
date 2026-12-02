package com.watchage.futureself

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec real-call-fixes RC-5: labels, seat mapping, pumpkin fallback, person fit. */
class RealCallFixesTest {
    private val seat = CallFraming.Seat(768f, 1376f, 0.749f, 0.772f, 0.26f)
    // 9:16, 9:19.5 and 9:21 screens, 1080 px wide.
    private val ratios = listOf(1080f to 1920f, 1080f to 2340f, 1080f to 2520f)
    private val controls = 500f

    @Test fun labels_older_body_is_stay_change() {
        val l = SwitchLabels.of(equivalentAge = 41.0, realAge = 34.0)
        assertEquals("Stay", l.short(Timeline.AS_IS)); assertEquals("Change", l.short(Timeline.FIXED))
        assertEquals("Future if you keep your habits", l.spoken(Timeline.AS_IS))
        assertEquals("Future if you change your habits", l.spoken(Timeline.FIXED))
    }

    @Test fun labels_fit_body_is_keep_slip() {
        for (eq in listOf(30.0, 34.0)) {
            val l = SwitchLabels.of(eq, 34.0)
            assertEquals("Keep", l.asIs); assertEquals("Slip", l.fixed)
            assertEquals("Future if you let it slip", l.spoken(Timeline.FIXED))
        }
    }

    @Test fun labels_unknown_ages_default_to_stay_change() {
        assertEquals("Stay", SwitchLabels.of(null, 34.0).asIs)
        assertEquals("Change", SwitchLabels.of(40.0, null).fixed)
    }

    @Test fun seat_maps_with_one_transform_at_all_ratios() {
        for ((w, h) in ratios) {
            val b = CallFraming.backdrop(w, h, seat)
            val iw = seat.imageW * b.scale; val ih = seat.imageH * b.scale
            // The image covers the view.
            assertTrue(b.left <= 0.5f && b.left + iw >= w - 0.5f && b.top <= 0.5f && b.top + ih >= h - 0.5f)
            val p = b.pumpkin
            assertEquals(b.left + seat.centerX * iw, (p.left + p.right) / 2f, 0.5f)
            assertEquals(b.top + seat.topY * ih, p.bottom, 0.5f)
            assertEquals(seat.width * iw, p.width, 0.5f)
            assertTrue("pumpkin on screen at ${w}x$h", p.left >= -0.5f && p.right <= w + 0.5f)
        }
    }

    @Test fun pumpkin_stays_seated_when_free() {
        for ((w, h) in ratios) {
            val s = CallFraming.labScene(w, h, seat, Box(100f, 300f, 400f, h - controls), 48f, 192f)
            assertTrue(s.seated)
            assertEquals(CallFraming.backdrop(w, h, seat).pumpkin, s.pumpkin)
        }
    }

    @Test fun covered_pumpkin_shifts_crop_or_goes_to_corner() {
        for ((w, h) in ratios) {
            val seated = CallFraming.backdrop(w, h, seat).pumpkin
            // A person that covers the default seat completely.
            val person = Box(seated.left - 40f, 200f, seated.right + 40f, h)
            val s = CallFraming.labScene(w, h, seat, person, 48f, 192f)
            if (s.seated) assertTrue(CallFraming.coverage(s.pumpkin, person) <= CallFraming.COVER_LIMIT)
            else {
                assertEquals(48f, s.pumpkin.top, 0.01f)
                val face = Box(person.left, person.top, person.right, person.top + CallFraming.FACE_SHARE * person.height)
                assertTrue(!s.pumpkin.intersects(face) || s.pumpkin.left <= 48.01f)
            }
        }
    }

    @Test fun whole_screen_person_sends_pumpkin_to_top_right() {
        val (w, h) = 1080f to 2340f
        val person = Box(0f, 900f, w, h)                 // covers every seat position, face well below the corner
        val s = CallFraming.labScene(w, h, seat, person, 48f, 192f)
        assertFalse(s.seated)
        val size = maxOf(CallFraming.PUMPKIN_WIDTH * w, 192f)
        assertEquals(Box(w - 48f - size, 48f, w - 48f, 48f + size), s.pumpkin)
    }

    @Test fun corner_pumpkin_moves_left_off_the_face() {
        val (w, h) = 1080f to 2340f
        val person = Box(600f, 20f, w, h)                 // covers the seat at every crop; face in the top right
        val s = CallFraming.labScene(w, h, seat, person, 48f, 192f)
        assertFalse(s.seated)
        assertTrue("pumpkin right ${s.pumpkin.right}", s.pumpkin.right <= person.left + 0.01f)
        assertEquals(48f, s.pumpkin.top, 0.01f)
    }

    @Test fun person_fit_never_crops_and_caps_upscaling() {
        val boxes = listOf(Box(0.1f, 0.2f, 0.9f, 1f), Box(0.2f, 0.05f, 0.8f, 0.95f), Box(0f, 0f, 1f, 1f), Box(0.3f, 0.3f, 0.7f, 0.7f))
        for ((w, h) in ratios) for (b in boxes) for (src in listOf(1280f, 600f)) {
            val ct = h - controls
            val f = CallFraming.labPerson(w, h, ct, b, sourceH = src)
            val s = f.box(b)
            val cap = if (src < 720f) 1.5f else 2.0f
            assertTrue("scale ${f.scale} cap $cap", f.scale <= cap + 1e-4f)
            assertTrue("left margin", s.left >= CallFraming.LAB_MARGIN * w - 0.5f)
            assertTrue("right margin", s.right <= w * (1 - CallFraming.LAB_MARGIN) + 0.5f)
            assertTrue("top margin", s.top >= CallFraming.LAB_MARGIN * h - 0.5f)
            assertTrue("bottom", s.bottom <= h + 0.5f)
            if (b.bottom >= CallFraming.WAIST_CUT) assertEquals("waist cut on the bottom edge", h, s.bottom, 0.5f)
            else assertTrue("above the controls", s.bottom <= ct + 0.5f)
            // Fills 75-85% of the call area's height unless the width or the upscaling cap stops it first.
            val area = ct - CallFraming.LAB_MARGIN * h
            val widthLimited = s.width >= w * (1 - 2 * CallFraming.LAB_MARGIN) - 1f
            val capLimited = f.scale >= cap - 1e-4f
            if (!widthLimited && !capLimited) assertTrue("fill ${s.height / area}", s.height / area in 0.75f..0.85f)
        }
    }

    @Test fun person_fit_upscales_a_small_box() {
        // A head-and-shoulders box a third of the picture tall on a 1080 x 2340 screen is drawn above 1.0x.
        val f = CallFraming.labPerson(1080f, 2340f, 1840f, Box(0.3f, 0.5f, 0.7f, 0.83f))
        assertTrue(f.scale > 1f && f.scale <= 2f)
        assertEquals(1.5f, CallFraming.labPerson(1080f, 2340f, 1840f, Box(0.3f, 0.5f, 0.7f, 0.83f), sourceH = 640f).scale, 1e-4f)
    }

    @Test fun one_player_audible() {
        val v = LabVolumes.of(listOf(Timeline.AS_IS, Timeline.FIXED), Timeline.FIXED)
        assertEquals(1f, v[Timeline.FIXED]); assertEquals(0f, v[Timeline.AS_IS])
        assertEquals(1, v.values.count { it > 0f })
    }
}
