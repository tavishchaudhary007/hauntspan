package com.watchage.core.night

import kotlin.math.abs
import kotlin.math.roundToInt

/** Spec heartbeat-requiem-v2. Pure Kotlin. */
enum class Genre(val id: String, val title: String, val prompt: String) {
    LOFI("lofi", "Lo-fi Tombstones", "lo-fi hip hop, dusty vinyl, mellow Rhodes"),
    JAZZ("jazz", "Midnight S\u00E9ance Jazz", "smoky late-night jazz trio, brushed drums, upright bass"),
    PIANO("piano", "Moonlit Piano", "solo felt piano, gentle, reflective"),
    SYNTH("synth", "Neon Crypt Synthwave", "80s synthwave, analog pads, gated drums"),
    RAAG("raag", "Raag Raatri", "Indian classical, sitar, tanpura drone, soft tabla"),
    HOUSE("house", "Graveyard House", "deep house, warm sub bass, airy pads");

    companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } ?: LOFI }
}

object RequiemV2 {
    const val PIECE_SECONDS = 90
    const val SEGMENT_SECONDS = 3
    const val SEGMENTS = PIECE_SECONDS / SEGMENT_SECONDS          // 30
    const val LEAD_SECONDS = 2.5
    const val BPM_MIN = 60
    const val BPM_MAX = 140
    const val LEVEL_MIN = 0.2
    const val LEVEL_MAX = 0.8
    const val STAGE_WEIGHT_MAX = 0.6
    const val HAUNT_TEXT = "eerie, minor key, distant ambience"
    const val HAUNT_WEIGHT = 0.2
    const val SPIKE_TEXT = "sudden tension, dissonant accent"
    const val CONNECT_TIMEOUT_MS = 10_000L
    const val MODEL = "models/lyria-realtime-exp"
    val STAGE_TEXT = mapOf(
        SleepStageKind.DEEP to "sparse, low, slow",
        SleepStageKind.LIGHT to "soft, steady",
        SleepStageKind.REM to "dreamy, floating, wide reverb",
        SleepStageKind.AWAKE to "restless, tense"
    )
}

data class WeightedText(val text: String, val weight: Double)

/** One update: send it at [sendAtSec] so it takes effect at [playAtSec]. Every update carries the whole config. */
data class ScoreUpdate(
    val segment: Int,
    val playAtSec: Double,
    val sendAtSec: Double,
    val prompts: List<WeightedText>,
    val bpm: Int,
    val density: Double,
    val brightness: Double
)

object NightScoreMapper {
    /** Infers stages from HR against the night's median when no stages exist. Low = deep, mid = light, high = REM or awake. */
    fun inferStage(bpm: Double, median: Double): SleepStageKind = when {
        bpm <= median * 0.94 -> SleepStageKind.DEEP
        bpm <= median * 1.04 -> SleepStageKind.LIGHT
        bpm <= median * 1.15 -> SleepStageKind.REM
        else -> SleepStageKind.AWAKE
    }

    fun bpmFor(restingHr: Double): Int =
        (if (restingHr.isNaN()) RequiemV2.BPM_MIN.toDouble() else restingHr).roundToInt().coerceIn(RequiemV2.BPM_MIN, RequiemV2.BPM_MAX)

