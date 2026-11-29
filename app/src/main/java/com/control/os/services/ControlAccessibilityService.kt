package com.control.os.services

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.control.os.context.AccessibilityActionDelegate
import com.control.os.context.ScreenIntelligenceBridge
import com.control.os.context.ScreenNodeInfo
import com.control.os.context.ScreenSnapshot
import java.util.concurrent.ConcurrentHashMap

/**
 * OSIEN Agent-OS Accessibility Daemon (Android equivalent of Vercel Labs' agent-browser):
 * - Converts the live Android Accessibility Tree into compact @e1, @e2, @e3... element refs
 * - Maintains a live ref -> (bounds, node) table for instant deterministic clicking & filling
 * - Automatically falls back to hardware GestureDescription finger-tap at exact (centerX, centerY)
 *   for custom/Flutter/React Native/Canvas views where ACTION_CLICK is unsupported!
 */
class ControlAccessibilityService : AccessibilityService(), AccessibilityActionDelegate {

    private val refNodeCache = ConcurrentHashMap<String, ScreenNodeInfo>()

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
        refNodeCache.clear()
        super.onDestroy()
    }

    override fun refreshScreen(): ScreenSnapshot {
        val root = rootInActiveWindow ?: return ScreenIntelligenceBridge.screenState.value
        val nodes = mutableListOf<ScreenNodeInfo>()
        val texts = mutableListOf<String>()
        val counter = intArrayOf(0)
        refNodeCache.clear()
        traverse(root, nodes, texts, counter, depth = 0)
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
        refCounter: IntArray,
        depth: Int
    ) {
        if (node == null || depth > 16 || outNodes.size >= 120) return
        val txt = node.text?.toString()?.trim()
        val desc = node.contentDescription?.toString()?.trim()
        val hint = if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString()?.trim() else null
        if (!txt.isNullOrEmpty()) outTexts += txt
        if (!desc.isNullOrEmpty()) outTexts += desc

        val rect = Rect()
        node.getBoundsInScreen(rect)
        val isVisible = node.isVisibleToUser && rect.width() > 4 && rect.height() > 4
        val interactive = isVisible && (node.isClickable || node.isEditable || node.isScrollable || node.isCheckable)
        val hasLabel = isVisible && (!txt.isNullOrEmpty() || !desc.isNullOrEmpty() || !hint.isNullOrEmpty())

        if (interactive || hasLabel) {
            val ref = if (interactive) "@e${++refCounter[0]}" else ""
            val role = inferRole(node)
            val info = ScreenNodeInfo(
                ref = ref,
                role = role,
                viewId = node.viewIdResourceName,
                className = node.className?.toString(),
                text = txt,
                contentDescription = desc,
                hintText = hint,
                isClickable = node.isClickable,
                isEditable = node.isEditable,
                isScrollable = node.isScrollable,
                isFocused = node.isFocused,
                isChecked = node.isChecked,
                centerX = rect.centerX(),
                centerY = rect.centerY()
            )
            outNodes += info
            if (ref.isNotEmpty()) {
                refNodeCache[ref.lowercase()] = info
            }
        }
        for (i in 0 until node.childCount) {
            traverse(node.getChild(i), outNodes, outTexts, refCounter, depth + 1)
        }
    }

    private fun inferRole(node: AccessibilityNodeInfo): String {
        val cls = node.className?.toString()?.lowercase().orEmpty()
        return when {
            node.isEditable || cls.contains("edittext") -> "input"
            cls.contains("button") -> "button"
            cls.contains("switch") || cls.contains("toggle") -> "switch"
            cls.contains("checkbox") -> "checkbox"
            cls.contains("tab") -> "tab"
            cls.contains("image") && node.isClickable -> "icon_btn"
            node.isScrollable -> "scroll"
            node.isClickable -> "item"
            else -> "text"
        }
    }

    override fun clickByRef(ref: String): Boolean {
        val key = ref.trim().lowercase().let { if (it.startsWith("@")) it else "@$it" }
        val info = refNodeCache[key] ?: run {
            refreshScreen()
            refNodeCache[key]
        } ?: return false

        // Show glowing Hands touch ripple right at the element's screen position!
        ScreenIntelligenceBridge.showPointerCue(info.centerX, info.centerY, "Hands: ${info.displayLabel}", isHandsAction = true)

        // 1. Try viewId / label semantic node click first
        val root = rootInActiveWindow
        if (root != null) {
            val vid = info.viewId
            if (!vid.isNullOrBlank()) {
                val byId = root.findAccessibilityNodeInfosByViewId(vid)
                val matched = byId.firstOrNull { n ->
                    val r = Rect(); n.getBoundsInScreen(r)
                    kotlin.math.abs(r.centerX() - info.centerX) < 30 && kotlin.math.abs(r.centerY() - info.centerY) < 30
                } ?: byId.firstOrNull()
                if (matched != null && clickSelfOrClickableParent(matched)) return true
            }
            val txt = info.text
            if (!txt.isNullOrBlank()) {
                val byText = root.findAccessibilityNodeInfosByText(txt)
                if (byText.any { clickSelfOrClickableParent(it) }) return true
            }
        }
        // 2. Hardware gesture tap fallback at exact screen coordinates (works on Flutter/WebView/Custom UI!)
        return if (info.centerX > 0 || info.centerY > 0) tapCoordinates(info.centerX, info.centerY) else false
    }

    override fun fillByRef(ref: String, text: String): Boolean {
        val key = ref.trim().lowercase().let { if (it.startsWith("@")) it else "@$it" }
        val info = refNodeCache[key] ?: run {
            refreshScreen()
            refNodeCache[key]
        } ?: return false

        val root = rootInActiveWindow ?: return false
        val target = findEditableNear(root, info.centerX, info.centerY)
            ?: findEditableNode(root, info.hintText ?: info.text)
            ?: findEditableNode(root, null)

        if (target != null) {
            target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }
        // Tap coordinates to focus if node wasn't standard EditText
        if (info.centerX > 0 || info.centerY > 0) {
            tapCoordinates(info.centerX, info.centerY)
            return inputText(text, null)
        }
        return false
    }

    override fun tapCoordinates(x: Int, y: Int): Boolean {
        if (x < 0 || y < 0) return false
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 65L))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    override fun clickByText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val raw = text.trim()
        // Strip filler words like "the", "icon", "button", "symbol", "option", "bar", "box", "field"
        val cleaned = raw.lowercase()
            .replace(Regex("\\b(the|a|an|icon|button|symbol|option|tab|item|bar|box|field|input|on|at|in|please)\\b"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifBlank { raw.lowercase() }

        // 1. Handle positional / ordinal requests ("first result", "second item", "top right", "top left", "bottom right")
        if (handlePositionalOrOrdinalClick(cleaned)) return true

        // 2. Expand icon synonyms (e.g., "three dots" -> "more options", "cross" -> "close", "plus" -> "new tab / add")
        val candidates = expandIconSynonyms(cleaned)

        // 3. Fast native text search across all candidate labels
        for (cand in candidates) {
            val matches = root.findAccessibilityNodeInfosByText(cand)
            for (node in matches) {
                if (!node.isVisibleToUser) continue
                val r = Rect(); node.getBoundsInScreen(r)
                if (clickSelfOrClickableParent(node)) {
                    ScreenIntelligenceBridge.showPointerCue(r.centerX(), r.centerY(), "Hands: $cand", isHandsAction = true)
                    return true
                }
            }
        }

        // 4. Deep tree search matching text, contentDescription, hintText, AND viewIdResourceName!
        for (cand in candidates) {
            val fuzzyNode = findNodeByTextDescOrId(root, cand)
            if (fuzzyNode != null) {
                val r = Rect(); fuzzyNode.getBoundsInScreen(r)
                ScreenIntelligenceBridge.showPointerCue(r.centerX(), r.centerY(), "Hands: $cand", isHandsAction = true)
                if (clickSelfOrClickableParent(fuzzyNode)) return true
                if (r.centerX() > 0 || r.centerY() > 0) return tapCoordinates(r.centerX(), r.centerY())
            }
        }
        return false
    }

    private fun handlePositionalOrOrdinalClick(q: String): Boolean {
        val snap = refreshScreen()
        val clickables = snap.nodes.filter { it.isClickable && it.centerX > 0 && it.centerY > 120 }
        val target: ScreenNodeInfo? = when {
            q in setOf("first", "first result", "first video", "first chat", "1st", "top result") ->
                clickables.filter { it.centerY > 260 }.minByOrNull { it.centerY }
            q in setOf("second", "second result", "second video", "second chat", "2nd") ->
                clickables.filter { it.centerY > 260 }.sortedBy { it.centerY }.getOrNull(1)
            q in setOf("third", "third result", "3rd") ->
                clickables.filter { it.centerY > 260 }.sortedBy { it.centerY }.getOrNull(2)
            q.contains("top right") ->
                clickables.filter { it.centerY < 360 }.maxByOrNull { it.centerX }
            q.contains("top left") ->
                clickables.filter { it.centerY < 360 }.minByOrNull { it.centerX }
            q.contains("bottom right") ->
                clickables.maxByOrNull { it.centerX + it.centerY }
            q.contains("bottom left") ->
                clickables.maxByOrNull { -it.centerX + it.centerY }
            else -> null
        }
        if (target != null && target.ref.isNotBlank()) {
            return clickByRef(target.ref)
        }
        return false
    }

    private fun expandIconSynonyms(q: String): List<String> {
        val map = mapOf(
            "search" to listOf("search", "find", "query", "explore", "search_button", "menuitem_search"),
            "magnifying glass" to listOf("search", "find", "explore"),
            "send" to listOf("send", "post", "submit", "reply", "send_button"),
            "three dots" to listOf("more options", "more", "menu", "overflow", "options"),
            "menu" to listOf("menu", "more options", "navigation drawer", "open navigation", "more"),
            "more" to listOf("more options", "more", "menu"),
            "close" to listOf("close", "dismiss", "cancel", "navigate up", "exit", "✕", "×", "close_button"),
            "cross" to listOf("close", "dismiss", "clear", "cancel", "✕", "×"),
            "x" to listOf("close", "dismiss", "clear", "✕"),
            "skip" to listOf("skip", "skip ad", "skip ads", "skip_ad_button"),
            "plus" to listOf("new tab", "add", "create", "new", "compose", "+", "fab", "new_tab_button"),
            "new" to listOf("new tab", "new chat", "new message", "compose", "create", "add", "+"),
            "add" to listOf("add", "new", "create", "+"),
            "share" to listOf("share", "send to", "forward"),
            "like" to listOf("like", "love", "heart", "thumbs up"),
            "heart" to listOf("like", "love", "favorite"),
            "profile" to listOf("profile", "account", "you", "my account", "avatar", "channel"),
            "account" to listOf("account", "profile", "you"),
            "settings" to listOf("settings", "preferences", "gear"),
            "gear" to listOf("settings", "preferences"),
            "back" to listOf("navigate up", "back", "previous"),
            "home" to listOf("home", "feed"),
            "play" to listOf("play", "resume", "watch"),
            "pause" to listOf("pause", "stop"),
            "mic" to listOf("voice", "microphone", "speak", "voice search"),
            "camera" to listOf("camera", "take photo", "shutter"),
            "attach" to listOf("attach", "attachment", "paperclip", "gallery"),
            "call" to listOf("call", "voice call", "audio call"),
            "video call" to listOf("video call", "video")
        )
        return (listOf(q) + (map[q] ?: emptyList())).distinct()
    }

    private fun findNodeByTextDescOrId(node: AccessibilityNodeInfo?, queryLower: String): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isVisibleToUser) {
            val t = node.text?.toString()?.lowercase().orEmpty()
            val d = node.contentDescription?.toString()?.lowercase().orEmpty()
            val h = if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString()?.lowercase().orEmpty() else ""
            val id = node.viewIdResourceName?.substringAfterLast("/")?.lowercase().orEmpty()
            if ((t.isNotEmpty() && (t == queryLower || t.contains(queryLower))) ||
                (d.isNotEmpty() && (d == queryLower || d.contains(queryLower))) ||
                (h.isNotEmpty() && (h == queryLower || h.contains(queryLower))) ||
                (id.isNotEmpty() && (id == queryLower || id.contains(queryLower)))
            ) {
                return node
            }
        }
        for (i in 0 until node.childCount) {
            findNodeByTextDescOrId(node.getChild(i), queryLower)?.let { return it }
        }
        return null
    }

    private fun clickSelfOrClickableParent(start: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = start
        while (cur != null) {
            if (cur.isClickable) return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            cur = cur.parent
        }
        return false
    }

    private fun findEditableNear(node: AccessibilityNodeInfo?, cx: Int, cy: Int): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable) {
            val r = Rect(); node.getBoundsInScreen(r)
            if (kotlin.math.abs(r.centerX() - cx) < 80 && kotlin.math.abs(r.centerY() - cy) < 80) return node
        }
        for (i in 0 until node.childCount) {
            findEditableNear(node.getChild(i), cx, cy)?.let { return it }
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
        val target = focused ?: findEditableNode(root, targetHint) ?: findEditableNode(root, null) ?: run {
            // If no EditText is visible yet, try tapping "Search" / "Message" first to reveal the input box!
            if (clickByText(targetHint ?: "search")) {
                Thread.sleep(320L)
                rootInActiveWindow?.let { r2 ->
                    r2.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
                        ?: findEditableNode(r2, null)
                }
            } else null
        } ?: return false

        val rect = Rect(); target.getBoundsInScreen(rect)
        ScreenIntelligenceBridge.showPointerCue(rect.centerX(), rect.centerY(), "Typing: ${text.take(20)}", isHandsAction = true)

        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val setOk = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return setOk
    }

    override fun submitInput(): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        val focused = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?.takeIf { it.isEditable } ?: return false
        return focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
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
