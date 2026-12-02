package com.watchage.futureself

import kotlin.math.max
import kotlin.math.min

/**
 * Framing for the Future Self calls (spec future-self-backdrops-v2). Pure maths in pixels, unit tested.
 */
object CallFraming {
    /** Free space above the head, as a share of the frame height (BD-1.2). */
    const val HEAD_MARGIN = 0.08f
    /** Hair above the forehead landmark, as a share of the face height. */
    const val HAIR = 0.45f
    /** Never more than this many screen px per photo px (BD-1.3). */
    const val MAX_SCALE = 1f
    /** The corner pumpkin: share of the screen width, and its inset from the corner (dp, converted by the caller). */
    const val PUMPKIN_WIDTH = 0.18f

    /** Where the photo lands in the view: top-left corner and scale. [fit] means the whole photo is shown. */
    data class Frame(val left: Float, val top: Float, val scale: Float, val fit: Boolean) {
        fun x(px: Float) = left + px * scale
        fun y(py: Float) = top + py * scale
        fun box(b: Box) = Box(x(b.left), y(b.top), x(b.right), y(b.bottom))
        /** True when the photo leaves empty bars in a [vw] x [vh] view. */
        fun hasBars(pw: Float, ph: Float, vw: Float, vh: Float) =
            left > 0.5f || top > 0.5f || left + pw * scale < vw - 0.5f || top + ph * scale < vh - 0.5f
    }

