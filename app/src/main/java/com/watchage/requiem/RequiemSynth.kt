package com.watchage.requiem

import com.watchage.core.night.NightAnalysis
import com.watchage.core.night.SleepStageKind
import com.watchage.core.night.Spike
import com.watchage.requiem.RequiemConstants as C
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Renders a night as 90 seconds of mono 44.1 kHz audio (spec heartbeat-requiem HR-2). Pure Kotlin,
 * no Android. The same [NightAnalysis] always gives the same buffer: the only randomness (bells and
 * wind) comes from a generator seeded by the night's date.
 */
object RequiemSynth {
    private const val TWO_PI = 2.0 * PI
    private const val SR = C.SAMPLE_RATE.toDouble()

    /** Small xorshift generator, so a seed always gives the same stream. */
    private class Rng(seed: Long) {
        private var s = if (seed == 0L) -0x61c8864680b583ebL else seed
        fun next(): Long { s = s xor (s shl 13); s = s xor (s ushr 7); s = s xor (s shl 17); return s }
        fun unit(): Double = (next() ushr 11).toDouble() / (1L shl 53).toDouble()
        fun signed(): Double = unit() * 2.0 - 1.0
    }

    /** The seed: the night's end date (days since 1970, UTC). */
    fun seedFor(a: NightAnalysis): Long = Math.floorDiv(a.night.endMs, 86_400_000L) * 2_654_435_761L + 12345L

    /** Where each spike's stab starts in the piece, in seconds. */
    fun stabTimes(a: NightAnalysis): List<Double> = a.spikes.map { mapSeconds(a, it.startMs) }

    /** Maps a moment of the night onto the 90 seconds, linearly. */
    fun mapSeconds(a: NightAnalysis, ms: Long): Double {
        val dur = a.durationMs.coerceAtLeast(1L).toDouble()
        return ((ms - a.night.startMs) / dur).coerceIn(0.0, 1.0) * C.DURATION_S
    }

    private fun fade(i: Int): Double {
        val t = i / SR
        val from = C.DURATION_S - C.FADE_S
        return if (t < from) 1.0 else 0.5 * (1.0 + cos(PI * (t - from) / C.FADE_S))
    }

    /** One value per control frame, see [RequiemConstants.CONTROL_HZ]. */
    private class Controls(n: Int) {
        val norm = DoubleArray(n)      // 0..1 brightness from the heart rate
        val bpm = DoubleArray(n)
        val coef = DoubleArray(n)      // low-pass coefficient
        val deep = DoubleArray(n)
        val rem = DoubleArray(n)
        val awake = DoubleArray(n)
    }

    private fun controls(a: NightAnalysis): Controls {
        val n = C.DURATION_S * C.CONTROL_HZ + 2
        val c = Controls(n)
        val base = a.baselineBpm.coerceAtLeast(30.0)
        val s = a.night.samples
        val dur = a.durationMs.coerceAtLeast(1L).toDouble()
        val hrAlpha = 1.0 - exp(-1.0 / (C.CONTROL_HZ * C.HR_SMOOTH_S))
        val stAlpha = 1.0 - exp(-1.0 / (C.CONTROL_HZ * C.STAGE_SMOOTH_S))
        val stages = a.night.stages.sortedBy { it.startMs }
        var p = 0
        var hr = if (s.isEmpty()) base else s[0].bpm
        var deep = 0.0; var rem = 0.0; var awake = 0.0
        for (j in 0 until n) {
            val ms = a.night.startMs + (j.toDouble() / (C.CONTROL_HZ * C.DURATION_S)).coerceAtMost(1.0) * dur
            val target = if (s.isEmpty()) base else {
                while (p + 1 < s.size && s[p + 1].timeMs <= ms) p++
                if (ms <= s[0].timeMs || p >= s.size - 1) s[p].bpm
                else {
                    val f = (ms - s[p].timeMs) / (s[p + 1].timeMs - s[p].timeMs).toDouble()
                    s[p].bpm + (s[p + 1].bpm - s[p].bpm) * f
                }
            }
            hr += hrAlpha * (target - hr)
            var d = 0.0; var r = 0.0; var w = 0.0
            for (st in stages) {
                if (st.startMs > ms) break
                if (ms < st.endMs) when (st.kind) {
                    SleepStageKind.DEEP -> d = 1.0
                    SleepStageKind.REM -> r = 1.0
                    SleepStageKind.AWAKE -> w = 1.0
                    SleepStageKind.LIGHT -> Unit
                }
            }
            deep += stAlpha * (d - deep); rem += stAlpha * (r - rem); awake += stAlpha * (w - awake)
            val norm = (C.BRIGHT_FLOOR + (1.0 - C.BRIGHT_FLOOR) * (hr - base) / (C.HR_FULL_RISE * base)).coerceIn(0.0, 1.0)
            c.norm[j] = norm
            c.bpm[j] = hr.coerceIn(C.BEAT_MIN_BPM, C.BEAT_MAX_BPM)
            c.coef[j] = 1.0 - exp(-TWO_PI * (C.CUTOFF_MIN_HZ + C.CUTOFF_RANGE_HZ * norm.pow(1.5)) / SR)
            c.deep[j] = deep; c.rem[j] = rem; c.awake[j] = awake
        }
        return c
    }

