package com.watchage.wear

import com.watchage.wear.shared.WatchRoom
import java.text.DateFormat
import java.util.Date
import java.util.TimeZone

/** The words the round rooms show (spec wear round-rooms). Plain Kotlin, unit-tested; the watch computes nothing new. */
object RoomText {
    /** The state's words, the same three the list always used. Colour is never alone. */
    fun state(state: Int): String = when (state) { 0 -> "On target"; 2 -> "Costing years"; else -> "Watch it" }

    /** "Equivalent age 38" for the header; null without a summary. */
    fun header(age: Int?): String? = age?.let { "Equivalent age $it" }

    /** The value and the years on one line, e.g. "6.1 h  ·  +1.2 yrs". */
    fun valueLine(r: WatchRoom): String = listOf(r.value, r.change).filter { it.isNotBlank() }.joinToString("  \u00B7  ")

    /** TalkBack: the whole card in one sentence. */
    fun describe(r: WatchRoom): String = "${r.room}, ${r.name}, ${r.value}, ${r.change}, ${state(r.state)}"

    /** "Summary updated 3 Dec, 21:40" (summary-level, not the room's own time). */
    fun updated(ms: Long, zone: TimeZone = TimeZone.getDefault()): String {
        if (ms <= 0L) return "Summary not updated yet"
        val f = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).apply { timeZone = zone }
        return "Summary updated ${f.format(Date(ms))}"
    }
}
