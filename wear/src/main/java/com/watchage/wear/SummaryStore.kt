package com.watchage.wear

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.watchage.wear.shared.WatchSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * The watch's cache of the last summary and images from the phone (spec wear WR-2.3). It works with
 * the phone away; the app shows a stale note after 2 days. The watch computes nothing.
 */
object SummaryStore {
    private const val PREFS = "hauntspan_summary"
    private const val FILE_PUMPKIN = "pumpkin.png"
    private const val FILE_AMBIENT = "ambient_age.png"

    data class Snapshot(val summary: WatchSummary?, val pumpkin: Bitmap?, val ambient: Bitmap?)

    private val state = MutableStateFlow<Snapshot?>(null)

    fun flow(context: Context): StateFlow<Snapshot?> {
        if (state.value == null) state.value = load(context)
        return state
    }

    fun current(context: Context): Snapshot = state.value ?: load(context).also { state.value = it }

    fun save(context: Context, summary: WatchSummary, pumpkinPng: ByteArray?, ambientPng: ByteArray?) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        summary.toMap().forEach { (k, v) ->
            when (v) {
                is Int -> p.putInt(k, v)
                is Long -> p.putLong(k, v)
                is Double -> p.putString(k, v.toString())
                is Boolean -> p.putBoolean(k, v)
                is String -> p.putString(k, v)
            }
        }
        if (summary.rooms.isEmpty()) p.remove(WatchSummary.KEY_ROOMS)
        p.apply()
        pumpkinPng?.let { File(context.filesDir, FILE_PUMPKIN).writeBytes(it) }
        ambientPng?.let { File(context.filesDir, FILE_AMBIENT).writeBytes(it) }
        state.value = load(context)
    }

    private fun load(context: Context): Snapshot {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val summary = if (!p.contains(WatchSummary.KEY_AGE)) null else WatchSummary.fromMap(
            mapOf(
                WatchSummary.KEY_AGE to p.getInt(WatchSummary.KEY_AGE, 0),
                WatchSummary.KEY_RANGE_LOW to p.getInt(WatchSummary.KEY_RANGE_LOW, 0),
                WatchSummary.KEY_RANGE_HIGH to p.getInt(WatchSummary.KEY_RANGE_HIGH, 0),
                WatchSummary.KEY_PACE to (p.getString(WatchSummary.KEY_PACE, null)?.toDoubleOrNull() ?: 1.0),
                WatchSummary.KEY_GHOSTS to p.getInt(WatchSummary.KEY_GHOSTS, 0),
                WatchSummary.KEY_BAD_NIGHT to p.getBoolean(WatchSummary.KEY_BAD_NIGHT, false),
                WatchSummary.KEY_DEMO to p.getBoolean(WatchSummary.KEY_DEMO, false),
                WatchSummary.KEY_UPDATED_AT to p.getLong(WatchSummary.KEY_UPDATED_AT, 0L)
            ) + (p.getString(WatchSummary.KEY_ROOMS, null)?.let { mapOf(WatchSummary.KEY_ROOMS to it) } ?: emptyMap())
        )
        fun bmp(name: String) = File(context.filesDir, name).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
        return Snapshot(summary, bmp(FILE_PUMPKIN), bmp(FILE_AMBIENT))
    }
}
