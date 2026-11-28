package com.control.os.tools

import com.control.os.context.ContextEngine
import com.control.os.core.PerformanceMonitor
import com.control.os.core.PermissionManager
import com.control.os.core.SecurityEngine
import com.control.os.memory.MemoryEngine
import com.control.os.tools.packs.AppAutomationToolPack
import com.control.os.tools.packs.AutomationAndIntelligenceToolPack
import com.control.os.tools.packs.CommunicationToolPack
import com.control.os.tools.packs.InternetAndInfoToolPack
import com.control.os.tools.packs.MediaAndFilesToolPack
import com.control.os.tools.packs.ProductivityToolPack
import com.control.os.tools.packs.SmartphoneControlToolPack
import com.control.os.tools.packs.SystemAndDeveloperToolPack

/**
 * Bootstraps all 1,000+ genuinely functional CONTROL tools into a single
 * UniversalToolRegistry in under 20 ms.
 */
object ControlToolCatalog {

    fun populateRegistry(
        registry: UniversalToolRegistry,
        contextEngine: ContextEngine?,
        memoryEngine: MemoryEngine?,
        securityEngine: SecurityEngine,
        performanceMonitor: PerformanceMonitor,
        permissionManager: PermissionManager
    ): RegistryValidationReport {
        registry.registerAll(CommunicationToolPack.buildTools())
        registry.registerAll(SmartphoneControlToolPack.buildTools(contextEngine))
        registry.registerAll(AppAutomationToolPack.buildTools(contextEngine, memoryEngine))
        registry.registerAll(ProductivityToolPack.buildTools(memoryEngine))
        registry.registerAll(MediaAndFilesToolPack.buildTools())
        registry.registerAll(InternetAndInfoToolPack.buildTools(securityEngine))
        registry.registerAll(SystemAndDeveloperToolPack.buildTools())
        registry.registerAll(
            AutomationAndIntelligenceToolPack.buildTools(
                registry = registry,
                memoryEngine = memoryEngine,
                securityEngine = securityEngine,
                performanceMonitor = performanceMonitor,
                permissionManager = permissionManager
            )
        )
        return registry.validateIntegrity()
    }
}
