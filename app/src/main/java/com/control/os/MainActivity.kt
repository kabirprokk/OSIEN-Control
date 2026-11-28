package com.control.os

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.control.os.services.ControlForegroundService
import com.control.os.ui.ControlMainScreen

class MainActivity : ComponentActivity() {

    private var pendingStartListeningAfterMicGrant = false

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val controller = ControlApplication.instance.controller
        controller.refreshDiagnostics()
        if (granted) {
            // Automatically activate "Hey Control" wake word listening once mic permission is granted!
            if (!controller.uiState.value.backgroundListeningActive) {
                controller.toggleBackgroundListening(true)
            }
            if (pendingStartListeningAfterMicGrant) {
                pendingStartListeningAfterMicGrant = false
                controller.startDirectVoiceCommand()
            }
        }
    }

    private val systemSpeechLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val spoken = result.data
            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
        if (!spoken.isNullOrBlank()) {
            ControlApplication.instance.controller.submitCommand(
                raw = spoken,
                speakResponse = true,
                openFollowUpAfter = true
            )
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        ControlApplication.instance.controller.refreshDiagnostics()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val controller = ControlApplication.instance.controller
        controller.attachHapticCallback { triggerSubtleHaptic() }
        controller.attachPlatformCallbacks(
            requestMicPermission = {
                pendingStartListeningAfterMicGrant = true
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            },
            toggleBackgroundService = { enabled ->
                getSharedPreferences("control_bg_prefs", Context.MODE_PRIVATE)
                    .edit().putBoolean("bg_listening_enabled", enabled).apply()
                if (enabled) {
                    ControlForegroundService.start(this)
                } else {
                    ControlForegroundService.stop(this)
                }
            },
            launchVoiceOverlay = {
                val i = Intent(this, VoiceOverlayActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra("auto_listen", false)
                }
                startActivity(i)
            },
            launchSystemSpeechFallback = {
                val speechIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to CONTROL…")
                }
                runCatching { systemSpeechLauncher.launch(speechIntent) }
            }
        )

        handleIncomingIntent(intent)

        // Auto-enable "Hey Control" wake call on startup (or prompt for RECORD_AUDIO immediately)
        if (controller.permissionManager.isGranted(Manifest.permission.RECORD_AUDIO)) {
            if (!controller.uiState.value.backgroundListeningActive) {
                controller.toggleBackgroundListening(true)
            }
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }

        val updateManager = ControlApplication.instance.updateManager
        setContent {
            val updateState by updateManager.state.collectAsState()
            ControlMainScreen(
                controller = controller,
                updateState = updateState,
                onRequestPermissions = { requestCorePermissions() },
                onOpenDefaultAssistantSettings = { openDefaultAssistantSettings() },
                onLaunchFloatingCompanion = { launchFloatingCompanion() },
                onCheckForUpdate = { updateManager.checkForUpdate(silent = false) },
                onInstallUpdate = { updateManager.downloadAndInstall() },
                onSaveUpdateServerUrl = { updateManager.setServerUrl(it) }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val controller = ControlApplication.instance.controller
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                if (!sharedText.isNullOrBlank()) {
                    controller.submitCommand("summarize $sharedText", speakResponse = false)
                }
            }
            Intent.ACTION_ASSIST, "android.intent.action.VOICE_COMMAND", "com.control.os.ACTION_LISTEN" -> {
                controller.startDirectVoiceCommand()
            }
            "com.control.os.ACTION_COMMAND" -> {
                val cmd = intent.getStringExtra("command")
                if (!cmd.isNullOrBlank()) controller.submitCommand(cmd)
            }
        }
    }

    private fun launchFloatingCompanion() {
        if (com.control.os.services.ControlOverlayService.isRunning) {
            stopService(Intent(this, com.control.os.services.ControlOverlayService::class.java))
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:$packageName")
            )
            runCatching { startActivity(intent) }
            return
        }
        startService(Intent(this, com.control.os.services.ControlOverlayService::class.java))
    }

    private fun openDefaultAssistantSettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
        }.onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) }
        }
    }

    private fun requestCorePermissions() {
        val perms = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.CAMERA
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms += Manifest.permission.POST_NOTIFICATIONS
            perms += Manifest.permission.READ_MEDIA_IMAGES
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms += Manifest.permission.BLUETOOTH_CONNECT
        }
        permissionLauncher.launch(perms.toTypedArray())
    }

    private fun triggerSubtleHaptic() {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(VIBRATOR_SERVICE) as? Vibrator
            }
            vibrator?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))
        }
    }
}
