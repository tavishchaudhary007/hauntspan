package com.watchage.futureself.gl

import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.os.SystemClock
import com.watchage.futureself.AgingConstants
import com.watchage.futureself.BlinkClock
import com.watchage.futureself.FaceCreases
import com.watchage.futureself.FaceMesh
import com.watchage.futureself.FacePose
import com.watchage.futureself.FaceRegions
import com.watchage.futureself.FaceStill
import com.watchage.futureself.LipSync
import com.watchage.futureself.MeshWarp
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The on-device aging renderer (spec future-self-call FS-3, FS-4; future-self-v2 FSV2-3, FSV2-9).
 *
 * Pass 1 draws the photo with grey hair, cut out by the selfie mask, so the call backdrop shows around
 * the person (premultiplied, clear to transparent). Pass 2 draws the 468-point face mesh at warped
 * positions (sag, blink, jaw) with the skin grade. Pass 3 draws procedural creases (nasolabial folds,
 * marionette lines, crow's feet, forehead lines) anchored to the warped landmarks every frame, as soft
 * multiply shading with a highlight edge. The lips, eyes and nostrils are written to the stencil
 * first, and creases never draw there; each crease vertex also carries the feathered exclusion mask.
 * The mouth interior darkens as the jaw opens.
 */
class AgingRenderer(
    private val face: FaceStill,
    private val mesh: FaceMesh,
    /** The drawn wrinkle, spot and sag textures (the original fallback look, restored on request). */
    private val textures: AgingTextures,
    /** The lip-sync source to read each frame (model audio or offline speech). */
    @Volatile var lipSync: LipSync? = null
) : GLSurfaceView.Renderer {

    // ---------------------------------------------------------------- controls (any thread)
    @Volatile var still = false
    @Volatile var listening = false
    private val targetIntensity = floatArrayOf(0f)
    @Volatile private var fadeFrom = 0f
    @Volatile private var fadeStart = 0L
    @Volatile private var fadeMs = 0L

    /** Moves to a new look over the switch crossfade (instant when [instant] or [still]). */
    fun setLook(intensity: Float, instant: Boolean) {
        fadeFrom = pose.intensity
        targetIntensity[0] = intensity
        fadeMs = if (instant || still) 0L else AgingConstants.CROSSFADE_MS
        fadeStart = SystemClock.uptimeMillis()
    }

    // ---------------------------------------------------------------- state (GL thread)
    private val pose = FacePose()
    private val warp = MeshWarp(face.landmarks)
    private val warped = FloatArray(face.landmarks.size)
    private val blink = BlinkClock(7)
    private val t0 = SystemClock.uptimeMillis()
    private val m = FloatArray(9)
    private var vw = 1f; private var vh = 1f
    private val pw = face.photo.width.toFloat(); private val ph = face.photo.height.toFloat()
    private val fcx: Float; private val fcy: Float; private val fh: Float

    init {
        var sx = 0f; var sy = 0f
        val n = face.landmarks.size / 2
        for (i in 0 until n) { sx += face.landmarks[2 * i]; sy += face.landmarks[2 * i + 1] }
        fcx = sx / n; fcy = sy / n
        fh = (face.landmarks[2 * FaceRegions.BOTTOM + 1] - face.landmarks[2 * FaceRegions.TOP + 1]).coerceAtLeast(1f)
    }

    private var bgProg = 0; private var meshProg = 0; private var darkProg = 0; private var creaseProg = 0
    private val tex = IntArray(6)          // photo, hair, person, sag, spots, wrinkles
    private lateinit var quad: FloatBuffer
    private lateinit var posBuf: FloatBuffer
    private lateinit var staticBuf: FloatBuffer
    private lateinit var faceIdx: ShortBuffer
    private lateinit var mouthIdx: ShortBuffer
    private var faceCount = 0; private var mouthCount = 0
    private val vbo = IntArray(2)
    // Creases: x, y, side (-1..1), weight per vertex. Exclusion fans: x, y.
    private val creaseData = FloatArray(MAX_CREASE_VERTS * 4)
    private lateinit var creaseBuf: FloatBuffer
    private var creaseVerts = 0
    private val fanData = FloatArray(MAX_FAN_VERTS * 2)
    private lateinit var fanBuf: FloatBuffer
    private val fanRanges = ArrayList<IntArray>()

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        bgProg = Shaders.program(Shaders.BG_VS, Shaders.BG_FS)
        meshProg = Shaders.program(Shaders.MESH_VS, Shaders.MESH_FS)
        darkProg = Shaders.program(Shaders.DARK_VS, Shaders.DARK_FS)
        creaseProg = Shaders.program(Shaders.CREASE_VS, Shaders.CREASE_FS)
        GLES30.glGenTextures(6, tex, 0)
        upload(tex[0], face.photo)
        upload(tex[1], face.hairMask ?: Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))
        upload(tex[2], face.personMask ?: Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply { eraseColor(-1) })
        upload(tex[3], textures.sag); upload(tex[4], textures.spots); upload(tex[5], textures.wrinkles)

        quad = floats(floatArrayOf(0f, 0f, pw, 0f, 0f, ph, pw, ph))
        val n = mesh.vertexCount
        // Static per vertex: orig x, y, u, v, skin, edge, underEye.
        val skin = BooleanArray(n) { it !in FaceRegions.NOT_SKIN }
        val oval = BooleanArray(n).also { o -> FaceRegions.OVAL.forEach { o[it] = true } }
        val under = BooleanArray(n).also { o -> FaceRegions.UNDER_EYES.forEach { o[it] = true } }
        staticBuf = floats(FloatArray(n * 7) { i ->
            val v = i / 7
            when (i % 7) {
                0 -> face.landmarks[2 * v]; 1 -> face.landmarks[2 * v + 1]
                2 -> mesh.uv[2 * v]; 3 -> mesh.uv[2 * v + 1]
                4 -> if (skin[v]) 1f else 0f
                5 -> if (oval[v]) 0f else 1f
                else -> if (under[v]) 1f else 0f
            }
        })
        posBuf = floats(FloatArray(n * 2))
        creaseBuf = floats(creaseData)
        fanBuf = floats(fanData)
        // Split triangles: mouth interior (all three on the inner lips) vs the rest.
        val inner = FaceRegions.INNER_LIPS.toSet()
        val mouth = ArrayList<Short>(); val rest = ArrayList<Short>()
        for (k in 0 until mesh.triangleCount) {
            val a = mesh.triangles[3 * k]; val b = mesh.triangles[3 * k + 1]; val c = mesh.triangles[3 * k + 2]
            val dst = if (a in inner && b in inner && c in inner) mouth else rest
            dst += a.toShort(); dst += b.toShort(); dst += c.toShort()
        }
        faceIdx = shorts(rest.toShortArray()); faceCount = rest.size
        mouthIdx = shorts(mouth.toShortArray()); mouthCount = mouth.size

        GLES30.glGenBuffers(2, vbo, 0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo[0])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, n * 2 * 4, null, GLES30.GL_DYNAMIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo[1])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, n * 7 * 4, staticBuf, GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
        vw = width.toFloat(); vh = height.toFloat()
        // No zoom, nobody cut off (spec future-self-backdrops-v2 BD-1.1 to 1.3).
        frame = com.watchage.futureself.CallFraming.fallback(pw, ph, vw, vh, com.watchage.futureself.CallFraming.headBox(face.landmarks, pw))
    }

    /** Photo px to view px; set when the surface size is known. */
    @Volatile var frame: com.watchage.futureself.CallFraming.Frame? = null
        private set

    override fun onDrawFrame(gl: GL10?) {
        val now = SystemClock.uptimeMillis()
        val t = now - t0
        val f = if (fadeMs <= 0) 1f else ((now - fadeStart).toFloat() / fadeMs).coerceIn(0f, 1f)
        val e = f * f * (3 - 2 * f)
        pose.intensity = fadeFrom + (targetIntensity[0] - fadeFrom) * e
        val ls = lipSync
        pose.mouthOpen = ls?.open ?: 0f
        pose.mouthWidth = ls?.width ?: 0.5f
        if (still) { pose.blink = 0f; pose.sway = 0f; pose.breath = 0f; pose.nod = 0f; pose.flicker = 1f }
        else {
            pose.blink = blink.at(t)
            pose.sway = (sin(t / 2300.0) * 0.6 + sin(t / 3700.0) * 0.4).toFloat()
            pose.breath = (0.5 + 0.5 * sin(t / 4000.0 * 2 * Math.PI)).toFloat()
            pose.nod = if (listening) (0.5 * (1 - cos(t / 700.0 * 2 * Math.PI))).toFloat() else 0f
            pose.flicker = 1f      // the person is drawn steady: no candle flicker (BD-1.6)
        }
        warp.apply(pose, warped)
        matrix()

        GLES30.glClearStencil(0)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_STENCIL_BUFFER_BIT)
        drawBackground()
        drawMesh()
        // Procedural creases are off: the original drawn textures are back (user request).
        if (pose.mouthOpen > 0.02f && mouthCount > 0) drawMouth()
    }

    /**
     * Photo px -> NDC: the framed photo (no zoom, BD-1), with a slight sway, breathing and nod about the face.
     */
    private fun matrix() {
        val fr = frame ?: com.watchage.futureself.CallFraming.Frame(0f, 0f, minOf(vw / pw, vh / ph), true)
        val s = fr.scale
        val ang = Math.toRadians(1.2 * pose.sway).toFloat()
        val sc = 1f + 0.006f * pose.breath
        val c = cos(ang) * sc; val sn = sin(ang) * sc
        val ty = 0.008f * fh * pose.nod
        val kx = 2f / vw; val ky = -2f / vh
        // q = fc + R(p - fc) + (0, ty); view = frame.left/top + s q; ndc = view * k - 1 (y flipped).
        val ox = fcx - (c * fcx - sn * fcy)
        val oy = fcy - (sn * fcx + c * fcy) + ty
        m[0] = s * c * kx; m[1] = s * sn * ky; m[2] = 0f
        m[3] = -s * sn * kx; m[4] = s * c * ky; m[5] = 0f
        m[6] = (fr.left + s * ox) * kx - 1f; m[7] = (fr.top + s * oy) * ky + 1f; m[8] = 1f
    }

    private fun drawBackground() {
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glUseProgram(bgProg)
        GLES30.glUniformMatrix3fv(GLES30.glGetUniformLocation(bgProg, "uM"), 1, false, m, 0)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(bgProg, "uPhotoSize"), pw, ph)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(bgProg, "uI"), pose.intensity)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(bgProg, "uFlicker"), pose.flicker)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(bgProg, "uHasHair"), if (face.hairMask != null) 1f else 0f)
        bind(bgProg, "uPhoto", 0, tex[0]); bind(bgProg, "uHair", 1, tex[1]); bind(bgProg, "uPerson", 2, tex[2])
        val a = GLES30.glGetAttribLocation(bgProg, "aPos")
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glEnableVertexAttribArray(a)
        GLES30.glVertexAttribPointer(a, 2, GLES30.GL_FLOAT, false, 0, quad)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(a)
    }

    private fun uploadWarped() {
        posBuf.position(0); posBuf.put(warped); posBuf.position(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo[0])
        GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, 0, warped.size * 4, posBuf)
    }

    private fun drawMesh() {
        uploadWarped()
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        val p = meshProg
        GLES30.glUseProgram(p)
        GLES30.glUniformMatrix3fv(GLES30.glGetUniformLocation(p, "uM"), 1, false, m, 0)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(p, "uPhotoSize"), pw, ph)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(p, "uTexel"), 1f / pw, 1f / ph)
        bind(p, "uSag", 2, tex[3]); bind(p, "uSpots", 3, tex[4]); bind(p, "uWrinkles", 4, tex[5])
        GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "uI"), pose.intensity)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "uFlicker"), pose.flicker)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "uBlink"), pose.blink)
        bind(p, "uPhoto", 0, tex[0])
        val aPos = GLES30.glGetAttribLocation(p, "aPos")
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo[0])
        GLES30.glEnableVertexAttribArray(aPos)
        GLES30.glVertexAttribPointer(aPos, 2, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo[1])
        val names = arrayOf("aOrig", "aUv", "aSkin", "aEdge", "aUnder")
        val sizes = intArrayOf(2, 2, 1, 1, 1)
        val offs = intArrayOf(0, 2, 4, 5, 6)
        val locs = IntArray(5)
        for (k in 0 until 5) {
            locs[k] = GLES30.glGetAttribLocation(p, names[k])
            if (locs[k] >= 0) {
                GLES30.glEnableVertexAttribArray(locs[k])
                GLES30.glVertexAttribPointer(locs[k], sizes[k], GLES30.GL_FLOAT, false, 7 * 4, offs[k] * 4)
            }
        }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, faceCount, GLES30.GL_UNSIGNED_SHORT, faceIdx)
        GLES30.glDisableVertexAttribArray(aPos)
        for (l in locs) if (l >= 0) GLES30.glDisableVertexAttribArray(l)
    }

    // ---------------------------------------------------------------- creases (FSV2-9)

    /** Builds this frame's crease strips and exclusion fans from the warped landmarks. */
    private fun buildCreases(): FaceCreases {
        val fc = FaceCreases(warped)
        // Exclusion fans (centroid + loop), one range per loop.
        fanRanges.clear()
        var k = 0
        for (loop in fc.exclusions) {
            val n = loop.size / 2
            if (k + (n + 2) * 2 > fanData.size) break
            var cx = 0f; var cy = 0f
            for (i in 0 until n) { cx += loop[2 * i]; cy += loop[2 * i + 1] }
            cx /= n; cy /= n
            val start = k / 2
            fanData[k++] = cx; fanData[k++] = cy
            for (i in 0..n) { fanData[k++] = loop[2 * (i % n)]; fanData[k++] = loop[2 * (i % n) + 1] }
            fanRanges += intArrayOf(start, n + 2)
        }
        fanBuf.position(0); fanBuf.put(fanData, 0, k); fanBuf.position(0)

        // Crease strips: each polyline is subdivided and turned into quads (two triangles per piece).
        val h = fc.faceHeight
        var v = 0
        fun push(x: Float, y: Float, side: Float, w: Float) {
            if (v + 4 > creaseData.size) return
            creaseData[v++] = x; creaseData[v++] = y; creaseData[v++] = side; creaseData[v++] = w
        }
        for (c in fc.creases()) {
            val half = h * when (c.kind) {
                FaceCreases.Kind.NASOLABIAL -> 0.014f; FaceCreases.Kind.MARIONETTE -> 0.011f
                FaceCreases.Kind.CROWS_FEET -> 0.006f; FaceCreases.Kind.FOREHEAD -> 0.006f
            }
            val depth = when (c.kind) {
                FaceCreases.Kind.NASOLABIAL -> 1f; FaceCreases.Kind.MARIONETTE -> 0.85f
                FaceCreases.Kind.CROWS_FEET -> 0.7f; FaceCreases.Kind.FOREHEAD -> 0.55f
            }
            val pts = c.points
            val samples = ArrayList<FloatArray>()
            for (s in 0 until pts.size - 1) {
                val (ax, ay) = pts[s]; val (bx, by) = pts[s + 1]
                for (q in 0 until SUBDIV) { val tt = q / SUBDIV.toFloat(); samples += floatArrayOf(ax + (bx - ax) * tt, ay + (by - ay) * tt) }
            }
            samples += floatArrayOf(pts.last().first, pts.last().second)
            val count = samples.size
            for (i in 0 until count - 1) {
                val a = samples[i]; val b = samples[i + 1]
                val dx = b[0] - a[0]; val dy = b[1] - a[1]
                val len = hypot(dx, dy).coerceAtLeast(1e-3f)
                val nx = -dy / len; val ny = dx / len
                // Taper both ends, and multiply by the feathered exclusion mask at each point.
                fun taper(j: Int) = sin(Math.PI * (j.toDouble() / (count - 1))).toFloat().coerceIn(0f, 1f)
                val wa = depth * taper(i); val wb = depth * taper(i + 1)
                val a0x = a[0] - nx * half; val a0y = a[1] - ny * half; val a1x = a[0] + nx * half; val a1y = a[1] + ny * half
                val b0x = b[0] - nx * half; val b0y = b[1] - ny * half; val b1x = b[0] + nx * half; val b1y = b[1] + ny * half
                val ma0 = fc.mask(a0x, a0y); val ma1 = fc.mask(a1x, a1y); val mb0 = fc.mask(b0x, b0y); val mb1 = fc.mask(b1x, b1y)
                push(a0x, a0y, -1f, wa * ma0); push(a1x, a1y, 1f, wa * ma1); push(b0x, b0y, -1f, wb * mb0)
                push(a1x, a1y, 1f, wa * ma1); push(b1x, b1y, 1f, wb * mb1); push(b0x, b0y, -1f, wb * mb0)
            }
        }
        creaseVerts = v / 4
        creaseBuf.position(0); creaseBuf.put(creaseData, 0, v); creaseBuf.position(0)
        return fc
    }

    private fun drawCreases() {
        buildCreases()
        // 1. Lips, eyes and nostrils into the stencil (no colour).
        GLES30.glEnable(GLES30.GL_STENCIL_TEST)
        GLES30.glColorMask(false, false, false, false)
        GLES30.glStencilFunc(GLES30.GL_ALWAYS, 1, 0xFF)
        GLES30.glStencilOp(GLES30.GL_KEEP, GLES30.GL_KEEP, GLES30.GL_REPLACE)
        GLES30.glUseProgram(darkProg)
        GLES30.glUniformMatrix3fv(GLES30.glGetUniformLocation(darkProg, "uM"), 1, false, m, 0)
        GLES30.glUniform4f(GLES30.glGetUniformLocation(darkProg, "uColor"), 0f, 0f, 0f, 0f)
        val fa = GLES30.glGetAttribLocation(darkProg, "aPos")
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glEnableVertexAttribArray(fa)
        GLES30.glVertexAttribPointer(fa, 2, GLES30.GL_FLOAT, false, 0, fanBuf)
        for (r in fanRanges) GLES30.glDrawArrays(GLES30.GL_TRIANGLE_FAN, r[0], r[1])
        GLES30.glDisableVertexAttribArray(fa)
        GLES30.glColorMask(true, true, true, true)

        // 2. Creases only where the stencil is 0.
        GLES30.glStencilFunc(GLES30.GL_NOTEQUAL, 1, 0xFF)
        GLES30.glStencilOp(GLES30.GL_KEEP, GLES30.GL_KEEP, GLES30.GL_KEEP)
        val p = creaseProg
        GLES30.glUseProgram(p)
        GLES30.glUniformMatrix3fv(GLES30.glGetUniformLocation(p, "uM"), 1, false, m, 0)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "uI"), pose.intensity)
        val aPos = GLES30.glGetAttribLocation(p, "aPos"); val aSide = GLES30.glGetAttribLocation(p, "aSide"); val aW = GLES30.glGetAttribLocation(p, "aW")
        creaseBuf.position(0)
        GLES30.glEnableVertexAttribArray(aPos); GLES30.glVertexAttribPointer(aPos, 2, GLES30.GL_FLOAT, false, 16, creaseBuf)
        creaseBuf.position(2)
        GLES30.glEnableVertexAttribArray(aSide); GLES30.glVertexAttribPointer(aSide, 1, GLES30.GL_FLOAT, false, 16, creaseBuf)
        creaseBuf.position(3)
        GLES30.glEnableVertexAttribArray(aW); GLES30.glVertexAttribPointer(aW, 1, GLES30.GL_FLOAT, false, 16, creaseBuf)
        creaseBuf.position(0)
        GLES30.glEnable(GLES30.GL_BLEND)
        // Pass A: soft multiply shading (keeps the destination alpha).
        GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "uPass"), 0f)
        GLES30.glBlendFuncSeparate(GLES30.GL_ZERO, GLES30.GL_SRC_COLOR, GLES30.GL_ZERO, GLES30.GL_ONE)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, creaseVerts)
        // Pass B: a faint highlight on the lit edge, only where the person is (destination alpha).
        GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "uPass"), 1f)
        GLES30.glBlendFuncSeparate(GLES30.GL_DST_ALPHA, GLES30.GL_ONE, GLES30.GL_ZERO, GLES30.GL_ONE)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, creaseVerts)
        GLES30.glDisableVertexAttribArray(aPos); GLES30.glDisableVertexAttribArray(aSide); GLES30.glDisableVertexAttribArray(aW)
        GLES30.glDisable(GLES30.GL_STENCIL_TEST)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
    }

    private fun drawMouth() {
        val p = darkProg
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glUseProgram(p)
        GLES30.glUniformMatrix3fv(GLES30.glGetUniformLocation(p, "uM"), 1, false, m, 0)
        val a = (pose.mouthOpen * 3f).coerceAtMost(0.92f)
        GLES30.glUniform4f(GLES30.glGetUniformLocation(p, "uColor"), 0.09f * a, 0.025f * a, 0.035f * a, a)
        val at = GLES30.glGetAttribLocation(p, "aPos")
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo[0])
        GLES30.glEnableVertexAttribArray(at)
        GLES30.glVertexAttribPointer(at, 2, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, mouthCount, GLES30.GL_UNSIGNED_SHORT, mouthIdx)
        GLES30.glDisableVertexAttribArray(at)
    }

    private fun bind(p: Int, name: String, unit: Int, id: Int) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(p, name), unit)
    }

    private fun upload(id: Int, b: Bitmap) {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        // getPixels returns straight (not premultiplied) ARGB.
        val w = b.width; val h = b.height
        val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
        val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        for (c in px) { buf.put((c shr 16).toByte()); buf.put((c shr 8).toByte()); buf.put(c.toByte()); buf.put((c ushr 24).toByte()) }
        buf.position(0)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, w, h, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
    }

    private fun floats(a: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a); position(0) }

    private fun shorts(a: ShortArray): ShortBuffer =
        ByteBuffer.allocateDirect(a.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer().apply { put(a); position(0) }

    private companion object {
        const val SUBDIV = 8
        const val MAX_CREASE_VERTS = 2048
        const val MAX_FAN_VERTS = 256
    }
}

