package com.watchage.core.night

import kotlin.math.roundToInt

/**
 * The heart drives the Requiem (spec requiem-screen-cls RQ-2). Pure maths, no Android: the series the piece walks,
 * its stats, the lub-dub beat grid and the Lyria prompt updates.
 */
object HeartMusic {
    /** The piece walks the whole night in this many seconds (about 1.5 min, RP-4.4). */
    const val PIECE_SECONDS = 90
    /** One prompt update per window (at most every 8 s asked; 9 s gives 10 even windows). */
    const val WINDOW_SECONDS = 9
    const val WINDOWS = PIECE_SECONDS / WINDOW_SECONDS          // 10
    const val LEAD_SECONDS = 2.5
    const val BUCKET_MS = 10_000L
    const val TENSION_TEXT = "tense, urgent, driving pulse"
    const val DARK_TEXT = "dark, low, heavy"
    const val HEARTBEAT_TEXT = "heartbeat, soft lub-dub kick drum pulse on every beat"
    /** Pulse peak (-6 dBFS), music gain, and the duck when the haunt layer plays (about -1.5 dB). */
    const val PULSE_PEAK = 0.5
    const val MUSIC_GAIN = 0.8
    const val HAUNT_DUCK = 0.84

    /** One value per [bucketMs] (mean of the bucket); empty buckets carry the last value forward. */
    fun downsample(points: List<HrPoint>, bucketMs: Long = BUCKET_MS): List<HrPoint> {
        val p = points.filter { it.bpm > 0 && !it.bpm.isNaN() }.sortedBy { it.timeMs }
        if (p.isEmpty()) return emptyList()
        val start = p.first().timeMs
        val n = ((p.last().timeMs - start) / bucketMs + 1).toInt()
        val sum = DoubleArray(n); val cnt = IntArray(n)
        for (x in p) { val i = ((x.timeMs - start) / bucketMs).toInt(); sum[i] += x.bpm; cnt[i]++ }
        val out = ArrayList<HrPoint>(n)
        var last = p.first().bpm
        for (i in 0 until n) {
            if (cnt[i] > 0) last = sum[i] / cnt[i]
            out += HrPoint(start + i * bucketMs, last)
        }
        return out
    }

    data class Stats(val resting: Double, val peak: Double, val mean: Double, val zone45Share: Double, val hrv: Double?) {
        val bpm: Int get() = clampBpm(resting)
    }

    fun tanakaMax(age: Double): Double = 208.0 - 0.7 * age

    /** Zone 4-5: at or above 80% of heart-rate reserve. */
    fun zone45Threshold(resting: Double, age: Double): Double = resting + 0.8 * (tanakaMax(age) - resting)

    fun stats(series: List<HrPoint>, age: Double, hrv: Double? = null): Stats {
        if (series.isEmpty()) return Stats(60.0, 60.0, 60.0, 0.0, hrv)
        val v = series.map { it.bpm }.sorted()
        val rest = v[(v.size * 0.1).toInt().coerceIn(0, v.size - 1)]
        val th = zone45Threshold(rest, age)
        return Stats(rest, v.last(), v.average(), v.count { it >= th } / v.size.toDouble(), hrv)
    }

    fun clampBpm(resting: Double): Int =
        (if (resting.isNaN()) RequiemV2.BPM_MIN.toDouble() else resting).roundToInt().coerceIn(RequiemV2.BPM_MIN, RequiemV2.BPM_MAX)

    /** The heart rate the piece plays at piece second [t]: the series read at t / piece of its length. */
    fun hrAt(series: List<HrPoint>, t: Double, piece: Double = PIECE_SECONDS.toDouble()): Double {
        if (series.isEmpty()) return 60.0
        if (series.size == 1) return series[0].bpm
        val f = (t / piece).coerceIn(0.0, 1.0) * (series.size - 1)
        val i = f.toInt().coerceAtMost(series.size - 2)
        val k = f - i
        return series[i].bpm + (series[i + 1].bpm - series[i].bpm) * k
    }

    /** Lub-dub times in piece seconds: t0 = 0, next = t + 60 / hr(t). */
    fun beats(series: List<HrPoint>, piece: Double = PIECE_SECONDS.toDouble()): DoubleArray {
        if (series.isEmpty()) return DoubleArray(0)
        val out = ArrayList<Double>()
        var t = 0.0
        while (t < piece) {
            out += t
            t += 60.0 / hrAt(series, t, piece).coerceIn(30.0, 220.0)
        }
        return out.toDoubleArray()
    }

