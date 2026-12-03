package com.watchage.ui.trends.monster

import androidx.compose.runtime.mutableFloatStateOf

import androidx.compose.ui.layout.positionInWindow

import androidx.compose.ui.layout.onGloballyPositioned

import androidx.compose.ui.draw.drawBehind

import androidx.compose.ui.draw.clipToBounds

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import com.watchage.ui.components.GlassBar
import com.watchage.ui.components.rememberGlassBlurEnabled
import dev.chrisbanes.haze.HazeDefaults
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.hazeChild
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Paint as ComposePaint
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.compose.runtime.rememberUpdatedState
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import com.watchage.dataStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import com.watchage.pulse.PulseStoreEntryPoint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.watchage.BuildConfig
import com.watchage.R
import com.watchage.ui.breakdown.BreakdownViewModel
import com.watchage.ui.components.HauntedCard
import com.watchage.ui.theme.LabNotes
import com.watchage.ui.theme.Premium
import com.watchage.ui.theme.PremiumType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

internal const val MONSTER_FLOOR_PAD = 0.07f

/** Decoded monster art kept for the process, so coming back to Trends draws at once. */
internal object MonsterCache {
    @Volatile var layers: MonsterLayers? = null
    @Volatile var backdrop: ImageBitmap? = null
}

/** True when the monster and its collage are already decoded (the page can show at once). */
fun monsterArtCached(): Boolean = MonsterCache.layers != null && MonsterCache.backdrop != null

/** Caption under the monster (SM-6.3). */
const val MONSTER_CAPTION = "Each part is a habit. Grey means it's ageing you."

/**
 * The Stitched Monster at the top of Trends (spec stitched-monster v3). Reads the same age result,
 * values and real age as Breakdown, so the numbers match its cards.
 */
/**
 * The Stitched Monster at the top of Trends. The collage is drawn behind the whole block, from the top of the
 * screen, scaled so its painted shadow sits on the monster's boots. The monster and its text keep their old place.
 */
@Composable
fun StitchedMonsterSection(
    onOpenMetric: (String) -> Unit,
    header: @Composable () -> Unit = {},
    /** Called once the monster and its collage are ready to draw. */
    onReady: () -> Unit = {},
    viewModel: BreakdownViewModel = hiltViewModel()
) {
    val ui by viewModel.ui.collectAsState()
    // Heart in a Jar fallback (spec heart-in-a-jar HJ-5.4): only outside demo mode.
    val context = LocalContext.current
    val camera by remember {
        dagger.hilt.android.EntryPointAccessors.fromApplication(context.applicationContext, PulseStoreEntryPoint::class.java).pulseStore().fallbackInUse
    }.collectAsState()
    val demo by remember { context.dataStore.data.map { it[com.watchage.DEMO_MODE_KEY] ?: false } }.collectAsState(initial = false)
    val cameraBpm = if (demo) null else camera?.bpm
    val readings = remember(ui.result, ui.snapshots, ui.age, cameraBpm) {
        MonsterModel.withCameraHeart(MonsterModel.readings(ui.result, ui.snapshots, ui.age), cameraBpm)
    }
    var wrapY by remember { mutableFloatStateOf(0f) }
    var wrapX by remember { mutableFloatStateOf(0f) }
    var ground by remember { mutableFloatStateOf(-1f) }
    var feetX by remember { mutableFloatStateOf(0f) }
    val bg by produceState(MonsterCache.backdrop) {
        if (value == null) value = withContext(Dispatchers.IO) { BitmapFactory.decodeResource(context.resources, R.drawable.monster_bg_collage)?.asImageBitmap() }.also { MonsterCache.backdrop = it }
    }
    var monsterReady by remember { mutableStateOf(false) }
    // The page waits for both the monster and its collage (user request).
    LaunchedEffect(monsterReady, bg != null) { if (monsterReady && bg != null) onReady() }
    Box(
        Modifier
            .fillMaxWidth()
            .clipToBounds()
            .onGloballyPositioned { val p = it.positionInWindow(); wrapY = p.y; wrapX = p.x }
            .drawBehind {
                val img = bg
                drawRect(Color(0xFF2A1630))
                if (img != null && ground > 0f) {
                    // Painted shadow (83% of the picture's height) on the boots; never smaller than the width needs.
                    val g = ground - wrapY
                    val h = maxOf(g / CollageLayout.SHADOW_LINE, size.width * CollageLayout.BG_H / CollageLayout.BG_W)
                    val w = h * CollageLayout.BG_W / CollageLayout.BG_H
                    val left = (feetX - wrapX) - w / 2f
                    drawImage(
                        img, IntOffset.Zero, IntSize(img.width, img.height),
                        IntOffset(left.roundToInt(), (g - CollageLayout.SHADOW_LINE * h).roundToInt()),
                        IntSize(w.roundToInt(), h.roundToInt()),
                        filterQuality = androidx.compose.ui.graphics.FilterQuality.High
                    )
                    // Fade the picture's bottom edge into the page colour (the picture's own bottom is #2A162C).
                    drawRect(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            listOf(Color.Transparent, Color(0xFF2A162C)), startY = size.height - 90.dp.toPx(), endY = size.height
                        )
                    )
                }
            }
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            header()
            StitchedMonster(readings, onOpenMetric, still = rememberMonsterStill(), onStage = { _, g, fx -> ground = g; feetX = fx }, onLoaded = { monsterReady = true })
        }
    }
}

/** The decoded layers, each with the canvas rectangle it covers (left, top, right, bottom). */
class MonsterLayers(
    val anchors: MonsterAnchors,
    val base: ImageBitmap,
    val heart: ImageBitmap, val heartRect: FloatArray,
    val lungs: ImageBitmap, val lungsRect: FloatArray,
    val eyelids: ImageBitmap, val eyelidsRect: FloatArray,
    val shadow: ImageBitmap, val shadowRect: FloatArray,
    /** Exact masks in canvas pixels, for hit testing (SM-13). */
    val masks: MonsterMasks,
    /** Per part (by BodyPart ordinal): display-scale mask, rim glow and edge points. Null if the mask is missing. */
    val parts: Array<PartImages?>
) {
    /** The sticker rim bitmaps, built once for this drawn size (collage CB-6). */
    @Volatile var rimCache: Any? = null
}

/**
 * One part's cached images (SM-14.1), all built at load time. [rect] is the mask box on the canvas,
 * [glowRect] the box of [glow] (the mask box grown by the glow margin). [mask] and [glow] are white with
 * alpha, at display scale; tint them when drawing. [edge] is (x, y, tx, ty) in canvas pixels.
 */
class PartImages(
    val rect: FloatArray, val mask: ImageBitmap,
    val glowRect: FloatArray, val glow: ImageBitmap,
    val edge: FloatArray
)

/**
 * Decodes every layer once at [widthPx] wide (SM-7.3). The overlays are decoded only inside the
 * rectangles their anchors give, so they cost a small fraction of a full layer each.
 */
