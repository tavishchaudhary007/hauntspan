package com.watchage.ui.trends.monster

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/** Spec stitched-monster v5 (SM-13 to SM-18): masks, rim glow, spotlight, first-visit hint. */
class MonsterMaskTest {

    /** Minimal 8-bit RGBA PNG reader (the Android unit-test classpath has no ImageIO): alpha only. */
    private class Png(val width: Int, val height: Int, val alpha: ByteArray) {
        companion object {
            fun read(file: File): Png {
                val b = file.readBytes()
                fun int(o: Int) = ((b[o].toInt() and 255) shl 24) or ((b[o + 1].toInt() and 255) shl 16) or ((b[o + 2].toInt() and 255) shl 8) or (b[o + 3].toInt() and 255)
                var pos = 8; var w = 0; var h = 0
                val idat = ByteArrayOutputStream()
                while (pos < b.size) {
                    val len = int(pos); val type = String(b, pos + 4, 4)
                    if (type == "IHDR") { w = int(pos + 8); h = int(pos + 12) }
                    if (type == "IDAT") idat.write(b, pos + 8, len)
                    pos += 12 + len
                }
                val inf = Inflater().apply { setInput(idat.toByteArray()) }
                val stride = w * 4
                val raw = ByteArray((stride + 1) * h)
                var got = 0
                while (got < raw.size) { val n = inf.inflate(raw, got, raw.size - got); if (n == 0) break; got += n }
                val px = ByteArray(stride * h)
                for (y in 0 until h) {
                    val f = raw[y * (stride + 1)].toInt()
                    for (x in 0 until stride) {
                        val cur = raw[y * (stride + 1) + 1 + x].toInt() and 255
                        val a = if (x >= 4) px[y * stride + x - 4].toInt() and 255 else 0
                        val up = if (y > 0) px[(y - 1) * stride + x].toInt() and 255 else 0
                        val c = if (x >= 4 && y > 0) px[(y - 1) * stride + x - 4].toInt() and 255 else 0
                        val v = when (f) {
                            0 -> cur
                            1 -> cur + a
                            2 -> cur + up
                            3 -> cur + (a + up) / 2
                            else -> {
                                val p = a + up - c
                                val pa = Math.abs(p - a); val pb = Math.abs(p - up); val pc = Math.abs(p - c)
                                cur + (if (pa <= pb && pa <= pc) a else if (pb <= pc) up else c)
                            }
                        }
                        px[y * stride + x] = v.toByte()
                    }
                }
                return Png(w, h, ByteArray(w * h) { px[it * 4 + 3] })
            }
        }
    }

    // ---------------- Real masks from the art ----------------

    private val anchors = MonsterAnchors.parse(File("src/main/assets/monster_anchors.json").readText())

    private val real: MonsterMasks by lazy {
        val grids = BodyPart.entries.associateWith { p ->
            val info = anchors.partMasks.getValue(p.maskKey())
            val img = Png.read(File("src/main/res/drawable-nodpi/${info.file}"))
            assertEquals(anchors.width, img.width); assertEquals(anchors.height, img.height)
            val l = info.bbox[0].toInt(); val t = info.bbox[1].toInt()
            val r = info.bbox[2].toInt() + 1; val b = info.bbox[3].toInt() + 1
            val w = r - l; val h = b - t
            val a = ByteArray(w * h) { i -> img.alpha[(t + i / w) * img.width + l + i % w] }
            MaskGrid(l, t, w, h, a)
        }
        MonsterMasks(grids)
    }

