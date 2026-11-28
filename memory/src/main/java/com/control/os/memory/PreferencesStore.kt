package com.control.os.memory

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.controlDataStore by preferencesDataStore(name = "control_os_settings")

data class ControlSettings(
    val wakeWordEnabled: Boolean = true,
    val shortWakeWordEnabled: Boolean = true,
    val wakeWordSensitivity: Float = 0.65f,
    val continuousListening: Boolean = true,
    val offlineOnlyMode: Boolean = false,
    val voiceProvider: String = "LOCAL_NEURAL_MALE", // CARTESIA_SONIC, SARVAM_BULBUL, ELEVENLABS_FLASH, LOCAL_NEURAL_MALE
    val voiceLanguage: String = "en-IN",
    val voicePitch: Float = 0.88f,
    val voiceRate: Float = 0.98f,
    val glassBlurIntensity: Float = 0.90f,
    val adaptiveTheme: Boolean = true,
    val biometricForHighRisk: Boolean = true
)

class PreferencesStore(private val context: Context) {

    private object Keys {
        val WAKE_WORD_ENABLED = booleanPreferencesKey("wake_word_enabled")
        val SHORT_WAKE_WORD = booleanPreferencesKey("short_wake_word")
        val WAKE_WORD_SENSITIVITY = floatPreferencesKey("wake_word_sensitivity")
        val CONTINUOUS_LISTENING = booleanPreferencesKey("continuous_listening")
        val OFFLINE_ONLY = booleanPreferencesKey("offline_only")
        val VOICE_PROVIDER = stringPreferencesKey("voice_provider")
        val VOICE_LANGUAGE = stringPreferencesKey("voice_language")
        val VOICE_PITCH = floatPreferencesKey("voice_pitch")
        val VOICE_RATE = floatPreferencesKey("voice_rate")
        val GLASS_INTENSITY = floatPreferencesKey("glass_intensity")
        val ADAPTIVE_THEME = booleanPreferencesKey("adaptive_theme")
        val BIOMETRIC_HIGH_RISK = booleanPreferencesKey("biometric_high_risk")
    }

    val settingsFlow: Flow<ControlSettings> = context.controlDataStore.data.map { prefs ->
        ControlSettings(
            wakeWordEnabled = prefs[Keys.WAKE_WORD_ENABLED] ?: true,
            shortWakeWordEnabled = prefs[Keys.SHORT_WAKE_WORD] ?: true,
            wakeWordSensitivity = prefs[Keys.WAKE_WORD_SENSITIVITY] ?: 0.65f,
            continuousListening = prefs[Keys.CONTINUOUS_LISTENING] ?: true,
            offlineOnlyMode = prefs[Keys.OFFLINE_ONLY] ?: false,
            voiceProvider = prefs[Keys.VOICE_PROVIDER] ?: "LOCAL_NEURAL_MALE",
            voiceLanguage = prefs[Keys.VOICE_LANGUAGE] ?: "en-IN",
            voicePitch = prefs[Keys.VOICE_PITCH] ?: 0.88f,
            voiceRate = prefs[Keys.VOICE_RATE] ?: 0.98f,
            glassBlurIntensity = prefs[Keys.GLASS_INTENSITY] ?: 0.90f,
            adaptiveTheme = prefs[Keys.ADAPTIVE_THEME] ?: true,
            biometricForHighRisk = prefs[Keys.BIOMETRIC_HIGH_RISK] ?: true
        )
    }

    suspend fun update(transform: (ControlSettings) -> ControlSettings) {
        context.controlDataStore.edit { prefs ->
            val current = ControlSettings(
                wakeWordEnabled = prefs[Keys.WAKE_WORD_ENABLED] ?: true,
                shortWakeWordEnabled = prefs[Keys.SHORT_WAKE_WORD] ?: true,
                wakeWordSensitivity = prefs[Keys.WAKE_WORD_SENSITIVITY] ?: 0.65f,
                continuousListening = prefs[Keys.CONTINUOUS_LISTENING] ?: true,
                offlineOnlyMode = prefs[Keys.OFFLINE_ONLY] ?: false,
                voiceProvider = prefs[Keys.VOICE_PROVIDER] ?: "LOCAL_NEURAL_MALE",
                voiceLanguage = prefs[Keys.VOICE_LANGUAGE] ?: "en-IN",
                voicePitch = prefs[Keys.VOICE_PITCH] ?: 0.88f,
                voiceRate = prefs[Keys.VOICE_RATE] ?: 0.98f,
                glassBlurIntensity = prefs[Keys.GLASS_INTENSITY] ?: 0.90f,
                adaptiveTheme = prefs[Keys.ADAPTIVE_THEME] ?: true,
                biometricForHighRisk = prefs[Keys.BIOMETRIC_HIGH_RISK] ?: true
            )
            val next = transform(current)
            prefs[Keys.WAKE_WORD_ENABLED] = next.wakeWordEnabled
            prefs[Keys.SHORT_WAKE_WORD] = next.shortWakeWordEnabled
            prefs[Keys.WAKE_WORD_SENSITIVITY] = next.wakeWordSensitivity
            prefs[Keys.CONTINUOUS_LISTENING] = next.continuousListening
            prefs[Keys.OFFLINE_ONLY] = next.offlineOnlyMode
            prefs[Keys.VOICE_PROVIDER] = next.voiceProvider
            prefs[Keys.VOICE_LANGUAGE] = next.voiceLanguage
            prefs[Keys.VOICE_PITCH] = next.voicePitch
            prefs[Keys.VOICE_RATE] = next.voiceRate
            prefs[Keys.GLASS_INTENSITY] = next.glassBlurIntensity
            prefs[Keys.ADAPTIVE_THEME] = next.adaptiveTheme
            prefs[Keys.BIOMETRIC_HIGH_RISK] = next.biometricForHighRisk
        }
    }
}
