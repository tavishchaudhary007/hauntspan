package com.watchage.portrait

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.media.FaceDetector
import android.net.Uri
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Turns one photo into the portrait (spec portrait PR-3, PR-4.5, design D-2, D-3), all on the phone:
 * decode, check for exactly one clear face, crop square around it, then build the 5 stages with
 * the shader route. Every stage is drawn from the original; none is built from another stage.
 */
object PortraitBuilder {

    const val SIZE = 1024

    sealed class Result {
        class Ok(val original: Bitmap, val stages: List<Bitmap>) : Result()
        class Retake(val message: String) : Result()
    }

    /** The eyes in the square original, in pixels. */
    data class Eyes(val left: PointF, val right: PointF) {
        val distance: Float get() = right.x - left.x
    }

    const val RETAKE = "Retake: one face, looking straight at the camera."

    fun build(resolver: ContentResolver, uri: Uri): Result {
        val photo = runCatching { decode(resolver, uri) }.getOrNull()
            ?: return Result.Retake("That photo could not be opened. Try another one.")
        val square = cropAroundFace(photo) ?: return Result.Retake(RETAKE)
        if (square !== photo) photo.recycle()
        val eyes = findEyes(square) ?: return Result.Retake(RETAKE)
        val stages = (0 until PortraitStage.COUNT).map { stage(square, eyes, it) }
        return Result.Ok(square, stages)
    }

    /** Decodes with the photo's rotation applied, scaled so the long side is at most 2048 px. */
    private fun decode(resolver: ContentResolver, uri: Uri): Bitmap {
        val source = ImageDecoder.createSource(resolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = false
            val long = max(info.size.width, info.size.height)
            if (long > DECODE_MAX) {
                val s = DECODE_MAX.toFloat() / long
                decoder.setTargetSize((info.size.width * s).roundToInt(), (info.size.height * s).roundToInt())
            }
        }
    }

    /** One face found by Android's on-device detector, in the given bitmap's pixels. */
    private class Face(val mid: PointF, val eyeDistance: Float)

    /**
     * Exactly one clear face, eyes at least 12% of the image width apart (design D-2).
     * Returns null when there are none, several, or the face is too small or unclear.
     */
    private fun detectOne(bitmap: Bitmap): Face? {
        val scale = min(1f, DETECT_MAX.toFloat() / max(bitmap.width, bitmap.height))
        var w = (bitmap.width * scale).roundToInt()
        if (w % 2 == 1) w -= 1
        val h = (bitmap.height * scale).roundToInt()
        val small = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
        Canvas(small).drawBitmap(bitmap, null, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        val faces = arrayOfNulls<FaceDetector.Face>(MAX_FACES)
        val found = FaceDetector(w, h, MAX_FACES).findFaces(small, faces)
        small.recycle()
        val clear = faces.take(found).filterNotNull().filter { it.confidence() >= MIN_CONFIDENCE }
        if (clear.size != 1 || found != 1) return null
        val face = clear[0]
        if (face.eyesDistance() < MIN_EYE_SHARE * w) return null
        val mid = PointF()
        face.getMidPoint(mid)
        return Face(PointF(mid.x / scale, mid.y / scale), face.eyesDistance() / scale)
    }

    /** Square crop centred on the face, then scaled to [SIZE] px (PR-3.4). */
    private fun cropAroundFace(photo: Bitmap): Bitmap? {
        val face = detectOne(photo) ?: return null
        val side = min(face.eyeDistance * CROP_SIDE, min(photo.width, photo.height).toFloat())
        val cx = face.mid.x
        val cy = face.mid.y + face.eyeDistance * CROP_DOWN
        val left = (cx - side / 2f).coerceIn(0f, photo.width - side)
        val top = (cy - side / 2f).coerceIn(0f, photo.height - side)
        val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(
            photo,
            Rect(left.roundToInt(), top.roundToInt(), (left + side).roundToInt(), (top + side).roundToInt()),
            Rect(0, 0, SIZE, SIZE),
            Paint(Paint.FILTER_BITMAP_FLAG)
        )
        return out
    }

    private fun findEyes(square: Bitmap): Eyes? {
        val face = detectOne(square) ?: return null
        val half = face.eyeDistance / 2f
        return Eyes(PointF(face.mid.x - half, face.mid.y), PointF(face.mid.x + half, face.mid.y))
    }

    // ---------------- Shader route (design D-3) ----------------

    /** Stage [stage] (0..4) drawn from the original. */
    fun stage(original: Bitmap, eyes: Eyes, stage: Int): Bitmap {
        val s = stage / PortraitStage.MAX.toFloat()
        val w = original.width
        val h = original.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.BLACK)
        c.drawBitmap(original, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(colour(stage, s)) })

