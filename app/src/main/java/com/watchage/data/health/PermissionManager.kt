package com.watchage.data.health

import android.content.Context
import com.samsung.android.sdk.healthdata.HealthConnectionErrorResult
import com.samsung.android.sdk.healthdata.HealthConstants
import com.samsung.android.sdk.healthdata.HealthDataService
import com.samsung.android.sdk.healthdata.HealthDataStore
import com.samsung.android.sdk.healthdata.HealthPermissionManager
import com.samsung.android.sdk.healthdata.HealthPermissionManager.PermissionKey
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages Samsung Health data-store connection and permission requests.
 *
 * Usage:
 *   1. Call connect() once — from MainActivity.onCreate.
 *   2. Observe connectionState.
 *   3. Call requestPermissions(activity) after connection is CONNECTED.
 */
@Singleton
class PermissionManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    enum class ConnectionState { IDLE, CONNECTING, CONNECTED, FAILED }

    private var store: HealthDataStore? = null
    private var connectionState: ConnectionState = ConnectionState.IDLE

    private val requiredPermissions: Set<PermissionKey> = setOf(
        PermissionKey(HealthConstants.StepCount.HEALTH_DATA_TYPE, HealthPermissionManager.PermissionType.READ),
        PermissionKey(HealthConstants.Sleep.HEALTH_DATA_TYPE, HealthPermissionManager.PermissionType.READ),
        PermissionKey(HealthConstants.HeartRate.HEALTH_DATA_TYPE, HealthPermissionManager.PermissionType.READ),
        PermissionKey(HealthConstants.Exercise.HEALTH_DATA_TYPE, HealthPermissionManager.PermissionType.READ),
        PermissionKey(HealthConstants.BodyHeight.HEALTH_DATA_TYPE, HealthPermissionManager.PermissionType.READ),
        PermissionKey(HealthConstants.BodyWeight.HEALTH_DATA_TYPE, HealthPermissionManager.PermissionType.READ),
        PermissionKey(HealthConstants.BodyFatMass.HEALTH_DATA_TYPE, HealthPermissionManager.PermissionType.READ),
        PermissionKey(HealthConstants.UserProfile.HEALTH_DATA_TYPE, HealthPermissionManager.PermissionType.READ)
    )

    private val connectionListener = object : HealthDataStore.ConnectionListener {
        override fun onConnected() {
            connectionState = ConnectionState.CONNECTED
            onConnectedCallback?.invoke(getStore()!!)
        }

        override fun onConnectionFailed(error: HealthConnectionErrorResult) {
            connectionState = ConnectionState.FAILED
            onFailedCallback?.invoke(error)
        }

        override fun onDisconnected() {
            connectionState = ConnectionState.IDLE
        }
    }

    private var onConnectedCallback: ((HealthDataStore) -> Unit)? = null
    private var onFailedCallback: ((HealthConnectionErrorResult) -> Unit)? = null

    fun connect(
        onConnected: (HealthDataStore) -> Unit,
        onFailed: (HealthConnectionErrorResult) -> Unit
    ) {
        onConnectedCallback = onConnected
        onFailedCallback = onFailed
        connectionState = ConnectionState.CONNECTING
        val newStore = HealthDataStore(context, connectionListener)
        store = newStore
        newStore.connectService()
    }

    fun getStore(): HealthDataStore? = store

    fun requestPermissions(
        activity: android.app.Activity,
        onResult: (granted: Boolean) -> Unit
    ) {
        val s = store ?: run { onResult(false); return }
        val permMgr = HealthPermissionManager(s)
        try {
            permMgr.requestPermissions(requiredPermissions, activity)
                .setResultListener { result ->
                    val allGranted = result.resultMap.values.all { it }
                    onResult(allGranted)
                }
        } catch (e: Exception) {
            onResult(false)
        }
    }

    fun checkPermissions(): Boolean {
        val s = store ?: return false
        return try {
            val permMgr = HealthPermissionManager(s)
            val result = permMgr.isPermissionAcquired(requiredPermissions)
            result.values.all { it }
        } catch (e: Exception) {
            false
        }
    }

    fun disconnect() {
        store?.disconnectService()
        store = null
        connectionState = ConnectionState.IDLE
    }
}
