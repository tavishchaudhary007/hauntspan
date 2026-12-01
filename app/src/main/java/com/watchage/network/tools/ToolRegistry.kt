package com.watchage.network.tools

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.watchage.Evidence
import com.watchage.core.night.NightResult
import com.watchage.core.night.SleepStageKind
import com.watchage.data.db.HealthSnapshot
import com.watchage.engine.AgeModel
import com.watchage.engine.AgeResult
import com.watchage.engine.HabitAverages
import com.watchage.engine.MetricSeriesBuilder
import com.watchage.ui.trends.monster.MonsterModel
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.Locale
import kotlin.math.abs

/**
 * What the tools read, captured once per user message (spec ghost-doctor-tools GDT-2). All local:
 * stored daily snapshots, the user's age and last night. Nothing here touches the network.
 */
class ToolContext(
    snapshots: List<HealthSnapshot>,
    val chronologicalAge: Double,
    val today: LocalDate,
    /** Last night from the spike detector; null means "not available" (no access, no reader). */
    val lastNight: suspend () -> NightResult? = { null },
    val isMale: Boolean = true
) {
    val snapshots: List<HealthSnapshot> = snapshots.sortedBy { it.date }
    /** The same result the app shows (same snapshots, same age). */
    val result: AgeResult by lazy { AgeModel.compute(this.snapshots, chronologicalAge, isMale) }
    val averages: HabitAverages by lazy { AgeModel.windowAverages(this.snapshots) }
}

/** One executed tool call, kept for the "Calculated in the lab" sheet (GDT-4.1). */
data class ToolTrace(
    val name: String,
    val args: JsonObject,
    val result: JsonObject,
    /** The inputs and the result in plain words. */
    val inputsText: String,
    val resultText: String
) {
    val isError: Boolean get() = result.has("error")
}

/**
 * The Ghost Doctor's tools (GDT-2). Each has a JSON schema for Gemini function calling, validates and
 * clamps its arguments, and returns a JSON object (or an object with "error"). Only aggregates leave:
 * averages, years, day-level dates. No raw samples, no times finer than a day, no identifiers.
 */
class ToolRegistry(private val ctx: ToolContext) {

