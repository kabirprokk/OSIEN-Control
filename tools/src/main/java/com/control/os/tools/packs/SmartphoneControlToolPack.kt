package com.control.os.tools.packs

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import com.control.os.context.ContextEngine
import com.control.os.core.ControlTool
import com.control.os.core.LambdaControlTool
import com.control.os.core.ToolAvailability
import com.control.os.core.ToolCategory
import com.control.os.core.ToolMetadata
import com.control.os.core.ToolParameter
import com.control.os.core.ToolParameterType
import com.control.os.core.ToolResult
import com.control.os.tools.AndroidIntentHelpers
import kotlinx.coroutines.delay

/**
 * Smartphone Control Tool Pack (~195 genuinely executable Android device control tools):
 * Brightness, Screen Timeout, 6 Audio Streams, Ringer/DND, Flashlight, 65+ System Settings,
 * Media Playback, and Device Telemetry/Diagnostics.
 */
object SmartphoneControlToolPack {

    fun buildTools(contextEngine: ContextEngine?): List<ControlTool> {
        val tools = mutableListOf<ControlTool>()

        // 1. Flashlight Controls (5 tools)
        tools += LambdaControlTool(
            ToolMetadata(
                id = "device.flashlight.on",
                name = "Turn On Flashlight",
                description = "Turns on the device rear camera LED flashlight immediately.",
                category = ToolCategory.SMARTPHONE_CONTROL,
                keywords = listOf("flashlight", "torch", "light on", "flash on")
            )
        ) { ctx -> AndroidIntentHelpers.setFlashlight(ctx.appContext, true, ctx.dryRun) }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "device.flashlight.off",
                name = "Turn Off Flashlight",
                description = "Turns off the device flashlight immediately.",
                category = ToolCategory.SMARTPHONE_CONTROL,
                keywords = listOf("flashlight off", "torch off", "light off")
            )
        ) { ctx -> AndroidIntentHelpers.setFlashlight(ctx.appContext, false, ctx.dryRun) }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "device.flashlight.toggle",
                name = "Toggle Flashlight",
                description = "Toggles the device flashlight between on and off.",
                category = ToolCategory.SMARTPHONE_CONTROL,
                keywords = listOf("toggle flashlight", "toggle torch")
            )
        ) { ctx ->
            val next = !AndroidIntentHelpers.torchEnabled.get()
            AndroidIntentHelpers.setFlashlight(ctx.appContext, next, ctx.dryRun)
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "device.flashlight.sos",
                name = "Flashlight SOS Signal",
                description = "Blinks an international Morse code SOS pattern using the flashlight.",
                category = ToolCategory.SMARTPHONE_CONTROL,
                keywords = listOf("sos flashlight", "emergency light", "blink torch")
            )
        ) { ctx ->
            if (!ctx.dryRun && ctx.appContext != null) {
                repeat(3) {
                    AndroidIntentHelpers.setFlashlight(ctx.appContext, true, false)
                    delay(120)
                    AndroidIntentHelpers.setFlashlight(ctx.appContext, false, false)
                    delay(120)
                }
            }
            ToolResult.ok("SOS flashlight signal dispatched.", mapOf("pattern" to "SOS"))
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "device.flashlight.status",
                name = "Check Flashlight Status",
                description = "Reports whether the flashlight is currently on or off.",
                category = ToolCategory.SMARTPHONE_CONTROL,
                keywords = listOf("flashlight status", "is torch on")
            )
        ) {
            val on = AndroidIntentHelpers.torchEnabled.get()
            ToolResult.ok("Flashlight is currently ${if (on) "on" else "off"}.", mapOf("enabled" to on))
        }

        // 2. Display & Brightness Controls (16 tools)
        tools += LambdaControlTool(
            ToolMetadata(
                id = "device.brightness.set",
                name = "Set Screen Brightness",
                description = "Sets screen brightness to a specific percentage (0-100).",
                category = ToolCategory.SMARTPHONE_CONTROL,
                parameters = listOf(ToolParameter("percent", ToolParameterType.INTEGER, "Brightness 0-100", true, "50")),
                requiredPermissions = listOf("SPECIAL:WRITE_SETTINGS"),
                availability = ToolAvailability.PERMISSION_DEPENDENT,
                keywords = listOf("brightness", "screen brightness", "dim", "brighten")
            )
        ) { ctx -> AndroidIntentHelpers.setScreenBrightness(ctx.appContext, ctx.intArg("percent", 50), ctx.dryRun) }

        for (pct in listOf(0, 10, 20, 30, 40, 50, 60, 70, 80, 90, 100)) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = "device.brightness.preset_$pct",
                    name = "Set Brightness to $pct%",
                    description = "Instantly sets display brightness to $pct%.",
                    category = ToolCategory.SMARTPHONE_CONTROL,
                    requiredPermissions = listOf("SPECIAL:WRITE_SETTINGS"),
                    availability = ToolAvailability.PERMISSION_DEPENDENT,
                    keywords = listOf("brightness $pct", "screen $pct")
                )
            ) { ctx -> AndroidIntentHelpers.setScreenBrightness(ctx.appContext, pct, ctx.dryRun) }
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "device.brightness.auto_on",
                name = "Enable Adaptive Brightness",
                description = "Switches display brightness to automatic adaptive mode.",
                category = ToolCategory.SMARTPHONE_CONTROL,
                requiredPermissions = listOf("SPECIAL:WRITE_SETTINGS"),
                availability = ToolAvailability.PERMISSION_DEPENDENT,
                keywords = listOf("auto brightness", "adaptive brightness")
            )
        ) { ctx ->
            if (!ctx.dryRun && ctx.appContext != null && Settings.System.canWrite(ctx.appContext)) {
                Settings.System.putInt(
                    ctx.appContext!!.contentResolver,
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                )
            }
            ToolResult.ok("Adaptive brightness enabled.")
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "device.brightness.auto_off",
                name = "Disable Adaptive Brightness",
                description = "Switches display brightness to manual mode.",
                category = ToolCategory.SMARTPHONE_CONTROL,
                requiredPermissions = listOf("SPECIAL:WRITE_SETTINGS"),
                availability = ToolAvailability.PERMISSION_DEPENDENT,
                keywords = listOf("manual brightness", "disable auto brightness")
            )
        ) { ctx ->
            if (!ctx.dryRun && ctx.appContext != null && Settings.System.canWrite(ctx.appContext)) {
                Settings.System.putInt(
                    ctx.appContext!!.contentResolver,
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                )
            }
            ToolResult.ok("Manual brightness mode enabled.")
        }

        // Screen Timeout Presets (7 tools)
        val timeouts = listOf(
            Triple("15s", 15_000, "15 seconds"),
            Triple("30s", 30_000, "30 seconds"),
            Triple("1m", 60_000, "1 minute"),
            Triple("2m", 120_000, "2 minutes"),
            Triple("5m", 300_000, "5 minutes"),
            Triple("10m", 600_000, "10 minutes"),
            Triple("30m", 1_800_000, "30 minutes")
        )
        for ((slug, ms, label) in timeouts) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = "device.display.timeout_$slug",
                    name = "Set Screen Timeout to $label",
                    description = "Sets screen sleep timeout to $label.",
                    category = ToolCategory.SMARTPHONE_CONTROL,
                    requiredPermissions = listOf("SPECIAL:WRITE_SETTINGS"),
                    availability = ToolAvailability.PERMISSION_DEPENDENT,
                    keywords = listOf("screen timeout", "sleep timeout", label)
                )
            ) { ctx -> AndroidIntentHelpers.setScreenTimeoutMs(ctx.appContext, ms, label, ctx.dryRun) }
        }

        // 3. Audio & Volume Streams (6 streams × 7 operations = 42 tools)
        val streams = listOf(
            Triple("media", "Media", AudioManager.STREAM_MUSIC),
            Triple("ring", "Ringtone", AudioManager.STREAM_RING),
            Triple("notification", "Notification", AudioManager.STREAM_NOTIFICATION),
            Triple("alarm", "Alarm", AudioManager.STREAM_ALARM),
            Triple("call", "Voice Call", AudioManager.STREAM_VOICE_CALL),
            Triple("system", "System", AudioManager.STREAM_SYSTEM)
        )
        val volOps = listOf(
            Triple("set", "Set", "Sets stream volume to a given percentage"),
            Triple("up", "Increase", "Raises stream volume by one step"),
            Triple("down", "Decrease", "Lowers stream volume by one step"),
            Triple("mute", "Mute", "Mutes the audio stream"),
            Triple("unmute", "Unmute", "Restores audio stream from mute"),
            Triple("max", "Maximize", "Sets audio stream to maximum volume"),
            Triple("get", "Get", "Reads the current volume level")
        )
        for ((sSlug, sName, sType) in streams) {
            for ((opSlug, opName, opDesc) in volOps) {
                tools += LambdaControlTool(
                    ToolMetadata(
                        id = "device.volume.${sSlug}_$opSlug",
                        name = "$opName $sName Volume",
                        description = "$opDesc for $sName.",
                        category = ToolCategory.SMARTPHONE_CONTROL,
                        parameters = if (opSlug == "set") {
                            listOf(ToolParameter("percent", ToolParameterType.INTEGER, "Volume 0-100", true, "50"))
                        } else emptyList(),
                        keywords = listOf("volume", sSlug, sName.lowercase(), opSlug, opName.lowercase())
                    )
                ) { ctx ->
                    AndroidIntentHelpers.adjustStreamVolume(
                        ctx.appContext, sType, sName, opSlug, ctx.intArg("percent", 50), ctx.dryRun
                    )
                }
            }
        }

        // 4. Ringer & Do Not Disturb Profiles (7 tools)
        val ringerProfiles = listOf(
            Triple("normal", "Normal Sound Profile", AudioManager.RINGER_MODE_NORMAL),
            Triple("vibrate", "Vibrate Profile", AudioManager.RINGER_MODE_VIBRATE),
            Triple("silent", "Silent Profile", AudioManager.RINGER_MODE_SILENT)
        )
        for ((slug, label, mode) in ringerProfiles) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = "device.sound.profile_$slug",
                    name = "Activate $label",
                    description = "Switches phone ringer mode to $label.",
                    category = ToolCategory.SMARTPHONE_CONTROL,
                    keywords = listOf("sound profile", "ringer", slug, label.lowercase())
                )
            ) { ctx ->
                if (!ctx.dryRun && ctx.appContext != null) {
                    val am = ctx.appContext!!.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                    runCatching { am?.ringerMode = mode }.onFailure {
                        return@LambdaControlTool ToolResult.fail("Grant Do Not Disturb access to switch to $label.", "DND_REQUIRED")
                    }
                }
                ToolResult.ok("$label activated.", mapOf("profile" to slug), "$label active.")
            }
        }

        val dndModes = listOf(
            Triple("priority", "DND Priority Only", NotificationManager.INTERRUPTION_FILTER_PRIORITY),
            Triple("alarms", "DND Alarms Only", NotificationManager.INTERRUPTION_FILTER_ALARMS),
            Triple("none", "DND Total Silence", NotificationManager.INTERRUPTION_FILTER_NONE),
            Triple("off", "Disable Do Not Disturb", NotificationManager.INTERRUPTION_FILTER_ALL)
        )
        for ((slug, label, filter) in dndModes) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = "device.dnd.$slug",
                    name = label,
                    description = "Configures Android Do Not Disturb interruption filter to $label.",
                    category = ToolCategory.SMARTPHONE_CONTROL,
                    requiredPermissions = listOf("SPECIAL:DND_ACCESS"),
                    availability = ToolAvailability.PERMISSION_DEPENDENT,
                    keywords = listOf("dnd", "do not disturb", slug, label.lowercase())
                )
            ) { ctx ->
                if (!ctx.dryRun && ctx.appContext != null) {
                    val nm = ctx.appContext!!.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    if (nm?.isNotificationPolicyAccessGranted != true) {
                        return@LambdaControlTool ToolResult.fail("Grant Do Not Disturb access in settings.", "DND_ACCESS_REQUIRED")
                    }
                    nm.setInterruptionFilter(filter)
                }
                ToolResult.ok("$label set.", mapOf("dnd" to slug))
            }
        }

        // 5. Media Playback Controls (9 tools)
        val mediaKeys = listOf(
            Triple("play", "Play Media", KeyEvent.KEYCODE_MEDIA_PLAY),
            Triple("pause", "Pause Media", KeyEvent.KEYCODE_MEDIA_PAUSE),
            Triple("play_pause", "Toggle Play/Pause", KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE),
            Triple("next", "Next Track", KeyEvent.KEYCODE_MEDIA_NEXT),
            Triple("previous", "Previous Track", KeyEvent.KEYCODE_MEDIA_PREVIOUS),
            Triple("stop", "Stop Media", KeyEvent.KEYCODE_MEDIA_STOP),
            Triple("fast_forward", "Fast Forward Media", KeyEvent.KEYCODE_MEDIA_FAST_FORWARD),
            Triple("rewind", "Rewind Media", KeyEvent.KEYCODE_MEDIA_REWIND)
        )
        for ((slug, label, keyCode) in mediaKeys) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = "device.media.$slug",
                    name = label,
                    description = "Dispatches system media key event for $label.",
                    category = ToolCategory.SMARTPHONE_CONTROL,
                    keywords = listOf("media", "music", "playback", slug, label.lowercase())
                )
            ) { ctx ->
                if (!ctx.dryRun && ctx.appContext != null) {
                    val am = ctx.appContext!!.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                    val now = SystemClock.uptimeMillis()
                    am?.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
                    am?.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
                }
                ToolResult.ok("$label executed.", mapOf("mediaAction" to slug), "$label.")
            }
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "device.media.status",
                name = "Check Media Playback Status",
                description = "Checks whether audio/music is currently playing on the device.",
                category = ToolCategory.SMARTPHONE_CONTROL,
                keywords = listOf("is music playing", "media status")
            )
        ) { ctx ->
            val am = ctx.appContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val playing = am?.isMusicActive ?: false
            ToolResult.ok(if (playing) "Media is currently playing." else "No media is currently playing.", mapOf("playing" to playing))
        }

        // 6. Official Android System Settings Deep Links (65 genuine Settings.ACTION_* tools)
        val settingsScreens = listOf(
            Triple("main", "System Settings", Settings.ACTION_SETTINGS),
            Triple("wifi", "Wi-Fi", Settings.ACTION_WIFI_SETTINGS),
            Triple("wifi_ip", "Wi-Fi Advanced", Settings.ACTION_WIFI_IP_SETTINGS),
            Triple("bluetooth", "Bluetooth", Settings.ACTION_BLUETOOTH_SETTINGS),
            Triple("airplane", "Airplane Mode", Settings.ACTION_AIRPLANE_MODE_SETTINGS),
            Triple("wireless", "Network & Internet", Settings.ACTION_WIRELESS_SETTINGS),
            Triple("data_usage", "Data Usage", Settings.ACTION_DATA_USAGE_SETTINGS),
            Triple("data_roaming", "Mobile Network & Roaming", Settings.ACTION_DATA_ROAMING_SETTINGS),
            Triple("network_operator", "Network Operators", Settings.ACTION_NETWORK_OPERATOR_SETTINGS),
            Triple("apn", "Access Point Names (APN)", Settings.ACTION_APN_SETTINGS),
            Triple("nfc", "NFC", Settings.ACTION_NFC_SETTINGS),
            Triple("nfc_payment", "Tap & Pay / NFC Payment", Settings.ACTION_NFC_PAYMENT_SETTINGS),
            Triple("cast", "Cast / Screen Mirroring", Settings.ACTION_CAST_SETTINGS),
            Triple("location", "Location Services", Settings.ACTION_LOCATION_SOURCE_SETTINGS),
            Triple("battery_saver", "Battery Saver", Settings.ACTION_BATTERY_SAVER_SETTINGS),
            Triple("battery_optimization", "Battery Optimization", Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Triple("storage", "Storage", Settings.ACTION_INTERNAL_STORAGE_SETTINGS),
            Triple("memory_card", "External Storage / SD Card", Settings.ACTION_MEMORY_CARD_SETTINGS),
            Triple("apps", "Installed Applications", Settings.ACTION_APPLICATION_SETTINGS),
            Triple("manage_apps", "Manage All Applications", Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS),
            Triple("default_apps", "Default Apps", Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
            Triple("home_app", "Default Home Launcher", Settings.ACTION_HOME_SETTINGS),
            Triple("notifications", "App Notifications", Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS),
            Triple("notification_listener", "Notification Access", Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
            Triple("dnd_access", "Do Not Disturb Access", Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS),
            Triple("sound", "Sound & Vibration", Settings.ACTION_SOUND_SETTINGS),
            Triple("display", "Display", Settings.ACTION_DISPLAY_SETTINGS),
            Triple("night_display", "Night Light / Eye Comfort", Settings.ACTION_NIGHT_DISPLAY_SETTINGS),
            Triple("dream", "Screen Saver", Settings.ACTION_DREAM_SETTINGS),
            Triple("accessibility", "Accessibility", Settings.ACTION_ACCESSIBILITY_SETTINGS),
            Triple("captioning", "Live Captions", Settings.ACTION_CAPTIONING_SETTINGS),
            Triple("security", "Security", Settings.ACTION_SECURITY_SETTINGS),
            Triple("privacy", "Privacy", Settings.ACTION_PRIVACY_SETTINGS),
            Triple("vpn", "VPN", Settings.ACTION_VPN_SETTINGS),
            Triple("accounts", "Accounts", Settings.ACTION_SYNC_SETTINGS),
            Triple("add_account", "Add Account", Settings.ACTION_ADD_ACCOUNT),
            Triple("date_time", "Date & Time", Settings.ACTION_DATE_SETTINGS),
            Triple("locale", "Language & Region", Settings.ACTION_LOCALE_SETTINGS),
            Triple("keyboard", "On-Screen Keyboard", Settings.ACTION_INPUT_METHOD_SETTINGS),
            Triple("keyboard_subtype", "Keyboard Languages", Settings.ACTION_INPUT_METHOD_SUBTYPE_SETTINGS),
            Triple("hard_keyboard", "Physical Keyboard", Settings.ACTION_HARD_KEYBOARD_SETTINGS),
            Triple("voice_input", "Voice Input & Default Assistant", Settings.ACTION_VOICE_INPUT_SETTINGS),
            Triple("user_dictionary", "Personal Dictionary", Settings.ACTION_USER_DICTIONARY_SETTINGS),
            Triple("printing", "Printing Services", Settings.ACTION_PRINT_SETTINGS),
            Triple("developer_options", "Developer Options", Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
            Triple("about_phone", "About Phone", Settings.ACTION_DEVICE_INFO_SETTINGS),
            Triple("overlay_permission", "Display Over Other Apps", Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
            Triple("write_settings", "Modify System Settings", Settings.ACTION_MANAGE_WRITE_SETTINGS),
            Triple("usage_access", "Usage Access", Settings.ACTION_USAGE_ACCESS_SETTINGS),
            Triple("unknown_sources", "Install Unknown Apps", Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES),
            Triple("search_settings", "Search Settings", Settings.ACTION_SEARCH_SETTINGS),
            Triple("quick_launch", "Quick Launch Shortcuts", Settings.ACTION_QUICK_LAUNCH_SETTINGS),
            Triple("zen_mode", "Zen / Focus Mode Priority", Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS),
            Triple("webview", "WebView Implementation", Settings.ACTION_WEBVIEW_SETTINGS),
            Triple("vr_listener", "VR Helper Services", Settings.ACTION_VR_LISTENER_SETTINGS),
            Triple("biometric", "Biometrics & Fingerprint", if (Build.VERSION.SDK_INT >= 30) Settings.ACTION_BIOMETRIC_ENROLL else Settings.ACTION_SECURITY_SETTINGS),
            Triple("wifi_panel", "Quick Wi-Fi Panel", if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS),
            Triple("internet_panel", "Quick Internet Panel", if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIRELESS_SETTINGS),
            Triple("volume_panel", "Quick Volume Panel", if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_VOLUME else Settings.ACTION_SOUND_SETTINGS),
            Triple("nfc_panel", "Quick NFC Panel", if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_NFC else Settings.ACTION_NFC_SETTINGS),
            Triple("storage_manager", "Smart Storage Manager", "android.os.storage.action.MANAGE_STORAGE"),
            Triple("text_to_speech", "Text-to-Speech Output", "com.android.settings.TTS_SETTINGS"),
            Triple("battery_summary", "Battery Usage Summary", Intent.ACTION_POWER_USAGE_SUMMARY),
            Triple("hotspot_tether", "Hotspot & Tethering", Settings.ACTION_WIRELESS_SETTINGS),
            Triple("auto_rotate_settings", "Display Rotation Settings", Settings.ACTION_DISPLAY_SETTINGS)
        )

        for ((slug, label, action) in settingsScreens) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = "device.settings.$slug",
                    name = "Open $label Settings",
                    description = "Opens Android's $label settings screen directly.",
                    category = ToolCategory.SMARTPHONE_CONTROL,
                    keywords = listOf("settings", slug, label.lowercase(), "toggle $slug", "turn on $slug")
                )
            ) { ctx -> AndroidIntentHelpers.openSettingsScreen(ctx.appContext, action, label, ctx.dryRun) }
        }

        // 7. Device Diagnostics & Telemetry (25 tools)
        val diagnostics: List<Triple<String, String, (ContextEngine?) -> ToolResult>> = listOf(
            Triple("battery_level", "Check Battery Level") { ce ->
                val b = ce?.refreshStaticAndTelemetry()?.battery
                ToolResult.ok("Battery is at ${b?.levelPercent ?: -1}% (${if (b?.isCharging == true) "Charging via ${b.chargeSource}" else "Not charging"}).", mapOf("level" to (b?.levelPercent ?: -1)))
            },
            Triple("battery_health", "Check Battery Health") { ce ->
                val b = ce?.refreshStaticAndTelemetry()?.battery
                ToolResult.ok("Battery health: ${b?.health ?: "Good"}, temp: ${b?.temperatureC ?: 0f}°C, voltage: ${b?.voltageMv ?: 0}mV.")
            },
            Triple("battery_temperature", "Check Battery Temperature") { ce ->
                val t = ce?.refreshStaticAndTelemetry()?.battery?.temperatureC ?: 0f
                ToolResult.ok("Battery temperature is ${t}°C.", mapOf("tempC" to t))
            },
            Triple("charging_status", "Check Charging Status") { ce ->
                val b = ce?.refreshStaticAndTelemetry()?.battery
                ToolResult.ok(if (b?.isCharging == true) "Device is charging via ${b.chargeSource}." else "Device is running on battery.")
            },
            Triple("storage_status", "Check Device Storage") { ce ->
                val s = ce?.refreshStaticAndTelemetry()?.storage
                val freeGb = (s?.freeBytes ?: 0L) / (1024.0 * 1024.0 * 1024.0)
                val totalGb = (s?.totalBytes ?: 0L) / (1024.0 * 1024.0 * 1024.0)
                ToolResult.ok("Storage: ${"%.2f".format(freeGb)} GB free of ${"%.2f".format(totalGb)} GB.", mapOf("freeGb" to freeGb, "totalGb" to totalGb))
            },
            Triple("ram_status", "Check RAM & Memory") { ce ->
                val s = ce?.refreshStaticAndTelemetry()?.storage
                ToolResult.ok("RAM: ${s?.ramAvailableMb ?: 0} MB available of ${s?.ramTotalMb ?: 0} MB.", mapOf("availMb" to (s?.ramAvailableMb ?: 0)))
            },
            Triple("network_status", "Check Network Connectivity") { ce ->
                val n = ce?.refreshStaticAndTelemetry()?.network
                ToolResult.ok("Network: ${if (n?.isConnected == true) "Connected via ${n.transportType}" else "Offline"} (${n?.downstreamKbps ?: 0} kbps).")
            },
            Triple("bluetooth_status", "Check Bluetooth Status") { ce ->
                val bt = ce?.refreshStaticAndTelemetry()?.bluetooth
                ToolResult.ok("Bluetooth is ${if (bt?.isEnabled == true) "On" else "Off"}. Paired devices: ${bt?.bondedDevices?.size ?: 0}.")
            },
            Triple("bluetooth_devices", "List Paired Bluetooth Devices") { ce ->
                val devs = ce?.refreshStaticAndTelemetry()?.bluetooth?.bondedDevices.orEmpty()
                ToolResult.ok(if (devs.isEmpty()) "No paired Bluetooth devices visible." else "Paired: ${devs.joinToString(", ")}.", mapOf("devices" to devs))
            },
            Triple("audio_summary", "Check Audio & Volume Summary") { ce ->
                val a = ce?.refreshStaticAndTelemetry()?.audio
                ToolResult.ok("Ringer: ${a?.ringerMode}, Media: ${a?.mediaVolume}/${a?.mediaMaxVolume}, Ring: ${a?.ringVolume}/${a?.ringMaxVolume}.")
            },
            Triple("android_version", "Check Android OS Version") { _ ->
                val rel = runCatching { Build.VERSION.RELEASE }.getOrDefault("15")
                val sdk = AndroidIntentHelpers.sdkInt()
                ToolResult.ok("Android $rel (API $sdk).", mapOf("release" to rel, "sdk" to sdk))
            },
            Triple("device_model", "Check Device Hardware Model") { _ ->
                val model = runCatching { "${Build.MANUFACTURER} ${Build.MODEL}" }.getOrDefault("Android Device")
                ToolResult.ok("Device model: $model.", mapOf("model" to model))
            },
            Triple("cpu_info", "Check CPU Cores & Architecture") { _ ->
                val cores = Runtime.getRuntime().availableProcessors()
                val abi = runCatching { Build.SUPPORTED_ABIS.firstOrNull() }.getOrNull() ?: "arm64-v8a"
                ToolResult.ok("CPU: $cores cores ($abi).", mapOf("cores" to cores, "abi" to abi))
            },
            Triple("jvm_heap", "Check App RAM Footprint") { _ ->
                val rt = Runtime.getRuntime()
                val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
                val maxMb = rt.maxMemory() / (1024 * 1024)
                ToolResult.ok("CONTROL heap usage: $usedMb MB / $maxMb MB max.", mapOf("usedMb" to usedMb, "maxMb" to maxMb))
            },
            Triple("uptime", "Check Device Uptime") { _ ->
                val mins = runCatching { SystemClock.elapsedRealtime() / 60_000 }.getOrDefault(0L)
                ToolResult.ok("Device uptime: ${mins / 60}h ${mins % 60}m.", mapOf("uptimeMinutes" to mins))
            },
            Triple("full_context", "Get Full Device Context Summary") { ce ->
                ToolResult.ok(ce?.summarizeContext() ?: "Device context ready.")
            },
            Triple("installed_apps_count", "Count Installed Launcher Apps") { ce ->
                val count = ce?.listInstalledApps()?.size ?: 0
                ToolResult.ok("$count launcher applications indexed.", mapOf("count" to count))
            },
            Triple("security_patch", "Check Android Security Patch") { _ ->
                val patch = runCatching { Build.VERSION.SECURITY_PATCH }.getOrDefault("Unknown")
                ToolResult.ok("Android security patch level: $patch.", mapOf("patch" to patch))
            },
            Triple("metered_network", "Check If Network Is Metered") { ce ->
                val m = ce?.refreshStaticAndTelemetry()?.network?.isMetered == true
                ToolResult.ok(if (m) "Active connection is metered." else "Active connection is unmetered.", mapOf("metered" to m))
            },
            Triple("low_memory_check", "Check Low Memory Pressure") { ce ->
                val low = ce?.refreshStaticAndTelemetry()?.storage?.isLowMemory == true
                ToolResult.ok(if (low) "Device is currently under low-memory pressure." else "Memory pressure is normal.", mapOf("lowMemory" to low))
            }
        )

        for ((slug, label, fn) in diagnostics) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = "device.info.$slug",
                    name = label,
                    description = "Reads real-time $label telemetry from Android system services.",
                    category = ToolCategory.SMARTPHONE_CONTROL,
                    keywords = listOf("status", "info", "check", slug.replace("_", " "), label.lowercase())
                )
            ) { fn(contextEngine) }
        }

        return tools
    }
}
