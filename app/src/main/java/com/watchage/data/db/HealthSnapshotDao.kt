package com.watchage.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface HealthSnapshotDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(snapshot: HealthSnapshot)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(snapshots: List<HealthSnapshot>)

    /** Most recent N days, ordered newest first. */
    @Query("SELECT * FROM health_snapshots ORDER BY date DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<HealthSnapshot>>

    /** All rows ordered newest first — for Trends chart. */
    @Query("SELECT * FROM health_snapshots ORDER BY date DESC")
    fun observeAll(): Flow<List<HealthSnapshot>>

    /** Last 21 rows for the AgeModel window. */
    @Query("SELECT * FROM health_snapshots ORDER BY date DESC LIMIT 21")
    suspend fun getLast21(): List<HealthSnapshot>

    /** Up to 180 rows (6 months) for full calibration and trend evaluation (SPEC Sec 7.5). */
    @Query("SELECT * FROM health_snapshots ORDER BY date DESC LIMIT 180")
    suspend fun getLast180(): List<HealthSnapshot>

    /** Row count — for the 21-day gate check. */
    @Query("SELECT COUNT(*) FROM health_snapshots")
    suspend fun count(): Int

    /** Latest snapshot — for the Probe screen. */
    @Query("SELECT * FROM health_snapshots ORDER BY date DESC LIMIT 1")
    suspend fun getLatest(): HealthSnapshot?

    @Query("UPDATE health_snapshots SET chronologicalAge = :age")
    suspend fun updateChronologicalAge(age: Double)

    @Query("DELETE FROM health_snapshots")
    suspend fun deleteAll()
}