    companion object {
        const val GET_CURRENT_AGE = "get_current_age"
        const val WHAT_IF = "what_if"
        const val COMPARE_WEEKS = "compare_weeks"
        const val BEST_NEXT_STEP = "best_next_step"
        const val GET_PART_STATES = "get_part_states"
        const val GET_HABIT_HISTORY = "get_habit_history"
        const val GET_LAST_NIGHT = "get_last_night"
        val NAMES = listOf(GET_CURRENT_AGE, WHAT_IF, COMPARE_WEEKS, BEST_NEXT_STEP, GET_PART_STATES, GET_HABIT_HISTORY, GET_LAST_NIGHT)

        /** Plain title for the sheet. */
        fun title(name: String): String = when (name) {
            GET_CURRENT_AGE -> "Current age"
            WHAT_IF -> "What if"
            COMPARE_WEEKS -> "Compare weeks"
            BEST_NEXT_STEP -> "Best next step"
            GET_PART_STATES -> "Monster part states"
            GET_HABIT_HISTORY -> "Habit history"
            GET_LAST_NIGHT -> "Last night"
            else -> name
        }

        /** Gemini function declarations (GDT-2.1). */
        fun declarations(): JsonArray {
            fun obj(vararg p: Pair<String, JsonElement>) = JsonObject().apply { p.forEach { add(it.first, it.second) } }
            fun str(s: String) = JsonPrimitive(s)
            fun arr(vararg e: JsonElement) = JsonArray().apply { e.forEach { add(it) } }
            val habitEnum = JsonArray().apply { ToolHabit.IDS.forEach { add(it) } }
            val noArgs = obj("type" to str("object"), "properties" to JsonObject())
            fun decl(name: String, description: String, params: JsonObject) =
                obj("name" to str(name), "description" to str(description), "parameters" to params)
            return arr(
                decl(GET_CURRENT_AGE, "The user's chronological age, equivalent age, likely range and years added (+) or saved (-) by each of the nine habits.", noArgs),
                decl(
                    WHAT_IF,
                    "Runs the age engine with some habits changed. Each value is in the habit's own unit: sleep_duration h/night, sleep_consistency SRI 0-100, resting_hr bpm, vo2max ml/kg/min, zone45_minutes and zone13_minutes and strength min/week, body_fat %, steps per day. Out-of-range values are clamped.",
                    obj(
                        "type" to str("object"),
                        "properties" to obj(
                            "changes" to obj(
                                "type" to str("array"),
                                "items" to obj(
                                    "type" to str("object"),
                                    "properties" to obj(
                                        "habit" to obj("type" to str("string"), "enum" to habitEnum),
                                        "value" to obj("type" to str("number"))
                                    ),
                                    "required" to arr(str("habit"), str("value"))
                                )
                            )
                        ),
                        "required" to arr(str("changes"))
                    )
                ),
                decl(
                    COMPARE_WEEKS,
                    "Compares two weeks (each starts on a Monday, ISO date YYYY-MM-DD): weekly averages and years per habit, and the difference in equivalent age (b minus a).",
                    obj(
                        "type" to str("object"),
                        "properties" to obj(
                            "week_a_start" to obj("type" to str("string"), "description" to str("Monday, YYYY-MM-DD")),
                            "week_b_start" to obj("type" to str("string"), "description" to str("Monday, YYYY-MM-DD"))
                        ),
                        "required" to arr(str("week_a_start"), str("week_b_start"))
                    )
                ),
                decl(BEST_NEXT_STEP, "Applies one realistic improvement step to each habit and ranks the habits by years saved.", noArgs),
                decl(GET_PART_STATES, "The Stitched Monster state of each body part: alive, patched, failing or not enough data.", noArgs),
                decl(
                    GET_HABIT_HISTORY,
                    "Daily values of one habit for the last 7 to 90 days, with the mean and the trend per week.",
                    obj(
                        "type" to str("object"),
                        "properties" to obj(
                            "habit" to obj("type" to str("string"), "enum" to habitEnum),
                            "days" to obj("type" to str("integer"))
                        ),
                        "required" to arr(str("habit"))
                    )
                ),
                decl(GET_LAST_NIGHT, "Last night's sleep: hours, stage minutes if recorded, baseline heart rate and heart-rate spikes.", noArgs)
            )
        }

        fun r1(v: Double): Double = Math.round(v * 10.0) / 10.0
        fun r2(v: Double): Double = Math.round(v * 100.0) / 100.0
        private fun num(v: Double?): JsonElement = if (v == null) JsonNull.INSTANCE else JsonPrimitive(r2(v))
        fun error(code: String, detail: String) = JsonObject().apply { addProperty("error", code); addProperty("detail", detail) }
        fun f1(v: Double) = String.format(Locale.US, "%.1f", v)
        fun yearsText(v: Double): String = when {
            abs(v) < 0.05 -> "no change"
            v < 0 -> "${f1(-v)} years younger"
            else -> "${f1(v)} years older"
        }
    }

    // ------------------------------------------------------------------ dispatch

    /** Runs [name] with [args]. Never throws: bad input or failures come back as an error object. */
    suspend fun execute(name: String, args: JsonObject?): ToolTrace {
        val a = args ?: JsonObject()
        val out: Pair<JsonObject, String> = try {
            when (name) {
                GET_CURRENT_AGE -> currentAge()
                WHAT_IF -> whatIf(a)
                COMPARE_WEEKS -> compareWeeks(a)
                BEST_NEXT_STEP -> bestNextStep()
                GET_PART_STATES -> partStates()
                GET_HABIT_HISTORY -> habitHistory(a)
                GET_LAST_NIGHT -> lastNight()
                else -> error("unknown_tool", "No tool named $name.") to "No such tool."
            }
        } catch (e: IllegalArgumentException) {
            error("invalid_argument", e.message ?: "Invalid argument.") to "Invalid input: ${e.message}"
        } catch (e: Exception) {
            error("tool_failed", e.javaClass.simpleName) to "The lab could not run this."
        }
        return ToolTrace(name, a, out.first, inputsText(name, a), out.second)
    }

