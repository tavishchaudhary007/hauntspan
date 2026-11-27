package com.watchage.ui.components

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.RuntimeShader
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The light-ray backdrop for Trends and About (spec ray-backdrop): soft volumetric rays from one
 * source 35% down the screen, a colour wheel sweeping clockwise (one turn per 20 s), rays turning
 * slower (one per 90 s) and breathing, a horizontal lens streak, and a dark scrim.
 *
 * Put it before `verticalScroll` so it stays fixed. Android 13+: one AGSL shader. Older: baked ray
 * images rotated plus a rotating sweep-gradient colour layer. Still with animations off or battery
 * saver; the clock runs only while the page is resumed.
 */
@Composable
fun Modifier.rayBackdrop(): Modifier {
    val still = rememberRayStill()
    var tMs by remember { mutableLongStateOf(0L) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    if (!still) {
        LaunchedEffect(lifecycle) {
            // One continuous clock: elapsed ms from the first frame, never reset (RB-2.4). After a
            // pause it carries on from where it stopped.
            var carried = tMs
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val start = withInfiniteAnimationFrameMillis { it }
                val base = carried
                while (true) {
                    withInfiniteAnimationFrameMillis { now ->
                        tMs = base + (now - start)
                        carried = tMs
                    }
                }
            }
        }
    }
    val density = LocalDensity.current
    val layout = LocalLayoutDirection.current
    // Typed as Any so older Android never needs the RuntimeShader class. A shader that fails to
    // compile falls back to the bitmap path instead of crashing.
    val shaderAny: Any? = remember { if (Build.VERSION.SDK_INT >= 33) RayShader.createOrNull() else null }

    return this.drawWithCache {
        if (shaderAny != null && Build.VERSION.SDK_INT >= 33) {
            val shader = shaderAny as RuntimeShader
            val brush = RayShader.prepare(shader, size)
            val breaths = FloatArray(RayMath.RAYS)
            onDrawBehind {
                RayShader.update(shader, tMs, breaths)
                drawRect(brush)
            }
        } else {
            val fallback = RayFallback.bake(size, density, layout)
            onDrawBehind { RayFallback.draw(this, fallback, tMs) }
        }
    }
}

// ---------------------------------------------------------------- AGSL path (Android 13+)

@RequiresApi(33)
private object RayShader {

    private const val SRC = """
uniform float2 uSize;
uniform float2 uSrc;
uniform float uWheel;
uniform float uRay;
uniform float uAng[16];
uniform float uSharp[16];
uniform float uAmp[16];
uniform float uBreath[16];
uniform float uLumCap;
uniform float uScrimTop;
uniform float uScrimBottom;
uniform float uGain;
uniform float uReach;
uniform float uAmbient;
uniform float uFalloff;
uniform float uCoreGain;
uniform float uStreakGain;

const float TAU = 6.2831853;

float3 stopColor(float k) {
    if (k < 0.5) return float3(1.0, 0.702, 0.278);
    if (k < 1.5) return float3(0.878, 0.251, 0.627);
    if (k < 2.5) return float3(0.482, 0.302, 1.0);
    if (k < 3.5) return float3(0.184, 0.878, 0.878);
    return float3(1.0, 0.702, 0.278);
}

float3 palette(float u) {
    float x = u * 4.0;
    float k = floor(x);
    float f = x - k;
    f = f * f * (3.0 - 2.0 * f);
    return mix(stopColor(k), stopColor(k + 1.0), f);
}

half4 main(float2 p) {
    float2 d = p - uSrc;
    float r = length(d);
    float a = atan(d.y, d.x);

    // Soft rays: a smooth bump in angle per ray, breathing, turning with uRay.
    float rays = 0.0;
    for (int i = 0; i < 16; i++) {
        rays += uAmp[i] * uBreath[i] * exp(-(1.0 - cos(a - uAng[i] - uRay)) * uSharp[i]);
    }
    // Haze: slow smoke in angle and radius (integer multiples of the angle, so no seam).
    float haze = 0.78 + 0.12 * sin(3.0 * a - uRay + r * 0.004) + 0.10 * sin(7.0 * a + 2.0 * uRay - r * 0.007);
    float h = uSize.y;
    float fall = 1.0 / pow(1.0 + r / (uReach * h), uFalloff);
    float core = exp(-r / (0.035 * uSize.x));
    float streak = exp(-pow(d.y / (0.0035 * h), 2.0)) * exp(-abs(d.x) / (0.30 * uSize.x));

    // Colour: the wheel sweeps clockwise; gold near the source, colours further out.
    float u = fract((a - uWheel) / TAU);
    float3 wheel = palette(u);
    float3 gold = float3(1.0, 0.702, 0.278);
    float3 col = mix(gold, wheel, smoothstep(0.02 * h, 0.28 * h, r));

    float3 rgb = float3(0.027, 0.020, 0.039);                    // #07050A
    rgb += col * rays * fall * haze * uGain;
    rgb += col * uAmbient * haze;                                // faint light over the whole page
    rgb += gold * core * uCoreGain + float3(1.0, 0.86, 0.62) * streak * uStreakGain;

    // Cap the brightness so page text keeps 4.5:1 after the scrim, then apply the scrim.
    float s = 1.0 - mix(uScrimTop, uScrimBottom, clamp(p.y / h, 0.0, 1.0));
    float3 lin = pow(max(rgb, float3(0.0)), float3(2.2));
    float l = dot(lin, float3(0.2126, 0.7152, 0.0722));
    float maxL = uLumCap / pow(s, 2.2);
    if (l > maxL) rgb *= pow(maxL / l, 1.0 / 2.2);
    return half4(half3(rgb * s), 1.0);
}
"""

