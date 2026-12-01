package com.watchage.ui.portrait

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import com.watchage.portrait.FrameArt
import com.watchage.portrait.ParlourArt
import com.watchage.portrait.PortraitCutout
import com.watchage.ui.house.stage.LampFlicker
import com.watchage.portrait.PortraitBuilder
import com.watchage.portrait.PortraitStage
import com.watchage.portrait.PortraitState
import com.watchage.portrait.PortraitStore
import com.watchage.portrait.PortraitStyle
import com.watchage.ui.components.GlassCard
import com.watchage.ui.components.LocalBottomBarPadding
import com.watchage.ui.theme.Premium
import com.watchage.ui.theme.PremiumType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/** Shown on the setup screen and in About (PR-2.1). */
const val PORTRAIT_PRIVACY_LINE = "Your photos never leave this phone."

private const val ANIM_MS = 2000
/** The frame's moulding, as a share of the frame's width (matches the overlay's edge band). */
private const val FRAME_BAND = 0.06f

internal fun animationsOff(context: Context): Boolean = runCatching {
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
}.getOrDefault(false)

// ---------------------------------------------------------------- Breakdown card

/**
 * The Portrait card at the top of Breakdown (PR-7.4). [targetStage] comes from the age gap.
 * Not set up yet: a short invite that opens the setup screen.
 */
@Composable
fun PortraitCard(targetStage: Int, onOpen: () -> Unit, onSetup: () -> Unit, ageText: String = "-", badSleep: Boolean = false) {
    val store = PortraitStore.get(LocalContext.current)
    val state by store.state.collectAsState()
    if (!state.hasOriginal) {
        GlassCard(Modifier.fillMaxWidth(), onClick = onSetup) {
            Text("THE PORTRAIT", style = PremiumType.Section)
            Spacer(Modifier.height(6.dp))
            Text("A painted portrait of you that rots or heals with your age.", style = PremiumType.Body)
            Spacer(Modifier.height(4.dp))
            Text("Set up my portrait", style = PremiumType.Body.copy(color = Premium.Lamp))
        }
        return
    }
    GlassCard(Modifier.fillMaxWidth(), onClick = onOpen) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("THE PORTRAIT", style = PremiumType.Section)
            Text(PortraitStage.NAMES[targetStage], style = PremiumType.Small)
        }
        Spacer(Modifier.height(10.dp))
        FramedPortrait(state, targetStage, demoStage = null, modifier = Modifier.fillMaxWidth(), ageText = ageText, badSleep = badSleep)
    }
}

// ---------------------------------------------------------------- Full screen

/** The full-screen frame (PR-7.4), with the hidden demo slider (PR-9.1). */
@Composable
fun PortraitScreen(
    targetStage: Int,
    isDemoMode: Boolean,
    onBack: () -> Unit,
    onSetup: () -> Unit,
    ageText: String = "-",
    badSleep: Boolean = false,
    /** The real age, so the demo slider can show a matching Hauntspan age on the nameplate. */
    realAge: Double? = null
) {
    BackHandler(onBack = onBack)
    val store = PortraitStore.get(LocalContext.current)
    val state by store.state.collectAsState()
    // Demo mode: the stage slider is always shown (PR-9.1). It takes over once it is moved.
    var sliderOn by remember { mutableStateOf(false) }
    var demo by remember { mutableFloatStateOf(targetStage.toFloat()) }

    Column(
        Modifier.fillMaxSize().background(Premium.Void).padding(16.dp).padding(LocalBottomBarPadding.current),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("Back", color = Premium.Lamp) }
            TextButton(onClick = onSetup) { Text("Change my portrait", color = Premium.TextSecondary) }
        }
        Spacer(Modifier.weight(1f))
        if (state.hasOriginal) {
            Box(Modifier.fillMaxWidth()) {
                val sliding = isDemoMode && sliderOn
                // Demo: the nameplate shows the age that would give the slider's stage.
                val shownAge = if (sliding && realAge != null) "%.0f".format(realAge + PortraitStage.demoGap(demo)) else ageText
                FramedPortrait(
                    state, targetStage, demoStage = if (sliding) demo else null,
                    modifier = Modifier.fillMaxWidth(), ageText = shownAge, badSleep = badSleep
                )
            }
            val shown = if (isDemoMode && sliderOn) demo.roundToInt() else targetStage
            Text(
                "${PortraitStage.NAMES[shown]} \u00b7 ${if (state.style == PortraitStyle.ROT) "Rot" else "Critters"}",
                style = PremiumType.Body,
                modifier = Modifier.align(Alignment.CenterHorizontally)
            )
            if (isDemoMode) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("DEMO \u00b7 STAGE", style = PremiumType.Section)
                    if (sliderOn) {
                        TextButton(onClick = { sliderOn = false; demo = targetStage.toFloat() }) {
                            Text("Back to my age", color = Premium.Lamp)
                        }
                    }
                }
                Slider(
                    value = demo,
                    onValueChange = { demo = it; sliderOn = true },
                    valueRange = 0f..PortraitStage.MAX.toFloat(),
                    colors = SliderDefaults.colors(thumbColor = Premium.Lamp, activeTrackColor = Premium.Lamp)
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    PortraitStage.NAMES.forEach { Text(it, style = PremiumType.Small) }
                }
            }
        }
        Spacer(Modifier.weight(1f))
    }
}

