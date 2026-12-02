package com.watchage.futureself.lab

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient

/**
 * Spec lab-call-phone-cache PC-8: after the daily data sync, if the lab is awake and this phone's buckets are missing,
 * build them in the background (unmetered network, charging not required) and store them, then close the session.
 * The ages are the last call's exact ages (the phone computes looks ages only on the Future Self screens).
 */
class LabCacheWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val lab = LabClient(OkHttpClient())
        if (!lab.configured) return Result.success()
        val saved = SavedRecording(LabStore.work(applicationContext))
        if (!saved.valid()) return Result.success()
        val sync = LabCacheSync(applicationContext, lab)
        val last = sync.lastAges() ?: return Result.success()
        val chron = (last["chronological"] as? Number)?.toDouble() ?: return Result.success()
        val ages = LabConstants.TIMELINES.associateWith { (last[it] as? Number)?.toDouble() ?: return Result.success() }
        val versions = lab.versions() ?: return Result.success()          // the lab is asleep: nothing to do
        val hash = sync.recordingHash() ?: return Result.success()
        val buckets = ages.mapValues { (_, a) -> LabCache.bucket(maxOf(a, chron)) }
        if (!LabCache(sync.root, hash).plan(buckets, versions).needsBuild) return Result.success()
        LabLog.i("cache", "background build for buckets $buckets")
        val up = LabUpload(saved.photo, saved.video, saved.consent, ages, chron, last["declining"] as? String ?: "as_is")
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