    private fun inputsText(name: String, a: JsonObject): String = when (name) {
        WHAT_IF -> (a.get("changes") as? JsonArray)?.joinToString(", ") { c ->
            val o = c as? JsonObject
            val h = ToolHabit.of(o?.get("habit")?.takeIf { it.isJsonPrimitive }?.asString)
            val v = o?.get("value")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble
            if (h != null && v != null) "${h.label} ${ToolHabit.fmt(v)} ${h.unit}" else c.toString()
        } ?: "No changes"
        COMPARE_WEEKS -> "Week of ${a.get("week_a_start")?.asStringOrNull()} vs week of ${a.get("week_b_start")?.asStringOrNull()}"
        GET_HABIT_HISTORY -> "${ToolHabit.of(a.get("habit")?.asStringOrNull())?.label ?: a.get("habit")}, ${a.get("days")?.asStringOrNull() ?: "30"} days"
        else -> "No inputs"
    }

    private fun JsonElement.asStringOrNull(): String? = if (isJsonPrimitive) asString else null

    private fun computed(): AgeResult.Computed {
        val r = ctx.result
        if (r is AgeResult.Insufficient) throw Calibrating(r.daysAvailable)
        return r as AgeResult.Computed
    }

    private class Calibrating(val days: Int) : IllegalStateException("calibrating")

    // ------------------------------------------------------------------ get_current_age

    private fun currentAge(): Pair<JsonObject, String> {
        val r = try { computed() } catch (c: Calibrating) { return calibrating(c.days) }
        val out = JsonObject()
        out.addProperty("chronological_age", r1(ctx.chronologicalAge))
        out.addProperty("equivalent_age", r1(r.weeklyAge))
        out.add("likely_range", JsonArray().apply { add(r1(r.rangeLow)); add(r1(r.rangeHigh)) })
        out.addProperty("years_note", "negative years make the user younger, positive older")
        val habits = JsonArray()
        ToolHabit.entries.forEach { h ->
            habits.add(JsonObject().apply {
                addProperty("habit", h.id)
                add("value", num(h.read(ctx.averages)))
                addProperty("unit", h.unit)
                add("years", num(r.perMetricYears[h.metricKey]))
            })
        }
        out.add("habits", habits)
        val words = "Equivalent age ${f1(r.weeklyAge)} (likely ${f1(r.rangeLow)} to ${f1(r.rangeHigh)}), real age ${f1(ctx.chronologicalAge)}."
        return out to words
    }

    private fun calibrating(days: Int): Pair<JsonObject, String> =
        JsonObject().apply {
            addProperty("error", "calibrating")
            addProperty("days_available", days)
            addProperty("days_needed", Evidence.MIN_DATA_DAYS)
        } to "Still calibrating: $days of ${Evidence.MIN_DATA_DAYS} days."

    // ------------------------------------------------------------------ what_if

    /** The window averages the engine uses (read only; lets the future-self feature pick a habit to slip). */
    fun averages(): HabitAverages = ctx.averages

    data class Change(val habit: ToolHabit, val requested: Double, val used: Double) {
        val clamped: Boolean get() = requested != used
    }

    data class WhatIf(
        val before: Double, val after: Double,
        val beforeYears: Map<String, Double>, val afterYears: Map<String, Double>,
        val changes: List<Change>
    ) { val difference: Double get() = after - before }

    /** The engine with [changes] applied to the window averages. Unchanged habits keep their exact value. */
    fun runWhatIf(changes: List<Pair<ToolHabit, Double>>): WhatIf {
        val base = ctx.averages
        var edited = base
        val applied = changes.map { (h, v) ->
            val used = h.clamp(v)
            edited = h.write(edited, used)
            Change(h, v, used)
        }
        val b = AgeModel.pointEstimate(base, ctx.chronologicalAge, ctx.isMale)
        // Setting a habit to the value it already has must give the same age, bit for bit.
        val same = applied.all { c -> c.habit.read(base)?.let { abs(it - c.used) < 1e-9 } == true }
        val a = if (same) b else AgeModel.pointEstimate(edited, ctx.chronologicalAge, ctx.isMale)
        return WhatIf(b.equivalentAge, a.equivalentAge, b.perMetricYears, a.perMetricYears, applied)
    }

