package com.watchage.futureself.gl

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLSurfaceView
import android.view.TextureView

/**
 * A see-through GL view (spec future-self-v2 FSV2-3): a [TextureView] with its own GL ES 3 thread,
 * RGBA8888 with an 8-bit stencil. Unlike a SurfaceView it blends with the Compose layers behind it, so
 * the light-ray backdrop and the pumpkin show around the person. Renderers draw premultiplied colour
 * and clear to transparent.
 */
class GlTextureView(context: Context, private val renderer: GLSurfaceView.Renderer) : TextureView(context), TextureView.SurfaceTextureListener {
    private var thread: GlThread? = null

    init {
        isOpaque = false
        surfaceTextureListener = this
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
        thread = GlThread(st, renderer).also { it.resize(w, h); it.start() }
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) { thread?.resize(w, h) }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        thread?.quit(); thread = null
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit

    fun onPause() { thread?.paused = true }
    fun onResume() { thread?.paused = false }

    private class GlThread(private val st: SurfaceTexture, private val renderer: GLSurfaceView.Renderer) : Thread("gl-texture-view") {
        @Volatile var paused = false
        @Volatile private var running = true
        @Volatile private var w = 0
        @Volatile private var h = 0
        @Volatile private var sizeChanged = true

        fun resize(width: Int, height: Int) { w = width; h = height; sizeChanged = true }
        fun quit() { running = false; join(500) }

        override fun run() {
            val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val v = IntArray(2); EGL14.eglInitialize(display, v, 0, v, 1)
            val attrs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_STENCIL_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
            if (!EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, n, 0) || n[0] == 0) { EGL14.eglTerminate(display); return }
            val cfg = configs[0]!!
            val ctx: EGLContext = EGL14.eglCreateContext(display, cfg, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
            val surface: EGLSurface = EGL14.eglCreateWindowSurface(display, cfg, st, intArrayOf(EGL14.EGL_NONE), 0)
            EGL14.eglMakeCurrent(display, surface, surface, ctx)
            try {
                renderer.onSurfaceCreated(null, null)
                var last = 0L
                while (running) {
                    if (paused) { sleep(50); continue }
                    if (sizeChanged) { sizeChanged = false; renderer.onSurfaceChanged(null, w, h) }
                    renderer.onDrawFrame(null)
                    EGL14.eglSwapBuffers(display, surface)
                    // About 60 frames a second.
                    val now = System.nanoTime()
                    val wait = 16L - (now - last) / 1_000_000L
                    if (wait > 0) sleep(wait)
                    last = System.nanoTime()
                }
            } catch (_: InterruptedException) {
            } catch (_: RuntimeException) {
                // A shader or driver failure ends this view quietly; the call keeps going.
            } finally {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                EGL14.eglDestroySurface(display, surface)
                EGL14.eglDestroyContext(display, ctx)
                EGL14.eglTerminate(display)
            }
        }
    }
}
