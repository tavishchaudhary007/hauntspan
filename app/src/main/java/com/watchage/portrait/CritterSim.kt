package com.watchage.portrait

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * The flies and spiders on the portrait (spec portrait PR-6.3, D-5), in frame space: 0..1 across
 * and down the whole frame. Fixed pools, no allocation in [step]. Pure Kotlin, unit tested.
 *
 * Flies wander with random turns and pauses; from stage 3 some land on the portrait for a moment.
 * When the fly count drops, the extra flies fly out past the edge before they are hidden; when it
 * rises, new ones fly in from outside. Spiders walk the frame edge in short bursts, then freeze;
 * at stage 4 the second spider drops on a thread from the top, hangs, and climbs back.
 */
class CritterSim(seed: Long = 7L) {

    private val rng = Random(seed)

    // ---- Flies ----
    val flyX = FloatArray(MAX_FLIES)
    val flyY = FloatArray(MAX_FLIES)
    val flyHeading = FloatArray(MAX_FLIES)
    /** FLYING, PAUSED, LANDED, LEAVING, HIDDEN. */
    val flyState = IntArray(MAX_FLIES) { HIDDEN }
    private val flyTimer = FloatArray(MAX_FLIES)
    private val flySpeed = FloatArray(MAX_FLIES)
    /** Grows while flying; drives the wing shimmer. */
    val flyWing = FloatArray(MAX_FLIES)

    // ---- Spiders ----
    /** Spider 0 and, at stage 4, spider 1 when not dropping: position along the frame edge, 0..4. */
    val spiderEdge = FloatArray(MAX_SPIDERS) { if (it == 0) 0.35f else 2.6f }
    val spiderX = FloatArray(MAX_SPIDERS)
    val spiderY = FloatArray(MAX_SPIDERS)
    /** Direction the spider faces, radians. */
    val spiderAngle = FloatArray(MAX_SPIDERS)
    val spiderAlpha = FloatArray(MAX_SPIDERS)
    val spiderLegPhase = FloatArray(MAX_SPIDERS)
    private val spiderMoving = BooleanArray(MAX_SPIDERS)
    private val spiderTimer = FloatArray(MAX_SPIDERS)
    private val spiderDir = FloatArray(MAX_SPIDERS) { if (it == 0) 1f else -1f }

    /** Spider 1's thread at stage 4: top anchor x and current length (0 = up at the frame). */
    var threadX = 0.68f
        private set
    var threadLen = 0f
        private set
    private var dropPhase = 0      // 0 resting, 1 dropping, 2 hanging, 3 climbing
    private var dropTimer = 2f
    var dropping = false
        private set

    var visibleFlies = 0
        private set

    init {
        for (i in 0 until MAX_FLIES) {
            flySpeed[i] = 0.09f + rng.nextFloat() * 0.16f
            flyHeading[i] = rng.nextFloat() * TWO_PI
        }
        for (i in 0 until MAX_SPIDERS) placeOnEdge(i)
    }

    /**
     * Advance by [dt] seconds at fractional stage [f]. [noSpiders] hides spiders (webs replace them).
     */
    fun step(dt: Float, f: Float, noSpiders: Boolean) {
        val d = dt.coerceIn(0f, 0.1f)
        stepFlies(d, f)
        stepSpiders(d, f, noSpiders)
    }

