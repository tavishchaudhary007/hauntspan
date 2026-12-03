package com.watchage.data.health

import android.app.Activity
import android.content.Context
import com.samsung.android.sdk.health.data.HealthDataService
import com.samsung.android.sdk.health.data.HealthDataStore
import com.samsung.android.sdk.health.data.permission.AccessType
import com.samsung.android.sdk.health.data.permission.Permission
import com.samsung.android.sdk.health.data.request.DataTypes
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages Samsung Health Data SDK v1.1.0 permissions and HealthDataStore access.
 */
@Singleton
class PermissionManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    enum class State {
        IDLE,
        CHECKING,
        CONNECTED,
        PERMISSION_REQUIRED,
        ERROR
    }

    private val _state = MutableStateFlow(State.IDLE)
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile
    private var healthDataStore: HealthDataStore? = null

    val requiredPermissions: Set<Permission> = setOf(
        Permission.of(DataTypes.USER_PROFILE, AccessType.READ),
        Permission.of(DataTypes.STEPS, AccessType.READ),
        Permission.of(DataTypes.SLEEP, AccessType.READ),
        Permission.of(DataTypes.HEART_RATE, AccessType.READ),
        Permission.of(DataTypes.EXERCISE, AccessType.READ),
        Permission.of(DataTypes.BODY_COMPOSITION, AccessType.READ)
    )

    fun getStore(): HealthDataStore {
        return healthDataStore ?: synchronized(this) {
            healthDataStore ?: HealthDataService.getStore(context).also { healthDataStore = it }
        }
    }

    suspend fun checkPermissions(): Boolean {
        // Don't drop out of CONNECTED while re-checking: each sync re-checks, and a brief CHECKING
        // made Home flip to the first-run screen (no age) and re-started the sync in a loop.
        if (_state.value != State.CONNECTED) _state.value = State.CHECKING
        val samsung = try {
            val store = getStore()
            store.getGrantedPermissions(requiredPermissions).containsAll(requiredPermissions)
        } catch (e: Exception) {
            false          // Samsung Health missing or not signed in: Health Connect may still work (spec health-connect-source HC-1)
        }
        val hcAvailable = com.watchage.data.health.source.HealthConnectSource.available(context)
        val hcGranted = hcAvailable && com.watchage.data.health.source.HealthConnectSource.granted(context)
            .containsAll(com.watchage.data.health.source.HealthConnectSource.CORE)
        val choice = com.watchage.data.health.source.HealthSourceChooser.choose(samsung, hcAvailable, hcGranted)
        _source.value = choice
        val connected = choice != com.watchage.data.health.source.HealthSourceChooser.Choice.NONE
        _state.value = if (connected) State.CONNECTED else State.PERMISSION_REQUIRED
        return connected
    }

    /** Spec health-connect-source HC-1: the source the next sync reads (Samsung first). */
    private val _source = MutableStateFlow(com.watchage.data.health.source.HealthSourceChooser.Choice.NONE)
    val source: StateFlow<com.watchage.data.health.source.HealthSourceChooser.Choice> = _source.asStateFlow()

    /** Health Connect is on this phone (the permission screen can be offered when Samsung is not there). */
    fun healthConnectAvailable(): Boolean = com.watchage.data.health.source.HealthConnectSource.available(context)

    /** The source for this sync, or null when none is granted. */
    fun activeSource(): com.watchage.data.health.source.HealthSource? = when (_source.value) {
        com.watchage.data.health.source.HealthSourceChooser.Choice.SAMSUNG -> com.watchage.data.health.source.SamsungHealthSource(getStore())
        com.watchage.data.health.source.HealthSourceChooser.Choice.HEALTH_CONNECT -> com.watchage.data.health.source.HealthConnectSource(context)
        com.watchage.data.health.source.HealthSourceChooser.Choice.NONE -> null
    }

    suspend fun requestPermissions(activity: Activity): Boolean {
        return try {
            val store = getStore()
            val granted = store.requestPermissions(requiredPermissions, activity)
            val allGranted = granted.containsAll(requiredPermissions)
            if (allGranted) { _source.value = com.watchage.data.health.source.HealthSourceChooser.Choice.SAMSUNG; _state.value = State.CONNECTED; true }
            else checkPermissions()
        } catch (e: Exception) {
            // No Samsung Health: the caller offers Health Connect's own permission screen (MainActivity).
            checkPermissions()
        }
    }
}