// ---------------------------------------------------------------- The framed portrait

/**
 * Gold frame, the portrait (Rot: stage crossfade; Critters: the original), candle light and the
 * decay overlay. Animates from the last shown stage to [targetStage] in about 2 s (PR-7.2), or
 * shows [demoStage] directly when the demo slider is on.
 */
@Composable
fun FramedPortrait(
    state: PortraitState,
    targetStage: Int,
    demoStage: Float?,
    modifier: Modifier = Modifier,
    ageText: String = "-",
    badSleep: Boolean = false
) {
    val context = LocalContext.current
    val store = PortraitStore.get(context)
    val still = remember { animationsOff(context) }

    // v6: make the person mask once for a portrait saved before the cutout existed (PR-13.3).
    LaunchedEffect(state.hasOriginal, state.hasMask, state.noPerson) {
        if (state.hasOriginal && !state.hasMask && !state.noPerson) {
            withContext(Dispatchers.Default) {
                val original = store.loadOriginal() ?: return@withContext
                val mask = runCatching { PortraitCutout.makeMask(original) }.getOrNull()
                store.saveMask(mask)
                original.recycle()
            }
        }
    }

    // The person: stages (Rot) or the original (Critters), cut out by the mask when there is one.
    val images by produceState<List<ImageBitmap?>>(emptyList(), state.version, state.style) {
        value = withContext(Dispatchers.IO) {
            val mask = if (state.hasMask) store.loadMask() else null
            val raw = if (state.style == PortraitStyle.ROT) (0 until PortraitStage.COUNT).map { store.loadStage(it) }
            else listOf(store.loadOriginal())
            raw.map { b ->
                if (b == null) null
                else if (mask == null) b.asImageBitmap()
                else PortraitCutout.apply(b, mask).also { b.recycle() }.asImageBitmap()
            }.also { mask?.recycle() }
        }
    }
    val cutout = state.hasMask

    val start = remember { state.lastShownStage.takeIf { it >= 0 }?.toFloat() ?: targetStage.toFloat() }
    val anim = remember { Animatable(start) }
    LaunchedEffect(targetStage, still) {
        if (still) anim.snapTo(targetStage.toFloat())
        else anim.animateTo(targetStage.toFloat(), tween(ANIM_MS, easing = FastOutSlowInEasing))
        store.setLastShownStage(targetStage)
    }
    val f = demoStage ?: anim.value
    // Critters style: background and frame stay at stage 0 (PR-16.1).
    val rot = state.style == PortraitStyle.ROT
    val bgStage = if (rot) ParlourArt.stageFor(f) else 0f
    val frameStage = if (rot) f.coerceIn(0f, PortraitStage.MAX.toFloat()) else 0f

    // Static layers, baked per stage at the drawn size and cached (PR-16.2).
    var sizePx by remember { mutableIntStateOf(0) }
    val layers = remember { PortraitLayers() }
    val bgLo = floor(bgStage).toInt()
    val bgHi = ceil(bgStage).toInt()
    val frLo = floor(frameStage).toInt()
    val frHi = ceil(frameStage).toInt()
    LaunchedEffect(sizePx, bgLo, bgHi, frLo, frHi, cutout) {
        if (sizePx > 0) layers.prepare(sizePx, if (cutout) intArrayOf(bgLo, bgHi) else IntArray(0), intArrayOf(frLo, frHi), "")
    }
    val flicker = remember(badSleep) { LampFlicker(PUMPKIN_FLICKER_SEED, badSleep) }

    // Candle light: a slow, soft breathing glow (no dips, no flashes); still when animations are off.
    var timeS by remember { mutableFloatStateOf(0f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    if (!still) {
        LaunchedEffect(lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val t0 = withFrameNanos { it }
                while (true) withFrameNanos { timeS = (it - t0) / 1_000_000_000f }
            }
        }
    }

    Box(
        modifier.aspectRatio(1f).semantics {
            contentDescription = "Your portrait, ${PortraitStage.NAMES[f.roundToInt().coerceIn(0, PortraitStage.MAX)]}"
        }
    ) {
        Canvas(Modifier.fillMaxSize().onSizeChanged { sizePx = minOf(it.width, it.height) }) {
            val w = size.minDimension
            val inset = w * FRAME_BAND
            val picOffset = IntOffset(inset.roundToInt(), inset.roundToInt())
            val picSize = IntSize((w - 2 * inset).roundToInt(), (w - 2 * inset).roundToInt())
            drawRect(Color.Black, Offset(inset, inset), Size(w - 2 * inset, w - 2 * inset))
            if (cutout) {
                // Parlour behind the person (PR-14): room crossfade, pumpkin glow, drifting mist.
                val roomLo = layers.room(bgLo)
                val roomHi = layers.room(bgHi)
                roomLo?.let { drawPicture(it, picOffset, picSize, 1f) }
                if (bgHi != bgLo) roomHi?.let { drawPicture(it, picOffset, picSize, bgStage - bgLo) }
                val level = if (still) 1f else flicker.levelAt((timeS * 1000f).toLong())
                layers.glow?.let { drawPicture(it, picOffset, picSize, (level * ParlourArt.glowFactor(bgStage)).coerceIn(0f, 1f)) }
                layers.mist?.let { mist ->
                    clipRect(inset, inset, w - inset, w - inset) {
                        drawMist(mist, picOffset, picSize, timeS * MIST_SPEED_A, 0.6f, 0.26f)
                        drawMist(mist, picOffset, picSize, timeS * MIST_SPEED_B + 0.37f, 0.72f, 0.18f)
                    }
                }
            }
            if (images.size == 1) {
                images[0]?.let { drawPicture(it, picOffset, picSize, 1f) }
            } else if (images.size == PortraitStage.COUNT) {
                val c = f.coerceIn(0f, PortraitStage.MAX.toFloat())
                val lo = floor(c).toInt()
                val hi = ceil(c).toInt()
                images[lo]?.let { drawPicture(it, picOffset, picSize, 1f) }
                if (hi != lo) images[hi]?.let { drawPicture(it, picOffset, picSize, c - lo) }
            }
            candleLight(w, inset, if (still) 1f else candle(timeS))
            // Themed frame (PR-15), crossfaded between whole stages; plain gold until it is baked.
            val frameLo = layers.frame(frLo)
            if (frameLo == null) goldFrame(w, inset)
            else {
                drawImage(frameLo, dstSize = IntSize(w.roundToInt(), w.roundToInt()))
                if (frHi != frLo) layers.frame(frHi)?.let {
                    drawImage(it, dstSize = IntSize(w.roundToInt(), w.roundToInt()), alpha = frameStage - frLo)
                }
                // The age is drawn live, so it follows the real age and the demo slider.
                drawIntoCanvas { FrameArt.drawNameplateText(it.nativeCanvas, w, ageText) }
            }
        }
        PortraitOverlay(stage = f, noSpiders = state.noSpiders, frozen = still, modifier = Modifier.fillMaxSize())
    }
}

private fun DrawScope.drawPicture(image: ImageBitmap, offset: IntOffset, size: IntSize, alpha: Float) {
    drawImage(image, srcOffset = IntOffset.Zero, srcSize = IntSize(image.width, image.height), dstOffset = offset, dstSize = size, alpha = alpha)
}

/** 0.9..1.0, two slow sines: a candle's breathing, at most about one swell a second. */
private fun candle(t: Float): Float = 0.95f + 0.03f * sin(t * 4.1f) + 0.02f * sin(t * 7.3f + 1.3f)

private fun DrawScope.candleLight(w: Float, inset: Float, level: Float) {
    val warm = Color(0xFFE29A52)
    drawRect(
        Brush.radialGradient(
            listOf(warm.copy(alpha = 0.16f * level), Color.Transparent),
            center = Offset(w * 0.25f, w * 0.2f), radius = w * 0.8f
        ),
        Offset(inset, inset), Size(w - 2 * inset, w - 2 * inset)
    )
    // Edges fall into shadow, a little more when the candle dips.
    drawRect(
        Brush.radialGradient(
            listOf(Color.Transparent, Color.Black.copy(alpha = 0.35f + 0.25f * (1f - level))),
            center = Offset(w / 2f, w * 0.45f), radius = w * 0.72f
        ),
        Offset(inset, inset), Size(w - 2 * inset, w - 2 * inset)
    )
}

/** Dark gold frame: layered bands, a bright inner lip and a black bevel (design D-6). */
private fun DrawScope.goldFrame(w: Float, band: Float) {
    val gold = Brush.linearGradient(
        listOf(Color(0xFF6B5020), Color(0xFF3A2A0E), Color(0xFF8C6A2C), Color(0xFF2A1E0A)),
        start = Offset.Zero, end = Offset(w, w)
    )
    drawRect(gold, Offset(band / 2f, band / 2f), Size(w - band, w - band), style = Stroke(band))
    drawRect(Color(0xFFC8A04A).copy(alpha = 0.55f), Offset(band * 0.3f, band * 0.3f), Size(w - band * 0.6f, w - band * 0.6f), style = Stroke(1.5f))
    drawRect(Color(0xFFC8A04A).copy(alpha = 0.7f), Offset(band * 0.85f, band * 0.85f), Size(w - band * 1.7f, w - band * 1.7f), style = Stroke(1.2f))
    drawRect(Color.Black.copy(alpha = 0.8f), Offset(band, band), Size(w - 2 * band, w - 2 * band), style = Stroke(2.5f))
}

// ---------------------------------------------------------------- Setup

/** Camera intent with a front-camera hint (camera apps that know the extras open the front one). */
private class TakeFrontPicture : ActivityResultContracts.TakePicture() {
    override fun createIntent(context: Context, input: Uri): Intent = super.createIntent(context, input).apply {
        putExtra("android.intent.extras.CAMERA_FACING", 1)
        putExtra("android.intent.extras.LENS_FACING_FRONT", 1)
        putExtra("android.intent.extra.USE_FRONT_CAMERA", true)
    }
}

/**
 * "Set up my portrait" (PR-3): take a selfie or pick one, check the face, then build the 5 stages
 * on the phone (shader route, PR-4.5). Nothing is uploaded.
 */
@Composable
fun PortraitSetupScreen(onDone: () -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val store = PortraitStore.get(context)
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val camFile = remember { File(File(context.cacheDir, "portrait_cam").apply { mkdirs() }, "selfie.jpg") }
    val camUri = remember { FileProvider.getUriForFile(context, context.packageName + ".portrait", camFile) }

    fun process(uri: Uri, fromCamera: Boolean) {
        busy = true
        message = null
        scope.launch {
            val result = withContext(Dispatchers.Default) { PortraitBuilder.build(context.contentResolver, uri) }
            if (fromCamera) camFile.delete()
            when (result) {
                is PortraitBuilder.Result.Ok -> {
                    // Person cutout, on the phone (PR-13); null = no person found, shown as before.
                    val mask = withContext(Dispatchers.Default) { runCatching { PortraitCutout.makeMask(result.original) }.getOrNull() }
                    withContext(Dispatchers.IO) { store.save(result.original, result.stages, mask) }
                    mask?.recycle()
                    result.stages.forEach(Bitmap::recycle)
                    result.original.recycle()
                    busy = false
                    onDone()
                }
                is PortraitBuilder.Result.Retake -> { busy = false; message = result.message }
            }
        }
    }

    val camera = rememberLauncherForActivityResult(TakeFrontPicture()) { ok ->
        if (ok) process(camUri, fromCamera = true) else camFile.delete()
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { process(it, fromCamera = false) }
    }

    Column(
        Modifier.fillMaxSize().background(Premium.Void).verticalScroll(rememberScrollState()).padding(16.dp)
            .padding(LocalBottomBarPadding.current),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TextButton(onClick = onBack) { Text("Back", color = Premium.Lamp) }
        Text("Set up my portrait", style = PremiumType.CardTitle)
        Text(
            "One photo of your face, looking straight at the camera. Hauntspan paints five versions of it, " +
                "from healthy to decayed, and shows the one that matches your age.",
            style = PremiumType.Body
        )
        Text(PORTRAIT_PRIVACY_LINE, style = PremiumType.Body.copy(color = Premium.TextPrimary))
        if (busy) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(color = Premium.Lamp, modifier = Modifier.padding(end = 12.dp))
                Text("Painting your portrait\u2026", style = PremiumType.Body)
            }
        } else {
            GlassCard(Modifier.fillMaxWidth(), onClick = { camera.launch(camUri) }) {
                Text("Take a selfie", style = PremiumType.Body.copy(color = Premium.Lamp))
            }
            GlassCard(Modifier.fillMaxWidth(), onClick = {
                gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }) {
                Text("Pick from gallery", style = PremiumType.Body.copy(color = Premium.Lamp))
            }
        }
        message?.let { Text(it, style = PremiumType.Body.copy(color = Premium.Bad)) }
    }
}

