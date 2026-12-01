package com.watchage.ui.futureself

import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchage.futureself.AgingConstants
import com.watchage.futureself.Box as PxBox
import com.watchage.futureself.PumpkinLook
import com.watchage.futureself.PumpkinNumber
import com.watchage.futureself.PumpkinPlacement
import com.watchage.futureself.Timeline
import com.watchage.futureself.TimelineLook
import com.watchage.ui.components.rayBackdrop
import com.watchage.ui.house.stage.StageCompositor
import com.watchage.ui.theme.LabNotes
import com.watchage.ui.theme.MonsterDisplay
import com.watchage.ui.theme.Premium
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.math.sin

// ---------------------------------------------------------------- the switch clock

/** 0..1 through the 400 ms face crossfade after a switch at [switchedAt] (uptimeMillis). */
@Composable
internal fun rememberSwitchClock(switchedAt: Long, still: Boolean): Long {
    var t by remember { mutableLongStateOf(Long.MAX_VALUE) }
    LaunchedEffect(switchedAt, still) {
        if (switchedAt == 0L || still) { t = Long.MAX_VALUE; return@LaunchedEffect }
        while (true) {
            withFrameNanos { }
            t = SystemClock.uptimeMillis() - switchedAt
            if (t > PumpkinNumber.TOTAL_MS + 50) break
        }
    }
    return t
}

/** How "declining" the scene is right now (0 healthy, 1 declining), blended through the switch. */
internal fun decliningBlend(looks: Map<Timeline, TimelineLook>, now: Timeline, before: Timeline, sinceSwitchMs: Long): Float {
    val a = if (looks[before]?.declining == true) 1f else 0f
    val b = if (looks[now]?.declining == true) 1f else 0f
    val k = (sinceSwitchMs.toFloat() / AgingConstants.CROSSFADE_MS).coerceIn(0f, 1f)
    return a + (b - a) * k
}

// ---------------------------------------------------------------- backdrop and grade (FSV2-3.3 to 3.5)

/**
 * The app's light-ray backdrop, graded per future: a cool green fog and dimmer rays for the declining
 * self, a warm candle tint with a gentle flicker for the healthy one. [declining] blends the two.
 */
@Composable
internal fun CallBackdrop(declining: Float, still: Boolean, modifier: Modifier = Modifier) {
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(still) { if (!still) while (true) withFrameNanos { t = it / 1e9f } }
    Box(modifier.fillMaxSize().background(Color(0xFF07050A)).then(if (LocalInspectionMode.current) Modifier else Modifier.rayBackdrop())) {
        Canvas(Modifier.fillMaxSize()) {
            val healthy = 1f - declining
            val flicker = if (still) 0f else (0.5f * sin(t * 7.3f) + 0.3f * sin(t * 17.9f) + 0.2f * sin(t * 2.9f))
            // Dimmer rays for the declining self.
            drawRect(Color.Black.copy(alpha = 0.28f * declining))
            // Cool green fog low on the screen.
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color(0xFF4F7A5A).copy(alpha = 0.28f * declining)), startY = size.height * 0.35f))
            drawRect(Color(0xFF5E8F72).copy(alpha = 0.07f * declining), blendMode = BlendMode.Color)
            // Warm candle tint.
            drawRect(Color(0xFFFFB04A).copy(alpha = ((0.07f + 0.02f * flicker) * healthy).coerceIn(0f, 1f)))
        }
    }
}

/** A candle-flicker vignette on the screen edges (FSV2-6). */
@Composable
internal fun BoxScope.CandleVignette(still: Boolean) {
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(still) { if (!still) while (true) withFrameNanos { t = it / 1e9f } }
    Canvas(Modifier.matchParentSize()) {
        val f = if (still) 0f else (0.5f * sin(t * 9.1f) + 0.3f * sin(t * 23.7f) + 0.2f * sin(t * 3.3f))
        drawRect(Brush.radialGradient(
            listOf(Color.Transparent, Color(0xFF1A0A00).copy(alpha = 0.55f + 0.06f * f), Color.Black.copy(alpha = 0.85f)),
            center = Offset(size.width / 2, size.height * 0.45f), radius = size.maxDimension * 0.78f
        ))
    }
}

// ---------------------------------------------------------------- the pumpkin (FSV2-11)

/** The Home pumpkin's baked layers for one age, cropped to the pumpkin. */
internal class PumpkinArt(val body: ImageBitmap, val glow: ImageBitmap)

