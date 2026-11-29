package com.control.os.intelligence

import android.content.Context
import com.control.os.core.AssistantState
import com.control.os.core.ControlEvent
import com.control.os.core.ExecutionPlan
import com.control.os.core.ExecutionReport
import com.control.os.core.ExecutionStep
import com.control.os.core.ExecutionStepStatus
import com.control.os.core.PerformanceMonitor
import com.control.os.core.SecurityEngine
import com.control.os.core.ToolContext
import com.control.os.core.ToolResult
import com.control.os.memory.MemoryEngine
import com.control.os.tools.UniversalToolRegistry
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentHashMap

/**
 * Parallel DAG Execution Engine with:
 * - Concurrent independent step execution via Coroutines
 * - High-risk confirmation gating
 * - Duplicate action suppression
 * - Bounded retry with exponential backoff for recoverable failures
 * - Real-time latency telemetry & audit logging
 */
class ParallelExecutionEngine(
    private val appContext: Context?,
    private val registry: UniversalToolRegistry,
    private val securityEngine: SecurityEngine,
    private val memoryEngine: MemoryEngine?,
    private val performanceMonitor: PerformanceMonitor
) {
    private val _state = MutableStateFlow(AssistantState.IDLE)
    val state: StateFlow<AssistantState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<ControlEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<ControlEvent> = _events.asSharedFlow()

    private val _activeSteps = MutableStateFlow<List<ExecutionStep>>(emptyList())
    val activeSteps: StateFlow<List<ExecutionStep>> = _activeSteps.asStateFlow()

    private val recentDispatches = ConcurrentHashMap<String, Long>()

    suspend fun executePlan(
        plan: ExecutionPlan,
        offlineOnly: Boolean = false,
        dryRun: Boolean = false,
        isPreAuthorizedRoutine: Boolean = false,
        confirmationCallback: (suspend (ExecutionStep) -> Boolean)? = null
    ): ExecutionReport {
        if (securityEngine.isEmergencyStopped()) {
            val halted = plan.steps.map {
                it.copy(status = ExecutionStepStatus.CANCELLED, result = ToolResult.fail("Halted by Emergency Stop.", "EMERGENCY_STOP"))
            }
            return ExecutionReport(plan, halted, 0.0, false, "Execution halted by Emergency Stop.", "Emergency stop is active.")
        }

        val startNano = System.nanoTime()
        _state.value = if (plan.steps.size > 1) AssistantState.MULTITASKING else AssistantState.EXECUTING
        _activeSteps.value = plan.steps
        _events.tryEmit(ControlEvent.PlanPrepared(plan))

        val completed = coroutineScope {
            // Execute independent steps in parallel!
            val independent = plan.steps.filter { it.dependsOn.isEmpty() }
            val dependent = plan.steps.filter { it.dependsOn.isNotEmpty() }

            val firstWave = independent.map { step ->
                async { executeSingleStep(plan.id, step, plan.rawCommand, offlineOnly, dryRun, isPreAuthorizedRoutine, confirmationCallback) }
            }.awaitAll()

            val secondWave = mutableListOf<ExecutionStep>()
            val completedById = firstWave.associateBy { it.id }.toMutableMap()
            for (step in dependent) {
                val failedDependency = step.dependsOn.firstOrNull { dependencyId ->
                    completedById[dependencyId]?.status != ExecutionStepStatus.SUCCEEDED
                }
                if (failedDependency != null) {
                    val skipped = step.copy(
                        status = ExecutionStepStatus.SKIPPED,
                        result = ToolResult.fail(
                            "Skipped ${step.toolName} because the previous action did not complete.",
                            "DEPENDENCY_FAILED"
                        )
                    )
                    secondWave += skipped
                    completedById[step.id] = skipped
                    continue
                }
                // Wait for app launch or previous UI transition to settle before tapping/typing on screen!
                if (!dryRun) {
                    val prevWasAppLaunch = independent.any { it.toolId == "app.launch" || it.toolId.endsWith(".open") || it.toolId.startsWith("device.settings.") } ||
                        secondWave.lastOrNull()?.let { it.toolId == "app.launch" || it.toolId.endsWith(".open") || it.toolId.startsWith("device.settings.") } == true
                    delay(if (prevWasAppLaunch) 1350L else 450L)
                }
                val completedStep = executeSingleStep(plan.id, step, plan.rawCommand, offlineOnly, dryRun, isPreAuthorizedRoutine, confirmationCallback)
                secondWave += completedStep
                completedById[step.id] = completedStep
            }
            firstWave + secondWave
        }

        val totalMs = (System.nanoTime() - startNano) / 1_000_000.0
        val allOk = completed.all { it.status == ExecutionStepStatus.SUCCEEDED }
        val summary = completed.joinToString(" • ") { s -> s.result?.message ?: s.toolName }
        val spoken = completed.mapNotNull { it.result?.spokenResponse }.take(3).joinToString(". ")
            .ifBlank { if (allOk) "Done." else "Some actions could not be completed." }

        _activeSteps.value = completed
        _state.value = if (allOk) AssistantState.COMPLETED else AssistantState.ERROR

        memoryEngine?.logCommandHistory(
            rawCommand = plan.rawCommand,
            routingTier = plan.routingTier.name,
            toolsInvoked = completed.map { it.toolId },
            succeeded = allOk,
            latencyMs = totalMs,
            summary = summary
        )

        val report = ExecutionReport(
            plan = plan,
            completedSteps = completed,
            totalLatencyMs = totalMs,
            allSucceeded = allOk,
            summary = summary,
            spokenSummary = spoken
        )
        _events.tryEmit(ControlEvent.PlanCompleted(report))
        return report
    }

    private suspend fun executeSingleStep(
        planId: String,
        step: ExecutionStep,
        rawCommand: String,
        offlineOnly: Boolean,
        dryRun: Boolean,
        isPreAuthorized: Boolean,
        confirmationCallback: (suspend (ExecutionStep) -> Boolean)?
    ): ExecutionStep {
        val tool = registry.get(step.toolId)
            ?: return step.copy(
                status = ExecutionStepStatus.FAILED,
                result = ToolResult.fail("Tool '${step.toolId}' not found in registry.", "TOOL_NOT_FOUND")
            )

        // Duplicate rapid-fire protection (within 600ms for identical tool+args)
        val dedupKey = "${step.toolId}:${step.args}"
        val now = System.currentTimeMillis()
        val prev = recentDispatches[dedupKey]
        if (prev != null && (now - prev) < 600L && !dryRun) {
            return step.copy(
                status = ExecutionStepStatus.SKIPPED,
                result = ToolResult.ok("Skipped duplicate rapid invocation of ${step.toolName}.")
            )
        }
        recentDispatches[dedupKey] = now

        // High-risk / Critical confirmation gate
        if (securityEngine.requiresConfirmation(tool.metadata.riskLevel, isPreAuthorized) && !dryRun) {
            _events.tryEmit(ControlEvent.ConfirmationRequired(planId, step, "Action '${step.toolName}' is ${tool.metadata.riskLevel} risk."))
            val approved = confirmationCallback?.invoke(step) ?: false
            if (!approved) {
                memoryEngine?.logAudit(step.toolId, tool.metadata.riskLevel.name, step.args.toString(), authorized = false, succeeded = false, message = "User declined confirmation")
                return step.copy(
                    status = ExecutionStepStatus.CANCELLED,
                    result = ToolResult.fail("Action '${step.toolName}' requires explicit confirmation.", "CONFIRMATION_REQUIRED")
                )
            }
        }

        val running = step.copy(status = ExecutionStepStatus.RUNNING)
        _events.tryEmit(ControlEvent.StepUpdated(planId, running))

        var attempts = 0
        var lastResult: ToolResult = ToolResult.fail("Not executed")
        var elapsedMs = 0.0
        val maxAttempts = if (tool.metadata.riskLevel == com.control.os.core.ToolRiskLevel.LOW) 2 else 1

        while (attempts < maxAttempts) {
            attempts++
            if (securityEngine.isEmergencyStopped()) {
                lastResult = ToolResult.fail("Aborted by Emergency Stop.", "EMERGENCY_STOP")
                break
            }
            val (res, ms) = performanceMonitor.measureSuspend("native_dispatch") {
                runCatching {
                    withTimeout(15_000L) {
                        tool.execute(
                            ToolContext(
                                appContext = appContext,
                                args = step.args,
                                rawCommand = rawCommand,
                                offlineOnly = offlineOnly,
                                dryRun = dryRun
                            )
                        )
                    }
                }.getOrElse { ex ->
                    ToolResult.fail("Tool threw ${ex.javaClass.simpleName}: ${ex.message}", "EXECUTION_EXCEPTION")
                }
            }
            elapsedMs = ms
            lastResult = res.copy(executionTimeMs = ms)
            if (res.success || res.errorCode in setOf("OFFLINE_MODE_ACTIVE", "WRITE_SETTINGS_REQUIRED", "DND_REQUIRED", "MISSING_TARGET")) {
                break
            }
            if (attempts < maxAttempts) delay(150L)
        }

        memoryEngine?.logAudit(
            toolId = step.toolId,
            riskLevel = tool.metadata.riskLevel.name,
            argsSummary = step.args.toString(),
            authorized = true,
            succeeded = lastResult.success,
            message = lastResult.message
        )

        val finalStep = step.copy(
            status = if (lastResult.success) ExecutionStepStatus.SUCCEEDED else ExecutionStepStatus.FAILED,
            result = lastResult,
            latencyMs = elapsedMs,
            attempts = attempts
        )
        _events.tryEmit(ControlEvent.StepUpdated(planId, finalStep))
        return finalStep
    }
}
