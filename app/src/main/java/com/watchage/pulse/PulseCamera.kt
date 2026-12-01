package com.watchage.pulse

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.os.Handler
import android.os.Looper
import android.util.Range
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.watchage.pulse.PulseConstants as C
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.sqrt

/**
 * The camera side of Heart in a Jar (spec HJ-3.1, HJ-3.2): back camera, ImageAnalysis at about
 * 30 fps and the smallest size, keep-only-latest, torch on, auto exposure and white balance locked
 * after 1 s where supported. No preview, nothing saved: each frame is reduced to three numbers in
 * memory and closed. Frames reach [onFrame] on the main thread with their own timestamps.
 */
class PulseCamera(
    private val context: Context,
    private val owner: LifecycleOwner,
    private val onFrame: (FrameStats, Long) -> Unit,
    private val onProblem: (PulseProblem) -> Unit
) : Torch {
    private val main = Handler(Looper.getMainLooper())
    private var executor: ExecutorService? = null
    private var provider: ProcessCameraProvider? = null
    private var analysis: ImageAnalysis? = null
    private var camera: Camera? = null
    private var wantTorch = false
    private var lockAt = 0L
    private var locked = false

    /** Binds the camera; the torch follows [on]/[off]. Calls [onProblem] with NO_FLASH or CAMERA_ERROR. */
    fun bind() {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            runCatching {
                val p = future.get(); provider = p
                val exec = Executors.newSingleThreadExecutor(); executor = exec
                val a = ImageAnalysis.Builder()
                    .setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setResolutionStrategy(ResolutionStrategy(Size(176, 144), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                            .build()
                    )
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                a.setAnalyzer(exec) { img -> analyse(img) }
                analysis = a
                p.unbindAll()
                val cam = p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, a)
                camera = cam
                if (!cam.cameraInfo.hasFlashUnit()) { onProblem(PulseProblem.NO_FLASH); return@addListener }
                setFps(cam)
                if (wantTorch) cam.cameraControl.enableTorch(true)
            }.onFailure { onProblem(PulseProblem.CAMERA_ERROR) }
        }, ContextCompat.getMainExecutor(context))
    }

    override fun on() {
        wantTorch = true; locked = false; lockAt = android.os.SystemClock.elapsedRealtime() + C.AE_LOCK_AFTER_MS
        camera?.cameraControl?.enableTorch(true)
        camera?.let { unlock(it) }
    }

    override fun off() {
        wantTorch = false
        runCatching { camera?.cameraControl?.enableTorch(false) }
    }

    /** Torch off and the camera released (leaving the screen). */
    fun release() {
        off()
        runCatching { analysis?.clearAnalyzer(); analysis?.let { provider?.unbind(it) } }
        executor?.shutdown(); executor = null
        camera = null; analysis = null
    }

    private fun analyse(img: ImageProxy) {
        try {
            val stats = stats(img)
            val tMs = img.imageInfo.timestamp / 1_000_000L
            if (!locked && wantTorch && android.os.SystemClock.elapsedRealtime() >= lockAt) {
                locked = true
                main.post { camera?.let { lock(it) } }
            }
            main.post { onFrame(stats, tMs) }
        } finally {
            img.close()
        }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun setFps(cam: Camera) = runCatching {
        Camera2CameraControl.from(cam.cameraControl).addCaptureRequestOptions(
            CaptureRequestOptions.Builder()
                .setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(C.TARGET_FPS, C.TARGET_FPS))
                .build()
        )
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun lock(cam: Camera) = runCatching {
        val info = Camera2CameraInfo.from(cam.cameraInfo)
        val b = CaptureRequestOptions.Builder()
        if (info.getCameraCharacteristic(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) == true) b.setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, true)
        if (info.getCameraCharacteristic(CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE) == true) b.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, true)
        Camera2CameraControl.from(cam.cameraControl).addCaptureRequestOptions(b.build())
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun unlock(cam: Camera) = runCatching {
        Camera2CameraControl.from(cam.cameraControl).addCaptureRequestOptions(
            CaptureRequestOptions.Builder()
                .setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, false)
                .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, false)
                .build()
        )
    }

    companion object {
        /**
         * Mean red, mean luma and the red spread of the centre region, from the YUV planes
         * (R = Y + 1.402 (V - 128)), every 4th pixel. No allocation.
         */
        fun stats(img: ImageProxy): FrameStats {
            val w = img.width; val h = img.height
            val yP = img.planes[0]; val vP = img.planes[2]
            val yb = yP.buffer; val vb = vP.buffer
            val yRow = yP.rowStride; val yPix = yP.pixelStride
            val vRow = vP.rowStride; val vPix = vP.pixelStride
            val margin = (1f - C.CENTRE_SHARE) / 2f
            val x0 = (w * margin).toInt(); val x1 = (w * (1f - margin)).toInt()
            val y0 = (h * margin).toInt(); val y1 = (h * (1f - margin)).toInt()
            var n = 0; var sy = 0.0; var sr = 0.0; var sr2 = 0.0
            var y = y0
            while (y < y1) {
                var x = x0
                while (x < x1) {
                    val yv = (yb.get(y * yRow + x * yPix).toInt() and 255).toDouble()
                    val vv = (vb.get((y / 2) * vRow + (x / 2) * vPix).toInt() and 255) - 128.0
                    val r = (yv + 1.402 * vv).coerceIn(0.0, 255.0)
                    sy += yv; sr += r; sr2 += r * r; n++
                    x += 4
                }
                y += 4
            }
            if (n == 0) return FrameStats(0.0, 0.0, 0.0)
            val mr = sr / n
            return FrameStats(mr, sy / n, sqrt((sr2 / n - mr * mr).coerceAtLeast(0.0)))
        }
    }
}
