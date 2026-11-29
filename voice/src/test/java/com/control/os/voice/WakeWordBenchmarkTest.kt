package com.control.os.voice

import com.control.os.core.PerformanceMonitor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class WakeWordBenchmarkTest {

    @Test
    fun verifyZeroPauseCommandExtraction() {
        val engine = HeyControlWakeWordEngine(PerformanceMonitor())
        assertEquals("open WhatsApp", engine.extractZeroPauseCommand("Hey Control, open WhatsApp"))
        assertEquals("turn on the flashlight", engine.extractZeroPauseCommand("Control turn on the flashlight"))
        assertEquals("", engine.extractZeroPauseCommand("Hey Control"))
        assertEquals("open YouTube", engine.extractZeroPauseCommand("uh hey control open YouTube"))
        assertEquals(null, engine.extractZeroPauseCommand("hello how are you doing today"))
    }

    @Test
    fun acousticGateHandsOffNearSpeechOnset() {
        val detector = AcousticWakeWordDetector()
        val quiet = ShortArray(320)
        repeat(10) { assertEquals(null, detector.processFrame(quiet, quiet.size).triggeredPhrase) }
        val speech = ShortArray(320) { i -> (sin(2.0 * PI * 440.0 * i / 16000.0) * 6500).toInt().toShort() }
        repeat(3) { assertEquals(null, detector.processFrame(speech, speech.size).triggeredPhrase) }
        assertEquals("Speech candidate", detector.processFrame(speech, speech.size).triggeredPhrase)
    }

    @Test
    fun benchmarkWakeWordFrameProcessingLatency() {
        val perf = PerformanceMonitor()
        val detector = AcousticWakeWordDetector(sensitivity = 0.65f, shortWakeWordEnabled = true)
        val ring = RollingPcmRingBuffer(48_000)
        val frame = ShortArray(320) // 20 ms @ 16 kHz

        for (f in 0 until 1000) {
            for (i in frame.indices) {
                val amp = if (f % 40 in 10..28) 6500.0 else 120.0
                frame[i] = (sin(2.0 * PI * 440.0 * (f * 320 + i) / 16000.0) * amp).toInt().toShort()
            }
            ring.write(frame, frame.size)
            val analysis = detector.processFrame(frame, frame.size)
            perf.record("wake_word_frame", analysis.processingMs)
        }

        val stats = perf.stats("wake_word_frame")!!
        println("=== WAKE-WORD 20ms FRAME BENCHMARK (1,000 FRAMES) ===")
        println("P50=${"%.4f".format(stats.p50Ms)}ms | P95=${"%.4f".format(stats.p95Ms)}ms | P99=${"%.4f".format(stats.p99Ms)}ms (Target <10ms)")
        assertTrue("Wake-word frame P99 exceeded 10ms: ${stats.p99Ms}", stats.p99Ms < 10.0)
        assertEquals(16_000, ring.snapshotLast(16_000).size)
    }
}
