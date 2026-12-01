package com.watchage.ui.house.stage

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.watchage.ui.theme.Premium
import com.watchage.ui.theme.PremiumType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

// -- Look --
private val LampWarm = Color(0xFFE29A52)
private val SunriseGlow = Color(0xFFC2713A)
/**
 * The baked backdrop's purple (#29182E). The stage fades to black at the top and to this purple at the
 * bottom, where the Home page below starts with the same purple and runs down to black.
 */
val StageBackdrop = Color(0xFF29182E)
private const val EDGE_FADE_TOP = 0.10f
private const val EDGE_FADE_BOTTOM = 0.16f
/** Scroll collapse (user request): the pumpkin shrinks to this share of its size and pins near the top. */
private const val COLLAPSED_SCALE = 0.42f
private const val COLLAPSED_TOP_DP = 20f
/** The pumpkin (and its shadow, glow pool and dust) is drawn smaller, about where it touches the floor. */
private const val PUMPKIN_ZOOM = 0.80f
private const val PUMPKIN_BASE = 0.92f          // the contact point, in pumpkin radii below its centre

// -- Ghosts (unchanged) --
private const val GHOST_RADIUS = 0.06f
private const val GHOST_TAP_SLOP = 2f
private const val GHOST_FROZEN_BOOST = 1.15f
private const val GHOST_ALPHA_MIN = 0.2f
private const val GHOST_ALPHA_MAX = 0.4f
private const val BOB_SPEED = 0.0016f
private const val BOB_SIZE = 0.15f

// -- Light --
private const val STATIC_BAD_LEVEL = 0.7f
private const val DUST_COUNT = 26
private const val DUST_SPEED = 0.00003f       // motes rise slowly through the carving's warm light
private const val DUST_ALPHA = 0.45f
private const val DUST_RADIUS_DP = 1.2f
private const val SUNRISE_ALPHA = 0.16f
private const val FULL = 255f

// -- Levitation (premium-ui AC-12): the pumpkin floats up from the floor and back, very slightly --
private const val LEVITATE = true
private const val BOB_DP = 8f                  // highest point above the floor
private const val BOB_PERIOD_MS = 5000f
private const val SHADOW_LIGHTEN = 0.5f        // at the top of the bob the shadow is this much lighter
private const val SHADOW_WIDEN = 0.12f         // ... and this much wider

// -- Parallax: the baked stage shifts a few pixels with tilt, the ghosts stay put, so they float in front --
private const val PARALLAX_STAGE_X = 0.008f
private const val PARALLAX_STAGE_Y = 0.005f

// -- Timing --
private const val MAX_STEP_MS = 100L
private const val NANOS_PER_MS = 1_000_000L
private const val CAPTION_MS = 3_500L

private const val SEED_LEFT = 11L
private const val SEED_GHOST = 101L
private const val SEED_STEP = 37L

/**
 * True when the user turned system animations off ("remove animations"). Battery saver (some phones set the
 * animation scale to 0 there) does not count: all effects stay on while it is on.
 */
private fun isReduceMotion(context: Context): Boolean =
    !isPowerSave(context) && runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)

private fun isPowerSave(context: Context): Boolean =
    (context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager)?.isPowerSaveMode == true

/**
 * Where the 1440x1500 baked frame sits in the stage: scaled to cover it, centred, so the purple
 * backdrop fills the whole stage (a little of the frame's edge is cut off on wide or tall stages).
 */
internal class Fit(val scale: Float, val left: Float, val top: Float) {
    fun x(px: Float) = left + px * scale
    fun y(px: Float) = top + px * scale
}

private fun fitFor(stage: Size, layout: StageLayout): Fit {
    val s = maxOf(stage.width / layout.frameW, stage.height / layout.frameH)
    return Fit(s, (stage.width - layout.frameW * s) / 2f, (stage.height - layout.frameH * s) / 2f)
}

/**
 * How high the pumpkin floats, 0 (resting on the floor) to 1 (BOB_DP up): an eased sine with a slower
 * second wave mixed in, so the rise and fall never repeat exactly. 0 when animations are off.
 */
private fun liftAt(timeMs: Long, moving: Boolean): Float {
    if (!LEVITATE || !moving) return 0f
    val t = timeMs / BOB_PERIOD_MS * 2f * Math.PI.toFloat()
    val wave = sin(t) * 0.8f + sin(t * 0.37f + 1.3f) * 0.2f      // -1..1
    return (wave * 0.5f + 0.5f).coerceIn(0f, 1f)
}

