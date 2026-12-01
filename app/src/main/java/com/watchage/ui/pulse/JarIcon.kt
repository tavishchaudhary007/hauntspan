package com.watchage.ui.pulse

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.watchage.R

internal val JarGlass = Color(0xCC111A22)
internal val JarRim = Color(0xFFB4BEC8)
internal val JarRed = Color(0xFFFF3B3B)

/**
 * The Home entry point (spec heart-in-a-jar HJ-1): a 40 dp dark glass circle with a stitched rim
 * and the heart-in-a-jar icon, inside a 48 dp touch target. The heart beats about once a second
 * with a faint glow; static when animations are off or battery saver is on.
 */
@Composable
fun JarIconButton(onClick: () -> Unit, modifier: Modifier = Modifier, still: Boolean = rememberStill()) {
    val beat = if (still) 0f else {
        val t = rememberInfiniteTransition(label = "jarBeat")
        val v by t.animateFloat(
            0f, 0f,
            infiniteRepeatable(keyframes { durationMillis = 1000; 0f at 0; 1f at 110; 0.2f at 230; 0.6f at 330; 0f at 600 }, RepeatMode.Restart),
            label = "jarBeatValue"
        )
        v
    }
    Box(
        modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = "Check your pulse with the camera"; role = Role.Button },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .size(40.dp)
                .background(JarGlass, CircleShape)
                .drawBehind {
                    val r = size.minDimension / 2f
                    // Faint red glow, brighter on each beat.
                    drawCircle(
                        Brush.radialGradient(listOf(JarRed.copy(alpha = 0.18f + 0.22f * beat), Color.Transparent), center, r),
                        r, center
                    )
                    // Thin stitched rim.
                    drawCircle(JarRim.copy(alpha = 0.8f), r - 1.dp.toPx(), center,
                        style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.5f.dp.toPx()))))
                    drawLine(JarRim.copy(alpha = 0.35f), Offset(center.x - r * 0.6f, center.y - r * 0.85f), Offset(center.x + r * 0.6f, center.y - r * 0.85f), 0.6f.dp.toPx())
                },
            contentAlignment = Alignment.Center
        ) {
            Image(
                painter = painterResource(R.drawable.ic_heart_jar),
                contentDescription = null,
                modifier = Modifier.size(24.dp).graphicsLayer { val s = 1f + 0.08f * beat; scaleX = s; scaleY = s }
            )
        }
    }
}

/** Still when animations are off or battery saver is on (the ray backdrop's rule). */
@Composable
internal fun rememberStill(): Boolean {
    if (LocalInspectionMode.current) return false
    val context = LocalContext.current
    var still by remember { mutableStateOf(isStill(context)) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) { still = isStill(context) }
        }
        context.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    return still
}

private fun isStill(context: Context): Boolean {
    val animOff = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)
    val powerSave = (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
    return animOff || powerSave
}

@Preview(name = "Home icon", backgroundColor = 0xFF29182E, showBackground = true)
@Composable
private fun PreviewJarIcon() = JarIconButton(onClick = {}, still = true)
