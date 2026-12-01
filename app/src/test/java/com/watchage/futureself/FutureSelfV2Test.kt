package com.watchage.futureself

import com.watchage.futureself.lab.LabStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Spec future-self-v2 FSV2-10 and FSV2-11. */
class FutureSelfV2Test {

    // ---------------------------------------------------------------- CallController

    private class Fake : CallBackend {
        val log = ArrayList<String>()
        lateinit var ctl: CallController
        override fun prepare() { log += "prepare" }
        override fun openSession() { log += "open" }
        override fun greet() { log += "greet" }
        override fun sendContext(to: Timeline) { log += "ctx:${to.label}" }
        override fun crossfade(from: Timeline, to: Timeline) { log += "fade:${from.label}>${to.label}" }
        override fun closeSession() { log += "close" }
        override fun stopAudio() { log += "stopAudio" }
        override fun releasePlayers() { log += "release" }
        override fun showEndCard() { log += "endcard" }
        override fun pop() { log += "pop" }
    }

    private var now = 1000L
    private fun live(f: Fake = Fake()): Pair<CallController, Fake> {
        val c = CallController(f) { now }
        f.ctl = c
        c.start(); c.onPrepared(); c.onLive()
        return c to f
    }

    @Test fun startTwiceGivesOneSession() {
        val f = Fake(); val c = CallController(f) { now }
        assertTrue(c.start()); assertFalse(c.start())
        c.onPrepared(); c.onPrepared()
        assertFalse(c.start())
        assertEquals(1, c.sessionsOpened)
        assertEquals(1, f.log.count { it == "open" })
        assertEquals(1, f.log.count { it == "prepare" })
    }

    @Test fun recompositionOrRotationNeverOpensAnotherSession() {
        val (c, f) = live()
        repeat(10) { c.start(); c.onPrepared(); c.onLive() }       // every recomposition re-asks
        assertEquals(1, f.log.count { it == "open" })
        assertEquals(1, f.log.count { it == "greet" })
        assertEquals(CallState.LIVE, c.state)
    }

    @Test fun oneGreetingAndOneStartTime() {
        val (c, f) = live()
        val t0 = c.startedAtMs
        now += 5000; c.onLive()
        assertEquals(t0, c.startedAtMs)
        assertEquals(5000L, c.elapsedMs())
        assertEquals(1, f.log.count { it == "greet" })
    }

    @Test fun hangUpStopsAudioThenReleasesThenShowsEndCard() {
        val (c, f) = live()
        c.hangUp(); c.hangUp()
        val tail = f.log.dropWhile { it != "close" }
        assertEquals(listOf("close", "stopAudio", "release", "endcard"), tail)
        assertEquals(CallState.ENDED, c.state)
        assertTrue(c.endCardShown)
        assertFalse(f.log.contains("pop"))              // no pop before the card
        c.close()
        assertEquals("pop", f.log.last())
    }

    @Test fun closeBeforeEndCardDoesNothing() {
        val f = Fake(); val c = CallController(f) { now }
        c.close()
        assertFalse(f.log.contains("pop"))
    }

    @Test fun switchWorksAnyTimeAndSendsOneContextTurn() {
        val (c, f) = live()
        assertTrue(c.switchTo(Timeline.FIXED))
        assertFalse(c.switchTo(Timeline.FIXED))
        assertTrue(c.switchTo(Timeline.AS_IS))
        assertEquals(listOf("fade:A>B", "ctx:B", "fade:B>A", "ctx:A"), f.log.filter { it.startsWith("fade") || it.startsWith("ctx") })
        assertEquals(1, f.log.count { it == "open" })           // the same session for both selves
    }

    @Test fun fallbackKeepsTheSession() {
        val (c, f) = live()
        c.enterFallback()
        assertTrue(c.fallback)
        assertEquals(CallState.LIVE, c.state)
        assertEquals(1, f.log.count { it == "open" })
        assertEquals(1, f.log.count { it == "greet" })
    }

