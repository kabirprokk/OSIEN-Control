package com.control.os.context

data class BatteryInfo(
    val levelPercent: Int = -1,
    val isCharging: Boolean = false,
    val chargeSource: String = "Unknown",
    val temperatureC: Float = 0f,
    val voltageMv: Int = 0,
    val health: String = "Unknown"
)

data class NetworkInfo(
    val isConnected: Boolean = false,
    val transportType: String = "None",
    val isMetered: Boolean = false,
    val downstreamKbps: Int = 0
)

data class BluetoothInfo(
    val isSupported: Boolean = false,
    val isEnabled: Boolean = false,
    val bondedDevices: List<String> = emptyList()
)

data class AudioState(
    val mediaVolume: Int = 0,
    val mediaMaxVolume: Int = 15,
    val ringVolume: Int = 0,
    val ringMaxVolume: Int = 7,
    val alarmVolume: Int = 0,
    val alarmMaxVolume: Int = 7,
    val ringerMode: String = "Normal",
    val isMusicActive: Boolean = false
)

data class StorageInfo(
    val totalBytes: Long = 0L,
    val freeBytes: Long = 0L,
    val usedBytes: Long = 0L,
    val ramTotalMb: Long = 0L,
    val ramAvailableMb: Long = 0L,
    val isLowMemory: Boolean = false
)

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val normalizedLabel: String
)

data class NotificationInfo(
    val key: String,
    val packageName: String,
    val appName: String,
    val title: String,
    val text: String,
    val postedAtMs: Long,
    val hasReplyAction: Boolean
)

data class ScreenNodeInfo(
    val ref: String = "",
    val role: String = "node",
    val viewId: String?,
    val className: String?,
    val text: String?,
    val contentDescription: String?,
    val hintText: String? = null,
    val isClickable: Boolean,
    val isEditable: Boolean,
    val isScrollable: Boolean,
    val isFocused: Boolean = false,
    val isChecked: Boolean = false,
    val centerX: Int = 0,
    val centerY: Int = 0
) {
    val displayLabel: String
        get() = text?.takeIf { it.isNotBlank() }
            ?: contentDescription?.takeIf { it.isNotBlank() }
            ?: hintText?.takeIf { it.isNotBlank() }
            ?: viewId?.substringAfterLast("/")?.takeIf { it.isNotBlank() }
            ?: role

    fun toCompactRefLine(): String {
        val flags = buildList {
            if (isEditable) add("editable")
            if (isFocused) add("focused")
            if (isChecked) add("checked")
            if (isScrollable) add("scrollable")
        }.joinToString(",")
        val flagStr = if (flags.isNotEmpty()) " {$flags}" else ""
        return "$ref [$role] \"${displayLabel.take(60)}\" ($centerX,$centerY)$flagStr"
    }
}

data class ScreenSnapshot(
    val foregroundPackage: String = "",
    val visibleTexts: List<String> = emptyList(),
    val nodes: List<ScreenNodeInfo> = emptyList(),
    val capturedAtMs: Long = 0L
) {
    /**
     * Compact Vercel agent-browser-style Accessibility Tree representation (@e1, @e2, ...)
     * designed for ultra-low-token AI reasoning and deterministic OS ref targeting.
     */
    fun toAgentSnapshotText(interactiveOnly: Boolean = true): String {
        val filtered = if (interactiveOnly) {
            nodes.filter { it.ref.isNotBlank() && (it.isClickable || it.isEditable || it.isScrollable) }
        } else {
            nodes.filter { it.ref.isNotBlank() }
        }
        return buildString {
            appendLine("APP: ${foregroundPackage.ifBlank { "unknown" }}")
            appendLine("ELEMENTS (${filtered.size}):")
            filtered.take(60).forEach { appendLine(it.toCompactRefLine()) }
        }.trim()
    }
}

data class DeviceContextSnapshot(
    val battery: BatteryInfo = BatteryInfo(),
    val network: NetworkInfo = NetworkInfo(),
    val bluetooth: BluetoothInfo = BluetoothInfo(),
    val audio: AudioState = AudioState(),
    val storage: StorageInfo = StorageInfo(),
    val screen: ScreenSnapshot = ScreenSnapshot(),
    val activeNotifications: List<NotificationInfo> = emptyList(),
    val installedAppsCount: Int = 0,
    val clipboardPreview: String = "",
    val lastLocation: String = "",
    val updatedAtMs: Long = System.currentTimeMillis()
)
