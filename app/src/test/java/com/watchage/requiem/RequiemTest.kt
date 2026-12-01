package com.watchage.requiem

import com.watchage.core.night.HrPoint
import com.watchage.core.night.NightAnalysis
import com.watchage.core.night.NightRecord
import com.watchage.core.night.NightResult
import com.watchage.core.night.NightSpikeDetector
import com.watchage.core.night.SleepStageKind
import com.watchage.core.night.Spike
import com.watchage.core.night.StageSpan
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.ZoneId
import kotlin.math.abs
import kotlin.random.Random

/** Spec heartbeat-requiem HR-6.2 (synth), plus the words and shapes of the card. */
class RequiemTest {
    private val utc = ZoneId.of("UTC")
    private val minute = 60_000L

    private fun randomNight(rnd: Random): NightAnalysis {
        val minutes = rnd.nextInt(180, 600)
        val start = 1_790_000_000_000L + rnd.nextLong(0, 20L * 86_400_000L)
        val base = rnd.nextDouble(40.0, 110.0)
        val pts = (0..minutes).map { m ->
            val spike = if (m in 80..92) 45.0 else 0.0
            HrPoint(start + m * minute, base + spike + rnd.nextDouble(-4.0, 4.0))
        }
        val kinds = SleepStageKind.entries
        val stages = (0 until minutes step 45).map { m ->
            StageSpan(start + m * minute, start + minOf(minutes, m + 45) * minute, kinds[rnd.nextInt(kinds.size)])
        }
        val r = NightSpikeDetector.analyse(NightRecord(start, start + minutes * minute, pts, stages))
        return (r as NightResult.Ok).analysis
    }

    @Test fun outputIsExactly90SecondsAndNeverClips() {
        val rnd = Random(10)
        repeat(4) {
            val a = randomNight(rnd)
            val loud = a.copy(spikes = a.spikes + Spike(a.night.startMs + a.durationMs / 3, a.night.startMs + a.durationMs / 3 + 5 * minute, 190.0, 1.0))
            val out = RequiemSynth.render(loud)
            assertEquals(90 * 44_100, out.size)
            assertTrue(out.all { it >= -1f && it <= 1f })
            assertTrue("not silent", out.maxOf { abs(it) } > 0.05f)
        }
    }

    @Test fun sameNightRendersTheSameAudio() {
        val a = DemoNight.spiky
        assertArrayEquals(RequiemSynth.render(a), RequiemSynth.render(a), 0f)
    }

    @Test fun oneStabPerSpikeAndNothingElseChanges() {
        val base = DemoNight.calm
        val t0 = base.night.startMs
        val spikes = listOf(0.30, 0.70).map {
            val s = t0 + (base.durationMs * it).toLong()
            Spike(s, s + 5 * minute, 90.0, 0.8)
        }
        val with = base.copy(spikes = spikes)
        assertEquals(2, RequiemSynth.stabTimes(with).size)
        val plain = RequiemSynth.render(base)
        val stabbed = RequiemSynth.render(with)
        val sr = 44_100
        val windows = RequiemSynth.stabTimes(with).map { (it * sr).toInt() - (1.2 * sr).toInt() to (it * sr).toInt() + 2 * sr }
        var outsideMax = 0f
        val insideMax = FloatArray(2)
        for (i in plain.indices) {
            val d = abs(stabbed[i] - plain[i])
            val w = windows.indexOfFirst { i in it.first..it.second }
            if (w < 0) outsideMax = maxOf(outsideMax, d) else insideMax[w] = maxOf(insideMax[w], d)
        }
        assertEquals(0f, outsideMax, 0f)
        assertTrue("stab 1 is heard", insideMax[0] > 0.05f)
        assertTrue("stab 2 is heard", insideMax[1] > 0.05f)
    }

    @Test fun stabsComeAtTheMappedTime() {
        val a = DemoNight.spiky
        val times = RequiemSynth.stabTimes(a)
        assertEquals(2, times.size)
        a.spikes.forEachIndexed { k, s ->
            assertEquals((s.startMs - a.night.startMs).toDouble() / a.durationMs * 90.0, times[k], 1e-9)
        }
    }

    @Test fun wavHasAValidHeaderAndLength() {
        val pcm = RequiemWav.toPcm16(floatArrayOf(0f, 1f, -1f, 0.5f))
        val bytes = ByteArrayOutputStream().also { RequiemWav.write(pcm, it) }.toByteArray()
        assertEquals(44 + 8, bytes.size)
        assertEquals("RIFF", String(bytes, 0, 4)); assertEquals("WAVE", String(bytes, 8, 4)); assertEquals("data", String(bytes, 36, 4))
        assertEquals(32767, pcm[1].toInt()); assertEquals(-32767, pcm[2].toInt())
    }

    @Test fun commentsFollowTheSpikeCount() {
        assertEquals("A lullaby for the dead. Peaceful.", RequiemText.comment(DemoNight.calm, utc))
        assertTrue(RequiemText.comment(DemoNight.spiky, utc).startsWith("Something stirred at "))
        val many = DemoNight.spiky.copy(spikes = List(3) { DemoNight.spiky.spikes[0] })
        assertEquals("The organ screamed all night.", RequiemText.comment(many, utc))
    }

    @Test fun clockAndDescription() {
        assertEquals("3:12 am", RequiemText.clock(3 * 3_600_000L + 12 * minute, utc))
        assertEquals("2:40 pm", RequiemText.clock(14 * 3_600_000L + 40 * minute, utc))
        val a = DemoNight.calm
        val two = a.copy(spikes = listOf(
            Spike(2 * 3_600_000L + 40 * minute, 2 * 3_600_000L + 45 * minute, 90.0, 0.5),
            Spike(4 * 3_600_000L + 5 * minute, 4 * 3_600_000L + 9 * minute, 90.0, 0.5)))
        assertEquals("90 seconds, 2 spikes, at 2:40 am and 4:05 am", RequiemText.describe(two, utc))
        assertEquals("90 seconds, no spikes", RequiemText.describe(a, utc))
        assertEquals("7 h 12 min", RequiemText.duration(432 * minute))
    }

    @Test fun curveBandsAndMarkers() {
        val a = DemoNight.spiky
        val c = RequiemShape.curve(a, 120)
        assertEquals(120, c.size)
        assertTrue(c.all { it in 0f..1f })
        assertTrue("the spike is the high part of the curve", c.max() > c.average() + 0.2)
        assertTrue(RequiemShape.bands(a).none { it.kind == SleepStageKind.LIGHT })
        val m = RequiemShape.markers(a)
        assertEquals(2, m.size); assertTrue(m[0] < m[1])
        val at = m[0] * 90.0
        assertEquals(0f, RequiemShape.flare(at, at - 2.0), 0f)
        assertEquals(1f, RequiemShape.flare(at, at), 1e-6f)
        assertEquals(0f, RequiemShape.flare(at, at + 2.0), 0f)
    }
}
