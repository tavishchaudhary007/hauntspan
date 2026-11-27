package com.watchage.portrait

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * The ornate gothic frame (spec portrait PR-15, design D-13), drawn in code: dark gold moulding,
 * carved bat wings at the top corners, pumpkin vines along the sides, a skull keystone at top
 * centre and a brass nameplate. One bitmap per stage (0..4), transparent in the middle.
 *
 * Decay: 0 polished; 1 light dust; 2 tarnish; 3 verdigris and chipped gilding; 4 a crack through
 * the bottom-right corner. Decay is painted only onto the frame's own pixels (SRC_ATOP).
 */
object FrameArt {

    /** The moulding band, as a share of the frame width; the critters walk along it. */
    const val BAND = 0.06f

    private val GOLD_DARK by lazy { Color.parseColor("#3A2A0E") }
    private val GOLD_MID by lazy { Color.parseColor("#6B5020") }
    private val GOLD_LIGHT by lazy { Color.parseColor("#C8A04A") }

    fun nameplateText(age: String) = "Hauntspan age: $age"

    fun bake(size: Int, stage: Int, age: String): Bitmap {
        val s = size.toFloat()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val polish = when (stage) { 0 -> 1f; 1 -> 0.8f; 2 -> 0.6f; else -> 0.45f }
        moulding(c, s, polish)
        vines(c, s, polish)
        batWing(c, s, left = true, polish = polish)
        batWing(c, s, left = false, polish = polish)
        skull(c, s, polish)
        nameplate(c, s, age, polish)
        decay(c, s, stage)
        return bmp
    }

