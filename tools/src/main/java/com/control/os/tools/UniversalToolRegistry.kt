package com.control.os.tools

import com.control.os.core.ControlTool
import com.control.os.core.ToolCategory
import com.control.os.core.ToolExtension
import java.util.concurrent.ConcurrentHashMap

data class ToolSearchMatch(
    val tool: ControlTool,
    val score: Double
)

data class RegistryValidationReport(
    val totalTools: Int,
    val uniqueIds: Int,
    val duplicateIds: List<String>,
    val countsByCategory: Map<ToolCategory, Int>,
    val isValid: Boolean
)

/**
 * Extensible Universal Tool Registry with sub-millisecond inverted-index search
 * across 1,000+ registered tools and public ToolExtension SDK support.
 */
class UniversalToolRegistry {

    private val toolsById = ConcurrentHashMap<String, ControlTool>()
    private val invertedIndex = ConcurrentHashMap<String, MutableSet<String>>()
    private val duplicateIds = mutableListOf<String>()
    private val loadedExtensions = mutableListOf<String>()

    fun register(tool: ControlTool) {
        val id = tool.metadata.id
        if (toolsById.containsKey(id)) {
            synchronized(duplicateIds) { duplicateIds.add(id) }
            return
        }
        toolsById[id] = tool
        indexTool(tool)
    }

    fun registerAll(tools: List<ControlTool>) {
        tools.forEach { register(it) }
    }

    fun registerExtension(extension: ToolExtension): Int {
        val provided = extension.provideTools()
        registerAll(provided)
        synchronized(loadedExtensions) {
            loadedExtensions.add("${extension.extensionId}@${extension.version}")
        }
        return provided.size
    }

    private fun indexTool(tool: ControlTool) {
        val meta = tool.metadata
        val tokens = buildSet {
            addAll(tokenize(meta.id))
            addAll(tokenize(meta.name))
            addAll(tokenize(meta.description))
            addAll(tokenize(meta.category.displayName))
            meta.keywords.forEach { addAll(tokenize(it)) }
        }
        for (token in tokens) {
            invertedIndex.computeIfAbsent(token) { ConcurrentHashMap.newKeySet() }.add(meta.id)
        }
    }

    fun get(id: String): ControlTool? = toolsById[id]

    fun allTools(): List<ControlTool> = toolsById.values.sortedBy { it.metadata.id }

    fun byCategory(category: ToolCategory): List<ControlTool> =
        toolsById.values.filter { it.metadata.category == category }.sortedBy { it.metadata.name }

    fun count(): Int = toolsById.size

    fun countsByCategory(): Map<ToolCategory, Int> =
        ToolCategory.entries.associateWith { cat -> toolsById.values.count { it.metadata.category == cat } }

    fun extensions(): List<String> = synchronized(loadedExtensions) { loadedExtensions.toList() }

    /**
     * Sub-millisecond inverted-index BM25-inspired semantic tool search.
     */
    fun search(query: String, limit: Int = 10, categoryFilter: ToolCategory? = null): List<ToolSearchMatch> {
        val qTokens = tokenize(query)
        if (qTokens.isEmpty()) {
            return toolsById.values
                .filter { categoryFilter == null || it.metadata.category == categoryFilter }
                .sortedBy { it.metadata.name }
                .take(limit)
                .map { ToolSearchMatch(it, 1.0) }
        }

        val scores = HashMap<String, Double>(64)
        val totalDocs = toolsById.size.coerceAtLeast(1).toDouble()

        for (token in qTokens) {
            val exactPosting = invertedIndex[token]
            if (exactPosting != null) {
                val idf = kotlin.math.ln(1.0 + totalDocs / (exactPosting.size + 1.0))
                for (id in exactPosting) {
                    scores[id] = (scores[id] ?: 0.0) + idf * 2.5
                }
            }
        }
        // Only run prefix scan when exact token hits are sparse
        if (scores.size < limit) {
            for (token in qTokens) {
                if (token.length >= 3) {
                    for ((indexedToken, ids) in invertedIndex) {
                        if (indexedToken != token && indexedToken.startsWith(token)) {
                            val idf = kotlin.math.ln(1.0 + totalDocs / (ids.size + 1.0))
                            for (id in ids) {
                                scores[id] = (scores[id] ?: 0.0) + idf * 1.1
                            }
                        }
                    }
                }
            }
        }

        val lowerQuery = query.lowercase().trim()
        return scores.entries.mapNotNull { (id, baseScore) ->
            val tool = toolsById[id] ?: return@mapNotNull null
            if (categoryFilter != null && tool.metadata.category != categoryFilter) return@mapNotNull null
            var bonus = 0.0
            val nameLower = tool.metadata.name.lowercase()
            if (nameLower == lowerQuery || tool.metadata.id == lowerQuery) bonus += 15.0
            else if (nameLower.contains(lowerQuery)) bonus += 6.0
            if (tool.metadata.keywords.any { it.equals(lowerQuery, ignoreCase = true) }) bonus += 10.0
            ToolSearchMatch(tool, baseScore + bonus)
        }.sortedByDescending { it.score }.take(limit)
    }

    fun validateIntegrity(): RegistryValidationReport {
        val dups = synchronized(duplicateIds) { duplicateIds.toList() }
        val validMeta = toolsById.values.all {
            it.metadata.id.isNotBlank() && it.metadata.name.isNotBlank() && it.metadata.description.isNotBlank()
        }
        return RegistryValidationReport(
            totalTools = toolsById.size,
            uniqueIds = toolsById.keys.size,
            duplicateIds = dups,
            countsByCategory = countsByCategory(),
            isValid = dups.isEmpty() && validMeta && toolsById.size >= 1000
        )
    }

    private fun tokenize(text: String): List<String> =
        text.lowercase()
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
            .split(" ")
            .filter { it.length >= 2 }
}
