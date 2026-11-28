package com.control.os.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import com.control.os.core.PerformanceMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt

data class WakeWordTrigger(
    val phrase: String,
    val confidence: Float,
    val detectionLatencyMs: Double,
    val preRollPcm: ShortArray
)

interface ExternalKwsModel {
    fun scoreFrame(pcm16k: ShortArray, length: Int): Float
}

class RollingPcmRingBuffer(private val capacitySamples: Int = 48_000) {
    private val buffer = ShortArray(capacitySamples)
    private var writeIndex = 0
    private var filled = 0

    @Synchronized
    fun write(frame: ShortArray, count: Int) {
        for (i in 0 until count) {
            buffer[writeIndex] = frame[i]
            writeIndex = (writeIndex + 1) % capacitySamples
            if (filled < capacitySamples) filled++
        }
    }

    @Synchronized
    fun snapshotLast(samples: Int): ShortArray {
        val take = samples.coerceAtMost(filled)
        val out = ShortArray(take)
        var readPos = (writeIndex - take + capacitySamples) % capacitySamples
        for (i in 0 until take) {
            out[i] = buffer[readPos]
            readPos = (readPos + 1) % capacitySamples
        }
        return out
    }
}

/**
 * Fixed Ultra-Responsive Acoustic Wake-Word & Voice Onset Detector:
 * - Tracks intra-utterance vowel-to-consonant energy dips so multi-syllable phrases ("Hey Con-trol")
 *   are counted accurately even without full silence between words!
 * - Fires while the user is speaking or immediately at phrase completion so the microphone
 *   hands off cleanly to SpeechRecognizer with zero dead air.
 */
class AcousticWakeWordDetector(
    @Volatile var sensitivity: Float = 0.72f,
    @Volatile var shortWakeWordEnabled: Boolean = true,
    private val externalModel: ExternalKwsModel? = null
) {
    private var noiseFloorRms = 160.0
    private var speechFrames = 0
    private var silenceFramesAfterSpeech = 0
    private var syllablePeaks = 0
    private var inPeak = false
    private var currentPeakRms = 0.0
    private var cooldownFrames = 0

    data class FrameAnalysis(
        val rmsNormalized: Float,
        val isSpeech: Boolean,
        val triggeredPhrase: String?,
        val confidence: Float,
        val processingMs: Double
    )

    fun processFrame(pcm: ShortArray, length: Int): FrameAnalysis {
        val t0 = System.nanoTime()
        if (length <= 0) return FrameAnalysis(0f, false, null, 0f, 0.0)

        var sumSq = 0.0
        var zeroCrossings = 0
        var prev = pcm[0].toInt()
        for (i in 0 until length) {
            val s = pcm[i].toInt()
            sumSq += s.toDouble() * s.toDouble()
            if ((s >= 0 && prev < 0) || (s < 0 && prev >= 0)) zeroCrossings++
            prev = s
        }
        val rms = sqrt(sumSq / length)
        val zcr = zeroCrossings.toDouble() / length

        // Stricter vocal band & energy threshold so system beeps, clicks, or ambient noise never trigger wake!
        val threshold = (noiseFloorRms * (2.85 - sensitivity * 1.05)).coerceAtLeast(420.0)
        val isSpeech = rms > threshold && zcr in 0.025..0.30
        if (!isSpeech) {
            noiseFloorRms = noiseFloorRms * 0.95 + rms.coerceAtLeast(120.0) * 0.05
        }

        val normalizedAmp = ((rms - noiseFloorRms).coerceAtLeast(0.0) / 4000.0).toFloat().coerceIn(0f, 1f)

        var triggered: String? = null
        var confidence = 0f

        if (cooldownFrames > 0) {
            cooldownFrames--
        } else if (externalModel != null) {
            val score = externalModel.scoreFrame(pcm, length)
            if (score >= (1.0f - sensitivity * 0.45f)) {
                triggered = "Hey Control"
                confidence = score
                cooldownFrames = 80
            }
        } else {
            if (isSpeech) {
                speechFrames++
                silenceFramesAfterSpeech = 0
                if (!inPeak && rms > threshold * 1.25) {
                    inPeak = true
                    currentPeakRms = rms
                    syllablePeaks++
                } else if (inPeak) {
                    if (rms > currentPeakRms) currentPeakRms = rms
                    if (rms < currentPeakRms * 0.62) {
                        inPeak = false
                        currentPeakRms = 0.0
                    }
                }
                // Require at least 2 distinct syllable peaks across ~320ms+ ("Hey Con-trol") so single clicks/beeps never fire!
                if (speechFrames >= 16 && syllablePeaks >= 2) {
                    triggered = "Hey Control"
                    confidence = (0.80f + sensitivity * 0.18f).coerceAtMost(0.99f)
                    cooldownFrames = 85 // ~1.7s post-trigger guard
                    speechFrames = 0
                    syllablePeaks = 0
                    inPeak = false
                }
            } else {
                inPeak = false
                currentPeakRms = 0.0
                if (speechFrames > 0) {
                    silenceFramesAfterSpeech++
                    if (silenceFramesAfterSpeech >= 5) {
                        if (speechFrames in 14..75 && syllablePeaks >= 2) {
                            triggered = "Hey Control"
                            confidence = 0.86f
                            cooldownFrames = 85
                        }
                        speechFrames = 0
                        syllablePeaks = 0
                        silenceFramesAfterSpeech = 0
                    }
                }
            }
        }

        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
        return FrameAnalysis(normalizedAmp, isSpeech, triggered, confidence, elapsedMs)
    }

    fun reset(initialCooldownFrames: Int = 55) {
        speechFrames = 0
        silenceFramesAfterSpeech = 0
        syllablePeaks = 0
        inPeak = false
        currentPeakRms = 0.0
        cooldownFrames = initialCooldownFrames
    }
}

