package com.watchage.ui.trends.monster

import com.watchage.engine.MetricKeys
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Spec stitched-monster SM-8.1 and v3 motion tests. */
class MonsterTest {

    // ---------------- Mapping, states, data ----------------

    @Test fun everyHabitHasExactlyOnePart() {
        val expected = mapOf(
            BodyPart.BRAIN to MetricKeys.SLEEP_DURATION,
            BodyPart.EYES to MetricKeys.SLEEP_CONSISTENCY,
            BodyPart.HEART to MetricKeys.RESTING_HR,
            BodyPart.LUNGS to MetricKeys.VO2MAX,
            BodyPart.NECK_BOLTS to MetricKeys.HR_ZONES_HIGH,
            BodyPart.VEINS to MetricKeys.HR_ZONES_LOW,
            BodyPart.ARMS to MetricKeys.STRENGTH,
            BodyPart.BELLY to MetricKeys.LEAN_MASS,
            BodyPart.LEGS to MetricKeys.STEPS
        )
        assertEquals(9, BodyPart.entries.size)
        expected.forEach { (part, key) -> assertEquals(key, part.metricKey); assertEquals(part, BodyPart.forMetric(key)) }
    }

    @Test fun stateThresholds() {
        assertEquals(PartState.ALIVE, MonsterStates.stateFor(-2.0, true))
        assertEquals(PartState.ALIVE, MonsterStates.stateFor(0.0, true))
        assertEquals(PartState.PATCHED, MonsterStates.stateFor(0.01, true))
        assertEquals(PartState.PATCHED, MonsterStates.stateFor(MonsterStates.PATCHED_MAX_YEARS - 0.01, true))
        assertEquals(PartState.FAILING, MonsterStates.stateFor(MonsterStates.PATCHED_MAX_YEARS, true))
    }

    @Test fun notEnoughData() {
        assertEquals(PartState.NO_DATA, MonsterStates.stateFor(null, true))
        assertEquals(PartState.NO_DATA, MonsterStates.stateFor(-1.0, false))
        val r = MonsterModel.readings(null, emptyList(), 22.0)
        assertTrue(r.all { it.state == PartState.NO_DATA && it.valueText == null && it.value == null })
        assertEquals("Lungs, VO2max, not enough data yet", MonsterModel.describe(r.first { it.part == BodyPart.LUNGS }))
    }

    @Test fun talkBackDescription() {
        val r = PartReading(BodyPart.HEART, PartState.ALIVE, -0.8, "62 bpm", "60 bpm", "Resting heart rate", 62.0)
        assertEquals("Heart, resting heart rate 62 bpm, alive, minus 0.8 years", MonsterModel.describe(r))
    }

    // ---------------- Anchors JSON ----------------

    @Test fun anchorsParse() {
        val a = MonsterAnchors.parse(File("src/main/assets/monster_anchors.json").readText())
        assertEquals(831, a.width)
        assertEquals(1296, a.height)
        assertEquals(9, a.partMasks.size)
        assertEquals("mask_brain.png", a.partMasks.getValue("brain").file)
        assertArrayEquals(floatArrayOf(435f, 86f), a.partMasks.getValue("brain").centroid, 0f)
        assertEquals(5, a.layers.size)
        assertEquals("monster_contact_shadow.png", a.layers.first())
        assertArrayEquals(floatArrayOf(450f, 397f), a.heartPivot, 0f)
        assertArrayEquals(floatArrayOf(452f, 340f), a.lungsPivot, 0f)
        assertArrayEquals(floatArrayOf(360f, 222f), a.boltLeftTip, 0f)
        assertEquals(1265f, a.groundY, 0f)
        // Crops hold their boxes and stay on the canvas.
        val hc = a.heartCrop()
        assertTrue(hc[0] <= a.heartBox[0] && hc[2] >= a.heartBox[2] && hc[0] >= 0f && hc[3] <= a.height)
        val sc = a.shadowCrop()
        assertTrue(sc[1] < a.groundY && sc[3] == a.height.toFloat())
    }

    // ---------------- Motion ----------------

    @Test fun heartRhythmFollowsBpmAndClamps() {
        assertEquals(60.0, MonsterMotion.bpm(null), 0.0)
        assertEquals(40.0, MonsterMotion.bpm(25.0), 0.0)
        assertEquals(120.0, MonsterMotion.bpm(180.0), 0.0)
        assertEquals(62.0, MonsterMotion.bpm(62.0), 0.0)
        assertEquals(1000L, MonsterMotion.beatPeriodMs(60.0))
        assertEquals(500L, MonsterMotion.beatPeriodMs(120.0))
        // Lub-dub: a big pulse, a smaller second pulse, then rest.
        val lub = MonsterMotion.lubDub(0.06f)
        val dub = MonsterMotion.lubDub(0.22f)
        val rest = MonsterMotion.lubDub(0.7f)
        assertTrue(lub > dub && dub > 0.3f && rest < 0.01f)
        // Scale 1.00 to 1.08 when alive.
        assertEquals(1.08f, MonsterMotion.heartScale(1f, PartState.ALIVE), 1e-6f)
        assertTrue(MonsterMotion.heartScale(1f, PartState.FAILING) < MonsterMotion.heartScale(1f, PartState.ALIVE))
        // Beats repeat every period at that bpm.
        val p = MonsterMotion.beatPeriodMs(75.0)
        assertEquals(MonsterMotion.heartPulse(60L, 75.0, PartState.ALIVE, false), MonsterMotion.heartPulse(60L + 7 * p, 75.0, PartState.ALIVE, false), 1e-6f)
        // Failing stutters: some beats are missing.
        val beats = (0 until 40).map { MonsterMotion.heartPulse(it * 1000L + 60L, 60.0, PartState.FAILING, false) }
        assertTrue(beats.any { it == 0f } && beats.any { it > 0.5f })
    }

