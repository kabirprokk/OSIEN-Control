package com.control.os.ui

import android.Manifest
import com.control.os.context.ContextEngine
import com.control.os.context.DeviceContextSnapshot
import com.control.os.core.AssistantState
import com.control.os.core.CommandRoutingTier
import com.control.os.core.ControlTool
import com.control.os.core.ExecutionPlan
import com.control.os.core.ExecutionReport
import com.control.os.core.ExecutionStep
import com.control.os.core.LatencyStats
import com.control.os.core.PerformanceMonitor
import com.control.os.core.PermissionManager
import com.control.os.core.PermissionStatusInfo
import com.control.os.core.SecurityEngine
import com.control.os.core.ToolCategory
import com.control.os.core.ToolRiskLevel
import com.control.os.intelligence.AgentOsLoopEngine
import com.control.os.intelligence.AiBrainMode
import com.control.os.intelligence.HybridIntentRouter
import com.control.os.intelligence.LocalLlmState
import com.control.os.intelligence.OnDeviceLocalLlmEngine
import com.control.os.intelligence.ParallelExecutionEngine
import com.control.os.memory.AuditLogEntity
import com.control.os.memory.MemoryEngine
import com.control.os.memory.MemoryEntryEntity
import com.control.os.tools.UniversalToolRegistry
import com.control.os.voice.ControlVoiceEngine
import com.control.os.voice.HeyControlWakeWordEngine
import com.control.os.voice.SpeechEvent
import com.control.os.voice.StreamingSpeechRecognizer
import com.control.os.voice.VoiceProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex

data class ControlUiState(
    val assistantState: AssistantState = AssistantState.IDLE,
    val liveTranscript: String = "",
    val lastSummary: String = "CONTROL ready. Tap the mic or a Speak shortcut to begin.",
    val lastRoutingTier: String = "",
    val lastLatencyMs: Double = 0.0,
    val activeSteps: List<ExecutionStep> = emptyList(),
    val audioAmplitude: Float = 0f,
    val isListening: Boolean = false,
    val readyShortcutActive: Boolean = false,
    val offlineOnly: Boolean = false,
    val emergencyStopped: Boolean = false,
    val voiceProvider: VoiceProvider = VoiceProvider.LOCAL_NEURAL_MALE,
    val totalToolCount: Int = 0,
    val deviceContext: DeviceContextSnapshot = DeviceContextSnapshot(),
    val memories: List<MemoryEntryEntity> = emptyList(),
    val auditLogs: List<AuditLogEntity> = emptyList(),
    val latencyStats: List<LatencyStats> = emptyList(),
    val permissions: List<PermissionStatusInfo> = emptyList(),
    val localLlm: LocalLlmState = LocalLlmState(),
    val pendingConfirmationStep: ExecutionStep? = null
)

