package com.control.os

import android.app.Application
import com.control.os.context.ContextEngine
import com.control.os.core.PerformanceMonitor
import com.control.os.core.PermissionManager
import com.control.os.core.SecurityEngine
import com.control.os.intelligence.AgentOsLoopEngine
import com.control.os.intelligence.AutomationEngine
import com.control.os.intelligence.ControlAutomationWorker
import com.control.os.intelligence.HybridIntentRouter
import com.control.os.intelligence.OnDeviceLocalLlmEngine
import com.control.os.intelligence.ParallelExecutionEngine
import com.control.os.memory.MemoryEngine
import com.control.os.tools.ControlToolCatalog
import com.control.os.tools.UniversalToolRegistry
import com.control.os.ui.ControlController
import com.control.os.voice.ControlVoiceEngine
import com.control.os.voice.HeyControlWakeWordEngine
import com.control.os.voice.StreamingSpeechRecognizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ControlApplication : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var controller: ControlController
        private set
    lateinit var automationEngine: AutomationEngine
        private set
    lateinit var updateManager: com.control.os.updater.ControlUpdateManager
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this

        val performanceMonitor = PerformanceMonitor()
        val securityEngine = SecurityEngine()
        val permissionManager = PermissionManager(this)
        val contextEngine = ContextEngine(this)
        val memoryEngine = MemoryEngine(this, securityEngine)
        val registry = UniversalToolRegistry()

        // Pre-warm all 1,000+ tools synchronously (<20 ms) so wake-word activation has zero cold-start delay
        performanceMonitor.measure("registry_bootstrap") {
            ControlToolCatalog.populateRegistry(
                registry = registry,
                contextEngine = contextEngine,
                memoryEngine = memoryEngine,
                securityEngine = securityEngine,
                performanceMonitor = performanceMonitor,
                permissionManager = permissionManager
            )
        }

        val localLlmEngine = OnDeviceLocalLlmEngine(this, registry)
        val agentOsLoop = AgentOsLoopEngine(securityEngine, optionalBrain = localLlmEngine)
        val router = HybridIntentRouter(registry, contextEngine, memoryEngine, performanceMonitor, cloudFallback = localLlmEngine)
        val executor = ParallelExecutionEngine(this, registry, securityEngine, memoryEngine, performanceMonitor)
        val wakeWordEngine = HeyControlWakeWordEngine(performanceMonitor)
        val speechRecognizer = StreamingSpeechRecognizer(this)
        val voiceEngine = ControlVoiceEngine(this)
        automationEngine = AutomationEngine(this, memoryEngine)

        controller = ControlController(
            registry = registry,
            router = router,
            executor = executor,
            contextEngine = contextEngine,
            memoryEngine = memoryEngine,
            securityEngine = securityEngine,
            performanceMonitor = performanceMonitor,
            permissionManager = permissionManager,
            wakeWordEngine = wakeWordEngine,
            speechRecognizer = speechRecognizer,
            voiceEngine = voiceEngine,
            localLlmEngine = localLlmEngine,
            agentOsLoop = agentOsLoop
        )

        ControlAutomationWorker.onScheduledCommand = { cmd ->
            controller.submitCommand(cmd, speakResponse = false)
        }

        controller.startObservers()
        voiceEngine.initialize()
        contextEngine.start()
        localLlmEngine.checkLocalModelStatus()
        updateManager = com.control.os.updater.ControlUpdateManager(this)
        updateManager.checkForUpdate(silent = true)
        appScope.launch { memoryEngine.warmUp() }
    }

    companion object {
        @Volatile
        lateinit var instance: ControlApplication
            private set
    }
}
