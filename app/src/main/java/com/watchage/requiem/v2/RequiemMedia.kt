package com.watchage.requiem.v2

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.ContextCompat
import com.watchage.core.night.HeartMusic
import com.watchage.core.night.NightAnalysis

/**
 * The Requiem's MediaSession, media notification and lock-screen controls (spec requiem-player-fixes RP-7.6):
 * play, pause and seek. The artwork is one phonograph frame drawn with the scene code.
 */
class RequiemMedia(private val context: Context, private val onPlay: () -> Unit, private val onPause: () -> Unit, private val onSeek: (Double) -> Unit) {
    private val session = MediaSession(context, "HeartbeatRequiem")
    private val nm = context.getSystemService(NotificationManager::class.java)
    private var art: Bitmap? = null
    private var title = "Heartbeat Requiem"
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            when (i?.action) { ACTION_PLAY -> onPlay(); ACTION_PAUSE -> onPause() }
        }
    }

    init {
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() = this@RequiemMedia.onPlay()
            override fun onPause() = this@RequiemMedia.onPause()
            override fun onSeekTo(pos: Long) = this@RequiemMedia.onSeek(pos / 1000.0)
        })
        session.isActive = true
        val f = IntentFilter().apply { addAction(ACTION_PLAY); addAction(ACTION_PAUSE) }
        ContextCompat.registerReceiver(context, receiver, f, ContextCompat.RECEIVER_NOT_EXPORTED)
        nm?.createNotificationChannel(NotificationChannel(CHANNEL, "Requiem player", NotificationManager.IMPORTANCE_LOW))
    }

    /** Draws the artwork once for this night and genre. */
    fun setPiece(night: NightAnalysis, genreTitle: String, labelFont: Typeface?, titleFont: Typeface?) {
        title = "Heartbeat Requiem \u00B7 $genreTitle"
        art = runCatching {
            val bmp = androidx.compose.ui.graphics.ImageBitmap(512, 512)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(bmp), Size(512f, 512f)) {
                drawRequiemScene(SceneInput(night, 0.35f, 0f, true, labelFont, titleFont))
            }
            bmp.asAndroidBitmap()
        }.getOrNull()
        session.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, "Your night, scored")
            .putLong(MediaMetadata.METADATA_KEY_DURATION, HeartMusic.PIECE_SECONDS * 1000L)
            .also { b -> art?.let { b.putBitmap(MediaMetadata.METADATA_KEY_ART, it) } }
            .build())
    }

    /** Publishes the state and the notification. Cheap; call on play, pause, seek and about once a second. */
    fun update(playing: Boolean, positionSec: Double) {
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SEEK_TO)
            .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, (positionSec * 1000).toLong(), if (playing) 1f else 0f)
            .build())
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val action = if (playing) ACTION_PAUSE else ACTION_PLAY
        val pi = PendingIntent.getBroadcast(context, if (playing) 1 else 2, Intent(action).setPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val icon = Icon.createWithResource(context, if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
        val n = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title).setContentText("Your night, scored")
            .setLargeIcon(art)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(playing)
            .addAction(Notification.Action.Builder(icon, if (playing) "Pause" else "Play", pi).build())
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0))
            .build()
        runCatching { nm?.notify(NOTE_ID, n) }
    }

    fun release() {
        runCatching { context.unregisterReceiver(receiver) }
        nm?.cancel(NOTE_ID)
        session.isActive = false
        session.release()
    }

    private companion object {
        const val CHANNEL = "requiem_player"
        const val NOTE_ID = 4712
        const val ACTION_PLAY = "com.watchage.requiem.PLAY"
        const val ACTION_PAUSE = "com.watchage.requiem.PAUSE"
    }
}
