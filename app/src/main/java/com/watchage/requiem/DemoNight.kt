package com.watchage.requiem

import com.watchage.core.night.HrPoint
import com.watchage.core.night.NightAnalysis
import com.watchage.core.night.NightRecord
import com.watchage.core.night.NightResult
import com.watchage.core.night.NightSpikeDetector
import com.watchage.core.night.SleepStageKind
import com.watchage.core.night.StageSpan
import kotlin.math.PI
import kotlin.math.sin

/**
 * Made-up nights for demo mode and the previews (spec heartbeat-requiem HR-1.5). The numbers are
 * fixed, so a demo always sounds the same.
 */
object DemoNight {
    private const val MIN = 60_000L

    /** A night that ended on 30 Nov 2026 06:30 UTC, 7 h 30 min, one sample a minute. */
    private fun build(spikes: List<Pair<Int, Int>>, level: Double = 82.0, daysAgo: Int = 0): NightAnalysis {
        val minutes = 450
        val end = 1_796_020_200_000L - daysAgo * 86_400_000L
        val start = end - minutes * MIN
        val pts = (0..minutes).map { m ->
            val calm = 56.0 + 4.0 * sin(2 * PI * m / 95.0) + 1.5 * sin(2 * PI * m / 17.0)
            val up = spikes.firstOrNull { m >= it.first && m <= it.first + it.second }
            HrPoint(start + m * MIN, if (up != null) level + 4.0 * sin(m * 1.3) else calm)
        }
        val stages = listOf(
            StageSpan(start, start + 20 * MIN, SleepStageKind.AWAKE),
            StageSpan(start + 20 * MIN, start + 110 * MIN, SleepStageKind.LIGHT),
            StageSpan(start + 110 * MIN, start + 190 * MIN, SleepStageKind.DEEP),
            StageSpan(start + 190 * MIN, start + 230 * MIN, SleepStageKind.REM),
            StageSpan(start + 230 * MIN, start + 300 * MIN, SleepStageKind.LIGHT),
            StageSpan(start + 300 * MIN, start + 340 * MIN, SleepStageKind.DEEP),
            StageSpan(start + 340 * MIN, start + 400 * MIN, SleepStageKind.REM),
            StageSpan(start + 400 * MIN, end, SleepStageKind.LIGHT)
        )
        val r = NightSpikeDetector.analyse(NightRecord(start, end, pts, stages))
        return (r as NightResult.Ok).analysis
    }

    val calm: NightAnalysis by lazy { build(emptyList()) }
    val spiky: NightAnalysis by lazy { build(listOf(200 to 6, 305 to 9)) }

    /** Three spike nights of different strength, for the Bedroom Ghosts demo (spec bedroom-ghosts). */
    val ghostNights: List<NightAnalysis> by lazy {
        listOf(
            build(listOf(200 to 6, 305 to 9)),
            build(listOf(150 to 5), level = 98.0, daysAgo = 2),
            build(listOf(260 to 12), level = 76.0, daysAgo = 5)
        )
    }
}
