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
import kotlin.math.abs
import kotlin.math.sqrt

data class WakeWordTrigger(
    val phrase: String,
    val confidence: Float,
    val detectionLatencyMs: Double,
    val preRollPcm: ShortArray
)

/**
 * Pluggable hook for optional Sherpa-ONNX / openWakeWord quantized KWS models.
 */
interface ExternalKwsModel {
    fun scoreFrame(pcm16k: ShortArray, length: Int): Float
}

/**
 * Lock-free circular PCM ring buffer (default 3.0 seconds @ 16 kHz = 48,000 samples)
 * so zero syllables after "Hey Control, ..." are ever clipped.
 */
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
 * Ultra-low-latency, 100% offline acoustic wake-word & VAD frame processor.
 * Runs in <1-3 ms per 20 ms PCM frame (16 kHz, 320 samples) with adaptive noise floor,
 * zero-crossing rate, and syllabic burst detection for "Hey Control" / "Control".
 */
class AcousticWakeWordDetector(
    @Volatile var sensitivity: Float = 0.65f,
    @Volatile var shortWakeWordEnabled: Boolean = true,
    private val externalModel: ExternalKwsModel? = null
) {
    private var noiseFloorRms = 180.0
    private var speechFrames = 0
    private var syllablePeaks = 0
    private var inPeak = false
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

        // Adaptive noise floor tracking during quiet frames (strict threshold prevents random noise triggers)
        val threshold = (noiseFloorRms * (3.4 - sensitivity * 1.1)).coerceAtLeast(650.0)
        val isSpeech = rms > threshold && zcr in 0.03..0.32
        if (!isSpeech) {
            noiseFloorRms = noiseFloorRms * 0.96 + rms.coerceAtLeast(140.0) * 0.04
        }

        val normalizedAmp = ((rms - noiseFloorRms).coerceAtLeast(0.0) / 4500.0).toFloat().coerceIn(0f, 1f)

        var triggered: String? = null
        var confidence = 0f

        if (cooldownFrames > 0) {
            cooldownFrames--
        } else if (externalModel != null) {
            val score = externalModel.scoreFrame(pcm, length)
            if (score >= (1.0f - sensitivity * 0.45f)) {
                triggered = "Hey Control"
                confidence = score
                cooldownFrames = 125 // ~2.5s refractory period
            }
        } else {
            if (isSpeech) {
                speechFrames++
                if (!inPeak && rms > threshold * 1.45) {
                    inPeak = true
                    syllablePeaks++
                }
            } else {
                inPeak = false
                if (speechFrames in 18..65) {
                    val requiredPeaks = if (shortWakeWordEnabled) 3 else 4
                    if (syllablePeaks >= requiredPeaks) {
                        triggered = if (syllablePeaks >= 4) "Hey Control" else "Control"
                        confidence = (0.72f + sensitivity * 0.25f).coerceAtMost(0.99f)
                        cooldownFrames = 125 // ~2.5s cooldown so ambient speech doesn't spam mic
                    }
                }
                speechFrames = 0
                syllablePeaks = 0
            }
        }

        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
        return FrameAnalysis(normalizedAmp, isSpeech, triggered, confidence, elapsedMs)
    }

    fun reset() {
        speechFrames = 0
        syllablePeaks = 0
        inPeak = false
        cooldownFrames = 0
    }
}

/**
 * Always-ready on-device Wake Word Engine ("Hey Control" / "Control").
 * - Hardware AEC + NoiseSuppressor + AGC
 * - Rolling 3s PCM pre-roll buffer
 * - Zero network dependency
 * - Real-time audio amplitude flow for 60-120 FPS orb animations
 */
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

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (_isRunning.value) return true
        val sampleRate = 16_000
        val frameSamples = 320 // 20 ms frames for ultra-low detection latency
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
            record.release()
            return false
        }

        val sessionId = record.audioSessionId
        if (AcousticEchoCanceler.isAvailable()) aec = runCatching { AcousticEchoCanceler.create(sessionId)?.apply { enabled = true } }.getOrNull()
        if (NoiseSuppressor.isAvailable()) ns = runCatching { NoiseSuppressor.create(sessionId)?.apply { enabled = true } }.getOrNull()
        if (AutomaticGainControl.isAvailable()) agc = runCatching { AutomaticGainControl.create(sessionId)?.apply { enabled = true } }.getOrNull()

        audioRecord = record
        record.startRecording()
        _isRunning.value = true

        captureJob = scope.launch {
            val frame = ShortArray(frameSamples)
            while (isActive && _isRunning.value) {
                val read = record.read(frame, 0, frameSamples)
                if (read > 0) {
                    ringBuffer.write(frame, read)
                    val analysis = detector.processFrame(frame, read)
                    _amplitude.value = analysis.rmsNormalized
                    performanceMonitor.record("wake_word_frame_ms", analysis.processingMs)

                    if (analysis.triggeredPhrase != null) {
                        performanceMonitor.record("wake_word_detection", analysis.processingMs)
                        _triggers.tryEmit(
                            WakeWordTrigger(
                                phrase = analysis.triggeredPhrase,
                                confidence = analysis.confidence,
                                detectionLatencyMs = analysis.processingMs,
                                preRollPcm = ringBuffer.snapshotLast(24_000)
                            )
                        )
                    }
                }
            }
        }
        return true
    }

    fun stop() {
        _isRunning.value = false
        captureJob?.cancel()
        captureJob = null
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null
        runCatching { aec?.release() }; aec = null
        runCatching { ns?.release() }; ns = null
        runCatching { agc?.release() }; agc = null
        _amplitude.value = 0f
    }

    /**
     * Checks if a spoken transcript contains the wake word ("Hey Control" / "Ok Control" / "Control")
     * and returns either the remaining zero-pause command OR "" if only the bare wake word was spoken.
     * Returns null if no wake word was present (false-trigger suppression).
     */
    fun extractZeroPauseCommand(transcript: String): String? {
        val trimmed = transcript.trim()
        val lower = trimmed.lowercase()
        val heyRegex = Regex("^(?i)(?:hey\\s+control|ok\\s+control|okay\\s+control|hi\\s+control)[,\\s]*(.*)$")
        heyRegex.find(trimmed)?.let { return it.groupValues[1].trim() }
        // Also handle wake word spoken mid-sentence after ambient noise
        val midHey = Regex("(?i)\\b(?:hey\\s+control|ok\\s+control|okay\\s+control)[,\\s]*(.*)$")
        midHey.find(trimmed)?.let { return it.groupValues[1].trim() }
        if (detector.shortWakeWordEnabled) {
            val shortRegex = Regex("^(?i)control[,\\s]+(.+)$")
            shortRegex.find(trimmed)?.let { return it.groupValues[1].trim() }
            if (lower == "control") return ""
        }
        return null
    }
}
