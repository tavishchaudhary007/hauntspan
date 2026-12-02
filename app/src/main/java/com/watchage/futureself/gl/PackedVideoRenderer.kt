package com.watchage.futureself.gl

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.os.Handler
import android.os.Looper
import android.view.Surface
import com.watchage.futureself.EdgeCleanup
import com.watchage.futureself.LightWrap
import com.watchage.futureself.PackedAlpha
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Draws the lab's packed-alpha video (FSV2-3.2) with the person cut out: colour from the left half,
 * alpha from the right half ([PackedAlpha.FRAGMENT]). The picture is fitted into [rect], never cropped.
 * [onSurface] hands the decoder surface to ExoPlayer on the main thread.
 *
 * Real-call realism (RR-3): a Lab colour transfer ([grade]), matte erode and feather, and light wrap from a blurred
 * backdrop ([blur]). All of it is uniforms and one texture set from outside; nothing is allocated per frame.
 */
class PackedVideoRenderer(private val onSurface: (Surface) -> Unit) : GLSurfaceView.Renderer {
    private var prog = 0
    private var tex = 0
    private var blurTex = 0
    private var blurUploaded: Bitmap? = null
    private var st: SurfaceTexture? = null
    private var surface: Surface? = null
    private val texM = FloatArray(16)
    @Volatile private var frame = false
    private var vw = 1f; private var vh = 1f
    /** The picture's rect in view px (left, top, width, height), set from the main thread; null fits it. */
    @Volatile var rect: FloatArray? = null
    /** Unsharp strength, 0 for none; set when the picture is upscaled. */
    @Volatile var sharpen: Float = 0f
    /** RR-3.1: Lab gain (3) then offset (3), from ColorTransfer; null is the identity. Read-only once set. */
    @Volatile var grade: FloatArray? = null
    /** RR-3.2: the blurred backdrop, view-sized (any scale). Uploaded once on the GL thread when it changes; null: no wrap. */
    @Volatile var blur: Bitmap? = null
    private val quad: FloatBuffer = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        .apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0) }

    // Uniform and attribute locations, found once in onSurfaceCreated.
    private var uRect = 0; private var uSharp = 0; private var uTexel = 0; private var uTexM = 0; private var uTex = 0
    private var uGain = 0; private var uOff = 0; private var uLab = 0; private var uLw = 0; private var uView = 0; private var uBlur = 0
    private var aPos = 0

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        prog = program(VS, FS)
        uRect = GLES20.glGetUniformLocation(prog, "uRect"); uSharp = GLES20.glGetUniformLocation(prog, "uSharp")
        uTexel = GLES20.glGetUniformLocation(prog, "uTexel"); uTexM = GLES20.glGetUniformLocation(prog, "uTexM")
        uTex = GLES20.glGetUniformLocation(prog, "uTex"); uGain = GLES20.glGetUniformLocation(prog, "uGain")
        uOff = GLES20.glGetUniformLocation(prog, "uOff"); uLab = GLES20.glGetUniformLocation(prog, "uLab")
        uLw = GLES20.glGetUniformLocation(prog, "uLw"); uView = GLES20.glGetUniformLocation(prog, "uView")
        uBlur = GLES20.glGetUniformLocation(prog, "uBlur"); aPos = GLES20.glGetAttribLocation(prog, "aPos")
        val t = IntArray(2); GLES20.glGenTextures(2, t, 0); tex = t[0]; blurTex = t[1]
        blurUploaded = null                                   // a new context has no blur texture yet
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, blurTex)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val s = SurfaceTexture(tex).apply { setOnFrameAvailableListener { frame = true } }
        st = s
        val sf = Surface(s); surface = sf
        Handler(Looper.getMainLooper()).post { onSurface(sf) }
        android.opengl.Matrix.setIdentityM(texM, 0)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height); vw = width.toFloat(); vh = height.toFloat()
    }

    override fun onDrawFrame(gl: GL10?) {
        val s = st ?: return
        if (frame) { frame = false; runCatching { s.updateTexImage(); s.getTransformMatrix(texM) } }
        // RR-3.2: upload the blurred backdrop once, on this thread, when a new bitmap was handed over.
        val b = blur
        if (b !== blurUploaded) {
            blurUploaded = b
            if (b != null && !b.isRecycled) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, blurTex)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
            }
        }
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(prog)
        // Spec real-call-fixes RC-2: the picture goes into [rect] (view px: left, top, width, height), fitted by
        // CallFraming.labPerson. Without one, the whole picture is fitted, bottom on the view's bottom.
        val r = rect
        val rl: Float; val rt: Float; val rw: Float; val rh: Float
        if (r != null) { rl = r[0]; rt = r[1]; rw = r[2]; rh = r[3] } else {
            val k = minOf(vw / 720f, vh / 1280f); rl = (vw - 720f * k) / 2f; rt = vh - 1280f * k; rw = 720f * k; rh = 1280f * k
        }
        val x0 = -1f + 2f * rl / vw; val x1 = -1f + 2f * (rl + rw) / vw
        val y1 = 1f - 2f * rt / vh; val y0 = 1f - 2f * (rt + rh) / vh
        GLES20.glUniform4f(uRect, x0, y0, x1, y1)
        GLES20.glUniform1f(uSharp, sharpen)
        // One picture pixel in the packed texture (the picture is half the packed width).
        GLES20.glUniform2f(uTexel, 0.5f / 720f, 1f / 1280f)
        GLES20.glUniformMatrix4fv(uTexM, 1, false, texM, 0)
        val g = grade
        if (g != null) { GLES20.glUniform3f(uGain, g[0], g[1], g[2]); GLES20.glUniform3f(uOff, g[3], g[4], g[5]); GLES20.glUniform1f(uLab, 1f) }
        else GLES20.glUniform1f(uLab, 0f)
        GLES20.glUniform1f(uLw, if (b != null && blurUploaded === b) 1f else 0f)
        GLES20.glUniform2f(uView, vw, vh)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, blurTex)
        GLES20.glUniform1i(uBlur, 1)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex)
        GLES20.glUniform1i(uTex, 0)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(aPos)
    }

    fun release() { surface?.release(); st?.release(); surface = null; st = null }

    companion object {
        const val PICTURE_ASPECT = 720f / 1280f

        private const val VS = """
attribute vec2 aPos; uniform vec4 uRect; varying vec2 vUv;
void main() { vUv = aPos * 0.5 + 0.5; gl_Position = vec4(mix(uRect.xy, uRect.zw, vUv), 0.0, 1.0); }
"""

        /**
         * [PackedAlpha.FRAGMENT] plus a light 4-tap unsharp on the colour when [sharpen] is above 0, and the
         * real-call look (RR-3): Lab transfer (same maths as Lab / ColorTransfer), matte erode by
         * [EdgeCleanup.ERODE_PX] and feather by [EdgeCleanup.FEATHER_PX] picture px, and light wrap by the raw
         * (pre-erosion) alpha, weighted like [LightWrap.weight].
         * shortcut: the feather is a 4-tap diagonal average blended with the eroded matte, not a true blur; upgrade
         * if the edge shows stepping.
         */
        private val FS = """#extension GL_OES_EGL_image_external : require
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform samplerExternalOES uTex;
uniform sampler2D uBlur;
uniform mat4 uTexM;
uniform float uSharp;
uniform float uLab;
uniform float uLw;
uniform vec3 uGain;
uniform vec3 uOff;
uniform vec2 uTexel;
uniform vec2 uView;
varying vec2 vUv;
const vec2 PX = vec2(1.0 / 720.0, 1.0 / 1280.0);
const float ERODE = ${EdgeCleanup.ERODE_PX};
const float FEATHER = ${EdgeCleanup.FEATHER_PX};
const float LW_LO = ${LightWrap.ALPHA_LO};
const float LW_HI = ${LightWrap.ALPHA_HI};
const float LW_PEAK = ${LightWrap.PEAK};
vec3 col(vec2 p) { return texture2D(uTex, (uTexM * vec4(p, 0.0, 1.0)).xy).rgb; }
float mt(vec2 u) { return texture2D(uTex, (uTexM * vec4(0.5 + u.x * 0.5, u.y, 0.0, 1.0)).xy).r; }
const mat3 RGB2XYZ = mat3(0.4124564, 0.2126729, 0.0193339, 0.3575761, 0.7151522, 0.1191920, 0.1804375, 0.0721750, 0.9503041);
const mat3 XYZ2RGB = mat3(3.2404542, -0.9692660, 0.0556434, -1.5371385, 1.8760108, -0.2040259, -0.4985314, 0.0415560, 1.0572252);
const vec3 WHITE = vec3(0.95047, 1.0, 1.08883);
vec3 toLinear(vec3 c) { return mix(c / 12.92, pow((c + 0.055) / 1.055, vec3(2.4)), step(vec3(0.04045), c)); }
vec3 toGamma(vec3 c) { return mix(c * 12.92, 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055, step(vec3(0.0031308), c)); }
vec3 labF(vec3 t) { return mix((903.2963 * t + 16.0) / 116.0, pow(t, vec3(1.0 / 3.0)), step(vec3(0.008856), t)); }
vec3 labFInv(vec3 f) { vec3 c = f * f * f; return mix((116.0 * f - 16.0) / 903.2963, c, step(vec3(0.008856), c)); }
vec3 transfer(vec3 c) {
    vec3 f = labF((RGB2XYZ * toLinear(c)) / WHITE);
    vec3 lab = vec3(116.0 * f.y - 16.0, 500.0 * (f.x - f.y), 200.0 * (f.y - f.z));
    lab = lab * uGain + uOff;
    float fy = (lab.x + 16.0) / 116.0;
    vec3 xyz = labFInv(vec3(fy + lab.y / 500.0, fy, fy - lab.z / 200.0)) * WHITE;
    return toGamma(clamp(XYZ2RGB * xyz, 0.0, 1.0));
}
void main() {
    vec2 p = vec2(vUv.x * 0.5, vUv.y);
    vec3 c = col(p);
    if (uSharp > 0.0) {
        vec3 n = col(p + vec2(uTexel.x, 0.0)) + col(p - vec2(uTexel.x, 0.0)) + col(p + vec2(0.0, uTexel.y)) + col(p - vec2(0.0, uTexel.y));
        c = clamp(c + uSharp * (c - n * 0.25), 0.0, 1.0);
    }
    if (uLab > 0.5) c = transfer(c);
    float m0 = clamp(mt(vUv), 0.0, 1.0);
    // RR-3.3: erode (min of the 4 neighbours at ERODE px), then feather (diagonal average at FEATHER px).
    vec2 e = PX * ERODE;
    float a = min(m0, min(min(mt(vUv + vec2(e.x, 0.0)), mt(vUv - vec2(e.x, 0.0))), min(mt(vUv + vec2(0.0, e.y)), mt(vUv - vec2(0.0, e.y)))));
    vec2 f = PX * FEATHER * 0.7071;
    float d = (mt(vUv + f) + mt(vUv - f) + mt(vUv + vec2(f.x, -f.y)) + mt(vUv + vec2(-f.x, f.y))) * 0.25;
    float m = smoothstep(0.0, 1.0, clamp(min(a, 0.5 * a + 0.5 * d), 0.0, 1.0));
    // RR-3.2: the blurred backdrop bleeds into the soft edge, by the raw alpha.
    if (uLw > 0.5) {
        float s = sin(3.14159265 * clamp((m0 - LW_LO) / (LW_HI - LW_LO), 0.0, 1.0));
        float w = LW_PEAK * s * s;
        vec3 bg = texture2D(uBlur, vec2(gl_FragCoord.x / uView.x, 1.0 - gl_FragCoord.y / uView.y)).rgb;
        c = mix(c, bg, w);
    }
    gl_FragColor = vec4(c * m, m);
}
"""

        private fun program(vs: String, fs: String): Int {
            fun sh(type: Int, src: String): Int {
                val s = GLES20.glCreateShader(type); GLES20.glShaderSource(s, src); GLES20.glCompileShader(s)
                val ok = IntArray(1); GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
                check(ok[0] != 0) { "shader: " + GLES20.glGetShaderInfoLog(s) }
                return s
            }
            val p = GLES20.glCreateProgram()
            GLES20.glAttachShader(p, sh(GLES20.GL_VERTEX_SHADER, vs)); GLES20.glAttachShader(p, sh(GLES20.GL_FRAGMENT_SHADER, fs))
            GLES20.glLinkProgram(p)
            return p
        }
    }
}