    @Test fun switchBeforeLiveIsIgnored() {
        val f = Fake(); val c = CallController(f) { now }
        assertFalse(c.switchTo(Timeline.FIXED))
    }

    // ---------------------------------------------------------------- packed alpha

    @Test fun packedAlphaMaths() {
        assertEquals(1440, PackedAlpha.packedWidth(720))
        assertEquals(0.25f, PackedAlpha.colorU(0.5f), 0f)
        assertEquals(0.75f, PackedAlpha.matteU(0.5f), 0f)
        assertEquals(0f, PackedAlpha.colorU(0f), 0f)
        assertEquals(1f, PackedAlpha.matteU(1f), 0f)
        val p = PackedAlpha.unpack(0.8f, 0.4f, 0.2f, 0.5f)
        assertEquals(0.4f, p[0], 1e-6f); assertEquals(0.2f, p[1], 1e-6f); assertEquals(0.1f, p[2], 1e-6f); assertEquals(0.5f, p[3], 1e-6f)
        val z = PackedAlpha.unpack(1f, 1f, 1f, 0f)
        assertTrue(z.all { it == 0f })
        assertEquals(1f, PackedAlpha.unpack(1f, 1f, 1f, 7f)[3], 0f)    // matte is clamped
        assertTrue(PackedAlpha.FRAGMENT.contains("vUv.x * 0.5") && PackedAlpha.FRAGMENT.contains("0.5 + vUv.x * 0.5"))
    }

    @Test fun personBoxFromMatte() {
        val w = 10; val h = 8
        val m = FloatArray(w * h)
        for (y in 2..5) for (x in 3..6) m[y * w + x] = 1f
        assertEquals(Box(3f, 2f, 7f, 6f), PackedAlpha.personBox(m, w, h))
        assertNull(PackedAlpha.personBox(FloatArray(w * h), w, h))
    }

    // ---------------------------------------------------------------- lab status

    @Test fun labStatusParsing() {
        val s = LabStatus.parse("""{"stage":"voice","pct":55,"ready":["as_is"]}""")
        assertEquals(LabStatus.Stage.VOICE, s.stage)
        assertEquals(55, s.percent)
        assertEquals(listOf("as_is"), s.readyFutures)
        assertEquals("Learning your voice...", s.line)
        assertEquals("Ageing your face...", LabStatus.parse("""{"stage":"aging","pct":5}""").line)
        assertEquals("Waking them up...", LabStatus.parse("""{"stage":"motion","pct":80}""").line)
        val d = LabStatus.parse("""{"stage":"done","pct":3}""")
        assertTrue(d.done); assertEquals(100, d.percent)
    }

    @Test fun labStatusSurvivesBadInput() {
        for (bad in listOf(null, "", "nope", "[]", """{"stage":5,"pct":"x"}""", """{"pct":900}""")) {
            val s = LabStatus.parse(bad)
            assertTrue(s.percent in 0..100)
            assertNotNull(s.line)
        }
        assertEquals(LabStatus.Stage.UNKNOWN, LabStatus.parse("""{"stage":"mystery"}""").stage)
    }

    // ---------------------------------------------------------------- pumpkin

    private val W = 1080f; private val H = 2340f
    private fun boxes(): Map<String, Box> = mapOf(
        "centred" to Box(W * 0.2f, H * 0.25f, W * 0.8f, H * 0.95f),
        "left" to Box(0f, H * 0.25f, W * 0.55f, H * 0.95f),
        "right" to Box(W * 0.45f, H * 0.25f, W, H * 0.95f),
        "full" to Box(0f, 0f, W, H)
    )

    @Test fun pumpkinNeverOverlapsTheFace() {
        for ((name, person) in boxes()) {
            val face = PumpkinPlacement.faceBoxOf(person)
            val spot = PumpkinPlacement.place(person, W, H)
            assertFalse("overlaps face for $name", spot.box.intersects(face))
            assertTrue(spot.box.left >= 0f && spot.box.right <= W && spot.box.top >= 0f && spot.box.bottom <= H)
            assertEquals(0.35f * H / 2f, spot.radius, 1e-3f)
        }
    }