class ControlController(
    val registry: UniversalToolRegistry,
    val router: HybridIntentRouter,
    val executor: ParallelExecutionEngine,
    val contextEngine: ContextEngine,
    val memoryEngine: MemoryEngine,
    val securityEngine: SecurityEngine,
    val performanceMonitor: PerformanceMonitor,
    val permissionManager: PermissionManager,
    val wakeWordEngine: HeyControlWakeWordEngine,
    val speechRecognizer: StreamingSpeechRecognizer,
    val voiceEngine: ControlVoiceEngine,
    val localLlmEngine: OnDeviceLocalLlmEngine? = null,
    val agentOsLoop: AgentOsLoopEngine? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _uiState = MutableStateFlow(
        ControlUiState(
            totalToolCount = registry.count(),
            permissions = permissionManager.getAllPermissionStatuses()
        )
    )
    val uiState: StateFlow<ControlUiState> = _uiState.asStateFlow()

    @Volatile
    private var onHapticFeedback: (() -> Unit)? = null

    @Volatile
    private var onRequestMicPermission: (() -> Unit)? = null

    @Volatile
    private var onToggleReadyShortcut: ((Boolean) -> Unit)? = null

    @Volatile
    private var onLaunchVoiceOverlay: (() -> Unit)? = null

    @Volatile
    private var onLaunchSystemSpeechFallback: (() -> Unit)? = null

    private val confirmationMutex = Mutex()
    @Volatile private var pendingConfirmation: CompletableDeferred<Boolean>? = null

    fun attachHapticCallback(cb: () -> Unit) {
        onHapticFeedback = cb
    }

    fun attachPlatformCallbacks(
        requestMicPermission: () -> Unit,
        toggleReadyShortcut: (Boolean) -> Unit,
        launchVoiceOverlay: () -> Unit,
        launchSystemSpeechFallback: () -> Unit = {}
    ) {
        onRequestMicPermission = requestMicPermission
        onToggleReadyShortcut = toggleReadyShortcut
        onLaunchVoiceOverlay = launchVoiceOverlay
        onLaunchSystemSpeechFallback = launchSystemSpeechFallback
    }

    fun startObservers() {
        speechRecognizer.onSpeechBargeIn = { voiceEngine.stop() }

        scope.launch {
            localLlmEngine?.state?.collect { llmSt ->
                _uiState.update { it.copy(localLlm = llmSt) }
            }
        }
        scope.launch {
            contextEngine.snapshot.collect { snap ->
                _uiState.update { it.copy(deviceContext = snap) }
            }
        }
        scope.launch {
            memoryEngine.memoriesFlow.collect { mems ->
                _uiState.update { it.copy(memories = mems) }
            }
        }
        scope.launch {
            securityEngine.emergencyStopFlow.collect { stopped ->
                _uiState.update { it.copy(emergencyStopped = stopped) }
            }
        }
        scope.launch {
            executor.state.collect { st ->
                _uiState.update { it.copy(assistantState = st) }
            }
        }
        scope.launch {
            executor.activeSteps.collect { steps ->
                _uiState.update { it.copy(activeSteps = steps) }
            }
        }
        scope.launch {
            speechRecognizer.events.collect { ev ->
                when (ev) {
                    SpeechEvent.ListeningStarted -> _uiState.update {
                        it.copy(isListening = true, assistantState = AssistantState.LISTENING)
                    }
                    is SpeechEvent.RmsChanged -> _uiState.update { it.copy(audioAmplitude = ev.normalizedRms) }
                    is SpeechEvent.PartialResult -> {
                        val partial = ev.text
                        _uiState.update {
                            it.copy(liveTranscript = partial, assistantState = AssistantState.UNDERSTANDING)
                        }
                    }
                    is SpeechEvent.FinalResult -> {
                        val spokenText = ev.text.trim()
                        _uiState.update { it.copy(liveTranscript = spokenText, isListening = false) }

                        val normEnd = spokenText.lowercase()
                        if (normEnd in setOf("stop listening", "done", "that's all", "thats all", "cancel", "sleep", "bye control")) {
                            _uiState.update { it.copy(assistantState = AssistantState.IDLE, lastSummary = "Voice input closed.") }
                            return@collect
                        }

                        val stripped = wakeWordEngine.extractZeroPauseCommand(spokenText)
                        when {
                            stripped != null && stripped.isBlank() -> startDirectVoiceCommand()
                            stripped != null -> submitCommand(stripped, speakResponse = true)
                            else -> submitCommand(spokenText, speakResponse = true)
                        }
                    }
                    is SpeechEvent.Error -> {
                        _uiState.update {
                            it.copy(
                                isListening = false,
                                assistantState = AssistantState.ERROR,
                                lastSummary = ev.message
                            )
                        }
                        if (ev.fallbackRecommended) {
                            onLaunchSystemSpeechFallback?.invoke()
                        }
                    }
                    SpeechEvent.ListeningStopped -> _uiState.update {
                        it.copy(isListening = false, audioAmplitude = 0f)
                    }
                }
            }
        }
    }

    fun submitCommand(raw: String, speakResponse: Boolean = true) {
        val text = raw.trim()
        if (text.isEmpty()) return
        scope.launch {
            _uiState.update { it.copy(assistantState = AssistantState.UNDERSTANDING, liveTranscript = text) }
            val plan = router.route(text, offlineOnly = _uiState.value.offlineOnly)
            val report: ExecutionReport = executor.executePlan(
                plan = plan,
                offlineOnly = _uiState.value.offlineOnly,
                confirmationCallback = { step -> requestConfirmation(step) }
            )
            _uiState.update {
                it.copy(
                    lastSummary = report.summary,
                    lastRoutingTier = plan.routingTier.label,
                    lastLatencyMs = plan.routingLatencyMs + report.totalLatencyMs,
                    activeSteps = report.completedSteps,
                    auditLogs = memoryEngine.recentAuditLogs(40),
                    latencyStats = performanceMonitor.allStats()
                )
            }
            if (speakResponse && report.spokenSummary.isNotBlank()) {
                _uiState.update { it.copy(assistantState = AssistantState.SPEAKING) }
                voiceEngine.speak(report.spokenSummary, offlineOnly = _uiState.value.offlineOnly)
                var waitedMs = 0L
                while (voiceEngine.isSpeaking.value && waitedMs < 30_000L) {
                    delay(180L)
                    waitedMs += 180L
                }
                if (voiceEngine.isSpeaking.value) voiceEngine.stop()
            }
            _uiState.update { it.copy(assistantState = if (report.allSucceeded) AssistantState.COMPLETED else AssistantState.ERROR) }
            // Silently re-arm "Hey Control" wake-word standby (NO annoying auto-reopen SpeechRecognizer beep loop!)
        }
    }

    private suspend fun requestConfirmation(step: ExecutionStep): Boolean {
        if (step.riskLevel == ToolRiskLevel.CRITICAL) {
            _uiState.update { it.copy(lastSummary = "${step.toolName} needs biometric or PIN confirmation, which is not configured.") }
            return false
        }
        confirmationMutex.lock()
        try {
            val response = CompletableDeferred<Boolean>()
            pendingConfirmation = response
            _uiState.update { it.copy(pendingConfirmationStep = step) }
            return withTimeoutOrNull(60_000L) { response.await() } ?: false
        } finally {
            pendingConfirmation = null
            _uiState.update { it.copy(pendingConfirmationStep = null) }
            confirmationMutex.unlock()
        }
    }

    fun resolveConfirmation(approved: Boolean) {
        pendingConfirmation?.complete(approved)
    }

    fun runToolDirectly(tool: ControlTool) {
        runToolDirectly(tool, emptyMap())
    }

    fun runToolDirectly(tool: ControlTool, args: Map<String, String>) {
        scope.launch {
            val plan = ExecutionPlan(
                rawCommand = tool.metadata.name,
                routingTier = CommandRoutingTier.TIER_0_CACHED_DETERMINISTIC,
                steps = listOf(ExecutionStep(
                    toolId = tool.metadata.id,
                    toolName = tool.metadata.name,
                    args = args,
                    riskLevel = tool.metadata.riskLevel
                ))
            )
            val report = executor.executePlan(
                plan = plan,
                offlineOnly = _uiState.value.offlineOnly,
                confirmationCallback = { step -> requestConfirmation(step) }
            )
            _uiState.update {
                it.copy(
                    assistantState = if (report.allSucceeded) AssistantState.COMPLETED else AssistantState.ERROR,
                    lastSummary = report.summary,
                    lastRoutingTier = plan.routingTier.label,
                    lastLatencyMs = report.totalLatencyMs,
                    activeSteps = report.completedSteps,
                    auditLogs = memoryEngine.recentAuditLogs(40)
                )
            }
        }
    }

    /**
     * Active voice listening trigger (Orb tap, Mic button, Power button / Default Assistant, Quick Tile).
     * Automatically checks RECORD_AUDIO permission and releases AudioRecord before opening SpeechRecognizer.
     */
    fun toggleListening() {
        if (_uiState.value.isListening || speechRecognizer.isListening.value) {
            speechRecognizer.stopListening()
            return
        }
        startDirectVoiceCommand()
    }

    fun stopVoiceInput() {
        speechRecognizer.stopListening()
    }

    fun startDirectVoiceCommand() {
        if (!permissionManager.isGranted(Manifest.permission.RECORD_AUDIO)) {
            _uiState.update {
                it.copy(
                    assistantState = AssistantState.ERROR,
                    lastSummary = "Microphone permission required. Grant permission to speak to CONTROL."
                )
            }
            onRequestMicPermission?.invoke()
            return
        }
        // Release AudioRecord first so SpeechRecognizer never hits ERROR_AUDIO / mic conflict
        wakeWordEngine.stop()
        onHapticFeedback?.invoke()
        voiceEngine.stop()
        speechRecognizer.startListening(
            continuous = false,
            preferOffline = _uiState.value.offlineOnly
        )
    }

    fun toggleReadyShortcut(enabled: Boolean) {
        if (enabled && android.os.Build.VERSION.SDK_INT >= 33 &&
            !permissionManager.isGranted(Manifest.permission.POST_NOTIFICATIONS)) {
            _uiState.update { it.copy(lastSummary = "Allow notifications to enable the Speak shortcut.") }
            return
        }
        _uiState.update { it.copy(readyShortcutActive = enabled) }
        onToggleReadyShortcut?.invoke(enabled)
        if (enabled) {
            _uiState.update { it.copy(lastSummary = "Ready shortcut active. Tap its notification to speak from any app.") }
        } else {
            wakeWordEngine.stop()
            _uiState.update { it.copy(lastSummary = "Ready shortcut turned off.") }
        }
    }

    /** Restore the persistent notification shortcut state after the app starts. */
    fun restoreReadyShortcut() {
        _uiState.update { it.copy(readyShortcutActive = true) }
    }

    fun setOfflineOnly(enabled: Boolean) {
        _uiState.update { it.copy(offlineOnly = enabled) }
    }

    fun setVoiceProvider(provider: VoiceProvider) {
        voiceEngine.activeProvider = provider
        _uiState.update { it.copy(voiceProvider = provider) }
    }

    fun toggleEmergencyStop() {
        if (securityEngine.isEmergencyStopped()) {
            securityEngine.resetEmergencyStop()
        } else {
            securityEngine.triggerEmergencyStop()
            pendingConfirmation?.complete(false)
            voiceEngine.stop()
            speechRecognizer.stopListening()
            wakeWordEngine.stop()
        }
    }

    fun refreshDiagnostics() {
        contextEngine.refreshStaticAndTelemetry()
        _uiState.update {
            it.copy(
                permissions = permissionManager.getAllPermissionStatuses(),
                latencyStats = performanceMonitor.allStats(),
                auditLogs = memoryEngine.recentAuditLogs(40),
                totalToolCount = registry.count()
            )
        }
    }

    fun searchTools(query: String, category: ToolCategory?): List<ControlTool> =
        registry.search(query, limit = 60, categoryFilter = category).map { it.tool }

    fun selectAiBrainMode(mode: AiBrainMode, endpoint: String = mode.defaultEndpoint, apiKey: String = "") {
        localLlmEngine?.selectMode(mode, endpoint, apiKey)
    }

    fun addMemory(key: String, value: String, category: String = "preference") {
        scope.launch { memoryEngine.remember(key, value, category) }
    }

    fun deleteMemory(key: String) {
        scope.launch { memoryEngine.forget(key) }
    }
}
