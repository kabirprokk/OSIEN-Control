# CONTROL | Next-Generation Android Intelligence & Automation System

**One voice. One intelligence. Total command.**

CONTROL is a modular, offline-first, ultra-low-latency native Android operating intelligence built in **Kotlin + Jetpack Compose** with a **90% frosted-glass UI**, **1,080+ verified executable tools**, a **4-tier hybrid intelligence architecture**, an **always-ready `"Hey Control"` / `"Control"` wake-word engine**, and a **premium deep masculine voice pipeline**.

## Modular Architecture

| Module | Responsibility |
|---|---|
| `:core` | Tool contracts, `ToolExtension` public SDK, `SecurityEngine` (Android Keystore AES-256-GCM, prompt-injection `UntrustedContentGuard`, PII redaction, Emergency Stop), `PermissionManager`, `PerformanceMonitor` |
| `:context` | Event-driven `ContextEngine` (battery, network, Bluetooth, audio, storage/RAM, installed app index, notifications, clipboard) + `ScreenIntelligenceBridge` |
| `:memory` | Local Room database (`ControlDatabase`), hot in-memory cache, semantic token retrieval, notes/tasks/checklists/automation rules/audit trail, DataStore preferences |
| `:tools` | `UniversalToolRegistry` (sub-millisecond inverted-index search) + **1,080+ genuinely executable tools** across 8 categories |
| `:intelligence` | `HybridIntentRouter` (4-tier routing + multi-command decomposition + Hinglish support), `ParallelExecutionEngine` (Coroutine DAG), `AutomationEngine` (WorkManager) |
| `:voice` | `HeyControlWakeWordEngine` (16 kHz `AudioRecord`, hardware AEC/NS/AGC, 3s rolling PCM buffer, offline <1ms/frame detector), `StreamingSpeechRecognizer`, `ControlVoiceEngine` (Cartesia Sonic / Sarvam AI Bulbul / ElevenLabs Flash + offline deep male neural TTS) |
| `:ui` | 90% Frosted-Glass Design System (`GlassTheme`, `GlassPanel`), audio-reactive `ControlOrb`, `VoiceWaveform`, and 4-tab OS Command Center |
| `:app` | `ControlApplication`, `MainActivity`, `ControlAccessibilityService`, `ControlNotificationListenerService`, `ControlTileService`, `ControlOverlayService`, `ControlForegroundService`, `ControlAssistantWidget`, App Shortcuts, Share Sheet & Assistant Intents |

## Building & Testing

```bash
# Run all unit tests & latency benchmarks
./gradlew testDebugUnitTest

# Build installable debug APK
./gradlew :app:assembleDebug

# Output APK path:
# app/build/outputs/apk/debug/app-debug.apk
```

## Tool Development SDK (`ToolExtension`)

External modules can register additional typed tools into CONTROL's `UniversalToolRegistry`:

```kotlin
class MyCustomExtension : ToolExtension {
    override val extensionId = "com.example.my_tools"
    override val extensionName = "My Custom Tools"
    override val version = "1.0.0"
    override fun provideTools(): List<ControlTool> = listOf(
        LambdaControlTool(
            ToolMetadata("ext.my.action", "My Action", "Executes a custom action", ToolCategory.PRODUCTIVITY)
        ) { ctx -> ToolResult.ok("Executed!") }
    )
}
```
