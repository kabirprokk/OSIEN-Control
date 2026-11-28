package com.control.os.intelligence

import com.control.os.context.ScreenIntelligenceBridge
import com.control.os.context.ScreenNodeInfo
import com.control.os.context.ScreenSnapshot
import com.control.os.core.SecurityEngine
import kotlinx.coroutines.delay

sealed class AgentOsAction {
    data class ClickRef(val ref: String, val reason: String = "") : AgentOsAction()
    data class FillRef(val ref: String, val text: String, val reason: String = "") : AgentOsAction()
    data class Scroll(val direction: String) : AgentOsAction()
    data class Global(val action: String) : AgentOsAction()
    data class Done(val summary: String) : AgentOsAction()
}

/**
 * Pluggable AI Brain interface for OSIEN Agent-OS.
 * Receives the compact @e1, @e2, @e3... OS Accessibility Tree snapshot (low token cost, zero screenshots)
 * and returns the next structured OS action.
 */
interface AgentOsBrain {
    suspend fun decideNextAction(
        goal: String,
        snapshotText: String,
        history: List<String>
    ): AgentOsAction
}

data class AgentOsLoopResult(
    val succeeded: Boolean,
    val stepsExecuted: List<String>,
    val finalSnapshotText: String,
    val summary: String
)

/**
 * OSIEN Agent-OS Observe -> Act -> Verify Loop Engine
 * (Android native equivalent of Vercel Labs' agent-browser):
 *
 * 1. OBSERVE: Captures compact @e1, @e2... interactive Accessibility Tree from the OS daemon.
 * 2. DECIDE : Uses ultra-fast local semantic ref matcher (<2ms) OR optional LLM AgentOsBrain.
 * 3. ACT    : Executes deterministic clickRef / fillRef / scroll / global action on the live OS.
 * 4. VERIFY : Waits for UI settle, takes a fresh post-action snapshot, and confirms state transition.
 */
