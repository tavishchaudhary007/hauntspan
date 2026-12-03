package com.watchage.futureself

import com.watchage.engine.AgeResult
import com.watchage.network.tools.ToolHabit
import com.watchage.network.tools.ToolRegistry
import kotlin.math.max

/** Every aging number in one place (spec future-self-v2 FSV2-2). */
object AgingConstants {
    const val INTENSITY_FROM = 45.0
    const val INTENSITY_SPAN = 40.0
    const val INTENSITY_MIN = 0.15
    const val INTENSITY_MAX = 1.0
    const val MIN_FUTURE_AGE = 70.0
    const val FUTURE_YEARS = 20.0
    /** The looks may differ from the future age by at most this many years. */
    const val LOOKS_CLAMP = 12.0
    /** Sag warp at full intensity, as a share of face height. */
    const val SAG_SHARE = 0.015
    /** Jaw opening at a full envelope, as a share of face height. */
    const val JAW_SHARE = 0.06
    /** Crossfade between the two futures (FSV2-2.8). */
    const val CROSSFADE_MS = 400L
}

/** The two futures. The ids stay "as_is" and "fixed" so lab cache keys and the Worker keep working. */
enum class Timeline(val id: String, val label: String) {
    AS_IS("as_is", "A"),
    FIXED("fixed", "B")
}

/** What one future looks like and how old it is. */
data class TimelineLook(
    val timeline: Timeline,
    /** The age at the call: max(70, real + 20). */
    val age: Double,
    /** age x pace, within +-12 years of [age]. The number on the caption and the pumpkin. */
    val looksAge: Double,
    val intensity: Double,
    /** "Nothing changes", "Fix sleep duration", "Keep this up", "Let sleep duration slip". */
    val title: String,
    /** The habit this future is about, in words, else null. */
    val habit: String? = null,
    /** The step in words ("+30 min sleep"), else null. */
    val fixedStep: String? = null,
    /** True for the worse future: it moves slower, speaks slower and the pumpkin rots. */
    val declining: Boolean = false,
    val yearsSaved: Double = 0.0
) {
    val looksInt: Int get() = Math.round(looksAge).toInt()
    val caption: String get() = "Age ${Math.round(age)} \u00B7 looks $looksInt \u00B7 if today's pace holds"
}

/** Pure maths for the two futures. The equivalent ages come from the engine through [FutureAges]. */
object AgingMath {
    fun smoothstep(x: Double): Double { val t = x.coerceIn(0.0, 1.0); return t * t * (3 - 2 * t) }

    /** Aging intensity from the looks age, always within 0.15..1. */
    fun intensity(looks: Double): Double {
        if (looks.isNaN()) return AgingConstants.INTENSITY_MIN
        return smoothstep((looks - AgingConstants.INTENSITY_FROM) / AgingConstants.INTENSITY_SPAN)
            .coerceIn(AgingConstants.INTENSITY_MIN, AgingConstants.INTENSITY_MAX)
    }

    fun futureAge(real: Double): Double = max(AgingConstants.MIN_FUTURE_AGE, real + AgingConstants.FUTURE_YEARS)

    /** equivalent / real. A bad real age gives 1 (no change). */
    fun pace(equivalent: Double, real: Double): Double =
        if (real <= 0.0 || equivalent.isNaN() || equivalent <= 0.0) 1.0 else equivalent / real

    /** futureAge x pace, with the gap to futureAge clamped to +-12. */
    fun looksAge(real: Double, equivalent: Double): Double {
        val f = futureAge(real)
        val gap = (f * pace(equivalent, real) - f).coerceIn(-AgingConstants.LOOKS_CLAMP, AgingConstants.LOOKS_CLAMP)
        return f + gap
    }

    /** The user is fit when the equivalent age is below the real age. */
    fun fit(real: Double, equivalent: Double): Boolean = equivalent < real

    fun look(timeline: Timeline, real: Double, equivalent: Double, title: String, habit: String?, step: String?, declining: Boolean, saved: Double): TimelineLook {
        val looks = looksAge(real, equivalent)
        return TimelineLook(timeline, futureAge(real), looks, intensity(looks), title, habit, step, declining, saved)
    }