    private fun stepFlies(dt: Float, f: Float) {
        val target = PortraitStage.flies(f).roundToInt().coerceIn(0, MAX_FLIES)
        val canLand = PortraitStage.landing(f) > 0.5f
        var shown = 0
        for (i in 0 until MAX_FLIES) {
            val wanted = i < target
            when {
                !wanted && flyState[i] != HIDDEN && flyState[i] != LEAVING -> {
                    flyState[i] = LEAVING
                    // Head straight out through the nearest side.
                    flyHeading[i] = atan2(flyY[i] - 0.5f, flyX[i] - 0.5f)
                }
                wanted && flyState[i] == HIDDEN -> arrive(i)
                wanted && flyState[i] == LEAVING -> takeOff(i)   // turn back instead of jumping
            }
            when (flyState[i]) {
                HIDDEN -> continue
                LEAVING -> {
                    move(i, dt, 1.6f)
                    if (flyX[i] < -OUT || flyX[i] > 1f + OUT || flyY[i] < -OUT || flyY[i] > 1f + OUT) {
                        flyState[i] = HIDDEN
                        continue
                    }
                }
                FLYING -> {
                    flyHeading[i] += (rng.nextFloat() - 0.5f) * TURN * dt
                    steerInside(i, dt)
                    move(i, dt, 1f)
                    flyTimer[i] -= dt
                    if (flyTimer[i] <= 0f) {
                        val inPortrait = flyX[i] in 0.25f..0.75f && flyY[i] in 0.22f..0.78f
                        if (canLand && inPortrait && rng.nextFloat() < 0.35f) {
                            flyState[i] = LANDED
                            flyTimer[i] = 1f + rng.nextFloat() * 2f
                        } else {
                            flyState[i] = PAUSED
                            flyTimer[i] = 0.3f + rng.nextFloat() * 1.2f
                        }
                    }
                }
                PAUSED -> {
                    // Hover with a tiny jitter.
                    flyX[i] += (rng.nextFloat() - 0.5f) * 0.004f
                    flyY[i] += (rng.nextFloat() - 0.5f) * 0.004f
                    flyWing[i] += dt * 30f
                    flyTimer[i] -= dt
                    if (flyTimer[i] <= 0f) takeOff(i)
                }
                LANDED -> {
                    flyTimer[i] -= dt
                    if (flyTimer[i] <= 0f) takeOff(i)
                }
            }
            shown++
        }
        visibleFlies = shown
    }

    private fun arrive(i: Int) {
        // Enter from a random side, aimed roughly at the middle.
        val side = rng.nextInt(4)
        val t = 0.2f + rng.nextFloat() * 0.6f
        when (side) {
            0 -> { flyX[i] = t; flyY[i] = -OUT * 0.8f }
            1 -> { flyX[i] = 1f + OUT * 0.8f; flyY[i] = t }
            2 -> { flyX[i] = t; flyY[i] = 1f + OUT * 0.8f }
            else -> { flyX[i] = -OUT * 0.8f; flyY[i] = t }
        }
        flyHeading[i] = atan2(0.5f - flyY[i], 0.5f - flyX[i]) + (rng.nextFloat() - 0.5f) * 0.6f
        flyState[i] = FLYING
        flyTimer[i] = 1.2f + rng.nextFloat() * 2.5f
    }

    private fun takeOff(i: Int) {
        flyState[i] = FLYING
        flyHeading[i] = rng.nextFloat() * TWO_PI
        flyTimer[i] = 0.8f + rng.nextFloat() * 2.8f
    }

    private fun move(i: Int, dt: Float, speedScale: Float) {
        val s = flySpeed[i] * speedScale
        flyX[i] += cos(flyHeading[i]) * s * dt
        flyY[i] += sin(flyHeading[i]) * s * dt
        flyWing[i] += dt * 30f
    }

    /** Turn back toward the middle near the edges, so flies stay over the frame. */
    private fun steerInside(i: Int, dt: Float) {
        val x = flyX[i]
        val y = flyY[i]
        if (x < MARGIN || x > 1f - MARGIN || y < MARGIN || y > 1f - MARGIN) {
            val want = atan2(0.5f - y, 0.5f - x)
            var diff = want - flyHeading[i]
            while (diff > PI) diff -= TWO_PI
            while (diff < -PI) diff += TWO_PI
            flyHeading[i] += diff * (3f * dt).coerceAtMost(1f)
        }
    }

