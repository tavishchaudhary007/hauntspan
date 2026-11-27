package com.watchage.portrait

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.tasks.await
import java.nio.ByteOrder

/**
 * The person cutout (spec portrait PR-13, design D-10). ML Kit Selfie Segmentation runs on the
 * phone with its bundled model; the photo never leaves the phone. The mask gets a soft, feathered
 * edge so hair keeps its wisps, and the same mask cuts out every stage.
 */
object PortraitCutout {

    /** Person mask for [original] as an alpha bitmap, or null when no person is found. */
    suspend fun makeMask(original: Bitmap): Bitmap? {
        val options = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .build()
        val segmenter = Segmentation.getClient(options)
        try {
            val mask = segmenter.process(InputImage.fromBitmap(original, 0)).await()
            val w = mask.width
            val h = mask.height
            val buf = mask.buffer.order(ByteOrder.nativeOrder())
            buf.rewind()
            val conf = FloatArray(w * h) { buf.float }
            if (MaskMath.personShare(conf) < MIN_PERSON_SHARE) return null
            val alpha = MaskMath.feather(conf, w, h)
            val px = IntArray(w * h) { ((alpha[it] * 255f + 0.5f).toInt().coerceIn(0, 255)) shl 24 }
            val out = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
            return if (w == original.width && h == original.height) out
            else Bitmap.createScaledBitmap(out, original.width, original.height, true).also { out.recycle() }
        } finally {
            segmenter.close()
        }
    }

    /** [image] cut out by [mask] (same size): a new bitmap, transparent where the mask is. */
    fun apply(image: Bitmap, mask: Bitmap): Bitmap {
        val out = image.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out)
        val p = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
        if (mask.width == out.width && mask.height == out.height) c.drawBitmap(mask, 0f, 0f, p)
        else c.drawBitmap(mask, null, android.graphics.Rect(0, 0, out.width, out.height), p)
        return out
    }

    /** Less than this share of the picture is "person": treat it as no person found (PR-13.5). */
    private const val MIN_PERSON_SHARE = 0.04f
}

/** Pure mask maths, unit tested. */
object MaskMath {

    const val LOW = 0.35f
    const val HIGH = 0.75f
    /** Box blur radius in px at 1024 px; three passes give a soft ~6 px feather. */
    const val BLUR_RADIUS = 3

    fun personShare(conf: FloatArray): Float = conf.count { it >= 0.5f }.toFloat() / conf.size.coerceAtLeast(1)

    /** smoothstep(LOW, HIGH) on the confidence, then three box-blur passes. */
    fun feather(conf: FloatArray, w: Int, h: Int, radius: Int = scaledRadius(w)): FloatArray {
        val a = FloatArray(conf.size) { smooth(conf[it]) }
        val tmp = FloatArray(a.size)
        repeat(3) {
            boxH(a, tmp, w, h, radius)
            boxV(tmp, a, w, h, radius)
        }
        return a
    }

    fun smooth(x: Float): Float {
        val t = ((x - LOW) / (HIGH - LOW)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun scaledRadius(w: Int) = (BLUR_RADIUS * w / 1024f).toInt().coerceAtLeast(1)

    private fun boxH(src: FloatArray, dst: FloatArray, w: Int, h: Int, r: Int) {
        val n = 2 * r + 1
        for (y in 0 until h) {
            val row = y * w
            var sum = 0f
            for (k in -r..r) sum += src[row + k.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                dst[row + x] = sum / n
                sum += src[row + (x + r + 1).coerceAtMost(w - 1)] - src[row + (x - r).coerceAtLeast(0)]
            }
        }
    }

    private fun boxV(src: FloatArray, dst: FloatArray, w: Int, h: Int, r: Int) {
        val n = 2 * r + 1
        for (x in 0 until w) {
            var sum = 0f
            for (k in -r..r) sum += src[k.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) {
                dst[y * w + x] = sum / n
                sum += src[(y + r + 1).coerceAtMost(h - 1) * w + x] - src[(y - r).coerceAtLeast(0) * w + x]
            }
        }
    }
}
