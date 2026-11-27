package com.watchage.ui.portrait

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.watchage.portrait.CritterSim
import com.watchage.portrait.Cracks
import com.watchage.portrait.PortraitStage
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * The live decay layer over the portrait (spec portrait PR-6, design D-5): dust, mould, frame
 * cracks, drips, cobwebs, flies and spiders, all drawn here with Canvas. [stage] may be
 * fractional while the portrait animates, so critters arrive and leave smoothly.
 *
 * Runs only while the screen is visible (lifecycle RESUMED). [frozen] (animations off): the scene
 * is settled once and drawn still.
 */
@Composable
fun PortraitOverlay(stage: Float, noSpiders: Boolean, frozen: Boolean, modifier: Modifier = Modifier) {
    val sim = remember { CritterSim() }
    val art = remember { OverlayArt() }
    var tick by remember { mutableLongStateOf(0L) }
    val f by rememberUpdatedState(stage)
    val ns by rememberUpdatedState(noSpiders)
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    if (frozen) {
        // Settle the critters for this stage, then keep them still.
        LaunchedEffect(stage, noSpiders) {
            repeat(SETTLE_STEPS) { sim.step(1f / 60f, stage, noSpiders) }
            tick++
        }
    } else {
        LaunchedEffect(lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                var last = withFrameNanos { it }
                while (true) {
                    withFrameNanos { now ->
                        sim.step((now - last) / 1_000_000_000f, f, ns)
                        last = now
                        tick++
                    }
                }
            }
        }
    }

    Canvas(modifier) {
        @Suppress("UNUSED_EXPRESSION") tick   // redraw on every sim step
        val s = stage.coerceIn(0f, PortraitStage.MAX.toFloat())
        val w = size.minDimension
        art.drawDust(this, PortraitStage.dust(s), w)
        art.drawMould(this, PortraitStage.mould(s), w)
        art.drawFrameCracks(this, PortraitStage.frameCracks(s), w)
        art.drawDrips(this, PortraitStage.drips(s), w)
        art.drawWebs(this, PortraitStage.web(s, noSpiders), PortraitStage.extraWebs(s, noSpiders), w)
        drawSpiders(sim, w)
        drawFlies(sim, w)
    }
}

private const val SETTLE_STEPS = 150
private val SIDES = floatArrayOf(-1f, 1f)

private val FlyBody = Color(0xFF0B0A09)
private val FlyWing = Color(0xFFCBD2D8)
private val SpiderBody = Color(0xFF0E0C0B)
private val ThreadColor = Color(0x99D8D8D8)

private fun DrawScope.drawFlies(sim: CritterSim, w: Float) {
    val r = w * 0.011f
    for (i in 0 until CritterSim.MAX_FLIES) {
        if (sim.flyState[i] == CritterSim.HIDDEN) continue
        val x = sim.flyX[i] * w
        val y = sim.flyY[i] * w
        val angleDeg = sim.flyHeading[i] * (180f / PI.toFloat())
        val landed = sim.flyState[i] == CritterSim.LANDED
        rotate(angleDeg, Offset(x, y)) {
            if (!landed) {
                val shimmer = 0.25f + 0.2f * sin(sim.flyWing[i])
                val wing = Size(r * 1.5f, r * 0.9f)
                drawOval(FlyWing.copy(alpha = shimmer), Offset(x - r * 0.9f, y - r * 1.35f), wing)
                drawOval(FlyWing.copy(alpha = shimmer), Offset(x - r * 0.9f, y + r * 0.45f), wing)
            } else {
                val wing = Size(r * 1.6f, r * 0.55f)
                drawOval(FlyWing.copy(alpha = 0.3f), Offset(x - r * 1.5f, y - r * 0.6f), wing)
                drawOval(FlyWing.copy(alpha = 0.3f), Offset(x - r * 1.5f, y + r * 0.05f), wing)
            }
            drawOval(FlyBody, Offset(x - r, y - r * 0.55f), Size(r * 2f, r * 1.1f))
            drawCircle(FlyBody, r * 0.45f, Offset(x + r * 1.05f, y))
        }
    }
}

