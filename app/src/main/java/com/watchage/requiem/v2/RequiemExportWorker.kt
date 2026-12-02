package com.watchage.requiem.v2

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.google.gson.Gson
import com.watchage.BuildConfig
import com.watchage.R
import com.watchage.core.night.ExportProgress
import com.watchage.core.night.Genre
import com.watchage.core.night.HeartMusic
import com.watchage.core.night.NightAnalysis
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import java.io.File

/**
 * Makes the share video at any time (spec requiem-player-fixes RP-4, RP-5): a foreground WorkManager job. With the
 * piece cached it renders straight away (progress starts at 60); without, it makes the piece first through the
 * shared [RequiemHub] (one Lyria session; a play during the export reads the same cache), then renders. One
 * progress number, never going backwards, in the notification and in the job's progress data.
 */
class RequiemExportWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    companion object {
        const val KEY_ANALYSIS = "analysis"; const val KEY_GENRE = "genre"; const val KEY_HAUNT = "haunt"; const val KEY_AGE = "age"
        const val KEY_WORST = "worst"; const val KEY_DOCTOR = "doctor"; const val KEY_OUT = "out"
        const val KEY_PERCENT = "percent"; const val KEY_STAGE = "stage"; const val KEY_OFFLINE = "offline"
        private const val CHANNEL = "requiem_export"
        private const val NOTE_ID = 4711
        const val SHEET_TEXT = "Composing your night (about 1.5 min), then building the video."

        fun input(context: Context, spec: PieceSpec, worst: String, doctor: String?, out: File): Data {
            val json = File(context.cacheDir, "requiem_export.json").apply { writeText(Gson().toJson(spec.night)) }
            return workDataOf(
                KEY_ANALYSIS to json.path, KEY_GENRE to spec.genre.id, KEY_HAUNT to spec.haunt, KEY_AGE to spec.age,
                KEY_WORST to worst, KEY_DOCTOR to doctor, KEY_OUT to out.path
            )
        }
    }

    override suspend fun doWork(): Result {
        val night = runCatching { Gson().fromJson(File(inputData.getString(KEY_ANALYSIS)!!).readText(), NightAnalysis::class.java) }.getOrNull()
            ?: return Result.failure()
        val spec = PieceSpec(night, Genre.of(inputData.getString(KEY_GENRE)), inputData.getBoolean(KEY_HAUNT, true), inputData.getDouble(KEY_AGE, 35.0))
        val out = File(inputData.getString(KEY_OUT) ?: return Result.failure())
        val files = RequiemHub.files(applicationContext.filesDir, spec.key)
        val progress = ExportProgress(cached = files.complete)
        var offline = false
        runCatching { setForeground(foreground(progress, offline)) }
        suspend fun report(stage: ExportProgress.Stage, f: Double) {
            val before = progress.percent
            progress.report(stage, f)
            if (progress.percent != before) {
                setProgress(workDataOf(KEY_PERCENT to progress.percent, KEY_STAGE to progress.stage.label, KEY_OFFLINE to offline))
                notify(progress, offline)
            }
        }

        if (!files.complete) {
            // Compose (0-60): our own silent session, or the one already running for this piece.
            val url = BuildConfig.GHOST_DOCTOR_URL.trim().takeIf { it.startsWith("https://") }?.trimEnd('/')?.plus("/music")
            var gen: Generation? = null
            while (gen == null) {
                gen = RequiemHub.generate(applicationContext.filesDir, spec, OkHttpClient(), url, BuildConfig.GHOST_DOCTOR_TOKEN.trim())
                if (gen == null) {
                    if (files.complete) break
                    delay(1000)       // another piece is being made: wait for that session to end
                }
            }
            if (gen != null) {
                while (!gen.finished) {
                    offline = gen.offline
                    report(ExportProgress.Stage.COMPOSE, gen.bufferedSec / HeartMusic.PIECE_SECONDS)
                    delay(500)
                }
                if (gen.failed) return Result.failure()
                offline = gen.offline
            }
            // Mix (60-70): the pulse is mixed per chunk; this stage is the audio file being finished.
            report(ExportProgress.Stage.MIX, 1.0)
        } else report(ExportProgress.Stage.MIX, 1.0)

        // Render (70-100).
        val label = runCatching { ResourcesCompat.getFont(applicationContext, R.font.specialelite_regular) }.getOrNull()
        val title = runCatching { ResourcesCompat.getFont(applicationContext, R.font.metalmania_regular) }.getOrNull()
        val end = EndInfo(spec.genre.title, inputData.getString(KEY_WORST).orEmpty(), inputData.getString(KEY_DOCTOR))
        var last = -1
        val ok = VideoExporter.export(night, files.m4a, out, end, label, title, HeartMusic.PIECE_SECONDS, spec.beats) { p ->
            val v = progress.report(ExportProgress.Stage.RENDER, p.toDouble())
            if (v != last) {
                last = v
                setProgressAsync(workDataOf(KEY_PERCENT to v, KEY_STAGE to progress.stage.label, KEY_OFFLINE to offline))
                notify(progress, offline)
            }
        }
        cancelNote()
        return if (ok) Result.success(workDataOf(KEY_OUT to out.path, KEY_PERCENT to progress.done(), KEY_OFFLINE to offline)) else Result.failure()
    }

    private fun note(p: ExportProgress, offline: Boolean): Notification {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        nm?.createNotificationChannel(NotificationChannel(CHANNEL, "Requiem video", NotificationManager.IMPORTANCE_LOW))
        return NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Requiem video: ${p.stage.label}")
            .setContentText("${p.percent}%" + if (offline) " \u00B7 the music maker did not answer, so the offline organ plays" else "")
            .setProgress(100, p.percent, false)
            .setOngoing(true).setOnlyAlertOnce(true)
            .build()
    }

    private fun foreground(p: ExportProgress, offline: Boolean): ForegroundInfo =
        if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(NOTE_ID, note(p, offline), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(NOTE_ID, note(p, offline))

    private fun canNotify(): Boolean = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(applicationContext, android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun notify(p: ExportProgress, offline: Boolean) {
        if (!canNotify()) return
        runCatching { applicationContext.getSystemService(NotificationManager::class.java)?.notify(NOTE_ID, note(p, offline)) }
    }

    private fun cancelNote() { applicationContext.getSystemService(NotificationManager::class.java)?.cancel(NOTE_ID) }
}
