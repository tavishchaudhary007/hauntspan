package com.watchage.data.chat

import com.watchage.core.memory.Adherence
import com.watchage.core.memory.DoctorMemoryBuilder
import com.watchage.core.memory.MemoryConstants
import com.watchage.core.memory.Prescription
import com.watchage.core.memory.PrescriptionRules
import com.watchage.core.memory.PrescriptionStatus
import com.watchage.core.memory.ScoredPrescription
import com.watchage.core.memory.SummaryRules
import com.watchage.core.memory.VisitDigest
import com.watchage.core.memory.VisitPolicy
import com.watchage.core.memory.VisitSummary
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** Spec ghost-doctor-memory: the one place that reads and writes the doctor's records. */
@Singleton
class ChatMemory @Inject constructor(private val dao: ChatDao) {
    private val zone: ZoneId get() = ZoneId.systemDefault()

    /** The visit a message at [nowMs] belongs to. [startedNew] is true when a new visit began; [previous] is the one that ended. */
    data class Entered(val visit: VisitEntity, val startedNew: Boolean, val previous: VisitEntity?)

    suspend fun enterVisit(nowMs: Long, forceNew: Boolean = false): Entered {
        val last = dao.latestVisit()
        val lastMsg = last?.endedAt
        if (last == null || forceNew || VisitPolicy.shouldStartNew(lastMsg, nowMs, zone)) {
            val v = VisitEntity(startedAt = nowMs, endedAt = nowMs)
            return Entered(v.copy(id = dao.insertVisit(v)), true, last)
        }
        return Entered(last, false, null)
    }

    suspend fun addMessage(visitId: Long, role: String, text: String, tools: List<String>, nowMs: Long) {
        dao.insertMessage(MessageEntity(visitId = visitId, role = role, text = text, toolCalls = tools.joinToString(","), createdAt = nowMs))
        dao.visit(visitId)?.let { dao.updateVisit(it.copy(endedAt = nowMs)) }
    }

    suspend fun latestVisit() = dao.latestVisit()
    suspend fun messages(visitId: Long) = dao.messages(visitId)
    suspend fun lastMessages(visitId: Long, n: Int = 20) = dao.lastMessages(visitId, n).asReversed()
    suspend fun olderVisits(before: Long, limit: Int = 3) = dao.visitsBefore(before, limit)
    suspend fun unsummarised(exceptId: Long) = dao.unsummarised(exceptId).filter { dao.messages(it.id).isNotEmpty() }

    /** Saves a visit's digest, or the 5-line fallback when [digest] is null (retried later only for a null summary). */
    suspend fun finishVisit(visit: VisitEntity, digest: VisitDigest?, nowDay: Long) {
        if (digest == null) {
            val lines = dao.messages(visit.id).map { (if (it.role == "user") "You: " else "Doctor: ") + it.text }
            dao.updateVisit(visit.copy(summary = SummaryRules.fallback(lines) + FALLBACK_MARK))
            return
        }
        dao.updateVisit(visit.copy(summary = digest.summary))
        var list = dao.prescriptions().map { it.toRule() }
        var nextId = (list.maxOfOrNull { it.id } ?: 0L) + 1
        digest.prescriptions.forEach { n ->
            list = PrescriptionRules.add(list, Prescription(nextId++, n.habit, n.target, n.metric, nowDay))
        }
        val before = dao.prescriptions().associateBy { it.id }
        list.forEach { p ->
            val old = before[p.id]
            if (old == null) dao.insertPrescription(PrescriptionEntity(habit = p.habit, target = p.target, metric = p.metric, givenAtDay = p.givenAtDay, status = p.status.name))
            else if (old.status != p.status.name) dao.updatePrescription(old.copy(status = p.status.name))
        }
        val have = dao.goals().map { it.text.lowercase() }.toSet()
        digest.goals.filter { it.lowercase() !in have }.forEach { dao.insertGoal(GoalEntity(text = it)) }
    }

    suspend fun prescriptions(): List<Prescription> = dao.prescriptions().map { it.toRule() }

    /** Persists a review result (kept or broken). */
    suspend fun setStatus(p: Prescription) {
        dao.prescriptions().firstOrNull { it.id == p.id }?.let { dao.updatePrescription(it.copy(status = p.status.name)) }
    }

    /** Active prescriptions old enough for a follow-up (GDM-4.1). */
    suspend fun dueForFollowUp(today: LocalDate): List<Prescription> =
        prescriptions().filter { it.status == PrescriptionStatus.ACTIVE && today.toEpochDay() - it.givenAtDay > MemoryConstants.FOLLOW_UP_AFTER_DAYS }

    /** The memory block. Empty when [enabled] is false. [scores]: prescription id to adherence. */
    suspend fun memoryBlock(enabled: Boolean, currentVisitId: Long, scores: Map<Long, Adherence>): String {
        if (!enabled) return ""
        val fmt = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
        val sums = dao.recentSummaries(currentVisitId, MemoryConstants.SUMMARIES_SENT).asReversed().map {
            VisitSummary(fmt.format(Instant.ofEpochMilli(it.startedAt).atZone(zone)), (it.summary ?: "").removeSuffix(FALLBACK_MARK))
        }
        val rx = prescriptions().filter { it.status == PrescriptionStatus.ACTIVE }.map { ScoredPrescription(it, scores[it.id]) }
        return DoctorMemoryBuilder.build(true, sums, rx, dao.goals().map { it.text })
    }

    suspend fun curedHabits(): Set<String> =
        prescriptions().filter { it.status == PrescriptionStatus.KEPT }.map { it.habit.lowercase() }.toSet()

    suspend fun burn() = dao.burnAll()

    private fun PrescriptionEntity.toRule() = Prescription(id, habit, target, metric, givenAtDay, runCatching { PrescriptionStatus.valueOf(status) }.getOrDefault(PrescriptionStatus.ACTIVE))

    companion object { const val FALLBACK_MARK = "\u200B" }
}