    private fun goldShader(s: Float, polish: Float): Shader = LinearGradient(
        0f, 0f, s, s,
        intArrayOf(GOLD_MID, GOLD_DARK, lerpColor(GOLD_MID, GOLD_LIGHT, 0.6f * polish), GOLD_DARK, GOLD_MID),
        floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f), Shader.TileMode.CLAMP
    )

    private fun moulding(c: Canvas, s: Float, polish: Float) {
        val b = BAND * s
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = b; shader = goldShader(s, polish) }
        c.drawRect(b / 2f, b / 2f, s - b / 2f, s - b / 2f, p)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        // Carved ridges: dark groove, light lip.
        line.strokeWidth = s * 0.003f
        line.color = Color.argb((110 + 100 * polish).toInt(), 232, 196, 106)
        c.drawRect(b * 0.22f, b * 0.22f, s - b * 0.22f, s - b * 0.22f, line)
        c.drawRect(b * 0.78f, b * 0.78f, s - b * 0.78f, s - b * 0.78f, line)
        line.color = Color.argb(170, 20, 12, 4)
        c.drawRect(b * 0.5f, b * 0.5f, s - b * 0.5f, s - b * 0.5f, line)
        line.strokeWidth = s * 0.004f
        line.color = Color.argb(220, 0, 0, 0)
        c.drawRect(b, b, s - b, s - b, line)
        // Bead row along the moulding.
        val bead = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb((90 + 110 * polish).toInt(), 220, 180, 90) }
        val n = 34
        for (i in 1 until n) {
            val t = i / n.toFloat() * s
            c.drawCircle(t, b * 0.5f, s * 0.0035f, bead)
            c.drawCircle(t, s - b * 0.5f, s * 0.0035f, bead)
            c.drawCircle(b * 0.5f, t, s * 0.0035f, bead)
            c.drawCircle(s - b * 0.5f, t, s * 0.0035f, bead)
        }
    }

    /** Draws [path] as carved gold: a dark shadow, the gold fill, a light edge. */
    private fun carve(c: Canvas, s: Float, path: Path, polish: Float) {
        val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 0, 0, 0) }
        c.save(); c.translate(s * 0.003f, s * 0.004f); c.drawPath(path, shadow); c.restore()
        c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = goldShader(s, polish) })
        c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = s * 0.0022f; color = Color.argb(200, 26, 16, 6) })
        c.save(); c.translate(-s * 0.0012f, -s * 0.0012f)
        c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = s * 0.0012f; color = Color.argb((80 + 120 * polish).toInt(), 240, 210, 130) })
        c.restore()
    }

    /** Bat wing spread from a top corner along the top edge, with a scalloped lower edge and ribs. */
    private fun batWing(c: Canvas, s: Float, left: Boolean, polish: Float) {
        c.save()
        if (!left) { c.scale(-1f, 1f, s / 2f, 0f) }
        val ox = s * 0.035f
        val oy = s * 0.035f
        val span = s * 0.2f
        val drop = s * 0.11f
        val wing = Path().apply {
            moveTo(ox, oy)
            // Top edge out along the frame, up a little to the wing tip.
            quadTo(ox + span * 0.5f, oy - s * 0.02f, ox + span, oy + s * 0.005f)
            // Scalloped trailing edge back to the corner, three bays.
            quadTo(ox + span * 0.82f, oy + drop * 0.25f, ox + span * 0.72f, oy + drop * 0.45f)
            quadTo(ox + span * 0.58f, oy + drop * 0.32f, ox + span * 0.45f, oy + drop * 0.62f)
            quadTo(ox + span * 0.3f, oy + drop * 0.45f, ox + span * 0.16f, oy + drop * 0.85f)
            quadTo(ox + span * 0.06f, oy + drop * 0.6f, ox + s * 0.005f, oy + drop)
            close()
        }
        carve(c, s, wing, polish)
        // Wing bones fanning from the corner.
        val bone = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = s * 0.0028f; color = Color.argb(190, 30, 18, 6); strokeCap = Paint.Cap.ROUND }
        c.drawLine(ox, oy, ox + span * 0.72f, oy + drop * 0.45f, bone)
        c.drawLine(ox, oy, ox + span * 0.45f, oy + drop * 0.62f, bone)
        c.drawLine(ox, oy, ox + span * 0.16f, oy + drop * 0.85f, bone)
        // Little body and ears at the corner.
        val body = Path().apply {
            addOval(RectF(ox - s * 0.016f, oy - s * 0.012f, ox + s * 0.016f, oy + s * 0.03f), Path.Direction.CW)
            moveTo(ox - s * 0.012f, oy - s * 0.006f); lineTo(ox - s * 0.009f, oy - s * 0.026f); lineTo(ox - s * 0.003f, oy - s * 0.01f); close()
            moveTo(ox + s * 0.003f, oy - s * 0.01f); lineTo(ox + s * 0.009f, oy - s * 0.026f); lineTo(ox + s * 0.012f, oy - s * 0.006f); close()
        }
        carve(c, s, body, polish)
        c.restore()
    }

    /** Small skull keystone at the top centre. */
    private fun skull(c: Canvas, s: Float, polish: Float) {
        val cx = s / 2f
        val cy = s * 0.034f
        val r = s * 0.034f
        val head = Path().apply {
            addOval(RectF(cx - r, cy - r * 0.95f, cx + r, cy + r * 0.75f), Path.Direction.CW)
            addRoundRect(RectF(cx - r * 0.55f, cy + r * 0.45f, cx + r * 0.55f, cy + r * 1.15f), r * 0.2f, r * 0.2f, Path.Direction.CW)
        }
        // Keystone block behind the skull.
        val block = Path().apply {
            moveTo(cx - r * 1.5f, cy - r * 1.05f); lineTo(cx + r * 1.5f, cy - r * 1.05f)
            lineTo(cx + r * 1.15f, cy + r * 1.55f); lineTo(cx - r * 1.15f, cy + r * 1.55f); close()
        }
        carve(c, s, block, polish * 0.8f)
        carve(c, s, head, polish)
        val dark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(235, 14, 8, 3) }
        c.drawOval(cx - r * 0.62f, cy - r * 0.2f, cx - r * 0.12f, cy + r * 0.32f, dark)
        c.drawOval(cx + r * 0.12f, cy - r * 0.2f, cx + r * 0.62f, cy + r * 0.32f, dark)
        c.drawPath(Path().apply { moveTo(cx, cy + r * 0.36f); lineTo(cx - r * 0.12f, cy + r * 0.58f); lineTo(cx + r * 0.12f, cy + r * 0.58f); close() }, dark)
        val teeth = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = s * 0.0016f; color = Color.argb(200, 14, 8, 3) }
        for (k in -2..2) c.drawLine(cx + k * r * 0.2f, cy + r * 0.78f, cx + k * r * 0.2f, cy + r * 1.08f, teeth)
    }

    /** Pumpkin vines curling down both sides, with leaves, tendrils and a tiny pumpkin each. */
    private fun vines(c: Canvas, s: Float, polish: Float) {
        for (left in booleanArrayOf(true, false)) {
            c.save()
            if (!left) c.scale(-1f, 1f, s / 2f, 0f)
            val rng = Random(if (left) 91 else 92)
            val x0 = s * 0.03f
            val vine = Path()
            vine.moveTo(x0, s * 0.17f)
            var y = s * 0.17f
            var side = 1f
            while (y < s * 0.86f) {
                val ny = y + s * 0.09f
                vine.cubicTo(x0 + side * s * 0.022f, y + s * 0.03f, x0 + side * s * 0.022f, ny - s * 0.03f, x0, ny)
                side = -side
                y = ny
            }
            val stem = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = s * 0.0065f; shader = goldShader(s, polish); strokeCap = Paint.Cap.ROUND }
            val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = s * 0.0095f; color = Color.argb(170, 20, 12, 4); strokeCap = Paint.Cap.ROUND }
            c.drawPath(vine, edge)
            c.drawPath(vine, stem)
            // Leaves and tendrils at each bend.
            var ly = s * 0.215f
            var k = 0
            while (ly < s * 0.84f) {
                val lx = x0 + (if (k % 2 == 0) 1f else -1f) * s * 0.016f
                carve(c, s, leaf(lx, ly, s * 0.022f, if (k % 2 == 0) 0.6f else 2.5f), polish)
                tendril(c, s, lx, ly + s * 0.03f, if (k % 2 == 0) 1f else -1f, rng)
                ly += s * 0.09f
                k++
            }
            // Tiny pumpkin at mid-height.
            val py = s * 0.5f
            val pr = s * 0.016f
            val pumpkin = Path().apply {
                addOval(RectF(x0 - pr * 1.3f, py - pr, x0 + pr * 1.3f, py + pr), Path.Direction.CW)
            }
            carve(c, s, pumpkin, polish)
            val rib = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = s * 0.0016f; color = Color.argb(180, 30, 18, 6) }
            c.drawOval(x0 - pr * 0.5f, py - pr, x0 + pr * 0.5f, py + pr, rib)
            c.restore()
        }
    }

    private fun leaf(x: Float, y: Float, r: Float, angle: Float): Path {
        val path = Path()
        val pts = 5
        for (i in 0..pts * 2) {
            val a = angle - 0.9f + i / (pts * 2f) * 1.8f
            val rr = if (i % 2 == 0) r else r * 0.6f
            val px = x + cos(a) * rr
            val py = y + sin(a) * rr
            if (i == 0) path.moveTo(x, y)
            path.lineTo(px, py)
        }
        path.close()
        return path
    }

    private fun tendril(c: Canvas, s: Float, x: Float, y: Float, dir: Float, rng: Random) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = s * 0.0022f; color = Color.argb(210, 160, 125, 55); strokeCap = Paint.Cap.ROUND }
        val path = Path().apply { moveTo(x, y) }
        var a = (PI / 2).toFloat()
        var r = s * 0.012f
        var cx = x
        var cy = y
        repeat(14) {
            a += dir * 0.55f
            r *= 0.9f
            cx += cos(a) * r * 0.5f
            cy += sin(a) * r * 0.5f
            path.lineTo(cx, cy)
        }
        if (rng.nextBoolean()) c.drawPath(path, p) else c.drawPath(path, p.apply { alpha = 160 })
    }

    /** Brass nameplate, bottom centre, engraved "Hauntspan age: <age>". */
    private fun nameplate(c: Canvas, s: Float, age: String, polish: Float) {
        val w = s * 0.36f
        val h = s * 0.052f
        val cx = s / 2f
        val cy = s - s * 0.032f
        val rect = RectF(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
        val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(160, 0, 0, 0) }
        c.drawRoundRect(RectF(rect.left + s * 0.003f, rect.top + s * 0.004f, rect.right + s * 0.003f, rect.bottom + s * 0.004f), h * 0.25f, h * 0.25f, shadow)
        val brass = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, rect.top, 0f, rect.bottom,
                intArrayOf(lerpColor(Color.parseColor("#8A6A30"), Color.parseColor("#E2C27A"), polish), Color.parseColor("#9A7A3A"), Color.parseColor("#5E4618")),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        }
        c.drawRoundRect(rect, h * 0.25f, h * 0.25f, brass)
        val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = s * 0.0022f; color = Color.argb(220, 40, 26, 8) }
        c.drawRoundRect(rect, h * 0.25f, h * 0.25f, rim)
        // Screws.
        val screw = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(220, 60, 42, 14) }
        c.drawCircle(rect.left + h * 0.4f, cy, h * 0.1f, screw)
        c.drawCircle(rect.right - h * 0.4f, cy, h * 0.1f, screw)
        if (age.isNotEmpty()) drawNameplateText(c, s, age)
    }

    private val textPaint by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.04f
        }
    }

    /**
     * The engraved "Hauntspan age: <age>" on the nameplate, for a frame [s] px wide. Drawn live
     * over the cached frame, so the age (and the demo slider's age) can change without a re-bake.
     */
    fun drawNameplateText(c: Canvas, s: Float, age: String) {
        val h = s * 0.052f
        val cx = s / 2f
        val cy = s - s * 0.032f
        val text = textPaint
        text.textSize = h * 0.5f
        val label = nameplateText(age)
        val base = cy - (text.descent() + text.ascent()) / 2f
        text.color = Color.argb(140, 255, 236, 180); c.drawText(label, cx + s * 0.0012f, base + s * 0.0012f, text)
        text.color = Color.argb(235, 34, 22, 6); c.drawText(label, cx, base, text)
    }

    // ---------------------------------------------------------------- Decay (PR-15.2)

    private fun decay(c: Canvas, s: Float, stage: Int) {
        if (stage <= 0) return
        val atop = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
        val rng = Random(97)
        // 1+: light dust specks.
        val dust = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = atop; color = Color.argb(if (stage == 1) 70 else 100, 205, 195, 175) }
        repeat(if (stage == 1) 260 else 380) {
            val (x, y) = onFrame(rng, s)
            c.drawCircle(x, y, s * (0.0012f + rng.nextFloat() * 0.002f), dust)
        }
        // 2+: tarnish, dark brown over the gold, patchy.
        if (stage >= 2) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = atop }
            p.color = Color.argb(if (stage == 2) 60 else 85, 40, 26, 12)
            c.drawRect(0f, 0f, s, s, p)
            repeat(28) {
                val (x, y) = onFrame(rng, s)
                val r = s * (0.02f + rng.nextFloat() * 0.04f)
                p.shader = RadialGradient(x, y, r, Color.argb(90, 30, 20, 10), Color.TRANSPARENT, Shader.TileMode.CLAMP)
                c.drawCircle(x, y, r, p)
            }
        }
        // 3+: verdigris and chipped gilding.
        if (stage >= 3) {
            val v = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = atop }
            repeat(if (stage == 3) 26 else 36) {
                val (x, y) = onFrame(rng, s)
                val r = s * (0.012f + rng.nextFloat() * 0.03f)
                v.shader = RadialGradient(x, y, r, intArrayOf(Color.argb(170, 70, 140, 118), Color.argb(90, 60, 120, 100), Color.TRANSPARENT), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
                c.drawCircle(x, y, r, v)
            }
            val chip = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = atop; color = Color.argb(230, 26, 18, 10) }
            val path = Path()
            repeat(if (stage == 3) 30 else 44) {
                val (x, y) = onFrame(rng, s)
                val r = s * (0.003f + rng.nextFloat() * 0.006f)
                path.reset()
                for (k in 0 until 5) {
                    val a = k / 5f * 2f * PI.toFloat()
                    val rr = r * (0.6f + rng.nextFloat() * 0.6f)
                    if (k == 0) path.moveTo(x + cos(a) * rr, y + sin(a) * rr) else path.lineTo(x + cos(a) * rr, y + sin(a) * rr)
                }
                path.close()
                c.drawPath(path, chip)
            }
        }
        // 4: a crack through the bottom-right corner.
        if (stage >= 4) {
            val crack = Path().apply {
                moveTo(s * 0.86f, s)
                lineTo(s * 0.885f, s * 0.975f); lineTo(s * 0.9f, s * 0.968f); lineTo(s * 0.925f, s * 0.95f)
                lineTo(s * 0.94f, s * 0.945f); lineTo(s * 0.958f, s * 0.92f); lineTo(s * 0.975f, s * 0.905f); lineTo(s, s * 0.88f)
            }
            val dark = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = s * 0.006f; color = Color.argb(250, 8, 5, 2); strokeJoin = Paint.Join.ROUND; xfermode = atop }
            val light = Paint(dark).apply { strokeWidth = s * 0.0025f; color = Color.argb(150, 230, 200, 130) }
            c.save(); c.translate(-s * 0.002f, -s * 0.002f); c.drawPath(crack, light); c.restore()
            c.drawPath(crack, dark)
            val branch = Path().apply { moveTo(s * 0.925f, s * 0.95f); lineTo(s * 0.935f, s * 0.97f); lineTo(s * 0.95f, s * 0.985f) }
            c.drawPath(branch, Paint(dark).apply { strokeWidth = s * 0.003f })
        }
    }

    /** A random point on the frame band (or its ornaments near the edge). */
    private fun onFrame(rng: Random, s: Float): Pair<Float, Float> {
        val t = rng.nextFloat() * s
        val d = rng.nextFloat() * s * (BAND + 0.02f)
        return when (rng.nextInt(4)) {
            0 -> t to d
            1 -> s - d to t
            2 -> t to s - d
            else -> d to t
        }
    }

    private fun lerpColor(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        return Color.argb(
            (Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * k).toInt(),
            (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt()
        )
    }
}
