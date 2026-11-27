package com.watchage.portrait

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * The haunted parlour behind the person (spec portrait PR-14, design D-11), drawn in code: no
 * image files, no third-party art. All positions are in picture space (0..1 of the picture
 * inside the frame).
 *
 * - [bakeRoom]: wall, window and side table with the pumpkin, for one background stage (0..3).
 *   Baked at half size and drawn scaled up, so it looks softer than the person, and 20% darker.
 * - [bakeGlow]: the pumpkin's glow (carved face lit, warm halo), drawn live with the flicker.
 * - [bakeMist]: one wide soft mist strip that drifts sideways.
 */
object ParlourArt {

    const val MAX_STAGE = 3

    /** Background stage from the person's (fractional) stage: one behind, never past 3 (PR-14.4). */
    fun stageFor(personStage: Float): Float = (personStage - 1f).coerceIn(0f, MAX_STAGE.toFloat())

    /** Glow strength for the background stage (weaker at 3). */
    fun glowFactor(bgStage: Float): Float {
        val f = floatArrayOf(1f, 1f, 0.9f, 0.65f)
        val c = bgStage.coerceIn(0f, 3f)
        val lo = c.toInt().coerceAtMost(2)
        return f[lo] + (f[lo + 1] - f[lo]) * (c - lo)
    }

    // Palette (PR-14.1).
    // Lazy, so the pure helpers above can be unit tested without Android.
    private val WALL_TOP by lazy { Color.parseColor("#29182E") }
    private val WALL_LOW by lazy { Color.parseColor("#492A34") }
    private val GLOW by lazy { Color.parseColor("#AD532F") }

    // Layout in picture space.
    private val WINDOW by lazy { RectF(0.05f, 0.07f, 0.33f, 0.70f) }  // arch top = top + half width
    private const val DADO_Y = 0.76f
    private const val TABLE_TOP = 0.74f
    val PUMPKIN_X = 0.835f
    val PUMPKIN_Y = 0.665f
    const val PUMPKIN_R = 0.065f