/** Builds the Home pumpkin for [age] (the same compositor and carved digits), off the main thread. */
@Composable
internal fun rememberPumpkinArt(age: Int?): PumpkinArt? {
    val context = LocalContext.current
    if (LocalInspectionMode.current) return null
    val art by produceState<PumpkinArt?>(null, age) {
        value = if (age == null) null else withContext(Dispatchers.Default) {
            runCatching {
                val layout = StageCompositor.loadLayout(context)
                val f = StageCompositor.build(context, layout, age.toString())
                val r = layout.pumpkinRadius * 1.15f
                val x = (layout.pumpkinCx - r).roundToInt().coerceAtLeast(0)
                val y = (layout.pumpkinCy - r).roundToInt().coerceAtLeast(0)
                val s = (2 * r).roundToInt()
                fun crop(b: Bitmap): ImageBitmap {
                    val w = s.coerceAtMost(b.width - x); val h = s.coerceAtMost(b.height - y)
                    val c = Bitmap.createBitmap(b, x, y, w, h)
                    // Half size: the pumpkin is blurred and about a third of the screen high.
                    return Bitmap.createScaledBitmap(c, w / 2, h / 2, true).also { if (it !== c) c.recycle() }.asImageBitmap()
                }
                val art = PumpkinArt(crop(f.pumpkin), crop(f.pumpkinGlow))
                listOf(f.floor, f.shadow, f.shadowSoft, f.floorGlow, f.pumpkin, f.pumpkinGlow).forEach { it.recycle() }
                f.digitMask?.recycle()
                art
            }.getOrNull()
        }
    }
    return art
}

private fun saturation(s: Float) = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(s) })

/**
 * The pumpkin behind the person's shoulder (FSV2-11): placed from the person's box, blurred a little,
 * its glow lighting the backdrop. It rots for the declining self and is fresh for the healthy one; on a
 * switch the body blends inside the face crossfade and the carved number goes out and relights.
 */
@Composable
internal fun CallPumpkin(
    looks: Map<Timeline, TimelineLook>, now: Timeline, before: Timeline, switchedAt: Long, still: Boolean,
    person: PxBox?, modifier: Modifier = Modifier
) {
    val t = rememberSwitchClock(switchedAt, still)
    val fromAge = looks[before]?.looksInt; val toAge = looks[now]?.looksInt
    val artTo = rememberPumpkinArt(toAge)
    val artFrom = rememberPumpkinArt(fromAge)
    var clock by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(still) { if (!still) while (true) withFrameNanos { clock = it / 1e9f } }
    val declining = decliningBlend(looks, now, before, t)
    val look = PumpkinLook.blend(PumpkinLook.FRESH, PumpkinLook.ROTTEN, declining)
    val showAge = PumpkinNumber.age(t, fromAge ?: 0, toAge ?: 0, still)
    val numberLevel = PumpkinNumber.level(t, still)
    val art = if (showAge == toAge) artTo ?: artFrom else artFrom ?: artTo
    Canvas(modifier.fillMaxSize().then(if (Build.VERSION.SDK_INT >= 31) Modifier.blur(2.5.dp) else Modifier)
        .semantics { contentDescription = "A carved pumpkin showing $showAge" }) {
        val box = person ?: PxBox(size.width * 0.18f, size.height * 0.2f, size.width * 0.82f, size.height)
        val spot = PumpkinPlacement.place(box, size.width, size.height)
        val r = spot.radius
        // Flicker: steady and warm when fresh, weaker and irregular when rotten.
        val wobble = if (still) 0f else (sin(clock * 6.1f) * (1 - look.flickerIrregular) + (sin(clock * 13.7f) * sin(clock * 2.3f)) * look.flickerIrregular)
        val glow = ((1f - look.flickerDepth) + look.flickerDepth * wobble).coerceIn(0f, 1f) * (1f - 0.35f * declining)
        // The glow lights the backdrop around it.
        drawCircle(Brush.radialGradient(listOf(Color(0xFFFF9A3C).copy(alpha = 0.35f * glow), Color.Transparent), center = Offset(spot.cx, spot.cy), radius = r * 2.2f),
            radius = r * 2.2f, center = Offset(spot.cx, spot.cy))
        if (art != null) {
            val dst = IntSize((2 * r).roundToInt(), (2 * r).roundToInt())
            val off = IntOffset((spot.cx - r).roundToInt(), (spot.cy - r).roundToInt())
            scale(1f, look.squashY, pivot = Offset(spot.cx, spot.cy + r)) {
                drawImage(art.body, dstOffset = off, dstSize = dst, colorFilter = saturation(look.saturation))
                drawImage(art.glow, dstOffset = off, dstSize = dst, alpha = (glow * numberLevel).coerceIn(0f, 1f), blendMode = BlendMode.Plus)
                // Darker edges as it rots.
                drawCircle(Brush.radialGradient(listOf(Color.Transparent, Color(0xFF0B0603).copy(alpha = look.edgeDarkening)), center = Offset(spot.cx, spot.cy), radius = r * 0.95f),
                    radius = r * 0.95f, center = Offset(spot.cx, spot.cy), blendMode = BlendMode.SrcAtop)
            }
        } else {
            drawSimplePumpkin(spot.cx, spot.cy, r, look, glow * numberLevel)
        }
        // Faint green fog at its base.
        if (look.fogAlpha > 0.01f) drawOval(Brush.radialGradient(listOf(Color(0xFF7FB38A).copy(alpha = look.fogAlpha), Color.Transparent),
            center = Offset(spot.cx, spot.cy + r * 0.9f), radius = r * 1.3f),
            topLeft = Offset(spot.cx - r * 1.4f, spot.cy + r * 0.55f), size = Size(r * 2.8f, r * 0.7f))
    }
}

