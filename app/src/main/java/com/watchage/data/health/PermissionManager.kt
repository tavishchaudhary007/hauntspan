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
        return try {
            val store = getStore()
            val granted = store.getGrantedPermissions(requiredPermissions)
            val allGranted = granted.containsAll(requiredPermissions)
            _state.value = if (allGranted) State.CONNECTED else State.PERMISSION_REQUIRED
            allGranted
        } catch (e: Exception) {
            _state.value = State.ERROR
            false
        }
    }

    suspend fun requestPermissions(activity: Activity): Boolean {
        return try {
            val store = getStore()
            val granted = store.requestPermissions(requiredPermissions, activity)
            val allGranted = granted.containsAll(requiredPermissions)
            _state.value = if (allGranted) State.CONNECTED else State.PERMISSION_REQUIRED
            allGranted
        } catch (e: Exception) {
            _state.value = State.ERROR
            false
        }
    }
}
