package com.control.os.services

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.control.os.context.AccessibilityActionDelegate
import com.control.os.context.ScreenIntelligenceBridge
import com.control.os.context.ScreenNodeInfo
import com.control.os.context.ScreenSnapshot

/**
 * User-authorized Android Accessibility Service powering CONTROL's Screen Intelligence
 * and multi-step Application Automation.
 */
class ControlAccessibilityService : AccessibilityService(), AccessibilityActionDelegate {

    override fun onServiceConnected() {
        super.onServiceConnected()
        ScreenIntelligenceBridge.accessibilityDelegate = this
        refreshScreen()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) {
            refreshScreen()
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (ScreenIntelligenceBridge.accessibilityDelegate === this) {
            ScreenIntelligenceBridge.accessibilityDelegate = null
        }
        super.onDestroy()
    }

    override fun refreshScreen(): ScreenSnapshot {
        val root = rootInActiveWindow ?: return ScreenIntelligenceBridge.screenState.value
        val nodes = mutableListOf<ScreenNodeInfo>()
        val texts = mutableListOf<String>()
        traverse(root, nodes, texts, depth = 0)
        val snap = ScreenSnapshot(
            foregroundPackage = root.packageName?.toString().orEmpty(),
            visibleTexts = texts.distinct().take(60),
            nodes = nodes.take(120),
            capturedAtMs = System.currentTimeMillis()
        )
        ScreenIntelligenceBridge.updateScreen(snap)
        return snap
    }

    private fun traverse(
        node: AccessibilityNodeInfo?,
        outNodes: MutableList<ScreenNodeInfo>,
        outTexts: MutableList<String>,
        depth: Int
    ) {
        if (node == null || depth > 14 || outNodes.size >= 120) return
        val txt = node.text?.toString()?.trim()
        val desc = node.contentDescription?.toString()?.trim()
        if (!txt.isNullOrEmpty()) outTexts += txt
        if (!desc.isNullOrEmpty()) outTexts += desc
        outNodes += ScreenNodeInfo(
            viewId = node.viewIdResourceName,
            className = node.className?.toString(),
            text = txt,
            contentDescription = desc,
            isClickable = node.isClickable,
            isEditable = node.isEditable,
            isScrollable = node.isScrollable
        )
        for (i in 0 until node.childCount) {
            traverse(node.getChild(i), outNodes, outTexts, depth + 1)
        }
    }

    override fun clickByText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val q = text.trim().lowercase()
        // 1. Fast native text search
        val matches = root.findAccessibilityNodeInfosByText(text)
        for (node in matches) {
            if (clickSelfOrClickableParent(node)) return true
        }
        // 2. Deep tree fallback matching contentDescription, partial text, or icon labels (Search, Send, Like, etc.)
        val fuzzyNode = findNodeByTextOrDesc(root, q)
        if (fuzzyNode != null && clickSelfOrClickableParent(fuzzyNode)) return true
        return false
    }

    private fun clickSelfOrClickableParent(start: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = start
        while (cur != null) {
            if (cur.isClickable) return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            cur = cur.parent
        }
        return false
    }

    private fun findNodeByTextOrDesc(node: AccessibilityNodeInfo?, queryLower: String): AccessibilityNodeInfo? {
        if (node == null) return null
        val t = node.text?.toString()?.lowercase().orEmpty()
        val d = node.contentDescription?.toString()?.lowercase().orEmpty()
        if ((t.isNotEmpty() && (t == queryLower || t.contains(queryLower))) ||
            (d.isNotEmpty() && (d == queryLower || d.contains(queryLower)))
        ) {
            return node
        }
        for (i in 0 until node.childCount) {
            findNodeByTextOrDesc(node.getChild(i), queryLower)?.let { return it }
        }
        return null
    }

    override fun clickByViewId(viewId: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val matches = root.findAccessibilityNodeInfosByViewId(viewId)
        return matches.firstOrNull()?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    override fun inputText(text: String, targetHint: String?): Boolean {
        val root = rootInActiveWindow ?: return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
        val target = focused ?: findEditableNode(root, targetHint) ?: findEditableNode(root, null) ?: return false
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    override fun scroll(direction: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val scrollable = findScrollableNode(root) ?: return false
        val action = when (direction.lowercase()) {
            "up", "left" -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            else -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        }
        return scrollable.performAction(action)
    }

    override fun performGlobal(actionName: String): Boolean {
        val code = when (actionName.lowercase()) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS
            "power_dialog" -> GLOBAL_ACTION_POWER_DIALOG
            "toggle_split_screen" -> GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN
            "lock_screen" -> if (Build.VERSION.SDK_INT >= 28) GLOBAL_ACTION_LOCK_SCREEN else return false
            "take_screenshot" -> if (Build.VERSION.SDK_INT >= 28) GLOBAL_ACTION_TAKE_SCREENSHOT else return false
            "dismiss_notification_shade" -> if (Build.VERSION.SDK_INT >= 31) GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE else GLOBAL_ACTION_BACK
            else -> return false
        }
        return performGlobalAction(code)
    }

    private fun findEditableNode(node: AccessibilityNodeInfo?, hint: String?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable && (hint == null || node.hintText?.toString()?.contains(hint, true) == true)) return node
        for (i in 0 until node.childCount) {
            findEditableNode(node.getChild(i), hint)?.let { return it }
        }
        return null
    }

    private fun findScrollableNode(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isScrollable) return node
        for (i in 0 until node.childCount) {
            findScrollableNode(node.getChild(i))?.let { return it }
        }
        return null
    }
}
