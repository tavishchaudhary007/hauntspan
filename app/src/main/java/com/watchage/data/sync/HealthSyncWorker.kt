package com.watchage.data.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.watchage.data.db.HealthSnapshot
import com.watchage.data.db.HealthSnapshotDao
import com.watchage.data.health.PermissionManager
import com.watchage.data.health.readers.BodyCompositionReader
import com.watchage.data.health.readers.ExerciseReader
import com.watchage.data.health.readers.HeartRateReader
import com.watchage.data.health.readers.SleepReader
import com.watchage.data.health.readers.StepsReader
import com.watchage.data.health.readers.UserProfileReader
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.time.LocalDate

@HiltWorker
class HealthSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val permissionManager: PermissionManager,
    private val dao: HealthSnapshotDao
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val hasPerms = permissionManager.checkPermissions()
        if (!hasPerms) return Result.retry()

        val store = permissionManager.getStore()

        val today = LocalDate.now()
        val profile = UserProfileReader(store).read()
        val sleep = SleepReader(store).read(windowDays = 14)
        val hrData = HeartRateReader(store).read(
            windowDays = 14,
            chronologicalAge = profile.chronologicalAgeYears ?: 40.0
        )
        val exercise = ExerciseReader(store).read(
            chronologicalAge = profile.chronologicalAgeYears ?: 40.0,
            restingHrBpm = hrData.restingHrBpm
        )
        val body = BodyCompositionReader(store).read(windowDays = 30)
        val steps = StepsReader(store).readStepsForDay(today)

        val snapshot = HealthSnapshot(
            date = today.toString(),
            sleepDurationHours = sleep.avgDurationHours,
            sleepRegularityIndex = sleep.sleepRegularityIndex,
            stepsPerDay = steps,
            hrZonesLowMinPerWeek = exercise.zonesLowMinPerWeek ?: hrData.zonesLowMinPerWeek,
            hrZonesHighMinPerWeek = exercise.zonesHighMinPerWeek ?: hrData.zonesHighMinPerWeek,
            strengthMinPerWeek = exercise.strengthMinPerWeek,
            vo2MaxMlKgMin = exercise.vo2MaxMlKgMin,
            restingHrBpm = hrData.restingHrBpm,
            leanMassFraction = body.leanMassFraction,
            computedWeeklyAge = null, // computed by AgeModel later
            chronologicalAge = profile.chronologicalAgeYears,
            jurcaInputRestingHr = hrData.restingHrBpm
        )

        dao.upsert(snapshot)
        return Result.success()
    }

    companion object {
        const val WORK_NAME = "HealthSyncWorker"
    }
}
