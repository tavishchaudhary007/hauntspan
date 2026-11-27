package com.watchage.portrait

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Seeded paint cracks in unit space (0..1 both ways): random-walk branches that fork now and then.
 * Used by the shader route (cracks over the face) and the frame decay. Pure Kotlin, unit tested.
 */
object Cracks {

    /** One crack: points as x0,y0,x1,y1,... in 0..1, and a relative width (1 = main branch). */
    class Crack(val points: FloatArray, val width: Float)

    /**
     * [count] main cracks starting at random spots inside [area] (left, top, right, bottom in 0..1).
     * Each main crack has 6..12 steps of about [step], turning a little each step, and may fork.
     */
    fun generate(
        seed: Long,
        count: Int,
        step: Float = 0.035f,
        area: FloatArray = floatArrayOf(0f, 0f, 1f, 1f)
    ): List<Crack> {
        val rng = Random(seed)
        val out = ArrayList<Crack>(count * 2)
        repeat(count) {
            val x = area[0] + rng.nextFloat() * (area[2] - area[0])
            val y = area[1] + rng.nextFloat() * (area[3] - area[1])
            val angle = rng.nextFloat() * 2f * PI.toFloat()
            walk(rng, x, y, angle, 6 + rng.nextInt(7), step, 1f, out, depth = 0)
        }
        return out
    }

    private fun walk(
        rng: Random, x0: Float, y0: Float, a0: Float, steps: Int, step: Float, width: Float,
        out: MutableList<Crack>, depth: Int
    ) {
        val pts = FloatArray((steps + 1) * 2)
        var x = x0
        var y = y0
        var a = a0
        pts[0] = x; pts[1] = y
        for (i in 1..steps) {
            a += (rng.nextFloat() - 0.5f) * 1.1f
            val len = step * (0.6f + rng.nextFloat() * 0.8f)
            x = (x + cos(a) * len).coerceIn(0f, 1f)
            y = (y + sin(a) * len).coerceIn(0f, 1f)
            pts[i * 2] = x; pts[i * 2 + 1] = y
            if (depth < 2 && rng.nextFloat() < 0.18f) {
                val side = if (rng.nextBoolean()) 1f else -1f
                walk(rng, x, y, a + side * (0.6f + rng.nextFloat() * 0.6f), 2 + rng.nextInt(4), step * 0.8f, width * 0.6f, out, depth + 1)
            }
        }
        out.add(Crack(pts, width))
    }
}
