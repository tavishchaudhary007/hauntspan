package com.watchage.requiem

import android.app.Activity
import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.samsung.android.sdk.health.data.HealthDataStore
import com.samsung.android.sdk.health.data.data.HealthDataPoint
import com.samsung.android.sdk.health.data.permission.AccessType
import com.samsung.android.sdk.health.data.permission.Permission
import com.samsung.android.sdk.health.data.request.DataType
import com.samsung.android.sdk.health.data.request.DataTypes
import com.samsung.android.sdk.health.data.request.InstantTimeFilter
import com.samsung.android.sdk.health.data.request.Ordering
import com.samsung.android.sdk.health.data.response.DataResponse
import com.watchage.core.night.HrPoint
import com.watchage.core.night.NightAnalysis
import com.watchage.core.night.NightConstants
import com.watchage.core.night.NightRecord
import com.watchage.core.night.NightSpikeDetector
import com.watchage.core.night.SleepStageKind
import com.watchage.core.night.StageSpan
import com.watchage.data.health.PermissionManager
import com.watchage.data.health.readers.HeartRateReader
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Reads sleep sessions and heart-rate samples (spec heartbeat-requiem HR-1.1) from two places on the
 * phone: Samsung Health (the Health Data SDK, watch heart rate) and Health Connect. When both have the
 * same night, the one with more heart-rate samples wins. Read only; nothing leaves the phone.
 */
