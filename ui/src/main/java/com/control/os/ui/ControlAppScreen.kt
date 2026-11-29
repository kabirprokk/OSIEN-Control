package com.control.os.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.control.os.core.AssistantState
import com.control.os.core.ControlTool
import com.control.os.core.ExecutionStepStatus
import com.control.os.core.ToolCategory

@Composable
fun ControlMainScreen(
    controller: ControlController,
    updateState: UpdateBannerState = UpdateBannerState(),
    onRequestPermissions: () -> Unit = {},
    onOpenDefaultAssistantSettings: () -> Unit = {},
    onLaunchFloatingCompanion: () -> Unit = {},
    onCheckForUpdate: () -> Unit = {},
    onInstallUpdate: () -> Unit = {},
    onSaveUpdateServerUrl: (String) -> Unit = {}
) {
    val state by controller.uiState.collectAsState()
    var activeTab by remember { mutableIntStateOf(0) }

    ControlGlassTheme(darkTheme = true) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color(0xFF040507), Color(0xFF0B0F17), Color(0xFF050608))
                    )
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                // Minimalist Frosted Header
                TopControlHeader(state = state, onEmergencyToggle = { controller.toggleEmergencyStop() })

                // In-App Frosted-Glass OTA Update Banner (appears automatically when a new build is ready!)
                AnimatedVisibility(visible = updateState.updateAvailable || updateState.isDownloading) {
                    GlassPanel(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        cornerRadius = 18.dp,
                        elevated = true,
                        contentPadding = 12.dp
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Update Ready • v${updateState.versionName}",
                                        color = GlassPalette.AccentSuccess,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = updateState.statusMessage.ifBlank { updateState.changelog },
                                        color = GlassPalette.SilverSecondary,
                                        fontSize = 11.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                GlassChip(
                                    label = if (updateState.isDownloading) "${(updateState.downloadProgress * 100).toInt()}%" else "Update",
                                    selected = true,
                                    onClick = onInstallUpdate
                                )
                            }
                            if (updateState.isDownloading) {
                                Spacer(Modifier.height(6.dp))
                                LinearProgressIndicator(
                                    progress = { updateState.downloadProgress },
                                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)),
                                    color = GlassPalette.AccentSuccess,
                                    trackColor = Color(0x24FFFFFF)
                                )
                            }
                        }
                    }
                }

                // Active Tab Body
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (activeTab) {
                        0 -> CommandCenterTab(
                            state = state,
                            controller = controller,
                            onOpenDefaultAssistantSettings = onOpenDefaultAssistantSettings,
                            onLaunchFloatingCompanion = onLaunchFloatingCompanion
                        )
                        1 -> ToolExplorerTab(controller = controller, totalCount = state.totalToolCount)
                        2 -> ContextTelemetryTab(state = state, onRefresh = { controller.refreshDiagnostics() }, onRequestPermissions = onRequestPermissions)
                        3 -> MemoryAndSecurityTab(
                            state = state,
                            controller = controller,
                            updateState = updateState,
                            onOpenDefaultAssistantSettings = onOpenDefaultAssistantSettings,
                            onCheckForUpdate = onCheckForUpdate,
                            onInstallUpdate = onInstallUpdate,
                            onSaveUpdateServerUrl = onSaveUpdateServerUrl
                        )
                    }
                }

                // Floating Frosted Bottom Navigation Bar
                GlassBottomNav(activeTab = activeTab, onSelect = {
                    activeTab = it
                    if (it == 2 || it == 3) controller.refreshDiagnostics()
                })
            }
        }
        ControlConfirmationDialog(controller, state)
    }
}

@Composable
fun ControlConfirmationDialog(controller: ControlController, state: ControlUiState) {
    val step = state.pendingConfirmationStep ?: return
    AlertDialog(
        onDismissRequest = { controller.resolveConfirmation(false) },
        title = { Text("Confirm ${step.toolName}") },
        text = {
            Text(
                buildString {
                    append("This action needs your approval.")
                    if (step.args.isNotEmpty()) {
                        append("\n\n")
                        append(step.args.entries.joinToString("\n") { "${it.key}: ${it.value}" })
                    }
                }
            )
        },
        confirmButton = {
            TextButton(onClick = { controller.resolveConfirmation(true) }) { Text("Approve") }
        },
        dismissButton = {
            TextButton(onClick = { controller.resolveConfirmation(false) }) { Text("Cancel") }
        }
    )
}

