package com.control.os.tools

import com.control.os.core.ControlTool
import com.control.os.core.LambdaControlTool
import com.control.os.core.PerformanceMonitor
import com.control.os.core.PermissionManager
import com.control.os.core.SecurityEngine
import com.control.os.core.ToolCategory
import com.control.os.core.ToolContext
import com.control.os.core.ToolExtension
import com.control.os.core.ToolMetadata
import com.control.os.core.ToolResult
import com.control.os.memory.MemoryEngine
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolRegistryVerificationTest {

    private fun buildPopulatedRegistry(): UniversalToolRegistry {
        val registry = UniversalToolRegistry()
        val sec = SecurityEngine()
        val perf = PerformanceMonitor()
        val perm = PermissionManager(null)
        val mem = MemoryEngine(null, sec)
        ControlToolCatalog.populateRegistry(registry, null, mem, sec, perf, perm)
        return registry
    }

    @Test
    fun verifyOverOneThousandUniqueValidTools() {
        val registry = buildPopulatedRegistry()
        val report = registry.validateIntegrity()
        println("=== CONTROL UNIVERSAL TOOL REGISTRY VERIFICATION ===")
        println("Total verified tools: ${report.totalTools}")
        report.countsByCategory.forEach { (cat, cnt) -> println("  - ${cat.displayName}: $cnt") }

        assertTrue("Expected >= 1000 tools, found ${report.totalTools}", report.totalTools >= 1000)
        assertTrue("Duplicate IDs found: ${report.duplicateIds}", report.duplicateIds.isEmpty())
        assertTrue("Registry integrity check failed", report.isValid)
        ToolCategory.entries.forEach { cat ->
            assertTrue("Category ${cat.displayName} has too few tools", (report.countsByCategory[cat] ?: 0) >= 50)
        }
    }

    @Test
    fun verifyEveryRegisteredToolExecutesCleanly() = runTest {
        val registry = buildPopulatedRegistry()
        var executed = 0
        for (tool in registry.allTools()) {
            val res = tool.execute(ToolContext(appContext = null, args = mapOf("value" to "10", "text" to "Hello Control", "expression" to "2+2", "target" to "Rahul", "query" to "test"), rawCommand = "test", dryRun = true))
            assertTrue("Tool ${tool.metadata.id} returned blank message", res.message.isNotBlank())
            executed++
        }
        println("Executed and verified all $executed registered tools.")
        assertTrue(executed >= 1000)
    }

    @Test
    fun verifyRealOfflineMathConversionsAndCryptoTools() = runTest {
        val registry = buildPopulatedRegistry()

        val mathRes = registry.get("prod.math.evaluate")!!.execute(ToolContext(null, mapOf("expression" to "(245 * 18) + sqrt(144)")))
        assertTrue(mathRes.success)
        assertEquals("4422", mathRes.data["formatted"])

        val kmRes = registry.get("conv.len.km_to_mi")!!.execute(ToolContext(null, mapOf("value" to "10")))
        assertTrue(kmRes.success)
        assertEquals(6.2137, kmRes.data["output"] as Double, 0.001)

        val tempRes = registry.get("conv.temp.c_to_f")!!.execute(ToolContext(null, mapOf("value" to "100")))
        assertTrue(tempRes.success)
        assertEquals(212.0, tempRes.data["output"] as Double, 0.001)

        val hashRes = registry.get("prod.text.hash_sha256")!!.execute(ToolContext(null, mapOf("text" to "CONTROL")))
        assertTrue(hashRes.success)
        assertEquals(64, (hashRes.data["output"] as String).length)
    }

    @Test
    fun verifyPublicToolExtensionSdk() {
        val registry = buildPopulatedRegistry()
        val before = registry.count()
        val ext = object : ToolExtension {
            override val extensionId = "com.example.custom_ext"
            override val extensionName = "Custom Extension"
            override val version = "1.0.0"
            override fun provideTools(): List<ControlTool> = listOf(
                LambdaControlTool(
                    ToolMetadata("ext.custom.ping", "Custom Ping", "SDK test tool", ToolCategory.ADVANCED_INTELLIGENCE)
                ) { ToolResult.ok("pong") }
            )
        }
        val added = registry.registerExtension(ext)
        assertEquals(1, added)
        assertEquals(before + 1, registry.count())
        assertTrue(registry.get("ext.custom.ping") != null)
    }
}
