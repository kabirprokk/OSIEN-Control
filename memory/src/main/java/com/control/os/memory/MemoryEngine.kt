package com.control.os.memory

import android.content.Context
import com.control.os.core.SecurityEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Privacy-first local Memory Engine.
 * Maintains an ultra-fast hot in-memory cache (<1 ms reads) backed by Room SQLite persistence
 * and AES-256-GCM encryption for sensitive personal entries.
 */
class MemoryEngine(
    context: Context?,
    private val securityEngine: SecurityEngine = SecurityEngine()
) {
    private val dao: ControlDao? = context?.let { ControlDatabase.getInstance(it).controlDao() }
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    private val memoryCache = ConcurrentHashMap<String, MemoryEntryEntity>()
    private val notesCache = ConcurrentHashMap<String, NoteEntity>()
    private val tasksCache = ConcurrentHashMap<String, TaskEntity>()
    private val checklistsCache = ConcurrentHashMap<String, ChecklistEntity>()
    private val rulesCache = ConcurrentHashMap<String, AutomationRuleEntity>()
    private val auditCache = ArrayDeque<AuditLogEntity>()
    private val historyCache = ArrayDeque<CommandHistoryEntity>()

    private val _memoriesFlow = MutableStateFlow<List<MemoryEntryEntity>>(emptyList())
    val memoriesFlow: StateFlow<List<MemoryEntryEntity>> = _memoriesFlow.asStateFlow()

    suspend fun warmUp() {
        val d = dao ?: return
        d.getAllMemories().forEach { memoryCache[it.key] = it }
        d.getAllNotes().forEach { notesCache[it.id] = it }
        d.getAllTasks().forEach { tasksCache[it.id] = it }
        d.getAllChecklists().forEach { checklistsCache[it.id] = it }
        d.getAllAutomationRules().forEach { rulesCache[it.id] = it }
        val recentAudits = d.getRecentAuditLogs(100)
        synchronized(auditCache) {
            auditCache.clear()
            auditCache.addAll(recentAudits)
        }
        val recentCmds = d.getRecentCommands(50)
        synchronized(historyCache) {
            historyCache.clear()
            historyCache.addAll(recentCmds)
        }
        publishMemories()
    }

    suspend fun remember(
        key: String,
        value: String,
        category: String = "preference",
        encrypt: Boolean = false
    ): MemoryEntryEntity {
        val normKey = key.trim().lowercase()
        val storedVal = if (encrypt) securityEngine.encrypt(value) else value
        val existing = memoryCache[normKey]
        val entry = MemoryEntryEntity(
            id = existing?.id ?: 0,
            key = normKey,
            value = storedVal,
            category = category,
            encrypted = encrypt,
            usageCount = (existing?.usageCount ?: 0) + 1,
            updatedAtMs = System.currentTimeMillis()
        )
        memoryCache[normKey] = entry
        dao?.upsertMemory(entry)
        publishMemories()
        return entry
    }

    fun recall(key: String): String? {
        val entry = memoryCache[key.trim().lowercase()] ?: return null
        return if (entry.encrypted) runCatching { securityEngine.decrypt(entry.value) }.getOrNull() else entry.value
    }

    fun resolveAlias(phrase: String, category: String? = null): String? {
        val norm = phrase.trim().lowercase()
        memoryCache[norm]?.let {
            if (category == null || it.category == category) {
                return if (it.encrypted) runCatching { securityEngine.decrypt(it.value) }.getOrNull() else it.value
            }
        }
        return memoryCache.values
            .filter { category == null || it.category == category }
            .firstOrNull { norm.contains(it.key) || it.key.contains(norm) }
            ?.let { if (it.encrypted) runCatching { securityEngine.decrypt(it.value) }.getOrNull() else it.value }
    }

    /**
     * Lightweight local semantic retrieval over personal memories using token overlap + usage boost.
     */
    fun searchMemories(query: String, limit: Int = 10): List<MemoryEntryEntity> {
        val tokens = query.lowercase().split(Regex("\\W+")).filter { it.length >= 2 }.toSet()
        if (tokens.isEmpty()) return memoryCache.values.sortedByDescending { it.updatedAtMs }.take(limit)
        return memoryCache.values.mapNotNull { entry ->
            val plainVal = if (entry.encrypted) "" else entry.value
            val haystack = "${entry.key} ${entry.category} $plainVal".lowercase()
            val hits = tokens.count { haystack.contains(it) }
            if (hits == 0) null else entry to (hits * 10 + entry.usageCount)
        }.sortedByDescending { it.second }.take(limit).map { it.first }
    }

    fun listMemories(category: String? = null): List<MemoryEntryEntity> =
        memoryCache.values
            .filter { category == null || it.category == category }
            .sortedByDescending { it.updatedAtMs }

    suspend fun forget(key: String): Boolean {
        val norm = key.trim().lowercase()
        val removed = memoryCache.remove(norm) != null
        dao?.deleteMemoryByKey(norm)
        publishMemories()
        return removed
    }

    suspend fun clearAllMemories() {
        memoryCache.clear()
        dao?.clearAllMemories()
        publishMemories()
    }

    fun exportMemoriesJson(): String {
        val plain = memoryCache.values.map {
            if (it.encrypted) it.copy(value = "[ENCRYPTED]") else it
        }
        return json.encodeToString(plain)
    }

    // --- Productivity Storage (Notes, Tasks, Checklists) ---

    suspend fun saveNote(title: String, body: String, tags: String = "", pinned: Boolean = false): NoteEntity {
        val note = NoteEntity(UUID.randomUUID().toString(), title, body, tags, pinned, System.currentTimeMillis())
        notesCache[note.id] = note
        dao?.upsertNote(note)
        return note
    }

    fun listNotes(query: String = ""): List<NoteEntity> {
        val q = query.trim().lowercase()
        return notesCache.values
            .filter { q.isEmpty() || it.title.lowercase().contains(q) || it.body.lowercase().contains(q) || it.tags.lowercase().contains(q) }
            .sortedWith(compareByDescending<NoteEntity> { it.pinned }.thenByDescending { it.updatedAtMs })
    }

    suspend fun deleteNote(id: String): Boolean {
        val removed = notesCache.remove(id) != null
        dao?.deleteNote(id)
        return removed
    }

    suspend fun saveTask(title: String, priority: Int = 2, dueAtMs: Long? = null): TaskEntity {
        val task = TaskEntity(UUID.randomUUID().toString(), title, priority, dueAtMs, false, System.currentTimeMillis())
        tasksCache[task.id] = task
        dao?.upsertTask(task)
        return task
    }

    suspend fun completeTask(idOrQuery: String): TaskEntity? {
        val match = tasksCache[idOrQuery] ?: tasksCache.values.firstOrNull {
            !it.completed && it.title.lowercase().contains(idOrQuery.lowercase())
        } ?: return null
        val updated = match.copy(completed = true)
        tasksCache[updated.id] = updated
        dao?.upsertTask(updated)
        return updated
    }

    fun listTasks(includeCompleted: Boolean = false): List<TaskEntity> =
        tasksCache.values
            .filter { includeCompleted || !it.completed }
            .sortedWith(compareBy<TaskEntity> { it.completed }.thenBy { it.priority }.thenByDescending { it.createdAtMs })

    suspend fun saveChecklist(name: String, items: List<String>): ChecklistEntity {
        val itemsJson = json.encodeToString(items)
        val cl = ChecklistEntity(UUID.randomUUID().toString(), name, itemsJson, System.currentTimeMillis())
        checklistsCache[cl.id] = cl
        dao?.upsertChecklist(cl)
        return cl
    }

    fun listChecklists(): List<ChecklistEntity> = checklistsCache.values.sortedByDescending { it.updatedAtMs }

    // --- Automation Rules ---

    suspend fun saveAutomationRule(rule: AutomationRuleEntity) {
        rulesCache[rule.id] = rule
        dao?.upsertAutomationRule(rule)
    }

    fun listAutomationRules(): List<AutomationRuleEntity> = rulesCache.values.sortedBy { it.name }

    suspend fun deleteAutomationRule(id: String): Boolean {
        val removed = rulesCache.remove(id) != null
        dao?.deleteAutomationRule(id)
        return removed
    }

    // --- Audit & Command History ---

    suspend fun logAudit(
        toolId: String,
        riskLevel: String,
        argsSummary: String,
        authorized: Boolean,
        succeeded: Boolean,
        message: String
    ) {
        val entry = AuditLogEntity(
            toolId = toolId,
            riskLevel = riskLevel,
            argsSummary = securityEngine.redactSensitive(argsSummary),
            authorized = authorized,
            succeeded = succeeded,
            message = securityEngine.redactSensitive(message)
        )
        synchronized(auditCache) {
            auditCache.addFirst(entry)
            if (auditCache.size > 200) auditCache.removeLast()
        }
        dao?.insertAuditLog(entry)
    }

    fun recentAuditLogs(limit: Int = 50): List<AuditLogEntity> =
        synchronized(auditCache) { auditCache.take(limit) }

    suspend fun logCommandHistory(
        rawCommand: String,
        routingTier: String,
        toolsInvoked: List<String>,
        succeeded: Boolean,
        latencyMs: Double,
        summary: String
    ) {
        val entry = CommandHistoryEntity(
            rawCommand = rawCommand,
            routingTier = routingTier,
            toolsInvoked = toolsInvoked.joinToString(","),
            succeeded = succeeded,
            latencyMs = latencyMs,
            summary = summary
        )
        synchronized(historyCache) {
            historyCache.addFirst(entry)
            if (historyCache.size > 100) historyCache.removeLast()
        }
        dao?.insertCommandHistory(entry)
    }

    fun recentCommandHistory(limit: Int = 30): List<CommandHistoryEntity> =
        synchronized(historyCache) { historyCache.take(limit) }

    private fun publishMemories() {
        _memoriesFlow.value = memoryCache.values.sortedByDescending { it.updatedAtMs }
    }
}