    /** The covered pixel nearest the JSON centroid that no higher-priority mask also covers. */
    private fun anchorPixel(p: BodyPart): IntArray? {
        val g = real.grids.getValue(p)
        val c = anchors.partMasks.getValue(p.maskKey()).centroid
        val higher = MonsterMasks.PRIORITY.takeWhile { it != p }
        var best: IntArray? = null
        var bestD = Float.MAX_VALUE
        for (y in g.top until g.top + g.height) for (x in g.left until g.left + g.width) {
            if (g.coverage(x, y) <= MonsterMasks.HIT_ALPHA) continue
            if (higher.any { real.grids.getValue(it).covers(x, y) }) continue
            val d = (x - c[0]) * (x - c[0]) + (y - c[1]) * (y - c[1])
            if (d < bestD) { bestD = d; best = intArrayOf(x, y) }
        }
        return best
    }

    @Test fun everyMaskFileIsListedAndHasPixels() {
        BodyPart.entries.forEach { p ->
            val g = real.grids.getValue(p)
            assertTrue("${p.label} mask is empty", g.alpha.any { (it.toInt() and 0xFF) > 127 })
        }
    }

    @Test fun maskHitTestFindsEachPartAtItsAnchorPoint() {
        BodyPart.entries.forEach { p ->
            val px = anchorPixel(p)
            assertNotNull("${p.label} has no hit point", px)
            assertEquals(p, real.hitTest(px!![0].toFloat(), px[1].toFloat(), 0f))
        }
    }

    @Test fun overlapsFollowThePriorityOnTheRealMasks() {
        fun both(a: BodyPart, b: BodyPart): IntArray? {
            val ga = real.grids.getValue(a); val gb = real.grids.getValue(b)
            for (y in ga.top until ga.top + ga.height) for (x in ga.left until ga.left + ga.width)
                if (ga.covers(x, y) && gb.covers(x, y)) return intArrayOf(x, y)
            return null
        }
        both(BodyPart.HEART, BodyPart.LUNGS)?.let { assertEquals(BodyPart.HEART, real.hitTest(it[0].toFloat(), it[1].toFloat(), 0f)) }
        both(BodyPart.VEINS, BodyPart.ARMS)?.let { assertEquals(BodyPart.VEINS, real.hitTest(it[0].toFloat(), it[1].toFloat(), 0f)) }
        assumeTrue(both(BodyPart.HEART, BodyPart.LUNGS) != null || both(BodyPart.VEINS, BodyPart.ARMS) != null)
    }

    @Test fun nothingNearTheFigureIsNoHit() {
        assertNull(real.hitTest(5f, 5f, 40f))
    }

    // ---------------- Synthetic priority and the 48 dp target ----------------

    private fun square(l: Int, t: Int, s: Int) = MaskGrid(l, t, s, s, ByteArray(s * s) { 255.toByte() })

    @Test fun heartBeatsLungsAndWristBeatsArms() {
        val m = MonsterMasks(mapOf(
            BodyPart.LUNGS to square(0, 0, 100), BodyPart.HEART to square(40, 40, 20),
            BodyPart.ARMS to square(200, 0, 100), BodyPart.VEINS to square(250, 40, 20)
        ))
        assertEquals(BodyPart.HEART, m.hitTest(50f, 50f, 0f))
        assertEquals(BodyPart.LUNGS, m.hitTest(10f, 10f, 0f))
        assertEquals(BodyPart.VEINS, m.hitTest(260f, 50f, 0f))
        assertEquals(BodyPart.ARMS, m.hitTest(210f, 10f, 0f))
    }

    @Test fun priorityOrderIsTheSpecOrder() {
        assertEquals(
            listOf(BodyPart.EYES, BodyPart.NECK_BOLTS, BodyPart.VEINS, BodyPart.HEART, BodyPart.LUNGS,
                BodyPart.BELLY, BodyPart.BRAIN, BodyPart.ARMS, BodyPart.LEGS),
            MonsterMasks.PRIORITY
        )
    }

    @Test fun smallPartsGetABiggerTargetButBigOnesDoNot() {
        val m = MonsterMasks(mapOf(BodyPart.EYES to square(100, 100, 10), BodyPart.LEGS to square(300, 100, 10)))
        assertNull(m.hitTest(125f, 105f, 0f))                                // 15 px right of the eyes: a miss
        assertEquals(BodyPart.EYES, m.hitTest(125f, 105f, 20f))              // inside a 20 px target
        assertNull(m.hitTest(335f, 105f, 40f))                               // legs are not small: no bigger target
    }