    /**
     * The prompt and config updates, one per window, each sent 2.5 s before it plays. With [night] (RP-1.2) each window
     * also carries the sleep stage layer and a spike accent for the part of the night it plays.
     */
    fun updates(series: List<HrPoint>, stats: Stats, genre: Genre, haunt: Boolean, age: Double, night: NightAnalysis? = null): List<ScoreUpdate> {
        if (series.isEmpty()) return emptyList()
        val th = zone45Threshold(stats.resting, age)
        val out = ArrayList<ScoreUpdate>(WINDOWS)
        var smooth = 0.0
        var prevStage = emptyMap<SleepStageKind, Double>()
        for (w in 0 until WINDOWS) {
            val a = w * WINDOW_SECONDS.toDouble(); val b = a + WINDOW_SECONDS
            // Sample the window at 1 s steps of piece time.
            val hrs = (0 until WINDOW_SECONDS).map { hrAt(series, a + it + 0.5) }
            val mean = hrs.average()
            val level = levelFor(mean, stats.resting)
            smooth = if (w == 0) level else 0.6 * smooth + 0.4 * level
            val d = round2(smooth.coerceIn(RequiemV2.LEVEL_MIN, RequiemV2.LEVEL_MAX))
            val prompts = ArrayList<WeightedText>()
            prompts += WeightedText(genre.prompt, 1.0)
            if (haunt) prompts += WeightedText(RequiemV2.HAUNT_TEXT, RequiemV2.HAUNT_WEIGHT)
            prompts += WeightedText("${feel(mean, stats.resting)} $HEARTBEAT_TEXT", round2(0.35 + 0.25 * (d - RequiemV2.LEVEL_MIN) / (RequiemV2.LEVEL_MAX - RequiemV2.LEVEL_MIN)))
            val share = hrs.count { it >= th } / hrs.size.toDouble()
            if (share > 0) prompts += WeightedText(TENSION_TEXT, round2(0.2 + 0.4 * share))
            val hrv = stats.hrv
            if (hrv != null && hrv < 20.0) prompts += WeightedText(DARK_TEXT, round2(0.2 + 0.4 * ((20.0 - hrv) / 20.0).coerceIn(0.0, 1.0)))
            if (night != null) {
                val n = night.night
                val span = (n.endMs - n.startMs).coerceAtLeast(1L)
                val ms0 = n.startMs + (span * a / PIECE_SECONDS).toLong()
                val ms1 = n.startMs + (span * b / PIECE_SECONDS).toLong()
                val mid = (ms0 + ms1) / 2
                val stage = n.stages.firstOrNull { mid >= it.startMs && mid < it.endMs }?.kind ?: NightScoreMapper.inferStage(mean, night.baselineBpm)
                val weights = SleepStageKind.entries.associateWith { k ->
                    val now = if (k == stage) RequiemV2.STAGE_WEIGHT_MAX else 0.0
                    if (w == 0) now else 0.5 * (prevStage[k] ?: 0.0) + 0.5 * now
                }
                prevStage = weights
                weights.forEach { (k, v) -> if (v >= 0.05) prompts += WeightedText(RequiemV2.STAGE_TEXT.getValue(k), round2(v.coerceAtMost(RequiemV2.STAGE_WEIGHT_MAX))) }
                val hit = night.spikes.filter { it.startMs < ms1 && it.endMs >= ms0 }.maxByOrNull { it.severity }
                if (hit != null) prompts += WeightedText(RequiemV2.SPIKE_TEXT, round2(0.2 + 0.4 * hit.severity.coerceIn(0.0, 1.0)))
            }
            out += ScoreUpdate(w, a, (a - LEAD_SECONDS).coerceAtLeast(0.0), prompts, stats.bpm, d, d)
            if (b >= PIECE_SECONDS) break
        }
        return out
    }

    /** The update window playing at piece second [sec] (RP-7.4). */
    fun windowAt(sec: Double): Int = (sec / WINDOW_SECONDS).toInt().coerceIn(0, WINDOWS - 1)

    /** The last beat at or before piece second [sec], or -1 before the first. Binary search. */
    fun beatAt(beats: DoubleArray, sec: Double): Int {
        if (beats.isEmpty() || sec < beats[0]) return -1
        var lo = 0; var hi = beats.size - 1
        while (lo < hi) { val m = (lo + hi + 1) ushr 1; if (beats[m] <= sec) lo = m else hi = m - 1 }
        return lo
    }

    /** 0.2 at resting, rising with the window's mean heart rate, 0.8 at 1.6x resting. */
    fun levelFor(mean: Double, resting: Double): Double =
        (RequiemV2.LEVEL_MIN + (RequiemV2.LEVEL_MAX - RequiemV2.LEVEL_MIN) * ((mean / resting.coerceAtLeast(1.0) - 1.0) / 0.6)).coerceIn(RequiemV2.LEVEL_MIN, RequiemV2.LEVEL_MAX)

    private fun feel(mean: Double, resting: Double): String = when {
        mean >= resting * 1.6 -> "racing"
        mean >= resting * 1.25 -> "quickening"
        mean <= resting * 1.05 -> "slow, deep"
        else -> "steady"
    }

    private fun round2(v: Double) = (v * 100).roundToInt() / 100.0
}
