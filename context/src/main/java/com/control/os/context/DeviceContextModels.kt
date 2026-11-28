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
    val viewId: String?,
    val className: String?,
    val text: String?,
    val contentDescription: String?,
    val isClickable: Boolean,
    val isEditable: Boolean,
    val isScrollable: Boolean
)

data class ScreenSnapshot(
    val foregroundPackage: String = "",
    val visibleTexts: List<String> = emptyList(),
    val nodes: List<ScreenNodeInfo> = emptyList(),
    val capturedAtMs: Long = 0L
)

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