fun decodeMonsterLayers(res: Resources, anchors: MonsterAnchors, widthPx: Int): MonsterLayers {
    val k = widthPx / anchors.width.toFloat()
    fun sampleFor(srcW: Int, dstW: Int): Int { var s = 1; while (srcW / (s * 2) >= dstW) s *= 2; return s }
    fun scaled(b: Bitmap, w: Int, h: Int): Bitmap =
        if (b.width == w && b.height == h) b else Bitmap.createScaledBitmap(b, w.coerceAtLeast(1), h.coerceAtLeast(1), true).also { if (it !== b) b.recycle() }

    val baseW = widthPx
    val baseH = (anchors.height * k).roundToInt()
    val base = BitmapFactory.decodeResource(res, R.drawable.monster_base, BitmapFactory.Options().apply { inSampleSize = sampleFor(anchors.width, baseW) })

    fun region(id: Int, r: FloatArray): ImageBitmap {
        val rect = Rect(r[0].toInt(), r[1].toInt(), r[2].roundToInt(), r[3].roundToInt())
        val dstW = (rect.width() * k).roundToInt()
        val dstH = (rect.height() * k).roundToInt()
        val bmp = res.openRawResource(id).use { input ->
            val dec = if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(input) else @Suppress("DEPRECATION") BitmapRegionDecoder.newInstance(input, false)
            try { dec!!.decodeRegion(rect, BitmapFactory.Options().apply { inSampleSize = sampleFor(rect.width(), dstW) }) } finally { dec?.recycle() }
        }
        return scaled(bmp, dstW, dstH).asImageBitmap()
    }
    // Masks (SM-13/14): decode each inside its box at canvas resolution for exact hit tests, then
    // build the display-scale mask and the rim-glow ring once, here, never in the draw loop.
    val pkg = res.getResourcePackageName(R.drawable.monster_base)
    val grids = HashMap<BodyPart, MaskGrid>()
    val parts = arrayOfNulls<PartImages>(BodyPart.entries.size)
    for (p in BodyPart.entries) {
        val info = anchors.partMasks[p.maskKey()] ?: continue
        val id = res.getIdentifier(info.file.substringBeforeLast('.'), "drawable", pkg)
        if (id == 0) continue
        val rect = Rect(
            info.bbox[0].toInt().coerceIn(0, anchors.width), info.bbox[1].toInt().coerceIn(0, anchors.height),
            (info.bbox[2].toInt() + 1).coerceIn(0, anchors.width), (info.bbox[3].toInt() + 1).coerceIn(0, anchors.height)
        )
        val full = res.openRawResource(id).use { input ->
            val dec = if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(input) else @Suppress("DEPRECATION") BitmapRegionDecoder.newInstance(input, false)
            try { dec!!.decodeRegion(rect, BitmapFactory.Options()) } finally { dec?.recycle() }
        }
        val mw = full.width; val mh = full.height
        val px = IntArray(mw * mh)
        full.getPixels(px, 0, mw, 0, 0, mw, mh)
        val alpha = ByteArray(mw * mh) { (px[it] ushr 24).toByte() }
        grids[p] = MaskGrid(rect.left, rect.top, mw, mh, alpha)
        // Display-scale mask (white, alpha = coverage).
        val dw = (mw * k).roundToInt().coerceAtLeast(1); val dh = (mh * k).roundToInt().coerceAtLeast(1)
        val maskBmp = scaled(full, dw, dh)
        // Rim ring on a padded copy: blur, subtract the original, keep the outside.
        val pad = MonsterGlow_PAD
        val gw = mw + 2 * pad; val gh = mh + 2 * pad
        val padded = ByteArray(gw * gh)
        for (y in 0 until mh) System.arraycopy(alpha, y * mw, padded, (y + pad) * gw + pad, mw)
        val ringA = MonsterMasks.ring(padded, gw, gh, MonsterGlow_RADIUS, MonsterGlow_GAIN)
        val ringPx = IntArray(gw * gh) { (ringA[it].toInt() and 0xFF) shl 24 or 0xFFFFFF }
        val ringBmp = Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888).also { it.setPixels(ringPx, 0, gw, 0, 0, gw, gh) }
        val gdw = (gw * k).roundToInt().coerceAtLeast(1); val gdh = (gh * k).roundToInt().coerceAtLeast(1)
        parts[p.ordinal] = PartImages(
            floatArrayOf(rect.left.toFloat(), rect.top.toFloat(), rect.right.toFloat(), rect.bottom.toFloat()), maskBmp.asImageBitmap(),
            floatArrayOf((rect.left - pad).toFloat(), (rect.top - pad).toFloat(), (rect.right + pad).toFloat(), (rect.bottom + pad).toFloat()),
            scaled(ringBmp, gdw, gdh).asImageBitmap(),
            MonsterMasks.edgeSamples(grids.getValue(p), MonsterGlow_SPACING)
        )
    }
    return MonsterLayers(
        anchors,
        scaled(base, baseW, baseH).asImageBitmap(),
        region(R.drawable.monster_heart, anchors.heartCrop()), anchors.heartCrop(),
        region(R.drawable.monster_lungs, anchors.lungsCrop()), anchors.lungsCrop(),
        region(R.drawable.monster_eyelids_closed, anchors.eyelidsCrop()), anchors.eyelidsCrop(),
        region(R.drawable.monster_contact_shadow, anchors.shadowCrop()), anchors.shadowCrop(),
        MonsterMasks(grids), parts
    )
}

// Rim-glow build sizes in canvas pixels: margin around the mask, blur radius, brightness, stitch spacing.
private const val MonsterGlow_PAD = 14
private const val MonsterGlow_RADIUS = 8
private const val MonsterGlow_GAIN = 2.2f
private const val MonsterGlow_SPACING = 14

fun loadMonsterAnchors(context: Context): MonsterAnchors =
    MonsterAnchors.parse(context.assets.open(MonsterAnchors.ASSET).bufferedReader().use { it.readText() })

/**
 * The layered monster with its nine readings. [layers] is for previews; the app decodes them once
 * at the displayed width. [still]: a calm still frame, eyes open, no motion (SM-7.2).
 */
