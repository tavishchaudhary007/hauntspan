package com.watchage.futureself

/**
 * MediaPipe's canonical face mesh (`assets/aging/canonical_face_model.obj`, Apache 2.0), as used by
 * the aging renderer (spec future-self-call FS-3.1). Pure Kotlin.
 *
 * In the obj, `v` and `vt` lines are separate lists and each face entry is `vertex/uv`, so the UV of a
 * vertex comes from the faces, not from the line order. [uv] holds (u, v) per vertex; [triangles]
 * holds 0-based vertex indices, three per triangle.
 */
class FaceMesh(val vertexCount: Int, val uv: FloatArray, val triangles: IntArray) {
    val triangleCount: Int get() = triangles.size / 3

    /** Pixel position in a texture of [size] pixels: x = u * size, y = (1 - v) * size. */
    fun texturePixel(vertex: Int, size: Int): Pair<Float, Float> =
        uv[2 * vertex] * size to (1f - uv[2 * vertex + 1]) * size

    companion object {
        const val VERTICES = 468

        fun parse(text: String): FaceMesh {
            val vts = ArrayList<FloatArray>()
            var vCount = 0
            val faces = ArrayList<IntArray>()        // v0, t0, v1, t1, v2, t2 (1-based)
            text.lineSequence().forEach { raw ->
                val line = raw.trim()
                when {
                    line.startsWith("v ") -> vCount++
                    line.startsWith("vt ") -> {
                        val p = line.split(Regex("\\s+"))
                        vts += floatArrayOf(p[1].toFloat(), p[2].toFloat())
                    }
                    line.startsWith("f ") -> {
                        val p = line.split(Regex("\\s+")).drop(1)
                        require(p.size == 3) { "only triangles are supported: $line" }
                        faces += IntArray(6) { i ->
                            val pair = p[i / 2].split("/")
                            require(pair.size >= 2 && pair[1].isNotEmpty()) { "face entry without a uv: $line" }
                            pair[i % 2].toInt()
                        }
                    }
                }
            }
            val uv = FloatArray(vCount * 2) { Float.NaN }
            val tris = IntArray(faces.size * 3)
            faces.forEachIndexed { k, f ->
                for (c in 0 until 3) {
                    val v = f[2 * c] - 1
                    val t = f[2 * c + 1] - 1
                    require(v in 0 until vCount && t in vts.indices) { "face index out of range" }
                    tris[3 * k + c] = v
                    if (uv[2 * v].isNaN()) { uv[2 * v] = vts[t][0]; uv[2 * v + 1] = vts[t][1] }
                }
            }
            return FaceMesh(vCount, uv, tris)
        }
    }
}

/**
 * Landmark index groups of the 468-point face mesh used for warps, blinks, lip sync and the skin
 * grade (FS-3.2, FS-3.4, FS-4). Indices follow MediaPipe's face mesh topology.
 */
object FaceRegions {
    /** Upper and lower eyelid pairs: the upper lid moves onto the lower one to blink. */
    val BLINK_PAIRS = intArrayOf(
        159, 145, 158, 153, 160, 144, 157, 154, 161, 163,
        386, 374, 385, 380, 387, 373, 384, 381, 388, 390
    )
    val UPPER_LIDS: IntArray = IntArray(BLINK_PAIRS.size / 2) { BLINK_PAIRS[2 * it] }
    val JOWLS = intArrayOf(138, 135, 169, 170, 140, 171, 136, 172, 367, 364, 394, 395, 369, 396, 365, 397)
    val UNDER_EYES = intArrayOf(111, 117, 118, 119, 120, 121, 340, 346, 347, 348, 349, 350)
    val MOUTH_CORNERS = intArrayOf(61, 146, 291, 375, 57, 287)
    val UPPER_LIP_OUTER = intArrayOf(0, 37, 39, 267, 269)
    val LOWER_LIP_OUTER = intArrayOf(17, 84, 181, 314, 405)
    /** Lower lip and chin: move down as the jaw opens. */
    val JAW = intArrayOf(
        14, 87, 178, 88, 95, 317, 402, 318, 324, 17, 84, 181, 91, 146, 314, 405, 321, 375,
        18, 200, 199, 175, 152, 83, 313, 201, 421, 32, 262, 148, 377, 176, 400
    )
    /** How far each jaw vertex follows the jaw: lips 1, chin a little less. */
    val CHIN = intArrayOf(18, 200, 199, 175, 152, 83, 313, 201, 421, 32, 262, 148, 377, 176, 400)
    /** Inner lip contour, in order around the mouth (dark mouth interior when the jaw opens). */
    val INNER_LIPS = intArrayOf(78, 191, 80, 81, 82, 13, 312, 311, 310, 415, 308, 324, 318, 402, 317, 14, 87, 178, 88, 95)
    /** Lip corners for widening and rounding. */
    val LIP_CORNERS = intArrayOf(61, 291, 78, 308)
    /** Not graded as skin: eyes, brows and lips. */
    val NOT_SKIN: Set<Int> = (
        intArrayOf(33, 7, 163, 144, 145, 153, 154, 155, 133, 173, 157, 158, 159, 160, 161, 246,
            263, 249, 390, 373, 374, 380, 381, 382, 362, 398, 384, 385, 386, 387, 388, 466,
            70, 63, 105, 66, 107, 55, 65, 52, 53, 46, 300, 293, 334, 296, 336, 285, 295, 282, 283, 276,
            61, 146, 91, 181, 84, 17, 314, 405, 321, 375, 291, 185, 40, 39, 37, 0, 267, 269, 270, 409,
            78, 95, 88, 178, 87, 14, 317, 402, 318, 324, 308, 191, 80, 81, 82, 13, 312, 311, 310, 415)
        ).toSet()
    /** Face oval: kept still by warps and faded at the edge, so the face blends into the photo. */
    val OVAL = intArrayOf(
        10, 338, 297, 332, 284, 251, 389, 356, 454, 323, 361, 288, 397, 365, 379, 378, 400, 377,
        152, 148, 176, 149, 150, 136, 172, 58, 132, 93, 234, 127, 162, 21, 54, 103, 67, 109
    )
    /** Top of the forehead and the chin: face height for warp sizes. */
    const val TOP = 10
    const val BOTTOM = 152
}
