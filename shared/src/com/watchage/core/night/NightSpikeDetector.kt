package com.watchage.core.night

import kotlin.math.max

/** One heart-rate sample. */
data class HrPoint(val timeMs: Long, val bpm: Double)

enum class SleepStageKind { AWAKE, LIGHT, DEEP, REM }

/** A stretch of one sleep stage. */
data class StageSpan(val startMs: Long, val endMs: Long, val kind: SleepStageKind)

/** One sleep session with the heart-rate samples and stages inside it. */
data class NightRecord(
    val startMs: Long,
    val endMs: Long,
    val samples: List<HrPoint>,
    val stages: List<StageSpan> = emptyList()
)

/** A stretch where the heart rate stayed high. [severity] is 0 to 1. */
data class Spike(val startMs: Long, val endMs: Long, val peakBpm: Double, val severity: Double)

data class NightAnalysis(
    val night: NightRecord,
    val baselineBpm: Double,
    val spikes: List<Spike>
) {
    val durationMs: Long get() = night.endMs - night.startMs
}

sealed interface NightResult {
    /** No sleep session to read. */
    data object NoSleep : NightResult
    /** A session exists but has fewer than [NightConstants.MIN_SAMPLES] samples inside it. */
    data class TooFewSamples(val count: Int) : NightResult
    data class Ok(val analysis: NightAnalysis) : NightResult
}

/**
 * Finds the moments last night's heart rate stayed high (spec heartbeat-requiem HR-1). Pure Kotlin,
 * no Android, so it can be reused (AR ghosts).
 */
object NightSpikeDetector {

    fun median(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val s = values.sorted()
        val m = s.size / 2
        return if (s.size % 2 == 0) (s[m - 1] + s[m]) / 2.0 else s[m]
    }

    /** The bpm a sample must reach to count as part of a spike. */
    fun threshold(baseline: Double): Double =
        baseline + max(NightConstants.SPIKE_MIN_RISE_BPM, NightConstants.SPIKE_MIN_RISE_SHARE * baseline)

    fun analyse(night: NightRecord?): NightResult {
        if (night == null || night.endMs <= night.startMs) return NightResult.NoSleep
        val inside = night.samples
            .filter { it.timeMs in night.startMs..night.endMs && it.bpm > 0.0 }
            .sortedBy { it.timeMs }
        if (inside.size < NightConstants.MIN_SAMPLES) return NightResult.TooFewSamples(inside.size)
        val baseline = median(inside.map { it.bpm })
        val line = threshold(baseline)
        return NightResult.Ok(NightAnalysis(night.copy(samples = inside), baseline, findSpikes(inside, line)))
    }

    private fun findSpikes(sorted: List<HrPoint>, line: Double): List<Spike> {
        val out = ArrayList<Spike>()
        var first = -1
        var last = -1
        var peak = 0.0
        fun close() {
            if (first >= 0) {
                val start = sorted[first].timeMs
                val end = sorted[last].timeMs
                if (end - start >= NightConstants.SPIKE_MIN_DURATION_MS) {
                    val sev = NightConstants.SEVERITY_FLOOR +
                        (1.0 - NightConstants.SEVERITY_FLOOR) * (peak - line) / NightConstants.SEVERITY_FULL_BPM
                    out.add(Spike(start, end, peak, sev.coerceIn(0.0, 1.0)))
                }
            }
            first = -1; last = -1; peak = 0.0
        }
        for (i in sorted.indices) {
            val p = sorted[i]
            if (first >= 0 && p.timeMs - sorted[last].timeMs > NightConstants.MAX_SAMPLE_GAP_MS) close()
            if (p.bpm >= line) {
                if (first < 0) first = i
                last = i
                if (p.bpm > peak) peak = p.bpm
            } else {
                close()
            }
        }
        close()
        return out
    }

    /**
     * The newest [NightConstants.SCAN_NIGHTS] nights that have at least one spike, newest first (HR-1.3).
     * [nights] may be in any order.
     */
    fun scanNights(nights: List<NightRecord>): List<NightAnalysis> =
        nights.sortedByDescending { it.endMs }
            .take(NightConstants.SCAN_NIGHTS)
            .mapNotNull { (analyse(it) as? NightResult.Ok)?.analysis }
            .filter { it.spikes.isNotEmpty() }
}
