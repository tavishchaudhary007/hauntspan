package com.watchage.data.db

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [HealthSnapshot::class, com.watchage.data.chat.VisitEntity::class, com.watchage.data.chat.MessageEntity::class, com.watchage.data.chat.PrescriptionEntity::class, com.watchage.data.chat.GoalEntity::class],
    version = 4,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4)]
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun healthSnapshotDao(): HealthSnapshotDao
    abstract fun chatDao(): com.watchage.data.chat.ChatDao
}
