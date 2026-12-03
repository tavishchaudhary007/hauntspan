package com.watchage.data.health.source

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.watchage.data.health.readers.BodyCompositionData
import com.watchage.data.health.readers.DailyExercise
import com.watchage.data.health.readers.ExerciseData
import com.watchage.data.health.readers.HeartRateData
import com.watchage.data.health.readers.SleepData
import com.watchage.data.health.readers.SleepHistory
import com.watchage.data.health.readers.UserProfileData
import com.watchage.engine.HrReading
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.reflect.KClass

/**
 * Spec health-connect-source HC-2: the numbers from Health Connect (Pixel Watch, Fitbit, Garmin, Oura, Withings, Google Fit...),
 * read only, through the same rules as Samsung ([HealthCalc]). Every read fails soft (empty), like the Samsung readers.
 */
class HealthConnectSource(context: Context) : HealthSource {
    override val name = "Health Connect"
    private val client = HealthConnectClient.getOrCreate(context)
    private val zone: ZoneId get() = ZoneId.systemDefault()

    companion object {
        /** The read permissions of HC-2. The first four are the core: without them the source is not used. */
        val CORE: Set<String> = setOf(
            HealthPermission.getReadPermission(StepsRecord::class),
            HealthPermission.getReadPermission(SleepSessionRecord::class),
            HealthPermission.getReadPermission(HeartRateRecord::class),
            HealthPermission.getReadPermission(ExerciseSessionRecord::class),
        )
        val PERMISSIONS: Set<String> = CORE + setOf(
            HealthPermission.getReadPermission(RestingHeartRateRecord::class),
            HealthPermission.getReadPermission(Vo2MaxRecord::class),
            HealthPermission.getReadPermission(BodyFatRecord::class),
            HealthPermission.getReadPermission(LeanBodyMassRecord::class),
            HealthPermission.getReadPermission(WeightRecord::class),
        )
        /** Android 14+: lets the daily sync read while the app is closed. Optional (HC risk in the design). */
        const val BACKGROUND = "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND"

        val STRENGTH = setOf(
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING, ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING,
            ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS, ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING,
            ExerciseSessionRecord.EXERCISE_TYPE_PILATES, ExerciseSessionRecord.EXERCISE_TYPE_YOGA, ExerciseSessionRecord.EXERCISE_TYPE_STRETCHING,
        )
        val RUN = setOf(ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL)
        private val AWAKE = setOf(SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED, SleepSessionRecord.STAGE_TYPE_OUT_OF_BED)

        fun available(context: Context): Boolean = runCatching { HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE }.getOrDefault(false)

        suspend fun granted(context: Context): Set<String> =
            if (!available(context)) emptySet() else runCatching { HealthConnectClient.getOrCreate(context).permissionController.getGrantedPermissions() }.getOrDefault(emptySet())
    }

    private suspend fun <T : Record> read(type: KClass<T>, start: Instant, end: Instant): List<T> {
        val out = ArrayList<T>()
        var token: String? = null
        do {
            val r = client.readRecords(ReadRecordsRequest(type, TimeRangeFilter.between(start, end), pageToken = token))
            out += r.records
            token = r.pageToken
        } while (token != null && out.size < 50_000)
        return out
    }

    private suspend fun <T : Record> safe(type: KClass<T>, start: Instant, end: Instant): List<T> = runCatching { read(type, start, end) }.getOrDefault(emptyList())

    /**
     * True when a read works now. Without the background permission Health Connect refuses reads while the app is closed: the sync
     * then stops instead of writing empty days over good ones.
     */
    override suspend fun canRead(): Boolean = runCatching { read(StepsRecord::class, daysAgo(1), Instant.now()); true }.getOrDefault(false)

    private fun daysAgo(d: Int): Instant = Instant.now().minus(d.toLong(), ChronoUnit.DAYS).truncatedTo(ChronoUnit.DAYS)

    private suspend fun sleeps(start: Instant, end: Instant) = safe(SleepSessionRecord::class, start, end).map { s ->
        HealthCalc.Sleep(s.startTime, s.endTime, s.stages.map { HealthCalc.Stage(it.startTime, it.endTime, it.stage in AWAKE) })
    }

