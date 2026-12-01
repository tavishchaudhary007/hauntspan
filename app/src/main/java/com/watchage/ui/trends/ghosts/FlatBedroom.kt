package com.watchage.ui.trends.ghosts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.watchage.R
import com.watchage.core.night.NightAnalysis
import com.watchage.ghosts.Ghost
import com.watchage.ghosts.GhostConstants
import com.watchage.ghosts.GhostMotion
import com.watchage.ghosts.GhostScene
import com.watchage.requiem.DemoNight
import com.watchage.ghosts.GhostModel
import kotlin.math.sin

private const val SPRITE_W = 413
private const val SPRITE_H = 768
private val Cyan = Color(0xFF4FE3FF)
private val Red = Color(0xFFFF3B3B)

/** Where each ghost stands in the flat scene (all in pixels). Built once per size, not per frame. */
internal class FlatLayout(w: Float, h: Float, scene: GhostScene, minTouch: Float) {
    val bedTop = h * 0.64f
    val n: Int
    val cx: FloatArray; val bottom: FloatArray; val gh: FloatArray; val gw: FloatArray
    /** Hit rectangles (left, top, right, bottom), at least [minTouch] across. */
    val hit: Array<FloatArray>

    init {
        val sizes = when (scene) {
            is GhostScene.Haunted -> scene.ghosts.map { it.sizeM to it.offsetM }
            GhostScene.Friendly -> listOf(0.18f to 0f)
        }
        n = sizes.size
        cx = FloatArray(n) { w / 2f + sizes[it].second * w * 0.7f }
        gh = FloatArray(n) { sizes[it].first * h * 1.1f }
        gw = FloatArray(n) { gh[it] * SPRITE_W / SPRITE_H }
        bottom = FloatArray(n) { bedTop - 0.04f * h }
        hit = Array(n) {
            val halfW = maxOf(gw[it] / 2f, minTouch / 2f); val halfH = maxOf(gh[it] / 2f, minTouch / 2f)
            val midY = bottom[it] - gh[it] / 2f
            floatArrayOf(cx[it] - halfW, midY - halfH, cx[it] + halfW, midY + halfH)
        }
    }

    /** The ghost under a tap: the front one first (ghost 1 is drawn last, on top). */
    fun ghostAt(x: Float, y: Float): Int {
        for (i in 0 until n) { val r = hit[i]; if (x >= r[0] && x <= r[2] && y >= r[1] && y <= r[3]) return i }
        return -1
    }
}

/**
 * The 2D bedroom (spec bedroom-ghosts BG-4): a dark room, a bed, and the ghosts rising out of it. The
 * sprite and tint filters are made once; each frame only reads the clock while drawing.
 */
