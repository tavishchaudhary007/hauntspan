package com.watchage.network.tools

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * The suggestion chips (spec ghost-doctor-tools GDT-4.2) and the tool each one runs when the Ghost
 * Doctor is offline (GDT-4.4): the result is shown as a plain card, with no AI wording.
 */
object LabChips {
    const val SLEEP_8 = "What if I slept 8 hours?"
    const val WEEKS = "This week vs last week"
    const val FIX_FIRST = "What should I fix first?"
    const val HEART = "Why is my heart patched?"
    val ALL = listOf(SLEEP_8, WEEKS, FIX_FIRST, HEART)

    /** The tool and arguments for [chip], or null when the text is not a chip. */
    fun toolFor(chip: String, today: LocalDate): Pair<String, JsonObject>? = when (chip.trim()) {
        SLEEP_8 -> ToolRegistry.WHAT_IF to JsonObject().apply {
            add("changes", JsonArray().apply {
                add(JsonObject().apply { addProperty("habit", ToolHabit.SLEEP_DURATION.id); addProperty("value", 8.0) })
            })
        }
        WEEKS -> {
            val thisMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            ToolRegistry.COMPARE_WEEKS to JsonObject().apply {
                addProperty("week_a_start", thisMonday.minusWeeks(1).toString())
                addProperty("week_b_start", thisMonday.toString())
            }
        }
        FIX_FIRST -> ToolRegistry.BEST_NEXT_STEP to JsonObject()
        HEART -> ToolRegistry.GET_PART_STATES to JsonObject()
        else -> null
    }

    /** The offline card text for a chip: the tool's own plain words, plus the heart line for [HEART]. */
    fun cardText(chip: String, trace: ToolTrace): String {
        if (chip.trim() != HEART || trace.isError) return trace.resultText
        val heart = trace.result.getAsJsonArray("parts")?.firstOrNull { it.asJsonObject.get("part")?.asString == "heart" }?.asJsonObject
            ?: return trace.resultText
        val state = heart.get("state")?.asString ?: "unknown"
        val years = heart.get("years")?.takeIf { !it.isJsonNull }?.asDouble
        return "Heart (resting heart rate): $state" + (years?.let { ", ${ToolRegistry.yearsText(it)}" } ?: "") +
            ". Patched means it adds under 1 year; failing means 1 year or more."
    }
}