/** A vector stand-in for previews (no baked art there). */
private fun DrawScope.drawSimplePumpkin(cx: Float, cy: Float, r: Float, look: PumpkinLook, glow: Float) {
    val body = Color(0xFFE0782A)
    for (k in -2..2) drawOval(body.copy(alpha = 0.95f), topLeft = Offset(cx - r * 0.55f + k * r * 0.22f, cy - r * 0.8f * look.squashY), size = Size(r * 1.1f, r * 1.6f * look.squashY))
    drawRect(Color(0xFF3D5A2A), topLeft = Offset(cx - r * 0.06f, cy - r * 0.95f), size = Size(r * 0.12f, r * 0.25f))
    drawCircle(Color(0xFFFFD27A).copy(alpha = 0.7f * glow), radius = r * 0.25f, center = Offset(cx, cy))
    drawCircle(Color.Black.copy(alpha = look.edgeDarkening), radius = r * 0.9f, center = Offset(cx, cy), style = androidx.compose.ui.graphics.drawscope.Stroke(r * 0.2f))
}

/** A small static pumpkin with its looks age, for the end card. */
@Composable
internal fun SmallPumpkin(look: TimelineLook, modifier: Modifier = Modifier) {
    val art = rememberPumpkinArt(look.looksInt)
    val pl = PumpkinLook.of(look.declining)
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2
            if (art != null) {
                scale(1f, pl.squashY, pivot = Offset(size.width / 2, size.height)) {
                    drawImage(art.body, dstOffset = IntOffset.Zero, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), colorFilter = saturation(pl.saturation))
                    drawImage(art.glow, dstOffset = IntOffset.Zero, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), alpha = 0.9f, blendMode = BlendMode.Plus)
                }
            } else drawSimplePumpkin(size.width / 2, size.height / 2, r, pl, 1f)
        }
        if (art == null) Text(look.looksInt.toString(), color = Color.White, fontFamily = MonsterDisplay, fontSize = 18.sp)
    }
}

// ---------------------------------------------------------------- the switch pill (FSV2-2.5, 2.6)

/** "A <-> B" with each future's label above it. Hidden when only one future rendered. */
@Composable
internal fun SwitchPill(looks: Map<Timeline, TimelineLook>, now: Timeline, available: List<Timeline>, onSwitch: () -> Unit, modifier: Modifier = Modifier) {
    if (available.size < 2) return
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Timeline.entries.forEach { t ->
                Text(looks[t]?.title ?: t.label, color = if (t == now) Color.White else Color.White.copy(alpha = 0.6f), fontFamily = LabNotes, fontSize = 11.sp, textAlign = TextAlign.Center)
            }
        }
        Row(
            Modifier.padding(top = 4.dp).clip(RoundedCornerShape(50)).background(Color(0x99000000)).clickable(onClick = onSwitch)
                .heightIn(min = 40.dp).padding(horizontal = 16.dp, vertical = 8.dp)
                .semantics { role = Role.Switch; contentDescription = "Switch future. Now: ${looks[now]?.title ?: now.label}" },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("A", color = if (now == Timeline.AS_IS) Premium.Lamp else Color.White.copy(alpha = 0.6f), fontFamily = LabNotes, fontSize = 16.sp)
            Text("\u21C4", color = Color.White, fontSize = 16.sp)
            Text("B", color = if (now == Timeline.FIXED) Premium.Lamp else Color.White.copy(alpha = 0.6f), fontFamily = LabNotes, fontSize = 16.sp)
        }
    }
}