    @Test fun pumpkinGoesToLowerCornerWhenPersonFillsFrame() {
        val s = PumpkinPlacement.place(boxes().getValue("full"), W, H)
        assertTrue(s.lowerCorner)
        assertTrue(s.cy > H * 0.6f)
    }

    @Test fun pumpkinPicksTheRoomierSide() {
        val left = PumpkinPlacement.place(boxes().getValue("left"), W, H)
        val right = PumpkinPlacement.place(boxes().getValue("right"), W, H)
        assertTrue("person on the left: pumpkin on the right", left.cx > W / 2f)
        assertTrue("person on the right: pumpkin on the left", right.cx < W / 2f)
    }

    @Test fun pumpkinNeverOverlapsForRandomBoxes() {
        val rnd = Random(5)
        repeat(2000) {
            val l = rnd.nextFloat() * W * 0.6f
            val t = rnd.nextFloat() * H * 0.4f
            val p = Box(l, t, l + W * (0.2f + rnd.nextFloat() * 0.4f), minOf(H, t + H * (0.3f + rnd.nextFloat() * 0.5f)))
            val spot = PumpkinPlacement.place(p, W, H)
            if (!spot.lowerCorner) assertFalse(spot.box.intersects(PumpkinPlacement.faceBoxOf(p)))
        }
    }

    @Test fun pumpkinNumberIsTheLooksAgeForBothFutures() {
        val l = AgingMath.build(33.0, 36.0, 34.0, "sleep duration", null)
        assertEquals(l.getValue(Timeline.AS_IS).looksInt, PumpkinNumber.age(1000, 0, l.getValue(Timeline.AS_IS).looksInt))
        assertEquals(l.getValue(Timeline.FIXED).looksInt, PumpkinNumber.age(1000, 0, l.getValue(Timeline.FIXED).looksInt))
        assertTrue(l.getValue(Timeline.AS_IS).caption.contains("looks ${l.getValue(Timeline.AS_IS).looksInt}"))
    }

    @Test fun pumpkinStateBlendsAtZeroHalfAndOne() {
        val f = PumpkinLook.FRESH; val r = PumpkinLook.ROTTEN
        assertEquals(f, PumpkinLook.blend(f, r, 0f))
        assertEquals(r, PumpkinLook.blend(f, r, 1f))
        val h = PumpkinLook.blend(f, r, 0.5f)
        assertEquals((f.saturation + r.saturation) / 2f, h.saturation, 1e-6f)
        assertEquals((f.squashY + r.squashY) / 2f, h.squashY, 1e-6f)
        assertEquals((f.fogAlpha + r.fogAlpha) / 2f, h.fogAlpha, 1e-6f)
        assertEquals(0.96f, r.squashY, 0f)                                  // droop about 4%
        assertEquals(f, PumpkinLook.blend(f, r, -3f)); assertEquals(r, PumpkinLook.blend(f, r, 9f))
    }

    @Test fun numberCandleOutAndInEndsAfterTheFaceCrossfade() {
        assertTrue(PumpkinNumber.TOTAL_MS > AgingConstants.CROSSFADE_MS)
        assertEquals(1f, PumpkinNumber.level(0), 0f)
        assertEquals(0f, PumpkinNumber.level(300), 0f)
        assertEquals(1f, PumpkinNumber.level(PumpkinNumber.TOTAL_MS), 0f)
        assertEquals(33, PumpkinNumber.age(100, 33, 77))
        assertEquals(77, PumpkinNumber.age(400, 33, 77))
        assertEquals(77, PumpkinNumber.age(0, 33, 77, reducedMotion = true))
        assertEquals(1f, PumpkinNumber.level(300, reducedMotion = true), 0f)
    }

    // ---------------------------------------------------------------- creases

