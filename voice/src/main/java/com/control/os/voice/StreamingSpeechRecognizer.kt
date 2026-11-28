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
import java.util.concurrent.atomic.AtomicBoolean

sealed class SpeechEvent {
    data object ListeningStarted : SpeechEvent()
    data class RmsChanged(val normalizedRms: Float) : SpeechEvent()
    data class PartialResult(val text: String) : SpeechEvent()
    data class FinalResult(val text: String) : SpeechEvent()
    data class Error(val code: Int, val message: String, val fallbackRecommended: Boolean = false) : SpeechEvent()
    data object ListeningStopped : SpeechEvent()
}

/**
 * Clean, single-owner Android Streaming Speech Recognizer:
 * - Zero self-canceling loops or competing timers
 * - Generous silence timeouts (5s min, 2.5s complete silence) so natural pauses don't cut off speech
 * - Strict AtomicBoolean session lock prevents ERROR_RECOGNIZER_BUSY
 * - Automatic system voice dialog fallback on OEM-blocked RecognitionService errors
 */
class StreamingSpeechRecognizer(private val context: Context?) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var usingOnDevice = false
    private val sessionActive = AtomicBoolean(false)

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
        if (!sessionActive.compareAndSet(false, true)) {
            return
        }
        mainHandler.post {
            startInternal(ctx, preferOffline)
        }
    }

    private fun startInternal(ctx: Context, preferOffline: Boolean) {
        val stdAvailable = SpeechRecognizer.isRecognitionAvailable(ctx)
        val onDevAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)

        if (!stdAvailable && !onDevAvailable) {
            finishSession()
            _events.tryEmit(SpeechEvent.Error(-1, "Opening system voice input…", fallbackRecommended = true))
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
                setRecognitionListener(createListener())
            }
        }

        val activeRec = recognizer
        if (activeRec == null) {
            finishSession()
            _events.tryEmit(SpeechEvent.Error(-2, "Opening system voice input…", fallbackRecommended = true))
            return
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 5000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2600L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
            if (preferOffline) {
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
        }

        _isListening.value = true
        runCatching {
            activeRec.startListening(intent)
        }.onFailure {
            finishSession()
            _events.tryEmit(SpeechEvent.Error(-3, "Opening system voice input…", fallbackRecommended = true))
        }
    }

    fun stopListening() {
        continuousMode = false
        val wasActive = sessionActive.getAndSet(false)
        _isListening.value = false
        mainHandler.post {
            runCatching { recognizer?.stopListening() }
            runCatching { recognizer?.cancel() }
            if (wasActive) {
                _events.tryEmit(SpeechEvent.ListeningStopped)
                onSessionEnded?.invoke()
            }
        }
    }

    fun destroy() {
        continuousMode = false
        sessionActive.set(false)
        _isListening.value = false
        mainHandler.post {
            runCatching { recognizer?.destroy() }
            recognizer = null
        }
    }

    private fun finishSession() {
        sessionActive.set(false)
        _isListening.value = false
    }

    private fun createListener() = object : RecognitionListener {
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
            finishSession()
            if (error == SpeechRecognizer.ERROR_CLIENT || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) {
                // Cleanly recreate on next user tap
                runCatching { recognizer?.destroy() }
                recognizer = null
            }
            val recommendFallback = error in setOf(
                SpeechRecognizer.ERROR_CLIENT,
                SpeechRecognizer.ERROR_SERVER,
                11, 12, 13, 14, 15
            )
            _events.tryEmit(SpeechEvent.Error(error, errorMessage(error), recommendFallback))
            if (!recommendFallback) {
                onSessionEnded?.invoke()
            }
        }

        override fun onResults(results: Bundle?) {
            finishSession()
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
            if (text.isNotBlank()) {
                _events.tryEmit(SpeechEvent.FinalResult(text))
            } else {
                onSessionEnded?.invoke()
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
            if (text.isNotBlank()) {
                _events.tryEmit(SpeechEvent.PartialResult(text))
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun errorMessage(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "Microphone busy — tap orb to try again."
        SpeechRecognizer.ERROR_CLIENT -> "Opening system voice input…"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required."
        SpeechRecognizer.ERROR_NETWORK -> "No internet for cloud speech."
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech timeout — tap orb again."
        SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that — speak again."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Mic resetting — tap orb again."
        SpeechRecognizer.ERROR_SERVER -> "Opening system voice input…"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech heard."
        else -> "Opening system voice input…"
    }
}
