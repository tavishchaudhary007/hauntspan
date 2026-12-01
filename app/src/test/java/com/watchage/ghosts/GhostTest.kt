package com.watchage.ghosts

import com.watchage.core.night.NightAnalysis
import com.watchage.core.night.NightRecord
import com.watchage.core.night.Spike
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** Spec bedroom-ghosts BG-7: ghost count, order, scaling, cap, zero state, fallback logic. */
class GhostTest {
    private val utc = ZoneId.of("UTC")
    private val minute = 60_000L
    private val day = 86_400_000L
    private val end0 = 1_796_020_200_000L     // Mon 30 Nov 2026 06:30 UTC

    private fun night(daysAgo: Int, vararg spikes: Spike): NightAnalysis {
        val end = end0 - daysAgo * day
        return NightAnalysis(NightRecord(end - 450 * minute, end, emptyList()), 58.0, spikes.toList())
    }

    private fun spike(at: Long, severity: Double, peak: Double = 100.0, len: Int = 6) = Spike(at, at + len * minute, peak, severity)

    @Test fun oneGhostPerSpikeNightUsingItsBiggestSpike() {
        val n = night(1, spike(end0 - day - 300 * minute, 0.3, 90.0), spike(end0 - day - 200 * minute, 0.8, 112.0))
        val s = GhostModel.scene(listOf(n)) as GhostScene.Haunted
        assertEquals(1, s.ghosts.size)
        assertEquals(112, s.ghosts[0].peakBpm)
        assertEquals(58, s.ghosts[0].baselineBpm)
        assertEquals(6 * minute, s.ghosts[0].durationMs)
    }

    @Test fun mostSevereFirstAndNumbered() {
        val nights = listOf(0.2, 0.9, 0.5).mapIndexed { i, sev -> night(i, spike(end0 - i * day - 100 * minute, sev)) }
        val g = (GhostModel.scene(nights) as GhostScene.Haunted).ghosts
        assertEquals(listOf(0.9, 0.5, 0.2), g.map { it.severity })
        assertEquals(listOf(1, 2, 3), g.map { it.number })
        assertEquals(listOf(0L, 300L, 600L), g.map { it.riseDelayMs })
    }

    @Test fun capsAtSevenKeepingTheMostSevere() {
        val nights = (0 until 12).map { i -> night(i, spike(end0 - i * day - 100 * minute, 0.1 + 0.07 * i)) }
        val s = GhostModel.scene(nights) as GhostScene.Haunted
        assertEquals(7, s.ghosts.size)
        assertEquals(12, s.total)
        assertEquals(nights.map { it.spikes[0].severity }.sortedDescending().take(7), s.ghosts.map { it.severity })
    }

    @Test fun sizeAndTintGrowWithSeverity() {
        val mild = (GhostModel.scene(listOf(night(0, spike(end0, 0.1)))) as GhostScene.Haunted).ghosts[0]
        val bad = (GhostModel.scene(listOf(night(0, spike(end0, 1.0)))) as GhostScene.Haunted).ghosts[0]
        assertEquals(GhostConstants.SIZE_MIN_M + 0.1f * (GhostConstants.SIZE_MAX_M - GhostConstants.SIZE_MIN_M), mild.sizeM, 1e-4f)
        assertEquals(GhostConstants.SIZE_MAX_M, bad.sizeM, 1e-4f)
        assertEquals(0f, mild.redness, 0f)
        assertEquals(1f, bad.redness, 0f)
        assertTrue(mild.alpha < bad.alpha)
        assertEquals(GhostConstants.OPACITY, bad.alpha, 1e-4f)
    }

    @Test fun ghostsSpreadAlongAOneMetreLine() {
        val nights = (0 until 5).map { i -> night(i, spike(end0 - i * day, 0.5 + 0.05 * i)) }
        val xs = (GhostModel.scene(nights) as GhostScene.Haunted).ghosts.map { it.offsetM }
        assertEquals(-0.5f, xs.first(), 1e-6f); assertEquals(0.5f, xs.last(), 1e-6f)
        assertEquals(0f, (GhostModel.scene(listOf(night(0, spike(end0, 0.5)))) as GhostScene.Haunted).ghosts[0].offsetM, 0f)
    }

    @Test fun zeroSpikeNightsGiveTheFriendlyGhost() {
        assertEquals(GhostScene.Friendly, GhostModel.scene(emptyList()))
        assertEquals(GhostScene.Friendly, GhostModel.scene(listOf(night(0))))
        assertEquals("Nothing haunted your bed for 14 nights. Rest easy.", GhostText.FRIENDLY)
    }

    @Test fun fallbackSelection() {
        assertEquals(GhostMode.AR, GhostModeChooser.choose(ArAvailability.SUPPORTED_INSTALLED, true).mode)
        val noAr = GhostModeChooser.choose(ArAvailability.UNSUPPORTED, true)
        assertEquals(GhostMode.FLAT, noAr.mode); assertEquals(FlatReason.NO_AR, noAr.reason)
        assertEquals(FlatReason.AR_NOT_INSTALLED, GhostModeChooser.choose(ArAvailability.SUPPORTED_NOT_INSTALLED, true).reason)
        assertEquals(FlatReason.CAMERA_DENIED, GhostModeChooser.choose(ArAvailability.SUPPORTED_INSTALLED, false).reason)
        assertEquals(FlatReason.NO_AR, GhostModeChooser.choose(ArAvailability.UNKNOWN, false).reason)
        assertNull(GhostModeChooser.choose(ArAvailability.SUPPORTED_INSTALLED, true).reason)
        assertEquals("This phone can't do AR, so the ghosts came to you instead.", FlatReason.NO_AR.message)
    }

    @Test fun reducedMotionShowsGhostsInPlace() {
        val g = (GhostModel.scene(listOf(night(0, spike(end0, 0.5)))) as GhostScene.Haunted).ghosts[0]
        assertEquals(0f, GhostMotion.rise(0, g, false), 0f)
        assertEquals(1f, GhostMotion.rise(GhostConstants.RISE_MS, g, false), 0f)
        assertEquals(1f, GhostMotion.rise(0, g, true), 0f)
        assertEquals(0f, GhostMotion.bob(5000, g, true), 0f)
        assertEquals(0f, GhostMotion.drift(5000, g, true), 0f)
        assertTrue((0..4000).all { Math.abs(GhostMotion.bob(1500L + it, g, false)) <= GhostConstants.BOB_M + 1e-6f })
        assertTrue(g.bobPeriodS in 3f..4f)
    }

    @Test fun words() {
        val s = spike(1_796_020_200_000L - 3 * day, 0.6, 112.0)        // the night that ended Fri 27 Nov
        val night = night(3, s.copy(startMs = 3 * 3_600_000L + 12 * minute + (end0 - end0 % day) - 3 * day))
        val g = (GhostModel.scene(listOf(night)) as GhostScene.Haunted).ghosts[0]
        assertEquals("Friday's ghost: your heart hit 112 at 3:12 am. Late coffee, perhaps?", GhostText.line(g, utc))
        assertEquals("Ghost 1 of 3: 27 November, peak 112 bpm at 3:12 am", GhostText.describe(g, 3, utc))
        assertEquals("Peak 112 bpm vs baseline 58 bpm", GhostText.peakVsBaseline(g))
    }
}
