package com.watchage.pulse

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import java.time.Instant
import java.time.ZoneId

/**
 * Optional "Save to Health Connect" (spec HJ-5.2): one HeartRateRecord per reading, written on the
 * phone through the Health Connect app, with this app as the source. Nothing goes over the network.
 */
object HealthConnectWriter {
    val PERMISSION: String = HealthPermission.getWritePermission(HeartRateRecord::class)

    fun available(context: Context): Boolean =
        HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE

    suspend fun hasPermission(context: Context): Boolean = runCatching {
        HealthConnectClient.getOrCreate(context).permissionController.getGrantedPermissions().contains(PERMISSION)
    }.getOrDefault(false)

    /** Writes [r]; true when it was saved. */
    suspend fun write(context: Context, r: CameraReading): Boolean = runCatching {
        val t = Instant.ofEpochMilli(r.timeMs)
        val offset = ZoneId.systemDefault().rules.getOffset(t)
        val record = HeartRateRecord(
            startTime = t.minusSeconds(25), startZoneOffset = offset,
            endTime = t, endZoneOffset = offset,
            samples = listOf(HeartRateRecord.Sample(time = t, beatsPerMinute = r.bpm.toLong())),
            metadata = Metadata(device = Device(type = Device.TYPE_PHONE), recordingMethod = Metadata.RECORDING_METHOD_ACTIVELY_RECORDED)
        )
        HealthConnectClient.getOrCreate(context).insertRecords(listOf(record))
        true
    }.getOrDefault(false)
}