@Composable
fun FlatBedroom(
    scene: GhostScene,
    still: Boolean,
    selected: Int?,
    onTap: (Ghost) -> Unit,
    modifier: Modifier = Modifier
) {
    val sprite = ImageBitmap.imageResource(R.drawable.ghost_spike)
    val minTouch = with(LocalDensity.current) { 48.dp.toPx() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val layout = remember(size, scene) { if (size.width == 0) null else FlatLayout(size.width.toFloat(), size.height.toFloat(), scene, minTouch) }
    val tints = remember(scene) {
        (scene as? GhostScene.Haunted)?.ghosts?.map { g ->
            if (g.redness <= 0f) null else ColorFilter.tint(Red.copy(alpha = 0.55f * g.redness), BlendMode.SrcAtop)
        } ?: listOf(null)
    }
    val clock = remember { mutableLongStateOf(0L) }
    LaunchedEffect(still) {
        if (!still) {
            val t0 = withFrameNanos { it }
            while (true) withFrameNanos { clock.longValue = (it - t0) / 1_000_000L }
        }
    }
    Box(
        modifier
            .fillMaxWidth()
            .height(300.dp)
            .clip(RoundedCornerShape(16.dp))
            .semantics { contentDescription = "A dark bedroom with ${(scene as? GhostScene.Haunted)?.ghosts?.size ?: 0} ghosts rising from the bed. The list below has the same ghosts." }
            .onSizeChanged { size = it }
            .pointerInput(layout, scene) {
                detectTapGestures { p ->
                    val l = layout ?: return@detectTapGestures
                    val i = l.ghostAt(p.x, p.y)
                    if (i >= 0 && scene is GhostScene.Haunted) onTap(scene.ghosts[i])
                }
            }
    ) {
        Canvas(Modifier.matchParentSize()) {
            val w = this.size.width; val h = this.size.height
            drawRect(Brush.verticalGradient(listOf(Color(0xFF1B1021), Color(0xFF0A0610))))
            drawCircle(Color(0x33F3E3C8), h * 0.07f, Offset(w * 0.84f, h * 0.16f))           // moon
            drawRect(Color(0xFF140B1E), Offset(0f, h * 0.72f), Size(w, h * 0.28f))            // floor
            val bt = h * 0.64f
            drawRoundRect(Color(0xFF2A1B38), Offset(w * 0.06f, bt - h * 0.13f), Size(w * 0.88f, h * 0.18f), CornerRadius(h * 0.03f))   // headboard
            drawRoundRect(Color(0xFF3A2650), Offset(w * 0.06f, bt), Size(w * 0.88f, h * 0.2f), CornerRadius(h * 0.04f))                // mattress
            drawRoundRect(Color(0xFF55397A), Offset(w * 0.1f, bt - h * 0.025f), Size(w * 0.2f, h * 0.07f), CornerRadius(h * 0.03f))    // pillow
            drawRoundRect(Color(0xFF4B2F66), Offset(w * 0.34f, bt + h * 0.02f), Size(w * 0.6f, h * 0.18f), CornerRadius(h * 0.03f))    // blanket
            drawRect(Color(0xFF2A1B38), Offset(w * 0.08f, bt + h * 0.2f), Size(w * 0.03f, h * 0.08f))                                  // legs
            drawRect(Color(0xFF2A1B38), Offset(w * 0.89f, bt + h * 0.2f), Size(w * 0.03f, h * 0.08f))
            val l = layout ?: return@Canvas
            val t = clock.longValue
            for (k in l.n - 1 downTo 0) {
                val g = (scene as? GhostScene.Haunted)?.ghosts?.get(k)
                val rise = if (g == null) 1f else GhostMotion.rise(t, g, still)
                val bob = if (g == null) 0f else GhostMotion.bob(t, g, still) * h * 1.2f
                val drift = if (g == null) 0f else GhostMotion.drift(t, g, still) * w
                val alpha = (g?.alpha ?: GhostConstants.OPACITY) * rise * (if (selected == k) 1f else 0.92f)
                val x = l.cx[k] + drift
                val bottom = l.bottom[k] + (1f - rise) * h * 0.14f - bob
                val glow = if (g == null || g.redness < 0.5f) Cyan else Red
                drawCircle(glow.copy(alpha = 0.14f * rise), l.gh[k] * 0.5f, Offset(x, bottom - l.gh[k] * 0.5f))
                val tilt = if (g == null && !still) 8f * sin(t / 350.0).toFloat() else 0f      // the friendly ghost waves
                rotate(tilt, Offset(x, bottom)) {
                    drawImage(
                        sprite, IntOffset.Zero, IntSize(SPRITE_W, SPRITE_H),
                        IntOffset((x - l.gw[k] / 2f).toInt(), (bottom - l.gh[k]).toInt()),
                        IntSize(l.gw[k].toInt(), l.gh[k].toInt()),
                        alpha, colorFilter = tints.getOrNull(k)
                    )
                }
            }
        }
    }
}


// ---------------------------------------------------------------- Previews (BG-7.2)

private fun fake(count: Int): GhostScene {
    val base = DemoNight.spiky
    val nights: List<NightAnalysis> = (0 until count).map { i ->
        val sev = 0.15 + 0.85 * i / maxOf(1, count - 1)
        base.copy(
            night = base.night.copy(endMs = base.night.endMs - i * 86_400_000L),
            spikes = listOf(base.spikes[0].copy(severity = sev, peakBpm = 90.0 + 25 * sev))
        )
    }
    return GhostModel.scene(nights)
}

@Preview(name = "Flat scene, 0 ghosts", widthDp = 380, heightDp = 320)
@Composable
private fun PreviewZero() = FlatBedroom(fake(0), still = true, selected = null, onTap = {})

@Preview(name = "Flat scene, 3 ghosts", widthDp = 380, heightDp = 320)
@Composable
private fun PreviewThree() = FlatBedroom(fake(3), still = true, selected = null, onTap = {})

@Preview(name = "Flat scene, 7 ghosts", widthDp = 380, heightDp = 320)
@Composable
private fun PreviewSeven() = FlatBedroom(fake(7), still = true, selected = 0, onTap = {})
