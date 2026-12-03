package com.watchage.data.health.source

import com.samsung.android.sdk.health.data.HealthDataStore
import com.watchage.data.health.readers.BodyCompositionData
import com.watchage.data.health.readers.BodyCompositionReader
import com.watchage.data.health.readers.DailyExercise
import com.watchage.data.health.readers.ExerciseData
import com.watchage.data.health.readers.ExerciseReader
import com.watchage.data.health.readers.HeartRateData
import com.watchage.data.health.readers.HeartRateReader
import com.watchage.data.health.readers.SleepData
import com.watchage.data.health.readers.SleepHistory
import com.watchage.data.health.readers.SleepReader
import com.watchage.data.health.readers.StepsReader
import com.watchage.data.health.readers.UserProfileData
import com.watchage.data.health.readers.UserProfileReader
import com.watchage.engine.HrReading
import java.time.Instant
import java.time.LocalDate

/**
 * Spec health-connect-source HC-1: where a sync reads its numbers. Exactly the calls `RealHealthRepository.syncFromHealth` made on
 * the Samsung readers, with the same return types, so the rows built from them do not depend on the source.
 */
interface HealthSource {
    val name: String
    /** False when the source cannot be read right now (the sync then writes nothing). */
    suspend fun canRead(): Boolean = true
    suspend fun profile(): UserProfileData
    suspend fun dailySteps(start: LocalDate, end: LocalDate): Map<LocalDate, Double>
    suspend fun sleep(windowDays: Int): SleepData
    suspend fun dailySleep(windowDays: Int): Map<LocalDate, Double>
    suspend fun sleepHistory(windowDays: Int): SleepHistory
    suspend fun heartRate(windowDays: Int, age: Double): HeartRateData
    suspend fun heartRateRange(start: Instant, end: Instant): List<HrReading>
    suspend fun exercise(age: Double, restingHr: Double?): ExerciseData
    suspend fun dailyExercise(windowDays: Int, age: Double, restingHr: Double?): Map<LocalDate, DailyExercise>
    suspend fun body(windowDays: Int): BodyCompositionData
    suspend fun dailyBody(windowDays: Int): Map<LocalDate, Double>
}

/** Today's Samsung Health Data SDK path, one to one (HC-4: unchanged). */
class SamsungHealthSource(private val store: HealthDataStore) : HealthSource {
    override val name = "Samsung Health"
    private val hr = HeartRateReader(store)
    override suspend fun profile() = UserProfileReader(store).read()
    override suspend fun dailySteps(start: LocalDate, end: LocalDate) = StepsReader(store).readDailyStepsRange(start, end)
    override suspend fun sleep(windowDays: Int) = SleepReader(store).read(windowDays = windowDays)
    override suspend fun dailySleep(windowDays: Int) = SleepReader(store).readDailySleepRange(windowDays = windowDays)
    override suspend fun sleepHistory(windowDays: Int) = SleepReader(store).readHistory(windowDays)
    override suspend fun heartRate(windowDays: Int, age: Double) = hr.read(windowDays = windowDays, chronologicalAge = age)
    override suspend fun heartRateRange(start: Instant, end: Instant) = hr.readRange(start, end)
    override suspend fun exercise(age: Double, restingHr: Double?) = ExerciseReader(store).read(chronologicalAge = age, restingHrBpm = restingHr)
    override suspend fun dailyExercise(windowDays: Int, age: Double, restingHr: Double?) = ExerciseReader(store).readDaily(windowDays, age, restingHr)
    override suspend fun body(windowDays: Int) = BodyCompositionReader(store).read(windowDays = windowDays)
    override suspend fun dailyBody(windowDays: Int) = BodyCompositionReader(store).readDaily(windowDays)
}

/** HC-1: which source a sync uses. Pure, so it is unit-tested. */
object HealthSourceChooser {
    enum class Choice { SAMSUNG, HEALTH_CONNECT, NONE }

    fun choose(samsungGranted: Boolean, healthConnectAvailable: Boolean, healthConnectGranted: Boolean): Choice = when {
        samsungGranted -> Choice.SAMSUNG
        healthConnectAvailable && healthConnectGranted -> Choice.HEALTH_CONNECT
        else -> Choice.NONE
    }
}
