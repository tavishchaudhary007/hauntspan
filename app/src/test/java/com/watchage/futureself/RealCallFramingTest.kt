package com.watchage.futureself

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec real-call-framing (3 Dec): the lab call's face is bigger and higher, and a cut edge of the photo never shows. */
class RealCallFramingTest {
    // (width, height, navigation bar) in px: 9:16, 9:19.5 (the S24), 9:21, and a short small phone.
    private val screens = listOf(Triple(1080f, 1920f, 0f), Triple(1080f, 2340f, 126f), Triple(1080f, 2520f, 126f), Triple(720f, 1280f, 96f))
    private val controlsPx = 441f                    // 168 dp at 2.625
    private val margin = 3f + 10.5f                  // Handheld.MAX_PX + 4 dp
    private val boxes = mapOf(
        "chest cut, narrow" to Box(0.25f, 0.18f, 0.75f, 1f),
        "waist cut, wide" to Box(0.08f, 0.10f, 0.92f, 1f),
        "head and shoulders" to Box(0.30f, 0.40f, 0.70f, 1f),
        "cut on the left" to Box(0f, 0.2f, 0.7f, 1f),
        "cut on both sides" to Box(0f, 0.15f, 1f, 1f),
        "not cut (full figure)" to Box(0.3f, 0.1f, 0.7f, 0.9f)
    )

    private fun run(check: (String, Float, Float, Float, Box, CallFraming.PersonFit, CallFraming.FaceFit) -> Unit) {
        for ((w, h, nav) in screens) for ((name, b) in boxes) for (src in listOf(1280f, 600f)) {
            val ct = h - nav - controlsPx
            val base = CallFraming.labPerson(w, h, ct, b, sourceH = src)
            val face = CallFraming.labFace(base, w, h, ct, b, headTopPx = 80f + 168f, edgeMarginPx = margin, sourceH = src)
            check("$name ${w.toInt()}x${h.toInt()} src ${src.toInt()}", w, h, ct, b, base, face)
        }
    }

    @Test fun a_cut_edge_never_shows_on_any_screen() = run { tag, w, h, _, b, _, f ->
        val s = f.fit.box(b)
        if (b.bottom >= CallFraming.WAIST_CUT) assertTrue("$tag bottom ${s.bottom} vs ${h + margin}", s.bottom >= h + margin - 0.5f)
        if (b.left <= CallFraming.Face.SIDE_CUT) assertTrue("$tag left ${s.left}", s.left <= -margin + 0.5f)
        if (b.right >= 1f - CallFraming.Face.SIDE_CUT) assertTrue("$tag right ${s.right}", s.right >= w + margin - 0.5f)
    }

    @Test fun the_head_is_never_cut_by_the_top_and_the_face_is_on_screen() = run { tag, w, _, ct, b, _, f ->
        val s = f.fit.box(b)
        assertTrue("$tag head top ${s.top}", s.top >= 80f + 168f - 0.5f)
        val faceBottom = s.top + CallFraming.FACE_SHARE * s.height
        assertTrue("$tag chin $faceBottom above the controls $ct", faceBottom <= ct + 0.5f)
        val cx = (s.left + s.right) / 2f
        if (b.left > CallFraming.Face.SIDE_CUT && b.right < 1f - CallFraming.Face.SIDE_CUT) assertEquals("$tag centred", w / 2f, cx, 1f)
    }

    @Test fun bigger_and_higher_than_before_without_running_away() = run { tag, _, _, ct, b, base, f ->
        assertTrue("$tag bigger ${f.fit.scale} vs ${base.scale}", f.fit.scale >= base.scale - 1e-4f)
        val cap = maxOf(CallFraming.Face.MAX_UPSCALE, base.scale)
        assertTrue("$tag not excessive ${f.fit.scale}", f.fit.scale <= cap + 1e-4f)
        val before = base.box(b).let { it.top + CallFraming.FACE_SHARE * it.height / 2f }
        if (f.limit != CallFraming.FaceLimit.LOWERED_FOR_HEAD)       // the forehead below the age and timer comes first
            assertTrue("$tag face centre ${f.faceCenterY} not lower than before $before", f.faceCenterY <= before + margin + 0.5f)   // at most the new drift margin lower, when the old fit was already at its cap
        if (f.limit == CallFraming.FaceLimit.NONE || f.limit == CallFraming.FaceLimit.GREW_TO_HIDE_EDGE)
            assertEquals("$tag face centre at the target", minOf(CallFraming.Face.CENTER_Y * ct, before), f.faceCenterY, 1f)
    }

    @Test fun the_s24_chest_cut_reaches_the_target_bigger() {
        val w = 1080f; val h = 2340f; val ct = h - 126f - controlsPx
        val b = Box(0.25f, 0.18f, 0.75f, 1f)
        val base = CallFraming.labPerson(w, h, ct, b)
        val f = CallFraming.labFace(base, w, h, ct, b, 248f, margin)
        assertTrue("scale ${f.fit.scale / base.scale}", f.fit.scale / base.scale >= CallFraming.Face.SCALE - 1e-3f)
        assertEquals(CallFraming.Face.CENTER_Y * ct, f.faceCenterY, 1f)
    }

    @Test fun no_box_keeps_the_old_fit() {
        val base = CallFraming.labPerson(1080f, 2340f, 1773f, null)
        assertEquals(base, CallFraming.labFace(base, 1080f, 2340f, 1773f, null, 248f, margin).fit)
    }
}