@Composable
fun StitchedMonster(
    readings: List<PartReading>,
    onOpenMetric: (String) -> Unit,
    still: Boolean,
    debugRegions: Boolean = false,
    layers: MonsterLayers? = null,
    initialSelected: BodyPart? = null,
    modifier: Modifier = Modifier,
    /** Reports (stage top, ground line, feet centre x), all in window px, so the caller can place the backdrop. */
    onStage: ((Float, Float, Float) -> Unit)? = null,
    /** Called once the monster's layers are decoded and it can draw. */
    onLoaded: () -> Unit = {}
) {
    var selected by remember { mutableStateOf(initialSelected) }
    var debug by remember { mutableStateOf(debugRegions) }
    val fade = remember { MonsterGlow.SelectionFade() }
    val haptic = LocalHapticFeedback.current
    // First visit (SM-16): the sweep starts at [sweepStart] on the frame clock; the caption follows it.
    var sweepStart by remember { mutableLongStateOf(-1L) }
    var hintCaption by remember { mutableStateOf(false) }
    // The card opens after the spotlight has faded in (SM-15.2); at once when still.
    var cardPart by remember { mutableStateOf<BodyPart?>(null) }
    LaunchedEffect(selected, still) {
        if (selected != null && !still) delay(MonsterGlow.FADE_MS)
        cardPart = selected
    }
    var tMs by remember { mutableLongStateOf(0L) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    if (!still) {
        // One shared frame clock for every animation, never reset; pauses off screen.
        LaunchedEffect(lifecycle) {
            var carried = tMs
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val start = withInfiniteAnimationFrameMillis { it }
                val base = carried
                while (true) withInfiniteAnimationFrameMillis { now -> tMs = base + (now - start); carried = tMs }
            }
        }
    }
    val states = remember(readings) {
        Array(BodyPart.entries.size) { i -> readings.firstOrNull { it.part.ordinal == i }?.state ?: PartState.NO_DATA }
    }
    val bpm = remember(readings) { MonsterMotion.bpm(readings.firstOrNull { it.part == BodyPart.HEART }?.value) }
    val context = LocalContext.current
    val density = LocalDensity.current
    val anchors = remember { layers?.anchors ?: loadMonsterAnchors(context) }
    val aspect = anchors.height.toFloat() / anchors.width
    val preview = LocalInspectionMode.current

    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("STITCHED MONSTER", style = PremiumType.Section.copy(color = Premium.TextSecondary))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wDp = maxWidth
            // The monster fills the width, as before the collage; the caller draws the collage behind.
            val widthPx = with(density) { wDp.roundToPx() }.coerceAtLeast(1)
            val hDp = wDp * aspect
            val stageDp = hDp + wDp * MONSTER_FLOOR_PAD
            val ox = 0f; val oy = 0f
            val mWdp = wDp.value
            val decoded by produceState(layers ?: MonsterCache.layers?.takeIf { it.base.width == widthPx }, widthPx) {
                if (value == null || value!!.base.width != widthPx) {
                    value = withContext(Dispatchers.IO) { decodeMonsterLayers(context.resources, anchors, widthPx) }.also { if (!preview) MonsterCache.layers = it }
                }
            }
            LaunchedEffect(decoded != null) { if (decoded != null) onLoaded() }
            val latest = rememberUpdatedState(decoded)
            LaunchedEffect(decoded != null, still) {
                if (preview || decoded == null) return@LaunchedEffect
                val key = booleanPreferencesKey(MonsterGlow.HINT_KEY)
                val seen = context.dataStore.data.first()[key] ?: false
                if (MonsterGlow.showHint(seen)) {
                    context.dataStore.edit { it[key] = true }          // never repeat after this visit
                    if (MonsterGlow.playSweep(seen, still)) {
                        sweepStart = tMs
                        delay(MonsterGlow.SWEEP_TOTAL_MS)
                    }
                    hintCaption = true
                }
            }
            val cardHaze = remember { HazeState() }
            val glass = rememberGlassBlurEnabled()
            Box(Modifier.size(wDp, stageDp).onGloballyPositioned { c ->
                val p = c.positionInWindow(); val k = c.size.width / anchors.width.toFloat()
                onStage?.invoke(p.y, p.y + anchors.groundY * k, p.x + (anchors.feetX[0] + anchors.feetX[1]) / 2f * k)
            }) {
                Spacer(
                    Modifier
                        .size(wDp, stageDp)
                        .pointerInput(readings) {
                            detectTapGestures(
                                onTap = { pos ->
                                    // Undo the idle drift (a skew about the ground line) so taps land on the drawn part.
                                    val k = widthPx / anchors.width.toFloat()
                                    val gy = anchors.groundY * k
                                    val fh = max(1f, gy - anchors.bodyBox[1] * k)
                                    val s = MonsterMotion.headDriftDp(tMs, still) * 1.dp.toPx() / fh
                                    val y = pos.y - oy
                                    val x = pos.x - ox + s * (y - gy)
                                    // Exact mask hit test in canvas pixels; small parts get a 48 dp target.
                                    val hit = latest.value?.masks?.hitTest(x / k, y / k, 24.dp.toPx() / k)
                                    if (hit != null && hit != selected) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    selected = if (hit == selected) null else hit
                                },
                                onLongPress = { if (BuildConfig.DEBUG) debug = !debug }      // region overlay
                            )
                        }
                        .then(if (glass) Modifier.haze(state = cardHaze, style = HazeDefaults.style(backgroundColor = Color.Transparent, blurRadius = GlassBar.Blur)) else Modifier)
                        .drawWithCache {
                            val l = decoded
                            val paint = if (l != null) MonsterPaint(l, l.base.width.toFloat(), l.base.height.toFloat(), density.density, states) else null
                            onDrawBehind {
                                if (paint != null) translate(ox, oy) {
                                    paint.draw(this, states, bpm, if (still) 0L else tMs, still, selected, debug, fade, if (still || sweepStart < 0L) -1L else tMs - sweepStart)
                                }
                            }
                        }
                )
                // The small card opens next to the selected part (below it, or above when there is no room).
                readings.firstOrNull { it.part == cardPart && it.part == selected }?.let { r ->
                    val bb = anchors.partMasks[r.part.maskKey()]?.bbox ?: floatArrayOf(0f, 0f, 0f, 0f)
                    val kPx = widthPx.toFloat() / anchors.width
                    val oxI = ox.roundToInt(); val oyI = oy.roundToInt()
                    val gap = with(density) { 8.dp.roundToPx() }
                    val cardMax = with(density) { 280.dp.roundToPx() }
                    Box(
                        Modifier.layout { m, c ->
                            val p = m.measure(Constraints(maxWidth = minOf(cardMax, c.maxWidth)))
                            val cx = (bb[0] + bb[2]) / 2f * kPx + oxI
                            val x = (cx - p.width / 2f).roundToInt().coerceIn(0, max(0, c.maxWidth - p.width))
                            var y = (bb[3] * kPx).roundToInt() + oyI + gap
                            if (y + p.height > c.maxHeight) y = (bb[1] * kPx).roundToInt() + oyI - gap - p.height
                            y = y.coerceIn(0, max(0, c.maxHeight - p.height))
                            layout(c.maxWidth, c.maxHeight) { p.place(x, y) }
                        }
                    ) { PartCard(r, onOpenMetric, cardHaze.takeIf { glass }) { selected = null } }
                }
                // One TalkBack element per part over its region, at least 48 dp. Semantics only, so
                // taps still reach the hit test; the animations are decorative and not announced.
                // Back to front, so the front-most part (eyes) is the last element on top (SM-15.1 priority).
                readings.sortedByDescending { MonsterMasks.PRIORITY.indexOf(it.part) }.forEach { r ->
                    val mb = anchors.partMasks[r.part.maskKey()]?.bbox ?: floatArrayOf(0f, 0f, 0f, 0f)
                    val b = floatArrayOf(mb[0] / anchors.width, mb[1] / anchors.height, mb[2] / anchors.width, mb[3] / anchors.height)
                    var l = ox / density.density + b[0] * mWdp; var t = oy / density.density + b[1] * hDp.value
                    var w = (b[2] - b[0]) * mWdp; var h = (b[3] - b[1]) * hDp.value
                    if (w < 48f) { l -= (48f - w) / 2f; w = 48f }
                    if (h < 48f) { t -= (48f - h) / 2f; h = 48f }
                    Box(
                        Modifier
                            .offset(l.dp, t.dp)
                            .size(w.dp, h.dp)
                            .semantics {
                                contentDescription = MonsterModel.describe(r)
                                role = Role.Button
                                onClick(label = "Show details") { selected = r.part; true }
                            }
                    )
                }
            }
        }
        Text(MONSTER_CAPTION, style = PremiumType.Caption)
        if (hintCaption) Text(MonsterGlow.HINT_CAPTION, style = PremiumType.Caption.copy(color = Premium.TextPrimary))
    }
}

