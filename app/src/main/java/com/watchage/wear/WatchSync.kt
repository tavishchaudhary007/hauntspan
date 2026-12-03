package com.watchage.wear

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.util.Log
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.watchage.ui.house.stage.StageCompositor
import com.watchage.wear.shared.WatchSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * Phone-to-watch sync step (spec .kiro/specs/wear, WR-2). Sends the summary and two round images
 * through the Wearable Data Layer. It reads the stage's baked layers through StageCompositor and
 * changes nothing in the stage. Without a paired watch, the Data Layer simply holds the item.
 */
object WatchSync {

    private const val TAG = "WatchSync"
    /** How much of the pumpkin's radius the round image shows (room for the stem). */
    private const val CROP_RADII = 1.22f
    /** Resend at least this often even when nothing changed, so the watch knows the phone is near. */
    private const val REFRESH_MS = 6L * 60 * 60 * 1000
    private var lastSent: WatchSummary? = null

    suspend fun push(context: Context, summary: WatchSummary) = withContext(Dispatchers.Default) {
        val last = lastSent
        if (summary.sameAs(last) && last != null && summary.updatedAtMs - last.updatedAtMs < REFRESH_MS) return@withContext
        runCatching {
            val layout = StageCompositor.loadLayout(context)
            val frame = StageCompositor.build(context, layout, summary.age.toString())
            val size = WatchSummary.IMAGE_SIZE_PX
            val r = layout.pumpkinRadius * CROP_RADII
            val src = RectF(layout.pumpkinCx - r, layout.pumpkinCy - r * 1.06f, layout.pumpkinCx + r, layout.pumpkinCy + r * 0.94f)

            // Pumpkin with the age at full glow, black outside the round screen.
            val pumpkin = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            Canvas(pumpkin).apply {
                drawColor(Color.BLACK)
                val dst = Rect(0, 0, size, size)
                val s = Rect(src.left.toInt(), src.top.toInt(), src.right.toInt(), src.bottom.toInt())
                val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                drawBitmap(frame.pumpkin, s, dst, paint)
                drawBitmap(frame.pumpkinGlow, s, dst, Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) })
            }
            roundOff(pumpkin)

            // Always-on: the glowing age alone (the inside light, only where the digits are), on black.
            val ambient = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            frame.digitMask?.let { mask ->
                val glow = Bitmap.createBitmap(layout.frameW, layout.frameH, Bitmap.Config.ARGB_8888)
                Canvas(glow).apply {
                    drawBitmap(frame.pumpkinGlow, 0f, 0f, null)
                    drawBitmap(mask, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
                }
                Canvas(ambient).apply {
                    drawColor(Color.BLACK)
                    val s = Rect(src.left.toInt(), src.top.toInt(), src.right.toInt(), src.bottom.toInt())
                    drawBitmap(glow, s, Rect(0, 0, size, size), Paint(Paint.FILTER_BITMAP_FLAG))
                }
                glow.recycle()
            } ?: ambient.eraseColor(Color.BLACK)

            val request = PutDataMapRequest.create(WatchSummary.PATH).apply {
                summary.toMap().forEach { (k, v) ->
                    when (v) {
                        is Int -> dataMap.putInt(k, v)
                        is Long -> dataMap.putLong(k, v)
                        is Double -> dataMap.putDouble(k, v)
                        is Boolean -> dataMap.putBoolean(k, v)
                        is String -> dataMap.putString(k, v)
                    }
                }
                dataMap.putAsset(WatchSummary.ASSET_PUMPKIN, Asset.createFromBytes(png(pumpkin)))
                dataMap.putAsset(WatchSummary.ASSET_AMBIENT, Asset.createFromBytes(png(ambient)))
            }.asPutDataRequest().setUrgent()
            Wearable.getDataClient(context).putDataItem(request).await()
            lastSent = summary
            pumpkin.recycle()
            ambient.recycle()
        }.onFailure { Log.w(TAG, "watch sync failed: ${it.javaClass.simpleName}") }
    }

    /** Black outside the round screen. */
    private fun roundOff(b: Bitmap) {
        val outside = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
        Canvas(outside).apply {
            drawColor(Color.BLACK)
            drawOval(RectF(0f, 0f, b.width.toFloat(), b.height.toFloat()), Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) })
        }
        Canvas(b).drawBitmap(outside, 0f, 0f, null)
        outside.recycle()
    }

    private fun png(b: Bitmap): ByteArray = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}
