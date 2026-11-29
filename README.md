# CONTROL | Next-Generation Android Intelligence & Automation System

**One voice. One intelligence. Total command.**

CONTROL is a modular Android voice and automation app built in **Kotlin + Jetpack Compose**. Speak by tapping the main mic, floating orb, persistent Speak notification, Quick Settings tile, or Android assistant gesture. Speech recognition and spoken replies use the phone's installed Android services.

## Modular Architecture

| Module | Responsibility |
|---|---|
| `:core` | Tool contracts, `ToolExtension` public SDK, `SecurityEngine` (Android Keystore AES-256-GCM, prompt-injection `UntrustedContentGuard`, PII redaction, Emergency Stop), `PermissionManager`, `PerformanceMonitor` |
| `:context` | Event-driven `ContextEngine` (battery, network, Bluetooth, audio, storage/RAM, installed app index, notifications, clipboard) + `ScreenIntelligenceBridge` |
| `:memory` | Local Room database (`ControlDatabase`), hot in-memory cache, semantic token retrieval, notes/tasks/checklists/automation rules/audit trail, DataStore preferences |
| `:tools` | `UniversalToolRegistry` (sub-millisecond inverted-index search) + **1,080+ genuinely executable tools** across 8 categories |
| `:intelligence` | `HybridIntentRouter` (4-tier routing + multi-command decomposition + Hinglish support), `ParallelExecutionEngine` (Coroutine DAG), `AutomationEngine` (WorkManager) |
| `:voice` | `StreamingSpeechRecognizer` for tap-initiated commands and `ControlVoiceEngine` for Android TTS replies |
| `:ui` | 90% Frosted-Glass Design System (`GlassTheme`, `GlassPanel`), audio-reactive `ControlOrb`, `VoiceWaveform`, and 4-tab OS Command Center |
| `:app` | `ControlApplication`, `MainActivity`, `ControlAccessibilityService`, `ControlNotificationListenerService`, `ControlTileService`, `ControlOverlayService`, persistent Speak notification, `ControlAssistantWidget`, App Shortcuts, Share Sheet & Assistant Intents |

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
