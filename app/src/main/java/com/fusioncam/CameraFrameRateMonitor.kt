package com.fusioncam

import java.util.ArrayDeque

/**
 * Estimates Camera2 capture-result cadence from SENSOR_TIMESTAMP values.
 *
 * This is a camera capture cadence diagnostic, not a measurement of encoded
 * video frames or of the display compositor's presentation rate.
 */
internal class CameraFrameRateMonitor(
    private val maxSamples: Int = 31,
    private val minimumSamples: Int = 7,
    private val resetAfterGapNs: Long = 2_000_000_000L
) {
    private val timestamps = ArrayDeque<Long>()

    init {
        require(minimumSamples >= 2)
        require(maxSamples >= minimumSamples)
        require(resetAfterGapNs > 0L)
    }

    @Synchronized
    fun addTimestamp(timestampNs: Long?): Double? {
        if (timestampNs == null || timestampNs <= 0L) return null

        val previous = timestamps.peekLast()
        // Camera2 high-speed bursts can surface duplicate results for the same
        // sensor frame. Ignore duplicates instead of discarding a valid window.
        if (previous != null && timestampNs == previous) return null
        if (previous != null &&
            (timestampNs < previous || timestampNs - previous > resetAfterGapNs)
        ) {
            timestamps.clear()
        }

        timestamps.addLast(timestampNs)
        while (timestamps.size > maxSamples) timestamps.removeFirst()
        if (timestamps.size < minimumSamples) return null

        val first = timestamps.peekFirst() ?: return null
        val last = timestamps.peekLast() ?: return null
        val elapsedNs = last - first
        if (elapsedNs <= 0L) return null

        val fps = (timestamps.size - 1).toDouble() * 1_000_000_000.0 / elapsedNs
        return fps.takeIf { it.isFinite() && it > 0.0 }
    }

    @Synchronized
    fun reset() {
        timestamps.clear()
    }
}
