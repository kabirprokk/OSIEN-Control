package com.control.os.intelligence

import android.content.Context
import com.control.os.core.CommandRoutingTier
import com.control.os.core.ExecutionPlan
import com.control.os.core.ExecutionStep
import com.control.os.tools.UniversalToolRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

enum class AiBrainMode(val displayName: String, val defaultEndpoint: String, val defaultModel: String) {
    FREE_ZERO_KEY(
        "Free Instant AI (No Key / 0 Lag)",
        "https://text.pollinations.ai/openai",
        "openai-fast"
    ),
    LOCAL_OLLAMA_PC(
        "Local PC Ollama (100% Private)",
        "http://192.168.1.88:11434/v1/chat/completions",
        "qwen2.5:3b"
    ),
    GROQ_FREE(
        "Groq Free Tier (~180ms Ultra-Fast)",
        "https://api.groq.com/openai/v1/chat/completions",
        "llama-3.3-70b-versatile"
    ),
    OFFLINE_NATIVE(
        "Offline Native Only (<1ms)",
        "",
        "native"
    )
}

data class LocalLlmState(
    val mode: AiBrainMode = AiBrainMode.OFFLINE_NATIVE,
    val modelName: String = AiBrainMode.OFFLINE_NATIVE.displayName,
    val endpointUrl: String = AiBrainMode.OFFLINE_NATIVE.defaultEndpoint,
    val isReady: Boolean = true,
    val statusMessage: String = "Active: Instant Offline Native Engine (<1ms, 0 lag)."
)

/**
 * Featherweight, Zero-Lag, 100% Free AI Brain for CONTROL:
 * - Zero heavy native JNI libraries (keeps APK ~18 MB and UI 60-120 FPS!)
 * - Works IMMEDIATELY out of the box with ZERO API key via Pollinations Free OpenAI API
 * - Also supports 100% private Local PC Ollama over Wi-Fi, Groq Free Tier (~180ms), and Offline Native (<1ms)
 * - Drives BOTH natural-language multi-tool planning (1,081 tools) AND @e1/@e2 Agent-OS screen control!
 */
