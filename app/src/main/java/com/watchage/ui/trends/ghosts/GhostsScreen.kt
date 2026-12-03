package com.watchage.ui.trends.ghosts

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import com.watchage.ghosts.ArAvailability
import com.watchage.ghosts.Ghost
import com.watchage.ghosts.GhostMode
import com.watchage.ghosts.GhostModeChooser
import com.watchage.ghosts.GhostScene
import com.watchage.ghosts.GhostText
import com.watchage.ui.components.LocalBottomBarPadding
import com.watchage.ui.theme.Premium
import com.watchage.ui.theme.PremiumType

/** "Bedroom Ghosts" (spec bedroom-ghosts): the AR scene, or the flat bedroom when AR is not possible. */
@Composable
fun GhostsScreen(onBack: () -> Unit, viewModel: GhostsViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val ui by viewModel.ui.collectAsState()
    val ar by viewModel.ar.collectAsState()
    val busy by viewModel.busy.collectAsState()
    val playingNight by viewModel.playingNight.collectAsState()
    val still = rememberGhostStill()
    var selected by remember { mutableStateOf<Ghost?>(null) }
    var showList by remember { mutableStateOf(false) }

    var camera by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var asked by remember { mutableStateOf(false) }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { camera = it }

    LaunchedEffect(Unit) { viewModel.refresh() }
    LaunchedEffect(ar, camera) {
        if (com.watchage.BuildConfig.DEBUG) android.util.Log.i("HauntspanAR", "[ar] screen availability=$ar camera=${if (camera) "granted" else "not granted"}")
        if (ar == ArAvailability.SUPPORTED_INSTALLED && !camera && !asked) { asked = true; askCamera.launch(Manifest.permission.CAMERA) }
    }
    DisposableEffect(Unit) { onDispose { viewModel.stopMusic() } }

    val choice = ar?.let { GhostModeChooser.choose(it, camera) }
    val scene = (ui as? GhostsUi.Ready)?.scene
    val arMode = choice?.mode == GhostMode.AR && scene != null && !showList

    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(com.watchage.ui.house.stage.StageBackdrop, Color(0xFF1B1021))))) {
        if (arMode) {
            // Full-screen camera; the card and buttons sit over it.
            ArBedroom(scene!!, still, onTap = { selected = it }, modifier = Modifier.fillMaxSize())
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp).padding(LocalBottomBarPadding.current),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                selected?.let { g ->
                    // User update 3 Dec: frosted glass, no Requiem button, close in the top right.
                    GhostGlassCard(g, (scene as? GhostScene.Haunted)?.ghosts?.size ?: 1, onClose = { selected = null; viewModel.stopMusic() })
                }
                if (scene is GhostScene.Friendly) Text(GhostText.FRIENDLY, style = PremiumType.CardTitle, modifier = Modifier.background(Color(0xB3000000)).padding(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) { Text("Back", color = Premium.TextPrimary) }
                    OutlinedButton(onClick = { showList = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("List view", color = Premium.TextPrimary) }
                }
            }
        } else {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).padding(LocalBottomBarPadding.current),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) { Text("Back", color = Premium.TextPrimary) }
                    if (showList && choice?.mode == GhostMode.AR) {
                        OutlinedButton(onClick = { showList = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Back to AR", color = Premium.TextPrimary) }
                    }
                }
                Text("Bedroom Ghosts", style = PremiumType.Title)
                when (val u = ui) {
                    GhostsUi.Loading -> Text("Waking the ghosts…", style = PremiumType.Body)
                    GhostsUi.Unavailable -> Text("Neither Samsung Health nor Health Connect is on this phone, so there are no ghosts to wake.", style = PremiumType.Body)
                    GhostsUi.NeedsAccess -> {
                        Text("The ghosts need to read your sleep and heart rate from Samsung Health or Health Connect. Nothing leaves your phone.", style = PremiumType.Body)
                        Button(
                            onClick = { (context as? Activity)?.let { viewModel.requestAccess(it) } },
                            colors = ButtonDefaults.buttonColors(containerColor = Premium.Lamp, contentColor = Premium.Void)
                        ) { Text("Let the ghosts in") }
                    }
                    is GhostsUi.Ready -> {
                        choice?.reason?.let { Text(it.message, style = PremiumType.Caption.copy(color = Premium.TextPrimary)) }
                        if (choice == null) Text("Checking your phone…", style = PremiumType.Body)
                        FlatBedroom(u.scene, still, selected = null, onTap = { selected = it })
                        if (u.scene is GhostScene.Friendly) Text(GhostText.FRIENDLY, style = PremiumType.CardTitle)
                        selected?.let { g ->
                            GhostCard(g, (u.scene as? GhostScene.Haunted)?.ghosts?.size ?: 1, busy, playingNight == g.nightEndMs,
                                onPlay = { viewModel.playRequiem(g) }, onClose = { selected = null; viewModel.stopMusic() })
                        }
                        Spacer(Modifier.height(4.dp))
                        Text("Ghosts, as a list", style = PremiumType.Section)
                        GhostList(u.scene, onPick = { selected = it })
                    }
                }
            }
        }
    }
}

/** Same rule as the ray backdrop: animations off or battery saver on means no rising or bobbing. */
@Composable
private fun rememberGhostStill(): Boolean {
    val context = LocalContext.current
    var still by remember { mutableStateOf(ghostStill(context)) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) { still = ghostStill(context) }
        }
        context.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    return still
}

private fun ghostStill(context: Context): Boolean {
    val animOff = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)
    val powerSave = (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
    return animOff || powerSave
}