/**
 * The top half of Home: a carved jack-o'-lantern ray-traced in Blender (Cycles), blended at runtime.
 * The studio-lit floor and pumpkin are drawn as they are; the light from inside the pumpkin (in the
 * carving, on its skin and the glow pool on the floor) is added on top times the inner-glow flicker,
 * which only flickers after a bad night. Live dust rises in the warm light. Ghosts are drawn on top,
 * exactly as before, and stay in front of the digits.
 *
 * Animation runs only while the screen is visible. With system animations off: steady glow, still
 * ghosts and dust, no parallax, no bob.
 */
@Composable
fun HauntedStage(
    signals: StageSignals,
    ageText: String?,
    isDemo: Boolean,
    modifier: Modifier = Modifier,
    /** 0 = no cobwebs on the age numbers; up to 1 = many rooms stale. */
    webLevel: Float = 0f,
    /** 0 = full-size pumpkin on the floor; 1 = small pumpkin pinned at the top. Read at draw time, so scrolling never recomposes. */
    collapse: () -> Float = { 0f },
    /** Where the screen top is, in stage pixels (how far the stage has scrolled up); the small pumpkin pins below it. */
    pinTop: () -> Float = { 0f },
    underPlinth: @Composable ColumnScope.() -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    // The bad-night flicker drives the inner glow only (the old left-lamp logic, one light).
    val lamps = remember(signals.badSleep) { listOf(LampFlicker(SEED_LEFT, signals.badSleep)) }
    val ghostCount = signals.ghostReasons.size
    val ghosts = remember(ghostCount) { List(ghostCount) { GhostMotion(SEED_GHOST + it * SEED_STEP) } }
    val ghostAlpha = remember(ghostCount) {
        List(ghostCount) {
            GHOST_ALPHA_MIN + Random(SEED_GHOST + it).nextFloat() * (GHOST_ALPHA_MAX - GHOST_ALPHA_MIN)
        }
    }
    val levels = remember(lamps) { FloatArray(lamps.size) { LampFlicker.STEADY } }
    val parallax = remember { Parallax() }

    var frame by remember { mutableLongStateOf(0L) }
    var moving by remember { mutableStateOf(false) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var caption by remember { mutableStateOf("") }
    var captionId by remember { mutableIntStateOf(0) }

    // Baked light images for this age, built off the main thread.
    val baked by produceState<BakedImages?>(null, ageText) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                val layout = StageCompositor.loadLayout(context)
                val f = StageCompositor.build(context, layout, ageText)
                BakedImages(
                    layout, f.floor.asImageBitmap(), f.shadow.asImageBitmap(), f.shadowSoft.asImageBitmap(), f.floorGlow.asImageBitmap(),
                    f.pumpkin.asImageBitmap(), f.pumpkinGlow.asImageBitmap(), f.digitMask?.asImageBitmap()
                )
            }.getOrNull()
        }
    }

    LaunchedEffect(lifecycle, lamps, ghosts) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (isReduceMotion(context)) {
                levels.fill(if (signals.badSleep) STATIC_BAD_LEVEL else LampFlicker.STEADY)
                parallax.reset()
                moving = false
                frame += 1
                return@repeatOnLifecycle
            }
            val sensors = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            val accel = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            if (sensors != null && accel != null) {
                launch {
                    val listener = object : SensorEventListener {
                        override fun onSensorChanged(event: SensorEvent) = parallax.onSensor(event.values[0], event.values[1])
                        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
                    }
                    sensors.registerListener(listener, accel, SensorManager.SENSOR_DELAY_UI)
                    try {
                        awaitCancellation()
                    } finally {
                        sensors.unregisterListener(listener)
                    }
                }
            }
            moving = true
            val start = withFrameNanos { it }
            var last = start
            while (true) {
                withFrameNanos { now ->
                    val step = ((now - last) / NANOS_PER_MS).coerceIn(0L, MAX_STEP_MS)
                    last = now
                    val t = (now - start) / NANOS_PER_MS
                    lamps.forEachIndexed { i, lamp -> levels[i] = lamp.levelAt(t) }
                    ghosts.forEach { it.step(step) }
                    parallax.step(step)
                    frame = now
                }
            }
        }
    }

    LaunchedEffect(captionId) {
        if (captionId > 0) {
            delay(CAPTION_MS)
            caption = ""
        }
    }

    val dust = remember { List(DUST_COUNT) { Triple(Random(it + 1).nextFloat(), Random(it + 100).nextFloat() * 2f - 1f, Random(it + 200).nextInt(2)) } }
    val describe = if (ageText == null) "Loading your equivalent age" else "Equivalent age $ageText"

    Box(
        modifier = modifier
            .background(Color.Black)
            .onSizeChanged { size = it }
            .semantics { contentDescription = describe }
            .pointerInput(ghosts, size) {
                detectTapGestures { tap ->
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    var best = -1
                    var bestDist = w * GHOST_RADIUS * GHOST_TAP_SLOP
                    ghosts.forEachIndexed { i, g ->
                        val d = hypot(tap.x - g.x * w, tap.y - g.y * h)
                        if (d <= bestDist) {
                            best = i
                            bestDist = d
                        }
                    }
                    if (best >= 0) {
                        caption = signals.ghostReasons[best]
                        captionId += 1
                    }
                }
            }
    ) {
        Canvas(Modifier.matchParentSize()) {
            frame // read: redraw on every animation frame
            val b = baked ?: return@Canvas
            drawStage(signals, levels, ghosts, ghostAlpha, frame, b, dust, parallax.x, parallax.y, webLevel, moving, collapse(), pinTop())
        }

        if (isDemo) {
            Text(
                "Demo",
                style = PremiumType.Small.copy(color = Premium.TextSecondary),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp)
                    .background(Premium.CardEdge.copy(alpha = 0.85f), RoundedCornerShape(50))
                    .padding(horizontal = 12.dp, vertical = 3.dp)
            )
        }

        if (ageText == null || baked == null) {
            CircularProgressIndicator(color = Premium.Lamp, modifier = Modifier.align(Alignment.Center))
        } else if (StageCompositor.slots(ageText) == (null to null) && ageText.toIntOrNull() != null) {
            // Ages with three digits have no baked digits: show the number as plain text on the pumpkin.
            Text(ageText, style = PremiumType.Hero, modifier = Modifier.align(Alignment.Center))
        }

        AnimatedVisibility(
            visible = caption.isNotEmpty(),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 24.dp)
        ) {
            Text(
                caption.ifEmpty { " " },
                color = Premium.TextPrimary,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            )
        }

        Column(
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            content = underPlinth
        )
    }
}

