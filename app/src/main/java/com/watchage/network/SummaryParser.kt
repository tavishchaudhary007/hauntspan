package com.watchage.network

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.watchage.core.memory.MemoryConstants
import com.watchage.core.memory.NewPrescription
import com.watchage.core.memory.SummaryRules
import com.watchage.core.memory.VisitDigest

/** Spec ghost-doctor-memory GDM-3.1: validates the summary JSON from Gemini. Null on any problem. */
object SummaryParser {
    const val SYSTEM_PROMPT =
        "Summarise this wellness chat for the doctor's own notes. Reply with JSON only: " +
            "{\"summary\": at most 60 words, \"prescriptions\": [{\"habit\" (one of sleep_duration, sleep_consistency, resting_hr, vo2max, zone45_minutes, zone13_minutes, strength, body_fat, steps, or a short phrase),\"target\" (with a number when there is one),\"metric\"}] (advice the doctor gave with a target, at most 3), " +
            "\"goals\": [short strings the user stated, such as limits or schedules]}. No other text."

    fun parse(raw: String, today: Long): VisitDigest? {
        val text = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val o: JsonObject = try { JsonParser.parseString(text).asJsonObject } catch (_: Exception) { return null }
        val summary = o.str("summary")?.let { SummaryRules.trimWords(it) }?.takeIf { it.isNotBlank() } ?: return null
        val rx = try { o.getAsJsonArray("prescriptions") } catch (_: Exception) { null }
        val prescriptions = rx?.mapNotNull { e ->
            val p = try { e.asJsonObject } catch (_: Exception) { return@mapNotNull null }
            val habit = p.str("habit")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val target = p.str("target")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            NewPrescription(habit.take(40), target.take(60), p.str("metric").orEmpty().take(30), today)
        }?.take(MemoryConstants.MAX_ACTIVE_PRESCRIPTIONS).orEmpty()
        val goals = try { o.getAsJsonArray("goals")?.mapNotNull { runCatching { it.asString.trim().take(80) }.getOrNull()?.takeIf { s -> s.isNotBlank() } }?.take(5) } catch (_: Exception) { null }.orEmpty()
        return VisitDigest(summary, prescriptions, goals)
    }

    private fun JsonObject.str(k: String): String? = try { get(k)?.takeIf { it.isJsonPrimitive }?.asString } catch (_: Exception) { null }
}