    /** The head: the face box from the landmarks, grown upward for the hair (photo px). */
    fun headBox(landmarks: FloatArray, pw: Float): Box {
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        for (i in 0 until landmarks.size / 2) {
            val x = landmarks[2 * i]; val y = landmarks[2 * i + 1]
            if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > b) b = y
        }
        val fh = b - t; val fw = r - l
        return Box((l - 0.12f * fw).coerceAtLeast(0f), (t - HAIR * fh).coerceAtLeast(0f), (r + 0.12f * fw).coerceAtMost(pw), b)
    }

    /**
     * The fallback call's framing (user request): the photo fills the screen (like ContentScale.Crop), centred on the
     * head sideways, with the head top at the 8% margin when the photo is tall enough. No blur, no bars.
     */
    @Suppress("UNUSED_PARAMETER")
    fun fallback(pw: Float, ph: Float, vw: Float, vh: Float, head: Box): Frame {
        val s = max(vw / pw, vh / ph)
        val w = pw * s; val h = ph * s
        val left = (vw / 2f - (head.left + head.right) / 2f * s).coerceIn(vw - w, 0f)
        val top = (HEAD_MARGIN * vh - head.top * s).coerceIn(vh - h, 0f)
        return Frame(left, top, s, false)
    }

    private fun frameAt(s: Float, pw: Float, ph: Float, vw: Float, vh: Float, head: Box): Frame? {
        val w = pw * s; val h = ph * s
        // Horizontal: centre the head, then keep the photo covering the view where it can.
        var left = vw / 2f - (head.left + head.right) / 2f * s
        left = if (w >= vw) left.coerceIn(vw - w, 0f) else (vw - w) / 2f
        // Vertical: head top at the margin, then keep the photo covering the view where it can.
        var top = HEAD_MARGIN * vh - head.top * s
        top = if (h >= vh) top.coerceIn(vh - h, 0f) else (vh - h) / 2f
        val f = Frame(left, top, s, false)
        val hb = f.box(head)
        val headOk = hb.top >= HEAD_MARGIN * vh - 0.5f && hb.left >= -0.5f && hb.right <= vw + 0.5f && hb.bottom <= vh + 0.5f
        return if (headOk) f else null
    }

    /**
     * The fallback's corner pumpkin: [sizePx] square, [insetPx] from the right edge, centred on the name line that
     * starts at [lineTop] and is [lineHeight] tall (user request: on the same line as "Age 70").
     */
    fun cornerPumpkin(vw: Float, lineTop: Float, lineHeight: Float, insetPx: Float, sizePx: Float): Box {
        val top = lineTop + (lineHeight - sizePx) / 2f
        return Box(vw - insetPx - sizePx, top, vw - insetPx, top + sizePx)
    }

    /** The real call's painted backdrop and its pumpkin seat, read from future_call_backdrop.json (BD-2.1). */
    data class Seat(val imageW: Float, val imageH: Float, val centerX: Float, val topY: Float, val width: Float)

    /** Where the backdrop and the seated pumpkin land: backdrop rect, and the pumpkin's box (BD-2.2, 2.3). */
    data class Backdrop(val left: Float, val top: Float, val scale: Float, val pumpkin: Box)

    /**
     * The backdrop drawn full-bleed like ContentScale.Crop, anchored so the seat stays on screen: centred, then
     * shifted sideways just enough to keep the whole pumpkin inside the view. The pumpkin's bottom sits on the
     * seat top, centred on the seat, as wide as the seat.
     */
    fun backdrop(vw: Float, vh: Float, seat: Seat): Backdrop {
        val s = max(vw / seat.imageW, vh / seat.imageH)
        val w = seat.imageW * s
        var left = (vw - w) / 2f
        val pw = seat.width * w
        val cx0 = left + seat.centerX * w
        if (cx0 + pw / 2f > vw) left -= cx0 + pw / 2f - vw
        else if (cx0 - pw / 2f < 0f) left += pw / 2f - cx0
        return backdropAt(vw, vh, seat, left)
    }

    /** The same Crop transform with the image's left edge at [left] (clamped so the image still covers the view). */
    fun backdropAt(vw: Float, vh: Float, seat: Seat, left: Float): Backdrop {
        val s = max(vw / seat.imageW, vh / seat.imageH)
        val w = seat.imageW * s; val h = seat.imageH * s
        val l = left.coerceIn(min(vw - w, 0f), 0f)
        val top = (vh - h) / 2f
        val pw = seat.width * w
        val cx = l + seat.centerX * w
        val bottom = top + seat.topY * h
        // Pumpkin art is about as tall as wide.
        return Backdrop(l, top, s, Box(cx - pw / 2f, bottom - pw, cx + pw / 2f, bottom))
    }

    // ------------------------------------------------------------ the real call (spec real-call-fixes)

    /** Free space at the top and sides of the real call's person, as a share of the view (RC-2.2). */
    const val LAB_MARGIN = 0.06f
    /** A matte box reaching this far down the picture is a body cut at the waist (RC-2.4). */
    const val WAIST_CUT = 0.97f
    /** The seated pumpkin may be covered this much by the person before it moves (RC-3.3). */
    const val COVER_LIMIT = 0.30f
    /** The face: the top share of the person's box. */
    const val FACE_SHARE = 0.32f

    /** The lab picture's rect in the view: top-left corner and scale (screen px per picture px). */
    data class PersonFit(val left: Float, val top: Float, val scale: Float, val picW: Float, val picH: Float) {
        val right get() = left + picW * scale
        val bottom get() = top + picH * scale
        /** [b] (0..1 of the picture) on screen. */
        fun box(b: Box) = Box(left + b.left * picW * scale, top + b.top * picH * scale, left + b.right * picW * scale, top + b.bottom * picH * scale)
    }

    /**
     * The real call's person (RC-2, user update): the matte [box] (0..1 of the [picW] x [picH] picture) scaled so it fills
     * [FILL] of the call area's height (6% margin at the top, the controls' space at the bottom), never wider than the
     * area between the 6% side margins, never cropped. Upscaling is allowed up to [MAX_UPSCALE], or [MAX_UPSCALE_SMALL]
     * when the source is under [SMALL_SOURCE_PX] tall ([sourceH], px). Centred sideways. Its bottom sits on
     * [controlsTop]; a waist cut sits on the screen's bottom edge instead, hidden under the controls.
     */
    fun labPerson(vw: Float, vh: Float, controlsTop: Float, box: Box?, picW: Float = 720f, picH: Float = 1280f, sourceH: Float = picH): PersonFit {
        val b = box ?: Box(0f, 0f, 1f, 1f)
        val bw = max(b.width, 0.01f) * picW; val bh = max(b.height, 0.01f) * picH
        val top = LAB_MARGIN * vh
        val availW = vw * (1f - 2f * LAB_MARGIN)
        val availH = max(controlsTop - top, 1f)
        val cap = if (sourceH < SMALL_SOURCE_PX) MAX_UPSCALE_SMALL else MAX_UPSCALE
        val s = minOf(FILL * availH / bh, availW / bw, cap)
        val personBottom = if (b.bottom >= WAIST_CUT) vh else controlsTop
        val personTop = max(personBottom - bh * s, top)
        val personLeft = vw / 2f - bw * s / 2f
        return PersonFit(personLeft - b.left * picW * s, personTop - b.top * picH * s, s, picW, picH)
    }

    /** The person's box fills this share of the call area's height (user update: about 75 to 85%). */
    const val FILL = 0.80f
    /** Upscaling limit (screen px per picture px), and the lower one for a source under [SMALL_SOURCE_PX] tall. */
    const val MAX_UPSCALE = 2.0f
    const val MAX_UPSCALE_SMALL = 1.5f
    const val SMALL_SOURCE_PX = 720f
    /** Light unsharp strength when the picture is drawn above 1.0x (bilinear plus this). */
    const val UPSCALE_SHARPEN = 0.25f

    /** The share of [p]'s area that [over] covers. */
    fun coverage(p: Box, over: Box): Float {
        val w = min(p.right, over.right) - max(p.left, over.left)
        val h = min(p.bottom, over.bottom) - max(p.top, over.top)
        if (w <= 0f || h <= 0f || p.width <= 0f || p.height <= 0f) return 0f
        return w * h / (p.width * p.height)
    }

    /** The real call's one backdrop transform and where its pumpkin goes (RC-3). [seated] false: the corner. */
    data class LabScene(val backdrop: Backdrop, val pumpkin: Box, val seated: Boolean)

    /**
     * RC-3.3: the seat when the person covers at most 30% of it; else the backdrop crop shifts sideways (nearest shift
     * first) until it does; else the pumpkin goes top right, [PUMPKIN_WIDTH] of the width (at least [minSizePx]),
     * [insetPx] in, stepping left while it would cover the face.
     */
    fun labScene(vw: Float, vh: Float, seat: Seat, person: Box?, insetPx: Float, minSizePx: Float): LabScene {
        val base = backdrop(vw, vh, seat)
        if (person == null || coverage(base.pumpkin, person) <= COVER_LIMIT) return LabScene(base, base.pumpkin, true)
        val w = seat.imageW * base.scale
        val lo = min(vw - w, 0f)
        if (lo < 0f) {
            val steps = 24
            val tries = (0..steps).map { lo * it / steps }.sortedBy { kotlin.math.abs(it - base.left) }
            for (l in tries) {
                val b = backdropAt(vw, vh, seat, l)
                val p = b.pumpkin
                if (p.left >= 0f && p.right <= vw && coverage(p, person) <= COVER_LIMIT) return LabScene(b, p, true)
            }
        }
        val size = max(PUMPKIN_WIDTH * vw, minSizePx)
        val face = Box(person.left, person.top, person.right, person.top + FACE_SHARE * person.height)
        var x = vw - insetPx - size
        while (x > insetPx && Box(x, insetPx, x + size, insetPx + size).intersects(face)) x -= size * 0.25f
        x = max(x, insetPx)
        return LabScene(base, Box(x, insetPx, x + size, insetPx + size), false)
    }

    /**
     * The real call keeps the seat; when the pumpkin would sit behind the face, the person slides sideways
     * (BD-2.5). Returns the x shift for the person's video in px (0 when there is no overlap).
     */
    fun personShift(face: Box, pumpkin: Box, vw: Float): Float {
        if (!face.intersects(pumpkin)) return 0f
        val toLeft = pumpkin.left - face.right - 8f          // move the face left of the pumpkin
        val toRight = pumpkin.right - face.left + 8f         // or right of it
        return if (face.left + toLeft >= 0f) toLeft else if (face.right + toRight <= vw) toRight else toLeft
    }
}
