package com.watchage

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.lifecycleScope
import com.watchage.data.HealthRepository
import com.watchage.data.health.PermissionManager
import com.watchage.futureself.lab.prepare.AppPresence
import com.watchage.futureself.lab.prepare.PendingRoute
import com.watchage.futureself.lab.prepare.PreparePhase
import com.watchage.futureself.lab.prepare.PrepareState
import com.watchage.futureself.lab.prepare.PrepareStore
import com.watchage.ui.AppControls
import com.watchage.ui.theme.AmberAccent
import com.watchage.ui.theme.HauntedBlack
import com.watchage.ui.theme.HauntedDarkGray
import com.watchage.ui.theme.WatchAgeTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")
val DEMO_MODE_KEY = booleanPreferencesKey("demo_mode")
val CHRONOLOGICAL_AGE_KEY = doublePreferencesKey("chronological_age")

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var permissionManager: PermissionManager
    @Inject lateinit var repository: HealthRepository

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        // Translucent system navigation bar (3-button scrim; gesture bar is transparent)
        enableEdgeToEdge(
            navigationBarStyle = SystemBarStyle.dark(0x99000000.toInt())
        )
        super.onCreate(savedInstanceState)

        lifecycleScope.launch {
            permissionManager.checkPermissions()
        }
        // Spec health-connect-source HC-3.1: Health Connect's own permission screen, when Samsung Health is not there or was refused.
        val askHealthConnect = registerForActivityResult(androidx.health.connect.client.PermissionController.createRequestPermissionResultContract()) {
            lifecycleScope.launch { permissionManager.checkPermissions() }
        }

        setContent {
            WatchAgeTheme {
                val scope = rememberCoroutineScope()
                val isDemoMode by remember {
                    dataStore.data.map { it[DEMO_MODE_KEY] ?: false }
                }.collectAsState(initial = false)
                val permissionState by permissionManager.state.collectAsState()
                val dataSource by permissionManager.source.collectAsState()
                var isSyncing by remember { mutableStateOf(false) }

                LaunchedEffect(permissionState) {
                    if (permissionState == PermissionManager.State.CONNECTED && !isDemoMode) {
                        isSyncing = true
                        runCatching { repository.syncFromHealth(com.watchage.Evidence.TRENDS_MAX_DAYS) }
                        isSyncing = false
                    }
                }

                // The ready capsule (spec future-self-background-preparation BP-25) floats above every screen in its own layer.
                Box(Modifier.fillMaxSize()) {
                WatchAgeNavGraph(
                    controls = AppControls(
                        isDemoMode = isDemoMode,
                        watchConnected = permissionState == PermissionManager.State.CONNECTED,
                        onGrantAccess = {
                            scope.launch {
                                val ok = permissionManager.requestPermissions(this@MainActivity)
                                if (!ok && permissionManager.healthConnectAvailable()) {
                                    val hc = com.watchage.data.health.source.HealthConnectSource
                                    askHealthConnect.launch(if (android.os.Build.VERSION.SDK_INT >= 34) hc.PERMISSIONS + hc.BACKGROUND else hc.PERMISSIONS)
                                }
                            }
                        },
                        onSetDemoMode = { enabled ->
                            scope.launch {
                                dataStore.updateData { prefs ->
                                    prefs.toMutablePreferences().also { it[DEMO_MODE_KEY] = enabled }
                                }
                            }
                        },
                        versionName = BuildConfig.VERSION_NAME,
                        dataSource = when (dataSource) {
                            com.watchage.data.health.source.HealthSourceChooser.Choice.SAMSUNG -> "Samsung Health"
                            com.watchage.data.health.source.HealthSourceChooser.Choice.HEALTH_CONNECT -> "Health Connect"
                            com.watchage.data.health.source.HealthSourceChooser.Choice.NONE -> ""
                        }
                    )
                )
                com.watchage.ui.futureself.ReadyCapsuleHost()
                }
            }
        }
        handle(intent)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** A notification tap opens Future Self (the candle while it runs, the reveal when ready). Debug builds: a way to show the capsule. */
    private fun handle(i: android.content.Intent?) {
        i?.getStringExtra(PendingRoute.EXTRA)?.let { PendingRoute.route.value = it }
        if (BuildConfig.DEBUG && i?.getBooleanExtra("com.watchage.DEBUG_CAPSULE", false) == true) lifecycleScope.launch {
            PrepareStore.update(this@MainActivity) {
                PrepareState(jobId = "debug", phase = PreparePhase.READY, sessionId = "debug", readyAt = System.currentTimeMillis(), startedAt = System.currentTimeMillis())
            }
        }
    }

    // BP-23: the announce rule needs to know whether the app is in the foreground.
    override fun onStart() { super.onStart(); AppPresence.update { it.copy(foreground = true) } }
    override fun onStop() { AppPresence.update { it.copy(foreground = false) }; super.onStop() }
}
