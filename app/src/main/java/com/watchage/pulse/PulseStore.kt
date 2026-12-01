package com.watchage.pulse

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.watchage.dataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Heart in a Jar readings on the phone only (spec HJ-5.1): the newest 20 as JSON in DataStore, the
 * haptic tick setting (HJ-7.2), and which reading the user confirmed as taken after sitting still
 * for 5 minutes (HJ-5.3). Nothing here touches the network.
 */
@Singleton
class PulseStore @Inject constructor(@ApplicationContext private val context: Context) {

    val readings: Flow<List<CameraReading>> = context.dataStore.data.map { decode(it[READINGS]) }
    val latest: Flow<CameraReading?> = readings.map { it.firstOrNull() }
    val hapticsOn: Flow<Boolean> = context.dataStore.data.map { it[HAPTICS] ?: true }
    /**
     * The camera reading currently standing in for the resting heart rate (HJ-5.3), or null. Set by
     * the health repository each time it applies [CameraRhrFallback]; read by the Stitched Monster.
     */
    val fallbackInUse = kotlinx.coroutines.flow.MutableStateFlow<CameraReading?>(null)

    /** Time of the reading confirmed as resting, or 0. */
    val confirmedFor: Flow<Long> = context.dataStore.data.map { it[CONFIRMED_FOR] ?: 0L }

    /** The latest reading and whether the user confirmed it, in one read (for the age input). */
    suspend fun fallbackInput(): Pair<CameraReading?, Boolean> {
        val p = context.dataStore.data.first()
        val r = decode(p[READINGS]).firstOrNull()
        return r to (r != null && p[CONFIRMED_FOR] == r.timeMs)
    }

    suspend fun save(r: CameraReading) {
        context.dataStore.edit { p ->
            val list = listOf(r) + decode(p[READINGS])
            p[READINGS] = gson.toJson(list.take(KEEP).map { Stored(it.timeMs, it.bpm, it.confidence.name, it.source) })
        }
    }

    suspend fun setHaptics(on: Boolean) { context.dataStore.edit { it[HAPTICS] = on } }

    /** Confirms (or withdraws, with 0) that [timeMs]'s reading was taken at rest. */
    suspend fun confirmResting(timeMs: Long) { context.dataStore.edit { it[CONFIRMED_FOR] = timeMs } }

    private data class Stored(val t: Long, val bpm: Int, val c: String, val s: String?)

    private fun decode(json: String?): List<CameraReading> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val list: List<Stored> = gson.fromJson(json, object : TypeToken<List<Stored>>() {}.type)
            list.mapNotNull { s ->
                val c = runCatching { Confidence.valueOf(s.c) }.getOrNull() ?: return@mapNotNull null
                CameraReading(s.t, s.bpm, c, s.s ?: CameraReading.SOURCE)
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        private val READINGS = stringPreferencesKey("pulse_readings")
        private val HAPTICS = booleanPreferencesKey("pulse_haptics")
        private val CONFIRMED_FOR = longPreferencesKey("pulse_rest_confirmed_for")
        private const val KEEP = 20
        private val gson = Gson()
    }
}

/** For composables outside a ViewModel (the Stitched Monster) to reach the one [PulseStore]. */
@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
interface PulseStoreEntryPoint {
    fun pulseStore(): PulseStore
}
