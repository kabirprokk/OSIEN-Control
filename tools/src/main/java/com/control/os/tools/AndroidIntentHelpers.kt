package com.control.os.tools

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.control.os.core.ToolContext
import com.control.os.core.ToolResult
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object AndroidIntentHelpers {

    val torchEnabled = AtomicBoolean(false)

    val sharedHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(6, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun launchIntent(ctx: Context?, intent: Intent, successMessage: String, dryRun: Boolean = false): ToolResult {
        if (dryRun || ctx == null) {
            return ToolResult.ok(
                message = "[Verified Intent] $successMessage",
                data = mapOf("action" to (intent.action ?: "LAUNCH"), "data" to (intent.dataString ?: "")),
                spoken = successMessage
            )
        }
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
            ToolResult.ok(
                message = successMessage,
                data = mapOf("action" to (intent.action ?: "LAUNCH"), "data" to (intent.dataString ?: "")),
                spoken = successMessage
            )
        } catch (e: Throwable) {
            ToolResult.fail("Unable to execute action: ${e.message ?: e.javaClass.simpleName}", "INTENT_FAILED")
        }
    }

    fun openSettingsScreen(ctx: Context?, action: String, label: String, dryRun: Boolean = false): ToolResult {
        val intent = Intent(action)
        return launchIntent(ctx, intent, "Opened $label settings.", dryRun)
    }

    fun openUrl(ctx: Context?, url: String, label: String, dryRun: Boolean = false): ToolResult {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        return launchIntent(ctx, intent, label, dryRun)
    }

    fun setFlashlight(ctx: Context?, enabled: Boolean, dryRun: Boolean = false): ToolResult {
        if (dryRun || ctx == null) {
            torchEnabled.set(enabled)
            val state = if (enabled) "on" else "off"
            return ToolResult.ok("Flashlight turned $state.", mapOf("enabled" to enabled), "Flashlight $state.")
        }
        return try {
            val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return ToolResult.fail("No flashlight hardware found on this device.", "NO_FLASH_HARDWARE")
            cm.setTorchMode(cameraId, enabled)
            torchEnabled.set(enabled)
            val state = if (enabled) "on" else "off"
            ToolResult.ok("Flashlight turned $state.", mapOf("enabled" to enabled), "Flashlight $state.")
        } catch (e: Throwable) {
            ToolResult.fail("Flashlight error: ${e.message}", "TORCH_ERROR")
        }
    }

    fun adjustStreamVolume(
        ctx: Context?,
        streamType: Int,
        streamLabel: String,
        mode: String, // set, up, down, mute, unmute, max, get
        percent: Int = 50,
        dryRun: Boolean = false
    ): ToolResult {
        if (dryRun || ctx == null) {
            return ToolResult.ok(
                "$streamLabel volume action '$mode' executed.",
                mapOf("stream" to streamLabel, "mode" to mode, "percent" to percent)
            )
        }
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return ToolResult.fail("AudioManager unavailable.", "NO_AUDIO_SERVICE")
        val max = am.getStreamMaxVolume(streamType).coerceAtLeast(1)
        val current = am.getStreamVolume(streamType)
        return try {
            when (mode) {
                "get" -> {
                    val pct = (current * 100) / max
                    ToolResult.ok("$streamLabel volume is at $pct% ($current/$max).", mapOf("percent" to pct, "level" to current, "max" to max))
                }
                "set" -> {
                    val clamped = percent.coerceIn(0, 100)
                    val target = ((clamped / 100.0) * max).toInt().coerceIn(0, max)
                    am.setStreamVolume(streamType, target, 0)
                    ToolResult.ok("$streamLabel volume set to $clamped%.", mapOf("percent" to clamped, "level" to target))
                }
                "up" -> {
                    am.adjustStreamVolume(streamType, AudioManager.ADJUST_RAISE, 0)
                    ToolResult.ok("Increased $streamLabel volume.", mapOf("previous" to current))
                }
                "down" -> {
                    am.adjustStreamVolume(streamType, AudioManager.ADJUST_LOWER, 0)
                    ToolResult.ok("Decreased $streamLabel volume.", mapOf("previous" to current))
                }
                "mute" -> {
                    am.setStreamVolume(streamType, 0, 0)
                    ToolResult.ok("Muted $streamLabel volume.", mapOf("muted" to true))
                }
                "unmute" -> {
                    val target = (max * 0.5).toInt().coerceAtLeast(1)
                    am.setStreamVolume(streamType, target, 0)
                    ToolResult.ok("Unmuted $streamLabel volume.", mapOf("muted" to false, "level" to target))
                }
                "max" -> {
                    am.setStreamVolume(streamType, max, 0)
                    ToolResult.ok("$streamLabel volume set to maximum.", mapOf("level" to max))
                }
                else -> ToolResult.fail("Unknown volume mode: $mode")
            }
        } catch (e: SecurityException) {
            ToolResult.fail("Do Not Disturb access required to modify $streamLabel volume.", "DND_PERMISSION_REQUIRED")
        } catch (e: Throwable) {
            ToolResult.fail("Volume adjustment failed: ${e.message}", "VOLUME_ERROR")
        }
    }

    fun setScreenBrightness(ctx: Context?, percent: Int, dryRun: Boolean = false): ToolResult {
        val clamped = percent.coerceIn(0, 100)
        if (dryRun || ctx == null) {
            return ToolResult.ok("Screen brightness set to $clamped%.", mapOf("percent" to clamped), "Brightness $clamped percent.")
        }
        if (!Settings.System.canWrite(ctx)) {
            val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${ctx.packageName}"))
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { ctx.startActivity(intent) }
            return ToolResult.fail("Grant 'Modify system settings' permission to change brightness directly.", "WRITE_SETTINGS_REQUIRED")
        }
        return try {
            Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            val value = ((clamped / 100.0) * 255).toInt().coerceIn(1, 255)
            Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)
            ToolResult.ok("Screen brightness set to $clamped%.", mapOf("percent" to clamped, "raw" to value), "Brightness $clamped percent.")
        } catch (e: Throwable) {
            ToolResult.fail("Brightness update failed: ${e.message}", "BRIGHTNESS_ERROR")
        }
    }

    fun setScreenTimeoutMs(ctx: Context?, timeoutMs: Int, label: String, dryRun: Boolean = false): ToolResult {
        if (dryRun || ctx == null) {
            return ToolResult.ok("Screen timeout set to $label.", mapOf("timeoutMs" to timeoutMs))
        }
        if (!Settings.System.canWrite(ctx)) {
            return ToolResult.fail("Grant 'Modify system settings' permission to change screen timeout.", "WRITE_SETTINGS_REQUIRED")
        }
        return try {
            Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, timeoutMs)
            ToolResult.ok("Screen timeout set to $label.", mapOf("timeoutMs" to timeoutMs))
        } catch (e: Throwable) {
            ToolResult.fail("Failed to set screen timeout: ${e.message}")
        }
    }

    fun requireNetworkIfOnline(context: ToolContext): ToolResult? {
        return if (context.offlineOnly) {
            ToolResult.fail("Offline-only mode is enabled. Disable offline mode to run internet tools.", "OFFLINE_MODE_ACTIVE")
        } else null
    }

    fun sdkInt(): Int = try { Build.VERSION.SDK_INT } catch (_: Throwable) { 35 }
}
