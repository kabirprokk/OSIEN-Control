package com.control.os.intelligence

import android.content.Context
import com.control.os.core.CommandRoutingTier
import com.control.os.core.ExecutionPlan
import com.control.os.core.ExecutionStep
import com.control.os.core.ToolRiskLevel
import com.control.os.tools.UniversalToolRegistry
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class LocalLlmState(
    val modelName: String = "Qwen2.5-0.5B-Instruct (INT4 Local)",
    val isDownloaded: Boolean = false,
    val isLoaded: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val statusMessage: String = "Local AI Brain not downloaded yet (100% offline, 0 API limits)."
)

/**
 * 100% Local On-Device AI Brain powered by Google MediaPipe LLM Inference (LiteRT).
 * - ZERO cloud APIs, ZERO credits, ZERO rate limits, works in Airplane Mode!
 * - Downloads a tiny ~500 MB INT4 quantized .task model once on Wi-Fi into app storage
 * - Drives BOTH:
 *     1) Natural language -> structured JSON tool plans across CONTROL's 1,081 tools
 *     2) OSIEN Agent-OS @e1/@e2 Accessibility Snapshot Observe->Act->Verify screen control
 */
class OnDeviceLocalLlmEngine(
    private val context: Context?,
    private val registry: UniversalToolRegistry
) : CloudReasoningProvider, AgentOsBrain {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    @Volatile
    private var llm: LlmInference? = null

    private val _state = MutableStateFlow(LocalLlmState())
    val state: StateFlow<LocalLlmState> = _state.asStateFlow()

    private fun modelFile(): File? {
        val ctx = context ?: return null
        val dir = File(ctx.filesDir, "models").apply { mkdirs() }
        // Accept any .task or .bin model the user downloaded or placed in filesDir/models/
        return dir.listFiles()?.firstOrNull {
            it.isFile && it.length() > 50_000_000L && (it.name.endsWith(".task") || it.name.endsWith(".bin") || it.name.endsWith(".litertlm"))
        } ?: File(dir, DEFAULT_MODEL_FILENAME)
    }

    fun checkLocalModelStatus() {
        val f = modelFile()
        val exists = f != null && f.exists() && f.length() > 50_000_000L
        _state.update {
            it.copy(
                isDownloaded = exists,
                statusMessage = when {
                    llm != null -> "Local AI Brain loaded & ready (100% Offline)."
                    exists -> "Model downloaded (${f!!.length() / (1024 * 1024)} MB). Tap 'Load Brain' to activate."
                    else -> "Download tiny local AI (~500 MB) for 100% offline genius intelligence."
                }
            )
        }
        if (exists && llm == null) {
            loadModelAsync()
        }
    }

    fun loadModelAsync() {
        val ctx = context ?: return
        val f = modelFile()
        if (f == null || !f.exists() || f.length() < 50_000_000L) {
            _state.update { it.copy(statusMessage = "Download the local model first.") }
            return
        }
        if (llm != null) return
        scope.launch {
            _state.update { it.copy(statusMessage = "Loading local AI brain into RAM/GPU…") }
            runCatching {
                val options = LlmInference.LlmInferenceOptions.builder()
                    .setModelPath(f.absolutePath)
                    .setMaxTokens(384)
                    .build()
                llm = LlmInference.createFromOptions(ctx, options)
            }.onSuccess {
                _state.update {
                    it.copy(
                        isDownloaded = true,
                        isLoaded = true,
                        statusMessage = "Local AI Brain ACTIVE (${f.name}, 100% offline)."
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        isLoaded = false,
                        statusMessage = "Local AI load failed: ${err.message}"
                    )
                }
            }
        }
    }

    fun downloadDefaultModel(customUrl: String = DEFAULT_MODEL_URL) {
        val ctx = context ?: return
        if (_state.value.isDownloading) return
        scope.launch {
            _state.update { it.copy(isDownloading = true, downloadProgress = 0f, statusMessage = "Connecting to HuggingFace…") }
            val dir = File(ctx.filesDir, "models").apply { mkdirs() }
            val outFile = File(dir, DEFAULT_MODEL_FILENAME)
            val tempFile = File(dir, "$DEFAULT_MODEL_FILENAME.part")
            runCatching {
                val req = Request.Builder().url(customUrl).build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val body = resp.body ?: error("Empty model stream")
                    val total = body.contentLength().coerceAtLeast(1L)
                    var readTotal = 0L
                    body.byteStream().use { input ->
                        FileOutputStream(tempFile).use { out ->
                            val buf = ByteArray(32 * 1024)
                            var n = input.read(buf)
                            while (n >= 0) {
                                out.write(buf, 0, n)
                                readTotal += n
                                val pct = (readTotal.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                _state.update { st ->
                                    st.copy(
                                        downloadProgress = pct,
                                        statusMessage = "Downloading Local AI: ${(pct * 100).toInt()}% (${readTotal / (1024 * 1024)} MB)"
                                    )
                                }
                                n = input.read(buf)
                            }
                        }
                    }
                }
                if (outFile.exists()) outFile.delete()
                tempFile.renameTo(outFile)
                _state.update {
                    it.copy(
                        isDownloading = false,
                        isDownloaded = true,
                        downloadProgress = 1f,
                        statusMessage = "Download complete! Loading Local AI Brain…"
                    )
                }
                loadModelAsync()
            }.onFailure { err ->
                tempFile.delete()
                _state.update {
                    it.copy(
                        isDownloading = false,
                        statusMessage = "Model download failed: ${err.message}"
                    )
                }
            }
        }
    }

    fun isReady(): Boolean = llm != null

    /**
     * Tier 1.5 Local AI Command Planner:
     * Gives the local quantized LLM the top 8 candidate tools + user request,
     * and parses a compact JSON array of tool calls.
     */
    override suspend fun planComplexCommand(command: String, contextSummary: String): ExecutionPlan? {
        val engine = llm ?: return null
        val candidates = registry.search(command, limit = 8).map { it.tool }
        val toolListText = candidates.joinToString("\n") { t ->
            val params = t.metadata.parameters.joinToString(",") { "${it.name}:${it.type.name}" }
            "- ${t.metadata.id} ($params): ${t.metadata.description.take(80)}"
        }
        val prompt = """
            You are CONTROL, an Android OS agent. Output ONLY valid JSON array of tool calls, no prose.
            Device: $contextSummary
            Tools:
            $toolListText
            User: $command
            JSON format: [{"tool":"tool_id","args":{"param":"value"}}]
            JSON:
        """.trimIndent()

        val raw = withContext(Dispatchers.Default) {
            runCatching { engine.generateResponse(prompt) }.getOrNull()
        } ?: return null

        val steps = parseStepsFromJson(raw)
        if (steps.isEmpty()) return null
        return ExecutionPlan(
            rawCommand = command,
            routingTier = CommandRoutingTier.TIER_2_CONTEXTUAL_PLANNER,
            steps = steps,
            confidence = 0.90f
        )
    }

    /**
     * OSIEN Agent-OS Local AI Brain:
     * Reads the compact @e1, @e2... OS Accessibility Tree and outputs ONE exact OS action.
     */
    override suspend fun decideNextAction(
        goal: String,
        snapshotText: String,
        history: List<String>
    ): AgentOsAction {
        val engine = llm ?: return AgentOsAction.Done("Local AI brain not loaded.")
        val prompt = """
            You control an Android phone using @e1/@e2 element refs.
            Goal: $goal
            History: ${history.takeLast(4).joinToString(" | ")}
            Screen:
            ${snapshotText.take(1200)}
            Reply with ONLY one command:
            click @eN
            fill @eN text
            scroll down
            scroll up
            back
            done summary
            Command:
        """.trimIndent()

        val reply = withContext(Dispatchers.Default) {
            runCatching { engine.generateResponse(prompt).trim().lines().firstOrNull().orEmpty() }.getOrDefault("")
        }
        Regex("(?i)^fill\\s+(@e\\d+)\\s+(.+)$").find(reply)?.let { m ->
            return AgentOsAction.FillRef(m.groupValues[1], m.groupValues[2].trim(), "local_llm")
        }
        Regex("(?i)^click\\s+(@e\\d+)$").find(reply)?.let { m ->
            return AgentOsAction.ClickRef(m.groupValues[1], "local_llm")
        }
        if (reply.lowercase().startsWith("scroll ")) {
            return AgentOsAction.Scroll(reply.substringAfter(" ").trim())
        }
        if (reply.equals("back", true)) return AgentOsAction.Global("back")
        return AgentOsAction.Done(reply.removePrefix("done").trim().ifBlank { "Completed." })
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

    fun close() {
        runCatching { llm?.close() }
        llm = null
        _state.update { it.copy(isLoaded = false) }
    }

    companion object {
        const val DEFAULT_MODEL_FILENAME = "Qwen2.5-0.5B-Instruct_multi-prefill-seq_q8_ekv1280.task"
        const val DEFAULT_MODEL_URL =
            "https://huggingface.co/litert-community/Qwen2.5-0.5B-Instruct/resolve/main/Qwen2.5-0.5B-Instruct_multi-prefill-seq_q8_ekv1280.task"
    }
}
