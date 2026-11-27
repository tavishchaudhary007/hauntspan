package com.watchage.ui.house

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Heartbeat on open: a few haptic "lub-dub" beats at last night's sleeping resting heart rate.
 * The timing is pure Kotlin so it can be unit tested.
 */
object Heartbeat {

    // -- Design choices (premium-ui AC-10) --
    const val BEATS = 4
    const val MIN_BPM = 40.0
    const val MAX_BPM = 120.0
    const val LUB_MS = 45L
    const val DUB_MS = 35L
    const val LUB_AMPLITUDE = 220
    const val DUB_AMPLITUDE = 120
    /** The dub follows the lub after this share of one beat period. */
    const val DUB_OFFSET = 0.30

    private const val MS_PER_MIN = 60_000.0
    private val playedThisLaunch = AtomicBoolean(false)

    /** Time from one beat to the next, in ms. */
    fun periodMs(bpm: Double): Long = (MS_PER_MIN / bpm.coerceIn(MIN_BPM, MAX_BPM)).toLong()

    /** Waveform for [VibrationEffect.createWaveform]: alternating off/on durations, starting with "off". */
    fun timings(bpm: Double, beats: Int = BEATS): LongArray {
        val period = periodMs(bpm)
        val dubStart = (period * DUB_OFFSET).toLong()
        val out = ArrayList<Long>()
        for (i in 0 until beats) {
            val restBeforeLub = if (i == 0) 0L else period - dubStart - DUB_MS
            out += restBeforeLub
            out += LUB_MS
            out += dubStart - LUB_MS
            out += DUB_MS
        }
        return out.toLongArray()
    }

    /** Matches [timings]: 0 on "off" slots, the beat strength on "on" slots. */
    fun amplitudes(beats: Int = BEATS): IntArray {
        val out = ArrayList<Int>()
        repeat(beats) {
            out += listOf(0, LUB_AMPLITUDE, 0, DUB_AMPLITUDE)
        }
        return out.toIntArray()
    }

    /** True once per app launch: the first caller gets true, later callers false. */
    fun claimThisLaunch(): Boolean = playedThisLaunch.compareAndSet(false, true)

    /** Plays the heartbeat. Does nothing when the phone has no vibrator or touch feedback is off. */
    fun play(context: Context, bpm: Double) {
        val vibrator = context.getSystemService(Vibrator::class.java) ?: return
        if (!vibrator.hasVibrator()) return
        val feedbackOn = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 1
        }.getOrDefault(true)
        if (!feedbackOn) return
        if (!vibrator.hasAmplitudeControl()) {
            vibrator.vibrate(VibrationEffect.createWaveform(timings(bpm), -1))
        } else {
            vibrator.vibrate(VibrationEffect.createWaveform(timings(bpm), amplitudes(), -1))
        }
    }
}
