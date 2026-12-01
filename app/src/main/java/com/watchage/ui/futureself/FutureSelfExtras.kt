package com.watchage.ui.futureself

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.watchage.R
import com.watchage.futureself.lab.LabConstants
import com.watchage.futureself.lab.LabStore
import java.io.File
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime

/** The end card's one action (FSV2-7): a local notification tonight. Nothing leaves the phone. */
object FutureSelfReminder {
    const val CHANNEL = "future_self_reminder"
    private const val WORK = "future_self_reminder"

    /** 30 minutes before 11 pm tonight, or in 1 minute when that time has passed. */
    fun delayUntilTonight(now: LocalDateTime = LocalDateTime.now()): Duration {
        val at = now.toLocalDate().atTime(LocalTime.of(22, 30))
        return if (at.isAfter(now)) Duration.between(now, at) else Duration.ofMinutes(1)
    }

    fun schedule(context: Context, text: String) {
        val req = OneTimeWorkRequestBuilder<FutureSelfReminderWorker>()
            .setInitialDelay(delayUntilTonight())
            .setInputData(workDataOf("text" to text.take(200)))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, androidx.work.ExistingWorkPolicy.REPLACE, req)
    }
}

class FutureSelfReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        nm?.createNotificationChannel(NotificationChannel(FutureSelfReminder.CHANNEL, "Future self reminders", NotificationManager.IMPORTANCE_DEFAULT))
        val n = NotificationCompat.Builder(applicationContext, FutureSelfReminder.CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("Future you called")
            .setContentText(inputData.getString("text") ?: "Time for the step you promised.")
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(applicationContext).notify(7070, n) }
        return Result.success()
    }
}

/**
 * Demo mode (FSV2-8.4, debug builds): a pre-rendered call played from local files, so the demo works
 * when Colab is down. "Save as demo" copies the clips of a finished lab setup into
 * files/future_self_demo; demo calls copy them back into the clip cache and play with no lab.
 */
object FutureSelfDemo {
    private fun dir(context: Context) = File(context.noBackupFilesDir, "future_self_demo")
    private fun clips(context: Context) = File(dir(context), "clips")
    private fun sessionFile(context: Context) = File(dir(context), "session.txt")

    fun available(context: Context): Boolean =
        LabConstants.TIMELINES.any { File(clips(context), "idle_$it.mp4").isFile } && sessionFile(context).isFile

    /** Copies every cached lab clip (idle loops, fillers, prerendered chip answers) into the demo folder. */
    suspend fun saveFromCache(context: Context): Int {
        val sid = LabStore.session(context) ?: return 0
        val src = LabStore.cache(context).file("x").parentFile ?: return 0
        val d = clips(context).apply { deleteRecursively(); mkdirs() }
        var n = 0
        src.listFiles()?.filter { it.isFile }?.forEach { it.copyTo(File(d, it.name), overwrite = true); n++ }
        sessionFile(context).writeText(sid)
        return n
    }

    /** Puts the demo clips and session id back where the lab call reads them. */
    suspend fun install(context: Context) {
        val dst = LabStore.cache(context).file("x").parentFile ?: return
        clips(context).listFiles()?.forEach { it.copyTo(File(dst, it.name), overwrite = true) }
        LabStore.setSession(context, sessionFile(context).readText().trim())
    }

    fun delete(context: Context) { dir(context).deleteRecursively() }
}
