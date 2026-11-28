package com.control.os.ui

import android.Manifest
import com.control.os.context.ContextEngine
import com.control.os.context.DeviceContextSnapshot
import com.control.os.core.AssistantState
import com.control.os.core.ControlTool
import com.control.os.core.ExecutionReport
import com.control.os.core.ExecutionStep
import com.control.os.core.LatencyStats
import com.control.os.core.PerformanceMonitor
import com.control.os.core.PermissionManager
import com.control.os.core.PermissionStatusInfo
import com.control.os.core.SecurityEngine
import com.control.os.core.ToolCategory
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ControlUiState(
    val assistantState: AssistantState = AssistantState.IDLE,
    val liveTranscript: String = "",
    val lastSummary: String = "CONTROL ready. Say \"Hey Control\" or tap the orb to speak.",
    val lastRoutingTier: String = "",
    val lastLatencyMs: Double = 0.0,
    val activeSteps: List<ExecutionStep> = emptyList(),
    val audioAmplitude: Float = 0f,
    val isListening: Boolean = false,
    val continuousListening: Boolean = true,
    val wakeWordActive: Boolean = false,
    val backgroundListeningActive: Boolean = false,
    val followUpRemainingSeconds: Int = 0,
    val wakeWordSensitivity: Float = 0.65f,
    val shortWakeWordEnabled: Boolean = true,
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
    private var onToggleBackgroundService: ((Boolean) -> Unit)? = null

    @Volatile
    private var onLaunchVoiceOverlay: (() -> Unit)? = null

    @Volatile
    private var onLaunchSystemSpeechFallback: (() -> Unit)? = null

    @Volatile
    private var inBackgroundWakeVerifyMode: Boolean = false

    @Volatile
    private var activeFollowUpUntilMs: Long = 0L

    private var followUpTickerJob: kotlinx.coroutines.Job? = null

    companion object {
        const val FOLLOW_UP_WINDOW_MS = 30_000L
    }

    fun attachHapticCallback(cb: () -> Unit) {
        onHapticFeedback = cb
    }

    fun attachPlatformCallbacks(
        requestMicPermission: () -> Unit,
        toggleBackgroundService: (Boolean) -> Unit,
        launchVoiceOverlay: () -> Unit,
        launchSystemSpeechFallback: () -> Unit = {}
    ) {
        onRequestMicPermission = requestMicPermission
        onToggleBackgroundService = toggleBackgroundService
        onLaunchVoiceOverlay = launchVoiceOverlay
        onLaunchSystemSpeechFallback = launchSystemSpeechFallback
    }

    fun startObservers() {
        speechRecognizer.onSpeechBargeIn = { voiceEngine.stop() }
        speechRecognizer.onSessionEnded = {
            // If still inside the 30-second active screen follow-up window, automatically re-open mic!
            val now = System.currentTimeMillis()
            if (_uiState.value.continuousListening && now < activeFollowUpUntilMs && !securityEngine.isEmergencyStopped()) {
                scope.launch {
                    delay(450L)
                    if (System.currentTimeMillis() < activeFollowUpUntilMs && !_uiState.value.isListening && !voiceEngine.isSpeaking.value) {
                        startDirectVoiceCommand()
                    }
                }
            } else if (_uiState.value.backgroundListeningActive || _uiState.value.wakeWordActive) {
                // 30s window expired -> cleanly hand mic back to low-power background "Hey Control" VAD
                scope.launch {
                    delay(350L)
                    if (!_uiState.value.isListening) {
                        inBackgroundWakeVerifyMode = false
                        wakeWordEngine.start()
                    }
                }
            }
        }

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
            wakeWordEngine.amplitude.collect { amp ->
                if ((_uiState.value.wakeWordActive || _uiState.value.backgroundListeningActive) && !_uiState.value.isListening) {
                    _uiState.update { it.copy(audioAmplitude = amp) }
                }
            }
        }
        scope.launch {
            wakeWordEngine.triggers.collect { trigger ->
                // Stage 1 -> Stage 2 clean mic handoff: release AudioRecord BEFORE starting SpeechRecognizer!
                wakeWordEngine.stop()
                inBackgroundWakeVerifyMode = _uiState.value.backgroundListeningActive
                onHapticFeedback?.invoke()
                voiceEngine.stop()
                _uiState.update {
                    it.copy(
                        assistantState = AssistantState.LISTENING,
                        liveTranscript = "${trigger.phrase}… (${"%.1f".format(trigger.detectionLatencyMs)}ms)"
                    )
                }
                speechRecognizer.startListening(
                    continuous = false,
                    preferOffline = _uiState.value.offlineOnly
                )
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
                        // If in background standby and user already spoke "Hey Control", pop the overlay immediately!
                        if (inBackgroundWakeVerifyMode && wakeWordEngine.extractZeroPauseCommand(partial) != null) {
                            inBackgroundWakeVerifyMode = false
                            onHapticFeedback?.invoke()
                            onLaunchVoiceOverlay?.invoke()
                        }
                        _uiState.update {
                            it.copy(liveTranscript = partial, assistantState = AssistantState.UNDERSTANDING)
                        }
                    }
                    is SpeechEvent.FinalResult -> {
                        val spokenText = ev.text
                        _uiState.update { it.copy(liveTranscript = spokenText, isListening = false) }
                        if (inBackgroundWakeVerifyMode) {
                            inBackgroundWakeVerifyMode = false
                            val extracted = wakeWordEngine.extractZeroPauseCommand(spokenText)
                            when {
                                extracted == null -> {
                                    // Ambient speech without wake word -> suppress false trigger silently
                                    _uiState.update { it.copy(assistantState = AssistantState.IDLE, liveTranscript = "") }
                                }
                                extracted.isBlank() -> {
                                    // Bare "Hey Control" -> launch Gemini-style overlay and listen for command!
                                    onHapticFeedback?.invoke()
                                    onLaunchVoiceOverlay?.invoke()
                                    startDirectVoiceCommand()
                                }
                                else -> {
                                    // Zero-pause "Hey Control, open WhatsApp" -> pop overlay + execute immediately!
                                    onHapticFeedback?.invoke()
                                    onLaunchVoiceOverlay?.invoke()
                                    submitCommand(extracted, speakResponse = true, openFollowUpAfter = _uiState.value.continuousListening)
                                }
                            }
                        } else {
                            // Allow user to end the 30-second follow-up session naturally by voice
                            val normEnd = spokenText.trim().lowercase()
                            if (normEnd in setOf("stop listening", "done", "that's all", "thats all", "cancel", "sleep", "bye control")) {
                                endFollowUpWindow()
                                _uiState.update { it.copy(assistantState = AssistantState.IDLE, lastSummary = "Standing by for 'Hey Control'.") }
                                return@collect
                            }
                            // Direct active command (orb tap, overlay, power button / assistant trigger, or 30s follow-up)
                            val stripped = wakeWordEngine.extractZeroPauseCommand(spokenText)
                            val commandToRun = when {
                                stripped == null -> spokenText
                                stripped.isBlank() -> {
                                    // User tapped mic and said "Hey Control" -> keep listening for the actual command
                                    startDirectVoiceCommand()
                                    return@collect
                                }
                                else -> stripped
                            }
                            submitCommand(commandToRun, speakResponse = true, openFollowUpAfter = _uiState.value.continuousListening)
                        }
                    }
                    is SpeechEvent.Error -> {
                        val wasBgVerify = inBackgroundWakeVerifyMode
                        inBackgroundWakeVerifyMode = false
                        _uiState.update {
                            it.copy(
                                isListening = false,
                                assistantState = if (wasBgVerify) AssistantState.IDLE else AssistantState.ERROR,
                                lastSummary = if (wasBgVerify) it.lastSummary else ev.message
                            )
                        }
                        if (!wasBgVerify && ev.fallbackRecommended) {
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

    fun submitCommand(raw: String, speakResponse: Boolean = true, openFollowUpAfter: Boolean = false) {
        val text = raw.trim()
        if (text.isEmpty()) return
        scope.launch {
            _uiState.update { it.copy(assistantState = AssistantState.UNDERSTANDING, liveTranscript = text) }
            val plan = router.route(text, offlineOnly = _uiState.value.offlineOnly)
            val report: ExecutionReport = executor.executePlan(
                plan = plan,
                offlineOnly = _uiState.value.offlineOnly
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
            }
            if (openFollowUpAfter && !securityEngine.isEmergencyStopped()) {
                // Start / refresh the 30-second active screen follow-up window!
                startFollowUpWindow()
                // Wait briefly for TTS to finish, then keep listening for taps, typing, scrolling, or next commands
                var waitedMs = 0L
                while (voiceEngine.isSpeaking.value && waitedMs < 4000L) {
                    delay(200L)
                    waitedMs += 200L
                }
                delay(350L)
                if (System.currentTimeMillis() < activeFollowUpUntilMs && !_uiState.value.isListening) {
                    startDirectVoiceCommand()
                }
            }
        }
    }

    private fun startFollowUpWindow() {
        activeFollowUpUntilMs = System.currentTimeMillis() + FOLLOW_UP_WINDOW_MS
        followUpTickerJob?.cancel()
        followUpTickerJob = scope.launch {
            while (true) {
                val remMs = activeFollowUpUntilMs - System.currentTimeMillis()
                if (remMs <= 0L) {
                    _uiState.update { it.copy(followUpRemainingSeconds = 0) }
                    if (!_uiState.value.isListening && (_uiState.value.backgroundListeningActive || _uiState.value.wakeWordActive)) {
                        inBackgroundWakeVerifyMode = false
                        wakeWordEngine.start()
                    }
                    break
                }
                _uiState.update { it.copy(followUpRemainingSeconds = ((remMs + 999) / 1000).toInt()) }
                delay(1000L)
            }
        }
    }

    fun endFollowUpWindow() {
        activeFollowUpUntilMs = 0L
        followUpTickerJob?.cancel()
        _uiState.update { it.copy(followUpRemainingSeconds = 0) }
        speechRecognizer.stopListening()
    }

    fun runToolDirectly(tool: ControlTool) {
        submitCommand(tool.metadata.name, speakResponse = false)
    }

    /**
     * Active voice listening trigger (Orb tap, Mic button, Power button / Default Assistant, Quick Tile).
     * Automatically checks RECORD_AUDIO permission and releases AudioRecord before opening SpeechRecognizer.
     */
    fun toggleListening() {
        if (_uiState.value.isListening) {
            speechRecognizer.stopListening()
            return
        }
        startDirectVoiceCommand()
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
        inBackgroundWakeVerifyMode = false
        onHapticFeedback?.invoke()
        voiceEngine.stop()
        speechRecognizer.startListening(
            continuous = false,
            preferOffline = _uiState.value.offlineOnly
        )
    }

    fun toggleBackgroundListening(enabled: Boolean) {
        if (enabled && !permissionManager.isGranted(Manifest.permission.RECORD_AUDIO)) {
            _uiState.update {
                it.copy(lastSummary = "Grant Microphone permission to enable background 'Hey Control' listening.")
            }
            onRequestMicPermission?.invoke()
            return
        }
        _uiState.update { it.copy(backgroundListeningActive = enabled, wakeWordActive = enabled) }
        onToggleBackgroundService?.invoke(enabled)
        if (enabled) {
            wakeWordEngine.start()
            _uiState.update { it.copy(lastSummary = "Background 'Hey Control' listening active across all apps.") }
        } else {
            wakeWordEngine.stop()
            _uiState.update { it.copy(lastSummary = "Background listening paused.") }
        }
    }

    fun toggleContinuousListening(enabled: Boolean) {
        _uiState.update { it.copy(continuousListening = enabled) }
    }

    fun toggleWakeWord(enabled: Boolean) {
        toggleBackgroundListening(enabled)
    }

    fun setWakeWordSensitivity(value: Float) {
        wakeWordEngine.detector.sensitivity = value
        _uiState.update { it.copy(wakeWordSensitivity = value) }
    }

    fun setShortWakeWord(enabled: Boolean) {
        wakeWordEngine.detector.shortWakeWordEnabled = enabled
        _uiState.update { it.copy(shortWakeWordEnabled = enabled) }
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