/** The small card for a tapped part (SM-6.1). User update 3 Dec: frosted glass over the monster, a cross top right, tighter button. */
@Composable
private fun PartCard(r: PartReading, onOpenMetric: (String) -> Unit, haze: HazeState?, onClose: () -> Unit) {
    val stateColor = when (r.state) {
        PartState.ALIVE -> Premium.Good
        PartState.PATCHED -> Premium.Okay
        PartState.FAILING -> Premium.Bad
        PartState.NO_DATA -> Premium.TextSecondary
    }
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier.fillMaxWidth()
            .then(
                if (haze != null) Modifier.hazeChild(state = haze, shape = shape, style = HazeStyle(tint = GlassCardTint, blurRadius = GlassBar.Blur, noiseFactor = 0f))
                else Modifier.clip(shape).background(GlassBar.Scrim)
            )
            .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.28f), Color.White.copy(alpha = 0.06f))), shape)
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
    ) {
      Box(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(end = 28.dp)) {
          Text(r.part.label.uppercase(), style = PremiumType.Section)
          Text(r.habitName, style = PremiumType.Body.copy(color = Premium.TextPrimary))
        }
        // A cross in the top right corner closes the card (replaces the "Close" button).
        IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).offset(12.dp, (-8).dp).size(40.dp)
            .semantics { contentDescription = "Close" }) {
            Text("\u2715", color = Premium.TextSecondary, fontSize = 18.sp)
        }
      }
        Spacer(Modifier.height(8.dp))
        if (r.state == PartState.NO_DATA) {
            Text("Not enough data yet", style = PremiumType.Body)
        } else {
            CardRow("Now", r.valueText ?: "\u2014")
            CardRow("Target", r.targetText ?: "\u2014")
            CardRow("Years", MonsterModel.yearsShort(r.years))
        }
        CardRow("State", r.state.label.replaceFirstChar { it.uppercase() }, stateColor, labNotes = true)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            TextButton(onClick = { onOpenMetric(r.part.metricKey) }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                modifier = Modifier.heightIn(min = 40.dp)) { Text("Open in Breakdown", color = Premium.Lamp) }
        }
    }
}

/** A light frost over the blurred monster: the dark of the stage still shows through, the text stays readable. */
private val GlassCardTint = Color(0xFF15101C).copy(alpha = 0.55f)

@Composable
private fun CardRow(label: String, value: String, valueColor: Color = Premium.TextPrimary, labNotes: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = PremiumType.Body)
        Text(value, style = PremiumType.Body.copy(color = valueColor, fontFamily = if (labNotes) LabNotes else PremiumType.Body.fontFamily))
    }
}

// ---------------------------------------------------------------- Drawing

private val HeartRed = Color(0xFFFF3B2E)
private val ElectricCore = Color(0xFFE6F4FF)
private val ElectricCyan = Color(0xFF55E0FF)
private val VeinBlue = Color(0xFF6FC8FF)
private val BrainPink = Color(0xFFFFB0C8)
private val SeamGold = Color(0xFFE8C46A)
private val ThreadGrey = Color(0xFFC9C4CF)
private val SparkWhite = Color(0xFFFFF3C4)
private val FlickerGrey = Color(0xFF8A8792)
private val NoData = Color(0xFFB4BEC8)
private val BOLT_WIDTHS = floatArrayOf(7f, 3.5f, 1.3f)
private val BOLT_ALPHAS = floatArrayOf(0.12f, 0.3f, 0.95f)
private val DebugColours = arrayOf(
    Color(0xFFFF5050), Color(0xFF50FF50), Color(0xFF5080FF), Color(0xFFFFD050), Color(0xFFFF50FF),
    Color(0xFF50FFFF), Color(0xFFFFFFFF), Color(0xFFFF9A30), Color(0xFFB080FF)
)

/**
 * Everything built once per size (SM-7.3): layer rectangles and pivots in pixels (all from the
 * anchors), region paths, colour filters, glow brushes, stitch points and the lightning buffers.
 * [draw] only reads these, fills the preallocated lightning buffers and changes transforms.
 */
private val ARMS_IDX = BodyPart.ARMS.ordinal

private class MonsterPaint(private val l: MonsterLayers, private val w: Float, private val h: Float, private val dp: Float, states: Array<PartState>) {
    private val a = l.anchors
    private val k = w / a.width

    private fun px(v: FloatArray) = Offset(v[0] * k, v[1] * k)
    private fun dstOffset(r: FloatArray) = IntOffset((r[0] * k).roundToInt(), (r[1] * k).roundToInt())
    private fun dstSize(r: FloatArray) = IntSize(((r[2] - r[0]) * k).roundToInt(), ((r[3] - r[1]) * k).roundToInt())

    private val baseSize = IntSize(w.roundToInt(), h.roundToInt())
    private val heartOff = dstOffset(l.heartRect); private val heartSize = dstSize(l.heartRect)
    private val lungsOff = dstOffset(l.lungsRect); private val lungsSize = dstSize(l.lungsRect)
    private val lidsOff = dstOffset(l.eyelidsRect); private val lidsSize = dstSize(l.eyelidsRect)
    private val heartPivot = px(a.heartPivot)
    private val lungsPivot = px(a.lungsPivot)
    private val feetPivot = px(a.feetPivot)
    private val figureHeight = max(1f, feetPivot.y - a.bodyBox[1] * k)
    private val idleValues = FloatArray(16)
    private val idleMatrix = Matrix(idleValues)
    private inline fun DrawScope.idle(block: DrawScope.() -> Unit) {
        drawContext.canvas.save(); drawContext.canvas.concat(idleMatrix)
        try { block() } finally { drawContext.canvas.restore() }
    }
    // Spark origins sit just behind each bolt tip, inside the body (RQ-4.2).
    private val sparkO = MonsterSparks.origins(a)
    private val boltL = Offset(sparkO[0] * k, sparkO[1] * k)
    private val boltR = Offset(sparkO[2] * k, sparkO[3] * k)
    private val outL = MonsterSparks.outward(a, left = true)
    private val outR = MonsterSparks.outward(a, left = false)
    private val heartGlowR = max(a.heartBox[2] - a.heartBox[0], a.heartBox[3] - a.heartBox[1]) * k * 1.3f
    private val heartGlow = Brush.radialGradient(listOf(HeartRed.copy(alpha = 0.85f), HeartRed.copy(alpha = 0.25f), Color.Transparent), center = heartPivot, radius = heartGlowR)

    private val nParts = BodyPart.entries.size

    private fun tl(r: FloatArray) = Offset((r[0] * k).roundToInt().toFloat(), (r[1] * k).roundToInt().toFloat())

    /** Top-left of each part's mask and glow images on the display canvas. */
    private val maskTL: Array<Offset> = Array(nParts) { i -> l.parts[i]?.let { tl(it.rect) } ?: Offset.Zero }
    private val glowTL: Array<Offset> = Array(nParts) { i -> l.parts[i]?.let { tl(it.glowRect) } ?: Offset.Zero }
    private val centres: Array<FloatArray> = Array(nParts) { i ->
        val r = l.parts[i]?.rect ?: floatArrayOf(0f, 0f, 0f, 0f)
        floatArrayOf((r[0] + r[2]) / 2f * k, (r[1] + r[3]) / 2f * k, max(r[2] - r[0], r[3] - r[1]) / 2f * k)
    }
    /** Stitch/dash points along each mask edge, in display pixels: (x, y, tx, ty). */
    private val stitches: Array<FloatArray> = Array(nParts) { i ->
        val e = l.parts[i]?.edge ?: FloatArray(0)
        FloatArray(e.size) { j -> if (j % 4 < 2) e[j] * k else e[j] }
    }

