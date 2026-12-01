package com.watchage.requiem

import com.watchage.core.night.NightAnalysis
import com.watchage.core.night.SleepStageKind

/** The night as plain 0..1 numbers for drawing (spec heartbeat-requiem HR-3.2). Pure, no Android. */
object RequiemShape {
    /** A stage band across the width, as fractions of the night. */
    class Band(val from: Float, val to: Float, val kind: SleepStageKind)

    /** [points] heart-rate values across the night, each 0 (low) to 1 (high), height-normalised. */
    fun curve(a: NightAnalysis, points: Int): FloatArray {
        val s = a.night.samples
        val out = FloatArray(points)
        if (s.isEmpty() || points < 2) return out
        val lo = (a.baselineBpm - 15.0).coerceAtLeast(30.0)
        val hi = maxOf(s.maxOf { it.bpm }, a.baselineBpm + 25.0)
        val dur = a.durationMs.coerceAtLeast(1L).toDouble()
        var p = 0
        for (k in 0 until points) {
            val ms = a.night.startMs + dur * k / (points - 1)
            while (p + 1 < s.size && s[p + 1].timeMs <= ms) p++
            val v = if (ms <= s[0].timeMs || p >= s.size - 1) s[p].bpm
            else s[p].bpm + (s[p + 1].bpm - s[p].bpm) * (ms - s[p].timeMs) / (s[p + 1].timeMs - s[p].timeMs).toDouble()
            out[k] = ((v - lo) / (hi - lo)).coerceIn(0.0, 1.0).toFloat()
        }
        return out
    }

    fun bands(a: NightAnalysis): List<Band> {
        val start = a.night.startMs; val dur = a.durationMs.coerceAtLeast(1L).toDouble()
        return a.night.stages.filter { it.kind != SleepStageKind.LIGHT }.map {
            Band(((it.startMs - start) / dur).coerceIn(0.0, 1.0).toFloat(), ((it.endMs - start) / dur).coerceIn(0.0, 1.0).toFloat(), it.kind)
        }.filter { it.to > it.from }
    }

    /** Where each spike sits across the night, 0..1. */
    fun markers(a: NightAnalysis): FloatArray =
        FloatArray(a.spikes.size) { (RequiemSynth.mapSeconds(a, a.spikes[it].startMs) / RequiemConstants.DURATION_S).toFloat() }

    /** 0..1 flare of a marker at [seconds] into the piece: quick rise at the stab, then a fade over about 1.8 s. */
    fun flare(markerSeconds: Double, seconds: Double): Float {
        val age = seconds - markerSeconds
        return when {
            age < -0.3 || age > 1.8 -> 0f
            age < 0.0 -> (1.0 + age / 0.3).toFloat() * 0.5f
            else -> (1.0 - age / 1.8).toFloat().coerceIn(0f, 1f)
        }
    }
}