class HeyControlWakeWordEngine(
    private val performanceMonitor: PerformanceMonitor,
    externalModel: ExternalKwsModel? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val ringBuffer = RollingPcmRingBuffer(48_000)
    val detector = AcousticWakeWordDetector(externalModel = externalModel)

    private val _amplitude = MutableStateFlow(0f)
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _triggers = MutableSharedFlow<WakeWordTrigger>(extraBufferCapacity = 16)
    val triggers: SharedFlow<WakeWordTrigger> = _triggers.asSharedFlow()

    private var captureJob: Job? = null
    private var audioRecord: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var agc: AutomaticGainControl? = null
    private val lock = Any()

    @SuppressLint("MissingPermission")
    fun start(): Boolean = synchronized(lock) {
        if (_isRunning.value) return true
        val sampleRate = 16_000
        val frameSamples = 320
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(frameSamples * 4)

        val record = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf
            )
        }.getOrNull() ?: return false

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { record.release() }
            return false
        }

        val sessionId = record.audioSessionId
        if (AcousticEchoCanceler.isAvailable()) aec = runCatching { AcousticEchoCanceler.create(sessionId)?.apply { enabled = true } }.getOrNull()
        if (NoiseSuppressor.isAvailable()) ns = runCatching { NoiseSuppressor.create(sessionId)?.apply { enabled = true } }.getOrNull()
        if (AutomaticGainControl.isAvailable()) agc = runCatching { AutomaticGainControl.create(sessionId)?.apply { enabled = true } }.getOrNull()

        detector.reset()
        audioRecord = record
        runCatching { record.startRecording() }.onFailure {
            runCatching { record.release() }
            audioRecord = null
            return false
        }
        _isRunning.value = true

        captureJob = scope.launch {
            val frame = ShortArray(frameSamples)
            while (isActive && _isRunning.value) {
                val rec = audioRecord ?: break
                val read = runCatching { rec.read(frame, 0, frameSamples) }.getOrDefault(-1)
                if (read > 0) {
                    ringBuffer.write(frame, read)
                    val analysis = detector.processFrame(frame, read)
                    _amplitude.value = analysis.rmsNormalized
                    performanceMonitor.record("wake_word_frame_ms", analysis.processingMs)

                    if (analysis.triggeredPhrase != null) {
                        performanceMonitor.record("wake_word_detection", analysis.processingMs)
                        val snap = ringBuffer.snapshotLast(24_000)
                        // Release AudioRecord immediately BEFORE emitting trigger so SpeechRecognizer gets the mic cleanly!
                        stop()
                        _triggers.tryEmit(
                            WakeWordTrigger(
                                phrase = analysis.triggeredPhrase,
                                confidence = analysis.confidence,
                                detectionLatencyMs = analysis.processingMs,
                                preRollPcm = snap
                            )
                        )
                        break
                    }
                } else if (read < 0) {
                    break
                }
            }
        }
        return true
    }

    fun stop() = synchronized(lock) {
        _isRunning.value = false
        captureJob?.cancel()
        captureJob = null
        val rec = audioRecord
        audioRecord = null
        runCatching { rec?.stop() }
        runCatching { rec?.release() }
        runCatching { aec?.release() }; aec = null
        runCatching { ns?.release() }; ns = null
        runCatching { agc?.release() }; agc = null
        _amplitude.value = 0f
    }

    /**
     * Fuzzy phonetic wake-word extractor:
     * Handles common Android STT mis-transcriptions of "Hey Control" such as
     * "a control", "take control", "in control", "hey console", "kontrol", "ok control", "control".
     */
    fun extractZeroPauseCommand(transcript: String): String? {
        val trimmed = transcript.trim()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase()

        val wakeVariants = Regex(
            "^(?i)(?:hey\\s+control|ok\\s+control|okay\\s+control|hi\\s+control|a\\s+control|he\\s+control|take\\s+control|in\\s+control|play\\s+control|hey\\s+console|hey\\s+kantrol|hey\\s+kontrol)[,\\s.:!-]*(.*)$"
        )
        wakeVariants.find(trimmed)?.let { return it.groupValues[1].trim() }

        val midVariants = Regex(
            "(?i)\\b(?:hey\\s+control|ok\\s+control|okay\\s+control|hi\\s+control|hey\\s+console|hey\\s+kontrol)[,\\s.:!-]*(.*)$"
        )
        midVariants.find(trimmed)?.let { return it.groupValues[1].trim() }

        if (detector.shortWakeWordEnabled) {
            val shortRegex = Regex("^(?i)(?:control|kontrol|kantrol)[,\\s.:!-]+(.+)$")
            shortRegex.find(trimmed)?.let { return it.groupValues[1].trim() }
            if (lower in setOf("control", "kontrol", "kantrol", "hey", "hey control")) return ""
        }
        return null
    }
}