    private val figureRect = ComposeRect(0f, 0f, w, h)
    private val veilPaint = ComposePaint()
    private val blackTint = ColorFilter.tint(Color.Black)
    private val flickerTint = ColorFilter.tint(FlickerGrey)
    private val rimTints: Array<ColorFilter> = Array(PartState.entries.size) { ColorFilter.tint(Color(MonsterGlow.colorFor(PartState.entries[it]))) }
    private val debugTints: Array<ColorFilter> = Array(nParts) { ColorFilter.tint(DebugColours[it % DebugColours.size]) }

    // Reaching arm (spec v6): the left half of the arms mask is cut out of the base and drawn as its own
    // piece, so it can lift on each inhale around its shoulder. Built once; the split comes from the JSON bbox.
    private class ArmSplit(val left: Bitmap, val right: Bitmap, val pivot: Offset)
    private val armSplit: ArmSplit? = l.parts[ARMS_IDX]?.let { pi ->
        val m = pi.mask.asAndroidBitmap()
        val box = a.partMasks[BodyPart.ARMS.maskKey()]?.bbox ?: return@let null
        val split = (((box[0] + box[2]) / 2f) * k - maskTL[ARMS_IDX].x).roundToInt().coerceIn(1, m.width - 1)
        fun half(x0: Int, x1: Int): Bitmap {
            val b = Bitmap.createBitmap(m.width, m.height, Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(b); c.clipRect(x0, 0, x1, m.height); c.drawBitmap(m, 0f, 0f, null)
            return b
        }
        val left = half(0, split)
        // Shoulder: the middle of the right-most opaque column of the left half (where the arm meets the body).
        val px = IntArray(left.width * left.height); left.getPixels(px, 0, left.width, 0, 0, left.width, left.height)
        var cx = -1; var top = 0; var bot = 0
        var x = split - 1
        while (x >= 0 && cx < 0) {
            var y0 = -1; var y1 = -1
            for (y in 0 until left.height) if ((px[y * left.width + x] ushr 24) > 128) { if (y0 < 0) y0 = y; y1 = y }
            if (y0 >= 0) { cx = x; top = y0; bot = y1 }
            x--
        }
        if (cx < 0) return@let null
        ArmSplit(left, half(split, m.width), Offset(maskTL[ARMS_IDX].x + cx, maskTL[ARMS_IDX].y + (top + bot) / 2f))
    }
    private val baseNoArm: ImageBitmap = armSplit?.let { s ->
        val out = l.base.asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, true)
        val erase = android.graphics.Paint().apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT) }
        android.graphics.Canvas(out).drawBitmap(s.left, maskTL[ARMS_IDX].x, maskTL[ARMS_IDX].y, erase)
        out.asImageBitmap()
    } ?: l.base
    private val armPiece: ImageBitmap? = armSplit?.let { buildPatch(ARMS_IDX, states[ARMS_IDX], it.left) }
    private var armAng = 0f

    // Sticker rim (collage CB-4 to CB-7): the body (arm cut out) and the reaching arm, each dilated from its
    // own alpha. Built once per drawn size and cached on the layers, never per frame.
    private class Rim(val body: ImageBitmap, val arm: ImageBitmap?, val pad: Int)
    private fun alphaOf(b: Bitmap): ByteArray {
        val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        return ByteArray(px.size) { (px[it] ushr 24).toByte() }
    }
    private fun rimBitmap(r: StickerOutline.Result): ImageBitmap = Bitmap.createBitmap(r.argb, r.width, r.height, Bitmap.Config.ARGB_8888).asImageBitmap()
    private fun buildRim(): Rim {
        val radius = StickerOutline.radiusPx(w)
        val bb = baseNoArm.asAndroidBitmap()
        val body = StickerOutline.build(alphaOf(bb), bb.width, bb.height, radius)
        val arm = armPiece?.let { p -> val ab = p.asAndroidBitmap(); rimBitmap(StickerOutline.build(alphaOf(ab), ab.width, ab.height, radius)) }
        return Rim(rimBitmap(body), arm, body.pad)
    }
    private val rim: Rim by lazy { (l.rimCache as? Rim) ?: buildRim().also { l.rimCache = it } }   // no longer drawn

    private val shadowEllipses = ContactShadow.ellipses(a.feetX[0], a.feetX[1], a.groundY, k)
    private val shadowBrushes: List<Brush> = shadowEllipses.map { e ->
        val c = Color(ContactShadow.COLOUR)
        val mid = ContactShadow.CENTRE_ALPHA * e.alphaFactor
        Brush.radialGradient(listOf(c.copy(alpha = mid), c.copy(alpha = mid * 0.4f), Color.Transparent), center = Offset(e.cx, e.cy), radius = e.rx)
    }

    /** Each part's state patch (SM-3.5): the base inside the mask, greyed, built once per state set. */
    private val patches: Array<ImageBitmap?> = Array(nParts) { i ->
        val s = states[i]
        val own = i == BodyPart.HEART.ordinal || i == BodyPart.LUNGS.ordinal      // their layers carry it
        if (!own && (s == PartState.PATCHED || s == PartState.FAILING)) buildPatch(i, s, if (i == ARMS_IDX) armSplit?.right else null) else null
    }

    private fun buildPatch(i: Int, s: PartState, maskBmp: Bitmap? = null): ImageBitmap? {
        val pi = l.parts[i] ?: return null
        val m = maskBmp ?: pi.mask.asAndroidBitmap()
        val src = l.base.asAndroidBitmap()
        val x = maskTL[i].x.toInt().coerceIn(0, src.width - 1)
        val y = maskTL[i].y.toInt().coerceIn(0, src.height - 1)
        val sw = minOf(m.width, src.width - x)
        val sh = minOf(m.height, src.height - y)
        val out = Bitmap.createBitmap(m.width, m.height, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out)
        val cm = android.graphics.ColorMatrix()
        if (s == PartState.PATCHED) cm.setSaturation(0.5f)
        else {
            cm.setSaturation(0f)
            cm.postConcat(android.graphics.ColorMatrix().apply { setScale(0.8f, 0.8f, 0.8f, 1f) })
        }
        val grey = android.graphics.Paint().apply { if (s == PartState.PATCHED || s == PartState.FAILING) colorFilter = android.graphics.ColorMatrixColorFilter(cm) }
        c.drawBitmap(src, Rect(x, y, x + sw, y + sh), Rect(0, 0, sw, sh), grey)
        val cut = android.graphics.Paint().apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN) }
        c.drawBitmap(m, 0f, 0f, cut)
        return out.asImageBitmap()
    }

    private val patchedFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.5f) })
    private val failingFilter = ColorFilter.colorMatrix(
        ColorMatrix().apply { setToSaturation(0f); timesAssign(ColorMatrix().apply { setToScale(0.8f, 0.8f, 0.8f, 1f) }) }
    )
    /** Failing lungs: only slightly greyer (the layer, not the whole region). */
    private val greyerFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.6f) })

    private fun glowBrush(c: Color, p: BodyPart): Brush {
        val ce = centres[p.ordinal]
        return Brush.radialGradient(listOf(c.copy(alpha = 0.9f), c.copy(alpha = 0.25f), Color.Transparent), center = Offset(ce[0], ce[1]), radius = max(1f, ce[2]) * 1.4f)
    }
    private val veinGlow = glowBrush(VeinBlue, BodyPart.VEINS)
    private val brainGlow = glowBrush(BrainPink, BodyPart.BRAIN)

    private val edgeStroke = Stroke(width = 1.4f * dp)
    private val label = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f * dp }

    // Lightning: one preallocated buffer, refilled when the slot changes (every 80-120 ms).
    private val bolt = FloatArray(MonsterMotion.LIGHTNING_POINTS * 2)
    private val sparkDir = FloatArray(3)
    private var boltSlot = Long.MIN_VALUE

    fun draw(
        d: DrawScope, states: Array<PartState>, bpm: Double, t: Long, still: Boolean, selected: BodyPart?, debug: Boolean,
        fade: MonsterGlow.SelectionFade, sweepSince: Long
    ) = with(d) {
        // Standing idle (spec v4): no rotation. One transform for the whole figure: rise a hair on each
        // inhale and drift sideways about the ground line, so the feet never move.
        val lungsState = states[BodyPart.LUNGS.ordinal]
        val inhale = MonsterMotion.inhale(t, lungsState, still)
        val headDx = MonsterMotion.headDriftDp(t, still)
        MonsterMotion.idleTransform(idleValues, feetPivot.y, figureHeight, headDx * dp, inhale, still)
        fade.set(selected, t, still)
        val amount = fade.amount(t, still)
        // 1. Contact shadow (collage CB-8 to CB-10): one soft ellipse under each boot and a faint wide one
        //    joining them, tops on the soles. It follows the weight shift by at most 2 dp.
        translate(ContactShadow.shiftPx(headDx, dp), 0f) {
            for (i in shadowEllipses.indices) {
                val e = shadowEllipses[i]
                scale(1f, e.ry / e.rx, Offset(e.cx, e.cy)) { drawCircle(shadowBrushes[i], e.rx, Offset(e.cx, e.cy)) }
            }
        }
        armAng = MonsterMotion.armAngle(t, inhale, still)
        idle {
            // (The cream sticker rim was removed on request.)
            // Neck lightning first, so the body covers it and the sparks come from behind the neck.
            lightning(this, states[BodyPart.NECK_BOLTS.ordinal], t, still)
            // Base, then each part's state inside its own mask only (SM-3.5).
            drawImage(baseNoArm, IntOffset.Zero, IntSize(baseNoArm.width, baseNoArm.height), IntOffset.Zero, baseSize)
            armAng = MonsterMotion.armAngle(t, inhale, still)
            val ap = armPiece; val sp = armSplit
            if (ap != null && sp != null) rotate(armAng, sp.pivot) { drawImage(ap, maskTL[ARMS_IDX]) }
            for (i in patches.indices) {
                val p = patches[i] ?: continue
                drawImage(p, maskTL[i])
            }
            // 3. Lungs breathing around the top of the windpipe, only ever growing.
            val ls = MonsterMotion.lungsScale(inhale, lungsState)
            val lf = if (lungsState == PartState.FAILING) greyerFilter else filterFor(lungsState)
            scale(ls, ls, lungsPivot) {
                drawImage(l.lungs, IntOffset.Zero, IntSize(l.lungs.width, l.lungs.height), lungsOff, lungsSize, colorFilter = lf)
                val lift = MonsterMotion.lungsLift(inhale, lungsState)
                if (lift > 0f) drawImage(l.lungs, IntOffset.Zero, IntSize(l.lungs.width, l.lungs.height), lungsOff, lungsSize, alpha = lift, blendMode = BlendMode.Plus)
            }
            // 4-5. Heart lub-dub at the user's resting rate, and its glow.
            val heartState = states[BodyPart.HEART.ordinal]
            val pulse = MonsterMotion.heartPulse(t, bpm, heartState, still)
            val hs = MonsterMotion.heartScale(pulse, heartState)
            scale(hs, hs, heartPivot) {
                drawImage(l.heart, IntOffset.Zero, IntSize(l.heart.width, l.heart.height), heartOff, heartSize, colorFilter = filterFor(heartState))
            }
            val glow = if (still) MonsterMotion.heartGlow(0f, heartState) else MonsterMotion.heartGlow(pulse, heartState)
            if (glow > 0f) drawCircle(heartGlow, heartGlowR, heartPivot, alpha = glow.coerceIn(0f, 1f), blendMode = BlendMode.Plus)
            // 6. Eyelids: blinks (slow and heavy when failing); open in the still frame.
            val lids = MonsterMotion.eyelids(t, states[BodyPart.EYES.ordinal], still)
            if (lids > 0f) drawImage(l.eyelids, IntOffset.Zero, IntSize(l.eyelids.width, l.eyelids.height), lidsOff, lidsSize, alpha = lids)
            // Spotlight (SM-15): everything but the chosen part dims to about 40%.
            val shown = fade.shown
            if (amount > 0.001f && shown != null) veil(this, shown, amount, ls, hs)
            // Rim glows (SM-14), above the layers and below the lightning; heart and lungs scale with their layers.
            val ring = fade.pulse(t, still)
            for (i in 0 until nParts) {
                val p = BodyPart.entries[i]
                if (p == BodyPart.HEART || p == BodyPart.LUNGS) continue
                rimGlow(this, p, states[i], t, still, shown, amount, ring, sweepSince)
            }
            scale(ls, ls, lungsPivot) { rimGlow(this, BodyPart.LUNGS, states[BodyPart.LUNGS.ordinal], t, still, shown, amount, ring, sweepSince) }
            scale(hs, hs, heartPivot) { rimGlow(this, BodyPart.HEART, heartState, t, still, shown, amount, ring, sweepSince) }
            // 7. Bolt lightning and sparks: drawn behind the base (see below); only the failing darkening sits here.
            if (states[BodyPart.NECK_BOLTS.ordinal] == PartState.FAILING) darken(this, BodyPart.NECK_BOLTS, 0.45f)
            // Other parts' touches, seams and stitches; the debug overlay.
            veinsAndBrain(this, states, t, still)
            for (i in 0 until nParts) seams(this, BodyPart.entries[i], states[i], t, still)
            if (debug) debugOverlay(this)
        }
    }

    /** The spotlight veil: a black copy of the figure at about 60%, with the chosen part cut out. */
    private fun veil(d: DrawScope, shown: BodyPart, amount: Float, ls: Float, hs: Float) = with(d) {
        veilPaint.alpha = MonsterGlow.DIM_VEIL * amount
        drawContext.canvas.saveLayer(figureRect, veilPaint)
        drawImage(baseNoArm, IntOffset.Zero, IntSize(baseNoArm.width, baseNoArm.height), IntOffset.Zero, baseSize, colorFilter = blackTint)
        val ap = armPiece; val sp = armSplit
        if (ap != null && sp != null) rotate(armAng, sp.pivot) { drawImage(ap, maskTL[ARMS_IDX], colorFilter = blackTint) }
        scale(ls, ls, lungsPivot) {
            drawImage(l.lungs, IntOffset.Zero, IntSize(l.lungs.width, l.lungs.height), lungsOff, lungsSize, colorFilter = blackTint)
        }
        scale(hs, hs, heartPivot) {
            drawImage(l.heart, IntOffset.Zero, IntSize(l.heart.width, l.heart.height), heartOff, heartSize, colorFilter = blackTint)
        }
        val pi = l.parts[shown.ordinal]
        if (pi != null) {
            val sc = when (shown) { BodyPart.HEART -> hs; BodyPart.LUNGS -> ls; else -> 1f }
            val pv = if (shown == BodyPart.HEART) heartPivot else lungsPivot
            scale(sc, sc, pv) { drawImage(pi.mask, maskTL[shown.ordinal], blendMode = BlendMode.DstOut) }
        }
        drawContext.canvas.restore()
    }

    /**
     * One part's rim glow: state colour and opacity, the first-visit sweep, and the spotlight (the
     * chosen part rises to full with one bright pulse, the others fade with the veil).
     */
    private fun rimGlow(d: DrawScope, p: BodyPart, s: PartState, t: Long, still: Boolean, shown: BodyPart?, amount: Float, ring: Float, sweepSince: Long) = with(d) {
        val pi = l.parts[p.ordinal] ?: return@with
        var base = MonsterGlow.alpha(s, t, still, p.ordinal * 3 + 1)
        if (sweepSince >= 0L) base = max(base, MonsterGlow.sweep(p, sweepSince))
        val chosen = p == shown
        val a = MonsterGlow.glowAlpha(base, chosen, amount)
        if (a > 0.01f) drawImage(pi.glow, glowTL[p.ordinal], alpha = a.coerceIn(0f, 1f), colorFilter = rimTints[s.ordinal], blendMode = BlendMode.Plus)
        if (chosen && ring > 0.01f) drawImage(pi.glow, glowTL[p.ordinal], alpha = ring.coerceIn(0f, 1f), colorFilter = rimTints[s.ordinal], blendMode = BlendMode.Plus)
    }

    private fun filterFor(s: PartState): ColorFilter? = when (s) {
        PartState.PATCHED -> patchedFilter
        PartState.FAILING -> failingFilter
        else -> null
    }

    private fun darken(d: DrawScope, p: BodyPart, alpha: Float) = with(d) {
        val pi = l.parts[p.ordinal] ?: return@with
        drawImage(pi.mask, maskTL[p.ordinal], alpha = alpha, colorFilter = blackTint)
    }

    /** Lightning between the bolt tips (SM-9): jagged core plus a wide soft cyan glow, sparks. */
    private fun lightning(d: DrawScope, s: PartState, t: Long, still: Boolean) = with(d) {
        // Drawn behind the body now (user request), so the neck hides the arc and sparks come from behind.
        // Reduced motion: one faint static glow behind each bolt, no arcs or sparks (RQ-4.5).
        if (still) {
            if (s != PartState.NO_DATA && s != PartState.FAILING) for (o in arrayOf(boltL, boltR)) drawCircle(ElectricCyan, 0.03f * w, o, alpha = 0.18f)
            return@with
        }
        val slot = MonsterMotion.slot(t)
        if (MonsterMotion.dyingSpark(slot, s, still)) tipSparks(this, slot, 1, 0.5f)
        val strength = MonsterMotion.arcStrength(slot, s, still)
        if (strength <= 0f) return@with
        if (slot != boltSlot) {
            MonsterMotion.lightning(slot, boltL.x, boltL.y, boltR.x, boltR.y, 0.09f * w, bolt)
            boltSlot = slot
        }
        val n = MonsterMotion.LIGHTNING_POINTS
        // Three passes: wide soft cyan glow, narrower glow, thin white-blue core.
        for (pass in 0..2) {
            val c = if (pass == 2) ElectricCore else ElectricCyan
            val width = BOLT_WIDTHS[pass] * dp
            val alpha = BOLT_ALPHAS[pass] * strength
            for (i in 0 until n - 1) {
                drawLine(c, Offset(bolt[i * 2], bolt[i * 2 + 1]), Offset(bolt[i * 2 + 2], bolt[i * 2 + 3]), width, StrokeCap.Round, alpha = alpha)
            }
        }
        tipSparks(this, slot, 3, strength)
    }

    private fun tipSparks(d: DrawScope, slot: Long, count: Int, strength: Float) = with(d) {
        // Long enough to clear the silhouette; always flying outward, away from the neck (RQ-4.2).
        val len = 0.05f * w
        for (side in 0..1) {
            val tip = if (side == 0) boltL else boltR
            val out = if (side == 0) outL else outR
            for (j in 0 until count) {
                MonsterMotion.spark(slot, j + side * 8, sparkDir)
                val ex = tip.x + kotlin.math.abs(sparkDir[0]) * out * len * sparkDir[2]
                val ey = tip.y + sparkDir[1] * len * sparkDir[2]
                drawLine(ElectricCore, tip, Offset(ex, ey), 1.1f * dp, StrokeCap.Round, alpha = 0.9f * strength)
            }
        }
    }

    private fun veinsAndBrain(d: DrawScope, states: Array<PartState>, t: Long, still: Boolean) = with(d) {
        val pulse = if (still) 0.5f else 0.5f + 0.5f * sin(phase(t, 1100L))
        when (states[BodyPart.VEINS.ordinal]) {
            PartState.ALIVE -> glow(this, veinGlow, BodyPart.VEINS, 0.25f + 0.35f * pulse)
            PartState.PATCHED -> glow(this, veinGlow, BodyPart.VEINS, 0.1f + 0.15f * pulse)
            PartState.FAILING -> darken(this, BodyPart.VEINS, 0.35f)
            PartState.NO_DATA -> {}
        }
        when (states[BodyPart.BRAIN.ordinal]) {
            PartState.ALIVE -> glow(this, brainGlow, BodyPart.BRAIN, 0.22f)
            PartState.PATCHED -> glow(this, brainGlow, BodyPart.BRAIN, 0.1f)
            PartState.FAILING -> {
                val step = if (still) 0 else ((t / 400L) % 3L).toInt()      // 2.5 changes a second
                val pi = l.parts[BodyPart.BRAIN.ordinal]
                if (pi != null) drawImage(pi.mask, maskTL[BodyPart.BRAIN.ordinal], alpha = 0.15f + 0.1f * step, colorFilter = flickerTint)
            }
            PartState.NO_DATA -> {}
        }
    }

    private fun glow(d: DrawScope, b: Brush, p: BodyPart, alpha: Float) = with(d) {
        val c = centres[p.ordinal]
        drawCircle(b, radius = max(1f, c[2]) * 1.6f, center = Offset(c[0], c[1]), alpha = alpha.coerceIn(0f, 1f), blendMode = BlendMode.Plus)
    }

    /** Stitch marks along each mask edge: dashes when no data, loose marks when patched, split stitches and threads when failing. */
    private fun seams(d: DrawScope, p: BodyPart, s: PartState, t: Long, still: Boolean) = with(d) {
        val st = stitches[p.ordinal]
        val n = st.size / 4
        val limb = p == BodyPart.ARMS || p == BodyPart.LEGS
        val u = 0.006f * w
        when (s) {
            PartState.NO_DATA -> for (i in 0 until n) {
                if (i % 2 != 0) continue
                val x = st[i * 4]; val y = st[i * 4 + 1]; val tx = st[i * 4 + 2]; val ty = st[i * 4 + 3]
                drawLine(NoData, Offset(x - tx * 3f * dp, y - ty * 3f * dp), Offset(x + tx * 3f * dp, y + ty * 3f * dp), 1.4f * dp, StrokeCap.Butt, alpha = 0.6f)
            }
            PartState.ALIVE -> {}
            // Patched and failing: no white stitch marks, the rim glow is the outline (user request).
            PartState.PATCHED -> {}
            PartState.FAILING -> {}            // no sparks on failing parts either (user request)
        }
    }

    /** One small spark every 2.5 s per failing part, 150 ms long, at an edge point. */
    private fun seamSpark(d: DrawScope, st: FloatArray, t: Long, salt: Int) = with(d) {
        val period = 2500L
        val local = (t + salt * 377L) % period
        if (local > 150L) return@with
        val n = st.size / 4
        val i = (((t + salt * 377L) / period * 31L + salt) % n).toInt()
        val x = st[i * 4]; val y = st[i * 4 + 1]; val u = 0.008f * w
        drawLine(SparkWhite, Offset(x, y), Offset(x + u, y - 1.4f * u), 1.3f * dp, StrokeCap.Round)
        drawLine(SparkWhite, Offset(x + u, y - 1.4f * u), Offset(x + 0.3f * u, y - 2f * u), 1.3f * dp, StrokeCap.Round)
        drawLine(SeamGold, Offset(x + 0.3f * u, y - 2f * u), Offset(x + 1.6f * u, y - 3.4f * u), 1.1f * dp, StrokeCap.Round)
    }

    /** Debug overlay: every mask tinted and named (long-press in debug builds). */
    private fun debugOverlay(d: DrawScope) = with(d) {
        for (i in 0 until nParts) {
            val pi = l.parts[i] ?: continue
            drawImage(pi.mask, maskTL[i], alpha = 0.55f, colorFilter = debugTints[i])
            val ce = centres[i]
            label.color = DebugColours[i % DebugColours.size].toArgb()
            drawIntoCanvas { it.nativeCanvas.drawText(BodyPart.entries[i].label, ce[0] - ce[2], ce[1], label) }
        }
    }
}

