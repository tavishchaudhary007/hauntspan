package com.watchage.data.chat

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update

/** Spec ghost-doctor-memory GDM-1. Local only, never synced. */
@Entity(tableName = "chat_visit")
data class VisitEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startedAt: Long,
    val endedAt: Long,
    val summary: String? = null
)

@Entity(tableName = "chat_message", indices = [Index("visitId")])
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val visitId: Long,
    val role: String,
    val text: String,
    /** Comma-separated tool names behind a doctor reply; empty when none. */
    val toolCalls: String = "",
    val createdAt: Long
)

@Entity(tableName = "chat_prescription")
data class PrescriptionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val habit: String,
    val target: String,
    val metric: String,
    val givenAtDay: Long,
    val status: String = "ACTIVE"
)

@Entity(tableName = "chat_goal")
data class GoalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String
)

@Dao
interface ChatDao {
    @Insert suspend fun insertVisit(v: VisitEntity): Long
    @Update suspend fun updateVisit(v: VisitEntity)
    @Insert suspend fun insertMessage(m: MessageEntity): Long
    @Insert suspend fun insertPrescription(p: PrescriptionEntity): Long
    @Update suspend fun updatePrescription(p: PrescriptionEntity)
    @Insert suspend fun insertGoal(g: GoalEntity): Long

    @Query("SELECT * FROM chat_visit ORDER BY startedAt DESC LIMIT 1") suspend fun latestVisit(): VisitEntity?
    @Query("SELECT * FROM chat_visit WHERE id = :id") suspend fun visit(id: Long): VisitEntity?

    /** Lazy paging: visits older than [before], newest first. */
    @Query("SELECT * FROM chat_visit WHERE startedAt < :before ORDER BY startedAt DESC LIMIT :limit")
    suspend fun visitsBefore(before: Long, limit: Int): List<VisitEntity>

    @Query("SELECT * FROM chat_message WHERE visitId = :visitId ORDER BY createdAt, id") suspend fun messages(visitId: Long): List<MessageEntity>
    @Query("SELECT * FROM chat_message WHERE visitId = :visitId ORDER BY createdAt DESC, id DESC LIMIT :n")
    suspend fun lastMessages(visitId: Long, n: Int): List<MessageEntity>

    @Query("SELECT * FROM chat_visit WHERE summary IS NOT NULL AND id != :exceptId ORDER BY startedAt DESC LIMIT :n")
    suspend fun recentSummaries(exceptId: Long, n: Int): List<VisitEntity>
    @Query("SELECT * FROM chat_visit WHERE (summary IS NULL OR summary LIKE '%' || char(8203)) AND id != :exceptId ORDER BY startedAt") suspend fun unsummarised(exceptId: Long): List<VisitEntity>

    @Query("SELECT * FROM chat_prescription ORDER BY givenAtDay DESC, id DESC") suspend fun prescriptions(): List<PrescriptionEntity>
    @Query("SELECT * FROM chat_goal ORDER BY id") suspend fun goals(): List<GoalEntity>

    @Query("DELETE FROM chat_message") suspend fun deleteMessages()
    @Query("DELETE FROM chat_visit") suspend fun deleteVisits()
    @Query("DELETE FROM chat_prescription") suspend fun deletePrescriptions()
    @Query("DELETE FROM chat_goal") suspend fun deleteGoals()

    /** Burn the records: everything goes in one transaction (GDM-5.2). */
    @Transaction
    suspend fun burnAll() {
        deleteMessages(); deleteVisits(); deletePrescriptions(); deleteGoals()
    }
}