    @Test fun breathingRatesPerState() {
        assertEquals(14.0, MonsterMotion.breathsPerMinute(PartState.ALIVE), 0.0)
        assertEquals(10.0, MonsterMotion.breathsPerMinute(PartState.PATCHED), 0.0)
        assertEquals(8.0, MonsterMotion.breathsPerMinute(PartState.FAILING), 0.0)
        assertEquals(0.06f, MonsterMotion.breathAmplitude(PartState.ALIVE), 0f)
        assertEquals(0.03f, MonsterMotion.breathAmplitude(PartState.PATCHED), 0f)
        assertEquals(0.015f, MonsterMotion.breathAmplitude(PartState.FAILING), 0f)
        // Only ever grows from 1.00; full breath at half a period.
        var t = 0L
        while (t < 20_000L) { assertTrue(MonsterMotion.lungsScale(MonsterMotion.inhale(t, PartState.ALIVE, false), PartState.ALIVE) >= 1f); t += 37L }
        val half = (60_000.0 / 14.0 / 2.0).toLong()
        assertEquals(1.06f, MonsterMotion.lungsScale(MonsterMotion.inhale(half, PartState.ALIVE, false), PartState.ALIVE), 1e-3f)
    }

    @Test fun blinkScheduling() {
        val s = MonsterMotion.blinkStarts
        var doubles = 0
        for (i in 1 until s.size) {
            val gap = s[i] - s[i - 1]
            if (gap < 1000L) doubles++ else assertTrue("gap $gap", gap in 3000L..7000L)
        }
        assertTrue("some double blinks", doubles > 0)
        // About 150 ms closed-to-open when fine; failing stays closed longer.
        val normal = MonsterMotion.blinkTiming(PartState.ALIVE).sum()
        val heavy = MonsterMotion.blinkTiming(PartState.FAILING).sum()
        assertEquals(150L, normal)
        assertTrue(heavy > normal * 3)
        // Fully closed in the middle of a blink, open between blinks.
        assertEquals(1f, MonsterMotion.eyelids(s[0] + 75L, PartState.ALIVE, false), 1e-3f)
        assertEquals(0f, MonsterMotion.eyelids(s[0] - 500L, PartState.ALIVE, false), 0f)
    }

    @Test fun lightningIsSeededAndEndsOnTheBoltTips() {
        val a = FloatArray(MonsterMotion.LIGHTNING_POINTS * 2)
        val b = FloatArray(MonsterMotion.LIGHTNING_POINTS * 2)
        MonsterMotion.lightning(42L, 360f, 222f, 506f, 222f, 20f, a)
        MonsterMotion.lightning(42L, 360f, 222f, 506f, 222f, 20f, b)
        assertArrayEquals(a, b, 0f)
        assertEquals(360f, a[0], 0f); assertEquals(222f, a[1], 0f)
        assertEquals(506f, a[a.size - 2], 0f); assertEquals(222f, a[a.size - 1], 0f)
        assertTrue("jagged", (0 until MonsterMotion.LIGHTNING_POINTS).any { a[it * 2 + 1] != 222f })
        MonsterMotion.lightning(43L, 360f, 222f, 506f, 222f, 20f, b)
        assertFalse(a.contentEquals(b))
        // Slots last 80-120 ms; alive arcs are frequent, patched rare, failing none.
        val st = MonsterMotion.slotStarts
        for (i in 1 until st.size) assertTrue(st[i] - st[i - 1] in 80L..120L)
        val alive = (0L until 400L).count { MonsterMotion.arcStrength(it, PartState.ALIVE, false) > 0f }
        val patched = (0L until 400L).count { MonsterMotion.arcStrength(it, PartState.PATCHED, false) > 0f }
        assertTrue(alive > 250 && patched in 20..120)
        assertTrue((0L until 400L).none { MonsterMotion.arcStrength(it, PartState.FAILING, false) > 0f })
    }

