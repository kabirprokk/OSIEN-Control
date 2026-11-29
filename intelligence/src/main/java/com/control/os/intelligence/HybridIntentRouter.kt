package com.control.os.intelligence

import com.control.os.context.ContextEngine
import com.control.os.core.CommandRoutingTier
import com.control.os.core.ExecutionPlan
import com.control.os.core.ExecutionStep
import com.control.os.core.PerformanceMonitor
import com.control.os.memory.MemoryEngine
import com.control.os.tools.UniversalToolRegistry
import java.util.concurrent.ConcurrentHashMap

interface CloudReasoningProvider {
    suspend fun planComplexCommand(command: String, contextSummary: String): ExecutionPlan?
}

/**
 * 4-Tier Hybrid Intelligence Router:
 * - Tier 0: Cached & Deterministic Native Command Engine (<10 ms)
 * - Tier 1: Lightweight Intent, Entity Extraction & Semantic Tool Search (<30 ms)
 * - Tier 2: Multi-Command Decomposition & Contextual DAG Planner
 * - Tier 3: Optional Cloud Reasoning Fallback (only when configured & local confidence is low)
 */
class HybridIntentRouter(
    private val registry: UniversalToolRegistry,
    private val contextEngine: ContextEngine?,
    private val memoryEngine: MemoryEngine?,
    private val performanceMonitor: PerformanceMonitor,
    private val cloudFallback: CloudReasoningProvider? = null
) {
    private val planCache = ConcurrentHashMap<String, ExecutionPlan>()

    // Pre-compiled regexes for zero-allocation sub-millisecond Tier 0 routing
    private val rxWakePrefix = Regex("^(?i)(hey\\s+control|ok\\s+control|okay\\s+control|hi\\s+control|control)[,\\s:]+")
    private val rxDecompose = Regex(
        "\\s*(?:,|;|\\bthen\\b|\\band\\s+(?:then\\s+)?(?=open|launch|start|close|exit|quit|dismiss|hide|turn|toggle|enable|disable|set|play|pause|stop|next|previous|remind|call|dial|message|send|check|search|find|look|navigate|tap|click|press|select|hit|touch|type|write|enter|input|fill|scroll|swipe|go|back|home|point|show|highlight|skip|wait))\\s*",
        RegexOption.IGNORE_CASE
    )
    private val rxFlashOn = Regex("(turn\\s+on|enable|start)\\s+(the\\s+)?(flashlight|torch)")
    private val rxFlashOff = Regex("(turn\\s+off|disable|stop)\\s+(the\\s+)?(flashlight|torch)")
    private val rxBrightness = Regex("brightness\\s+(?:to\\s+)?(\\d{1,3})")
    private val rxVolume = Regex("(?:media\\s+)?volume\\s+(?:to\\s+)?(\\d{1,3})")
    private val rxWhatsappMsg = Regex("(?:whatsapp\\s+)?message\\s+([a-zA-Z0-9_ ]+?)\\s+(?:that|saying|:)\\s+(.+)", RegexOption.IGNORE_CASE)
    private val rxCall = Regex("^(?:call|dial|ring)\\s+(.+)", RegexOption.IGNORE_CASE)
    private val rxRemind = Regex("^remind\\s+me\\s+(?:to\\s+)?(.+)", RegexOption.IGNORE_CASE)
    private val rxTimer = Regex("(?:set|start)\\s+(?:a\\s+)?(?:(\\d+)\\s*(second|sec|minute|min|hour|hr)s?\\s+timer|timer\\s+(?:for\\s+)?(\\d+)\\s*(second|sec|minute|min|hour|hr)s?)", RegexOption.IGNORE_CASE)
    private val rxAlarm = Regex("set\\s+(?:an?\\s+)?alarm\\s+(?:for\\s+|at\\s+)?(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?", RegexOption.IGNORE_CASE)
    private val rxMath = Regex("^(?:calculate|compute|what is)\\s+([0-9+\\-*/^%.() sqrtincoalg]+)$", RegexOption.IGNORE_CASE)
    private val rxNote = Regex("^(?:take|create|save)\\s+(?:a\\s+)?note\\s*(?:about|:)?\\s+(.+)", RegexOption.IGNORE_CASE)
    private val rxRemember = Regex("^remember\\s+(?:that\\s+)?my\\s+(.+?)\\s+is\\s+(.+)", RegexOption.IGNORE_CASE)
    private val rxOpenApp = Regex("^(?:open|launch|start)\\s+(.+)", RegexOption.IGNORE_CASE)
    private val rxWebSearch = Regex("^(?:search|google|look up)\\s+(?:for\\s+)?(.+)", RegexOption.IGNORE_CASE)
    private val rxClickUi = Regex("^(?:tap|click|press|select|hit|touch)\\s+(?:on\\s+)?(?:the\\s+)?(.+?)(?:\\s+button)?$", RegexOption.IGNORE_CASE)
    private val rxTypeUi = Regex("^(?:type|write|enter|input|fill)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val rxClickRef = Regex("^(?:tap|click|press)\\s+(@e\\d+)$", RegexOption.IGNORE_CASE)
    private val rxFillRef = Regex("^(?:fill|type|write|enter)\\s+(@e\\d+)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val rxNumber = Regex("-?\\d+(?:\\.\\d+)?")

    fun clearCache() {
        planCache.clear()
    }

    /**
     * Strips wake words ("Hey Control", "Control") and normalizes Hinglish shortcuts.
     */
    fun normalizeCommand(raw: String): String {
        var s = raw.trim()
            .replace(rxWakePrefix, "")
            .trim()
        // Common Hinglish command normalization for instant native routing
        s = s.replace(Regex("(?i)\\bchalu\\s+karo\\b"), "turn on")
            .replace(Regex("(?i)\\bon\\s+karo\\b"), "turn on")
            .replace(Regex("(?i)\\bband\\s+karo\\b"), "turn off")
            .replace(Regex("(?i)\\boff\\s+karo\\b"), "turn off")
            .replace(Regex("(?i)\\bkholo\\b"), "open")
            .replace(Regex("(?i)\\bcall\\s+lagao\\b"), "call")
            .replace(Regex("(?i)\\byaad\\s+dilana\\b"), "remind me")
        return s.trim()
    }

    suspend fun route(rawCommand: String, offlineOnly: Boolean = false): ExecutionPlan {
        val cleaned = normalizeCommand(rawCommand)
        val cacheKey = cleaned.lowercase()

        // Tier 0A: Cached command recognition (Target: <10 ms, typical <0.2 ms)
        planCache[cacheKey]?.let { cached ->
            val (plan, elapsed) = performanceMonitor.measure("cached_recognition") {
                cached.copy(
                    rawCommand = rawCommand,
                    routingTier = CommandRoutingTier.TIER_0_CACHED_DETERMINISTIC,
                    createdAtMs = System.currentTimeMillis()
                )
            }
            return plan.copy(routingLatencyMs = elapsed)
        }

        val (builtPlan, routingMs) = performanceMonitor.measure("intent_routing") {
            val clauses = decomposeMultiCommand(cleaned)
            if (clauses.size > 1) {
                val rawSteps = clauses.mapNotNull { clause -> resolveSingleClause(clause) }
                // Smart dependency chaining: if an app launch is followed by UI tap/type/scroll actions,
                // chain them sequentially so the app finishes opening before CONTROL taps or types!
                val chained = mutableListOf<ExecutionStep>()
                var previousStepId: String? = null
                for (st in rawSteps) {
                    val isUiAction = st.toolId.startsWith("ui.") || st.toolId.startsWith("agent.os.")
                    val nextStep = if (isUiAction && previousStepId != null) {
                        st.copy(dependsOn = listOf(previousStepId))
                    } else st
                    chained += nextStep
                    previousStepId = nextStep.id
                }
                if (chained.isNotEmpty()) {
                    ExecutionPlan(
                        rawCommand = rawCommand,
                        routingTier = CommandRoutingTier.TIER_2_CONTEXTUAL_PLANNER,
                        steps = chained,
                        confidence = 0.92f
                    )
                } else {
                    fallbackSemanticPlan(rawCommand, cleaned)
                }
            } else {
                val deterministic = matchDeterministic(cleaned)
                if (deterministic != null) {
                    ExecutionPlan(
                        rawCommand = rawCommand,
                        routingTier = CommandRoutingTier.TIER_0_CACHED_DETERMINISTIC,
                        steps = listOf(deterministic),
                        confidence = 0.98f
                    )
                } else {
                    fallbackSemanticPlan(rawCommand, cleaned)
                }
            }
        }

        // Remote reasoning is optional and must never run in offline mode.
        val finalPlan = if (!offlineOnly && builtPlan.confidence < 0.70f && cloudFallback != null) {
            cloudFallback.planComplexCommand(cleaned, contextEngine?.summarizeContext().orEmpty())
                ?: builtPlan
        } else {
            builtPlan
        }.copy(routingLatencyMs = routingMs)

        if (finalPlan.confidence >= 0.80f && finalPlan.steps.size == 1 && planCache.size < 512) {
            planCache[cacheKey] = finalPlan
        }
        return finalPlan
    }

    /**
     * Splits compound instructions like:
     * "Open WhatsApp, message Rahul that I'll be there in ten minutes, turn on Bluetooth, play my favourite playlist and remind me to call the client at seven"
     */
    fun decomposeMultiCommand(text: String): List<String> {
        val rawParts = text.split(rxDecompose)
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        // Merge "open whatsapp" + "message rahul ..." into a single WhatsApp message step when adjacent
        val merged = mutableListOf<String>()
        var i = 0
        while (i < rawParts.size) {
            val cur = rawParts[i]
            val next = rawParts.getOrNull(i + 1)
            if (cur.equals("open whatsapp", true) && next != null && next.lowercase().startsWith("message ")) {
                merged += "whatsapp $next"
                i += 2
            } else {
                merged += cur
                i++
            }
        }
        return merged
    }

    private fun resolveSingleClause(clause: String): ExecutionStep? {
        return matchDeterministic(clause) ?: semanticBestStep(clause)?.first
    }

    /**
     * Tier 0 Deterministic Native Command Matcher.
     * Executes zero-allocation / regex rules in microseconds without any ML/network roundtrip.
     */
    private fun matchDeterministic(clause: String): ExecutionStep? {
        val lower = clause.lowercase().trim()

        // Emergency stop
        if (lower in setOf("emergency stop", "stop everything", "halt", "abort all")) {
            return step("intel.security.emergency_stop")
        }
        if (lower in setOf("press enter", "hit enter", "submit input", "press search", "hit search")) {
            return step("ui.action.submit_input")
        }

        // Explicit screen verbs take precedence over words inside the text being typed or tapped.
        rxClickRef.find(clause)?.let { m ->
            return step("agent.os.click_ref", mapOf("ref" to m.groupValues[1]))
        }
        rxFillRef.find(clause)?.let { m ->
            return step("agent.os.fill_ref", mapOf("ref" to m.groupValues[1], "text" to m.groupValues[2].trim()))
        }
        rxTypeUi.find(clause)?.let { m ->
            return step("ui.action.input_text", mapOf("text" to m.groupValues[1].trim()))
        }
        if (lower !in setOf("press back", "press home", "press recent apps")) {
            rxClickUi.find(clause)?.let { m ->
                return step("ui.action.click_text", mapOf("text" to m.groupValues[1].trim()))
            }
        }
        Regex("^(?:search|play|watch)\\s+(.+?)\\s+(?:on|in)\\s+youtube$", RegexOption.IGNORE_CASE).find(clause)?.let { m ->
            return step("app.youtube.search", mapOf("query" to m.groupValues[1].trim()))
        }
        Regex("^(?:play|search)\\s+(.+?)\\s+(?:on|in)\\s+spotify$", RegexOption.IGNORE_CASE).find(clause)?.let { m ->
            return step("app.spotify.search", mapOf("query" to m.groupValues[1].trim()))
        }
        Regex("^(?:search|buy|find)\\s+(.+?)\\s+(?:on|in)\\s+amazon$", RegexOption.IGNORE_CASE).find(clause)?.let { m ->
            return step("app.amazon.search", mapOf("query" to m.groupValues[1].trim()))
        }
        Regex("^(?:search|buy|find)\\s+(.+?)\\s+(?:on|in)\\s+flipkart$", RegexOption.IGNORE_CASE).find(clause)?.let { m ->
            return step("app.flipkart.search", mapOf("query" to m.groupValues[1].trim()))
        }
        if (rxWebSearch.matches(clause) && !Regex("(?i)\\s+(?:on|in)\\s+(?:youtube|spotify|amazon|flipkart)$").containsMatchIn(clause)) {
            return contextualSearchStep(rxWebSearch.find(clause)!!.groupValues[1].trim())
        }
        Regex("^(?:calculate|compute|what is|what's)\\s+(.+)$", RegexOption.IGNORE_CASE).find(clause)?.let { m ->
            spokenMathExpression(m.groupValues[1])?.let { expression ->
                return step("prod.math.evaluate", mapOf("expression" to expression))
            }
        }

        // Flashlight
        if (rxFlashOn.containsMatchIn(lower) || lower == "flashlight on") {
            return step("device.flashlight.on")
        }
        if (rxFlashOff.containsMatchIn(lower) || lower == "flashlight off") {
            return step("device.flashlight.off")
        }
        if (lower.contains("toggle flashlight") || lower.contains("toggle torch")) {
            return step("device.flashlight.toggle")
        }

        // Brightness
        rxBrightness.find(lower)?.let { m ->
            return step("device.brightness.set", mapOf("percent" to m.groupValues[1]))
        }
        if (lower.contains("auto brightness") || lower.contains("adaptive brightness")) {
            return step("device.brightness.auto_on")
        }

        // Volume
        rxVolume.find(lower)?.let { m ->
            return step("device.volume.media_set", mapOf("percent" to m.groupValues[1]))
        }
        if (lower.contains("volume up") || lower.contains("increase volume") || lower.contains("louder")) {
            return step("device.volume.media_up")
        }
        if (lower.contains("volume down") || lower.contains("decrease volume") || lower.contains("quieter")) {
            return step("device.volume.media_down")
        }
        if (lower == "mute" || lower.contains("mute media") || lower.contains("mute volume")) {
            return step("device.volume.media_mute")
        }
        if (lower.contains("silent mode") || lower.contains("put phone on silent")) {
            return step("device.sound.profile_silent")
        }
        if (lower.contains("vibrate mode")) {
            return step("device.sound.profile_vibrate")
        }
        if (lower.contains("do not disturb") || lower.contains("dnd")) {
            return step(if (lower.contains("off") || lower.contains("disable")) "device.dnd.off" else "device.dnd.priority")
        }

        // Connectivity Settings
        if (lower.contains("bluetooth")) return step("device.settings.bluetooth")
        if (lower.contains("wi-fi") || lower.contains("wifi")) return step("device.settings.wifi")
        if (lower.contains("airplane mode")) return step("device.settings.airplane")
        if (lower.contains("hotspot")) return step("device.settings.hotspot_tether")

        // WhatsApp messaging
        rxWhatsappMsg.find(clause)?.let { m ->
            val contact = memoryEngine?.resolveAlias(m.groupValues[1].trim(), "alias_contact") ?: m.groupValues[1].trim()
            val msg = m.groupValues[2].trim()
            return step("comm.whatsapp.message", mapOf("contact" to contact, "message" to msg))
        }

        // Phone call
        rxCall.find(clause)?.let { m ->
            val rawTarget = m.groupValues[1].trim()
            val resolved = memoryEngine?.resolveAlias(rawTarget, "alias_contact") ?: rawTarget
            return step("comm.phone.call", mapOf("target" to resolved))
        }

        // Favourite playlist / music playback
        if (lower.contains("favourite playlist") || lower.contains("favorite playlist")) {
            return step("app.spotify.play_favourite")
        }
        if (lower == "play music" || lower == "resume music") return step("device.media.play")
        if (lower == "pause music" || lower == "stop music") return step("device.media.pause")
        if (lower == "next song" || lower == "next track") return step("device.media.next")
        if (lower == "previous song" || lower == "previous track") return step("device.media.previous")

        // Reminders & Tasks
        rxRemind.find(clause)?.let { m ->
            return step("prod.tasks.create", mapOf("title" to m.groupValues[1].trim(), "priority" to "1"))
        }

        // Timers
        rxTimer.find(clause)?.let { m ->
            val num = (m.groupValues[1].ifEmpty { m.groupValues[3] }).toIntOrNull() ?: 5
            val unit = (m.groupValues[2].ifEmpty { m.groupValues[4] }).lowercase()
            val secs = when {
                unit.startsWith("h") -> num * 3600
                unit.startsWith("m") -> num * 60
                else -> num
            }
            return step("prod.timer.start", mapOf("seconds" to secs.toString()))
        }

        // Alarms
        rxAlarm.find(clause)?.let { m ->
            var h = m.groupValues[1].toIntOrNull() ?: 7
            val min = m.groupValues[2].toIntOrNull() ?: 0
            val ampm = m.groupValues[3].lowercase()
            if (ampm == "pm" && h < 12) h += 12
            if (ampm == "am" && h == 12) h = 0
            return step("prod.alarm.set", mapOf("hour" to h.toString(), "minute" to min.toString()))
        }

        // Math calculation
        rxMath.find(clause)?.let { m ->
            return step("prod.math.evaluate", mapOf("expression" to m.groupValues[1].trim()))
        }

        // Notes
        rxNote.find(clause)?.let { m ->
            return step("prod.notes.create", mapOf("title" to "Voice Note", "body" to m.groupValues[1].trim()))
        }

        // Memory learning ("remember that my work app is Slack")
        rxRemember.find(clause)?.let { m ->
            val k = m.groupValues[1].trim()
            val v = m.groupValues[2].trim()
            val cat = if (k.contains("app", true)) "alias_app" else "preference"
            return step("intel.memory.remember", mapOf("key" to k, "value" to v, "category" to cat))
        }

        // Battery / Storage / Context
        if (lower.contains("battery")) return step("device.info.battery_level")
        if (lower.contains("storage") || lower.contains("disk space")) return step("device.info.storage_status")
        if (lower.contains("read notifications") || lower.contains("my notifications")) return step("comm.notifications.read_all")

        // OSIEN Agent-OS Snapshot-and-Ref & Visual Pointer Commands (Nūs-Companion style: Ask, Point, Guide, Act!)
        if (lower in setOf("snapshot", "snapshot screen", "screen snapshot", "show screen refs", "os snapshot")) {
            return step("agent.os.snapshot")
        }
        Regex("^(?:where\\s+is|point\\s+to|point\\s+at|show\\s+me\\s+where|highlight|guide\\s+me\\s+to)\\s+(?:the\\s+)?(.+)$", RegexOption.IGNORE_CASE).find(clause)?.let { m ->
            return step("agent.os.point_element", mapOf("target" to m.groupValues[1].trim()))
        }
        rxClickRef.find(clause)?.let { m ->
            return step("agent.os.click_ref", mapOf("ref" to m.groupValues[1]))
        }
        rxFillRef.find(clause)?.let { m ->
            return step("agent.os.fill_ref", mapOf("ref" to m.groupValues[1], "text" to m.groupValues[2].trim()))
        }

        // Universal Close Anything + New Tab + Skip Ad + Icon Click Intelligence
        if (lower in setOf("open new tab", "new tab", "open a new tab", "create new tab", "add tab")) {
            return step("app.browser.new_tab")
        }
        Regex("^(?:open\\s+)?new\\s+tab\\s+(?:and\\s+)?(?:for|search|open|go\\s+to)\\s+(.+)$", RegexOption.IGNORE_CASE).find(clause)?.let { m ->
            return step("app.browser.new_tab", mapOf("query" to m.groupValues[1].trim()))
        }
        if (lower in setOf("close tab", "close this tab", "exit tab")) {
            return step("app.browser.close_tab")
        }
        if (lower in setOf("skip ad", "skip ads", "close ad", "skip")) {
            return step("ui.action.close_target", mapOf("target" to "ad"))
        }
        Regex("^(?:close|exit|quit|dismiss|hide)\\s+(.+)$", RegexOption.IGNORE_CASE).find(clause)?.let { m ->
            val target = m.groupValues[1].trim()
            return step("ui.action.close_target", mapOf("target" to target))
        }
        if (lower in setOf("close", "exit", "quit", "close it")) {
            return step("ui.action.close_target", mapOf("target" to "app"))
        }

        // On-Screen UI Automation (Tap, Click, Write, Type, Scroll, Back, Home, Screenshot)
        if (lower.contains("scroll down") || lower.contains("swipe down") || lower == "go down" || lower == "page down") {
            return step("ui.action.scroll_down")
        }
        if (lower.contains("scroll up") || lower.contains("swipe up") || lower == "go up" || lower == "page up") {
            return step("ui.action.scroll_up")
        }
        if (lower.contains("scroll left") || lower.contains("swipe left")) return step("ui.action.scroll_left")
        if (lower.contains("scroll right") || lower.contains("swipe right")) return step("ui.action.scroll_right")
        if (lower in setOf("go back", "back", "press back", "navigate back", "go to previous")) return step("ui.global.back")
        if (lower in setOf("go home", "home screen", "press home", "go to home")) return step("ui.global.home")
        if (lower in setOf("recent apps", "open recents", "recents", "switch app", "show recents")) return step("ui.global.recents")
        if (lower.contains("take screenshot") || lower == "screenshot") return step("ui.global.take_screenshot")
        if (lower.contains("lock screen") || lower == "lock phone") return step("ui.global.lock_screen")
        if (lower.contains("what is on my screen") || lower.contains("what's on my screen") || lower.contains("read screen") || lower.contains("inspect screen")) {
            return step("ui.screen.inspect")
        }
        if (lower.contains("close popup") || lower.contains("dismiss popup")) return step("ui.global.dismiss_popup")

        rxTypeUi.find(clause)?.let { m ->
            return step("ui.action.input_text", mapOf("text" to m.groupValues[1].trim()))
        }
        rxClickUi.find(clause)?.let { m ->
            return step("ui.action.click_text", mapOf("text" to m.groupValues[1].trim()))
        }

        // Direct Smart Multi-App Intents (YouTube, Spotify, Maps, Amazon, Flipkart)
        Regex("^(?:search|play|watch)\\s+(.+?)\\s+(?:on|in)\\s+youtube$", RegexOption.IGNORE_CASE).find(clause)?.let { m ->
            return step("app.youtube.search", mapOf("query" to m.groupValues[1].trim()))
        }
        Regex("^(?:play|search)\\s+(.+?)\\s+(?:on|in)\\s+spotify$", RegexOption.IGNORE_CASE).find(clause)?.let { m ->
            return step("app.spotify.search", mapOf("query" to m.groupValues[1].trim()))
        }
        Regex("^(?:navigate|directions|take\\s+me|route)\\s+(?:to\\s+)?(.+)$", RegexOption.IGNORE_CASE).find(clause)?.let { m ->
            return step("app.maps.navigate_drive", mapOf("query" to m.groupValues[1].trim()))
        }
        Regex("^(?:search|buy|find)\\s+(.+?)\\s+(?:on|in)\\s+amazon$", RegexOption.IGNORE_CASE).find(clause)?.let { m ->
            return step("app.amazon.search", mapOf("query" to m.groupValues[1].trim()))
        }
        Regex("^(?:search|buy|find)\\s+(.+?)\\s+(?:on|in)\\s+flipkart$", RegexOption.IGNORE_CASE).find(clause)?.let { m ->
            return step("app.flipkart.search", mapOf("query" to m.groupValues[1].trim()))
        }

        // Open / Launch app (uses intelligent fuzzy + semantic ContextEngine.resolveApp)
        rxOpenApp.find(clause)?.let { m ->
            val appName = m.groupValues[1].trim()
            if (appName.equals("settings", true)) return step("device.settings.main")
            return step("app.launch", mapOf("app" to appName))
        }

        // Context-Aware Smart Search (searches INSIDE the active foreground app if one is open, or Google if on home/CONTROL)
        rxWebSearch.find(clause)?.let { m ->
            return contextualSearchStep(m.groupValues[1].trim())
        }

        return null
    }

    private fun contextualSearchStep(query: String): ExecutionStep {
        val fg = com.control.os.context.ScreenIntelligenceBridge.screenState.value.foregroundPackage.lowercase()
        return when {
            fg.contains("youtube") -> step("app.youtube.search", mapOf("query" to query))
            fg.contains("spotify") -> step("app.spotify.search", mapOf("query" to query))
            fg.contains("maps") -> step("app.maps.search", mapOf("query" to query))
            fg.contains("vending") -> step("app.playstore.open", mapOf("query" to query))
            fg.contains("amazon") -> step("app.amazon.search", mapOf("query" to query))
            fg.contains("flipkart") -> step("app.flipkart.search", mapOf("query" to query))
            fg.isNotBlank() && !fg.contains("com.control.os") && !fg.contains("launcher") && !fg.contains("nexuslauncher") && !fg.contains("home") ->
                step("ui.action.in_app_search", mapOf("query" to query))
            else -> step("web.search.google", mapOf("query" to query))
        }
    }

    private fun spokenMathExpression(spoken: String): String? {
        var expression = spoken.lowercase().trim().removeSuffix("?")
        val units = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine")
        for ((tensWord, tensValue) in listOf("twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50, "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90)) {
            for ((index, unit) in units.withIndex()) {
                expression = expression.replace(Regex("\\b$tensWord[ -]+$unit\\b"), (tensValue + index + 1).toString())
            }
        }
        val numberWords = listOf(
            "ninety" to "90", "eighty" to "80", "seventy" to "70", "sixty" to "60",
            "fifty" to "50", "forty" to "40", "thirty" to "30", "twenty" to "20",
            "nineteen" to "19", "eighteen" to "18", "seventeen" to "17",
            "sixteen" to "16", "fifteen" to "15", "fourteen" to "14", "thirteen" to "13",
            "twelve" to "12", "eleven" to "11", "ten" to "10", "nine" to "9",
            "eight" to "8", "seven" to "7", "six" to "6", "five" to "5",
            "four" to "4", "three" to "3", "two" to "2", "one" to "1", "zero" to "0"
        )
        for ((word, digit) in numberWords) {
            expression = expression.replace(Regex("\\b$word\\b"), digit)
        }
        expression = expression
            .replace(Regex("\\b(?:plus|add)\\b"), "+")
            .replace(Regex("\\b(?:minus|subtract)\\b"), "-")
            .replace(Regex("\\b(?:times|multiplied by|multiply by)\\b"), "*")
            .replace(Regex("\\b(?:divided by|divide by|over)\\b"), "/")
            .replace(Regex("\\bsquare root of\\s+(\\d+)\\b"), "sqrt($1)")
            .replace(Regex("\\s+"), "")
        return expression.takeIf { it.isNotBlank() && it.matches(Regex("[0-9+*/^%.()\\-sqrt]+")) }
    }

    private fun fallbackSemanticPlan(rawCommand: String, cleaned: String): ExecutionPlan {
        val match = semanticBestStep(cleaned)
        return if (match != null) {
            ExecutionPlan(
                rawCommand = rawCommand,
                routingTier = CommandRoutingTier.TIER_1_LIGHTWEIGHT_INTENT,
                steps = listOf(match.first),
                confidence = match.second
            )
        } else {
            ExecutionPlan(
                rawCommand = rawCommand,
                routingTier = CommandRoutingTier.TIER_1_LIGHTWEIGHT_INTENT,
                steps = listOf(step("web.search.google", mapOf("query" to cleaned))),
                confidence = 0.35f
            )
        }
    }

    private fun semanticBestStep(clause: String): Pair<ExecutionStep, Float>? {
        val matches = registry.search(clause, limit = 3)
        val top = matches.firstOrNull() ?: return null
        val tool = top.tool
        val args = mutableMapOf<String, String>()
        val firstParam = tool.metadata.parameters.firstOrNull()
        if (firstParam != null) {
            val numberMatch = Regex("-?\\d+(?:\\.\\d+)?").find(clause)
            args[firstParam.name] = when (firstParam.type) {
                com.control.os.core.ToolParameterType.DOUBLE,
                com.control.os.core.ToolParameterType.INTEGER -> numberMatch?.value ?: firstParam.defaultValue ?: "1"
                else -> clause
            }
        }
        val confidence = (top.score / 20.0).coerceIn(0.30, 0.95).toFloat()
        return ExecutionStep(
            toolId = tool.metadata.id,
            toolName = tool.metadata.name,
            args = args,
            riskLevel = tool.metadata.riskLevel
        ) to confidence
    }

    private fun step(toolId: String, args: Map<String, String> = emptyMap()): ExecutionStep {
        val tool = registry.get(toolId)
        return ExecutionStep(
            toolId = toolId,
            toolName = tool?.metadata?.name ?: toolId,
            args = args,
            riskLevel = tool?.metadata?.riskLevel ?: com.control.os.core.ToolRiskLevel.LOW
        )
    }
}
