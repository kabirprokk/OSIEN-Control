package com.control.os.memory

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ControlDao {
    // Memory
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMemory(entry: MemoryEntryEntity)

    @Query("SELECT * FROM memory_entries ORDER BY usageCount DESC, updatedAtMs DESC")
    suspend fun getAllMemories(): List<MemoryEntryEntity>

    @Query("SELECT * FROM memory_entries ORDER BY updatedAtMs DESC")
    fun observeMemories(): Flow<List<MemoryEntryEntity>>

    @Query("SELECT * FROM memory_entries WHERE `key` = :key LIMIT 1")
    suspend fun getMemoryByKey(key: String): MemoryEntryEntity?

    @Query("DELETE FROM memory_entries WHERE `key` = :key")
    suspend fun deleteMemoryByKey(key: String)

    @Query("DELETE FROM memory_entries")
    suspend fun clearAllMemories()

    // Command History
    @Insert
    suspend fun insertCommandHistory(entry: CommandHistoryEntity)

    @Query("SELECT * FROM command_history ORDER BY executedAtMs DESC LIMIT :limit")
    suspend fun getRecentCommands(limit: Int = 50): List<CommandHistoryEntity>

    // Audit Logs
    @Insert
    suspend fun insertAuditLog(log: AuditLogEntity)

    @Query("SELECT * FROM audit_logs ORDER BY timestampMs DESC LIMIT :limit")
    suspend fun getRecentAuditLogs(limit: Int = 100): List<AuditLogEntity>

    // Automation Rules
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAutomationRule(rule: AutomationRuleEntity)

    @Query("SELECT * FROM automation_rules ORDER BY name ASC")
    suspend fun getAllAutomationRules(): List<AutomationRuleEntity>

    @Query("DELETE FROM automation_rules WHERE id = :id")
    suspend fun deleteAutomationRule(id: String)

    // Notes
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNote(note: NoteEntity)

    @Query("SELECT * FROM notes ORDER BY pinned DESC, updatedAtMs DESC")
    suspend fun getAllNotes(): List<NoteEntity>

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun deleteNote(id: String)

    // Tasks
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTask(task: TaskEntity)

    @Query("SELECT * FROM tasks ORDER BY completed ASC, priority ASC, createdAtMs DESC")
    suspend fun getAllTasks(): List<TaskEntity>

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun deleteTask(id: String)

    // Checklists
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertChecklist(checklist: ChecklistEntity)

    @Query("SELECT * FROM checklists ORDER BY updatedAtMs DESC")
    suspend fun getAllChecklists(): List<ChecklistEntity>

    @Query("DELETE FROM checklists WHERE id = :id")
    suspend fun deleteChecklist(id: String)
}