private fun DrawScope.drawSpiders(sim: CritterSim, w: Float) {
    for (i in 0 until CritterSim.MAX_SPIDERS) {
        val a = sim.spiderAlpha[i]
        if (a <= 0f) continue
        val x = sim.spiderX[i] * w
        val y = sim.spiderY[i] * w
        if (i == 1 && sim.dropping) {
            drawLine(ThreadColor.copy(alpha = ThreadColor.alpha * a), Offset(sim.threadX * w, CritterSim.EDGE_INSET * w * 0.3f), Offset(x, y), strokeWidth = 1f)
        }
        val r = w * 0.016f
        val deg = sim.spiderAngle[i] * (180f / PI.toFloat())
        val phase = sim.spiderLegPhase[i]
        rotate(deg, Offset(x, y)) {
            val legColor = SpiderBody.copy(alpha = a)
            for (k in 0 until 4) {
                // Four legs a side, fanned from front to back; they swing while walking.
                val swing = 0.16f * sin(phase + k * 1.7f)
                for (side in SIDES) {
                    val ang = side * (0.55f + k * 0.62f + swing)
                    val kneeX = x + cos(ang) * r * 1.6f
                    val kneeY = y + sin(ang) * r * 1.6f
                    val bend = ang + side * 0.55f
                    val footX = kneeX + cos(bend) * r * 1.4f
                    val footY = kneeY + sin(bend) * r * 1.4f
                    drawLine(legColor, Offset(x, y), Offset(kneeX, kneeY), strokeWidth = r * 0.22f, cap = StrokeCap.Round)
                    drawLine(legColor, Offset(kneeX, kneeY), Offset(footX, footY), strokeWidth = r * 0.16f, cap = StrokeCap.Round)
                }
            }
            drawOval(legColor, Offset(x - r * 1.25f, y - r * 0.8f), Size(r * 1.6f, r * 1.6f))
            drawCircle(legColor, r * 0.55f, Offset(x + r * 0.75f, y))
        }
    }
}

/**
 * The still parts of the decay (seeded once): dust specks, mould spots and cracks on the frame,
 * drips from the top, and the corner cobweb shapes.
 */
private class OverlayArt {
    private val rng = Random(31)
    private val dust = FloatArray(60 * 3).also { a ->
        for (i in 0 until 60) { a[i * 3] = rng.nextFloat(); a[i * 3 + 1] = rng.nextFloat(); a[i * 3 + 2] = rng.nextFloat() }
    }
    /** Mould spots on the frame band: x, y, radius, threshold (spots appear as mould rises). */
    private val mould = FloatArray(40 * 4).also { a ->
        for (i in 0 until 40) {
            val side = rng.nextInt(4)
            val t = rng.nextFloat()
            val d = rng.nextFloat() * BAND
            val (x, y) = when (side) { 0 -> t to d; 1 -> 1f - d to t; 2 -> t to 1f - d; else -> d to t }
            a[i * 4] = x; a[i * 4 + 1] = y; a[i * 4 + 2] = 0.004f + rng.nextFloat() * 0.012f; a[i * 4 + 3] = rng.nextFloat()
        }
    }
    private val frameCracks: List<Cracks.Crack> = listOf(
        Cracks.generate(41, 4, 0.03f, floatArrayOf(0f, 0f, 1f, BAND)),
        Cracks.generate(42, 4, 0.03f, floatArrayOf(1f - BAND, 0f, 1f, 1f)),
        Cracks.generate(43, 4, 0.03f, floatArrayOf(0f, 1f - BAND, 1f, 1f)),
        Cracks.generate(44, 4, 0.03f, floatArrayOf(0f, 0f, BAND, 1f))
    ).flatten()
    private val crackPath = Path()
    /** Drips: x, max length, width. */
    private val drips = FloatArray(8 * 3).also { a ->
        for (i in 0 until 8) { a[i * 3] = 0.08f + i * 0.12f + rng.nextFloat() * 0.05f; a[i * 3 + 1] = 0.04f + rng.nextFloat() * 0.1f; a[i * 3 + 2] = 0.006f + rng.nextFloat() * 0.006f }
    }
    private val webPath = Path()

    fun drawDust(d: DrawScope, amount: Float, w: Float) {
        if (amount <= 0f) return
        for (i in 0 until 60) {
            if (dust[i * 3 + 2] > amount) continue
            d.drawCircle(Color(0xFFB8B0A0).copy(alpha = 0.18f * amount), w * (0.0015f + dust[i * 3 + 2] * 0.002f), Offset(dust[i * 3] * w, dust[i * 3 + 1] * w))
        }
    }

