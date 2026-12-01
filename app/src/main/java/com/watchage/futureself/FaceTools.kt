package com.watchage.futureself

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.ByteBufferExtractor
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import com.google.mediapipe.tasks.vision.imagesegmenter.ImageSegmenter
import com.watchage.dataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.File

private const val LANDMARKER = "aging/face_landmarker.task"
private const val HAIR = "aging/hair_segmenter.tflite"
private const val SELFIE = "aging/selfie_segmenter.tflite"

/** MediaPipe landmarks as (x, y) pixel pairs, first 468 points only. */
fun FaceLandmarkerResult.facesPx(width: Int, height: Int): List<FloatArray> =
    faceLandmarks().map { lm -> FloatArray(FaceMesh.VERTICES * 2) { i -> val p = lm[i / 2]; if (i % 2 == 0) p.x() * width else p.y() * height } }

/** Live guidance (FS-2.1): Face Landmarker in live-stream mode. Results come back on [onResult]. */
class LiveFaceGuide(context: Context, private val onResult: (List<FloatArray>, Int, Int) -> Unit) : AutoCloseable {
    @Volatile private var size = 0 to 0
    private val landmarker = FaceLandmarker.createFromOptions(
        context,
        FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath(LANDMARKER).build())
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumFaces(2)
            .setResultListener { r: FaceLandmarkerResult, _ -> onResult(r.facesPx(size.first, size.second), size.first, size.second) }
            .setErrorListener { }
            .build()
    )

    fun detect(frame: Bitmap, timestampMs: Long) {
        size = frame.width to frame.height
        landmarker.detectAsync(BitmapImageBuilder(frame).build(), timestampMs)
    }

    override fun close() = landmarker.close()
}

/** What the renderer needs from the still: the photo, its 468 landmarks and a hair mask. */
class FaceStill(val photo: Bitmap, val landmarks: FloatArray, val hairMask: Bitmap?, val personMask: Bitmap? = null)

/** Still-image analysis (FS-3.1, FS-3.3): landmarks in image mode and the hair mask. On the phone only. */
object FaceStillAnalyzer {
    fun analyze(context: Context, photo: Bitmap): FaceStill? {
        val image = BitmapImageBuilder(photo).build()
        val faces = FaceLandmarker.createFromOptions(
            context,
            FaceLandmarker.FaceLandmarkerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath(LANDMARKER).build())
                .setRunningMode(RunningMode.IMAGE)
                .setNumFaces(1)
                .build()
        ).use { it.detect(image).facesPx(photo.width, photo.height) }
        val landmarks = faces.firstOrNull() ?: return null
        val mask = runCatching { hairMask(context, photo) }.getOrNull()
        val person = runCatching { personMask(context, photo) }.getOrNull()
        return FaceStill(photo, landmarks, mask, person)
    }

    /**
     * The person (FSV2-3, on-device fallback): MediaPipe selfie segmenter (Apache 2.0) confidence mask,
     * as a white-with-alpha bitmap, so the call backdrop and pumpkin show around the person.
     */
    private fun personMask(context: Context, photo: Bitmap): Bitmap? {
        val seg = ImageSegmenter.createFromOptions(
            context,
            ImageSegmenter.ImageSegmenterOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath(SELFIE).build())
                .setRunningMode(RunningMode.IMAGE)
                .setOutputCategoryMask(false)
                .setOutputConfidenceMasks(true)
                .build()
        )
        return seg.use { s ->
            val r = s.segment(BitmapImageBuilder(photo).build())
            val m = r.confidenceMasks().orElse(null)?.firstOrNull() ?: return@use null
            val buf = ByteBufferExtractor.extract(m).asFloatBuffer()
            val w = m.width; val h = m.height
            val px = IntArray(w * h) { i -> val a = (buf.get(i).coerceIn(0f, 1f) * 255).toInt(); (a shl 24) or (a shl 16) or (a shl 8) or a }
            Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        }
    }

    /** Hair = category 1 of the hair segmenter, as an ALPHA_8 bitmap the size of the photo's mask. */
    private fun hairMask(context: Context, photo: Bitmap): Bitmap? {
        val seg = ImageSegmenter.createFromOptions(
            context,
            ImageSegmenter.ImageSegmenterOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath(HAIR).build())
                .setRunningMode(RunningMode.IMAGE)
                .setOutputCategoryMask(true)
                .setOutputConfidenceMasks(false)
                .build()
        )
        return seg.use { s ->
            val r = s.segment(BitmapImageBuilder(photo).build())
            val m = r.categoryMask().orElse(null) ?: return@use null
            val buf = ByteBufferExtractor.extract(m)
            val w = m.width; val h = m.height
            val px = IntArray(w * h) { i -> if (buf.get(i).toInt() == 1) 0xFFFFFFFF.toInt() else 0 }
            Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        }
    }
}

/**
 * The selfie in app-private, never-backed-up storage (FS-2.3) and the consent flag (FS-1.2).
 * Nothing here touches the network.
 */
object FutureSelfStore {
    private val CONSENT = booleanPreferencesKey("future_self_consent")
    private const val MAX_SIDE = 1024

    private fun dir(context: Context) = File(context.noBackupFilesDir, "future_self").apply { mkdirs() }
    fun photoFile(context: Context) = File(dir(context), "selfie.jpg")
    fun hasPhoto(context: Context) = photoFile(context).exists()

    suspend fun consented(context: Context): Boolean = context.dataStore.data.map { it[CONSENT] ?: false }.first()
    suspend fun setConsent(context: Context, on: Boolean) { context.dataStore.edit { it[CONSENT] = on } }

    fun save(context: Context, photo: Bitmap) {
        photoFile(context).outputStream().use { photo.compress(Bitmap.CompressFormat.JPEG, 92, it) }
    }

    /** The saved photo, at most 1024 px on its longest side. */
    fun load(context: Context): Bitmap? {
        val f = photoFile(context)
        if (!f.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_SIDE * 2) sample *= 2
        val raw = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val scale = MAX_SIDE.toFloat() / maxOf(raw.width, raw.height)
        return if (scale >= 1f) raw else Bitmap.createScaledBitmap(raw, (raw.width * scale).toInt(), (raw.height * scale).toInt(), true)
    }

    /** "Delete my photo": the selfie and anything made from it. */
    fun delete(context: Context): Boolean = dir(context).deleteRecursively()
}
