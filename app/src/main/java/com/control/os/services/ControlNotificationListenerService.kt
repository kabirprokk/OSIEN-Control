package com.control.os.services

import android.app.Notification
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.control.os.context.NotificationActionDelegate
import com.control.os.context.NotificationInfo
import com.control.os.context.ScreenIntelligenceBridge
import com.control.os.core.SecurityEngine

/**
 * Real-time Notification Listener feeding CONTROL's ContextEngine
 * with untrusted-content sanitization and RemoteInput inline quick-reply.
 */
class ControlNotificationListenerService : NotificationListenerService(), NotificationActionDelegate {

    private val securityEngine = SecurityEngine()

    override fun onListenerConnected() {
        super.onListenerConnected()
        ScreenIntelligenceBridge.notificationDelegate = this
        publishActive()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        publishActive()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        publishActive()
    }

    override fun onDestroy() {
        if (ScreenIntelligenceBridge.notificationDelegate === this) {
            ScreenIntelligenceBridge.notificationDelegate = null
        }
        super.onDestroy()
    }

    private fun publishActive() {
        val list = runCatching { activeNotifications }.getOrNull().orEmpty().map { sbn ->
            val extras = sbn.notification.extras
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val rawText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            val cleanText = securityEngine.sanitizeUntrustedContent(rawText, sbn.packageName).content
            val appName = runCatching {
                val ai = packageManager.getApplicationInfo(sbn.packageName, 0)
                packageManager.getApplicationLabel(ai).toString()
            }.getOrDefault(sbn.packageName)
            val hasReply = sbn.notification.actions?.any { act ->
                act.remoteInputs?.isNotEmpty() == true
            } == true
            NotificationInfo(
                key = sbn.key,
                packageName = sbn.packageName,
                appName = appName,
                title = title,
                text = cleanText,
                postedAtMs = sbn.postTime,
                hasReplyAction = hasReply
            )
        }
        ScreenIntelligenceBridge.updateNotifications(list)
    }

    override fun replyToNotification(key: String, replyText: String): Boolean {
        val target = runCatching { activeNotifications }.getOrNull()?.firstOrNull { it.key == key } ?: return false
        val replyAction = target.notification.actions?.firstOrNull { it.remoteInputs?.isNotEmpty() == true } ?: return false
        val remoteInputs = replyAction.remoteInputs ?: return false
        val fillIn = Intent()
        val bundle = Bundle()
        for (ri in remoteInputs) {
            bundle.putCharSequence(ri.resultKey, replyText)
        }
        RemoteInput.addResultsToIntent(remoteInputs, fillIn, bundle)
        return runCatching {
            replyAction.actionIntent.send(this, 0, fillIn)
            true
        }.getOrDefault(false)
    }

    override fun dismissNotification(key: String): Boolean {
        return runCatching { cancelNotification(key); true }.getOrDefault(false)
    }

    override fun dismissByPackage(packageName: String): Int {
        val matching = runCatching { activeNotifications }.getOrNull().orEmpty().filter {
            it.packageName.contains(packageName, ignoreCase = true)
        }
        matching.forEach { runCatching { cancelNotification(it.key) } }
        return matching.size
    }
}