@Singleton
class NightReader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val samsung: PermissionManager
) {

    enum class Access { UNAVAILABLE, NEEDS_PERMISSION, GRANTED }

    companion object {
        val PERMISSIONS: Set<String> = setOf(
            HealthPermission.getReadPermission(SleepSessionRecord::class),
            HealthPermission.getReadPermission(HeartRateRecord::class)
        )
        /** Samsung Health read access for this feature: sleep and heart rate only. */
        val SAMSUNG_PERMISSIONS: Set<Permission> = setOf(
            Permission.of(DataTypes.SLEEP, AccessType.READ),
            Permission.of(DataTypes.HEART_RATE, AccessType.READ)
        )
        private const val PAGE = 1000
    }

    private fun client() = HealthConnectClient.getOrCreate(context)
    private fun store(): HealthDataStore? = runCatching { samsung.getStore() }.getOrNull()

    private suspend fun samsungGranted(): Boolean = runCatching {
        store()?.getGrantedPermissions(SAMSUNG_PERMISSIONS)?.containsAll(SAMSUNG_PERMISSIONS) == true
    }.getOrDefault(false)

    private suspend fun connectGranted(): Boolean {
        if (HealthConnectClient.getSdkStatus(context) != HealthConnectClient.SDK_AVAILABLE) return false
        return runCatching { client().permissionController.getGrantedPermissions().containsAll(PERMISSIONS) }.getOrDefault(false)
    }

    /** GRANTED when either Samsung Health or Health Connect can be read. */
    suspend fun access(): Access {
        if (samsungGranted() || connectGranted()) return Access.GRANTED
        val connectThere = HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE
        val samsungThere = store() != null
        return if (connectThere || samsungThere) Access.NEEDS_PERMISSION else Access.UNAVAILABLE
    }

    /** Asks Samsung Health for sleep and heart-rate read access (needs the visible activity). */
    suspend fun requestSamsung(activity: Activity): Boolean = runCatching {
        store()?.requestPermissions(SAMSUNG_PERMISSIONS, activity)?.containsAll(SAMSUNG_PERMISSIONS) == true
    }.getOrDefault(false)

    /** Last night: the newest main sleep (2 h or longer) that ended in the last 48 hours, or null. */
    suspend fun lastNight(now: Instant = Instant.now()): NightRecord? {
        val from = now.minus(Duration.ofHours(48))
        val a = if (samsungGranted()) runCatching { samsungNights(from, now) }.getOrDefault(emptyList()) else emptyList()
        val b = if (connectGranted()) runCatching { connectNights(from, now) }.getOrDefault(emptyList()) else emptyList()
        return merge(a + b).maxByOrNull { it.endMs }
    }

    /**
     * The latest recorded sleeps, newest first, however old (spec requiem-player-fixes RP-1): the last 2 days first,
     * then 2 weeks, then 90 days, stopping at the first window that has any main sleep.
     */
    suspend fun latestNights(now: Instant = Instant.now()): List<NightRecord> {
        for (days in longArrayOf(2, 14, 90)) {
            val from = now.minus(Duration.ofDays(days))
            val a = if (samsungGranted()) runCatching { samsungNights(from, now) }.getOrDefault(emptyList()) else emptyList()
            val b = if (connectGranted()) runCatching { connectNights(from, now) }.getOrDefault(emptyList()) else emptyList()
            val all = merge(a + b)
            if (all.isNotEmpty()) return all.sortedByDescending { it.endMs }
        }
        return emptyList()
    }

    /** The main sleeps of the last [days] nights from both sources, one per night. */
    suspend fun recentNights(days: Int = NightConstants.SCAN_NIGHTS, now: Instant = Instant.now()): List<NightRecord> {
        val from = now.minus(Duration.ofDays(days.toLong()))
        val a = if (samsungGranted()) runCatching { samsungNights(from, now) }.getOrDefault(emptyList()) else emptyList()
        val b = if (connectGranted()) runCatching { connectNights(from, now) }.getOrDefault(emptyList()) else emptyList()
        return merge(a + b)
    }

    /** The nights of the last 14 that had at least one spike, newest first (HR-1.3). */
    suspend fun scanSpikeNights(): List<NightAnalysis> = NightSpikeDetector.scanNights(recentNights())

    /** One night per overlapping group: the one with the most heart-rate samples. */
    private fun merge(all: List<NightRecord>): List<NightRecord> {
        val chosen = ArrayList<NightRecord>()
        for (n in all.sortedByDescending { it.samples.size }) {
            if (chosen.none { it.startMs < n.endMs && n.startMs < it.endMs }) chosen += n
        }
        return chosen.sortedByDescending { it.endMs }
    }

    // ---------------------------------------------------------------- Health Connect

    private suspend fun connectNights(from: Instant, to: Instant): List<NightRecord> {
        val sessions = connectSessions(from, to)
            .filter { it.endTime.toEpochMilli() - it.startTime.toEpochMilli() >= NightConstants.MIN_MAIN_SLEEP_MS }
        if (sessions.isEmpty()) return emptyList()
        val hr = connectHeart(sessions.minOf { it.startTime }, sessions.maxOf { it.endTime })
        return sessions.map { connectRecord(it, hr) }
    }

    private suspend fun connectSessions(from: Instant, to: Instant): List<SleepSessionRecord> {
        val out = ArrayList<SleepSessionRecord>()
        var token: String? = null
        do {
            val r = client().readRecords(ReadRecordsRequest(SleepSessionRecord::class, TimeRangeFilter.between(from, to), pageSize = PAGE, pageToken = token))
            out += r.records
            token = r.pageToken
        } while (token != null)
        return out
    }

    private suspend fun connectHeart(from: Instant, to: Instant): List<HrPoint> {
        val out = ArrayList<HrPoint>()
        var token: String? = null
        do {
            val r = client().readRecords(ReadRecordsRequest(HeartRateRecord::class, TimeRangeFilter.between(from, to), pageSize = PAGE, pageToken = token))
            for (rec in r.records) for (s in rec.samples) out.add(HrPoint(s.time.toEpochMilli(), s.beatsPerMinute.toDouble()))
            token = r.pageToken
        } while (token != null)
        return out
    }

    private fun connectRecord(s: SleepSessionRecord, hr: List<HrPoint>): NightRecord {
        val a = s.startTime.toEpochMilli(); val b = s.endTime.toEpochMilli()
        val stages = s.stages.mapNotNull { st ->
            val kind = when (st.stage) {
                SleepSessionRecord.STAGE_TYPE_DEEP -> SleepStageKind.DEEP
                SleepSessionRecord.STAGE_TYPE_REM -> SleepStageKind.REM
                SleepSessionRecord.STAGE_TYPE_LIGHT, SleepSessionRecord.STAGE_TYPE_SLEEPING -> SleepStageKind.LIGHT
                SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED, SleepSessionRecord.STAGE_TYPE_OUT_OF_BED -> SleepStageKind.AWAKE
                else -> null
            }
            kind?.let { StageSpan(st.startTime.toEpochMilli(), st.endTime.toEpochMilli(), it) }
        }
        return NightRecord(a, b, hr.filter { it.timeMs in a..b }, stages)
    }

    // ---------------------------------------------------------------- Samsung Health

    private suspend fun samsungNights(from: Instant, to: Instant): List<NightRecord> {
        val st = store() ?: return emptyList()
        val request = DataTypes.SLEEP.readDataRequestBuilder
            .setInstantTimeFilter(InstantTimeFilter.of(from, to))
            .setOrdering(Ordering.ASC)
            .build()
        val response: DataResponse<HealthDataPoint> = st.readData(request)
        val sessions = ArrayList<Triple<Instant, Instant, List<StageSpan>>>()
        for (point in response.dataList) {
            val list = runCatching { point.getValue(DataType.SleepType.SESSIONS) }.getOrNull()
            if (!list.isNullOrEmpty()) {
                for (s in list) {
                    val a = s.startTime ?: continue
                    val b = s.endTime ?: a
                    val stages = s.stages?.mapNotNull { g ->
                        val gs = g.startTime ?: return@mapNotNull null
                        val ge = g.endTime ?: return@mapNotNull null
                        val kind = when (g.stage) {
                            DataType.SleepType.StageType.DEEP -> SleepStageKind.DEEP
                            DataType.SleepType.StageType.REM -> SleepStageKind.REM
                            DataType.SleepType.StageType.LIGHT -> SleepStageKind.LIGHT
                            DataType.SleepType.StageType.AWAKE -> SleepStageKind.AWAKE
                            else -> return@mapNotNull null
                        }
                        StageSpan(gs.toEpochMilli(), ge.toEpochMilli(), kind)
                    } ?: emptyList()
                    sessions += Triple(a, b, stages)
                }
            } else {
                val a = point.startTime ?: continue
                sessions += Triple(a, point.endTime ?: a, emptyList())
            }
        }
        val main = sessions.filter { it.second.toEpochMilli() - it.first.toEpochMilli() >= NightConstants.MIN_MAIN_SLEEP_MS }
        if (main.isEmpty()) return emptyList()
        val hr = HeartRateReader(st).readRange(main.minOf { it.first }, main.maxOf { it.second })
            .map { HrPoint(it.time.toEpochMilli(), it.bpm.toDouble()) }
        return main.map { (a, b, stages) ->
            val s = a.toEpochMilli(); val e = b.toEpochMilli()
            NightRecord(s, e, hr.filter { it.timeMs in s..e }, stages)
        }
    }
}
