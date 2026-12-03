package com.watchage.ghosts

import com.watchage.requiem.RequiemText
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The words of the Bedroom Ghosts scene (spec bedroom-ghosts BG-3.7, BG-5, BG-6.4). */
object GhostText {
    const val COACH_MOVE = "Point at your bed from about 1 m away and move the phone slowly from side to side."
    const val COACH_TAP = "Tap your bed, or press Place ghosts here."
    const val TOO_DARK = "Even ghosts need some light. Turn a lamp on."
    const val NO_SURFACE = "Plain sheets are hard to see. Press Place ghosts here, or point at the pillow or the floor."
    const val TRACKING_LOST = "The ghosts lost you. Hold still for a moment."
    const val FRIENDLY = "Nothing haunted your bed for 14 nights. Rest easy."

    private val dayName = DateTimeFormatter.ofPattern("EEEE", Locale.US)
    private val dateFmt = DateTimeFormatter.ofPattern("d MMMM", Locale.US)

    fun weekday(g: Ghost, zone: ZoneId): String = dayName.format(Instant.ofEpochMilli(g.nightEndMs).atZone(zone))
    fun date(g: Ghost, zone: ZoneId): String = dateFmt.format(Instant.ofEpochMilli(g.nightEndMs).atZone(zone))
    fun spikeTime(g: Ghost, zone: ZoneId): String = RequiemText.clock(g.spikeStartMs, zone)

    private fun quip(g: Ghost): String = when {
        g.severity < GhostConstants.QUIP_MILD_BELOW -> "A restless dream, perhaps?"
        g.severity < GhostConstants.QUIP_MID_BELOW -> "Late coffee, perhaps?"
        else -> "Something was chasing you."
    }

    /** "Tuesday's ghost: your heart hit 112 at 3:12 am. Late coffee, perhaps?" */
    fun line(g: Ghost, zone: ZoneId): String =
        "${weekday(g, zone)}'s ghost: your heart hit ${g.peakBpm} at ${spikeTime(g, zone)}. ${quip(g)}"

    /** "peak 112 bpm, baseline 58 bpm" */
    fun peakVsBaseline(g: Ghost): String = "Peak ${g.peakBpm} bpm vs baseline ${g.baselineBpm} bpm"

    fun duration(g: Ghost): String = RequiemText.duration(g.durationMs)

    /** What TalkBack reads: "Ghost 1 of 3: 24 November, peak 112 bpm at 3:12 am". */
    fun describe(g: Ghost, of: Int, zone: ZoneId): String =
        "Ghost ${g.number} of $of: ${date(g, zone)}, peak ${g.peakBpm} bpm at ${spikeTime(g, zone)}"
}