    private fun whatIf(args: JsonObject): Pair<JsonObject, String> {
        try { computed() } catch (c: Calibrating) { return calibrating(c.days) }
        val list = args.get("changes") as? JsonArray ?: throw IllegalArgumentException("changes must be a list of {habit, value}")
        require(list.size() in 1..ToolHabit.entries.size) { "changes must have 1 to 9 items" }
        val parsed = list.map { e ->
            val o = e as? JsonObject ?: throw IllegalArgumentException("each change must be an object")
            val id = o.get("habit")?.asStringOrNull()
            val h = ToolHabit.of(id) ?: throw IllegalArgumentException("unknown habit '$id'; use one of ${ToolHabit.IDS.joinToString()}")
            val v = o.get("value")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble
                ?: throw IllegalArgumentException("value for $id must be a number")
            require(v.isFinite()) { "value for $id must be a finite number" }
            h to v
        }
        require(parsed.map { it.first }.toSet().size == parsed.size) { "each habit may appear once" }
        val w = runWhatIf(parsed)
        val out = JsonObject()
        out.addProperty("equivalent_age_before", r1(w.before))
        out.addProperty("equivalent_age_after", r1(w.after))
        out.addProperty("difference_years", r1(w.difference))
        out.addProperty("difference_note", "negative means younger")
        out.add("habits", JsonArray().apply {
            w.changes.forEach { c ->
                add(JsonObject().apply {
                    addProperty("habit", c.habit.id)
                    add("value_before", num(c.habit.read(ctx.averages)))
                    addProperty("value_after", r2(c.used))
                    addProperty("unit", c.habit.unit)
                    add("years_before", num(w.beforeYears[c.habit.metricKey]))
                    add("years_after", num(w.afterYears[c.habit.metricKey]))
                })
            }
        })
        val clamped = w.changes.filter { it.clamped }
        if (clamped.isNotEmpty()) {
            out.add("clamped", JsonArray().apply {
                clamped.forEach { c ->
                    add(JsonObject().apply {
                        addProperty("habit", c.habit.id); addProperty("requested", c.requested); addProperty("used", c.used)
                        add("range", JsonArray().apply { add(c.habit.min); add(c.habit.max) })
                    })
                }
            })
        }
        val words = buildString {
            append("Equivalent age ${f1(w.after)} instead of ${f1(w.before)}: ${yearsText(r1(w.difference))}.")
            clamped.forEach { append(" ${it.habit.label} ${ToolHabit.fmt(it.requested)} was outside ${ToolHabit.fmt(it.habit.min)} to ${ToolHabit.fmt(it.habit.max)} ${it.habit.unit}, so ${ToolHabit.fmt(it.used)} was used.") }
        }
        return out to words
    }

    // ------------------------------------------------------------------ compare_weeks

    data class Week(val start: LocalDate, val values: Map<ToolHabit, Double?>, val days: Int, val age: Double?, val years: Map<String, Double>)

    private fun parseMonday(name: String, raw: String?): LocalDate {
        val d = try { LocalDate.parse(raw ?: "") } catch (e: DateTimeParseException) { throw IllegalArgumentException("$name must be an ISO date like 2026-11-23") }
        require(d.dayOfWeek == DayOfWeek.MONDAY) { "$name must be a Monday" }
        require(!d.isAfter(ctx.today)) { "$name is in the future" }
        require(!d.isBefore(ctx.today.minusDays(ToolConstants.COMPARE_MAX_DAYS_BACK.toLong()))) { "$name is more than ${ToolConstants.COMPARE_MAX_DAYS_BACK} days ago" }
        return d
    }

    fun week(start: LocalDate): Week {
        val end = start.plusDays(7)
        val days = ctx.snapshots.filter { val d = LocalDate.parse(it.date); !d.isBefore(start) && d.isBefore(end) }
        val values = ToolHabit.entries.associateWith { it.weekly(days) }
        if (days.isEmpty() || values.values.all { it == null }) return Week(start, values, days.size, null, emptyMap())
        var a = HabitAverages()
        values.forEach { (h, v) -> if (v != null) a = h.write(a, v) }
        val p = AgeModel.pointEstimate(a, ctx.chronologicalAge, ctx.isMale)
        return Week(start, values, days.size, p.equivalentAge, p.perMetricYears)
    }

    private fun weekJson(w: Week) = JsonObject().apply {
        addProperty("start", w.start.toString())
        addProperty("days_with_data", w.days)
        add("equivalent_age", num(w.age))
        add("habits", JsonArray().apply {
            ToolHabit.entries.forEach { h ->
                val v = w.values[h]
                add(JsonObject().apply {
                    addProperty("habit", h.id)
                    if (v == null) addProperty("missing", true) else {
                        addProperty("value", r2(v)); addProperty("unit", h.unit)
                        add("years", num(w.years[h.metricKey]))
                    }
                })
            }
        })
    }