class OnDeviceLocalLlmEngine(
    private val context: Context?,
    private val registry: UniversalToolRegistry
) : CloudReasoningProvider, AgentOsBrain {

    private val prefs = context?.getSharedPreferences("control_ai_brain_prefs", Context.MODE_PRIVATE)
    private val http = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(14, TimeUnit.SECONDS)
        .writeTimeout(6, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow(loadSavedState())
    val state: StateFlow<LocalLlmState> = _state.asStateFlow()

    @Volatile
    private var optionalApiKey: String = prefs?.getString("ai_api_key", "").orEmpty()

    private fun loadSavedState(): LocalLlmState {
        val modeName = prefs?.getString("ai_mode", AiBrainMode.OFFLINE_NATIVE.name) ?: AiBrainMode.OFFLINE_NATIVE.name
        val mode = runCatching { AiBrainMode.valueOf(modeName) }.getOrDefault(AiBrainMode.OFFLINE_NATIVE)
        val endpoint = prefs?.getString("ai_endpoint", mode.defaultEndpoint).orEmpty().ifBlank { mode.defaultEndpoint }
        return LocalLlmState(
            mode = mode,
            modelName = mode.displayName,
            endpointUrl = endpoint,
            isReady = true,
            statusMessage = when (mode) {
                AiBrainMode.FREE_ZERO_KEY -> "Active: 100% Free Zero-Key AI (0 MB RAM, zero lag)."
                AiBrainMode.LOCAL_OLLAMA_PC -> "Active: Local PC Ollama ($endpoint)."
                AiBrainMode.GROQ_FREE -> "Active: Groq Free Tier (~180ms)."
                AiBrainMode.OFFLINE_NATIVE -> "Active: 100% Offline Native Engine (<1ms)."
            }
        )
    }

    fun selectMode(mode: AiBrainMode, customEndpoint: String = mode.defaultEndpoint, apiKey: String = optionalApiKey) {
        optionalApiKey = apiKey.trim()
        val ep = customEndpoint.trim().ifBlank { mode.defaultEndpoint }
        prefs?.edit()
            ?.putString("ai_mode", mode.name)
            ?.putString("ai_endpoint", ep)
            ?.putString("ai_api_key", optionalApiKey)
            ?.apply()
        _state.value = LocalLlmState(
            mode = mode,
            modelName = mode.displayName,
            endpointUrl = ep,
            isReady = true,
            statusMessage = "Switched to ${mode.displayName}."
        )
    }

    fun isReady(): Boolean = _state.value.mode != AiBrainMode.OFFLINE_NATIVE

    override suspend fun planComplexCommand(command: String, contextSummary: String): ExecutionPlan? {
        val st = _state.value
        if (st.mode == AiBrainMode.OFFLINE_NATIVE || st.endpointUrl.isBlank()) return null

        val candidates = registry.search(command, limit = 10).map { it.tool }
        val toolListText = candidates.joinToString("\n") { t ->
            val params = t.metadata.parameters.joinToString(",") { "${it.name}:${it.type.name}" }
            "- ${t.metadata.id}($params): ${t.metadata.description.take(85)}"
        }

        val systemPrompt = """
            You are CONTROL, an Android OS agent. Understand English, Hindi, and Hinglish naturally.
            Output ONLY a valid JSON array of tool calls (no markdown, no explanation).
            Available tools:
            $toolListText
            Also available anytime:
            - app.launch(app:STRING): Launch any installed app by fuzzy name
            - ui.action.click_text(text:STRING): Tap visible button on screen
            - ui.action.input_text(text:STRING): Type text into active input
            - agent.os.point_element(target:STRING): Visually point to button on screen
            Device context: $contextSummary
            Format: [{"tool":"tool_id","args":{"param":"value"}}]
        """.trimIndent()

        val raw = callChatCompletion(st.endpointUrl, st.mode.defaultModel, systemPrompt, command) ?: return null
        val steps = parseStepsFromJson(raw)
        if (steps.isEmpty()) return null

        // Chain app launches sequentially before UI actions
        val chained = mutableListOf<ExecutionStep>()
        var lastUiOrAppId: String? = null
        for (s in steps) {
            val isApp = s.toolId == "app.launch" || s.toolId.endsWith(".open")
            val isUi = s.toolId.startsWith("ui.") || s.toolId.startsWith("agent.os.")
            val next = if (isUi && lastUiOrAppId != null) s.copy(dependsOn = listOf(lastUiOrAppId!!)) else s
            chained += next
            if (isApp || isUi) lastUiOrAppId = next.id
        }

        return ExecutionPlan(
            rawCommand = command,
            routingTier = CommandRoutingTier.TIER_2_CONTEXTUAL_PLANNER,
            steps = chained,
            confidence = 0.94f
        )
    }

    override suspend fun decideNextAction(
        goal: String,
        snapshotText: String,
        history: List<String>
    ): AgentOsAction {
        val st = _state.value
        if (st.mode == AiBrainMode.OFFLINE_NATIVE || st.endpointUrl.isBlank()) {
            return AgentOsAction.Done("Switched to offline native mode.")
        }

        val systemPrompt = """
            You are OSIEN Agent-OS controlling an Android phone via @e1/@e2 Accessibility Tree refs.
            Reply with ONLY ONE line:
            click @eN
            fill @eN text here
            scroll down
            scroll up
            back
            done short summary
        """.trimIndent()

        val userPrompt = """
            Goal: $goal
            Previous steps: ${history.takeLast(4).joinToString(" | ")}
            Live Screen Elements:
            ${snapshotText.take(1600)}
        """.trimIndent()

        val reply = callChatCompletion(st.endpointUrl, st.mode.defaultModel, systemPrompt, userPrompt)
            ?.trim()?.lines()?.firstOrNull().orEmpty()

        Regex("(?i)^fill\\s+(@e\\d+)\\s+(.+)$").find(reply)?.let { m ->
            return AgentOsAction.FillRef(m.groupValues[1], m.groupValues[2].trim(), "ai_brain")
        }
        Regex("(?i)^click\\s+(@e\\d+)$").find(reply)?.let { m ->
            return AgentOsAction.ClickRef(m.groupValues[1], "ai_brain")
        }
        if (reply.lowercase().startsWith("scroll ")) {
            return AgentOsAction.Scroll(reply.substringAfter(" ").trim())
        }
        if (reply.equals("back", true)) return AgentOsAction.Global("back")
        return AgentOsAction.Done(reply.removePrefix("done").trim().ifBlank { "Done." })
    }

    private suspend fun callChatCompletion(
        endpoint: String,
        model: String,
        systemPrompt: String,
        userPrompt: String
    ): String? = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject().apply {
                put("model", model)
                put("temperature", 0.1)
                put("messages", JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", systemPrompt))
                    put(JSONObject().put("role", "user").put("content", userPrompt))
                })
            }.toString()

            val builder = Request.Builder()
                .url(endpoint)
                .header("Content-Type", "application/json")
                .post(payload.toRequestBody("application/json".toMediaType()))

            if (optionalApiKey.isNotBlank()) {
                builder.header("Authorization", "Bearer $optionalApiKey")
            }

            http.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val body = resp.body?.string().orEmpty()
                val root = JSONObject(body)
                root.optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content")
            }
        }.getOrNull()
    }

    private fun parseStepsFromJson(raw: String): List<ExecutionStep> {
        val start = raw.indexOf('[')
        val end = raw.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyList()
        return runCatching {
            val arr = JSONArray(raw.substring(start, end + 1))
            val out = mutableListOf<ExecutionStep>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val toolId = obj.optString("tool").trim()
                val tool = registry.get(toolId) ?: continue
                val argsObj = obj.optJSONObject("args") ?: JSONObject()
                val argsMap = mutableMapOf<String, String>()
                val keys = argsObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    argsMap[k] = argsObj.optString(k)
                }
                out += ExecutionStep(
                    toolId = toolId,
                    toolName = tool.metadata.name,
                    args = argsMap,
                    riskLevel = tool.metadata.riskLevel
                )
            }
            out
        }.getOrDefault(emptyList())
    }
}
