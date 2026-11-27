package com.watchage.data

import android.content.Context
import com.watchage.CHRONOLOGICAL_AGE_KEY
import com.watchage.data.db.HealthSnapshot
import com.watchage.data.db.HealthSnapshotDao
import com.watchage.data.health.PermissionManager
import com.watchage.data.health.readers.*
import com.watchage.dataStore
import com.watchage.engine.AgeModel
import com.watchage.engine.AgeResult
import com.watchage.engine.NightSignals
import com.watchage.engine.NightSummary
import com.watchage.engine.NightSpikes
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

class RealHealthRepository @Inject constructor(
    private val dao: HealthSnapshotDao,
    private val permissionManager: PermissionManager,
    @ApplicationContext private val context: Context
) : HealthRepository {

    override fun observeAll(): Flow<List<HealthSnapshot>> = dao.observeAll()

    override fun observeRecent(n: Int): Flow<List<HealthSnapshot>> = dao.observeRecent(n)

    override suspend fun computeAgeResult(chronologicalAge: Double): AgeResult {
        val snapshots = dao.getLast180().sortedBy { it.date }
        val userAge = if (chronologicalAge > 0.0) {
            chronologicalAge
        } else {
            snapshots.lastOrNull()?.chronologicalAge ?: 19.0
        }
        return AgeModel.compute(snapshots, userAge)
    }

    override suspend fun snapshotCount(): Int = dao.count()

    override suspend fun updateChronologicalAge(age: Double) {
        dao.updateChronologicalAge(age)
    }

    override suspend fun syncFromHealth(windowDays: Int): Int = withContext(Dispatchers.IO) {
        val hasPerms = permissionManager.checkPermissions()
        if (!hasPerms) return@withContext 0

        val store = permissionManager.getStore()
        val today = LocalDate.now()
        val startDate = today.minusDays(windowDays.toLong())

        val profile = UserProfileReader(store).read()
        val savedAge = runCatching {
            context.dataStore.data.map { it[CHRONOLOGICAL_AGE_KEY] }.first()
        }.getOrNull()

        val userAge = savedAge ?: profile.chronologicalAgeYears ?: 19.0

        val stepsMap = StepsReader(store).readDailyStepsRange(startDate, today)
        val sleepData = SleepReader(store).read(windowDays = windowDays.coerceAtMost(30))
        val dailySleep = SleepReader(store).readDailySleepRange(windowDays = windowDays)
        val hrReader = HeartRateReader(store)
        val hrData = hrReader.read(
            windowDays = 14,
            chronologicalAge = userAge
        )
        val exercise = ExerciseReader(store).read(
            chronologicalAge = userAge,
            restingHrBpm = hrData.restingHrBpm
        )
        val body = BodyCompositionReader(store).read(windowDays = 30)

        // Per-day history for the charts (one value per day or night, no averages repeated).
        val sleepHistory = SleepReader(store).readHistory(windowDays)
        val exerciseDaily = ExerciseReader(store).readDaily(windowDays, userAge, hrData.restingHrBpm)
        val leanDaily = BodyCompositionReader(store).readDaily(windowDays)

        val allDates = (stepsMap.keys + dailySleep.keys).toMutableSet()
        if (allDates.isEmpty()) {
            allDates.add(today)
        }

        // Night signals: for each sleep session the reader returns raw readings; the engine analyses
        // them in the phone's local time (per night: lowest 5-min mean and spike hours).
        val zone = ZoneId.systemDefault()
        val nights = sleepHistory.sessions.flatMap { session ->
            val readings = hrReader.readRange(session.first, session.second)
            NightSpikes.analyzeNights(readings, listOf(session), zone)
        }.groupBy { it.nightDate }.mapValues { (_, parts) ->
            parts.reduce { a, b ->
                NightSummary(
                    a.nightDate,
                    listOfNotNull(a.sleepRhrBpm, b.sleepRhrBpm).minOrNull(),
                    (a.spikeHours + b.spikeHours).distinct().sorted()
                )
            }
        }

        val snapshots = allDates.sortedBy { it }.map { date ->
            HealthSnapshot(
                date = date.toString(),
                sleepDurationHours = dailySleep[date] ?: sleepData.avgDurationHours,
                sleepRegularityIndex = sleepData.sleepRegularityIndex,
                stepsPerDay = stepsMap[date],
                hrZonesLowMinPerWeek = exercise.zonesLowMinPerWeek ?: hrData.zonesLowMinPerWeek,
                hrZonesHighMinPerWeek = exercise.zonesHighMinPerWeek ?: hrData.zonesHighMinPerWeek,
                strengthMinPerWeek = exercise.strengthMinPerWeek,
                vo2MaxMlKgMin = exercise.vo2MaxMlKgMin,
                restingHrBpm = hrData.restingHrBpm,
                leanMassFraction = body.leanMassFraction,
                computedWeeklyAge = null,
                chronologicalAge = userAge,
                jurcaInputRestingHr = hrData.restingHrBpm,
                nightSpikeHours = nights[date]?.let { NightSignals.formatSpikeHours(it.spikeHours) },
                sleepRhrBpm = nights[date]?.sleepRhrBpm,
                sleepNightHours = dailySleep[date],
                sriRolling14 = sleepHistory.sriByDate[date],
                // A day with no workout is 0 minutes; null only when no exercise data was readable at all.
                zonesLowMinDay = if (exerciseDaily.isEmpty()) null else exerciseDaily[date]?.zonesLowMin ?: 0.0,
                zonesHighMinDay = if (exerciseDaily.isEmpty()) null else exerciseDaily[date]?.zonesHighMin ?: 0.0,
                strengthMinDay = if (exerciseDaily.isEmpty()) null else exerciseDaily[date]?.strengthMin ?: 0.0,
                vo2RunDay = exerciseDaily[date]?.vo2Max,
                leanMassDay = leanDaily[date]
            )
        }

        snapshots.forEach { dao.upsert(it) }
        snapshots.size
    }
}