    /**
     * A = today's pace. B = the habit change ([altEquivalent], from what_if). The worse of the two is
     * the declining self; on a tie A is declining unless the user is fit.
     */
    fun build(real: Double, equivalent: Double, altEquivalent: Double, habit: String?, step: String?): Map<Timeline, TimelineLook> {
        val fit = fit(real, equivalent)
        val aWorse = if (equivalent == altEquivalent) !fit else equivalent > altEquivalent
        val a = look(Timeline.AS_IS, real, equivalent, if (fit) "Keep this up" else "Nothing changes", null, null, aWorse, 0.0)
        val bTitle = when {
            habit == null -> if (fit) "Keep this up" else "Nothing changes"
            fit -> "Let $habit slip"
            else -> "Fix $habit"
        }
        val saved = if (fit) 0.0 else max(0.0, equivalent - altEquivalent)
        val b = look(Timeline.FIXED, real, altEquivalent, bTitle, habit, step, !aWorse && equivalent != altEquivalent, saved)
        return mapOf(Timeline.AS_IS to a, Timeline.FIXED to b)
    }

    /** "N years apart" between the two looks (end card). */
    fun yearsApart(a: TimelineLook, b: TimelineLook): Int = Math.round(Math.abs(a.looksAge - b.looksAge)).toInt()
}

/** The two futures from the engine, through the ghost-doctor-tools [ToolRegistry]. */
object FutureAges {
    private const val SLIP_MAX_STEPS = 60

    /** Today's futures and what they were computed from. */
    class Today(val chronological: Double, val registry: ToolRegistry, val result: AgeResult.Computed, val looks: Map<Timeline, TimelineLook>)

    /**
     * The one place that turns the stored snapshots into today's futures: the Future Self screen and the background lab
     * build (spec lab-call-phone-cache PC-9.1) both call it, so they get the same looks ages from the same inputs.
     * Null with no data or while the engine is still calibrating.
     */
    fun today(
        snapshots: List<com.watchage.data.db.HealthSnapshot>,
        today: java.time.LocalDate,
        lastNight: suspend () -> com.watchage.core.night.NightResult? = { null },
        savedAge: Double? = null,
    ): Today? {
        // The age the user set in the app (Home, "Your age") wins, as on Home; the synced rows can carry the health profile's age
        // (fix 3 Dec: the call showed 35 from the profile while the app's age was different).
        val chron = savedAge?.takeIf { it in 10.0..110.0 } ?: snapshots.maxByOrNull { it.date }?.chronologicalAge ?: return null
        val ctx = com.watchage.network.tools.ToolContext(snapshots, chron, today, lastNight)
        val r = ctx.result as? AgeResult.Computed ?: return null
        val reg = ToolRegistry(ctx)
        val l = looks(reg, ctx.chronologicalAge, r) ?: return null
        return Today(ctx.chronologicalAge, reg, r, l)
    }

    /** Null while the engine is still calibrating. */
    fun looks(registry: ToolRegistry, chronological: Double, result: AgeResult): Map<Timeline, TimelineLook>? {
        val r = result as? AgeResult.Computed ?: return null
        val eq = r.weeklyAge
        if (!AgingMath.fit(chronological, eq)) {
            val top = registry.steps().firstOrNull()
            val alt = if (top == null || top.yearsSaved <= 0.0) eq else registry.runWhatIf(listOf(top.habit to top.to)).after
            return AgingMath.build(chronological, eq, alt, top?.habit?.label?.lowercase(), top?.habit?.stepText)
        }
        // Fit: the strongest habit (most negative years) slips to the engine's neutral point (0 years).
        val key = r.perMetricYears.filter { it.value < 0 }.minByOrNull { it.value }?.key
        val habit = ToolHabit.entries.firstOrNull { it.metricKey == key }
        val now = habit?.read(registry.averages())
        if (habit == null || now == null) return AgingMath.build(chronological, eq, eq, null, null)
        var v: Double = now
        var after = registry.runWhatIf(listOf(habit to v))
        var i = 0
        while (i++ < SLIP_MAX_STEPS && (after.afterYears[habit.metricKey] ?: 0.0) < 0.0) {
            val next = habit.clamp(if (habit.lowerIsBetter) v + habit.step else v - habit.step)
            if (next == v) break
            v = next
            after = registry.runWhatIf(listOf(habit to v))
        }
        return AgingMath.build(chronological, eq, after.after, habit.label.lowercase(), null)
    }
}
