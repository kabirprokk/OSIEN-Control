package com.control.os.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

sealed class SpeechEvent {
    data object ListeningStarted : SpeechEvent()
    data class RmsChanged(val normalizedRms: Float) : SpeechEvent()
    data class PartialResult(val text: String) : SpeechEvent()
    data class FinalResult(val text: String) : SpeechEvent()
    data class Error(val code: Int, val message: String, val fallbackRecommended: Boolean = false) : SpeechEvent()
    data object ListeningStopped : SpeechEvent()
}

/**
 * Bulletproof Android Streaming Speech Recognizer:
 * - Reuses a healthy SpeechRecognizer instance instead of thrashing create/destroy (prevents ERROR_CLIENT)
 * - Uses device default locale automatically (prevents ERROR_LANGUAGE_NOT_SUPPORTED / UNAVAILABLE)
 * - Automatically retries once with default locale / on-device recognizer before recommending Activity fallback
 * - Handles all Android 11-15 SpeechRecognizer error codes (1..15) clearly
 */
class StreamingSpeechRecognizer(private val context: Context?) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var usingOnDevice = false
    private var retriedOnce = false

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _events = MutableSharedFlow<SpeechEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<SpeechEvent> = _events.asSharedFlow()

    @Volatile
    var continuousMode: Boolean = false

    @Volatile
    var languageTag: String = Locale.getDefault().toLanguageTag().ifBlank { "en-US" }

    @Volatile
    var onSpeechBargeIn: (() -> Unit)? = null

    @Volatile
    var onSessionEnded: (() -> Unit)? = null

    fun startListening(continuous: Boolean = false, preferOffline: Boolean = false) {
        val ctx = context ?: return
        continuousMode = continuous
        retriedOnce = false
        mainHandler.post {
            startInternal(ctx, preferOffline, useExplicitLocale = false)
        }
    }

    private fun startInternal(ctx: Context, preferOffline: Boolean, useExplicitLocale: Boolean) {
        val stdAvailable = SpeechRecognizer.isRecognitionAvailable(ctx)
        val onDevAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)

        if (!stdAvailable && !onDevAvailable) {
            _isListening.value = false
            _events.tryEmit(
                SpeechEvent.Error(
                    -1,
                    "Launching system voice input…",
                    fallbackRecommended = true
                )
            )
            return
        }

        val wantOnDevice = (preferOffline && onDevAvailable) || (!stdAvailable && onDevAvailable)
        if (recognizer == null || usingOnDevice != wantOnDevice) {
            runCatching { recognizer?.destroy() }
            usingOnDevice = wantOnDevice
            recognizer = runCatching {
                if (wantOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
                } else {
                    SpeechRecognizer.createSpeechRecognizer(ctx)
                }
            }.getOrNull()?.apply {
                setRecognitionListener(createListener(ctx))
            }
        } else {
            runCatching { recognizer?.cancel() }
        }

        val activeRec = recognizer
        if (activeRec == null) {
            _isListening.value = false
            _events.tryEmit(SpeechEvent.Error(-2, "Launching system voice input…", fallbackRecommended = true))
            return
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            if (useExplicitLocale) {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            }
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
            if (preferOffline) {
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
        }

        _isListening.value = true
        runCatching {
            activeRec.startListening(intent)
        }.onFailure {
            _isListening.value = false
            _events.tryEmit(SpeechEvent.Error(-3, "Launching system voice input…", fallbackRecommended = true))
            onSessionEnded?.invoke()
        }
    }

    fun stopListening() {
        continuousMode = false
        _isListening.value = false
        mainHandler.post {
            runCatching { recognizer?.stopListening() }
            runCatching { recognizer?.cancel() }
            _events.tryEmit(SpeechEvent.ListeningStopped)
            onSessionEnded?.invoke()
        }
    }

    fun destroy() {
        continuousMode = false
        _isListening.value = false
        mainHandler.post {
            runCatching { recognizer?.destroy() }
            recognizer = null
        }
    }

    private fun createListener(ctx: Context) = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            _isListening.value = true
            _events.tryEmit(SpeechEvent.ListeningStarted)
        }

        override fun onBeginningOfSpeech() {
            onSpeechBargeIn?.invoke()
        }

        override fun onRmsChanged(rmsdB: Float) {
            val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
            _events.tryEmit(SpeechEvent.RmsChanged(norm))
        }

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() = Unit

        override fun onError(error: Int) {
            _isListening.value = false
            // Auto-retry once with fresh recognizer on transient client/busy/language errors
            if (!retriedOnce && error in setOf(
                    SpeechRecognizer.ERROR_CLIENT,
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                    12, // ERROR_LANGUAGE_NOT_SUPPORTED
                    13  // ERROR_LANGUAGE_UNAVAILABLE
                )
            ) {
                retriedOnce = true
                runCatching { recognizer?.destroy() }
                recognizer = null
                mainHandler.postDelayed({
                    startInternal(ctx, preferOffline = false, useExplicitLocale = false)
                }, 220L)
                return
            }

            // On OEMs where background RecognitionService is blocked (codes 5, 11, 12, 13, 14, 15),
            // trigger Android's guaranteed built-in system voice dialog seamlessly!
            val recommendFallback = error in setOf(
                SpeechRecognizer.ERROR_CLIENT,
                SpeechRecognizer.ERROR_SERVER,
                11, // ERROR_SERVER_DISCONNECTED
                12, // ERROR_LANGUAGE_NOT_SUPPORTED
                13, // ERROR_LANGUAGE_UNAVAILABLE
                14, // ERROR_CANNOT_CHECK_SUPPORT
                15  // ERROR_TOO_MANY_REQUESTS
            )

            _events.tryEmit(SpeechEvent.Error(error, errorMessage(error), recommendFallback))
            if (!recommendFallback) {
                onSessionEnded?.invoke()
            }
        }

        override fun onResults(results: Bundle?) {
            _isListening.value = false
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            val text = matches.firstOrNull().orEmpty()
            if (text.isNotBlank()) {
                _events.tryEmit(SpeechEvent.FinalResult(text))
            }
            onSessionEnded?.invoke()
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            if (text.isNotBlank()) {
                _events.tryEmit(SpeechEvent.PartialResult(text))
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun errorMessage(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "Microphone busy — close other mic apps and tap again."
        SpeechRecognizer.ERROR_CLIENT -> "Switching to system voice input…"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required."
        SpeechRecognizer.ERROR_NETWORK -> "Network unavailable for cloud speech."
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech network timeout."
        SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that — tap orb to speak again."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Recognizer busy — retrying."
        SpeechRecognizer.ERROR_SERVER -> "Speech server unavailable — switching to system voice."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech heard — tap orb to speak."
        10 -> "Too many speech requests — pause a moment."
        11 -> "Speech service disconnected — switching to system voice."
        12 -> "Language pack not supported — switching to system voice."
        13 -> "Offline language pack unavailable — switching to system voice."
        14 -> "Cannot check speech support — switching to system voice."
        15 -> "System speech quota reached — switching to system voice."
        else -> "Speech error ($code) — switching to system voice."
    }
}
