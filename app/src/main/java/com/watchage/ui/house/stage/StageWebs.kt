package com.watchage.ui.house.stage

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

// -- Look (display only; design choices, premium-ui AC-11) --
private const val WEB_COLOR = 0xFFDCE6EA
private const val SPOKE_ALPHA = 0.34f
private const val THREAD_ALPHA = 0.20f
private const val GLINT_ALPHA = 0.75f
private const val DUST_ALPHA = 0.30f
private const val SPOKE_PX = 1.5f              // widths at the 1440 px frame, scaled with the stage
private const val THREAD_PX = 0.8f
private const val CORNER_RADIUS_PX = 250f      // full-size web, in frame pixels
private const val MIN_RADIUS_SHARE = 0.5f      // a level-0 web is half size
private const val DRAPE_FROM_LEVEL = 0.6f      // strands between the digits appear from this level
private const val GRAVITY_SAG = 0.045f
private const val CROP_MARGIN_M = 0.30f        // margin baked around the digits in each crop, in metres

private val SPOKE_DEGREES = floatArrayOf(5f, 21f, 37f, 52f, 66f, 78f, 88f)
private val RINGS = floatArrayOf(0.17f, 0.30f, 0.44f, 0.58f, 0.72f, 0.86f, 0.98f)
private const val SPOKE_JITTER_DEG = 4f
private const val TORN_CHANCE_INNER = 0.10f
private const val TORN_CHANCE_OUTER = 0.30f
private const val GLINTS = 4
private const val DUST_CLUMPS = 6
private const val SEED = 77L

/** One web in unit coordinates: the corner is (0,0), it grows toward +x and +y, radius 1. */
private class WebShape(val spokes: List<Pair<Offset, Offset>>, val threads: List<Triple<Offset, Offset, Offset>>, val glints: List<Offset>, val dust: List<Offset>)

private val shape: WebShape by lazy { buildShape() }

private fun buildShape(): WebShape {
    val rng = Random(SEED)
    val deg = SPOKE_DEGREES.map { it + (rng.nextFloat() * 2f - 1f) * SPOKE_JITTER_DEG }
    val len = deg.map { 0.78f + rng.nextFloat() * 0.22f }
    fun pt(i: Int, r: Float): Offset {
        val a = Math.toRadians(deg[i].toDouble())
        return Offset((cos(a) * r).toFloat(), (sin(a) * r).toFloat())
    }
    val spokes = deg.indices.map { Offset.Zero to pt(it, len[it]) }
    val threads = ArrayList<Triple<Offset, Offset, Offset>>()
    val joints = ArrayList<Offset>()
    for (i in 0 until deg.size - 1) {
        for ((k, ring) in RINGS.withIndex()) {
            if (ring > len[i] || ring > len[i + 1]) continue
            val torn = if (k >= RINGS.size - 3) TORN_CHANCE_OUTER else TORN_CHANCE_INNER
            if (rng.nextFloat() < torn) continue
            // Each ring is a little uneven, so no two threads sit on a perfect arc.
            val ra = ring * (0.96f + rng.nextFloat() * 0.08f)
            val rb = ring * (0.96f + rng.nextFloat() * 0.08f)
            val p0 = pt(i, ra)
            val p1 = pt(i + 1, rb)
            val mid = Offset((p0.x + p1.x) / 2f, (p0.y + p1.y) / 2f)
            // Threads pull toward the corner and sag with gravity.
            val ctrl = Offset(mid.x * 0.90f, mid.y * 0.90f + GRAVITY_SAG * (0.6f + ring))
            threads += Triple(p0, ctrl, p1)
            joints += p0
        }
    }
    val glints = List(GLINTS) { joints[rng.nextInt(joints.size)] }
    val dust = List(DUST_CLUMPS) { joints[rng.nextInt(joints.size)] }
    return WebShape(spokes, threads, glints, dust)
}

/**
 * Where the digits sit in the stage's frame pixels: (left, top, right, bottom). The digit crops are
 * the digits' widest extent plus a baked margin (CROP_MARGIN_M, scripts/render_stage.py), so the
 * digits start that margin inside each crop.
 */
internal fun digitBounds(layout: StageLayout): FloatArray {
    val inset = CROP_MARGIN_M * layout.pxPerMetre
    return floatArrayOf(
        layout.cropLeft.left + inset, layout.cropLeft.top + inset,
        layout.cropRight.right - inset, layout.cropLeft.bottom - inset
    )
}

/**
 * Cobwebs on the age numbers: one web in each top outer corner of the digits, and from [DRAPE_FROM_LEVEL]
 * a few sagging strands between them. They are lit by the lamps, so they follow the flicker [lampLevel]
 * and disappear in a blackout. [level] is 0..1 (how many rooms have gone stale).
 */
internal fun DrawScope.drawStageWebs(layout: StageLayout, fit: Fit, level: Float, lampLevel: Float) {
    if (level <= 0f || lampLevel <= 0f) return
    val b = digitBounds(layout)
    val k = fit.scale
    val radius = CORNER_RADIUS_PX * (MIN_RADIUS_SHARE + (1f - MIN_RADIUS_SHARE) * level) * k
    val lightColor = Color(WEB_COLOR)

    fun draw(corner: Offset, mirror: Float) {
        fun map(p: Offset) = Offset(corner.x + p.x * radius * mirror, corner.y + p.y * radius)
        shape.spokes.forEach { (a, z) ->
            drawLine(lightColor.copy(alpha = SPOKE_ALPHA * lampLevel), map(a), map(z), SPOKE_PX * k, StrokeCap.Round)
        }
        val path = Path()
        shape.threads.forEach { (p0, c, p1) ->
            val a = map(p0)
            val m = map(c)
            val z = map(p1)
            path.moveTo(a.x, a.y)
            path.quadraticBezierTo(m.x, m.y, z.x, z.y)
        }
        drawPath(path, lightColor.copy(alpha = THREAD_ALPHA * lampLevel), style = Stroke(THREAD_PX * k, cap = StrokeCap.Round))
        shape.dust.forEach { drawCircle(Color(0xFF8E948F).copy(alpha = DUST_ALPHA * lampLevel), 1.8f * k, map(it)) }
        shape.glints.forEach { drawCircle(Color.White.copy(alpha = GLINT_ALPHA * lampLevel), 1.5f * k, map(it)) }
    }

    val left = Offset(fit.x(b[0]), fit.y(b[1]))
    val right = Offset(fit.x(b[2]), fit.y(b[1]))
    draw(left, 1f)
    draw(right, -1f)

    if (level >= DRAPE_FROM_LEVEL) {
        val span = right.x - left.x
        val rng = Random(SEED + 1)
        repeat(3) { i ->
            val y = left.y + radius * (0.02f + 0.07f * i)
            val sag = span * (0.05f + 0.03f * i) + rng.nextFloat() * radius * 0.04f
            val path = Path().apply {
                moveTo(left.x + radius * 0.7f, y)
                cubicTo(
                    left.x + span * 0.35f, y + sag, left.x + span * 0.65f, y + sag,
                    right.x - radius * 0.7f, y
                )
            }
            drawPath(path, lightColor.copy(alpha = THREAD_ALPHA * lampLevel), style = Stroke(THREAD_PX * k, cap = StrokeCap.Round))
        }
    }
}
