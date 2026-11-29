package com.control.os

import android.Manifest
import android.os.Bundle
import android.content.Intent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.control.os.core.AssistantState
import com.control.os.ui.ControlController
import com.control.os.ui.ControlConfirmationDialog
import com.control.os.ui.ControlGlassTheme
import com.control.os.ui.ControlOrb
import com.control.os.ui.GlassChip
import com.control.os.ui.GlassPalette
import com.control.os.ui.GlassPanel
import com.control.os.ui.VoiceWaveform

/**
 * Gemini-style Translucent Frosted-Glass Voice Overlay Activity.
 * Pops smoothly over ANY running Android app (or lock screen) when triggered by:
 * - Persistent Speak notification
 * - Power/Side button long-press or corner swipe (Default Digital Assistant)
 * - Quick Settings Tile / Floating Orb / Home Screen Widget
 */
class VoiceOverlayActivity : ComponentActivity() {
    private val microphonePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val controller = ControlApplication.instance.controller
        controller.refreshDiagnostics()
        if (granted) controller.startDirectVoiceCommand()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
        )

        val controller = ControlApplication.instance.controller
        startListeningIfRequested(intent)

        setContent {
            VoiceOverlaySheet(
                controller = controller,
                onDismiss = {
                    controller.stopVoiceInput()
                    finish()
                }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        startListeningIfRequested(intent)
    }

    private fun startListeningIfRequested(intent: Intent?) {
        val controller = ControlApplication.instance.controller
        if (intent?.getBooleanExtra("auto_listen", true) != false && !controller.uiState.value.isListening) {
            if (controller.permissionManager.isGranted(Manifest.permission.RECORD_AUDIO)) {
                controller.startDirectVoiceCommand()
            } else {
                microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }
}

@Composable
private fun VoiceOverlaySheet(
    controller: ControlController,
    onDismiss: () -> Unit
) {
    val state by controller.uiState.collectAsState()

    ControlGlassTheme(darkTheme = true) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x66000000))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                ),
            contentAlignment = Alignment.BottomCenter
        ) {
            GlassPanel(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(14.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    ),
                cornerRadius = 28.dp,
                elevated = true,
                contentPadding = 18.dp
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "CONTROL  •  ${state.assistantState.name}",
                            color = GlassPalette.SilverSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 2.sp
                        )
                        GlassChip(label = "Close", onClick = onDismiss)
                    }

                    Spacer(Modifier.height(6.dp))

                    ControlOrb(
                        state = state.assistantState,
                        audioAmplitude = state.audioAmplitude,
                        size = 132.dp,
                        onTap = { controller.toggleListening() }
                    )

                    VoiceWaveform(
                        amplitude = state.audioAmplitude,
                        active = state.isListening || state.assistantState == AssistantState.SPEAKING
                    )

                    Spacer(Modifier.height(8.dp))

                    Text(
                        text = state.liveTranscript.ifBlank {
                            if (state.isListening) "Listening… speak your command"
                            else "Tap the orb to speak"
                        },
                        color = GlassPalette.SilverPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (state.lastSummary.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = state.lastSummary,
                            color = GlassPalette.SilverSecondary,
                            fontSize = 12.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
        ControlConfirmationDialog(controller, state)
    }
}
