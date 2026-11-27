package com.watchage.engine

import com.google.gson.Gson
import com.watchage.data.db.HealthSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class NightSignalsTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")
    private val utc = ZoneId.of("UTC")

    private fun at(zone: ZoneId, day: Int, hour: Int, minute: Int): Instant =
        LocalDateTime.of(2026, 10, day, hour, minute).atZone(zone).toInstant()

    /** One reading a minute at [base] bpm over the session, with [spikes] (instant -> bpm) on top. */
    private fun night(
        start: Instant,
        end: Instant,
        base: Float = 55f,
        spikes: Map<Instant, Float> = emptyMap()
    ): List<HrReading> {
        val out = mutableListOf<HrReading>()
        var t = start
        while (!t.isAfter(end)) {
            out.add(HrReading(t, spikes[t] ?: base))
            t = t.plusSeconds(60)
        }
        return out
    }

    private fun spikeRun(zone: ZoneId, day: Int, hour: Int, minute: Int, count: Int = 4): Map<Instant, Float> =
        (0 until count).associate { at(zone, day, hour, minute + it) to 110f }

    // ---- spike detection -------------------------------------------------------------

    @Test
    fun `spike after midnight is counted for the evening the night started`() {
        val start = at(kolkata, 20, 22, 0)
        val end = at(kolkata, 21, 6, 0)
        val readings = night(start, end, spikes = spikeRun(kolkata, 21, 2, 10))

        val result = NightSpikes.analyzeNights(readings, listOf(start to end), kolkata)

        assertEquals(1, result.size)
        assertEquals(LocalDate.of(2026, 10, 20), result[0].nightDate)
        assertEquals(listOf(2), result[0].spikeHours)
        assertEquals(55.0, result[0].sleepRhrBpm!!, 0.01)
    }

    @Test
    fun `session that starts after midnight still belongs to the previous evening`() {
        val start = at(kolkata, 21, 1, 0)
        val end = at(kolkata, 21, 7, 0)
        val readings = night(start, end)

        val result = NightSpikes.analyzeNights(readings, listOf(start to end), kolkata)

        assertEquals(LocalDate.of(2026, 10, 20), result[0].nightDate)
    }

    @Test
    fun `hours use the phone local time zone`() {
        val start = at(kolkata, 20, 22, 0)
        val end = at(kolkata, 21, 6, 0)
        val readings = night(start, end, spikes = spikeRun(kolkata, 21, 2, 10))

        val inKolkata = NightSpikes.analyzeNights(readings, listOf(start to end), kolkata)
        val inUtc = NightSpikes.analyzeNights(readings, listOf(start to end), utc)

        assertEquals(listOf(2), inKolkata[0].spikeHours)
        assertEquals(listOf(20), inUtc[0].spikeHours) // 02:10 IST is 20:40 UTC
    }

    @Test
    fun `two spike episodes give two start hours and a repeat in one hour counts once`() {
        val start = at(kolkata, 20, 22, 0)
        val end = at(kolkata, 21, 6, 0)
        val spikes = spikeRun(kolkata, 21, 1, 10) + spikeRun(kolkata, 21, 4, 0) + spikeRun(kolkata, 21, 4, 40)

        val result = NightSpikes.analyzeNights(night(start, end, spikes = spikes), listOf(start to end), kolkata)

        assertEquals(listOf(1, 4), result[0].spikeHours)
    }

    @Test
    fun `fewer than three spike readings is not a spike night`() {
        val start = at(kolkata, 20, 22, 0)
        val end = at(kolkata, 21, 6, 0)
        val readings = night(start, end, spikes = spikeRun(kolkata, 21, 2, 10, count = 2))

        val result = NightSpikes.analyzeNights(readings, listOf(start to end), kolkata)

        assertTrue(result[0].spikeHours.isEmpty())
    }

    @Test
    fun `short naps are ignored`() {
        val start = at(kolkata, 20, 14, 0)
        val end = at(kolkata, 20, 15, 0)

        val result = NightSpikes.analyzeNights(night(start, end), listOf(start to end), kolkata)

        assertTrue(result.isEmpty())
    }

    // ---- grouping + text -------------------------------------------------------------

    private fun snap(date: String, spikes: String?, rhr: Double?) = HealthSnapshot(
        date = date, sleepDurationHours = 7.5, sleepRegularityIndex = 85.0, stepsPerDay = null,
        hrZonesLowMinPerWeek = null, hrZonesHighMinPerWeek = null, strengthMinPerWeek = null,
        vo2MaxMlKgMin = null, restingHrBpm = null, leanMassFraction = null, computedWeeklyAge = null,
        chronologicalAge = 35.0, jurcaInputRestingHr = null, nightSpikeHours = spikes, sleepRhrBpm = rhr
    )

    @Test
    fun `nights are grouped by hour and written as notable events`() {
        val snaps = listOf(
            snap("2026-10-15", "", 61.0),
            snap("2026-10-16", "2", 70.2),
            snap("2026-10-17", "", 69.5),
            snap("2026-10-18", "3", 63.0),
            snap("2026-10-19", "2,4", 71.0),
            snap("2026-10-20", "2", 69.1),
            snap("2026-10-21", "", 66.0)
        )

        val result = NightSignals.analyze(snaps)

        assertEquals(
            listOf(
                "HR spike 2-3 AM on 3 nights",
                "HR spike 3-4 AM on 1 night",
                "HR spike 4-5 AM on 1 night",
                "Heart rested high on 4 of 7 nights"
            ),
            result.events
        )
        assertEquals(5, result.flaggedNights)
        assertEquals(4, result.highRhrNights)
        assertTrue(result.events.all { NightSignals.isNightEvent(it) })
    }

    @Test
    fun `only the last seven nights count and quiet nights give no events`() {
        val old = snap("2026-10-01", "2", 75.0)
        val quiet = (10..16).map { snap("2026-10-$it", "", 60.0) }

        val result = NightSignals.analyze(listOf(old) + quiet)

        assertTrue(result.events.isEmpty())
        assertEquals(0, result.flaggedNights)
    }

    @Test
    fun `nights without night data are skipped`() {
        val result = NightSignals.analyze(listOf(snap("2026-10-21", null, null)))
        assertEquals(0, result.nightsConsidered)
        assertTrue(result.events.isEmpty())
    }

    @Test
    fun `hour ranges read like a clock`() {
        assertEquals("2-3 AM", NightSignals.formatHourRange(2))
        assertEquals("12-1 AM", NightSignals.formatHourRange(0))
        assertEquals("11 AM-12 PM", NightSignals.formatHourRange(11))
        assertEquals("12-1 PM", NightSignals.formatHourRange(12))
        assertEquals("11 PM-12 AM", NightSignals.formatHourRange(23))
    }

    @Test
    fun `spike hours round trip through the stored text`() {
        assertEquals("2,4", NightSignals.formatSpikeHours(listOf(2, 4)))
        assertEquals(listOf(2, 4), NightSignals.parseSpikeHours("2,4"))
        assertTrue(NightSignals.parseSpikeHours("").isEmpty())
        assertTrue(NightSignals.parseSpikeHours(null).isEmpty())
    }

    // ---- bad sleep + demo ------------------------------------------------------------

    @Test
    fun `short irregular sleep is bad and a good night is not`() {
        val bad = snap("2026-10-21", "", 60.0).copy(sleepDurationHours = 5.4, sleepRegularityIndex = 58.0)
        val good = snap("2026-10-21", "", 60.0).copy(sleepDurationHours = 8.0, sleepRegularityIndex = 89.0)

        assertTrue(NightSignals.isBadSleep(bad))
        assertFalse(NightSignals.isBadSleep(good))
        assertFalse(NightSignals.isBadSleep(null))
    }

    @Test
    fun `demo sample triggers flickering lights and ghosts`() {
        val json = File("src/main/assets/demo_data.json").readText()
        val snaps = Gson().fromJson(json, Array<HealthSnapshot>::class.java).toList().sortedBy { it.date }

        val result = AgeModel.compute(snaps, 35.0) as AgeResult.Computed
        val signals = NightSignals.analyze(snaps)

        assertTrue(NightSignals.isBadSleep(snaps.last()))
        assertEquals(5, signals.flaggedNights)
        assertTrue(result.notableEvents.contains("HR spike 2-3 AM on 3 nights"))
        assertTrue(result.notableEvents.contains("Heart rested high on 4 of 7 nights"))
    }
}
