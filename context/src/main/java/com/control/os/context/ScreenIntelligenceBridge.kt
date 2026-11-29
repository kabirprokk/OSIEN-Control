package com.control.os.context

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

interface AccessibilityActionDelegate {
    fun clickByText(text: String): Boolean
    fun clickByViewId(viewId: String): Boolean
    fun clickByRef(ref: String): Boolean
    fun fillByRef(ref: String, text: String): Boolean
    fun tapCoordinates(x: Int, y: Int): Boolean
    fun inputText(text: String, targetHint: String?): Boolean
    fun submitInput(): Boolean
    fun scroll(direction: String): Boolean
    fun performGlobal(actionName: String): Boolean
    fun refreshScreen(): ScreenSnapshot
}

interface NotificationActionDelegate {
    fun replyToNotification(key: String, replyText: String): Boolean
    fun dismissNotification(key: String): Boolean
    fun dismissByPackage(packageName: String): Int
}

data class ScreenPointerCue(
    val x: Int,
    val y: Int,
    val label: String,
    val isHandsAction: Boolean = false, // false = Point/Guide ring, true = Hands touch ripple
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Thread-safe bridge connecting Android AccessibilityService, NotificationListenerService,
 * and Visual Screen Pointer / Hands Overlay to CONTROL's ContextEngine and tools.
 */
object ScreenIntelligenceBridge {

    private val _screenState = MutableStateFlow(ScreenSnapshot())
    val screenState: StateFlow<ScreenSnapshot> = _screenState.asStateFlow()

    private val _notifications = MutableStateFlow<List<NotificationInfo>>(emptyList())
    val notifications: StateFlow<List<NotificationInfo>> = _notifications.asStateFlow()

    private val _pointerCue = MutableStateFlow<ScreenPointerCue?>(null)
    val pointerCue: StateFlow<ScreenPointerCue?> = _pointerCue.asStateFlow()

    @Volatile
    var accessibilityDelegate: AccessibilityActionDelegate? = null

    @Volatile
    var notificationDelegate: NotificationActionDelegate? = null

    fun isAccessibilityConnected(): Boolean = accessibilityDelegate != null
    fun isNotificationListenerConnected(): Boolean = notificationDelegate != null

    fun showPointerCue(x: Int, y: Int, label: String, isHandsAction: Boolean = false) {
        if (x > 0 || y > 0) {
            _pointerCue.value = ScreenPointerCue(x, y, label, isHandsAction)
        }
    }

    fun clearPointerCue() {
        _pointerCue.value = null
    }

    fun updateScreen(snapshot: ScreenSnapshot) {
        _screenState.value = snapshot
    }

    fun updateNotifications(list: List<NotificationInfo>) {
        _notifications.value = list
    }

    fun findClickableByText(query: String): ScreenNodeInfo? {
        val q = query.lowercase()
        return _screenState.value.nodes.firstOrNull { node ->
            node.isClickable && (
                node.text?.lowercase()?.contains(q) == true ||
                    node.contentDescription?.lowercase()?.contains(q) == true
                )
        }
    }
}