private fun phase(t: Long, periodMs: Long): Float = ((t % periodMs).toFloat() / periodMs) * 2f * PI.toFloat()

// ---------------------------------------------------------------- Still mode

/** Still when animations are off or battery saver is on (same rule as the ray backdrop, SM-7.2). */
@Composable
internal fun rememberMonsterStill(): Boolean {
    val context = LocalContext.current
    var still by remember { mutableStateOf(monsterStill(context)) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) { still = monsterStill(context) }
        }
        context.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    return still
}

private fun monsterStill(context: Context): Boolean {
    val animOff = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)
    val powerSave = (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
    return animOff || powerSave
}

// ---------------------------------------------------------------- Previews (SM-8.2)

private fun sampleReadings(states: Map<BodyPart, PartState>): List<PartReading> = BodyPart.entries.map { p ->
    val s = states[p] ?: PartState.ALIVE
    val years = when (s) { PartState.ALIVE -> -0.6; PartState.PATCHED -> 0.5; PartState.FAILING -> 1.8; PartState.NO_DATA -> null }
    PartReading(p, s, years, if (s == PartState.NO_DATA) null else "42", "40", p.habit, if (p == BodyPart.HEART) 62.0 else null)
}

@Composable
private fun PreviewWith(readings: List<PartReading>, still: Boolean = false, debug: Boolean = false, selected: BodyPart? = null, widthDp: Int = 380) {
    val context = LocalContext.current
    val layers = remember(widthDp) {
        // Same size the screen would pick for this width, so the preview shows the real layout (collage CB-1 to CB-3).
        val anchors = loadMonsterAnchors(context)
        val boxW = widthDp * context.resources.displayMetrics.density
        decodeMonsterLayers(context.resources, anchors, boxW.roundToInt().coerceAtLeast(1))
    }
    StitchedMonster(readings, {}, still = still, debugRegions = debug, layers = layers, initialSelected = selected)
}