    fun drawMould(d: DrawScope, amount: Float, w: Float) {
        if (amount <= 0f) return
        for (i in 0 until 40) {
            if (mould[i * 4 + 3] > amount) continue
            val c = Offset(mould[i * 4] * w, mould[i * 4 + 1] * w)
            val r = mould[i * 4 + 2] * w * (0.6f + 0.4f * amount)
            d.drawCircle(Color(0xFF4E5A3A).copy(alpha = 0.55f), r, c)
            d.drawCircle(Color(0xFF7D8A5A).copy(alpha = 0.35f), r * 0.55f, c)
        }
    }

    fun drawFrameCracks(d: DrawScope, amount: Float, w: Float) {
        if (amount <= 0f) return
        val shown = (frameCracks.size * amount).toInt().coerceAtLeast(1)
        val width = 0.8f + 2.2f * amount
        for (k in 0 until shown) {
            val p = frameCracks[k].points
            crackPath.reset()
            crackPath.moveTo(p[0] * w, p[1] * w)
            var i = 2
            while (i < p.size) { crackPath.lineTo(p[i] * w, p[i + 1] * w); i += 2 }
            d.drawPath(crackPath, Color(0xFF090705).copy(alpha = 0.5f + 0.4f * amount), style = Stroke(width * frameCracks[k].width, cap = StrokeCap.Round))
        }
    }

    fun drawDrips(d: DrawScope, amount: Float, w: Float) {
        if (amount <= 0f) return
        for (i in 0 until 8) {
            val x = drips[i * 3] * w
            val len = drips[i * 3 + 1] * w * amount
            val dw = drips[i * 3 + 2] * w
            val top = w * 0.01f
            d.drawLine(Color(0xFF1A0F0A).copy(alpha = 0.85f), Offset(x, top), Offset(x, top + len), strokeWidth = dw, cap = StrokeCap.Round)
            d.drawCircle(Color(0xFF1A0F0A).copy(alpha = 0.85f), dw * 0.85f, Offset(x, top + len))
        }
    }

    /** Corner webs: top-left first, then top-right, bottom-left, bottom-right (extra webs). */
    fun drawWebs(d: DrawScope, amount: Float, extra: Int, w: Float) {
        if (amount <= 0f) return
        val corners = when {
            amount < 0.6f -> 1
            amount < 0.9f -> 2
            else -> 3
        } + extra
        for (c in 0 until corners.coerceAtMost(4)) {
            val r = w * (0.08f + 0.14f * amount.coerceAtMost(1.6f)) * (if (c == 0) 1f else 0.8f)
            val (ox, oy, rot) = when (c) {
                0 -> Triple(0f, 0f, 0f)
                1 -> Triple(w, 0f, 90f)
                2 -> Triple(0f, w, 270f)
                else -> Triple(w, w, 180f)
            }
            d.translate(ox, oy) { rotate(rot, Offset.Zero) { web(this, r, amount) } }
        }
    }

    private fun web(d: DrawScope, r: Float, amount: Float) {
        val color = Color(0xFFE6E6E6).copy(alpha = (0.18f + 0.22f * amount).coerceAtMost(0.5f))
        val spokes = 6
        val stroke = 0.7f + 0.6f * amount
        for (k in 0..spokes) {
            val a = (k / spokes.toFloat()) * (PI / 2).toFloat()
            d.drawLine(color, Offset.Zero, Offset(cos(a) * r, sin(a) * r), strokeWidth = stroke)
        }
        val rings = (3 + 3 * amount).toInt()
        for (ring in 1..rings) {
            val rr = r * ring / (rings + 0.5f)
            webPath.reset()
            for (k in 0..spokes) {
                val a = (k / spokes.toFloat()) * (PI / 2).toFloat()
                val sag = if (k == 0 || k == spokes) 1f else 0.9f
                val x = cos(a) * rr * sag
                val y = sin(a) * rr * sag
                if (k == 0) webPath.moveTo(x, y) else webPath.lineTo(x, y)
            }
            d.drawPath(webPath, color, style = Stroke(stroke * 0.8f))
        }
    }

    companion object { const val BAND = 0.06f }
}
