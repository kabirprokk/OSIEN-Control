package com.control.os.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Build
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
 * Rock-Solid Android SpeechRecognizer Wrapper:
 * 1. Partial-Transcript Rescue: On many Android phones, Google SpeechRecognizer streams your words
 *    via onPartialResults("open WhatsApp") and then fires onError(ERROR_NO_MATCH / ERROR_SPEECH_TIMEOUT)
 *    at the end when background noise is present. We now rescue lastPartialText and emit it as FinalResult!
 * 2. Audio HAL Settle Delay (90ms): Gives Android's audio HAL time to release AudioRecord before
 *    opening SpeechRecognizer so ERROR_AUDIO (3) never happens.
 * 3. No EXTRA_CALLING_PACKAGE: Avoids Android 13-15 OEM security rejection.
 */
class StreamingSpeechRecognizer(private val context: Context?) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var usingOnDevice = false
    private val sessionActive = AtomicBoolean(false)
    @Volatile private var sessionGeneration = 0

    @Volatile
    private var lastPartialText: String = ""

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
        lastPartialText = ""
        val generation = ++sessionGeneration
        _isListening.value = true
        // 90ms audio-HAL settle delay ensures AudioRecord / TTS has completely released the microphone hardware
        mainHandler.postDelayed({
            if (sessionActive.get() && generation == sessionGeneration) {
                startInternal(ctx, preferOffline, generation)
            }
        }, 90L)
    }

    private fun startInternal(ctx: Context, preferOffline: Boolean, generation: Int) {
        val onDeviceAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)
        if (!SpeechRecognizer.isRecognitionAvailable(ctx) && !onDeviceAvailable) {
            finishSession()
            _events.tryEmit(SpeechEvent.Error(-1, "Opening system voice input…", fallbackRecommended = true))
            return
        }

        val wantOnDevice = preferOffline && onDeviceAvailable
        if (recognizer == null || usingOnDevice != wantOnDevice) {
            runCatching { recognizer?.destroy() }
            usingOnDevice = wantOnDevice
            recognizer = runCatching {
                if (wantOnDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
                else SpeechRecognizer.createSpeechRecognizer(ctx)
            }.getOrNull()?.apply {
                setRecognitionListener(createListener(generation))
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
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 4500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2200L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1600L)
            if (preferOffline) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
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
        sessionGeneration++
        val wasActive = sessionActive.getAndSet(false)
        _isListening.value = false
        mainHandler.post {
            runCatching { recognizer?.stopListening() }
            runCatching { recognizer?.cancel() }
            runCatching { recognizer?.destroy() }
            recognizer = null
            lastPartialText = ""
            if (wasActive) {
                _events.tryEmit(SpeechEvent.ListeningStopped)
                onSessionEnded?.invoke()
            }
        }
    }

    fun destroy() {
        continuousMode = false
        sessionGeneration++
        sessionActive.set(false)
        lastPartialText = ""
        _isListening.value = false
        mainHandler.post {
            runCatching { recognizer?.destroy() }
            recognizer = null
        }
    }

    private fun finishSession() {
        sessionActive.set(false)
        _isListening.value = false
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    private fun createListener(generation: Int) = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            if (generation != sessionGeneration || !sessionActive.get()) return
            _isListening.value = true
            _events.tryEmit(SpeechEvent.ListeningStarted)
        }

        override fun onBeginningOfSpeech() {
            if (generation != sessionGeneration || !sessionActive.get()) return
            onSpeechBargeIn?.invoke()
        }

        override fun onRmsChanged(rmsdB: Float) {
            if (generation != sessionGeneration || !sessionActive.get()) return
            val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
            _events.tryEmit(SpeechEvent.RmsChanged(norm))
        }

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() = Unit

        override fun onError(error: Int) {
            if (generation != sessionGeneration || !sessionActive.get()) return
            finishSession()
            // CRITICAL RESCUE: If partial results already captured the user's words before onError fired,
            // execute those words instead of throwing an error!
            val rescued = lastPartialText.trim()
            lastPartialText = ""
            if (rescued.isNotBlank()) {
                _events.tryEmit(SpeechEvent.FinalResult(rescued))
                return
            }

            if (error in setOf(SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_AUDIO)) {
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
            if (generation != sessionGeneration || !sessionActive.get()) return
            finishSession()
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()?.trim().orEmpty()
                .ifBlank { lastPartialText.trim() }
            lastPartialText = ""
            if (text.isNotBlank()) {
                _events.tryEmit(SpeechEvent.FinalResult(text))
            } else {
                _events.tryEmit(SpeechEvent.Error(
                    SpeechRecognizer.ERROR_NO_MATCH,
                    errorMessage(SpeechRecognizer.ERROR_NO_MATCH)
                ))
                onSessionEnded?.invoke()
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (generation != sessionGeneration || !sessionActive.get()) return
            val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()?.trim().orEmpty()
            if (text.isNotBlank()) {
                lastPartialText = text
                _events.tryEmit(SpeechEvent.PartialResult(text))
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun errorMessage(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "Mic busy — tap orb to speak."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Allow Microphone permission."
        SpeechRecognizer.ERROR_NETWORK -> "Check internet connection for voice."
        SpeechRecognizer.ERROR_NO_MATCH -> "Listening ready — tap orb or say 'Hey Control'."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Listening ready — tap orb or say 'Hey Control'."
        else -> "Opening system voice input…"
    }
}
