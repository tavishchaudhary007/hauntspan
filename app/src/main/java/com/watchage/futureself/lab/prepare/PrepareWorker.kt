package com.watchage.futureself.lab.prepare

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.work.CoroutineWorker
import androidx.work.WorkInfo
import androidx.work.WorkerParameters
import com.watchage.futureself.lab.LabCacheSync
import com.watchage.futureself.lab.LabClient
import com.watchage.futureself.lab.LabConstants
import com.watchage.futureself.lab.LabLog
import com.watchage.futureself.lab.LabStore
import com.watchage.futureself.lab.LabUpload
import com.watchage.futureself.lab.SavedRecording
import com.watchage.futureself.lab.UnderAgeException
import com.watchage.futureself.lab.LabCacheWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Spec future-self-background-preparation BP-2 to BP-17: the whole preparation as one foreground (dataSync) WorkManager job.
 * Uploads once (BP-5), polls the lab every 10 s only while building (BP-17), downloads and checks the clips (BP-13), announces once,
 * never rebuilds a lost session (BP-8), and cancels the server work when it is cancelled (BP-10).
 */
class PrepareWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val c = applicationContext
        val jobId = inputData.getString(Prepare.KEY_JOB) ?: return Result.failure()
        val s = PrepareStore.read(c)
        if (s.jobId != jobId || !s.phase.running) return Result.success()          // a stale job, or one that already ended
        runCatching { setForeground(PrepareNotes.foreground(c, id, s.progress)) }
        return try {
            withContext(Dispatchers.IO) { run(c, jobId) }
        } catch (e: CancellationException) {
            // Only the app's own cancel (the notification action, the screen, Delete my data) closes the server session. A lost
            // network or a constraint stop lets WorkManager run the job again later.
            if (stopReason == WorkInfo.STOP_REASON_CANCELLED_BY_APP) withContext(NonCancellable) { Prepare.finishCancel(c, jobId) }
            throw e
        }
    }

    private suspend fun run(c: Context, jobId: String): Result {
        var s = PrepareStore.read(c)
        val lab = Prepare.client(c, s.modal)
        // BP-6.1: the first run in a new process reads why the last process ended.
        if (!checkedThisProcess) {
            checkedThisProcess = true
            val exits = exits(c)
            if (ExitRule.cancelOnRestart(s, exits)) {
                LabLog.i("prepare", "the last process was closed by the user: cancelling")
                Prepare.finishCancel(c, jobId); return Result.success()
            }
            s = PrepareStore.update(c) { it.copy(exitSeen = ExitRule.newestAfter(it, exits)) }
        }
        val sync = LabCacheSync(c, lab)
        LabLog.i("prepare", "job runs (attempt ${runAttemptCount + 1}), phase ${s.phase}, session ${if (s.sessionId != null) "known" else "none yet"}")
        if (s.sessionId == null) {
            // Fix 4 Dec: a cold Modal lab answers its first request only after 1-3 min, while this job's client times out in 10 s, so
            // the upload failed and waited in WorkManager's backoff with the screen on "sending". Wait for the lab to wake first
            // (the existing /warm, up to 5 min); this is the same wake the call itself pays, no extra GPU.
            if (s.modal) {
                val t0 = SystemClock.elapsedRealtime()
                val awake = lab.warm()
                LabLog.i("prepare", "modal lab ${if (awake) "awake" else "not answering"} after ${(SystemClock.elapsedRealtime() - t0) / 1000} s")
                if (!awake) return if (runAttemptCount < Prepare.MAX_ATTEMPTS - 1) Result.retry() else end(c, jobId, PrepareEvent.UploadFailed(false))
            }
            val saved = SavedRecording(LabStore.work(c))
            if (!saved.valid()) return end(c, jobId, PrepareEvent.UploadFailed(false))
            val ages = com.google.gson.Gson().fromJson(inputData.getString(Prepare.KEY_AGES), Map::class.java)
                .entries.associate { (k, v) -> k.toString() to (v as Number).toDouble() }
            val up = LabUpload(saved.photo, saved.video, saved.consent, ages, inputData.getDouble(Prepare.KEY_CHRON, 35.0), inputData.getString(Prepare.KEY_DECL) ?: "as_is")
            val sid = try {
                sync.open(up)
            } catch (e: CancellationException) { throw e
            } catch (e: UnderAgeException) {
                saved.delete()                                    // RU-4.1: a refused face is never kept
                return end(c, jobId, PrepareEvent.UploadFailed(true))
            } catch (e: Exception) {
                LabLog.i("prepare", "upload failed: ${e.javaClass.simpleName}")
                // BP-8: three tries with WorkManager's exponential backoff, then a stop. Nothing restarts forever.
                return if (runAttemptCount < Prepare.MAX_ATTEMPTS - 1) Result.retry() else end(c, jobId, PrepareEvent.UploadFailed(false))
            }
            LabStore.setSession(c, sid)                           // BP-5: remembered right away
            s = PrepareStore.update(c) { PrepareMachine.reduce(it, PrepareEvent.Uploaded(sid)) }
        }
        val sid = s.sessionId ?: return Result.success()
        var misses = 0
        val started = SystemClock.elapsedRealtime()
        // BP-17: polls only while the phase says so; stops at any end phase.
        while (PrepareStore.read(c).phase.polls) {
            val built = lab.buildStatus(sid)
            if (built == null) {
                if (lab.gone(sid)) return end(c, jobId, PrepareEvent.SessionGone)
                if (++misses >= Prepare.MAX_MISSES) {
                    return if (runAttemptCount < Prepare.MAX_ATTEMPTS - 1) Result.retry() else end(c, jobId, PrepareEvent.NetworkGaveUp)
                }
                delay(Prepare.POLL_MS); continue
            }
            misses = 0
            val st = built.status
            val line = lab.progress(sid)?.line.orEmpty()
            val now = PrepareStore.update(c) { PrepareMachine.reduce(it, PrepareEvent.Polled(st.done, st.error, st.progress, st.stage, line)) }
            PrepareNotes.updateRunning(c, id, now.progress)
            when (now.phase) {
                PreparePhase.DOWNLOADING -> return download(c, jobId, lab, sync, sid, built, started)
                PreparePhase.BUILDING -> delay(Prepare.POLL_MS)
                else -> return end(c, jobId, null)
            }
        }
        return Result.success()
    }

    /** BP-13: every listed clip downloaded and checked before "ready". */
    private suspend fun download(c: Context, jobId: String, lab: LabClient, sync: LabCacheSync, sid: String, built: LabClient.Built, started: Long): Result {
        sync.storeBuilt(built.items)
        val cache = LabStore.cache(c)
        val valid = ArrayList<Boolean>(); val names = HashSet<String>()
        for ((tl, m) in built.status.clips) for ((name, url) in m) {
            val key = "${name}_$tl"
            var ok = false
            for (attempt in 1..3) {
                ok = runCatching { cache.put(key, lab.download(url)) }.map { fileOk(it) }.getOrDefault(false)
                if (ok) break
                cache.file(key).delete(); delay(2000L * attempt)
            }
            valid += ok; if (ok) names += key
        }
        val listed = built.status.clips.values.sumOf { it.size }
        val ok = ClipCheck.allValid(listed, valid)
        val callable = ClipCheck.callable(names, LabConstants.TIMELINES)
        LabLog.i("prepare", "ready check: $listed clips listed, ${valid.count { it }} valid, callable $callable, ${(SystemClock.elapsedRealtime() - started) / 1000} s")
        return end(c, jobId, PrepareEvent.Downloaded(ok, callable, System.currentTimeMillis()))
    }

    /** Applies the last event (if any), then the one announcement the end phase calls for. */
    private suspend fun end(c: Context, jobId: String, e: PrepareEvent?): Result {
        val s = if (e != null) PrepareStore.update(c) { PrepareMachine.reduce(it, e) } else PrepareStore.read(c)
        if (s.jobId != jobId) return Result.success()
        PrepareNotes.cancelRunning(c)
        when (s.phase) {
            PreparePhase.READY -> {
                LabLog.i("prepare", "ready")
                val presence = AppPresence.now(c)
                if (AnnounceRule.decide(s, true, presence) == Announce.NOTIFICATION && PrepareStore.claimAnnounce(c, Announced.NOTIFICATION)) PrepareNotes.ready(c)
                // Task 4 (4 Dec): the greetings and chip answers are rendered in THIS session (the old full-mode job opened a second
                // session and rebuilt it). Only while the user is away, so a call that starts now never shares the GPU with them;
                // otherwise they are made after the call ends (LabController.endCall).
                val sid = s.sessionId
                if (sid != null && !presence.foreground) runCatching { LabCacheWorker.enqueueForSession(c, sid) }
            }
            PreparePhase.FAILED, PreparePhase.EXPIRED -> {
                LabLog.i("prepare", "ended: ${s.phase} (${s.error})")
                if (s.phase == PreparePhase.EXPIRED) LabStore.setSession(c, null)      // BP-8: never rebuilt on its own
                val p = AppPresence.now(c)
                if (!(p.foreground && p.onCandleScreen)) PrepareNotes.failed(c, s.error == PrepareMachine.UNDER_18)
            }
            else -> Unit
        }
        return Result.success()
    }

    private fun fileOk(f: File): Boolean = runCatching {
        f.inputStream().use { val h = ByteArray(8); it.read(h) == 8 && ClipCheck.validHeader(f.length(), h) }
    }.getOrDefault(false)

    @Suppress("NewApi")
    private fun exits(c: Context): List<ExitRule.Exit> {
        if (Build.VERSION.SDK_INT < 30) return emptyList()
        return runCatching {
            c.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(c.packageName, 0, 8)
                .map { ExitRule.Exit(it.reason, it.timestamp) }
        }.getOrDefault(emptyList())
    }

    companion object {
        /** One check per process: a job restarted in a new process is the one that reads the last exit reason. */
        @Volatile private var checkedThisProcess = false
    }
}
