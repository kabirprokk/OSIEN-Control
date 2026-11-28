package com.control.os.context

import android.app.ActivityManager
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Real-time, event-driven Device Context Engine.
 * Avoids polling/full scans by subscribing to Android system broadcasts,
 * ConnectivityManager callbacks, and incremental app index caching.
 */
class ContextEngine(private val context: Context?) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _snapshot = MutableStateFlow(DeviceContextSnapshot())
    val snapshot: StateFlow<DeviceContextSnapshot> = _snapshot.asStateFlow()

    private val appIndexByName = ConcurrentHashMap<String, InstalledAppInfo>()
    private val appIndexByPkg = ConcurrentHashMap<String, InstalledAppInfo>()

    @Volatile
    private var started = false

    private var batteryReceiver: BroadcastReceiver? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    fun start() {
        if (started || context == null) return
        started = true
        scope.launch {
            refreshStaticAndTelemetry()
            indexInstalledApps()
        }
        registerBatteryReceiver(context)
        registerNetworkCallback(context)
        observeBridges()
    }

    private fun observeBridges() {
        scope.launch {
            ScreenIntelligenceBridge.screenState.collect { screen ->
                _snapshot.update { it.copy(screen = screen, updatedAtMs = System.currentTimeMillis()) }
            }
        }
        scope.launch {
            ScreenIntelligenceBridge.notifications.collect { list ->
                _snapshot.update { it.copy(activeNotifications = list, updatedAtMs = System.currentTimeMillis()) }
            }
        }
    }

    fun refreshStaticAndTelemetry(): DeviceContextSnapshot {
        val ctx = context ?: return _snapshot.value
        val updated = _snapshot.value.copy(
            battery = readBattery(ctx),
            network = readNetwork(ctx),
            bluetooth = readBluetooth(ctx),
            audio = readAudio(ctx),
            storage = readStorage(ctx),
            clipboardPreview = readClipboardSafe(ctx),
            installedAppsCount = appIndexByPkg.size,
            updatedAtMs = System.currentTimeMillis()
        )
        _snapshot.value = updated
        return updated
    }

    fun indexInstalledApps(): List<InstalledAppInfo> {
        val ctx = context ?: return emptyList()
        val pm = ctx.packageManager
        val launchIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolved = runCatching { pm.queryIntentActivities(launchIntent, 0) }.getOrDefault(emptyList())
        appIndexByName.clear()
        appIndexByPkg.clear()
        val list = resolved.mapNotNull { info ->
            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
            val label = info.loadLabel(pm)?.toString()?.trim().orEmpty().ifEmpty { pkg }
            val normalized = label.lowercase().replace(Regex("[^a-z0-9 ]"), "").trim()
            InstalledAppInfo(pkg, label, normalized).also {
                appIndexByPkg[pkg] = it
                appIndexByName[normalized] = it
            }
        }
        _snapshot.update { it.copy(installedAppsCount = appIndexByPkg.size) }
        return list
    }

    /**
     * Ultra-intelligent app resolver combining:
     * 1. Exact package & label match
     * 2. Smart nickname, abbreviation & semantic category dictionary (e.g. "insta", "yt", "wp", "cab", "food", "music", "gpay")
     * 3. Token & prefix overlap
     * 4. Fuzzy Levenshtein edit-distance & phonetic tolerance for speech-to-text typos ("whatsup", "spotifi", "instgram")
     */
    fun resolveApp(query: String): InstalledAppInfo? {
        if (appIndexByPkg.isEmpty() && context != null) {
            indexInstalledApps()
        }
        val cleaned = query.lowercase()
            .replace(Regex("\\b(the|my|app|application|please|open|launch|start)\\b"), " ")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isEmpty()) return null

        // 1. Direct exact package or normalized label hit
        appIndexByPkg[query.trim()]?.let { return it }
        appIndexByName[cleaned]?.let { return it }

        // 2. Smart nickname / abbreviation / semantic intent expansion
        val candidates = expandAppAliases(cleaned)
        for (cand in candidates) {
            appIndexByPkg[cand]?.let { return it }
            appIndexByName[cand]?.let { return it }
            appIndexByName.entries.firstOrNull { (k, _) -> k == cand || k.startsWith(cand) || k.contains(cand) }?.value?.let { return it }
            appIndexByPkg.values.firstOrNull { it.packageName.lowercase().contains(cand) }?.let { return it }
        }

        // 3. Fuzzy Levenshtein + token similarity scoring across all installed apps
        var bestApp: InstalledAppInfo? = null
        var bestScore = 0.0
        val queryTokens = cleaned.split(" ").filter { it.isNotEmpty() }

        for (app in appIndexByPkg.values) {
            val name = app.normalizedLabel
            if (name.isEmpty()) continue
            var score = 0.0

            if (name.startsWith(cleaned)) score += 90.0
            else if (name.contains(cleaned)) score += 75.0
            else if (cleaned.contains(name) && name.length >= 3) score += 65.0

            // Token overlap
            val nameTokens = name.split(" ").filter { it.isNotEmpty() }
            val overlap = queryTokens.count { qt -> nameTokens.any { nt -> nt.startsWith(qt) || nt == qt } }
            if (overlap > 0) score += (overlap.toDouble() / queryTokens.size) * 60.0

            // Levenshtein fuzzy similarity (handles speech-to-text typos like "spotifi", "instgram", "whatsup")
            val dist = levenshtein(cleaned, name)
            val maxLen = maxOf(cleaned.length, name.length).coerceAtLeast(1)
            val sim = 1.0 - (dist.toDouble() / maxLen)
            if (sim >= 0.58) score += sim * 80.0

            // Also check single-word fuzzy distance against each word of the app label
            for (nt in nameTokens) {
                val wDist = levenshtein(cleaned, nt)
                val wMax = maxOf(cleaned.length, nt.length).coerceAtLeast(1)
                val wSim = 1.0 - (wDist.toDouble() / wMax)
                if (wSim >= 0.68) score = maxOf(score, wSim * 82.0)
            }

            if (score > bestScore) {
                bestScore = score
                bestApp = app
            }
        }
        return if (bestScore >= 48.0) bestApp else null
    }

    private fun expandAppAliases(q: String): List<String> {
        val aliasMap = mapOf(
            "insta" to listOf("instagram", "com.instagram.android"),
            "ig" to listOf("instagram", "com.instagram.android"),
            "instgram" to listOf("instagram", "com.instagram.android"),
            "wp" to listOf("whatsapp", "com.whatsapp"),
            "wa" to listOf("whatsapp", "com.whatsapp"),
            "whats app" to listOf("whatsapp", "com.whatsapp"),
            "whatsup" to listOf("whatsapp", "com.whatsapp"),
            "chat" to listOf("whatsapp", "telegram", "messages"),
            "yt" to listOf("youtube", "com.google.android.youtube"),
            "you tube" to listOf("youtube", "com.google.android.youtube"),
            "video" to listOf("youtube", "netflix", "prime video"),
            "yt music" to listOf("youtube music", "com.google.android.apps.youtube.music"),
            "music" to listOf("spotify", "youtube music", "apple music", "music"),
            "songs" to listOf("spotify", "youtube music", "music"),
            "spot" to listOf("spotify", "com.spotify.music"),
            "spotifi" to listOf("spotify", "com.spotify.music"),
            "snap" to listOf("snapchat", "com.snapchat.android"),
            "tele" to listOf("telegram", "org.telegram.messenger"),
            "tg" to listOf("telegram", "org.telegram.messenger"),
            "fb" to listOf("facebook", "com.facebook.katana"),
            "twitter" to listOf("x", "twitter", "com.twitter.android"),
            "gpay" to listOf("google pay", "gpay", "com.google.android.apps.nbu.paisa.user"),
            "google pay" to listOf("gpay", "google pay", "com.google.android.apps.nbu.paisa.user"),
            "upi" to listOf("google pay", "phonepe", "paytm"),
            "pay" to listOf("google pay", "phonepe", "paytm"),
            "phone pay" to listOf("phonepe", "com.phonepe.app"),
            "phonpay" to listOf("phonepe", "com.phonepe.app"),
            "mail" to listOf("gmail", "outlook", "email"),
            "email" to listOf("gmail", "outlook", "mail"),
            "gmail" to listOf("gmail", "com.google.android.gm"),
            "browser" to listOf("chrome", "brave", "firefox", "edge"),
            "internet" to listOf("chrome", "brave", "browser"),
            "google" to listOf("google", "chrome"),
            "maps" to listOf("maps", "google maps", "com.google.android.apps.maps"),
            "navigation" to listOf("maps", "google maps"),
            "cab" to listOf("uber", "ola", "rapido"),
            "taxi" to listOf("uber", "ola", "rapido"),
            "ride" to listOf("uber", "ola", "rapido"),
            "food" to listOf("zomato", "swiggy"),
            "grocery" to listOf("blinkit", "zepto", "instamart"),
            "groceries" to listOf("blinkit", "zepto"),
            "shopping" to listOf("amazon", "flipkart", "myntra"),
            "cam" to listOf("camera"),
            "photo" to listOf("photos", "gallery", "camera"),
            "photos" to listOf("photos", "gallery"),
            "gallery" to listOf("gallery", "photos"),
            "calc" to listOf("calculator"),
            "clock" to listOf("clock", "alarm"),
            "cal" to listOf("calendar"),
            "notes" to listOf("keep", "notes", "notion", "obsidian"),
            "files" to listOf("files", "my files", "file manager"),
            "store" to listOf("play store", "com.android.vending"),
            "playstore" to listOf("play store", "com.android.vending"),
            "gpt" to listOf("chatgpt", "com.openai.chatgpt"),
            "ai" to listOf("chatgpt", "gemini", "perplexity"),
            "movies" to listOf("netflix", "prime video", "hotstar"),
            "linked in" to listOf("linkedin", "com.linkedin.android"),
            "vs" to listOf("code", "github")
        )
        return aliasMap[q] ?: aliasMap.entries.firstOrNull { (k, _) -> q == k || q.startsWith("$k ") }?.value ?: emptyList()
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            val tmp = prev; prev = curr; curr = tmp
        }
        return prev[b.length]
    }

    fun listInstalledApps(): List<InstalledAppInfo> = appIndexByPkg.values.sortedBy { it.label }

    fun summarizeContext(): String {
        val s = _snapshot.value
        return buildString {
            append("Battery: ${s.battery.levelPercent}% (${if (s.battery.isCharging) "Charging" else "Discharging"}), ")
            append("Network: ${s.network.transportType}, ")
            append("Bluetooth: ${if (s.bluetooth.isEnabled) "On" else "Off"}, ")
            append("Ringer: ${s.audio.ringerMode}, ")
            append("Foreground: ${s.screen.foregroundPackage.ifEmpty { "Unknown" }}, ")
            append("Notifications: ${s.activeNotifications.size}, ")
            append("Installed Apps: ${s.installedAppsCount}")
        }
    }

    private fun registerBatteryReceiver(ctx: Context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                if (intent != null) {
                    _snapshot.update {
                        it.copy(battery = parseBatteryIntent(intent), updatedAtMs = System.currentTimeMillis())
                    }
                }
            }
        }
        batteryReceiver = receiver
        runCatching { ctx.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }
    }

    private fun registerNetworkCallback(ctx: Context) {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                _snapshot.update { it.copy(network = readNetwork(ctx), updatedAtMs = System.currentTimeMillis()) }
            }

            override fun onLost(network: Network) {
                _snapshot.update { it.copy(network = readNetwork(ctx), updatedAtMs = System.currentTimeMillis()) }
            }
        }
        networkCallback = cb
        runCatching { cm.registerDefaultNetworkCallback(cb) }
    }

    private fun readBattery(ctx: Context): BatteryInfo {
        val intent = runCatching {
            ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull() ?: return BatteryInfo()
        return parseBatteryIntent(intent)
    }

    private fun parseBatteryIntent(intent: Intent): BatteryInfo {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val pct = if (level >= 0) (level * 100) / scale else -1
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val source = when (plugged) {
            BatteryManager.BATTERY_PLUGGED_AC -> "AC"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
            else -> "Battery"
        }
        val tempC = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
        val voltage = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
        val health = when (intent.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheat"
            BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
            else -> "Unknown"
        }
        return BatteryInfo(pct, charging, source, tempC, voltage, health)
    }

    private fun readNetwork(ctx: Context): NetworkInfo {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return NetworkInfo()
        val active = cm.activeNetwork ?: return NetworkInfo(isConnected = false, transportType = "Offline")
        val caps = cm.getNetworkCapabilities(active) ?: return NetworkInfo(isConnected = false, transportType = "Offline")
        val transport = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "Other"
        }
        return NetworkInfo(
            isConnected = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
            transportType = transport,
            isMetered = cm.isActiveNetworkMetered,
            downstreamKbps = caps.linkDownstreamBandwidthKbps
        )
    }

    private fun readBluetooth(ctx: Context): BluetoothInfo {
        val bm = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return BluetoothInfo()
        val adapter = bm.adapter ?: return BluetoothInfo(isSupported = false)
        val bonded = runCatching {
            adapter.bondedDevices?.mapNotNull { runCatching { it.name }.getOrNull() }.orEmpty()
        }.getOrDefault(emptyList())
        return BluetoothInfo(
            isSupported = true,
            isEnabled = runCatching { adapter.isEnabled }.getOrDefault(false),
            bondedDevices = bonded
        )
    }

    private fun readAudio(ctx: Context): AudioState {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return AudioState()
        val mode = when (am.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "Silent"
            AudioManager.RINGER_MODE_VIBRATE -> "Vibrate"
            else -> "Normal"
        }
        return AudioState(
            mediaVolume = am.getStreamVolume(AudioManager.STREAM_MUSIC),
            mediaMaxVolume = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1),
            ringVolume = am.getStreamVolume(AudioManager.STREAM_RING),
            ringMaxVolume = am.getStreamMaxVolume(AudioManager.STREAM_RING).coerceAtLeast(1),
            alarmVolume = am.getStreamVolume(AudioManager.STREAM_ALARM),
            alarmMaxVolume = am.getStreamMaxVolume(AudioManager.STREAM_ALARM).coerceAtLeast(1),
            ringerMode = mode,
            isMusicActive = am.isMusicActive
        )
    }

    private fun readStorage(ctx: Context): StorageInfo {
        val stat = runCatching { StatFs(Environment.getDataDirectory().path) }.getOrNull()
        val total = stat?.totalBytes ?: 0L
        val free = stat?.availableBytes ?: 0L
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        return StorageInfo(
            totalBytes = total,
            freeBytes = free,
            usedBytes = (total - free).coerceAtLeast(0L),
            ramTotalMb = memInfo.totalMem / (1024 * 1024),
            ramAvailableMb = memInfo.availMem / (1024 * 1024),
            isLowMemory = memInfo.lowMemory
        )
    }

    private fun readClipboardSafe(ctx: Context): String {
        return runCatching {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString()?.take(160).orEmpty()
        }.getOrDefault("")
    }
}