    /** The timeline of updates for [analysis]. [restingHr] fixes the BPM for the whole piece. */
    fun map(analysis: NightAnalysis, genre: Genre, haunt: Boolean, restingHr: Double): List<ScoreUpdate> {
        val night = analysis.night
        val pts = night.samples.sortedBy { it.timeMs }
        if (pts.isEmpty()) return emptyList()
        val start = night.startMs
        val span = (night.endMs - night.startMs).coerceAtLeast(1L)
        val median = analysis.baselineBpm
        val bpm = bpmFor(restingHr)
        val out = ArrayList<ScoreUpdate>(RequiemV2.SEGMENTS)
        var smooth = 0.5
        var prevWeights = emptyMap<SleepStageKind, Double>()
        for (i in 0 until RequiemV2.SEGMENTS) {
            val a = start + span * i / RequiemV2.SEGMENTS
            val b = start + span * (i + 1) / RequiemV2.SEGMENTS
            val slice = pts.filter { it.timeMs in a until b }.ifEmpty { listOf(pts.minBy { abs(it.timeMs - (a + b) / 2) }) }
            val hr = slice.map { it.bpm }.average()
            val level = (0.5 + 3.0 * (hr - median) / median).coerceIn(RequiemV2.LEVEL_MIN, RequiemV2.LEVEL_MAX)
            smooth = if (i == 0) level else 0.6 * smooth + 0.4 * level
            val d = smooth.coerceIn(RequiemV2.LEVEL_MIN, RequiemV2.LEVEL_MAX)

            val mid = (a + b) / 2
            val stage = night.stages.firstOrNull { mid >= it.startMs && mid < it.endMs }?.kind ?: inferStage(hr, median)
            val target = mapOf(stage to RequiemV2.STAGE_WEIGHT_MAX)
            val weights = SleepStageKind.entries.associateWith { k ->
                val prev = prevWeights[k] ?: 0.0
                val now = target[k] ?: 0.0
                if (i == 0) now else 0.5 * prev + 0.5 * now
            }
            prevWeights = weights

            val prompts = ArrayList<WeightedText>()
            prompts += WeightedText(genre.prompt, 1.0)
            if (haunt) prompts += WeightedText(RequiemV2.HAUNT_TEXT, RequiemV2.HAUNT_WEIGHT)
            weights.forEach { (k, w) -> if (w >= 0.05) prompts += WeightedText(RequiemV2.STAGE_TEXT.getValue(k), round2(w.coerceAtMost(RequiemV2.STAGE_WEIGHT_MAX))) }
            val hit = analysis.spikes.filter { it.startMs < b && it.endMs >= a }.maxByOrNull { it.severity }
            if (hit != null) prompts += WeightedText(RequiemV2.SPIKE_TEXT, round2(0.2 + 0.4 * hit.severity.coerceIn(0.0, 1.0)))
            // The heartbeat itself, always present: a lub-dub pulse whose feel follows this slice's heart rate.
            val feel = when {
                hr >= median * 1.15 -> "racing"
                hr >= median * 1.04 -> "quickening"
                hr <= median * 0.94 -> "slow, deep"
                else -> "steady"
            }
            prompts += WeightedText("$feel heartbeat, soft lub-dub kick drum pulse on every beat", round2(0.35 + 0.25 * (d - RequiemV2.LEVEL_MIN) / (RequiemV2.LEVEL_MAX - RequiemV2.LEVEL_MIN)))

            val playAt = i * RequiemV2.SEGMENT_SECONDS.toDouble()
            out += ScoreUpdate(i, playAt, (playAt - RequiemV2.LEAD_SECONDS).coerceAtLeast(0.0), prompts, bpm, round2(d), round2((d + 0.5 * (hr - median) / median).coerceIn(RequiemV2.LEVEL_MIN, RequiemV2.LEVEL_MAX)))
        }
        return out
    }

    private fun round2(v: Double) = (v * 100).roundToInt() / 100.0
}

/** The cache key: night + genre + haunt toggle (HRV2-4). */
object RequiemCacheKey {
    fun of(nightEndMs: Long, genre: Genre, haunt: Boolean) = "requiem_${nightEndMs}_${genre.id}_${if (haunt) "h1" else "h0"}"
}

/** One live session at a time; a second start is ignored (HRV2-4). */
class SessionGuard {
    private var active = false
    @Synchronized fun tryStart(): Boolean { if (active) return false; active = true; return true }
    @Synchronized fun stop() { active = false }
    @Synchronized fun isActive() = active
}

/** After 10 s without audio the offline synth takes over. */
class ConnectGate(private val timeoutMs: Long = RequiemV2.CONNECT_TIMEOUT_MS) {
    private var startedAt: Long? = null
    private var gotAudio = false
    fun begin(nowMs: Long) { startedAt = nowMs; gotAudio = false }
    fun audioArrived() { gotAudio = true }
    fun shouldFallBack(nowMs: Long): Boolean = !gotAudio && startedAt?.let { nowMs - it >= timeoutMs } == true
}