    /** Renders the piece: exactly [RequiemConstants.TOTAL_SAMPLES] samples, each within -1 to 1. */
    fun render(a: NightAnalysis): FloatArray {
        val out = FloatArray(C.TOTAL_SAMPLES)
        val seed = seedFor(a)
        bed(a, controls(a), Rng(seed), out)
        a.spikes.forEachIndexed { k, sp -> stab(a, sp, Rng(seed xor ((k + 1) * 0x9E3779B97F4A7C15uL.toLong())), out) }
        thump(out, (C.FINAL_BEAT_AT_S * SR).toInt(), C.FINAL_BEAT_LEVEL, 1.0)
        thump(out, ((C.FINAL_BEAT_AT_S + 0.32) * SR).toInt(), C.FINAL_BEAT_LEVEL * 0.7, 0.8)
        for (i in out.indices) out[i] = tanh(out[i].toDouble()).toFloat()
        return out
    }

    /** Drone, heartbeat, bells and wind, with the end fade. */
    private fun bed(a: NightAnalysis, c: Controls, rnd: Rng, out: FloatArray) {
        val ctlStep = C.CONTROL_HZ / SR
        var cpos = 0.0
        var p1 = 0.0; var p2 = 0.0; var p3 = 0.0; var p4 = 0.0
        var lp1 = 0.0; var lp2 = 0.0
        val chordGlide = 1.0 - exp(-1.0 / (SR * 0.4))
        var f0 = C.ROOT_HZ
        // heartbeat
        var beatPhase = 0.0
        var lubEnv = 0.0; var lubPh = 0.0; var dubEnv = 0.0; var dubPh = 0.0
        var sinceBeat = Int.MAX_VALUE; var dubDue = Int.MAX_VALUE
        val thumpDecay = exp(-1.0 / (SR * 0.07))
        // bells: 4 voices, each with three inharmonic partials
        val bellF = DoubleArray(4); val bellE = DoubleArray(4)
        val bp1 = DoubleArray(4); val bp2 = DoubleArray(4); val bp3 = DoubleArray(4)
        var bellNext = 0; var bellVoice = 0
        val bellDecay = exp(-6.9 / (SR * C.BELL_DECAY_S))
        val bellRatios = doubleArrayOf(1.0, 1.1892, 1.3348, 1.4983)
        // wind
        var w1 = 0.0; var w2 = 0.0
        var lastChord = -1
        var chordHz = C.ROOT_HZ

        for (i in out.indices) {
            val t = i / SR
            val j = cpos.toInt(); val fr = cpos - j; cpos += ctlStep
            val norm = c.norm[j] + (c.norm[j + 1] - c.norm[j]) * fr
            val coef = c.coef[j] + (c.coef[j + 1] - c.coef[j]) * fr
            val bpm = c.bpm[j] + (c.bpm[j + 1] - c.bpm[j]) * fr
            val deep = c.deep[j] + (c.deep[j + 1] - c.deep[j]) * fr
            val rem = c.rem[j] + (c.rem[j + 1] - c.rem[j]) * fr
            val awake = c.awake[j] + (c.awake[j + 1] - c.awake[j]) * fr

            // Drone: the chord changes slowly; the pitch glides there, and glides down an octave in deep sleep.
            val chord = (t / C.CHORD_S).toInt() % C.CHORD_SEMITONES.size
            if (chord != lastChord) { lastChord = chord; chordHz = C.ROOT_HZ * 2.0.pow(C.CHORD_SEMITONES[chord] / 12.0) }
            f0 += chordGlide * (chordHz * (1.0 - 0.5 * deep) - f0)
            p1 += f0 / SR; p2 += f0 * C.DETUNE / SR; p3 += f0 * 1.4983 / SR; p4 += f0 * 2.3784 / SR
            if (p1 >= 1.0) p1 -= 1.0; if (p2 >= 1.0) p2 -= 1.0; if (p3 >= 1.0) p3 -= 1.0; if (p4 >= 1.0) p4 -= 1.0
            val raw = 0.55 * sin(TWO_PI * p1) + 0.30 * (2.0 * p2 - 1.0) + 0.25 * sin(TWO_PI * p3) + 0.10 * sin(TWO_PI * p4)
            lp1 += coef * (raw - lp1); lp2 += coef * (lp1 - lp2)
            var x = lp2 * (C.DRONE_LEVEL_MIN + C.DRONE_LEVEL_RANGE * norm)

            // Heartbeat: soft low thump, lub then dub
            beatPhase += bpm / 60.0 / SR
            if (beatPhase >= 1.0) {
                beatPhase -= 1.0
                lubEnv = 1.0; sinceBeat = 0
                dubDue = (minOf(C.DUB_DELAY_S, 0.4 * 60.0 / bpm) * SR).toInt()
            }
            if (sinceBeat != Int.MAX_VALUE) {
                sinceBeat++
                if (sinceBeat == dubDue) dubEnv = C.DUB_LEVEL
            }
            var beat = 0.0
            if (lubEnv > 1e-4) { lubPh += (42.0 + 50.0 * lubEnv) / SR; beat += lubEnv * sin(TWO_PI * lubPh); lubEnv *= thumpDecay }
            if (dubEnv > 1e-4) { dubPh += (42.0 + 50.0 * dubEnv / C.DUB_LEVEL) / SR; beat += dubEnv * sin(TWO_PI * dubPh); dubEnv *= thumpDecay }
            x += beat * C.BEAT_LEVEL * (0.7 + 0.3 * norm)

            // REM: glassy bells now and then
            if (i >= bellNext) {
                bellNext = i + (C.BELL_EVERY_S * SR * (0.6 + 0.8 * rnd.unit())).toInt()
                val pick = bellRatios[(rnd.unit() * bellRatios.size).toInt().coerceAtMost(bellRatios.size - 1)]
                if (rem > 0.1) {
                    val v = bellVoice; bellVoice = (bellVoice + 1) % 4
                    bellF[v] = C.BELL_HZ * pick; bellE[v] = C.BELL_LEVEL * rem; bp1[v] = 0.0; bp2[v] = 0.0; bp3[v] = 0.0
                }
            }
            for (v in 0 until 4) if (bellE[v] > 1e-4) {
                bp1[v] += bellF[v] / SR; bp2[v] += bellF[v] * 2.76 / SR; bp3[v] += bellF[v] * 5.4 / SR
                x += bellE[v] * (sin(TWO_PI * bp1[v]) + 0.5 * sin(TWO_PI * bp2[v]) + 0.25 * sin(TWO_PI * bp3[v]))
                bellE[v] *= bellDecay
            }

            // Awake: wind, noise that is filtered and drifts
            val n = rnd.signed()
            if (awake > 0.001) {
                val a1 = 0.06 + 0.04 * sin(TWO_PI * 0.11 * t)
                w1 += a1 * (n - w1); w2 += 0.004 * (w1 - w2)
                x += (w1 - w2) * C.WIND_LEVEL * awake * 3.0
            }

            out[i] = (x * fade(i)).toFloat()
        }
    }

