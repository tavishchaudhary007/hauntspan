package com.watchage.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [HealthSnapshot::class],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun healthSnapshotDao(): HealthSnapshotDao
}