// ---------------------------------------------------------------- bat-wing End (FSV2-6)

/** The red End button, shaped like spread bat wings. No WhatsApp green anywhere. */
@Composable
internal fun BatWingEnd(onClick: () -> Unit, size: Int = 64) {
    Canvas(Modifier.size((size * 1.4f).dp, size.dp).clickable(onClick = onClick).semantics { contentDescription = "End call"; role = Role.Button }) {
        val w = this.size.width; val h = this.size.height
        val p = Path().apply {
            moveTo(w * 0.5f, h * 0.22f)
            cubicTo(w * 0.62f, h * 0.05f, w * 0.82f, h * 0.08f, w, h * 0.18f)
            quadraticBezierTo(w * 0.9f, h * 0.45f, w * 0.96f, h * 0.72f)
            quadraticBezierTo(w * 0.85f, h * 0.6f, w * 0.78f, h * 0.78f)
            quadraticBezierTo(w * 0.7f, h * 0.62f, w * 0.62f, h * 0.84f)
            quadraticBezierTo(w * 0.56f, h * 0.7f, w * 0.5f, h * 0.9f)
            quadraticBezierTo(w * 0.44f, h * 0.7f, w * 0.38f, h * 0.84f)
            quadraticBezierTo(w * 0.3f, h * 0.62f, w * 0.22f, h * 0.78f)
            quadraticBezierTo(w * 0.15f, h * 0.6f, w * 0.04f, h * 0.72f)
            quadraticBezierTo(w * 0.1f, h * 0.45f, 0f, h * 0.18f)
            cubicTo(w * 0.18f, h * 0.08f, w * 0.38f, h * 0.05f, w * 0.5f, h * 0.22f)
            close()
        }
        drawPath(p, Color(0xFFD21F3C))
        // A small handset glyph in the middle.
        drawRoundRect(Color.White, topLeft = Offset(w * 0.4f, h * 0.42f), size = Size(w * 0.2f, h * 0.12f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(h * 0.06f))
    }
}

// ---------------------------------------------------------------- end card (FSV2-7)

@Composable
internal fun EndCardContent(
    looks: Map<Timeline, TimelineLook>, faceA: @Composable () -> Unit, faceB: @Composable () -> Unit,
    action: String?, reminderSet: Boolean, onRemind: (() -> Unit)?, onClose: () -> Unit
) {
    val a = looks[Timeline.AS_IS]; val b = looks[Timeline.FIXED]
    Column(Modifier.fillMaxSize().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Spacer(Modifier.height(24.dp))
        Text("The line goes quiet.", color = Color.White, fontFamily = MonsterDisplay, fontSize = 26.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOfNotNull(a?.let { it to faceA }, b?.let { it to faceB }).forEach { (look, face) ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFF15101A))) { face() }
                    Text(look.title, color = Color.White, fontFamily = LabNotes, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
                    SmallPumpkin(look, Modifier.size(64.dp).padding(top = 4.dp))
                    Text("looks ${look.looksInt}", color = Color.White.copy(alpha = 0.75f), fontFamily = LabNotes, fontSize = 12.sp)
                }
            }
        }
        if (a != null && b != null) Text("${com.watchage.futureself.AgingMath.yearsApart(a, b)} years apart", color = Premium.Lamp, fontFamily = LabNotes, fontSize = 20.sp)
        if (action != null && onRemind != null) {
            Text(action, color = Color.White, fontFamily = LabNotes, fontSize = 16.sp, textAlign = TextAlign.Center)
            androidx.compose.material3.Button(onClick = onRemind, enabled = !reminderSet, colors = lamp(), modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (reminderSet) "Reminder set for tonight" else "Remind me", color = Premium.Void, fontSize = 15.sp)
            }
        }
        Spacer(Modifier.weight(1f))
        Text("An illustration, not a diagnosis.", color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp)
        androidx.compose.material3.OutlinedButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text("Close", color = Premium.TextPrimary, fontSize = 15.sp) }
    }
}

@Composable
private fun Text(text: String, color: Color, fontFamily: androidx.compose.ui.text.font.FontFamily? = null, fontSize: androidx.compose.ui.unit.TextUnit, textAlign: TextAlign? = null, modifier: Modifier = Modifier) =
    androidx.compose.material3.Text(text, color = color, fontFamily = fontFamily, fontSize = fontSize, textAlign = textAlign, modifier = modifier)
