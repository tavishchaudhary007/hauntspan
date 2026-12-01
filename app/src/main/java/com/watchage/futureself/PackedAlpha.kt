package com.watchage.futureself

/** An axis-aligned box in pixels (or any one unit). */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    fun intersects(o: Box): Boolean = left < o.right && o.left < right && top < o.bottom && o.top < bottom
}

/**
 * The lab's packed-alpha video (FSV2-3.2): a frame of width 2W. The colour picture is the left half,
 * the matte (white = person) the right half. The shader and this maths agree.
 */
object PackedAlpha {
    const val FEATHER_PX = 3

    fun packedWidth(w: Int): Int = 2 * w

    /** The texture x of the colour pixel [u] (0..1 across the picture) and of its matte. */
    fun colorU(u: Float): Float = u * 0.5f
    fun matteU(u: Float): Float = 0.5f + u * 0.5f

    /** Premultiplied output colour: rgb x matte, with the matte as alpha. */
    fun unpack(r: Float, g: Float, b: Float, matte: Float): FloatArray {
        val m = matte.coerceIn(0f, 1f)
        return floatArrayOf(r * m, g * m, b * m, m)
    }

    /** The same formula as [unpack], as GLSL for the TextureView renderer. */
    const val FRAGMENT = """#extension GL_OES_EGL_image_external : require
precision mediump float;
uniform samplerExternalOES uTex;
uniform mat4 uTexM;
varying vec2 vUv;
void main() {
    vec2 cu = (uTexM * vec4(vUv.x * 0.5, vUv.y, 0.0, 1.0)).xy;
    vec2 mu = (uTexM * vec4(0.5 + vUv.x * 0.5, vUv.y, 0.0, 1.0)).xy;
    vec3 c = texture2D(uTex, cu).rgb;
    float m = clamp(texture2D(uTex, mu).r, 0.0, 1.0);
    gl_FragColor = vec4(c * m, m);
}
"""

    /**
     * The bounding box of the person: every matte pixel above [threshold] (0..1), in picture pixels.
     * [matte] holds one value per pixel, row by row. Null when nobody is there.
     */
    fun personBox(matte: FloatArray, w: Int, h: Int, threshold: Float = 0.5f): Box? {
        var l = w; var t = h; var r = -1; var b = -1
        for (y in 0 until h) for (x in 0 until w) {
            if (matte[y * w + x] >= threshold) { if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > b) b = y }
        }
        return if (r < 0) null else Box(l.toFloat(), t.toFloat(), (r + 1).toFloat(), (b + 1).toFloat())
    }
}
