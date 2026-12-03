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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import com.watchage.wear.shared.WatchRoom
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
 * The watch app (spec wear WR-3): the pumpkin full screen on black, bobbing and flickering like the
 * phone, with the range and ghost count below. Tap opens the phone app's Home.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch { SummaryListenerService.pullLatest(applicationContext) }
        setContent { MaterialTheme { PumpkinScreen(onTap = ::openPhone) } }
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

@Composable
private fun PumpkinScreen(onTap: () -> Unit) {
    val context = LocalContext.current
    val snap by SummaryStore.flow(context).collectAsState()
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

    val rooms = summary?.rooms.orEmpty()
    val listState = rememberLazyListState()
    val crown = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { runCatching { crown.requestFocus() } }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().background(Color.Black)
            .onRotaryScrollEvent { e -> scope.launch { listState.scrollBy(e.verticalScrollPixels) }; true }
            .focusRequester(crown).focusable()
    ) {
      item {
        Box(
        Modifier.fillParentMaxSize().background(Color.Black).clickable(onClick = onTap),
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
      if (rooms.isNotEmpty()) {
          item { Text("THE NINE ROOMS", color = Dim, fontSize = 10.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp)) }
          items(rooms) { RoomRow(it, onTap) }
          item { Spacer(Modifier.height(36.dp)) }
      }
    }
}

private val GoodColor = Color(0xFF6FCF97)
private val OkayColor = Color(0xFFF2C94C)
private val BadColor = Color(0xFFEB5757)

/** One room, the full width of the screen: room and state on top, metric, value and years below. Colour is never alone: the state has words. */
@Composable
private fun RoomRow(r: WatchRoom, onTap: () -> Unit) {
    val (color, label) = when (r.state) { 0 -> GoodColor to "On target"; 2 -> BadColor to "Costing years"; else -> OkayColor to "Watch it" }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 3.dp)
            .background(Color(0xFF14101C), RoundedCornerShape(12.dp)).clickable(onClick = onTap).padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(r.room.uppercase(), color = Dim, fontSize = 9.sp, maxLines = 1)
            Text(label, color = color, fontSize = 9.sp, maxLines = 1)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(r.name, color = Color.White, fontSize = 13.sp, maxLines = 1, modifier = Modifier.weight(1f))
            Text(r.value, color = Color.White, fontSize = 12.sp, maxLines = 1)
            Spacer(Modifier.width(8.dp))
            Text(r.change, color = color, fontSize = 12.sp, maxLines = 1)
        }
    }
}
