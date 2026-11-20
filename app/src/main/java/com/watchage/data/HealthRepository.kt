package com.watchage.data

import com.watchage.data.db.HealthSnapshot
import com.watchage.engine.AgeResult
import kotlinx.coroutines.flow.Flow

interface HealthRepository {
    /** All snapshots, newest first. */
    fun observeAll(): Flow<List<HealthSnapshot>>

    /** Latest [n] snapshots, newest first. */
    fun observeRecent(n: Int): Flow<List<HealthSnapshot>>

    /** Compute current age result synchronously. */
    suspend fun computeAgeResult(chronologicalAge: Double): AgeResult

    /** Row count (for the 21-day gate). */
    suspend fun snapshotCount(): Int

    /** Sync historical health data from Samsung Health. Returns number of snapshots saved. */
    suspend fun syncFromHealth(windowDays: Int = 60): Int

    /** Updates chronological age across all stored snapshots. */
    suspend fun updateChronologicalAge(age: Double)
}