@Preview(name = "Small phone", backgroundColor = 0xFF07050A, showBackground = true, widthDp = 320)
@Composable
private fun PreviewSmallPhone() = PreviewWith(sampleReadings(emptyMap()), widthDp = 320)

@Preview(name = "Tablet", backgroundColor = 0xFF07050A, showBackground = true, widthDp = 720)
@Composable
private fun PreviewTablet() = PreviewWith(sampleReadings(emptyMap()), widthDp = 720)

@Preview(name = "All alive", backgroundColor = 0xFF07050A, showBackground = true, widthDp = 380)
@Composable
private fun PreviewAlive() = PreviewWith(sampleReadings(emptyMap()))

@Preview(name = "All failing", backgroundColor = 0xFF07050A, showBackground = true, widthDp = 380)
@Composable
private fun PreviewFailing() = PreviewWith(sampleReadings(BodyPart.entries.associateWith { PartState.FAILING }))

@Preview(name = "Mixed", backgroundColor = 0xFF07050A, showBackground = true, widthDp = 380)
@Composable
private fun PreviewMixed() = PreviewWith(
    sampleReadings(mapOf(
        BodyPart.HEART to PartState.PATCHED, BodyPart.LUNGS to PartState.FAILING, BodyPart.EYES to PartState.FAILING,
        BodyPart.BELLY to PartState.NO_DATA, BodyPart.LEGS to PartState.PATCHED
    ))
)

