package com.watchage.ui.components

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.watchage.ui.theme.Premium

/** Look of the frosted glass bottom bar. Mood only: a see-through video-app bar, nothing copied. */
object GlassBar {
    /** Height of the bar's own row, above the system navigation inset. */
    val Height: Dp = 48.dp
    val Blur: Dp = 24.dp

    /** Near-black over the blur. */
    val Tint: Color = Color(0xFF0F0F0F).copy(alpha = 0.60f)

    /** No blur: solid dark scrim, so text behind never hurts the labels. */
    val Scrim: Color = Color.Black.copy(alpha = 0.85f)

    /** 1 dp top hairline. */
    val Hairline: Color = Color.White.copy(alpha = 0.08f)

    val Selected: Color = Color.White
    /** White at 70% over the bar, as an opaque colour so the contrast test is honest. */
    val Unselected: Color = Color(0xFFB7B7B7)

    /**
     * Page colours that can sit behind the bar, worst first, for the contrast check. A blur averages
     * what is behind, so a filled button and half-white text over a card are the brightest realistic cases.
     */
    val WorstBackdrops: List<Color> = listOf(
        Premium.Lamp,                                              // a filled button
        Premium.TextPrimary.copy(alpha = 0.5f).compositeOver(Premium.Card), // dense white text on a card
        Premium.Good.copy(alpha = 0.6f).compositeOver(Premium.Card),
        Premium.CardEdge,
        Premium.Card
    )
}

/** Space a page must leave at its bottom so the last item scrolls fully above the glass bar. */
val LocalBottomBarPadding = staticCompositionLocalOf { PaddingValues(0.dp) }

/** Bar height plus the system navigation inset. */
@Composable
fun glassBarPadding(): PaddingValues {
    val inset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    return PaddingValues(bottom = GlassBar.Height + inset)
}

/** WCAG contrast ratio between two opaque colours. */
fun contrastRatio(a: Color, b: Color): Double {
    val la = a.luminance().toDouble()
    val lb = b.luminance().toDouble()
    val hi = maxOf(la, lb)
    val lo = minOf(la, lb)
    return (hi + CONTRAST_OFFSET) / (lo + CONTRAST_OFFSET)
}

private const val CONTRAST_OFFSET = 0.05

/** Background a label actually sits on: the tint (or scrim) over a backdrop. Blur only averages the backdrop. */
fun barBackground(backdrop: Color, blur: Boolean): Color =
    (if (blur) GlassBar.Tint else GlassBar.Scrim).compositeOver(backdrop.copy(alpha = 1f))

/**
 * True when the bar may blur: Android 12+ (RenderEffect), animations not removed, battery saver off.
 * Re-checked when battery saver changes and whenever the app comes back to the front.
 */
@Composable
fun rememberGlassBlurEnabled(): Boolean {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var enabled by remember { mutableStateOf(canBlur(context)) }

    DisposableEffect(context, lifecycle) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                enabled = canBlur(context)
            }
        }
        context.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) enabled = canBlur(context)
        }
        lifecycle.addObserver(observer)
        onDispose {
            context.unregisterReceiver(receiver)
            lifecycle.removeObserver(observer)
        }
    }
    return enabled
}

private fun canBlur(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
    val animationsOff = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)
    val powerSave = (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
    // Battery saver never switches the glass off (the user wants it on); it also hides the animation-scale quirk.
    return powerSave || !animationsOff
}