    @Test fun halfAlphaIsTheCutOff() {
        val a = ByteArray(4) { 120.toByte() }
        assertFalse(MaskGrid(0, 0, 2, 2, a).covers(0, 0))
        val b = ByteArray(4) { 130.toByte() }
        assertTrue(MaskGrid(0, 0, 2, 2, b).covers(0, 0))
    }

    // ---------------- Rim ring and edge points ----------------

    @Test fun ringIsOutsideTheMaskOnly() {
        val w = 40; val h = 40
        val a = ByteArray(w * h)
        for (y in 15 until 25) for (x in 15 until 25) a[y * w + x] = 255.toByte()
        val r = MonsterMasks.ring(a, w, h, 4, 2.2f)
        assertEquals(0, r[20 * w + 20].toInt() and 0xFF)                       // inside: nothing
        assertTrue((r[20 * w + 26].toInt() and 0xFF) > 0)                      // just outside: glow
        assertTrue((r[20 * w + 26].toInt() and 0xFF) > (r[20 * w + 29].toInt() and 0xFF))   // fades outward
        assertEquals(0, r[2 * w + 2].toInt() and 0xFF)                         // far away: nothing
    }

    @Test fun edgePointsLieOnTheEdgeAndAreSpaced() {
        val g = square(10, 10, 60)
        val e = MonsterMasks.edgeSamples(g, 14)
        assertTrue(e.size >= 4 * 8)
        for (i in 0 until e.size / 4) {
            val x = e[i * 4].toInt(); val y = e[i * 4 + 1].toInt()
            assertTrue(g.covers(x, y))
            assertFalse(g.covers(x - 1, y) && g.covers(x + 1, y) && g.covers(x, y - 1) && g.covers(x, y + 1))
            assertEquals(1f, Math.hypot(e[i * 4 + 2].toDouble(), e[i * 4 + 3].toDouble()).toFloat(), 0.01f)
        }
        assertTrue(e.contentEquals(MonsterMasks.edgeSamples(g, 14)))           // deterministic
    }

    // ---------------- State to colour, glow levels ----------------

    @Test fun stateToColourMapping() {
        assertEquals(0xFF4FE3FF.toInt(), MonsterGlow.colorFor(PartState.ALIVE))
        assertEquals(0xFFFFB547.toInt(), MonsterGlow.colorFor(PartState.PATCHED))
        assertEquals(0xFFFF3B3B.toInt(), MonsterGlow.colorFor(PartState.FAILING))
        assertEquals(0xFFFFFFFF.toInt(), MonsterGlow.colorFor(PartState.NO_DATA))
    }

    @Test fun aliveGlowIsFaintAndFailingStandsOut() {
        for (t in 0L until 20_000L step 50L) {
            assertTrue(MonsterGlow.alpha(PartState.ALIVE, t, false, 3) in 0.30f..0.40f)
            assertTrue(MonsterGlow.alpha(PartState.FAILING, t, false, 3) in 0.33f..0.60f)
            assertTrue(MonsterGlow.alpha(PartState.PATCHED, t, false, 3) in 0.18f..0.33f)
            assertEquals(0f, MonsterGlow.alpha(PartState.NO_DATA, t, false, 3), 0f)
        }
    }

    @Test fun patchedPulsesEveryThreeSeconds() {
        val a = MonsterGlow.alpha(PartState.PATCHED, 0L, false, 0)
        assertEquals(a, MonsterGlow.alpha(PartState.PATCHED, 3000L, false, 0), 1e-4f)
        assertTrue(MonsterGlow.alpha(PartState.PATCHED, 1500L, false, 0) > a + 0.12f)
    }