    /** Adds a soft low thump starting at sample [start]. */
    private fun thump(out: FloatArray, start: Int, level: Double, scale: Double) {
        var env = scale; var ph = 0.0
        val decay = exp(-1.0 / (SR * 0.07))
        var i = start
        while (i < out.size && env > 1e-4) {
            ph += (42.0 + 50.0 * env / scale) / SR
            out[i] += (level * env * sin(TWO_PI * ph)).toFloat()
            env *= decay; i++
        }
    }

    /** Adds one spike: a reverse swell, then a sharp minor-second cluster that decays in 1 to 2 s. */
    private fun stab(a: NightAnalysis, sp: Spike, rnd: Rng, out: FloatArray) {
        val onset = (mapSeconds(a, sp.startMs) * SR).toInt().coerceIn(0, out.size - 1)
        val sev = sp.severity.coerceIn(0.0, 1.0)
        val decayS = C.STAB_DECAY_MIN_S + (C.STAB_DECAY_MAX_S - C.STAB_DECAY_MIN_S) * sev
        val level = C.STAB_LEVEL_MIN + C.STAB_LEVEL_RANGE * sev
        val swellN = (C.SWELL_S * SR).toInt()
        val first = maxOf(0, onset - swellN)
        val last = minOf(out.size, onset + (decayS * SR).toInt())
        val ph = DoubleArray(C.STAB_HZ.size)
        var l1 = 0.0; var l2 = 0.0
        val tau = decayS / 6.9
        for (i in first until last) {
            var env: Double; var cutoff: Double; var noise = 0.0
            if (i < onset) {
                val u = 1.0 - (onset - i).toDouble() / swellN
                env = SWELL_GAIN * (0.5 + 0.5 * sev) * u * u
                cutoff = 500.0 + (C.STAB_CUTOFF_START_HZ - 500.0) * u
                noise = rnd.signed() * 0.5
            } else {
                val age = (i - onset) / SR
                env = level * minOf(1.0, age / C.STAB_ATTACK_S) * exp(-age / tau)
                cutoff = C.STAB_CUTOFF_END_HZ + (C.STAB_CUTOFF_START_HZ - C.STAB_CUTOFF_END_HZ) * exp(-age / tau)
            }
            var s = 0.0
            for (k in ph.indices) { ph[k] += C.STAB_HZ[k] / SR; if (ph[k] >= 1.0) ph[k] -= floor(ph[k]); s += 2.0 * ph[k] - 1.0 }
            val coef = 1.0 - exp(-TWO_PI * cutoff / SR)
            l1 += coef * (s * 0.25 + noise - l1); l2 += coef * (l1 - l2)
            out[i] += (l2 * env * fade(i)).toFloat()
        }
    }

    private const val SWELL_GAIN = C.SWELL_LEVEL
}