    fun createOrNull(): RuntimeShader? = runCatching {
        RuntimeShader(SRC).also { sh ->
            sh.setFloatUniform("uAng", RayMath.angle)
            sh.setFloatUniform("uSharp", RayMath.sharp)
            sh.setFloatUniform("uAmp", RayMath.amp)
            sh.setFloatUniform("uLumCap", RayMath.LUM_CAP)
            sh.setFloatUniform("uScrimTop", RayMath.SCRIM_TOP)
            sh.setFloatUniform("uScrimBottom", RayMath.SCRIM_BOTTOM)
            sh.setFloatUniform("uGain", RayMath.RAY_GAIN)
            sh.setFloatUniform("uReach", RayMath.RAY_REACH)
            sh.setFloatUniform("uAmbient", RayMath.AMBIENT)
            sh.setFloatUniform("uFalloff", RayMath.RAY_FALLOFF)
            sh.setFloatUniform("uCoreGain", RayMath.CORE_GAIN)
            sh.setFloatUniform("uStreakGain", RayMath.STREAK_GAIN)
        }
    }.getOrNull()

    fun prepare(shader: RuntimeShader, size: Size): Brush {
        shader.setFloatUniform("uSize", size.width, size.height)
        shader.setFloatUniform("uSrc", size.width / 2f, size.height * RayMath.SOURCE_Y)
        return ShaderBrush(shader)
    }

    fun update(shader: RuntimeShader, tMs: Long, breaths: FloatArray) {
        RayMath.breaths(tMs, breaths)
        shader.setFloatUniform("uWheel", RayMath.wheelPhase(tMs))
        shader.setFloatUniform("uRay", RayMath.rayPhase(tMs))
        shader.setFloatUniform("uBreath", breaths)
    }
}

// ---------------------------------------------------------------- Fallback (below Android 13)

private object RayFallback {

    /** [side]: the full-size square the ray images cover, centred on the source, so rotating never shows an edge. */
    class Layers(val groups: List<ImageBitmap>, val side: Float, val src: Offset, val size: Size)

