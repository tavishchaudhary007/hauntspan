package com.watchage.futureself.lab

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.hilt.work.HiltWorker
import com.watchage.data.HealthRepository
import com.watchage.futureself.FutureAges
import com.watchage.futureself.Timeline
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import okhttp3.OkHttpClient

/**
 * Spec lab-call-phone-cache PC-8: after the daily data sync, if the lab is awake and this phone's buckets are missing,
 * build them in the background (unmetered network, charging not required) and store them, then close the session.
 * The ages are today's, from [FutureAges.today], the same function the Future Self screen uses (PC-9.1 gate).
 */
@HiltWorker
class LabCacheWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val repository: HealthRepository,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val lab = LabClient(OkHttpClient())
        if (!lab.configured) return Result.success()
        val saved = SavedRecording(LabStore.work(applicationContext))
        if (!saved.valid()) return Result.success()
        val sync = LabCacheSync(applicationContext, lab)
        // PC-9.1 gate: today's looks ages come from the very same function the Future Self screen uses, from the same
        // inputs. Without them the job does nothing: no lab build on a guessed age.
        val today = runCatching { FutureAges.today(repository.observeAll().first(), LocalDate.now()) }.getOrNull()
        if (today == null) { LabLog.i("cache", "background build skipped: today's looks ages are not available"); return Result.success() }
        val chron = today.chronological.coerceIn(10.0, 110.0)
        val ages = LabConstants.TIMELINES.associateWith { id -> today.looks.getValue(Timeline.entries.first { it.id == id }).looksAge.coerceIn(10.0, 110.0) }
        val declining = today.looks.values.firstOrNull { it.declining }?.timeline?.id ?: Timeline.AS_IS.id
        val versions = lab.versions() ?: return Result.success()          // the lab is asleep: nothing to do
        val hash = sync.recordingHash() ?: return Result.success()
        val buckets = ages.mapValues { (_, a) -> LabCache.bucket(maxOf(a, chron)) }
        val cache = LabCache(sync.root, hash)
        val plan = cache.plan(buckets, versions)
        // PC-9.1: today's fillers too (same ages the call would use: never below the real age).
        val fillers = cache.fillerPlan(buckets, ages.mapValues { (_, a) -> maxOf(a, chron) }, versions, plan)
        if (!plan.needsBuild && !fillers.needsBuild) return Result.success()
        LabLog.i("cache", "background build for buckets $buckets, ${plan.missing.size} items and ${fillers.missing.size} filler clips to build")
        val up = LabUpload(saved.photo, saved.video, saved.consent, ages, chron, declining)
        val sid = runCatching { sync.open(up) }.getOrElse { e ->
            if (e is UnderAgeException) saved.delete()
            LabLog.i("cache", "background build not started: ${e.javaClass.simpleName}")
            return Result.success()
        }
        try {
            repeat(BUILD_POLLS) {
                val built = lab.buildStatus(sid)
                if (built?.status?.error != null) { LabLog.i("cache", "background build failed at ${built.status.error}"); return Result.success() }
                if (built?.status?.done == true) { sync.storeBuilt(built.items); return Result.success() }
                delay(5000)
            }
            return Result.retry()
        } finally {
            lab.closeSession(sid)
        }
    }

    companion object {
        private const val NAME = "LabCacheWorker"
        private const val BUILD_POLLS = 180          // 15 min

        /** Queued after a successful sync; one at a time. */
        fun enqueue(context: Context) {
            val req = OneTimeWorkRequestBuilder<LabCacheWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, req)
        }
    }
}
