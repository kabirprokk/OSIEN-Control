package com.control.os.core

import java.util.UUID

enum class AssistantState {
    IDLE,
    LISTENING,
    UNDERSTANDING,
    SPEAKING,
    EXECUTING,
    MULTITASKING,
    COMPLETED,
    ERROR
}

enum class CommandRoutingTier(val label: String) {
    TIER_0_CACHED_DETERMINISTIC("Deterministic Native"),
    TIER_1_LIGHTWEIGHT_INTENT("Lightweight Intent"),
    TIER_2_CONTEXTUAL_PLANNER("Contextual Multi-Tool Planner"),
    TIER_3_CLOUD_REASONING("Optional Cloud Reasoning")
}

enum class ExecutionStepStatus {
    PENDING,
    PREPARING,
    RUNNING,
    AWAITING_CONFIRMATION,
    SUCCEEDED,
    FAILED,
    CANCELLED,
    SKIPPED
}

data class ExecutionStep(
    val id: String = UUID.randomUUID().toString(),
    val toolId: String,
    val toolName: String,
    val args: Map<String, String> = emptyMap(),
    val dependsOn: List<String> = emptyList(),
    val status: ExecutionStepStatus = ExecutionStepStatus.PENDING,
    val riskLevel: ToolRiskLevel = ToolRiskLevel.LOW,
    val result: ToolResult? = null,
    val latencyMs: Double = 0.0,
    val attempts: Int = 0
)

data class ExecutionPlan(
    val id: String = UUID.randomUUID().toString(),
    val rawCommand: String,
    val routingTier: CommandRoutingTier,
    val steps: List<ExecutionStep>,
    val confidence: Float = 1.0f,
    val routingLatencyMs: Double = 0.0,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class ExecutionReport(
    val plan: ExecutionPlan,
    val completedSteps: List<ExecutionStep>,
    val totalLatencyMs: Double,
    val allSucceeded: Boolean,
    val summary: String,
    val spokenSummary: String
)

sealed class ControlEvent {
    data class StateChanged(val state: AssistantState) : ControlEvent()
    data class PartialTranscript(val text: String) : ControlEvent()
    data class FinalTranscript(val text: String) : ControlEvent()
    data class WakeWordTriggered(val phrase: String, val detectionLatencyMs: Double) : ControlEvent()
    data class PlanPrepared(val plan: ExecutionPlan) : ControlEvent()
    data class StepUpdated(val planId: String, val step: ExecutionStep) : ControlEvent()
    data class PlanCompleted(val report: ExecutionReport) : ControlEvent()
    data class ConfirmationRequired(val planId: String, val step: ExecutionStep, val reason: String) : ControlEvent()
    data class ErrorOccurred(val message: String) : ControlEvent()
}
