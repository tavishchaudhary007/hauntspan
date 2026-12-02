package com.watchage.requiem.v2

import com.watchage.core.night.ExportProgress
import com.watchage.core.night.Genre
import com.watchage.core.night.HeartMusic
import com.watchage.requiem.DemoNight
import com.watchage.ui.trends.requiem.RequiemSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files

/** Spec requiem-player-fixes RP-9. */
class RequiemPlayerTest {
    private lateinit var dir: File

    @Before fun setUp() { dir = Files.createTempDirectory("requiem").toFile(); RequiemHub.autoStart = false; RequiemHub.resetForTest() }
    @After fun tearDown() { RequiemHub.resetForTest(); RequiemHub.autoStart = true; dir.deleteRecursively() }

    private fun spec(genre: Genre = Genre.LOFI, haunt: Boolean = true) = PieceSpec(DemoNight.spiky, genre, haunt, 35.0)

    @Test fun lastNightOnly() {
        assertNull(RequiemSource.pick(null))
        val a = RequiemSource.pick(DemoNight.spiky.night)
        assertNotNull(a)
        assertEquals(DemoNight.spiky.night.endMs, a!!.night.endMs)
        // The piece walks last night's samples, and Lyria's bpm is last night's resting rate clamped.
        val s = spec()
        assertEquals(HeartMusic.downsample(DemoNight.spiky.night.samples).size, s.series.size)
        assertEquals(HeartMusic.clampBpm(s.stats.resting), s.updates().first().bpm)
        assertTrue(s.updates().all { it.bpm == s.updates().first().bpm })
    }

    @Test fun latestRecordedNightWhateverItsAge() {
        val good = DemoNight.spiky.night
        // An older night is used when nothing newer was recorded, and a newer night with too little heart data is skipped.
        val weekOld = good.copy(startMs = good.startMs - 7 * 86_400_000L, endMs = good.endMs - 7 * 86_400_000L,
            samples = good.samples.map { it.copy(timeMs = it.timeMs - 7 * 86_400_000L) })
        assertEquals(weekOld.endMs, RequiemSource.pick(listOf(weekOld))!!.night.endMs)
        val emptyNewer = good.copy(startMs = good.startMs + 86_400_000L, endMs = good.endMs + 86_400_000L, samples = emptyList())
        assertEquals(weekOld.endMs, RequiemSource.pick(listOf(emptyNewer, weekOld))!!.night.endMs)
        assertEquals(good.endMs, RequiemSource.pick(listOf(weekOld, good))!!.night.endMs)
        assertNull(RequiemSource.pick(emptyList<com.watchage.core.night.NightRecord>()))
    }

    @Test fun nightDrivesStagesAndSpikes() {
        val u = spec().updates()
        assertTrue(u.flatMap { it.prompts }.any { it.text == com.watchage.core.night.RequiemV2.SPIKE_TEXT })
        assertTrue(u.all { w -> w.prompts.any { p -> com.watchage.core.night.RequiemV2.STAGE_TEXT.values.contains(p.text) } })
    }

    @Test fun exportFromCacheOrFresh() {
        val s = spec()
        assertFalse(ExportProgress(cached = false).percent > 0)
        assertEquals(60, ExportProgress(cached = true).percent)
        // Fresh: a generation is started for the piece.
        val g = RequiemHub.generate(dir, s, null, null, null)
        assertNotNull(g)
        RequiemHub.resetForTest()
        // Cached: nothing to make.
        val f = RequiemHub.files(dir, s.key)
        RandomAccessFile(f.pcm, "rw").use { it.setLength(Piece.TOTAL_BYTES) }
        f.m4a.writeText("x")
        assertTrue(f.complete)
        assertNull(RequiemHub.generate(dir, s, null, null, null))
    }

    @Test fun oneSessionDuringExportAndPlay() {
        val export = RequiemHub.generate(dir, spec(), null, null, null)
        assertNotNull(export)
        // Play on the same piece joins the same session.
        assertSame(export, RequiemHub.generate(dir, spec(), null, null, null))
        // A different piece is refused while it runs.
        assertNull(RequiemHub.generate(dir, spec(Genre.JAZZ), null, null, null))
        assertTrue(RequiemHub.busyWithOther(spec(Genre.JAZZ).key))
        assertFalse(RequiemHub.busyWithOther(spec().key))
    }

    @Test fun progressIsMonotonicAndEndsAt100() {
        val p = ExportProgress(cached = false)
        val seen = ArrayList<Int>()
        for (f in listOf(0.0, 0.3, 0.2, 0.9, 1.0)) seen += p.report(ExportProgress.Stage.COMPOSE, f)
        seen += p.report(ExportProgress.Stage.COMPOSE, 0.1)                    // late, lower report
        for (f in listOf(0.0, 1.0)) seen += p.report(ExportProgress.Stage.MIX, f)
        for (f in listOf(0.0, 0.5, 0.4, 1.0)) seen += p.report(ExportProgress.Stage.RENDER, f)
        for (i in 1 until seen.size) assertTrue("went back at $i: $seen", seen[i] >= seen[i - 1])
        assertEquals(100, seen.last())
        assertEquals(60, ExportProgress(false).report(ExportProgress.Stage.COMPOSE, 1.0))
        assertEquals(100, ExportProgress(true).done())
    }

    @Test fun seekMapsToTheRightWindowAndBeat() {
        val s = spec()
        assertEquals(0, HeartMusic.windowAt(0.0))
        assertEquals(3, HeartMusic.windowAt(3.0 * HeartMusic.WINDOW_SECONDS + 0.1))
        assertEquals(HeartMusic.WINDOWS - 1, HeartMusic.windowAt(500.0))
        val b = s.beats
        val i = HeartMusic.beatAt(b, 40.0)
        assertTrue(b[i] <= 40.0 && (i == b.size - 1 || b[i + 1] > 40.0))
        assertEquals(-1, HeartMusic.beatAt(b, -1.0))
        // The visual pulse after a seek: full on the beat, gone 0.3 s later.
        val clock = BeatClock(b) { 0.0 }
        assertEquals(1f, clock.pulse(b[i]), 1e-6f)
        if (b[i + 1] - b[i] > 0.25) assertEquals(0f, clock.pulse(b[i] + 0.25), 1e-6f)
    }

    @Test fun discTransformStaysOnTheRecord() {
        val w = 1080f; val h = 1200f
        val r = DiscGeometry.RADIUS * w
        val out = FloatArray(2)
        for (angle in listOf(0f, 37f, 90f, 180f, 270f, 333f)) for (k in 0..35) {
            val t = Math.toRadians(k * 10.0)
            for (frac in listOf(0.2f, 0.8f, 1f)) {
                DiscGeometry.map((kotlin.math.cos(t) * r * frac).toFloat(), (kotlin.math.sin(t) * r * frac).toFloat(), angle, w, h, out)
                assertTrue("point off the disc at $angle deg", DiscGeometry.inside(out[0], out[1], w, h))
            }
        }
    }

    @Test fun spinEasesAndStops() {
        val s = SpinState()
        var t = 1_000_000_000L
        s.step(t, playing = true, still = false)
        repeat(60) { t += 16_000_000L; s.step(t, true, false) }
        val moving = s.angle
        assertTrue(moving > 0f)
        repeat(60) { t += 16_000_000L; s.step(t, false, false) }
        val stopped = s.angle
        t += 16_000_000L; s.step(t, false, false)
        assertEquals(stopped, s.angle, 1e-3f)
        t += 16_000_000L; s.step(t, true, true)
        assertEquals(stopped, s.angle, 1e-3f)       // reduced motion: no spin
    }
}
