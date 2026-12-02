package com.watchage.futureself.lab

import android.os.SystemClock

/**
 * Spec lab-call-stuck-filler LS-1: one line per step of a lab turn, with the time since the turn started, to Logcat
 * (tag LabCall) and to a ring of the last 20 lines for the debug panel. Never a token: anything that looks like one is
 * masked, and callers pass lengths, codes and stages, not the user's words.
 */
object LabLog {
    const val TAG = "LabCall"
    const val KEEP = 20
    private val ring = ArrayDeque<String>()
    @Volatile private var turnStart = 0L

    /** A new turn: times restart from 0. */
    fun turn() { turnStart = now() }

    fun i(step: String, msg: String) {
        val t = if (turnStart == 0L) 0L else now() - turnStart
        val line = "+${t}ms $step: ${mask(msg)}"
        synchronized(ring) { ring.addLast(line); while (ring.size > KEEP) ring.removeFirst() }
        runCatching { android.util.Log.i(TAG, line) }
    }

    fun lines(): List<String> = synchronized(ring) { ring.toList() }

    fun clear() = synchronized(ring) { ring.clear() }

    /** Long token-like runs (letters, digits, - _ .) longer than 20 characters become "abcd…(masked)". */
    fun mask(s: String): String = Regex("[A-Za-z0-9_\\-.]{21,}").replace(s) { m -> m.value.take(4) + "\u2026(masked)" }

    private fun now() = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(System.currentTimeMillis()).let { if (it == 0L) System.currentTimeMillis() else it }
}
