package com.watchage.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.watchage.ui.theme.MetricState
import com.watchage.ui.theme.Premium
import com.watchage.ui.trends.monster.rememberMonsterStill
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * The haunted look for the cards, bars and charts that are already in the app (spec haunted-cards-charts,
 * trimmed to restyling only). Everything is drawn in code; the grain is built once and shared.
 */
object HauntedStyle {
    const val GRAIN_ALPHA = 0.05f
    const val GRAIN_SIZE = 96
    val Plum = Color(0xFF1B1024)
    val PlumTop = Color(0xFF2A1A36)
    val Ember = Color(0xFFFF8A3D)
    const val EMBER_ALPHA = 0.20f

    /** Liquid colour for a 0..1 position along the unhealthy-to-healthy bar. */
    fun liquidColor(position: Float): Color {
        val p = position.coerceIn(0f, 1f)
        return if (p < 0.5f) lerp(Premium.Bad, Premium.Okay, p * 2f) else lerp(Premium.Okay, Premium.Good, (p - 0.5f) * 2f)
    }

    /** A jagged hairline crack across a bar, the same for the same [seed]. Points in 0..1 of the width and height. */
    fun crackPoints(seed: Int): List<Pair<Float, Float>> {
        val r = Random(seed)
        val x0 = 0.15f + r.nextFloat() * 0.6f
        val out = ArrayList<Pair<Float, Float>>()
        var x = x0
        var up = true
        repeat(5) {
            out += x to (if (up) 0.05f else 0.95f)
            x += (r.nextFloat() - 0.4f) * 0.05f
            up = !up
        }
        return out
    }

    /** Bubble [i] of a bar: x share of the fill, phase 0..1 and rise period in ms. Deterministic per seed. */
    fun bubble(seed: Int, i: Int): Triple<Float, Float, Long> {
        val r = Random(seed * 31 + i)
        return Triple(0.1f + r.nextFloat() * 0.8f, r.nextFloat(), 3500L + r.nextInt(2500))
    }

    private val grain: Bitmap by lazy {
        val r = Random(7)
        val px = IntArray(GRAIN_SIZE * GRAIN_SIZE) { val g = r.nextInt(256); (r.nextInt(256) shl 24) or (g shl 16) or (g shl 8) or g }
        Bitmap.createBitmap(px, GRAIN_SIZE, GRAIN_SIZE, Bitmap.Config.ARGB_8888)
    }

    private val bitmapBrush: ShaderBrush by lazy { ShaderBrush(ImageShader(grain.asImageBitmap(), TileMode.Repeated, TileMode.Repeated)) }

    // AGSL stone grain on API 33+ (HC-1.2): two octaves of hash noise. One shader, built once.
    private const val GRAIN_AGSL = """
        half hash(float2 p) { return half(fract(sin(dot(p, float2(127.1, 311.7))) * 43758.5453)); }
        half4 main(float2 p) {
            half n = hash(floor(p)) * 0.65 + hash(floor(p * 0.25)) * 0.35;
            return half4(n, n, n, 1.0);
        }
    """
    private val agslBrush: ShaderBrush? by lazy {
        if (android.os.Build.VERSION.SDK_INT >= 33) runCatching { ShaderBrush(android.graphics.RuntimeShader(GRAIN_AGSL)) }.getOrNull() else null
    }

    /** AGSL on API 33+, the cached tiled bitmap below it or if the shader fails. */
    internal fun grainBrush(): ShaderBrush = agslBrush ?: bitmapBrush
}

/**
 * A card with a faint stone grain and a 1 dp inner glow in the state's colour (Alive cyan, Patched amber,
 * Failing red). Without a [state] the edge is the usual card edge.
 */