@Composable
private fun TopControlHeader(state: ControlUiState, onEmergencyToggle: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text(
                text = "CONTROL",
                color = GlassPalette.SilverPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 4.sp
            )
            Text(
                text = "${state.totalToolCount} TOOLS • ${if (state.offlineOnly) "OFFLINE" else "HYBRID"} • ${state.assistantState.name}",
                color = GlassPalette.SilverMuted,
                fontSize = 10.sp,
                letterSpacing = 1.2.sp
            )
        }
        GlassChip(
            label = if (state.emergencyStopped) "RESUME" else "E-STOP",
            selected = state.emergencyStopped,
            onClick = onEmergencyToggle
        )
    }
}

@Composable
private fun CommandCenterTab(
    state: ControlUiState,
    controller: ControlController,
    onOpenDefaultAssistantSettings: () -> Unit,
    onLaunchFloatingCompanion: () -> Unit
) {
    var inputText by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Quick voice entry points available throughout Android.
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
        ) {
            GlassChip(
                label = "Float Companion (Open/Close)",
                selected = true,
                onClick = onLaunchFloatingCompanion
            )
            GlassChip(
                label = if (state.readyShortcutActive) "Speak Shortcut: ON" else "Speak Shortcut",
                selected = state.readyShortcutActive,
                onClick = { controller.toggleReadyShortcut(!state.readyShortcutActive) }
            )
            GlassChip(
                label = "Default Assistant",
                selected = false,
                onClick = onOpenDefaultAssistantSettings
            )
        }

        // Central Intelligent Frosted-Glass Orb
        ControlOrb(
            state = state.assistantState,
            audioAmplitude = state.audioAmplitude,
            size = 184.dp,
            onTap = { controller.toggleListening() }
        )

        VoiceWaveform(
            amplitude = state.audioAmplitude,
            active = state.isListening || state.assistantState == AssistantState.SPEAKING
        )

        Spacer(modifier = Modifier.height(8.dp))

        // Live Transcript & Status Glass Card
        GlassPanel(modifier = Modifier.fillMaxWidth(), elevated = true, contentPadding = 14.dp) {
            Column {
                if (state.liveTranscript.isNotBlank()) {
                    Text(
                        text = "\"${state.liveTranscript}\"",
                        color = GlassPalette.LuminousIce,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                }
                Text(
                    text = state.lastSummary,
                    color = GlassPalette.SilverPrimary,
                    fontSize = 13.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                if (state.lastRoutingTier.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "${state.lastRoutingTier} • ${"%.2f".format(state.lastLatencyMs)} ms",
                        color = GlassPalette.SilverMuted,
                        fontSize = 11.sp
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Floating Execution Timeline
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 4.dp)
        ) {
            items(state.activeSteps) { step ->
                AnimatedVisibility(visible = true, enter = fadeIn() + slideInVertically()) {
                    GlassPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp, contentPadding = 12.dp) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(step.toolName, color = GlassPalette.SilverPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    step.result?.message ?: step.status.name,
                                    color = GlassPalette.SilverSecondary,
                                    fontSize = 11.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Column(horizontalAlignment = Alignment.End) {
                                Icon(
                                    imageVector = if (step.status == ExecutionStepStatus.FAILED) Icons.Default.Error else Icons.Default.CheckCircle,
                                    contentDescription = step.status.name,
                                    tint = if (step.status == ExecutionStepStatus.SUCCEEDED) GlassPalette.AccentSuccess else GlassPalette.AccentWarning,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text("${"%.1f".format(step.latencyMs)}ms", color = GlassPalette.SilverMuted, fontSize = 10.sp)
                            }
                        }
                    }
                }
            }
        }

        // Quick Contextual Actions Row
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val quickCmds = listOf(
                "Turn on flashlight",
                "Battery status",
                "Calculate 245 * 18",
                "Open WhatsApp, message Rahul that I'll be there in 10 minutes, turn on Bluetooth and remind me to call client at 7",
                "Convert 10 km to miles"
            )
            quickCmds.forEach { cmd ->
                GlassChip(
                    label = if (cmd.length > 26) "Multi-Command Demo" else cmd,
                    onClick = { controller.submitCommand(cmd) }
                )
            }
        }

        // Compact Frosted Command Input + Mic
        GlassPanel(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp), cornerRadius = 28.dp, contentPadding = 6.dp) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                IconButton(onClick = { controller.toggleListening() }) {
                    Icon(
                        imageVector = if (state.isListening) Icons.Default.Mic else Icons.Default.MicOff,
                        contentDescription = "Voice Command",
                        tint = if (state.isListening) GlassPalette.AccentSuccess else GlassPalette.SilverPrimary
                    )
                }
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = { Text("Command CONTROL...", color = GlassPalette.SilverMuted, fontSize = 13.sp) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                        focusedTextColor = GlassPalette.SilverPrimary,
                        unfocusedTextColor = GlassPalette.SilverPrimary
                    ),
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = {
                    if (inputText.isNotBlank()) {
                        controller.submitCommand(inputText)
                        inputText = ""
                    }
                }) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Execute", tint = GlassPalette.LuminousIce)
                }
            }
        }
    }
}

