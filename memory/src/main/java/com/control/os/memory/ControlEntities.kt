package com.control.os.memory

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

@Serializable
@Entity(
    tableName = "memory_entries",
    indices = [Index("category"), Index("key", unique = true)]
)
data class MemoryEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val key: String,
    val value: String,
    val category: String, // alias_app, alias_contact, preference, routine, vocabulary, correction, fact
    val encrypted: Boolean = false,
    val usageCount: Int = 1,
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "command_history", indices = [Index("executedAtMs")])
data class CommandHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val rawCommand: String,
    val routingTier: String,
    val toolsInvoked: String,
    val succeeded: Boolean,
    val latencyMs: Double,
    val summary: String,
    val executedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "audit_logs", indices = [Index("timestampMs")])
data class AuditLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val toolId: String,
    val riskLevel: String,
    val argsSummary: String,
    val authorized: Boolean,
    val succeeded: Boolean,
    val message: String,
    val timestampMs: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "automation_rules")
data class AutomationRuleEntity(
    @PrimaryKey val id: String,
    val name: String,
    val triggerType: String, // manual, time, battery_low, charging, wifi_connected, bluetooth, notification
    val triggerConfig: String,
    val actionsJson: String,
    val enabled: Boolean = true,
    val preAuthorized: Boolean = false,
    val runCount: Int = 0,
    val lastRunMs: Long = 0L
)

@Serializable
@Entity(tableName = "notes")
data class NoteEntity(
    @PrimaryKey val id: String,
    val title: String,
    val body: String,
    val tags: String = "",
    val pinned: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "tasks")
data class TaskEntity(
    @PrimaryKey val id: String,
    val title: String,
    val priority: Int = 2, // 1=High, 2=Normal, 3=Low
    val dueAtMs: Long? = null,
    val completed: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "checklists")
data class ChecklistEntity(
    @PrimaryKey val id: String,
    val name: String,
    val itemsJson: String, // JSON array of {text, checked}
    val updatedAtMs: Long = System.currentTimeMillis()
)