/** Demo mode: the sample data's numbers as shown on Breakdown in demo mode. */
@Preview(name = "Demo mode", backgroundColor = 0xFF07050A, showBackground = true, widthDp = 380)
@Composable
private fun PreviewDemo() = PreviewWith(
    listOf(
        PartReading(BodyPart.BRAIN, PartState.ALIVE, -0.2, "7.6 h", "7.0 h", "Sleep", 7.6),
        PartReading(BodyPart.EYES, PartState.FAILING, 1.2, "64", "70", "Sleep consistency", 64.0),
        PartReading(BodyPart.HEART, PartState.PATCHED, 0.2, "63 bpm", "60 bpm", "Resting heart rate", 63.0),
        PartReading(BodyPart.LUNGS, PartState.FAILING, 4.2, "35 ml/kg/min", "48 ml/kg/min", "VO2max", 35.0),
        PartReading(BodyPart.NECK_BOLTS, PartState.ALIVE, -1.0, "0 min/wk", "10 min/wk", "Zone 4\u20135 minutes", 0.0),
        PartReading(BodyPart.VEINS, PartState.ALIVE, -0.3, "152 min/wk", "100 min/wk", "Zone 1\u20133 minutes", 152.0),
        PartReading(BodyPart.ARMS, PartState.ALIVE, -1.9, "63 min/wk", "40 min/wk", "Strength", 63.0),
        PartReading(BodyPart.BELLY, PartState.NO_DATA, null, null, "80.0 %", "Lean mass"),
        PartReading(BodyPart.LEGS, PartState.ALIVE, -0.5, "9,458/day", "8,000/day", "Steps", 9458.0)
    )
)

@Preview(name = "One part selected", backgroundColor = 0xFF07050A, showBackground = true, widthDp = 380)
@Composable
private fun PreviewSelected() = PreviewWith(sampleReadings(mapOf(BodyPart.HEART to PartState.PATCHED, BodyPart.LEGS to PartState.FAILING)), still = true, selected = BodyPart.HEART)

@Preview(name = "Reduced motion", backgroundColor = 0xFF07050A, showBackground = true, widthDp = 380)
@Composable
private fun PreviewStill() = PreviewWith(sampleReadings(emptyMap()), still = true)

@Preview(name = "Debug regions", backgroundColor = 0xFF07050A, showBackground = true, widthDp = 380)
@Composable
private fun PreviewDebug() = PreviewWith(sampleReadings(emptyMap()), still = true, debug = true)
