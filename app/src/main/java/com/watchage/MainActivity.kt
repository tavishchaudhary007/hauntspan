package com.watchage

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.lifecycleScope
import com.watchage.data.HealthRepository
import com.watchage.data.health.PermissionManager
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

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var permissionManager: PermissionManager
    @Inject lateinit var repository: HealthRepository

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        lifecycleScope.launch {
            permissionManager.checkPermissions()
        }

        setContent {
            WatchAgeTheme {
                val scope = rememberCoroutineScope()
                val isDemoMode by remember {
                    dataStore.data.map { it[DEMO_MODE_KEY] ?: false }
                }.collectAsState(initial = false)
                val permissionState by permissionManager.state.collectAsState()
                var isSyncing by remember { mutableStateOf(false) }

                LaunchedEffect(permissionState) {
                    if (permissionState == PermissionManager.State.CONNECTED && !isDemoMode) {
                        isSyncing = true
                        runCatching { repository.syncFromHealth(60) }
                        isSyncing = false
                    }
                }

                Scaffold(
                    containerColor = HauntedBlack,
                    topBar = {
                        TopAppBar(
                            title = {
                                if (isDemoMode) {
                                    Text("DEMO MODE", color = AmberAccent, style = MaterialTheme.typography.titleMedium)
                                } else {
                                    Text("Watch Age", color = AmberAccent, style = MaterialTheme.typography.titleMedium)
                                }
                            },
                            actions = {
                                if (!isDemoMode && permissionState == PermissionManager.State.PERMISSION_REQUIRED) {
                                    TextButton(onClick = {
                                        scope.launch {
                                            permissionManager.requestPermissions(this@MainActivity)
                                        }
                                    }) {
                                        Text("Grant Access", color = AmberAccent)
                                    }
                                }

                                if (!isDemoMode && permissionState == PermissionManager.State.CONNECTED) {
                                    IconButton(
                                        onClick = {
                                            scope.launch {
                                                isSyncing = true
                                                runCatching { repository.syncFromHealth(60) }
                                                isSyncing = false
                                            }
                                        },
                                        enabled = !isSyncing
                                    ) {
                                        if (isSyncing) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(20.dp),
                                                color = AmberAccent,
                                                strokeWidth = 2.dp
                                            )
                                        } else {
                                            Icon(
                                                Icons.Default.Sync,
                                                contentDescription = "Sync from Samsung Health",
                                                tint = AmberAccent
                                            )
                                        }
                                    }
                                }

                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("Demo", color = if (isDemoMode) AmberAccent else Color.Gray)
                                    Spacer(Modifier.width(4.dp))
                                    Switch(
                                        checked = isDemoMode,
                                        onCheckedChange = { enabled ->
                                            scope.launch {
                                                dataStore.updateData { prefs ->
                                                    prefs.toMutablePreferences().also { it[DEMO_MODE_KEY] = enabled }
                                                }
                                            }
                                        },
                                        colors = SwitchDefaults.colors(checkedThumbColor = AmberAccent)
                                    )
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = HauntedDarkGray
                            )
                        )
                    }
                ) { innerPadding ->
                    Box(Modifier.padding(innerPadding)) {
                        WatchAgeNavGraph(isDemoMode = isDemoMode)
                    }
                }
            }
        }
    }
}
