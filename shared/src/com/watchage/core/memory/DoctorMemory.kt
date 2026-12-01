package com.watchage.core.memory

import java.time.Instant
import java.time.ZoneId

/** Spec ghost-doctor-memory. Pure Kotlin: no Android, no JSON library. */
object MemoryConstants {
    const val IDLE_NEW_VISIT_MS = 4 * 60 * 60 * 1000L
    const val MAX_SUMMARY_WORDS = 60
    const val MAX_ACTIVE_PRESCRIPTIONS = 3
    const val FOLLOW_UP_AFTER_DAYS = 2
    const val KEPT_DAYS_MET = 5
    const val WINDOW_DAYS = 7
    const val BROKEN_BELOW = 0.4
    const val PRAISE_AT = 0.7
    const val SUMMARIES_SENT = 3
    const val MAX_MEMORY_CHARS = 2400   // about 600 tokens at 4 characters a token
    const val FALLBACK_LINES = 5
}

enum class PrescriptionStatus { ACTIVE, KEPT, BROKEN, RETIRED }

data class Prescription(
    val id: Long,
    val habit: String,
    val target: String,
    val metric: String,
    val givenAtDay: Long,          // epoch day
    val status: PrescriptionStatus = PrescriptionStatus.ACTIVE
)

/** One scored prescription: [met] days of the [days] since it was given. */
data class Adherence(val met: Int, val days: Int) {
    val ratio: Double get() = if (days <= 0) 0.0 else met.toDouble() / days
    companion object {
        /** Counts values that meet the target. [higherIsBetter] false means "at or below the target". */
        fun score(values: List<Double>, target: Double, higherIsBetter: Boolean = true): Adherence =
            Adherence(values.count { if (higherIsBetter) it >= target else it <= target }, values.size)
    }
}

object VisitPolicy {
    /** A new visit starts on a new local day, or after 4 h of idle. */
    fun shouldStartNew(lastMessageAtMs: Long?, nowMs: Long, zone: ZoneId): Boolean {
        if (lastMessageAtMs == null) return true
        if (nowMs - lastMessageAtMs >= MemoryConstants.IDLE_NEW_VISIT_MS) return true
        val a = Instant.ofEpochMilli(lastMessageAtMs).atZone(zone).toLocalDate()
        val b = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return a != b
    }
}

object PrescriptionRules {
    /** Adds [new]: retires an active one with the same habit, keeps at most 3 active (oldest retired). */
    fun add(existing: List<Prescription>, new: Prescription): List<Prescription> {
        val retired = existing.map {
            if (it.status == PrescriptionStatus.ACTIVE && it.habit.equals(new.habit, ignoreCase = true))
                it.copy(status = PrescriptionStatus.RETIRED) else it
        }
        var all = retired + new.copy(status = PrescriptionStatus.ACTIVE)
        val active = all.filter { it.status == PrescriptionStatus.ACTIVE }.sortedBy { it.givenAtDay }
        val excess = active.size - MemoryConstants.MAX_ACTIVE_PRESCRIPTIONS
        if (excess > 0) {
            val drop = active.take(excess).map { it.id }.toSet()
            all = all.map { if (it.id in drop) it.copy(status = PrescriptionStatus.RETIRED) else it }
        }
        return all
    }

    /** kept after 5 of 7 days; broken after 7 days below 40%; otherwise unchanged. */
    fun review(p: Prescription, a: Adherence): Prescription {
        if (p.status != PrescriptionStatus.ACTIVE) return p
        return when {
            a.days <= MemoryConstants.WINDOW_DAYS && a.met >= MemoryConstants.KEPT_DAYS_MET -> p.copy(status = PrescriptionStatus.KEPT)
            a.days >= MemoryConstants.WINDOW_DAYS && a.ratio < MemoryConstants.BROKEN_BELOW -> p.copy(status = PrescriptionStatus.BROKEN)
            else -> p
        }
    }
}

data class VisitSummary(val dateLabel: String, val text: String)
data class ScoredPrescription(val p: Prescription, val adherence: Adherence?)

object DoctorMemoryBuilder {
    /**
     * The memory block for the system prompt. Empty when [enabled] is false (nothing beyond the current
     * visit is sent). Capped at [MemoryConstants.MAX_MEMORY_CHARS]; trims oldest summary first, then
     * extra prescriptions, then goals last.
     */
    fun build(
        enabled: Boolean,
        summaries: List<VisitSummary>,
        prescriptions: List<ScoredPrescription>,
        goals: List<String>
    ): String {
        if (!enabled) return ""
        var s = summaries.takeLast(MemoryConstants.SUMMARIES_SENT)   // oldest first
        var p = prescriptions.filter { it.p.status == PrescriptionStatus.ACTIVE }
        var g = goals
        fun render(): String = buildString {
            if (s.isEmpty() && p.isEmpty() && g.isEmpty()) return@buildString
            appendLine("DOCTOR MEMORY (from past visits; use it, do not recite it):")
            if (s.isNotEmpty()) { appendLine("Past visits:"); s.forEach { appendLine("- ${it.dateLabel}: ${it.text}") } }
            if (p.isNotEmpty()) {
                appendLine("Open advice you gave:")
                p.forEach {
                    val a = it.adherence
                    val score = if (a != null && a.days > 0) " Result so far: ${a.met} of ${a.days} days" +
                        (if (a.ratio >= MemoryConstants.PRAISE_AT) " (praise first)" else " (mischievous nudge, never shaming)") else ""
                    appendLine("- ${it.p.habit}: ${it.p.target} (given day ${it.p.givenAtDay}).$score")
                }
            }
            if (g.isNotEmpty()) { appendLine("User goals and limits:"); g.forEach { appendLine("- $it") } }
        }.trimEnd()
        var out = render()
        while (out.length > MemoryConstants.MAX_MEMORY_CHARS) {
            when {
                s.isNotEmpty() -> s = s.drop(1)
                p.size > 1 -> p = p.dropLast(1)
                g.size > 1 -> g = g.drop(1)
                else -> return out.take(MemoryConstants.MAX_MEMORY_CHARS)
            }
            out = render()
        }
        return out
    }
}

/** The result of summarising a visit. */
data class VisitDigest(
    val summary: String,
    val prescriptions: List<NewPrescription>,
    val goals: List<String>
)

data class NewPrescription(val habit: String, val target: String, val metric: String, val givenAtDay: Long)

object SummaryRules {
    /** Trim to 60 words. */
    fun trimWords(text: String, max: Int = MemoryConstants.MAX_SUMMARY_WORDS): String {
        val w = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return if (w.size <= max) w.joinToString(" ") else w.take(max).joinToString(" ")
    }

    /** The fallback when the summary call fails: the last 5 user and doctor lines. */
    fun fallback(lines: List<String>): String = trimWords(lines.takeLast(MemoryConstants.FALLBACK_LINES).joinToString(" / "))
}

object TargetParser {
    private val num = Regex("(\\d+(?:[.,]\\d+)?)\\s*(k\\b)?", RegexOption.IGNORE_CASE)

    /** The first plain number in a target: "8k steps" gives 8000, "7.5 hours" gives 7.5. Times like 23:00 give null. */
    fun numeric(target: String): Double? {
        if (Regex("\\d{1,2}:\\d{2}").containsMatchIn(target)) return null
        val m = num.find(target) ?: return null
        val v = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        return if (m.groupValues[2].isNotEmpty()) v * 1000.0 else v
    }
}
