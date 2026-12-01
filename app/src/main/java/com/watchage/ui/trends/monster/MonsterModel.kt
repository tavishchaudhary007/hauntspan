package com.watchage.ui.trends.monster

import com.watchage.data.db.HealthSnapshot
import com.watchage.engine.AgeResult
import com.watchage.engine.MetricKeys
import com.watchage.engine.MetricSeriesBuilder
import com.watchage.ui.components.MetricCatalog
import kotlin.math.abs

/**
 * The Stitched Monster's data (spec stitched-monster SM-1 to SM-3, SM-7.1). Pure Kotlin: maps the
 * age model's output onto body parts and states. No new data, no age maths, no network.
 */

/** One body part per habit (SM-1). [habit] is how the habit is said aloud and on the card. */
enum class BodyPart(val label: String, val metricKey: String, val habit: String) {
    BRAIN("Brain", MetricKeys.SLEEP_DURATION, "sleep duration"),
    EYES("Eyes", MetricKeys.SLEEP_CONSISTENCY, "sleep consistency"),
    HEART("Heart", MetricKeys.RESTING_HR, "resting heart rate"),
    LUNGS("Lungs", MetricKeys.VO2MAX, "VO2max"),
    NECK_BOLTS("Neck bolts", MetricKeys.HR_ZONES_HIGH, "zone 4 to 5 minutes"),
    VEINS("Veins", MetricKeys.HR_ZONES_LOW, "zone 1 to 3 minutes"),
    ARMS("Arms", MetricKeys.STRENGTH, "strength"),
    BELLY("Belly", MetricKeys.LEAN_MASS, "lean mass"),
    LEGS("Legs", MetricKeys.STEPS, "steps");

    companion object {
        fun forMetric(key: String): BodyPart? = entries.firstOrNull { it.metricKey == key }
    }
}

enum class PartState(val label: String) {
    ALIVE("alive"), PATCHED("patched"), FAILING("failing"), NO_DATA("not enough data yet")
}

/** The state thresholds, in one place (SM-3.4). */
object MonsterStates {
    /** Years added below this are a small miss (patched); at or above it, a big miss (failing). */
    const val PATCHED_MAX_YEARS = 1.0

    fun stateFor(years: Double?, hasValue: Boolean): PartState = when {
        years == null || !hasValue -> PartState.NO_DATA
        years <= 0.0 -> PartState.ALIVE
        years < PATCHED_MAX_YEARS -> PartState.PATCHED
        else -> PartState.FAILING
    }
}

/** One part's numbers, ready to draw and say. [valueText] and [targetText] include units. */
data class PartReading(
    val part: BodyPart,
    val state: PartState,
    val years: Double?,
    val valueText: String?,
    val targetText: String?,
    val habitName: String,
    /** The raw current value (for the heart, its beats per minute come from this). */
    val value: Double? = null
)

object MonsterModel {

    /**
     * Readings for all nine parts from the age model output (SM-2.1). [result] null or still
     * calibrating gives every part NO_DATA.
     */
    fun readings(result: AgeResult?, snapshots: List<HealthSnapshot>, age: Double): List<PartReading> {
        val years = (result as? AgeResult.Computed)?.perMetricYears
        return BodyPart.entries.map { part ->
            val info = MetricCatalog.of(part.metricKey)
            val value = if (snapshots.isEmpty()) null else MetricSeriesBuilder.current(part.metricKey, snapshots, age).value
            val y = years?.get(part.metricKey)
            PartReading(
                part = part,
                state = MonsterStates.stateFor(y, value != null),
                years = y,
                valueText = value?.let { v -> info?.let { withUnit(it.format(v), it.unit) } },
                targetText = info?.let { withUnit(it.format(it.target(age)), it.unit) },
                habitName = info?.name ?: part.habit,
                value = value
            )
        }
    }

    /**
     * Heart in a Jar fallback (spec heart-in-a-jar HJ-5.3, HJ-5.4): when a camera reading stands in
     * for the resting heart rate, the heart shows it, labelled "estimated from camera", and beats at it.
     */
    fun withCameraHeart(readings: List<PartReading>, cameraBpm: Int?): List<PartReading> {
        if (cameraBpm == null) return readings
        return readings.map { r ->
            if (r.part != BodyPart.HEART) r
            else r.copy(
                value = cameraBpm.toDouble(),
                valueText = "$cameraBpm bpm (estimated from camera)",
                state = MonsterStates.stateFor(r.years, true)
            )
        }
    }

    /** "Heart, resting heart rate 62 bpm, alive, minus 0.8 years" (SM-7.1). */
    fun describe(r: PartReading): String {
        if (r.state == PartState.NO_DATA) return "${r.part.label}, ${r.part.habit}, not enough data yet"
        val value = r.valueText?.let { " $it" } ?: ""
        return "${r.part.label}, ${r.part.habit}$value, ${r.state.label}, ${yearsSpoken(r.years)}"
    }

    /** "minus 0.8 years", "plus 1.2 years", "no change". */
    fun yearsSpoken(years: Double?): String = when {
        years == null -> "no data"
        abs(years) < 0.05 -> "no change"
        years < 0 -> "minus ${"%.1f".format(-years)} years"
        else -> "plus ${"%.1f".format(years)} years"
    }

    /** "-0.8 yr", "+1.2 yr", "0.0 yr" for the card. */
    fun yearsShort(years: Double?): String = when {
        years == null -> "\u2014"
        abs(years) < 0.05 -> "0.0 yr"
        years < 0 -> "\u2212${"%.1f".format(-years)} yr"
        else -> "+${"%.1f".format(years)} yr"
    }

    private fun withUnit(value: String, unit: String) = when {
        unit.isEmpty() -> value
        unit.startsWith("/") -> "$value$unit"
        else -> "$value $unit"
    }
}
