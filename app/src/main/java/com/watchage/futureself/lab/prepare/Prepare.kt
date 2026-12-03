package com.watchage.futureself.lab.prepare

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.watchage.futureself.lab.LabCacheWorker
import com.watchage.futureself.lab.LabClient
import com.watchage.futureself.lab.LabDevice
import com.watchage.futureself.lab.LabEndpoint
import com.watchage.futureself.lab.LabLog
import com.watchage.futureself.lab.LabStore
import com.watchage.futureself.lab.LabUpload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.UUID

/** The entry points of the background preparation (spec future-self-background-preparation): start, background, cancel, dismiss. */
object Prepare {
    const val WORK = "FutureSelfPrepare"
    const val KEY_JOB = "job"; const val KEY_AGES = "ages"; const val KEY_CHRON = "chron"; const val KEY_DECL = "decl"
    /** BP-17: one poll every 10 s, only while building. */
    const val POLL_MS = 10_000L
    /** 18 missed polls are 3 min, the lab's grace period (BP-14): past it the lab has cancelled the build anyway. */
    const val MAX_MISSES = 18
    /** BP-8: network errors are retried 3 times in all. */
    const val MAX_ATTEMPTS = 3

    /** The lab the session belongs to (BP-19), always through the Worker. */
    fun client(c: Context, modal: Boolean): LabClient =
        if (modal) LabClient(OkHttpClient(), prefix = LabEndpoint.MODAL, deviceId = LabDevice.id(c)) else LabClient(OkHttpClient())

    /** BP-3, BP-4: starts one job; false (and nothing started) when one is already running. */
    suspend fun start(c: Context, modal: Boolean, up: LabUpload): Boolean {
        if (PrepareStore.read(c).phase.running) return false
        val job = UUID.randomUUID().toString()
        PrepareStore.update(c) { PrepareMachine.begin(job, modal, System.currentTimeMillis()) }
        val wm = WorkManager.getInstance(c)
        wm.cancelUniqueWork(WORK)                      // a finished or stale request must not hold the name (the state above is the truth)
        val req = OneTimeWorkRequestBuilder<PrepareWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf(KEY_JOB to job, KEY_AGES to com.google.gson.Gson().toJson(up.ages), KEY_CHRON to up.chronological, KEY_DECL to up.declining))
            .build()
        wm.enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, req)
        return true
    }

    /**
     * Fix 4 Dec: the stored phase said "uploading" for 20 min with no job serving it (the app was reinstalled while the job ran), and
     * every Call tap opened that screen. When the store says a job runs but WorkManager has no live work for it: a job that already
     * has its session is queued again (it only polls that session: no upload, no new build); one without a session ends as failed,
     * so the user decides (BP-8: never rebuilt on its own).
     */
    suspend fun reconcile(c: Context) = withContext(Dispatchers.IO) {
        val s = PrepareStore.read(c)
        if (!s.phase.running) return@withContext
        val infos = runCatching { WorkManager.getInstance(c).getWorkInfosForUniqueWork(WORK).get() }.getOrNull() ?: return@withContext
        if (infos.any { !it.state.isFinished }) return@withContext
        if (s.sessionId != null) {
            LabLog.i("prepare", "job lost while ${s.phase}: queued again on the same session")
            val req = OneTimeWorkRequestBuilder<PrepareWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInputData(workDataOf(KEY_JOB to s.jobId))
                .build()
            WorkManager.getInstance(c).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, req)
        } else {
            LabLog.i("prepare", "job lost while ${s.phase} with no session: ended, the user decides")
            PrepareStore.update(c) { if (it.jobId == s.jobId) it.copy(phase = PreparePhase.FAILED, error = "job_lost") else it }
        }
    }

    /** BP-6: "Continue in background". */
    suspend fun setBackground(c: Context) { PrepareStore.update(c) { if (it.phase.running) it.copy(background = true) else it } }

    /** BP-10, BP-11: cancel from the screen. Idempotent with the worker's own cancel path. */
    suspend fun cancel(c: Context) {
        val s = PrepareStore.read(c)
        WorkManager.getInstance(c).cancelUniqueWork(WORK)
        finishCancel(c, s.jobId)
    }

    /**
     * Closes the server session (the existing `DELETE /lab/session/<id>`, which stops the build), ends the job, removes the
     * notification and stops the daily cache build for this take. The saved take stays (BP-10). Nothing happens for another job.
     */
    suspend fun finishCancel(c: Context, jobId: String) = withContext(Dispatchers.IO) {
        val s = PrepareStore.read(c)
        if (s.jobId != jobId || !s.phase.running) return@withContext
        s.sessionId?.let { sid -> val ok = runCatching { client(c, s.modal).delete(sid) }.getOrDefault(false); LabLog.i("prepare", "cancel: session closed=$ok") }
        PrepareStore.update(c) { PrepareMachine.reduce(it, PrepareEvent.Cancel) }
        LabStore.setSession(c, null)
        LabCacheWorker.cancel(c)
        PrepareNotes.cancelAll(c)
    }

    /** "Not now" on the Summon again question, or after reading a failure: the state returns to idle. */
    suspend fun dismiss(c: Context) {
        PrepareStore.update(c) { if (it.phase.running) it else it.copy(phase = PreparePhase.IDLE, error = null) }
    }

    /** "Delete my data" (BP-12): the job and the server work first, then the stored state. */
    suspend fun cancelAndClear(c: Context) {
        cancel(c)
        PrepareStore.clear(c)
        PrepareNotes.cancelAll(c)
    }
}