// ---------------------------------------------------------------- About settings

/**
 * The Portrait's settings in About (PR-1.1, PR-6.5, PR-10.2): style, No spiders, and
 * "Delete my portrait" with a confirm, plus the privacy line.
 */
@Composable
fun PortraitSettings() {
    val store = PortraitStore.get(LocalContext.current)
    val state by store.state.collectAsState()
    var confirm by remember { mutableStateOf(false) }

    GlassCard(Modifier.fillMaxWidth()) {
        Text("THE PORTRAIT", style = PremiumType.Section)
        Spacer(Modifier.height(6.dp))
        Text(PORTRAIT_PRIVACY_LINE + " The five versions are painted on the phone.", style = PremiumType.Body)
        Spacer(Modifier.height(8.dp))
        Text("Portrait style", style = PremiumType.Body.copy(color = Premium.TextPrimary))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StyleChoice("Rot", "Your face decays", state.style == PortraitStyle.ROT, enabled = state.stagesReady) {
                store.setStyle(PortraitStyle.ROT)
            }
            StyleChoice("Critters", "Your photo, only critters", state.style == PortraitStyle.CRITTERS, enabled = true) {
                store.setStyle(PortraitStyle.CRITTERS)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("No spiders", style = PremiumType.Body.copy(color = Premium.TextPrimary))
                Text("More cobwebs instead.", style = PremiumType.Small)
            }
            androidx.compose.material3.Switch(
                checked = state.noSpiders,
                onCheckedChange = store::setNoSpiders,
                colors = androidx.compose.material3.SwitchDefaults.colors(
                    checkedThumbColor = Premium.Void,
                    checkedTrackColor = Premium.Lamp,
                    uncheckedThumbColor = Premium.TextSecondary,
                    uncheckedTrackColor = Premium.CardEdge
                )
            )
        }
        if (state.hasOriginal) {
            TextButton(onClick = { confirm = true }) { Text("Delete my portrait", color = Premium.Bad) }
        }
    }

    if (confirm) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Delete my portrait?") },
            text = { Text("Your photo and its five versions are wiped from this phone.") },
            confirmButton = {
                TextButton(onClick = { store.deleteAll(); confirm = false }) { Text("Delete", color = Premium.Bad) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Keep", color = Premium.Lamp) } },
            containerColor = Premium.Card,
            titleContentColor = Premium.TextPrimary,
            textContentColor = Premium.TextSecondary
        )
    }
}

@Composable
private fun StyleChoice(title: String, subtitle: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val color = when {
        !enabled -> Premium.TextMuted
        selected -> Premium.Lamp
        else -> Premium.TextPrimary
    }
    Column(
        Modifier
            .background(if (selected) Premium.CardWarm else Color.Transparent, androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
            .then(Modifier.padding(1.dp))
            .pointerInput(enabled) { if (enabled) detectTapGestures(onTap = { onClick() }) }
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(title, style = PremiumType.Body.copy(color = color))
        Text(subtitle, style = PremiumType.Small)
    }
}
