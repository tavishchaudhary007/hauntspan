package com.watchage.data

import com.watchage.data.db.HealthSnapshot
import com.watchage.data.db.HealthSnapshotDao
import com.watchage.data.health.PermissionManager
import com.watchage.data.health.readers.*
import com.watchage.engine.AgeModel
import com.watchage.engine.AgeResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.time.LocalDate
import javax.inject.Inject

class RealHealthRepository @Inject constructor(
    private val dao: HealthSnapshotDao,
    private val permissionManager: PermissionManager
) : HealthRepository {

    override fun observeAll(): Flow<List<HealthSnapshot>> = dao.observeAll()

    override fun observeRecent(n: Int): Flow<List<HealthSnapshot>> = dao.observeRecent(n)

    override suspend fun computeAgeResult(chronologicalAge: Double): AgeResult {
        val snapshots = dao.getLast180().sortedBy { it.date }
        val userAge = snapshots.lastOrNull()?.chronologicalAge ?: chronologicalAge
        return AgeModel.compute(snapshots, userAge)
    }

    override suspend fun snapshotCount(): Int = dao.count()

    override suspend fun syncFromHealth(windowDays: Int): Int = withContext(Dispatchers.IO) {
        val hasPerms = permissionManager.checkPermissions()
        if (!hasPerms) return@withContext 0

        val store = permissionManager.getStore()
        val today = LocalDate.now()
        val startDate = today.minusDays(windowDays.toLong())

        val profile = UserProfileReader(store).read()
        val userAge = profile.chronologicalAgeYears ?: 40.0

        val stepsMap = StepsReader(store).readDailyStepsRange(startDate, today)
        val sleepData = SleepReader(store).read(windowDays = windowDays.coerceAtMost(30))
        val dailySleep = SleepReader(store).readDailySleepRange(windowDays = windowDays)
        val hrData = HeartRateReader(store).read(
            windowDays = 14,
            chronologicalAge = userAge
        )
        val exercise = ExerciseReader(store).read(
            chronologicalAge = userAge,
            restingHrBpm = hrData.restingHrBpm
        )
        val body = BodyCompositionReader(store).read(windowDays = 30)

        val allDates = (stepsMap.keys + dailySleep.keys).toMutableSet()
        if (allDates.isEmpty()) {
            allDates.add(today)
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
                jurcaInputRestingHr = hrData.restingHrBpm
            )
        }

        snapshots.forEach { dao.upsert(it) }
        snapshots.size
    }
}
