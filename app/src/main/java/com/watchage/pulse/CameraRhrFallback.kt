package com.watchage.pulse

import com.watchage.data.db.HealthSnapshot
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One saved Heart in a Jar reading (HJ-5.1). */
data class CameraReading(
    val timeMs: Long,
    val bpm: Int,
    val confidence: Confidence,
    val source: String = SOURCE
) {
    companion object { const val SOURCE = "camera" }
}

/**
 * When a camera reading may stand in for the watch's resting heart rate (spec HJ-5.3). Never by
 * default: only with no watch resting heart rate in the last 7 days, a Good or Fair reading from the
 * last 7 days, and the user's "I sat still for 5 minutes" confirmation on that reading. The age
 * maths are unchanged; this only fills the one missing input, in memory.
 */
object CameraRhrFallback {

    /** The reading to use, or null when the fallback does not apply. */
    fun usable(
        snapshots: List<HealthSnapshot>,
        reading: CameraReading?,
        confirmed: Boolean,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault()
    ): CameraReading? {
        if (reading == null || !confirmed) return null
        if (reading.confidence == Confidence.POOR) return null
        val days = PulseConstants.FALLBACK_DAYS
        if (nowMs - reading.timeMs > days * 86_400_000L || reading.timeMs > nowMs) return null
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val from = today.minusDays(days)
        val watchRhr = snapshots.any { s ->
            (s.restingHrBpm != null || s.sleepRhrBpm != null) && runCatching { LocalDate.parse(s.date) }.getOrNull()?.let { it.isAfter(from) } == true
        }
        return if (watchRhr) null else reading
    }

    /** [snapshots] (any order) with the newest one's resting heart rate set from the camera, when [usable]. */
    fun apply(
        snapshots: List<HealthSnapshot>,
        reading: CameraReading?,
        confirmed: Boolean,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault()
    ): List<HealthSnapshot> {
        val r = usable(snapshots, reading, confirmed, nowMs, zone) ?: return snapshots
        val newest = snapshots.maxByOrNull { it.date } ?: return snapshots
        return snapshots.map { if (it === newest) it.copy(restingHrBpm = r.bpm.toDouble()) else it }
    }
}