    private fun stepSpiders(dt: Float, f: Float, noSpiders: Boolean) {
        val amount = PortraitStage.spiders(f, noSpiders)
        for (i in 0 until MAX_SPIDERS) {
            spiderAlpha[i] = (amount - i).coerceIn(0f, 1f)
            if (spiderAlpha[i] <= 0f) continue
            if (i == 1) {
                if (f >= 3.5f) { stepDrop(dt); continue }
                dropping = false
                threadLen = 0f
            }
            spiderTimer[i] -= dt
            if (spiderTimer[i] <= 0f) {
                spiderMoving[i] = !spiderMoving[i]
                spiderTimer[i] = if (spiderMoving[i]) 0.2f + rng.nextFloat() * 0.4f else 0.8f + rng.nextFloat() * 2.2f
                if (!spiderMoving[i] && rng.nextFloat() < 0.25f) spiderDir[i] = -spiderDir[i]
            }
            if (spiderMoving[i]) {
                spiderEdge[i] = (spiderEdge[i] + spiderDir[i] * SPIDER_SPEED * dt + 4f) % 4f
                spiderLegPhase[i] += dt * 18f
            }
            placeOnEdge(i)
        }
    }

    /** Stage 4: spider 1 hangs on a thread from the top edge (PR-6.2). Moves in bursts too. */
    private fun stepDrop(dt: Float) {
        dropping = true
        dropTimer -= dt
        val burst = ((dropTimer * 3f).toInt() % 2) == 0   // short go/stop rhythm while moving
        when (dropPhase) {
            0 -> if (dropTimer <= 0f) { dropPhase = 1; dropTimer = 3f }
            1 -> {
                if (burst) threadLen = (threadLen + 0.16f * dt).coerceAtMost(THREAD_MAX)
                if (threadLen >= THREAD_MAX || dropTimer <= 0f) { dropPhase = 2; dropTimer = 2f + rng.nextFloat() * 2.5f }
            }
            2 -> if (dropTimer <= 0f) { dropPhase = 3; dropTimer = 4f }
            3 -> {
                if (burst) threadLen = (threadLen - 0.12f * dt).coerceAtLeast(0f)
                if (threadLen <= 0f || dropTimer <= 0f) { dropPhase = 0; dropTimer = 2.5f + rng.nextFloat() * 3f }
            }
        }
        if (dropPhase == 1 || dropPhase == 3) spiderLegPhase[1] += dt * (if (burst) 14f else 0f)
        spiderX[1] = threadX
        spiderY[1] = EDGE_INSET + threadLen
        spiderAngle[1] = (PI / 2).toFloat()
    }

    /** Frame edge as a loop 0..4: top (0..1), right (1..2), bottom (2..3), left (3..4). */
    private fun placeOnEdge(i: Int) {
        val e = spiderEdge[i]
        val side = e.toInt().coerceIn(0, 3)
        val t = e - side
        val a = EDGE_INSET
        val b = 1f - EDGE_INSET
        val forward = spiderDir[i] > 0f
        when (side) {
            0 -> { spiderX[i] = a + (b - a) * t; spiderY[i] = a; spiderAngle[i] = if (forward) 0f else PI.toFloat() }
            1 -> { spiderX[i] = b; spiderY[i] = a + (b - a) * t; spiderAngle[i] = if (forward) HALF_PI else -HALF_PI }
            2 -> { spiderX[i] = b - (b - a) * t; spiderY[i] = b; spiderAngle[i] = if (forward) PI.toFloat() else 0f }
            else -> { spiderX[i] = a; spiderY[i] = b - (b - a) * t; spiderAngle[i] = if (forward) -HALF_PI else HALF_PI }
        }
    }

    companion object {
        const val MAX_FLIES = 10
        const val MAX_SPIDERS = 2

        const val FLYING = 0
        const val PAUSED = 1
        const val LANDED = 2
        const val LEAVING = 3
        const val HIDDEN = 4

        /** The frame's moulding sits in this band; spiders walk along its middle. */
        const val EDGE_INSET = 0.045f
        const val THREAD_MAX = 0.34f

        private const val OUT = 0.12f
        private const val MARGIN = 0.1f
        private const val TURN = 7f
        private const val SPIDER_SPEED = 0.22f
        private const val TWO_PI = (2 * PI).toFloat()
        private const val HALF_PI = (PI / 2).toFloat()
    }
}
