package com.control.os.core

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat

enum class CapabilityStatus {
    WORKING,
    PERMISSION_DEPENDENT,
    DEVICE_DEPENDENT,
    UNAVAILABLE
}

data class PermissionStatusInfo(
    val permission: String,
    val label: String,
    val granted: Boolean,
    val isSpecial: Boolean,
    val rationale: String
)

data class CapabilityMatrixEntry(
    val capability: String,
    val category: ToolCategory,
    val status: CapabilityStatus,
    val requiredPermission: String?,
    val notes: String
)

class PermissionManager(private val context: Context?) {

    fun isGranted(permission: String): Boolean {
        val ctx = context ?: return false
        return when (permission) {
            "SPECIAL:SYSTEM_ALERT_WINDOW" -> Settings.canDrawOverlays(ctx)
            "SPECIAL:WRITE_SETTINGS" -> Settings.System.canWrite(ctx)
            "SPECIAL:DND_ACCESS" -> {
                val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                nm?.isNotificationPolicyAccessGranted == true
            }
            "SPECIAL:NOTIFICATION_LISTENER" -> {
                val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: ""
                flat.contains(ctx.packageName)
            }
            "SPECIAL:ACCESSIBILITY_SERVICE" -> {
                val flat = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
                flat.contains(ctx.packageName)
            }
            else -> ContextCompat.checkSelfPermission(ctx, permission) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun getAllPermissionStatuses(): List<PermissionStatusInfo> {
        val runtime = listOf(
            Triple(Manifest.permission.RECORD_AUDIO, "Microphone (Voice & Wake Word)", "Required for 'Hey Control' wake word and streaming voice commands."),
            Triple(Manifest.permission.CALL_PHONE, "Phone Calls", "Allows placing phone calls directly on voice command."),
            Triple(Manifest.permission.READ_CONTACTS, "Contacts", "Resolves contact names like 'Rahul' for calls and messages."),
            Triple(Manifest.permission.READ_CALL_LOG, "Call History", "Enables missed-call queries and redial intelligence."),
            Triple(Manifest.permission.SEND_SMS, "Send SMS", "Allows composing and sending SMS messages when authorized."),
            Triple(Manifest.permission.READ_CALENDAR, "Read Calendar", "Checks upcoming meetings and free time slots."),
            Triple(Manifest.permission.WRITE_CALENDAR, "Write Calendar", "Creates calendar events from natural speech."),
            Triple(Manifest.permission.ACCESS_FINE_LOCATION, "Location", "Enables local weather, navigation, and location-based routines."),
            Triple(Manifest.permission.CAMERA, "Camera / Flashlight", "Controls device flashlight torch and camera actions.")
        ).map { (perm, label, rationale) ->
            PermissionStatusInfo(perm, label, isGranted(perm), isSpecial = false, rationale = rationale)
        }

        val apiSpecific = mutableListOf<PermissionStatusInfo>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            apiSpecific += PermissionStatusInfo(
                Manifest.permission.POST_NOTIFICATIONS,
                "Notifications",
                isGranted(Manifest.permission.POST_NOTIFICATIONS),
                isSpecial = false,
                rationale = "Displays reminders, timers, and background status controls."
            )
            apiSpecific += PermissionStatusInfo(
                Manifest.permission.READ_MEDIA_IMAGES,
                "Photos & Screenshots",
                isGranted(Manifest.permission.READ_MEDIA_IMAGES),
                isSpecial = false,
                rationale = "Finds, compresses, and converts local photos."
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            apiSpecific += PermissionStatusInfo(
                Manifest.permission.BLUETOOTH_CONNECT,
                "Bluetooth Devices",
                isGranted(Manifest.permission.BLUETOOTH_CONNECT),
                isSpecial = false,
                rationale = "Inspects paired Bluetooth headsets and audio devices."
            )
        }

        val special = listOf(
            Triple("SPECIAL:SYSTEM_ALERT_WINDOW", "Floating Assistant Overlay", "Displays the frosted-glass CONTROL orb above any app."),
            Triple("SPECIAL:WRITE_SETTINGS", "System Settings Control", "Adjusts screen brightness and screen timeout directly."),
            Triple("SPECIAL:DND_ACCESS", "Do Not Disturb Control", "Switches silent, vibrate, and DND focus profiles."),
            Triple("SPECIAL:NOTIFICATION_LISTENER", "Notification Intelligence", "Reads incoming notifications and enables inline quick replies."),
            Triple("SPECIAL:ACCESSIBILITY_SERVICE", "Screen Intelligence & App Automation", "Understands visible UI elements and executes user-authorized multi-step app actions.")
        ).map { (perm, label, rationale) ->
            PermissionStatusInfo(perm, label, isGranted(perm), isSpecial = true, rationale = rationale)
        }

        return runtime + apiSpecific + special
    }

    fun buildCapabilityMatrix(tools: List<ControlTool>): List<CapabilityMatrixEntry> {
        return tools.groupBy { it.metadata.category }.flatMap { (category, catTools) ->
            val workingCount = catTools.count { it.metadata.requiredPermissions.isEmpty() }
            val permCount = catTools.count { it.metadata.requiredPermissions.isNotEmpty() }
            listOf(
                CapabilityMatrixEntry(
                    capability = "${category.displayName} (Immediate / No Special Permissions)",
                    category = category,
                    status = CapabilityStatus.WORKING,
                    requiredPermission = null,
                    notes = "$workingCount tools immediately ready out-of-the-box."
                ),
                CapabilityMatrixEntry(
                    capability = "${category.displayName} (Permission-Gated System Integrations)",
                    category = category,
                    status = CapabilityStatus.PERMISSION_DEPENDENT,
                    requiredPermission = catTools.flatMap { it.metadata.requiredPermissions }.distinct().take(3).joinToString(", "),
                    notes = "$permCount tools activate automatically once corresponding Android permissions are granted."
                )
            )
        }
    }
}