    private fun compareWeeks(args: JsonObject): Pair<JsonObject, String> {
        val a = week(parseMonday("week_a_start", args.get("week_a_start")?.asStringOrNull()))
        val b = week(parseMonday("week_b_start", args.get("week_b_start")?.asStringOrNull()))
        val out = JsonObject()
        out.add("week_a", weekJson(a)); out.add("week_b", weekJson(b))
        val diff = if (a.age != null && b.age != null) b.age - a.age else null
        out.add("equivalent_age_difference", num(diff?.let { r1(it) }))
        out.addProperty("note", "Habits marked missing had no data that week; in the estimate they count as zero years.")
        val words = if (diff == null) "One of the weeks has no data, so they can't be compared."
        else "Week of ${b.start}: ${f1(b.age!!)}. Week of ${a.start}: ${f1(a.age!!)}. Difference: ${yearsText(r1(diff))}."
        return out to words
    }

    // ------------------------------------------------------------------ best_next_step

    data class Step(val habit: ToolHabit, val from: Double, val to: Double, val yearsSaved: Double)

    /** One step per habit with data, ranked by years saved (never negative). */
    fun steps(): List<Step> = ToolHabit.entries.mapNotNull { h ->
        val now = h.read(ctx.averages) ?: return@mapNotNull null
        val to = h.clamp(if (h.lowerIsBetter) now - h.step else now + h.step)
        val w = runWhatIf(listOf(h to to))
        Step(h, now, to, maxOf(0.0, w.before - w.after))
    }.sortedByDescending { it.yearsSaved }

    private fun bestNextStep(): Pair<JsonObject, String> {
        try { computed() } catch (c: Calibrating) { return calibrating(c.days) }
        val s = steps()
        val out = JsonObject()
        out.add("ranked", JsonArray().apply {
            s.forEachIndexed { i, st ->
                add(JsonObject().apply {
                    addProperty("rank", i + 1)
                    addProperty("habit", st.habit.id)
                    addProperty("step", st.habit.stepText)
                    addProperty("value_now", r2(st.from)); addProperty("value_after_step", r2(st.to)); addProperty("unit", st.habit.unit)
                    addProperty("years_saved", r2(st.yearsSaved))
                })
            }
        })
        val missing = ToolHabit.entries.filter { it.read(ctx.averages) == null }.map { it.id }
        if (missing.isNotEmpty()) out.add("no_data", JsonArray().apply { missing.forEach { add(it) } })
        val top = s.firstOrNull()
        val words = if (top == null) "No habit has data yet."
        else if (top.yearsSaved < 0.05) "Every habit is at or past its target; one more step saves almost nothing."
        else "Best step: ${top.habit.stepText}, saving ${f1(top.yearsSaved)} years."
        return out to words
    }

    // ------------------------------------------------------------------ get_part_states

    private fun partStates(): Pair<JsonObject, String> {
        val readings = MonsterModel.readings(ctx.result, ctx.snapshots, ctx.chronologicalAge)
        val out = JsonObject()
        out.add("parts", JsonArray().apply {
            readings.forEach { p ->
                add(JsonObject().apply {
                    addProperty("part", p.part.name.lowercase())
                    addProperty("habit", ToolHabit.forMetric(p.part.metricKey)?.id ?: p.part.metricKey)
                    addProperty("state", p.state.label)
                    add("years", num(p.years))
                })
            }
        })
        out.addProperty("rule", "alive: 0 years or less; patched: under 1 year added; failing: 1 year or more added")
        val words = readings.joinToString("; ") { "${it.part.label} ${it.state.label}" }
        return out to words
    }

    // ------------------------------------------------------------------ get_habit_history