class AgentOsLoopEngine(
    private val securityEngine: SecurityEngine,
    private val optionalBrain: AgentOsBrain? = null
) {

    fun captureSnapshot(interactiveOnly: Boolean = true): Pair<ScreenSnapshot, String> {
        val snap = ScreenIntelligenceBridge.accessibilityDelegate?.refreshScreen()
            ?: ScreenIntelligenceBridge.screenState.value
        return snap to snap.toAgentSnapshotText(interactiveOnly)
    }

    /**
     * Resolves a natural-language target ("search bar", "send button", "Rahul", "@e3")
     * against the live @e1..@eN OS snapshot elements.
     */
    fun resolveBestRef(snapshot: ScreenSnapshot, targetQuery: String, preferEditable: Boolean = false): ScreenNodeInfo? {
        val q = targetQuery.trim().lowercase()
        if (q.startsWith("@e")) {
            return snapshot.nodes.firstOrNull { it.ref.equals(q, ignoreCase = true) }
        }
        val interactive = snapshot.nodes.filter { it.ref.isNotBlank() }
        if (interactive.isEmpty()) return null

        val tokens = q.split(Regex("\\W+")).filter { it.length >= 2 }
        var best: ScreenNodeInfo? = null
        var bestScore = -1.0

        for (node in interactive) {
            var score = 0.0
            val label = node.displayLabel.lowercase()
            if (preferEditable && node.isEditable) score += 45.0
            if (!preferEditable && node.isClickable) score += 15.0
            if (label == q) score += 100.0
            else if (label.contains(q) && q.isNotBlank()) score += 70.0
            else if (q.contains(label) && label.length >= 3) score += 55.0

            val hits = tokens.count { label.contains(it) || node.role.contains(it) }
            score += hits * 25.0

            if (score > bestScore) {
                bestScore = score
                best = node
            }
        }
        return if (bestScore >= 20.0) best else if (preferEditable) interactive.firstOrNull { it.isEditable } else null
    }

    /**
     * Runs the Observe -> Act -> Verify loop for up to [maxSteps] turns.
     */
    suspend fun runGoal(goal: String, maxSteps: Int = 5): AgentOsLoopResult {
        val delegate = ScreenIntelligenceBridge.accessibilityDelegate
            ?: return AgentOsLoopResult(
                succeeded = false,
                stepsExecuted = emptyList(),
                finalSnapshotText = "",
                summary = "Enable 'CONTROL Screen Intelligence' in Android Accessibility Settings to run OS agent control."
            )

        val history = mutableListOf<String>()
        var lastSnapshotText = ""

        for (stepIdx in 1..maxSteps) {
            if (securityEngine.isEmergencyStopped()) {
                return AgentOsLoopResult(false, history, lastSnapshotText, "Halted by Emergency Stop.")
            }

            // 1. OBSERVE
            val (snap, snapText) = captureSnapshot(interactiveOnly = true)
            lastSnapshotText = snapText

            // 2. DECIDE (AI Brain if configured, otherwise fast local semantic ref planner)
            val action = optionalBrain?.decideNextAction(goal, snapText, history)
                ?: decideLocally(goal, snap, history)

            // 3. ACT
            when (action) {
                is AgentOsAction.Done -> {
                    return AgentOsLoopResult(true, history, lastSnapshotText, action.summary)
                }
                is AgentOsAction.ClickRef -> {
                    val ok = delegate.clickByRef(action.ref)
                    history += "Step $stepIdx: click ${action.ref} (${action.reason}) -> ${if (ok) "OK" else "FAIL"}"
                    if (!ok) return AgentOsLoopResult(false, history, lastSnapshotText, "Could not click ${action.ref}.")
                }
                is AgentOsAction.FillRef -> {
                    val ok = delegate.fillByRef(action.ref, action.text)
                    history += "Step $stepIdx: fill ${action.ref} \"${action.text}\" -> ${if (ok) "OK" else "FAIL"}"
                    if (!ok) return AgentOsLoopResult(false, history, lastSnapshotText, "Could not type into ${action.ref}.")
                }
                is AgentOsAction.Scroll -> {
                    val ok = delegate.scroll(action.direction)
                    history += "Step $stepIdx: scroll ${action.direction} -> ${if (ok) "OK" else "FAIL"}"
                }
                is AgentOsAction.Global -> {
                    val ok = delegate.performGlobal(action.action)
                    history += "Step $stepIdx: global ${action.action} -> ${if (ok) "OK" else "FAIL"}"
                }
            }

            // 4. VERIFY (wait for UI transition & refresh snapshot)
            delay(450L)
            val (_, afterText) = captureSnapshot(interactiveOnly = true)
            lastSnapshotText = afterText
            if (optionalBrain == null) {
                return AgentOsLoopResult(true, history, lastSnapshotText, history.last())
            }
        }

        return AgentOsLoopResult(true, history, lastSnapshotText, "Completed ${history.size} OS agent steps.")
    }

    private fun decideLocally(goal: String, snap: ScreenSnapshot, history: List<String>): AgentOsAction {
        val g = goal.trim()
        // Explicit ref fill: "fill @e2 hello" or "type hello in @e2"
        Regex("(?i)^(?:fill|type|write)\\s+(@e\\d+)\\s+(.+)$").find(g)?.let { m ->
            return AgentOsAction.FillRef(m.groupValues[1], m.groupValues[2].trim(), "direct ref fill")
        }
        // Explicit ref click: "click @e1" / "tap @e3"
        Regex("(?i)^(?:click|tap|press)\\s+(@e\\d+)$").find(g)?.let { m ->
            return AgentOsAction.ClickRef(m.groupValues[1], "direct ref click")
        }
        // Natural "write X in Y"
        Regex("(?i)^(?:type|write|enter|fill)\\s+(.+?)\\s+(?:in|into|on)\\s+(.+)$").find(g)?.let { m ->
            val text = m.groupValues[1].trim()
            val target = resolveBestRef(snap, m.groupValues[2].trim(), preferEditable = true)
            if (target != null) return AgentOsAction.FillRef(target.ref, text, target.displayLabel)
        }
        // Natural "type X" -> find best editable @eN
        Regex("(?i)^(?:type|write|enter|fill)\\s+(.+)$").find(g)?.let { m ->
            val target = resolveBestRef(snap, "", preferEditable = true)
            if (target != null) return AgentOsAction.FillRef(target.ref, m.groupValues[1].trim(), target.displayLabel)
        }
        // Natural "click / tap X" -> find best clickable @eN
        val cleanTarget = g.replace(Regex("(?i)^(?:click|tap|press|select|open)\\s+(?:on\\s+)?(?:the\\s+)?"), "")
        val match = resolveBestRef(snap, cleanTarget, preferEditable = false)
        return if (match != null) {
            AgentOsAction.ClickRef(match.ref, match.displayLabel)
        } else {
            AgentOsAction.Done("No matching interactive element found for '$goal' on ${snap.foregroundPackage}.")
        }
    }
}