@Composable
private fun ToolExplorerTab(controller: ControlController, totalCount: Int) {
    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<ToolCategory?>(null) }
    var selectedTool by remember { mutableStateOf<ControlTool?>(null) }
    val toolArgs = remember { mutableStateMapOf<String, String>() }
    val results = remember(query, selectedCategory) { controller.searchTools(query, selectedCategory) }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        GlassPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = 20.dp, contentPadding = 6.dp) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = GlassPalette.SilverSecondary) },
                placeholder = { Text("Search $totalCount executable tools...", color = GlassPalette.SilverMuted, fontSize = 13.sp) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color.Transparent,
                    unfocusedBorderColor = Color.Transparent,
                    focusedTextColor = GlassPalette.SilverPrimary,
                    unfocusedTextColor = GlassPalette.SilverPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            GlassChip(label = "All ($totalCount)", selected = selectedCategory == null, onClick = { selectedCategory = null })
            ToolCategory.entries.forEach { cat ->
                GlassChip(
                    label = cat.displayName,
                    selected = selectedCategory == cat,
                    onClick = { selectedCategory = if (selectedCategory == cat) null else cat }
                )
            }
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
            items(results, key = { it.metadata.id }) { tool ->
                GlassPanel(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp, contentPadding = 12.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(tool.metadata.name, color = GlassPalette.SilverPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text(tool.metadata.description, color = GlassPalette.SilverSecondary, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${tool.metadata.id} • ${tool.metadata.availability.name} • ${tool.metadata.riskLevel.name}",
                                color = GlassPalette.SilverMuted,
                                fontSize = 10.sp
                            )
                        }
                        IconButton(onClick = {
                            if (tool.metadata.parameters.isEmpty()) controller.runToolDirectly(tool)
                            else {
                                toolArgs.clear()
                                tool.metadata.parameters.forEach { p -> toolArgs[p.name] = p.defaultValue.orEmpty() }
                                selectedTool = tool
                            }
                        }) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Run", tint = GlassPalette.LuminousIce)
                        }
                    }
                }
            }
        }
        selectedTool?.let { tool ->
            AlertDialog(
                onDismissRequest = { selectedTool = null },
                title = { Text(tool.metadata.name) },
                text = {
                    Column {
                        tool.metadata.parameters.forEach { parameter ->
                            OutlinedTextField(
                                value = toolArgs[parameter.name].orEmpty(),
                                onValueChange = { toolArgs[parameter.name] = it },
                                label = { Text(parameter.name + if (parameter.required) " *" else "") },
                                supportingText = { Text(parameter.description) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = tool.metadata.parameters.all { !it.required || !toolArgs[it.name].isNullOrBlank() },
                        onClick = {
                            controller.runToolDirectly(tool, toolArgs.toMap())
                            selectedTool = null
                        }
                    ) { Text("Run") }
                },
                dismissButton = { TextButton(onClick = { selectedTool = null }) { Text("Cancel") } }
            )
        }
    }
}

@Composable
private fun ContextTelemetryTab(
    state: ControlUiState,
    onRefresh: () -> Unit,
    onRequestPermissions: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 16.dp)
    ) {
        item {
            GlassPanel(modifier = Modifier.fillMaxWidth(), elevated = true) {
                Column {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Live Device Context Engine", color = GlassPalette.SilverPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        GlassChip(label = "Refresh", onClick = onRefresh)
                    }
                    Spacer(Modifier.height(8.dp))
                    val c = state.deviceContext
                    Text("Battery: ${c.battery.levelPercent}% (${c.battery.chargeSource}, ${c.battery.temperatureC}°C)", color = GlassPalette.SilverSecondary, fontSize = 12.sp)
                    Text("Network: ${c.network.transportType} • Bluetooth: ${if (c.bluetooth.isEnabled) "On" else "Off"}", color = GlassPalette.SilverSecondary, fontSize = 12.sp)
                    Text("Audio: ${c.audio.ringerMode} • Media Vol: ${c.audio.mediaVolume}/${c.audio.mediaMaxVolume}", color = GlassPalette.SilverSecondary, fontSize = 12.sp)
                    Text("RAM Available: ${c.storage.ramAvailableMb} MB / ${c.storage.ramTotalMb} MB", color = GlassPalette.SilverSecondary, fontSize = 12.sp)
                    Text("Indexed Apps: ${c.installedAppsCount} • Active Notifications: ${c.activeNotifications.size}", color = GlassPalette.SilverSecondary, fontSize = 12.sp)
                }
            }
        }

        item {
            GlassPanel(modifier = Modifier.fillMaxWidth()) {
                Column {
                    Text("OSIEN Agent-OS Live Tree (@e1, @e2…)", color = GlassPalette.SilverPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Spacer(Modifier.height(6.dp))
                    val snapText = state.deviceContext.screen.toAgentSnapshotText(interactiveOnly = true)
                    Text(
                        text = if (state.deviceContext.screen.nodes.isEmpty()) {
                            "Enable 'CONTROL Screen Intelligence' in Accessibility Settings to stream live @e1/@e2 OS element refs."
                        } else snapText.take(900),
                        color = GlassPalette.LuminousIce,
                        fontSize = 11.sp
                    )
                }
            }
        }

        item {
            GlassPanel(modifier = Modifier.fillMaxWidth()) {
                Column {
                    Text("Measured Performance Telemetry", color = GlassPalette.SilverPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Spacer(Modifier.height(6.dp))
                    if (state.latencyStats.isEmpty()) {
                        Text("Run commands to collect real P50/P95/P99 latency metrics.", color = GlassPalette.SilverMuted, fontSize = 12.sp)
                    } else {
                        state.latencyStats.forEach { st ->
                            Text(
                                "${st.metric} (n=${st.count}): P50=${"%.2f".format(st.p50Ms)}ms | P95=${"%.2f".format(st.p95Ms)}ms | P99=${"%.2f".format(st.p99Ms)}ms",
                                color = GlassPalette.LuminousIce,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
        }

        item {
            GlassPanel(modifier = Modifier.fillMaxWidth()) {
                Column {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Android Permissions & Capabilities", color = GlassPalette.SilverPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        GlassChip(label = "Grant", onClick = onRequestPermissions)
                    }
                    Spacer(Modifier.height(8.dp))
                    state.permissions.forEach { p ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(p.label, color = GlassPalette.SilverSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            Text(
                                if (p.granted) "GRANTED" else "PENDING",
                                color = if (p.granted) GlassPalette.AccentSuccess else GlassPalette.AccentWarning,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoryAndSecurityTab(
    state: ControlUiState,
    controller: ControlController,
    updateState: UpdateBannerState,
    onOpenDefaultAssistantSettings: () -> Unit,
    onCheckForUpdate: () -> Unit,
    onInstallUpdate: () -> Unit,
    onSaveUpdateServerUrl: (String) -> Unit
) {
    var memKey by remember { mutableStateOf("") }
    var memVal by remember { mutableStateOf("") }
    var otaUrlInput by remember(updateState.serverUrl) { mutableStateOf(updateState.serverUrl) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 16.dp)
    ) {
        item {
            GlassPanel(modifier = Modifier.fillMaxWidth(), elevated = true) {
                Column {
                    Text("Zero-Lag Free AI Brain (No Heavy Model Download)", color = GlassPalette.SilverPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Spacer(Modifier.height(4.dp))
                    Text(state.localLlm.statusMessage, color = GlassPalette.LuminousIce, fontSize = 11.sp)
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        com.control.os.intelligence.AiBrainMode.entries.forEach { mode ->
                            GlassChip(
                                label = when (mode) {
                                    com.control.os.intelligence.AiBrainMode.FREE_ZERO_KEY -> "Free Zero-Key AI"
                                    com.control.os.intelligence.AiBrainMode.LOCAL_OLLAMA_PC -> "Local PC Ollama"
                                    com.control.os.intelligence.AiBrainMode.GROQ_FREE -> "Groq Free"
                                    com.control.os.intelligence.AiBrainMode.OFFLINE_NATIVE -> "Offline <1ms"
                                },
                                selected = state.localLlm.mode == mode,
                                onClick = { controller.selectAiBrainMode(mode) }
                            )
                        }
                    }
                }
            }
        }

        item {
            GlassPanel(modifier = Modifier.fillMaxWidth(), elevated = true) {
                Column {
                    Text("In-App Over-The-Air Updates", color = GlassPalette.SilverPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = otaUrlInput,
                        onValueChange = { otaUrlInput = it },
                        placeholder = { Text("http://192.168.1.88:8787/version.json", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassChip(label = "Save URL", onClick = { onSaveUpdateServerUrl(otaUrlInput) })
                        GlassChip(label = if (updateState.isChecking) "Checking…" else "Check Updates", selected = true, onClick = onCheckForUpdate)
                        if (updateState.updateAvailable) {
                            GlassChip(label = "Install v${updateState.versionName}", selected = true, onClick = onInstallUpdate)
                        }
                    }
                    if (updateState.statusMessage.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(updateState.statusMessage, color = GlassPalette.LuminousIce, fontSize = 11.sp)
                    }
                }
            }
        }

        item {
            GlassPanel(modifier = Modifier.fillMaxWidth(), elevated = true) {
                Column {
                    Text("Voice Shortcuts", color = GlassPalette.SilverPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
                    SettingToggleRow("Persistent Speak Notification", state.readyShortcutActive) { controller.toggleReadyShortcut(it) }
                    SettingToggleRow("Offline-Only Privacy Mode", state.offlineOnly) { controller.setOfflineOnly(it) }
                    Spacer(Modifier.height(4.dp))
                    GlassChip(label = "Set as Default Digital Assistant (Power Button / Swipe)", selected = true, onClick = onOpenDefaultAssistantSettings)
                    Spacer(Modifier.height(6.dp))
                    Text("Tap the floating orb, notification, Quick Settings tile, or assistant gesture to speak.", color = GlassPalette.SilverSecondary, fontSize = 12.sp)
                    Text("Voice replies: On-device", color = GlassPalette.SilverSecondary, fontSize = 12.sp)
                }
            }
        }

        item {
            GlassPanel(modifier = Modifier.fillMaxWidth()) {
                Column {
                    Text("Long-Term Personal Memory (${state.memories.size})", color = GlassPalette.SilverPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = memKey,
                            onValueChange = { memKey = it },
                            placeholder = { Text("Key (e.g. work app)", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = memVal,
                            onValueChange = { memVal = it },
                            placeholder = { Text("Value (e.g. Slack)", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    GlassChip(label = "Save Memory", selected = true, onClick = {
                        if (memKey.isNotBlank() && memVal.isNotBlank()) {
                            controller.addMemory(memKey, memVal, if (memKey.contains("app", true)) "alias_app" else "preference")
                            memKey = ""; memVal = ""
                        }
                    })
                    Spacer(Modifier.height(8.dp))
                    state.memories.take(15).forEach { m ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("${m.key} → ${if (m.encrypted) "[ENCRYPTED]" else m.value}", color = GlassPalette.SilverSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            IconButton(onClick = { controller.deleteMemory(m.key) }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete", tint = GlassPalette.SilverMuted, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }

        item {
            GlassPanel(modifier = Modifier.fillMaxWidth()) {
                Column {
                    Text("Security Audit Trail (${state.auditLogs.size})", color = GlassPalette.SilverPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Spacer(Modifier.height(6.dp))
                    state.auditLogs.take(12).forEach { log ->
                        Text(
                            "${log.toolId} [${log.riskLevel}] ${if (log.succeeded) "OK" else "FAIL"} — ${log.message}",
                            color = GlassPalette.SilverMuted,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = GlassPalette.SilverSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = GlassPalette.Obsidian, checkedTrackColor = GlassPalette.LuminousIce)
        )
    }
}

@Composable
private fun GlassBottomNav(activeTab: Int, onSelect: (Int) -> Unit) {
    val tabs = listOf(
        Triple("CONTROL", Icons.Default.GraphicEq, 0),
        Triple("Tools", Icons.Default.Build, 1),
        Triple("Context", Icons.Default.Speed, 2),
        Triple("Memory", Icons.Default.Shield, 3)
    )
    GlassPanel(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        cornerRadius = 26.dp,
        contentPadding = 6.dp
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            tabs.forEach { (label, icon, idx) ->
                val selected = activeTab == idx
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(if (selected) Color(0x30DCE8FF) else Color.Transparent)
                        .clickable { onSelect(idx) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = if (selected) GlassPalette.SilverPrimary else GlassPalette.SilverMuted,
                        modifier = Modifier.size(18.dp)
                    )
                    if (selected) {
                        Spacer(Modifier.width(6.dp))
                        Text(label, color = GlassPalette.SilverPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
