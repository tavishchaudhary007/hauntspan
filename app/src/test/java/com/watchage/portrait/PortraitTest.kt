package com.watchage.portrait

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PortraitTest {

    @Test fun stageFromGap() {
        val cases = mapOf(
            -8.0 to 0, -3.0 to 0, -2.6 to 0, -2.4 to 1, 0.0 to 1, 0.4 to 1,
            1.0 to 2, 3.0 to 2, 4.0 to 3, 6.0 to 3, 6.6 to 4, 7.0 to 4, 12.0 to 4
        )
        cases.forEach { (gap, stage) -> assertEquals("gap $gap", stage, PortraitStage.forGap(gap)) }
        assertEquals(1, PortraitStage.forGapOrDefault(null))
    }

    @Test fun demoGapLandsInEachStage() {
        for (stage in 0..PortraitStage.MAX) {
            assertEquals("stage $stage", stage, PortraitStage.forGap(PortraitStage.demoGap(stage.toFloat()).toDouble()))
        }
        assertEquals(0.5f, PortraitStage.demoGap(1.5f), 1e-6f)
    }

    @Test fun overlayAmountsFollowTheTable() {
        assertEquals(0f, PortraitStage.flies(0f), 0f)
        assertEquals(2f, PortraitStage.flies(1f), 0f)
        assertEquals(10f, PortraitStage.flies(4f), 0f)
        assertEquals(8f, PortraitStage.flies(3.5f), 0.001f)
        assertEquals(0f, PortraitStage.spiders(2f, false), 0f)
        assertEquals(2f, PortraitStage.spiders(4f, false), 0f)
        assertEquals(0f, PortraitStage.spiders(4f, true), 0f)
        assertTrue(PortraitStage.web(4f, true) > PortraitStage.web(4f, false))
        assertEquals(2, PortraitStage.extraWebs(4f, true))
        assertEquals(0f, PortraitStage.drips(3f), 0f)
        assertEquals(1f, PortraitStage.drips(4f), 0f)
    }

    @Test fun cracksAreSeededAndInside() {
        val a = Cracks.generate(5, 10)
        val b = Cracks.generate(5, 10)
        assertEquals(a.size, b.size)
        assertTrue(a.zip(b).all { (x, y) -> x.points.contentEquals(y.points) })
        assertTrue(a.all { c -> c.points.all { it in 0f..1f } })
    }

    @Test fun fliesMatchTheStageAndStayNearTheFrame() {
        val sim = CritterSim(3)
        repeat(600) { sim.step(1f / 60f, 4f, false) }
        assertEquals(10, sim.visibleFlies)
        for (i in 0 until CritterSim.MAX_FLIES) {
            assertTrue(sim.flyX[i] in -0.2f..1.2f && sim.flyY[i] in -0.2f..1.2f)
        }
    }

    @Test fun fliesLeaveWhenTheStageDrops() {
        val sim = CritterSim(3)
        repeat(300) { sim.step(1f / 60f, 4f, false) }
        repeat(900) { sim.step(1f / 60f, 0f, false) }
        assertEquals(0, sim.visibleFlies)
        assertTrue((0 until CritterSim.MAX_FLIES).all { sim.flyState[it] == CritterSim.HIDDEN })
    }

    @Test fun spidersOnlyFromStageThreeAndNeverWithNoSpiders() {
        val sim = CritterSim(3)
        repeat(60) { sim.step(1f / 60f, 2f, false) }
        assertEquals(0f, sim.spiderAlpha[0], 0f)
        repeat(60) { sim.step(1f / 60f, 3f, false) }
        assertEquals(1f, sim.spiderAlpha[0], 0f)
        assertEquals(0f, sim.spiderAlpha[1], 0f)
        repeat(60) { sim.step(1f / 60f, 4f, true) }
        assertEquals(0f, sim.spiderAlpha[0], 0f)
        assertEquals(0f, sim.spiderAlpha[1], 0f)
    }

    @Test fun spiderMovesInBurstsThenFreezes() {
        val sim = CritterSim(9)
        var still = 0
        var moving = 0
        var last = sim.spiderEdge[0]
        repeat(1200) {
            sim.step(1f / 60f, 3f, false)
            if (sim.spiderEdge[0] == last) still++ else moving++
            last = sim.spiderEdge[0]
        }
        assertTrue("moves sometimes", moving > 0)
        assertTrue("freezes more than it moves", still > moving)
    }

    @Test fun droppingSpiderStaysOnItsThread() {
        val sim = CritterSim(4)
        var maxLen = 0f
        repeat(1800) {
            sim.step(1f / 60f, 4f, false)
            if (sim.dropping) maxLen = maxOf(maxLen, sim.threadLen)
        }
        assertTrue(maxLen > 0.05f)
        assertTrue(maxLen <= CritterSim.THREAD_MAX + 1e-4f)
    }

    /** PR-10.3: the portrait code makes no network call. Scans its sources for network classes. */
    @Test fun portraitCodeHasNoNetworkCode() {
        val roots = listOf("src/main/java/com/watchage/portrait", "src/main/java/com/watchage/ui/portrait")
        val banned = listOf("okhttp", "retrofit", "java.net", "HttpURLConnection", "GhostDoctor", "Socket", "WebView")
        val files = roots.flatMap { File(it).walkTopDown().filter { f -> f.extension == "kt" }.toList() }
        assertTrue("found the sources", files.size >= 6)
        files.forEach { f ->
            val text = f.readText()
            banned.forEach { word -> assertFalse("${f.name} mentions $word", text.contains(word)) }
        }
    }
}