private object Shaders {
    fun program(vs: String, fs: String): Int {
        fun sh(type: Int, src: String): Int {
            val s = GLES30.glCreateShader(type)
            GLES30.glShaderSource(s, src); GLES30.glCompileShader(s)
            val ok = IntArray(1); GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "shader: " + GLES30.glGetShaderInfoLog(s) }
            return s
        }
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, sh(GLES30.GL_VERTEX_SHADER, vs)); GLES30.glAttachShader(p, sh(GLES30.GL_FRAGMENT_SHADER, fs))
        GLES30.glLinkProgram(p)
        val ok = IntArray(1); GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "link: " + GLES30.glGetProgramInfoLog(p) }
        return p
    }

    const val BG_VS = """#version 300 es
in vec2 aPos; uniform mat3 uM; uniform vec2 uPhotoSize; out vec2 vTex;
void main() { vec3 p = uM * vec3(aPos, 1.0); gl_Position = vec4(p.xy, 0.0, 1.0); vTex = aPos / uPhotoSize; }"""

    // Grey hair (FS-3.3) and the person cut-out (FSV2-3): premultiplied by the selfie mask.
    const val BG_FS = """#version 300 es
precision mediump float;
in vec2 vTex; out vec4 o;
uniform sampler2D uPhoto; uniform sampler2D uHair; uniform sampler2D uPerson; uniform float uI; uniform float uFlicker; uniform float uHasHair;
void main() {
  vec3 c = texture(uPhoto, vTex).rgb;
  float m = uHasHair * texture(uHair, vTex).r;
  float g = dot(c, vec3(0.299, 0.587, 0.114));
  vec3 silver = clamp(mix(vec3(g), vec3(0.80, 0.81, 0.85), 0.45) * (0.7 + 0.5 * g) + 0.14, 0.0, 1.0);
  c = mix(c, silver, m * uI * 0.85);
  // The captured photo with its own background (BD-1): opaque inside the photo; the view clears to transparent
  // around it, so the blurred letterbox fill shows in any bars.
  o = vec4(c * uFlicker, 1.0);
}"""

    const val MESH_VS = """#version 300 es
in vec2 aPos; in vec2 aOrig; in vec2 aUv; in float aSkin; in float aEdge; in float aUnder;
uniform mat3 uM; uniform vec2 uPhotoSize;
out vec2 vPhoto; out vec2 vUv; out float vSkin; out float vEdge; out float vUnder;
void main() {
  vec3 p = uM * vec3(aPos, 1.0); gl_Position = vec4(p.xy, 0.0, 1.0);
  vPhoto = aOrig / uPhotoSize;
  vUv = vec2(aUv.x, 1.0 - aUv.y);   // texture pixel y = (1 - v) * 1024
  vSkin = aSkin; vEdge = aEdge; vUnder = aUnder;
}"""

    // The original look (FS-3): sag shading, age spots, sharpened wrinkles, then the skin grade.
    const val MESH_FS = """#version 300 es
precision highp float;
in vec2 vPhoto; in vec2 vUv; in float vSkin; in float vEdge; in float vUnder; out vec4 o;
uniform sampler2D uPhoto; uniform sampler2D uSag; uniform sampler2D uSpots; uniform sampler2D uWrinkles;
uniform float uI; uniform float uFlicker; uniform float uBlink; uniform vec2 uTexel;
void main() {
  vec3 c = texture(uPhoto, vPhoto).rgb;
  float skin = clamp(vSkin, 0.0, 1.0);
  if (uI > 0.0) {
    vec4 sag = texture(uSag, vUv);
    c *= mix(vec3(1.0), sag.rgb, sag.a * uI);
    vec4 sp = texture(uSpots, vUv);
    c = mix(c, c * sp.rgb, sp.a * uI);
    vec2 tx = vec2(1.5 / 1024.0);
    vec4 w = texture(uWrinkles, vUv);
    vec4 b = (texture(uWrinkles, vUv + vec2(tx.x, 0.0)) + texture(uWrinkles, vUv - vec2(tx.x, 0.0))
            + texture(uWrinkles, vUv + vec2(0.0, tx.y)) + texture(uWrinkles, vUv - vec2(0.0, tx.y))) * 0.25;
    vec4 wsh = clamp(w + (w - b) * 0.6, 0.0, 1.0);
    c = mix(c, c * wsh.rgb, wsh.a * uI);
    float g = dot(c, vec3(0.299, 0.587, 0.114));
    vec3 graded = mix(vec3(g), c, 1.0 - 0.28 * uI) + vec3(0.025, 0.008, -0.02) * uI;
    graded = (graded - 0.5) * (1.0 - 0.14 * uI) + 0.5;
    c = mix(c, graded, skin);
  }
  // Closed lids read a little darker than an open eye.
  c *= 1.0 - 0.18 * uBlink * (1.0 - skin);
  float a = smoothstep(0.0, 1.0, vEdge);
  o = vec4(clamp(c, 0.0, 1.0) * uFlicker * a, a);
}"""

    const val DARK_VS = """#version 300 es
in vec2 aPos; uniform mat3 uM;
void main() { vec3 p = uM * vec3(aPos, 1.0); gl_Position = vec4(p.xy, 0.0, 1.0); }"""

    const val DARK_FS = """#version 300 es
precision mediump float;
uniform vec4 uColor; out vec4 o;
void main() { o = uColor; }"""

    const val CREASE_VS = """#version 300 es
in vec2 aPos; in float aSide; in float aW; uniform mat3 uM; out float vSide; out float vW;
void main() { vec3 p = uM * vec3(aPos, 1.0); gl_Position = vec4(p.xy, 0.0, 1.0); vSide = aSide; vW = aW; }"""

    // Pass 0: multiply (1 - soft valley). Pass 1: a faint warm highlight on the upper edge.
    const val CREASE_FS = """#version 300 es
precision mediump float;
in float vSide; in float vW; out vec4 o; uniform float uI; uniform float uPass;
void main() {
  float w = clamp(vW, 0.0, 1.0) * uI;
  if (uPass < 0.5) {
    float valley = exp(-pow(vSide * 1.8, 2.0));
    o = vec4(vec3(1.0 - 0.34 * w * valley), 1.0);
  } else {
    float edge = smoothstep(0.35, 0.75, vSide) * (1.0 - smoothstep(0.75, 1.0, vSide));
    o = vec4(vec3(1.0, 0.93, 0.85) * 0.07 * w * edge, 0.0);
  }
}"""
}

/** The original drawn aging textures from assets/aging (wrinkles, spots, sag shading), straight alpha. */
class AgingTextures(val wrinkles: Bitmap, val spots: Bitmap, val sag: Bitmap) {
    companion object {
        fun load(assets: android.content.res.AssetManager): AgingTextures {
            fun b(n: String): Bitmap = assets.open("aging/$n").use {
                android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inPremultiplied = false })!!
            }
            return AgingTextures(b("age_wrinkles.png"), b("age_spots.png"), b("age_sag_shading.png"))
        }
    }
}