    private suspend fun hr(start: Instant, end: Instant) =
        safe(HeartRateRecord::class, start, end).flatMap { r -> r.samples.map { HealthCalc.Hr(it.time, it.beatsPerMinute.toDouble()) } }.sortedBy { it.time }

    private suspend fun vo2(start: Instant) = safe(Vo2MaxRecord::class, start, Instant.now()).map { HealthCalc.Reading(it.time, it.vo2MillilitersPerMinuteKilogram) }

    private suspend fun workouts(start: Instant): List<HealthCalc.Workout> {
        val sessions = safe(ExerciseSessionRecord::class, start, Instant.now())
        return sessions.map { s ->
            val kind = when (s.exerciseType) { in RUN -> HealthCalc.Kind.RUN; in STRENGTH -> HealthCalc.Kind.STRENGTH; else -> HealthCalc.Kind.OTHER }
            HealthCalc.withHeartRate(s.startTime, s.endTime, kind, s.title, hr(s.startTime, s.endTime))
        }
    }

    /** Health Connect has no birth date or sex: the app's own age is used (HC-2.2). */
    override suspend fun profile() = UserProfileData()

    override suspend fun dailySteps(start: LocalDate, end: LocalDate): Map<LocalDate, Double> = runCatching {
        client.aggregateGroupByPeriod(
            AggregateGroupByPeriodRequest(setOf(StepsRecord.COUNT_TOTAL), TimeRangeFilter.between(start.atStartOfDay(), end.plusDays(1).atStartOfDay()), Period.ofDays(1))
        ).mapNotNull { g -> g.result[StepsRecord.COUNT_TOTAL]?.let { g.startTime.toLocalDate() to it.toDouble() } }.toMap()
    }.getOrDefault(emptyMap())

    override suspend fun sleep(windowDays: Int): SleepData {
        val start = daysAgo(windowDays)
        return HealthCalc.sleep(sleeps(start, Instant.now()), start, windowDays)
    }

    override suspend fun dailySleep(windowDays: Int) = HealthCalc.dailySleep(sleeps(daysAgo(windowDays), Instant.now()), zone)

    override suspend fun sleepHistory(windowDays: Int): SleepHistory {
        val today = LocalDate.now(zone)
        val load = today.minusDays(windowDays + HealthCalc.SRI_WINDOW_DAYS.toLong()).atStartOfDay(zone).toInstant()
        return HealthCalc.sleepHistory(sleeps(load, Instant.now()), today, windowDays, zone)
    }

    override suspend fun heartRate(windowDays: Int, age: Double): HeartRateData {
        val start = daysAgo(windowDays)
        val resting = safe(RestingHeartRateRecord::class, start, Instant.now()).map { HealthCalc.Reading(it.time, it.beatsPerMinute.toDouble()) }
        return HealthCalc.heartRate(hr(start, Instant.now()), resting, Instant.now(), zone)
    }

    override suspend fun heartRateRange(start: Instant, end: Instant): List<HrReading> = hr(start, end).map { HrReading(it.time, it.bpm.toFloat()) }

    override suspend fun exercise(age: Double, restingHr: Double?): ExerciseData =
        HealthCalc.exercise(workouts(daysAgo(28)), vo2(daysAgo(90)), Instant.now(), age, restingHr)

    override suspend fun dailyExercise(windowDays: Int, age: Double, restingHr: Double?): Map<LocalDate, DailyExercise> =
        HealthCalc.dailyExercise(workouts(daysAgo(windowDays)), vo2(daysAgo(windowDays)), age, restingHr, zone)

    private suspend fun bodyReadings(windowDays: Int): List<HealthCalc.Body> {
        val start = daysAgo(windowDays); val now = Instant.now()
        val fat = safe(BodyFatRecord::class, start, now).map { HealthCalc.Reading(it.time, it.percentage.value) }
        val lean = safe(LeanBodyMassRecord::class, start, now).map { HealthCalc.Reading(it.time, it.mass.inKilograms) }
        val weight = safe(WeightRecord::class, start, now).map { HealthCalc.Reading(it.time, it.weight.inKilograms) }
        return HealthCalc.pairBody(fat, lean, weight, zone)
    }

    override suspend fun body(windowDays: Int): BodyCompositionData = HealthCalc.body(bodyReadings(windowDays))
    override suspend fun dailyBody(windowDays: Int) = HealthCalc.dailyBody(bodyReadings(windowDays), zone)
}