    private fun habitHistory(args: JsonObject): Pair<JsonObject, String> {
        val id = args.get("habit")?.asStringOrNull()
        val h = ToolHabit.of(id) ?: throw IllegalArgumentException("unknown habit '$id'; use one of ${ToolHabit.IDS.joinToString()}")
        val rawDays = args.get("days")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble ?: 30.0
        val days = rawDays.toInt().coerceIn(ToolConstants.HISTORY_MIN_DAYS, ToolConstants.HISTORY_MAX_DAYS)
        val series = MetricSeriesBuilder.series(h.metricKey, ctx.snapshots, days)
        val pts = series.available.map { it.date to (if (h == ToolHabit.BODY_FAT) 100.0 - it.value!! else it.value!!) }
        val out = JsonObject()
        out.addProperty("habit", h.id); out.addProperty("unit", h.unit); out.addProperty("days", days)
        if (days != rawDays.toInt()) out.addProperty("days_note", "days kept within ${ToolConstants.HISTORY_MIN_DAYS} to ${ToolConstants.HISTORY_MAX_DAYS}")
        out.add("values", JsonArray().apply { pts.forEach { (d, v) -> add(JsonObject().apply { addProperty("date", d.toString()); addProperty("value", r2(v)) }) } })
        if (pts.isEmpty()) {
            out.add("mean", JsonNull.INSTANCE); out.add("trend_per_week", JsonNull.INSTANCE); out.addProperty("trend", "no data")
            return out to "${h.label}: no data in the last $days days."
        }
        val mean = pts.map { it.second }.average()
        val slope = trendPerWeek(pts)
        val trend = when {
            slope == null -> "too few days"
            abs(slope) <= abs(mean) * ToolConstants.FLAT_TREND_SHARE -> "flat"
            slope > 0 -> "rising"
            else -> "falling"
        }
        out.addProperty("mean", r2(mean)); out.add("trend_per_week", num(slope)); out.addProperty("trend", trend)
        return out to "${h.label} over $days days: mean ${ToolHabit.fmt(r1(mean))} ${h.unit}, $trend."
    }

    /** Least-squares slope over the day index, times 7; null with fewer than 3 days. */
    fun trendPerWeek(pts: List<Pair<LocalDate, Double>>): Double? {
        if (pts.size < 3) return null
        val x0 = pts.first().first.toEpochDay()
        val xs = pts.map { (it.first.toEpochDay() - x0).toDouble() }
        val ys = pts.map { it.second }
        val mx = xs.average(); val my = ys.average()
        val den = xs.sumOf { (it - mx) * (it - mx) }
        if (den == 0.0) return null
        return xs.indices.sumOf { (xs[it] - mx) * (ys[it] - my) } / den * 7.0
    }

    // ------------------------------------------------------------------ get_last_night

    private suspend fun lastNight(): Pair<JsonObject, String> {
        val r = ctx.lastNight() ?: return JsonObject().apply { addProperty("status", "not available") } to "Last night is not available."
        return when (r) {
            NightResult.NoSleep -> error("no_sleep_session", "No sleep session last night.") to "No sleep session last night."
            is NightResult.TooFewSamples -> error("too_few_heart_rate_samples", "Only ${r.count} heart-rate samples (30 needed).") to "Too few heart-rate samples last night."
            is NightResult.Ok -> {
                val a = r.analysis
                val out = JsonObject()
                // Day only (GDT-1.5): the date the night ended, no clock times.
                out.addProperty("night_ended", java.time.Instant.ofEpochMilli(a.night.endMs).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString())
                out.addProperty("sleep_hours", r1(a.durationMs / 3_600_000.0))
                if (a.night.stages.isNotEmpty()) {
                    out.add("stage_minutes", JsonObject().apply {
                        SleepStageKind.entries.forEach { k ->
                            addProperty(k.name.lowercase(), a.night.stages.filter { it.kind == k }.sumOf { it.endMs - it.startMs } / 60_000L)
                        }
                    })
                } else out.add("stage_minutes", JsonNull.INSTANCE)
                out.addProperty("baseline_bpm", r1(a.baselineBpm))
                out.addProperty("spike_count", a.spikes.size)
                out.add("spikes", JsonArray().apply {
                    a.spikes.forEach { s ->
                        add(JsonObject().apply {
                            addProperty("peak_bpm", r1(s.peakBpm)); addProperty("minutes", (s.endMs - s.startMs) / 60_000L); addProperty("severity", r2(s.severity))
                        })
                    }
                })
                out to "Slept ${f1(a.durationMs / 3_600_000.0)} h, baseline ${f1(a.baselineBpm)} bpm, ${a.spikes.size} spike${if (a.spikes.size == 1) "" else "s"}."
            }
        }
    }
}
