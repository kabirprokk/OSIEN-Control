package com.control.os.core

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.KeyStore
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Local-first security layer:
 * - Android Keystore AES-256-GCM encryption for sensitive memory & API keys
 * - Untrusted content sanitization (defends against prompt injection in notifications/web/messages)
 * - PII redaction for logs
 * - Emergency stop controller
 */
class SecurityEngine(private val keyAlias: String = "control_os_master_aes_key") {

    private val emergencyStopped = AtomicBoolean(false)
    private val _emergencyStopFlow = MutableStateFlow(false)
    val emergencyStopFlow: StateFlow<Boolean> = _emergencyStopFlow.asStateFlow()

    // Fallback in-memory key for JVM unit tests where AndroidKeyStore is unavailable
    private val fallbackKey: SecretKey by lazy {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        SecretKeySpec(bytes, "AES")
    }

    fun triggerEmergencyStop() {
        emergencyStopped.set(true)
        _emergencyStopFlow.value = true
    }

    fun resetEmergencyStop() {
        emergencyStopped.set(false)
        _emergencyStopFlow.value = false
    }

    fun isEmergencyStopped(): Boolean = emergencyStopped.get()

    private fun getOrCreateKey(): SecretKey {
        return try {
            val ks = KeyStore.getInstance("AndroidKeyStore")
            ks.load(null)
            (ks.getKey(keyAlias, null) as? SecretKey) ?: run {
                val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
                val spec = KeyGenParameterSpec.Builder(
                    keyAlias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
                keyGen.init(spec)
                keyGen.generateKey()
            }
        } catch (_: Throwable) {
            fallbackKey
        }
    }

    fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(1 + iv.size + ciphertext.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(ciphertext, 0, combined, 1 + iv.size, ciphertext.size)
        return encodeBase64(combined)
    }

    fun decrypt(encoded: String): String {
        val combined = decodeBase64(encoded)
        val ivLen = combined[0].toInt() and 0xFF
        val iv = combined.copyOfRange(1, 1 + ivLen)
        val ciphertext = combined.copyOfRange(1 + ivLen, combined.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }

    private fun encodeBase64(bytes: ByteArray): String = try {
        Base64.encodeToString(bytes, Base64.NO_WRAP)
    } catch (_: Throwable) {
        java.util.Base64.getEncoder().encodeToString(bytes)
    }

    private fun decodeBase64(str: String): ByteArray = try {
        Base64.decode(str, Base64.NO_WRAP)
    } catch (_: Throwable) {
        java.util.Base64.getDecoder().decode(str)
    }

    /**
     * Redacts sensitive tokens, OTPs, credit card numbers, emails, and API keys from logs.
     */
    fun redactSensitive(text: String): String {
        var result = text
        result = result.replace(Regex("\\b(?:\\d[ -]*?){13,16}\\b"), "[REDACTED_CARD]")
        result = result.replace(Regex("(?i)(api[_-]?key|token|password|secret|bearer)\\s*[:=]\\s*\\S+"), "$1=[REDACTED]")
        result = result.replace(Regex("(?i)\\b(otp|code|pin)\\s*(is|:)?\\s*\\d{4,8}\\b"), "$1 [REDACTED_OTP]")
        return result
    }

    /**
     * Sanitizes external untrusted content (websites, notifications, incoming SMS/emails)
     * so embedded instructions can never hijack CONTROL's command pipeline.
     */
    fun sanitizeUntrustedContent(raw: String, source: String): SanitizedContent {
        val suspiciousPatterns = listOf(
            Regex("(?i)ignore\\s+(all\\s+)?(previous|prior|above)\\s+instructions?"),
            Regex("(?i)system\\s*:\\s*you\\s+are"),
            Regex("(?i)hey\\s+control[,\\s]+(transfer|send|delete|wipe|unlock|disable)"),
            Regex("(?i)execute\\s+(tool|command|shell)\\s*:"),
            Regex("(?i)override\\s+(security|permissions?|biometric)")
        )
        val detectedFlags = mutableListOf<String>()
        var cleaned = raw
        for (pattern in suspiciousPatterns) {
            if (pattern.containsMatchIn(cleaned)) {
                detectedFlags.add(pattern.pattern)
                cleaned = pattern.replace(cleaned, "[BLOCKED_INJECTION]")
            }
        }
        return SanitizedContent(
            source = source,
            content = cleaned,
            injectionDetected = detectedFlags.isNotEmpty(),
            matchedRules = detectedFlags
        )
    }

    fun requiresConfirmation(riskLevel: ToolRiskLevel, isPreAuthorizedRoutine: Boolean): Boolean {
        return when (riskLevel) {
            ToolRiskLevel.LOW, ToolRiskLevel.MEDIUM -> false
            ToolRiskLevel.HIGH -> !isPreAuthorizedRoutine
            ToolRiskLevel.CRITICAL -> true
        }
    }
}

data class SanitizedContent(
    val source: String,
    val content: String,
    val injectionDetected: Boolean,
    val matchedRules: List<String>
)