private class BakedImages(
    val layout: StageLayout,
    val floor: ImageBitmap,
    val shadow: ImageBitmap,
    val shadowSoft: ImageBitmap,
    val floorGlow: ImageBitmap,
    val pumpkin: ImageBitmap,
    val pumpkinGlow: ImageBitmap,
    val digitMask: ImageBitmap?
)

private fun lampFilter(level: Float): ColorFilter {
    val v = (level.coerceIn(0f, 1f) * FULL).roundToInt()
    return ColorFilter.lighting(Color(v, v, v), Color.Black)
}

private fun DrawScope.drawStage(
    signals: StageSignals,
    levels: FloatArray,
    ghosts: List<GhostMotion>,
    ghostAlpha: List<Float>,
    nowNanos: Long,
    baked: BakedImages,
    dust: List<Triple<Float, Float, Int>>,
    tiltX: Float,
    tiltY: Float,
    webLevel: Float,
    moving: Boolean,
    collapse: Float,
    pinTop: Float
) {
    val w = size.width
    val h = size.height
    val layout = baked.layout
    // The whole baked stage shifts a few pixels with tilt; ghosts do not.
    val base = fitFor(size, layout)
    val fit = Fit(base.scale, base.left + tiltX * w * PARALLAX_STAGE_X, base.top + tiltY * h * PARALLAX_STAGE_Y)
    val dstOffset = IntOffset(fit.left.roundToInt(), fit.top.roundToInt())
    val dstSize = IntSize((layout.frameW * fit.scale).roundToInt(), (layout.frameH * fit.scale).roundToInt())
    // The pumpkin's layers, scaled down about the point where it touches the floor.
    val contactX = layout.pumpkinCx
    val contactY = layout.pumpkinCy + layout.pumpkinRadius * PUMPKIN_BASE
    val ps = fit.scale * PUMPKIN_ZOOM
    val pfit = Fit(ps, fit.x(contactX) - contactX * ps, fit.y(contactY) - contactY * ps)
    val pOffset = IntOffset(pfit.left.roundToInt(), pfit.top.roundToInt())
    val pSize = IntSize((layout.frameW * ps).roundToInt(), (layout.frameH * ps).roundToInt())
    val timeMs = nowNanos / NANOS_PER_MS
    val glow = levels[0]
    val lift = liftAt(timeMs, moving)
    val bob = -(lift * BOB_DP * density).roundToInt()
    val pumpkinOffset = IntOffset(pOffset.x, pOffset.y + bob)
    val glowFilter = lampFilter(glow)
    // Scroll collapse: only the pumpkin (and its dust) shrinks toward the top; the floor and backdrop stay.
    val cl = collapse.coerceIn(0f, 1f)
    val rp = layout.pumpkinRadius * ps
    val pcx = pfit.x(layout.pumpkinCx)
    val pcy = pfit.y(layout.pumpkinCy) + bob
    val sNow = 1f - (1f - COLLAPSED_SCALE) * cl
    val topMargin = kotlin.math.max(COLLAPSED_TOP_DP * density, EDGE_FADE_TOP * h)
    val dyNow = (rp * COLLAPSED_SCALE + topMargin + pinTop - pcy) * cl

    // 1. Backdrop and floor, the contact shadow, then the glow pool on it.
    drawRect(Color.Black)
    drawImage(baked.floor, dstOffset = dstOffset, dstSize = dstSize)
    // The contact shadow stays on the floor; as the pumpkin rises it gets lighter, wider and softer.
    // The sharp baked shadow is only right at rest: lifted, its near-black core would open as a dark
    // line under the pumpkin, so it hands over to the blurred copy as the pumpkin goes up.
    val shadowW = (pSize.width * (1f + SHADOW_WIDEN * lift)).roundToInt()
    val shadowX = (pfit.x(contactX) - shadowW * (contactX / layout.frameW)).roundToInt()
    val shadowAt = IntOffset(shadowX, pOffset.y)
    val shadowSize = IntSize(shadowW, pSize.height)
    val strength = (1f - SHADOW_LIGHTEN * lift) * (1f - cl)
    val soft = (lift * 3f).coerceIn(0f, 1f)          // fully soft a third of the way up
    if (soft < 1f) {
        drawImage(baked.shadow, dstOffset = shadowAt, dstSize = shadowSize, alpha = strength * (1f - soft), blendMode = BlendMode.Multiply)
    }
    if (soft > 0f) {
        drawImage(baked.shadowSoft, dstOffset = shadowAt, dstSize = shadowSize, alpha = strength * soft, blendMode = BlendMode.Multiply)
    }


    // 2. Sunrise after a good workout: a faint warm glow on the floor in front of the pumpkin.
    if (signals.sunrise) {
        val cx = pfit.x(contactX)
        val cy = pfit.y(contactY)
        val rx = layout.pumpkinRadius * 1.3f * ps
        val ry = rx * 0.22f
        drawOval(
            Brush.radialGradient(listOf(SunriseGlow.copy(alpha = SUNRISE_ALPHA), Color.Transparent), Offset(cx, cy), rx),
            Offset(cx - rx, cy - ry), Size(rx * 2f, ry * 2f), blendMode = BlendMode.Plus
        )
    }

    // 3. The pumpkin (it bobs), then the light from inside it, times the glow.
    withTransform({ translate(0f, dyNow); scale(sNow, sNow, Offset(pcx, pcy)) }) {
        drawImage(baked.pumpkin, dstOffset = pumpkinOffset, dstSize = pSize)
        drawImage(baked.pumpkinGlow, dstOffset = pumpkinOffset, dstSize = pSize, colorFilter = glowFilter, blendMode = BlendMode.Plus)
    }

    // 3b. Cobwebs on the age numbers are off for now (user request). To bring them back:
    // drawStageWebs(layout, Fit(ps, pfit.left, pfit.top + bob), webLevel, 0.6f + 0.4f * glow)

    // 4. Fade to black at the top, and to the page's purple at the bottom.
    drawRect(Brush.verticalGradient(0f to Color.Black, EDGE_FADE_TOP to Color.Transparent, endY = h))
    drawRect(Brush.verticalGradient(1f - EDGE_FADE_BOTTOM to Color.Transparent, 1f to StageBackdrop, endY = h))

    // 4b. The glow pool, full size and on top of the bottom fade: its warm band along the stage's bottom
    // edge, flickering with the glow, is the border between the stage and the rooms (user request).
    drawImage(baked.floorGlow, dstOffset = dstOffset, dstSize = dstSize, colorFilter = glowFilter, blendMode = BlendMode.Plus)

    // 5. Live dust rising in front of the carving, brightness tied to the glow.
    drawDust(Offset(pcx, pcy + dyNow), rp * sNow, glow, dust, timeMs)

    // 6. Ghosts on top, exactly as before, in front of the digits. (There are no lamp beams
    // any more, so nothing fades them.)
    if (ghosts.isNotEmpty()) {
        drawIntoCanvas { canvas ->
            canvas.saveLayer(androidx.compose.ui.geometry.Rect(0f, 0f, w, h), Paint())
            ghosts.forEachIndexed { i, g ->
                val c = Offset(g.x * w, g.y * h)
                val r = w * GHOST_RADIUS
                val ghostBob = if (g.phase == GhostMotion.Phase.FROZEN) 0f else
                    sin(timeMs * BOB_SPEED + i) * r * BOB_SIZE
                val pos = Offset(c.x, c.y + ghostBob)
                var a = ghostAlpha[i]
                if (g.phase == GhostMotion.Phase.FROZEN) a *= GHOST_FROZEN_BOOST
                drawGhost(pos, r, a)
            }
            // Ghosts stay in front of the digits (user request); the digit mask is no longer cut out of them.
            canvas.restore()
        }
    }
}

