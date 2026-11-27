package com.watchage.engine

import com.watchage.Evidence
import com.watchage.data.db.HealthSnapshot
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.max

/** One raw, timestamped heart-rate reading (the reader returns these; it does no analysis). */
data class HrReading(val time: Instant, val bpm: Float)

/** One analysed night. [nightDate] is the local date of the evening the night started. */
data class NightSummary(
    val nightDate: LocalDate,
    /** Lowest rolling 5-min mean HR inside the sleep session. */
    val sleepRhrBpm: Double?,
    /** Local-time hours (0-23) at which spike episodes started. Empty = no spikes. */
    val spikeHours: List<Int>
)

/**
 * Night heart-rate analysis, pure Kotlin. The spike rule is the one that used to sit in
 * HeartRateReader (moved here, values unchanged, now in Evidence.kt).
 */
object NightSpikes {

    /** The evening date a time belongs to (02:00 on the 5th -> the night of the 4th). */
    fun nightDateOf(time: Instant, zone: ZoneId): LocalDate =
        time.atZone(zone).minusHours(Evidence.NIGHT_EVENING_SHIFT_HOURS).toLocalDate()

    /**
     * Analyses the most recent [maxNights] nights. [sessions] are sleep sessions (start, end).
     * Hours are in [zone] (the phone's local time zone). A night is keyed by the evening its
     * session started. Split sleep on the same night is merged.
     */
    fun analyzeNights(
        readings: List<HrReading>,
        sessions: List<Pair<Instant, Instant>>,
        zone: ZoneId,
        maxNights: Int = Evidence.NIGHT_SIGNAL_NIGHTS
    ): List<NightSummary> {
        val minSession = Duration.ofMinutes((Evidence.MIN_SLEEP_SESSION_HOURS * MINUTES_PER_HOUR).toLong())
        val byNight = linkedMapOf<LocalDate, NightSummary>()

        sessions
            .filter { (s, e) -> Duration.between(s, e) >= minSession }
            .sortedByDescending { it.first }
            .forEach { (start, end) ->
                val summary = analyzeSession(readings, start, end, zone) ?: return@forEach
                val prev = byNight[summary.nightDate]
                byNight[summary.nightDate] = if (prev == null) summary else merge(prev, summary)
            }

        return byNight.values.sortedByDescending { it.nightDate }.take(maxNights).sortedBy { it.nightDate }
    }

    private fun merge(a: NightSummary, b: NightSummary) = NightSummary(
        nightDate = a.nightDate,
        sleepRhrBpm = listOfNotNull(a.sleepRhrBpm, b.sleepRhrBpm).minOrNull(),
        spikeHours = (a.spikeHours + b.spikeHours).distinct().sorted()
    )

    private fun analyzeSession(
        readings: List<HrReading>,
        start: Instant,
        end: Instant,
        zone: ZoneId
    ): NightSummary? {
        val inside = readings.filter { !it.time.isBefore(start) && !it.time.isAfter(end) }.sortedBy { it.time }
        if (inside.size < Evidence.NIGHT_MIN_READINGS) return null

        val lowest = lowestRollingMean(inside, start, end) ?: return null
        if (lowest < Evidence.NIGHT_RHR_MIN_BPM || lowest > Evidence.NIGHT_RHR_MAX_BPM) return null

        val threshold = max(Evidence.NIGHT_SPIKE_ABS_BPM, lowest + Evidence.NIGHT_SPIKE_ABOVE_LOWEST_BPM)
        val spikes = inside.filter { it.bpm > threshold }
        val hours = if (spikes.size >= Evidence.NIGHT_SPIKE_MIN_READINGS) {
            spikeEpisodeHours(spikes, zone)
        } else {
            emptyList()
        }
        return NightSummary(nightDateOf(start, zone), lowest, hours)
    }

    /** Hour each spike episode started. Readings closer than the gap belong to one episode. */
    private fun spikeEpisodeHours(spikes: List<HrReading>, zone: ZoneId): List<Int> {
        val gap = Duration.ofMinutes(Evidence.NIGHT_SPIKE_EPISODE_GAP_MIN)
        val hours = mutableListOf<Int>()
        var prev: Instant? = null
        for (r in spikes) {
            if (prev == null || Duration.between(prev, r.time) > gap) {
                hours.add(r.time.atZone(zone).hour)
            }
            prev = r.time
        }
        return hours.distinct().sorted()
    }

    private fun lowestRollingMean(samples: List<HrReading>, start: Instant, end: Instant): Double? {
        var best: Double? = null
        var windowStart = start
        while (!windowStart.plusSeconds(Evidence.NIGHT_RHR_WINDOW_SECONDS).isAfter(end)) {
            val windowEnd = windowStart.plusSeconds(Evidence.NIGHT_RHR_WINDOW_SECONDS)
            val inWindow = samples.filter { !it.time.isBefore(windowStart) && it.time.isBefore(windowEnd) }
            if (inWindow.isNotEmpty()) {
                val mean = inWindow.map { it.bpm.toDouble() }.average()
                if (best == null || mean < best) best = mean
            }
            windowStart = windowStart.plusSeconds(Evidence.NIGHT_RHR_STEP_SECONDS)
        }
        return best
    }

