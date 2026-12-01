package com.watchage.futureself

import com.watchage.engine.AgeResult
import com.watchage.network.tools.ToolHabit
import com.watchage.network.tools.ToolRegistry
import java.util.Locale
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.hypot

/** The capture checks before a selfie (spec future-self-call FS-2.2). Pure Kotlin. */
object FaceGuidance {
    const val MAX_ANGLE_DEG = 15.0
    /** Mean frame luma (0..255) below this is too dark. */
    const val MIN_LUMA = 55.0
    /** Eye opening (lid gap / eye width) below this counts as closed. */
    const val MIN_EYE_OPEN = 0.16
    /** Pitch ratio (nose below the eye line, over eye-to-chin) when looking straight ahead. */
    const val PITCH_NEUTRAL = 0.42

    enum class Verdict(val message: String) {
        OK("Hold still. Tap to capture."),
        NO_FACE("Look into the lens. The future can't see you."),
        TOO_DARK("Too dark. Even ghosts need a lamp."),
        TWO_FACES("Two faces? Only one of you gets to grow old here."),
        TURNED("Look at me, not the ceiling."),
        EYES_CLOSED("Open your eyes. No sleeping on your future self.")
    }

    /** Yaw in degrees from the nose tip between the cheeks; landmarks are (x, y) pairs. */
    fun yawDeg(p: FloatArray): Double {
        val l = p[2 * 234]; val r = p[2 * 454]; val n = p[2 * 1]
        val span = (r - l).toDouble()
        if (abs(span) < 1e-6) return 90.0
        val ratio = ((n - l) / span - 0.5) * 2.0
        return Math.toDegrees(asin(ratio.coerceIn(-1.0, 1.0)))
    }

    /** Pitch in degrees from where the nose tip sits between the eye line and the chin. */
    fun pitchDeg(p: FloatArray): Double {
        val eyeY = (p[2 * 33 + 1] + p[2 * 263 + 1]) / 2.0
        val span = p[2 * 152 + 1] - eyeY
        if (abs(span) < 1e-6) return 90.0
        val ratio = (p[2 * 1 + 1] - eyeY) / span
        return Math.toDegrees(asin(((ratio - PITCH_NEUTRAL) * 2.2).coerceIn(-1.0, 1.0)))
    }

    /** Mean of both eyes' lid gap over eye width. */
    fun eyeOpen(p: FloatArray): Double {
        fun d(a: Int, b: Int) = hypot((p[2 * a] - p[2 * b]).toDouble(), (p[2 * a + 1] - p[2 * b + 1]).toDouble())
        val left = d(159, 145) / d(33, 133).coerceAtLeast(1e-6)
        val right = d(386, 374) / d(362, 263).coerceAtLeast(1e-6)
        return (left + right) / 2.0
    }

    /** [faces]: landmark arrays of every face found; [luma]: mean frame brightness. */
    fun check(faces: List<FloatArray>, luma: Double): Verdict = when {
        luma < MIN_LUMA -> Verdict.TOO_DARK
        faces.isEmpty() -> Verdict.NO_FACE
        faces.size > 1 -> Verdict.TWO_FACES
        abs(yawDeg(faces[0])) > MAX_ANGLE_DEG || abs(pitchDeg(faces[0])) > MAX_ANGLE_DEG -> Verdict.TURNED
        eyeOpen(faces[0]) < MIN_EYE_OPEN -> Verdict.EYES_CLOSED
        else -> Verdict.OK
    }
}

/**
 * Offline lines for the chips (FS-7.1): built only from engine numbers, spoken with TextToSpeech.
 */
object OfflineLines {
    private fun f1(v: Double) = String.format(Locale.US, "%.1f", v)

    fun line(chip: String, look: TimelineLook, result: AgeResult.Computed, registry: ToolRegistry): String {
        val worst = result.perMetricYears.entries.filter { it.value > 0.05 }.sortedByDescending { it.value }
        fun name(key: String) = ToolHabit.forMetric(key)?.label?.lowercase() ?: key.replace('_', ' ')
        val step = registry.steps().firstOrNull()
        val age = String.format(Locale.US, "%.0f", look.age)
        return when (chip) {
            LivePrompts.CHIPS[0] -> worst.firstOrNull()?.let { "I'm $age now. Mostly it was ${name(it.key)}. It added ${f1(it.value)} years to us." }
                ?: "I'm $age now. Honestly, you did most things right. No habit added a year."
            LivePrompts.CHIPS[1] -> step?.takeIf { it.yearsSaved > 0.05 }?.let { "Start with ${it.habit.stepText}. It saves us ${f1(it.yearsSaved)} years. Begin this week." }
                ?: "Keep doing what you do. Every habit is on target."
            LivePrompts.CHIPS[2] -> if (look.timeline == Timeline.FIXED && look.yearsSaved > 0.05) "It was worth it. That one change gave us ${f1(look.yearsSaved)} years back."
                else step?.let { "It would be. ${it.habit.stepText} is worth ${f1(it.yearsSaved)} years." } ?: "Ask me again when there's more data."
            else -> worst.getOrNull(1)?.let { "I wish you'd stopped neglecting ${name(it.key)}. That cost ${f1(it.value)} years." }
                ?: worst.firstOrNull()?.let { "I wish you'd fixed ${name(it.key)} sooner. That cost ${f1(it.value)} years." }
                ?: "Nothing. You left me in good shape."
        }
    }
}
