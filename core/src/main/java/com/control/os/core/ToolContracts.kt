package com.control.os.core

import android.content.Context
import kotlinx.serialization.Serializable

enum class ToolCategory(val displayName: String) {
    COMMUNICATION("Communication"),
    SMARTPHONE_CONTROL("Smartphone Control"),
    APPLICATION_AUTOMATION("Application Automation"),
    PRODUCTIVITY("Productivity"),
    MEDIA_AND_FILES("Media & Files"),
    INTERNET_AND_INFO("Internet & Info"),
    INTELLIGENT_AUTOMATION("Intelligent Automation"),
    ADVANCED_INTELLIGENCE("Advanced Intelligence")
}

enum class ToolParameterType {
    STRING,
    INTEGER,
    DOUBLE,
    BOOLEAN,
    LIST,
    JSON
}

@Serializable
data class ToolParameter(
    val name: String,
    val type: ToolParameterType,
    val description: String,
    val required: Boolean = false,
    val defaultValue: String? = null
)

enum class ToolRiskLevel {
    LOW,       // Execute immediately without confirmation
    MEDIUM,    // Execute immediately, log audit trail
    HIGH,      // Require user confirmation unless pre-authorized
    CRITICAL   // Require explicit biometric/PIN authentication
}

enum class ToolAvailability {
    WORKING,
    PERMISSION_DEPENDENT,
    DEVICE_DEPENDENT,
    REQUIRES_NETWORK,
    UNAVAILABLE
}

data class ToolMetadata(
    val id: String,
    val name: String,
    val description: String,
    val category: ToolCategory,
    val parameters: List<ToolParameter> = emptyList(),
    val requiredPermissions: List<String> = emptyList(),
    val minApiLevel: Int = 26,
    val riskLevel: ToolRiskLevel = ToolRiskLevel.LOW,
    val availability: ToolAvailability = ToolAvailability.WORKING,
    val offlineCapable: Boolean = true,
    val keywords: List<String> = emptyList(),
    val dependencies: List<String> = emptyList()
)

data class ToolResult(
    val success: Boolean,
    val message: String,
    val data: Map<String, Any?> = emptyMap(),
    val verified: Boolean = true,
    val errorCode: String? = null,
    val executionTimeMs: Double = 0.0,
    val spokenResponse: String? = null
) {
    companion object {
        fun ok(
            message: String,
            data: Map<String, Any?> = emptyMap(),
            spoken: String? = null,
            verified: Boolean = true
        ) = ToolResult(
            success = true,
            message = message,
            data = data,
            verified = verified,
            spokenResponse = spoken ?: message
        )

        fun fail(
            message: String,
            errorCode: String = "EXECUTION_ERROR",
            data: Map<String, Any?> = emptyMap()
        ) = ToolResult(
            success = false,
            message = message,
            data = data,
            verified = false,
            errorCode = errorCode,
            spokenResponse = message
        )
    }
}

data class ToolContext(
    val appContext: Context?,
    val args: Map<String, String> = emptyMap(),
    val rawCommand: String = "",
    val offlineOnly: Boolean = false,
    val dryRun: Boolean = false,
    val userAuthorized: Boolean = true,
    val services: Map<String, Any> = emptyMap()
) {
    fun stringArg(key: String, default: String = ""): String =
        args[key]?.trim()?.ifEmpty { default } ?: default

    fun intArg(key: String, default: Int = 0): Int =
        args[key]?.trim()?.toIntOrNull() ?: default

    fun doubleArg(key: String, default: Double = 0.0): Double =
        args[key]?.trim()?.toDoubleOrNull() ?: default

    fun boolArg(key: String, default: Boolean = false): Boolean =
        when (args[key]?.trim()?.lowercase()) {
            "true", "1", "yes", "on", "enable", "enabled" -> true
            "false", "0", "no", "off", "disable", "disabled" -> false
            else -> default
        }

    @Suppress("UNCHECKED_CAST")
    fun <T> service(key: String): T? = services[key] as? T
}

interface ControlTool {
    val metadata: ToolMetadata
    suspend fun execute(context: ToolContext): ToolResult
}

/**
 * Public Tool Development SDK interface allowing external modules or plugins
 * to register additional tools cleanly into CONTROL's Universal Tool Registry.
 */
interface ToolExtension {
    val extensionId: String
    val extensionName: String
    val version: String
    fun provideTools(): List<ControlTool>
}

class LambdaControlTool(
    override val metadata: ToolMetadata,
    private val block: suspend (ToolContext) -> ToolResult
) : ControlTool {
    override suspend fun execute(context: ToolContext): ToolResult = block(context)
}
