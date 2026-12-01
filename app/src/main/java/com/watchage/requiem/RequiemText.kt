package com.watchage.requiem

import com.watchage.core.night.NightAnalysis
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The words of the Requiem card (spec heartbeat-requiem HR-3.4, HR-5.1). Pure, no Android. */
object RequiemText {
    const val SUBTITLE = "Last night, as music"
    const val EMPTY = "No night to play yet. Wear your watch to bed and the organ will play tomorrow."
    const val CALM = "A lullaby for the dead. Peaceful."
    const val MANY = "The organ screamed all night."
    /** 3 or more spikes is "many". */
    const val MANY_FROM = 3

    private val clock = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
    private val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM", Locale.US)

    /** "3:12 am" */
    fun clock(ms: Long, zone: ZoneId): String =
        clock.format(Instant.ofEpochMilli(ms).atZone(zone)).lowercase(Locale.US)

    /** The date the night ended, "Sun 29 Nov". */
    fun day(a: NightAnalysis, zone: ZoneId): String = dayFmt.format(Instant.ofEpochMilli(a.night.endMs).atZone(zone))

    /** "7 h 12 min" */
    fun duration(ms: Long): String {
        val m = (ms / 60_000L).toInt()
        return if (m < 60) "$m min" else "${m / 60} h ${m % 60} min"
    }

    fun comment(a: NightAnalysis, zone: ZoneId): String = when {
        a.spikes.isEmpty() -> CALM
        a.spikes.size >= MANY_FROM -> MANY
        else -> "Something stirred at ${clock(a.spikes.maxBy { it.severity }.startMs, zone)}."
    }

    /** What TalkBack reads: "90 seconds, 2 spikes, at 2:40 am and 4:05 am". */
    fun describe(a: NightAnalysis, zone: ZoneId): String {
        val n = a.spikes.size
        val times = a.spikes.map { clock(it.startMs, zone) }
        val spikes = when (n) {
            0 -> "no spikes"
            1 -> "1 spike, at ${times[0]}"
            else -> "$n spikes, at ${times.dropLast(1).joinToString(", ")} and ${times.last()}"
        }
        return "${RequiemConstants.DURATION_S} seconds, $spikes"
    }
}
