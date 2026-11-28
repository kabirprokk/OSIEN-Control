package com.control.os.memory

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        MemoryEntryEntity::class,
        CommandHistoryEntity::class,
        AuditLogEntity::class,
        AutomationRuleEntity::class,
        NoteEntity::class,
        TaskEntity::class,
        ChecklistEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class ControlDatabase : RoomDatabase() {
    abstract fun controlDao(): ControlDao

    companion object {
        @Volatile
        private var INSTANCE: ControlDatabase? = null

        fun getInstance(context: Context): ControlDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    ControlDatabase::class.java,
                    "control_os.db"
                ).fallbackToDestructiveMigration(dropAllTables = true).build().also { INSTANCE = it }
            }
        }
    }
}
