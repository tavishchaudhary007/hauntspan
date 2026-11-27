package com.watchage.ui.house.stage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import org.json.JSONObject

/**
 * Baked, ray-traced pumpkin stage (Blender Cycles, see scripts/render_stage.py --scene pumpkin and
 * scripts/pack_pumpkin.py).
 *
 * When the age changes the app builds four frame-sized images:
 *  - floor: backdrop and floor with no shadow (drawn normally, never moves)
 *  - shadow: the pumpkin's contact shadow, grey (multiplied; it lightens and widens as the pumpkin rises)
 *  - floorGlow: the carving's glow pool on the floor (added, times the glow level)
 *  - pumpkin: the uncarved pumpkin with the two digit crops laid over it through their soft masks
 *    (drawn normally; this is the layer that can bob)
 *  - pumpkinGlow: what the inside light adds on the pumpkin and in the digits (added, times the glow level)
 * At rest and full glow, floor x shadow + floorGlow + pumpkin + pumpkinGlow gives back the single full render.
 */
internal class StageLayout(json: JSONObject) {
    val frameW: Int = json.getJSONArray("frame").getInt(0)
    val frameH: Int = json.getJSONArray("frame").getInt(1)
    val cropLeft: Rect = rect(json.getJSONObject("crops").getJSONArray("l"))
    val cropRight: Rect = rect(json.getJSONObject("crops").getJSONArray("r"))
    val pumpkinCx: Float = json.getJSONArray("pumpkinCentre").getDouble(0).toFloat()
    val pumpkinCy: Float = json.getJSONArray("pumpkinCentre").getDouble(1).toFloat()
    val pumpkinRadius: Float = json.getDouble("pumpkinRadiusPx").toFloat()
    val pxPerMetre: Float = json.getDouble("pxPerMetre").toFloat()

    private fun rect(a: org.json.JSONArray) = Rect(a.getInt(0), a.getInt(1), a.getInt(2), a.getInt(3))
}

/** The four stage images and the digit mask (ghosts hide behind the digits) for one age. */
internal class StageFrame(
    val layout: StageLayout,
    val floor: Bitmap,
    val shadow: Bitmap,
    /** The same shadow, blurred: used as the pumpkin rises, so no hard dark line opens under it. */
    val shadowSoft: Bitmap,
    val floorGlow: Bitmap,
    val pumpkin: Bitmap,
    val pumpkinGlow: Bitmap,
    /** Alpha mask of the digits, frame-sized. Null when no digits are shown. */
    val digitMask: Bitmap?
)

internal object StageCompositor {

    private const val DIR = "stage"
    private const val SLOT_LEFT = "l"
    private const val SLOT_RIGHT = "r"
    private const val MAX_TWO_DIGITS = 99

    fun loadLayout(context: Context): StageLayout =
        context.assets.open("$DIR/layout.json").bufferedReader().use { StageLayout(JSONObject(it.readText())) }

    private fun decode(context: Context, name: String): Bitmap =
        context.assets.open("$DIR/$name.webp").use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 })
                ?: error("cannot decode $name")
        }

    private fun mutable(context: Context, name: String): Bitmap {
        val b = decode(context, name)
        return b.copy(Bitmap.Config.ARGB_8888, true).also { b.recycle() }
    }

    /**
     * Digits to place for [ageText]: (left digit, right digit). One-digit ages use the right slot.
     * Null digits are left out (empty stage, or an age with three digits).
     */
    fun slots(ageText: String?): Pair<Char?, Char?> {
        val n = ageText?.toIntOrNull() ?: return null to null
        if (n < 0 || n > MAX_TWO_DIGITS) return null to null
        val s = n.toString()
        return if (s.length == 1) null to s[0] else s[0] to s[1]
    }

    /** Builds the stage images for [ageText]. Slow (decodes and composites); call off the main thread. */
    fun build(context: Context, layout: StageLayout, ageText: String?): StageFrame {
        val (leftDigit, rightDigit) = slots(ageText)
        val digits = listOfNotNull(leftDigit?.let { SLOT_LEFT to it }, rightDigit?.let { SLOT_RIGHT to it })

        // Floor and its contact shadow stay apart, so the shadow can change as the pumpkin rises.
        val floor = decode(context, "floor")
        val shadow = decode(context, "floor_shadow")
        val shadowSoft = softShadow(shadow)
        val floorGlow = mutable(context, "floor_glow")

        // Uncarved pumpkin, with each digit crop laid over it through its soft mask (the crop's alpha).
        val pumpkin = mutable(context, "body")
        val pumpkinGlow = mutable(context, "body_glow")
        val over = Paint(Paint.FILTER_BITMAP_FLAG)
        val add = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
        digits.forEach { (slot, d) ->
            val r = if (slot == SLOT_LEFT) layout.cropLeft else layout.cropRight
            decode(context, "digit_${slot}_$d").let {
                Canvas(pumpkin).drawBitmap(it, r.left.toFloat(), r.top.toFloat(), over)
                it.recycle()
            }
            decode(context, "digit_${slot}_${d}_glow").let {
                Canvas(pumpkinGlow).drawBitmap(it, r.left.toFloat(), r.top.toFloat(), add)
                it.recycle()
            }
        }
        val mask = if (digits.isEmpty()) null else digitMask(context, layout, digits)
        return StageFrame(layout, floor, shadow, shadowSoft, floorGlow, pumpkin, pumpkinGlow, mask)
    }

    /**
     * A blurred copy of the contact shadow, by scaling it down and back up with filtering (cheap and
     * works on every Android version). Right under the pumpkin the baked shadow is nearly black; blurred,
     * that core spreads into a soft shadow.
     */
    private fun softShadow(shadow: Bitmap): Bitmap {
        val small = Bitmap.createScaledBitmap(shadow, (shadow.width / SOFT_SHADOW_DIV).coerceAtLeast(1), (shadow.height / SOFT_SHADOW_DIV).coerceAtLeast(1), true)
        val tiny = Bitmap.createScaledBitmap(small, (small.width / 2).coerceAtLeast(1), (small.height / 2).coerceAtLeast(1), true)
        val back = Bitmap.createScaledBitmap(tiny, shadow.width, shadow.height, true)
        small.recycle()
        tiny.recycle()
        return back
    }

    private const val SOFT_SHADOW_DIV = 12

    /** White-on-black masks become one alpha mask the size of the frame. */
    private fun digitMask(context: Context, layout: StageLayout, digits: List<Pair<String, Char>>): Bitmap {
        val out = Bitmap.createBitmap(layout.frameW, layout.frameH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val toAlpha = Paint().apply {
            colorFilter = ColorMatrixColorFilter(
                ColorMatrix(
                    floatArrayOf(
                        0f, 0f, 0f, 0f, 0f,
                        0f, 0f, 0f, 0f, 0f,
                        0f, 0f, 0f, 0f, 0f,
                        1f, 0f, 0f, 0f, 0f
                    )
                )
            )
            xfermode = PorterDuffXfermode(PorterDuff.Mode.LIGHTEN)
        }
        digits.forEach { (slot, d) ->
            val r = if (slot == SLOT_LEFT) layout.cropLeft else layout.cropRight
            val m = decode(context, "mask_${slot}_$d")
            canvas.drawBitmap(m, r.left.toFloat(), r.top.toFloat(), toAlpha)
            m.recycle()
        }
        return out
    }
}