/** Small warm dots rising slowly in front of the pumpkin; they fade near the top. Brightness follows the glow. */
private fun DrawScope.drawDust(
    centre: Offset,
    radius: Float,
    level: Float,
    dust: List<Triple<Float, Float, Int>>,
    timeMs: Long
) {
    if (level <= 0f) return
    val dotRadius = DUST_RADIUS_DP * density
    dust.forEach { (seed, lateral, _) ->
        val up = (seed + timeMs * DUST_SPEED * (0.6f + seed)) % 1f      // 0 at the bottom, 1 at the top
        val sway = sin(timeMs * BOB_SPEED + seed * 6f) * 6f
        val pos = Offset(centre.x + lateral * radius * 1.1f + sway, centre.y + radius * (0.9f - 1.9f * up))
        val fade = 1f - kotlin.math.abs(up * 2f - 1f)
        drawCircle(LampWarm.copy(alpha = DUST_ALPHA * level * fade), dotRadius, pos, blendMode = BlendMode.Plus)
    }
}

private fun DrawScope.drawGhost(c: Offset, r: Float, alpha: Float) {
    drawCircle(
        Brush.radialGradient(listOf(Color.White.copy(alpha = alpha * 0.55f), Color.Transparent), center = c, radius = r * 2.6f),
        radius = r * 2.6f, center = c
    )
    drawPath(ghostBody(c, r * 1.25f), Color.White.copy(alpha = alpha * 0.35f)) // soft edge
    drawPath(ghostBody(c, r), Color.White.copy(alpha = alpha))
    val eye = Color.Black.copy(alpha = 0.55f)
    val ew = r * 0.24f
    val eh = r * 0.36f
    drawOval(eye, Offset(c.x - r * 0.38f - ew / 2, c.y - r * 0.1f - eh / 2), Size(ew, eh))
    drawOval(eye, Offset(c.x + r * 0.38f - ew / 2, c.y - r * 0.1f - eh / 2), Size(ew, eh))
}

private fun ghostBody(c: Offset, r: Float): Path {
    val bottom = c.y + r * 1.5f
    val bump = 2f * r / 3f
    return Path().apply {
        moveTo(c.x - r, bottom)
        lineTo(c.x - r, c.y)
        arcTo(Rect(c.x - r, c.y - r, c.x + r, c.y + r), 180f, 180f, false)
        lineTo(c.x + r, bottom)
        for (i in 0 until 3) {
            val x0 = c.x + r - i * bump
            quadraticBezierTo(x0 - bump / 2f, bottom + r * 0.3f, x0 - bump, bottom)
        }
        close()
    }
}

