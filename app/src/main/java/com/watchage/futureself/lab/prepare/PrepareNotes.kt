package com.watchage.futureself.lab.prepare

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import com.watchage.MainActivity
import com.watchage.R
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.UUID

/** Where the app is, for the announce rule. Set by the activity and the Future Self screen; read by the job and the capsule. */
object AppPresence {
    val state = MutableStateFlow(Presence(foreground = false, locked = false, onCandleScreen = false, inCall = false))
    fun update(f: (Presence) -> Presence) { state.value = f(state.value) }

    /** The current presence with the lock state read now. */
    fun now(context: Context): Presence =
        state.value.copy(locked = context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true)
}

/** The routes a notification opens, read once by the nav graph. */
object PendingRoute {
    const val EXTRA = "com.watchage.OPEN_ROUTE"
    const val PROGRESS = "future_self"             // reopening Future Self shows the candle while the job runs (BP-4)
    const val REVEAL = "future_self"
    val route = MutableStateFlow<String?>(null)
}

/** A tap on the ready capsule: the Future Self screen starts the call once it shows the reveal. The value is "the call is on Modal". */
object PendingCall {
    val request = MutableStateFlow<Boolean?>(null)
}

/**
 * BP-13: the notifications of the background preparation, with exactly the texts of the spec. One low-importance channel.
 * Nothing in them names a face, voice, recording or health value.
 */
object PrepareNotes {
    private const val CHANNEL = "future_self_prepare"
    private const val ONGOING_ID = 4721
    private const val DONE_ID = 4722

    const val TITLE_RUNNING = "Summoning your future self"
    const val TEXT_RUNNING = "Your future self is taking shape. You can continue using your phone."
    const val TITLE_READY = "Your future self is waiting."
    const val TEXT_READY = "The ritual is complete. Tap to meet yourself."
    const val TITLE_FAILED = "The ritual was interrupted"
    const val TEXT_FAILED = "Open Hauntspan to try again."
    /** BP-26: an under-18 refusal says only this. */
    const val TEXT_UNDER_18 = "Open Hauntspan."

    private fun nm(c: Context) = c.getSystemService(NotificationManager::class.java)

    private fun channel(c: Context) {
        nm(c)?.createNotificationChannel(NotificationChannel(CHANNEL, "Future Self", NotificationManager.IMPORTANCE_LOW))
    }

    private fun open(c: Context, code: Int): PendingIntent =
        PendingIntent.getActivity(c, code,
            Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(PendingRoute.EXTRA, PendingRoute.REVEAL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** The ongoing notification: determinate when the lab reports progress. */
    fun running(c: Context, workId: UUID, progress: Double): Notification {
        channel(c)
        val pct = (progress * 100).toInt().coerceIn(0, 100)
        return NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(TITLE_RUNNING).setContentText(TEXT_RUNNING)
            .setStyle(NotificationCompat.BigTextStyle().bigText(TEXT_RUNNING))
            .setProgress(100, pct, pct <= 0)
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open(c, 1))
            .addAction(0, "View progress", open(c, 2))
            .addAction(0, "Cancel", WorkManager.getInstance(c).createCancelPendingIntent(workId))
            .build()
    }

    fun foreground(c: Context, workId: UUID, progress: Double): ForegroundInfo =
        if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(ONGOING_ID, running(c, workId, progress), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(ONGOING_ID, running(c, workId, progress))

    private fun canNotify(c: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(c, android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun updateRunning(c: Context, workId: UUID, progress: Double) {
        if (canNotify(c)) runCatching { nm(c)?.notify(ONGOING_ID, running(c, workId, progress)) }
    }

    fun ready(c: Context) = post(c, TITLE_READY, TEXT_READY)

    fun failed(c: Context, under18: Boolean) = post(c, TITLE_FAILED, if (under18) TEXT_UNDER_18 else TEXT_FAILED)

    private fun post(c: Context, title: String, text: String) {
        if (!canNotify(c)) return
        channel(c)
        val n = NotificationCompat.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(title).setContentText(text).setAutoCancel(true).setContentIntent(open(c, 3)).build()
        runCatching { nm(c)?.notify(DONE_ID, n) }
    }

    fun cancelRunning(c: Context) { nm(c)?.cancel(ONGOING_ID) }
    fun cancelAll(c: Context) { nm(c)?.cancel(ONGOING_ID); nm(c)?.cancel(DONE_ID) }
}
