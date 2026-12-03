package com.watchage.wear

import android.content.Context
import android.graphics.Bitmap
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.SwipeToDismissBox
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.remote.interactions.RemoteActivityHelper
import com.watchage.wear.shared.WatchSummary
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

private const val BOB_DP = 4f
private const val BOB_PERIOD_MS = 5000f
private const val FLICKER_SEED = 11L
private val Dim = Color(0xFFB9A9C9)
private const val MAX_DIM = 0.45f   // the deepest flicker dims the age by 45%, like the face

/** A black layer whose opacity follows the glowing age's brightness, so dimming it dims only the age. */
private fun ageShadow(ambient: Bitmap): ImageBitmap {
    val w = ambient.width
    val h = ambient.height
    val px = IntArray(w * h)
    ambient.getPixels(px, 0, w, 0, 0, w, h)
    for (i in px.indices) {
        val c = px[i]
        val lum = (((c shr 16) and 255) * 3 + ((c shr 8) and 255) * 6 + (c and 255)) / 10
        val a = minOf(255, lum * 2) * ((c ushr 24) and 255) / 255
        px[i] = a shl 24
    }
    return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/**
 * The watch app (spec wear WR-3, round-rooms): the pumpkin page, then the nine rooms in a round list; a room opens its detail.
 * Tap the pumpkin to open the phone app's Home.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch { SummaryListenerService.pullLatest(applicationContext) }
        setContent { MaterialTheme { HauntApp(onOpenPhone = ::openPhone) } }
    }

    private fun openPhone() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("hauntspan://home")).addCategory(Intent.CATEGORY_BROWSABLE)
        runCatching { RemoteActivityHelper(this, Executors.newSingleThreadExecutor()).startRemoteActivity(intent) }
        Toast.makeText(this, "Opening on your phone", Toast.LENGTH_SHORT).show()
    }
}

private fun animationsOff(context: Context): Boolean = runCatching {
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
}.getOrDefault(false)

/**
 * The app's two screens (spec wear round-rooms): the house list (the pumpkin page, then the rooms) and a room's detail over it. The
 * list's scroll state lives here, so swiping a detail away returns to the same place.
 */
@Composable
private fun HauntApp(onOpenPhone: () -> Unit) {
    val context = LocalContext.current
    val snap by SummaryStore.flow(context).collectAsState()
    val summary = snap?.summary
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    var open by rememberSaveable { mutableIntStateOf(-1) }
    val room = summary?.rooms?.getOrNull(open)
    val now = System.currentTimeMillis()
    val list: @Composable () -> Unit = { HouseList(summary, now, listState, onOpenRoom = { open = it }) { PumpkinPage(snap, onOpenPhone) } }
    if (room == null || summary == null) {
        list()
    } else {
        SwipeToDismissBox(onDismissed = { open = -1 }, backgroundKey = "house", contentKey = "room-$open") { isBackground ->
            if (isBackground) list() else RoomDetail(room, summary, now, onOpenPhone)
        }
    }
}

/** The pumpkin full screen on black, bobbing, with only the age flickering (unchanged; spec wear WR-3). Tap opens the phone's Home. */
@Composable
private fun PumpkinPage(snap: SummaryStore.Snapshot?, onTap: () -> Unit) {
    val context = LocalContext.current
    val summary = snap?.summary
    val still = remember { animationsOff(context) }
    val flicker = remember(summary?.badNight) { WatchFlicker(FLICKER_SEED, summary?.badNight == true) }
    var level by remember { mutableFloatStateOf(1f) }
    var timeMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(still, flicker) {
        if (still) return@LaunchedEffect
        val start = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                timeMs = (now - start) / 1_000_000
                level = flicker.levelAt(timeMs)
            }
        }
    }

    val bobPx = with(LocalDensity.current) { BOB_DP.dp.toPx() }
    val lift = if (still) 0f else (sin(timeMs / BOB_PERIOD_MS * 2 * PI).toFloat() * 0.5f + 0.5f)

    Box(
        Modifier.fillMaxSize().background(Color.Black).clickable(onClick = onTap),
        contentAlignment = Alignment.Center
    ) {
        val pumpkin = snap?.pumpkin
        val ageMask = remember(snap?.ambient) { snap?.ambient?.let(::ageShadow) }
        if (pumpkin != null) {
            // Only the age flickers: a dark layer shaped like the age's glow fades in and out.
            val dark = ((1f - level.coerceIn(0f, 1f)) * MAX_DIM).coerceIn(0f, 1f)
            Box(Modifier.fillMaxSize().graphicsLayer { translationY = -lift * bobPx }) {
                Image(
                    bitmap = pumpkin.asImageBitmap(),
                    contentDescription = summary?.let { "Equivalent age ${it.age}" } ?: "Hauntspan",
                    modifier = Modifier.fillMaxSize()
                )
                if (ageMask != null && dark > 0f) {
                    Image(bitmap = ageMask, contentDescription = null, alpha = dark, modifier = Modifier.fillMaxSize())
                }
            }
        }
        Column(
            Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(bottom = 22.dp, start = 30.dp, end = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            when {
                summary == null -> Text("Open Hauntspan on your phone", color = Dim, fontSize = 12.sp, textAlign = TextAlign.Center)
                summary.isStale(System.currentTimeMillis()) -> {
                    Text(WatchSummary.STALE_TEXT, color = Dim, fontSize = 11.sp, textAlign = TextAlign.Center)
                    Text("last known age ${summary.age}", color = Dim, fontSize = 11.sp)
                }
                else -> {
                    Text(summary.rangeText(), color = Dim, fontSize = 11.sp)
                    Text(summary.ghostText(), color = Dim, fontSize = 11.sp)
                }
            }
        }
    }
}
