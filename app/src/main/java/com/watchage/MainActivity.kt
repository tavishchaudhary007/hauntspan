package com.watchage

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.booleanPreferencesKey
import com.watchage.data.health.PermissionManager
import com.watchage.ui.theme.AmberAccent
import com.watchage.ui.theme.HauntedBlack
import com.watchage.ui.theme.WatchAgeTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import androidx.datastore.preferences.preferencesDataStore
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")
val DEMO_MODE_KEY = booleanPreferencesKey("demo_mode")

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var permissionManager: PermissionManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Connect to Samsung Health (permissions are requested inside NavGraph when needed)
        permissionManager.connect(
            onConnected = { /* readers now available */ },
            onFailed = { /* show explanation screen if needed */ }
        )

        setContent {
            WatchAgeTheme {
                val scope = rememberCoroutineScope()
                val isDemoMode by dataStore.data
                    .map { it[DEMO_MODE_KEY] ?: false }
                    .collectAsState(initial = false)

                // Top-level scaffold with Demo Mode toggle in top bar
                Scaffold(
                    containerColor = HauntedBlack,
                    topBar = {
                        SmallTopAppBar(
                            title = {
                                if (isDemoMode) {
                                    Text("DEMO MODE", color = AmberAccent)
                                }
                            },
                            actions = {
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Text("Demo", color = if (isDemoMode) AmberAccent else androidx.compose.ui.graphics.Color.Gray)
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
                            colors = TopAppBarDefaults.smallTopAppBarColors(
                                containerColor = com.watchage.ui.theme.HauntedDarkGray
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

    override fun onDestroy() {
        super.onDestroy()
        permissionManager.disconnect()
    }
}
