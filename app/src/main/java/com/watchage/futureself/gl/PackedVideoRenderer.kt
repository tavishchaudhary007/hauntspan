package com.watchage.futureself.gl

import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.os.Handler
import android.os.Looper
import android.view.Surface
import com.watchage.futureself.PackedAlpha
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Draws the lab's packed-alpha video (FSV2-3.2) with the person cut out: colour from the left half,
 * alpha from the right half ([PackedAlpha.FRAGMENT]). The picture covers the view (9:16, centred).
 * [onSurface] hands the decoder surface to ExoPlayer on the main thread.
 */
class PackedVideoRenderer(private val onSurface: (Surface) -> Unit) : GLSurfaceView.Renderer {
    private var prog = 0
    private var tex = 0
    private var st: SurfaceTexture? = null
    private var surface: Surface? = null
    private val texM = FloatArray(16)
    @Volatile private var frame = false
    private var vw = 1f; private var vh = 1f
    private val quad: FloatBuffer = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        .apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0) }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        prog = program(VS, PackedAlpha.FRAGMENT)
        val t = IntArray(1); GLES20.glGenTextures(1, t, 0); tex = t[0]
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
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(prog)
        // Cover: scale the 9:16 picture to fill the view.
        val pic = PICTURE_ASPECT; val view = vw / vh
        val sx = if (view > pic) 1f else pic / view
        val sy = if (view > pic) view / pic else 1f
        GLES20.glUniform2f(GLES20.glGetUniformLocation(prog, "uScale"), sx, sy)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(prog, "uTexM"), 1, false, texM, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(prog, "uTex"), 0)
        val a = GLES20.glGetAttribLocation(prog, "aPos")
        GLES20.glEnableVertexAttribArray(a)
        GLES20.glVertexAttribPointer(a, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(a)
    }

    fun release() { surface?.release(); st?.release(); surface = null; st = null }

    companion object {
        const val PICTURE_ASPECT = 720f / 1280f

        private const val VS = """
attribute vec2 aPos; uniform vec2 uScale; varying vec2 vUv;
void main() { gl_Position = vec4(aPos * uScale, 0.0, 1.0); vUv = aPos * 0.5 + 0.5; }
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
