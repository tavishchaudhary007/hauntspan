package com.watchage.ghosts

import com.watchage.core.night.NightAnalysis
import com.watchage.core.night.Spike
import com.watchage.ghosts.GhostConstants as G
import kotlin.math.floor

/** One ghost: a night whose heart rate spiked, with how it should look. Pure, no Android. */
data class Ghost(
    /** 1-based, in the order shown (most severe first). */
    val number: Int,
    val nightEndMs: Long,
    val spikeStartMs: Long,
    val peakBpm: Int,
    val baselineBpm: Int,
    val durationMs: Long,
    val severity: Double,
    /** Height in metres (AR) or a share of the scene (2D). */
    val sizeM: Float,
    /** 0 is faint cyan, 1 is red. */
    val redness: Float,
    val alpha: Float,
    /** Place along the 1 m line, -0.5 to 0.5. */
    val offsetM: Float,
    val riseDelayMs: Long,
    val bobPeriodS: Float
)

/** What the scene shows (BG-1, BG-3.8). */
sealed interface GhostScene {
    /** No spike nights: one tiny friendly ghost that waves. */
    data object Friendly : GhostScene
    data class Haunted(val ghosts: List<Ghost>, val total: Int) : GhostScene
}

object GhostModel {
    /** The night's biggest spike: highest severity, then highest peak. */
    fun biggest(a: NightAnalysis): Spike? = a.spikes.maxWithOrNull(compareBy<Spike>({ it.severity }, { it.peakBpm }))

    /**
     * Builds the scene from the spike nights of the 14-night scan (BG-1.1). The most severe nights
     * come first and at most [GhostConstants.MAX_GHOSTS] are kept.
     */
    fun scene(spikeNights: List<NightAnalysis>): GhostScene {
        val picked = spikeNights.mapNotNull { a -> biggest(a)?.let { a to it } }
        if (picked.isEmpty()) return GhostScene.Friendly
        val top = picked
            .sortedWith(compareByDescending<Pair<NightAnalysis, Spike>> { it.second.severity }
                .thenByDescending { it.second.peakBpm }
                .thenByDescending { it.first.night.endMs })
            .take(G.MAX_GHOSTS)
        val n = top.size
        val ghosts = top.mapIndexed { i, (a, s) ->
            val red = ((s.severity - G.RED_FROM) / (G.RED_FULL - G.RED_FROM)).coerceIn(0.0, 1.0).toFloat()
            Ghost(
                number = i + 1,
                nightEndMs = a.night.endMs,
                spikeStartMs = s.startMs,
                peakBpm = Math.round(s.peakBpm).toInt(),
                baselineBpm = Math.round(a.baselineBpm).toInt(),
                durationMs = s.endMs - s.startMs,
                severity = s.severity,
                sizeM = G.SIZE_MIN_M + (G.SIZE_MAX_M - G.SIZE_MIN_M) * s.severity.toFloat(),
                redness = red,
                alpha = G.OPACITY * (if (red < 0.5f) G.MILD_ALPHA_SCALE + (1f - G.MILD_ALPHA_SCALE) * red * 2f else 1f),
                offsetM = if (n == 1) 0f else (-0.5f + i.toFloat() / (n - 1)) * G.LINE_M,
                riseDelayMs = i * G.STAGGER_MS,
                bobPeriodS = G.BOB_PERIOD_MIN_S + (G.BOB_PERIOD_MAX_S - G.BOB_PERIOD_MIN_S) * ((i * 0.37f) - floor(i * 0.37f))
            )
        }
        return GhostScene.Haunted(ghosts, picked.size)
    }
}

/** Motion of one ghost over time; reduced motion shows it in place (BG-6.3). */
object GhostMotion {
    private fun smooth(x: Float) = x * x * (3f - 2f * x)

    /** 0 (in the bed) to 1 (risen), eased, after the ghost's stagger. */
    fun rise(tMs: Long, g: Ghost, still: Boolean): Float {
        if (still) return 1f
        return smooth(((tMs - g.riseDelayMs).toFloat() / G.RISE_MS).coerceIn(0f, 1f))
    }

    /** Up and down in metres, about 3 cm. Zero once risen only if still. */
    fun bob(tMs: Long, g: Ghost, still: Boolean): Float {
        if (still) return 0f
        val phase = (tMs - g.riseDelayMs - G.RISE_MS) / 1000f / g.bobPeriodS
        return if (phase < 0f) 0f else (G.BOB_M * kotlin.math.sin(2.0 * Math.PI * phase)).toFloat()
    }

    /** Slow sideways drift in metres. */
    fun drift(tMs: Long, g: Ghost, still: Boolean): Float =
        if (still) 0f else (G.DRIFT_M * kotlin.math.sin(2.0 * Math.PI * tMs / 1000.0 / (g.bobPeriodS * 2.3) + g.number)).toFloat()
}