    private const val MINUTES_PER_HOUR = 60.0
}

data class SpikeGroup(val hour: Int, val nights: Int)

data class NightSignalsResult(
    /** Nights (of the last 7) that have night data. */
    val nightsConsidered: Int,
    val spikeGroups: List<SpikeGroup>,
    val highRhrNights: Int,
    /** Nights with a spike or a high sleeping RHR. Drives the ghost count. */
    val flaggedNights: Int,
    /** Notable events. Same strings the ghost doctor summary gets and the ghost tap text shows. */
    val events: List<String>
)

/** Turns stored night data into notable events, the ghost count and the bad-sleep flag. */
object NightSignals {

    private const val HOURS_ON_CLOCK = 12
    private const val HOURS_PER_DAY = 24

    const val SPIKE_PREFIX = "HR spike "
    const val RESTED_HIGH_PREFIX = "Heart rested high "

    fun isNightEvent(event: String): Boolean =
        event.startsWith(SPIKE_PREFIX) || event.startsWith(RESTED_HIGH_PREFIX)

    fun formatSpikeHours(hours: List<Int>): String = hours.joinToString(",")

    fun parseSpikeHours(raw: String?): List<Int> =
        raw?.split(',')?.mapNotNull { it.trim().toIntOrNull() } ?: emptyList()

    /** Uses the last [Evidence.NIGHT_SIGNAL_NIGHTS] snapshots (each is the night that began that evening). */
    fun analyze(snapshots: List<HealthSnapshot>): NightSignalsResult {
        val nights = snapshots.sortedBy { it.date }.takeLast(Evidence.NIGHT_SIGNAL_NIGHTS)
            .filter { it.nightSpikeHours != null || it.sleepRhrBpm != null }

        val hourCounts = mutableMapOf<Int, Int>()
        var highRhr = 0
        var rhrNights = 0
        var flagged = 0
        for (n in nights) {
            val hours = parseSpikeHours(n.nightSpikeHours)
            hours.forEach { hourCounts.merge(it, 1, Int::plus) }
            val high = (n.sleepRhrBpm ?: 0.0) > Evidence.HIGH_SLEEP_RHR_BPM
            if (n.sleepRhrBpm != null) rhrNights++
            if (high) highRhr++
            if (hours.isNotEmpty() || high) flagged++
        }

        val groups = hourCounts.map { SpikeGroup(it.key, it.value) }
            .sortedWith(compareByDescending<SpikeGroup> { it.nights }.thenBy { it.hour })

        val events = buildList {
            groups.forEach { add("$SPIKE_PREFIX${formatHourRange(it.hour)} on ${nightsText(it.nights)}") }
            if (highRhr > 0) add("${RESTED_HIGH_PREFIX}on $highRhr of $rhrNights nights")
        }
        return NightSignalsResult(nights.size, groups, highRhr, flagged, events)
    }

    /**
     * Bad-sleep rule for the lights: reuses the engine's own sleep curves on last night's
     * numbers. Bad when duration or consistency adds more than the threshold in years.
     */
    fun isBadSleep(latest: HealthSnapshot?): Boolean {
        latest ?: return false
        val duration = latest.sleepDurationHours?.let { Evidence.YEARS_PER_LN_HR * sleepDurationLnHr(it) } ?: 0.0
        val consistency = latest.sleepRegularityIndex?.let { Evidence.YEARS_PER_LN_HR * sleepConsistencyLnHr(it) } ?: 0.0
        return duration > Evidence.BAD_SLEEP_YEARS_THRESHOLD || consistency > Evidence.BAD_SLEEP_YEARS_THRESHOLD
    }

    /** A night that would raise a ghost: a spike, or a high sleeping RHR (same rule as [analyze]). */
    fun isGhostNight(s: HealthSnapshot): Boolean =
        parseSpikeHours(s.nightSpikeHours).isNotEmpty() || (s.sleepRhrBpm ?: 0.0) > Evidence.HIGH_SLEEP_RHR_BPM

    private fun nightsText(n: Int) = if (n == 1) "1 night" else "$n nights"

    /** 2 -> "2-3 AM", 11 -> "11 AM-12 PM", 0 -> "12-1 AM". */
    fun formatHourRange(hour: Int): String {
        val next = (hour + 1) % HOURS_PER_DAY
        val startSuffix = suffix(hour)
        val endSuffix = suffix(next)
        return if (startSuffix == endSuffix) {
            "${clock(hour)}-${clock(next)} $endSuffix"
        } else {
            "${clock(hour)} $startSuffix-${clock(next)} $endSuffix"
        }
    }

    private fun clock(hour: Int) = if (hour % HOURS_ON_CLOCK == 0) HOURS_ON_CLOCK else hour % HOURS_ON_CLOCK
    private fun suffix(hour: Int) = if (hour < HOURS_ON_CLOCK) "AM" else "PM"
}