    /** 4 ray groups baked at quarter size (softer, cheap), each a set of soft wedges. */
    fun bake(size: Size, density: Density, layout: LayoutDirection): Layers {
        val q = 0.25f
        val full = Offset(size.width / 2f, size.height * RayMath.SOURCE_Y)
        val dx = maxOf(full.x, size.width - full.x)
        val dy = maxOf(full.y, size.height - full.y)
        val sideFull = 2f * kotlin.math.sqrt(dx * dx + dy * dy)
        val w = (sideFull * q).roundToInt().coerceAtLeast(8)
        val h = w
        val src = Offset(w / 2f, h / 2f)
        val reach = w * 0.75f
        val groups = (0 until 4).map { g ->
            val bmp = ImageBitmap(w, h)
            CanvasDrawScope().draw(density, layout, androidx.compose.ui.graphics.Canvas(bmp), Size(w.toFloat(), h.toFloat())) {
                for (i in g until RayMath.RAYS step 4) {
                    val half = (1.2f / kotlin.math.sqrt(RayMath.sharp[i]))      // wedge half-width, radians
                    val a = RayMath.angle[i]
                    val path = Path().apply {
                        moveTo(src.x, src.y)
                        lineTo(src.x + cos(a - half) * reach, src.y + sin(a - half) * reach)
                        lineTo(src.x + cos(a + half) * reach, src.y + sin(a + half) * reach)
                        close()
                    }
                    drawPath(path, Brush.radialGradient(
                        listOf(Color.White.copy(alpha = RayMath.amp[i]), Color.White.copy(alpha = 0.25f * RayMath.amp[i]), Color.Transparent),
                        center = src, radius = reach * 0.6f
                    ))
                }
            }
            bmp
        }
        return Layers(groups, sideFull, full, size)
    }

    fun draw(scope: DrawScope, l: Layers, tMs: Long) = with(scope) {
        drawRect(Color(0xFF07050A))
        val rayDeg = RayMath.rayPhase(tMs) * (180f / PI.toFloat())
        val wheelDeg = RayMath.wheelPhase(tMs) * (180f / PI.toFloat())
        val canvas = drawContext.canvas
        canvas.saveLayer(Rect(Offset.Zero, size), Paint())
        rotate(rayDeg, l.src) {
            l.groups.forEachIndexed { g, img ->
                drawImage(
                    img, srcOffset = IntOffset.Zero, srcSize = IntSize(img.width, img.height),
                    dstOffset = IntOffset((l.src.x - l.side / 2f).roundToInt(), (l.src.y - l.side / 2f).roundToInt()),
                    dstSize = IntSize(l.side.roundToInt(), l.side.roundToInt()),
                    alpha = RayMath.FALLBACK_RAYS * RayMath.groupBreath(g, tMs)
                )
            }
        }
        // Colour the rays with the turning wheel (Modulate keeps colour only where rays are).
        rotate(wheelDeg, l.src) {
            drawCircle(
                Brush.sweepGradient(
                    listOf(gold, magenta, violet, cyan, gold), center = l.src
                ),
                radius = maxOf(size.width, size.height) * 1.5f, center = l.src, blendMode = BlendMode.Modulate
            )
        }
        canvas.restore()
        // Core and streak, gold.
        drawCircle(Brush.radialGradient(listOf(gold.copy(alpha = RayMath.FALLBACK_CORE), Color.Transparent), center = l.src, radius = size.width * 0.12f), radius = size.width * 0.12f, center = l.src)
        drawRect(
            Brush.horizontalGradient(listOf(Color.Transparent, gold.copy(alpha = RayMath.FALLBACK_STREAK), Color.Transparent)),
            topLeft = Offset(0f, l.src.y - 1.5f), size = Size(size.width, 3f)
        )
        drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = RayMath.SCRIM_TOP), Color.Black.copy(alpha = RayMath.SCRIM_BOTTOM))))
    }

    private val gold = Color(0xFFFFB347)
    private val magenta = Color(0xFFE040A0)
    private val violet = Color(0xFF7B4DFF)
    private val cyan = Color(0xFF2FE0E0)
}

// ---------------------------------------------------------------- Still mode

/** Still when animations are off or battery saver is on (RB-5.1); follows battery saver changes. */
@Composable
private fun rememberRayStill(): Boolean {
    val context = LocalContext.current
    var still by remember { mutableStateOf(rayStill(context)) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) { still = rayStill(context) }
        }
        context.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    return still
}

private fun rayStill(context: Context): Boolean {
    val animOff = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)
    val powerSave = (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
    return animOff || powerSave
}
