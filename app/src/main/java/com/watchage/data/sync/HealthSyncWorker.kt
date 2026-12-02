package com.watchage.data.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.watchage.data.RealHealthRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

@HiltWorker
class HealthSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val realRepo: RealHealthRepository
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        return try {
            val count = realRepo.syncFromHealth(windowDays = com.watchage.Evidence.TRENDS_MAX_DAYS)
            // Spec lab-call-phone-cache PC-8: then build any missing Future Self lab bucket in the background.
            if (count > 0) runCatching { com.watchage.futureself.lab.LabCacheWorker.enqueue(applicationContext) }
            if (count > 0) Result.success() else Result.retry()
        } catch (e: Exception) {
            Result.retry()
        }
    }

    companion object {
        const val WORK_NAME = "HealthSyncWorker"
    }
}