    fun bakeRoom(size: Int, stage: Int): Bitmap {
        val s = size.toFloat()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        wall(c, s, stage)
        window(c, s, stage)
        table(c, s)
        pumpkin(c, s)
        // 20% darker than the person, so the face reads first (PR-14.5).
        val dark = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        Canvas(dark).drawBitmap(bmp, 0f, 0f, Paint().apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setScale(0.8f, 0.8f, 0.8f, 1f) })
        })
        bmp.recycle()
        return dark
    }

    // ---------------------------------------------------------------- Wall

    private fun wall(c: Canvas, s: Float, stage: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, s * DADO_Y, WALL_TOP, WALL_LOW, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, s, s * DADO_Y, p)
        // Damask wallpaper: low-contrast fleurs on a grid, every other row shifted.
        val fleur = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(26, 210, 170, 200) }
        val step = 0.11f
        var row = 0
        var y = 0.05f
        while (y < DADO_Y) {
            var x = if (row % 2 == 0) 0.03f else 0.03f + step / 2f
            while (x < 1.05f) { drawFleur(c, x * s, y * s, step * 0.38f * s, fleur); x += step }
            y += step * 0.9f; row++
        }
        // Wainscot and dado rail.
        p.shader = LinearGradient(0f, s * DADO_Y, 0f, s, Color.parseColor("#2A1820"), Color.parseColor("#120A0E"), Shader.TileMode.CLAMP)
        c.drawRect(0f, s * DADO_Y, s, s, p)
        p.shader = null
        p.color = Color.parseColor("#3A2228"); c.drawRect(0f, s * (DADO_Y - 0.008f), s, s * (DADO_Y + 0.012f), p)
        p.color = Color.argb(60, 255, 200, 170); c.drawRect(0f, s * (DADO_Y - 0.008f), s, s * (DADO_Y - 0.004f), p)
        // Wainscot panels.
        val panel = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = s * 0.004f; color = Color.argb(70, 0, 0, 0) }
        var px = 0.03f
        while (px < 1f) { c.drawRect(px * s, (DADO_Y + 0.05f) * s, (px + 0.2f) * s, 0.97f * s, panel); px += 0.24f }
        // Moonlight spill on the wall right of the window.
        p.shader = RadialGradient(s * 0.3f, s * 0.35f, s * 0.42f, Color.argb(40, 150, 160, 210), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, s, s * DADO_Y, p)
        p.shader = null

        if (stage >= 1) stains(c, s, stage)
        if (stage >= 3) peeling(c, s)
    }

    private fun drawFleur(c: Canvas, x: Float, y: Float, r: Float, p: Paint) {
        val path = Path()
        path.moveTo(x, y - r)
        path.cubicTo(x + r * 0.7f, y - r * 0.6f, x + r * 0.5f, y + r * 0.1f, x, y + r * 0.2f)
        path.cubicTo(x - r * 0.5f, y + r * 0.1f, x - r * 0.7f, y - r * 0.6f, x, y - r)
        path.moveTo(x, y + r * 0.2f)
        path.cubicTo(x + r * 0.9f, y + r * 0.1f, x + r, y + r * 0.8f, x + r * 0.3f, y + r)
        path.cubicTo(x + r * 0.5f, y + r * 0.6f, x + r * 0.3f, y + r * 0.4f, x, y + r * 0.45f)
        path.cubicTo(x - r * 0.3f, y + r * 0.4f, x - r * 0.5f, y + r * 0.6f, x - r * 0.3f, y + r)
        path.cubicTo(x - r, y + r * 0.8f, x - r * 0.9f, y + r * 0.1f, x, y + r * 0.2f)
        c.drawPath(path, p)
    }

    /** Faint stains (1); damp stains with tide lines (2+). */
    private fun stains(c: Canvas, s: Float, stage: Int) {
        val rng = Random(61)
        val n = if (stage == 1) 5 else 9
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        repeat(n) {
            val x = s * (0.05f + rng.nextFloat() * 0.9f)
            val y = s * (0.04f + rng.nextFloat() * 0.65f)
            val r = s * (0.04f + rng.nextFloat() * 0.07f)
            val a = if (stage == 1) 34 else 60
            p.shader = RadialGradient(x, y, r, intArrayOf(Color.argb(a, 70, 45, 30), Color.argb(a / 2, 60, 40, 30), Color.TRANSPARENT), floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(x, y, r, p)
            if (stage >= 2) {
                ring.strokeWidth = s * 0.003f
                ring.color = Color.argb(55, 95, 70, 45)
                c.drawOval(x - r * 0.85f, y - r * 0.7f, x + r * 0.85f, y + r * 0.75f, ring)
            }
        }
        if (stage >= 2) {
            // Damp running down from the ceiling.
            repeat(4) {
                val x = s * (0.4f + rng.nextFloat() * 0.55f)
                p.shader = LinearGradient(x, 0f, x, s * 0.35f, Color.argb(55, 60, 45, 35), Color.TRANSPARENT, Shader.TileMode.CLAMP)
                c.drawRect(x - s * 0.02f, 0f, x + s * 0.02f, s * 0.35f, p)
            }
        }
        p.shader = null
    }

    /** Peeling wallpaper strips curling down, pale backs and soft shadows (3). */
    private fun peeling(c: Canvas, s: Float) {
        val rng = Random(67)
        val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(90, 0, 0, 0) }
        val back = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#6E5258") }
        val bare = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#3A2A26") }
        val spots = listOf(0.42f to 0.04f, 0.9f to 0.08f, 0.58f to 0.42f, 0.95f to 0.4f)
        for ((sx, sy) in spots) {
            val x = sx * s
            val y = sy * s
            val w = s * (0.06f + rng.nextFloat() * 0.05f)
            val h = s * (0.1f + rng.nextFloat() * 0.1f)
            c.drawRect(x, y, x + w, y + h, bare)
            val curl = Path().apply {
                moveTo(x, y + h)
                cubicTo(x + w * 0.2f, y + h + w * 0.5f, x + w * 0.8f, y + h + w * 0.55f, x + w, y + h)
                lineTo(x + w, y + h * 0.7f)
                cubicTo(x + w * 0.7f, y + h * 0.9f, x + w * 0.3f, y + h * 0.9f, x, y + h * 0.7f)
                close()
            }
            c.save(); c.translate(s * 0.006f, s * 0.008f); c.drawPath(curl, shadow); c.restore()
            c.drawPath(curl, back)
        }
    }

    // ---------------------------------------------------------------- Window

    private fun archPath(r: RectF, s: Float, inset: Float = 0f): Path {
        val l = (r.left + inset) * s
        val rt = (r.right - inset) * s
        val half = (rt - l) / 2f
        val top = (r.top + inset) * s + half
        val bottom = (r.bottom - inset) * s
        return Path().apply {
            moveTo(l, bottom)
            lineTo(l, top)
            arcTo(RectF(l, top - half, rt, top + half), 180f, 180f)
            lineTo(rt, bottom)
            close()
        }
    }

    private fun window(c: Canvas, s: Float, stage: Int) {
        val outer = archPath(WINDOW, s)
        val glass = archPath(WINDOW, s, 0.018f)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        // Frame.
        p.color = Color.parseColor("#1A0E14"); c.drawPath(outer, p)
        // Night sky.
        c.save()
        c.clipPath(glass)
        p.shader = LinearGradient(0f, WINDOW.top * s, 0f, WINDOW.bottom * s, Color.parseColor("#1B1A36"), Color.parseColor("#2C2244"), Shader.TileMode.CLAMP)
        c.drawRect(WINDOW.left * s, WINDOW.top * s, WINDOW.right * s, WINDOW.bottom * s, p)
        // Moon with halo.
        val mx = s * 0.235f
        val my = s * 0.2f
        p.shader = RadialGradient(mx, my, s * 0.14f, Color.argb(110, 220, 220, 240), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawCircle(mx, my, s * 0.14f, p)
        p.shader = null
        p.color = Color.parseColor("#E8E2CC"); c.drawCircle(mx, my, s * 0.042f, p)
        p.color = Color.argb(50, 150, 140, 120); c.drawCircle(mx - s * 0.012f, my - s * 0.008f, s * 0.01f, p); c.drawCircle(mx + s * 0.014f, my + s * 0.012f, s * 0.007f, p)
        // Bare branches from the lower left.
        val branch = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.parseColor("#09060C"); strokeCap = Paint.Cap.ROUND }
        val rng = Random(71)
        branchOf(c, branch, rng, WINDOW.left * s - s * 0.02f, WINDOW.bottom * s, -1.2f, s * 0.2f, s * 0.018f, 0)
        branchOf(c, branch, rng, WINDOW.right * s + s * 0.01f, WINDOW.bottom * s - s * 0.12f, -2.3f, s * 0.14f, s * 0.012f, 0)
        c.restore()
        // Mullions.
        p.color = Color.parseColor("#1A0E14")
        val midX = (WINDOW.left + WINDOW.right) / 2f * s
        c.drawRect(midX - s * 0.006f, WINDOW.top * s, midX + s * 0.006f, WINDOW.bottom * s, p)
        val bars = floatArrayOf(0.33f, 0.52f)
        for (b in bars) c.drawRect(WINDOW.left * s, b * s - s * 0.005f, WINDOW.right * s, b * s + s * 0.005f, p)
        // Sill.
        p.color = Color.parseColor("#2A1820"); c.drawRect((WINDOW.left - 0.015f) * s, WINDOW.bottom * s, (WINDOW.right + 0.015f) * s, (WINDOW.bottom + 0.02f) * s, p)
        p.color = Color.argb(60, 200, 200, 230); c.drawRect((WINDOW.left - 0.015f) * s, WINDOW.bottom * s, (WINDOW.right + 0.015f) * s, (WINDOW.bottom + 0.004f) * s, p)

        if (stage >= 2) crackedPane(c, s, midX)
        if (stage >= 3) windowWeb(c, s)
    }

    private fun branchOf(c: Canvas, p: Paint, rng: Random, x: Float, y: Float, a: Float, len: Float, width: Float, depth: Int) {
        if (depth > 5 || len < 4f) return
        val x2 = x + cos(a) * len
        val y2 = y + sin(a) * len
        p.strokeWidth = width
        c.drawLine(x, y, x2, y2, p)
        val n = if (depth < 2) 2 else 1 + rng.nextInt(2)
        repeat(n) {
            val na = a + (rng.nextFloat() - 0.5f) * 1.3f
            branchOf(c, p, rng, x2, y2, na, len * (0.55f + rng.nextFloat() * 0.2f), width * 0.62f, depth + 1)
        }
    }

    /** One cracked pane (2+): crack lines from a point, lower right pane. */
    private fun crackedPane(c: Canvas, s: Float, midX: Float) {
        val cx = midX + s * 0.06f
        val cy = s * 0.6f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = s * 0.0025f; color = Color.argb(150, 210, 210, 230) }
        val rng = Random(73)
        c.save()
        c.clipRect(midX + s * 0.006f, s * 0.525f, WINDOW.right * s - s * 0.018f, WINDOW.bottom * s)
        repeat(8) { k ->
            val a = k / 8f * 2f * PI.toFloat() + rng.nextFloat() * 0.4f
            var x = cx
            var y = cy
            val path = Path().apply { moveTo(x, y) }
            repeat(4) {
                x += cos(a + (rng.nextFloat() - 0.5f) * 0.5f) * s * 0.03f
                y += sin(a + (rng.nextFloat() - 0.5f) * 0.5f) * s * 0.03f
                path.lineTo(x, y)
            }
            c.drawPath(path, p)
        }
        c.drawCircle(cx, cy, s * 0.012f, p)
        c.restore()
    }

    /** Cobweb in the window's top-left pane corner (3). */
    private fun windowWeb(c: Canvas, s: Float) {
        val ox = (WINDOW.left + 0.018f) * s
        val oy = 0.335f * s
        val r = s * 0.09f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = s * 0.0018f; color = Color.argb(120, 225, 225, 230) }
        val spokes = 5
        for (k in 0..spokes) {
            val a = -(k / spokes.toFloat()) * (PI / 2).toFloat()
            c.drawLine(ox, oy, ox + cos(a) * r, oy + sin(a) * r, p)
        }
        for (ring in 1..4) {
            val rr = r * ring / 4.5f
            val path = Path()
            for (k in 0..spokes) {
                val a = -(k / spokes.toFloat()) * (PI / 2).toFloat()
                val x = ox + cos(a) * rr
                val y = oy + sin(a) * rr
                if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            c.drawPath(path, p)
        }
    }

    // ---------------------------------------------------------------- Table and pumpkin

    private fun table(c: Canvas, s: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.parseColor("#1C0F10")
        c.drawRect(s * 0.73f, s * TABLE_TOP, s * 0.95f, s * (TABLE_TOP + 0.025f), p)
        c.drawRect(s * 0.75f, s * (TABLE_TOP + 0.025f), s * 0.765f, s * 0.98f, p)
        c.drawRect(s * 0.915f, s * (TABLE_TOP + 0.025f), s * 0.93f, s * 0.98f, p)
        p.color = Color.argb(70, 255, 170, 120)
        c.drawRect(s * 0.73f, s * TABLE_TOP, s * 0.95f, s * (TABLE_TOP + 0.004f), p)
    }

    private fun pumpkin(c: Canvas, s: Float) {
        val cx = PUMPKIN_X * s
        val cy = PUMPKIN_Y * s
        val r = PUMPKIN_R * s
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        // Ribs: overlapping ovals, darker at the sides.
        val ribs = floatArrayOf(-0.62f, -0.3f, 0.3f, 0.62f, 0f)
        for (o in ribs) {
            val w = if (o == 0f) r * 0.75f else r * 0.6f
            p.shader = RadialGradient(cx + o * r, cy - r * 0.2f, r * 1.1f, Color.parseColor("#C8642A"), Color.parseColor("#5A2410"), Shader.TileMode.CLAMP)
            c.drawOval(cx + o * r - w, cy - r * 0.82f, cx + o * r + w, cy + r * 0.82f, p)
        }
        p.shader = null
        // Stem.
        p.color = Color.parseColor("#3A2A14")
        c.drawRect(cx - r * 0.08f, cy - r * 1.05f, cx + r * 0.1f, cy - r * 0.75f, p)
        // Carved face, dark (the glow layer lights it).
        p.color = Color.parseColor("#1A0804")
        c.drawPath(face(cx, cy, r), p)
    }

    /** The carved eyes, nose and grin. */
    fun face(cx: Float, cy: Float, r: Float): Path = Path().apply {
        // Eyes.
        moveTo(cx - r * 0.5f, cy - r * 0.12f); lineTo(cx - r * 0.3f, cy - r * 0.42f); lineTo(cx - r * 0.12f, cy - r * 0.12f); close()
        moveTo(cx + r * 0.12f, cy - r * 0.12f); lineTo(cx + r * 0.3f, cy - r * 0.42f); lineTo(cx + r * 0.5f, cy - r * 0.12f); close()
        // Nose.
        moveTo(cx - r * 0.07f, cy + r * 0.05f); lineTo(cx, cy - r * 0.08f); lineTo(cx + r * 0.07f, cy + r * 0.05f); close()
        // Grin with two teeth.
        moveTo(cx - r * 0.55f, cy + r * 0.2f)
        quadTo(cx, cy + r * 0.72f, cx + r * 0.55f, cy + r * 0.2f)
        lineTo(cx + r * 0.3f, cy + r * 0.3f); lineTo(cx + r * 0.22f, cy + r * 0.2f); lineTo(cx + r * 0.1f, cy + r * 0.34f)
        lineTo(cx - r * 0.1f, cy + r * 0.34f); lineTo(cx - r * 0.22f, cy + r * 0.2f); lineTo(cx - r * 0.3f, cy + r * 0.3f)
        close()
    }

    /** Pumpkin glow layer: lit face and a warm halo on the wall and table (drawn with the flicker). */
    fun bakeGlow(size: Int): Bitmap {
        val s = size.toFloat()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = PUMPKIN_X * s
        val cy = PUMPKIN_Y * s
        val r = PUMPKIN_R * s
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = RadialGradient(cx, cy, r * 4.2f, intArrayOf(Color.argb(120, Color.red(GLOW), Color.green(GLOW), Color.blue(GLOW)), Color.argb(40, Color.red(GLOW), Color.green(GLOW), Color.blue(GLOW)), Color.TRANSPARENT), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r * 4.2f, p)
        p.shader = RadialGradient(cx, cy, r * 0.7f, Color.parseColor("#FFD27A"), Color.parseColor("#E07A2A"), Shader.TileMode.CLAMP)
        c.drawPath(face(cx, cy, r), p)
        return bmp
    }

    /** A wide soft mist strip (2 x size wide, 0.3 x size tall), seamless left to right. */
    fun bakeMist(size: Int): Bitmap {
        val w = size * 2
        val h = (size * 0.3f).toInt().coerceAtLeast(8)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val rng = Random(79)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        repeat(26) {
            val x = rng.nextFloat() * w
            val y = h * (0.35f + rng.nextFloat() * 0.4f)
            val r = h * (0.35f + rng.nextFloat() * 0.5f)
            val a = 40 + rng.nextInt(40)
            p.shader = RadialGradient(0f, 0f, r, Color.argb(a, 200, 190, 215), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            // Draw at x and wrapped copies so the strip tiles without a seam.
            for (dx in floatArrayOf(-w.toFloat(), 0f, w.toFloat())) {
                c.save(); c.translate(x + dx, y); c.drawCircle(0f, 0f, r, p); c.restore()
            }
        }
        return bmp
    }
}
