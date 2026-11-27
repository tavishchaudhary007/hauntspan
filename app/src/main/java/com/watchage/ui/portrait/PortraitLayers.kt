package com.watchage.ui.portrait

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.watchage.portrait.FrameArt
import com.watchage.portrait.ParlourArt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.floor
import kotlin.math.roundToInt

/** Same seed as Home's stage lamp, so the pumpkin glow flickers like it (PR-14.3). */
internal const val PUMPKIN_FLICKER_SEED = 11L

/** Mist drift, in picture widths per second (two strips at different speeds). */
internal const val MIST_SPEED_A = 0.008f
internal const val MIST_SPEED_B = 0.013f

/**
 * The portrait's cached static layers (spec portrait PR-16.2, design D-15): parlour rooms per
 * background stage, frames per person stage, the pumpkin glow and the mist strip. Baked off the
 * main thread at the drawn size; only the stages in use are kept.
 */
internal class PortraitLayers {
    private val rooms = mutableStateMapOf<Int, ImageBitmap>()
    private val frames = mutableStateMapOf<Int, ImageBitmap>()
    var glow by mutableStateOf<ImageBitmap?>(null)
        private set
    var mist by mutableStateOf<ImageBitmap?>(null)
        private set
    private var bakedSize = 0

    fun room(stage: Int): ImageBitmap? = rooms[stage]
    fun frame(stage: Int): ImageBitmap? = frames[stage]

    suspend fun prepare(size: Int, roomStages: IntArray, frameStages: IntArray, age: String) {
        if (size != bakedSize) {
            rooms.clear(); frames.clear(); glow = null; mist = null
            bakedSize = size
        }

        // The room is baked at half size and drawn scaled up: softer than the person (PR-14.5).
        val roomSize = (size * (1f - 2f * FrameArt.BAND) / 2f).roundToInt().coerceAtLeast(64)
        if (roomStages.isNotEmpty()) {
            if (glow == null) glow = withContext(Dispatchers.Default) { ParlourArt.bakeGlow(roomSize).asImageBitmap() }
            if (mist == null) mist = withContext(Dispatchers.Default) { ParlourArt.bakeMist(roomSize).asImageBitmap() }
        }
        for (s in roomStages.distinct()) {
            if (rooms[s] == null) rooms[s] = withContext(Dispatchers.Default) { ParlourArt.bakeRoom(roomSize, s).asImageBitmap() }
        }
        for (s in frameStages.distinct()) {
            // The nameplate text is drawn live (FrameArt.drawNameplateText), so frames bake without it.
            if (frames[s] == null) frames[s] = withContext(Dispatchers.Default) { FrameArt.bake(size, s, "").asImageBitmap() }
        }
        // Keep only what is in use, plus nothing else (memory).
        rooms.keys.filter { it !in roomStages }.forEach { rooms.remove(it) }
        frames.keys.filter { it !in frameStages }.forEach { frames.remove(it) }
    }
}

/**
 * One mist strip across the picture. [offset] in picture widths (wraps every 2 widths), [y] the
 * strip's centre in picture heights, [alpha] its strength.
 */
internal fun DrawScope.drawMist(mist: ImageBitmap, pic: IntOffset, picSize: IntSize, offset: Float, y: Float, alpha: Float) {
    val stripW = picSize.width * 2
    val stripH = (picSize.height * 0.3f).roundToInt()
    val shift = ((offset / 2f) - floor(offset / 2f)) * stripW
    val top = pic.y + (picSize.height * y).roundToInt() - stripH / 2
    val x0 = pic.x - shift.roundToInt()
    for (k in 0..1) {
        drawImage(
            mist,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(mist.width, mist.height),
            dstOffset = IntOffset(x0 + k * stripW, top),
            dstSize = IntSize(stripW, stripH),
            alpha = alpha
        )
    }
}
