package com.watchage.ui.trends.monster

import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Positions for the layered monster art, read from `assets/monster_anchors.json` (spec
 * stitched-monster v3). Every layer shares one canvas of [width] x [height] pixels; all numbers are
 * in those canvas pixels. UI code takes every position from here, never from hard-coded pixels.
 */
data class MonsterAnchors(
    val width: Int,
    val height: Int,
    val layers: List<String>,
    /** left, top, right, bottom */
    val heartBox: FloatArray,
    val heartPivot: FloatArray,
    val lungsBox: FloatArray,
    val lungsPivot: FloatArray,
    val eyeLeft: FloatArray,
    val eyeRight: FloatArray,
    /** Half-width and half-height of the eyelid patch around each eye centre. */
    val eyelidRadius: FloatArray,
    val boltLeftTip: FloatArray,
    val boltRightTip: FloatArray,
    val groundY: Float,
    val feetX: FloatArray,
    val bodyBox: FloatArray,
    /** Per-part mask file, box (left, top, right, bottom) and centroid, keyed by the JSON part name. */
    val partMasks: Map<String, PartMaskInfo> = emptyMap()
) {
    /** The sway pivot: the middle of the feet, on the ground line. */
    val feetPivot: FloatArray get() = floatArrayOf((feetX[0] + feetX[1]) / 2f, groundY)

    /**
     * Where each overlay layer can have pixels, as canvas rectangles, so only that part of the layer
     * is decoded. Grown from the anchors by fractions of their size (no pixel numbers).
     */
    fun heartCrop() = grow(heartBox, 0.12f)
    fun lungsCrop() = grow(lungsBox, 0.08f)
    fun eyelidsCrop(): FloatArray {
        val rx = eyelidRadius[0] * 2f
        val ry = eyelidRadius[1] * 2f
        return clamp(floatArrayOf(eyeLeft[0] - rx, minOf(eyeLeft[1], eyeRight[1]) - ry, eyeRight[0] + rx, maxOf(eyeLeft[1], eyeRight[1]) + ry))
    }
    fun shadowCrop(): FloatArray {
        val span = feetX[1] - feetX[0]
        return clamp(floatArrayOf(feetX[0] - span * 0.15f, groundY - height * 0.04f, feetX[1] + span * 0.15f, height.toFloat()))
    }

    private fun grow(b: FloatArray, f: Float): FloatArray {
        val dx = (b[2] - b[0]) * f
        val dy = (b[3] - b[1]) * f
        return clamp(floatArrayOf(b[0] - dx, b[1] - dy, b[2] + dx, b[3] + dy))
    }

    private fun clamp(r: FloatArray) = floatArrayOf(
        r[0].coerceIn(0f, width.toFloat()), r[1].coerceIn(0f, height.toFloat()),
        r[2].coerceIn(0f, width.toFloat()), r[3].coerceIn(0f, height.toFloat())
    )

    companion object {
        const val ASSET = "monster_anchors.json"

        fun parse(json: String): MonsterAnchors {
            val o = JsonParser.parseString(json).asJsonObject
            val canvas = o.getAsJsonObject("canvas")
            val heart = o.getAsJsonObject("heart")
            val lungs = o.getAsJsonObject("lungs")
            val eyes = o.getAsJsonObject("eyes")
            val bolts = o.getAsJsonObject("neck_bolts")
            val feet = o.getAsJsonObject("feet")
            return MonsterAnchors(
                width = canvas.get("width").asInt,
                height = canvas.get("height").asInt,
                layers = o.getAsJsonArray("layers_bottom_to_top").map { it.asString },
                heartBox = heart.floats("bbox"),
                heartPivot = heart.floats("pivot"),
                lungsBox = lungs.floats("bbox"),
                lungsPivot = lungs.floats("pivot"),
                eyeLeft = eyes.floats("left"),
                eyeRight = eyes.floats("right"),
                eyelidRadius = eyes.floats("eyelid_patch_radius"),
                boltLeftTip = bolts.floats("left_tip"),
                boltRightTip = bolts.floats("right_tip"),
                groundY = feet.get("ground_y").asFloat,
                feetX = feet.floats("x_range"),
                bodyBox = o.floats("body_bbox"),
                partMasks = parseMasks(o)
            )
        }

        private fun parseMasks(o: JsonObject): Map<String, PartMaskInfo> {
            val m = o.getAsJsonObject("part_masks") ?: return emptyMap()
            return m.entrySet().associate { (k, v) ->
                val p = v.asJsonObject
                k to PartMaskInfo(p.get("file").asString, p.floats("bbox"), p.floats("centroid"))
            }
        }

        private fun JsonObject.floats(key: String): FloatArray = getAsJsonArray(key).map { it.asFloat }.toFloatArray()
    }
}

/** One part's mask: file name in the drawables (with .png), canvas box and centroid. */
class PartMaskInfo(val file: String, val bbox: FloatArray, val centroid: FloatArray)
