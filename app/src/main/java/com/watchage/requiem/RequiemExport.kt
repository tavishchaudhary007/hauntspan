package com.watchage.requiem

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.watchage.core.night.NightAnalysis
import java.io.File
import java.time.Instant
import java.time.ZoneId

/** Saves the piece as a WAV in app storage and shares it (spec heartbeat-requiem HR-4.2). Nothing is uploaded. */
object RequiemExport {
    fun file(context: Context, a: NightAnalysis, zone: ZoneId = ZoneId.systemDefault()): File {
        val day = Instant.ofEpochMilli(a.night.endMs).atZone(zone).toLocalDate()
        return File(File(context.filesDir, "requiem").apply { mkdirs() }, "heartbeat-requiem-$day.wav")
    }

    fun save(context: Context, pcm: ShortArray, a: NightAnalysis): File {
        val f = file(context, a)
        f.outputStream().buffered().use { RequiemWav.write(pcm, it) }
        return f
    }

    /** A chooser that shares [f] through the app's FileProvider. */
    fun shareIntent(context: Context, f: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.requiem", f)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "audio/wav"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "Share the Requiem").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