@Composable
fun HauntedCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    state: MetricState? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(20.dp)
    val edge = state?.color
    val base = modifier
        .clip(shape)
        .background(Brush.verticalGradient(listOf(Premium.CardWarm, Premium.Card)))
        .drawWithCache {
            val grain = HauntedStyle.grainBrush()
            val radius = 20.dp.toPx()
            val w = 1.dp.toPx()
            onDrawWithContent {
                drawRoundRect(grain, cornerRadius = CornerRadius(radius), alpha = HauntedStyle.GRAIN_ALPHA)
                drawContent()
                if (edge != null) {
                    // Inner glow: a crisp 1 dp line and a soft band just inside it.
                    drawRoundRect(edge.copy(alpha = 0.55f), Offset(w / 2f, w / 2f), Size(size.width - w, size.height - w), CornerRadius(radius), style = Stroke(w))
                    drawRoundRect(edge.copy(alpha = 0.14f), Offset(w * 2f, w * 2f), Size(size.width - w * 4f, size.height - w * 4f), CornerRadius(radius - w), style = Stroke(w * 3f))
                }
            }
        }
    Surface(
        modifier = if (onClick != null) base.clickable(onClick = onClick) else base,
        shape = shape,
        color = Color.Transparent,
        border = BorderStroke(1.dp, if (edge == null) Premium.CardEdge else Color.Transparent)
    ) {
        Column(Modifier.padding(16.dp), content = content)
    }
}

/**
 * The Breakdown position bar as a potion: dark plum glass with a hairline crack, liquid up to [position]
 * with a gentle wavy top and a few rising bubbles, and the target tick. Shimmer runs at about 30 fps only
 * while the screen is resumed, and not at all when animations are off or battery saver is on.
 */
@Composable
fun PotionBar(position: Float, target: Float, seed: Int, still: Boolean, description: String, modifier: Modifier = Modifier) {
    // ~30 fps, only while resumed and on screen; 0 when still (HC-2.2, HC-6.3).
    val onScreen = rememberOnScreen()
    val t = rememberHauntClock(still, onScreen)
    val crack = remember(seed) { HauntedStyle.crackPoints(seed) }
    Canvas(
        modifier
            .trackOnScreen(onScreen)
            .fillMaxWidth()
            .height(22.dp)
            .semantics { contentDescription = description }
    ) {
        val barH = 14.dp.toPx()
        val top = (size.height - barH) / 2f
        val round = CornerRadius(barH / 2f)
        val trackPath = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, top, size.width, top + barH, round)) }
        // Glass track.
        drawRoundRect(Brush.verticalGradient(listOf(HauntedStyle.PlumTop, HauntedStyle.Plum), top, top + barH), Offset(0f, top), Size(size.width, barH), round)
        clipPath(trackPath) {
            // Liquid.
            val fillW = size.width * position.coerceIn(0f, 1f)
            val color = HauntedStyle.liquidColor(position)
            val amp = 1.4.dp.toPx()
            val phase = if (still) 0f else (t % 2400L) / 2400f * (2f * PI.toFloat())
            val surface = top + barH * 0.18f
            val liquid = Path().apply {
                moveTo(0f, top + barH)
                lineTo(0f, surface)
                var x = 0f
                while (x <= fillW) { lineTo(x, surface + amp * sin(x / 18.dp.toPx() * 2f * PI.toFloat() + phase)); x += 6.dp.toPx() }
                lineTo(fillW, top + barH)
                close()
            }
            drawPath(liquid, Brush.verticalGradient(listOf(color.copy(alpha = 0.95f), color.copy(alpha = 0.65f)), top, top + barH))
            // Bubbles.
            for (i in 0 until 3) {
                val (bx, ph, period) = HauntedStyle.bubble(seed, i)
                val rise = if (still) ph else ((t.toFloat() / period) + ph) % 1f
                val y = top + barH - rise * barH * 0.8f - 2.dp.toPx()
                drawCircle(Color.White.copy(alpha = 0.35f * (1f - rise)), 1.2.dp.toPx(), Offset(fillW * bx, y))
            }
            // Hairline crack.
            val p = Path()
            crack.forEachIndexed { k, (cx, cy) ->
                val px = size.width * cx; val py = top + barH * cy
                if (k == 0) p.moveTo(px, py) else p.lineTo(px, py)
            }
            drawPath(p, Color.Black.copy(alpha = 0.55f), style = Stroke(0.8.dp.toPx()))
            // Glass highlight along the top.
            drawRect(Color.White.copy(alpha = 0.10f), Offset(0f, top), Size(size.width, barH * 0.22f))
        }
        // Target tick, as before.
        val tx = size.width * target.coerceIn(0f, 1f)
        drawLine(Premium.TextPrimary.copy(alpha = 0.7f), Offset(tx, top - 3f), Offset(tx, top + barH + 3f), strokeWidth = 2f)
    }
}
