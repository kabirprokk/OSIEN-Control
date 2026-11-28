package com.control.os.core

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil

data class LatencyStats(
    val metric: String,
    val count: Int,
    val minMs: Double,
    val meanMs: Double,
    val p50Ms: Double,
    val p95Ms: Double,
    val p99Ms: Double,
    val maxMs: Double
)

/**
 * High-resolution performance telemetry collector using System.nanoTime().
 * Tracks real P50, P95, P99 latency across every CONTROL subsystem.
 */
class PerformanceMonitor(private val maxSamplesPerMetric: Int = 2000) {

    private val samples = ConcurrentHashMap<String, ArrayDeque<Double>>()

    fun record(metric: String, durationMs: Double) {
        val deque = samples.computeIfAbsent(metric) { ArrayDeque() }
        synchronized(deque) {
            if (deque.size >= maxSamplesPerMetric) {
                deque.removeFirst()
            }
            deque.addLast(durationMs)
        }
    }

    inline fun <T> measure(metric: String, block: () -> T): Pair<T, Double> {
        val start = System.nanoTime()
        val result = block()
        val elapsedMs = (System.nanoTime() - start) / 1_000_000.0
        record(metric, elapsedMs)
        return result to elapsedMs
    }

    suspend inline fun <T> measureSuspend(metric: String, crossinline block: suspend () -> T): Pair<T, Double> {
        val start = System.nanoTime()
        val result = block()
        val elapsedMs = (System.nanoTime() - start) / 1_000_000.0
        record(metric, elapsedMs)
        return result to elapsedMs
    }

    fun stats(metric: String): LatencyStats? {
        val deque = samples[metric] ?: return null
        val sorted = synchronized(deque) { deque.sorted() }
        if (sorted.isEmpty()) return null
        return LatencyStats(
            metric = metric,
            count = sorted.size,
            minMs = sorted.first(),
            meanMs = sorted.average(),
            p50Ms = percentile(sorted, 0.50),
            p95Ms = percentile(sorted, 0.95),
            p99Ms = percentile(sorted, 0.99),
            maxMs = sorted.last()
        )
    }

    fun allStats(): List<LatencyStats> = samples.keys.sorted().mapNotNull { stats(it) }

    fun reset() {
        samples.clear()
    }

    private fun percentile(sorted: List<Double>, p: Double): Double {
        if (sorted.size == 1) return sorted[0]
        val idx = (ceil(p * sorted.size).toInt() - 1).coerceIn(0, sorted.lastIndex)
        return sorted[idx]
    }
}