    @Test fun failingFlickerNeverStrobes() {
        // Count direction changes over 20 s: well under 3 a second.
        var last = MonsterGlow.alpha(PartState.FAILING, 0L, false, 5)
        var dir = 0; var turns = 0
        for (t in 10L until 20_000L step 10L) {
            val a = MonsterGlow.alpha(PartState.FAILING, t, false, 5)
            val d = if (a > last + 1e-4f) 1 else if (a < last - 1e-4f) -1 else 0
            if (d != 0 && dir != 0 && d != dir) turns++
            if (d != 0) dir = d
            last = a
        }
        assertTrue("flicker turns: $turns", turns <= 3 * 20 * 2)
    }

    // ---------------- Reduced motion ----------------

    @Test fun reducedMotionGivesStaticGlows() {
        PartState.entries.forEach { s ->
            val first = MonsterGlow.alpha(s, 0L, true, 4)
            for (t in listOf(1L, 777L, 12_345L)) assertEquals(first, MonsterGlow.alpha(s, t, true, 4), 0f)
        }
        assertFalse(MonsterGlow.playSweep(seen = false, still = true))
        assertTrue(MonsterGlow.showHint(seen = false))               // the caption still shows once
    }

    @Test fun spotlightFadesOver250msAndIsInstantWhenStill() {
        val f = MonsterGlow.SelectionFade()
        f.set(BodyPart.HEART, 1000L, false)
        assertEquals(0f, f.amount(1000L, false), 1e-4f)
        assertEquals(1f, f.amount(1250L, false), 1e-4f)
        assertTrue(f.amount(1125L, false) in 0.3f..0.7f)
        assertTrue(f.pulse(1125L, false) > 0.9f)
        f.set(null, 2000L, false)                                    // tapping outside fades back
        assertEquals(1f, f.amount(2000L, false), 1e-4f)
        assertEquals(0f, f.amount(2250L, false), 1e-4f)
        assertEquals(BodyPart.HEART, f.shown)
        val s = MonsterGlow.SelectionFade()
        s.set(BodyPart.LUNGS, 0L, true)
        assertEquals(1f, s.amount(0L, true), 0f)
        assertEquals(0f, s.pulse(0L, true), 0f)
        s.set(null, 0L, true)
        assertEquals(0f, s.amount(0L, true), 0f)
    }

    @Test fun chosenGlowRisesAndOthersDim() {
        assertEquals(0.35f, MonsterGlow.glowAlpha(0.35f, true, 0f), 1e-4f)
        assertEquals(1f, MonsterGlow.glowAlpha(0.35f, true, 1f), 1e-4f)
        assertEquals(0.35f * 0.4f, MonsterGlow.glowAlpha(0.35f, false, 1f), 1e-4f)
        assertEquals(0.4f, 1f - MonsterGlow.DIM_VEIL, 1e-4f)         // about 40% brightness
    }

    // ---------------- First visit ----------------

    @Test fun firstVisitFlagPlaysTheSweepOnce() {
        assertTrue(MonsterGlow.showHint(seen = false))
        assertTrue(MonsterGlow.playSweep(seen = false, still = false))
        assertFalse(MonsterGlow.showHint(seen = true))
        assertFalse(MonsterGlow.playSweep(seen = true, still = false))
        assertEquals("monster_hint_seen", MonsterGlow.HINT_KEY)
        assertEquals("Tap a part to see its habit.", MonsterGlow.HINT_CAPTION)
    }

    @Test fun sweepGoesBrainToLegs120msApart() {
        val order = MonsterGlow.SWEEP_ORDER
        assertEquals(BodyPart.BRAIN, order.first())
        assertEquals(BodyPart.LEGS, order.last())
        assertEquals(9, order.toSet().size)
        order.forEachIndexed { i, p ->
            val peak = i * 120L + 240L
            assertTrue(MonsterGlow.sweep(p, peak) > 0.99f)
            assertEquals(0f, MonsterGlow.sweep(p, i * 120L - 1L), 0f)
        }
    }
}