    @Test fun reducedMotionStillFrame() {
        val t = 12_345L
        assertEquals(0f, MonsterMotion.heartPulse(t, 70.0, PartState.ALIVE, still = true), 0f)
        assertEquals(1f, MonsterMotion.heartScale(0f, PartState.ALIVE), 0f)
        assertEquals(0f, MonsterMotion.inhale(t, PartState.ALIVE, still = true), 0f)
        assertEquals(0f, MonsterMotion.eyelids(MonsterMotion.blinkStarts[0] + 75L, PartState.ALIVE, still = true), 0f)
        assertEquals(0f, MonsterMotion.headDriftDp(t, still = true), 0f)
        assertEquals(0f, MonsterMotion.arcStrength(5L, PartState.ALIVE, still = true), 0f)
        assertFalse(MonsterMotion.dyingSpark(5L, PartState.FAILING, still = true))
    }

    private fun transform(t: Long, still: Boolean, inhale: Float = 1f): FloatArray {
        val m = FloatArray(16)
        MonsterMotion.idleTransform(m, groundY = 1100f, figureHeight = 1000f, headDx = MonsterMotion.headDriftDp(t, still) * 3f, inhale = inhale, still = still)
        return m
    }
    private fun apply(m: FloatArray, x: Float, y: Float) = floatArrayOf(m[0] * x + m[4] * y + m[12], m[1] * x + m[5] * y + m[13])

    /** v4: the feet stay planted whatever the breath or the weight shift. */
    @Test fun feetAnchorStaysFixedUnderTheIdleTransform() {
        for (t in 0L until 120_000L step 250L) {
            val m = transform(t, still = false, inhale = (t % 4000L) / 4000f)
            for (x in listOf(100f, 415f, 700f)) {
                val p = apply(m, x, 1100f)
                assertEquals(x, p[0], 1e-3f)
                assertEquals(1100f, p[1], 1e-3f)
            }
        }
    }

    /** v4: the head never drifts more than 2.5 dp, and the idle never rotates. */
    @Test fun headDriftNeverExceedsTwoAndAHalfDp() {
        var max = 0f
        for (t in 0L until 600_000L step 50L) max = maxOf(max, kotlin.math.abs(MonsterMotion.headDriftDp(t, false)))
        assertTrue("max $max", max <= 2.5f)
        assertTrue("it should move: $max", max > 1f)
        val m = transform(5_000L, false)
        assertEquals(0f, m[1], 0f); assertEquals(0f, m[0] - 1f, 0f)   // no rotation terms
    }

    @Test fun settleEasesInAndBackWithoutJumps() {
        val s0 = MonsterMotion.settleStarts[0]
        assertEquals(0f, MonsterMotion.settle(s0 - 1L), 0f)
        assertEquals(1f, MonsterMotion.settle(s0 + 1200L), 1e-3f)
        assertEquals(0f, MonsterMotion.settle(s0 + 3600L), 1e-3f)
        var prev = 0f
        for (t in s0 - 100L until s0 + 3800L) { val v = MonsterMotion.settle(t); assertTrue(kotlin.math.abs(v - prev) < 0.01f); prev = v }
        val gaps = MonsterMotion.settleStarts.toList().zipWithNext { a, b -> b - a }
        assertTrue(gaps.all { it in 10_000L..16_000L })
        assertTrue(MonsterMotion.settle(MonsterMotion.settleStarts[1] + 1200L) < 0f)   // other side
    }

    @Test fun riseIsAtMostSixThousandthsAndInSyncWithTheBreath() {
        assertEquals(1f, MonsterMotion.riseScaleY(0f), 0f)
        assertEquals(1.012f, MonsterMotion.riseScaleY(1f), 1e-6f)
        // The reaching arm stays under 3.2 degrees, and is exactly still when motion is off.
        for (t in 0L until 40_000L step 50L) {
            assertEquals(0f, MonsterMotion.armAngle(t, 1f, true), 0f)
            assertTrue(kotlin.math.abs(MonsterMotion.armAngle(t, MonsterMotion.inhale(t, PartState.ALIVE, false), false)) <= 3.2f)
        }
    }

    @Test fun reducedMotionIsTheIdentityTransform() {
        val m = transform(12_345L, still = true)
        val id = FloatArray(16).also { it[0] = 1f; it[5] = 1f; it[10] = 1f; it[15] = 1f }
        assertTrue(m.contentEquals(id))
        assertEquals(1f, MonsterMotion.shadowScaleX(MonsterMotion.headDriftDp(1L, true)), 0f)
    }

    @Test fun shadowWidthFollowsTheShiftByAtMostTwoPercent() {
        assertEquals(1.02f, MonsterMotion.shadowScaleX(MonsterMotion.HEAD_MAX_DP), 1e-6f)
        assertEquals(0.98f, MonsterMotion.shadowScaleX(-MonsterMotion.HEAD_MAX_DP), 1e-6f)
    }
    /** SM-7.4: no network code in this feature. */
    @Test fun noNetworkCode() {
        val files = File("src/main/java/com/watchage/ui/trends/monster").listFiles { f -> f.extension == "kt" }.orEmpty()
        assertTrue(files.size >= 4)
        val banned = listOf("okhttp", "retrofit", "java.net", "HttpURLConnection", "GhostDoctor", "Socket")
        files.forEach { f -> banned.forEach { word -> assertFalse("${f.name} mentions $word", f.readText().contains(word)) } }
    }
}