    /** A synthetic face: 468 points, with the lips as an ellipse of the given opening. */
    private fun face(mouthOpen: Float): FloatArray {
        val lm = FloatArray(468 * 2)
        fun put(i: Int, x: Float, y: Float) { lm[2 * i] = x; lm[2 * i + 1] = y }
        for (i in 0 until 468) put(i, 500f, 500f)
        put(10, 500f, 100f); put(152, 500f, 900f); put(9, 500f, 330f); put(1, 500f, 520f)
        put(107, 430f, 340f); put(336, 570f, 340f)
        val n = FaceCreases.OUTER_LIPS.size
        FaceCreases.OUTER_LIPS.forEachIndexed { k, id ->
            val a = (2 * PI * k / n).toFloat()
            put(id, 500f + 70f * cos(a), 700f + (12f + mouthOpen) * sin(a))
        }
        val eyeL = FaceCreases.LEFT_EYE; val eyeR = FaceCreases.RIGHT_EYE
        eyeL.forEachIndexed { k, id -> val a = (2 * PI * k / eyeL.size).toFloat(); put(id, 400f + 30f * cos(a), 420f + 12f * sin(a)) }
        eyeR.forEachIndexed { k, id -> val a = (2 * PI * k / eyeR.size).toFloat(); put(id, 600f + 30f * cos(a), 420f + 12f * sin(a)) }
        put(129, 450f, 590f); put(64, 465f, 600f); put(98, 480f, 610f); put(97, 490f, 615f); put(2, 500f, 620f)
        put(326, 510f, 615f); put(327, 520f, 610f); put(294, 535f, 600f); put(358, 550f, 590f)
        return lm
    }

    @Test fun noAgingInsideTheLipPolygonOpenOrClosed() {
        for (open in listOf(0f, 40f)) {
            val fc = FaceCreases(face(open))
            val lips = fc.lips
            var inside = 0
            for (px in 380..620 step 2) for (py in 600..800 step 2) {
                if (FaceCreases.signedDistance(lips, px.toFloat(), py.toFloat()) <= 0f) {
                    inside++
                    assertEquals("pixel $px,$py inside lips (open=$open)", 0f, fc.weight(px.toFloat(), py.toFloat(), 1f), 0f)
                }
            }
            assertTrue("test saw lip pixels", inside > 50)
        }
    }

    @Test fun noAgingInEyesOrNostrils() {
        val fc = FaceCreases(face(10f))
        assertEquals(0f, fc.weight(400f, 420f, 1f), 0f)
        assertEquals(0f, fc.weight(600f, 420f, 1f), 0f)
        assertEquals(0f, fc.weight(500f, 612f, 1f), 0f)
    }

    @Test fun maskFeathersToOneAwayFromTheLoops() {
        val fc = FaceCreases(face(10f))
        assertEquals(1f, fc.mask(500f, 250f), 0f)
        val edge = fc.mask(500f, 700f - 22f - 1.5f)      // 1.5 px outside the lip
        assertTrue(edge > 0f && edge < 1f)
    }

    @Test fun creasesFollowTheMouth() {
        val closed = FaceCreases(face(0f)).creases().filter { it.kind == FaceCreases.Kind.MARIONETTE }
        val moved = face(0f).also { for (id in intArrayOf(61, 291)) it[2 * id + 1] += 30f }
        val low = FaceCreases(moved).creases().filter { it.kind == FaceCreases.Kind.MARIONETTE }
        assertEquals(closed.size, low.size)
        assertTrue(low[0].points[0].second > closed[0].points[0].second + 20f)
        val kinds = FaceCreases(face(0f)).creases().map { it.kind }.toSet()
        assertEquals(FaceCreases.Kind.entries.toSet(), kinds)
    }

    @Test fun creaseStrengthScalesWithLooksAge() {
        val fc = FaceCreases(face(0f))
        assertTrue(fc.strength(60.0) < fc.strength(80.0))
        assertTrue(fc.strength(-5.0) >= 0.15f && fc.strength(500.0) <= 1f)
    }
}