        val ed = eyes.distance
        // Eyes: darker sockets as the stage rises.
        if (stage > 0) {
            val depth = 0.1f + 0.65f * s
            for (eye in listOf(eyes.left, eyes.right)) {
                radialDark(c, eye.x, eye.y + ed * 0.04f, ed * (0.38f + 0.14f * s), depth)
            }
        }
        // Hollow cheeks from stage 3.
        if (stage >= 3) {
            val depth = if (stage == 3) 0.28f else 0.42f
            radialDark(c, eyes.left.x - ed * 0.1f, eyes.left.y + ed * 0.85f, ed * 0.45f, depth)
            radialDark(c, eyes.right.x + ed * 0.1f, eyes.right.y + ed * 0.85f, ed * 0.45f, depth)
        }
        // Blotchy patches at stage 4.
        if (stage == 4) {
            val rng = Random(SEED + 99)
            repeat(14) {
                val x = w * (0.2f + rng.nextFloat() * 0.6f)
                val y = h * (0.15f + rng.nextFloat() * 0.75f)
                radialDark(c, x, y, w * (0.03f + rng.nextFloat() * 0.06f), 0.22f + rng.nextFloat() * 0.2f)
            }
        }
        // Warm candle glow at stage 0.
        if (stage == 0) {
            val glow = Paint().apply {
                shader = RadialGradient(w * 0.3f, h * 0.25f, w * 0.8f, Color.argb(60, 255, 190, 120), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            }
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), glow)
        }
        vignette(c, w, h, 0.45f + 0.35f * s)
        paintCracks(c, w, h, stage)
        return out
    }

    private fun colour(stage: Int, s: Float): ColorMatrix {
        val m = ColorMatrix()
        if (stage == 0) {
            m.setSaturation(1.1f)
            m.postConcat(scale(1.06f, 1.0f, 0.92f, 1.03f))
            return m
        }
        m.setSaturation(1f - 0.85f * s)
        val bright = 1f - 0.25f * s
        val tint = if (stage >= 3) scale(0.94f, 1.0f, 0.93f, bright) else scale(0.97f, 0.99f, 1.02f, bright)
        m.postConcat(tint)
        // A little less contrast: pull toward mid grey.
        val k = 1f - 0.12f * s
        val off = 128f * (1f - k) * bright
        m.postConcat(ColorMatrix(floatArrayOf(k, 0f, 0f, 0f, off, 0f, k, 0f, 0f, off, 0f, 0f, k, 0f, off, 0f, 0f, 0f, 1f, 0f)))
        return m
    }

    private fun scale(r: Float, g: Float, b: Float, all: Float) = ColorMatrix().apply { setScale(r * all, g * all, b * all, 1f) }

    private fun radialDark(c: Canvas, x: Float, y: Float, r: Float, depth: Float) {
        val a = (depth.coerceIn(0f, 1f) * 255).roundToInt()
        val p = Paint().apply {
            shader = RadialGradient(x, y, r, intArrayOf(Color.argb(a, 0, 0, 0), Color.argb(a / 2, 0, 0, 0), Color.TRANSPARENT), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        }
        c.drawCircle(x, y, r, p)
    }

    private fun vignette(c: Canvas, w: Int, h: Int, depth: Float) {
        val a = (depth * 255).roundToInt()
        val p = Paint().apply {
            shader = RadialGradient(w / 2f, h * 0.45f, w * 0.75f, intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(a, 0, 0, 0)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
    }

    /** Paint cracks over the picture: fine at 2, visible at 3, heavy with flakes at 4. */
    private fun paintCracks(c: Canvas, w: Int, h: Int, stage: Int) {
        val (count, width, alpha) = when (stage) {
            2 -> Triple(8, 1.2f, 110)
            3 -> Triple(18, 2.0f, 170)
            4 -> Triple(32, 3.0f, 215)
            else -> return
        }
        val cracks = Cracks.generate(SEED, count, step = 0.04f, area = floatArrayOf(0.05f, 0.05f, 0.95f, 0.95f))
        val dark = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.argb(alpha, 12, 9, 6); strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        val light = Paint(dark).apply { color = Color.argb(alpha / 3, 230, 215, 190) }
        val path = Path()
        for (crack in cracks) {
            path.reset()
            val p = crack.points
            path.moveTo(p[0] * w, p[1] * h)
            var i = 2
            while (i < p.size) { path.lineTo(p[i] * w, p[i + 1] * h); i += 2 }
            light.strokeWidth = width * crack.width * 0.8f
            c.save(); c.translate(1.2f, 1.2f); c.drawPath(path, light); c.restore()
            dark.strokeWidth = width * crack.width
            c.drawPath(path, dark)
        }
        if (stage == 4) flakes(c, w, h)
    }

    /** Flaking paint: small irregular chips with a pale edge and a dark middle. */
    private fun flakes(c: Canvas, w: Int, h: Int) {
        val rng = Random(SEED + 7)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 20, 18, 15) }
        val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f; color = Color.argb(120, 215, 200, 170) }
        val path = Path()
        repeat(22) {
            val cx = w * (0.08f + rng.nextFloat() * 0.84f)
            val cy = h * (0.08f + rng.nextFloat() * 0.84f)
            val r = w * (0.006f + rng.nextFloat() * 0.016f)
            path.reset()
            val n = 6
            for (k in 0 until n) {
                val a = (k / n.toFloat()) * 2f * Math.PI.toFloat()
                val rr = r * (0.6f + rng.nextFloat() * 0.6f)
                val x = cx + kotlin.math.cos(a) * rr
                val y = cy + kotlin.math.sin(a) * rr
                if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            c.drawPath(path, fill)
            c.drawPath(path, edge)
        }
    }

    private const val DECODE_MAX = 2048
    private const val DETECT_MAX = 640
    private const val MAX_FACES = 3
    private const val MIN_CONFIDENCE = 0.4f
    private const val MIN_EYE_SHARE = 0.12f
    private const val CROP_SIDE = 4.2f
    private const val CROP_DOWN = 0.4f
    private const val SEED = 1795L
}
