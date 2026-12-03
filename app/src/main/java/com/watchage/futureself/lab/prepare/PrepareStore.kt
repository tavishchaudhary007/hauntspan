package com.watchage.futureself.lab.prepare

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.gson.Gson
import com.watchage.dataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * BP-3: the preparation's state on the phone (the app's DataStore, one JSON value). The job writes it; the screen, the capsule
 * and a restarted process read it. Holds ids, a phase and numbers only: no face, voice, recording or health data.
 */
object PrepareStore {
    private val KEY = stringPreferencesKey("future_self_prepare")
    private val gson = Gson()

    private fun parse(s: String?): PrepareState = runCatching { gson.fromJson(s, PrepareState::class.java) }.getOrNull() ?: PrepareState()

    fun flow(context: Context): Flow<PrepareState> = context.dataStore.data.map { parse(it[KEY]) }.distinctUntilChanged()

    suspend fun read(context: Context): PrepareState = flow(context).first()

    /** Atomic read-modify-write; returns the new state. */
    suspend fun update(context: Context, f: (PrepareState) -> PrepareState): PrepareState {
        var out = PrepareState()
        context.dataStore.edit { p -> out = f(parse(p[KEY])).also { p[KEY] = gson.toJson(it) } }
        return out
    }

    suspend fun clear(context: Context) { context.dataStore.edit { it.remove(KEY) } }

    /** Marks the announcement once: true only for the caller that changed NONE to [how] on a READY job. */
    suspend fun claimAnnounce(context: Context, how: Announced): Boolean {
        var won = false
        update(context) { s ->
            if (s.phase == PreparePhase.READY && s.announced == Announced.NONE) { won = true; s.copy(announced = how) } else s
        }
        return won
    }
}
