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
 * Bulletproof Android Streaming Speech Recognizer with Sentence-Completion Stitching:
 * - Generous silence timeouts (3.5s complete / 2.5s possible / 6s min) so it never cuts you off mid-sentence
 * - Smart Utterance Stitcher: if Android OEM SpeechRecognizer still splits on a brief breath or trailing
 *   conjunction ("and", "then", "to", "that"), seamlessly continues listening and stitches the full sentence!
 * - Reuses healthy SpeechRecognizer instance + automatic system voice fallback on OEM errors.
 */
class StreamingSpeechRecognizer(private val context: Context?) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var usingOnDevice = false
    private var retriedOnce = false

    private val stitchedParts = StringBuilder()
    private var finalizeRunnable: Runnable? = null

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
        cancelPendingFinalize()
        stitchedParts.clear()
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
            _events.tryEmit(SpeechEvent.Error(-1, "Launching system voice input…", fallbackRecommended = true))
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
            // Generous timeouts so natural breaths/pauses never cut off a sentence!
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 6000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2500L)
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
        cancelPendingFinalize()
        flushStitchedIfAny()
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
        cancelPendingFinalize()
        stitchedParts.clear()
        _isListening.value = false
        mainHandler.post {
            runCatching { recognizer?.destroy() }
            recognizer = null
        }
    }

    private fun cancelPendingFinalize() {
        finalizeRunnable?.let { mainHandler.removeCallbacks(it) }
        finalizeRunnable = null
    }

    private fun flushStitchedIfAny() {
        val full = stitchedParts.toString().trim()
        stitchedParts.clear()
        if (full.isNotBlank()) {
            _events.tryEmit(SpeechEvent.FinalResult(full))
        }
    }

    private fun looksIncompleteSentence(text: String): Boolean {
        val lastWord = text.trim().lowercase().substringAfterLast(" ")
        return lastWord in setOf("and", "then", "to", "that", "with", "for", "in", "on", "at", "open", "message", "type", "write", "click", "tap", "search")
    }

    private fun createListener(ctx: Context) = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            _isListening.value = true
            _events.tryEmit(SpeechEvent.ListeningStarted)
        }

        override fun onBeginningOfSpeech() {
            cancelPendingFinalize()
            onSpeechBargeIn?.invoke()
        }

        override fun onRmsChanged(rmsdB: Float) {
            val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
            _events.tryEmit(SpeechEvent.RmsChanged(norm))
        }

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() = Unit

        override fun onError(error: Int) {
            // If we already captured part of a sentence and got silence/no-match on continuation, finalize it!
            if (stitchedParts.isNotEmpty() && error in setOf(SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                cancelPendingFinalize()
                _isListening.value = false
                flushStitchedIfAny()
                onSessionEnded?.invoke()
                return
            }

            _isListening.value = false
            if (!retriedOnce && error in setOf(
                    SpeechRecognizer.ERROR_CLIENT,
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                    12, 13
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
            val segment = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
            if (segment.isNotBlank()) {
                if (stitchedParts.isNotEmpty()) stitchedParts.append(' ')
                stitchedParts.append(segment)
                val combined = stitchedParts.toString()
                _events.tryEmit(SpeechEvent.PartialResult(combined))

                // If the sentence looks like the user paused mid-thought (trailing conjunction or very short),
                // immediately keep listening for the rest of the sentence before finalizing!
                val waitMs = if (looksIncompleteSentence(combined)) 2000L else 1200L
                cancelPendingFinalize()
                val task = Runnable {
                    _isListening.value = false
                    runCatching { recognizer?.cancel() }
                    flushStitchedIfAny()
                    onSessionEnded?.invoke()
                }
                finalizeRunnable = task
                mainHandler.postDelayed(task, waitMs)

                // Re-open recognizer seamlessly during the stitch window so user can keep speaking
                mainHandler.postDelayed({
                    if (finalizeRunnable === task) {
                        startInternal(ctx, preferOffline = false, useExplicitLocale = false)
                    }
                }, 120L)
            } else {
                _isListening.value = false
                flushStitchedIfAny()
                onSessionEnded?.invoke()
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            cancelPendingFinalize()
            val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
            if (partial.isNotBlank()) {
                val preview = if (stitchedParts.isEmpty()) partial else "${stitchedParts} $partial"
                _events.tryEmit(SpeechEvent.PartialResult(preview))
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
