package com.watchage.ui.components

import com.watchage.Evidence
import com.watchage.core.night.HrPoint
import com.watchage.core.night.NightAnalysis
import com.watchage.core.night.NightRecord
import com.watchage.core.night.Spike
import com.watchage.engine.MetricKeys
import com.watchage.ui.theme.MetricState
import com.watchage.ui.theme.Premium
import com.watchage.ui.trends.requiem.NightBars
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** Spec haunted-cards-charts HC-7. */
class HauntedChartMathTest {
    // rest 60, max 160: reserve 100, so hr = 60 + share * 100.
    @Test fun zonesFollowTheAppsCutoffs() {
        assertEquals(1, HauntedChartMath.zone(70.0, 60.0, 160.0))      // 10%, below 40% counts as zone 1
        assertEquals(1, HauntedChartMath.zone(100.0, 60.0, 160.0))     // 40%
        assertEquals(2, HauntedChartMath.zone(114.0, 60.0, 160.0))     // 54%
        assertEquals(3, HauntedChartMath.zone(127.0, 60.0, 160.0))     // 67%
        assertEquals(4, HauntedChartMath.zone(140.0, 60.0, 160.0))     // 80%: the app's vigorous cutoff
        assertEquals(4, HauntedChartMath.zone(149.0, 60.0, 160.0))
        assertEquals(5, HauntedChartMath.zone(150.0, 60.0, 160.0))     // 90%
        // Tiny reserve is floored at 20 bpm, as in ExerciseReader.
        assertEquals(5, HauntedChartMath.zone(80.0, 60.0, 65.0))
    }

    @Test fun zoneColoursInOrder() {
        assertEquals(HauntedPalette.Zone[0], HauntedPalette.zoneColor(1))
        assertEquals(HauntedPalette.Zone[4], HauntedPalette.zoneColor(5))
        assertEquals(HauntedPalette.Zone[0], HauntedPalette.zoneColor(0))
        assertEquals(HauntedPalette.Zone[4], HauntedPalette.zoneColor(9))
        assertEquals(5, HauntedPalette.Zone.toSet().size)
    }

    @Test fun topThreePeaksHighestFirstTiesEarliest() {
        assertEquals(listOf(3, 1, 4), HauntedChartMath.topPeaks(listOf(50.0, 90.0, null, 99.0, 90.0, 10.0)))
        assertEquals(listOf(0), HauntedChartMath.topPeaks(listOf(5.0, null)))
    }

    @Test fun snapsToNearestPointWithData() {
        val xs = listOf(0f, 10f, 20f, 30f)
        assertEquals(1, HauntedChartMath.nearestIndex(12f, xs))
        assertEquals(3, HauntedChartMath.nearestIndex(99f, xs))
        assertEquals(0, HauntedChartMath.nearestIndex(-5f, xs))
        assertEquals(2, HauntedChartMath.nearestIndex(12f, xs) { it != 1 })
        assertEquals(-1, HauntedChartMath.nearestIndex(5f, xs) { false })
    }

    @Test fun tooltipFlipsAndStaysInside() {
        assertEquals(60f, HauntedChartMath.tooltipLeft(50f, 100f, 300f, 10f), 0f)     // room on the right
        assertEquals(140f, HauntedChartMath.tooltipLeft(250f, 100f, 300f, 10f), 0f)   // flips left
        assertEquals(0f, HauntedChartMath.tooltipLeft(20f, 290f, 300f, 10f), 0f)      // wide tip: clamped inside
        assertEquals(0f, HauntedChartMath.tooltipLeft(5f, 400f, 300f, 10f), 0f)
    }

    @Test fun stateColourFromTheAppThresholds() {
        assertEquals(Premium.Good, MetricState.forYears(Evidence.STATE_GOOD_MAX_YEARS).color)
        assertEquals(Premium.Bad, MetricState.forYears(Evidence.STATE_BAD_MIN_YEARS + 0.01).color)
        assertEquals(Premium.Okay, MetricState.forYears((Evidence.STATE_GOOD_MAX_YEARS + Evidence.STATE_BAD_MIN_YEARS) / 2).color)
    }

    @Test fun textContrastAtLeast4point5() {
        val bgs = listOf(0x111A22, 0x17161A, 0x1B1024)                    // card, warm card, tooltip
        val texts = listOf(0xEDEFF2, 0xB4BEC8, 0x8D99A6)                  // primary, secondary, muted
        for (b in bgs) for (t in texts) assertTrue("%06x on %06x".format(t, b), HauntedChartMath.contrast(t, b) >= 4.5)
        for (c in listOf(0x4FD1C5, 0xE6B450, 0xFF6B4A)) assertTrue(HauntedChartMath.contrast(c, 0x111A22) >= 4.5)
    }

    @Test fun bucketsTouchedBySpan() {
        assertEquals(0..0, HauntedChartMath.bucketsTouched(0, 5, 0, 100, 10))
        assertEquals(2..4, HauntedChartMath.bucketsTouched(25, 45, 0, 100, 10))
        assertEquals(9..9, HauntedChartMath.bucketsTouched(150, 200, 0, 100, 10))
        assertTrue(HauntedChartMath.bucketsTouched(0, 5, 100, 100, 10).isEmpty())
    }

    @Test fun nightBarsMarkSpikesAndZones() {
        val start = 0L; val end = 18 * 60_000L
        val pts = (0 until 18 * 6).map { HrPoint(it * 10_000L, if (it in 60..65) 130.0 else 55.0 + (it % 3)) }
        val a = NightAnalysis(NightRecord(start, end, pts), 55.0, listOf(Spike(600_000L, 660_000L, 130.0, 0.8)))
        val bars = NightBars.build(a, 30.0, 18, ZoneOffset.UTC)
        assertEquals(18, bars.size)
        assertTrue(bars[10].spike && !bars[0].spike)
        assertTrue(bars[10].zone >= 2 && bars[0].zone == 1)
        assertEquals("12:00 am", bars[0].time)
    }

    @Test fun iconMap() {
        assertEquals("SkullHourglass", HauntedGlyphs.nameFor(MetricKeys.SLEEP_DURATION))
        assertEquals("Candle", HauntedGlyphs.nameFor(MetricKeys.SLEEP_CONSISTENCY))
        assertEquals("Moon", HauntedGlyphs.nameFor(MetricKeys.RESTING_HR))
        assertEquals("Bat", HauntedGlyphs.nameFor(MetricKeys.STEPS))
        assertEquals("Bones", HauntedGlyphs.nameFor(MetricKeys.STRENGTH))
    }
}
